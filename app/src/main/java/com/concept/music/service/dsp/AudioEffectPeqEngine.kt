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


/**
 * 计算当前状态在 10 个中心频点上的综合等效频响曲线（单位 mB，-1000..+1000 对应 -10dB..+10dB）：
 * 同时融合 10 段参量均衡推杆、重低音下潜、低频瞬态冲击、截止频点、人声通透、齿音柔化、极高频空气泛音、胆机温暖度与等响度补偿。
 */
internal fun AudioEffectManager.computeEffectiveTenBandsMbImpl(state: AudioEffectState): List<Int> {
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

internal class CompiledPeqSnapshot(
    val stateRef: AudioEffectState,
    val sampleRate: Double,
    val activeCount: Int,
    // 扁平化存放最多 12 组归一化二阶系数: [b0, b1, b2, a1, a2] * activeCount
    val coeffs: DoubleArray
)

@Volatile
private var compiledPeqCache: CompiledPeqSnapshot? = null

private fun AudioEffectManager.getOrBuildCompiledPeq(state: AudioEffectState, sampleRate: Double): CompiledPeqSnapshot {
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
internal fun AudioEffectManager.evaluatePeqMagnitudesBatchImpl(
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
internal fun AudioEffectManager.evaluatePeqMagnitudeDbAtFrequencyImpl(
    freqHz: Double,
    state: AudioEffectState,
    sampleRate: Double = 48000.0
): Float {
    if (state.isAbBypassActive) return 0f
    val snapshot = getOrBuildCompiledPeq(state, sampleRate)
    return evalSnapshotAtFreq(snapshot, freqHz, sampleRate)
}

@Volatile
internal var lastActivePresetBeforeDisable: EffectPreset = EffectPreset.VIPER_3D

@Volatile
internal var lastActiveSourceTypeBeforeDisable: SoundEffectSourceType = SoundEffectSourceType.BUILTIN_PRESET

@Volatile
internal var hasPreservedStateBeforeDisable: Boolean = false

@Volatile
internal var volumeNormModifiedBeforeInit: Boolean = false

