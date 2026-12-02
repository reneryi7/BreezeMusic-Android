package com.concept.music.service

import android.content.Context
import android.content.SharedPreferences
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import com.concept.music.data.vip.VipManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt


object AudioEffectManager {
    private var prefs: SharedPreferences? = null
    private var currentSessionId: Int = 0
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 每次音效状态或详细调音参数修改时递增，供 `ConceptMasteringAudioProcessor` 在音频帧级别零延迟感知并重算 64-bit DSP 滤波器系数
     */
    val dspConfigVersion = AtomicLong(1L)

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
    val TEN_BAND_CENTER_HZ = doubleArrayOf(31.25, 62.5, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
    val DEFAULT_TEN_BAND_HZ: List<Float> = TOP_DEFAULT_TEN_BAND_HZ
    val DEFAULT_TEN_BAND_Q: List<Float> = TOP_DEFAULT_TEN_BAND_Q
    val DEFAULT_TEN_BAND_TYPES: List<PeqFilterType> = TOP_DEFAULT_TEN_BAND_TYPES
    val FIVE_BAND_FREQUENCIES = listOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz")

    val BASS_CUTOFF_OPTIONS = listOf(40, 55, 60, 75, 95, 110)

    private val _state = MutableStateFlow(AudioEffectState())
    val state = _state.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences("concept_audio_effects", Context.MODE_PRIVATE)
        loadFromPrefs()
    }

    /**
     * 结合 MakcRe/KuGouMusicApi 音效接口异步拉取酷狗官方与社区蝰蛇音效详情数据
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
        val f = freqHz.coerceIn(18.0, sampleRate * 0.48)
        val w = 2.0 * PI * f / sampleRate
        val cosW = cos(w)
        val cos2W = cos(2.0 * w)
        val sinW = sin(w)
        val sin2W = sin(2.0 * w)

        fun biquadMagDb(b0: Double, b1: Double, b2: Double, a1: Double, a2: Double): Double {
            val numRe = b0 + b1 * cosW + b2 * cos2W
            val numIm = -(b1 * sinW + b2 * sin2W)
            val denRe = 1.0 + a1 * cosW + a2 * cos2W
            val denIm = -(a1 * sinW + a2 * sin2W)
            val numSq = numRe * numRe + numIm * numIm
            val denSq = (denRe * denRe + denIm * denIm).coerceAtLeast(1e-18)
            return 10.0 * log10((numSq / denSq).coerceAtLeast(1e-12))
        }

        var totalDb = 0.0
        val gainsMb = state.tenBandLevels
        val qs = state.tenBandQFactors
        val centers = state.tenBandCenterHz
        val types = state.tenBandFilterTypes

        for (i in 0 until 10) {
            val gainDb = (gainsMb.getOrElse(i) { 0 }) / 100.0
            val fc = (centers.getOrElse(i) { DEFAULT_TEN_BAND_HZ[i] }).toDouble().coerceIn(20.0, sampleRate * 0.46)
            val q = (qs.getOrElse(i) { 1.20f }).toDouble().coerceIn(0.25, 10.0)
            val type = types.getOrElse(i) { PeqFilterType.PEAK }

            if (type == PeqFilterType.PEAK || type == PeqFilterType.LOW_SHELF || type == PeqFilterType.HIGH_SHELF) {
                if (abs(gainDb) < 0.03) continue
            }

            val w0 = 2.0 * PI * fc / sampleRate
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / (2.0 * q)

            var b0 = 1.0
            var b1 = 0.0
            var b2 = 0.0
            var a0 = 1.0
            var a1 = 0.0
            var a2 = 0.0

            when (type) {
                PeqFilterType.PEAK -> {
                    val A = 10.0.pow(gainDb / 40.0)
                    b0 = 1.0 + alpha * A
                    b1 = -2.0 * cosW0
                    b2 = 1.0 - alpha * A
                    a0 = 1.0 + alpha / A
                    a1 = -2.0 * cosW0
                    a2 = 1.0 - alpha / A
                }
                PeqFilterType.LOW_SHELF -> {
                    val A = 10.0.pow(gainDb / 40.0)
                    val sSlope = (q / 1.2).coerceIn(0.35, 2.5)
                    val alphaS = sinW0 / 2.0 * sqrt((A + 1.0 / A) * (1.0 / sSlope - 1.0) + 2.0)
                    val twoSqrtAAlpha = 2.0 * sqrt(A) * alphaS
                    b0 = A * ((A + 1.0) - (A - 1.0) * cosW0 + twoSqrtAAlpha)
                    b1 = 2.0 * A * ((A - 1.0) - (A + 1.0) * cosW0)
                    b2 = A * ((A + 1.0) - (A - 1.0) * cosW0 - twoSqrtAAlpha)
                    a0 = (A + 1.0) + (A - 1.0) * cosW0 + twoSqrtAAlpha
                    a1 = -2.0 * ((A - 1.0) + (A + 1.0) * cosW0)
                    a2 = (A + 1.0) + (A - 1.0) * cosW0 - twoSqrtAAlpha
                }
                PeqFilterType.HIGH_SHELF -> {
                    val A = 10.0.pow(gainDb / 40.0)
                    val sSlope = (q / 1.2).coerceIn(0.35, 2.5)
                    val alphaS = sinW0 / 2.0 * sqrt((A + 1.0 / A) * (1.0 / sSlope - 1.0) + 2.0)
                    val twoSqrtAAlpha = 2.0 * sqrt(A) * alphaS
                    b0 = A * ((A + 1.0) + (A - 1.0) * cosW0 + twoSqrtAAlpha)
                    b1 = -2.0 * A * ((A - 1.0) + (A + 1.0) * cosW0)
                    b2 = A * ((A + 1.0) + (A - 1.0) * cosW0 - twoSqrtAAlpha)
                    a0 = (A + 1.0) - (A - 1.0) * cosW0 + twoSqrtAAlpha
                    a1 = 2.0 * ((A - 1.0) - (A + 1.0) * cosW0)
                    a2 = (A + 1.0) - (A - 1.0) * cosW0 - twoSqrtAAlpha
                }
                PeqFilterType.NOTCH -> {
                    // 陷波深度可随负向增益调节，默认至少 -12dB 窄带陷波
                    val cutDb = if (gainDb < -0.5) gainDb else -10.0
                    val A = 10.0.pow(cutDb / 40.0)
                    val notchAlpha = sinW0 / (2.0 * (q * 2.2).coerceAtLeast(1.8))
                    b0 = 1.0 + notchAlpha * A
                    b1 = -2.0 * cosW0
                    b2 = 1.0 - notchAlpha * A
                    a0 = 1.0 + notchAlpha / A
                    a1 = -2.0 * cosW0
                    a2 = 1.0 - notchAlpha / A
                }
                PeqFilterType.BAND_PASS -> {
                    val focusDb = if (kotlin.math.abs(gainDb) >= 0.5) gainDb.coerceIn(-8.0, 8.0) else 3.0
                    val A = 10.0.pow(focusDb / 40.0)
                    val bpAlpha = sinW0 / (2.0 * (q * 1.35).coerceIn(0.5, 8.0))
                    b0 = 1.0 + bpAlpha * A
                    b1 = -2.0 * cosW0
                    b2 = 1.0 - bpAlpha * A
                    a0 = 1.0 + bpAlpha / A
                    a1 = -2.0 * cosW0
                    a2 = 1.0 - bpAlpha / A
                }
            }
            totalDb += biquadMagDb(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }

        // 高通滤波 (HPF) 频响叠加
        if (state.highPassCutoffHz in 20..120) {
            val w0 = 2.0 * PI * state.highPassCutoffHz / sampleRate
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * 0.7071)
            val b0 = (1.0 + cosW0) / 2.0
            val b1 = -(1.0 + cosW0)
            val b2 = (1.0 + cosW0) / 2.0
            val a0 = 1.0 + alpha
            val a1 = -2.0 * cosW0
            val a2 = 1.0 - alpha
            totalDb += biquadMagDb(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }

        // 低通滤波 (LPF) 频响叠加
        if (state.lowPassCutoffHz in 8000 until 19500) {
            val w0 = 2.0 * PI * state.lowPassCutoffHz / sampleRate
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * 0.7071)
            val b0 = (1.0 - cosW0) / 2.0
            val b1 = 1.0 - cosW0
            val b2 = (1.0 - cosW0) / 2.0
            val a0 = 1.0 + alpha
            val a1 = -2.0 * cosW0
            val a2 = 1.0 - alpha
            totalDb += biquadMagDb(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }

        return totalDb.toFloat().coerceIn(-15f, 15f)
    }

    @Volatile
    private var lastActivePresetBeforeDisable: EffectPreset = EffectPreset.VIPER_3D

    @Volatile
    private var hasPreservedStateBeforeDisable: Boolean = false

    @Volatile
    private var volumeNormModifiedBeforeInit: Boolean = false

    private fun resolveActivePresetWhenTuning(current: EffectPreset): EffectPreset =
        if (current == EffectPreset.OFF) EffectPreset.CUSTOM else current

    fun setEnabled(enabled: Boolean) {
        val cur = _state.value
        if (!enabled) {
            if (cur.currentPreset != EffectPreset.OFF) {
                lastActivePresetBeforeDisable = cur.currentPreset
                hasPreservedStateBeforeDisable = true
            }
            _state.value = cur.copy(
                isEnabled = false,
                currentPreset = EffectPreset.OFF,
                isAbBypassActive = false
            )
            applyCurrentState()
            saveToPrefs()
            return
        }
        val targetPreset = when {
            cur.currentPreset != EffectPreset.OFF -> cur.currentPreset
            lastActivePresetBeforeDisable != EffectPreset.OFF -> lastActivePresetBeforeDisable
            else -> EffectPreset.VIPER_3D
        }
        if (targetPreset == EffectPreset.CUSTOM || (cur.currentPreset == EffectPreset.OFF && hasPreservedStateBeforeDisable)) {
            // 保护用户自定义 PEQ 与命名预设上的声场微调参数，关闭再开启总开关时不调用 setPreset 覆写任何微调
            hasPreservedStateBeforeDisable = false
            _state.value = cur.copy(
                isEnabled = true,
                currentPreset = targetPreset,
                isAbBypassActive = false
            )
            applyCurrentState()
            saveToPrefs()
        } else if (cur.currentPreset == EffectPreset.OFF) {
            setPreset(targetPreset)
        } else {
            _state.value = cur.copy(isEnabled = true, currentPreset = targetPreset, isAbBypassActive = false)
            applyCurrentState()
            saveToPrefs()
        }
    }

    fun setPreset(preset: EffectPreset) {
        if (preset != EffectPreset.OFF) {
            lastActivePresetBeforeDisable = preset
            hasPreservedStateBeforeDisable = false
        } else {
            hasPreservedStateBeforeDisable = false
        }
        val p = profileForPreset(preset)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = preset != EffectPreset.OFF,
            currentPreset = preset,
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
        applyCurrentState()
        saveToPrefs()
    }

    /**
     * 仅将 10 段参量均衡器 (PEQ) 与高/低通滤波器及前置增益归零，完全保留声场调音参数。
     */
    fun resetPeqOnly() {
        val cur = _state.value
        val nextPreset = if (cur.isEnabled) EffectPreset.CUSTOM else cur.currentPreset
        if (nextPreset != EffectPreset.OFF) {
            lastActivePresetBeforeDisable = nextPreset
        }
        _state.value = cur.copy(
            currentPreset = nextPreset,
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
        applyCurrentState()
        saveToPrefs()
    }

    fun resetCurrentPresetToDefault() {
        val current = _state.value.currentPreset
        _state.value = _state.value.copy(
            tenBandQFactors = DEFAULT_TEN_BAND_Q,
            tenBandCenterHz = DEFAULT_TEN_BAND_HZ,
            tenBandFilterTypes = DEFAULT_TEN_BAND_TYPES,
            highPassCutoffHz = 0,
            lowPassCutoffHz = 20000,
            preampGainDb = 0f,
            isAbBypassActive = false
        )
        if (current != EffectPreset.CUSTOM && current != EffectPreset.OFF) {
            setPreset(current)
        } else {
            setPreset(EffectPreset.FLAT)
        }
    }

    fun setCustomBandLevel(bandIndex: Int, levelMb: Int) {
        val currentBands = _state.value.bandLevels.toMutableList()
        if (bandIndex in currentBands.indices) {
            currentBands[bandIndex] = levelMb.coerceIn(-1000, 1000)
            _state.value = _state.value.copy(
                isEnabled = true,
                currentPreset = EffectPreset.CUSTOM,
                bandLevels = currentBands,
                tenBandLevels = expandFiveToTenBands(currentBands)
            )
            applyCurrentState()
            saveToPrefs()
        }
    }

    fun setTenBandLevel(tenBandIndex: Int, levelMb: Int) {
        val currentTen = _state.value.tenBandLevels.toMutableList().let {
            if (it.size == 10) it else defaultTenBandsForPreset(_state.value.currentPreset).toMutableList()
        }
        if (tenBandIndex in currentTen.indices) {
            currentTen[tenBandIndex] = levelMb.coerceIn(-1000, 1000)
            val mappedFive = compressTenToFiveBands(currentTen)
            _state.value = _state.value.copy(
                isEnabled = true,
                currentPreset = EffectPreset.CUSTOM,
                selectedPeqBandIndex = tenBandIndex,
                bandLevels = mappedFive,
                tenBandLevels = currentTen
            )
            applyCurrentState()
            saveToPrefs()
        }
    }

    fun setSelectedPeqBandIndex(index: Int) {
        val idx = index.coerceIn(0, 9)
        _state.value = _state.value.copy(selectedPeqBandIndex = idx)
    }

    fun setTenBandQFactor(bandIndex: Int, qFactor: Float) {
        val cur = _state.value
        val qs = cur.tenBandQFactors.toMutableList().let {
            if (it.size == 10) it else DEFAULT_TEN_BAND_Q.toMutableList()
        }
        if (bandIndex in qs.indices) {
            qs[bandIndex] = ((qFactor.coerceIn(0.30f, 8.00f) * 20f).toInt() / 20f)
            _state.value = cur.copy(
                isEnabled = true,
                currentPreset = EffectPreset.CUSTOM,
                selectedPeqBandIndex = bandIndex,
                tenBandQFactors = qs
            )
            applyCurrentState()
            saveToPrefs()
        }
    }

    fun setTenBandCenterFrequency(bandIndex: Int, freqHz: Float) {
        val cur = _state.value
        val freqs = cur.tenBandCenterHz.toMutableList().let {
            if (it.size == 10) it else DEFAULT_TEN_BAND_HZ.toMutableList()
        }
        if (bandIndex in freqs.indices) {
            val defaultFc = DEFAULT_TEN_BAND_HZ[bandIndex]
            val minFc = (defaultFc * 0.55f).coerceAtLeast(20f)
            val maxFc = (defaultFc * 1.80f).coerceAtMost(20000f)
            freqs[bandIndex] = freqHz.coerceIn(minFc, maxFc)
            _state.value = cur.copy(
                isEnabled = true,
                currentPreset = EffectPreset.CUSTOM,
                selectedPeqBandIndex = bandIndex,
                tenBandCenterHz = freqs
            )
            applyCurrentState()
            saveToPrefs()
        }
    }

    fun setTenBandFilterType(bandIndex: Int, filterType: PeqFilterType) {
        val cur = _state.value
        val types = cur.tenBandFilterTypes.toMutableList().let {
            if (it.size == 10) it else DEFAULT_TEN_BAND_TYPES.toMutableList()
        }
        if (bandIndex in types.indices) {
            types[bandIndex] = filterType
            _state.value = cur.copy(
                isEnabled = true,
                currentPreset = EffectPreset.CUSTOM,
                selectedPeqBandIndex = bandIndex,
                tenBandFilterTypes = types
            )
            applyCurrentState()
            saveToPrefs()
        }
    }

    fun setHighPassCutoffHz(cutoffHz: Int) {
        val hz = if (cutoffHz < 20) 0 else cutoffHz.coerceIn(20, 120)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            highPassCutoffHz = hz
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setLowPassCutoffHz(cutoffHz: Int) {
        val hz = cutoffHz.coerceIn(8000, 20000)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            lowPassCutoffHz = hz
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setAbBypassActive(bypass: Boolean) {
        _state.value = _state.value.copy(isAbBypassActive = bypass)
        dspConfigVersion.incrementAndGet()
    }

    fun applyAudiophileTargetCurve(target: AudiophileTargetCurve) {
        val cur = _state.value
        val mappedFive = compressTenToFiveBands(target.tenBandMb)
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = EffectPreset.CUSTOM,
            isAbBypassActive = false,
            bandLevels = mappedFive,
            tenBandLevels = target.tenBandMb,
            tenBandQFactors = target.tenBandQ,
            tenBandCenterHz = DEFAULT_TEN_BAND_HZ,
            tenBandFilterTypes = target.tenBandTypes
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun saveCustomPeqSlot(slotIndex: Int, customName: String = "自定义调音 ${('A' + slotIndex.coerceIn(0, 2))}") {
        val idx = slotIndex.coerceIn(0, 2)
        val cur = _state.value
        val newSlot = CustomPeqSlot(
            slotIndex = idx,
            name = customName.ifBlank { "自定义调音 ${('A' + idx)}" },
            tenBandLevels = cur.tenBandLevels,
            tenBandQFactors = cur.tenBandQFactors,
            tenBandCenterHz = cur.tenBandCenterHz,
            tenBandFilterTypes = cur.tenBandFilterTypes,
            preampGainDb = cur.preampGainDb,
            highPassHz = cur.highPassCutoffHz,
            lowPassHz = cur.lowPassCutoffHz
        )
        val updated = cur.customPeqSlots.filterNot { it.slotIndex == idx }.plus(newSlot).sortedBy { it.slotIndex }
        _state.value = cur.copy(customPeqSlots = updated)
        saveToPrefs()
    }

    fun loadCustomPeqSlot(slotIndex: Int): Boolean {
        val cur = _state.value
        val slot = cur.customPeqSlots.firstOrNull { it.slotIndex == slotIndex } ?: return false
        val mappedFive = compressTenToFiveBands(slot.tenBandLevels)
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = EffectPreset.CUSTOM,
            isAbBypassActive = false,
            bandLevels = mappedFive,
            tenBandLevels = slot.tenBandLevels,
            tenBandQFactors = slot.tenBandQFactors,
            tenBandCenterHz = slot.tenBandCenterHz,
            tenBandFilterTypes = slot.tenBandFilterTypes,
            preampGainDb = slot.preampGainDb,
            highPassCutoffHz = slot.highPassHz,
            lowPassCutoffHz = slot.lowPassHz
        )
        applyCurrentState()
        saveToPrefs()
        return true
    }

    /**
     * 删除/重置指定自定义参量均衡记忆槽位 (0..2 对应槽位 A/B/C)
     */
    fun deleteCustomPeqSlot(slotIndex: Int): Boolean {
        val idx = slotIndex.coerceIn(0, 2)
        val cur = _state.value
        val existed = cur.customPeqSlots.any { it.slotIndex == idx }
        val updated = cur.customPeqSlots.filterNot { it.slotIndex == idx }
        _state.value = cur.copy(customPeqSlots = updated)
        prefs?.edit()?.remove("peq_custom_slot_$idx")?.apply()
        saveToPrefs()
        return existed
    }

    /**
     * 一键清空全部自定义参量均衡记忆槽位 (A/B/C)
     */
    fun clearAllCustomPeqSlots() {
        val cur = _state.value
        _state.value = cur.copy(customPeqSlots = emptyList())
        prefs?.edit()
            ?.remove("peq_custom_slot_0")
            ?.remove("peq_custom_slot_1")
            ?.remove("peq_custom_slot_2")
            ?.apply()
        saveToPrefs()
    }

    fun setBassBoostStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            bassBoostStrength = s
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setBassPunchStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            bassPunchStrength = s
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setBassCutoffHz(cutoffHz: Int) {
        val c = cutoffHz.coerceIn(40, 120)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            bassCutoffHz = c
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setVirtualizerStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            virtualizerStrength = s
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setSoundstageDepthStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            soundstageDepthStrength = s
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setCrossfeedStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            crossfeedStrength = s
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setVocalClarityStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            vocalClarityStrength = s
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setDeEsserStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            deEsserStrength = s
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setTrebleAirStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            trebleAirStrength = s
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setAnalogWarmthStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            analogWarmthStrength = s
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setTransientAttackStrength(strength: Int) {
        val s = strength.coerceIn(0, 1000)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            transientAttackStrength = s
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setSurroundRotationSpeed(speed: Int) {
        val s = speed.coerceIn(0, 100)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            surroundRotationSpeed = s
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setLoudnessGain(gainMb: Int) {
        val g = gainMb.coerceIn(0, 1500)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            loudnessGainMb = g
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setPreampGainDb(gainDb: Float) {
        val g = gainDb.coerceIn(-12f, 12f)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            preampGainDb = g
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setChannelBalance(balance: Float) {
        val b = balance.coerceIn(-1f, 1f)
        _state.value = _state.value.copy(
            channelBalance = b
        )
        dspConfigVersion.incrementAndGet()
        saveToPrefs()
    }

    fun setAntiClippingEnabled(enabled: Boolean) {
        _state.value = _state.value.copy(antiClippingEnabled = enabled)
        applyCurrentState()
        saveToPrefs()
    }

    fun setEqualLoudnessCompensation(enabled: Boolean) {
        _state.value = _state.value.copy(equalLoudnessCompensation = enabled)
        applyCurrentState()
        saveToPrefs()
    }

    fun setVolumeNormalizationEnabled(enabled: Boolean) {
        volumeNormModifiedBeforeInit = true
        _state.value = _state.value.copy(volumeNormalizationEnabled = enabled)
        dspConfigVersion.incrementAndGet()
        saveToPrefs()
    }

    /**
     * 车载会话期间临时启用跨曲目智能响度均衡（不覆写用户日常 SharedPreferences 配置，下车自动由快照还原）
     */
    internal fun setVolumeNormalizationTransientForCar(enabled: Boolean) {
        if (_state.value.volumeNormalizationEnabled != enabled) {
            _state.value = _state.value.copy(volumeNormalizationEnabled = enabled)
            dspConfigVersion.incrementAndGet()
        }
    }

    fun applyCarCabinOverlay(overlay: CarCabinDspOverlay) {
        carCabinOverlay = overlay
        dspConfigVersion.incrementAndGet()
    }

    fun clearCarCabinOverlay() {
        if (carCabinOverlay.active || carCabinOverlay.mode != CarCabinAcousticMode.DIRECT_BYPASS) {
            carCabinOverlay = CarCabinDspOverlay.Disabled
            dspConfigVersion.incrementAndGet()
        }
    }

    internal fun resetForTest() {
        carCabinOverlay = CarCabinDspOverlay.Disabled
        volumeNormModifiedBeforeInit = false
        _state.value = AudioEffectState()
        dspConfigVersion.incrementAndGet()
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
        val cur = _state.value
        val defaultWet = if (mode == ReverbMode.NONE) 0 else (mode.wetMix * 1000f).toInt().coerceIn(120, 480)
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            reverbMode = mode,
            reverbWetMix = if (cur.reverbWetMix == 0 && mode != ReverbMode.NONE) defaultWet else cur.reverbWetMix
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setReverbWetMix(wetPermille: Int) {
        val w = wetPermille.coerceIn(0, 1000)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            reverbWetMix = w
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setReverbPreDelayMs(preDelayMs: Int) {
        val pd = preDelayMs.coerceIn(0, 80)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            reverbPreDelayMs = pd
        )
        applyCurrentState()
        saveToPrefs()
    }

    fun setReverbDamping(dampingPermille: Int) {
        val d = dampingPermille.coerceIn(0, 1000)
        val cur = _state.value
        _state.value = cur.copy(
            isEnabled = true,
            currentPreset = resolveActivePresetWhenTuning(cur.currentPreset),
            reverbDamping = d
        )
        applyCurrentState()
        saveToPrefs()
    }

    private fun applyCurrentState() {
        dspConfigVersion.incrementAndGet()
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

        val bass = p.getInt("bass_v2", defaultProf.bass)
        val punch = p.getInt("bass_punch_v3", defaultProf.punch)
        val cutoffHz = p.getInt("bass_cutoff_v2", defaultProf.cutoffHz)
        val virt = p.getInt("virt_v2", defaultProf.virt)
        val depth = p.getInt("depth_v3", defaultProf.depth)
        val crossfeed = p.getInt("crossfeed_v3", defaultProf.crossfeed)
        val clarity = p.getInt("clarity_v2", defaultProf.clarity)
        val deEsser = p.getInt("de_esser_v3", defaultProf.deEsser)
        val air = p.getInt("treble_air_v3", defaultProf.air)
        val warmth = p.getInt("warmth_v2", defaultProf.warmth)
        val transientAttack = p.getInt("transient_attack_v3", defaultProf.transientAttack)
        val rotSpeed = p.getInt("rot_speed_v2", defaultProf.rotationSpeed)
        val loudness = p.getInt("loudness_v2", defaultProf.loudness)
        val preamp = p.getFloat("preamp_db_v2", 0f)
        val balance = p.getFloat("channel_balance_v2", 0f)
        val antiClip = p.getBoolean("anti_clip_v2", true)
        val eqLoudness = p.getBoolean("eq_loudness_comp_v2", false)
        val persistedVolNorm = p.getBoolean("vol_norm_v2", true)
        val reverbName = p.getString("reverb_v2", defaultProf.reverb.name) ?: defaultProf.reverb.name
        val reverb = runCatching { ReverbMode.valueOf(reverbName) }.getOrDefault(ReverbMode.NONE)
        val reverbWet = p.getInt("reverb_wet_v3", defaultProf.reverbWet)
        val reverbPreDelay = p.getInt("reverb_predelay_v3", defaultProf.reverbPreDelay)
        val reverbDamp = p.getInt("reverb_damp_v3", defaultProf.reverbDamp)
        val hpfHz = p.getInt("peq_hpf_v3", 0)
        val lpfHz = p.getInt("peq_lpf_v3", 20000)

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
            val parsed = qsRaw.split(",").mapNotNull { it.trim().toFloatOrNull()?.coerceIn(0.30f, 8.00f) }
            if (parsed.size == 10) parsed else DEFAULT_TEN_BAND_Q
        } else DEFAULT_TEN_BAND_Q

        val hzRaw = p.getString("ten_band_hz_v3", null)
        val restoredHz = if (!hzRaw.isNullOrBlank()) {
            val parsed = hzRaw.split(",").mapNotNull { it.trim().toFloatOrNull()?.coerceIn(20f, 20000f) }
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
                val sLevels = parts[1].split(",").mapNotNull { it.toIntOrNull() }
                val sQs = parts[2].split(",").mapNotNull { it.toFloatOrNull() }
                val sHz = parts[3].split(",").mapNotNull { it.toFloatOrNull() }
                val sTypes = parts[4].split(",").map { runCatching { PeqFilterType.valueOf(it) }.getOrDefault(PeqFilterType.PEAK) }
                val sPreamp = parts.getOrNull(5)?.toFloatOrNull() ?: 0f
                val sHpf = parts.getOrNull(6)?.toIntOrNull() ?: 0
                val sLpf = parts.getOrNull(7)?.toIntOrNull() ?: 20000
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

        _state.update { cur ->
            val resolvedVolNorm = if (volumeNormModifiedBeforeInit) {
                cur.volumeNormalizationEnabled
            } else {
                persistedVolNorm
            }
            AudioEffectState(
                isEnabled = enabled && activePreset != EffectPreset.OFF,
                currentPreset = activePreset,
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
                syncingOnlineEffects = cur.syncingOnlineEffects
            )
        }
        dspConfigVersion.incrementAndGet()
    }

    private fun saveToPrefs() {
        val p = prefs ?: return
        val s = _state.value
        val tenBandsSerialized = (0 until 10).joinToString(",") { idx ->
            (s.tenBandLevels.getOrNull(idx) ?: 0).coerceIn(-1000, 1000).toString()
        }
        val qsSerialized = (0 until 10).joinToString(",") { idx ->
            String.format(java.util.Locale.US, "%.2f", (s.tenBandQFactors.getOrNull(idx) ?: 1.20f).coerceIn(0.30f, 8.00f))
        }
        val hzSerialized = (0 until 10).joinToString(",") { idx ->
            String.format(java.util.Locale.US, "%.1f", (s.tenBandCenterHz.getOrNull(idx) ?: DEFAULT_TEN_BAND_HZ[idx]).coerceIn(20f, 20000f))
        }
        val typesSerialized = (0 until 10).joinToString(",") { idx ->
            (s.tenBandFilterTypes.getOrNull(idx) ?: PeqFilterType.PEAK).name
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
            .putFloat("preamp_db_v2", s.preampGainDb)
            .putFloat("channel_balance_v2", s.channelBalance)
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
            .putString("ten_bands_v3", tenBandsSerialized)
            .putString("ten_band_qs_v3", qsSerialized)
            .putString("ten_band_hz_v3", hzSerialized)
            .putString("ten_band_types_v3", typesSerialized)

        for (slotIdx in 0..2) {
            val slot = s.customPeqSlots.firstOrNull { it.slotIndex == slotIdx }
            if (slot != null) {
                val serializedSlot = listOf(
                    slot.name.replace("|", " "),
                    slot.tenBandLevels.joinToString(","),
                    slot.tenBandQFactors.joinToString(",") { String.format(java.util.Locale.US, "%.2f", it) },
                    slot.tenBandCenterHz.joinToString(",") { String.format(java.util.Locale.US, "%.1f", it) },
                    slot.tenBandFilterTypes.joinToString(",") { it.name },
                    slot.preampGainDb.toString(),
                    slot.highPassHz.toString(),
                    slot.lowPassHz.toString()
                ).joinToString("|")
                editor.putString("peq_custom_slot_$slotIdx", serializedSlot)
            } else {
                editor.remove("peq_custom_slot_$slotIdx")
            }
        }
        editor.apply()
    }
}
