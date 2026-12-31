package com.concept.music.service

import android.content.Context
import android.content.SharedPreferences
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import com.concept.music.data.kugou.fetchCommonEarphoneEffect
import com.concept.music.data.kugou.fetchCommunitySoundEffects
import com.concept.music.data.kugou.fetchEarphoneBrandModels
import com.concept.music.data.kugou.fetchHotEarphoneBrands
import com.concept.music.data.kugou.fetchHotOfficialEarphoneEffects
import com.concept.music.data.vip.VipManager
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object AudioEffectManager {
    internal var prefs: SharedPreferences? = null
    @Volatile
    internal var appContext: Context? = null
    internal val gson = Gson()
    internal var currentSessionId: Int = 0
    internal val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val initLock = Any()

    @Volatile
    internal var initializedFlag: Boolean = false

    internal val _isInitialized = MutableStateFlow(false)
    val isInitialized = _isInitialized.asStateFlow()

    /**
     * 每次音效状态或详细调音参数修改时递增，供 `ConceptMasteringAudioProcessor` 在音频帧级别零延迟感知并重算 64-bit DSP 滤波器系数
     */
    val dspConfigVersion = AtomicLong(1L)

    /**
     * 不可变官方 `.irs` 脉冲响应活跃资产包：
     * - 将 `effectId`、`ParsedImpulseResponse` 与最多 2 个采样率槽位的预计算半谱打包为单一原子引用，
     *   消除双 Deck 异采样率交叉淡入淡出时的预计算任务互掐及切换瞬间的撕裂发布。
     */
    internal class ActiveIrBundle(
        val effectId: String,
        val impulseResponse: ParsedImpulseResponse,
        val spectraByRate: Map<Int, PrecomputedIrSpectra> = emptyMap()
    )

    @Volatile
    internal var activeIrBundle: ActiveIrBundle? = null
        internal set

    /**
     * 官方 `.irs` / `.wav` 脉冲响应活跃资产快照（仅在 `activeSourceType == OFFICIAL_ONLINE` 且存在真实 `.irs` 时驻留内存）
     */
    val activeImpulseResponse: ParsedImpulseResponse?
        get() = activeIrBundle?.impulseResponse

    val activeImpulseResponseId: String
        get() = activeIrBundle?.effectId.orEmpty()

    @Volatile
    internal var lastKnownOutputSampleRateHz: Int = 48_000

    @Volatile
    internal var currentConvolverFdlCapacityBins: Int = 0

    @Volatile
    var dualDeckCrossfadeActiveHint: Boolean = false

    internal val irPrecomputeLock = Any()

    /**
     * 计算本次预计算所需的 FDL 预分配工作区数量（0 / 1 / 2）：
     * - 主 Deck 已持有足够容量且未启用双轨交叉时直接复用（0 分配，每次切 `.irs` 节省 ~3 MiB 堆抖动与滞留）；
     * - 单轨首载仅分配 1 份（省 ~1.5 MiB），双轨交叉开启时才按需补齐 2 份保障零音频线程 LOS 分配。
     */
    internal fun resolvePreallocateWorkspaceCount(ir: ParsedImpulseResponse, sampleRateHz: Int): Int {
        val sr = sampleRateHz.coerceIn(8_000, 384_000)
        val maxParts = PartitionedFftConvolver.maxPartitionsForSampleRate(sr)
        val maxDstFrames = minOf(
            maxParts * PartitionedFftConvolver.BLOCK_SIZE,
            (sr * PartitionedFftConvolver.MAX_IR_DURATION_SEC).toInt().coerceAtLeast(PartitionedFftConvolver.BLOCK_SIZE)
        )
        val idealFrames = if (ir.sampleRateHz == sr) {
            ir.frameCount
        } else {
            ((ir.frameCount.toDouble() * sr.toDouble()) / ir.sampleRateHz.coerceAtLeast(1).toDouble())
                .toInt()
                .coerceAtLeast(1)
        }
        val tapCount = minOf(idealFrames, maxDstFrames)
        val pCount = ((tapCount + PartitionedFftConvolver.BLOCK_SIZE - 1) / PartitionedFftConvolver.BLOCK_SIZE)
            .coerceIn(1, maxParts)
        val requiredBins = pCount * PartitionedFftConvolver.HALF_BINS
        val primaryHasEnough = currentConvolverFdlCapacityBins >= requiredBins
        return if (dualDeckCrossfadeActiveHint) {
            if (primaryHasEnough) 1 else 2
        } else {
            if (primaryHasEnough) 0 else 1
        }
    }
    internal val irPrecomputeJobs = HashMap<String, Job>(4)

    internal val dspComputeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    internal val prefsPersistExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "breeze-dsp-prefs-persist").apply { isDaemon = true }
    }
    internal val persistSeq = AtomicLong(0L)
    internal val officialAssetLoadGen = AtomicLong(0L)

    @Volatile
    internal var communityLoadJob: Job? = null

    val irsAssetVersion = AtomicLong(0L)

    internal fun getPrecomputedIrSpectra(irId: String, sampleRateHz: Int): PrecomputedIrSpectra? {
        val sr = sampleRateHz.coerceIn(8_000, 384_000)
        lastKnownOutputSampleRateHz = sr
        val bundle = activeIrBundle ?: return null
        if (bundle.effectId != irId) return null
        return bundle.spectraByRate[sr]
    }

    internal fun requestPrecomputeActiveIrForSampleRate(sampleRateHz: Int) {
        val sr = sampleRateHz.coerceIn(8_000, 384_000)
        lastKnownOutputSampleRateHz = sr
        val bundle = activeIrBundle ?: return
        val irId = bundle.effectId
        val ir = bundle.impulseResponse
        if (irId.isBlank() || bundle.spectraByRate.containsKey(sr)) return
        val reqKey = "${irId}_$sr"
        synchronized(irPrecomputeLock) {
            if (irPrecomputeJobs[reqKey]?.isActive == true) return
            // 仅保留与当前 irId 相关的在途任务，支持双 Deck 异采样率并发预计算互不打架
            val staleKeys = irPrecomputeJobs.keys.filter { !it.startsWith("${irId}_") }
            staleKeys.forEach { k -> irPrecomputeJobs.remove(k)?.cancel() }
            irPrecomputeJobs[reqKey] = dspComputeScope.launch {
                try {
                    val computed = runCatching {
                        PartitionedFftConvolver.precompute(
                            irId = irId,
                            ir = ir,
                            targetSampleRateHz = sr,
                            preallocateWorkspaces = resolvePreallocateWorkspaceCount(ir, sr)
                        )
                    }.getOrNull()
                    if (computed != null) {
                        var updated = false
                        synchronized(irPrecomputeLock) {
                            val curBundle = activeIrBundle
                            if (curBundle != null && curBundle.effectId == irId && curBundle.impulseResponse === ir) {
                                val nextMap = LinkedHashMap<Int, PrecomputedIrSpectra>(3)
                                curBundle.spectraByRate.forEach { (k, v) -> nextMap[k] = v }
                                nextMap[sr] = computed
                                // 最多保留最近 2 个活跃采样率（覆盖双 Deck 异采样率交叉），控制内存有界
                                while (nextMap.size > 2) {
                                    val oldestKey = nextMap.keys.firstOrNull { it != sr } ?: break
                                    nextMap.remove(oldestKey)
                                }
                                activeIrBundle = ActiveIrBundle(irId, ir, nextMap)
                                updated = true
                            }
                        }
                        if (updated) {
                            irsAssetVersion.incrementAndGet()
                        }
                    }
                } finally {
                    synchronized(irPrecomputeLock) {
                        irPrecomputeJobs.remove(reqKey)
                    }
                }
            }
        }
    }

    @Volatile
    internal var activeOfficialVpfBaseline: ParsedVpfProfile? = null

    @Volatile
    internal var officialAssetLoadJob: Job? = null

    internal fun cancelPendingOfficialAssetLoad(clearLoadingUi: Boolean = true) {
        officialAssetLoadGen.incrementAndGet()
        officialAssetLoadJob?.cancel()
        officialAssetLoadJob = null
        if (clearLoadingUi && _state.value.loadingOfficialAssetId != null) {
            _state.update { it.copy(loadingOfficialAssetId = null) }
        }
    }

    /**
     * 系统内存压力回调钩子（接入 `ConceptMusicApp.onTrimMemory` / `onLowMemory`）：
     * - 显著内存压力下释放可重新拉取的在线音效目录（社区广场列表与各品牌型号缓存）；
     * - 若当前未启用音效或非官方 `.irs` 激活态，同步释放闲置脉冲响应与预计算频谱。
     */
    fun trimMemoryCaches(fullTrim: Boolean) {
        val st = _state.value
        val irNeeded = st.isEnabled && st.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE && st.activeOfficialEffect != null
        if (!irNeeded && activeIrBundle != null) {
            clearActiveImpulseResponseInternal()
        } else {
            // 活跃态亦清理未被借用的闲置预分配 FDL 缓冲，降低后台驻留内存
            activeIrBundle?.spectraByRate?.values?.forEach { it.trimUnusedWorkspaces() }
        }
        if (fullTrim) {
            communityLoadJob?.cancel()
            communityLoadJob = null
            _state.update { cur ->
                if (cur.communityEffects.isEmpty() && cur.earphoneModelsByBrand.isEmpty()) {
                    cur
                } else {
                    cur.copy(
                        communityEffects = emptyList(),
                        communityPage = 0,
                        communityHasMore = true,
                        loadingCommunityEffects = false,
                        earphoneModelsByBrand = emptyMap(),
                        loadingEarphoneBrandId = null
                    )
                }
            }
        }
    }

    internal const val MAX_SAVED_CUSTOM_EFFECTS = 12
    internal const val MAX_FAVORITE_OFFICIAL_EFFECTS = 60
    internal const val DEFAULT_IRS_WET_MIX = 850

    @Volatile
    var onDspBypassStateChanged: (() -> Unit)? = null

    /**
     * USB DAC 独占直通硬件旁路标志（非破坏性，绝不覆写用户持久化音效配置；拔出 USB 或关闭开关即自动无感恢复）。
     */
    @Volatile
    var usbExclusiveHardwareBypass: Boolean = false
        internal set

    fun setUsbExclusiveHardwareBypass(bypass: Boolean) {
        if (usbExclusiveHardwareBypass == bypass) return
        usbExclusiveHardwareBypass = bypass
        bumpDspConfigVersion()
    }

    /**
     * 独立手动「实时消原音」端侧 64-bit STFT 人声抑制开关与原唱保留比例（0.0 = 纯伴奏，0.5 = 轻导唱）。
     * 独立于 EQ 预设持久状态：未开启时零堆分配、零 CPU 开销且不影响熄屏 Audio Offload。
     */
    @Volatile
    var realtimeVocalSuppressionEnabled: Boolean = false
        internal set

    @Volatile
    var realtimeVocalRetentionRatio: Float = 0.0f
        internal set

    fun setRealtimeVocalSuppression(enabled: Boolean, vocalRetentionRatio: Float = realtimeVocalRetentionRatio) {
        val clampedRetention = if (vocalRetentionRatio.isFinite()) vocalRetentionRatio.coerceIn(0f, 0.5f) else 0f
        if (realtimeVocalSuppressionEnabled == enabled && abs(realtimeVocalRetentionRatio - clampedRetention) < 0.001f) {
            return
        }
        realtimeVocalSuppressionEnabled = enabled
        realtimeVocalRetentionRatio = clampedRetention
        bumpDspConfigVersion()
    }

    /**
     * 判断当前音效/调音台/座舱叠加层是否处于 100% 纯净直通态（零 EQ、零响度均衡、零声道偏移、零座舱 DSP、零实时消原音），
     * 供 `PlaybackService` 动态决策熄屏 Media3 Audio Offload 硬件低功耗下沉资格。
     */
    fun isPureBypassState(
        st: AudioEffectState = _state.value,
        overlay: CarCabinDspOverlay = carCabinOverlay
    ): Boolean {
        if (usbExclusiveHardwareBypass) return true
        if (realtimeVocalSuppressionEnabled) return false
        val balance = if (st.channelBalance.isFinite()) st.channelBalance.coerceIn(-1f, 1f) else 0f
        val hasOfficialActive = st.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE && st.activeOfficialEffect != null
        val dspActive = st.isEnabled && (st.currentPreset != EffectPreset.OFF || hasOfficialActive) && !st.isAbBypassActive
        val carCabinActive = overlay.active && !st.isAbBypassActive
        val eqLoudnessComp = st.equalLoudnessCompensation && !st.isAbBypassActive
        val volNorm = st.volumeNormalizationEnabled && !st.isAbBypassActive
        return abs(balance) < 0.01f && !dspActive && !carCabinActive && !eqLoudnessComp && !volNorm
    }

    internal fun bumpDspConfigVersion() {
        dspConfigVersion.incrementAndGet()
        onDspBypassStateChanged?.invoke()
    }

    /**
     * 起播 / 切歌 / 恢复播放防爆音样本级平滑淡入信号：
     * 由 `MusicPlayerViewModel` 或 `PlaybackCoordinator` 在起播前递增，`ConceptMasteringAudioProcessor`
     * 在底层音频线程执行 40–120ms 样本级平滑余弦淡入，彻底替代易抖动的跨进程 `MediaController.setVolume` 轮询。
     */
    val antiPopFadeInVersion = AtomicLong(0L)

    @Volatile
    var pendingAntiPopFadeInDurationMs: Int = 80
        internal set

    fun requestAntiPopFadeIn(durationMs: Int = 80) {
        pendingAntiPopFadeInDurationMs = durationMs.coerceIn(40, 120)
        antiPopFadeInVersion.incrementAndGet()
    }

    @Volatile
    var carCabinOverlay: CarCabinDspOverlay = CarCabinDspOverlay.Disabled
        internal set

    internal var equalizer: Equalizer? = null
    internal var bassBoost: BassBoost? = null
    internal var virtualizer: Virtualizer? = null
    internal var loudnessEnhancer: LoudnessEnhancer? = null
    internal var presetReverb: PresetReverb? = null

    @Volatile
    var onAuxEffectChanged: ((effectId: Int, sendLevel: Float) -> Unit)? = null

    val TEN_BAND_FREQUENCIES = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    val DEFAULT_TEN_BAND_HZ: List<Float> = TOP_DEFAULT_TEN_BAND_HZ
    val DEFAULT_TEN_BAND_Q: List<Float> = TOP_DEFAULT_TEN_BAND_Q
    val DEFAULT_TEN_BAND_TYPES: List<PeqFilterType> = TOP_DEFAULT_TEN_BAND_TYPES

    internal val _state = MutableStateFlow(AudioEffectState())
    val state = _state.asStateFlow()

    fun init(context: Context) {
        if (initializedFlag) return
        synchronized(initLock) {
            if (initializedFlag) return
            appContext = context.applicationContext
            prefs = context.applicationContext.getSharedPreferences("concept_audio_effects", Context.MODE_PRIVATE)
            loadFromPrefs()
            initializedFlag = true
            _isInitialized.value = true
        }
    }

    fun initAsync(context: Context) {
        if (initializedFlag) return
        val appCtx = context.applicationContext
        ioScope.launch {
            runCatching { init(appCtx) }
        }
    }

    fun refreshOnlineViperEffects() = refreshOnlineViperEffectsImpl()

    fun loadCommunityEffects(sort: Int = _state.value.communitySort, reset: Boolean = false) =
        loadCommunityEffectsImpl(sort, reset)

    fun loadEarphoneCatalog(force: Boolean = false) = loadEarphoneCatalogImpl(force)

    fun loadEarphoneBrandModels(brand: OfficialEarphoneBrand, force: Boolean = false) =
        loadEarphoneBrandModelsImpl(brand, force)

    fun selectOfficialEffect(context: Context?, item: OfficialSoundEffectItem) =
        selectOfficialEffectImpl(context, item)

    internal fun applyLoadedOfficialEffectForTest(
        item: OfficialSoundEffectItem,
        asset: LoadedOfficialEffectAsset
    ) = applyLoadedOfficialEffectForTestImpl(item, asset)

    fun clearOfficialAssetError() = clearOfficialAssetErrorImpl()

    fun toggleFavoriteOfficialEffect(item: OfficialSoundEffectItem) =
        toggleFavoriteOfficialEffectImpl(item)

    /**
     * 计算当前「音色冷暖」人性化单杆值 (-100 清亮通透 .. 0 均衡 .. +100 温润醇厚)
     */
    fun computeToneWarmthBalance(state: AudioEffectState): Int {
        val diff = ((state.analogWarmthStrength - state.trebleAirStrength) / 8f).roundToInt()
        return diff.coerceIn(-100, 100)
    }

    /**
     * 人性化「音色冷暖」单杆调节 (-100..+100)：向右增强模拟温润，向左增强高频通透空气感
     */
    fun setToneWarmthBalance(balance: Int) {
        val b = balance.coerceIn(-100, 100)
        val warmth = if (b > 0) (b * 8).coerceIn(0, 800) else 0
        val air = if (b < 0) (-b * 8).coerceIn(0, 800) else 0
        updateSoundFieldState { cur ->
            cur.copy(
                analogWarmthStrength = warmth,
                trebleAirStrength = air
            )
        }
    }

    /**
     * 调节官方 `.irs` 卷积音效浓度 (0..1000，默认 850)
     */
    fun setIrsWetMix(wetPermille: Int) {
        val w = wetPermille.coerceIn(0, 1000)
        updateSoundFieldState { cur -> cur.copy(irsWetMix = w) }
    }

    internal fun computeSoundFieldModified(st: AudioEffectState): Boolean {
        if (!st.isEnabled) return false
        return when (st.activeSourceType) {
            SoundEffectSourceType.OFFICIAL_ONLINE -> {
                val vpf = activeOfficialVpfBaseline
                if (vpf != null && activeImpulseResponse == null) {
                    st.bassBoostStrength != vpf.bassBoostStrength ||
                        st.bassCutoffHz != vpf.bassCutoffHz ||
                        st.virtualizerStrength != vpf.virtualizerStrength ||
                        st.soundstageDepthStrength != vpf.soundstageDepthStrength ||
                        st.vocalClarityStrength != vpf.vocalClarityStrength ||
                        st.trebleAirStrength != 0 ||
                        st.analogWarmthStrength != 0 ||
                        st.crossfeedStrength != 0 ||
                        st.transientAttackStrength != 0 ||
                        st.surroundRotationSpeed != 0 ||
                        st.loudnessGainMb != 0 ||
                        st.reverbMode != vpf.reverbMode ||
                        (vpf.reverbMode != ReverbMode.NONE && st.reverbWetMix != vpf.reverbWetMix)
                } else {
                    st.irsWetMix != DEFAULT_IRS_WET_MIX ||
                        st.bassBoostStrength != 0 ||
                        st.bassPunchStrength != 0 ||
                        st.bassCutoffHz != 60 ||
                        st.virtualizerStrength != 0 ||
                        st.soundstageDepthStrength != 0 ||
                        st.crossfeedStrength != 0 ||
                        st.vocalClarityStrength != 0 ||
                        st.deEsserStrength != 150 ||
                        st.trebleAirStrength != 0 ||
                        st.analogWarmthStrength != 0 ||
                        st.transientAttackStrength != 0 ||
                        st.surroundRotationSpeed != 0 ||
                        st.loudnessGainMb != 0 ||
                        st.reverbMode != ReverbMode.NONE
                }
            }
            SoundEffectSourceType.CUSTOM_EQ -> {
                st.bassBoostStrength != 0 ||
                    st.bassPunchStrength != 0 ||
                    st.bassCutoffHz != 60 ||
                    st.virtualizerStrength != 0 ||
                    st.soundstageDepthStrength != 0 ||
                    st.crossfeedStrength != 0 ||
                    st.vocalClarityStrength != 0 ||
                    st.trebleAirStrength != 0 ||
                    st.analogWarmthStrength != 0 ||
                    st.transientAttackStrength != 0 ||
                    st.surroundRotationSpeed != 0 ||
                    st.loudnessGainMb != 0 ||
                    st.reverbMode != ReverbMode.NONE
            }
            SoundEffectSourceType.BUILTIN_PRESET -> {
                if (st.currentPreset == EffectPreset.OFF || st.currentPreset == EffectPreset.CUSTOM) return false
                val p = profileForPresetImpl(st.currentPreset, st)
                st.bassBoostStrength != p.bass ||
                    st.bassPunchStrength != p.punch ||
                    st.bassCutoffHz != p.cutoffHz ||
                    st.virtualizerStrength != p.virt ||
                    st.soundstageDepthStrength != p.depth ||
                    st.crossfeedStrength != p.crossfeed ||
                    st.vocalClarityStrength != p.clarity ||
                    st.deEsserStrength != p.deEsser ||
                    st.trebleAirStrength != p.air ||
                    st.analogWarmthStrength != p.warmth ||
                    st.transientAttackStrength != p.transientAttack ||
                    st.surroundRotationSpeed != p.rotationSpeed ||
                    st.loudnessGainMb != p.loudness ||
                    st.reverbMode != p.reverb ||
                    (p.reverb != ReverbMode.NONE && st.reverbWetMix != p.reverbWet)
            }
        }
    }

    /**
     * 声场调音统一状态更新器：
     * 严格遵守「声场调音只修饰当前所选音效，绝不篡改当前音效名称或源类型」的职责边界。
     */
    internal fun updateSoundFieldState(transform: (AudioEffectState) -> AudioEffectState) {
        _state.update { cur ->
            val activated = if (!cur.isEnabled || cur.currentPreset == EffectPreset.OFF) {
                val restoredSource = if (cur.activeOfficialEffect != null && lastActiveSourceTypeBeforeDisable == SoundEffectSourceType.OFFICIAL_ONLINE) {
                    SoundEffectSourceType.OFFICIAL_ONLINE
                } else if (cur.activeCustomEffectId != null && lastActiveSourceTypeBeforeDisable == SoundEffectSourceType.CUSTOM_EQ) {
                    SoundEffectSourceType.CUSTOM_EQ
                } else {
                    SoundEffectSourceType.BUILTIN_PRESET
                }
                val restoredPreset = when (restoredSource) {
                    SoundEffectSourceType.OFFICIAL_ONLINE, SoundEffectSourceType.CUSTOM_EQ -> EffectPreset.CUSTOM
                    SoundEffectSourceType.BUILTIN_PRESET -> resolveActivePresetWhenTuning(cur.currentPreset)
                }
                cur.copy(
                    isEnabled = true,
                    currentPreset = restoredPreset,
                    activeSourceType = restoredSource,
                    isAbBypassActive = false
                )
            } else {
                cur.copy(isEnabled = true, isAbBypassActive = false)
            }
            val next = transform(activated)
            next.copy(isSoundFieldModified = computeSoundFieldModified(next))
        }
        applyCurrentState()
        saveToPrefs()
    }

    /**
     * 一键还原「声场调音」至当前所选音效的出厂基准，绝不丢失当前官方 `.irs`、内置预设或自制均衡曲线！
     */
    fun resetSoundFieldToCurrentBaseline() {
        _state.update { cur ->
            when (cur.activeSourceType) {
                SoundEffectSourceType.OFFICIAL_ONLINE -> {
                    val vpf = activeOfficialVpfBaseline
                    if (vpf != null && activeImpulseResponse == null) {
                        cur.copy(
                            irsWetMix = DEFAULT_IRS_WET_MIX,
                            bassBoostStrength = vpf.bassBoostStrength,
                            bassPunchStrength = (vpf.bassBoostStrength * 0.45f).roundToInt().coerceIn(0, 500),
                            bassCutoffHz = vpf.bassCutoffHz,
                            virtualizerStrength = vpf.virtualizerStrength,
                            soundstageDepthStrength = vpf.soundstageDepthStrength,
                            crossfeedStrength = 0,
                            vocalClarityStrength = vpf.vocalClarityStrength,
                            deEsserStrength = 180,
                            trebleAirStrength = 0,
                            analogWarmthStrength = 0,
                            transientAttackStrength = 0,
                            surroundRotationSpeed = 0,
                            loudnessGainMb = 0,
                            reverbMode = vpf.reverbMode,
                            reverbWetMix = vpf.reverbWetMix,
                            reverbPreDelayMs = 18,
                            reverbDamping = 320,
                            equalLoudnessCompensation = false,
                            isSoundFieldModified = false,
                            isAbBypassActive = false
                        )
                    } else {
                        cur.copy(
                            irsWetMix = DEFAULT_IRS_WET_MIX,
                            bassBoostStrength = 0,
                            bassPunchStrength = 0,
                            bassCutoffHz = 60,
                            virtualizerStrength = 0,
                            soundstageDepthStrength = 0,
                            crossfeedStrength = 0,
                            vocalClarityStrength = 0,
                            deEsserStrength = 150,
                            trebleAirStrength = 0,
                            analogWarmthStrength = 0,
                            transientAttackStrength = 0,
                            surroundRotationSpeed = 0,
                            loudnessGainMb = 0,
                            reverbMode = ReverbMode.NONE,
                            reverbWetMix = 0,
                            reverbPreDelayMs = 15,
                            reverbDamping = 300,
                            equalLoudnessCompensation = false,
                            isSoundFieldModified = false,
                            isAbBypassActive = false
                        )
                    }
                }
                SoundEffectSourceType.CUSTOM_EQ -> {
                    cur.copy(
                        bassBoostStrength = 0,
                        bassPunchStrength = 0,
                        bassCutoffHz = 60,
                        virtualizerStrength = 0,
                        soundstageDepthStrength = 0,
                        crossfeedStrength = 0,
                        vocalClarityStrength = 0,
                        deEsserStrength = 150,
                        trebleAirStrength = 0,
                        analogWarmthStrength = 0,
                        transientAttackStrength = 0,
                        surroundRotationSpeed = 0,
                        loudnessGainMb = 0,
                        reverbMode = ReverbMode.NONE,
                        reverbWetMix = 0,
                        reverbPreDelayMs = 15,
                        reverbDamping = 300,
                        equalLoudnessCompensation = false,
                        isSoundFieldModified = false,
                        isAbBypassActive = false
                    )
                }
                SoundEffectSourceType.BUILTIN_PRESET -> {
                    if (cur.currentPreset == EffectPreset.OFF || cur.currentPreset == EffectPreset.CUSTOM) {
                        cur.copy(
                            bassBoostStrength = 0,
                            bassPunchStrength = 0,
                            bassCutoffHz = 60,
                            virtualizerStrength = 0,
                            soundstageDepthStrength = 0,
                            crossfeedStrength = 0,
                            vocalClarityStrength = 0,
                            deEsserStrength = 150,
                            trebleAirStrength = 0,
                            analogWarmthStrength = 0,
                            transientAttackStrength = 0,
                            surroundRotationSpeed = 0,
                            loudnessGainMb = 0,
                            reverbMode = ReverbMode.NONE,
                            reverbWetMix = 0,
                            reverbPreDelayMs = 15,
                            reverbDamping = 300,
                            equalLoudnessCompensation = false,
                            isSoundFieldModified = false,
                            isAbBypassActive = false
                        )
                    } else {
                        val p = profileForPresetImpl(cur.currentPreset, cur)
                        cur.copy(
                            bassBoostStrength = p.bass,
                            bassPunchStrength = p.punch,
                            bassCutoffHz = p.cutoffHz,
                            virtualizerStrength = p.virt,
                            soundstageDepthStrength = p.depth,
                            crossfeedStrength = p.crossfeed,
                            vocalClarityStrength = p.clarity,
                            deEsserStrength = p.deEsser,
                            trebleAirStrength = p.air,
                            analogWarmthStrength = p.warmth,
                            transientAttackStrength = p.transientAttack,
                            surroundRotationSpeed = p.rotationSpeed,
                            loudnessGainMb = p.loudness,
                            reverbMode = p.reverb,
                            reverbWetMix = p.reverbWet,
                            reverbPreDelayMs = p.reverbPreDelay,
                            reverbDamping = p.reverbDamp,
                            equalLoudnessCompensation = false,
                            isSoundFieldModified = false,
                            isAbBypassActive = false
                        )
                    }
                }
            }
        }
        applyCurrentState()
        saveToPrefs(immediate = true)
    }

    /**
     * 命名保存当前参数均衡曲线为「我的自制音效」（同步出现在「音效中心 → 我的」并兼容旧版 A/B/C 槽位）
     */
    fun saveNamedCustomEffect(name: String, overwriteId: String? = null): SavedCustomSoundEffect {
        val trimmed = name.trim().take(24)
        var savedItem: SavedCustomSoundEffect? = null
        cancelPendingOfficialAssetLoad(clearLoadingUi = false)
        clearActiveImpulseResponseInternal()
        lastActivePresetBeforeDisable = EffectPreset.CUSTOM
        lastActiveSourceTypeBeforeDisable = SoundEffectSourceType.CUSTOM_EQ
        _state.update { cur ->
            val targetId = overwriteId?.takeIf { id -> cur.savedCustomEffects.any { it.id == id } }
                ?: "custom_${UUID.randomUUID().toString().take(8)}"
            val resolvedName = trimmed.ifBlank { "我的自制音效 ${cur.savedCustomEffects.size + 1}" }
            val created = SavedCustomSoundEffect(
                id = targetId,
                name = resolvedName,
                tenBandLevels = cur.tenBandLevels.let { if (it.size == 10) it else List(10) { 0 } },
                tenBandQFactors = cur.tenBandQFactors.let { if (it.size == 10) it else DEFAULT_TEN_BAND_Q },
                tenBandCenterHz = cur.tenBandCenterHz.let { if (it.size == 10) it else DEFAULT_TEN_BAND_HZ },
                tenBandFilterTypes = cur.tenBandFilterTypes.let { if (it.size == 10) it else DEFAULT_TEN_BAND_TYPES },
                preampGainDb = if (cur.preampGainDb.isFinite()) cur.preampGainDb.coerceIn(-12f, 12f) else 0f,
                highPassHz = cur.highPassCutoffHz,
                lowPassHz = cur.lowPassCutoffHz,
                updatedAtMs = System.currentTimeMillis()
            )
            savedItem = created
            val updatedList = (listOf(created) + cur.savedCustomEffects.filterNot { it.id == targetId })
                .take(MAX_SAVED_CUSTOM_EFFECTS)
            cur.copy(
                isEnabled = true,
                currentPreset = EffectPreset.CUSTOM,
                activeSourceType = SoundEffectSourceType.CUSTOM_EQ,
                activeOfficialEffect = null,
                activeCustomEffectId = created.id,
                loadingOfficialAssetId = null,
                activeIrsLoadedEffectId = "",
                savedCustomEffects = updatedList,
                customPeqSlots = syncLegacySlotsFromSavedEffects(updatedList, cur.customPeqSlots)
            )
        }
        applyCurrentState()
        saveToPrefs(immediate = true)
        return savedItem!!
    }

    fun loadSavedCustomEffect(id: String): Boolean {
        val target = _state.value.savedCustomEffects.firstOrNull { it.id == id } ?: return false
        cancelPendingOfficialAssetLoad(clearLoadingUi = false)
        clearActiveImpulseResponseInternal()
        lastActivePresetBeforeDisable = EffectPreset.CUSTOM
        lastActiveSourceTypeBeforeDisable = SoundEffectSourceType.CUSTOM_EQ
        hasPreservedStateBeforeDisable = false
        val mappedFive = compressTenToFiveBands(target.tenBandLevels)
        _state.update { cur ->
            cur.copy(
                isEnabled = true,
                currentPreset = EffectPreset.CUSTOM,
                activeSourceType = SoundEffectSourceType.CUSTOM_EQ,
                activeOfficialEffect = null,
                activeCustomEffectId = target.id,
                loadingOfficialAssetId = null,
                activeIrsLoadedEffectId = "",
                isAbBypassActive = false,
                isSoundFieldModified = false,
                bassBoostStrength = 0,
                bassPunchStrength = 0,
                bassCutoffHz = 60,
                virtualizerStrength = 0,
                soundstageDepthStrength = 0,
                crossfeedStrength = 0,
                vocalClarityStrength = 0,
                deEsserStrength = 150,
                trebleAirStrength = 0,
                analogWarmthStrength = 0,
                transientAttackStrength = 0,
                surroundRotationSpeed = 0,
                loudnessGainMb = 0,
                reverbMode = ReverbMode.NONE,
                reverbWetMix = 0,
                reverbPreDelayMs = 15,
                reverbDamping = 300,
                bandLevels = mappedFive,
                tenBandLevels = target.tenBandLevels,
                tenBandQFactors = target.tenBandQFactors,
                tenBandCenterHz = target.tenBandCenterHz,
                tenBandFilterTypes = target.tenBandFilterTypes,
                preampGainDb = if (target.preampGainDb.isFinite()) target.preampGainDb.coerceIn(-12f, 12f) else 0f,
                highPassCutoffHz = target.highPassHz,
                lowPassCutoffHz = target.lowPassHz
            )
        }
        applyCurrentState()
        saveToPrefs(immediate = true)
        return true
    }

    fun renameSavedCustomEffect(id: String, newName: String): Boolean {
        val clean = newName.trim().take(24)
        if (clean.isBlank()) return false
        var updated = false
        _state.update { cur ->
            if (cur.savedCustomEffects.none { it.id == id }) return@update cur
            updated = true
            val nextList = cur.savedCustomEffects.map {
                if (it.id == id) it.copy(name = clean, updatedAtMs = System.currentTimeMillis()) else it
            }
            cur.copy(
                savedCustomEffects = nextList,
                customPeqSlots = syncLegacySlotsFromSavedEffects(nextList, cur.customPeqSlots)
            )
        }
        if (updated) saveToPrefs(immediate = true)
        return updated
    }

    fun deleteSavedCustomEffect(id: String): Boolean {
        var existed = false
        _state.update { cur ->
            existed = cur.savedCustomEffects.any { it.id == id }
            if (!existed) return@update cur
            val nextList = cur.savedCustomEffects.filterNot { it.id == id }
            cur.copy(
                activeCustomEffectId = if (cur.activeCustomEffectId == id) null else cur.activeCustomEffectId,
                savedCustomEffects = nextList,
                customPeqSlots = syncLegacySlotsFromSavedEffects(nextList, cur.customPeqSlots)
            )
        }
        if (existed) saveToPrefs(immediate = true)
        return existed
    }

    internal fun syncLegacySlotsFromSavedEffects(
        saved: List<SavedCustomSoundEffect>,
        existingSlots: List<CustomPeqSlot>
    ): List<CustomPeqSlot> {
        if (saved.isEmpty()) return existingSlots
        return saved.take(3).mapIndexed { index, item ->
            CustomPeqSlot(
                slotIndex = index,
                name = item.name,
                tenBandLevels = item.tenBandLevels,
                tenBandQFactors = item.tenBandQFactors,
                tenBandCenterHz = item.tenBandCenterHz,
                tenBandFilterTypes = item.tenBandFilterTypes,
                preampGainDb = item.preampGainDb,
                highPassHz = item.highPassHz,
                lowPassHz = item.lowPassHz
            )
        }
    }

    fun attachSession(sessionId: Int) {
        if (sessionId <= 0) return
        if (sessionId != currentSessionId) {
            releaseEffects()
            currentSessionId = sessionId
        }
        applyCurrentState()
    }

    internal fun defaultBandsForPreset(preset: EffectPreset): List<Int> = defaultBandsForPresetImpl(preset)
    internal fun defaultTenBandsForPreset(preset: EffectPreset): List<Int> = defaultTenBandsForPresetImpl(preset)
    internal fun expandFiveToTenBands(fiveBands: List<Int>): List<Int> = expandFiveToTenBandsImpl(fiveBands)
    internal fun compressTenToFiveBands(tenBands: List<Int>): List<Int> = compressTenToFiveBandsImpl(tenBands)
    internal fun serializeBands(bands: List<Int>): String = serializeBandsImpl(bands)
    internal fun parseBandsString(raw: String?, fallbackPreset: EffectPreset = EffectPreset.OFF): List<Int> = parseBandsStringImpl(raw, fallbackPreset)
    internal fun profileForPreset(preset: EffectPreset): PresetDetailedProfile = profileForPresetImpl(preset, _state.value)

    fun computeEffectiveTenBandsMb(state: AudioEffectState): List<Int> =
        computeEffectiveTenBandsMbImpl(state)

    fun evaluatePeqMagnitudesBatch(
        freqsHz: DoubleArray,
        state: AudioEffectState,
        sampleRate: Double = 48000.0,
        outDb: FloatArray = FloatArray(freqsHz.size)
    ): FloatArray = evaluatePeqMagnitudesBatchImpl(freqsHz, state, sampleRate, outDb)

    fun evaluatePeqMagnitudeDbAtFrequency(
        freqHz: Double,
        state: AudioEffectState,
        sampleRate: Double = 48000.0
    ): Float = evaluatePeqMagnitudeDbAtFrequencyImpl(freqHz, state, sampleRate)

    internal fun resolveActivePresetWhenTuning(current: EffectPreset): EffectPreset =
        if (current == EffectPreset.OFF) EffectPreset.CUSTOM else current

    fun setEnabled(enabled: Boolean) {
        if (!enabled) {
            // 关闭总开关立即取消任何在途官方下载并释放驻留的 ~4.7MB 脉冲响应与预计算频谱（再次开启可从 20MB 磁盘 LRU 瞬时重载）
            cancelPendingOfficialAssetLoad(clearLoadingUi = false)
            clearActiveImpulseResponseInternal()
            _state.update { cur ->
                if (cur.isEnabled && (cur.currentPreset != EffectPreset.OFF || cur.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE)) {
                    lastActivePresetBeforeDisable = if (cur.currentPreset != EffectPreset.OFF) cur.currentPreset else EffectPreset.CUSTOM
                    lastActiveSourceTypeBeforeDisable = cur.activeSourceType
                    hasPreservedStateBeforeDisable = true
                }
                cur.copy(
                    isEnabled = false,
                    currentPreset = EffectPreset.OFF,
                    isAbBypassActive = false,
                    loadingOfficialAssetId = null,
                    activeIrsLoadedEffectId = ""
                )
            }
            applyCurrentState()
            saveToPrefs(immediate = true)
            return
        }
        var presetToApply: EffectPreset? = null
        var officialToReload: OfficialSoundEffectItem? = null
        _state.update { cur ->
            presetToApply = null
            officialToReload = null
            if (cur.activeOfficialEffect != null && lastActiveSourceTypeBeforeDisable == SoundEffectSourceType.OFFICIAL_ONLINE) {
                hasPreservedStateBeforeDisable = false
                if (activeImpulseResponse == null && activeOfficialVpfBaseline == null) {
                    officialToReload = cur.activeOfficialEffect
                }
                cur.copy(
                    isEnabled = true,
                    currentPreset = EffectPreset.CUSTOM,
                    activeSourceType = SoundEffectSourceType.OFFICIAL_ONLINE,
                    isAbBypassActive = false
                )
            } else {
                val targetPreset = when {
                    cur.currentPreset != EffectPreset.OFF -> cur.currentPreset
                    lastActivePresetBeforeDisable != EffectPreset.OFF -> lastActivePresetBeforeDisable
                    else -> EffectPreset.VIPER_3D
                }
                if (targetPreset == EffectPreset.CUSTOM || (cur.currentPreset == EffectPreset.OFF && hasPreservedStateBeforeDisable)) {
                    // 保护用户自定义 PEQ 与命名预设上的声场微调参数，关闭再开启总开关时不调用 setPreset 覆写任何微调
                    hasPreservedStateBeforeDisable = false
                    cur.copy(
                        isEnabled = true,
                        currentPreset = targetPreset,
                        activeSourceType = if (lastActiveSourceTypeBeforeDisable == SoundEffectSourceType.CUSTOM_EQ) {
                            SoundEffectSourceType.CUSTOM_EQ
                        } else cur.activeSourceType,
                        isAbBypassActive = false
                    )
                } else if (cur.currentPreset == EffectPreset.OFF) {
                    presetToApply = targetPreset
                    cur
                } else {
                    cur.copy(isEnabled = true, currentPreset = targetPreset, isAbBypassActive = false)
                }
            }
        }
        val delegateOfficial = officialToReload
        val delegatePreset = presetToApply
        if (delegateOfficial != null) {
            selectOfficialEffect(appContext, delegateOfficial)
        } else if (delegatePreset != null) {
            setPreset(delegatePreset)
        } else {
            applyCurrentState()
            saveToPrefs(immediate = true)
        }
    }

    fun setPreset(preset: EffectPreset) {
        cancelPendingOfficialAssetLoad(clearLoadingUi = false)
        clearActiveImpulseResponseInternal()
        if (preset != EffectPreset.OFF) {
            lastActivePresetBeforeDisable = preset
            lastActiveSourceTypeBeforeDisable = if (preset == EffectPreset.CUSTOM) {
                SoundEffectSourceType.CUSTOM_EQ
            } else {
                SoundEffectSourceType.BUILTIN_PRESET
            }
            hasPreservedStateBeforeDisable = false
        } else {
            hasPreservedStateBeforeDisable = false
        }
        _state.update { cur ->
            val p = profileForPresetImpl(preset, cur)
            cur.copy(
                isEnabled = preset != EffectPreset.OFF,
                currentPreset = preset,
                activeSourceType = if (preset == EffectPreset.CUSTOM) SoundEffectSourceType.CUSTOM_EQ else SoundEffectSourceType.BUILTIN_PRESET,
                activeOfficialEffect = null,
                activeCustomEffectId = if (preset == EffectPreset.CUSTOM) cur.activeCustomEffectId else null,
                isSoundFieldModified = false,
                loadingOfficialAssetId = null,
                officialAssetError = null,
                activeIrsLoadedEffectId = "",
                isAbBypassActive = false,
                bassBoostStrength = p.bass,
                bassPunchStrength = p.punch,
                bassCutoffHz = p.cutoffHz,
                virtualizerStrength = p.virt,
                soundstageDepthStrength = p.depth,
                crossfeedStrength = p.crossfeed,
                vocalClarityStrength = p.clarity,
                deEsserStrength = p.deEsser,
                trebleAirStrength = p.air,
                analogWarmthStrength = p.warmth,
                transientAttackStrength = p.transientAttack,
                surroundRotationSpeed = p.rotationSpeed,
                loudnessGainMb = p.loudness,
                reverbMode = p.reverb,
                reverbWetMix = p.reverbWet,
                reverbPreDelayMs = p.reverbPreDelay,
                reverbDamping = p.reverbDamp,
                bandLevels = p.bands,
                tenBandLevels = p.tenBands,
                tenBandQFactors = if (preset == EffectPreset.CUSTOM) cur.tenBandQFactors else DEFAULT_TEN_BAND_Q,
                tenBandCenterHz = if (preset == EffectPreset.CUSTOM) cur.tenBandCenterHz else DEFAULT_TEN_BAND_HZ,
                tenBandFilterTypes = if (preset == EffectPreset.CUSTOM) cur.tenBandFilterTypes else DEFAULT_TEN_BAND_TYPES
            )
        }
        applyCurrentState()
        saveToPrefs(immediate = true)
    }

    /**
     * 仅将 10 段参量均衡器 (PEQ) 与高/低通滤波器及前置增益归零，完全保留声场调音参数。
     */
    fun resetPeqOnly() {
        cancelPendingOfficialAssetLoad(clearLoadingUi = false)
        clearActiveImpulseResponseInternal()
        _state.update { cur ->
            val nextPreset = if (cur.isEnabled) EffectPreset.CUSTOM else cur.currentPreset
            if (nextPreset != EffectPreset.OFF) {
                lastActivePresetBeforeDisable = nextPreset
                lastActiveSourceTypeBeforeDisable = SoundEffectSourceType.CUSTOM_EQ
            }
            cur.copy(
                currentPreset = nextPreset,
                activeSourceType = if (cur.isEnabled) SoundEffectSourceType.CUSTOM_EQ else cur.activeSourceType,
                activeOfficialEffect = null,
                activeCustomEffectId = null,
                loadingOfficialAssetId = null,
                activeIrsLoadedEffectId = "",
                bandLevels = List(5) { 0 },
                tenBandLevels = List(10) { 0 },
                tenBandQFactors = DEFAULT_TEN_BAND_Q,
                tenBandCenterHz = DEFAULT_TEN_BAND_HZ,
                tenBandFilterTypes = DEFAULT_TEN_BAND_TYPES,
                highPassCutoffHz = 0,
                lowPassCutoffHz = 20000,
                preampGainDb = 0f,
                isAbBypassActive = false
            )
        }
        applyCurrentState()
        saveToPrefs(immediate = true)
    }

    fun resetCurrentPresetToDefault() {
        val currentState = _state.value
        if (currentState.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE) {
            resetSoundFieldToCurrentBaseline()
            return
        }
        var current = EffectPreset.OFF
        _state.update { cur ->
            current = cur.currentPreset
            cur.copy(
                tenBandQFactors = DEFAULT_TEN_BAND_Q,
                tenBandCenterHz = DEFAULT_TEN_BAND_HZ,
                tenBandFilterTypes = DEFAULT_TEN_BAND_TYPES,
                highPassCutoffHz = 0,
                lowPassCutoffHz = 20000,
                preampGainDb = 0f,
                isAbBypassActive = false
            )
        }
        if (current != EffectPreset.CUSTOM && current != EffectPreset.OFF) {
            setPreset(current)
        } else {
            setPreset(EffectPreset.FLAT)
        }
    }

    internal fun prepareSwitchToCustomEqWorkshop() {
        cancelPendingOfficialAssetLoad(clearLoadingUi = false)
        clearActiveImpulseResponseInternal()
        lastActivePresetBeforeDisable = EffectPreset.CUSTOM
        lastActiveSourceTypeBeforeDisable = SoundEffectSourceType.CUSTOM_EQ
    }

    internal fun switchToCustomEqWorkshop(cur: AudioEffectState): AudioEffectState {
        val keepCustomId = cur.activeSourceType == SoundEffectSourceType.CUSTOM_EQ
        return cur.copy(
            isEnabled = true,
            currentPreset = EffectPreset.CUSTOM,
            activeSourceType = SoundEffectSourceType.CUSTOM_EQ,
            activeOfficialEffect = null,
            activeCustomEffectId = if (keepCustomId) cur.activeCustomEffectId else null,
            loadingOfficialAssetId = null,
            activeIrsLoadedEffectId = "",
            isAbBypassActive = false
        )
    }

    fun setTenBandLevel(tenBandIndex: Int, levelMb: Int) {
        if (tenBandIndex !in 0 until 10) return
        val clamped = levelMb.coerceIn(-1000, 1000)
        prepareSwitchToCustomEqWorkshop()
        _state.update { cur ->
            val currentTen = cur.tenBandLevels.toMutableList().let {
                if (it.size == 10) it else defaultTenBandsForPreset(cur.currentPreset).toMutableList()
            }
            currentTen[tenBandIndex] = clamped
            val mappedFive = compressTenToFiveBands(currentTen)
            switchToCustomEqWorkshop(cur).copy(
                selectedPeqBandIndex = tenBandIndex,
                bandLevels = mappedFive,
                tenBandLevels = currentTen
            )
        }
        applyCurrentState()
        saveToPrefs()
    }

    fun setSelectedPeqBandIndex(index: Int) {
        val idx = index.coerceIn(0, 9)
        _state.update { it.copy(selectedPeqBandIndex = idx) }
    }

    fun setTenBandQFactor(bandIndex: Int, qFactor: Float) {
        if (bandIndex !in 0 until 10) return
        val safeQ = if (qFactor.isFinite()) qFactor.coerceIn(0.30f, 8.00f) else 1.20f
        val quantizedQ = ((safeQ * 20f).toInt() / 20f).coerceIn(0.30f, 8.00f)
        prepareSwitchToCustomEqWorkshop()
        _state.update { cur ->
            val qs = cur.tenBandQFactors.toMutableList().let {
                if (it.size == 10) it else DEFAULT_TEN_BAND_Q.toMutableList()
            }
            qs[bandIndex] = quantizedQ
            switchToCustomEqWorkshop(cur).copy(
                selectedPeqBandIndex = bandIndex,
                tenBandQFactors = qs
            )
        }
        applyCurrentState()
        saveToPrefs()
    }

    fun setTenBandCenterFrequency(bandIndex: Int, freqHz: Float) {
        if (bandIndex !in 0 until 10) return
        val defaultFc = DEFAULT_TEN_BAND_HZ[bandIndex]
        val minFc = (defaultFc * 0.55f).coerceAtLeast(20f)
        val maxFc = (defaultFc * 1.80f).coerceAtMost(20000f)
        val safeFc = if (freqHz.isFinite()) freqHz.coerceIn(minFc, maxFc) else defaultFc
        prepareSwitchToCustomEqWorkshop()
        _state.update { cur ->
            val freqs = cur.tenBandCenterHz.toMutableList().let {
                if (it.size == 10) it else DEFAULT_TEN_BAND_HZ.toMutableList()
            }
            freqs[bandIndex] = safeFc
            switchToCustomEqWorkshop(cur).copy(
                selectedPeqBandIndex = bandIndex,
                tenBandCenterHz = freqs
            )
        }
        applyCurrentState()
        saveToPrefs()
    }

    fun setTenBandFilterType(bandIndex: Int, filterType: PeqFilterType) {
        if (bandIndex !in 0 until 10) return
        prepareSwitchToCustomEqWorkshop()
        _state.update { cur ->
            val types = cur.tenBandFilterTypes.toMutableList().let {
                if (it.size == 10) it else DEFAULT_TEN_BAND_TYPES.toMutableList()
            }
            types[bandIndex] = filterType
            switchToCustomEqWorkshop(cur).copy(
                selectedPeqBandIndex = bandIndex,
                tenBandFilterTypes = types
            )
        }
        applyCurrentState()
        saveToPrefs()
    }

    fun setHighPassCutoffHz(cutoffHz: Int) {
        val hz = if (cutoffHz < 20) 0 else cutoffHz.coerceIn(20, 120)
        _state.update { cur ->
            cur.copy(
                isEnabled = true,
                currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
                highPassCutoffHz = hz
            )
        }
        applyCurrentState()
        saveToPrefs()
    }

    fun setLowPassCutoffHz(cutoffHz: Int) {
        val hz = cutoffHz.coerceIn(8000, 20000)
        _state.update { cur ->
            cur.copy(
                isEnabled = true,
                currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
                lowPassCutoffHz = hz
            )
        }
        applyCurrentState()
        saveToPrefs()
    }

    fun setAbBypassActive(bypass: Boolean) {
        _state.update { it.copy(isAbBypassActive = bypass) }
        bumpDspConfigVersion()
    }

    fun applyAudiophileTargetCurve(target: AudiophileTargetCurve) {
        val mappedFive = compressTenToFiveBands(target.tenBandMb)
        prepareSwitchToCustomEqWorkshop()
        _state.update { cur ->
            switchToCustomEqWorkshop(cur).copy(
                bandLevels = mappedFive,
                tenBandLevels = target.tenBandMb,
                tenBandQFactors = target.tenBandQ,
                tenBandCenterHz = DEFAULT_TEN_BAND_HZ,
                tenBandFilterTypes = target.tenBandTypes
            )
        }
        applyCurrentState()
        saveToPrefs()
    }

    fun saveCustomPeqSlot(slotIndex: Int, customName: String = "自定义调音 ${('A' + slotIndex.coerceIn(0, 2))}") {
        val idx = slotIndex.coerceIn(0, 2)
        val resolvedName = customName.ifBlank { "自定义调音 ${('A' + idx)}" }
        val legacyId = "legacy_slot_$idx"
        _state.update { cur ->
            val newSlot = CustomPeqSlot(
                slotIndex = idx,
                name = resolvedName,
                tenBandLevels = cur.tenBandLevels,
                tenBandQFactors = cur.tenBandQFactors,
                tenBandCenterHz = cur.tenBandCenterHz,
                tenBandFilterTypes = cur.tenBandFilterTypes,
                preampGainDb = if (cur.preampGainDb.isFinite()) cur.preampGainDb.coerceIn(-12f, 12f) else 0f,
                highPassHz = cur.highPassCutoffHz,
                lowPassHz = cur.lowPassCutoffHz
            )
            val updatedSlots = cur.customPeqSlots.filterNot { it.slotIndex == idx }.plus(newSlot).sortedBy { it.slotIndex }
            val mirroredCustom = SavedCustomSoundEffect(
                id = legacyId,
                name = resolvedName,
                tenBandLevels = newSlot.tenBandLevels,
                tenBandQFactors = newSlot.tenBandQFactors,
                tenBandCenterHz = newSlot.tenBandCenterHz,
                tenBandFilterTypes = newSlot.tenBandFilterTypes,
                preampGainDb = newSlot.preampGainDb,
                highPassHz = newSlot.highPassHz,
                lowPassHz = newSlot.lowPassHz,
                updatedAtMs = System.currentTimeMillis()
            )
            val updatedSaved = (listOf(mirroredCustom) + cur.savedCustomEffects.filterNot { it.id == legacyId })
                .take(MAX_SAVED_CUSTOM_EFFECTS)
            cur.copy(customPeqSlots = updatedSlots, savedCustomEffects = updatedSaved)
        }
        saveToPrefs(immediate = true)
    }

    fun loadCustomPeqSlot(slotIndex: Int): Boolean {
        var loaded = false
        cancelPendingOfficialAssetLoad(clearLoadingUi = false)
        clearActiveImpulseResponseInternal()
        _state.update { cur ->
            val slot = cur.customPeqSlots.firstOrNull { it.slotIndex == slotIndex }
            if (slot == null) {
                loaded = false
                cur
            } else {
                loaded = true
                lastActivePresetBeforeDisable = EffectPreset.CUSTOM
                lastActiveSourceTypeBeforeDisable = SoundEffectSourceType.CUSTOM_EQ
                val mappedFive = compressTenToFiveBands(slot.tenBandLevels)
                cur.copy(
                    isEnabled = true,
                    currentPreset = EffectPreset.CUSTOM,
                    activeSourceType = SoundEffectSourceType.CUSTOM_EQ,
                    activeOfficialEffect = null,
                    activeCustomEffectId = "legacy_slot_$slotIndex",
                    loadingOfficialAssetId = null,
                    activeIrsLoadedEffectId = "",
                    isAbBypassActive = false,
                    bandLevels = mappedFive,
                    tenBandLevels = slot.tenBandLevels,
                    tenBandQFactors = slot.tenBandQFactors,
                    tenBandCenterHz = slot.tenBandCenterHz,
                    tenBandFilterTypes = slot.tenBandFilterTypes,
                    preampGainDb = if (slot.preampGainDb.isFinite()) slot.preampGainDb.coerceIn(-12f, 12f) else 0f,
                    highPassCutoffHz = slot.highPassHz,
                    lowPassCutoffHz = slot.lowPassHz
                )
            }
        }
        if (!loaded) return false
        applyCurrentState()
        saveToPrefs(immediate = true)
        return true
    }

    /**
     * 删除/重置指定自定义参量均衡记忆槽位 (0..2 对应槽位 A/B/C)
     */
    fun deleteCustomPeqSlot(slotIndex: Int): Boolean {
        val idx = slotIndex.coerceIn(0, 2)
        val legacyId = "legacy_slot_$idx"
        var existed = false
        _state.update { cur ->
            existed = cur.customPeqSlots.any { it.slotIndex == idx }
            val updated = cur.customPeqSlots.filterNot { it.slotIndex == idx }
            val updatedSaved = cur.savedCustomEffects.filterNot { it.id == legacyId }
            cur.copy(
                customPeqSlots = updated,
                savedCustomEffects = updatedSaved,
                activeCustomEffectId = if (cur.activeCustomEffectId == legacyId) null else cur.activeCustomEffectId
            )
        }
        prefs?.edit()?.remove("peq_custom_slot_$idx")?.apply()
        saveToPrefs(immediate = true)
        return existed
    }

    /**
     * 一键清空全部自定义参量均衡记忆槽位 (A/B/C) 及已存自制音效
     */
    fun clearAllCustomPeqSlots() {
        _state.update {
            it.copy(
                customPeqSlots = emptyList(),
                savedCustomEffects = emptyList(),
                activeCustomEffectId = null
            )
        }
        prefs?.edit()
            ?.remove("peq_custom_slot_0")
            ?.remove("peq_custom_slot_1")
            ?.remove("peq_custom_slot_2")
            ?.remove("saved_custom_effects_v4")
            ?.apply()
        saveToPrefs(immediate = true)
    }

    fun setBassBoostStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        updateSoundFieldState { cur -> cur.copy(bassBoostStrength = s) }
    }

    fun setBassPunchStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        updateSoundFieldState { cur -> cur.copy(bassPunchStrength = s) }
    }

    fun setBassCutoffHz(cutoffHz: Int) {
        val c = cutoffHz.coerceIn(40, 120)
        updateSoundFieldState { cur -> cur.copy(bassCutoffHz = c) }
    }

    fun setVirtualizerStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        updateSoundFieldState { cur -> cur.copy(virtualizerStrength = s) }
    }

    fun setSoundstageDepthStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        updateSoundFieldState { cur -> cur.copy(soundstageDepthStrength = s) }
    }

    fun setCrossfeedStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        updateSoundFieldState { cur -> cur.copy(crossfeedStrength = s) }
    }

    fun setVocalClarityStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        updateSoundFieldState { cur -> cur.copy(vocalClarityStrength = s) }
    }

    fun setDeEsserStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        updateSoundFieldState { cur -> cur.copy(deEsserStrength = s) }
    }

    fun setTrebleAirStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        updateSoundFieldState { cur -> cur.copy(trebleAirStrength = s) }
    }

    fun setAnalogWarmthStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        updateSoundFieldState { cur -> cur.copy(analogWarmthStrength = s) }
    }

    fun setTransientAttackStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        updateSoundFieldState { cur -> cur.copy(transientAttackStrength = s) }
    }

    fun setSurroundRotationSpeed(speed: Int) {
        val s = speed.coerceIn(0, 100)
        updateSoundFieldState { cur -> cur.copy(surroundRotationSpeed = s) }
    }

    fun setLoudnessGain(gainMb: Int) {
        val g = gainMb.coerceIn(0, 1500)
        updateSoundFieldState { cur -> cur.copy(loudnessGainMb = g) }
    }

    fun setPreampGainDb(gainDb: Float) {
        val g = if (gainDb.isFinite()) gainDb.coerceIn(-12f, 12f) else 0f
        _state.update { cur ->
            cur.copy(
                isEnabled = true,
                currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
                preampGainDb = g
            )
        }
        applyCurrentState()
        saveToPrefs()
    }

    fun setChannelBalance(balance: Float) {
        val b = if (balance.isFinite()) balance.coerceIn(-1f, 1f) else 0f
        _state.update { it.copy(channelBalance = b) }
        bumpDspConfigVersion()
        saveToPrefs()
    }

    fun setAntiClippingEnabled(enabled: Boolean) {
        _state.update { it.copy(antiClippingEnabled = enabled) }
        applyCurrentState()
        saveToPrefs()
    }

    fun setEqualLoudnessCompensation(enabled: Boolean) {
        _state.update { it.copy(equalLoudnessCompensation = enabled) }
        applyCurrentState()
        saveToPrefs()
    }

    fun setVolumeNormalizationEnabled(enabled: Boolean) {
        volumeNormModifiedBeforeInit = true
        _state.update { it.copy(volumeNormalizationEnabled = enabled) }
        bumpDspConfigVersion()
        saveToPrefs()
    }

    /**
     * 车载会话期间临时启用跨曲目智能响度均衡（不覆写用户日常 SharedPreferences 配置，下车自动由快照还原）
     */
    internal fun setVolumeNormalizationTransientForCar(enabled: Boolean) {
        var changed = false
        _state.update { cur ->
            if (cur.volumeNormalizationEnabled != enabled) {
                changed = true
                cur.copy(volumeNormalizationEnabled = enabled)
            } else {
                changed = false
                cur
            }
        }
        if (changed) {
            bumpDspConfigVersion()
        }
    }

    fun applyCarCabinOverlay(overlay: CarCabinDspOverlay) {
        carCabinOverlay = overlay
        bumpDspConfigVersion()
    }

    fun clearCarCabinOverlay() {
        if (carCabinOverlay.active || carCabinOverlay.mode != CarCabinAcousticMode.DIRECT_BYPASS) {
            carCabinOverlay = CarCabinDspOverlay.Disabled
            bumpDspConfigVersion()
        }
    }

    internal fun resetForTest() {
        cancelPendingOfficialAssetLoad(clearLoadingUi = false)
        communityLoadJob?.cancel()
        communityLoadJob = null
        clearActiveImpulseResponseInternal()
        currentConvolverFdlCapacityBins = 0
        dualDeckCrossfadeActiveHint = false
        carCabinOverlay = CarCabinDspOverlay.Disabled
        usbExclusiveHardwareBypass = false
        volumeNormModifiedBeforeInit = false
        lastActivePresetBeforeDisable = EffectPreset.VIPER_3D
        lastActiveSourceTypeBeforeDisable = SoundEffectSourceType.BUILTIN_PRESET
        hasPreservedStateBeforeDisable = false
        _state.update { AudioEffectState() }
        bumpDspConfigVersion()
    }

    fun restoreFromEverydaySnapshot(snapshot: PreCarEverydaySnapshot) =
        restoreFromEverydaySnapshotImpl(snapshot)

    fun setReverbMode(mode: ReverbMode) {
        val defaultWet = if (mode == ReverbMode.NONE) 0 else (mode.wetMix * 1000f).toInt().coerceIn(120, 480)
        updateSoundFieldState { cur ->
            cur.copy(
                reverbMode = mode,
                reverbWetMix = if (cur.reverbWetMix == 0 && mode != ReverbMode.NONE) defaultWet else cur.reverbWetMix
            )
        }
    }

    fun setReverbWetMix(wetPermille: Int) {
        val w = wetPermille.coerceIn(0, 1000)
        updateSoundFieldState { cur -> cur.copy(reverbWetMix = w) }
    }

    fun setReverbPreDelayMs(preDelayMs: Int) {
        val pd = preDelayMs.coerceIn(0, 80)
        updateSoundFieldState { cur -> cur.copy(reverbPreDelayMs = pd) }
    }

    fun setReverbDamping(dampingPermille: Int) {
        val d = dampingPermille.coerceIn(0, 1000)
        updateSoundFieldState { cur -> cur.copy(reverbDamping = d) }
    }

    internal fun applyCurrentState() {
        bumpDspConfigVersion()
        val s = _state.value
        if (!s.isEnabled || s.currentPreset == EffectPreset.OFF) {
            releaseEffects()
            return
        }
        releaseEffects()
    }

    internal fun releaseEffects() {
        val hadLegacySystemEffects = equalizer != null ||
            bassBoost != null ||
            virtualizer != null ||
            loudnessEnhancer != null ||
            presetReverb != null
        runCatching {
            equalizer?.enabled = false
            equalizer?.release()
        }
        runCatching {
            bassBoost?.enabled = false
            bassBoost?.release()
        }
        runCatching {
            virtualizer?.enabled = false
            virtualizer?.release()
        }
        runCatching {
            loudnessEnhancer?.enabled = false
            loudnessEnhancer?.release()
        }
        runCatching {
            presetReverb?.enabled = false
            presetReverb?.release()
        }
        equalizer = null
        bassBoost = null
        virtualizer = null
        loudnessEnhancer = null
        presetReverb = null
        // 仅在实际释放过系统原生 AudioEffect 实例时才下发 AuxEffect 重置，避免冷启动 AudioSessionId 回调无意义扰动 DefaultAudioSink
        if (hadLegacySystemEffects) {
            onAuxEffectChanged?.invoke(0, 0f)
        }
    }

    internal fun sanitizeSavedCustomEffect(raw: SavedCustomSoundEffect?): SavedCustomSoundEffect? =
        sanitizeSavedCustomEffectImpl(raw)

    internal fun sanitizeOfficialEffectItem(raw: OfficialSoundEffectItem?): OfficialSoundEffectItem? =
        sanitizeOfficialEffectItemImpl(raw)
}
