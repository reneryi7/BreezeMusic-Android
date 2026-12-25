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
import kotlinx.coroutines.launch
import java.util.UUID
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
    private var prefs: SharedPreferences? = null
    @Volatile
    private var appContext: Context? = null
    private val gson = Gson()
    private var currentSessionId: Int = 0
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initLock = Any()

    @Volatile
    private var initializedFlag: Boolean = false

    private val _isInitialized = MutableStateFlow(false)
    val isInitialized = _isInitialized.asStateFlow()

    /**
     * 每次音效状态或详细调音参数修改时递增，供 `ConceptMasteringAudioProcessor` 在音频帧级别零延迟感知并重算 64-bit DSP 滤波器系数
     */
    val dspConfigVersion = AtomicLong(1L)

    /**
     * 官方 `.irs` / `.wav` 脉冲响应活跃资产快照（仅在 `activeSourceType == OFFICIAL_ONLINE` 且存在真实 `.irs` 时驻留内存）
     */
    @Volatile
    var activeImpulseResponse: ParsedImpulseResponse? = null
        private set

    @Volatile
    var activeImpulseResponseId: String = ""
        private set

    @Volatile
    internal var activePrecomputedIrSpectra: PrecomputedIrSpectra? = null
        private set

    @Volatile
    private var lastKnownOutputSampleRateHz: Int = 48_000

    @Volatile
    private var irPrecomputeJob: Job? = null

    @Volatile
    private var irPrecomputeInFlightKey: String = ""

    private val dspComputeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val irsAssetVersion = AtomicLong(0L)

    internal fun getPrecomputedIrSpectra(irId: String, sampleRateHz: Int): PrecomputedIrSpectra? {
        val sr = sampleRateHz.coerceIn(8_000, 384_000)
        lastKnownOutputSampleRateHz = sr
        val cur = activePrecomputedIrSpectra ?: return null
        return if (cur.irId == irId && cur.sampleRateHz == sr) cur else null
    }

    internal fun requestPrecomputeActiveIrForSampleRate(sampleRateHz: Int) {
        val sr = sampleRateHz.coerceIn(8_000, 384_000)
        lastKnownOutputSampleRateHz = sr
        val ir = activeImpulseResponse ?: return
        val irId = activeImpulseResponseId
        if (irId.isBlank()) return
        val existing = activePrecomputedIrSpectra
        if (existing != null && existing.irId == irId && existing.sampleRateHz == sr) return
        val reqKey = "${irId}_$sr"
        if (irPrecomputeInFlightKey == reqKey && irPrecomputeJob?.isActive == true) return
        irPrecomputeInFlightKey = reqKey
        irPrecomputeJob?.cancel()
        irPrecomputeJob = dspComputeScope.launch {
            val computed = runCatching {
                PartitionedFftConvolver.precompute(irId, ir, sr)
            }.getOrNull()
            if (computed != null && activeImpulseResponseId == irId && activeImpulseResponse === ir) {
                activePrecomputedIrSpectra = computed
                irsAssetVersion.incrementAndGet()
            }
            if (irPrecomputeInFlightKey == reqKey) {
                irPrecomputeInFlightKey = ""
            }
        }
    }

    @Volatile
    private var activeOfficialVpfBaseline: ParsedVpfProfile? = null

    @Volatile
    private var officialAssetLoadJob: Job? = null

    private const val MAX_SAVED_CUSTOM_EFFECTS = 12
    private const val MAX_FAVORITE_OFFICIAL_EFFECTS = 60
    private const val DEFAULT_IRS_WET_MIX = 850

    @Volatile
    var onDspBypassStateChanged: (() -> Unit)? = null

    /**
     * USB DAC 独占直通硬件旁路标志（非破坏性，绝不覆写用户持久化音效配置；拔出 USB 或关闭开关即自动无感恢复）。
     */
    @Volatile
    var usbExclusiveHardwareBypass: Boolean = false
        private set

    fun setUsbExclusiveHardwareBypass(bypass: Boolean) {
        if (usbExclusiveHardwareBypass == bypass) return
        usbExclusiveHardwareBypass = bypass
        bumpDspConfigVersion()
    }

    /**
     * 判断当前音效/调音台/座舱叠加层是否处于 100% 纯净直通态（零 EQ、零响度均衡、零声道偏移、零座舱 DSP），
     * 供 `PlaybackService` 动态决策熄屏 Media3 Audio Offload 硬件低功耗下沉资格。
     */
    fun isPureBypassState(
        st: AudioEffectState = _state.value,
        overlay: CarCabinDspOverlay = carCabinOverlay
    ): Boolean {
        if (usbExclusiveHardwareBypass) return true
        val balance = if (st.channelBalance.isFinite()) st.channelBalance.coerceIn(-1f, 1f) else 0f
        val hasOfficialActive = st.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE && st.activeOfficialEffect != null
        val dspActive = st.isEnabled && (st.currentPreset != EffectPreset.OFF || hasOfficialActive) && !st.isAbBypassActive
        val carCabinActive = overlay.active && !st.isAbBypassActive
        val eqLoudnessComp = st.equalLoudnessCompensation && !st.isAbBypassActive
        val volNorm = st.volumeNormalizationEnabled && !st.isAbBypassActive
        return abs(balance) < 0.01f && !dspActive && !carCabinActive && !eqLoudnessComp && !volNorm
    }

    private fun bumpDspConfigVersion() {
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
        private set

    fun requestAntiPopFadeIn(durationMs: Int = 80) {
        pendingAntiPopFadeInDurationMs = durationMs.coerceIn(40, 120)
        antiPopFadeInVersion.incrementAndGet()
    }

    @Volatile
    var carCabinOverlay: CarCabinDspOverlay = CarCabinDspOverlay.Disabled
        private set

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var presetReverb: PresetReverb? = null

    @Volatile
    var onAuxEffectChanged: ((effectId: Int, sendLevel: Float) -> Unit)? = null

    val TEN_BAND_FREQUENCIES = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    val DEFAULT_TEN_BAND_HZ: List<Float> = TOP_DEFAULT_TEN_BAND_HZ
    val DEFAULT_TEN_BAND_Q: List<Float> = TOP_DEFAULT_TEN_BAND_Q
    val DEFAULT_TEN_BAND_TYPES: List<PeqFilterType> = TOP_DEFAULT_TEN_BAND_TYPES

    private val _state = MutableStateFlow(AudioEffectState())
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

    /**
     * 结合酷狗官方音效接口异步拉取酷狗官方与社区音效详情数据（兼容旧入口）
     */
    fun refreshOnlineViperEffects() {
        if (_state.value.syncingOnlineEffects) return
        ioScope.launch {
            _state.update { it.copy(syncingOnlineEffects = true) }
            val fetched = runCatching { VipManager.music.fetchViperSoundEffects() }.getOrDefault(emptyMap())
            _state.update {
                it.copy(
                    onlineEffectMeta = if (fetched.isNotEmpty()) fetched else it.onlineEffectMeta,
                    syncingOnlineEffects = false
                )
            }
        }
    }

    /**
     * 分页加载酷狗官方社区热门/最新音效 (`/ocean/v6/sound/list`)
     */
    fun loadCommunityEffects(sort: Int = _state.value.communitySort, reset: Boolean = false) {
        val cur = _state.value
        val sortChanged = sort != cur.communitySort
        val shouldReset = reset || sortChanged || cur.communityPage <= 0
        if (cur.loadingCommunityEffects && !sortChanged) return
        if (!shouldReset && !cur.communityHasMore) return

        val nextPage = if (shouldReset) 1 else cur.communityPage + 1
        ioScope.launch {
            _state.update {
                it.copy(
                    communitySort = sort,
                    loadingCommunityEffects = true,
                    officialAssetError = null
                )
            }
            val (total, items) = runCatching {
                VipManager.music.fetchCommunitySoundEffects(page = nextPage, pageSize = 30, sort = sort)
            }.getOrDefault(0 to emptyList())

            _state.update { stateNow ->
                if (stateNow.communitySort != sort) {
                    stateNow.copy(loadingCommunityEffects = false)
                } else {
                    val merged = if (shouldReset) {
                        items
                    } else {
                        val seen = stateNow.communityEffects.mapTo(HashSet()) { it.effectId }
                        stateNow.communityEffects + items.filter { seen.add(it.effectId) }
                    }
                    val hasMore = items.size >= 20 && (total == 0 || merged.size < total)
                    stateNow.copy(
                        communityEffects = merged,
                        communityTotalCount = maxOf(total, merged.size),
                        communityPage = if (items.isNotEmpty()) nextPage else stateNow.communityPage,
                        communityHasMore = hasMore,
                        loadingCommunityEffects = false
                    )
                }
            }
        }
    }

    /**
     * 并发加载官方「通用耳机」「热门耳机榜单」与「热门耳机品牌」目录，并预热首位品牌型号列表
     */
    fun loadEarphoneCatalog(force: Boolean = false) {
        val cur = _state.value
        if (cur.loadingEarphoneCatalog) return
        if (!force && cur.hotEarphoneBrands.isNotEmpty() && cur.hotEarphoneEffects.isNotEmpty() && cur.commonEarphoneEffect != null) return

        ioScope.launch {
            _state.update { it.copy(loadingEarphoneCatalog = true) }
            val (commonItem, hotModels, brands) = runCatching {
                coroutineScope {
                    val commonDef = async { runCatching { VipManager.music.fetchCommonEarphoneEffect() }.getOrNull() }
                    val hotModelsDef = async { runCatching { VipManager.music.fetchHotOfficialEarphoneEffects(limit = 32) }.getOrDefault(emptyList()) }
                    val brandsDef = async { runCatching { VipManager.music.fetchHotEarphoneBrands(limit = 24) }.getOrDefault(emptyList()) }
                    Triple(commonDef.await(), hotModelsDef.await(), brandsDef.await())
                }
            }.getOrDefault(Triple(null, emptyList(), emptyList()))

            _state.update { st ->
                st.copy(
                    commonEarphoneEffect = commonItem ?: st.commonEarphoneEffect,
                    hotEarphoneEffects = if (hotModels.isNotEmpty()) hotModels else st.hotEarphoneEffects,
                    hotEarphoneBrands = if (brands.isNotEmpty()) brands else st.hotEarphoneBrands,
                    loadingEarphoneCatalog = false
                )
            }

            val firstBrand = brands.firstOrNull() ?: _state.value.hotEarphoneBrands.firstOrNull()
            if (firstBrand != null && _state.value.earphoneModelsByBrand[firstBrand.brandId].isNullOrEmpty()) {
                loadEarphoneBrandModels(firstBrand)
            }
        }
    }

    /**
     * 按品牌懒加载官方耳机型号专属音效（带内存缓存避免反复网络请求）
     */
    fun loadEarphoneBrandModels(brand: OfficialEarphoneBrand, force: Boolean = false) {
        if (brand.brandId <= 0) return
        val cur = _state.value
        if (!force && !cur.earphoneModelsByBrand[brand.brandId].isNullOrEmpty()) return
        if (cur.loadingEarphoneBrandId == brand.brandId) return

        ioScope.launch {
            _state.update { it.copy(loadingEarphoneBrandId = brand.brandId) }
            val models = runCatching {
                VipManager.music.fetchEarphoneBrandModels(
                    brandId = brand.brandId,
                    brandName = brand.brandName,
                    page = 1,
                    pageSize = 100
                )
            }.getOrDefault(emptyList())
            _state.update { st ->
                val updatedMap = if (models.isNotEmpty()) {
                    st.earphoneModelsByBrand + (brand.brandId to models)
                } else st.earphoneModelsByBrand
                st.copy(
                    earphoneModelsByBrand = updatedMap,
                    loadingEarphoneBrandId = if (st.loadingEarphoneBrandId == brand.brandId) null else st.loadingEarphoneBrandId
                )
            }
        }
    }

    private fun clearActiveImpulseResponseInternal() {
        val hadIr = activeImpulseResponse != null || activeImpulseResponseId.isNotEmpty() || activePrecomputedIrSpectra != null
        irPrecomputeJob?.cancel()
        irPrecomputeJob = null
        irPrecomputeInFlightKey = ""
        activeImpulseResponse = null
        activeImpulseResponseId = ""
        activePrecomputedIrSpectra = null
        activeOfficialVpfBaseline = null
        if (hadIr) {
            irsAssetVersion.incrementAndGet()
        }
    }

    /**
     * 选中并启用酷狗官方在线音效（优先加载真实 `.irs`/`.wav` 分段 FFT 卷积；若型号仅提供 `.vpf` 则精准还原 18→10 段 EQ 与声学参数）
     */
    fun selectOfficialEffect(context: Context?, item: OfficialSoundEffectItem) {
        val resolvedCtx = context?.applicationContext ?: appContext
        officialAssetLoadJob?.cancel()
        _state.update {
            it.copy(
                loadingOfficialAssetId = item.effectId,
                officialAssetError = null
            )
        }
        officialAssetLoadJob = ioScope.launch {
            val loaded = OfficialEffectAssetStore.loadOfficialAsset(
                context = resolvedCtx,
                effectId = item.effectId,
                irsUrls = item.irsUrls,
                vpfUrls = item.vpfUrls
            )
            if (loaded == null || !loaded.hasPlayablePayload) {
                _state.update { st ->
                    st.copy(
                        loadingOfficialAssetId = if (st.loadingOfficialAssetId == item.effectId) null else st.loadingOfficialAssetId,
                        officialAssetError = "音效「${item.name}」加载失败，请检查网络后重试"
                    )
                }
                return@launch
            }
            applyLoadedOfficialEffectInternal(item, loaded, persist = true)
        }
    }

    internal fun applyLoadedOfficialEffectForTest(
        item: OfficialSoundEffectItem,
        asset: LoadedOfficialEffectAsset
    ) {
        applyLoadedOfficialEffectInternal(item, asset, persist = false)
    }

    private fun applyLoadedOfficialEffectInternal(
        item: OfficialSoundEffectItem,
        asset: LoadedOfficialEffectAsset,
        persist: Boolean
    ) {
        val ir = asset.impulseResponse
        val vpf = asset.vpfProfile
        if (ir != null) {
            irPrecomputeJob?.cancel()
            irPrecomputeJob = null
            irPrecomputeInFlightKey = ""
            activeImpulseResponse = ir
            activeImpulseResponseId = item.effectId
            activePrecomputedIrSpectra = runCatching {
                PartitionedFftConvolver.precompute(item.effectId, ir, lastKnownOutputSampleRateHz)
            }.getOrNull()
            activeOfficialVpfBaseline = null
            irsAssetVersion.incrementAndGet()
        } else {
            irPrecomputeJob?.cancel()
            irPrecomputeJob = null
            irPrecomputeInFlightKey = ""
            activeImpulseResponse = null
            activeImpulseResponseId = ""
            activePrecomputedIrSpectra = null
            activeOfficialVpfBaseline = vpf
            irsAssetVersion.incrementAndGet()
        }

        lastActivePresetBeforeDisable = EffectPreset.CUSTOM
        lastActiveSourceTypeBeforeDisable = SoundEffectSourceType.OFFICIAL_ONLINE
        hasPreservedStateBeforeDisable = false

        _state.update { cur ->
            if (ir != null) {
                val flatTen = List(10) { 0 }
                cur.copy(
                    isEnabled = true,
                    currentPreset = EffectPreset.CUSTOM,
                    activeSourceType = SoundEffectSourceType.OFFICIAL_ONLINE,
                    activeOfficialEffect = item,
                    activeCustomEffectId = null,
                    irsWetMix = DEFAULT_IRS_WET_MIX,
                    isSoundFieldModified = false,
                    isAbBypassActive = false,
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
                    preampGainDb = 0f,
                    reverbMode = ReverbMode.NONE,
                    reverbWetMix = 0,
                    reverbPreDelayMs = 15,
                    reverbDamping = 300,
                    bandLevels = List(5) { 0 },
                    tenBandLevels = flatTen,
                    tenBandQFactors = DEFAULT_TEN_BAND_Q,
                    tenBandCenterHz = DEFAULT_TEN_BAND_HZ,
                    tenBandFilterTypes = DEFAULT_TEN_BAND_TYPES,
                    highPassCutoffHz = 0,
                    lowPassCutoffHz = 20000,
                    loadingOfficialAssetId = if (cur.loadingOfficialAssetId == item.effectId) null else cur.loadingOfficialAssetId,
                    officialAssetError = null
                )
            } else {
                val p = vpf!!
                val ten = if (p.tenBandLevelsMb.size == 10) p.tenBandLevelsMb else List(10) { 0 }
                cur.copy(
                    isEnabled = true,
                    currentPreset = EffectPreset.CUSTOM,
                    activeSourceType = SoundEffectSourceType.OFFICIAL_ONLINE,
                    activeOfficialEffect = item,
                    activeCustomEffectId = null,
                    irsWetMix = DEFAULT_IRS_WET_MIX,
                    isSoundFieldModified = false,
                    isAbBypassActive = false,
                    bassBoostStrength = p.bassBoostStrength,
                    bassPunchStrength = (p.bassBoostStrength * 0.45f).roundToInt().coerceIn(0, 500),
                    bassCutoffHz = p.bassCutoffHz,
                    virtualizerStrength = p.virtualizerStrength,
                    soundstageDepthStrength = p.soundstageDepthStrength,
                    crossfeedStrength = 0,
                    vocalClarityStrength = p.vocalClarityStrength,
                    deEsserStrength = 180,
                    trebleAirStrength = 0,
                    analogWarmthStrength = 0,
                    transientAttackStrength = 0,
                    surroundRotationSpeed = 0,
                    loudnessGainMb = 0,
                    preampGainDb = p.preampGainDb,
                    reverbMode = p.reverbMode,
                    reverbWetMix = p.reverbWetMix,
                    reverbPreDelayMs = 18,
                    reverbDamping = 320,
                    bandLevels = compressTenToFiveBands(ten),
                    tenBandLevels = ten,
                    tenBandQFactors = DEFAULT_TEN_BAND_Q,
                    tenBandCenterHz = DEFAULT_TEN_BAND_HZ,
                    tenBandFilterTypes = DEFAULT_TEN_BAND_TYPES,
                    highPassCutoffHz = 0,
                    lowPassCutoffHz = 20000,
                    loadingOfficialAssetId = if (cur.loadingOfficialAssetId == item.effectId) null else cur.loadingOfficialAssetId,
                    officialAssetError = null
                )
            }
        }
        applyCurrentState()
        if (persist) {
            saveToPrefs(immediate = true)
        }
    }

    fun clearOfficialAssetError() {
        _state.update { it.copy(officialAssetError = null) }
    }

    fun toggleFavoriteOfficialEffect(item: OfficialSoundEffectItem) {
        _state.update { cur ->
            val exists = cur.favoriteOfficialEffects.any { it.effectId == item.effectId }
            val nextFavs = if (exists) {
                cur.favoriteOfficialEffects.filterNot { it.effectId == item.effectId }
            } else {
                (listOf(item) + cur.favoriteOfficialEffects).take(MAX_FAVORITE_OFFICIAL_EFFECTS)
            }
            cur.copy(favoriteOfficialEffects = nextFavs)
        }
        saveToPrefs(immediate = true)
    }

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

    private fun computeSoundFieldModified(st: AudioEffectState): Boolean {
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
    private fun updateSoundFieldState(transform: (AudioEffectState) -> AudioEffectState) {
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

    private fun syncLegacySlotsFromSavedEffects(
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
    private fun profileForPreset(preset: EffectPreset): PresetDetailedProfile = profileForPresetImpl(preset, _state.value)

    /**
     * 计算当前状态在 10 个中心频点上的综合等效频响曲线（单位 mB，-1000..+1000 对应 -10dB..+10dB）：
     * 同时融合 10 段参量均衡推杆、重低音下潜、低频瞬态冲击、截止频点、人声通透、齿音柔化、极高频空气泛音、胆机温暖度与等响度补偿。
     */
    fun computeEffectiveTenBandsMb(state: AudioEffectState): List<Int> {
        val baseTen = if (state.tenBandLevels.size == 10) state.tenBandLevels else List(10) { 0 }
        if (!state.isEnabled || state.isAbBypassActive) return baseTen

        val bassNorm = (state.bassBoostStrength / 1000f).coerceIn(0f, 1f)
        val punchNorm = (state.bassPunchStrength / 1000f).coerceIn(0f, 1f)
        val clarityNorm = (state.vocalClarityStrength / 1000f).coerceIn(0f, 1f)
        val airNorm = (state.trebleAirStrength / 1000f).coerceIn(0f, 1f)
        val deEssNorm = (state.deEsserStrength / 1000f).coerceIn(0f, 1f)
        val warmthNorm = (state.analogWarmthStrength / 1000f).coerceIn(0f, 1f)
        val eqLoudness = state.equalLoudnessCompensation
        val cutoff = state.bassCutoffHz

        return List(10) { idx ->
            val baseMb = baseTen[idx]
            val bassModMb = when (idx) {
                0 -> (bassNorm * (if (cutoff <= 50) 560f else if (cutoff <= 65) 480f else 380f)).toInt()
                1 -> (bassNorm * (if (cutoff <= 50) 420f else if (cutoff <= 65) 500f else 460f) + punchNorm * 280f).toInt()
                2 -> (bassNorm * (if (cutoff <= 50) 160f else if (cutoff <= 65) 220f else 340f) + punchNorm * 220f).toInt()
                3 -> (-bassNorm * 80f - punchNorm * 60f).toInt() // 主动净空 250Hz 防止低频掩蔽人声
                else -> 0
            }
            val clarityModMb = when (idx) {
                3 -> (-clarityNorm * 120f).toInt()
                5 -> (clarityNorm * 260f).toInt()
                6 -> (clarityNorm * 420f).toInt()
                7 -> (clarityNorm * 440f - deEssNorm * 140f).toInt()
                8 -> (clarityNorm * 280f - deEssNorm * 220f + airNorm * 320f).toInt()
                9 -> (clarityNorm * 240f + airNorm * 520f).toInt()
                else -> 0
            }
            val warmthModMb = when (idx) {
                1 -> (warmthNorm * 180f).toInt()
                2 -> (warmthNorm * 320f).toInt()
                3 -> (warmthNorm * 280f).toInt()
                4 -> (warmthNorm * 160f).toInt()
                8 -> (-warmthNorm * 150f).toInt()
                9 -> (-warmthNorm * 220f).toInt()
                else -> 0
            }
            val loudnessCompMb = if (eqLoudness) {
                when (idx) {
                    0 -> 360
                    1 -> 260
                    2 -> 100
                    8 -> 200
                    9 -> 300
                    else -> 0
                }
            } else 0

            (baseMb + bassModMb + clarityModMb + warmthModMb + loudnessCompMb).coerceIn(-1000, 1000)
        }
    }

    private class CompiledPeqSnapshot(
        val stateRef: AudioEffectState,
        val sampleRate: Double,
        val activeCount: Int,
        // 扁平化存放最多 12 组归一化二阶系数: [b0, b1, b2, a1, a2] * activeCount
        val coeffs: DoubleArray
    )

    @Volatile
    private var compiledPeqCache: CompiledPeqSnapshot? = null

    private fun getOrBuildCompiledPeq(state: AudioEffectState, sampleRate: Double): CompiledPeqSnapshot {
        if (!sampleRate.isFinite() || sampleRate <= 0.0) {
            return CompiledPeqSnapshot(state, sampleRate, 0, DoubleArray(0))
        }
        val cached = compiledPeqCache
        if (cached != null && cached.sampleRate == sampleRate) {
            val ref = cached.stateRef
            if (ref === state || (
                    ref.highPassCutoffHz == state.highPassCutoffHz &&
                        ref.lowPassCutoffHz == state.lowPassCutoffHz &&
                        ref.tenBandLevels == state.tenBandLevels &&
                        ref.tenBandQFactors == state.tenBandQFactors &&
                        ref.tenBandCenterHz == state.tenBandCenterHz &&
                        ref.tenBandFilterTypes == state.tenBandFilterTypes
                    )
            ) {
                return cached
            }
        }

        val coeffs = DoubleArray(12 * 5)
        var count = 0
        fun pushSection(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
            if (!a0.isFinite() || abs(a0) < 1e-18) return
            val invA0 = 1.0 / a0
            val nb0 = b0 * invA0
            val nb1 = b1 * invA0
            val nb2 = b2 * invA0
            val na1 = a1 * invA0
            val na2 = a2 * invA0
            if (!nb0.isFinite() || !nb1.isFinite() || !nb2.isFinite() || !na1.isFinite() || !na2.isFinite()) return
            val base = count * 5
            coeffs[base] = nb0
            coeffs[base + 1] = nb1
            coeffs[base + 2] = nb2
            coeffs[base + 3] = na1
            coeffs[base + 4] = na2
            count++
        }

        val gainsMb = state.tenBandLevels
        val qs = state.tenBandQFactors
        val centers = state.tenBandCenterHz
        val types = state.tenBandFilterTypes
        val twoPiOverSr = (2.0 * PI) / sampleRate
        val maxFc = sampleRate * 0.45

        for (i in 0 until 10) {
            val gainDb = (gainsMb.getOrElse(i) { 0 }) / 100.0
            val rawFc = (centers.getOrElse(i) { DEFAULT_TEN_BAND_HZ[i] }).toDouble()
            val rawQ = (qs.getOrElse(i) { 1.20f }).toDouble()
            if (!rawFc.isFinite() || !rawQ.isFinite() || !gainDb.isFinite() || rawFc >= maxFc || maxFc <= 20.0) {
                continue
            }
            val fc = rawFc.coerceIn(20.0, maxFc)
            val q = rawQ.coerceIn(0.25, 10.0)
            val type = types.getOrElse(i) { PeqFilterType.PEAK }

            if ((type == PeqFilterType.PEAK || type == PeqFilterType.LOW_SHELF || type == PeqFilterType.HIGH_SHELF) &&
                abs(gainDb) < 0.03
            ) {
                continue
            }

            val w0 = twoPiOverSr * fc
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / (2.0 * q)

            when (type) {
                PeqFilterType.PEAK -> {
                    val a = 10.0.pow(gainDb / 40.0)
                    pushSection(
                        1.0 + alpha * a, -2.0 * cosW0, 1.0 - alpha * a,
                        1.0 + alpha / a, -2.0 * cosW0, 1.0 - alpha / a
                    )
                }
                PeqFilterType.LOW_SHELF -> {
                    val a = 10.0.pow(gainDb / 40.0)
                    val sSlope = (q / 1.2).coerceIn(0.35, 2.5)
                    val alphaS = sinW0 * 0.5 * sqrt(((a + 1.0 / a) * (1.0 / sSlope - 1.0) + 2.0).coerceAtLeast(0.0))
                    val twoSqrtAAlpha = 2.0 * sqrt(a.coerceAtLeast(0.0)) * alphaS
                    pushSection(
                        a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha),
                        2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0),
                        a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha),
                        (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha,
                        -2.0 * ((a - 1.0) + (a + 1.0) * cosW0),
                        (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
                    )
                }
                PeqFilterType.HIGH_SHELF -> {
                    val a = 10.0.pow(gainDb / 40.0)
                    val sSlope = (q / 1.2).coerceIn(0.35, 2.5)
                    val alphaS = sinW0 * 0.5 * sqrt(((a + 1.0 / a) * (1.0 / sSlope - 1.0) + 2.0).coerceAtLeast(0.0))
                    val twoSqrtAAlpha = 2.0 * sqrt(a.coerceAtLeast(0.0)) * alphaS
                    pushSection(
                        a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha),
                        -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0),
                        a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha),
                        (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha,
                        2.0 * ((a - 1.0) - (a + 1.0) * cosW0),
                        (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
                    )
                }
                PeqFilterType.NOTCH -> {
                    val cutDb = if (gainDb < -0.5) gainDb else -10.0
                    val a = 10.0.pow(cutDb / 40.0)
                    val notchAlpha = sinW0 / (2.0 * (q * 2.2).coerceAtLeast(1.8))
                    pushSection(
                        1.0 + notchAlpha * a, -2.0 * cosW0, 1.0 - notchAlpha * a,
                        1.0 + notchAlpha / a, -2.0 * cosW0, 1.0 - notchAlpha / a
                    )
                }
                PeqFilterType.BAND_PASS -> {
                    val focusDb = if (abs(gainDb) >= 0.5) gainDb.coerceIn(-8.0, 8.0) else 3.0
                    val a = 10.0.pow(focusDb / 40.0)
                    val bpAlpha = sinW0 / (2.0 * (q * 1.35).coerceIn(0.5, 8.0))
                    pushSection(
                        1.0 + bpAlpha * a, -2.0 * cosW0, 1.0 - bpAlpha * a,
                        1.0 + bpAlpha / a, -2.0 * cosW0, 1.0 - bpAlpha / a
                    )
                }
            }
        }

        if (state.highPassCutoffHz in 20..120 && state.highPassCutoffHz.toDouble() < maxFc) {
            val w0 = twoPiOverSr * state.highPassCutoffHz
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * 0.7071)
            val halfPlus = (1.0 + cosW0) * 0.5
            pushSection(halfPlus, -(1.0 + cosW0), halfPlus, 1.0 + alpha, -2.0 * cosW0, 1.0 - alpha)
        }

        if (state.lowPassCutoffHz in 8000 until 19500 && state.lowPassCutoffHz.toDouble() < maxFc) {
            val w0 = twoPiOverSr * state.lowPassCutoffHz
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * 0.7071)
            val halfMinus = (1.0 - cosW0) * 0.5
            pushSection(halfMinus, 1.0 - cosW0, halfMinus, 1.0 + alpha, -2.0 * cosW0, 1.0 - alpha)
        }

        val built = CompiledPeqSnapshot(state, sampleRate, count, coeffs)
        compiledPeqCache = built
        return built
    }

    private fun evalSnapshotAtFreq(snapshot: CompiledPeqSnapshot, freqHz: Double, sampleRate: Double): Float {
        val count = snapshot.activeCount
        if (count == 0 || !freqHz.isFinite() || !sampleRate.isFinite() || sampleRate <= 0.0) return 0f
        val maxF = sampleRate * 0.48
        if (maxF <= 18.0) return 0f
        val f = freqHz.coerceIn(18.0, maxF)
        val w = (2.0 * PI * f) / sampleRate
        val cosW = cos(w)
        val sinW = sin(w)
        // 倍角恒等式：避免额外 2 次 cos(2w)/sin(2w) 超越函数调用
        val cos2W = 2.0 * cosW * cosW - 1.0
        val sin2W = 2.0 * sinW * cosW

        val c = snapshot.coeffs
        var magSqProd = 1.0
        var totalDb = 0.0
        var base = 0
        val limit = count * 5
        while (base < limit) {
            val b0 = c[base]
            val b1 = c[base + 1]
            val b2 = c[base + 2]
            val a1 = c[base + 3]
            val a2 = c[base + 4]
            val numRe = b0 + b1 * cosW + b2 * cos2W
            val numIm = b1 * sinW + b2 * sin2W
            val denRe = 1.0 + a1 * cosW + a2 * cos2W
            val denIm = a1 * sinW + a2 * sin2W
            val numSq = numRe * numRe + numIm * numIm
            val denSq = denRe * denRe + denIm * denIm
            val ratio = (numSq / if (denSq > 1e-18) denSq else 1e-18).coerceAtLeast(1e-12)
            magSqProd *= ratio
            if (magSqProd < 1e-100 || magSqProd > 1e100) {
                totalDb += 10.0 * log10(magSqProd)
                magSqProd = 1.0
            }
            base += 5
        }
        totalDb += 10.0 * log10(magSqProd.coerceAtLeast(1e-12))
        return if (totalDb.isFinite()) totalDb.toFloat().coerceIn(-15f, 15f) else 0f
    }

    /**
     * 批量评估一组频率的 PEQ 综合幅频响应 (dB)，全频点复用同一份预编译 64-bit Biquad 系数快照。
     */
    fun evaluatePeqMagnitudesBatch(
        freqsHz: DoubleArray,
        state: AudioEffectState,
        sampleRate: Double = 48000.0,
        outDb: FloatArray = FloatArray(freqsHz.size)
    ): FloatArray {
        if (state.isAbBypassActive) {
            outDb.fill(0f, 0, minOf(outDb.size, freqsHz.size))
            return outDb
        }
        val snapshot = getOrBuildCompiledPeq(state, sampleRate)
        val n = minOf(freqsHz.size, outDb.size)
        if (snapshot.activeCount == 0) {
            outDb.fill(0f, 0, n)
            return outDb
        }
        for (i in 0 until n) {
            outDb[i] = evalSnapshotAtFreq(snapshot, freqsHz[i], sampleRate)
        }
        return outDb
    }

    /**
     * 精确计算级联二阶 Biquad 参量滤波器组在任意频率 `freqHz` (20Hz ~ 20kHz) 处的真实幅频响应 (dB)：
     * 完整体现每个频段的中心频率 `fc`、品质因数 `Q`、滤波器拓扑类型 (`PEAK` / `LOW_SHELF` / `HIGH_SHELF` / `NOTCH` / `BAND_PASS`)、
     * 高通/低通截止频点以及声场调音补偿，供发烧级 PEQ 频响曲线画布实时绘制。
     */
    fun evaluatePeqMagnitudeDbAtFrequency(
        freqHz: Double,
        state: AudioEffectState,
        sampleRate: Double = 48000.0
    ): Float {
        if (state.isAbBypassActive) return 0f
        val snapshot = getOrBuildCompiledPeq(state, sampleRate)
        return evalSnapshotAtFreq(snapshot, freqHz, sampleRate)
    }

    @Volatile
    private var lastActivePresetBeforeDisable: EffectPreset = EffectPreset.VIPER_3D

    @Volatile
    private var lastActiveSourceTypeBeforeDisable: SoundEffectSourceType = SoundEffectSourceType.BUILTIN_PRESET

    @Volatile
    private var hasPreservedStateBeforeDisable: Boolean = false

    @Volatile
    private var volumeNormModifiedBeforeInit: Boolean = false

    private fun resolveActivePresetWhenTuning(current: EffectPreset): EffectPreset =
        if (current == EffectPreset.OFF) EffectPreset.CUSTOM else current

    fun setEnabled(enabled: Boolean) {
        if (!enabled) {
            _state.update { cur ->
                if (cur.isEnabled && (cur.currentPreset != EffectPreset.OFF || cur.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE)) {
                    lastActivePresetBeforeDisable = if (cur.currentPreset != EffectPreset.OFF) cur.currentPreset else EffectPreset.CUSTOM
                    lastActiveSourceTypeBeforeDisable = cur.activeSourceType
                    hasPreservedStateBeforeDisable = true
                }
                cur.copy(
                    isEnabled = false,
                    currentPreset = EffectPreset.OFF,
                    isAbBypassActive = false
                )
            }
            applyCurrentState()
            saveToPrefs(immediate = true)
            return
        }
        var presetToApply: EffectPreset? = null
        var officialToReload: OfficialSoundEffectItem? = null
        _state.update { cur ->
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
                    presetToApply = null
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
                    presetToApply = null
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
        officialAssetLoadJob?.cancel()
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

    private fun switchToCustomEqWorkshop(cur: AudioEffectState): AudioEffectState {
        clearActiveImpulseResponseInternal()
        lastActivePresetBeforeDisable = EffectPreset.CUSTOM
        lastActiveSourceTypeBeforeDisable = SoundEffectSourceType.CUSTOM_EQ
        val keepCustomId = cur.activeSourceType == SoundEffectSourceType.CUSTOM_EQ
        return cur.copy(
            isEnabled = true,
            currentPreset = EffectPreset.CUSTOM,
            activeSourceType = SoundEffectSourceType.CUSTOM_EQ,
            activeOfficialEffect = null,
            activeCustomEffectId = if (keepCustomId) cur.activeCustomEffectId else null,
            isAbBypassActive = false
        )
    }

    fun setTenBandLevel(tenBandIndex: Int, levelMb: Int) {
        if (tenBandIndex !in 0 until 10) return
        val clamped = levelMb.coerceIn(-1000, 1000)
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
        officialAssetLoadJob?.cancel()
        officialAssetLoadJob = null
        clearActiveImpulseResponseInternal()
        carCabinOverlay = CarCabinDspOverlay.Disabled
        usbExclusiveHardwareBypass = false
        volumeNormModifiedBeforeInit = false
        lastActivePresetBeforeDisable = EffectPreset.VIPER_3D
        lastActiveSourceTypeBeforeDisable = SoundEffectSourceType.BUILTIN_PRESET
        hasPreservedStateBeforeDisable = false
        _state.update { AudioEffectState() }
        bumpDspConfigVersion()
    }

    /**
     * 下车断开或进程重启冷启动自愈时，从上车前保存的日常快照 100% 还原手机音效与调音台状态。
     * 所有集合与字符串字段均执行运行时类型防御转换，避免历史混淆快照或泛型擦除导致 ClassCastException / NPE。
     */
    fun restoreFromEverydaySnapshot(snapshot: PreCarEverydaySnapshot) {
        val rawPresetName = (snapshot.presetName as String?)?.trim().orEmpty()
        val rawReverbName = (snapshot.reverbName as String?)?.trim().orEmpty()
        val restoredPreset = runCatching { EffectPreset.valueOf(rawPresetName) }
            .getOrDefault(EffectPreset.OFF)
        val restoredReverb = runCatching { ReverbMode.valueOf(rawReverbName) }
            .getOrDefault(ReverbMode.NONE)

        val rawFilterTypes: List<*> = (snapshot.tenBandFilterTypeNames as List<*>?) ?: emptyList<Any>()
        val restoredTypes = if (rawFilterTypes.size == 10) {
            rawFilterTypes.map { item ->
                val name = item?.toString()?.trim().orEmpty()
                runCatching { PeqFilterType.valueOf(name) }.getOrDefault(PeqFilterType.PEAK)
            }
        } else {
            DEFAULT_TEN_BAND_TYPES
        }

        val rawBands: List<*> = (snapshot.bandLevels as List<*>?) ?: emptyList<Any>()
        val parsedBands = rawBands.mapNotNull { item ->
            when (item) {
                is Number -> item.toInt().coerceIn(-1000, 1000)
                is String -> item.trim().toDoubleOrNull()?.toInt()?.coerceIn(-1000, 1000)
                else -> null
            }
        }
        val restoredBands = if (parsedBands.size == 5) parsedBands else defaultBandsForPreset(restoredPreset)

        val rawTenBands: List<*> = (snapshot.tenBandLevels as List<*>?) ?: emptyList<Any>()
        val parsedTenBands = rawTenBands.mapNotNull { item ->
            when (item) {
                is Number -> item.toInt().coerceIn(-1000, 1000)
                is String -> item.trim().toDoubleOrNull()?.toInt()?.coerceIn(-1000, 1000)
                else -> null
            }
        }
        val restoredTenBands = if (parsedTenBands.size == 10) parsedTenBands else defaultTenBandsForPreset(restoredPreset)

        val rawQs: List<*> = (snapshot.tenBandQFactors as List<*>?) ?: emptyList<Any>()
        val parsedQs = rawQs.mapNotNull { item ->
            val v = when (item) {
                is Number -> item.toFloat()
                is String -> item.trim().toFloatOrNull()
                else -> null
            }
            v?.takeIf { it.isFinite() }?.coerceIn(0.30f, 8.00f)
        }
        val restoredQs = if (parsedQs.size == 10) parsedQs else DEFAULT_TEN_BAND_Q

        val rawHz: List<*> = (snapshot.tenBandCenterHz as List<*>?) ?: emptyList<Any>()
        val parsedHz = rawHz.mapNotNull { item ->
            val v = when (item) {
                is Number -> item.toFloat()
                is String -> item.trim().toFloatOrNull()
                else -> null
            }
            v?.takeIf { it.isFinite() }?.coerceIn(20f, 20000f)
        }
        val restoredHz = if (parsedHz.size == 10) parsedHz else DEFAULT_TEN_BAND_HZ

        val safePreampDb = if (snapshot.preampDb.isFinite()) snapshot.preampDb.coerceIn(-12f, 12f) else 0f
        val safeChannelBalance = if (snapshot.channelBalance.isFinite()) snapshot.channelBalance.coerceIn(-1f, 1f) else 0f

        if (restoredPreset != EffectPreset.OFF) {
            lastActivePresetBeforeDisable = restoredPreset
        }
        volumeNormModifiedBeforeInit = true

        _state.update { cur ->
            cur.copy(
                isEnabled = snapshot.effectEnabled && restoredPreset != EffectPreset.OFF,
                currentPreset = if (snapshot.effectEnabled) restoredPreset else EffectPreset.OFF,
                isAbBypassActive = false,
                bassBoostStrength = snapshot.bassBoost.coerceIn(0, 1000),
                bassPunchStrength = snapshot.bassPunch.coerceIn(0, 1000),
                bassCutoffHz = snapshot.bassCutoffHz.coerceIn(40, 120),
                virtualizerStrength = snapshot.virt.coerceIn(0, 1000),
                soundstageDepthStrength = snapshot.depth.coerceIn(0, 1000),
                crossfeedStrength = snapshot.crossfeed.coerceIn(0, 1000),
                vocalClarityStrength = snapshot.clarity.coerceIn(0, 1000),
                deEsserStrength = snapshot.deEsser.coerceIn(0, 1000),
                trebleAirStrength = snapshot.air.coerceIn(0, 1000),
                analogWarmthStrength = snapshot.warmth.coerceIn(0, 1000),
                transientAttackStrength = snapshot.transientAttack.coerceIn(0, 1000),
                surroundRotationSpeed = snapshot.rotSpeed.coerceIn(0, 100),
                loudnessGainMb = snapshot.loudness.coerceIn(0, 1500),
                preampGainDb = safePreampDb,
                channelBalance = safeChannelBalance,
                antiClippingEnabled = snapshot.antiClip,
                equalLoudnessCompensation = snapshot.eqLoudness,
                volumeNormalizationEnabled = snapshot.volumeNormalization,
                reverbMode = restoredReverb,
                reverbWetMix = snapshot.reverbWet.coerceIn(0, 1000),
                reverbPreDelayMs = snapshot.reverbPreDelay.coerceIn(0, 80),
                reverbDamping = snapshot.reverbDamp.coerceIn(0, 1000),
                bandLevels = restoredBands,
                tenBandLevels = restoredTenBands,
                tenBandQFactors = restoredQs,
                tenBandCenterHz = restoredHz,
                tenBandFilterTypes = restoredTypes,
                highPassCutoffHz = snapshot.highPassCutoffHz.coerceIn(0, 120),
                lowPassCutoffHz = snapshot.lowPassCutoffHz.coerceIn(8000, 20000)
            )
        }
        applyCurrentState()
        saveToPrefs()
    }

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

    private fun applyCurrentState() {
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

    private fun loadFromPrefs() {
        val p = prefs ?: return
        val enabled = p.getBoolean("effect_enabled_v2", false)
        val presetName = p.getString("preset_v2", EffectPreset.OFF.name) ?: EffectPreset.OFF.name
        val preset = runCatching { EffectPreset.valueOf(presetName) }.getOrDefault(EffectPreset.OFF)
        val savedLastActive = p.getString("last_active_preset_v3", null)?.let {
            runCatching { EffectPreset.valueOf(it) }.getOrNull()
        }?.takeIf { it != EffectPreset.OFF }
        lastActivePresetBeforeDisable = when {
            preset != EffectPreset.OFF -> preset
            savedLastActive != null -> savedLastActive
            else -> EffectPreset.VIPER_3D
        }
        val activePreset = if (enabled && preset != EffectPreset.OFF) preset else EffectPreset.OFF
        val defaultProf = profileForPreset(if (activePreset != EffectPreset.OFF) activePreset else lastActivePresetBeforeDisable)

        val bass = p.getInt("bass_v2", defaultProf.bass).coerceIn(0, 1000)
        val punch = p.getInt("bass_punch_v3", defaultProf.punch).coerceIn(0, 1000)
        val cutoffHz = p.getInt("bass_cutoff_v2", defaultProf.cutoffHz).coerceIn(40, 120)
        val virt = p.getInt("virt_v2", defaultProf.virt).coerceIn(0, 1000)
        val depth = p.getInt("depth_v3", defaultProf.depth).coerceIn(0, 1000)
        val crossfeed = p.getInt("crossfeed_v3", defaultProf.crossfeed).coerceIn(0, 1000)
        val clarity = p.getInt("clarity_v2", defaultProf.clarity).coerceIn(0, 1000)
        val deEsser = p.getInt("de_esser_v3", defaultProf.deEsser).coerceIn(0, 1000)
        val air = p.getInt("treble_air_v3", defaultProf.air).coerceIn(0, 1000)
        val warmth = p.getInt("warmth_v2", defaultProf.warmth).coerceIn(0, 1000)
        val transientAttack = p.getInt("transient_attack_v3", defaultProf.transientAttack).coerceIn(0, 1000)
        val rotSpeed = p.getInt("rot_speed_v2", defaultProf.rotationSpeed).coerceIn(0, 100)
        val loudness = p.getInt("loudness_v2", defaultProf.loudness).coerceIn(0, 1500)
        val preamp = p.getFloat("preamp_db_v2", 0f).let { if (it.isFinite()) it.coerceIn(-12f, 12f) else 0f }
        val balance = p.getFloat("channel_balance_v2", 0f).let { if (it.isFinite()) it.coerceIn(-1f, 1f) else 0f }
        val antiClip = p.getBoolean("anti_clip_v2", true)
        val eqLoudness = p.getBoolean("eq_loudness_comp_v2", false)
        val persistedVolNorm = p.getBoolean("vol_norm_v2", true)
        val reverbName = p.getString("reverb_v2", defaultProf.reverb.name) ?: defaultProf.reverb.name
        val reverb = runCatching { ReverbMode.valueOf(reverbName) }.getOrDefault(ReverbMode.NONE)
        val reverbWet = p.getInt("reverb_wet_v3", defaultProf.reverbWet).coerceIn(0, 1000)
        val reverbPreDelay = p.getInt("reverb_predelay_v3", defaultProf.reverbPreDelay).coerceIn(0, 80)
        val reverbDamp = p.getInt("reverb_damp_v3", defaultProf.reverbDamp).coerceIn(0, 1000)
        val hpfHz = p.getInt("peq_hpf_v3", 0).let { if (it < 20) 0 else it.coerceIn(20, 120) }
        val lpfHz = p.getInt("peq_lpf_v3", 20000).coerceIn(8000, 20000)

        val bandsRaw = p.getString("bands_v2", null)
        val bands = parseBandsString(bandsRaw, activePreset)
        val tenBandsRaw = p.getString("ten_bands_v3", null)
        val restoredTenBands = if (!tenBandsRaw.isNullOrBlank()) {
            val parsedTen = tenBandsRaw.split(",").mapNotNull { it.trim().toIntOrNull()?.coerceIn(-1000, 1000) }
            if (parsedTen.size == 10) parsedTen else defaultProf.tenBands
        } else {
            defaultProf.tenBands
        }

        val qsRaw = p.getString("ten_band_qs_v3", null)
        val restoredQs = if (!qsRaw.isNullOrBlank()) {
            val parsed = qsRaw.split(",").mapNotNull {
                it.trim().toFloatOrNull()?.takeIf { v -> v.isFinite() }?.coerceIn(0.30f, 8.00f)
            }
            if (parsed.size == 10) parsed else DEFAULT_TEN_BAND_Q
        } else DEFAULT_TEN_BAND_Q

        val hzRaw = p.getString("ten_band_hz_v3", null)
        val restoredHz = if (!hzRaw.isNullOrBlank()) {
            val parsed = hzRaw.split(",").mapNotNull {
                it.trim().toFloatOrNull()?.takeIf { v -> v.isFinite() }?.coerceIn(20f, 20000f)
            }
            if (parsed.size == 10) parsed else DEFAULT_TEN_BAND_HZ
        } else DEFAULT_TEN_BAND_HZ

        val typesRaw = p.getString("ten_band_types_v3", null)
        val restoredTypes = if (!typesRaw.isNullOrBlank()) {
            val parsed = typesRaw.split(",").map { name ->
                runCatching { PeqFilterType.valueOf(name.trim()) }.getOrDefault(PeqFilterType.PEAK)
            }
            if (parsed.size == 10) parsed else DEFAULT_TEN_BAND_TYPES
        } else DEFAULT_TEN_BAND_TYPES

        val slotsList = mutableListOf<CustomPeqSlot>()
        for (slotIdx in 0..2) {
            val slotRaw = p.getString("peq_custom_slot_$slotIdx", null) ?: continue
            val parts = slotRaw.split("|")
            if (parts.size >= 5) {
                val sName = parts[0]
                val sLevels = parts[1].split(",").mapNotNull { it.trim().toIntOrNull()?.coerceIn(-1000, 1000) }
                val sQs = parts[2].split(",").mapNotNull {
                    it.trim().toFloatOrNull()?.takeIf { v -> v.isFinite() }?.coerceIn(0.30f, 8.00f)
                }
                val sHz = parts[3].split(",").mapNotNull {
                    it.trim().toFloatOrNull()?.takeIf { v -> v.isFinite() }?.coerceIn(20f, 20000f)
                }
                val sTypes = parts[4].split(",").map { runCatching { PeqFilterType.valueOf(it.trim()) }.getOrDefault(PeqFilterType.PEAK) }
                val sPreamp = parts.getOrNull(5)?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(-12f, 12f) ?: 0f
                val sHpf = parts.getOrNull(6)?.trim()?.toIntOrNull()?.let { if (it < 20) 0 else it.coerceIn(20, 120) } ?: 0
                val sLpf = parts.getOrNull(7)?.trim()?.toIntOrNull()?.coerceIn(8000, 20000) ?: 20000
                if (sLevels.size == 10 && sQs.size == 10 && sHz.size == 10 && sTypes.size == 10) {
                    slotsList.add(
                        CustomPeqSlot(
                            slotIndex = slotIdx,
                            name = sName,
                            tenBandLevels = sLevels,
                            tenBandQFactors = sQs,
                            tenBandCenterHz = sHz,
                            tenBandFilterTypes = sTypes,
                            preampGainDb = sPreamp,
                            highPassHz = sHpf,
                            lowPassHz = sLpf
                        )
                    )
                }
            }
        }

        val savedCustomEffectsJson = p.getString("saved_custom_effects_v4", null)
        val restoredSavedCustom = runCatching {
            if (!savedCustomEffectsJson.isNullOrBlank()) {
                val type = object : TypeToken<List<SavedCustomSoundEffect>>() {}.type
                gson.fromJson<List<SavedCustomSoundEffect>>(savedCustomEffectsJson, type)
                    ?.filter { it.id.isNotBlank() && it.name.isNotBlank() && it.tenBandLevels.size == 10 }
                    ?.take(MAX_SAVED_CUSTOM_EFFECTS)
                    .orEmpty()
            } else emptyList()
        }.getOrDefault(emptyList()).ifEmpty {
            // 自动无损迁移旧版 A/B/C 槽位到「我的自制音效」
            slotsList.map { slot ->
                SavedCustomSoundEffect(
                    id = "legacy_slot_${slot.slotIndex}",
                    name = slot.name,
                    tenBandLevels = slot.tenBandLevels,
                    tenBandQFactors = slot.tenBandQFactors,
                    tenBandCenterHz = slot.tenBandCenterHz,
                    tenBandFilterTypes = slot.tenBandFilterTypes,
                    preampGainDb = slot.preampGainDb,
                    highPassHz = slot.highPassHz,
                    lowPassHz = slot.lowPassHz,
                    updatedAtMs = 0L
                )
            }
        }

        val favOfficialJson = p.getString("favorite_official_effects_v4", null)
        val restoredFavOfficial = runCatching {
            if (!favOfficialJson.isNullOrBlank()) {
                val type = object : TypeToken<List<OfficialSoundEffectItem>>() {}.type
                gson.fromJson<List<OfficialSoundEffectItem>>(favOfficialJson, type)
                    ?.filter { it.effectId.isNotBlank() && it.name.isNotBlank() }
                    ?.take(MAX_FAVORITE_OFFICIAL_EFFECTS)
                    .orEmpty()
            } else emptyList()
        }.getOrDefault(emptyList())

        val restoredOfficialItem = runCatching {
            val raw = p.getString("active_official_effect_v4", null)
            if (!raw.isNullOrBlank()) gson.fromJson(raw, OfficialSoundEffectItem::class.java) else null
        }.getOrNull()?.takeIf { it.effectId.isNotBlank() && it.name.isNotBlank() }

        val restoredSourceRaw = p.getString("active_source_type_v4", null)
        val restoredSourceType = runCatching {
            if (!restoredSourceRaw.isNullOrBlank()) SoundEffectSourceType.valueOf(restoredSourceRaw) else null
        }.getOrNull() ?: when {
            restoredOfficialItem != null && activePreset == EffectPreset.CUSTOM -> SoundEffectSourceType.OFFICIAL_ONLINE
            activePreset == EffectPreset.CUSTOM -> SoundEffectSourceType.CUSTOM_EQ
            else -> SoundEffectSourceType.BUILTIN_PRESET
        }
        lastActiveSourceTypeBeforeDisable = restoredSourceType
        val restoredCustomId = p.getString("active_custom_effect_id_v4", null)
            ?.takeIf { id -> restoredSavedCustom.any { it.id == id } }
        val restoredIrsWetMix = p.getInt("irs_wet_mix_v4", DEFAULT_IRS_WET_MIX).coerceIn(0, 1000)

        _state.update { cur ->
            val resolvedVolNorm = if (volumeNormModifiedBeforeInit) {
                cur.volumeNormalizationEnabled
            } else {
                persistedVolNorm
            }
            val nextEnabled = enabled && (activePreset != EffectPreset.OFF || (restoredSourceType == SoundEffectSourceType.OFFICIAL_ONLINE && restoredOfficialItem != null))
            val nextState = AudioEffectState(
                isEnabled = nextEnabled,
                currentPreset = if (nextEnabled && activePreset == EffectPreset.OFF) EffectPreset.CUSTOM else activePreset,
                bassBoostStrength = bass,
                bassPunchStrength = punch,
                bassCutoffHz = cutoffHz,
                virtualizerStrength = virt,
                soundstageDepthStrength = depth,
                crossfeedStrength = crossfeed,
                vocalClarityStrength = clarity,
                deEsserStrength = deEsser,
                trebleAirStrength = air,
                analogWarmthStrength = warmth,
                transientAttackStrength = transientAttack,
                surroundRotationSpeed = rotSpeed,
                loudnessGainMb = loudness,
                preampGainDb = preamp,
                channelBalance = balance,
                antiClippingEnabled = antiClip,
                equalLoudnessCompensation = eqLoudness,
                volumeNormalizationEnabled = resolvedVolNorm,
                reverbMode = reverb,
                reverbWetMix = reverbWet,
                reverbPreDelayMs = reverbPreDelay,
                reverbDamping = reverbDamp,
                bandLevels = bands,
                tenBandLevels = restoredTenBands,
                tenBandQFactors = restoredQs,
                tenBandCenterHz = restoredHz,
                tenBandFilterTypes = restoredTypes,
                highPassCutoffHz = hpfHz,
                lowPassCutoffHz = lpfHz,
                customPeqSlots = slotsList,
                onlineEffectMeta = cur.onlineEffectMeta,
                syncingOnlineEffects = cur.syncingOnlineEffects,
                activeSourceType = if (restoredSourceType == SoundEffectSourceType.OFFICIAL_ONLINE && restoredOfficialItem == null) {
                    SoundEffectSourceType.BUILTIN_PRESET
                } else restoredSourceType,
                activeOfficialEffect = restoredOfficialItem,
                activeCustomEffectId = restoredCustomId,
                irsWetMix = restoredIrsWetMix,
                savedCustomEffects = restoredSavedCustom,
                favoriteOfficialEffects = restoredFavOfficial,
                communityEffects = cur.communityEffects,
                communityTotalCount = cur.communityTotalCount,
                communitySort = cur.communitySort,
                communityPage = cur.communityPage,
                communityHasMore = cur.communityHasMore,
                commonEarphoneEffect = cur.commonEarphoneEffect,
                hotEarphoneEffects = cur.hotEarphoneEffects,
                hotEarphoneBrands = cur.hotEarphoneBrands,
                earphoneModelsByBrand = cur.earphoneModelsByBrand
            )
            nextState.copy(isSoundFieldModified = computeSoundFieldModified(nextState))
        }
        bumpDspConfigVersion()

        // 冷启动若上次启用的是官方在线 `.irs` 音效，静默从 20MB 磁盘 LRU 缓存热加载脉冲响应（不覆写用户的声场微调）
        val stNow = _state.value
        val activeOff = stNow.activeOfficialEffect
        if (stNow.isEnabled && stNow.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE && activeOff != null) {
            val ctx = appContext
            ioScope.launch {
                val loaded = OfficialEffectAssetStore.loadOfficialAsset(
                    context = ctx,
                    effectId = activeOff.effectId,
                    irsUrls = activeOff.irsUrls,
                    vpfUrls = activeOff.vpfUrls
                )
                if (loaded != null && _state.value.activeOfficialEffect?.effectId == activeOff.effectId) {
                    if (loaded.impulseResponse != null) {
                        activeImpulseResponse = loaded.impulseResponse
                        activeImpulseResponseId = activeOff.effectId
                        activeOfficialVpfBaseline = null
                        irsAssetVersion.incrementAndGet()
                        bumpDspConfigVersion()
                    } else if (loaded.vpfProfile != null) {
                        activeOfficialVpfBaseline = loaded.vpfProfile
                    }
                }
            }
        }
    }

    @Volatile
    private var prefsSaveDebounceJob: Job? = null

    private fun appendFixed2(sb: StringBuilder, value: Float) {
        val safe = if (value.isFinite()) value.coerceIn(-100_000f, 100_000f) else 0f
        val scaled = (safe * 100f).roundToInt()
        val absScaled = if (scaled < 0) {
            sb.append('-')
            -scaled
        } else scaled
        sb.append(absScaled / 100)
        sb.append('.')
        val frac = absScaled % 100
        if (frac < 10) sb.append('0')
        sb.append(frac)
    }

    private fun appendFixed1(sb: StringBuilder, value: Float) {
        val safe = if (value.isFinite()) value.coerceIn(-100_000f, 100_000f) else 0f
        val scaled = (safe * 10f).roundToInt()
        val absScaled = if (scaled < 0) {
            sb.append('-')
            -scaled
        } else scaled
        sb.append(absScaled / 10)
        sb.append('.')
        sb.append(absScaled % 10)
    }

    private fun saveToPrefs(immediate: Boolean = false) {
        if (prefs == null) return
        if (immediate) {
            prefsSaveDebounceJob?.cancel()
            prefsSaveDebounceJob = null
            commitStateToPrefsNow()
            return
        }
        prefsSaveDebounceJob?.cancel()
        prefsSaveDebounceJob = ioScope.launch {
            delay(250L)
            commitStateToPrefsNow()
        }
    }

    private fun commitStateToPrefsNow() {
        val p = prefs ?: return
        val s = _state.value
        val tenBandsSb = StringBuilder(64)
        val qsSb = StringBuilder(64)
        val hzSb = StringBuilder(64)
        val typesSb = StringBuilder(96)
        for (idx in 0 until 10) {
            if (idx > 0) {
                tenBandsSb.append(',')
                qsSb.append(',')
                hzSb.append(',')
                typesSb.append(',')
            }
            tenBandsSb.append((s.tenBandLevels.getOrNull(idx) ?: 0).coerceIn(-1000, 1000))
            val qVal = s.tenBandQFactors.getOrNull(idx)?.takeIf { it.isFinite() }?.coerceIn(0.30f, 8.00f) ?: 1.20f
            val hzVal = s.tenBandCenterHz.getOrNull(idx)?.takeIf { it.isFinite() }?.coerceIn(20f, 20000f) ?: DEFAULT_TEN_BAND_HZ[idx]
            appendFixed2(qsSb, qVal)
            appendFixed1(hzSb, hzVal)
            typesSb.append((s.tenBandFilterTypes.getOrNull(idx) ?: PeqFilterType.PEAK).name)
        }
        val editor = p.edit()
            .putBoolean("effect_enabled_v2", s.isEnabled)
            .putString("preset_v2", s.currentPreset.name)
            .putString("last_active_preset_v3", lastActivePresetBeforeDisable.name)
            .putInt("bass_v2", s.bassBoostStrength)
            .putInt("bass_punch_v3", s.bassPunchStrength)
            .putInt("bass_cutoff_v2", s.bassCutoffHz)
            .putInt("virt_v2", s.virtualizerStrength)
            .putInt("depth_v3", s.soundstageDepthStrength)
            .putInt("crossfeed_v3", s.crossfeedStrength)
            .putInt("clarity_v2", s.vocalClarityStrength)
            .putInt("de_esser_v3", s.deEsserStrength)
            .putInt("treble_air_v3", s.trebleAirStrength)
            .putInt("warmth_v2", s.analogWarmthStrength)
            .putInt("transient_attack_v3", s.transientAttackStrength)
            .putInt("rot_speed_v2", s.surroundRotationSpeed)
            .putInt("loudness_v2", s.loudnessGainMb)
            .putFloat("preamp_db_v2", if (s.preampGainDb.isFinite()) s.preampGainDb.coerceIn(-12f, 12f) else 0f)
            .putFloat("channel_balance_v2", if (s.channelBalance.isFinite()) s.channelBalance.coerceIn(-1f, 1f) else 0f)
            .putBoolean("anti_clip_v2", s.antiClippingEnabled)
            .putBoolean("eq_loudness_comp_v2", s.equalLoudnessCompensation)
            .putBoolean("vol_norm_v2", s.volumeNormalizationEnabled)
            .putString("reverb_v2", s.reverbMode.name)
            .putInt("reverb_wet_v3", s.reverbWetMix)
            .putInt("reverb_predelay_v3", s.reverbPreDelayMs)
            .putInt("reverb_damp_v3", s.reverbDamping)
            .putInt("peq_hpf_v3", s.highPassCutoffHz)
            .putInt("peq_lpf_v3", s.lowPassCutoffHz)
            .putString("bands_v2", serializeBands(s.bandLevels))
            .putString("ten_bands_v3", tenBandsSb.toString())
            .putString("ten_band_qs_v3", qsSb.toString())
            .putString("ten_band_hz_v3", hzSb.toString())
            .putString("ten_band_types_v3", typesSb.toString())
            .putString("active_source_type_v4", s.activeSourceType.name)
            .putInt("irs_wet_mix_v4", s.irsWetMix)
            .apply {
                if (s.activeOfficialEffect != null) {
                    putString("active_official_effect_v4", runCatching { gson.toJson(s.activeOfficialEffect) }.getOrNull())
                } else {
                    remove("active_official_effect_v4")
                }
                if (s.activeCustomEffectId != null) {
                    putString("active_custom_effect_id_v4", s.activeCustomEffectId)
                } else {
                    remove("active_custom_effect_id_v4")
                }
                putString("saved_custom_effects_v4", runCatching { gson.toJson(s.savedCustomEffects) }.getOrNull() ?: "[]")
                putString("favorite_official_effects_v4", runCatching { gson.toJson(s.favoriteOfficialEffects) }.getOrNull() ?: "[]")
            }

        val slotSb = StringBuilder(256)
        for (slotIdx in 0..2) {
            val slot = s.customPeqSlots.firstOrNull { it.slotIndex == slotIdx }
            if (slot != null) {
                slotSb.setLength(0)
                slotSb.append(slot.name.replace('|', ' ')).append('|')
                for (i in slot.tenBandLevels.indices) {
                    if (i > 0) slotSb.append(',')
                    slotSb.append(slot.tenBandLevels[i])
                }
                slotSb.append('|')
                for (i in slot.tenBandQFactors.indices) {
                    if (i > 0) slotSb.append(',')
                    appendFixed2(slotSb, slot.tenBandQFactors[i])
                }
                slotSb.append('|')
                for (i in slot.tenBandCenterHz.indices) {
                    if (i > 0) slotSb.append(',')
                    appendFixed1(slotSb, slot.tenBandCenterHz[i])
                }
                slotSb.append('|')
                for (i in slot.tenBandFilterTypes.indices) {
                    if (i > 0) slotSb.append(',')
                    slotSb.append(slot.tenBandFilterTypes[i].name)
                }
                slotSb.append('|').append(if (slot.preampGainDb.isFinite()) slot.preampGainDb.coerceIn(-12f, 12f) else 0f)
                    .append('|').append(slot.highPassHz)
                    .append('|').append(slot.lowPassHz)
                editor.putString("peq_custom_slot_$slotIdx", slotSb.toString())
            } else {
                editor.remove("peq_custom_slot_$slotIdx")
            }
        }
        editor.apply()
    }
}
