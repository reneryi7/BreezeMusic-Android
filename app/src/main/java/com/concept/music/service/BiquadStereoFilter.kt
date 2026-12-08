package com.concept.music.service

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 64-bit 双精度系数双二阶滤波器 (Direct Form I Biquad Filter)
 * 用于 10 段参量均衡器 (PEQ)、重低音截止谐振 (45/60/85Hz)、人声通透激励与胆机温暖度塑形
 */
internal class BiquadStereoFilter {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0

    var isBypass: Boolean = true
        private set

    // 采用 Direct Form I 状态变量（直接存储真实历史输入/输出采样 x1,x2,y1,y2），
    // 当用户在播放途中实时拖动 PEQ 推杆、修改 Q 值或切换音效预设时，系数更新不会引发内部状态阶跃爆音 (Zero-Zipper Noise)
    private var x1L = 0.0
    private var x2L = 0.0
    private var y1L = 0.0
    private var y2L = 0.0

    private var x1R = 0.0
    private var x2R = 0.0
    private var y1R = 0.0
    private var y2R = 0.0

    fun resetState() {
        x1L = 0.0; x2L = 0.0; y1L = 0.0; y2L = 0.0
        x1R = 0.0; x2R = 0.0; y1R = 0.0; y2R = 0.0
    }

    fun setBypass() {
        b0 = 1.0
        b1 = 0.0
        b2 = 0.0
        a1 = 0.0
        a2 = 0.0
        isBypass = true
    }

    private fun applyNormalizedCoefficients(nb0: Double, nb1: Double, nb2: Double, na1: Double, na2: Double) {
        if (nb0.isFinite() && nb1.isFinite() && nb2.isFinite() && na1.isFinite() && na2.isFinite()) {
            b0 = nb0
            b1 = nb1
            b2 = nb2
            a1 = na1
            a2 = na2
            isBypass = false
        } else {
            setBypass()
        }
    }

    fun configurePeaking(freqHz: Double, sampleRate: Int, gainDb: Double, q: Double = 1.414) {
        if (sampleRate <= 0 || !freqHz.isFinite() || !gainDb.isFinite() || !q.isFinite() || abs(gainDb) < 0.04) {
            setBypass()
            return
        }
        val nyquistLimit = sampleRate * 0.45
        if (freqHz >= nyquistLimit || nyquistLimit <= 18.0) {
            setBypass()
            return
        }
        val fc = freqHz.coerceIn(18.0, nyquistLimit)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * fc / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceIn(0.25, 10.0))

        val a0 = 1.0 + alpha / a
        if (!a0.isFinite() || abs(a0) < 1e-18) {
            setBypass()
            return
        }
        val invA0 = 1.0 / a0
        applyNormalizedCoefficients(
            nb0 = (1.0 + alpha * a) * invA0,
            nb1 = (-2.0 * cosW0) * invA0,
            nb2 = (1.0 - alpha * a) * invA0,
            na1 = (-2.0 * cosW0) * invA0,
            na2 = (1.0 - alpha / a) * invA0
        )
    }

    fun configureLowShelf(freqHz: Double, sampleRate: Int, gainDb: Double, slope: Double = 0.90) {
        if (sampleRate <= 0 || !freqHz.isFinite() || !gainDb.isFinite() || !slope.isFinite() || abs(gainDb) < 0.04) {
            setBypass()
            return
        }
        val nyquistLimit = sampleRate * 0.45
        if (freqHz >= nyquistLimit || nyquistLimit <= 18.0) {
            setBypass()
            return
        }
        val fc = freqHz.coerceIn(18.0, nyquistLimit)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * fc / sampleRate
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val s = slope.coerceIn(0.35, 2.5)
        val alpha = (sinW0 / 2.0) * sqrt(((a + 1.0 / a) * (1.0 / s - 1.0) + 2.0).coerceAtLeast(0.0))
        val twoSqrtAAlpha = 2.0 * sqrt(a.coerceAtLeast(0.0)) * alpha

        val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
        if (!a0.isFinite() || abs(a0) < 1e-18) {
            setBypass()
            return
        }
        val invA0 = 1.0 / a0
        applyNormalizedCoefficients(
            nb0 = (a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)) * invA0,
            nb1 = (2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)) * invA0,
            nb2 = (a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)) * invA0,
            na1 = (-2.0 * ((a - 1.0) + (a + 1.0) * cosW0)) * invA0,
            na2 = ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) * invA0
        )
    }

    fun configureHighShelf(freqHz: Double, sampleRate: Int, gainDb: Double, slope: Double = 0.85) {
        if (sampleRate <= 0 || !freqHz.isFinite() || !gainDb.isFinite() || !slope.isFinite() || abs(gainDb) < 0.04) {
            setBypass()
            return
        }
        val nyquistLimit = sampleRate * 0.45
        if (freqHz >= nyquistLimit || nyquistLimit <= 200.0) {
            setBypass()
            return
        }
        val fc = freqHz.coerceIn(200.0, nyquistLimit)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * fc / sampleRate
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val s = slope.coerceIn(0.35, 2.5)
        val alpha = (sinW0 / 2.0) * sqrt(((a + 1.0 / a) * (1.0 / s - 1.0) + 2.0).coerceAtLeast(0.0))
        val twoSqrtAAlpha = 2.0 * sqrt(a.coerceAtLeast(0.0)) * alpha

        val a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
        if (!a0.isFinite() || abs(a0) < 1e-18) {
            setBypass()
            return
        }
        val invA0 = 1.0 / a0
        applyNormalizedCoefficients(
            nb0 = (a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)) * invA0,
            nb1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)) * invA0,
            nb2 = (a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)) * invA0,
            na1 = (2.0 * ((a - 1.0) - (a + 1.0) * cosW0)) * invA0,
            na2 = ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha) * invA0
        )
    }

    fun configureNotch(freqHz: Double, sampleRate: Int, gainDb: Double, q: Double = 2.5) {
        if (sampleRate <= 0 || !freqHz.isFinite() || !gainDb.isFinite() || !q.isFinite() || freqHz >= sampleRate * 0.45) {
            setBypass()
            return
        }
        val cutDb = if (gainDb < -0.5) gainDb else -10.0
        configurePeaking(freqHz, sampleRate, cutDb, (q * 2.2).coerceIn(1.8, 10.0))
    }

    fun configureLowPass(freqHz: Double, sampleRate: Int, q: Double = 0.7071) {
        if (sampleRate <= 0 || !freqHz.isFinite() || !q.isFinite()) {
            setBypass()
            return
        }
        val nyquistLimit = sampleRate * 0.45
        if (freqHz >= nyquistLimit || nyquistLimit <= 20.0) {
            setBypass()
            return
        }
        val fc = freqHz.coerceIn(20.0, nyquistLimit)
        val w0 = 2.0 * PI * fc / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceIn(0.4, 4.0))

        val a0 = 1.0 + alpha
        if (!a0.isFinite() || abs(a0) < 1e-18) {
            setBypass()
            return
        }
        val invA0 = 1.0 / a0
        applyNormalizedCoefficients(
            nb0 = ((1.0 - cosW0) * 0.5) * invA0,
            nb1 = (1.0 - cosW0) * invA0,
            nb2 = ((1.0 - cosW0) * 0.5) * invA0,
            na1 = (-2.0 * cosW0) * invA0,
            na2 = (1.0 - alpha) * invA0
        )
    }

    fun configureHighPass(freqHz: Double, sampleRate: Int, q: Double = 0.7071) {
        if (sampleRate <= 0 || !freqHz.isFinite() || !q.isFinite()) {
            setBypass()
            return
        }
        val nyquistLimit = sampleRate * 0.45
        if (freqHz >= nyquistLimit || nyquistLimit <= 16.0) {
            setBypass()
            return
        }
        val fc = freqHz.coerceIn(16.0, nyquistLimit)
        val w0 = 2.0 * PI * fc / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceIn(0.4, 4.0))

        val a0 = 1.0 + alpha
        if (!a0.isFinite() || abs(a0) < 1e-18) {
            setBypass()
            return
        }
        val invA0 = 1.0 / a0
        applyNormalizedCoefficients(
            nb0 = ((1.0 + cosW0) * 0.5) * invA0,
            nb1 = -(1.0 + cosW0) * invA0,
            nb2 = ((1.0 + cosW0) * 0.5) * invA0,
            na1 = (-2.0 * cosW0) * invA0,
            na2 = (1.0 - alpha) * invA0
        )
    }

    /**
     * 全链路 64-bit 双精度块主序立体声滤波（L/R 交错释放 CPU 双通道 FMA 指令级并行 ILP=2，
     * 5 系数 + 8 状态全驻寄存器，零内循环分支并在块尾执行非规格化数清理与极端越界保护）。
     */
    fun processBlockStereo(bufL: DoubleArray, bufR: DoubleArray, frames: Int) {
        if (isBypass || frames <= 0) return
        val lb0 = b0
        val lb1 = b1
        val lb2 = b2
        val la1 = a1
        val la2 = a2

        var lx1 = x1L
        var lx2 = x2L
        var ly1 = y1L
        var ly2 = y2L

        var rx1 = x1R
        var rx2 = x2R
        var ry1 = y1R
        var ry2 = y2R

        var i = 0
        while (i < frames) {
            val inL = bufL[i]
            val inR = bufR[i]
            val outL = lb0 * inL + lb1 * lx1 + lb2 * lx2 - la1 * ly1 - la2 * ly2
            val outR = lb0 * inR + lb1 * rx1 + lb2 * rx2 - la1 * ry1 - la2 * ry2
            lx2 = lx1
            lx1 = inL
            ly2 = ly1
            ly1 = outL
            rx2 = rx1
            rx1 = inR
            ry2 = ry1
            ry1 = outR
            bufL[i] = outL
            bufR[i] = outR
            i++
        }

        // 极端输入防发散自愈保护（常规输入下零触发，避免每样本分支打断流水线）
        if (!(ly1 >= -4.0 && ly1 <= 4.0) || !(ry1 >= -4.0 && ry1 <= 4.0) ||
            !(ly2 >= -4.0 && ly2 <= 4.0) || !(ry2 >= -4.0 && ry2 <= 4.0)
        ) {
            for (k in 0 until frames) {
                val vl = bufL[k]
                if (!(vl >= -4.0 && vl <= 4.0)) bufL[k] = if (vl.isFinite()) vl.coerceIn(-4.0, 4.0) else 0.0
                val vr = bufR[k]
                if (!(vr >= -4.0 && vr <= 4.0)) bufR[k] = if (vr.isFinite()) vr.coerceIn(-4.0, 4.0) else 0.0
            }
            if (!(ly1 >= -4.0 && ly1 <= 4.0)) ly1 = if (ly1.isFinite()) ly1.coerceIn(-4.0, 4.0) else 0.0
            if (!(ly2 >= -4.0 && ly2 <= 4.0)) ly2 = if (ly2.isFinite()) ly2.coerceIn(-4.0, 4.0) else 0.0
            if (!(ry1 >= -4.0 && ry1 <= 4.0)) ry1 = if (ry1.isFinite()) ry1.coerceIn(-4.0, 4.0) else 0.0
            if (!(ry2 >= -4.0 && ry2 <= 4.0)) ry2 = if (ry2.isFinite()) ry2.coerceIn(-4.0, 4.0) else 0.0
            if (!lx1.isFinite()) lx1 = 0.0
            if (!lx2.isFinite()) lx2 = 0.0
            if (!rx1.isFinite()) rx1 = 0.0
            if (!rx2.isFinite()) rx2 = 0.0
        }

        // 块尾清除 IEEE-754 次正规数 (Denormal Flush) 与非有限值自愈
        x1L = if (!lx1.isFinite() || abs(lx1) < 1e-18) 0.0 else lx1
        x2L = if (!lx2.isFinite() || abs(lx2) < 1e-18) 0.0 else lx2
        y1L = if (!ly1.isFinite() || abs(ly1) < 1e-18) 0.0 else ly1
        y2L = if (!ly2.isFinite() || abs(ly2) < 1e-18) 0.0 else ly2
        x1R = if (!rx1.isFinite() || abs(rx1) < 1e-18) 0.0 else rx1
        x2R = if (!rx2.isFinite() || abs(rx2) < 1e-18) 0.0 else rx2
        y1R = if (!ry1.isFinite() || abs(ry1) < 1e-18) 0.0 else ry1
        y2R = if (!ry2.isFinite() || abs(ry2) < 1e-18) 0.0 else ry2
    }

    /**
     * 单声道 64-bit 块主序滤波。
     */
    fun processBlockMono(buf: DoubleArray, frames: Int) {
        if (isBypass || frames <= 0) return
        val lb0 = b0
        val lb1 = b1
        val lb2 = b2
        val la1 = a1
        val la2 = a2

        var lx1 = x1L
        var lx2 = x2L
        var ly1 = y1L
        var ly2 = y2L

        var i = 0
        while (i < frames) {
            val inL = buf[i]
            var outL = lb0 * inL + lb1 * lx1 + lb2 * lx2 - la1 * ly1 - la2 * ly2
            if (!(outL >= -4.0 && outL <= 4.0)) {
                outL = if (outL.isFinite()) outL.coerceIn(-4.0, 4.0) else 0.0
            }
            lx2 = lx1
            lx1 = inL
            ly2 = ly1
            ly1 = outL
            buf[i] = outL
            i++
        }

        x1L = if (abs(lx1) < 1e-18) 0.0 else lx1
        x2L = if (abs(lx2) < 1e-18) 0.0 else lx2
        y1L = if (abs(ly1) < 1e-18) 0.0 else ly1
        y2L = if (abs(ly2) < 1e-18) 0.0 else ly2
    }

    fun processLeft(x: Float): Float {
        if (isBypass) return x
        val inD = x.toDouble()
        var y = b0 * inD + b1 * x1L + b2 * x2L - a1 * y1L - a2 * y2L
        if (!(y >= -4.0 && y <= 4.0)) {
            y = if (y.isFinite()) y.coerceIn(-4.0, 4.0) else 0.0
        }
        x2L = x1L
        x1L = inD
        y2L = y1L
        y1L = y
        return y.toFloat()
    }

    fun processRight(x: Float): Float {
        if (isBypass) return x
        val inD = x.toDouble()
        var y = b0 * inD + b1 * x1R + b2 * x2R - a1 * y1R - a2 * y2R
        if (!(y >= -4.0 && y <= 4.0)) {
            y = if (y.isFinite()) y.coerceIn(-4.0, 4.0) else 0.0
        }
        x2R = x1R
        x1R = inD
        y2R = y1R
        y1R = y
        return y.toFloat()
    }
}

/**
 * 频带净化立体声 Schroeder/Freeverb 房间/大厅混响网络（4 并联阻尼梳状滤波器 + 2 级全通扩散器 + 0~80ms 独立预延迟）
 */
internal class StereoSchroederReverb {
    private val reverbInputHpf = BiquadStereoFilter()
    private val reverbInputLpf = BiquadStereoFilter()

    private val maxPreDelaySamples = 8192
    private val preDelayMask = maxPreDelaySamples - 1
    private var preDelayBuffer: FloatArray? = null
    private var preDelayWriteIdx = 0
    private var activePreDelaySamples = 790

    private val baseCombLengths = intArrayOf(1116, 1188, 1277, 1356)
    private val baseAllpassLengths = intArrayOf(556, 441)
    private var combBuffersL: Array<FloatArray>? = null
    private var combBuffersR: Array<FloatArray>? = null
    private val combFilterStoreL = FloatArray(4)
    private val combFilterStoreR = FloatArray(4)
    private val combWriteIdxL = IntArray(4)
    private val combWriteIdxR = IntArray(4)
    private val combEffectiveLenL = IntArray(4) { 1116 }
    private val combEffectiveLenR = IntArray(4) { 1139 }

    private var allpassBuffersL: Array<FloatArray>? = null
    private var allpassBuffersR: Array<FloatArray>? = null
    private val allpassWriteIdxL = IntArray(2)
    private val allpassWriteIdxR = IntArray(2)
    private val allpassEffectiveLenL = IntArray(2) { 556 }
    private val allpassEffectiveLenR = IntArray(2) { 579 }

    // 块化混响复用工作区（首次开启混响时惰性分配，直通/无混响态 0 内存占用）
    private var blockCleanL: DoubleArray? = null
    private var blockCleanR: DoubleArray? = null
    private var blockMonoIn: FloatArray? = null
    private var blockAccL: FloatArray? = null
    private var blockAccR: FloatArray? = null
    private var buffersDirty: Boolean = false

    var cachedReverbMode: ReverbMode = ReverbMode.NONE
        private set
    var cachedReverbWet: Float = 0f
        private set
    private var cachedReverbDamping = 0.35f

    private fun ensureDelayBuffersAllocated() {
        if (preDelayBuffer != null) return
        preDelayBuffer = FloatArray(maxPreDelaySamples)
        combBuffersL = Array(4) { FloatArray(4096) }
        combBuffersR = Array(4) { FloatArray(4096) }
        allpassBuffersL = Array(2) { FloatArray(2048) }
        allpassBuffersR = Array(2) { FloatArray(2048) }
    }

    private fun ensureBlockCapacity(frames: Int) {
        val current = blockMonoIn
        if (current == null || current.size < frames) {
            val allocFrames = frames.coerceAtLeast(512)
            blockCleanL = DoubleArray(allocFrames)
            blockCleanR = DoubleArray(allocFrames)
            blockMonoIn = FloatArray(allocFrames)
            blockAccL = FloatArray(allocFrames)
            blockAccR = FloatArray(allocFrames)
        }
    }

    fun resetAll() {
        reverbInputHpf.resetState()
        reverbInputLpf.resetState()
        clearBuffers()
    }

    fun setBypass() {
        reverbInputHpf.setBypass()
        reverbInputLpf.setBypass()
        cachedReverbMode = ReverbMode.NONE
        cachedReverbWet = 0f
    }

    fun clearBuffers() {
        if (!buffersDirty) return
        val pd = preDelayBuffer
        val cL = combBuffersL
        val cR = combBuffersR
        val apL = allpassBuffersL
        val apR = allpassBuffersR
        pd?.fill(0f)
        preDelayWriteIdx = 0
        for (i in 0 until 4) {
            cL?.get(i)?.fill(0f)
            cR?.get(i)?.fill(0f)
            combFilterStoreL[i] = 0f
            combFilterStoreR[i] = 0f
            combWriteIdxL[i] = 0
            combWriteIdxR[i] = 0
        }
        for (i in 0 until 2) {
            apL?.get(i)?.fill(0f)
            apR?.get(i)?.fill(0f)
            allpassWriteIdxL[i] = 0
            allpassWriteIdxR[i] = 0
        }
        buffersDirty = false
    }

    fun configure(sr: Int, newReverb: ReverbMode, state: AudioEffectState) {
        if (newReverb != cachedReverbMode) {
            if (newReverb == ReverbMode.NONE) {
                clearBuffers()
            }
            cachedReverbMode = newReverb
        }
        if (newReverb != ReverbMode.NONE) {
            ensureDelayBuffersAllocated()
            val srScale = (sr / 44100f) * newReverb.roomScale.coerceIn(0.4f, 1.4f)
            val stereoSpread = (23 * (sr / 44100f)).toInt().coerceAtLeast(11)
            val cL = combBuffersL!!
            val cR = combBuffersR!!
            val apL = allpassBuffersL!!
            val apR = allpassBuffersR!!
            for (i in 0 until 4) {
                combEffectiveLenL[i] = (baseCombLengths[i] * srScale).toInt().coerceIn(128, cL[i].size - 4)
                combEffectiveLenR[i] = ((baseCombLengths[i] + stereoSpread) * srScale).toInt().coerceIn(128, cR[i].size - 4)
                if (combWriteIdxL[i] >= combEffectiveLenL[i]) combWriteIdxL[i] = 0
                if (combWriteIdxR[i] >= combEffectiveLenR[i]) combWriteIdxR[i] = 0
            }
            for (i in 0 until 2) {
                allpassEffectiveLenL[i] = (baseAllpassLengths[i] * srScale).toInt().coerceIn(64, apL[i].size - 4)
                allpassEffectiveLenR[i] = ((baseAllpassLengths[i] + stereoSpread) * srScale).toInt().coerceIn(64, apR[i].size - 4)
                if (allpassWriteIdxL[i] >= allpassEffectiveLenL[i]) allpassWriteIdxL[i] = 0
                if (allpassWriteIdxR[i] >= allpassEffectiveLenR[i]) allpassWriteIdxR[i] = 0
            }
            reverbInputHpf.configureHighPass(185.0, sr, q = 0.7071)
            reverbInputLpf.configureLowPass(6200.0, sr, q = 0.7071)
            val userWet = (state.reverbWetMix / 1000f).coerceIn(0f, 1f)
            cachedReverbWet = if (userWet <= 0.001f) {
                0f
            } else {
                (newReverb.wetMix * 0.55f + userWet * 0.45f).coerceIn(0.04f, 0.48f)
            }
            val userDamp = (state.reverbDamping / 1000f).coerceIn(0.05f, 0.90f)
            cachedReverbDamping = (newReverb.damping * 0.4f + userDamp * 0.6f).coerceIn(0.10f, 0.85f)
            val preDelaySamples = ((state.reverbPreDelayMs.coerceIn(0, 80) / 1000f) * sr).toInt()
            activePreDelaySamples = preDelaySamples.coerceIn(1, maxPreDelaySamples - 4)
        } else {
            reverbInputHpf.setBypass()
            reverbInputLpf.setBypass()
            cachedReverbWet = 0f
        }
    }

    private fun softClampFeedback(v: Float): Float {
        if (!v.isFinite()) return 0f
        val a = abs(v)
        if (a <= 1.5f) return v
        val excess = a - 1.5f
        val limited = 1.5f + 0.5f * (excess / (excess + 0.5f))
        return if (v >= 0f) limited else -limited
    }

    /**
     * 滤波器外循环、采样内循环的块主序立体声混响处理（极高 L1 缓存局部性，零堆分配，位掩码延迟索引）。
     * 对全部反馈状态施加软限幅，并在块尾检测到非有限值 (!isFinite) 时自动重置清零自愈，彻底根除混响反馈永久中毒。
     */
    fun processBlockStereo(bufL: DoubleArray, bufR: DoubleArray, frames: Int, mode: ReverbMode) {
        if (frames <= 0) return
        ensureDelayBuffersAllocated()
        ensureBlockCapacity(frames)
        buffersDirty = true
        val cleanL = blockCleanL!!
        val cleanR = blockCleanR!!
        System.arraycopy(bufL, 0, cleanL, 0, frames)
        System.arraycopy(bufR, 0, cleanR, 0, frames)

        reverbInputHpf.processBlockStereo(cleanL, cleanR, frames)
        reverbInputLpf.processBlockStereo(cleanL, cleanR, frames)

        var corrupted = false
        val monoIn = blockMonoIn!!
        val pdBuf = preDelayBuffer!!
        val cBufsL = combBuffersL!!
        val cBufsR = combBuffersR!!
        val apBufsL = allpassBuffersL!!
        val apBufsR = allpassBuffersR!!
        val pdMask = preDelayMask
        val pdOffset = maxPreDelaySamples - activePreDelaySamples
        var pdWrite = preDelayWriteIdx
        var i = 0
        while (i < frames) {
            val rawMonoF = ((cleanL[i] + cleanR[i]) * 0.24).toFloat()
            val safeMono = if (rawMonoF.isFinite()) softClampFeedback(rawMonoF) else {
                corrupted = true
                0f
            }
            monoIn[i] = pdBuf[(pdWrite + pdOffset) and pdMask]
            pdBuf[pdWrite] = safeMono
            pdWrite = (pdWrite + 1) and pdMask
            i++
        }
        preDelayWriteIdx = pdWrite

        val accL = blockAccL!!
        val accR = blockAccR!!
        accL.fill(0f, 0, frames)
        accR.fill(0f, 0, frames)

        val feedback = mode.decayFeedback.coerceIn(0.25f, 0.84f)
        val damp1 = cachedReverbDamping
        val damp2 = 1f - damp1

        // L/R 交错 + 分段零回绕分支梳状滤波：同时释放双通道指令级并行（ILP=2）并消除内循环回绕分支
        for (c in 0 until 4) {
            val cBufL = cBufsL[c]
            val cLenL = combEffectiveLenL[c]
            var cIdxL = combWriteIdxL[c]
            var cStoreL = combFilterStoreL[c]

            val cBufR = cBufsR[c]
            val cLenR = combEffectiveLenR[c]
            var cIdxR = combWriteIdxR[c]
            var cStoreR = combFilterStoreR[c]

            var k = 0
            while (k < frames) {
                val remL = cLenL - cIdxL
                val remR = cLenR - cIdxR
                var seg = frames - k
                if (remL < seg) seg = remL
                if (remR < seg) seg = remR
                val kEnd = k + seg
                while (k < kEnd) {
                    val mIn = monoIn[k]
                    val delayedL = cBufL[cIdxL]
                    val delayedR = cBufR[cIdxR]
                    cStoreL = delayedL * damp2 + cStoreL * damp1
                    cStoreR = delayedR * damp2 + cStoreR * damp1
                    cBufL[cIdxL] = softClampFeedback(mIn + cStoreL * feedback)
                    cBufR[cIdxR] = softClampFeedback(mIn + cStoreR * feedback)
                    accL[k] += delayedL
                    accR[k] += delayedR
                    cIdxL++
                    cIdxR++
                    k++
                }
                if (cIdxL >= cLenL) cIdxL = 0
                if (cIdxR >= cLenR) cIdxR = 0
            }
            combWriteIdxL[c] = cIdxL
            if (!cStoreL.isFinite()) {
                corrupted = true
                cStoreL = 0f
            }
            combFilterStoreL[c] = if (abs(cStoreL) < 1e-18f) 0f else softClampFeedback(cStoreL)
            combWriteIdxR[c] = cIdxR
            if (!cStoreR.isFinite()) {
                corrupted = true
                cStoreR = 0f
            }
            combFilterStoreR[c] = if (abs(cStoreR) < 1e-18f) 0f else softClampFeedback(cStoreR)
        }

        // 归一化 4 路梳状和
        i = 0
        while (i < frames) {
            accL[i] *= 0.26f
            accR[i] *= 0.26f
            i++
        }

        // 2 级全通扩散器：L/R 交错 + 分段零回绕分支
        for (a in 0 until 2) {
            val apBufL = apBufsL[a]
            val apLenL = allpassEffectiveLenL[a]
            var apIdxL = allpassWriteIdxL[a]

            val apBufR = apBufsR[a]
            val apLenR = allpassEffectiveLenR[a]
            var apIdxR = allpassWriteIdxR[a]

            var k = 0
            while (k < frames) {
                val remL = apLenL - apIdxL
                val remR = apLenR - apIdxR
                var seg = frames - k
                if (remL < seg) seg = remL
                if (remR < seg) seg = remR
                val kEnd = k + seg
                while (k < kEnd) {
                    val revL = accL[k]
                    val revR = accR[k]
                    val bufOutL = apBufL[apIdxL]
                    val bufOutR = apBufR[apIdxR]
                    apBufL[apIdxL] = softClampFeedback(revL + bufOutL * 0.5f)
                    apBufR[apIdxR] = softClampFeedback(revR + bufOutR * 0.5f)
                    accL[k] = bufOutL - revL * 0.5f
                    accR[k] = bufOutR - revR * 0.5f
                    apIdxL++
                    apIdxR++
                    k++
                }
                if (apIdxL >= apLenL) apIdxL = 0
                if (apIdxR >= apLenR) apIdxR = 0
            }
            allpassWriteIdxL[a] = apIdxL
            allpassWriteIdxR[a] = apIdxR
        }

        val wet = cachedReverbWet.toDouble()
        val dry = 1.0 - wet * 0.22
        i = 0
        while (i < frames) {
            val outL = bufL[i] * dry + accL[i].toDouble() * wet
            val outR = bufR[i] * dry + accR[i].toDouble() * wet
            if (outL.isFinite()) {
                bufL[i] = outL
            } else {
                bufL[i] = 0.0
                corrupted = true
            }
            if (outR.isFinite()) {
                bufR[i] = outR
            } else {
                bufR[i] = 0.0
                corrupted = true
            }
            i++
        }
        if (corrupted) {
            resetAll()
        }
    }

    fun processStereo(inL: Float, inR: Float, mode: ReverbMode, outPair: FloatArray) {
        ensureDelayBuffersAllocated()
        buffersDirty = true
        val pdBuf = preDelayBuffer!!
        val cBufsL = combBuffersL!!
        val cBufsR = combBuffersR!!
        val apBufsL = allpassBuffersL!!
        val apBufsR = allpassBuffersR!!

        val cleanL = reverbInputLpf.processLeft(reverbInputHpf.processLeft(inL))
        val cleanR = reverbInputLpf.processRight(reverbInputHpf.processRight(inR))
        val rawMono = (cleanL + cleanR) * 0.24f

        val preDelayReadIdx = (preDelayWriteIdx - activePreDelaySamples + maxPreDelaySamples) and preDelayMask
        val inputMono = pdBuf[preDelayReadIdx]
        pdBuf[preDelayWriteIdx] = rawMono
        preDelayWriteIdx = (preDelayWriteIdx + 1) and preDelayMask

        val feedback = mode.decayFeedback.coerceIn(0.25f, 0.84f)
        val damp1 = cachedReverbDamping
        val damp2 = 1f - damp1

        var sumL = 0f
        var sumR = 0f

        for (i in 0 until 4) {
            val bufL = cBufsL[i]
            val idxL = combWriteIdxL[i]
            val delayedL = bufL[idxL]
            val storeL = delayedL * damp2 + combFilterStoreL[i] * damp1
            combFilterStoreL[i] = storeL
            bufL[idxL] = (inputMono + storeL * feedback).coerceIn(-2.0f, 2.0f)
            val nextIdxL = idxL + 1
            combWriteIdxL[i] = if (nextIdxL >= combEffectiveLenL[i]) 0 else nextIdxL
            sumL += delayedL

            val bufR = cBufsR[i]
            val idxR = combWriteIdxR[i]
            val delayedR = bufR[idxR]
            val storeR = delayedR * damp2 + combFilterStoreR[i] * damp1
            combFilterStoreR[i] = storeR
            bufR[idxR] = (inputMono + storeR * feedback).coerceIn(-2.0f, 2.0f)
            val nextIdxR = idxR + 1
            combWriteIdxR[i] = if (nextIdxR >= combEffectiveLenR[i]) 0 else nextIdxR
            sumR += delayedR
        }

        var revL = sumL * 0.26f
        var revR = sumR * 0.26f

        for (i in 0 until 2) {
            val apBufL = apBufsL[i]
            val apIdxL = allpassWriteIdxL[i]
            val bufOutL = apBufL[apIdxL]
            val newInL = (revL + bufOutL * 0.5f).coerceIn(-2.0f, 2.0f)
            apBufL[apIdxL] = newInL
            revL = bufOutL - revL * 0.5f
            val nextApL = apIdxL + 1
            allpassWriteIdxL[i] = if (nextApL >= allpassEffectiveLenL[i]) 0 else nextApL

            val apBufR = apBufsR[i]
            val apIdxR = allpassWriteIdxR[i]
            val bufOutR = apBufR[apIdxR]
            val newInR = (revR + bufOutR * 0.5f).coerceIn(-2.0f, 2.0f)
            apBufR[apIdxR] = newInR
            revR = bufOutR - revR * 0.5f
            val nextApR = apIdxR + 1
            allpassWriteIdxR[i] = if (nextApR >= allpassEffectiveLenR[i]) 0 else nextApR
        }

        val wet = cachedReverbWet
        val dry = 1f - wet * 0.22f
        val outL = inL * dry + revL * wet
        val outR = inR * dry + revR * wet
        if (!outL.isFinite() || !outR.isFinite()) {
            resetAll()
            outPair[0] = if (inL.isFinite()) inL else 0f
            outPair[1] = if (inR.isFinite()) inR else 0f
        } else {
            outPair[0] = outL
            outPair[1] = outR
        }
    }
}
