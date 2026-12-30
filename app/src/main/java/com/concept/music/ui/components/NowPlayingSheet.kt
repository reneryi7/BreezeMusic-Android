package com.concept.music.ui.components

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.OrientationEventListener
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongDetailInfo
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.SystemLyricBridge
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.SystemBarAppearanceEffect
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.rememberIsScreenActiveAndVisible
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.rememberOklabAnimatedColorState
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.viewmodel.CoverStyle
import com.concept.music.ui.viewmodel.LyricAlignment
import com.concept.music.ui.viewmodel.LyricHighlightTheme
import com.concept.music.ui.viewmodel.PlayMode
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import com.concept.music.ui.viewmodel.SavedPlayQueue
import com.concept.music.ui.viewmodel.normalizeLandscapeCoverStyle
import com.concept.music.ui.viewmodel.resolveNowPlayingActiveBackground
import androidx.compose.ui.platform.LocalConfiguration
import android.provider.Settings
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingSheet(
    song: Song?,
    isPlaying: Boolean,
    currentPositionMs: Long,
    durationMs: Long,
    playMode: PlayMode,
    currentQualityLabel: String,
    lyricData: LyricData,
    currentLyricIndex: Int,
    queue: List<Song>,
    currentIndex: Int,
    recentQueues: List<SavedPlayQueue> = emptyList(),
    activeQueueId: String = "",
    isFavorite: Boolean = false,
    coverStyle: CoverStyle = CoverStyle.VINYL,
    landscapeCoverStyle: CoverStyle = normalizeLandscapeCoverStyle(coverStyle),
    playerBackgroundStyle: PlayerBackgroundStyle = PlayerBackgroundStyle.COVER_BLUR,
    landscapeImmersiveBackgroundStyle: PlayerBackgroundStyle? = null,
    dynamicCoverAccentEnabled: Boolean = true,
    showTranslation: Boolean = false,
    showPhonetic: Boolean = false,
    lyricFontSize: Float = 24f,
    lyricTranslationScale: Float = 0.84f,
    motionOrientationPermissionEnabled: Boolean = true,
    lyricAlignment: LyricAlignment = LyricAlignment.LEFT,
    lyricWordByWord: Boolean = true,
    lyricBlurEnabled: Boolean = true,
    lyricBlurIntensity: Float = 1.0f,
    lyricLineSpacing: Float = 14f,
    lyricOffsetMs: Long = 0L,
    manualLyricOffsetMs: Long = lyricOffsetMs,
    bluetoothLyricOffsetMs: Long = 0L,
    isCarLyricCompensationActive: Boolean = false,
    lyricHighlightTheme: LyricHighlightTheme = LyricHighlightTheme.ICE_BLUE,
    lyricBackgroundDim: Float = 0.72f,
    lyricKeepScreenOn: Boolean = true,
    commentCount: Int = 0,
    songDetail: SongDetailInfo? = null,
    playbackSpeed: Float = 1.0f,
    playbackPitch: Float = 1.0f,
    linkPitchToSpeed: Boolean = false,
    sleepTimerRemainingSec: Long = 0L,
    sleepTimerSelectedPresetMinutes: Int = 0,
    sleepStopAfterCurrentSong: Boolean = false,
    sleepPendingStopAtTrackEnd: Boolean = false,
    sleepExitAppOnFinish: Boolean = false,
    climaxModeEnabled: Boolean = false,
    climaxUnlockedForCurrentSong: Boolean = false,
    accompanyModeEnabled: Boolean = false,
    onDismiss: () -> Unit,
    onDismissByGesture: () -> Unit = onDismiss,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekToLyricLine: (Int) -> Unit,
    onCyclePlayMode: () -> Unit,
    onSelectQuality: (AudioQuality) -> Unit,
    onToggleFavorite: () -> Unit = {},
    onAddToPlaylist: () -> Unit = {},
    onSelectCoverStyle: (CoverStyle) -> Unit = {},
    onSelectLandscapeCoverStyle: (CoverStyle) -> Unit = {},
    onSelectPlayerBackgroundStyle: (PlayerBackgroundStyle) -> Unit = {},
    onSelectLandscapeImmersiveBackgroundStyle: (PlayerBackgroundStyle?) -> Unit = {},
    onSetDynamicCoverAccentEnabled: (Boolean) -> Unit = {},
    onToggleTranslation: () -> Unit = {},
    onTogglePhonetic: () -> Unit = {},
    onSetLyricFontSize: (Float) -> Unit = {},
    onSetLyricTranslationScale: (Float) -> Unit = {},
    onSetLyricAlignment: (LyricAlignment) -> Unit = {},
    onSetLyricWordByWord: (Boolean) -> Unit = {},
    onSetLyricBlurEnabled: (Boolean) -> Unit = {},
    onSetLyricBlurIntensity: (Float) -> Unit = {},
    onSetLyricLineSpacing: (Float) -> Unit = {},
    onSetLyricOffsetMs: (Long) -> Unit = {},
    onSetLyricHighlightTheme: (LyricHighlightTheme) -> Unit = {},
    onSetLyricBackgroundDim: (Float) -> Unit = {},
    onSetLyricKeepScreenOn: (Boolean) -> Unit = {},
    onOpenComments: () -> Unit = {},
    onOpenViperEffectPage: (() -> Unit)? = null,
    onSetPlaybackSpeed: (Float) -> Unit = {},
    onSetPlaybackPitch: (Float) -> Unit = {},
    onSetLinkPitchToSpeed: (Boolean) -> Unit = {},
    onResetSpeedAndPitch: () -> Unit = {},
    onSetSleepTimer: (Int, Boolean) -> Unit = { _, _ -> },
    onSetSleepStopAfterCurrentSongPref: (Boolean) -> Unit = {},
    onSetSleepExitAppOnFinishPref: (Boolean) -> Unit = {},
    onCancelSleepTimer: () -> Unit = {},
    onToggleClimaxMode: () -> Unit = {},
    onUnlockFullTrack: () -> Unit = {},
    onToggleAccompanyMode: () -> Unit = {},
    onReorderQueueByMood: (String) -> String = { "" },
    onMoveQueueItem: (Int, Int) -> Unit = { _, _ -> },
    onSwitchRecentQueue: (String) -> Unit = {},
    onDeleteRecentQueue: (String) -> Unit = {},
    onOpenArtist: (Song) -> Unit = {},
    onOpenSingleArtist: ((artistName: String, resolvedArtistId: String?) -> Unit)? = null,
    onOpenAlbum: (Song) -> Unit = {},
    onPlayQueueSong: (Song) -> Unit,
    onRemoveFromQueue: (Song) -> Unit,
    onClearQueue: () -> Unit,
    onSyncCarLyricOffset: () -> Unit = {},
    useHoistedBackHandler: Boolean = false,
    onRegisterInnerBackHandler: (((() -> Boolean))?) -> Unit = {},
    onVerticalDragActiveChanged: (Boolean) -> Unit = {},
    isVisibleOnScreen: Boolean = true,
    positionProvider: () -> Long = { currentPositionMs }
) {
    if (song == null) return

    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val activity = remember(context) {
        var ctx: Context? = context
        var found: Activity? = null
        while (ctx is android.content.ContextWrapper) {
            if (ctx is Activity) {
                found = ctx
                break
            }
            ctx = ctx.baseContext
        }
        found
    }
    val view = LocalView.current
    var showLyricView by remember { mutableStateOf(false) }
    var isLandscapeMode by remember { mutableStateOf(false) }
    var isExitingLandscapeTransition by remember { mutableStateOf(false) }
    var enteredLandscapeViaSensor by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showQualityDialog by remember { mutableStateOf(false) }
    var showAudioEffectScreen by remember { mutableStateOf(false) }
    var showDetailSheet by remember { mutableStateOf(false) }
    var showLyricSettingsDialog by remember { mutableStateOf(false) }
    var showSleepTimerDialog by remember { mutableStateOf(false) }
    var showSpeedPitchDialog by remember { mutableStateOf(false) }
    var showLyricPosterDialog by remember { mutableStateOf(false) }
    var isLyricPosterDismissing by remember { mutableStateOf(false) }
    var isLyricPosterOpaqueCovered by remember { mutableStateOf(false) }
    val openLyricPoster: () -> Unit = {
        isLyricPosterDismissing = false
        isLyricPosterOpaqueCovered = false
        showLyricPosterDialog = true
    }
    var showShareSongSheet by remember { mutableStateOf(false) }
    var showDoubleTapHeart by remember { mutableStateOf(false) }
    var showMoreControlSheet by remember { mutableStateOf(false) }
    var showDownloadDialog by remember { mutableStateOf(false) }
    var showCoverPreviewDialog by remember { mutableStateOf(false) }
    var showArtistPickerDialog by remember { mutableStateOf(false) }
    LaunchedEffect(song.id) {
        showArtistPickerDialog = false
    }
    var tabletForcedRotationDeg by remember { mutableFloatStateOf(90f) }
    val adaptiveInfo = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
    val isLargeScreen = adaptiveInfo.isLargeScreenDevice
    val latestIsLargeScreen by rememberUpdatedState(isLargeScreen)

    val audioEffectState by AudioEffectManager.state.collectAsStateWithLifecycle()
    val systemLyricState by SystemLyricBridge.state.collectAsStateWithLifecycle()

    val enterLandscape: (Boolean) -> Unit = { fromSensor ->
        if (!showLyricView) {
            isExitingLandscapeTransition = false
            isLandscapeMode = true
            enteredLandscapeViaSensor = fromSensor
            if (!isLargeScreen) {
                // 手机端：请求传感器横屏方向
                runCatching { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
            } else {
                // 平板端：Android 16 (API 36, sw>=600dp) 对 requestedOrientation=LANDSCAPE 会触发上下黑边兼容小窗 (Letterboxing)，
                // 因此平板端保持 UNSPECIFIED 满屏窗口，当处于竖屏窗口时直接将全屏播放页画布旋转 90° 横向铺满全屏（图四状态），让用户像手机一样将平板横过来使用！
                runCatching { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            }
        }
    }
    val exitLandscape: () -> Unit = {
        if (isLargeScreen && configuration.orientation == Configuration.ORIENTATION_LANDSCAPE && !isLandscapeMode) {
            // 平板本身处于横屏状态时，点击左上角返回直接收起播放页回到上一界面
            onDismiss()
        } else {
            val shouldHoldUntilPortrait = !isLargeScreen &&
                configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
                configuration.screenWidthDp > configuration.screenHeightDp
            if (shouldHoldUntilPortrait) {
                isExitingLandscapeTransition = true
            }
            isLandscapeMode = false
            enteredLandscapeViaSensor = false
            if (isLargeScreen) {
                runCatching { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            } else {
                runCatching { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            }
        }
    }

    // 严格限制横屏自动触发与动态渲染范围：
    // 1. 结合外部播放页可见态 (isVisibleOnScreen)、屏幕亮屏交互与窗口可见态 (rememberIsScreenActiveAndVisible)
    //    以及内部全屏弹窗遮挡，统一生成 isPlayerRenderActive，确保不在播放页、被遮挡或熄屏时全部 0 FPS 彻底停渲；
    // 2. 横放进横屏仅在封面播放页 (!showLyricView) 且无弹窗遮挡时触发。
    var showCarQuickControlSheet by remember { mutableStateOf(false) }
    var showUsbQuickControlSheet by remember { mutableStateOf(false) }
    val playerReducedMotion = com.concept.music.ui.theme.LocalReducedMotionEnabled.current
    val lyricPosterEnterCoverDelayMs = if (playerReducedMotion) {
        LYRIC_POSTER_ENTER_OPAQUE_REDUCED_MOTION_DELAY_MS
    } else {
        LYRIC_POSTER_ENTER_OPAQUE_DELAY_MS
    }
    LaunchedEffect(showLyricPosterDialog, isLyricPosterDismissing, isLargeScreen, lyricPosterEnterCoverDelayMs) {
        if (!showLyricPosterDialog) {
            isLyricPosterDismissing = false
            isLyricPosterOpaqueCovered = false
            return@LaunchedEffect
        }
        if (isLyricPosterDismissing || isLargeScreen) {
            isLyricPosterOpaqueCovered = false
            return@LaunchedEffect
        }
        delay(lyricPosterEnterCoverDelayMs)
        if (showLyricPosterDialog && !isLyricPosterDismissing && !isLargeScreen) {
            isLyricPosterOpaqueCovered = true
        }
    }
    val isScreenActiveAndVisible = rememberIsScreenActiveAndVisible()
    val isInnerFullScreenOverlayOpen = shouldInnerOverlaySuspendPlayerRender(
        showAudioEffectScreen = showAudioEffectScreen,
        showCoverPreviewDialog = showCoverPreviewDialog,
        showLyricPosterDialog = showLyricPosterDialog,
        isLyricPosterDismissing = isLyricPosterDismissing,
        isLyricPosterOpaqueCovered = isLyricPosterOpaqueCovered,
        isLargeScreen = isLargeScreen
    )
    val isPlayerRenderActive = isVisibleOnScreen && isScreenActiveAndVisible && !isInnerFullScreenOverlayOpen
    val canSensorTriggerLandscape = isPlayerRenderActive &&
        !showLyricView &&
        !showQueueSheet &&
        !showMoreControlSheet &&
        !showCarQuickControlSheet &&
        !showUsbQuickControlSheet &&
        !showLyricSettingsDialog &&
        !showShareSongSheet &&
        motionOrientationPermissionEnabled
    val shouldListenOrientationSensor = isPlayerRenderActive &&
        (canSensorTriggerLandscape || (isLandscapeMode && enteredLandscapeViaSensor))

    val latestCanSensorTriggerLandscape by rememberUpdatedState(canSensorTriggerLandscape)
    val latestIsLandscapeMode by rememberUpdatedState(isLandscapeMode)
    val latestEnteredLandscapeViaSensor by rememberUpdatedState(enteredLandscapeViaSensor)
    val latestMotionOrientationPermissionEnabled by rememberUpdatedState(motionOrientationPermissionEnabled)
    val latestEnterLandscape by rememberUpdatedState(enterLandscape)
    val latestExitLandscape by rememberUpdatedState(exitLandscape)

    // 将系统自动旋转开关读取、ContentObserver 与硬件重力方向传感器注册错峰延后 380ms（并在 IO 线程首查 Settings.System），
    // 彻底消除点击悬浮条展开播放页首帧的 3 次主线程同步 Binder IPC 卡顿。
    var orientationSensorArmed by remember { mutableStateOf(false) }
    val systemAutoRotateRef = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    LaunchedEffect(context, shouldListenOrientationSensor) {
        if (!shouldListenOrientationSensor) {
            orientationSensorArmed = false
            return@LaunchedEffect
        }
        val appCtx = context.applicationContext ?: context
        delay(380L)
        val initialAutoRotate = withContext(Dispatchers.IO) { isSystemAutoRotateEnabled(appCtx) }
        systemAutoRotateRef.set(initialAutoRotate)
        orientationSensorArmed = true
    }

    DisposableEffect(context, shouldListenOrientationSensor, orientationSensorArmed) {
        if (!shouldListenOrientationSensor || !orientationSensorArmed) {
            return@DisposableEffect onDispose {}
        }
        val appCtx = context.applicationContext ?: context
        val rotationObserver = object : android.database.ContentObserver(
            android.os.Handler(android.os.Looper.getMainLooper())
        ) {
            override fun onChange(selfChange: Boolean) {
                systemAutoRotateRef.set(isSystemAutoRotateEnabled(appCtx))
            }
        }
        val observerRegistered = runCatching {
            appCtx.contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION),
                false,
                rotationObserver
            )
            true
        }.getOrDefault(false)
        var lastAutoRotateCheckMs = android.os.SystemClock.elapsedRealtime()
        var consecutiveHorizontalSamples = 0
        var consecutiveVerticalSamples = 0
        val orientationListener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val isHorizontalHold = orientation in 70..110 || orientation in 250..290
                val isVerticalHold = orientation in 0..20 || orientation in 340..360

                if (isHorizontalHold) {
                    consecutiveHorizontalSamples++
                    consecutiveVerticalSamples = 0
                    if (consecutiveHorizontalSamples >= 2 && !latestIsLandscapeMode && latestCanSensorTriggerLandscape) {
                        if (!observerRegistered) {
                            val nowMs = android.os.SystemClock.elapsedRealtime()
                            if (nowMs - lastAutoRotateCheckMs >= 1_200L) {
                                systemAutoRotateRef.set(isSystemAutoRotateEnabled(appCtx))
                                lastAutoRotateCheckMs = nowMs
                            }
                        }
                        if (systemAutoRotateRef.get() &&
                            hasDeviceMotionOrientationPermission(latestMotionOrientationPermissionEnabled)
                        ) {
                            consecutiveHorizontalSamples = 0
                            latestEnterLandscape(true)
                        }
                    }
                } else if (isVerticalHold) {
                    consecutiveVerticalSamples++
                    consecutiveHorizontalSamples = 0
                    if (consecutiveVerticalSamples >= 2 && latestIsLandscapeMode && latestEnteredLandscapeViaSensor) {
                        consecutiveVerticalSamples = 0
                        latestExitLandscape()
                    }
                } else {
                    consecutiveHorizontalSamples = 0
                    consecutiveVerticalSamples = 0
                }
            }
        }
        if (orientationListener.canDetectOrientation()) {
            orientationListener.enable()
        }
        onDispose {
            orientationListener.disable()
            if (observerRegistered) {
                runCatching { appCtx.contentResolver.unregisterContentObserver(rotationObserver) }
            }
        }
    }

    // 退出播放页时恢复屏幕方向：注意仅以 activity 为 Key，绝不把随旋转变化的布尔值作为 Key，
    // 彻底避免手机旋转进入横屏瞬间触发旧闭包 onDispose 把屏幕强行掰回竖屏！
    DisposableEffect(activity) {
        onDispose {
            if (!latestIsLargeScreen) {
                runCatching { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            } else {
                runCatching { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            }
            activity?.window?.let { win ->
                WindowCompat.getInsetsController(win, view).show(
                    WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars()
                )
            }
        }
    }

    val isWindowActuallyLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
        configuration.screenWidthDp > configuration.screenHeightDp
    // 手机端退出横屏时等待窗口真正转回竖屏再挂载竖屏布局（最长 360ms 超时兜底），避免竖屏标题栏先在横屏宽下实例化再骤缩导致跑马灯偏出裁剪区
    LaunchedEffect(isExitingLandscapeTransition, isWindowActuallyLandscape) {
        if (isExitingLandscapeTransition) {
            if (!isWindowActuallyLandscape) {
                isExitingLandscapeTransition = false
            } else {
                delay(360L)
                isExitingLandscapeTransition = false
            }
        }
    }
    // 平板竖屏点击「横屏播放」按钮时：将全屏画布旋转 90° 横向铺满整个屏幕（完全复刻图四状态，无任何上下黑边），把平板横过来即可沉浸使用
    val isForcedRotatedTabletLandscape = isLargeScreen && !showLyricView && isLandscapeMode && !isWindowActuallyLandscape
    val effectiveLandscape = if (adaptiveInfo.isTabletLandscapePlayer) {
        true
    } else if (isLargeScreen) {
        !showLyricView && (isWindowActuallyLandscape || isLandscapeMode)
    } else {
        !showLyricView && isWindowActuallyLandscape && (isLandscapeMode || isExitingLandscapeTransition)
    }

    // 平板强制横屏旋转状态下：跟随重力感应自动适配正反横向握持（90° / -90°），严格门控前台可见、无全屏弹窗遮挡与运动权限
    val shouldListenForcedTabletOrientation = isForcedRotatedTabletLandscape &&
        isPlayerRenderActive &&
        motionOrientationPermissionEnabled
    DisposableEffect(context, shouldListenForcedTabletOrientation) {
        if (!shouldListenForcedTabletOrientation) {
            return@DisposableEffect onDispose {}
        }
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                when (orientation) {
                    in 65..115 -> tabletForcedRotationDeg = -90f
                    in 245..295 -> tabletForcedRotationDeg = 90f
                }
            }
        }
        if (listener.canDetectOrientation()) {
            listener.enable()
        }
        onDispose {
            listener.disable()
        }
    }

    // 横屏模式下隐藏手机顶部状态栏与底部导航栏；竖屏正常展开播放页时跳过无意义的 controller.show() WMS 同步 IPC
    var didHideBarsForLandscape by remember { mutableStateOf(false) }
    DisposableEffect(effectiveLandscape, activity) {
        val window = activity?.window
        if (window != null) {
            if (effectiveLandscape) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
                didHideBarsForLandscape = true
            } else if (didHideBarsForLandscape) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.show(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
                didHideBarsForLandscape = false
            }
        }
        onDispose {}
    }

    // 全播放页（竖屏封面页 + 歌词页 + 横屏页）播放中屏幕常亮控制
    val shouldKeepScreenOnNow = shouldKeepNowPlayingScreenOn(
        isVisibleOnScreen = isVisibleOnScreen,
        lyricKeepScreenOn = lyricKeepScreenOn,
        isPlaying = isPlaying,
        hasInnerAudioEffectOverlay = isInnerFullScreenOverlayOpen
    )
    DisposableEffect(view, shouldKeepScreenOnNow) {
        view.keepScreenOn = shouldKeepScreenOnNow
        onDispose {
            view.keepScreenOn = false
        }
    }

    // 内部子面板/横屏/歌词页返回拦截器：供 MainActivity 根级 BackHandler 优先调用（规避 Android 14+ / ColorOS 嵌套 AnimatedVisibility 返回漏截，
    // 并对全量页内子弹窗/抽屉提供退场期二次返回安全兜底，避免误关整个播放页）
    val consumeInnerBackState = rememberUpdatedState<() -> Boolean> {
        when {
            showUsbQuickControlSheet -> { showUsbQuickControlSheet = false; true }
            showCarQuickControlSheet -> { showCarQuickControlSheet = false; true }
            showArtistPickerDialog -> { showArtistPickerDialog = false; true }
            showCoverPreviewDialog -> { showCoverPreviewDialog = false; true }
            showAudioEffectScreen -> { showAudioEffectScreen = false; true }
            showLyricPosterDialog -> { showLyricPosterDialog = false; true }
            showDownloadDialog -> { showDownloadDialog = false; true }
            showShareSongSheet -> { showShareSongSheet = false; true }
            showDetailSheet -> { showDetailSheet = false; true }
            showSpeedPitchDialog -> { showSpeedPitchDialog = false; true }
            showSleepTimerDialog -> { showSleepTimerDialog = false; true }
            showQualityDialog -> { showQualityDialog = false; true }
            showMoreControlSheet -> { showMoreControlSheet = false; true }
            showQueueSheet -> { showQueueSheet = false; true }
            showLyricSettingsDialog -> { showLyricSettingsDialog = false; true }
            effectiveLandscape -> { exitLandscape(); true }
            showLyricView -> { showLyricView = false; true }
            else -> false
        }
    }

    DisposableEffect(useHoistedBackHandler) {
        if (useHoistedBackHandler) {
            onRegisterInnerBackHandler { consumeInnerBackState.value() }
        }
        onDispose {
            if (useHoistedBackHandler) {
                onRegisterInnerBackHandler(null)
            }
        }
    }

    // 独立使用场景下保留局部 BackHandler；由 MainActivity 托管时统一由常驻根级 BackHandler 接管
    BackHandler(enabled = !useHoistedBackHandler) {
        if (!consumeInnerBackState.value()) {
            onDismiss()
        }
    }

    // 沉浸渐变封面模式（全屏无界上下羽化 + 独立深浅系统栏图标自适应，与动态背景互斥）
    val isImmersiveStyle = coverStyle == CoverStyle.IMMERSIVE
    val isImmersivePortraitCover = isImmersiveStyle && !showLyricView && !effectiveLandscape
    val immersiveCoverDragX = remember { Animatable(0f) }

    SystemBarAppearanceEffect(forceDarkBars = !isImmersivePortraitCover)

    val sheetDragScope = rememberCoroutineScope()
    val verticalDragAnim = remember {
        Animatable(
            initialValue = 0f,
            visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
        )
    }
    LaunchedEffect(isVisibleOnScreen) {
        if (isVisibleOnScreen) {
            verticalDragAnim.snapTo(0f)
        }
    }
    val latestOnVerticalDragActiveChanged by rememberUpdatedState(onVerticalDragActiveChanged)
    val isSheetVerticallyOffset by remember {
        derivedStateOf { verticalDragAnim.value > 0.5f }
    }
    LaunchedEffect(isSheetVerticallyOffset) {
        latestOnVerticalDragActiveChanged(isSheetVerticallyOffset)
    }
    DisposableEffect(Unit) {
        onDispose { latestOnVerticalDragActiveChanged(false) }
    }

    // 仅在当前活动舞台（竖屏或横屏独立封面样式）处于黑胶模式且播放页真正可见时驱动连续旋转相位；
    // 切至全屏歌词页、被遮挡、离页、熄屏、开启减弱动态效果、或正在滑动切歌时自动原位挂起旋转
    val effectiveLandscapeCoverStyle = normalizeLandscapeCoverStyle(landscapeCoverStyle)
    val isActiveStageVinyl = if (effectiveLandscape) {
        effectiveLandscapeCoverStyle == CoverStyle.VINYL
    } else {
        coverStyle == CoverStyle.VINYL
    }
    var isVinylSwipeActive by remember { mutableStateOf(false) }
    val rotationAnim = remember(song.id) { Animatable(0f) }
    var wasVinylPlaying by remember(song.id) { mutableStateOf(isPlaying) }
    val shouldSpinVinyl = isPlaying && isPlayerRenderActive && !playerReducedMotion && (!showLyricView || effectiveLandscape) && isActiveStageVinyl && !isVinylSwipeActive
    LaunchedEffect(shouldSpinVinyl, isPlaying, isPlayerRenderActive, playerReducedMotion, song.id, isActiveStageVinyl, isVinylSwipeActive) {
        if (isActiveStageVinyl) {
            if (shouldSpinVinyl) {
                wasVinylPlaying = true
                while (isActive) {
                    val target = rotationAnim.value + 360f
                    rotationAnim.animateTo(
                        targetValue = target,
                        animationSpec = tween(durationMillis = 20000, easing = LinearEasing)
                    )
                }
            } else if (wasVinylPlaying && !isPlaying && !isVinylSwipeActive && isPlayerRenderActive && (!showLyricView || effectiveLandscape)) {
                wasVinylPlaying = false
                // 物理摩擦惯性减速停转：
                // 播放态恒定角速度 ω0 = 360° / 20000ms = 18°/s；
                // 使用起始斜率 dy/dx = 0.66 / 0.33 = 2.0、末端斜率为 0 的阻尼曲线，
                // 搭配 Δθ = 13.5° 与 T = 1480ms，使暂停瞬间初始角速度严格等于 18°/s（零速度跳变），随后平顺滑行停稳
                rotationAnim.animateTo(
                    targetValue = rotationAnim.value + 13.5f,
                    animationSpec = tween(
                        durationMillis = 1480,
                        easing = CubicBezierEasing(0.33f, 0.66f, 0.45f, 1.0f)
                    )
                )
            }
        }
    }

    // 顶层驻留圆角封面色散相位、呼吸脉冲与缩放弹簧状态：
    // 置于 AnimatedContent(showLyricView) 之上，确保进出歌词页或切换横竖屏时相位与光晕状态永不销毁重置，
    // 同时仅在封面页真正可见且无遮挡时才运行相位积分
    val sharedRoundedCoverMotionState = rememberRoundedCoverMotionState(
        isPlaying = isPlaying,
        songKey = song.coverUrl.ifBlank { song.id },
        activeAndVisible = isPlayerRenderActive && !showLyricView && !effectiveLandscape && coverStyle == CoverStyle.SQUARE
    )

    // 封面智能动态流光取色（支持主色、副色、第三极光点缀色三色提取）：
    // 优先 0ms 同步命中内存取色缓存，消除打开播放页或回放已听曲目时的 850ms 全树色彩渐变风暴
    var extractedPalette by remember {
        val prewarmed = resolveCachedCoverPaletteSync(song.coverUrl)
        mutableStateOf(prewarmed ?: DEFAULT_STATIC_COVER_PALETTE)
    }
    LaunchedEffect(song.id, song.coverUrl) {
        if (song.coverUrl.isNotBlank()) {
            val cached = resolveCachedCoverPaletteSync(song.coverUrl)
            if (cached != null) {
                extractedPalette = cached
            } else {
                val palette = withContext(Dispatchers.IO) {
                    extractCoverMeshColors(context, song.coverUrl)
                }
                if (palette != null) {
                    extractedPalette = palette
                }
            }
        } else {
            extractedPalette = DEFAULT_STATIC_COVER_PALETTE
        }
    }
    val targetAccentPrimary = if (dynamicCoverAccentEnabled) extractedPalette.dominantAccent else ConceptPrimary
    val targetAccentSecondary = if (dynamicCoverAccentEnabled) extractedPalette.secondaryAccent else ConceptCyanAccent
    val targetAccentTertiary = if (dynamicCoverAccentEnabled) extractedPalette.tertiaryAccent else ConceptVioletAccent
    val immersiveInkPalette = remember(
        extractedPalette.immersiveTopColor,
        extractedPalette.immersiveBottomColor,
        extractedPalette.immersiveBottomDeepColor,
        targetAccentPrimary,
        targetAccentSecondary
    ) {
        resolveImmersiveInkPalette(
            topColor = extractedPalette.immersiveTopColor,
            bottomColor = extractedPalette.immersiveBottomColor,
            bottomDeepColor = extractedPalette.immersiveBottomDeepColor,
            accentPrimary = targetAccentPrimary,
            accentSecondary = targetAccentSecondary
        )
    }
    val hostView = androidx.compose.ui.platform.LocalView.current
    val appIsDarkTheme = com.concept.music.ui.theme.LocalIsDarkTheme.current
    val isImmersivePortraitSystemBarsActive = isImmersivePortraitCover && isVisibleOnScreen
    LaunchedEffect(isImmersivePortraitSystemBarsActive, immersiveInkPalette.useDarkTopInk, immersiveInkPalette.useDarkBottomInk, hostView) {
        if (!isImmersivePortraitSystemBarsActive || hostView.isInEditMode) return@LaunchedEffect
        val hostActivity = generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<android.app.Activity>()
            .firstOrNull()
        hostActivity?.window?.let { win ->
            val controller = androidx.core.view.WindowCompat.getInsetsController(win, hostView)
            controller.isAppearanceLightStatusBars = immersiveInkPalette.useDarkTopInk
            controller.isAppearanceLightNavigationBars = immersiveInkPalette.useDarkBottomInk
        }
    }
    DisposableEffect(isImmersivePortraitSystemBarsActive, appIsDarkTheme, hostView) {
        val hostActivity = if (!hostView.isInEditMode) {
            generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
                .filterIsInstance<android.app.Activity>()
                .firstOrNull()
        } else null
        onDispose {
            if (isImmersivePortraitSystemBarsActive) {
                hostActivity?.window?.let { win ->
                    val controller = androidx.core.view.WindowCompat.getInsetsController(win, hostView)
                    controller.isAppearanceLightStatusBars = !appIsDarkTheme
                    controller.isAppearanceLightNavigationBars = !appIsDarkTheme
                }
            }
        }
    }

    val activeAccentColorState = rememberOklabAnimatedColorState(
        targetColor = targetAccentPrimary,
        durationMs = 480,
        label = "activeAccentColor"
    )
    val activeSecondaryAccentState = rememberOklabAnimatedColorState(
        targetColor = targetAccentSecondary,
        durationMs = 480,
        label = "activeSecondaryAccent"
    )
    val activeTertiaryAccentState = rememberOklabAnimatedColorState(
        targetColor = targetAccentTertiary,
        durationMs = 480,
        label = "activeTertiaryAccent"
    )

    // 仅在目标取色板/开关变更时同步一次桌面歌词高亮色（绝不监听 120Hz 中间帧，彻底消除 100 次/曲 LaunchedEffect 重启风暴）
    LaunchedEffect(extractedPalette, song.coverUrl, dynamicCoverAccentEnabled) {
        val targetPrimary = (if (dynamicCoverAccentEnabled) extractedPalette.dominantAccent else ConceptPrimary)
            .readableOnDarkSurface(minLuminance = 0.46f)
        val targetSecondary = (if (dynamicCoverAccentEnabled) extractedPalette.secondaryAccent else ConceptCyanAccent)
            .readableOnDarkSurface(minLuminance = 0.50f)
        SystemLyricBridge.updateDynamicCoverColors(
            primaryHex = targetPrimary.toArgb().toLong() and 0xFFFFFFFFL,
            secondaryHex = targetSecondary.toArgb().toLong() and 0xFFFFFFFFL,
            coverUrl = song.coverUrl
        )
    }

    val effectiveLyricPositionMs = (currentPositionMs + lyricOffsetMs).coerceAtLeast(0L)
    val lyricPositionProvider: () -> Long = remember(positionProvider, lyricOffsetMs) {
        { (positionProvider() + lyricOffsetMs).coerceAtLeast(0L) }
    }
    val rawPositionProvider: () -> Long = positionProvider
    val showTranslationBtn = remember(song.id, lyricData) {
        shouldShowTranslationButton(song, lyricData)
    }
    val showPhoneticBtn = remember(song.id, lyricData) {
        shouldShowPhoneticButton(song, lyricData)
    }

    val openViperAction: () -> Unit = {
        if (onOpenViperEffectPage != null) {
            onOpenViperEffectPage()
        } else {
            showAudioEffectScreen = true
        }
    }

    val effectiveConfiguration = remember(configuration, isForcedRotatedTabletLandscape) {
        if (isForcedRotatedTabletLandscape) {
            Configuration(configuration).apply {
                orientation = Configuration.ORIENTATION_LANDSCAPE
                screenWidthDp = maxOf(configuration.screenWidthDp, configuration.screenHeightDp)
                screenHeightDp = minOf(configuration.screenWidthDp, configuration.screenHeightDp)
            }
        } else {
            configuration
        }
    }
    val effectiveAdaptiveInfo = remember(adaptiveInfo, configuration.screenWidthDp, configuration.screenHeightDp, isForcedRotatedTabletLandscape) {
        if (isForcedRotatedTabletLandscape) {
            com.concept.music.ui.theme.computeAdaptiveLayoutInfo(
                widthDp = maxOf(configuration.screenWidthDp, configuration.screenHeightDp),
                heightDp = minOf(configuration.screenWidthDp, configuration.screenHeightDp),
                isTabletFlavor = true
            )
        } else {
            adaptiveInfo
        }
    }

    // 实测根背景容器与当前封面舞台（竖屏/横屏/强制旋转平板）的精确局部中心，使用非 Snapshot 槽位 + onPlaced 零重组馈送给律动光晕
    val rootBgCoordsRef = remember { arrayOf<LayoutCoordinates?>(null) }
    val measuredCoverFocalNormState = remember { mutableStateOf<Offset?>(null) }
    val onCoverStagePositioned: (LayoutCoordinates) -> Unit = remember {
        { stageCoords ->
            val root = rootBgCoordsRef[0]
            if (root != null && root.isAttached && stageCoords.isAttached) {
                val rw = root.size.width.toFloat()
                val rh = root.size.height.toFloat()
                if (rw > 2f && rh > 2f) {
                    val localCenter = root.localPositionOf(
                        stageCoords,
                        Offset(stageCoords.size.width * 0.5f, stageCoords.size.height * 0.5f)
                    )
                    val nx = (localCenter.x / rw).coerceIn(0.10f, 0.90f)
                    val ny = (localCenter.y / rh).coerceIn(0.12f, 0.88f)
                    val prev = measuredCoverFocalNormState.value
                    if (prev == null || abs(prev.x - nx) > 0.001f || abs(prev.y - ny) > 0.001f) {
                        measuredCoverFocalNormState.value = Offset(nx, ny)
                    }
                }
            }
        }
    }

    CompositionLocalProvider(
        LocalConfiguration provides effectiveConfiguration,
        com.concept.music.ui.theme.LocalConceptAdaptiveInfo provides effectiveAdaptiveInfo
    ) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (isForcedRotatedTabletLandscape) {
                    Modifier.layout { measurable, constraints ->
                        if (!constraints.hasBoundedWidth || !constraints.hasBoundedHeight) {
                            val fallback = measurable.measure(constraints)
                            return@layout layout(fallback.width, fallback.height) {
                                fallback.placeRelative(0, 0)
                            }
                        }
                        val w = constraints.maxWidth
                        val h = constraints.maxHeight
                        val placeable = measurable.measure(
                            Constraints(
                                minWidth = h,
                                maxWidth = h,
                                minHeight = w,
                                maxHeight = w
                            )
                        )
                        layout(w, h) {
                            placeable.placeWithLayer(
                                x = (w - h) / 2,
                                y = (h - w) / 2
                            ) {
                                rotationZ = tabletForcedRotationDeg
                            }
                        }
                    }
                } else {
                    Modifier
                }
            )
            .onPlaced { rootBgCoordsRef[0] = it }
            .graphicsLayer {
                translationY = if (isForcedRotatedTabletLandscape) 0f else verticalDragAnim.value.coerceAtLeast(0f)
                clip = true
            }
            .background(Color(0xFF080C14))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
    ) {
        val bgLyricDimState = resolveNowPlayingBackgroundLyricDimState(
            showLyricView = showLyricView,
            effectiveLandscape = effectiveLandscape,
            lyricBackgroundDim = lyricBackgroundDim
        )
        val dimAlpha = bgLyricDimState.dimAlpha

        // P2-2 动态 LTPO 刷新率租约：全屏播放页播放且可见期间保持满帧 120Hz；暂停/遮挡/收起后释放放行自动降频
        com.concept.music.ui.theme.KeepHighRefreshRateWhile(active = isPlaying && isPlayerRenderActive)

        // 1. 背景层：依据竖屏/横屏隔离契约选择「沉浸渐变（含柔雾封面微澜）」或「四款高定背景」，切背景时 420ms 平滑淡化无闪跳
        val activeBackground = resolveNowPlayingActiveBackground(
            portraitCoverStyle = coverStyle,
            playerBackgroundStyle = playerBackgroundStyle,
            landscapeImmersiveBackgroundStyle = landscapeImmersiveBackgroundStyle,
            effectiveLandscape = effectiveLandscape
        )
        val bgHostFadeMs = if (playerReducedMotion) 100 else 420
        NowPlayingAccentColorScope {
            AnimatedContent(
                targetState = activeBackground.useImmersiveHost,
                transitionSpec = {
                    fadeIn(tween(durationMillis = bgHostFadeMs, easing = FastOutSlowInEasing))
                        .togetherWith(fadeOut(tween(durationMillis = bgHostFadeMs, easing = FastOutSlowInEasing)))
                },
                modifier = Modifier.fillMaxSize(),
                label = "NowPlayingBackgroundHostSwap"
            ) { useImmersiveHost ->
                if (useImmersiveHost) {
                    IsolatedImmersiveGradientBackgroundHost(
                        coverUrl = song.coverUrl,
                        targetTopColor = extractedPalette.immersiveTopColor,
                        targetBottomColor = extractedPalette.immersiveBottomColor,
                        targetBottomDeepColor = extractedPalette.immersiveBottomDeepColor,
                        targetMeshPrimary = extractedPalette.meshPrimary,
                        targetMeshSecondary = extractedPalette.meshSecondary,
                        targetMeshTertiary = extractedPalette.meshTertiary,
                        targetAccentPrimary = targetAccentPrimary,
                        targetAccentSecondary = targetAccentSecondary,
                        targetAccentTertiary = targetAccentTertiary,
                        dynamicCoverAccentEnabled = dynamicCoverAccentEnabled,
                        showFullBleedArtwork = !showLyricView && !effectiveLandscape,
                        lyricDarkScrimAlpha = lyricBackgroundDim.coerceIn(0.40f, 0.92f),
                        isPlaying = isPlaying,
                        renderActive = isPlayerRenderActive,
                        isLandscape = effectiveLandscape,
                        coverDragXProvider = { immersiveCoverDragX.value }
                    )
                } else {
                    IsolatedNowPlayingBackgroundHost(
                        coverUrl = song.coverUrl,
                        songKey = song.id,
                        backgroundStyle = activeBackground.ambientStyle,
                        isPlaying = isPlaying,
                        showLyricView = bgLyricDimState.applyLyricDimOverlay,
                        dimAlpha = dimAlpha,
                        targetMeshPrimary = extractedPalette.meshPrimary,
                        targetMeshSecondary = extractedPalette.meshSecondary,
                        targetMeshTertiary = extractedPalette.meshTertiary,
                        targetAccentPrimary = targetAccentPrimary,
                        targetAccentSecondary = targetAccentSecondary,
                        targetAccentTertiary = targetAccentTertiary,
                        focalNormCenterProvider = { measuredCoverFocalNormState.value },
                        renderActive = isPlayerRenderActive
                    )
                }
            }
        }

        AnimatedContent(
            targetState = effectiveLandscape,
            transitionSpec = {
                (fadeIn(tween(420, easing = ConceptMotion.GentleSpatialEnterEasing)) +
                    scaleIn(initialScale = 0.96f, animationSpec = tween(420, easing = ConceptMotion.GentleSpatialEnterEasing)))
                    .togetherWith(
                        fadeOut(tween(320, easing = ConceptMotion.GentleSpatialExitEasing)) +
                            scaleOut(targetScale = 0.96f, animationSpec = tween(320, easing = ConceptMotion.GentleSpatialExitEasing))
                    )
            },
            modifier = Modifier.fillMaxSize(),
            label = "PortraitLandscapeTransition"
        ) { isLandscapeStage ->
            if (isLandscapeStage) {
                LandscapePlayerPage(
                    song = song,
                    isPlaying = isPlaying,
                    currentPositionMs = effectiveLyricPositionMs,
                    rawPositionMs = currentPositionMs,
                    lyricPositionProvider = lyricPositionProvider,
                    rawPositionProvider = rawPositionProvider,
                    durationMs = durationMs,
                    playMode = playMode,
                    coverStyle = effectiveLandscapeCoverStyle,
                    portraitCoverStyle = coverStyle,
                    rotationProvider = { rotationAnim.value % 360f },
                    playerBackgroundStyle = playerBackgroundStyle,
                    landscapeImmersiveBackgroundStyle = landscapeImmersiveBackgroundStyle,
                    lyricData = lyricData,
                    currentLyricIndex = currentLyricIndex,
                    isFavorite = isFavorite,
                    showTranslation = showTranslation,
                    showTranslationButton = showTranslationBtn,
                    showPhonetic = showPhonetic,
                    showPhoneticButton = showPhoneticBtn,
                    lyricFontSize = lyricFontSize,
                    lyricTranslationScale = lyricTranslationScale,
                    lyricAlignment = lyricAlignment,
                    lyricWordByWord = lyricWordByWord,
                    lyricBlurEnabled = lyricBlurEnabled,
                    lyricBlurIntensity = lyricBlurIntensity,
                    lyricLineSpacing = lyricLineSpacing,
                    lyricHighlightTheme = lyricHighlightTheme,
                    climaxStartMs = song.effectiveClimaxStartMs,
                    climaxEndMs = song.effectiveClimaxEndMs,
                    highlightClimaxRange = climaxModeEnabled && !climaxUnlockedForCurrentSong,
                    accentPrimary = activeAccentColorState.value,
                    accentSecondary = activeSecondaryAccentState.value,
                    currentQualityLabel = currentQualityLabel,
                    commentCount = commentCount,
                    viperEnabled = audioEffectState.isEnabled,
                    desktopLyricEnabled = systemLyricState.floatingCapsuleEnabled,
                    onExitLandscape = exitLandscape,
                    onTogglePlay = onTogglePlay,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onSeekTo = onSeekTo,
                    onSeekToLyricLine = onSeekToLyricLine,
                    onToggleFavorite = onToggleFavorite,
                    onCyclePlayMode = onCyclePlayMode,
                    onOpenQueue = { showQueueSheet = true },
                    onToggleTranslation = onToggleTranslation,
                    onTogglePhonetic = onTogglePhonetic,
                    onOpenLyricSettings = { showLyricSettingsDialog = true },
                    onSelectCoverStyle = onSelectLandscapeCoverStyle,
                    onSelectPlayerBackgroundStyle = onSelectPlayerBackgroundStyle,
                    onSelectLandscapeImmersiveBackgroundStyle = onSelectLandscapeImmersiveBackgroundStyle,
                    onLongPressCover = { showCoverPreviewDialog = true },
                    onQualityClick = { showQualityDialog = true },
                    onAddToPlaylist = onAddToPlaylist,
                    onOpenLyricPoster = openLyricPoster,
                    onToggleDesktopLyric = {
                        SystemLyricBridge.toggleDesktopLyricWithPermissionCheck(context)
                    },
                    onOpenAudioEffect = openViperAction,
                    onOpenComments = onOpenComments,
                    onOpenMoreSheet = { showMoreControlSheet = true },
                    onCoverStagePositioned = onCoverStagePositioned,
                    onVinylSwipeActiveChanged = { isVinylSwipeActive = it },
                    isRenderActive = isPlayerRenderActive
                )
            } else {
                // 2. 竖屏主体内容区（平板竖屏/分屏下受控最大宽度居中展示，避免进度条与按钮过度拉宽）
                val density = LocalDensity.current
                val dismissSlideTargetPx = remember(configuration.screenHeightDp, density) {
                    with(density) { configuration.screenHeightDp.dp.toPx() }.coerceAtLeast(1200f)
                }
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(
                            start = if (isLargeScreen) 38.dp else 22.dp,
                            end = if (isLargeScreen) 38.dp else 22.dp,
                            top = if (isLargeScreen) 8.dp else 0.dp,
                            bottom = if (isLargeScreen) 18.dp else 10.dp
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                val dismissDragThresholdPx = with(LocalDensity.current) { 96.dp.toPx() }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(showLyricView, dismissSlideTargetPx, dismissDragThresholdPx) {
                            detectVerticalDragGestures(
                                onVerticalDrag = { change, dragAmount ->
                                    if (dragAmount > 0f || verticalDragAnim.value > 0f) {
                                        change.consume()
                                        latestOnVerticalDragActiveChanged(true)
                                        sheetDragScope.launch {
                                            verticalDragAnim.snapTo(
                                                (verticalDragAnim.value + dragAmount * 0.90f).coerceAtLeast(0f)
                                            )
                                        }
                                    }
                                },
                                onDragCancel = {
                                    sheetDragScope.launch {
                                        verticalDragAnim.animateTo(
                                            targetValue = 0f,
                                            animationSpec = ConceptMotion.gentleBounceSpring(
                                                visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                            )
                                        )
                                    }
                                },
                                onDragEnd = {
                                    if (verticalDragAnim.value > dismissDragThresholdPx) {
                                        val effectiveDismissTargetPx = maxOf(
                                            dismissSlideTargetPx,
                                            rootBgCoordsRef[0]?.size?.height?.toFloat() ?: 0f
                                        )
                                        sheetDragScope.launch {
                                            verticalDragAnim.animateTo(
                                                targetValue = effectiveDismissTargetPx,
                                                animationSpec = tween(durationMillis = 260, easing = ConceptMotion.GentleSpatialExitEasing)
                                            )
                                            // 严禁调用 snapTo(0f)，直接通知宿主页以 ExitTransition.None 卸载，彻底消除末尾闪回与二次下滑
                                            onDismissByGesture()
                                        }
                                    } else {
                                        sheetDragScope.launch {
                                            verticalDragAnim.animateTo(
                                                targetValue = 0f,
                                                animationSpec = ConceptMotion.gentleBounceSpring(
                                                    visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                                )
                                            )
                                        }
                                    }
                                }
                            )
                        }
                ) {
                    if (isImmersivePortraitCover) {
                        ImmersivePortraitTopBar(
                            title = song.title,
                            artist = song.artist,
                            qualityLabel = currentQualityLabel,
                            ink = immersiveInkPalette,
                            isRenderActive = isPlayerRenderActive,
                            climaxModeEnabled = climaxModeEnabled,
                            climaxUnlocked = climaxUnlockedForCurrentSong,
                            sleepActive = sleepTimerRemainingSec > 0L || sleepPendingStopAtTrackEnd,
                            sleepRemainingSec = sleepTimerRemainingSec,
                            onDismiss = onDismiss,
                            onQualityClick = {
                                if (song.isLocalSong) {
                                    showDetailSheet = true
                                } else {
                                    showQualityDialog = true
                                }
                            },
                            onUnlockFullTrack = {
                                onUnlockFullTrack()
                                Toast.makeText(context, "已解锁本曲完整播放", Toast.LENGTH_SHORT).show()
                            },
                            onOpenSleepTimer = { showSleepTimerDialog = true },
                            onOpenCarControl = { showCarQuickControlSheet = true },
                            onOpenUsbControl = { showUsbQuickControlSheet = true },
                            onShareClick = { showShareSongSheet = true }
                        )
                    } else {
                        RedesignedTopHeaderBar(
                            title = song.title,
                            artist = song.artist,
                            qualityLabel = currentQualityLabel,
                            isLyricPage = showLyricView,
                            isRenderActive = isPlayerRenderActive,
                            accentPrimary = activeAccentColorState.value,
                            accentSecondary = activeSecondaryAccentState.value,
                            climaxModeEnabled = climaxModeEnabled,
                            climaxUnlocked = climaxUnlockedForCurrentSong,
                            sleepActive = sleepTimerRemainingSec > 0L || sleepPendingStopAtTrackEnd,
                            sleepRemainingSec = sleepTimerRemainingSec,
                            onBackOrDismiss = {
                                if (showLyricView) {
                                    showLyricView = false
                                } else {
                                    onDismiss()
                                }
                            },
                            onQualityClick = {
                                if (song.isLocalSong) {
                                    showDetailSheet = true
                                } else {
                                    showQualityDialog = true
                                }
                            },
                            onUnlockFullTrack = {
                                onUnlockFullTrack()
                                Toast.makeText(context, "已解锁本曲完整播放", Toast.LENGTH_SHORT).show()
                            },
                            onOpenSleepTimer = { showSleepTimerDialog = true },
                            onOpenCarControl = { showCarQuickControlSheet = true },
                            onOpenUsbControl = { showUsbQuickControlSheet = true },
                            onShareClick = { showShareSongSheet = true }
                        )
                    }
                }

                // 页面主体：通过 420ms/320ms 柔顺空间景深转场切换「封面播放页」与「重构专属歌词页」
                AnimatedContent(
                    targetState = showLyricView,
                    transitionSpec = {
                        if (targetState) {
                            (fadeIn(tween(420, easing = ConceptMotion.GentleSpatialEnterEasing)) +
                                scaleIn(initialScale = 0.95f, animationSpec = tween(420, easing = ConceptMotion.GentleSpatialEnterEasing)) +
                                slideInVertically(animationSpec = tween(420, easing = ConceptMotion.GentleSpatialEnterEasing)) { it / 16 }) togetherWith
                                (fadeOut(tween(300, easing = ConceptMotion.GentleSpatialExitEasing)) +
                                    scaleOut(targetScale = 0.95f, animationSpec = tween(320, easing = ConceptMotion.GentleSpatialExitEasing)) +
                                    slideOutVertically(animationSpec = tween(320, easing = ConceptMotion.GentleSpatialExitEasing)) { -it / 20 })
                        } else {
                            (fadeIn(tween(420, easing = ConceptMotion.GentleSpatialEnterEasing)) +
                                scaleIn(initialScale = 0.95f, animationSpec = tween(420, easing = ConceptMotion.GentleSpatialEnterEasing)) +
                                slideInVertically(animationSpec = tween(420, easing = ConceptMotion.GentleSpatialEnterEasing)) { -it / 20 }) togetherWith
                                (fadeOut(tween(300, easing = ConceptMotion.GentleSpatialExitEasing)) +
                                    scaleOut(targetScale = 0.95f, animationSpec = tween(320, easing = ConceptMotion.GentleSpatialExitEasing)) +
                                    slideOutVertically(animationSpec = tween(320, easing = ConceptMotion.GentleSpatialExitEasing)) { it / 16 })
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .pointerInput(showLyricView, dismissSlideTargetPx, dismissDragThresholdPx) {
                            if (showLyricView) return@pointerInput
                            val touchSlop = viewConfiguration.touchSlop
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                var totalX = 0f
                                var totalY = 0f
                                var lockedVertical = false
                                var aborted = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    val delta = change.position - change.previousPosition
                                    if (!lockedVertical) {
                                        if (change.isConsumed) {
                                            aborted = true
                                            break
                                        }
                                        totalX += delta.x
                                        totalY += delta.y
                                        if (abs(totalX) > touchSlop && abs(totalX) >= abs(totalY) * 0.85f) {
                                            aborted = true
                                            break
                                        }
                                        if (totalY > touchSlop && totalY > abs(totalX) * 1.3f) {
                                            lockedVertical = true
                                        }
                                    }
                                    if (lockedVertical) {
                                        change.consume()
                                        sheetDragScope.launch {
                                            verticalDragAnim.snapTo(
                                                (verticalDragAnim.value + delta.y * 0.90f).coerceAtLeast(0f)
                                            )
                                        }
                                    }
                                }
                                if (lockedVertical && !aborted) {
                                    if (verticalDragAnim.value > dismissDragThresholdPx) {
                                        val effectiveDismissTargetPx = maxOf(
                                            dismissSlideTargetPx,
                                            rootBgCoordsRef[0]?.size?.height?.toFloat() ?: 0f
                                        )
                                        sheetDragScope.launch {
                                            verticalDragAnim.animateTo(
                                                targetValue = effectiveDismissTargetPx,
                                                animationSpec = tween(durationMillis = 260, easing = ConceptMotion.GentleSpatialExitEasing)
                                            )
                                            onDismissByGesture()
                                        }
                                    } else {
                                        sheetDragScope.launch {
                                            verticalDragAnim.animateTo(
                                                targetValue = 0f,
                                                animationSpec = ConceptMotion.gentleBounceSpring(
                                                    visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        },
                    label = "coverVsLyricStage"
                ) { isLyricPage ->
                    if (!isLyricPage) {
                        if (isImmersiveStyle) {
                            ImmersivePortraitCoverContent(
                                song = song,
                                isPlaying = isPlaying,
                                ink = immersiveInkPalette,
                                lyricData = lyricData,
                                currentLyricIndex = currentLyricIndex,
                                currentPositionMs = effectiveLyricPositionMs,
                                lyricPositionProvider = lyricPositionProvider,
                                rawPositionProvider = rawPositionProvider,
                                durationMs = durationMs,
                                showTranslation = showTranslation,
                                showTranslationButton = showTranslationBtn,
                                showPhonetic = showPhonetic,
                                showPhoneticButton = showPhoneticBtn,
                                lyricWordByWord = lyricWordByWord,
                                lyricHighlightTheme = lyricHighlightTheme,
                                isFavorite = isFavorite,
                                playMode = playMode,
                                commentCount = commentCount,
                                viperEnabled = audioEffectState.isEnabled,
                                desktopLyricEnabled = systemLyricState.floatingCapsuleEnabled,
                                climaxStartMs = song.effectiveClimaxStartMs,
                                climaxEndMs = song.effectiveClimaxEndMs,
                                highlightClimaxRange = climaxModeEnabled && !climaxUnlockedForCurrentSong,
                                showDoubleTapHeart = showDoubleTapHeart,
                                coverDragXAnim = immersiveCoverDragX,
                                onTriggerDoubleTapHeart = {
                                    showDoubleTapHeart = true
                                    if (!isFavorite) onToggleFavorite()
                                },
                                onClearDoubleTapHeart = { showDoubleTapHeart = false },
                                onOpenLyricView = { showLyricView = true },
                                onOpenLyricPoster = openLyricPoster,
                                onToggleFavorite = onToggleFavorite,
                                onAddToPlaylist = onAddToPlaylist,
                                onOpenAudioEffect = openViperAction,
                                onToggleDesktopLyric = {
                                    SystemLyricBridge.toggleDesktopLyricWithPermissionCheck(context)
                                },
                                onEnterLandscape = { enterLandscape(false) },
                                onOpenMoreSheet = { showMoreControlSheet = true },
                                onSeekTo = onSeekTo,
                                onTogglePlay = onTogglePlay,
                                onPrevious = onPrevious,
                                onNext = onNext,
                                onCyclePlayMode = onCyclePlayMode,
                                onOpenQueue = { showQueueSheet = true },
                                onOpenComments = onOpenComments,
                                onLongPressCover = { showCoverPreviewDialog = true },
                                isRenderActive = isPlayerRenderActive && !showLyricView
                            )
                        } else {
                        CoverPlayerPageContent(
                            song = song,
                            isPlaying = isPlaying,
                            coverStyle = coverStyle,
                            rotationProvider = { rotationAnim.value % 360f },
                            roundedCoverMotionState = sharedRoundedCoverMotionState,
                            lyricData = lyricData,
                            currentLyricIndex = currentLyricIndex,
                            currentPositionMs = effectiveLyricPositionMs,
                            lyricPositionProvider = lyricPositionProvider,
                            rawPositionProvider = rawPositionProvider,
                            durationMs = durationMs,
                            showTranslation = showTranslation,
                            showTranslationButton = showTranslationBtn,
                            showPhonetic = showPhonetic,
                            showPhoneticButton = showPhoneticBtn,
                            lyricWordByWord = lyricWordByWord,
                            lyricHighlightTheme = lyricHighlightTheme,
                            isFavorite = isFavorite,
                            playMode = playMode,
                            commentCount = commentCount,
                            viperEnabled = audioEffectState.isEnabled,
                            desktopLyricEnabled = systemLyricState.floatingCapsuleEnabled,
                            climaxStartMs = song.effectiveClimaxStartMs,
                            climaxEndMs = song.effectiveClimaxEndMs,
                            highlightClimaxRange = climaxModeEnabled && !climaxUnlockedForCurrentSong,
                            accentPrimary = activeAccentColorState.value,
                            accentSecondary = activeSecondaryAccentState.value,
                            showDoubleTapHeart = showDoubleTapHeart,
                            onTriggerDoubleTapHeart = {
                                showDoubleTapHeart = true
                                if (!isFavorite) onToggleFavorite()
                            },
                            onClearDoubleTapHeart = { showDoubleTapHeart = false },
                            onOpenLyricView = { showLyricView = true },
                            onOpenLyricPoster = openLyricPoster,
                            onToggleFavorite = onToggleFavorite,
                            onAddToPlaylist = onAddToPlaylist,
                            onOpenAudioEffect = openViperAction,
                            onToggleDesktopLyric = {
                                SystemLyricBridge.toggleDesktopLyricWithPermissionCheck(context)
                            },
                            onEnterLandscape = { enterLandscape(false) },
                            onOpenMoreSheet = { showMoreControlSheet = true },
                            onSeekTo = onSeekTo,
                            onTogglePlay = onTogglePlay,
                            onPrevious = onPrevious,
                            onNext = onNext,
                            onCyclePlayMode = onCyclePlayMode,
                            onOpenQueue = { showQueueSheet = true },
                            onOpenComments = onOpenComments,
                            onLongPressCover = { showCoverPreviewDialog = true },
                            onCoverStagePositioned = onCoverStagePositioned,
                            onVinylSwipeActiveChanged = { isVinylSwipeActive = it },
                            isRenderActive = isPlayerRenderActive && !showLyricView
                        )
                        }
                    } else {
                        RedesignedDedicatedLyricPage(
                            lyricData = lyricData,
                            currentLyricIndex = currentLyricIndex,
                            currentPositionMs = effectiveLyricPositionMs,
                            rawPositionMs = currentPositionMs,
                            lyricPositionProvider = lyricPositionProvider,
                            rawPositionProvider = rawPositionProvider,
                            durationMs = durationMs,
                            isPlaying = isPlaying,
                            isFavorite = isFavorite,
                            showTranslation = showTranslation,
                            showTranslationButton = showTranslationBtn,
                            showPhonetic = showPhonetic,
                            showPhoneticButton = showPhoneticBtn,
                            lyricFontSize = lyricFontSize,
                            lyricTranslationScale = lyricTranslationScale,
                            lyricAlignment = lyricAlignment,
                            lyricWordByWord = lyricWordByWord,
                            lyricBlurEnabled = lyricBlurEnabled,
                            lyricBlurIntensity = lyricBlurIntensity,
                            lyricLineSpacing = lyricLineSpacing,
                            lyricHighlightTheme = lyricHighlightTheme,
                            dynamicCoverAccent = activeAccentColorState.value,
                            dynamicCoverSecondary = activeSecondaryAccentState.value,
                            isRenderActive = isPlayerRenderActive && showLyricView,
                            onLineClick = onSeekToLyricLine,
                            onReturnToCover = { showLyricView = false },
                            onTogglePlay = onTogglePlay,
                            onSeekTo = onSeekTo,
                            onToggleFavorite = onToggleFavorite,
                            onToggleTranslation = onToggleTranslation,
                            onTogglePhonetic = onTogglePhonetic,
                            onOpenLyricSettings = { showLyricSettingsDialog = true }
                        )
                    }
                }
                }
            }
            }
        }

        // 播放队列弹窗（融合封面动态取色，置于根全屏 Box 内以完整覆盖横竖屏全窗口）
    if (showQueueSheet) {
        NowPlayingAccentColorScope {
            QueueBottomSheet(
                queue = queue,
                currentIndex = currentIndex,
                recentQueues = recentQueues,
                activeQueueId = activeQueueId,
                playMode = playMode,
                climaxModeEnabled = climaxModeEnabled,
                accentColor = activeAccentColorState.value,
                secondaryAccentColor = activeSecondaryAccentState.value,
                onToggleClimaxMode = onToggleClimaxMode,
                onCyclePlayMode = onCyclePlayMode,
                onSwitchRecentQueue = onSwitchRecentQueue,
                onDeleteRecentQueue = onDeleteRecentQueue,
                onDismiss = { showQueueSheet = false },
                onSongClick = {
                    onPlayQueueSong(it)
                },
                onRemoveSong = onRemoveFromQueue,
                onClear = onClearQueue,
                onReorderQueueByMood = onReorderQueueByMood,
                onMoveQueueItem = onMoveQueueItem
            )
        }
    }

    // 更多设置抽屉（含歌手主页、所属专辑直达入口）
    if (showMoreControlSheet) {
        NowPlayingAccentColorScope {
            PlayerMoreControlSheet(
                song = song,
                coverStyle = coverStyle,
                playerBackgroundStyle = playerBackgroundStyle,
                dynamicCoverAccentEnabled = dynamicCoverAccentEnabled,
                currentQualityLabel = currentQualityLabel,
                climaxModeEnabled = climaxModeEnabled,
                accompanyModeEnabled = accompanyModeEnabled,
                playbackSpeed = playbackSpeed,
                playbackPitch = playbackPitch,
                sleepTimerRemainingSec = sleepTimerRemainingSec,
                sleepStopAfterCurrentSong = sleepStopAfterCurrentSong,
                sleepPendingStopAtTrackEnd = sleepPendingStopAtTrackEnd,
                accentColor = targetAccentPrimary,
                secondaryAccentColor = targetAccentSecondary,
            onSelectCoverStyle = { chosen ->
                onSelectCoverStyle(chosen)
                // 在横屏/平板横屏中通过更多面板切换黑胶或方形时同步横屏封面形态，选沉浸渐变则保留横屏独立封面偏好
                if (effectiveLandscape && chosen != CoverStyle.IMMERSIVE) {
                    onSelectLandscapeCoverStyle(chosen)
                }
            },
            onSelectPlayerBackgroundStyle = onSelectPlayerBackgroundStyle,
            onSetDynamicCoverAccentEnabled = onSetDynamicCoverAccentEnabled,
            onToggleClimaxMode = onToggleClimaxMode,
            onToggleAccompanyMode = onToggleAccompanyMode,
            onOpenSpeedPitch = {
                showMoreControlSheet = false
                showSpeedPitchDialog = true
            },
            onOpenSleepTimer = {
                showMoreControlSheet = false
                showSleepTimerDialog = true
            },
            onOpenQualitySelect = {
                showMoreControlSheet = false
                showQualityDialog = true
            },
            onOpenSongDetail = {
                showMoreControlSheet = false
                showDetailSheet = true
            },
            onOpenArtist = {
                showMoreControlSheet = false
                val artistNames = parseSongArtistNames(song.artist)
                if (artistNames.size >= 2) {
                    showArtistPickerDialog = true
                } else {
                    onOpenArtist(song)
                }
            },
            onOpenAlbum = {
                showMoreControlSheet = false
                onOpenAlbum(song)
            },
            onDownloadSong = {
                showMoreControlSheet = false
                showDownloadDialog = true
            },
            onDismiss = { showMoreControlSheet = false }
        )
        }
    }

    // 多音质下载与封面/歌词内嵌弹窗（融合封面动态取色系统，明暗双主题自动映射色阶）
    if (showDownloadDialog) {
        NowPlayingAccentColorScope {
            SongDownloadDialog(
                song = song,
                isPlayerStyle = true,
                accentColor = activeAccentColorState.value,
                secondaryAccentColor = activeSecondaryAccentState.value,
                onDismiss = { showDownloadDialog = false }
            )
        }
    }

    // 高定歌词海报工坊（退场首帧同步触发 onDismissStart 立即恢复播放页封面旋转与背景渲染，对齐评论/音效退场手感）
    if (showLyricPosterDialog) {
        LyricPosterDialog(
            song = song,
            lyricData = lyricData,
            currentLyricIndex = currentLyricIndex,
            onDismissStart = {
                isLyricPosterDismissing = true
                isLyricPosterOpaqueCovered = false
            },
            onDismiss = {
                showLyricPosterDialog = false
                isLyricPosterDismissing = false
                isLyricPosterOpaqueCovered = false
            }
        )
    }

    // 竖屏播放页右上角分享歌曲弹窗（融合封面动态取色系统，明暗双主题自动映射色阶）
    if (showShareSongSheet) {
        NowPlayingAccentColorScope {
            ShareMusicBottomSheet(
                song = song,
                isPlayerStyle = true,
                accentColor = activeAccentColorState.value,
                secondaryAccentColor = activeSecondaryAccentState.value,
                tertiaryAccentColor = activeTertiaryAccentState.value,
                onDismiss = { showShareSongSheet = false },
                onOpenLyricPoster = {
                    showShareSongSheet = false
                    openLyricPoster()
                }
            )
        }
    }

    // 车载座舱声学快捷控制面板（仅手机端车载激活时由顶部胶囊呼出，融合封面动态取色系统）
    if (showCarQuickControlSheet && !com.concept.music.BuildConfig.IS_TABLET_FLAVOR) {
        NowPlayingAccentColorScope {
            CarModeQuickControlSheet(
                accentColor = targetAccentPrimary,
                secondaryAccentColor = targetAccentSecondary,
                onDismiss = { showCarQuickControlSheet = false },
                onSyncLyricOffset = onSyncCarLyricOffset
            )
        }
    }

    // USB DAC 硬件独占输出快捷控制面板（由顶部 USB 胶囊呼出，融合封面动态取色系统）
    if (showUsbQuickControlSheet && !com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
        NowPlayingAccentColorScope {
            UsbExclusiveQuickControlSheet(
                accentColor = targetAccentPrimary,
                secondaryAccentColor = targetAccentSecondary,
                onDismiss = { showUsbQuickControlSheet = false }
            )
        }
    }

    // 音质选择弹窗（融合封面动态取色系统，明暗双主题自动映射色阶）
    if (showQualityDialog) {
        NowPlayingAccentColorScope {
            QualitySelectDialog(
                availableQualities = song.effectiveQualities,
                currentQualityLabel = currentQualityLabel,
                accentColor = activeAccentColorState.value,
                secondaryAccentColor = activeSecondaryAccentState.value,
                onDismiss = { showQualityDialog = false },
                onSelectQuality = {
                    onSelectQuality(it)
                }
            )
        }
    }

    // 独立蝰蛇音效与专业均衡器页面
    if (showAudioEffectScreen) {
        AudioEffectDialog(onDismiss = { showAudioEffectScreen = false })
    }

    // 重构版歌词设置面板（移除音译/翻译/桌面歌词冗余设置）
    if (showLyricSettingsDialog) {
        NowPlayingAccentColorScope {
            LyricSettingsDialog(
                fontSize = lyricFontSize,
                translationScale = lyricTranslationScale,
                alignment = lyricAlignment,
            wordByWord = lyricWordByWord,
            blurEnabled = lyricBlurEnabled,
            blurIntensity = lyricBlurIntensity,
            lineSpacing = lyricLineSpacing,
            offsetMs = manualLyricOffsetMs,
            bluetoothOffsetMs = bluetoothLyricOffsetMs,
            isCarBluetoothOffset = isCarLyricCompensationActive,
            highlightTheme = lyricHighlightTheme,
            backgroundDim = lyricBackgroundDim,
            keepScreenOn = lyricKeepScreenOn,
            dynamicAccentColor = activeAccentColorState.value,
            secondaryAccentColor = activeSecondaryAccentState.value,
            onSetFontSize = onSetLyricFontSize,
            onSetTranslationScale = onSetLyricTranslationScale,
            onSetAlignment = onSetLyricAlignment,
            onSetWordByWord = onSetLyricWordByWord,
            onSetBlurEnabled = onSetLyricBlurEnabled,
            onSetBlurIntensity = onSetLyricBlurIntensity,
            onSetLineSpacing = onSetLyricLineSpacing,
            onSetOffsetMs = onSetLyricOffsetMs,
            onSetHighlightTheme = onSetLyricHighlightTheme,
            onSetBackgroundDim = onSetLyricBackgroundDim,
            onSetKeepScreenOn = onSetLyricKeepScreenOn,
            onDismiss = { showLyricSettingsDialog = false }
        )
        }
    }

    // 睡眠定时器弹窗（融合封面动态取色系统，明暗双主题自动映射色阶）
    if (showSleepTimerDialog) {
        NowPlayingAccentColorScope {
            SleepTimerDialog(
                remainingSec = sleepTimerRemainingSec,
                stopAfterCurrentSong = sleepStopAfterCurrentSong,
                pendingStopAtTrackEnd = sleepPendingStopAtTrackEnd,
                selectedPresetMinutes = sleepTimerSelectedPresetMinutes,
                exitAppOnFinish = sleepExitAppOnFinish,
                accentColor = activeAccentColorState.value,
                secondaryAccentColor = activeSecondaryAccentState.value,
                onToggleStopAfterSongPref = onSetSleepStopAfterCurrentSongPref,
                onToggleExitAppOnFinishPref = onSetSleepExitAppOnFinishPref,
                onSetTimer = { mins, stopCurrent ->
                    onSetSleepTimer(mins, stopCurrent)
                },
                onCancelTimer = {
                    onCancelSleepTimer()
                },
                onDismiss = { showSleepTimerDialog = false }
            )
        }
    }

    // 倍速与变调弹窗（融合封面动态取色系统，明暗双主题自动映射色阶）
    if (showSpeedPitchDialog) {
        NowPlayingAccentColorScope {
            SpeedPitchDialog(
                speed = playbackSpeed,
                pitch = playbackPitch,
                linkPitchToSpeed = linkPitchToSpeed,
                accentColor = activeAccentColorState.value,
                secondaryAccentColor = activeSecondaryAccentState.value,
                onSetSpeed = onSetPlaybackSpeed,
                onSetPitch = onSetPlaybackPitch,
                onSetLinkPitch = onSetLinkPitchToSpeed,
                onReset = onResetSpeedAndPitch,
                onDismiss = { showSpeedPitchDialog = false }
            )
        }
    }

        // 歌曲技术参数详情弹窗（即使 songDetail 尚未异步填充，也立即基于当前 Song 渲染参数卡片，并融合封面动态取色）
        if (showDetailSheet) {
            val effectiveDetail = songDetail ?: remember(song) {
                com.concept.music.data.vip.VipManager.music.songDetail(song)
            }
            NowPlayingAccentColorScope {
                SongDetailSheet(
                    detail = effectiveDetail,
                    isPlayerStyle = true,
                    accentColor = activeAccentColorState.value,
                    secondaryAccentColor = activeSecondaryAccentState.value,
                    onDismiss = { showDetailSheet = false }
                )
            }
        }

        // 播放页长按黑胶/方形封面：高清封面预览与纯图标下载按钮（无文字说明）
        if (showCoverPreviewDialog) {
            NowPlayingAccentColorScope {
                HdArtworkPreviewDialog(
                    artworkUrl = song.coverUrl,
                    title = song.title,
                    subtitle = song.artist,
                    category = ArtworkDownloadCategory.SONG_COVER,
                    songForFallback = song,
                    iconOnlySaveButton = true,
                    accentColor = activeAccentColorState.value,
                    onDismiss = { showCoverPreviewDialog = false }
                )
            }
        }

        // 播放页内多歌手（>=2位）选择悬浮窗：适配播放页封面动态流光配色
        if (showArtistPickerDialog) {
            val artistNames = remember(song.artist) { parseSongArtistNames(song.artist) }
            NowPlayingAccentColorScope {
                ArtistSelectionFloatingDialog(
                    song = song,
                    artistNames = artistNames,
                    isPlayerStyle = true,
                    accentColor = activeAccentColorState.value,
                    secondaryAccentColor = activeSecondaryAccentState.value,
                    onSelectArtist = { chosenName, resolvedId ->
                        showArtistPickerDialog = false
                        if (onOpenSingleArtist != null) {
                            onOpenSingleArtist(chosenName, resolvedId)
                        } else {
                            onOpenArtist(song.copy(artist = chosenName, artistId = resolvedId.orEmpty()))
                        }
                    },
                    onDismiss = { showArtistPickerDialog = false }
                )
            }
        }
    }
    }
}

