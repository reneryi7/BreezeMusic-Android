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
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.ui.zIndex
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
import com.concept.music.ui.theme.LocalOverlaySheetDismissRegistry
import com.concept.music.ui.theme.OverlaySheetDismissRegistry
import com.concept.music.ui.theme.SystemBarAppearanceEffect
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.isConceptDarkTheme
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
    accompanySourceType: com.concept.music.data.kugou.AccompanySourceType = com.concept.music.data.kugou.AccompanySourceType.NONE,
    realtimeVocalSuppressionEnabled: Boolean = false,
    realtimeVocalRetentionRatio: Float = 0.0f,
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
    onToggleRealtimeVocalSuppression: () -> Unit = {},
    onSetRealtimeVocalRetentionRatio: (Float) -> Unit = {},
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
    var showDoubleTapHeart by remember { mutableStateOf(false) }
    // 独立弹窗状态宿主：彻底隔离更多抽屉与所有二级弹窗状态读写，切换弹窗时 1,700+ 行播放页主体 0 次重组
    val overlayState = remember { NowPlayingOverlayState() }
    val openLyricPoster: () -> Unit = remember(overlayState) {
        { overlayState.openLyricPoster() }
    }
    LaunchedEffect(song.id) {
        overlayState.showArtistPickerDialog = false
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
    // 2. 横放进横屏仅在封面播放页 (!showLyricView) 且无任何弹窗遮挡 (!hasAnyModalOpen) 时触发，
    //    使用 derivedStateOf 聚合读取，保证在「更多抽屉 → 音质/倍速/定时/下载/详情」切换期间不触发播放页主体重组与传感器重启。
    val playerReducedMotion = com.concept.music.ui.theme.LocalReducedMotionEnabled.current
    val isScreenActiveAndVisible = rememberIsScreenActiveAndVisible()
    val isInnerFullScreenOverlayOpen by remember(overlayState, isLargeScreen) {
        derivedStateOf {
            shouldInnerOverlaySuspendPlayerRender(
                showAudioEffectScreen = overlayState.showAudioEffectScreen,
                showCoverPreviewDialog = overlayState.showCoverPreviewDialog,
                showLyricPosterDialog = overlayState.showLyricPosterDialog,
                isLyricPosterDismissing = overlayState.isLyricPosterDismissing,
                isLyricPosterOpaqueCovered = overlayState.isLyricPosterOpaqueCovered,
                isLargeScreen = isLargeScreen
            )
        }
    }
    val hasAnyModalOpen by remember(overlayState) {
        derivedStateOf { overlayState.hasAnyModalOpen }
    }
    val isPlayerRenderActive = isVisibleOnScreen && isScreenActiveAndVisible && !isInnerFullScreenOverlayOpen
    val canSensorTriggerLandscape = isPlayerRenderActive &&
        !showLyricView &&
        !hasAnyModalOpen &&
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

    // 内部子面板/横屏/歌词页返回拦截器：供 MainActivity 根级 BackHandler 优先调用，
    // 统一经由 overlayState.requestDismissTopOverlay() 触发顶层 ConceptAnimatedOverlaySheet 临界阻尼平滑退场动画（绝不硬闪灭）
    val consumeInnerBackState = rememberUpdatedState<() -> Boolean> {
        when {
            overlayState.requestDismissTopOverlay() -> true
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
    // 强绑定来源封面 URL（CoverPaletteSnapshot），切至未缓存新歌时绝不用旧歌色板同步给 SystemLyricBridge 造成缓存投毒
    var extractedPaletteSnapshot by remember {
        val initialUrl = song.coverUrl.trim()
        val prewarmed = resolveCachedCoverPaletteSync(initialUrl)
        mutableStateOf(
            if (prewarmed != null) {
                Pair(initialUrl, prewarmed)
            } else {
                Pair("", DEFAULT_STATIC_COVER_PALETTE)
            }
        )
    }
    val extractedPalette = extractedPaletteSnapshot.second
    LaunchedEffect(song.id, song.coverUrl) {
        val trimmedUrl = song.coverUrl.trim()
        if (trimmedUrl.isNotBlank()) {
            val cached = resolveCachedCoverPaletteSync(trimmedUrl)
            if (cached != null) {
                extractedPaletteSnapshot = trimmedUrl to cached
            } else {
                val palette = withContext(Dispatchers.IO) {
                    extractCoverMeshColors(context, trimmedUrl)
                }
                if (palette != null) {
                    extractedPaletteSnapshot = trimmedUrl to palette
                }
            }
        } else {
            extractedPaletteSnapshot = "" to DEFAULT_STATIC_COVER_PALETTE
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

    // 仅在取色快照 URL 与当前歌曲封面严格匹配（或关闭动态取色/无封面）时同步一次桌面歌词 OKLCH 高可读配色，彻底根除缓存投毒
    LaunchedEffect(extractedPaletteSnapshot, song.coverUrl, dynamicCoverAccentEnabled) {
        val trimmedUrl = song.coverUrl.trim()
        val (snapshotUrl, snapshotPalette) = extractedPaletteSnapshot
        if (!dynamicCoverAccentEnabled) {
            SystemLyricBridge.updateDynamicCoverPalette(
                palette = null,
                coverUrl = trimmedUrl.takeIf { it.isNotEmpty() },
                dynamicCoverAccentEnabled = false
            )
        } else if (trimmedUrl.isEmpty()) {
            SystemLyricBridge.updateDynamicCoverPalette(
                palette = null,
                coverUrl = "",
                dynamicCoverAccentEnabled = true
            )
        } else if (snapshotUrl == trimmedUrl) {
            SystemLyricBridge.updateDynamicCoverPalette(
                palette = snapshotPalette,
                coverUrl = trimmedUrl,
                dynamicCoverAccentEnabled = true
            )
        }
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
            overlayState.showAudioEffectScreen = true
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
                    onOpenQueue = { overlayState.showQueueSheet = true },
                    onToggleTranslation = onToggleTranslation,
                    onTogglePhonetic = onTogglePhonetic,
                    onOpenLyricSettings = { overlayState.showLyricSettingsDialog = true },
                    onSelectCoverStyle = onSelectLandscapeCoverStyle,
                    onSelectPlayerBackgroundStyle = onSelectPlayerBackgroundStyle,
                    onSelectLandscapeImmersiveBackgroundStyle = onSelectLandscapeImmersiveBackgroundStyle,
                    onLongPressCover = { overlayState.showCoverPreviewDialog = true },
                    onQualityClick = { overlayState.openQualityDialog() },
                    onAddToPlaylist = onAddToPlaylist,
                    onOpenLyricPoster = openLyricPoster,
                    onToggleDesktopLyric = {
                        SystemLyricBridge.toggleDesktopLyricWithPermissionCheck(context)
                    },
                    onOpenAudioEffect = openViperAction,
                    onOpenComments = onOpenComments,
                    onOpenMoreSheet = { overlayState.openMoreControlSheet() },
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
                                    overlayState.openDetailSheet()
                                } else {
                                    overlayState.openQualityDialog()
                                }
                            },
                            onUnlockFullTrack = {
                                onUnlockFullTrack()
                                Toast.makeText(context, "已解锁本曲完整播放", Toast.LENGTH_SHORT).show()
                            },
                            onOpenSleepTimer = { overlayState.openSleepTimerDialog() },
                            onOpenCarControl = { overlayState.showCarQuickControlSheet = true },
                            onOpenUsbControl = { overlayState.showUsbQuickControlSheet = true },
                            onShareClick = { overlayState.showShareSongSheet = true }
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
                                    overlayState.openDetailSheet()
                                } else {
                                    overlayState.openQualityDialog()
                                }
                            },
                            onUnlockFullTrack = {
                                onUnlockFullTrack()
                                Toast.makeText(context, "已解锁本曲完整播放", Toast.LENGTH_SHORT).show()
                            },
                            onOpenSleepTimer = { overlayState.openSleepTimerDialog() },
                            onOpenCarControl = { overlayState.showCarQuickControlSheet = true },
                            onOpenUsbControl = { overlayState.showUsbQuickControlSheet = true },
                            onShareClick = { overlayState.showShareSongSheet = true }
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
                                onOpenMoreSheet = { overlayState.openMoreControlSheet() },
                                onSeekTo = onSeekTo,
                                onTogglePlay = onTogglePlay,
                                onPrevious = onPrevious,
                                onNext = onNext,
                                onCyclePlayMode = onCyclePlayMode,
                                onOpenQueue = { overlayState.showQueueSheet = true },
                                onOpenComments = onOpenComments,
                                onLongPressCover = { overlayState.showCoverPreviewDialog = true },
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
                            onOpenMoreSheet = { overlayState.openMoreControlSheet() },
                            onSeekTo = onSeekTo,
                            onTogglePlay = onTogglePlay,
                            onPrevious = onPrevious,
                            onNext = onNext,
                            onCyclePlayMode = onCyclePlayMode,
                            onOpenQueue = { overlayState.showQueueSheet = true },
                            onOpenComments = onOpenComments,
                            onLongPressCover = { overlayState.showCoverPreviewDialog = true },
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
                            onOpenLyricSettings = { overlayState.showLyricSettingsDialog = true }
                        )
                    }
                }
                }
            }
            }
        }

        // 独立兄弟宿主承载全部抽屉/弹窗与共享单暗幕，切换二级弹窗时播放页主体 0 次重组且全链路稳传目标封面色
        NowPlayingOverlaysHost(
            overlayState = overlayState,
            song = song,
            lyricData = lyricData,
            currentLyricIndex = currentLyricIndex,
            queue = queue,
            currentIndex = currentIndex,
            recentQueues = recentQueues,
            activeQueueId = activeQueueId,
            playMode = playMode,
            coverStyle = coverStyle,
            playerBackgroundStyle = playerBackgroundStyle,
            dynamicCoverAccentEnabled = dynamicCoverAccentEnabled,
            currentQualityLabel = currentQualityLabel,
            climaxModeEnabled = climaxModeEnabled,
            accompanyModeEnabled = accompanyModeEnabled,
            accompanySourceType = accompanySourceType,
            realtimeVocalSuppressionEnabled = realtimeVocalSuppressionEnabled,
            realtimeVocalRetentionRatio = realtimeVocalRetentionRatio,
            playbackSpeed = playbackSpeed,
            playbackPitch = playbackPitch,
            linkPitchToSpeed = linkPitchToSpeed,
            sleepTimerRemainingSec = sleepTimerRemainingSec,
            sleepTimerSelectedPresetMinutes = sleepTimerSelectedPresetMinutes,
            sleepStopAfterCurrentSong = sleepStopAfterCurrentSong,
            sleepPendingStopAtTrackEnd = sleepPendingStopAtTrackEnd,
            sleepExitAppOnFinish = sleepExitAppOnFinish,
            lyricFontSize = lyricFontSize,
            lyricTranslationScale = lyricTranslationScale,
            lyricAlignment = lyricAlignment,
            lyricWordByWord = lyricWordByWord,
            lyricBlurEnabled = lyricBlurEnabled,
            lyricBlurIntensity = lyricBlurIntensity,
            lyricLineSpacing = lyricLineSpacing,
            manualLyricOffsetMs = manualLyricOffsetMs,
            bluetoothLyricOffsetMs = bluetoothLyricOffsetMs,
            isCarLyricCompensationActive = isCarLyricCompensationActive,
            lyricHighlightTheme = lyricHighlightTheme,
            lyricBackgroundDim = lyricBackgroundDim,
            lyricKeepScreenOn = lyricKeepScreenOn,
            songDetail = songDetail,
            effectiveLandscape = effectiveLandscape,
            isLargeScreen = isLargeScreen,
            reducedMotion = playerReducedMotion,
            targetAccentPrimary = targetAccentPrimary,
            targetAccentSecondary = targetAccentSecondary,
            targetAccentTertiary = targetAccentTertiary,
            onToggleClimaxMode = onToggleClimaxMode,
            onCyclePlayMode = onCyclePlayMode,
            onSwitchRecentQueue = onSwitchRecentQueue,
            onDeleteRecentQueue = onDeleteRecentQueue,
            onPlayQueueSong = onPlayQueueSong,
            onRemoveFromQueue = onRemoveFromQueue,
            onClearQueue = onClearQueue,
            onReorderQueueByMood = onReorderQueueByMood,
            onMoveQueueItem = onMoveQueueItem,
            onSelectCoverStyle = { chosen ->
                onSelectCoverStyle(chosen)
                // 在横屏/平板横屏中通过更多面板切换黑胶或方形时同步横屏封面形态，选沉浸渐变则保留横屏独立封面偏好
                if (effectiveLandscape && chosen != CoverStyle.IMMERSIVE) {
                    onSelectLandscapeCoverStyle(chosen)
                }
            },
            onSelectPlayerBackgroundStyle = onSelectPlayerBackgroundStyle,
            onSetDynamicCoverAccentEnabled = onSetDynamicCoverAccentEnabled,
            onToggleAccompanyMode = onToggleAccompanyMode,
            onToggleRealtimeVocalSuppression = onToggleRealtimeVocalSuppression,
            onSetRealtimeVocalRetentionRatio = onSetRealtimeVocalRetentionRatio,
            onOpenArtist = onOpenArtist,
            onOpenSingleArtist = onOpenSingleArtist,
            onOpenAlbum = onOpenAlbum,
            onSelectQuality = onSelectQuality,
            onSetLyricFontSize = onSetLyricFontSize,
            onSetLyricTranslationScale = onSetLyricTranslationScale,
            onSetLyricAlignment = onSetLyricAlignment,
            onSetLyricWordByWord = onSetLyricWordByWord,
            onSetLyricBlurEnabled = onSetLyricBlurEnabled,
            onSetLyricBlurIntensity = onSetLyricBlurIntensity,
            onSetLyricLineSpacing = onSetLyricLineSpacing,
            onSetLyricOffsetMs = onSetLyricOffsetMs,
            onSetLyricHighlightTheme = onSetLyricHighlightTheme,
            onSetLyricBackgroundDim = onSetLyricBackgroundDim,
            onSetLyricKeepScreenOn = onSetLyricKeepScreenOn,
            onSetSleepStopAfterCurrentSongPref = onSetSleepStopAfterCurrentSongPref,
            onSetSleepExitAppOnFinishPref = onSetSleepExitAppOnFinishPref,
            onSetSleepTimer = onSetSleepTimer,
            onCancelSleepTimer = onCancelSleepTimer,
            onSetPlaybackSpeed = onSetPlaybackSpeed,
            onSetPlaybackPitch = onSetPlaybackPitch,
            onSetLinkPitchToSpeed = onSetLinkPitchToSpeed,
            onResetSpeedAndPitch = onResetSpeedAndPitch,
            onSyncCarLyricOffset = onSyncCarLyricOffset
        )
    }
    }
}

/**
 * 播放页浮层与弹窗独立状态容器：
 * - 将全部 15 路二级弹窗与共享暗幕接力状态封装在稳定对象中，隔离 `NowPlayingSheet` 顶层主体组合树；
 * - 统一管理 `OverlaySheetDismissRegistry`，确保根级返回手势触发顶层弹窗的临界阻尼退场动画而非硬闪灭；
 * - 托管「更多抽屉 → 音质/倍速/定时/下载/详情/多歌手」共享单暗幕，切弹窗全程背景暗幕恒定无闪烁。
 */
@Stable
internal class NowPlayingOverlayState {
    var showQueueSheet by mutableStateOf(false)
    var showMoreControlSheet by mutableStateOf(false)
    var showQualityDialog by mutableStateOf(false)
    var showSpeedPitchDialog by mutableStateOf(false)
    var showSleepTimerDialog by mutableStateOf(false)
    var showDownloadDialog by mutableStateOf(false)
    var showDetailSheet by mutableStateOf(false)
    var showLyricSettingsDialog by mutableStateOf(false)
    var showShareSongSheet by mutableStateOf(false)
    var showCarQuickControlSheet by mutableStateOf(false)
    var showUsbQuickControlSheet by mutableStateOf(false)
    var showArtistPickerDialog by mutableStateOf(false)
    var showCoverPreviewDialog by mutableStateOf(false)
    var showAudioEffectScreen by mutableStateOf(false)
    var showLyricPosterDialog by mutableStateOf(false)
    var isLyricPosterDismissing by mutableStateOf(false)
    var isLyricPosterOpaqueCovered by mutableStateOf(false)

    val dismissRegistry = OverlaySheetDismissRegistry()
    var sharedScrimClosing by mutableStateOf(false)
    var isHandoffKeepScrim by mutableStateOf(false)
    val sharedScrimDragDecay = mutableFloatStateOf(0f)

    val sharedScrimOverlayCount: Int
        get() = (if (showMoreControlSheet) 1 else 0) +
            (if (showQualityDialog) 1 else 0) +
            (if (showSpeedPitchDialog) 1 else 0) +
            (if (showSleepTimerDialog) 1 else 0) +
            (if (showDownloadDialog) 1 else 0) +
            (if (showDetailSheet) 1 else 0) +
            (if (showArtistPickerDialog) 1 else 0)

    val hasSharedScrimOverlayOpen: Boolean
        get() = sharedScrimOverlayCount > 0

    val hasAnyModalOpen: Boolean
        get() = showQueueSheet ||
            showMoreControlSheet ||
            showQualityDialog ||
            showSpeedPitchDialog ||
            showSleepTimerDialog ||
            showDownloadDialog ||
            showDetailSheet ||
            showLyricSettingsDialog ||
            showShareSongSheet ||
            showCarQuickControlSheet ||
            showUsbQuickControlSheet ||
            showArtistPickerDialog ||
            showCoverPreviewDialog ||
            showAudioEffectScreen ||
            showLyricPosterDialog

    fun openMoreControlSheet() {
        sharedScrimClosing = false
        isHandoffKeepScrim = false
        sharedScrimDragDecay.floatValue = 0f
        showMoreControlSheet = true
    }

    fun openQualityDialog() {
        sharedScrimClosing = false
        isHandoffKeepScrim = false
        sharedScrimDragDecay.floatValue = 0f
        showQualityDialog = true
    }

    fun openSpeedPitchDialog() {
        sharedScrimClosing = false
        isHandoffKeepScrim = false
        sharedScrimDragDecay.floatValue = 0f
        showSpeedPitchDialog = true
    }

    fun openSleepTimerDialog() {
        sharedScrimClosing = false
        isHandoffKeepScrim = false
        sharedScrimDragDecay.floatValue = 0f
        showSleepTimerDialog = true
    }

    fun openDownloadDialog() {
        sharedScrimClosing = false
        isHandoffKeepScrim = false
        sharedScrimDragDecay.floatValue = 0f
        showDownloadDialog = true
    }

    fun openDetailSheet() {
        sharedScrimClosing = false
        isHandoffKeepScrim = false
        sharedScrimDragDecay.floatValue = 0f
        showDetailSheet = true
    }

    fun openArtistPickerDialog() {
        sharedScrimClosing = false
        isHandoffKeepScrim = false
        sharedScrimDragDecay.floatValue = 0f
        showArtistPickerDialog = true
    }

    fun openLyricPoster() {
        isLyricPosterDismissing = false
        isLyricPosterOpaqueCovered = false
        showLyricPosterDialog = true
    }

    fun prepareMoreSheetHandoff(keepSharedScrim: Boolean) {
        isHandoffKeepScrim = keepSharedScrim
        sharedScrimClosing = !keepSharedScrim
    }

    fun onSharedOverlayDismissStart() {
        if (!isHandoffKeepScrim && sharedScrimOverlayCount <= 1) {
            sharedScrimClosing = true
        }
    }

    fun onSharedOverlayClosed(clearFlag: () -> Unit) {
        clearFlag()
        sharedScrimDragDecay.floatValue = 0f
        if (!hasSharedScrimOverlayOpen) {
            sharedScrimClosing = false
            isHandoffKeepScrim = false
        }
    }

    fun requestDismissTopOverlay(): Boolean {
        if (showCoverPreviewDialog) {
            showCoverPreviewDialog = false
            return true
        }
        if (showAudioEffectScreen) {
            showAudioEffectScreen = false
            return true
        }
        // 优先走 ConceptAnimatedOverlaySheet 注册表，播放完整临界阻尼退场动画
        if (dismissRegistry.triggerTopDismiss()) {
            return true
        }
        return when {
            showUsbQuickControlSheet -> { showUsbQuickControlSheet = false; true }
            showCarQuickControlSheet -> { showCarQuickControlSheet = false; true }
            showArtistPickerDialog -> { onSharedOverlayClosed { showArtistPickerDialog = false }; true }
            showLyricPosterDialog -> { showLyricPosterDialog = false; true }
            showDownloadDialog -> { onSharedOverlayClosed { showDownloadDialog = false }; true }
            showShareSongSheet -> { showShareSongSheet = false; true }
            showDetailSheet -> { onSharedOverlayClosed { showDetailSheet = false }; true }
            showSpeedPitchDialog -> { onSharedOverlayClosed { showSpeedPitchDialog = false }; true }
            showSleepTimerDialog -> { onSharedOverlayClosed { showSleepTimerDialog = false }; true }
            showQualityDialog -> { onSharedOverlayClosed { showQualityDialog = false }; true }
            showMoreControlSheet -> { onSharedOverlayClosed { showMoreControlSheet = false }; true }
            showQueueSheet -> { showQueueSheet = false; true }
            showLyricSettingsDialog -> { showLyricSettingsDialog = false; true }
            else -> false
        }
    }
}

@Composable
private fun NowPlayingOverlaysHost(
    overlayState: NowPlayingOverlayState,
    song: Song,
    lyricData: LyricData,
    currentLyricIndex: Int,
    queue: List<Song>,
    currentIndex: Int,
    recentQueues: List<SavedPlayQueue>,
    activeQueueId: String,
    playMode: PlayMode,
    coverStyle: CoverStyle,
    playerBackgroundStyle: PlayerBackgroundStyle,
    dynamicCoverAccentEnabled: Boolean,
    currentQualityLabel: String,
    climaxModeEnabled: Boolean,
    accompanyModeEnabled: Boolean,
    accompanySourceType: com.concept.music.data.kugou.AccompanySourceType,
    realtimeVocalSuppressionEnabled: Boolean,
    realtimeVocalRetentionRatio: Float,
    playbackSpeed: Float,
    playbackPitch: Float,
    linkPitchToSpeed: Boolean,
    sleepTimerRemainingSec: Long,
    sleepTimerSelectedPresetMinutes: Int,
    sleepStopAfterCurrentSong: Boolean,
    sleepPendingStopAtTrackEnd: Boolean,
    sleepExitAppOnFinish: Boolean,
    lyricFontSize: Float,
    lyricTranslationScale: Float,
    lyricAlignment: LyricAlignment,
    lyricWordByWord: Boolean,
    lyricBlurEnabled: Boolean,
    lyricBlurIntensity: Float,
    lyricLineSpacing: Float,
    manualLyricOffsetMs: Long,
    bluetoothLyricOffsetMs: Long,
    isCarLyricCompensationActive: Boolean,
    lyricHighlightTheme: LyricHighlightTheme,
    lyricBackgroundDim: Float,
    lyricKeepScreenOn: Boolean,
    songDetail: SongDetailInfo?,
    effectiveLandscape: Boolean,
    isLargeScreen: Boolean,
    reducedMotion: Boolean,
    targetAccentPrimary: Color,
    targetAccentSecondary: Color,
    targetAccentTertiary: Color,
    onToggleClimaxMode: () -> Unit,
    onCyclePlayMode: () -> Unit,
    onSwitchRecentQueue: (String) -> Unit,
    onDeleteRecentQueue: (String) -> Unit,
    onPlayQueueSong: (Song) -> Unit,
    onRemoveFromQueue: (Song) -> Unit,
    onClearQueue: () -> Unit,
    onReorderQueueByMood: (String) -> String,
    onMoveQueueItem: (Int, Int) -> Unit,
    onSelectCoverStyle: (CoverStyle) -> Unit,
    onSelectPlayerBackgroundStyle: (PlayerBackgroundStyle) -> Unit,
    onSetDynamicCoverAccentEnabled: (Boolean) -> Unit,
    onToggleAccompanyMode: () -> Unit,
    onToggleRealtimeVocalSuppression: () -> Unit,
    onSetRealtimeVocalRetentionRatio: (Float) -> Unit,
    onOpenArtist: (Song) -> Unit,
    onOpenSingleArtist: ((artistName: String, resolvedArtistId: String?) -> Unit)?,
    onOpenAlbum: (Song) -> Unit,
    onSelectQuality: (AudioQuality) -> Unit,
    onSetLyricFontSize: (Float) -> Unit,
    onSetLyricTranslationScale: (Float) -> Unit,
    onSetLyricAlignment: (LyricAlignment) -> Unit,
    onSetLyricWordByWord: (Boolean) -> Unit,
    onSetLyricBlurEnabled: (Boolean) -> Unit,
    onSetLyricBlurIntensity: (Float) -> Unit,
    onSetLyricLineSpacing: (Float) -> Unit,
    onSetLyricOffsetMs: (Long) -> Unit,
    onSetLyricHighlightTheme: (LyricHighlightTheme) -> Unit,
    onSetLyricBackgroundDim: (Float) -> Unit,
    onSetLyricKeepScreenOn: (Boolean) -> Unit,
    onSetSleepStopAfterCurrentSongPref: (Boolean) -> Unit,
    onSetSleepExitAppOnFinishPref: (Boolean) -> Unit,
    onSetSleepTimer: (Int, Boolean) -> Unit,
    onCancelSleepTimer: () -> Unit,
    onSetPlaybackSpeed: (Float) -> Unit,
    onSetPlaybackPitch: (Float) -> Unit,
    onSetLinkPitchToSpeed: (Boolean) -> Unit,
    onResetSpeedAndPitch: () -> Unit,
    onSyncCarLyricOffset: () -> Unit
) {
    val isDark = isConceptDarkTheme()
    val sharedScrimTargetAlpha = if (isDark) 0.56f else 0.52f
    val hasSharedScrimOpen = overlayState.hasSharedScrimOverlayOpen
    val shouldShowSharedScrim = hasSharedScrimOpen && !overlayState.sharedScrimClosing
    val sharedScrimAnim = remember {
        Animatable(
            initialValue = 0f,
            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        )
    }

    LaunchedEffect(hasSharedScrimOpen) {
        if (!hasSharedScrimOpen) {
            overlayState.sharedScrimClosing = false
            overlayState.isHandoffKeepScrim = false
            overlayState.sharedScrimDragDecay.floatValue = 0f
        }
    }

    LaunchedEffect(shouldShowSharedScrim, sharedScrimTargetAlpha, reducedMotion) {
        val target = if (shouldShowSharedScrim) sharedScrimTargetAlpha else 0f
        if (sharedScrimAnim.value != target || sharedScrimAnim.targetValue != target) {
            sharedScrimAnim.animateTo(
                targetValue = target,
                animationSpec = if (reducedMotion) {
                    tween(durationMillis = 90, easing = ConceptMotion.EmphasizedDecelerate)
                } else if (shouldShowSharedScrim) {
                    ConceptMotion.spatialSheetSpring(visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD)
                } else {
                    ConceptMotion.spatialSheetExitSpring(visibilityThreshold = 0.0005f)
                }
            )
        }
    }

    val lyricPosterEnterCoverDelayMs = if (reducedMotion) {
        LYRIC_POSTER_ENTER_OPAQUE_REDUCED_MOTION_DELAY_MS
    } else {
        LYRIC_POSTER_ENTER_OPAQUE_DELAY_MS
    }
    LaunchedEffect(
        overlayState.showLyricPosterDialog,
        overlayState.isLyricPosterDismissing,
        isLargeScreen,
        lyricPosterEnterCoverDelayMs
    ) {
        if (!overlayState.showLyricPosterDialog) {
            overlayState.isLyricPosterDismissing = false
            overlayState.isLyricPosterOpaqueCovered = false
            return@LaunchedEffect
        }
        if (overlayState.isLyricPosterDismissing || isLargeScreen) {
            overlayState.isLyricPosterOpaqueCovered = false
            return@LaunchedEffect
        }
        delay(lyricPosterEnterCoverDelayMs)
        if (overlayState.showLyricPosterDialog && !overlayState.isLyricPosterDismissing && !isLargeScreen) {
            overlayState.isLyricPosterOpaqueCovered = true
        }
    }

    // 共享单暗幕（纯 drawBehind 零重组、零 FBO；在「更多抽屉 → 音质/倍速/定时/下载/详情」交接全程恒定无闪烁）
    if (hasSharedScrimOpen || sharedScrimAnim.value > 0.002f) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(84f)
                .drawBehind {
                    val decay = overlayState.sharedScrimDragDecay.floatValue.coerceIn(0f, 0.85f)
                    val a = (sharedScrimAnim.value * (1f - decay)).coerceIn(0f, 1f)
                    if (a > 0.002f) {
                        drawRect(color = Color.Black.copy(alpha = a))
                    }
                }
        )
    }

    CompositionLocalProvider(
        LocalOverlaySheetDismissRegistry provides overlayState.dismissRegistry
    ) {
        // 播放队列弹窗（融合封面动态取色，置于根全屏 Box 内以完整覆盖横竖屏全窗口）
        if (overlayState.showQueueSheet) {
            NowPlayingAccentColorScope {
                QueueBottomSheet(
                    queue = queue,
                    currentIndex = currentIndex,
                    recentQueues = recentQueues,
                    activeQueueId = activeQueueId,
                    playMode = playMode,
                    climaxModeEnabled = climaxModeEnabled,
                    accentColor = targetAccentPrimary,
                    secondaryAccentColor = targetAccentSecondary,
                    onToggleClimaxMode = onToggleClimaxMode,
                    onCyclePlayMode = onCyclePlayMode,
                    onSwitchRecentQueue = onSwitchRecentQueue,
                    onDeleteRecentQueue = onDeleteRecentQueue,
                    onDismiss = { overlayState.showQueueSheet = false },
                    onSongClick = onPlayQueueSong,
                    onRemoveSong = onRemoveFromQueue,
                    onClear = onClearQueue,
                    onReorderQueueByMood = onReorderQueueByMood,
                    onMoveQueueItem = onMoveQueueItem
                )
            }
        }

        // 更多设置抽屉（共享单暗幕 + 临界阻尼快收轻接力，点击二级弹窗 ~105ms 顺滑浮现、0 暗幕闪烁）
        if (overlayState.showMoreControlSheet) {
            NowPlayingAccentColorScope {
                PlayerMoreControlSheet(
                    song = song,
                    coverStyle = coverStyle,
                    playerBackgroundStyle = playerBackgroundStyle,
                    dynamicCoverAccentEnabled = dynamicCoverAccentEnabled,
                    currentQualityLabel = currentQualityLabel,
                    climaxModeEnabled = climaxModeEnabled,
                    accompanyModeEnabled = accompanyModeEnabled,
                    accompanySourceType = accompanySourceType,
                    realtimeVocalSuppressionEnabled = realtimeVocalSuppressionEnabled,
                    realtimeVocalRetentionRatio = realtimeVocalRetentionRatio,
                    playbackSpeed = playbackSpeed,
                    playbackPitch = playbackPitch,
                    sleepTimerRemainingSec = sleepTimerRemainingSec,
                    sleepStopAfterCurrentSong = sleepStopAfterCurrentSong,
                    sleepPendingStopAtTrackEnd = sleepPendingStopAtTrackEnd,
                    accentColor = targetAccentPrimary,
                    secondaryAccentColor = targetAccentSecondary,
                    onSelectCoverStyle = onSelectCoverStyle,
                    onSelectPlayerBackgroundStyle = onSelectPlayerBackgroundStyle,
                    onSetDynamicCoverAccentEnabled = onSetDynamicCoverAccentEnabled,
                    onToggleClimaxMode = onToggleClimaxMode,
                    onToggleAccompanyMode = onToggleAccompanyMode,
                    onToggleRealtimeVocalSuppression = onToggleRealtimeVocalSuppression,
                    onSetRealtimeVocalRetentionRatio = onSetRealtimeVocalRetentionRatio,
                    onOpenSpeedPitch = { overlayState.openSpeedPitchDialog() },
                    onOpenSleepTimer = { overlayState.openSleepTimerDialog() },
                    onOpenQualitySelect = { overlayState.openQualityDialog() },
                    onOpenSongDetail = { overlayState.openDetailSheet() },
                    onOpenArtist = {
                        val artistNames = parseSongArtistNames(song.artist)
                        if (artistNames.size >= 2) {
                            overlayState.openArtistPickerDialog()
                        } else {
                            onOpenArtist(song)
                        }
                    },
                    onOpenAlbum = { onOpenAlbum(song) },
                    onDownloadSong = { overlayState.openDownloadDialog() },
                    onDismiss = { overlayState.onSharedOverlayClosed { overlayState.showMoreControlSheet = false } },
                    onDismissStart = { overlayState.onSharedOverlayDismissStart() },
                    externalScrimManaged = true,
                    onExternalScrimDragDecayChanged = { decay ->
                        overlayState.sharedScrimDragDecay.floatValue = decay
                    },
                    onPrepareHandoff = { keepScrim ->
                        overlayState.prepareMoreSheetHandoff(keepScrim)
                    }
                )
            }
        }

        // 多音质下载与封面/歌词内嵌弹窗（共享单暗幕 + 稳态封面色 + 错峰加载权限/音质）
        if (overlayState.showDownloadDialog) {
            NowPlayingAccentColorScope {
                SongDownloadDialog(
                    song = song,
                    isPlayerStyle = true,
                    accentColor = targetAccentPrimary,
                    secondaryAccentColor = targetAccentSecondary,
                    externalScrimManaged = true,
                    onDismissStart = { overlayState.onSharedOverlayDismissStart() },
                    onDismiss = { overlayState.onSharedOverlayClosed { overlayState.showDownloadDialog = false } }
                )
            }
        }

        // 高定歌词海报工坊（退场首帧同步触发 onDismissStart 立即恢复播放页封面旋转与背景渲染，对齐评论/音效退场手感）
        if (overlayState.showLyricPosterDialog) {
            LyricPosterDialog(
                song = song,
                lyricData = lyricData,
                currentLyricIndex = currentLyricIndex,
                onDismissStart = {
                    overlayState.isLyricPosterDismissing = true
                    overlayState.isLyricPosterOpaqueCovered = false
                },
                onDismiss = {
                    overlayState.showLyricPosterDialog = false
                    overlayState.isLyricPosterDismissing = false
                    overlayState.isLyricPosterOpaqueCovered = false
                }
            )
        }

        // 竖屏播放页右上角分享歌曲弹窗（融合封面动态取色系统，明暗双主题自动映射色阶）
        if (overlayState.showShareSongSheet) {
            NowPlayingAccentColorScope {
                ShareMusicBottomSheet(
                    song = song,
                    isPlayerStyle = true,
                    accentColor = targetAccentPrimary,
                    secondaryAccentColor = targetAccentSecondary,
                    tertiaryAccentColor = targetAccentTertiary,
                    onDismiss = { overlayState.showShareSongSheet = false },
                    onOpenLyricPoster = {
                        overlayState.showShareSongSheet = false
                        overlayState.openLyricPoster()
                    }
                )
            }
        }

        // 车载座舱声学快捷控制面板（仅手机端车载激活时由顶部胶囊呼出，融合封面动态取色系统）
        if (overlayState.showCarQuickControlSheet && !com.concept.music.BuildConfig.IS_TABLET_FLAVOR) {
            NowPlayingAccentColorScope {
                CarModeQuickControlSheet(
                    accentColor = targetAccentPrimary,
                    secondaryAccentColor = targetAccentSecondary,
                    onDismiss = { overlayState.showCarQuickControlSheet = false },
                    onSyncLyricOffset = onSyncCarLyricOffset
                )
            }
        }

        // USB DAC 硬件独占输出快捷控制面板（由顶部 USB 胶囊呼出，融合封面动态取色系统）
        if (overlayState.showUsbQuickControlSheet && !com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
            NowPlayingAccentColorScope {
                UsbExclusiveQuickControlSheet(
                    accentColor = targetAccentPrimary,
                    secondaryAccentColor = targetAccentSecondary,
                    onDismiss = { overlayState.showUsbQuickControlSheet = false }
                )
            }
        }

        // 音质选择弹窗（共享单暗幕 + 稳态封面色 + 纯 GPU 柔影 0 首帧卡顿）
        if (overlayState.showQualityDialog) {
            NowPlayingAccentColorScope {
                QualitySelectDialog(
                    availableQualities = song.effectiveQualities,
                    currentQualityLabel = currentQualityLabel,
                    accentColor = targetAccentPrimary,
                    secondaryAccentColor = targetAccentSecondary,
                    externalScrimManaged = true,
                    onDismissStart = { overlayState.onSharedOverlayDismissStart() },
                    onDismiss = { overlayState.onSharedOverlayClosed { overlayState.showQualityDialog = false } },
                    onSelectQuality = onSelectQuality
                )
            }
        }

        // 独立蝰蛇音效与专业均衡器页面
        if (overlayState.showAudioEffectScreen) {
            AudioEffectDialog(onDismiss = { overlayState.showAudioEffectScreen = false })
        }

        // 重构版歌词设置面板（移除音译/翻译/桌面歌词冗余设置）
        if (overlayState.showLyricSettingsDialog) {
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
                    dynamicAccentColor = targetAccentPrimary,
                    secondaryAccentColor = targetAccentSecondary,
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
                    onDismiss = { overlayState.showLyricSettingsDialog = false }
                )
            }
        }

        // 睡眠定时器弹窗（共享单暗幕 + 稳态封面色 + 纯 GPU 柔影）
        if (overlayState.showSleepTimerDialog) {
            NowPlayingAccentColorScope {
                SleepTimerDialog(
                    remainingSec = sleepTimerRemainingSec,
                    stopAfterCurrentSong = sleepStopAfterCurrentSong,
                    pendingStopAtTrackEnd = sleepPendingStopAtTrackEnd,
                    selectedPresetMinutes = sleepTimerSelectedPresetMinutes,
                    exitAppOnFinish = sleepExitAppOnFinish,
                    accentColor = targetAccentPrimary,
                    secondaryAccentColor = targetAccentSecondary,
                    externalScrimManaged = true,
                    onDismissStart = { overlayState.onSharedOverlayDismissStart() },
                    onToggleStopAfterSongPref = onSetSleepStopAfterCurrentSongPref,
                    onToggleExitAppOnFinishPref = onSetSleepExitAppOnFinishPref,
                    onSetTimer = onSetSleepTimer,
                    onCancelTimer = onCancelSleepTimer,
                    onDismiss = { overlayState.onSharedOverlayClosed { overlayState.showSleepTimerDialog = false } }
                )
            }
        }

        // 倍速与变调弹窗（共享单暗幕 + 稳态封面色 + 纯 GPU 柔影）
        if (overlayState.showSpeedPitchDialog) {
            NowPlayingAccentColorScope {
                SpeedPitchDialog(
                    speed = playbackSpeed,
                    pitch = playbackPitch,
                    linkPitchToSpeed = linkPitchToSpeed,
                    accentColor = targetAccentPrimary,
                    secondaryAccentColor = targetAccentSecondary,
                    externalScrimManaged = true,
                    onDismissStart = { overlayState.onSharedOverlayDismissStart() },
                    onSetSpeed = onSetPlaybackSpeed,
                    onSetPitch = onSetPlaybackPitch,
                    onSetLinkPitch = onSetLinkPitchToSpeed,
                    onReset = onResetSpeedAndPitch,
                    onDismiss = { overlayState.onSharedOverlayClosed { overlayState.showSpeedPitchDialog = false } }
                )
            }
        }

        // 歌曲技术参数详情弹窗（共享单暗幕 + 稳态封面色 + 错峰请求详情）
        if (overlayState.showDetailSheet) {
            val effectiveDetail = songDetail ?: remember(song) {
                com.concept.music.data.vip.VipManager.music.songDetail(song)
            }
            NowPlayingAccentColorScope {
                SongDetailSheet(
                    detail = effectiveDetail,
                    isPlayerStyle = true,
                    accentColor = targetAccentPrimary,
                    secondaryAccentColor = targetAccentSecondary,
                    externalScrimManaged = true,
                    onDismissStart = { overlayState.onSharedOverlayDismissStart() },
                    onDismiss = { overlayState.onSharedOverlayClosed { overlayState.showDetailSheet = false } }
                )
            }
        }

        // 播放页长按黑胶/方形封面：高清封面预览与纯图标下载按钮（无文字说明）
        if (overlayState.showCoverPreviewDialog) {
            NowPlayingAccentColorScope {
                HdArtworkPreviewDialog(
                    artworkUrl = song.coverUrl,
                    title = song.title,
                    subtitle = song.artist,
                    category = ArtworkDownloadCategory.SONG_COVER,
                    songForFallback = song,
                    iconOnlySaveButton = true,
                    accentColor = targetAccentPrimary,
                    onDismiss = { overlayState.showCoverPreviewDialog = false }
                )
            }
        }

        // 播放页内多歌手（>=2位）选择悬浮窗：共享单暗幕 + 稳态封面色
        if (overlayState.showArtistPickerDialog) {
            val artistNames = remember(song.artist) { parseSongArtistNames(song.artist) }
            NowPlayingAccentColorScope {
                ArtistSelectionFloatingDialog(
                    song = song,
                    artistNames = artistNames,
                    isPlayerStyle = true,
                    accentColor = targetAccentPrimary,
                    secondaryAccentColor = targetAccentSecondary,
                    externalScrimManaged = true,
                    onDismissStart = { overlayState.onSharedOverlayDismissStart() },
                    onSelectArtist = { chosenName, resolvedId ->
                        overlayState.onSharedOverlayClosed { overlayState.showArtistPickerDialog = false }
                        if (onOpenSingleArtist != null) {
                            onOpenSingleArtist(chosenName, resolvedId)
                        } else {
                            onOpenArtist(song.copy(artist = chosenName, artistId = resolvedId.orEmpty()))
                        }
                    },
                    onDismiss = { overlayState.onSharedOverlayClosed { overlayState.showArtistPickerDialog = false } }
                )
            }
        }
    }
}

