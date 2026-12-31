package com.concept.music

import com.concept.music.service.AudioEffectManager
import com.concept.music.service.dsp.StftVocalSuppressionProcessor
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 端侧 64-bit STFT 频域自适应人声抑制引擎专项声学与零回归单测：
 * - 验证中置 1kHz 纯人声信号 (`L == R`) 衰减深度 >= 18 dB；
 * - 验证 <130Hz 居中低频贝斯/底鼓 (`80Hz`) 能量保留 >= 95%（低频保护窗）；
 * - 验证偏置立体声伴奏乐器（纯左声道 2kHz）完整保留；
 * - 验证 `vocalRetention = 0.5f` 导唱比例比 `0.0f` 纯伴奏保留更多中置人声；
 * - 验证全程零 NaN / Inf、释放 (`release()`) 归零缓冲与 AudioEffectManager Offload 门控联动。
 */
class VocalSuppressionDspTest {

    private fun computeRms(buf: DoubleArray, start: Int, end: Int): Double {
        var sumSq = 0.0
        val count = (end - start).coerceAtLeast(1)
        for (i in start until end) {
            val v = buf[i]
            assertTrue("输出样本不得为 NaN 或 Inf", v.isFinite())
            sumSq += v * v
        }
        return sqrt(sumSq / count)
    }

    private fun processSignal(
        processor: StftVocalSuppressionProcessor,
        inL: DoubleArray,
        inR: DoubleArray,
        sampleRateHz: Int = 48_000,
        vocalRetentionRatio: Float = 0.0f
    ): Pair<DoubleArray, DoubleArray> {
        val outL = inL.copyOf()
        val outR = inR.copyOf()
        val blockSize = 512
        var offset = 0
        val tmpL = DoubleArray(blockSize)
        val tmpR = DoubleArray(blockSize)
        while (offset < outL.size) {
            val count = minOf(blockSize, outL.size - offset)
            System.arraycopy(outL, offset, tmpL, 0, count)
            System.arraycopy(outR, offset, tmpR, 0, count)
            processor.processBlockStereo(
                bL = tmpL,
                bR = tmpR,
                frameCount = count,
                sampleRateHz = sampleRateHz,
                vocalRetentionRatio = vocalRetentionRatio,
                targetWetMix = 1.0,
                wetRampStepPerFrame = 1.0 // 立即满湿以测试稳态声学性能
            )
            System.arraycopy(tmpL, 0, outL, offset, count)
            System.arraycopy(tmpR, 0, outR, offset, count)
            offset += count
        }
        return outL to outR
    }

    @Test
    fun testCenter1kHzVocalAttenuatedByAtLeast18dB() {
        val sr = 48_000
        val totalFrames = sr / 2 // 500ms 稳态
        val inL = DoubleArray(totalFrames) { i -> 0.5 * sin(2.0 * PI * 1000.0 * i / sr) }
        val inR = inL.copyOf()

        val processor = StftVocalSuppressionProcessor()
        val (outL, outR) = processSignal(processor, inL, inR, sr, vocalRetentionRatio = 0.0f)

        val steadyStart = totalFrames / 2
        val inRms = computeRms(inL, steadyStart, totalFrames)
        val outRmsL = computeRms(outL, steadyStart, totalFrames)
        val outRmsR = computeRms(outR, steadyStart, totalFrames)
        val attenDbL = 20.0 * log10(inRms / outRmsL.coerceAtLeast(1e-9))
        val attenDbR = 20.0 * log10(inRms / outRmsR.coerceAtLeast(1e-9))

        assertTrue("中置 1kHz 人声左声道衰减应 >= 18 dB，实际=${"%.2f".format(attenDbL)} dB", attenDbL >= 18.0)
        assertTrue("中置 1kHz 人声右声道衰减应 >= 18 dB，实际=${"%.2f".format(attenDbR)} dB", attenDbR >= 18.0)

        processor.release()
        assertFalse("release() 后应立即释放内部 STFT 缓冲池", processor.isAllocated)
    }

    @Test
    fun testCenter80HzBassPreservedAtLeast95Percent() {
        val sr = 48_000
        val totalFrames = sr / 2
        val inL = DoubleArray(totalFrames) { i -> 0.6 * sin(2.0 * PI * 80.0 * i / sr) }
        val inR = inL.copyOf()

        val processor = StftVocalSuppressionProcessor()
        val (outL, outR) = processSignal(processor, inL, inR, sr, vocalRetentionRatio = 0.0f)

        val steadyStart = totalFrames / 2
        val inRms = computeRms(inL, steadyStart, totalFrames)
        val outRmsL = computeRms(outL, steadyStart, totalFrames)
        val outRmsR = computeRms(outR, steadyStart, totalFrames)
        val retentionL = outRmsL / inRms
        val retentionR = outRmsR / inRms

        assertTrue("<130Hz 居中贝斯左声道应保留 >= 95%，实际=${"%.3f".format(retentionL)}", retentionL >= 0.95)
        assertTrue("<130Hz 居中贝斯右声道应保留 >= 95%，实际=${"%.3f".format(retentionR)}", retentionR >= 0.95)
    }

    @Test
    fun testHardPannedStereoInstrumentPreserved() {
        val sr = 48_000
        val totalFrames = sr / 2
        val inL = DoubleArray(totalFrames) { i -> 0.5 * sin(2.0 * PI * 2000.0 * i / sr) }
        val inR = DoubleArray(totalFrames) { 0.0 }

        val processor = StftVocalSuppressionProcessor()
        val (outL, _) = processSignal(processor, inL, inR, sr, vocalRetentionRatio = 0.0f)

        val steadyStart = totalFrames / 2
        val inRms = computeRms(inL, steadyStart, totalFrames)
        val outRmsL = computeRms(outL, steadyStart, totalFrames)
        val retention = outRmsL / inRms

        assertTrue("纯单侧立体声乐器能量应保留 >= 85%，实际=${"%.3f".format(retention)}", retention >= 0.85)
    }

    @Test
    fun testVocalRetentionSliderRetainsMoreGuideVocalThanPureMode() {
        val sr = 48_000
        val totalFrames = sr / 2
        val inL = DoubleArray(totalFrames) { i -> 0.5 * sin(2.0 * PI * 1200.0 * i / sr) }
        val inR = inL.copyOf()

        val pPure = StftVocalSuppressionProcessor()
        val (pureL, _) = processSignal(pPure, inL, inR, sr, vocalRetentionRatio = 0.0f)
        val pGuide = StftVocalSuppressionProcessor()
        val (guideL, _) = processSignal(pGuide, inL, inR, sr, vocalRetentionRatio = 0.5f)

        val steadyStart = totalFrames / 2
        val pureRms = computeRms(pureL, steadyStart, totalFrames)
        val guideRms = computeRms(guideL, steadyStart, totalFrames)
        assertTrue(
            "50% 导唱模式的中置人声残留能量应明显高于 0% 纯伴奏模式 (guide=$guideRms, pure=$pureRms)",
            guideRms > pureRms * 3.0
        )
    }

    @Test
    fun testAudioEffectManagerOffloadBypassGatingForRealtimeVocalSuppression() {
        AudioEffectManager.resetForTest()
        try {
            assertTrue("初始纯净态应允许 Audio Offload", AudioEffectManager.isPureBypassState())
            AudioEffectManager.setRealtimeVocalSuppression(true, 0.15f)
            assertFalse("开启端侧实时消原音后必须退出纯旁路态以运行软件 STFT DSP", AudioEffectManager.isPureBypassState())
            assertTrue(AudioEffectManager.realtimeVocalSuppressionEnabled)
            assertEquals(0.15f, AudioEffectManager.realtimeVocalRetentionRatio, 1e-4f)

            AudioEffectManager.setRealtimeVocalSuppression(false, 0.15f)
            assertTrue("关闭端侧实时消原音后应立即恢复纯净态放行 Offload", AudioEffectManager.isPureBypassState())
        } finally {
            AudioEffectManager.resetForTest()
        }
    }
}
