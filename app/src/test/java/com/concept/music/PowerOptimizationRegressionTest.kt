package com.concept.music

import android.os.Build
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricLine
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.AudioEffectState
import com.concept.music.service.CarAvrcpLyricFormatter
import com.concept.music.service.CarCabinAcousticMode
import com.concept.music.service.CarCabinDspOverlay
import com.concept.music.service.EffectPreset
import com.concept.music.service.PlaybackService
import com.concept.music.service.ReverbMode
import com.concept.music.service.StereoSchroederReverb
import com.concept.music.service.VipGuardianManager
import com.concept.music.ui.theme.DisplayRefreshRateVoting
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 全链路功耗优化（Batch 1 ~ Batch 4）核心纯函数回归测试：
 * 覆盖智能 FFmpeg/MediaCodec 音频解码分流、熄屏动态 Audio Offload 资格、动态 WakeMode 降级、
 * LTPO / Android 15+ ARR 动态刷新率投票、纯直通 DSP 判定、混响惰性缓冲分配与车载歌词停表边界。
 */
class PowerOptimizationRegressionTest {

    @Test
    fun testHybridAudioDecoderRoutingProtectsLegacyAndHiResFlac() {
        // Android 8–12 (API <= 31)：全部 FLAC（含 16-bit 44.1kHz）仍优先 FFmpeg 规避损坏 Codec2
        assertTrue(
            PlaybackService.shouldPreferFfmpegForFormat(
                mimeType = MimeTypes.AUDIO_FLAC,
                pcmEncoding = C.ENCODING_PCM_16BIT,
                sampleRate = 44_100,
                sdkInt = Build.VERSION_CODES.S
            )
        )
        // Android 12L+ (API >= 32)：24-bit 或 >48kHz Hi-Res FLAC 优先 FFmpeg
        assertTrue(
            PlaybackService.shouldPreferFfmpegForFormat(
                mimeType = MimeTypes.AUDIO_FLAC,
                pcmEncoding = C.ENCODING_PCM_24BIT,
                sampleRate = 48_000,
                sdkInt = Build.VERSION_CODES.S_V2
            )
        )
        assertTrue(
            PlaybackService.shouldPreferFfmpegForFormat(
                mimeType = MimeTypes.AUDIO_FLAC,
                pcmEncoding = C.ENCODING_PCM_16BIT,
                sampleRate = 96_000,
                sdkInt = 34
            )
        )
        // Android 12L+ (API >= 32)：标准 16-bit <=48kHz FLAC 放行硬件解码
        assertFalse(
            PlaybackService.shouldPreferFfmpegForFormat(
                mimeType = MimeTypes.AUDIO_FLAC,
                pcmEncoding = C.ENCODING_PCM_16BIT,
                sampleRate = 44_100,
                sdkInt = Build.VERSION_CODES.S_V2
            )
        )
        // APE / ALAC 始终优先 FFmpeg
        assertTrue(PlaybackService.shouldPreferFfmpegForFormat("audio/x-ape", C.ENCODING_PCM_16BIT, 44_100, 35))
        assertTrue(PlaybackService.shouldPreferFfmpegForFormat("audio/alac", C.ENCODING_PCM_16BIT, 44_100, 35))
        // MP3 / AAC / Opus / Vorbis 全版本优先硬件解码（支持 Offload）
        assertFalse(PlaybackService.shouldPreferFfmpegForFormat(MimeTypes.AUDIO_MPEG, C.ENCODING_INVALID, 44_100, 29))
        assertFalse(PlaybackService.shouldPreferFfmpegForFormat(MimeTypes.AUDIO_AAC, C.ENCODING_INVALID, 48_000, 34))
        assertFalse(PlaybackService.shouldPreferFfmpegForFormat(MimeTypes.AUDIO_OPUS, C.ENCODING_INVALID, 48_000, 34))
        assertFalse(PlaybackService.shouldPreferFfmpegForFormat(MimeTypes.AUDIO_VORBIS, C.ENCODING_INVALID, 44_100, 31))
    }

    @Test
    fun testDynamicAudioOffloadEligibilityGuards() {
        fun eval(
            sdkInt: Int = 34,
            isCar: Boolean = false,
            pureBypass: Boolean = true,
            telemetry: Boolean = false,
            speed: Float = 1.0f,
            pitch: Float = 1.0f,
            duck: Float = 1.0f,
            crossfade: Int = 0,
            climax: Boolean = false,
            screenOn: Boolean = false
        ): Boolean = PlaybackService.shouldEnableDynamicAudioOffload(
            sdkInt = sdkInt,
            isCarFlavor = isCar,
            isPureBypass = pureBypass,
            telemetrySamplingEnabled = telemetry,
            playbackSpeed = speed,
            playbackPitch = pitch,
            focusDuckGain = duck,
            crossfadeSeconds = crossfade,
            climaxFadeActive = climax,
            isScreenInteractive = screenOn
        )

        assertTrue("API 34 手机熄屏纯直通 1.0x 应允许 Audio Offload", eval())
        assertFalse("API 29 低于 API 30 gapless offload 门槛应禁用", eval(sdkInt = 29))
        assertFalse("车机独立包应禁用 Audio Offload", eval(isCar = true))
        assertFalse("亮屏态应禁用", eval(screenOn = true))
        assertFalse("DSP 激活时应禁用", eval(pureBypass = false))
        assertFalse("律动遥测激活时应禁用", eval(telemetry = true))
        assertFalse("变速播放应禁用", eval(speed = 1.25f))
        assertFalse("变调播放应禁用", eval(pitch = 0.9f))
        assertFalse("导航/通知闪避压低音量期间应禁用", eval(duck = 0.35f))
        assertFalse("开启跨曲淡入淡出应禁用", eval(crossfade = 4))
        assertFalse("开启高潮速刷应禁用", eval(climax = true))
    }

    @Test
    fun testDynamicWakeModeDowngradesToLocalWhenNoNetworkStreamingNeeded() {
        assertEquals(
            C.WAKE_MODE_NONE,
            PlaybackService.resolveOptimalWakeMode(
                guardianEnabled = false,
                isLocalUri = false,
                isFullyCached = false,
                isLoading = true,
                bufferedPositionMs = 0L,
                durationMs = 200_000L
            )
        )
        assertEquals(
            C.WAKE_MODE_LOCAL,
            PlaybackService.resolveOptimalWakeMode(
                guardianEnabled = true,
                isLocalUri = true,
                isFullyCached = false,
                isLoading = true,
                bufferedPositionMs = 10_000L,
                durationMs = 200_000L
            )
        )
        assertEquals(
            C.WAKE_MODE_LOCAL,
            PlaybackService.resolveOptimalWakeMode(
                guardianEnabled = true,
                isLocalUri = false,
                isFullyCached = true,
                isLoading = true,
                bufferedPositionMs = 10_000L,
                durationMs = 240_000L
            )
        )
        assertEquals(
            C.WAKE_MODE_LOCAL,
            PlaybackService.resolveOptimalWakeMode(
                guardianEnabled = true,
                isLocalUri = false,
                isFullyCached = false,
                isLoading = false,
                bufferedPositionMs = 199_500L,
                durationMs = 200_000L
            )
        )
        assertEquals(
            C.WAKE_MODE_NETWORK,
            PlaybackService.resolveOptimalWakeMode(
                guardianEnabled = true,
                isLocalUri = false,
                isFullyCached = false,
                isLoading = true,
                bufferedPositionMs = 40_000L,
                durationMs = 240_000L,
                currentPositionMs = 10_000L
            )
        )
        // 非加载态且内存余量 >= 15s（大无损触达 32MB 缓冲上限后的平台期）：释放 WifiLock 放行 Wi-Fi DTIM 休眠
        assertEquals(
            C.WAKE_MODE_LOCAL,
            PlaybackService.resolveOptimalWakeMode(
                guardianEnabled = true,
                isLocalUri = false,
                isFullyCached = false,
                isLoading = false,
                bufferedPositionMs = 189_000L,
                durationMs = 240_000L,
                currentPositionMs = 139_000L
            )
        )
        // 非加载态但余量不足 15s（网络波动/低缓冲）：继续保留 WifiLock 护航
        assertEquals(
            C.WAKE_MODE_NETWORK,
            PlaybackService.resolveOptimalWakeMode(
                guardianEnabled = true,
                isLocalUri = false,
                isFullyCached = false,
                isLoading = false,
                bufferedPositionMs = 45_000L,
                durationMs = 240_000L,
                currentPositionMs = 40_000L
            )
        )
    }

    @Test
    fun testLtpoDynamicRefreshRateVotingAndSeamlessParams() {
        assertFalse(DisplayRefreshRateVoting.shouldVoteHighRefreshRate(false, false, 0, false))
        assertTrue(DisplayRefreshRateVoting.shouldVoteHighRefreshRate(true, false, 0, false))
        assertTrue(DisplayRefreshRateVoting.shouldVoteHighRefreshRate(false, true, 0, false))
        assertTrue(DisplayRefreshRateVoting.shouldVoteHighRefreshRate(false, false, 1, false))
        assertFalse(
            "系统省电模式下应放行 LTPO 自动降频",
            DisplayRefreshRateVoting.shouldVoteHighRefreshRate(true, true, 2, true)
        )

        // API 31+ 活跃态仅设 preferredRefreshRate，避免 preferredDisplayModeId 硬锁切换闪烁
        assertEquals(0 to 120f, DisplayRefreshRateVoting.resolveWindowRefreshParams(true, 7, 120f, 34))
        // API 30 老机型保留 modeId
        assertEquals(7 to 120f, DisplayRefreshRateVoting.resolveWindowRefreshParams(true, 7, 120f, 30))
        // 静止释放归零
        assertEquals(0 to 0f, DisplayRefreshRateVoting.resolveWindowRefreshParams(false, 7, 120f, 34))

        // 引用计数边沿通知验证
        DisplayRefreshRateVoting.resetForTest()
        val edges = mutableListOf<Boolean>()
        DisplayRefreshRateVoting.onMotionLeaseEdgeChanged = { edges.add(it) }
        DisplayRefreshRateVoting.acquireContinuousMotionLease()
        DisplayRefreshRateVoting.acquireContinuousMotionLease()
        DisplayRefreshRateVoting.releaseContinuousMotionLease()
        DisplayRefreshRateVoting.releaseContinuousMotionLease()
        DisplayRefreshRateVoting.releaseContinuousMotionLease() // 冗余释放不跌破 0
        assertEquals(listOf(true, false), edges)
        assertEquals(0, DisplayRefreshRateVoting.currentLeaseCount())
        DisplayRefreshRateVoting.resetForTest()
    }

    @Test
    fun testAudioEffectPureBypassStateCheck() {
        val off = AudioEffectState(isEnabled = false, currentPreset = EffectPreset.OFF)
        assertTrue(AudioEffectManager.isPureBypassState(off, CarCabinDspOverlay.Disabled))
        assertFalse(
            AudioEffectManager.isPureBypassState(
                off.copy(isEnabled = true, currentPreset = EffectPreset.FLAT),
                CarCabinDspOverlay.Disabled
            )
        )
        assertFalse(
            AudioEffectManager.isPureBypassState(
                off.copy(volumeNormalizationEnabled = true),
                CarCabinDspOverlay.Disabled
            )
        )
        assertFalse(
            AudioEffectManager.isPureBypassState(
                off.copy(channelBalance = 0.2f),
                CarCabinDspOverlay.Disabled
            )
        )
        assertFalse(
            AudioEffectManager.isPureBypassState(
                off,
                CarCabinDspOverlay(active = true, mode = CarCabinAcousticMode.DRIVER_SWEET_SPOT)
            )
        )
        assertTrue(
            "A/B 对比直通开启时应判定为纯直通",
            AudioEffectManager.isPureBypassState(
                off.copy(isEnabled = true, currentPreset = EffectPreset.FLAT, isAbBypassActive = true),
                CarCabinDspOverlay(active = true, mode = CarCabinAcousticMode.DRIVER_SWEET_SPOT)
            )
        )
    }

    @Test
    fun testLazyReverbAndCarAvrcpLyricStopAfterLastLine() {
        val reverb = StereoSchroederReverb()
        reverb.clearBuffers() // 未分配时 O(1) 空操作无异常
        reverb.configure(48_000, ReverbMode.NONE, AudioEffectState())
        reverb.configure(48_000, ReverbMode.PLATE, AudioEffectState(reverbWetMix = 300))
        val bufL = DoubleArray(64) { 0.1 }
        val bufR = DoubleArray(64) { -0.1 }
        reverb.processBlockStereo(bufL, bufR, 64, ReverbMode.PLATE)
        val outPair = FloatArray(2)
        reverb.processStereo(0.1f, -0.1f, ReverbMode.PLATE, outPair)
        assertTrue(outPair[0].isFinite() && outPair[1].isFinite())
        reverb.clearBuffers()

        // 无歌词与末句唱完后直接返回 -1L 停表
        assertEquals(-1L, CarAvrcpLyricFormatter.computeNextWakeupDelayMs(LyricData.Empty, 5_000L, 1.0f))
        val singleLine = LyricData(
            lines = listOf(LyricLine(startTimeMs = 1_000L, durationMs = 3_000L, text = "最后一句"))
        )
        assertEquals(-1L, CarAvrcpLyricFormatter.computeNextWakeupDelayMs(singleLine, 5_000L, 1.0f))
    }

    @Test
    fun testVipGuardianLegacyPeriodicJobMigrationAndLifecycleOwnerR8Guards() {
        // 旧版 6h 周期任务或缺少 batteryNotLow 约束的任务在升级后必须被自动替换
        assertTrue(VipGuardianManager.shouldReplacePendingGuardianJob(isPeriodic = true, requiresBatteryNotLow = false, forceReschedule = false))
        assertTrue(VipGuardianManager.shouldReplacePendingGuardianJob(isPeriodic = true, requiresBatteryNotLow = true, forceReschedule = false))
        assertTrue(VipGuardianManager.shouldReplacePendingGuardianJob(isPeriodic = false, requiresBatteryNotLow = false, forceReschedule = false))
        assertTrue(VipGuardianManager.shouldReplacePendingGuardianJob(isPeriodic = false, requiresBatteryNotLow = true, forceReschedule = true))
        assertFalse(VipGuardianManager.shouldReplacePendingGuardianJob(isPeriodic = false, requiresBatteryNotLow = true, forceReschedule = false))

        // 防止 lifecycle-runtime-compose 2.8.x + Compose 1.6.x 在 R8 混淆后冷启抛出 LocalLifecycleOwner not present
        val appDir = listOf(File("."), File("app")).firstOrNull { File(it, "proguard-rules.pro").isFile }
            ?: error("找不到 app/proguard-rules.pro")
        val proguard = File(appDir, "proguard-rules.pro").readModuleSourceText()
        assertTrue(
            "proguard-rules.pro 必须保留 AndroidCompositionLocals_androidKt.getLocalLifecycleOwner",
            proguard.contains("androidx.compose.ui.platform.AndroidCompositionLocals_androidKt") &&
                proguard.contains("getLocalLifecycleOwner()")
        )
        val themeSource = File(appDir, "src/main/java/com/concept/music/ui/theme/Theme.kt").readModuleSourceText()
        assertTrue(
            "ConceptMusicTheme 必须显式桥接 androidx.lifecycle.compose.LocalLifecycleOwner",
            themeSource.contains("androidx.lifecycle.compose.LocalLifecycleOwner provides")
        )
        // 首页「猜你喜欢」黑胶与迷你播放条 36dp 封面均应节流为 30fps（不修改窗口 preferredRefreshRate）
        val fmCardSource = File(appDir, "src/main/java/com/concept/music/ui/home/PersonalFmStageCard.kt").readModuleSourceText()
        assertTrue(
            "FmSleeveVinylStage 应通过 delay(throttleSleepMs) 节流至 30fps",
            fmCardSource.contains("val throttleSleepMs = 26L") && fmCardSource.contains("delay(throttleSleepMs)")
        )
        val miniBarSource = File(appDir, "src/main/java/com/concept/music/ui/components/MiniPlayerBar.kt").readModuleSourceText()
        assertTrue(
            "MiniPlayerBar 旋转封面应通过 delay(throttleSleepMs) 节流至 30fps",
            miniBarSource.contains("val throttleSleepMs = 26L") && miniBarSource.contains("delay(throttleSleepMs)")
        )
        val serviceSource = File(appDir, "src/main/java/com/concept/music/service/PlaybackService.kt").readModuleSourceText()
        assertTrue(
            "PlaybackService 冷启 crossfade_seconds 默认值应与 ViewModel (CrossfadePolicy.DEFAULT_CROSSFADE_SECONDS = 0s) 一致",
            serviceSource.contains("prefs.getInt(\"crossfade_seconds\", CrossfadePolicy.DEFAULT_CROSSFADE_SECONDS)")
        )
    }
}
