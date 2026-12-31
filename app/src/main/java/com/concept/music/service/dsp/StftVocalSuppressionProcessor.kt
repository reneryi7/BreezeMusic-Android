package com.concept.music.service.dsp

import com.concept.music.service.PartitionedFftConvolver
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * 端侧 64-bit 纯 Kotlin STFT 频域自适应人声抑制引擎 (`StftVocalSuppressionProcessor`)：
 * - **零第三方依赖、零 `.so` 体积增长**：100% 复用 `PartitionedFftConvolver` 内置的 1024 点 Radix-2 FFT 与
 *   双声道 Hermitian 513-bin 共轭对称打包/解包，每 256 帧仅 1 次正 FFT + 1 次逆 IFFT；
 * - **完美 COLA 重构与低延迟**：`N = 1024`、`HOP = 256`（75% 重叠双 Hann 窗，`2/3` 精确归一化，48kHz 下仅 21.3ms 延迟）；
 * - **声学保真核心**：
 *   1. 逐频点相干中置置信度 $p_k = c_k \cdot b_k$（中侧能量相干度 × 左右幅度平衡度），精准定位中置人声；
 *   2. 生理频带保护窗：**`<130 Hz` 100% 保护底鼓与贝斯**，`130–240 Hz` 平滑过渡，`240–6500 Hz` 聚焦人声共振峰与齿音，
 *      `6500–11000 Hz` 平滑回落至 `0.22` 保护高频空气感与鑔片泛音；
 *   3. 3-bin 频域平滑 + 非对称时间平滑（Attack 12ms / Release 45ms），彻底抑制水声/金属颤音；
 *   4. 保留原始相位 + 连续 `vocalRetention` (`0.0f..0.5f`) 自由调节原唱导唱比例；
 * - **零堆分配热路径 & 惰性内存**：开启时一次性分配 `<64KB` 原生 `DoubleArray`，关闭后调用 `release()` 归零内存。
 */
internal class StftVocalSuppressionProcessor {
    companion object {
        const val FFT_SIZE = PartitionedFftConvolver.FFT_SIZE // 1024
        const val HALF_BINS = PartitionedFftConvolver.HALF_BINS // 513
        const val HOP_SIZE = 256 // 75% overlap
        const val LATENCY_FRAMES = FFT_SIZE - HOP_SIZE // 768 frames (~16ms @ 48kHz)
        private const val EPS = 1e-12
        // 75% 重叠分析+合成双 Hann 窗的严格 COLA 和 = 1.5，乘以 2/3 实现精确 1.0 单位增益重构
        private const val COLA_NORM = 2.0 / 3.0

        private val HANN_WINDOW = DoubleArray(FFT_SIZE).also { w ->
            for (n in 0 until FFT_SIZE) {
                w[n] = 0.5 * (1.0 - cos(2.0 * PI * n / FFT_SIZE))
            }
        }
    }

    private var allocated = false
    private var configuredSampleRate = 0

    // 输入滑动分析环、输出 OLA 合成环、干声相位对齐延时环（均在 allocate() 时一次性分配，< 64KB）
    private var inRingL: DoubleArray = DoubleArray(0)
    private var inRingR: DoubleArray = DoubleArray(0)
    private var outOlaL: DoubleArray = DoubleArray(0)
    private var outOlaR: DoubleArray = DoubleArray(0)
    private var dryDelayL: DoubleArray = DoubleArray(0)
    private var dryDelayR: DoubleArray = DoubleArray(0)

    // FFT 与 513-bin 频谱临时缓冲
    private var fftRe: DoubleArray = DoubleArray(0)
    private var fftIm: DoubleArray = DoubleArray(0)
    private var specReL: DoubleArray = DoubleArray(0)
    private var specImL: DoubleArray = DoubleArray(0)
    private var specReR: DoubleArray = DoubleArray(0)
    private var specImR: DoubleArray = DoubleArray(0)

    // 频带权重表、原始掩码、频域平滑掩码、时间平滑中置增益表
    private var bandWeight: DoubleArray = DoubleArray(0)
    private var rawMask: DoubleArray = DoubleArray(0)
    private var freqSmoothMask: DoubleArray = DoubleArray(0)
    private var smoothMidGain: DoubleArray = DoubleArray(0)

    private var hopPos = 0
    private var dryDelayPos = 0
    private var attackAlpha = 0.35
    private var releaseAlpha = 0.12
    private var currentWetMix = 0.0

    val isAllocated: Boolean get() = allocated

    fun ensureConfigured(sampleRateHz: Int) {
        val sr = sampleRateHz.coerceIn(8_000, 384_000)
        if (!allocated) {
            inRingL = DoubleArray(FFT_SIZE)
            inRingR = DoubleArray(FFT_SIZE)
            outOlaL = DoubleArray(FFT_SIZE)
            outOlaR = DoubleArray(FFT_SIZE)
            dryDelayL = DoubleArray(LATENCY_FRAMES)
            dryDelayR = DoubleArray(LATENCY_FRAMES)
            fftRe = DoubleArray(FFT_SIZE)
            fftIm = DoubleArray(FFT_SIZE)
            specReL = DoubleArray(HALF_BINS)
            specImL = DoubleArray(HALF_BINS)
            specReR = DoubleArray(HALF_BINS)
            specImR = DoubleArray(HALF_BINS)
            bandWeight = DoubleArray(HALF_BINS)
            rawMask = DoubleArray(HALF_BINS)
            freqSmoothMask = DoubleArray(HALF_BINS)
            smoothMidGain = DoubleArray(HALF_BINS) { 1.0 }
            allocated = true
            configuredSampleRate = 0
        }
        if (configuredSampleRate != sr) {
            configuredSampleRate = sr
            buildBandWeightTable(sr)
            val hopDurSec = HOP_SIZE.toDouble() / sr.toDouble()
            // Attack ~12ms 快速跟随人声起音，Release ~45ms 平滑释放防颤音水声
            attackAlpha = (1.0 - exp(-hopDurSec / 0.012)).coerceIn(0.05, 0.85)
            releaseAlpha = (1.0 - exp(-hopDurSec / 0.045)).coerceIn(0.02, 0.50)
        }
    }

    private fun buildBandWeightTable(sampleRateHz: Int) {
        val binHz = sampleRateHz.toDouble() / FFT_SIZE.toDouble()
        for (k in 0 until HALF_BINS) {
            val f = k * binHz
            bandWeight[k] = when {
                // <130Hz 100% 保护底鼓与贝斯低频能量
                f < 130.0 -> 0.0
                // 130..240Hz 余弦平滑爬升
                f < 240.0 -> {
                    val t = (f - 130.0) / 110.0
                    0.5 * (1.0 - cos(PI * t))
                }
                // 240..6500Hz 人声基频、核心共振峰与齿音全覆盖
                f <= 6_500.0 -> 1.0
                // 6500..11000Hz 平滑回落至 0.22，保留高频空气感与鑔片泛音
                f <= 11_000.0 -> {
                    val t = (f - 6_500.0) / 4_500.0
                    0.22 + 0.78 * 0.5 * (1.0 + cos(PI * t))
                }
                else -> 0.15
            }
        }
    }

    fun resetState() {
        if (!allocated) return
        inRingL.fill(0.0)
        inRingR.fill(0.0)
        outOlaL.fill(0.0)
        outOlaR.fill(0.0)
        dryDelayL.fill(0.0)
        dryDelayR.fill(0.0)
        smoothMidGain.fill(1.0)
        hopPos = 0
        dryDelayPos = 0
    }

    fun release() {
        allocated = false
        configuredSampleRate = 0
        inRingL = DoubleArray(0)
        inRingR = DoubleArray(0)
        outOlaL = DoubleArray(0)
        outOlaR = DoubleArray(0)
        dryDelayL = DoubleArray(0)
        dryDelayR = DoubleArray(0)
        fftRe = DoubleArray(0)
        fftIm = DoubleArray(0)
        specReL = DoubleArray(0)
        specImL = DoubleArray(0)
        specReR = DoubleArray(0)
        specImR = DoubleArray(0)
        bandWeight = DoubleArray(0)
        rawMask = DoubleArray(0)
        freqSmoothMask = DoubleArray(0)
        smoothMidGain = DoubleArray(0)
        hopPos = 0
        dryDelayPos = 0
        currentWetMix = 0.0
    }

    /**
     * 原地处理立体声双精度块（音频线程 0 堆分配）：
     * - `targetWetMix`: 1.0 = 生效，0.0 = 淡出至相位对齐干声；
     * - `vocalRetentionRatio`: `0.0..0.5`（0.0 = 最大力度纯伴奏，0.25 = 轻导唱，0.5 = 较明显导唱）。
     */
    fun processBlockStereo(
        bL: DoubleArray,
        bR: DoubleArray,
        frameCount: Int,
        sampleRateHz: Int,
        vocalRetentionRatio: Float,
        targetWetMix: Double,
        wetRampStepPerFrame: Double
    ) {
        if (frameCount <= 0) return
        ensureConfigured(sampleRateHz)

        val retention = if (vocalRetentionRatio.isFinite()) vocalRetentionRatio.coerceIn(0f, 0.5f).toDouble() else 0.0
        val suppressionDepth = 1.0 - retention

        val inL = inRingL
        val inR = inRingR
        val olaL = outOlaL
        val olaR = outOlaR
        val dL = dryDelayL
        val dR = dryDelayR

        var hPos = hopPos
        var dPos = dryDelayPos
        var wet = currentWetMix

        var i = 0
        while (i < frameCount) {
            val xL = bL[i]
            val xR = bR[i]

            // 1. 干声延时线严格对齐 STFT 768 帧群延迟，保证热切换干湿融合零梳状滤波
            val delayedDryL = dL[dPos]
            val delayedDryR = dR[dPos]
            dL[dPos] = xL
            dR[dPos] = xR
            dPos++
            if (dPos >= LATENCY_FRAMES) dPos = 0

            // 2. 写入分析窗末端新帧段 [FFT_SIZE - HOP_SIZE .. FFT_SIZE - 1]，同时读取当前 OLA 输出段 [0 .. HOP_SIZE - 1]
            inL[LATENCY_FRAMES + hPos] = xL
            inR[LATENCY_FRAMES + hPos] = xR
            val wetL = olaL[hPos]
            val wetR = olaR[hPos]

            // 3. 逐样本平滑干湿斜坡
            if (wet != targetWetMix) {
                wet = if (wet < targetWetMix) {
                    minOf(targetWetMix, wet + wetRampStepPerFrame)
                } else {
                    maxOf(targetWetMix, wet - wetRampStepPerFrame)
                }
            }
            if (wet >= 0.999999) {
                bL[i] = wetL
                bR[i] = wetR
            } else if (wet <= 1e-6) {
                bL[i] = delayedDryL
                bR[i] = delayedDryR
            } else {
                val m = 0.5 * (1.0 - cos(PI * wet))
                val invM = 1.0 - m
                bL[i] = delayedDryL * invM + wetL * m
                bR[i] = delayedDryR * invM + wetR * m
            }

            hPos++
            if (hPos >= HOP_SIZE) {
                hPos = 0
                processStftHopFrame(suppressionDepth)
            }
            i++
        }

        hopPos = hPos
        dryDelayPos = dPos
        currentWetMix = wet
    }

    internal fun currentWetMix(): Double = currentWetMix

    private fun processStftHopFrame(suppressionDepth: Double) {
        val inL = inRingL
        val inR = inRingR
        val olaL = outOlaL
        val olaR = outOlaR
        val zRe = fftRe
        val zIm = fftIm
        val w = HANN_WINDOW

        // 1. 打包加窗复数序列 z[n] = (inL[n] + j * inR[n]) * w[n]
        var n = 0
        while (n < FFT_SIZE) {
            val wn = w[n]
            zRe[n] = inL[n] * wn
            zIm[n] = inR[n] * wn
            n++
        }

        // 2. 单次 1024 点正 FFT + Hermitian 513-bin 立体声解包
        PartitionedFftConvolver.fftInPlace(zRe, zIm, inverse = false)
        PartitionedFftConvolver.unpackStereoHalfSpectrum(
            zRe = zRe,
            zIm = zIm,
            outReL = specReL,
            outImL = specImL,
            outReR = specReR,
            outImR = specImR,
            dstOffset = 0
        )

        // 3. 计算各频点中置置信度与频带掩码
        val reL = specReL
        val imL = specImL
        val reR = specReR
        val imR = specImR
        val bW = bandWeight
        val rMask = rawMask
        val fMask = freqSmoothMask
        val sGain = smoothMidGain

        var k = 0
        while (k < HALF_BINS) {
            val bw = bW[k]
            if (bw <= 1e-6) {
                rMask[k] = 0.0
            } else {
                val rl = reL[k]
                val il = imL[k]
                val rr = reR[k]
                val ir = imR[k]

                val mRe = 0.5 * (rl + rr)
                val mIm = 0.5 * (il + ir)
                val sRe = 0.5 * (rl - rr)
                val sIm = 0.5 * (il - ir)

                val pM = mRe * mRe + mIm * mIm
                val pS = sRe * sRe + sIm * sIm
                val coherence = pM / (pM + pS + EPS)

                val pL = rl * rl + il * il
                val pR = rr * rr + ir * ir
                val magProd = sqrt(pL * pR)
                val balance = (2.0 * magProd) / (pL + pR + EPS)

                // 综合中置置信度 p_k = c_k * b_k，施加柔和门限曲线突出纯中置人声、放行偏置伴奏乐器
                val pCenter = (coherence * balance).coerceIn(0.0, 1.0)
                val shaped = if (pCenter > 0.25) {
                    val norm = (pCenter - 0.25) / 0.75
                    norm * sqrt(norm) // norm^1.5，无 pow 耗时开销
                } else {
                    0.0
                }
                rMask[k] = shaped * bw
            }
            k++
        }

        // 4. 3-bin 频域平滑消除孤立毛刺水声
        fMask[0] = rMask[0]
        fMask[HALF_BINS - 1] = rMask[HALF_BINS - 1]
        k = 1
        while (k < HALF_BINS - 1) {
            fMask[k] = 0.2 * rMask[k - 1] + 0.6 * rMask[k] + 0.2 * rMask[k + 1]
            k++
        }

        // 5. 非对称时间平滑 + 仅衰减中置分量 M_k，保留立体声侧分量 S_k 与原相位
        val att = attackAlpha
        val rel = releaseAlpha
        k = 0
        while (k < HALF_BINS) {
            val targetMidGain = (1.0 - suppressionDepth * fMask[k]).coerceIn(0.04, 1.0)
            val prevG = sGain[k]
            val alpha = if (targetMidGain < prevG) att else rel
            val nextG = prevG + alpha * (targetMidGain - prevG)
            sGain[k] = nextG

            if (nextG < 0.999) {
                val rl = reL[k]
                val il = imL[k]
                val rr = reR[k]
                val ir = imR[k]

                val mRe = 0.5 * (rl + rr) * nextG
                val mIm = 0.5 * (il + ir) * nextG
                // 极轻 1.05x 侧分量补偿，抵消中置消除后听感略显收窄
                val sideBoost = 1.0 + 0.05 * (1.0 - nextG)
                val sRe = 0.5 * (rl - rr) * sideBoost
                val sIm = 0.5 * (il - ir) * sideBoost

                reL[k] = mRe + sRe
                imL[k] = mIm + sIm
                reR[k] = mRe - sRe
                imR[k] = mIm - sIm
            }
            k++
        }

        // 6. 单次 Hermitian 立体声打包 + 逆 IFFT
        PartitionedFftConvolver.packStereoHalfSpectrumForIfft(
            reL = reL,
            imL = imL,
            reR = reR,
            imR = imR,
            outRe = zRe,
            outIm = zIm
        )
        PartitionedFftConvolver.fftInPlace(zRe, zIm, inverse = true)

        // 7. 合成加窗 OLA 累加 + 左移输入/输出缓冲区 HOP_SIZE 帧（纯 System.arraycopy 零分配）
        System.arraycopy(olaL, HOP_SIZE, olaL, 0, LATENCY_FRAMES)
        System.arraycopy(olaR, HOP_SIZE, olaR, 0, LATENCY_FRAMES)
        var tail = LATENCY_FRAMES
        while (tail < FFT_SIZE) {
            olaL[tail] = 0.0
            olaR[tail] = 0.0
            tail++
        }
        n = 0
        while (n < FFT_SIZE) {
            val synthW = w[n] * COLA_NORM
            olaL[n] += zRe[n] * synthW
            olaR[n] += zIm[n] * synthW
            n++
        }

        System.arraycopy(inL, HOP_SIZE, inL, 0, LATENCY_FRAMES)
        System.arraycopy(inR, HOP_SIZE, inR, 0, LATENCY_FRAMES)
    }
}
