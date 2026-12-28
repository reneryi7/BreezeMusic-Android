package com.concept.music

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.AudioRhythmTelemetry
import com.concept.music.service.ConceptMasteringAudioProcessor
import com.concept.music.service.CrossfadePolicy
import com.concept.music.service.EffectPreset
import com.concept.music.service.PlaybackService
import com.concept.music.ui.viewmodel.PlayerUiState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * 真·双轨等功率交叉淡入淡出（True Crossfade）全链路单元测试：
 * 覆盖等功率数学守恒、短曲与模式互斥降级、手动切歌交叉守卫、倍速墙钟闹钟换算、
 * DSP 48kHz 样本级直通/快路径/完整母带三管线包络与 Bit-Perfect 零拷贝还原、
 * 淡出归零静音排空防咔哒音、淡入中途打断无阶跃接续、副 Deck 遥测隔离以及服务/UI 接线回归守卫。
 */
class TrueCrossfadeEngineTest {

    @Before
    fun setUp() {
        AudioEffectManager.resetForTest()
        AudioEffectManager.setPreset(EffectPreset.OFF)
        AudioEffectManager.setEqualLoudnessCompensation(false)
        AudioEffectManager.setVolumeNormalizationEnabled(false)
        PlaybackService.audioFocusDuckGain = 1.0f
    }

    @After
    fun tearDown() {
        AudioEffectManager.resetForTest()
        PlaybackService.audioFocusDuckGain = 1.0f
    }

    private fun feedConstantPcm16(
        processor: ConceptMasteringAudioProcessor,
        frames: Int,
        sampleValue: Short = 20_000
    ): ShortArray {
        val input = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            input.putShort(sampleValue)
            input.putShort(sampleValue)
        }
        input.flip()
        processor.queueInput(input)
        val out = processor.output.order(ByteOrder.LITTLE_ENDIAN)
        val outFrames = out.remaining() / 4
        val left = ShortArray(outFrames)
        for (i in 0 until outFrames) {
            left[i] = out.short
            out.short // skip right
        }
        return left
    }

    @Test
    fun testEqualPowerCurveConservesAcousticPower() {
        val points = floatArrayOf(0f, 0.1f, 0.25f, 0.5f, 0.75f, 0.9f, 1f)
        for (t in points) {
            val (outG, inG) = CrossfadePolicy.computeEqualPowerGains(t)
            val powerSum = outG * outG + inG * inG
            assertEquals("等功率曲线在 t=$t 处应满足 out² + in² = 1", 1.0f, powerSum, 1e-4f)
        }
        val (midOut, midIn) = CrossfadePolicy.computeEqualPowerGains(0.5f)
        assertEquals(0.7071f, midOut, 1e-3f)
        assertEquals(0.7071f, midIn, 1e-3f)
    }

    @Test
    fun testAutoCrossfadePolicyRespectsGuardsAndShortTracks() {
        // 默认 0s 关闭
        assertEquals(
            0L,
            CrossfadePolicy.computeEffectiveAutoCrossfadeMs(
                configuredSeconds = 0,
                currentDurationMs = 240_000L,
                nextDurationMs = 220_000L,
                repeatMode = Player.REPEAT_MODE_OFF,
                climaxModeEnabled = false,
                sleepPendingStopAtTrackEnd = false
            )
        )
        // 正常长曲 6s 与 12s 上限钳位
        assertEquals(
            6_000L,
            CrossfadePolicy.computeEffectiveAutoCrossfadeMs(6, 210_000L, 180_000L, Player.REPEAT_MODE_OFF, false, false)
        )
        assertEquals(
            12_000L,
            CrossfadePolicy.computeEffectiveAutoCrossfadeMs(99, 240_000L, 240_000L, Player.REPEAT_MODE_OFF, false, false)
        )
        // 单曲循环 / 副歌速刷 / 睡眠播完当前曲停止 均严格互斥跳过
        assertEquals(
            0L,
            CrossfadePolicy.computeEffectiveAutoCrossfadeMs(6, 240_000L, 240_000L, Player.REPEAT_MODE_ONE, false, false)
        )
        assertEquals(
            0L,
            CrossfadePolicy.computeEffectiveAutoCrossfadeMs(6, 240_000L, 240_000L, Player.REPEAT_MODE_OFF, true, false)
        )
        assertEquals(
            0L,
            CrossfadePolicy.computeEffectiveAutoCrossfadeMs(6, 240_000L, 240_000L, Player.REPEAT_MODE_OFF, false, true)
        )
        // 短曲保护：18s 曲目配 12s 交叉 -> 安全收缩至 18000 / 4 = 4500ms
        assertEquals(
            4_500L,
            CrossfadePolicy.computeEffectiveAutoCrossfadeMs(12, 18_000L, 200_000L, Player.REPEAT_MODE_OFF, false, false)
        )
        // 极短音频（<10s）直接退化为无缝切歌
        assertEquals(
            0L,
            CrossfadePolicy.computeEffectiveAutoCrossfadeMs(6, 8_000L, 200_000L, Player.REPEAT_MODE_OFF, false, false)
        )
        assertEquals(
            0L,
            CrossfadePolicy.computeEffectiveAutoCrossfadeMs(6, 200_000L, 7_500L, Player.REPEAT_MODE_OFF, false, false)
        )
    }

    @Test
    fun testManualSkipCrossfadeGuardsPreventSameTrackAndSeekCollision() {
        assertTrue(
            CrossfadePolicy.shouldTriggerManualSkipCrossfade(
                manualSkipEnabled = true,
                isPrimaryActivelyPlaying = true,
                currentMediaId = "song_A",
                targetMediaId = "song_B",
                startPositionMs = 0L,
                climaxModeEnabled = false
            )
        )
        assertFalse(
            "手动交叉开关关闭时不应触发",
            CrossfadePolicy.shouldTriggerManualSkipCrossfade(false, true, "song_A", "song_B", 0L, false)
        )
        assertFalse(
            "未在播放态不应触发",
            CrossfadePolicy.shouldTriggerManualSkipCrossfade(true, false, "song_A", "song_B", 0L, false)
        )
        assertFalse(
            "同一首歌切换音质/重试严禁触发自我叠音",
            CrossfadePolicy.shouldTriggerManualSkipCrossfade(true, true, "song_A", "song_A", 0L, false)
        )
        assertFalse(
            "断点续播（startPositionMs > 0）不应触发手动交叉",
            CrossfadePolicy.shouldTriggerManualSkipCrossfade(true, true, "song_A", "song_B", 45_000L, false)
        )
        assertFalse(
            "副歌速刷模式下不应触发手动交叉",
            CrossfadePolicy.shouldTriggerManualSkipCrossfade(true, true, "song_A", "song_B", 0L, true)
        )
    }

    @Test
    fun testWallDelayCompensatesPlaybackSpeed() {
        assertEquals(10_000L, CrossfadePolicy.computeWallDelayMs(remainingTrackMs = 20_000L, leadMs = 10_000L, playbackSpeed = 1.0f))
        assertEquals(5_000L, CrossfadePolicy.computeWallDelayMs(remainingTrackMs = 20_000L, leadMs = 10_000L, playbackSpeed = 2.0f))
        assertEquals(20_000L, CrossfadePolicy.computeWallDelayMs(remainingTrackMs = 20_000L, leadMs = 10_000L, playbackSpeed = 0.5f))
        assertEquals(0L, CrossfadePolicy.computeWallDelayMs(remainingTrackMs = 4_000L, leadMs = 10_000L, playbackSpeed = 1.0f))
    }

    @Test
    fun testDspSampleAccurateCrossfadeInPreservesThroughFlushAndReturnsToBitPerfect() {
        val processor = ConceptMasteringAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        // 模拟新 Deck 在 prepare() / onFlush() 前武装 100ms (4800 帧) 等功率正弦淡入，同时叠加全局 antiPop 请求验证不会双重衰减
        AudioEffectManager.requestAntiPopFadeIn(durationMs = 80)
        processor.armCrossfadeIn(durationMs = 100)
        processor.flush()

        assertFalse("武装交叉淡入后应屏蔽冗余 antiPop 淡入", processor.isAntiPopFadeActiveForTest())
        val left = feedConstantPcm16(processor, frames = 5_200, sampleValue = 20_000)

        assertTrue("首帧应接近 0 平滑起升 (actual=${left[0]})", abs(left[0].toInt()) <= 20)
        val midExpected = (20_000.0 * sin(PI * 0.25)).toInt() // ~14142
        assertTrue(
            "50ms 中点应严格对齐 sin(π/4) 等功率值 (expected≈$midExpected, actual=${left[2400]})",
            abs(left[2400].toInt() - midExpected) <= 40
        )
        assertEquals("100ms 交叉淡入完成后应立即恢复 100% Bit-Perfect 原值", 20_000.toShort(), left[5000])
        assertFalse("淡入结束后交叉状态应自动归零退出", processor.isCrossfadeActiveForTest())
    }

    @Test
    fun testDspCrossfadeOutEntersSilenceDrainAndHandlesMidFadeInInterruptSmoothly() {
        val processor = ConceptMasteringAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()

        // 1. 先跑 100ms 完整淡出（4800 帧）再多喂 400 帧验证静音排空保护态
        processor.armCrossfadeOut(durationMs = 100)
        val outSamples = feedConstantPcm16(processor, frames = 5_200, sampleValue = 20_000)
        assertTrue("淡出首帧应保持满幅 (actual=${outSamples[0]})", outSamples[0] >= 19_980)
        val midExpected = (20_000.0 * sin(PI * 0.25)).toInt()
        assertTrue(
            "50ms 中点应严格对齐 cos(π/4) (actual=${outSamples[2400]})",
            abs(outSamples[2400].toInt() - midExpected) <= 40
        )
        assertEquals("淡出归零后必须自动转入静音排空态", ConceptMasteringAudioProcessor.XFADE_SILENCE, processor.activeCrossfadeModeForTest())
        assertEquals("静音排空帧必须绝对为 0，确保 AudioTrack 排空防 stop() 咔哒音", 0.toShort(), outSamples[5000])
        assertEquals(0.toShort(), outSamples[5199])

        // 2. 再次复用前清空包络并测试：200ms 淡入走到一半（~0.707）突然被打断切为 100ms 淡出，不得瞬跳回 1.0！
        processor.clearCrossfadeEnvelope()
        processor.flush()
        processor.armCrossfadeIn(durationMs = 200) // 9600 帧
        val halfIn = feedConstantPcm16(processor, frames = 4_800, sampleValue = 20_000)
        val lastInSample = halfIn.last().toInt()
        assertTrue("淡入中点样本应约 14142 (actual=$lastInSample)", lastInSample in 13_900..14_350)

        processor.armCrossfadeOut(durationMs = 100)
        val interruptedOut = feedConstantPcm16(processor, frames = 5_000, sampleValue = 20_000)
        assertTrue(
            "打断转淡出的首帧必须从当前实时增益平滑衔接，严禁阶跃回 20000 (lastIn=$lastInSample, firstOut=${interruptedOut[0]})",
            abs(interruptedOut[0].toInt() - lastInSample) <= 150
        )
        assertEquals("打断淡出结束同样归零静音", 0.toShort(), interruptedOut[4950])
    }

    @Test
    fun testDspCrossfadeWorksOnFastVolNormAndFullMasteringPathsAndIsolatesSecondaryTelemetry() {
        // 1. 响度均衡快路径下验证淡出归零
        AudioEffectManager.setVolumeNormalizationEnabled(true)
        val fastProc = ConceptMasteringAudioProcessor().apply { isTelemetryPrimary = false }
        fastProc.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        fastProc.flush()

        AudioRhythmTelemetry.limiterGainReductionDb = -2.5f
        fastProc.armCrossfadeOut(durationMs = 80) // 3840 帧
        val fastOut = feedConstantPcm16(fastProc, frames = 4_200, sampleValue = 28_000)
        assertEquals("快路径淡出结束后同样进入绝对静音排空", 0.toShort(), fastOut[4100])
        assertEquals(
            "副 Deck (isTelemetryPrimary=false) 绝不得覆盖主 Deck 的限幅遥测",
            -2.5f,
            AudioRhythmTelemetry.limiterGainReductionDb,
            1e-4f
        )

        // 2. 完整 64-bit 母带管线下验证淡出归零与遥测隔离
        AudioEffectManager.setPreset(EffectPreset.VIPER_3D)
        val fullProc = ConceptMasteringAudioProcessor().apply { isTelemetryPrimary = false }
        fullProc.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        fullProc.flush()
        AudioRhythmTelemetry.headroomGainDb = -1.8f
        fullProc.armCrossfadeOut(durationMs = 80)
        val fullOut = feedConstantPcm16(fullProc, frames = 4_200, sampleValue = 18_000)
        assertEquals("完整母带路径淡出结束后同样进入绝对静音排空", 0.toShort(), fullOut[4100])
        assertEquals(
            "副 Deck 完整母带路径绝不得覆盖主 Deck 的净空遥测",
            -1.8f,
            AudioRhythmTelemetry.headroomGainDb,
            1e-4f
        )
    }

    @Test
    fun testDefaultsAndArchitectureWiringGuards() {
        val defaultState = PlayerUiState()
        assertEquals("默认自动交叉淡入淡出应关闭 (0s) 以保障零负担与熄屏 Audio Offload", 0, defaultState.crossfadeSeconds)
        assertFalse("默认手动切歌平滑交叉开关应关闭", defaultState.manualSkipCrossfadeEnabled)

        val appDir = listOf(File("app"), File(".")).first { File(it, "src/main/java").exists() }
        val serviceSource = File(appDir, "src/main/java/com/concept/music/service/PlaybackService.kt").readModuleSourceText()
        assertTrue(
            "PlaybackService 必须挂载 DualDeckCrossfadePlayer",
            serviceSource.contains("DualDeckCrossfadePlayer(") && serviceSource.contains("AdaptiveDeckLoadControl(")
        )
        assertTrue(
            "PlaybackService 必须禁用内部 ExoPlayer 自动焦权并由统一协调器管理三档焦点",
            serviceSource.contains(".setAudioAttributes(audioAttributes, false)") &&
                serviceSource.contains("unifiedAudioFocusChangeListener")
        )
        assertTrue(
            "PlaybackService 必须接入 onTrimMemory 释放空闲副 Deck",
            serviceSource.contains("override fun onTrimMemory") && serviceSource.contains("releaseSecondaryIfIdle = true")
        )

        val settingsSource = File(appDir, "src/main/java/com/concept/music/ui/settings/SettingsScreen.kt").readModuleSourceText()
        assertTrue(
            "设置页必须升级为 0..12s 交叉淡入淡出并包含手动切歌平滑交叉开关",
            settingsSource.contains("\"交叉淡入淡出\"") &&
                settingsSource.contains("valueRange = 0f..12f") &&
                settingsSource.contains("title = \"手动切歌平滑交叉\"")
        )
    }
}
