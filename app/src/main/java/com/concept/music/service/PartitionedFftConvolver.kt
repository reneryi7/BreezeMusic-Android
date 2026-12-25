package com.concept.music.service

import kotlin.math.PI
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
 * 后台线程预计算完成的不可变立体声频域脉冲响应分区：
 * - 供音频渲染线程 O(1) 零阻塞挂载，彻底消除切音效时的音频线程 FFT 卡顿/爆音；
 * - 双 Deck 交叉淡入淡出期间共享同一份只读频域数组，减少 50% 卷积内存占用。
 */
internal class PrecomputedIrSpectra(
    val irId: String,
    val sampleRateHz: Int,
    val partitionCount: Int,
    val irReL: DoubleArray,
    val irImL: DoubleArray,
    val irReR: DoubleArray,
    val irImR: DoubleArray
)

/**
 * 64-bit 纯 Kotlin 零依赖均匀分段 FFT 立体声卷积引擎 (Uniformly Partitioned Overlap-Save, UPOLS)：
 * - 分块长度 `B = 512`、FFT 点数 `N = 1024`，运行期音频线程严格零堆分配；
 * - 内部维护 512 帧重叠输入与相位严格对齐的干声延时缓冲，调节「音效浓度 (wetMix)」时干湿零相位差、无梳状滤波；
 * - 自动按音轨采样率重采样脉冲响应（如 44.1kHz -> 48kHz / 96kHz）并钳位至 ≤ 1.0s 时长上限，保障低 CPU 与有界内存。
 */
internal class PartitionedFftConvolver {
    companion object {
        const val BLOCK_SIZE = 512
        const val FFT_SIZE = 1024
        const val MAX_IR_DURATION_SEC = 1.0
        const val MAX_PARTITIONS = 96

        /**
         * 针对高解析 Hi-Res 采样率自适应收紧分区上限，防止 96k/192kHz 下音频线程 CPU 过载发热：
         * - <= 48kHz：最多 96 分区（完整支持 ≤1.0s 脉冲响应）；
         * - <= 96kHz：最多 48 分区（~0.256s，CPU/内存减半）；
         * - > 96kHz（176.4k/192k/384kHz）：最多 32 分区（~0.085s @192kHz，降载 67%）。
         */
        internal fun maxPartitionsForSampleRate(sampleRateHz: Int): Int = when {
            sampleRateHz <= 48_000 -> MAX_PARTITIONS
            sampleRateHz <= 96_000 -> 48
            else -> 32
        }

        /**
         * 线程安全的离线/后台频域分区预计算（不依赖实例状态，可在 `Dispatchers.Default` 并发执行）。
         */
        internal fun precompute(
            irId: String,
            ir: ParsedImpulseResponse,
            targetSampleRateHz: Int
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
            val totalBins = pCount * FFT_SIZE

            val newIrReL = DoubleArray(totalBins)
            val newIrImL = DoubleArray(totalBins)
            val newIrReR = DoubleArray(totalBins)
            val newIrImR = DoubleArray(totalBins)
            val workRe = DoubleArray(FFT_SIZE)
            val workIm = DoubleArray(FFT_SIZE)

            for (p in 0 until pCount) {
                val startTap = p * BLOCK_SIZE
                val base = p * FFT_SIZE

                // Left partition FFT
                workRe.fill(0.0)
                workIm.fill(0.0)
                for (i in 0 until BLOCK_SIZE) {
                    val idx = startTap + i
                    if (idx < tapCount) {
                        val v = resampledL[idx].toDouble()
                        workRe[i] = if (v.isFinite()) v * scale else 0.0
                    }
                }
                fftInPlace(workRe, workIm, inverse = false)
                System.arraycopy(workRe, 0, newIrReL, base, FFT_SIZE)
                System.arraycopy(workIm, 0, newIrImL, base, FFT_SIZE)

                // Right partition FFT
                workRe.fill(0.0)
                workIm.fill(0.0)
                for (i in 0 until BLOCK_SIZE) {
                    val idx = startTap + i
                    if (idx < tapCount) {
                        val v = resampledR[idx].toDouble()
                        workRe[i] = if (v.isFinite()) v * scale else 0.0
                    }
                }
                fftInPlace(workRe, workIm, inverse = false)
                System.arraycopy(workRe, 0, newIrReR, base, FFT_SIZE)
                System.arraycopy(workIm, 0, newIrImR, base, FFT_SIZE)
            }

            return PrecomputedIrSpectra(
                irId = irId,
                sampleRateHz = sr,
                partitionCount = pCount,
                irReL = newIrReL,
                irImL = newIrImL,
                irReR = newIrReR,
                irImR = newIrImR
            )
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
            if (src.isEmpty() || srcRate <= 0 || dstRate <= 0) return FloatArray(0)
            if (srcRate == dstRate) {
                val len = minOf(src.size, maxDstFrames)
                return if (len == src.size) src.copyOf() else src.copyOf(len)
            }
            val ratio = srcRate.toDouble() / dstRate.toDouble()
            val dstLen = ((src.size.toDouble() * dstRate.toDouble()) / srcRate.toDouble())
                .toInt()
                .coerceIn(1, maxDstFrames)
            val out = FloatArray(dstLen)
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

    // 频域脉冲响应分块：长度 = partitionCount * FFT_SIZE
    private var irReL: DoubleArray = DoubleArray(0)
    private var irImL: DoubleArray = DoubleArray(0)
    private var irReR: DoubleArray = DoubleArray(0)
    private var irImR: DoubleArray = DoubleArray(0)

    // 频域延迟线 (FDL)：长度 = partitionCount * FFT_SIZE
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

    // FFT 原地工作区
    private val fftRe = DoubleArray(FFT_SIZE)
    private val fftIm = DoubleArray(FFT_SIZE)
    private val accReL = DoubleArray(FFT_SIZE)
    private val accImL = DoubleArray(FFT_SIZE)
    private val accReR = DoubleArray(FFT_SIZE)
    private val accImR = DoubleArray(FFT_SIZE)

    val isReady: Boolean
        get() = partitionCount > 0

    fun isConfiguredFor(irId: String, sampleRateHz: Int): Boolean =
        partitionCount > 0 && configuredIrId == irId && configuredSampleRate == sampleRateHz

    fun configureFromPrecomputed(spectra: PrecomputedIrSpectra): Boolean {
        val pCount = spectra.partitionCount
        val totalBins = pCount * FFT_SIZE
        if (pCount <= 0 || spectra.irReL.size < totalBins || spectra.irReR.size < totalBins) {
            release()
            return false
        }
        irReL = spectra.irReL
        irImL = spectra.irImL
        irReR = spectra.irReR
        irImR = spectra.irImR
        if (fdlReL.size != totalBins) {
            fdlReL = DoubleArray(totalBins)
            fdlImL = DoubleArray(totalBins)
            fdlReR = DoubleArray(totalBins)
            fdlImR = DoubleArray(totalBins)
        }
        partitionCount = pCount
        configuredIrId = spectra.irId
        configuredSampleRate = spectra.sampleRateHz
        resetState()
        return true
    }

    fun configure(irId: String, ir: ParsedImpulseResponse, targetSampleRateHz: Int): Boolean {
        val spectra = precompute(irId, ir, targetSampleRateHz)
        if (spectra == null) {
            release()
            return false
        }
        return configureFromPrecomputed(spectra)
    }

    fun resetState() {
        fdlReL.fill(0.0)
        fdlImL.fill(0.0)
        fdlReR.fill(0.0)
        fdlImR.fill(0.0)
        fdlHead = 0
        prevInL.fill(0.0)
        prevInR.fill(0.0)
        curInL.fill(0.0)
        curInR.fill(0.0)
        curOutL.fill(0.0)
        curOutR.fill(0.0)
        blockCursor = 0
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
    }

    /**
     * 原地处理任意长度 `n` 的立体声 64-bit 样本块，干湿声均具备精确 512 帧对齐（零梳状滤波、零堆分配）。
     */
    fun processBlockStereo(bL: DoubleArray, bR: DoubleArray, n: Int, wetMix: Double) {
        if (partitionCount <= 0 || n <= 0) return
        val wet = wetMix.coerceIn(0.0, 1.0)
        val dry = 1.0 - wet
        var cursor = blockCursor
        var i = 0
        while (i < n) {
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
        blockCursor = cursor
    }

    private fun processFullPartitionBlock() {
        val pCount = partitionCount
        val slot = fdlHead
        val slotBase = slot * FFT_SIZE

        // 1. 对 [prevIn(512), curIn(512)] 执行 1024-pt 前向 FFT 写入当前 FDL 槽位（左声道）
        System.arraycopy(prevInL, 0, fftRe, 0, BLOCK_SIZE)
        System.arraycopy(curInL, 0, fftRe, BLOCK_SIZE, BLOCK_SIZE)
        fftIm.fill(0.0)
        fftInPlace(fftRe, fftIm, inverse = false)
        System.arraycopy(fftRe, 0, fdlReL, slotBase, FFT_SIZE)
        System.arraycopy(fftIm, 0, fdlImL, slotBase, FFT_SIZE)

        // 右声道
        System.arraycopy(prevInR, 0, fftRe, 0, BLOCK_SIZE)
        System.arraycopy(curInR, 0, fftRe, BLOCK_SIZE, BLOCK_SIZE)
        fftIm.fill(0.0)
        fftInPlace(fftRe, fftIm, inverse = false)
        System.arraycopy(fftRe, 0, fdlReR, slotBase, FFT_SIZE)
        System.arraycopy(fftIm, 0, fdlImR, slotBase, FFT_SIZE)

        // 2. 频域多分区复数乘积累加
        accReL.fill(0.0)
        accImL.fill(0.0)
        accReR.fill(0.0)
        accImR.fill(0.0)

        var fdlIdx = slot
        for (p in 0 until pCount) {
            val hBase = p * FFT_SIZE
            val xBase = fdlIdx * FFT_SIZE
            var k = 0
            while (k < FFT_SIZE) {
                val xrL = fdlReL[xBase + k]
                val xiL = fdlImL[xBase + k]
                val hrL = irReL[hBase + k]
                val hiL = irImL[hBase + k]
                accReL[k] += xrL * hrL - xiL * hiL
                accImL[k] += xrL * hiL + xiL * hrL

                val xrR = fdlReR[xBase + k]
                val xiR = fdlImR[xBase + k]
                val hrR = irReR[hBase + k]
                val hiR = irImR[hBase + k]
                accReR[k] += xrR * hrR - xiR * hiR
                accImR[k] += xrR * hiR + xiR * hrR
                k++
            }
            fdlIdx--
            if (fdlIdx < 0) fdlIdx = pCount - 1
        }

        // 3. IFFT 还原并截取 Overlap-Save 后半段 [512..1023] 作为精确线性卷积输出
        fftInPlace(accReL, accImL, inverse = true)
        fftInPlace(accReR, accImR, inverse = true)
        for (j in 0 until BLOCK_SIZE) {
            val yL = accReL[BLOCK_SIZE + j]
            val yR = accReR[BLOCK_SIZE + j]
            curOutL[j] = if (yL.isFinite()) yL else 0.0
            curOutR[j] = if (yR.isFinite()) yR else 0.0
        }

        // 4. 推进历史块与 FDL 环指针：prevIn 保存刚完成卷积的 curIn，用作下一轮的相位对齐干声与 Overlap 窗口
        System.arraycopy(curInL, 0, prevInL, 0, BLOCK_SIZE)
        System.arraycopy(curInR, 0, prevInR, 0, BLOCK_SIZE)
        fdlHead = (slot + 1) % pCount
    }
}
