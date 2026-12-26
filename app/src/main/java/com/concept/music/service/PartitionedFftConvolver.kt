package com.concept.music.service

import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 解析后的立体声脉冲响应（来自酷狗官方/社区 `.irs` / `.wav` 文件）。
 */
data class ParsedImpulseResponse(
    val sampleRateHz: Int,
    val leftTaps: FloatArray,
    val rightTaps: FloatArray,
    val autoGainScale: Float
) {
    val frameCount: Int get() = minOf(leftTaps.size, rightTaps.size)
}

/**
 * 后台线程按需预分配的 FDL（频域延迟线）工作区，供音频线程 O(1) 零堆分配接管与复用。
 */
internal class ConvolverFdlWorkspace(
    val capacityBins: Int,
    val fdlReL: DoubleArray = DoubleArray(capacityBins),
    val fdlImL: DoubleArray = DoubleArray(capacityBins),
    val fdlReR: DoubleArray = DoubleArray(capacityBins),
    val fdlImR: DoubleArray = DoubleArray(capacityBins)
)

/**
 * 后台线程预计算完成的不可变立体声半谱脉冲响应分区（Hermitian 513-bin 半谱）：
 * - 利用实信号共轭对称性仅存储 0..512 共 513 频点，频谱与 FDL 内存及 MAC 算力均削减 ~50%；
 * - 随对象附带后台预分配的 FDL 工作区池（最多 2 槽支持双 Deck 交叉），音频线程零 LOS 大对象堆分配；
 * - 双 Deck 交叉淡入淡出期间共享同一份只读频域数组。
 */
internal class PrecomputedIrSpectra(
    val irId: String,
    val sampleRateHz: Int,
    val partitionCount: Int,
    val irReL: DoubleArray,
    val irImL: DoubleArray,
    val irReR: DoubleArray,
    val irImR: DoubleArray,
    private val preallocatedFdlPool: ConcurrentLinkedQueue<ConvolverFdlWorkspace> = ConcurrentLinkedQueue()
) {
    fun borrowWorkspace(requiredBins: Int): ConvolverFdlWorkspace? {
        while (true) {
            val ws = preallocatedFdlPool.poll() ?: return null
            if (ws.capacityBins >= requiredBins) return ws
        }
    }

    /**
     * 释放已不再需要的闲置预分配 FDL 工作区（例如主 Deck 已复用既有足够容量缓冲或未启用双轨交叉时），
     * 防止切音效或内存收缩时滞留 1.5–3.0 MiB 死数组。
     */
    fun trimUnusedWorkspaces() {
        preallocatedFdlPool.clear()
    }

    internal val unusedWorkspaceCount: Int
        get() = preallocatedFdlPool.size
}

/**
 * 64-bit 纯 Kotlin 零依赖均匀分段 FFT 立体声卷积引擎 (Uniformly Partitioned Overlap-Save, UPOLS)：
 * - 分块长度 `B = 512`、FFT 点数 `N = 1024`、半谱 `HALF_BINS = 513`；
 * - 采用双声道实信号打包复数 FFT (`L + j*R`) 与 Hermitian 共轭对称解包/重构：
 *   每 512 帧仅执行 1 次前向 FFT + 1 次反向 IFFT（较朴素立体声减半 FFT 次数）及 513 频点乘加（-50% 算力与 -50% 内存）；
 * - 内部维护 512 帧重叠输入与相位严格对齐的干声延时缓冲，支持逐样本平滑 `wetMix` 斜坡（零拉链噪、零梳状滤波）；
 * - 自动按音轨采样率重采样脉冲响应并对超长截断尾部施加 16ms 半余弦淡出窗防止截断振铃。
 */
internal class PartitionedFftConvolver {
    companion object {
        const val BLOCK_SIZE = 512
        const val FFT_SIZE = 1024
        const val HALF_BINS = FFT_SIZE / 2 + 1 // 513 独立实信号半谱频点 (0..512)
        const val MAX_IR_DURATION_SEC = 1.0
        const val MAX_PARTITIONS = 96

        /**
         * 针对高解析 Hi-Res 采样率自适应收紧分区上限，防止 96k/192kHz 下音频线程 CPU 过载发热：
         * - <= 48kHz：最多 96 分区（完整支持 <=1.0s 脉冲响应）；
         * - <= 96kHz：最多 48 分区；
         * - > 96kHz：最多 32 分区。
         */
        internal fun maxPartitionsForSampleRate(sampleRateHz: Int): Int = when {
            sampleRateHz <= 48_000 -> MAX_PARTITIONS
            sampleRateHz <= 96_000 -> 48
            else -> 32
        }

        /**
         * 线程安全的离线/后台半谱分区预计算（不依赖实例状态，可在 `Dispatchers.Default` 并发执行）。
         * 顺带在后台预分配 2 份 FDL 工作区（单 Deck 仅 ~1.57MB），避免实时音频线程在切音效时触发 LOS 堆分配。
         */
        internal fun precompute(
            irId: String,
            ir: ParsedImpulseResponse,
            targetSampleRateHz: Int,
            preallocateWorkspaces: Int = 2
        ): PrecomputedIrSpectra? {
            if (irId.isBlank()) return null
            val sr = targetSampleRateHz.coerceIn(8_000, 384_000)
            val maxParts = maxPartitionsForSampleRate(sr)
            val maxFrames = minOf((sr * MAX_IR_DURATION_SEC).toInt(), maxParts * BLOCK_SIZE)
            val resampledL = resampleLinear(ir.leftTaps, ir.sampleRateHz, sr, maxFrames)
            val resampledR = resampleLinear(ir.rightTaps, ir.sampleRateHz, sr, maxFrames)
            val tapCount = minOf(resampledL.size, resampledR.size)
            if (tapCount <= 0) return null

            val scale = computeAutoGainScale(resampledL, resampledR).toDouble()
            val pCount = ((tapCount + BLOCK_SIZE - 1) / BLOCK_SIZE).coerceIn(1, maxParts)
            val totalHalfBins = pCount * HALF_BINS

            val newIrReL = DoubleArray(totalHalfBins)
            val newIrImL = DoubleArray(totalHalfBins)
            val newIrReR = DoubleArray(totalHalfBins)
            val newIrImR = DoubleArray(totalHalfBins)
            val workRe = DoubleArray(FFT_SIZE)
            val workIm = DoubleArray(FFT_SIZE)

            for (p in 0 until pCount) {
                val startTap = p * BLOCK_SIZE
                val base = p * HALF_BINS

                // 打包立体声 IR 分区 z[n] = h_L[n] + j * h_R[n]，单次复数 FFT 同时求左右声道 513 点半谱
                workRe.fill(0.0)
                workIm.fill(0.0)
                for (i in 0 until BLOCK_SIZE) {
                    val idx = startTap + i
                    if (idx < tapCount) {
                        val vl = resampledL[idx].toDouble()
                        val vr = resampledR[idx].toDouble()
                        workRe[i] = if (vl.isFinite()) vl * scale else 0.0
                        workIm[i] = if (vr.isFinite()) vr * scale else 0.0
                    }
                }
                fftInPlace(workRe, workIm, inverse = false)
                unpackStereoHalfSpectrum(
                    zRe = workRe,
                    zIm = workIm,
                    outReL = newIrReL,
                    outImL = newIrImL,
                    outReR = newIrReR,
                    outImR = newIrImR,
                    dstOffset = base
                )
            }

            val pool = ConcurrentLinkedQueue<ConvolverFdlWorkspace>()
            val wsCount = preallocateWorkspaces.coerceIn(0, 2)
            repeat(wsCount) {
                pool.offer(ConvolverFdlWorkspace(totalHalfBins))
            }

            return PrecomputedIrSpectra(
                irId = irId,
                sampleRateHz = sr,
                partitionCount = pCount,
                irReL = newIrReL,
                irImL = newIrImL,
                irReR = newIrReR,
                irImR = newIrImR,
                preallocatedFdlPool = pool
            )
        }

        /**
         * 利用共轭对称性将打包复数谱 Z = FFT(x_L + j*x_R) 精确拆解为左右声道 513 频点半谱 (k = 0..512)：
         * - X_L[k] = 0.5 * (Z[k] + Z*[N - k])
         * - X_R[k] = 0.5 / j * (Z[k] - Z*[N - k])
         */
        internal fun unpackStereoHalfSpectrum(
            zRe: DoubleArray,
            zIm: DoubleArray,
            outReL: DoubleArray,
            outImL: DoubleArray,
            outReR: DoubleArray,
            outImR: DoubleArray,
            dstOffset: Int
        ) {
            // k = 0 (DC, 纯实数)
            outReL[dstOffset] = zRe[0]
            outImL[dstOffset] = 0.0
            outReR[dstOffset] = zIm[0]
            outImR[dstOffset] = 0.0

            // k = 1..511
            var k = 1
            val half = FFT_SIZE / 2
            while (k < half) {
                val m = FFT_SIZE - k
                val rk = zRe[k]
                val ik = zIm[k]
                val rm = zRe[m]
                val im = zIm[m]
                val idx = dstOffset + k
                outReL[idx] = 0.5 * (rk + rm)
                outImL[idx] = 0.5 * (ik - im)
                outReR[idx] = 0.5 * (ik + im)
                outImR[idx] = 0.5 * (rm - rk)
                k++
            }

            // k = 512 (Nyquist, 纯实数)
            val nyqIdx = dstOffset + half
            outReL[nyqIdx] = zRe[half]
            outImL[nyqIdx] = 0.0
            outReR[nyqIdx] = zIm[half]
            outImR[nyqIdx] = 0.0
        }

        /**
         * 将左右声道 513 频点共轭对称半谱打包为单个 1024 点全谱 Y[k] = Y_L[k] + j * Y_R[k]，
         * 单次复数 IFFT 后实部即为 y_L[n]、虚部即为 y_R[n]。
         */
        internal fun packStereoHalfSpectrumForIfft(
            reL: DoubleArray,
            imL: DoubleArray,
            reR: DoubleArray,
            imR: DoubleArray,
            outRe: DoubleArray,
            outIm: DoubleArray
        ) {
            val half = FFT_SIZE / 2
            outRe[0] = reL[0]
            outIm[0] = reR[0]
            outRe[half] = reL[half]
            outIm[half] = reR[half]

            var k = 1
            while (k < half) {
                val m = FFT_SIZE - k
                val aL = reL[k]
                val bL = imL[k]
                val aR = reR[k]
                val bR = imR[k]
                outRe[k] = aL - bR
                outIm[k] = bL + aR
                outRe[m] = aL + bR
                outIm[m] = aR - bL
                k++
            }
        }

        private val BIT_REV = IntArray(FFT_SIZE).also { table ->
            val bits = 10 // log2(1024)
            for (i in 0 until FFT_SIZE) {
                var x = i
                var r = 0
                for (b in 0 until bits) {
                    r = (r shl 1) or (x and 1)
                    x = x ushr 1
                }
                table[i] = r
            }
        }

        private val COS_FWD = DoubleArray(FFT_SIZE / 2)
        private val SIN_FWD = DoubleArray(FFT_SIZE / 2)
        private val COS_INV = DoubleArray(FFT_SIZE / 2)
        private val SIN_INV = DoubleArray(FFT_SIZE / 2)

        init {
            for (k in 0 until FFT_SIZE / 2) {
                val angle = -2.0 * PI * k / FFT_SIZE
                COS_FWD[k] = cos(angle)
                SIN_FWD[k] = sin(angle)
                COS_INV[k] = cos(-angle)
                SIN_INV[k] = sin(-angle)
            }
        }

        internal fun fftInPlace(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
            for (i in 0 until FFT_SIZE) {
                val j = BIT_REV[i]
                if (i < j) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
            val cosTab = if (inverse) COS_INV else COS_FWD
            val sinTab = if (inverse) SIN_INV else SIN_FWD
            var len = 2
            while (len <= FFT_SIZE) {
                val half = len ushr 1
                val step = FFT_SIZE / len
                var i = 0
                while (i < FFT_SIZE) {
                    var k = 0
                    for (j in 0 until half) {
                        val wr = cosTab[k]
                        val wi = sinTab[k]
                        val uIdx = i + j
                        val vIdx = uIdx + half
                        val vr = re[vIdx] * wr - im[vIdx] * wi
                        val vi = re[vIdx] * wi + im[vIdx] * wr
                        re[vIdx] = re[uIdx] - vr
                        im[vIdx] = im[uIdx] - vi
                        re[uIdx] += vr
                        im[uIdx] += vi
                        k += step
                    }
                    i += len
                }
                len = len shl 1
            }
            if (inverse) {
                val invN = 1.0 / FFT_SIZE
                for (i in 0 until FFT_SIZE) {
                    re[i] *= invN
                    im[i] *= invN
                }
            }
        }

        internal fun resampleLinear(src: FloatArray, srcRate: Int, dstRate: Int, maxDstFrames: Int): FloatArray {
            if (src.isEmpty() || srcRate <= 0 || dstRate <= 0 || maxDstFrames <= 0) return FloatArray(0)
            val truncated: Boolean
            val out: FloatArray
            if (srcRate == dstRate) {
                truncated = src.size > maxDstFrames
                val len = minOf(src.size, maxDstFrames)
                out = if (len == src.size) src.copyOf() else src.copyOf(len)
            } else {
                val ratio = srcRate.toDouble() / dstRate.toDouble()
                val idealLen = ((src.size.toDouble() * dstRate.toDouble()) / srcRate.toDouble()).toInt().coerceAtLeast(1)
                truncated = idealLen > maxDstFrames
                val dstLen = idealLen.coerceIn(1, maxDstFrames)
                out = FloatArray(dstLen)
                val lastIdx = src.size - 1
                // 重采样时按采样率比例校正积分能量，保持频率响应增益一致
                val gainScale = ratio.toFloat()
                for (i in 0 until dstLen) {
                    val pos = i * ratio
                    val idx0 = floor(pos).toInt().coerceIn(0, lastIdx)
                    val idx1 = (idx0 + 1).coerceAtMost(lastIdx)
                    val frac = (pos - idx0).toFloat()
                    val s = src[idx0] * (1f - frac) + src[idx1] * frac
                    out[i] = if (s.isFinite()) s * gainScale else 0f
                }
            }
            // 超长脉冲响应被高采样率分区预算截断时，尾部施加 <=16ms 半余弦淡出窗消除矩形截断振铃
            if (truncated && out.size >= 64) {
                val fadeLen = minOf(out.size / 8, (dstRate * 0.016).toInt()).coerceAtLeast(16)
                val start = out.size - fadeLen
                for (j in 0 until fadeLen) {
                    val t = (j + 1).toDouble() / fadeLen.toDouble()
                    val w = 0.5 * (1.0 + cos(PI * t))
                    out[start + j] = (out[start + j] * w).toFloat()
                }
            }
            return out
        }

        internal fun computeAutoGainScale(left: FloatArray, right: FloatArray): Float {
            val n = minOf(left.size, right.size)
            if (n == 0) return 1f
            var sumSqL = 0.0
            var sumSqR = 0.0
            for (i in 0 until n) {
                val l = left[i].toDouble()
                val r = right[i].toDouble()
                if (l.isFinite()) sumSqL += l * l
                if (r.isFinite()) sumSqR += r * r
            }
            val rmsL = sqrt(sumSqL)
            val rmsR = sqrt(sumSqR)
            val rms = maxOf(rmsL, rmsR)
            if (!rms.isFinite() || rms < 1e-6) return 1f
            return when {
                rms > 1.25 -> (1.0 / rms).toFloat().coerceIn(0.08f, 1.0f)
                rms < 0.35 -> (0.75 / rms).toFloat().coerceIn(1.0f, 2.6f)
                else -> 1.0f
            }
        }
    }

    private var partitionCount: Int = 0
    private var configuredIrId: String = ""
    private var configuredSampleRate: Int = 0

    // 半谱脉冲响应分块：长度 = partitionCount * HALF_BINS (513)
    private var irReL: DoubleArray = DoubleArray(0)
    private var irImL: DoubleArray = DoubleArray(0)
    private var irReR: DoubleArray = DoubleArray(0)
    private var irImR: DoubleArray = DoubleArray(0)

    // 半谱频域延迟线 (FDL)：长度 >= partitionCount * HALF_BINS，优先复用已有容量或后台预分配工作区
    private var fdlReL: DoubleArray = DoubleArray(0)
    private var fdlImL: DoubleArray = DoubleArray(0)
    private var fdlReR: DoubleArray = DoubleArray(0)
    private var fdlImR: DoubleArray = DoubleArray(0)
    private var fdlHead: Int = 0

    // 时域输入积木、上一块干声对齐缓冲与输出缓冲（固定 512 帧，零运行期分配）
    private val prevInL = DoubleArray(BLOCK_SIZE)
    private val prevInR = DoubleArray(BLOCK_SIZE)
    private val curInL = DoubleArray(BLOCK_SIZE)
    private val curInR = DoubleArray(BLOCK_SIZE)
    private val curOutL = DoubleArray(BLOCK_SIZE)
    private val curOutR = DoubleArray(BLOCK_SIZE)
    private var blockCursor: Int = 0

    // FFT 原地工作区与 513 频点半谱累加区
    private val fftRe = DoubleArray(FFT_SIZE)
    private val fftIm = DoubleArray(FFT_SIZE)
    private val accReL = DoubleArray(HALF_BINS)
    private val accImL = DoubleArray(HALF_BINS)
    private val accReR = DoubleArray(HALF_BINS)
    private val accImR = DoubleArray(HALF_BINS)

    // 逐样本平滑干湿比状态（避免实时拖动浓度滑块产生拉链噪，且在进出卷积时与 512 帧对齐干声无缝衔接）
    private var smoothedWetMix: Double = -1.0

    val isReady: Boolean
        get() = partitionCount > 0

    internal val fdlCapacityBins: Int
        get() = fdlReL.size

    val currentSmoothedWetMix: Double
        get() = if (smoothedWetMix < 0.0) 0.0 else smoothedWetMix

    fun isConfiguredFor(irId: String, sampleRateHz: Int): Boolean =
        partitionCount > 0 && configuredIrId == irId && configuredSampleRate == sampleRateHz

    fun primeWetMix(initialWetMix: Double) {
        smoothedWetMix = initialWetMix.coerceIn(0.0, 1.0)
    }

    fun configureFromPrecomputed(spectra: PrecomputedIrSpectra): Boolean {
        val pCount = spectra.partitionCount
        val totalHalfBins = pCount * HALF_BINS
        if (pCount <= 0 || spectra.irReL.size < totalHalfBins || spectra.irReR.size < totalHalfBins) {
            release()
            return false
        }
        irReL = spectra.irReL
        irImL = spectra.irImL
        irReR = spectra.irReR
        irImR = spectra.irImR
        if (fdlReL.size < totalHalfBins) {
            val borrowed = spectra.borrowWorkspace(totalHalfBins)
            if (borrowed != null) {
                fdlReL = borrowed.fdlReL
                fdlImL = borrowed.fdlImL
                fdlReR = borrowed.fdlReR
                fdlImR = borrowed.fdlImR
            } else {
                fdlReL = DoubleArray(totalHalfBins)
                fdlImL = DoubleArray(totalHalfBins)
                fdlReR = DoubleArray(totalHalfBins)
                fdlImR = DoubleArray(totalHalfBins)
            }
        }
        partitionCount = pCount
        configuredIrId = spectra.irId
        configuredSampleRate = spectra.sampleRateHz
        resetState()
        return true
    }

    fun configure(irId: String, ir: ParsedImpulseResponse, targetSampleRateHz: Int): Boolean {
        val spectra = precompute(irId, ir, targetSampleRateHz, preallocateWorkspaces = 1)
        if (spectra == null) {
            release()
            return false
        }
        return configureFromPrecomputed(spectra)
    }

    fun resetState() {
        val activeBins = partitionCount * HALF_BINS
        if (activeBins > 0 && fdlReL.size >= activeBins) {
            fdlReL.fill(0.0, 0, activeBins)
            fdlImL.fill(0.0, 0, activeBins)
            fdlReR.fill(0.0, 0, activeBins)
            fdlImR.fill(0.0, 0, activeBins)
        } else {
            fdlReL.fill(0.0)
            fdlImL.fill(0.0)
            fdlReR.fill(0.0)
            fdlImR.fill(0.0)
        }
        fdlHead = 0
        prevInL.fill(0.0)
        prevInR.fill(0.0)
        curInL.fill(0.0)
        curInR.fill(0.0)
        curOutL.fill(0.0)
        curOutR.fill(0.0)
        blockCursor = 0
        smoothedWetMix = -1.0
    }

    fun release() {
        partitionCount = 0
        configuredIrId = ""
        configuredSampleRate = 0
        irReL = DoubleArray(0)
        irImL = DoubleArray(0)
        irReR = DoubleArray(0)
        irImR = DoubleArray(0)
        fdlReL = DoubleArray(0)
        fdlImL = DoubleArray(0)
        fdlReR = DoubleArray(0)
        fdlImR = DoubleArray(0)
        fdlHead = 0
        prevInL.fill(0.0)
        prevInR.fill(0.0)
        curInL.fill(0.0)
        curInR.fill(0.0)
        curOutL.fill(0.0)
        curOutR.fill(0.0)
        blockCursor = 0
        smoothedWetMix = -1.0
    }

    /**
     * 原地处理任意长度 `n` 的立体声 64-bit 样本块，干湿声均具备精确 512 帧对齐（零梳状滤波、零堆分配）：
     * - 当 `wetRampStepPerFrame <= 0.0` 时立即采用目标 `wetMix`（保持离线测试恒定响应精度）；
     * - 当 `wetRampStepPerFrame > 0.0` 时逐样本平滑逼近 `wetMix`，彻底消除拖动浓度滑块与切入/切出时的拉链噪。
     */
    fun processBlockStereo(
        bL: DoubleArray,
        bR: DoubleArray,
        n: Int,
        wetMix: Double,
        wetRampStepPerFrame: Double = 0.0
    ) {
        if (partitionCount <= 0 || n <= 0) return
        val targetWet = wetMix.coerceIn(0.0, 1.0)
        val useRamp = wetRampStepPerFrame > 0.0
        var curWet = if (!useRamp || smoothedWetMix < 0.0) targetWet else smoothedWetMix
        var cursor = blockCursor
        var i = 0
        while (i < n) {
            if (useRamp && abs(curWet - targetWet) > 1e-7) {
                curWet = if (curWet < targetWet) {
                    minOf(targetWet, curWet + wetRampStepPerFrame)
                } else {
                    maxOf(targetWet, curWet - wetRampStepPerFrame)
                }
            } else {
                curWet = targetWet
            }
            val wet = curWet
            val dry = 1.0 - wet
            val inL = bL[i]
            val inR = bR[i]
            val outWetL = curOutL[cursor]
            val outWetR = curOutR[cursor]
            val outDryL = prevInL[cursor]
            val outDryR = prevInR[cursor]

            curInL[cursor] = if (inL.isFinite()) inL else 0.0
            curInR[cursor] = if (inR.isFinite()) inR else 0.0

            val mixedL = outDryL * dry + outWetL * wet
            val mixedR = outDryR * dry + outWetR * wet
            bL[i] = if (mixedL.isFinite()) mixedL else 0.0
            bR[i] = if (mixedR.isFinite()) mixedR else 0.0

            cursor++
            if (cursor == BLOCK_SIZE) {
                processFullPartitionBlock()
                cursor = 0
            }
            i++
        }
        smoothedWetMix = curWet
        blockCursor = cursor
    }

    private fun processFullPartitionBlock() {
        val pCount = partitionCount
        val slot = fdlHead
        val slotBase = slot * HALF_BINS

        // 1. 双声道实信号打包单次 1024-pt 前向 FFT，并解包 513 点 Hermitian 半谱写入 FDL
        System.arraycopy(prevInL, 0, fftRe, 0, BLOCK_SIZE)
        System.arraycopy(curInL, 0, fftRe, BLOCK_SIZE, BLOCK_SIZE)
        System.arraycopy(prevInR, 0, fftIm, 0, BLOCK_SIZE)
        System.arraycopy(curInR, 0, fftIm, BLOCK_SIZE, BLOCK_SIZE)
        fftInPlace(fftRe, fftIm, inverse = false)
        unpackStereoHalfSpectrum(
            zRe = fftRe,
            zIm = fftIm,
            outReL = fdlReL,
            outImL = fdlImL,
            outReR = fdlReR,
            outImR = fdlImR,
            dstOffset = slotBase
        )

        // 2. 513 频点半谱多分区复数乘积累加（相较全谱 1024 点算力与访存带宽均减半）
        accReL.fill(0.0)
        accImL.fill(0.0)
        accReR.fill(0.0)
        accImR.fill(0.0)

        var fdlIdx = slot
        for (p in 0 until pCount) {
            val hBase = p * HALF_BINS
            val xBase = fdlIdx * HALF_BINS
            var k = 0
            while (k < HALF_BINS) {
                val xOff = xBase + k
                val hOff = hBase + k
                val xrL = fdlReL[xOff]
                val xiL = fdlImL[xOff]
                val hrL = irReL[hOff]
                val hiL = irImL[hOff]
                accReL[k] += xrL * hrL - xiL * hiL
                accImL[k] += xrL * hiL + xiL * hrL

                val xrR = fdlReR[xOff]
                val xiR = fdlImR[xOff]
                val hrR = irReR[hOff]
                val hiR = irImR[hOff]
                accReR[k] += xrR * hrR - xiR * hiR
                accImR[k] += xrR * hiR + xiR * hrR
                k++
            }
            fdlIdx--
            if (fdlIdx < 0) fdlIdx = pCount - 1
        }

        // 3. 打包单次 1024-pt 反向 IFFT，截取 Overlap-Save 后半段 [512..1023] 同时输出左右声道
        packStereoHalfSpectrumForIfft(
            reL = accReL,
            imL = accImL,
            reR = accReR,
            imR = accImR,
            outRe = fftRe,
            outIm = fftIm
        )
        fftInPlace(fftRe, fftIm, inverse = true)
        for (j in 0 until BLOCK_SIZE) {
            val yL = fftRe[BLOCK_SIZE + j]
            val yR = fftIm[BLOCK_SIZE + j]
            curOutL[j] = if (yL.isFinite()) yL else 0.0
            curOutR[j] = if (yR.isFinite()) yR else 0.0
        }

        // 4. 推进历史块与 FDL 环指针：prevIn 保存刚完成卷积的 curIn，用作下一轮的相位对齐干声与 Overlap 窗口
        System.arraycopy(curInL, 0, prevInL, 0, BLOCK_SIZE)
        System.arraycopy(curInR, 0, prevInR, 0, BLOCK_SIZE)
        fdlHead = (slot + 1) % pCount
    }
}
