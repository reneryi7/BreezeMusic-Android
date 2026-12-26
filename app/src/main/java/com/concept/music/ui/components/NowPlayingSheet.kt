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

/**
 * 智能识别当前播放歌曲是否为纯中文歌曲（或无需展示翻译按钮）
 * 规则：
 * 1. 若歌词本身没有任何翻译内容 (!lyricData.hasTranslation 且所有行 translation 为空)，则不显示翻译按钮；
 * 2. 若歌曲主歌词不包含日文假名、韩文谚文，且拉丁字母占比极低（主要为中文汉字），判定为中文歌，自动隐藏翻译按钮。
 */
/**
 * 格式化播放页进度条上方评论计数：
 * - 小于 1000 显示准确数值（如 856）
 * - 大于等于 1000 用 k 为单位保留一位小数（如 1.1k）
 * - 大于等于 10000 用 w 为单位保留一位小数（如 1.2w）
 */
internal fun formatPlayerCommentCount(count: Int): String {
    return when {
        count <= 0 -> ""
        count < 1_000 -> count.toString()
        count < 10_000 -> String.format(Locale.US, "%.1fk", count / 1000.0)
        else -> String.format(Locale.US, "%.1fw", count / 10000.0)
    }
}

/**
 * 智能识别当前播放歌曲是否应展示「译」（外语翻译）按钮：
 * 1. 歌词本身必须包含有效翻译内容；
 * 2. 仅对中文歌以外的外语歌曲（日、韩、英、俄、泰、法等）显示，纯中文歌与粤语歌均不显示翻译按钮。
 */
internal fun shouldShowTranslationButton(song: Song, lyricData: LyricData): Boolean {
    val lines = lyricData.lines
    if (lines.isEmpty() || (song.id.isEmpty() && song.title.isEmpty())) return false
    val hasAnyTranslation = lyricData.hasTranslation || lines.any { !it.translation.isNullOrBlank() }
    if (!hasAnyTranslation) return false

    var cjkCount = 0
    var kanaHangulCount = 0
    var latinCount = 0
    var otherForeignCount = 0
    lines.take(35).forEach { line ->
        val txt = line.text
        for (ch in txt) {
            when (ch.code) {
                in 0x3040..0x30FF, in 0x31F0..0x31FF, in 0xAC00..0xD7AF, in 0x1100..0x11FF -> kanaHangulCount++
                in 0x4E00..0x9FFF -> cjkCount++
                in 'a'.code..'z'.code, in 'A'.code..'Z'.code -> latinCount++
                in 0x0400..0x04FF, in 0x0E00..0x0E7F -> otherForeignCount++
            }
        }
    }
    if (kanaHangulCount > 2 || otherForeignCount > 2) return true
    if (latinCount > cjkCount * 2 && latinCount > 12) return true
    return false
}

/**
 * 智能识别当前播放歌曲是否应展示「音」（音译注音）按钮：
 * 只要歌词中包含非空的音译注音层（如日语罗马音、韩语音译、粤语粤拼等），即在歌词页显示「音」按钮。
 */
internal fun shouldShowPhoneticButton(song: Song, lyricData: LyricData): Boolean {
    val lines = lyricData.lines
    if (lines.isEmpty() || (song.id.isEmpty() && song.title.isEmpty())) return false
    return lyricData.hasPhonetic || lines.any { !it.phonetic.isNullOrBlank() }
}

/**
 * 检查手机系统「自动旋转 (Auto-Rotate)」开关是否开启
 */
internal fun isSystemAutoRotateEnabled(context: Context): Boolean {
    return runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
    }.getOrDefault(false)
}

/**
 * 检查用户是否开启封面播放页横放自动进入横屏播放开关（OrientationEventListener 无需 ACTIVITY_RECOGNITION 权限）
 */
internal fun hasDeviceMotionOrientationPermission(appToggleEnabled: Boolean): Boolean {
    return appToggleEnabled &&
        com.concept.music.service.AppPermissionManager.isPermissionEnabled(
            com.concept.music.service.AppPermissionType.MOTION_ORIENTATION
        )
}

internal const val LYRIC_POSTER_ENTER_OPAQUE_DELAY_MS = 220L
internal const val LYRIC_POSTER_ENTER_OPAQUE_REDUCED_MOTION_DELAY_MS = 110L

/**
 * 判定播放页内部弹层当前是否真正完全不透明遮蔽整个播放舞台（用于门控 0 FPS 后台停帧与屏幕常亮释放）：
 * - 仅当全屏原生弹窗（回退音效页 / 高清封面预览）开启，或**手机端**全屏歌词海报已完成淡入完全遮蔽且尚未开始退场时返回 `true`；
 * - 歌词海报入场淡入期、点击关闭/系统返回触发 `onDismissStart` 退场首帧起（避免 `ConceptAnimatedOverlaySheet`
 *   约 475ms 弹簧尾帧期间导致黑胶与圆角封面在退场后明显定格），以及平板端居中浮窗形态均返回 `false`，
 *   确保退出歌词海报时与退出评论/音效页一样呈现丝滑不停转的封面旋转动画。
 */
internal fun shouldInnerOverlaySuspendPlayerRender(
    showAudioEffectScreen: Boolean,
    showCoverPreviewDialog: Boolean,
    showLyricPosterDialog: Boolean,
    isLyricPosterDismissing: Boolean,
    isLyricPosterOpaqueCovered: Boolean,
    isLargeScreen: Boolean
): Boolean {
    if (showAudioEffectScreen || showCoverPreviewDialog) return true
    return showLyricPosterDialog &&
        !isLargeScreen &&
        !isLyricPosterDismissing &&
        isLyricPosterOpaqueCovered
}

/**
 * 全播放页（竖屏封面页 + 歌词页 + 横屏页）播放中屏幕常亮判定：
 * 仅在播放页真实前台无遮挡可见、用户开启常亮且音频正在播放时保持常亮；
 * 暂停、打开评论/蝰蛇音效等全屏覆盖页或收起播放页后立即释放常亮。
 */
internal fun shouldKeepNowPlayingScreenOn(
    isVisibleOnScreen: Boolean,
    lyricKeepScreenOn: Boolean,
    isPlaying: Boolean,
    hasInnerAudioEffectOverlay: Boolean = false
): Boolean = isVisibleOnScreen && !hasInnerAudioEffectOverlay && lyricKeepScreenOn && isPlaying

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
    sleepStopAfterCurrentSong: Boolean = false,
    sleepPendingStopAtTrackEnd: Boolean = false,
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
                accentColor = activeAccentColorState.value,
                secondaryAccentColor = activeSecondaryAccentState.value,
                onToggleStopAfterSongPref = onSetSleepStopAfterCurrentSongPref,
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

// NowPlayingSelectableBackground 已迁移重构为独立无限演化低功耗引擎：NowPlayingAmbientBackgroundEngine.kt

@Composable
private fun IsolatedNowPlayingBackgroundHost(
    coverUrl: String,
    songKey: String,
    backgroundStyle: PlayerBackgroundStyle,
    isPlaying: Boolean,
    showLyricView: Boolean,
    dimAlpha: Float,
    targetMeshPrimary: Color,
    targetMeshSecondary: Color,
    targetMeshTertiary: Color,
    targetAccentPrimary: Color,
    targetAccentSecondary: Color,
    targetAccentTertiary: Color,
    focalNormCenterProvider: () -> Offset?,
    renderActive: Boolean
) {
    // 全部 4 种背景模式（封面虚化 / 流体极光 / 律动光晕 / 暗夜星尘）统一在引擎 Draw-Phase 内执行 680ms 双槽 OKLab 溶色：
    // 直接透传离散目标 6 色，切歌与开关「智能取色」全程 0 次背景宿主中间态重组。
    NowPlayingSelectableBackground(
        coverUrl = coverUrl,
        backgroundStyle = backgroundStyle,
        isPlaying = isPlaying,
        showLyricView = showLyricView,
        dimAlpha = dimAlpha,
        meshColorPrimary = targetMeshPrimary,
        meshColorSecondary = targetMeshSecondary,
        meshColorTertiary = targetMeshTertiary,
        accentPrimary = targetAccentPrimary,
        accentSecondary = targetAccentSecondary,
        accentTertiary = targetAccentTertiary,
        renderActive = renderActive,
        songKey = songKey,
        focalNormCenterProvider = focalNormCenterProvider
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RedesignedTopHeaderBar(
    title: String,
    artist: String,
    qualityLabel: String,
    isLyricPage: Boolean,
    isRenderActive: Boolean = true,
    accentPrimary: Color = ConceptPrimary,
    accentSecondary: Color = ConceptCyanAccent,
    climaxModeEnabled: Boolean,
    climaxUnlocked: Boolean,
    sleepActive: Boolean,
    sleepRemainingSec: Long,
    onBackOrDismiss: () -> Unit,
    onQualityClick: () -> Unit,
    onUnlockFullTrack: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenCarControl: (() -> Unit)? = null,
    onOpenUsbControl: (() -> Unit)? = null,
    onShareClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val isEn = com.concept.music.util.LocalIsEnglishUi.current
    val carState by com.concept.music.service.CarSessionManager.state.collectAsStateWithLifecycle()
    val usbState by com.concept.music.service.UsbExclusiveAudioManager.state.collectAsStateWithLifecycle()
    val showCarCapsule = !com.concept.music.BuildConfig.IS_TABLET_FLAVOR &&
        carState.isCarModeActive &&
        onOpenCarControl != null
    val showUsbExclusiveCapsule = !showCarCapsule &&
        usbState.isExclusiveActive
    var outputRouteLabel by remember(isEn) { mutableStateOf(detectAudioOutputRouteLabel(context, isEn)) }
    DisposableEffect(context, isEn) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val callback = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                outputRouteLabel = detectAudioOutputRouteLabel(context, isEn)
            }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                outputRouteLabel = detectAudioOutputRouteLabel(context, isEn)
            }
        }
        am?.registerAudioDeviceCallback(callback, null)
        onDispose {
            am?.unregisterAudioDeviceCallback(callback)
        }
    }
    val isGoldQuality = qualityLabel.startsWith("Hi-Res", ignoreCase = true)
    val readableTopAccent = remember(accentPrimary) { accentPrimary.readableOnDarkSurface(0.46f) }
    val readableTopSecondary = remember(accentSecondary) { accentSecondary.readableOnDarkSurface(0.50f) }
    val isLargeScreen = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    val configuration = LocalConfiguration.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .offset(y = if (isLargeScreen) (-2).dp else (-6).dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp),
            contentAlignment = Alignment.Center
        ) {
            IconButton(
                onClick = onBackOrDismiss,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "返回",
                    tint = Color.White.copy(alpha = 0.90f),
                    modifier = Modifier.size(if (isLargeScreen) 34.dp else 28.dp)
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (isLargeScreen) 56.dp else 44.dp),
                contentAlignment = Alignment.Center
            ) {
                AnimatedContent(
                    targetState = title,
                    contentAlignment = Alignment.Center,
                    transitionSpec = {
                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it / 3 })
                            .togetherWith(
                                fadeOut(tween(150, easing = FastOutSlowInEasing)) +
                                    slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { -it / 3 }
                            )
                            .using(SizeTransform(clip = false))
                    },
                    label = "headerSongTitleTransition",
                    modifier = Modifier.fillMaxWidth()
                ) { displayTitle ->
                    key(configuration.orientation, configuration.screenWidthDp, displayTitle) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = displayTitle,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color.White,
                                    fontSize = if (isLargeScreen) 24.sp else 20.sp,
                                    letterSpacing = 0.2.sp,
                                    textMotion = TextMotion.Animated
                                ),
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(
                                    iterations = if (isRenderActive) Int.MAX_VALUE else 0,
                                    initialDelayMillis = 1200,
                                    velocity = 28.dp
                                )
                            )
                        }
                    }
                }
            }

            IconButton(
                onClick = onShareClick,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = "分享歌曲",
                    tint = Color.White.copy(alpha = 0.88f),
                    modifier = Modifier.size(if (isLargeScreen) 24.dp else 21.dp)
                )
            }
        }

        if (isLargeScreen) {
            Spacer(modifier = Modifier.height(2.dp))
        }

        AnimatedContent(
            targetState = artist.ifBlank { if (isEn) "Unknown Artist" else "未知歌手" },
            transitionSpec = {
                fadeIn(tween(220, easing = FastOutSlowInEasing))
                    .togetherWith(fadeOut(tween(150, easing = FastOutSlowInEasing)))
            },
            label = "headerSongArtistTransition"
        ) { displayArtist ->
            Text(
                text = displayArtist,
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = if (isLargeScreen) 15.5.sp else 13.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 40.dp)
            )
        }

        AnimatedVisibility(
            visible = !isLyricPage,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(150))
        ) {
            Row(
                modifier = Modifier.padding(top = if (isLargeScreen) 5.dp else 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (showCarCapsule) {
                    Surface(
                        shape = RoundedCornerShape(if (isLargeScreen) 10.dp else 8.dp),
                        color = readableTopSecondary.copy(alpha = 0.20f),
                        modifier = Modifier.softCardClickable(
                            shape = RoundedCornerShape(if (isLargeScreen) 10.dp else 8.dp),
                            onClick = { onOpenCarControl?.invoke() }
                        )
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(
                                horizontal = if (isLargeScreen) 10.dp else 7.5.dp,
                                vertical = if (isLargeScreen) 3.5.dp else 2.dp
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DirectionsCar,
                                contentDescription = "车载座舱控制",
                                tint = readableTopSecondary,
                                modifier = Modifier.size(if (isLargeScreen) 13.5.dp else 11.5.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "车载 · ${carState.cabinAcousticMode.shortBadge}",
                                color = readableTopSecondary,
                                fontSize = if (isLargeScreen) 12.sp else 10.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                } else if (showUsbExclusiveCapsule) {
                    val isBitPerfect = usbState.activeMode == com.concept.music.service.UsbExclusiveActiveMode.BIT_PERFECT_API34
                    val usbTint = if (isBitPerfect) com.concept.music.ui.theme.ConceptMintAccent else readableTopSecondary
                    val usbCapsuleText = com.concept.music.service.UsbExclusiveAudioManager.buildPlayerTopBarCapsuleText(usbState, isEn)
                    Box(
                        modifier = Modifier
                            .softCardClickable(
                                shape = RoundedCornerShape(if (isLargeScreen) 10.dp else 8.dp),
                                clip = false,
                                onClick = {
                                    if (onOpenUsbControl != null) {
                                        onOpenUsbControl()
                                    } else {
                                        val devName = usbState.connectedUsbDevice?.productName.orEmpty().ifBlank { "USB DAC" }
                                        Toast.makeText(context, "$devName · ${usbState.statusReason}", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(if (isLargeScreen) 10.dp else 8.dp),
                            color = usbTint.copy(alpha = 0.18f)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(
                                    horizontal = if (isLargeScreen) 10.dp else 7.5.dp,
                                    vertical = if (isLargeScreen) 3.5.dp else 2.dp
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Usb,
                                    contentDescription = "USB 独占输出",
                                    tint = usbTint,
                                    modifier = Modifier.size(if (isLargeScreen) 13.5.dp else 11.5.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = usbCapsuleText,
                                    color = usbTint,
                                    fontSize = if (isLargeScreen) 12.sp else 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                                )
                            }
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(if (isLargeScreen) 10.dp else 8.dp),
                        color = Color.White.copy(alpha = 0.07f)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(
                                horizontal = if (isLargeScreen) 10.dp else 7.dp,
                                vertical = if (isLargeScreen) 3.5.dp else 2.dp
                            )
                        ) {
                            Icon(
                                imageVector = if (isHeadphoneOutputRouteLabel(outputRouteLabel)) {
                                    Icons.Rounded.Headphones
                                } else {
                                    Icons.Rounded.SpeakerGroup
                                },
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.66f),
                                modifier = Modifier.size(if (isLargeScreen) 13.5.dp else 11.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = outputRouteLabel,
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = if (isLargeScreen) 12.sp else 10.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    shape = RoundedCornerShape(if (isLargeScreen) 10.dp else 8.dp),
                    color = if (isGoldQuality) VipGold.copy(alpha = 0.18f) else readableTopAccent.copy(alpha = 0.20f),
                    modifier = Modifier.softCardClickable(
                        shape = RoundedCornerShape(if (isLargeScreen) 10.dp else 8.dp),
                        onClick = onQualityClick
                    )
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(
                            horizontal = if (isLargeScreen) 10.dp else 7.dp,
                            vertical = if (isLargeScreen) 3.5.dp else 2.dp
                        )
                    ) {
                        Text(
                            text = formatDisplayQualityLabel(qualityLabel, isEn),
                            color = if (isGoldQuality) VipGold else readableTopAccent,
                            fontSize = if (isLargeScreen) 12.sp else 10.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "切换音质",
                            tint = if (isGoldQuality) VipGold else readableTopAccent,
                            modifier = Modifier.size(if (isLargeScreen) 13.5.dp else 11.dp)
                        )
                    }
                }

                if (climaxModeEnabled && !climaxUnlocked) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = VipGold.copy(alpha = 0.20f),
                        modifier = Modifier.softCardClickable(
                            shape = RoundedCornerShape(8.dp),
                            onClick = onUnlockFullTrack
                        )
                    ) {
                        Text(
                            text = com.concept.music.util.breezeText("副歌速刷 · 听整首", "Chorus · Full"),
                            color = VipGold,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                } else if (sleepActive) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = readableTopAccent.copy(alpha = 0.20f),
                        modifier = Modifier.softCardClickable(
                            shape = RoundedCornerShape(8.dp),
                            onClick = onOpenSleepTimer
                        )
                    ) {
                        Text(
                            text = if (sleepRemainingSec > 0L) {
                                com.concept.music.util.breezeText(
                                    "定时 ${formatDuration(sleepRemainingSec * 1000L)}",
                                    formatDuration(sleepRemainingSec * 1000L)
                                )
                            } else {
                                com.concept.music.util.breezeText("播完本首停", "End of track")
                            },
                            color = readableTopAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NowPlayingAccentColorScope(content: @Composable () -> Unit) {
    content()
}
