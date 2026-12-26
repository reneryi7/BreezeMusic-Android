package com.concept.music.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import com.concept.music.MainActivity
import com.concept.music.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicLong

/**
 * AndroidX Media3 官方后台播放与车载媒体树服务 (`MediaLibraryService`)
 * 提供锁屏控制、锁屏通知卡片实时歌词、通知栏控制面板、有线/蓝牙耳机与方向盘零延迟按键拦截、三档音频焦点与车载导航平滑闪避、
 * 车载蓝牙高定呼吸歌词推送以及 Android Auto / HiCar / CarWith / Carlink 媒体浏览树服务。
 */
class PlaybackService : MediaLibraryService() {

    private var player: DualDeckCrossfadePlayer? = null
    private var mediaSession: MediaLibrarySession? = null
    private var carForwardingPlayer: CarLyricForwardingPlayer? = null
    private val libraryScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val serviceIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @kotlin.OptIn(ExperimentalCoroutinesApi::class)
    private val audioDeviceSerialDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val audioDeviceEventSeq = AtomicLong(0L)
    private var audioManager: AudioManager? = null
    private var unifiedFocusRequest: AudioFocusRequest? = null
    private var duckReleaseHoldRunnable: Runnable? = null
    private var hasActiveAudioFocus: Boolean = false
    private var pausedForTransientFocusLoss: Boolean = false
    private var isInternalTransientFocusPause: Boolean = false
    private var audioDeviceCallback: AudioDeviceCallback? = null
    private var bgAutoAdvanceRunnable: Runnable? = null
    private var carNetworkRetryRunnable: Runnable? = null
    private var carBootResumeRunnable: Runnable? = null
    private var fgsBootstrapTimeoutRunnable: Runnable? = null
    private var isForegroundNotificationActive: Boolean = false
    private var lastAppliedCustomLayoutSig: String? = null
    private var carNetworkRetryCount: Int = 0
    private var bgRecoveryAttemptedMediaId: String? = null
    private var bgRecoveryAttemptCount: Int = 0
    private var bgConsecutiveErrorSkips: Int = 0
    private var initialDeviceEnumerationDone: Boolean = false
    @Volatile
    private var isScreenInteractive: Boolean = true
    private val connectedWiredIds = mutableSetOf<Int>()
    private val connectedBluetoothIds = mutableSetOf<Int>()
    private val connectedCarBusIds = mutableSetOf<Int>()
    private val verifiedCarControllers = CopyOnWriteArraySet<MediaSession.ControllerInfo>()

    private fun runOnMainThread(action: () -> Unit) {
        val mainLooper = Looper.getMainLooper()
        if (mainLooper == null || Looper.myLooper() == mainLooper) {
            action()
        } else {
            mainHandler?.post { runCatching { action() } }
        }
    }

    private fun pausePlayerForTransientFocusLoss() {
        val p = player ?: return
        isInternalTransientFocusPause = true
        try {
            if (p.isPlaying || p.playWhenReady) {
                p.pause()
            }
        } finally {
            isInternalTransientFocusPause = false
        }
    }

    /**
     * 服务级统一三档音频焦点监听器（同时覆盖 EXCLUSIVE 与 DUCK 模式）：
     * 双轨内部 ExoPlayer 统一禁用独立焦点申请（handleAudioFocus = false），
     * 确保交叉混音时双 Deck 内部绝不互抢焦点，同时外部来电/导航/其他应用抢焦可同步暂停或闪避两路音频。
     */
    private val unifiedAudioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        duckReleaseHoldRunnable?.let { mainHandler?.removeCallbacks(it) }
        duckReleaseHoldRunnable = null
        val mode = currentAudioFocusMode
        if (mode == AudioFocusMode.MIX) {
            audioFocusDuckGain = 1.0f
            pausedForTransientFocusLoss = false
            return@OnAudioFocusChangeListener
        }
        val carState = CarSessionManager.state.value
        val useCarSmartDuck = mode == AudioFocusMode.DUCK &&
            CarSessionManager.isPhoneCarFeatureSupported() &&
            carState.isCarModeActive &&
            carState.smartNavDuckingEnabled
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                // 永久失去焦点（如用户主动切到其他音乐/视频播放器）：同步暂停并复位增益
                pausedForTransientFocusLoss = false
                audioFocusDuckGain = 1.0f
                player?.pause()
                abandonUnifiedAudioFocusRequest()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                // 来电/微信语音/语音对话等排他性瞬时中断：同步暂停播放并记录待恢复标记，获焦后自动恢复
                val p = player
                if (p != null && (p.isPlaying || p.playWhenReady)) {
                    pausedForTransientFocusLoss = true
                    pausePlayerForTransientFocusLoss()
                }
                audioFocusDuckGain = 1.0f
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // 可闪避瞬时提示（导航播报/短通知）：车载智能闪避支持自定义比例与频段避让，独占模式对齐 20% 轻闪避
                audioFocusDuckGain = when {
                    useCarSmartDuck -> carState.navDuckingTargetGain.coerceIn(0.15f, 0.50f)
                    mode == AudioFocusMode.DUCK -> 0.30f
                    else -> 0.20f
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasActiveAudioFocus = true
                val shouldResume = pausedForTransientFocusLoss
                pausedForTransientFocusLoss = false
                if (shouldResume) {
                    audioFocusDuckGain = 1.0f
                    player?.let { p ->
                        if (!p.isPlaying && p.mediaItemCount > 0) {
                            runCatching { p.play() }
                        }
                    }
                } else if (useCarSmartDuck) {
                    // 车载智能防呼吸保持期（350ms Hold）：连续两段导航语音播报停顿间保持平滑压低，消除音量忽大忽小抽搐
                    val holdRunnable = Runnable {
                        duckReleaseHoldRunnable = null
                        if (currentAudioFocusMode == AudioFocusMode.DUCK) {
                            audioFocusDuckGain = 1.0f
                        }
                    }
                    duckReleaseHoldRunnable = holdRunnable
                    val h = mainHandler
                    if (h != null) {
                        h.postDelayed(holdRunnable, 350L)
                    } else {
                        audioFocusDuckGain = 1.0f
                    }
                } else {
                    audioFocusDuckGain = 1.0f
                }
            }
        }
    }

    data class ServiceSleepTimerState(
        val remainingSec: Long = 0L,
        val stopAfterCurrentSong: Boolean = false,
        val pendingStopAtTrackEnd: Boolean = false
    ) {
        val isInFinalFade: Boolean
            get() = remainingSec in 1L..5L
    }

    companion object {
        @Volatile
        var isAppPlaybackActive: Boolean = false

        private val _isAppPlaybackActiveFlow = kotlinx.coroutines.flow.MutableStateFlow(false)
        val isAppPlaybackActiveFlow: StateFlow<Boolean> = _isAppPlaybackActiveFlow

        internal fun updatePlaybackActiveSignal(active: Boolean) {
            isAppPlaybackActive = active
            if (_isAppPlaybackActiveFlow.value != active) {
                _isAppPlaybackActiveFlow.value = active
            }
        }

        val sleepTimerState: StateFlow<ServiceSleepTimerState>
            get() = ServiceSleepTimerController.sleepTimerState

        fun clearViewModelTrackEndStopAck() = ServiceSleepTimerController.clearViewModelTrackEndStopAck()

        fun consumeViewModelTrackEndStopAck(): Boolean = ServiceSleepTimerController.consumeViewModelTrackEndStopAck()

        private fun safeServiceElapsedRealtime(): Long = ServiceSleepTimerController.safeServiceElapsedRealtime()

        fun startServiceSleepTimer(minutes: Int, stopAfterCurrentSong: Boolean) =
            ServiceSleepTimerController.startServiceSleepTimer(minutes, stopAfterCurrentSong) { activeServiceInstance?.player }

        fun updateSleepStopAfterCurrentSongPref(stopAfter: Boolean) =
            ServiceSleepTimerController.updateSleepStopAfterCurrentSongPref(stopAfter) { activeServiceInstance?.player }

        fun clearPendingTrackEndStop() =
            ServiceSleepTimerController.clearPendingTrackEndStop { activeServiceInstance?.player }

        fun cancelServiceSleepTimer() =
            ServiceSleepTimerController.cancelServiceSleepTimer { activeServiceInstance?.player }

        fun consumePendingTrackEndStop(markViewModelAck: Boolean = false): Boolean =
            ServiceSleepTimerController.consumePendingTrackEndStop(markViewModelAck)

        const val ACTION_CUSTOM_TOGGLE_FAVORITE = "com.concept.music.action.TOGGLE_FAVORITE"
        const val ACTION_CUSTOM_DESKTOP_LYRIC_OR_UNLOCK = "com.concept.music.action.DESKTOP_LYRIC_OR_UNLOCK"
        const val ACTION_CUSTOM_TOGGLE_DESKTOP_LYRIC = "com.concept.music.action.TOGGLE_DESKTOP_LYRIC"
        const val ACTION_CUSTOM_TOGGLE_DESKTOP_LYRIC_LOCK = "com.concept.music.action.TOGGLE_DESKTOP_LYRIC_LOCK"
        const val ACTION_CAR_BOOT_AUTO_RESUME = "com.concept.music.action.CAR_BOOT_AUTO_RESUME"
        const val EXTRA_STARTED_AS_FGS = "com.concept.music.extra.STARTED_AS_FGS"
        const val MEDIA_NOTIFICATION_CHANNEL_ID = "breeze_media_playback_channel"
        const val MEDIA_NOTIFICATION_ID = 1001
        private const val FGS_BOOTSTRAP_IDLE_TIMEOUT_MS = 4_000L
        internal const val LEGACY_MEDIA_NOTIFICATION_ACCENT_COLOR: Int = 0xFF38BDF8.toInt()

        /**
         * Android 8~12 (API 26~32) 的 `MediaStyle` 默认自动开启 `colorized = true`，在 `color == 0` 时
         * 系统会对专辑封面做无滤波主色提取（容易把卡片整体染成刺眼/发灰浑浊色块）。
         * 显式关闭低版本自动着色并应用清爽品牌强调色，令通知栏与锁屏卡片自适应系统深浅色质感，接近现代 ColorOS 16 视觉体验。
         */
        internal fun shouldDisableLegacyMediaColorization(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
            sdkInt <= Build.VERSION_CODES.S_V2

        internal fun activePlayerOrNull(): Player? = activeServiceInstance?.player

        private val mediaNotificationChannelEnsured = java.util.concurrent.atomic.AtomicBoolean(false)

        private const val AUDIO_OFFLOAD_ENTER_DEBOUNCE_MS = 3_000L

        private val FFMPEG_EXCLUSIVE_LOSSLESS_MIMES = setOf(
            "audio/ape",
            "audio/x-ape",
            "audio/alac",
            "audio/x-alac",
            "audio/x-wavpack",
            "audio/tta",
            "audio/x-tta"
        )

        /**
         * P2-1 智能音频解码分流判定（兼顾旧机型零崩溃与新机型硬件省电解码 / Offload）：
         * - APE / ALAC / WavPack / TTA 始终优先走 FFmpeg 软解；
         * - FLAC：Android 8–12 (API <= 31) 全量优先 FFmpeg（彻底规避旧机型损坏的 `c2.android.flac.decoder`）；
         *   Android 12L–16 (API >= 32) 仅 24-bit/32-bit/Float 或 >48kHz Hi-Res FLAC 优先 FFmpeg，
         *   标准 16-bit <=48kHz FLAC 放行硬件 `MediaCodecAudioRenderer`（并保留 `EXTENSION_RENDERER_MODE_ON` 自动回退 FFmpeg）；
         * - MP3 / AAC / Opus / Vorbis / OGG 优先走硬件 `MediaCodecAudioRenderer`（支持熄屏 Audio Offload）。
         */
        @OptIn(UnstableApi::class)
        internal fun shouldPreferFfmpegForFormat(
            mimeType: String?,
            pcmEncoding: Int,
            sampleRate: Int,
            sdkInt: Int = Build.VERSION.SDK_INT
        ): Boolean {
            val mime = mimeType?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
            if (mime.isEmpty()) return false
            if (mime in FFMPEG_EXCLUSIVE_LOSSLESS_MIMES) return true
            if (mime == androidx.media3.common.MimeTypes.AUDIO_FLAC || mime == "audio/x-flac") {
                if (sdkInt <= Build.VERSION_CODES.S) return true
                val isHighBitDepth = pcmEncoding == C.ENCODING_PCM_24BIT ||
                    pcmEncoding == C.ENCODING_PCM_32BIT ||
                    pcmEncoding == C.ENCODING_PCM_FLOAT ||
                    pcmEncoding == C.ENCODING_PCM_24BIT_BIG_ENDIAN ||
                    pcmEncoding == C.ENCODING_PCM_32BIT_BIG_ENDIAN
                return isHighBitDepth || sampleRate > 48_000
            }
            return false
        }

        /**
         * P2-1 熄屏动态 Media3 Audio Offload 资格判定：
         * - 仅 Android 11+ (API 30+，具备成熟 gapless offload 支持) 且非车机独立包；
         * - 必须处于熄屏态、纯直通 DSP（无 EQ/响度均衡/声道偏移/座舱声学）、无律动遥测采样、
         *   1.0x 变速/变调、无焦点闪避、无跨曲淡入淡出与高潮速刷包络。
         */
        internal fun shouldEnableDynamicAudioOffload(
            sdkInt: Int = Build.VERSION.SDK_INT,
            isCarFlavor: Boolean = com.concept.music.BuildConfig.IS_CAR_FLAVOR,
            isPureBypass: Boolean,
            telemetrySamplingEnabled: Boolean,
            playbackSpeed: Float,
            playbackPitch: Float,
            focusDuckGain: Float,
            crossfadeSeconds: Int,
            climaxFadeActive: Boolean,
            isScreenInteractive: Boolean,
            usbExclusiveActive: Boolean = false
        ): Boolean {
            if (sdkInt < Build.VERSION_CODES.R) return false
            if (isCarFlavor) return false
            if (usbExclusiveActive) return false
            if (isScreenInteractive) return false
            if (!isPureBypass || telemetrySamplingEnabled) return false
            if (!playbackSpeed.isFinite() || !playbackPitch.isFinite()) return false
            if (kotlin.math.abs(playbackSpeed - 1.0f) >= 0.005f || kotlin.math.abs(playbackPitch - 1.0f) >= 0.005f) {
                return false
            }
            if (!focusDuckGain.isFinite() || focusDuckGain < 0.99f) return false
            if (crossfadeSeconds > 0 || climaxFadeActive) return false
            return true
        }

        fun updateAudioOffloadEnvelopeHints(crossfadeSeconds: Int, climaxModeEnabled: Boolean) {
            val svc = activeServiceInstance ?: return
            val clampedSec = crossfadeSeconds.coerceIn(
                CrossfadePolicy.MIN_CROSSFADE_SECONDS,
                CrossfadePolicy.MAX_CROSSFADE_SECONDS
            )
            svc.crossfadeSecondsSnapshot = clampedSec
            svc.climaxModeEnabledSnapshot = climaxModeEnabled
            AudioEffectManager.dualDeckCrossfadeActiveHint = clampedSec > 0 || svc.manualSkipCrossfadeSnapshot
            svc.runOnMainThread {
                val sleepStop = ServiceSleepTimerController.sleepTimerState.value.let {
                    it.pendingStopAtTrackEnd && it.remainingSec <= 0L
                }
                svc.player?.updateCrossfadeConfig(
                    crossfadeSeconds = clampedSec,
                    manualSkipCrossfadeEnabled = svc.manualSkipCrossfadeSnapshot,
                    climaxModeEnabled = climaxModeEnabled,
                    sleepPendingStopAtTrackEnd = sleepStop
                )
                svc.syncDynamicAudioOffloadInternal(allowDeferredExitOnScreenOn = false)
            }
        }

        /**
         * 同步真·交叉淡入淡出全部配置（自动跨曲 0–12s + 手动切歌短交叉独立开关）至后台服务双轨引擎。
         */
        fun updateCrossfadeSettings(
            crossfadeSeconds: Int,
            manualSkipCrossfadeEnabled: Boolean,
            climaxModeEnabled: Boolean? = null
        ) {
            val svc = activeServiceInstance ?: return
            val clampedSec = crossfadeSeconds.coerceIn(
                CrossfadePolicy.MIN_CROSSFADE_SECONDS,
                CrossfadePolicy.MAX_CROSSFADE_SECONDS
            )
            svc.crossfadeSecondsSnapshot = clampedSec
            svc.manualSkipCrossfadeSnapshot = manualSkipCrossfadeEnabled
            AudioEffectManager.dualDeckCrossfadeActiveHint = clampedSec > 0 || manualSkipCrossfadeEnabled
            if (climaxModeEnabled != null) {
                svc.climaxModeEnabledSnapshot = climaxModeEnabled
            }
            svc.runOnMainThread {
                val sleepStop = ServiceSleepTimerController.sleepTimerState.value.let {
                    it.pendingStopAtTrackEnd && it.remainingSec <= 0L
                }
                svc.player?.updateCrossfadeConfig(
                    crossfadeSeconds = clampedSec,
                    manualSkipCrossfadeEnabled = manualSkipCrossfadeEnabled,
                    climaxModeEnabled = svc.climaxModeEnabledSnapshot,
                    sleepPendingStopAtTrackEnd = sleepStop
                )
                svc.syncDynamicAudioOffloadInternal(allowDeferredExitOnScreenOn = false)
            }
        }

        internal fun syncSleepStopAtTrackEndHint() {
            val svc = activeServiceInstance ?: return
            val sleepStop = ServiceSleepTimerController.sleepTimerState.value.let {
                it.pendingStopAtTrackEnd && it.remainingSec <= 0L
            }
            svc.runOnMainThread {
                svc.player?.updateCrossfadeConfig(
                    crossfadeSeconds = svc.crossfadeSecondsSnapshot,
                    manualSkipCrossfadeEnabled = svc.manualSkipCrossfadeSnapshot,
                    climaxModeEnabled = svc.climaxModeEnabledSnapshot,
                    sleepPendingStopAtTrackEnd = sleepStop
                )
            }
        }

        /**
         * 应用收到 onTrimMemory / onLowMemory 时释放空闲副 Deck，将双轨额外内存占用即时归零。
         */
        fun onAppTrimMemory(releaseSecondaryIfIdle: Boolean = true) {
            val svc = activeServiceInstance ?: return
            svc.runOnMainThread {
                svc.player?.onTrimMemory(releaseSecondaryIfIdle = releaseSecondaryIfIdle)
            }
        }

        /**
         * 纯函数计算当前播放态最优 ExoPlayer WakeMode：
         * - 守护权限关闭且非车机包：`C.WAKE_MODE_NONE`；
         * - 本地音频 / SimpleCache 已完整落盘 / 非加载态且已缓冲至曲末 1 秒内 /
         *   非加载态且内存余量充足（>= 15s 缓冲平台期，待 `onIsLoadingChanged(true)` 时再即时回升）：
         *   `C.WAKE_MODE_LOCAL`（仅保留 CPU 唤醒锁，释放 `WifiLock` 放行 Wi-Fi DTIM 深度休眠）；
         * - 其余在线流式缓冲或低余量阶段：`C.WAKE_MODE_NETWORK`。
         */
        internal fun resolveOptimalWakeMode(
            guardianEnabled: Boolean,
            isLocalUri: Boolean,
            isFullyCached: Boolean,
            isLoading: Boolean,
            bufferedPositionMs: Long,
            durationMs: Long,
            currentPositionMs: Long = 0L
        ): Int {
            if (!guardianEnabled) return C.WAKE_MODE_NONE
            val fullyBufferedInRam = !isLoading && durationMs > 0L && bufferedPositionMs >= (durationMs - 1_000L)
            val bufferedAheadIdle = !isLoading &&
                bufferedPositionMs > 0L &&
                currentPositionMs >= 0L &&
                (bufferedPositionMs - currentPositionMs) >= 15_000L
            return if (isLocalUri || isFullyCached || fullyBufferedInRam || bufferedAheadIdle) {
                C.WAKE_MODE_LOCAL
            } else {
                C.WAKE_MODE_NETWORK
            }
        }

        /**
         * 应用内切换语言后立即同步更新媒体通知渠道名称与通知栏自定义按钮标签（零重启，车机包无操作）。
         */
        fun refreshNotificationLanguage() {
            if (com.concept.music.BuildConfig.IS_CAR_FLAVOR) return
            val svc = activeServiceInstance ?: return
            val applyAction = {
                svc.ensureMediaNotificationChannel(forceUpdate = true)
                svc.refreshMediaSessionCustomLayoutInternal()
            }
            val mainLooper = Looper.getMainLooper()
            if (mainLooper == null || Looper.myLooper() == mainLooper) {
                runCatching { applyAction() }
            } else {
                mainHandler?.post { runCatching { applyAction() } }
            }
        }

        /**
         * 动态同步「息屏唤醒锁与 VIP 自动守护」开关至正在运行的 ExoPlayer WakeMode。
         */
        fun updateBackgroundGuardianWakeMode(enabled: Boolean) {
            val svc = activeServiceInstance ?: return
            val effectiveEnabled = com.concept.music.BuildConfig.IS_CAR_FLAVOR || enabled
            runCatching {
                val applyAction = {
                    svc.backgroundGuardianEnabledSnapshot = effectiveEnabled
                    svc.syncDynamicWakeMode()
                }
                val mainLooper = Looper.getMainLooper()
                if (mainLooper == null || Looper.myLooper() == mainLooper) {
                    applyAction()
                } else {
                    mainHandler?.post { runCatching { applyAction() } }
                }
            }
        }

        /**
         * Media3 1.4+ / AndroidX MediaConstants 兼容语义图标与槽位预留键：
         * - `media3-session:1.3.1` `PlayerWrapper.createPlaybackStateCompat()` 仅透传 `SessionCommand.customExtras`
         *   到平台 `PlaybackState.CustomAction.mExtras`（忽略 `CommandButton.extras`），故必须写入 `customExtras`。
         * - 数值与 `androidx.media3.session.CommandButton.ICON_HEART_UNFILLED (0xe87d)` /
         *   `ICON_HEART_FILLED (0xfe87d)` 严格一致。
         */
        internal const val EXTRAS_KEY_COMMAND_BUTTON_ICON_COMPAT =
            "androidx.media3.session.EXTRAS_KEY_COMMAND_BUTTON_ICON_COMPAT"
        internal const val MEDIA3_ICON_HEART_UNFILLED = 59517 // 0xe87d
        internal const val MEDIA3_ICON_HEART_FILLED = 1042557 // 0xfe87d
        internal const val SESSION_EXTRAS_KEY_SLOT_RESERVATION_SKIP_TO_PREV =
            "android.media.playback.ALWAYS_RESERVE_SPACE_FOR.ACTION_SKIP_TO_PREVIOUS"
        internal const val SESSION_EXTRAS_KEY_SLOT_RESERVATION_SKIP_TO_NEXT =
            "android.media.playback.ALWAYS_RESERVE_SPACE_FOR.ACTION_SKIP_TO_NEXT"

        internal fun buildFavoriteCommandExtras(isFavorite: Boolean): Bundle = Bundle().apply {
            putInt(
                EXTRAS_KEY_COMMAND_BUTTON_ICON_COMPAT,
                if (isFavorite) MEDIA3_ICON_HEART_FILLED else MEDIA3_ICON_HEART_UNFILLED
            )
        }

        internal fun buildFavoriteSessionCommand(isFavorite: Boolean): SessionCommand =
            SessionCommand(ACTION_CUSTOM_TOGGLE_FAVORITE, buildFavoriteCommandExtras(isFavorite))

        internal fun buildDefaultSessionExtras(): Bundle = Bundle().apply {
            putBoolean(SESSION_EXTRAS_KEY_SLOT_RESERVATION_SKIP_TO_PREV, true)
            putBoolean(SESSION_EXTRAS_KEY_SLOT_RESERVATION_SKIP_TO_NEXT, true)
        }

        internal fun syncLegacySessionExtrasAndRatingType(session: MediaSession, extras: Bundle) {
            runCatching {
                val getCompat = MediaSession::class.java.getDeclaredMethod("getSessionCompat")
                getCompat.isAccessible = true
                val compat = getCompat.invoke(session) ?: return@runCatching
                compat.javaClass.getMethod("setExtras", Bundle::class.java).invoke(compat, Bundle(extras))
                compat.javaClass.getMethod("setRatingType", Int::class.javaPrimitiveType)
                    .invoke(compat, android.media.Rating.RATING_HEART)
            }
        }

        val SESSION_COMMAND_TOGGLE_FAVORITE: SessionCommand
            get() = buildFavoriteSessionCommand(false)
        val SESSION_COMMAND_DESKTOP_LYRIC_OR_UNLOCK: SessionCommand
            get() = SessionCommand(ACTION_CUSTOM_DESKTOP_LYRIC_OR_UNLOCK, Bundle())
        val SESSION_COMMAND_TOGGLE_DESKTOP_LYRIC: SessionCommand
            get() = SessionCommand(ACTION_CUSTOM_TOGGLE_DESKTOP_LYRIC, Bundle())
        val SESSION_COMMAND_TOGGLE_DESKTOP_LYRIC_LOCK: SessionCommand
            get() = SessionCommand(ACTION_CUSTOM_TOGGLE_DESKTOP_LYRIC_LOCK, Bundle())

        /**
         * 构建统一适配全版本 Android (8~16) 媒体通知栏、锁屏卡片、控制中心媒体面板及各厂商“灵动岛”
         * （OPPO ColorOS 流体云、小米 HyperOS 超级岛、vivo OriginOS 原子岛、荣耀 MagicOS 灵动胶囊、三星 OneUI Now Bar 等）的自定义控制按钮布局：
         * - 左下角（Slot 0）：收藏红心按钮（实时同步已收藏/未收藏图标状态，并注入 Media3 兼容心形语义图标 extras）；
         * - 右下角（Slot 1）：桌面歌词与解锁合并按钮——未锁定态始终显示桌面歌词开关图标（开启/关闭），
         *   仅在桌面歌词已开启且处于锁定时切换为解锁按钮，杜绝未锁定却提前露出解锁图标的不合理交互；
         * - 车机独立包（IS_CAR_FLAVOR）已剥离跨应用悬浮窗桌面歌词，保持车机媒体通知纯净（收藏由标准 HeartRating 承载）。
         */
        fun buildNotificationCustomLayout(
            isFavorite: Boolean = PlaybackCoordinator.currentSongFavoriteSnapshot,
            lyricEnabled: Boolean = SystemLyricBridge.state.value.floatingCapsuleEnabled,
            lyricLocked: Boolean = SystemLyricBridge.state.value.floatingCapsuleLocked
        ): List<CommandButton> {
            if (com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                return emptyList()
            }
            if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.NOTIFICATION_MEDIA)) {
                return emptyList()
            }
            val favoriteExtras = buildFavoriteCommandExtras(isFavorite)
            val favoriteBtn = CommandButton.Builder()
                .setDisplayName(
                    if (isFavorite) {
                        com.concept.music.util.AppLanguageManager.text("取消收藏", "Unfavorite")
                    } else {
                        com.concept.music.util.AppLanguageManager.text("收藏歌曲", "Favorite")
                    }
                )
                .setSessionCommand(SessionCommand(ACTION_CUSTOM_TOGGLE_FAVORITE, favoriteExtras))
                .setExtras(Bundle(favoriteExtras))
                .setIconResId(if (isFavorite) R.drawable.ic_notif_favorite_on else R.drawable.ic_notif_favorite_off)
                .setEnabled(true)
                .build()

            val showUnlock = lyricEnabled && lyricLocked
            val lyricOrUnlockBtn = CommandButton.Builder()
                .setDisplayName(
                    when {
                        showUnlock -> com.concept.music.util.AppLanguageManager.text("解锁桌面歌词", "Unlock Lyrics")
                        lyricEnabled -> com.concept.music.util.AppLanguageManager.text("关闭桌面歌词", "Hide Lyrics")
                        else -> com.concept.music.util.AppLanguageManager.text("开启桌面歌词", "Lyrics")
                    }
                )
                .setSessionCommand(SESSION_COMMAND_DESKTOP_LYRIC_OR_UNLOCK)
                .setIconResId(
                    when {
                        showUnlock -> R.drawable.ic_notif_lyric_locked
                        lyricEnabled -> R.drawable.ic_notif_lyric_on
                        else -> R.drawable.ic_notif_lyric_off
                    }
                )
                .setEnabled(true)
                .build()

            return listOf(favoriteBtn, lyricOrUnlockBtn)
        }

        /**
         * 为 Android 8~12 低版本及沿用传统 Notification.Action 的 ROM 通知栏/锁屏卡片重排五键顺序：
         * 将 Media3 默认生成的 `[上一曲, 播放/暂停, 下一曲, 收藏, 桌面歌词/解锁]` 重排为与 Android 13+ / 控制中心完全一致的
         * 对称五键布局 `[收藏, 上一曲, 播放/暂停, 下一曲, 桌面歌词/解锁]`，同时保留中间三键的 Compact View 折叠索引不变。
         */
        internal fun reorderLegacyNotificationMediaButtons(
            defaultButtons: List<CommandButton>,
            customLayout: List<CommandButton>
        ): com.google.common.collect.ImmutableList<CommandButton> {
            if (customLayout.isEmpty()) {
                return com.google.common.collect.ImmutableList.copyOf(defaultButtons)
            }
            val transportButtons = defaultButtons.filter { it.sessionCommand == null }
            val resolvedCustom = defaultButtons.filter { it.sessionCommand != null }
                .ifEmpty { customLayout.filter { it.isEnabled } }
            if (transportButtons.isEmpty() || resolvedCustom.isEmpty()) {
                return com.google.common.collect.ImmutableList.copyOf(defaultButtons)
            }
            val builder = com.google.common.collect.ImmutableList.builder<CommandButton>()
            builder.add(resolvedCustom.first())
            builder.addAll(transportButtons)
            if (resolvedCustom.size > 1) {
                for (i in 1 until resolvedCustom.size) {
                    builder.add(resolvedCustom[i])
                }
            }
            return builder.build()
        }

        fun notifyFavoriteMetadataUpdated() {
            val svc = activeServiceInstance ?: return
            runCatching {
                val mainLooper = Looper.getMainLooper()
                if (mainLooper == null || Looper.myLooper() == mainLooper) {
                    svc.carForwardingPlayer?.pushFavoriteMetadataUpdate()
                } else {
                    mainHandler?.post {
                        svc.carForwardingPlayer?.pushFavoriteMetadataUpdate()
                    }
                }
            }
        }

        fun refreshMediaNotificationCustomLayout() {
            val svc = activeServiceInstance ?: return
            runCatching {
                val mainLooper = Looper.getMainLooper()
                if (mainLooper == null || Looper.myLooper() == mainLooper) {
                    svc.refreshMediaSessionCustomLayoutInternal()
                } else {
                    mainHandler?.post {
                        svc.refreshMediaSessionCustomLayoutInternal()
                    }
                }
            }
        }

        private val mainHandler: Handler? by lazy {
            runCatching {
                val looper = Looper.getMainLooper()
                if (looper != null) Handler(looper) else null
            }.getOrNull()
        }
        private var pendingHeadsetRunnable: Runnable? = null

        @Volatile
        private var activeServiceInstance: PlaybackService? = null

        @Volatile
        private var fallbackAppContext: Context? = null

        @Volatile
        var currentAudioFocusMode: AudioFocusMode = AudioFocusMode.EXCLUSIVE
            private set

        @Volatile
        var audioFocusDuckGain: Float = 1.0f
            internal set

        @Volatile
        var autoPlayOnHeadsetConnectEnabled: Boolean = false

        @Volatile
        var autoPlayOnWiredConnectEnabled: Boolean = true

        @Volatile
        var autoPlayOnBluetoothConnectEnabled: Boolean = true

        @Volatile
        var isBluetoothAudioOutputConnected: Boolean = false
            internal set

        @Volatile
        var onBluetoothConnectionChanged: ((Boolean) -> Unit)? = null

        @Volatile
        var onSkipToPreviousIntercepted: (() -> Boolean)? = null
            set(value) {
                field = value
                PlaybackCoordinator.onSkipToPreviousDelegate = value
            }

        @Volatile
        var onSkipToNextIntercepted: (() -> Boolean)? = null
            set(value) {
                field = value
                PlaybackCoordinator.onSkipToNextDelegate = value
            }

        internal val headsetButtonController = HeadsetMediaButtonController(
            scheduleDelayed = { delayMs, action ->
                val handler = mainHandler
                if (handler != null) {
                    pendingHeadsetRunnable?.let { handler.removeCallbacks(it) }
                    val r = Runnable { action() }
                    pendingHeadsetRunnable = r
                    handler.postDelayed(r, delayMs)
                } else {
                    action()
                }
            },
            cancelScheduled = {
                val handler = mainHandler
                pendingHeadsetRunnable?.let { r -> handler?.removeCallbacks(r) }
                pendingHeadsetRunnable = null
            },
            onTogglePlay = {
                val ctx = activeServiceInstance?.applicationContext ?: fallbackAppContext
                if (ctx != null) {
                    PlaybackCoordinator.handleTogglePlay(ctx, activeServiceInstance?.player)
                } else {
                    PlaybackCoordinator.onTogglePlayDelegate?.invoke()
                }
            },
            onSkipToNext = {
                val ctx = activeServiceInstance?.applicationContext ?: fallbackAppContext
                if (ctx != null) {
                    PlaybackCoordinator.handleSkipToNext(ctx, activeServiceInstance?.player)
                } else {
                    PlaybackCoordinator.onSkipToNextDelegate?.invoke()
                }
            },
            onSkipToPrevious = {
                val ctx = activeServiceInstance?.applicationContext ?: fallbackAppContext
                if (ctx != null) {
                    PlaybackCoordinator.handleSkipToPrevious(ctx, activeServiceInstance?.player)
                } else {
                    PlaybackCoordinator.onSkipToPreviousDelegate?.invoke()
                }
            },
            onExplicitPlay = {
                val ctx = activeServiceInstance?.applicationContext ?: fallbackAppContext
                if (ctx != null) {
                    PlaybackCoordinator.handleExplicitPlay(ctx, activeServiceInstance?.player)
                } else {
                    PlaybackCoordinator.onResumePlayDelegate?.invoke()
                }
            },
            onExplicitPause = {
                val ctx = activeServiceInstance?.applicationContext ?: fallbackAppContext
                if (ctx != null) {
                    PlaybackCoordinator.handleExplicitPause(ctx, activeServiceInstance?.player)
                } else {
                    activeServiceInstance?.player?.pause()
                }
            }
        )

        internal fun isWiredHeadsetDeviceType(type: Int): Boolean = when (type) {
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY -> true
            else -> false
        }

        internal fun isBluetoothAudioDeviceType(type: Int): Boolean = when (type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLE_BROADCAST -> true
            else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && type == AudioDeviceInfo.TYPE_HEARING_AID
        }

        internal fun resolveActiveBluetoothAudioOutput(am: AudioManager, fallbackConnected: Boolean): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val routed = runCatching {
                    val attrs = android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                    am.getAudioDevicesForAttributes(attrs)
                }.getOrNull()
                if (!routed.isNullOrEmpty()) {
                    return routed.any { isBluetoothAudioDeviceType(it.type) }
                }
            }
            return fallbackConnected
        }

        /**
         * 实时刷新并回补蓝牙音频输出路由连接状态（解决冷启动 ViewModel 先于/晚于 Service 初始化、
         * 或系统媒体输出切换器在不中断蓝牙连接的情况下切回扬声器导致的状态滞后）。
         */
        fun refreshBluetoothConnectionSnapshot(context: Context): Boolean {
            val am = runCatching {
                context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            }.getOrNull() ?: return isBluetoothAudioOutputConnected
            val connectedByEnumeration = runCatching {
                am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .any { it.isSink && isBluetoothAudioDeviceType(it.type) }
            }.getOrDefault(isBluetoothAudioOutputConnected)
            val activeBt = resolveActiveBluetoothAudioOutput(am, connectedByEnumeration)
            if (isBluetoothAudioOutputConnected != activeBt) {
                isBluetoothAudioOutputConnected = activeBt
                onBluetoothConnectionChanged?.invoke(activeBt)
                SystemLyricBridge.refreshBackgroundEffectiveOffset(context.applicationContext)
            }
            return activeBt
        }

        internal fun isCarBusAudioDeviceType(type: Int): Boolean {
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && type == AudioDeviceInfo.TYPE_BUS
        }

        /**
         * 校验是否应激活车载蓝牙 AVRCP 呼吸歌词推送：
         * - 独立车机变体：仅在 `STANDALONE_CAR_UNIT` 且用户显式开启车机歌词时生效；
         * - 手机变体：严格限定 `CONFIRMED_BLUETOOTH` 且当前媒体输出确实路由在车载蓝牙/车机总线上
         *   （彻底排除 `PROJECTION_HOST` 车联投屏和 `MANUAL_PREVIEW` 手动预览误推 AVRCP 歌词）；
         * - 平板变体：永不激活车载 AVRCP 歌词。
         */
        internal fun shouldEnableCarAvrcpLyric(
            isStandaloneCarFlavor: Boolean,
            isPhoneCarFeatureSupported: Boolean,
            carState: CarInterconnectState,
            hasNotificationMediaPermission: Boolean,
            isRoutedToCarBluetooth: Boolean
        ): Boolean {
            if (!hasNotificationMediaPermission) return false
            if (!carState.isCarModeActive || !carState.carBluetoothLyricEnabled) return false
            if (isStandaloneCarFlavor) {
                return carState.activeConnectionSource == CarConnectionSource.STANDALONE_CAR_UNIT
            }
            if (!isPhoneCarFeatureSupported) return false
            return carState.activeConnectionSource == CarConnectionSource.CONFIRMED_BLUETOOTH &&
                isRoutedToCarBluetooth
        }

        /**
         * 计算当前实时歌词元数据输出模式（免开关、与媒体通知权限直接绑定）：
         * - 开启媒体通知权限且命中真实车载蓝牙路由 -> `CAR_BLUETOOTH_AVRCP`；
         * - 开启媒体通知权限、非独立车机变体且非车联投屏宿主 -> 默认启用 `NOTIFICATION_CARD` 锁屏/通知卡片实时歌词；
         * - 其他情况 -> `NONE`（原样透传曲目元数据）。
         */
        internal fun resolveLiveLyricMetadataMode(
            isStandaloneCarFlavor: Boolean,
            isPhoneCarFeatureSupported: Boolean,
            carState: CarInterconnectState,
            hasNotificationMediaPermission: Boolean,
            isRoutedToCarBluetooth: Boolean
        ): LiveLyricMetadataMode {
            if (!hasNotificationMediaPermission) return LiveLyricMetadataMode.NONE
            if (shouldEnableCarAvrcpLyric(
                    isStandaloneCarFlavor = isStandaloneCarFlavor,
                    isPhoneCarFeatureSupported = isPhoneCarFeatureSupported,
                    carState = carState,
                    hasNotificationMediaPermission = hasNotificationMediaPermission,
                    isRoutedToCarBluetooth = isRoutedToCarBluetooth
                )
            ) {
                return LiveLyricMetadataMode.CAR_BLUETOOTH_AVRCP
            }
            if (isStandaloneCarFlavor) return LiveLyricMetadataMode.NONE
            if (isPhoneCarFeatureSupported &&
                carState.isCarModeActive &&
                carState.activeConnectionSource == CarConnectionSource.PROJECTION_HOST
            ) {
                return LiveLyricMetadataMode.NONE
            }
            return LiveLyricMetadataMode.NOTIFICATION_CARD
        }

        /**
         * 实时歌词低功耗调度器运行判定：
         * - `CAR_BLUETOOTH_AVRCP`：熄屏仍继续推送（行车时手机息屏但车机中控/仪表盘亮屏）；
         * - `NOTIFICATION_CARD`：仅亮屏运行，黑屏（SCREEN_OFF）立即暂停零唤醒省电，亮屏瞬间补推。
         */
        internal fun shouldRunLiveLyricTicker(
            isPlaying: Boolean,
            mode: LiveLyricMetadataMode,
            isScreenInteractive: Boolean
        ): Boolean {
            if (!isPlaying) return false
            return when (mode) {
                LiveLyricMetadataMode.NONE -> false
                LiveLyricMetadataMode.CAR_BLUETOOTH_AVRCP -> true
                LiveLyricMetadataMode.NOTIFICATION_CARD -> isScreenInteractive
            }
        }

        /**
         * 根据当前实际媒体路由设备信息校验是否真的输出到车载蓝牙（非扬声器、非有线耳机、非同连的非车机耳机/音箱/手表）
         */
        internal fun isRoutedDeviceMatchingActiveCar(
            routedDeviceType: Int,
            routedProductName: String,
            routedAddress: String,
            carState: CarInterconnectState
        ): Boolean {
            if (carState.activeConnectionSource != CarConnectionSource.CONFIRMED_BLUETOOTH) return false
            if (isCarBusAudioDeviceType(routedDeviceType)) return true
            if (!isBluetoothAudioDeviceType(routedDeviceType)) return false

            val cleanAddr = routedAddress.trim()
            val cleanName = routedProductName.trim()
            val matchedSink = carState.currentBluetoothSinks.firstOrNull { sink ->
                (cleanAddr.isNotBlank() && sink.macAddress.isNotBlank() &&
                    sink.macAddress.equals(cleanAddr, ignoreCase = true)) ||
                    (cleanName.isNotBlank() && sink.displayName.equals(cleanName, ignoreCase = true))
            }
            if (matchedSink != null) {
                return CarSessionManager.isSinkEffectiveCar(matchedSink, carState.knownDevices)
            }
            // 若系统隐藏了路由设备名/地址（未授附近蓝牙权限场景），只要当前已确认活跃车载蓝牙且路由确为蓝牙音频即放行
            return carState.currentBluetoothSinks.any { sink ->
                CarSessionManager.isSinkEffectiveCar(sink, carState.knownDevices)
            }
        }

        fun updateHandleAudioBecomingNoisy(enabled: Boolean) {
            val effectiveEnabled = enabled && AppPermissionManager.isPermissionEnabled(AppPermissionType.AUDIO_HARDWARE)
            val svc = activeServiceInstance ?: return
            runCatching {
                val mainLooper = Looper.getMainLooper()
                if (mainLooper == null || Looper.myLooper() == mainLooper) {
                    svc.player?.setHandleAudioBecomingNoisy(effectiveEnabled)
                } else {
                    mainHandler?.post {
                        svc.player?.setHandleAudioBecomingNoisy(effectiveEnabled)
                    }
                }
            }
        }

        /**
         * 更新三档音频焦点与混音闪避模式
         */
        fun updateAudioFocusMode(mode: AudioFocusMode) {
            currentAudioFocusMode = mode
            if (mode != AudioFocusMode.DUCK) {
                audioFocusDuckGain = 1.0f
            }
            val svc = activeServiceInstance ?: return
            runCatching {
                val mainLooper = Looper.getMainLooper()
                val applyBlock = {
                    svc.applyAudioFocusModeInternal(mode)
                }
                if (mainLooper == null || Looper.myLooper() == mainLooper) {
                    applyBlock()
                } else {
                    mainHandler?.post(applyBlock)
                }
            }
        }

        /**
         * 设置是否启用有线耳机线控多击切歌（双击暂停键下一首 / 三击暂停键上一首）
         */
        fun updateWiredHeadsetControlEnabled(enabled: Boolean) {
            headsetButtonController.multiClickSkipEnabled = enabled
        }

        /**
         * 设置是否交换有线耳机双击与三击的切歌方向
         */
        fun updateSwapHeadsetDoubleTripleClick(swapped: Boolean) {
            headsetButtonController.swapDoubleTripleClick = swapped
        }

        /**
         * 设置有线耳机多击判定灵敏度
         */
        fun updateHeadsetClickSensitivity(sensitivity: HeadsetClickSensitivity) {
            headsetButtonController.multiClickTimeoutMs = sensitivity.timeoutMs
        }

        /**
         * 车载模式方向盘媒体键零延迟响应开关：
         * 开启后跳过有线耳机单键 350ms 双击等待窗口，实现方向盘播放/暂停与上下曲物理按键 0ms 即按即响。
         */
        fun updateSteeringWheelZeroLatency(enabled: Boolean) {
            headsetButtonController.bypassMultiClickDelay = enabled
        }

        /**
         * 通知后台服务歌词数据、偏移量或车载模式已更新，立即刷新蓝牙 AVRCP 呼吸歌词调度器
         */
        fun notifyCarAvrcpLyricDataUpdated() {
            val svc = activeServiceInstance ?: return
            runCatching {
                val mainLooper = Looper.getMainLooper()
                if (mainLooper == null || Looper.myLooper() == mainLooper) {
                    svc.refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = true)
                } else {
                    mainHandler?.post {
                        svc.refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = true)
                    }
                }
            }
        }

        /**
         * 通知后台服务：锁屏/流体云实时歌词、魅族 Flyme 状态栏歌词或 SuperLyric 开关状态已变更，立即同步推送/清理。
         */
        fun notifyLiveLyricSettingChanged() {
            notifyCarAvrcpLyricDataUpdated()
        }

        fun refreshWidgetLyricTickerIfActive() {
            val svc = activeServiceInstance ?: return
            runCatching {
                val mainLooper = Looper.getMainLooper()
                if (mainLooper == null || Looper.myLooper() == mainLooper) {
                    svc.refreshWidgetLyricTicker()
                } else {
                    mainHandler?.post { svc.refreshWidgetLyricTicker() }
                }
            }
        }

        fun refreshDesktopLyricTickerIfActive() {
            val svc = activeServiceInstance ?: return
            runCatching {
                val mainLooper = Looper.getMainLooper()
                if (mainLooper == null || Looper.myLooper() == mainLooper) {
                    svc.startBackgroundDesktopLyricProgressTicker()
                } else {
                    mainHandler?.post { svc.startBackgroundDesktopLyricProgressTicker() }
                }
            }
        }

        fun updateHeadsetAutoPlayConfig(
            enabled: Boolean,
            wiredEnabled: Boolean = autoPlayOnWiredConnectEnabled,
            bluetoothEnabled: Boolean = autoPlayOnBluetoothConnectEnabled
        ) {
            autoPlayOnHeadsetConnectEnabled = enabled
            autoPlayOnWiredConnectEnabled = wiredEnabled
            autoPlayOnBluetoothConnectEnabled = bluetoothEnabled
        }

        fun handleHeadsetKeyEvent(context: Context?, event: KeyEvent?): Boolean {
            if (event == null) return false
            if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.AUDIO_HARDWARE)) return false
            if (context != null) {
                fallbackAppContext = context.applicationContext ?: context
            }
            return headsetButtonController.handleKeyEvent(
                keyCode = event.keyCode,
                action = event.action,
                repeatCount = event.repeatCount,
                downTimeMs = event.downTime
            )
        }

        internal fun extractMediaKeyEvent(intent: Intent?): KeyEvent? {
            if (intent == null) return null
            return runCatching {
                if (intent.action != Intent.ACTION_MEDIA_BUTTON) return@runCatching null
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                }
            }.getOrNull()
        }

        internal fun toggleActivePlayerPlayPause(): Boolean {
            val svc = activeServiceInstance ?: return false
            return PlaybackCoordinator.handleTogglePlay(svc.applicationContext, svc.player)
        }
    }

    @Volatile
    private var backgroundGuardianEnabledSnapshot: Boolean = false
    private var lastAppliedWakeMode: Int = C.WAKE_MODE_NONE

    @Volatile
    private var crossfadeSecondsSnapshot: Int = CrossfadePolicy.DEFAULT_CROSSFADE_SECONDS

    @Volatile
    private var manualSkipCrossfadeSnapshot: Boolean = false

    @Volatile
    private var climaxModeEnabledSnapshot: Boolean = false

    private var lastAppliedAudioOffloadEnabled: Boolean = false
    private var offloadEnterDebounceRunnable: Runnable? = null

    private fun postSyncDynamicAudioOffload(allowDeferredExitOnScreenOn: Boolean = false) {
        val mainLooper = Looper.getMainLooper()
        if (mainLooper == null || Looper.myLooper() == mainLooper) {
            syncDynamicAudioOffloadInternal(allowDeferredExitOnScreenOn = allowDeferredExitOnScreenOn)
        } else {
            mainHandler?.post {
                syncDynamicAudioOffloadInternal(allowDeferredExitOnScreenOn = allowDeferredExitOnScreenOn)
            }
        }
    }

    private fun applyAudioOffloadModeToPlayer(dualPlayer: DualDeckCrossfadePlayer, enable: Boolean) {
        if (lastAppliedAudioOffloadEnabled == enable) return
        lastAppliedAudioOffloadEnabled = enable
        runCatching {
            val offloadPrefs = if (enable) {
                androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.Builder()
                    .setAudioOffloadMode(androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED)
                    .setIsGaplessSupportRequired(true)
                    .setIsSpeedChangeSupportRequired(false)
                    .build()
            } else {
                androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.Builder()
                    .setAudioOffloadMode(androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED)
                    .build()
            }
            dualPlayer.applyAudioOffloadPreferences(offloadPrefs)
        }
    }

    private fun syncDynamicAudioOffloadInternal(allowDeferredExitOnScreenOn: Boolean = false) {
        val exo = player ?: return
        val isPureBypass = AudioEffectManager.isPureBypassState()
        val telemetryActive = AudioRhythmTelemetry.telemetrySamplingEnabled
        val params = exo.playbackParameters
        val duckGain = audioFocusDuckGain
        val crossfadeSec = if (exo.isActiveCrossfading()) maxOf(crossfadeSecondsSnapshot, 1) else crossfadeSecondsSnapshot
        val climaxActive = climaxModeEnabledSnapshot
        val usbExclusiveActive = UsbExclusiveAudioManager.state.value.isExclusiveActive
        val wantOffload = shouldEnableDynamicAudioOffload(
            isPureBypass = isPureBypass,
            telemetrySamplingEnabled = telemetryActive,
            playbackSpeed = params.speed,
            playbackPitch = params.pitch,
            focusDuckGain = duckGain,
            crossfadeSeconds = crossfadeSec,
            climaxFadeActive = climaxActive,
            isScreenInteractive = isScreenInteractive,
            usbExclusiveActive = usbExclusiveActive
        )
        if (!wantOffload) {
            offloadEnterDebounceRunnable?.let { mainHandler?.removeCallbacks(it) }
            offloadEnterDebounceRunnable = null
            if (lastAppliedAudioOffloadEnabled) {
                val hardMustExit = !isPureBypass ||
                    AudioRhythmTelemetry.requiresImmediateOffloadExit ||
                    usbExclusiveActive ||
                    kotlin.math.abs(params.speed - 1.0f) >= 0.005f ||
                    kotlin.math.abs(params.pitch - 1.0f) >= 0.005f ||
                    duckGain < 0.99f ||
                    crossfadeSec > 0 ||
                    climaxActive ||
                    !exo.isPlaying
                // 仅点亮锁屏查看时间且仍为纯直通/非紧急遥测时，延后至下次切歌或暂停再退出 Offload，消除亮屏瞬间音频微顿
                if (hardMustExit || !allowDeferredExitOnScreenOn) {
                    applyAudioOffloadModeToPlayer(exo, enable = false)
                }
            }
            return
        }
        if (lastAppliedAudioOffloadEnabled) return
        if (!exo.isPlaying) {
            offloadEnterDebounceRunnable?.let { mainHandler?.removeCallbacks(it) }
            offloadEnterDebounceRunnable = null
            applyAudioOffloadModeToPlayer(exo, enable = true)
            return
        }
        // 熄屏后延迟 3 秒再下沉硬件 Offload，避免短按熄屏又立刻亮屏引发频繁音轨重选
        if (offloadEnterDebounceRunnable == null) {
            val task = Runnable {
                offloadEnterDebounceRunnable = null
                val curPlayer = player ?: return@Runnable
                val stillWant = shouldEnableDynamicAudioOffload(
                    isPureBypass = AudioEffectManager.isPureBypassState(),
                    telemetrySamplingEnabled = AudioRhythmTelemetry.telemetrySamplingEnabled,
                    playbackSpeed = curPlayer.playbackParameters.speed,
                    playbackPitch = curPlayer.playbackParameters.pitch,
                    focusDuckGain = audioFocusDuckGain,
                    crossfadeSeconds = if (curPlayer.isActiveCrossfading()) maxOf(crossfadeSecondsSnapshot, 1) else crossfadeSecondsSnapshot,
                    climaxFadeActive = climaxModeEnabledSnapshot,
                    isScreenInteractive = isScreenInteractive,
                    usbExclusiveActive = UsbExclusiveAudioManager.state.value.isExclusiveActive
                )
                if (stillWant) {
                    applyAudioOffloadModeToPlayer(curPlayer, enable = true)
                }
            }
            offloadEnterDebounceRunnable = task
            mainHandler?.postDelayed(task, AUDIO_OFFLOAD_ENTER_DEBOUNCE_MS)
        }
    }

    private fun syncDynamicWakeMode() {
        val p = player ?: return
        val item = p.currentMediaItem
        val uri = item?.localConfiguration?.uri
        val scheme = uri?.scheme?.lowercase(java.util.Locale.ROOT).orEmpty()
        val isLocalUri = scheme == "file" || scheme == "content" || scheme == "android.resource"
        val cacheKey = item?.localConfiguration?.customCacheKey.orEmpty()
        val isFullyCached = !isLocalUri && cacheKey.isNotBlank() && AudioCacheManager.isFullyCachedFast(cacheKey)
        val dur = p.duration.takeIf { it > 0L } ?: 0L
        val targetMode = resolveOptimalWakeMode(
            guardianEnabled = backgroundGuardianEnabledSnapshot,
            isLocalUri = isLocalUri,
            isFullyCached = isFullyCached,
            isLoading = p.isLoading,
            bufferedPositionMs = p.bufferedPosition,
            durationMs = dur,
            currentPositionMs = p.currentPosition.coerceAtLeast(0L)
        )
        if (targetMode != lastAppliedWakeMode) {
            lastAppliedWakeMode = targetMode
            runCatching { p.setWakeMode(targetMode) }
        }
    }

    private fun applyAudioFocusModeInternal(mode: AudioFocusMode) {
        val p = player ?: return
        // 双轨内部 ExoPlayer 统一禁用独立焦权管理，由服务级统一协调器管控全部 3 种模式
        p.setAudioAttributes(p.audioAttributes, false)
        when (mode) {
            AudioFocusMode.EXCLUSIVE,
            AudioFocusMode.DUCK -> {
                if (mode != AudioFocusMode.DUCK) {
                    audioFocusDuckGain = 1.0f
                }
                if (p.isPlaying || p.playWhenReady) {
                    if (!hasActiveAudioFocus) {
                        requestUnifiedAudioFocus()
                    }
                }
            }
            AudioFocusMode.MIX -> {
                abandonUnifiedAudioFocusRequest()
                audioFocusDuckGain = 1.0f
            }
        }
    }

    private fun requestUnifiedAudioFocus() {
        val am = audioManager ?: (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.also { audioManager = it } ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = unifiedFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAcceptsDelayedFocusGain(true)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(unifiedAudioFocusChangeListener, mainHandler ?: Handler(Looper.getMainLooper()))
                .build()
                .also { unifiedFocusRequest = it }
            runCatching { am.requestAudioFocus(req) }
                .onSuccess { res ->
                    when (res) {
                        AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> {
                            hasActiveAudioFocus = true
                            pausedForTransientFocusLoss = false
                        }
                        AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> {
                            // 来电通话中延迟授焦：立即暂停并等待 AUDIOFOCUS_GAIN 回调，绝不无视来电继续出声
                            hasActiveAudioFocus = false
                            pausedForTransientFocusLoss = true
                            audioFocusDuckGain = 1.0f
                            pausePlayerForTransientFocusLoss()
                        }
                        else -> {
                            // AUDIOFOCUS_REQUEST_FAILED：拒绝授焦时暂停，避免无视通话强行出声
                            hasActiveAudioFocus = false
                            pausedForTransientFocusLoss = false
                            audioFocusDuckGain = 1.0f
                            player?.pause()
                        }
                    }
                }
        }
    }

    private fun abandonUnifiedAudioFocusRequest() {
        duckReleaseHoldRunnable?.let { mainHandler?.removeCallbacks(it) }
        duckReleaseHoldRunnable = null
        hasActiveAudioFocus = false
        pausedForTransientFocusLoss = false
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            unifiedFocusRequest?.let { req ->
                runCatching { am.abandonAudioFocusRequest(req) }
            }
        }
    }

    private fun setupAudioDeviceMonitor() {
        val am = (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.also { audioManager = it } ?: return
        val appCtx = applicationContext

        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                if (addedDevices == null) return
                var newlyAddedWired = false
                var newlyAddedBluetooth = false
                var newlyAddedCarBus = false
                for (dev in addedDevices) {
                    if (!dev.isSink) continue
                    if (isWiredHeadsetDeviceType(dev.type)) {
                        if (connectedWiredIds.add(dev.id) && initialDeviceEnumerationDone) {
                            newlyAddedWired = true
                        }
                    }
                    if (isBluetoothAudioDeviceType(dev.type)) {
                        if (connectedBluetoothIds.add(dev.id) && initialDeviceEnumerationDone) {
                            newlyAddedBluetooth = true
                        }
                    }
                    if (isCarBusAudioDeviceType(dev.type)) {
                        if (connectedCarBusIds.add(dev.id) && initialDeviceEnumerationDone) {
                            newlyAddedCarBus = true
                        }
                    }
                }
                initialDeviceEnumerationDone = true
                val fallbackBtConnected = connectedBluetoothIds.isNotEmpty()
                val newlyAddedCarSink = newlyAddedBluetooth || newlyAddedCarBus
                val eventSeq = audioDeviceEventSeq.incrementAndGet()
                serviceIoScope.launch(audioDeviceSerialDispatcher) {
                    if (!newlyAddedWired && !newlyAddedBluetooth && !newlyAddedCarBus &&
                        eventSeq != audioDeviceEventSeq.get()
                    ) {
                        return@launch
                    }
                    val btConnectedNow = resolveActiveBluetoothAudioOutput(am, fallbackBtConnected)
                    if (eventSeq == audioDeviceEventSeq.get() && isBluetoothAudioOutputConnected != btConnectedNow) {
                        isBluetoothAudioOutputConnected = btConnectedNow
                        onBluetoothConnectionChanged?.invoke(btConnectedNow)
                        SystemLyricBridge.refreshBackgroundEffectiveOffset(appCtx)
                    }
                    if (eventSeq == audioDeviceEventSeq.get() || newlyAddedCarSink) {
                        CarSessionManager.reevaluateActiveConnections(
                            context = appCtx,
                            newlyAddedBluetooth = newlyAddedCarSink,
                            isInitialBoot = false
                        )
                    }
                    if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR &&
                        (eventSeq == audioDeviceEventSeq.get() || newlyAddedWired)
                    ) {
                        val outputsNow = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
                        UsbExclusiveAudioManager.onAudioDevicesChanged(appCtx, outputsNow)
                    }
                    // 若新增蓝牙/车机总线设备已归属车机响应链路，严格交由车载专属自动续播开关 (`autoPlayOnCarConnect`) 独立控制
                    val handledByCarPolicy = newlyAddedCarSink &&
                        CarSessionManager.state.value.activeConnectionSource == CarConnectionSource.CONFIRMED_BLUETOOTH
                    withContext(Dispatchers.Main.immediate) {
                        if (activeServiceInstance !== this@PlaybackService) return@withContext
                        refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = false)
                        if (!handledByCarPolicy &&
                            autoPlayOnHeadsetConnectEnabled &&
                            AppPermissionManager.isPermissionEnabled(AppPermissionType.AUDIO_HARDWARE)
                        ) {
                            val shouldTriggerWired = newlyAddedWired && autoPlayOnWiredConnectEnabled
                            val shouldTriggerBt = newlyAddedBluetooth && autoPlayOnBluetoothConnectEnabled
                            if (shouldTriggerWired || shouldTriggerBt) {
                                PlaybackCoordinator.handleResumeOnHeadsetConnected(appCtx, player)
                            }
                        }
                    }
                }
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                if (removedDevices == null) return
                for (dev in removedDevices) {
                    connectedWiredIds.remove(dev.id)
                    connectedBluetoothIds.remove(dev.id)
                    connectedCarBusIds.remove(dev.id)
                }
                val fallbackBtConnected = connectedBluetoothIds.isNotEmpty()
                val eventSeq = audioDeviceEventSeq.incrementAndGet()
                serviceIoScope.launch(audioDeviceSerialDispatcher) {
                    if (eventSeq != audioDeviceEventSeq.get()) return@launch
                    val btConnectedNow = resolveActiveBluetoothAudioOutput(am, fallbackBtConnected)
                    if (eventSeq != audioDeviceEventSeq.get()) return@launch
                    if (isBluetoothAudioOutputConnected != btConnectedNow) {
                        isBluetoothAudioOutputConnected = btConnectedNow
                        onBluetoothConnectionChanged?.invoke(btConnectedNow)
                        SystemLyricBridge.refreshBackgroundEffectiveOffset(appCtx)
                    }
                    CarSessionManager.reevaluateActiveConnections(
                        context = appCtx,
                        newlyAddedBluetooth = false,
                        isInitialBoot = false
                    )
                    if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                        val outputsNow = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
                        UsbExclusiveAudioManager.onAudioDevicesChanged(appCtx, outputsNow)
                    }
                    withContext(Dispatchers.Main.immediate) {
                        if (activeServiceInstance !== this@PlaybackService) return@withContext
                        refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = false)
                    }
                }
            }
        }
        audioDeviceCallback = callback

        // 将冷启动初始音频设备枚举（Binder IPC）移出主线程并走单线程串行执行器，拿到初始快照后再切回主线程注册监听
        val initSeq = audioDeviceEventSeq.incrementAndGet()
        serviceIoScope.launch(audioDeviceSerialDispatcher) {
            val initWired = LinkedHashSet<Int>()
            val initBt = LinkedHashSet<Int>()
            val initCarBus = LinkedHashSet<Int>()
            var btConnected = false
            var initOutputs: Array<AudioDeviceInfo>? = null
            runCatching {
                val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                initOutputs = outputs
                for (dev in outputs) {
                    if (!dev.isSink) continue
                    if (isWiredHeadsetDeviceType(dev.type)) initWired.add(dev.id)
                    if (isBluetoothAudioDeviceType(dev.type)) initBt.add(dev.id)
                    if (isCarBusAudioDeviceType(dev.type)) initCarBus.add(dev.id)
                }
                btConnected = resolveActiveBluetoothAudioOutput(am, initBt.isNotEmpty())
            }
            if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                UsbExclusiveAudioManager.onAudioDevicesChanged(appCtx, initOutputs)
            }
            withContext(Dispatchers.Main.immediate) {
                if (activeServiceInstance !== this@PlaybackService || player == null) return@withContext
                if (audioDeviceEventSeq.get() == initSeq) {
                    connectedWiredIds.clear()
                    connectedWiredIds.addAll(initWired)
                    connectedBluetoothIds.clear()
                    connectedBluetoothIds.addAll(initBt)
                    connectedCarBusIds.clear()
                    connectedCarBusIds.addAll(initCarBus)
                    isBluetoothAudioOutputConnected = btConnected
                    onBluetoothConnectionChanged?.invoke(btConnected)
                }
                runCatching {
                    am.registerAudioDeviceCallback(callback, mainHandler)
                }
            }
            SystemLyricBridge.refreshBackgroundEffectiveOffset(appCtx)
        }
    }

    private fun ensureMediaNotificationChannel(forceUpdate: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (!forceUpdate && mediaNotificationChannelEnsured.get()) return
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager ?: return
            val locCtx = com.concept.music.util.AppLanguageManager.localizedContext(this)
            if (forceUpdate || nm.getNotificationChannel(MEDIA_NOTIFICATION_CHANNEL_ID) == null) {
                val channel = android.app.NotificationChannel(
                    MEDIA_NOTIFICATION_CHANNEL_ID,
                    locCtx.getString(R.string.media_notification_channel_name),
                    android.app.NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = locCtx.getString(R.string.media_notification_channel_desc)
                    setShowBadge(false)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                    setSound(null, null)
                    enableVibration(false)
                }
                nm.createNotificationChannel(channel)
            }
            mediaNotificationChannelEnsured.set(true)
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        activeServiceInstance = this
        fallbackAppContext = applicationContext
        ensureMediaNotificationChannel()
        com.concept.music.data.vip.VipManager.initialize(applicationContext)
        val isStandaloneCar = com.concept.music.BuildConfig.IS_CAR_FLAVOR
        val appCtx = applicationContext
        ExternalLyricEcosystemBridge.init(appCtx)
        ensureScreenStateReceiverRegistered()
        // 兜底幂等初始化：即使进程由无界面后台服务（开机续播/小组件切歌）冷启，也能确保音效参数与网络变化回调就绪
        serviceIoScope.launch {
            runCatching { AudioEffectManager.init(appCtx) }
            runCatching {
                com.concept.music.util.SecurityGuards.registerNetworkChangeDnsInvalidation(appCtx) {
                    com.concept.music.data.kugou.NetworkClientProvider.evictIdleConnectionsAsync()
                }
            }
        }

        val prefs = appCtx.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE)
        val pauseOnHeadsetDisconnect = prefs.getBoolean("pause_on_headset_disconnect", true)
        val allowPlayWithOtherApps = prefs.getBoolean("allow_play_with_other_apps", false)
        val savedFocusModeName = prefs.getString("audio_focus_mode", null)
        val fallbackUserFocusMode = if (savedFocusModeName != null) {
            runCatching { AudioFocusMode.valueOf(savedFocusModeName) }.getOrDefault(
                if (allowPlayWithOtherApps) AudioFocusMode.MIX else AudioFocusMode.EXCLUSIVE
            )
        } else {
            if (allowPlayWithOtherApps) AudioFocusMode.MIX else AudioFocusMode.EXCLUSIVE
        }
        // 车机冷启动同步直读 CarSessionManager 持久化偏好，避开 650ms 延迟初始化前误读默认值 true 强制重置为 DUCK 的竞态
        val smartNavDuckingEnabledSync = if (isStandaloneCar) {
            CarSessionManager.readPersistedSmartNavDuckingEnabled(appCtx)
        } else {
            false
        }
        val initialFocusMode = if (isStandaloneCar && smartNavDuckingEnabledSync) {
            AudioFocusMode.DUCK
        } else {
            fallbackUserFocusMode
        }
        currentAudioFocusMode = initialFocusMode

        val wiredHeadsetControlEnabled = prefs.getBoolean("wired_headset_control_enabled", true)
        val swapHeadsetButtons = prefs.getBoolean("swap_headset_double_triple_click", false)
        val savedSensitivityName = prefs.getString("headset_click_sensitivity", HeadsetClickSensitivity.STANDARD.name)
            ?: HeadsetClickSensitivity.STANDARD.name
        val sensitivity = runCatching { HeadsetClickSensitivity.valueOf(savedSensitivityName) }
            .getOrDefault(HeadsetClickSensitivity.STANDARD)

        headsetButtonController.multiClickSkipEnabled = wiredHeadsetControlEnabled
        headsetButtonController.swapDoubleTripleClick = swapHeadsetButtons
        headsetButtonController.multiClickTimeoutMs = sensitivity.timeoutMs

        autoPlayOnHeadsetConnectEnabled = prefs.getBoolean("auto_play_on_headset_connect", false)
        autoPlayOnWiredConnectEnabled = prefs.getBoolean("auto_play_on_wired_connect", true)
        autoPlayOnBluetoothConnectEnabled = prefs.getBoolean("auto_play_on_bluetooth_connect", true)

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        // 防欠载 AudioTrack PCM 缓冲窗口 (250ms~600ms, 3× 乘数)：稳妥守护中老机型高码率 FLAC 与蓝牙链路零爆音不断续
        val bufferSizeProvider = DefaultAudioTrackBufferSizeProvider.Builder()
            .setMinPcmBufferDurationUs(250_000)
            .setMaxPcmBufferDurationUs(600_000)
            .setPcmBufferMultiplicationFactor(3)
            .build()

        val extractorsFactory = androidx.media3.extractor.DefaultExtractorsFactory()
            .setMp3ExtractorFlags(
                androidx.media3.extractor.mp3.Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING or
                    androidx.media3.extractor.mp3.Mp3Extractor.FLAG_ENABLE_CONSTANT_BITRATE_SEEKING
            )
        val sharedDataSourceFactory = AudioCacheManager.getDataSourceFactory(this)

        val shouldUseWakeLock = isStandaloneCar ||
            AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)
        backgroundGuardianEnabledSnapshot = shouldUseWakeLock
        val initialWakeMode = if (shouldUseWakeLock) C.WAKE_MODE_LOCAL else C.WAKE_MODE_NONE
        lastAppliedWakeMode = initialWakeMode
        val initialHandleBecomingNoisy = !isStandaloneCar &&
            pauseOnHeadsetDisconnect &&
            AppPermissionManager.isPermissionEnabled(AppPermissionType.AUDIO_HARDWARE)

        val buildDeckSlot: (Int, Boolean) -> CrossfadeDeckSlot = { slotId, initialPrimary ->
            val masteringProcessor = ConceptMasteringAudioProcessor().apply {
                isTelemetryPrimary = initialPrimary
                if (!isStandaloneCar) {
                    onPrimaryInputAudioFormatConfigured = { sr, enc ->
                        UsbExclusiveAudioManager.onTrackAudioFormatChanged(appCtx, sr, enc)
                    }
                }
            }
            val renderersFactory = object : DefaultRenderersFactory(this) {
                override fun buildAudioSink(
                    context: Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParameters: Boolean
                ): AudioSink {
                    return DefaultAudioSink.Builder(context)
                        .setAudioTrackBufferSizeProvider(bufferSizeProvider)
                        .setAudioProcessors(arrayOf(masteringProcessor))
                        .setEnableFloatOutput(enableFloatOutput)
                        .setEnableAudioTrackPlaybackParams(false)
                        .build()
                }

                override fun buildAudioRenderers(
                    context: Context,
                    extensionRendererMode: Int,
                    mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
                    enableDecoderFallback: Boolean,
                    audioSink: AudioSink,
                    eventHandler: Handler,
                    eventListener: androidx.media3.exoplayer.audio.AudioRendererEventListener,
                    out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>
                ) {
                    val built = java.util.ArrayList<androidx.media3.exoplayer.Renderer>(4)
                    super.buildAudioRenderers(
                        context,
                        extensionRendererMode,
                        mediaCodecSelector,
                        enableDecoderFallback,
                        audioSink,
                        eventHandler,
                        eventListener,
                        built
                    )
                    // 仅当 FFmpeg 扩展渲染器实际挂载成功时，才在 MediaCodecAudioRenderer 中将旧机型 FLAC / Hi-Res FLAC / APE / ALAC 让渡给 FFmpeg；
                    // 标准 MP3 / AAC / Opus / API 32+ 16-bit FLAC 优先走硬件解码与 Audio Offload，并保留 FFmpeg 自动回退。
                    val hasExtensionAudioRenderer = built.any { it !is androidx.media3.exoplayer.audio.MediaCodecAudioRenderer }
                    if (!hasExtensionAudioRenderer) {
                        out.addAll(built)
                        return
                    }
                    val hybridHardwareRenderer = object : androidx.media3.exoplayer.audio.MediaCodecAudioRenderer(
                        context,
                        getCodecAdapterFactory(),
                        mediaCodecSelector,
                        enableDecoderFallback,
                        eventHandler,
                        eventListener,
                        audioSink
                    ) {
                        override fun supportsFormat(
                            mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
                            format: androidx.media3.common.Format
                        ): Int {
                            if (shouldPreferFfmpegForFormat(format.sampleMimeType, format.pcmEncoding, format.sampleRate)) {
                                return androidx.media3.exoplayer.RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE)
                            }
                            return super.supportsFormat(mediaCodecSelector, format)
                        }
                    }
                    var replaced = false
                    for (r in built) {
                        if (!replaced && r is androidx.media3.exoplayer.audio.MediaCodecAudioRenderer) {
                            out.add(hybridHardwareRenderer)
                            replaced = true
                        } else {
                            out.add(r)
                        }
                    }
                    if (!replaced) {
                        out.add(0, hybridHardwareRenderer)
                    }
                }

                // 纯音频播放器：裁剪视频、字幕与摄像头运动渲染器，彻底消除冷启动反射加载 FfmpegVideoRenderer 及
                // 探测 VideoCapabilities 带来的建播延迟与内存占用
                override fun buildVideoRenderers(
                    context: Context,
                    extensionRendererMode: Int,
                    mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
                    enableDecoderFallback: Boolean,
                    eventHandler: Handler,
                    eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener,
                    allowedVideoJoiningTimeMs: Long,
                    out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>
                ) = Unit

                override fun buildTextRenderers(
                    context: Context,
                    output: androidx.media3.exoplayer.text.TextOutput,
                    outputLooper: Looper,
                    extensionRendererMode: Int,
                    out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>
                ) = Unit

                override fun buildCameraMotionRenderers(
                    context: Context,
                    extensionRendererMode: Int,
                    out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>
                ) = Unit
            }.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                .setEnableDecoderFallback(true)
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        this.forceEnableMediaCodecAsynchronousQueueing()
                    }
                }

            // 校准首声起播与二次缓冲甜点护城河，并通过 AdaptiveDeckLoadControl 在副 Deck 预加载期硬封顶 ≤ 6MB，
            // 晋升主 Deck 瞬间零切换放开完整 32MB/120s（车机 48MB/180s）单次射频突发省电缓冲。
            val fullDelegateLoadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ if (isStandaloneCar) 45_000 else 30_000,
                    /* maxBufferMs = */ if (isStandaloneCar) 180_000 else 120_000,
                    /* bufferForPlaybackMs = */ if (isStandaloneCar) 800 else 450,
                    /* bufferForPlaybackAfterRebufferMs = */ if (isStandaloneCar) 2_800 else 2_200
                )
                .setTargetBufferBytes(if (isStandaloneCar) 48 * 1024 * 1024 else 32 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build()
            val adaptiveLoadControl = AdaptiveDeckLoadControl(
                fullDelegate = fullDelegateLoadControl,
                initialPrimaryRole = initialPrimary
            )
            val deckMediaSourceFactory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(this, extractorsFactory)
                .setDataSourceFactory(sharedDataSourceFactory)
            val deckExo = ExoPlayer.Builder(this, renderersFactory)
                .setMediaSourceFactory(deckMediaSourceFactory)
                // 双 Deck 统一禁用 ExoPlayer 内部焦权，改由 PlaybackService 统一三档音频焦点协调器管控
                .setAudioAttributes(audioAttributes, false)
                .setHandleAudioBecomingNoisy(if (initialPrimary) initialHandleBecomingNoisy else false)
                .setLoadControl(adaptiveLoadControl)
                .setSeekParameters(SeekParameters.EXACT)
                .apply {
                    setWakeMode(if (initialPrimary) initialWakeMode else C.WAKE_MODE_NONE)
                }
                .build()
            CrossfadeDeckSlot(
                slotId = slotId,
                exoPlayer = deckExo,
                masteringProcessor = masteringProcessor,
                loadControl = adaptiveLoadControl
            )
        }

        val exoPlayer = DualDeckCrossfadePlayer(
            deckFactory = buildDeckSlot,
            onRequestBackgroundPreloadNext = { currentMediaId ->
                val activeP = player ?: return@DualDeckCrossfadePlayer
                PlaybackCoordinator.preloadNextSongInBackground(
                    context = appCtx,
                    player = activeP,
                    expectedCurrentMediaId = currentMediaId
                )
            },
            onPrimaryAudioSessionIdChanged = { audioSessionId ->
                serviceIoScope.launch {
                    runCatching { AudioEffectManager.init(appCtx) }
                    withContext(Dispatchers.Main.immediate) {
                        if (activeServiceInstance === this@PlaybackService && player != null) {
                            runCatching { AudioEffectManager.attachSession(audioSessionId) }
                        }
                    }
                }
            },
            onCrossfadeStateChanged = {
                postSyncDynamicAudioOffload(allowDeferredExitOnScreenOn = false)
            }
        ).apply {
            setWakeMode(initialWakeMode)
            setHandleAudioBecomingNoisy(initialHandleBecomingNoisy)
        }
        player = exoPlayer
        crossfadeSecondsSnapshot = prefs.getInt("crossfade_seconds", CrossfadePolicy.DEFAULT_CROSSFADE_SECONDS)
            .coerceIn(CrossfadePolicy.MIN_CROSSFADE_SECONDS, CrossfadePolicy.MAX_CROSSFADE_SECONDS)
        manualSkipCrossfadeSnapshot = prefs.getBoolean("manual_skip_crossfade_enabled", false)
        AudioEffectManager.dualDeckCrossfadeActiveHint = crossfadeSecondsSnapshot > 0 || manualSkipCrossfadeSnapshot
        climaxModeEnabledSnapshot = prefs.getBoolean("climax_mode_enabled", false)
        exoPlayer.updateCrossfadeConfig(
            crossfadeSeconds = crossfadeSecondsSnapshot,
            manualSkipCrossfadeEnabled = manualSkipCrossfadeSnapshot,
            climaxModeEnabled = climaxModeEnabledSnapshot,
            sleepPendingStopAtTrackEnd = false
        )
        lastAppliedAudioOffloadEnabled = false
        AudioEffectManager.onDspBypassStateChanged = {
            postSyncDynamicAudioOffload(allowDeferredExitOnScreenOn = false)
        }
        AudioRhythmTelemetry.onTelemetryActiveChanged = {
            // 仅律动光晕/频谱仪等强依赖实时遥测的场景立刻强退硬件 Offload；
            // 流体极光/暗夜星尘轻音乐呼吸在已处于硬件 Offload 时允许平滑延后至下曲切出，杜绝亮屏瞬间音频微顿
            val urgent = AudioRhythmTelemetry.requiresImmediateOffloadExit
            postSyncDynamicAudioOffload(allowDeferredExitOnScreenOn = !urgent)
        }
        if (!isStandaloneCar) {
            UsbExclusiveAudioManager.onRoutingStateChanged = { preferredDevice, exclusiveActive, requiresAudioTrackRebind ->
                runOnMainThread {
                    val activeP = player ?: return@runOnMainThread
                    activeP.setPreferredAudioDevice(preferredDevice)
                    activeP.setUsbExclusiveActive(exclusiveActive)
                    syncDynamicAudioOffloadInternal(allowDeferredExitOnScreenOn = false)
                    if (requiresAudioTrackRebind) {
                        activeP.rebindPrimaryAudioTrackForUsbExclusive()
                    }
                }
            }
            serviceIoScope.launch {
                runCatching { UsbExclusiveAudioManager.init(appCtx) }
            }
        }

        exoPlayer.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && !isInternalTransientFocusPause && pausedForTransientFocusLoss) {
                    pausedForTransientFocusLoss = false
                    if (currentAudioFocusMode != AudioFocusMode.MIX) {
                        abandonUnifiedAudioFocusRequest()
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updatePlaybackActiveSignal(isPlaying)
                if (isPlaying) {
                    cancelFgsBootstrapTimeout()
                    pausedForTransientFocusLoss = false
                    carNetworkRetryCount = 0
                    carNetworkRetryRunnable?.let { mainHandler?.removeCallbacks(it) }
                    carNetworkRetryRunnable = null
                    bgRecoveryAttemptedMediaId = null
                    bgRecoveryAttemptCount = 0
                    bgConsecutiveErrorSkips = 0
                }
                val currentItem = exoPlayer.currentMediaItem
                val playerDur = exoPlayer.duration.takeIf { it > 0L } ?: 0L
                if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                    runCatching { AmbientSoundManager.onMusicPlayStateChanged(isPlaying) }
                    ListenStatsCoordinator.onPlayingStateChanged(
                        isPlaying = isPlaying,
                        mediaId = currentItem?.mediaId,
                        songFallback = buildFallbackSongFromMediaItem(currentItem, playerDur),
                        durationMs = playerDur,
                        speed = exoPlayer.playbackParameters.speed
                    )
                }
                if (isPlaying) {
                    if (currentAudioFocusMode != AudioFocusMode.MIX) {
                        // 仅当当前未持有音频焦点时申请，避免交叉换槽或缓冲期间强抢导航语音焦点
                        if (!hasActiveAudioFocus) {
                            audioFocusDuckGain = 1.0f
                            requestUnifiedAudioFocus()
                        }
                    } else {
                        audioFocusDuckGain = 1.0f
                    }
                    if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                        startBackgroundDesktopLyricProgressTicker()
                        scheduleListenStatsTick()
                    }
                } else {
                    // 仅在真正主动暂停/停止（!playWhenReady 且非瞬时失焦待恢复）时弃焦；来电暂挂或切歌缓冲期间保留焦点监听
                    if (currentAudioFocusMode != AudioFocusMode.MIX &&
                        !exoPlayer.playWhenReady &&
                        !pausedForTransientFocusLoss
                    ) {
                        abandonUnifiedAudioFocusRequest()
                    }
                    stopBackgroundDesktopLyricProgressTicker()
                    stopListenStatsTick()
                    if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                        SystemLyricBridge.syncProgressFromService(exoPlayer.currentPosition, false)
                    }
                }
                refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = false)
                refreshMediaSessionCustomLayoutInternal()
                syncDynamicWakeMode()
                syncDynamicAudioOffloadInternal(allowDeferredExitOnScreenOn = isPlaying)
            }

            override fun onIsLoadingChanged(isLoading: Boolean) {
                syncDynamicWakeMode()
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                val isBackgroundDetached = PlaybackCoordinator.onTogglePlayDelegate == null
                var causeCursor: Throwable? = error.cause
                var invalidHttpEx: androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException? = null
                var hasCacheException = false
                var depth = 0
                while (causeCursor != null && depth < 5) {
                    if (causeCursor is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException && invalidHttpEx == null) {
                        invalidHttpEx = causeCursor
                    }
                    if (causeCursor is androidx.media3.datasource.cache.Cache.CacheException) {
                        hasCacheException = true
                    }
                    causeCursor = causeCursor.cause
                    depth += 1
                }
                val httpStatusCode = invalidHttpEx?.responseCode
                val isExpiredOrUnavailableHttp = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
                    (httpStatusCode == null || httpStatusCode in setOf(403, 404, 410))
                val isCorruptCacheOrDecoderError = hasCacheException || error.errorCode in setOf(
                    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_DECODING_FAILED,
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
                    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
                )
                val isTransientNetworkError = !isExpiredOrUnavailableHttp &&
                    !isCorruptCacheOrDecoderError &&
                    (error.errorCode in 2000..2008)

                // ViewModel 在前台挂载时：手机/平板完全交由 ViewModel 处理；车机仅对瞬时断网执行底层指数退避重连
                if (!isBackgroundDetached) {
                    if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR || !isTransientNetworkError) return
                    scheduleTransientNetworkRetry(exoPlayer)
                    return
                }

                // 纯后台（无 ViewModel 挂载）：
                // 1) 瞬时网络错误优先执行最多 3 次指数退避原地重连（1s -> 2.5s -> 5s）；
                if (isTransientNetworkError && carNetworkRetryCount < 3 && exoPlayer.currentMediaItem != null) {
                    scheduleTransientNetworkRetry(exoPlayer)
                    return
                }

                // 2) HTTP 403/404 过期链接、坏缓存/容器解码异常或瞬时网络重试耗尽：
                //    委托 PlaybackCoordinator 剔除损坏缓存并刷新链接，刷新后仍失败则自动跳播下一首，杜绝纯后台停播卡死
                carNetworkRetryRunnable?.let { mainHandler?.removeCallbacks(it) }
                carNetworkRetryRunnable = null
                carNetworkRetryCount = 0

                val currentItem = exoPlayer.currentMediaItem
                val failedMediaId = currentItem?.mediaId
                val failedCacheKey = currentItem?.localConfiguration?.customCacheKey
                val alreadyRefreshedSameTrack = !failedMediaId.isNullOrBlank() &&
                    failedMediaId == bgRecoveryAttemptedMediaId &&
                    bgRecoveryAttemptCount >= 1
                if (alreadyRefreshedSameTrack &&
                    bgConsecutiveErrorSkips >= PlaybackCoordinator.MAX_CONSECUTIVE_UNAVAILABLE_SKIPS
                ) {
                    runCatching { exoPlayer.pause() }
                    return
                }
                val forceSkipToNext = alreadyRefreshedSameTrack
                if (forceSkipToNext) {
                    bgConsecutiveErrorSkips += 1
                    bgRecoveryAttemptedMediaId = null
                    bgRecoveryAttemptCount = 0
                } else {
                    bgRecoveryAttemptedMediaId = failedMediaId
                    bgRecoveryAttemptCount = 1
                }
                val resumePos = if (isCorruptCacheOrDecoderError) 0L else exoPlayer.currentPosition.coerceAtLeast(0L)
                PlaybackCoordinator.recoverFromBackgroundPlaybackError(
                    context = applicationContext,
                    player = exoPlayer,
                    failedMediaId = failedMediaId,
                    failedCacheKey = failedCacheKey,
                    resumePositionMs = resumePos,
                    forceSkipToNext = forceSkipToNext
                )
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK ||
                    reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
                ) {
                    refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = true)
                }
            }

            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                carNetworkRetryCount = 0
                carNetworkRetryRunnable?.let { mainHandler?.removeCallbacks(it) }
                carNetworkRetryRunnable = null
                if (mediaItem?.mediaId != bgRecoveryAttemptedMediaId) {
                    bgRecoveryAttemptedMediaId = null
                    bgRecoveryAttemptCount = 0
                }
                // 托管的「播完当前歌曲再停」在单曲循环或自动切歌时直接拦截停播，并通知 ViewModel 不得续播下一首；
                // 若为用户手动切歌或更换歌单，则清除已到期的待停标记避免后续意外停播。
                var stoppedBySleep = false
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
                ) {
                    if (consumePendingTrackEndStop(markViewModelAck = PlaybackCoordinator.onSkipToNextDelegate != null)) {
                        stoppedBySleep = true
                        exoPlayer.pause()
                        exoPlayer.volume = 1f
                    }
                } else {
                    clearPendingTrackEndStop()
                }
                val playerDur = exoPlayer.duration.takeIf { it > 0L } ?: 0L
                val isEffectivelyPlaying = exoPlayer.isPlaying && !stoppedBySleep
                if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                    ListenStatsCoordinator.onMediaItemTransition(
                        mediaId = mediaItem?.mediaId,
                        songFallback = buildFallbackSongFromMediaItem(mediaItem, playerDur),
                        reason = reason,
                        durationMs = playerDur,
                        speed = exoPlayer.playbackParameters.speed,
                        isPlaying = isEffectivelyPlaying
                    )
                    if (isEffectivelyPlaying) {
                        scheduleListenStatsTick()
                    } else {
                        stopListenStatsTick()
                    }
                }
                refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = true)
                syncDynamicWakeMode()
                syncDynamicAudioOffloadInternal(allowDeferredExitOnScreenOn = false)
            }

            override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
                if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                    ListenStatsCoordinator.onPlaybackSpeedChanged(playbackParameters.speed)
                    if (exoPlayer.isPlaying) {
                        scheduleListenStatsTick()
                    }
                }
                refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = false)
                syncDynamicAudioOffloadInternal(allowDeferredExitOnScreenOn = false)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                syncDynamicWakeMode()
                bgAutoAdvanceRunnable?.let { mainHandler?.removeCallbacks(it) }
                bgAutoAdvanceRunnable = null
                if (playbackState == Player.STATE_BUFFERING && exoPlayer.playWhenReady) {
                    cancelFgsBootstrapTimeout()
                }
                if (playbackState == Player.STATE_READY) {
                    if (exoPlayer.playWhenReady) {
                        cancelFgsBootstrapTimeout()
                    }
                    if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                        val playerDur = exoPlayer.duration.takeIf { it > 0L } ?: 0L
                        if (playerDur > 0L) {
                            ListenStatsCoordinator.onTrackDurationUpdated(
                                mediaId = exoPlayer.currentMediaItem?.mediaId,
                                durationMs = playerDur
                            )
                        }
                        if (exoPlayer.isPlaying) {
                            scheduleListenStatsTick()
                        }
                    }
                } else if (playbackState == Player.STATE_ENDED) {
                    if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                        stopListenStatsTick()
                        ListenStatsCoordinator.onPlaybackEnded()
                    }
                    if (consumePendingTrackEndStop(markViewModelAck = PlaybackCoordinator.onSkipToNextDelegate != null)) {
                        exoPlayer.pause()
                        exoPlayer.volume = 1f
                        return
                    }
                    // 当系统回收 Activity 后 ViewModel 已脱离，由 Service 兜底自动续播下一首
                    if (PlaybackCoordinator.onSkipToNextDelegate == null && exoPlayer.playWhenReady) {
                        val r = Runnable {
                            val activeP = player ?: return@Runnable
                            if (activeP === exoPlayer &&
                                activeP.playbackState == Player.STATE_ENDED &&
                                PlaybackCoordinator.onSkipToNextDelegate == null
                            ) {
                                PlaybackCoordinator.handleSkipToNext(applicationContext, activeP)
                            }
                        }
                        bgAutoAdvanceRunnable = r
                        mainHandler?.postDelayed(r, 380L)
                    }
                }
            }
        })

        // 去主线程同步锁阻塞：仅在主线程轻量挂载回调，将 AudioEffectManager / CarSessionManager / SystemLyricBridge
        // 的磁盘配置读取与蓝牙 Binder 扫描统一移至后台 IO 线程池预热，彻底消除与 Application/ViewModel 的三重锁争抢
        AudioEffectManager.onAuxEffectChanged = { effectId, sendLevel ->
            runOnMainThread {
                runCatching {
                    player?.setAuxEffectInfo(AuxEffectInfo(effectId, sendLevel))
                }
            }
        }

        CarSessionManager.onTriggerCarAutoPlayCallback = { ctx ->
            if (AppPermissionManager.isPermissionEnabled(AppPermissionType.AUDIO_HARDWARE)) {
                runOnMainThread {
                    PlaybackCoordinator.handleResumeOnHeadsetConnected(ctx, player)
                }
            }
        }
        CarSessionManager.onCarModeChangedCallback = {
            SystemLyricBridge.refreshBackgroundEffectiveOffset(appCtx)
            runOnMainThread {
                refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = true)
                syncDynamicWakeMode()
            }
        }
        setupAudioDeviceMonitor()

        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val forwardingPlayer = CarLyricForwardingPlayer(
            exoPlayer = exoPlayer,
            isCarBluetoothLyricActiveProvider = { resolveCurrentLiveLyricMode() != LiveLyricMetadataMode.NONE },
            buildAvrcpSnapshotProvider = { baseMeta -> buildCurrentLiveLyricSnapshot(baseMeta) },
            onEmptyPlayFallback = { PlaybackCoordinator.handleTogglePlay(appCtx, exoPlayer) },
            onSkipPrevious = { PlaybackCoordinator.handleSkipToPrevious(appCtx, exoPlayer) },
            onSkipNext = { PlaybackCoordinator.handleSkipToNext(appCtx, exoPlayer) },
            nowElapsedRealtimeProvider = { safeServiceElapsedRealtime() },
            isFavoriteProvider = { PlaybackCoordinator.currentSongFavoriteSnapshot }
        ).also {
            carForwardingPlayer = it
        }

        // 解除旧版把通知标题硬覆写回原歌名的拦截：优先采用 displayTitle / subtitle，无缝支持锁屏通知卡片实时歌词与车载双轨；
        // 同时覆写 getMediaButtons 统一低版本与传统样式通知卡片为对称五键：[收藏, 上一曲, 播放/暂停, 下一曲, 桌面歌词/解锁]。
        runCatching {
            @Suppress("DEPRECATION")
            val liveNotificationProvider = object : DefaultMediaNotificationProvider(
                appCtx,
                DefaultMediaNotificationProvider.NotificationIdProvider { MEDIA_NOTIFICATION_ID },
                MEDIA_NOTIFICATION_CHANNEL_ID,
                R.string.media_notification_channel_name
            ) {
                override fun getMediaButtons(
                    session: MediaSession,
                    playerCommands: Player.Commands,
                    customLayout: com.google.common.collect.ImmutableList<CommandButton>,
                    showPauseButton: Boolean
                ): com.google.common.collect.ImmutableList<CommandButton> {
                    val baseButtons = super.getMediaButtons(session, playerCommands, customLayout, showPauseButton)
                    return reorderLegacyNotificationMediaButtons(baseButtons, customLayout)
                }

                override fun addNotificationActions(
                    mediaSession: MediaSession,
                    mediaButtons: com.google.common.collect.ImmutableList<CommandButton>,
                    builder: NotificationCompat.Builder,
                    actionFactory: androidx.media3.session.MediaNotification.ActionFactory
                ): IntArray {
                    val compactIndices = super.addNotificationActions(mediaSession, mediaButtons, builder, actionFactory)
                    builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    if (shouldDisableLegacyMediaColorization()) {
                        builder.setColorized(false)
                        builder.setColor(LEGACY_MEDIA_NOTIFICATION_ACCENT_COLOR)
                        builder.setSubText(null)
                    }
                    return compactIndices
                }

                override fun getNotificationContentTitle(metadata: MediaMetadata): CharSequence? {
                    return metadata.displayTitle?.takeIf { it.isNotBlank() }
                        ?: metadata.title?.takeIf { it.isNotBlank() }
                        ?: super.getNotificationContentTitle(metadata)
                }

                override fun getNotificationContentText(metadata: MediaMetadata): CharSequence? {
                    return metadata.subtitle?.takeIf { it.isNotBlank() }
                        ?: metadata.artist?.takeIf { it.isNotBlank() }
                        ?: super.getNotificationContentText(metadata)
                }
            }.apply {
                setSmallIcon(R.drawable.ic_notif_breeze_small)
            }
            setMediaNotificationProvider(liveNotificationProvider)
        }

        SystemLyricBridge.onDesktopLyricNotificationStateChanged = {
            runOnMainThread {
                refreshMediaSessionCustomLayoutInternal()
                if (SystemLyricBridge.state.value.floatingCapsuleEnabled && player?.isPlaying == true) {
                    startBackgroundDesktopLyricProgressTicker()
                }
            }
        }

        val sessionCallback = createCarMediaLibrarySessionCallback(
            exoPlayer = exoPlayer,
            libraryScope = libraryScope,
            verifiedCarControllers = verifiedCarControllers,
            onStartDesktopLyricTicker = { startBackgroundDesktopLyricProgressTicker() }
        )

        val initialCustomButtons = buildNotificationCustomLayout()
        val coilBitmapLoader = CacheBitmapLoader(CoilMediaBitmapLoader(appCtx, serviceIoScope))
        val defaultSessionExtras = buildDefaultSessionExtras()
        mediaSession = MediaLibrarySession.Builder(this, forwardingPlayer, sessionCallback)
            .setSessionActivity(sessionActivityPendingIntent)
            .setBitmapLoader(coilBitmapLoader)
            .setSessionExtras(defaultSessionExtras)
            .setCustomLayout(initialCustomButtons)
            .build()
            .also { session ->
                runCatching { addSession(session) }
                // Media3 1.3.1 的 MediaSessionImpl.setSessionExtras() 尚未同步至平台 MediaSessionCompat.setExtras()
                // （该桥接在 Media3 1.4+ 才补齐）；此处安全补发 sessionExtras 与初始 RATING_HEART，确保
                // ALWAYS_RESERVE_SPACE_FOR_SKIP_TO_PREV/NEXT 与 ratingType=1 在首帧即送达 SystemUI。
                syncLegacySessionExtrasAndRatingType(session, defaultSessionExtras)
                // 初始化即下发一次有效 HeartRating，避免首曲过渡前平台 ratingType 暂留 RATING_NONE(0)
                runCatching { forwardingPlayer.pushFavoriteMetadataUpdate() }
            }

        // 后台 IO 非阻塞协调初始化音效、车载互联与桌面歌词，完成后回到主线程平滑衔接会话与通知栏状态
        serviceIoScope.launch {
            runCatching { AudioEffectManager.init(appCtx) }
            withContext(Dispatchers.Main.immediate) {
                if (activeServiceInstance === this@PlaybackService && player === exoPlayer) {
                    runCatching { AudioEffectManager.attachSession(exoPlayer.getCurrentAudioSessionId()) }
                }
            }
        }
        serviceIoScope.launch {
            runCatching { CarSessionManager.init(appCtx) }
            withContext(Dispatchers.Main.immediate) {
                if (activeServiceInstance === this@PlaybackService) {
                    if (isStandaloneCar) {
                        val loadedSmartDuck = CarSessionManager.state.value.smartNavDuckingEnabled
                        if (loadedSmartDuck != smartNavDuckingEnabledSync) {
                            val desiredFocusMode = if (loadedSmartDuck) AudioFocusMode.DUCK else fallbackUserFocusMode
                            if (currentAudioFocusMode != desiredFocusMode) {
                                updateAudioFocusMode(desiredFocusMode)
                            }
                        }
                    }
                    refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = false)
                }
            }
        }
        serviceIoScope.launch {
            runCatching { SystemLyricBridge.init(appCtx) }
            withContext(Dispatchers.Main.immediate) {
                if (activeServiceInstance === this@PlaybackService) {
                    refreshMediaSessionCustomLayoutInternal()
                    refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = false)
                }
            }
        }
        libraryScope.launch {
            AppPermissionManager.state
                .map { it.notificationMediaEnabled }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    refreshMediaSessionCustomLayoutInternal()
                    refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = true)
                }
        }
    }

    private fun scheduleTransientNetworkRetry(exoPlayer: Player) {
        if (carNetworkRetryCount >= 3 || exoPlayer.currentMediaItem == null) return
        val delayMs = when (carNetworkRetryCount) {
            0 -> 1_000L
            1 -> 2_500L
            else -> 5_000L
        }
        carNetworkRetryCount += 1
        carNetworkRetryRunnable?.let { mainHandler?.removeCallbacks(it) }
        val retryRunnable = Runnable {
            val activeP = player ?: return@Runnable
            if (activeP === exoPlayer && activeP.currentMediaItem != null) {
                runCatching {
                    activeP.prepare()
                    activeP.playWhenReady = true
                }
            }
        }
        carNetworkRetryRunnable = retryRunnable
        mainHandler?.postDelayed(retryRunnable, delayMs)
    }

    private fun isActiveMediaOutputRoutedToCarBluetooth(carState: CarInterconnectState): Boolean {
        if (carState.activeConnectionSource != CarConnectionSource.CONFIRMED_BLUETOOTH) return false
        val am = audioManager ?: (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.also { audioManager = it }
        if (am != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val routed = runCatching {
                val attrs = android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
                am.getAudioDevicesForAttributes(attrs)
            }.getOrNull()
            if (!routed.isNullOrEmpty()) {
                return routed.any { dev ->
                    val name = runCatching { dev.productName?.toString().orEmpty() }.getOrDefault("")
                    val addr = runCatching { dev.address.orEmpty() }.getOrDefault("")
                    isRoutedDeviceMatchingActiveCar(
                        routedDeviceType = dev.type,
                        routedProductName = name,
                        routedAddress = addr,
                        carState = carState
                    )
                }
            }
        }
        return isBluetoothAudioOutputConnected || connectedCarBusIds.isNotEmpty()
    }

    @OptIn(UnstableApi::class)
    private fun resolveCurrentLiveLyricMode(): LiveLyricMetadataMode {
        val car = CarSessionManager.state.value
        val isStandaloneCar = CarSessionManager.isStandaloneCarFlavor()
        val isPhoneCarSupported = CarSessionManager.isPhoneCarFeatureSupported()
        val hasNotifPermission = AppPermissionManager.isPermissionEnabled(AppPermissionType.NOTIFICATION_MEDIA)
        val routedToCarBt = if (!isStandaloneCar &&
            isPhoneCarSupported &&
            car.isCarModeActive &&
            car.carBluetoothLyricEnabled &&
            car.activeConnectionSource == CarConnectionSource.CONFIRMED_BLUETOOTH
        ) {
            isActiveMediaOutputRoutedToCarBluetooth(car)
        } else {
            false
        }
        val resolved = resolveLiveLyricMetadataMode(
            isStandaloneCarFlavor = isStandaloneCar,
            isPhoneCarFeatureSupported = isPhoneCarSupported,
            carState = car,
            hasNotificationMediaPermission = hasNotifPermission,
            isRoutedToCarBluetooth = routedToCarBt
        )
        return if (resolved == LiveLyricMetadataMode.NOTIFICATION_CARD &&
            !ExternalLyricEcosystemBridge.isNotificationLiveLyricEnabled
        ) {
            LiveLyricMetadataMode.NONE
        } else {
            resolved
        }
    }

    @OptIn(UnstableApi::class)
    private fun isCarBluetoothLyricActive(): Boolean {
        return resolveCurrentLiveLyricMode() == LiveLyricMetadataMode.CAR_BLUETOOTH_AVRCP
    }

    private fun resolveCarAdjustedLyricPositionMs(rawPosMs: Long): Long {
        val car = CarSessionManager.state.value
        val hwAllowed = AppPermissionManager.isPermissionEnabled(AppPermissionType.AUDIO_HARDWARE)
        // 直接实时合并基础手动偏移 + 权威车载偏移，彻底消除修改车机滑块瞬间的协程快照竞态
        val baseSongOffset = if (PlaybackCoordinator.onTogglePlayDelegate != null) {
            SystemLyricBridge.manualLyricOffsetMsSnapshot
        } else {
            runCatching {
                applicationContext.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE)
                    .getLong("lyric_offset_ms", 0L)
            }.getOrDefault(0L)
        }
        val carOffset = if (hwAllowed) {
            car.carLyricOffsetMs.coerceIn(
                CarSessionManager.CAR_LYRIC_OFFSET_MIN_MS,
                CarSessionManager.CAR_LYRIC_OFFSET_MAX_MS
            )
        } else 0L
        val effectiveOffset = (baseSongOffset + carOffset).coerceIn(-10_000L, 10_000L)
        return (rawPosMs + effectiveOffset).coerceAtLeast(0L)
    }

    private fun resolveNotificationAdjustedLyricPositionMs(rawPosMs: Long): Long {
        val effectiveOffset = if (PlaybackCoordinator.onTogglePlayDelegate != null) {
            SystemLyricBridge.lyricOffsetMsSnapshot
        } else {
            SystemLyricBridge.computePersistedBackgroundEffectiveOffset(applicationContext).second
        }
        return (rawPosMs + effectiveOffset).coerceAtLeast(0L)
    }

    private fun resolveAdjustedLyricPositionMs(rawPosMs: Long, mode: LiveLyricMetadataMode): Long {
        return when (mode) {
            LiveLyricMetadataMode.CAR_BLUETOOTH_AVRCP -> resolveCarAdjustedLyricPositionMs(rawPosMs)
            LiveLyricMetadataMode.NOTIFICATION_CARD -> resolveNotificationAdjustedLyricPositionMs(rawPosMs)
            LiveLyricMetadataMode.NONE -> rawPosMs.coerceAtLeast(0L)
        }
    }

    private fun buildCurrentLiveLyricSnapshot(baseMeta: MediaMetadata): CarAvrcpMetadataSnapshot {
        val p = player
        val mode = resolveCurrentLiveLyricMode()
        val isPlayingNow = p?.isPlaying == true
        val activeMediaId = p?.currentMediaItem?.mediaId.orEmpty()
        val bridgeSong = SystemLyricBridge.currentSongSnapshot
        val matchedBridgeSong = bridgeSong?.takeIf { activeMediaId.isBlank() || it.id == activeMediaId }
        val resolvedSong = matchedBridgeSong
            ?: buildFallbackSongFromMediaItem(p?.currentMediaItem, p?.duration?.takeIf { it > 0L } ?: 0L)
        val lyricData = if (matchedBridgeSong != null) {
            SystemLyricBridge.currentLyricSnapshot
        } else {
            com.concept.music.data.model.LyricData.Empty
        }
        val fallbackTitle = baseMeta.title?.toString()?.takeIf { it.isNotBlank() }
            ?: baseMeta.displayTitle?.toString()?.takeIf { it.isNotBlank() }
            ?: "微风音乐"
        val fallbackArtist = baseMeta.artist?.toString()?.takeIf { it.isNotBlank() }
            ?: baseMeta.subtitle?.toString()?.takeIf { it.isNotBlank() }
            ?: "未知歌手"
        if (resolvedSong == null || mode == LiveLyricMetadataMode.NONE) {
            return CarAvrcpMetadataSnapshot(
                avrTitle = fallbackTitle,
                avrArtist = fallbackArtist,
                notificationTitle = fallbackTitle,
                notificationArtist = fallbackArtist
            )
        }
        val adjustedPos = resolveAdjustedLyricPositionMs(p?.currentPosition ?: 0L, mode)
        return when (mode) {
            LiveLyricMetadataMode.CAR_BLUETOOTH_AVRCP -> {
                val carState = CarSessionManager.state.value
                CarAvrcpLyricFormatter.formatMetadataSnapshot(
                    song = resolvedSong,
                    lyricData = lyricData,
                    adjustedPositionMs = adjustedPos,
                    enableCarLyric = isPlayingNow,
                    interludeStyle = carState.carInterludeStyle,
                    showLyricInNotification = !CarSessionManager.isStandaloneCarFlavor()
                )
            }
            LiveLyricMetadataMode.NOTIFICATION_CARD -> {
                CarAvrcpLyricFormatter.formatNotificationCardSnapshot(
                    song = resolvedSong,
                    lyricData = lyricData,
                    adjustedPositionMs = adjustedPos,
                    // 播放中息屏仅停 ticker 省电，不再把歌词强改回歌名，避免亮屏首帧先显歌名再闪切歌词；
                    // 暂停（isPlayingNow == false）时依然平滑回显原歌名与原歌手。
                    isPlaying = isPlayingNow,
                    fallbackTitle = fallbackTitle,
                    fallbackArtist = fallbackArtist
                )
            }
            LiveLyricMetadataMode.NONE -> CarAvrcpMetadataSnapshot(
                avrTitle = fallbackTitle,
                avrArtist = fallbackArtist,
                notificationTitle = fallbackTitle,
                notificationArtist = fallbackArtist
            )
        }
    }

    private val carAvrcpLyricRunnable = object : Runnable {
        override fun run() {
            val p = player ?: return
            val mode = resolveCurrentLiveLyricMode()
            if (!shouldRunLiveLyricTicker(p.isPlaying, mode, isScreenInteractive)) return
            val retryThrottleDelayMs = carForwardingPlayer?.pushAvrcpMetadataIfChanged(force = false) ?: 0L
            val activeMediaId = p.currentMediaItem?.mediaId.orEmpty()
            val bridgeSong = SystemLyricBridge.currentSongSnapshot
            val lyricData = if (bridgeSong != null && (activeMediaId.isBlank() || bridgeSong.id == activeMediaId)) {
                SystemLyricBridge.currentLyricSnapshot
            } else {
                com.concept.music.data.model.LyricData.Empty
            }
            val adjustedPos = resolveAdjustedLyricPositionMs(p.currentPosition, mode)
            val boundaryDelayMs = CarAvrcpLyricFormatter.computeNextWakeupDelayMs(
                lyricData = lyricData,
                adjustedPositionMs = adjustedPos,
                playbackSpeed = p.playbackParameters.speed
            )
            val delayMs = when {
                retryThrottleDelayMs > 0L && boundaryDelayMs > 0L -> minOf(retryThrottleDelayMs, boundaryDelayMs)
                retryThrottleDelayMs > 0L -> retryThrottleDelayMs
                boundaryDelayMs > 0L -> boundaryDelayMs
                else -> -1L
            }
            if (delayMs > 0L) {
                mainHandler?.postDelayed(this, delayMs)
            }
        }
    }

    internal fun refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush: Boolean = false) {
        ensureScreenStateReceiverRegistered()
        val h = mainHandler
        h?.removeCallbacks(carAvrcpLyricRunnable)
        refreshWidgetLyricTicker()
        val p = player
        val mode = resolveCurrentLiveLyricMode()
        // 非车机模式下手机黑屏期间不执行无意义的周期推送，锁屏亮屏时立即补推当前歌词行
        val suppressWhileScreenOff = mode == LiveLyricMetadataMode.NOTIFICATION_CARD &&
            !isScreenInteractive &&
            p?.isPlaying == true
        val retryThrottleDelayMs = if (suppressWhileScreenOff) {
            0L
        } else {
            carForwardingPlayer?.pushAvrcpMetadataIfChanged(force = forceImmediatePush) ?: 0L
        }
        if (p != null && shouldRunLiveLyricTicker(p.isPlaying, mode, isScreenInteractive)) {
            val activeMediaId = p.currentMediaItem?.mediaId.orEmpty()
            val bridgeSong = SystemLyricBridge.currentSongSnapshot
            val lyricData = if (bridgeSong != null && (activeMediaId.isBlank() || bridgeSong.id == activeMediaId)) {
                SystemLyricBridge.currentLyricSnapshot
            } else {
                com.concept.music.data.model.LyricData.Empty
            }
            val adjustedPos = resolveAdjustedLyricPositionMs(p.currentPosition, mode)
            val boundaryDelayMs = CarAvrcpLyricFormatter.computeNextWakeupDelayMs(
                lyricData = lyricData,
                adjustedPositionMs = adjustedPos,
                playbackSpeed = p.playbackParameters.speed
            )
            val delayMs = when {
                retryThrottleDelayMs > 0L && boundaryDelayMs > 0L -> minOf(retryThrottleDelayMs, boundaryDelayMs)
                retryThrottleDelayMs > 0L -> retryThrottleDelayMs
                boundaryDelayMs > 0L -> boundaryDelayMs
                else -> -1L
            }
            if (delayMs > 0L) {
                h?.postDelayed(carAvrcpLyricRunnable, delayMs)
            }
        }
    }

    private fun stopCarAvrcpLyricTicker() {
        mainHandler?.removeCallbacks(carAvrcpLyricRunnable)
    }

    private var screenStateReceiverRegistered = false
    private var displayWakeListenerRegistered = false
    private var lastDisplayWakeState: Int = android.view.Display.STATE_UNKNOWN
    private var screenWakeLyricConfirmRunnable: Runnable? = null
    private var lastNotificationStructuralSig: String? = null
    @Volatile
    private var forceNextNotificationUpdate: Boolean = false

    private fun handleScreenBecameInteractive() {
        val wasInteractive = isScreenInteractive
        isScreenInteractive = true
        syncDynamicAudioOffloadInternal(allowDeferredExitOnScreenOn = true)
        SystemLyricBridge.onScreenInteractiveStateChanged(true)
        ServiceSleepTimerController.wakeUpForVisibleSync()
        if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
            FocusPodManager.wakeUpForVisibleSync()
        }
        val playingNow = player?.isPlaying == true
        if (playingNow && SystemLyricBridge.state.value.floatingCapsuleEnabled) {
            startBackgroundDesktopLyricProgressTicker()
        }
        if (!wasInteractive) {
            com.concept.music.widget.BreezeWidgetManager.onScreenInteractiveResumed(applicationContext)
            refreshWidgetLyricTicker()
        }
        // 点亮锁屏瞬间仅在歌词内容实际变化时补推当前句（避免无条件 force=true 触发二次重绘与跑马灯复位）；
        // 并在 350ms 后做轻量非强制校验，兜底锁屏媒体卡片晚于 Display.STATE_ON / ACTION_SCREEN_ON 挂载的场景。
        refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = false)
        screenWakeLyricConfirmRunnable?.let { mainHandler?.removeCallbacks(it) }
        if (playingNow) {
            val confirmTask = Runnable {
                screenWakeLyricConfirmRunnable = null
                if (isScreenInteractive && player?.isPlaying == true) {
                    refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = false)
                }
            }
            screenWakeLyricConfirmRunnable = confirmTask
            mainHandler?.postDelayed(confirmTask, 350L)
        } else {
            screenWakeLyricConfirmRunnable = null
        }
    }

    private val displayWakeListener = object : android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != android.view.Display.DEFAULT_DISPLAY) return
            val dm = getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager ?: return
            val state = runCatching { dm.getDisplay(displayId)?.state }.getOrNull() ?: return
            val prev = lastDisplayWakeState
            lastDisplayWakeState = state
            if (state == android.view.Display.STATE_ON && prev != android.view.Display.STATE_ON && !isScreenInteractive) {
                handleScreenBecameInteractive()
            }
        }
    }

    private val screenStateReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    lastDisplayWakeState = android.view.Display.STATE_OFF
                    screenWakeLyricConfirmRunnable?.let { mainHandler?.removeCallbacks(it) }
                    screenWakeLyricConfirmRunnable = null
                    SystemLyricBridge.onScreenInteractiveStateChanged(false)
                    // 手机熄屏锁屏后立即停止后台桌面歌词与小组件精确换行调度，消除熄屏待机耗电
                    stopBackgroundDesktopLyricProgressTicker()
                    stopWidgetLyricTicker()
                    // 若仅通知卡片歌词激活（非车载蓝牙激活），黑屏立即停止 ticker 零唤醒省电；
                    // 保留当前歌词行不强行写回歌名，避免再次亮屏时先显歌名再快速闪切。
                    if (resolveCurrentLiveLyricMode() != LiveLyricMetadataMode.CAR_BLUETOOTH_AVRCP) {
                        stopCarAvrcpLyricTicker()
                    }
                    syncDynamicAudioOffloadInternal(allowDeferredExitOnScreenOn = false)
                }
                Intent.ACTION_SCREEN_ON -> {
                    lastDisplayWakeState = android.view.Display.STATE_ON
                    handleScreenBecameInteractive()
                }
                Intent.ACTION_USER_PRESENT -> {
                    isScreenInteractive = true
                    SystemLyricBridge.onScreenInteractiveStateChanged(true)
                    if (player?.isPlaying == true) {
                        refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = false)
                    }
                }
            }
        }
    }

    private fun ensureScreenStateReceiverRegistered() {
        if (screenStateReceiverRegistered) return
        isScreenInteractive = runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            pm?.isInteractive ?: true
        }.getOrDefault(true)
        SystemLyricBridge.onScreenInteractiveStateChanged(isScreenInteractive)
        runCatching {
            val filter = android.content.IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            androidx.core.content.ContextCompat.registerReceiver(
                this,
                screenStateReceiver,
                filter,
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
            screenStateReceiverRegistered = true
            SystemLyricBridge.setExternalScreenMonitorActive(applicationContext, true)
        }
        if (!displayWakeListenerRegistered) {
            runCatching {
                val dm = getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager
                if (dm != null) {
                    lastDisplayWakeState = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.state
                        ?: android.view.Display.STATE_UNKNOWN
                    dm.registerDisplayListener(displayWakeListener, mainHandler)
                    displayWakeListenerRegistered = true
                }
            }
        }
    }

    private val bgLyricProgressRunnable = object : Runnable {
        override fun run() {
            val p = player ?: return
            // ViewModel 存活挂载时已由 progressJob（120ms 前台 / 200ms 后台）推送桌面歌词进度，避免双路叠加唤醒
            if (PlaybackCoordinator.onTogglePlayDelegate != null) return
            if (p.isPlaying &&
                SystemLyricBridge.state.value.floatingCapsuleEnabled &&
                SystemLyricBridge.isScreenInteractive(applicationContext)
            ) {
                SystemLyricBridge.syncProgressFromService(p.currentPosition, true)
                mainHandler?.postDelayed(this, 160L)
            }
        }
    }

    private fun startBackgroundDesktopLyricProgressTicker() {
        ensureScreenStateReceiverRegistered()
        val h = mainHandler ?: return
        h.removeCallbacks(bgLyricProgressRunnable)
        if (PlaybackCoordinator.onTogglePlayDelegate != null) return
        if (player?.isPlaying == true &&
            SystemLyricBridge.state.value.floatingCapsuleEnabled &&
            SystemLyricBridge.isScreenInteractive(applicationContext)
        ) {
            h.post(bgLyricProgressRunnable)
        }
    }

    private fun stopBackgroundDesktopLyricProgressTicker() {
        mainHandler?.removeCallbacks(bgLyricProgressRunnable)
    }

    /**
     * 桌面小组件精准歌词换行低功耗调度器：
     * - 仅在播放中 + 亮屏 + 桌面存在开启歌词的小组件（4×4 / 4×2 / 4×1）时运行；
     * - 精确计算至下一句歌词 startTimeMs 的剩余毫秒数休眠唤醒（零轮询空转），
     *   配合 ViewFlipper + partiallyUpdateAppWidget 实现后台同样跟手丝滑的 4×4 歌词滚动。
     */
    private val widgetLyricTickRunnable = object : Runnable {
        override fun run() {
            val p = player ?: return
            if (!p.isPlaying || !SystemLyricBridge.isScreenInteractive(applicationContext)) return
            if (!com.concept.music.widget.BreezeWidgetManager.hasActiveLyricWidget(applicationContext)) return

            val lyric = SystemLyricBridge.currentLyricSnapshot
            val song = SystemLyricBridge.currentSongSnapshot
            if (lyric.lines.isEmpty() || song == null) return

            val rawPos = p.currentPosition.coerceAtLeast(0L)
            val adjustedPos = (rawPos + SystemLyricBridge.lyricOffsetMsSnapshot).coerceAtLeast(0L)
            val idx = lyric.getLineIndexAt(adjustedPos)
            if (idx >= 0) {
                val line = lyric.lines.getOrNull(idx)
                SystemLyricBridge.onLyricLineUpdated(
                    context = applicationContext,
                    song = song,
                    lineIndex = idx,
                    line = line,
                    isPlaying = true
                )
            }

            val nextLine = lyric.lines.getOrNull(idx + 1) ?: return
            val speed = p.playbackParameters.speed.coerceIn(0.5f, 2.0f)
            val remainRawMs = (nextLine.startTimeMs - adjustedPos).coerceAtLeast(0L)
            val nextDelayMs = ((remainRawMs / speed).toLong() + 18L).coerceIn(45L, 15_000L)
            mainHandler?.postDelayed(this, nextDelayMs)
        }
    }

    internal fun refreshWidgetLyricTicker() {
        if (com.concept.music.BuildConfig.IS_CAR_FLAVOR) return
        ensureScreenStateReceiverRegistered()
        val h = mainHandler ?: return
        h.removeCallbacks(widgetLyricTickRunnable)
        val p = player ?: return
        if (!p.isPlaying || !SystemLyricBridge.isScreenInteractive(applicationContext)) return
        if (!com.concept.music.widget.BreezeWidgetManager.hasActiveLyricWidget(applicationContext)) return
        h.post(widgetLyricTickRunnable)
    }

    private fun stopWidgetLyricTicker() {
        mainHandler?.removeCallbacks(widgetLyricTickRunnable)
    }

    private fun buildFallbackSongFromMediaItem(
        item: androidx.media3.common.MediaItem?,
        durationMs: Long
    ): com.concept.music.data.model.Song? {
        val id = item?.mediaId?.takeIf { it.isNotBlank() } ?: return null
        val meta = item.mediaMetadata
        val title = meta.title?.toString()?.trim().orEmpty()
        val artist = meta.artist?.toString()?.trim().orEmpty()
        if (title.isBlank() && artist.isBlank()) return null
        return com.concept.music.data.model.Song(
            id = id,
            title = title,
            artist = artist,
            album = meta.albumTitle?.toString()?.trim().orEmpty(),
            coverUrl = meta.artworkUri?.toString().orEmpty(),
            durationMs = durationMs.coerceAtLeast(0L)
        )
    }

    /**
     * 低功耗本机听歌统计检查点定时器：
     * - 仅在真正播放出声时按需调度（达标前按剩余门槛精确唤醒 <= 10s，达标后每 30s 轻量回补时长）；
     * - 暂停/停止时彻底取消（零唤醒）；息屏播放期间持续运行，确保息屏与后台听歌零漏记。
     */
    private val listenStatsTickRunnable = object : Runnable {
        override fun run() {
            if (com.concept.music.BuildConfig.IS_CAR_FLAVOR) return
            val p = player ?: return
            if (!p.isPlaying) return
            val nextDelayMs = ListenStatsCoordinator.onPeriodicTick(
                mediaId = p.currentMediaItem?.mediaId,
                durationMs = p.duration.takeIf { it > 0L } ?: 0L,
                speed = p.playbackParameters.speed
            )
            if (nextDelayMs > 0L && p.isPlaying) {
                mainHandler?.postDelayed(this, nextDelayMs)
            }
        }
    }

    private fun scheduleListenStatsTick() {
        if (com.concept.music.BuildConfig.IS_CAR_FLAVOR) return
        val h = mainHandler ?: return
        h.removeCallbacks(listenStatsTickRunnable)
        val p = player ?: return
        if (!p.isPlaying) return
        val nextDelayMs = ListenStatsCoordinator.computeNextTickDelayMs()
        if (nextDelayMs > 0L) {
            h.postDelayed(listenStatsTickRunnable, nextDelayMs)
        }
    }

    private fun stopListenStatsTick() {
        mainHandler?.removeCallbacks(listenStatsTickRunnable)
    }

    @OptIn(UnstableApi::class)
    internal fun refreshMediaSessionCustomLayoutInternal() {
        val session = mediaSession ?: return
        val lyricSt = SystemLyricBridge.state.value
        val notifPerm = AppPermissionManager.isPermissionEnabled(AppPermissionType.NOTIFICATION_MEDIA)
        val favSnap = PlaybackCoordinator.currentSongFavoriteSnapshot
        val verifiedIds = session.connectedControllers
            .asSequence()
            .filter { isVerifiedSystemOrSelfController(it) }
            .map { "${it.packageName}:${it.uid}:${it.controllerVersion}" }
            .sorted()
            .joinToString(",")
        val isEn = com.concept.music.util.AppLanguageManager.isEnglishUiNow
        val sig = "$favSnap|${lyricSt.floatingCapsuleEnabled}|${lyricSt.floatingCapsuleLocked}|$notifPerm|$isEn|$verifiedIds"
        if (sig == lastAppliedCustomLayoutSig) {
            return
        }
        lastAppliedCustomLayoutSig = sig
        val buttons = buildNotificationCustomLayout(
            isFavorite = favSnap,
            lyricEnabled = lyricSt.floatingCapsuleEnabled,
            lyricLocked = lyricSt.floatingCapsuleLocked
        )
        runCatching {
            // Media3 setCustomLayout(buttons) 内部已向所有已连接控制器及 LegacyStub 广播，移除逐控制器重复下发避免双发 PlaybackStateCompat
            session.setCustomLayout(buttons)
            forceNextNotificationUpdate = true
            onUpdateNotification(session, player?.isPlaying == true)
        }
    }

    private fun buildFgsBootstrapNotification(): Notification {
        ensureMediaNotificationChannel()
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val locCtx = com.concept.music.util.AppLanguageManager.localizedContext(this)
        return NotificationCompat.Builder(this, MEDIA_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_breeze_small)
            .setContentTitle(locCtx.getString(R.string.app_name))
            .setContentText(locCtx.getString(R.string.media_notification_channel_name))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
    }

    private fun promoteToForegroundForBootstrap(): Boolean {
        ensureMediaNotificationChannel()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        return try {
            ServiceCompat.startForeground(
                this,
                MEDIA_NOTIFICATION_ID,
                buildFgsBootstrapNotification(),
                fgsType
            )
            isForegroundNotificationActive = true
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalStateException) {
            // 覆盖 Android 12+ ForegroundServiceStartNotAllowedException，避免 API 26~30 类加载校验异常
            false
        } catch (_: Throwable) {
            false
        }
    }

    private fun isPlayerActivelyPlayingOrBuffering(): Boolean {
        val p = player ?: return false
        return p.isPlaying ||
            (p.playWhenReady && (p.playbackState == Player.STATE_BUFFERING || p.playbackState == Player.STATE_READY))
    }

    private fun cancelFgsBootstrapTimeout() {
        fgsBootstrapTimeoutRunnable?.let { mainHandler?.removeCallbacks(it) }
        fgsBootstrapTimeoutRunnable = null
    }

    private fun stopBootstrapForegroundAndSelfIfIdle(startId: Int? = null) {
        cancelFgsBootstrapTimeout()
        if (isPlayerActivelyPlayingOrBuffering()) return
        if (isForegroundNotificationActive) {
            runCatching {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            }
            isForegroundNotificationActive = false
        }
        runCatching {
            if (startId != null) stopSelf(startId) else stopSelf()
        }
    }

    private fun scheduleFgsBootstrapTimeout(startId: Int) {
        cancelFgsBootstrapTimeout()
        if (isPlayerActivelyPlayingOrBuffering()) return
        val watchdog = Runnable {
            fgsBootstrapTimeoutRunnable = null
            if (!isPlayerActivelyPlayingOrBuffering()) {
                stopBootstrapForegroundAndSelfIfIdle(startId)
            }
        }
        fgsBootstrapTimeoutRunnable = watchdog
        val h = mainHandler
        if (h != null) {
            h.postDelayed(watchdog, FGS_BOOTSTRAP_IDLE_TIMEOUT_MS)
        } else {
            watchdog.run()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android 8~15 FGS 5 秒契约兜底：只要以 startForegroundService 拉起且尚未挂载前台通知，
        // 必须在最早阶段立即挂载前台通知（即便后续验权失败或 player 为空），杜绝 ForegroundServiceDidNotStartInTimeException
        val startedAsFgs = runCatching {
            intent?.getBooleanExtra(EXTRA_STARTED_AS_FGS, false) == true
        }.getOrDefault(false)
        var promotedBootstrapFgs = false
        if (startedAsFgs && !isForegroundNotificationActive) {
            promotedBootstrapFgs = promoteToForegroundForBootstrap()
        }

        val action = runCatching { intent?.action }.getOrNull()
        // 仅本应用内部签发了私有 IPC 令牌的 ACTION_MEDIA_BUTTON 可直走快捷分支；外部系统蓝牙/线控统一经 super.onStartCommand 交由 MediaSession.Callback 验权处理
        if (action == Intent.ACTION_MEDIA_BUTTON &&
            com.concept.music.util.SecurityGuards.verifyInternalIntent(applicationContext, intent)
        ) {
            val keyEvent = extractMediaKeyEvent(intent)
            if (keyEvent != null && handleHeadsetKeyEvent(applicationContext, keyEvent)) {
                if (startedAsFgs || promotedBootstrapFgs) {
                    scheduleFgsBootstrapTimeout(startId)
                }
                return if (isPlayerActivelyPlayingOrBuffering()) START_STICKY else START_NOT_STICKY
            }
        }
        val res = runCatching { super.onStartCommand(intent, flags, startId) }.getOrDefault(START_NOT_STICKY)
        if (action in setOf(
                ConceptMusicWidgetUpdater.ACTION_WIDGET_TOGGLE_PLAY,
                ConceptMusicWidgetUpdater.ACTION_WIDGET_NEXT,
                ConceptMusicWidgetUpdater.ACTION_WIDGET_PREV,
                ConceptMusicWidgetUpdater.ACTION_WIDGET_TOGGLE_FAVORITE,
                ConceptMusicWidgetUpdater.ACTION_WIDGET_CYCLE_PLAY_MODE,
                ACTION_CUSTOM_TOGGLE_FAVORITE,
                ACTION_CUSTOM_DESKTOP_LYRIC_OR_UNLOCK,
                ACTION_CUSTOM_TOGGLE_DESKTOP_LYRIC,
                ACTION_CUSTOM_TOGGLE_DESKTOP_LYRIC_LOCK,
                ACTION_CAR_BOOT_AUTO_RESUME
            )
        ) {
            // PlaybackService 为 exported="true"，自定义内部控制 Action 必须校验本应用私有 IPC 能力令牌防外部应用伪造调用
            if (!com.concept.music.util.SecurityGuards.verifyInternalIntent(applicationContext, intent)) {
                if (startedAsFgs || promotedBootstrapFgs) {
                    stopBootstrapForegroundAndSelfIfIdle(startId)
                }
                return if (isPlayerActivelyPlayingOrBuffering()) res else START_NOT_STICKY
            }
            var expectsAsyncPlayback = false
            when (action) {
                ConceptMusicWidgetUpdater.ACTION_WIDGET_TOGGLE_PLAY -> {
                    expectsAsyncPlayback = PlaybackCoordinator.handleTogglePlay(applicationContext, player)
                }
                ConceptMusicWidgetUpdater.ACTION_WIDGET_NEXT -> {
                    expectsAsyncPlayback = PlaybackCoordinator.handleSkipToNext(applicationContext, player)
                }
                ConceptMusicWidgetUpdater.ACTION_WIDGET_PREV -> {
                    expectsAsyncPlayback = PlaybackCoordinator.handleSkipToPrevious(applicationContext, player)
                }
                ConceptMusicWidgetUpdater.ACTION_WIDGET_TOGGLE_FAVORITE,
                ACTION_CUSTOM_TOGGLE_FAVORITE -> {
                    PlaybackCoordinator.handleToggleFavoriteFromMediaControl(applicationContext)
                }
                ConceptMusicWidgetUpdater.ACTION_WIDGET_CYCLE_PLAY_MODE -> {
                    PlaybackCoordinator.handleCyclePlayModeFromWidget(applicationContext, player)
                }
                ACTION_CUSTOM_DESKTOP_LYRIC_OR_UNLOCK -> {
                    SystemLyricBridge.handleNotificationDesktopLyricOrUnlock(applicationContext)
                    refreshMediaSessionCustomLayoutInternal()
                }
                ACTION_CUSTOM_TOGGLE_DESKTOP_LYRIC -> {
                    SystemLyricBridge.handleNotificationToggleDesktopLyric(applicationContext)
                    refreshMediaSessionCustomLayoutInternal()
                }
                ACTION_CUSTOM_TOGGLE_DESKTOP_LYRIC_LOCK -> {
                    SystemLyricBridge.handleNotificationToggleLock(applicationContext)
                    refreshMediaSessionCustomLayoutInternal()
                }
                ACTION_CAR_BOOT_AUTO_RESUME -> {
                    expectsAsyncPlayback = true
                    // 若由 Android 8~13 的 startForegroundService 拉起，立即同步媒体前台通知以满足 5 秒 FGS 契约，避免隧道/弱网启动触发 RemoteServiceException
                    mediaSession?.let { activeSession ->
                        runCatching { onUpdateNotification(activeSession, true) }
                    }
                    // 车机点火开机后预留 2.2s 等待车载功放与 4G 模块就绪再恢复续播；若无持久化队列则干净退场
                    carBootResumeRunnable?.let { mainHandler?.removeCallbacks(it) }
                    val resumeTask = Runnable {
                        carBootResumeRunnable = null
                        val p = player
                        if (p == null) {
                            stopBootstrapForegroundAndSelfIfIdle(startId)
                            return@Runnable
                        }
                        if (!p.isPlaying) {
                            val started = PlaybackCoordinator.handleResumeOnHeadsetConnected(applicationContext, p)
                            if (!started && !p.isPlaying && !p.playWhenReady) {
                                stopBootstrapForegroundAndSelfIfIdle(startId)
                            }
                        }
                    }
                    carBootResumeRunnable = resumeTask
                    val h = mainHandler
                    if (h != null) {
                        h.postDelayed(resumeTask, 2_200L)
                    } else {
                        resumeTask.run()
                    }
                }
            }
            if (startedAsFgs || promotedBootstrapFgs) {
                if (expectsAsyncPlayback) {
                    scheduleFgsBootstrapTimeout(startId)
                } else {
                    stopBootstrapForegroundAndSelfIfIdle(startId)
                }
            }
        } else if (startedAsFgs || promotedBootstrapFgs) {
            // 未识别或空 Action 以 FGS 拉起时，若当前非活跃播放态则安全退场，避免残留空前台通知
            if (!isPlayerActivelyPlayingOrBuffering()) {
                stopBootstrapForegroundAndSelfIfIdle(startId)
            }
        }
        return if (isPlayerActivelyPlayingOrBuffering()) res else START_NOT_STICKY
    }

    @OptIn(UnstableApi::class)
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val p = player
        val keepForeground = startInForegroundRequired ||
            p?.isPlaying == true ||
            (p?.playWhenReady == true &&
                (p.playbackState == Player.STATE_BUFFERING || p.playbackState == Player.STATE_READY))
        // Android 13+ (API 33+) 流体云与锁屏媒体卡片直接消费 MediaSession.setMetadata。
        // 纯歌词换行时若结构字段（曲目/播停/状态/收藏/桌面歌词/封面/权限）未变，跳过重复 notify(1001)，
        // 避免 ColorOS 16 SystemUI 每句歌词触发 ~285ms 两次 add player 重绑定导致动画抽动与跑马灯复位。
        val lyricSt = SystemLyricBridge.state.value
        val curItem = p?.currentMediaItem
        val structuralSig = buildString {
            append(curItem?.mediaId.orEmpty()).append('|')
            append(p?.isPlaying == true).append('|')
            append(p?.playbackState ?: Player.STATE_IDLE).append('|')
            append(keepForeground).append('|')
            append(PlaybackCoordinator.currentSongFavoriteSnapshot).append('|')
            append(lyricSt.floatingCapsuleEnabled).append('|')
            append(lyricSt.floatingCapsuleLocked).append('|')
            append(curItem?.mediaMetadata?.artworkUri?.toString().orEmpty())
        }
        val lastLyricTickMs = carForwardingPlayer?.lastLyricOnlyPushElapsedMs ?: 0L
        val sinceLyricTickMs = if (lastLyricTickMs > 0L) (safeServiceElapsedRealtime() - lastLyricTickMs) else Long.MAX_VALUE
        // 注意：Media3 在播放中 (isPlaying==true) 每次回调 onUpdateNotification 时 startInForegroundRequired 均为 true；
        // 当服务已处于前台 (isForegroundNotificationActive==true) 且 structuralSig（含 keepForeground/播停/曲目/收藏/封面）未变，
        // 仅因纯歌词 tick 触发时安全跳过重复 super.onUpdateNotification，彻底消除 ColorOS 16 每句 ~272ms 双次 OplusMediaDataLoaded！
        val skipRedundantLyricNotify = Build.VERSION.SDK_INT >= 33 &&
            isForegroundNotificationActive &&
            keepForeground &&
            !forceNextNotificationUpdate &&
            structuralSig == lastNotificationStructuralSig &&
            sinceLyricTickMs in 0L..900L
        if (skipRedundantLyricNotify) {
            return
        }
        forceNextNotificationUpdate = false
        lastNotificationStructuralSig = structuralSig
        runCatching {
            super.onUpdateNotification(session, keepForeground)
            isForegroundNotificationActive = keepForeground
            if (keepForeground && isPlayerActivelyPlayingOrBuffering()) {
                cancelFgsBootstrapTimeout()
            }
        }
    }

    /** 退出停服前暂停会话播放器并主动 stop() 促使 CacheDataSink 优雅提交已缓冲音频分片。 */
    private fun pauseAllPlayersAndStopSelf() {
        val p = player
        runCatching {
            mediaSession?.player?.playWhenReady = false
            p?.pause()
            p?.stop()
        }
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        pauseAllPlayersAndStopSelf()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaSession
    }

    override fun onDestroy() {
        PlaybackCoordinator.cancelBackgroundResolve()
        carBootResumeRunnable?.let { mainHandler?.removeCallbacks(it) }
        carBootResumeRunnable = null
        cancelFgsBootstrapTimeout()
        isForegroundNotificationActive = false
        bgAutoAdvanceRunnable?.let { mainHandler?.removeCallbacks(it) }
        bgAutoAdvanceRunnable = null
        carNetworkRetryRunnable?.let { mainHandler?.removeCallbacks(it) }
        carNetworkRetryRunnable = null
        carNetworkRetryCount = 0
        bgRecoveryAttemptedMediaId = null
        bgRecoveryAttemptCount = 0
        bgConsecutiveErrorSkips = 0
        stopCarAvrcpLyricTicker()
        screenWakeLyricConfirmRunnable?.let { mainHandler?.removeCallbacks(it) }
        screenWakeLyricConfirmRunnable = null
        stopBackgroundDesktopLyricProgressTicker()
        stopWidgetLyricTicker()
        stopListenStatsTick()
        if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
            runCatching { AmbientSoundManager.onMusicPlayStateChanged(false) }
            ListenStatsCoordinator.onServiceDestroyed()
        }
        if (displayWakeListenerRegistered) {
            runCatching {
                val dm = getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager
                dm?.unregisterDisplayListener(displayWakeListener)
            }
            displayWakeListenerRegistered = false
        }
        if (screenStateReceiverRegistered) {
            runCatching { unregisterReceiver(screenStateReceiver) }
            screenStateReceiverRegistered = false
            SystemLyricBridge.setExternalScreenMonitorActive(applicationContext, false)
        }
        lastNotificationStructuralSig = null
        forceNextNotificationUpdate = false
        lastAppliedCustomLayoutSig = null
        offloadEnterDebounceRunnable?.let { mainHandler?.removeCallbacks(it) }
        offloadEnterDebounceRunnable = null
        AudioEffectManager.onDspBypassStateChanged = null
        AudioRhythmTelemetry.onTelemetryActiveChanged = null
        if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
            UsbExclusiveAudioManager.onRoutingStateChanged = null
            UsbExclusiveAudioManager.releaseAndClear(applicationContext)
        }
        SystemLyricBridge.onDesktopLyricNotificationStateChanged = null
        val staleCarControllers = verifiedCarControllers.toList()
        verifiedCarControllers.clear()
        staleCarControllers.forEach { ctrl ->
            CarSessionManager.onProjectionControllerDisconnected(applicationContext, ctrl.packageName)
        }
        CarSessionManager.onCarModeChangedCallback = null
        CarSessionManager.onTriggerCarAutoPlayCallback = null
        headsetButtonController.reset()
        abandonUnifiedAudioFocusRequest()
        audioFocusDuckGain = 1.0f
        updatePlaybackActiveSignal(false)
        audioDeviceCallback?.let { cb ->
            runCatching { audioManager?.unregisterAudioDeviceCallback(cb) }
        }
        audioDeviceCallback = null
        if (activeServiceInstance === this) {
            cancelServiceSleepTimer()
            activeServiceInstance = null
        }
        AudioEffectManager.onAuxEffectChanged = null
        AudioEffectManager.releaseEffects()
        serviceIoScope.cancel()
        libraryScope.cancel()
        carForwardingPlayer = null
        runCatching { mediaSession?.release() }
        mediaSession = null
        runCatching { player?.release() }
        player = null
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            runOnMainThread {
                player?.onTrimMemory(releaseSecondaryIfIdle = true)
            }
        }
    }
}

/**
 * 复用全局 Coil 内存/磁盘缓存、OkHttp 连接池与 `publicOnlyDns` 安全策略的 Media3 封面加载器：
 * 彻底消除默认 `DataSourceBitmapLoader` 每次切歌绕过缓存二次下载通知栏封面与独立线程开销。
 */
@OptIn(UnstableApi::class)
internal class CoilMediaBitmapLoader(
    context: Context,
    private val scope: CoroutineScope
) : BitmapLoader {
    private val appCtx = context.applicationContext ?: context

    override fun supportsMimeType(mimeType: String): Boolean =
        mimeType.startsWith("image/", ignoreCase = true)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<android.graphics.Bitmap> {
        val future = SettableFuture.create<android.graphics.Bitmap>()
        val job = scope.launch {
            try {
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                var sampleSize = 1
                val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                while (maxDim > 0 && (maxDim / sampleSize) > 512) {
                    sampleSize = sampleSize shl 1
                }
                val opts = android.graphics.BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                }
                val bmp = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size, opts)
                    ?: throw IllegalArgumentException("无法解码通知栏内嵌封面")
                if (Build.VERSION.SDK_INT >= 34 && bmp.hasGainmap()) {
                    runCatching { bmp.gainmap = null }
                }
                future.set(bmp)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                future.cancel(false)
                throw ce
            } catch (t: Throwable) {
                future.setException(t)
            }
        }
        future.addListener(
            { if (future.isCancelled) job.cancel() },
            MoreExecutors.directExecutor()
        )
        return future
    }

    override fun loadBitmap(uri: android.net.Uri): ListenableFuture<android.graphics.Bitmap> {
        val future = SettableFuture.create<android.graphics.Bitmap>()
        val job = scope.launch {
            try {
                val raw = uri.toString().trim()
                val isHttp = raw.startsWith("http://", ignoreCase = true) ||
                    raw.startsWith("https://", ignoreCase = true)
                val normalizedUrl = if (isHttp) {
                    com.concept.music.ui.components.normalizeKugouThumbUrl(raw, "400").ifBlank { raw }
                } else {
                    raw
                }
                val managedLocal = if (isHttp) {
                    com.concept.music.data.repository.PlaylistCoverOverrideRepository
                        .resolveVerifiedManagedCoverFile(appCtx, normalizedUrl)
                } else null
                val requestBuilder = ImageRequest.Builder(appCtx)
                    .data(managedLocal ?: if (isHttp) normalizedUrl else uri)
                    .size(384, 384)
                    .precision(coil.size.Precision.INEXACT)
                    .allowHardware(false)
                    .crossfade(false)
                if (isHttp && managedLocal == null) {
                    requestBuilder.diskCacheKey(normalizedUrl)
                }
                val result = appCtx.imageLoader.execute(requestBuilder.build())
                val drawable = (result as? SuccessResult)?.drawable
                    ?: throw java.io.IOException("通知栏封面加载失败")
                val bitmap = (drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap?.takeIf { !it.isRecycled }
                    ?: run {
                        val w = drawable.intrinsicWidth.takeIf { it > 0 }?.coerceAtMost(384) ?: 256
                        val h = drawable.intrinsicHeight.takeIf { it > 0 }?.coerceAtMost(384) ?: 256
                        val rendered = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                        val canvas = android.graphics.Canvas(rendered)
                        drawable.setBounds(0, 0, w, h)
                        drawable.draw(canvas)
                        rendered
                    }
                if (Build.VERSION.SDK_INT >= 34 && bitmap.hasGainmap()) {
                    runCatching { bitmap.gainmap = null }
                }
                future.set(bitmap)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                future.cancel(false)
                throw ce
            } catch (t: Throwable) {
                future.setException(t)
            }
        }
        future.addListener(
            { if (future.isCancelled) job.cancel() },
            MoreExecutors.directExecutor()
        )
        return future
    }
}
