package com.concept.music.ui.car

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricLine
import com.concept.music.data.model.Song
import com.concept.music.service.CarCabinAcousticMode
import com.concept.music.ui.components.CometTailProgressBar
import com.concept.music.ui.components.MasterVinylTurntableView
import com.concept.music.ui.components.StaticRoundedSquareCoverView
import com.concept.music.ui.components.formatDuration
import com.concept.music.ui.components.rememberRoundedCoverMotionState
import com.concept.music.ui.theme.*
import com.concept.music.ui.viewmodel.CoverStyle
import com.concept.music.ui.viewmodel.PlayerUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

internal enum class CarDrawerType(val label: String, val icon: ImageVector) {
    PERSONAL_FM("猜你喜欢", Icons.Rounded.AutoAwesome),
    DAILY_RECOMMEND("每日推荐", Icons.Rounded.Today),
    MY_LIBRARY("我的歌单", Icons.Rounded.LibraryMusic),
    RADIO("随心电台", Icons.Rounded.Radio),
    CHARTS("巅峰榜单", Icons.Rounded.Leaderboard),
    SEARCH("语音搜索", Icons.Rounded.Search),
    PLAY_QUEUE("待播队列", Icons.AutoMirrored.Rounded.QueueMusic)
}

/**
 * 车机独立包「流光玻璃座舱」主驾驶舞台：
 * 自动适配 4 种车机窗口形态（超宽带鱼屏 / 标准 16:9 横屏 / 比亚迪旋转竖屏 / 1/3 高德导航分屏卡），
 * 并在夜间高速场景支持一键切入纯黑防眩光护眼态。
 */
@Composable
internal fun CarCockpitStage(
    layoutSpec: CarCockpitLayoutSpec,
    renderCaps: CarRenderCapabilities,
    playerState: PlayerUiState,
    smoothPositionProvider: () -> Long,
    isFavorite: Boolean,
    cabinMode: CarCabinAcousticMode,
    accentPrimary: Color,
    accentSecondary: Color,
    isDrawerOpen: Boolean,
    isOccludedByFullOverlay: Boolean = false,
    activeDrawer: CarDrawerType?,
    isNightEyeCareMode: Boolean,
    onToggleNightEyeCare: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekToLyricLine: (Int) -> Unit,
    onToggleFavorite: () -> Unit,
    onDislikeFmSong: () -> Unit,
    onToggleCoverStyle: () -> Unit,
    onToggleTranslation: () -> Unit,
    onTogglePhonetic: () -> Unit,
    onOpenQualityPicker: () -> Unit,
    onOpenCabinAcoustic: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDrawer: (CarDrawerType) -> Unit,
    onQuickStartFm: () -> Unit,
    onOpenQrLogin: () -> Unit
) {
    val stageMode = when {
        isNightEyeCareMode -> 0
        playerState.currentSong == null -> 1
        else -> 2
    }
    androidx.compose.animation.Crossfade(
        targetState = stageMode,
        animationSpec = tween(durationMillis = 220),
        label = "carCockpitStageCrossfade"
    ) { mode ->
        when (mode) {
            0 -> {
                CarNightEyeCareStage(
                    song = playerState.currentSong,
                    isPlaying = playerState.isPlaying,
                    lyricData = playerState.currentLyric,
                    currentLyricIndex = playerState.currentLyricIndex,
                    onExitNightEyeCare = onToggleNightEyeCare,
                    onTogglePlay = onTogglePlay,
                    onPrevious = onPrevious,
                    onNext = onNext
                )
            }
            1 -> {
                CarWelcomeEmptyStage(
                    accentPrimary = accentPrimary,
                    accentSecondary = accentSecondary,
                    onQuickStartFm = onQuickStartFm,
                    onOpenDrawer = onOpenDrawer,
                    onOpenQrLogin = onOpenQrLogin,
                    onOpenSettings = onOpenSettings
                )
            }
            else -> {
                val currentSong = playerState.currentSong ?: return@Crossfade
                CarCockpitActiveMainStage(
                    currentSong = currentSong,
                    layoutSpec = layoutSpec,
                    renderCaps = renderCaps,
                    playerState = playerState,
                    smoothPositionProvider = smoothPositionProvider,
                    isFavorite = isFavorite,
                    cabinMode = cabinMode,
                    accentPrimary = accentPrimary,
                    accentSecondary = accentSecondary,
                    isDrawerOpen = isDrawerOpen,
                    isOccludedByFullOverlay = isOccludedByFullOverlay,
                    activeDrawer = activeDrawer,
                    onToggleNightEyeCare = onToggleNightEyeCare,
                    onTogglePlay = onTogglePlay,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onSeekTo = onSeekTo,
                    onSeekToLyricLine = onSeekToLyricLine,
                    onToggleFavorite = onToggleFavorite,
                    onDislikeFmSong = onDislikeFmSong,
                    onToggleCoverStyle = onToggleCoverStyle,
                    onToggleTranslation = onToggleTranslation,
                    onTogglePhonetic = onTogglePhonetic,
                    onOpenQualityPicker = onOpenQualityPicker,
                    onOpenCabinAcoustic = onOpenCabinAcoustic,
                    onOpenSettings = onOpenSettings,
                    onOpenDrawer = onOpenDrawer
                )
            }
        }
    }
}

@Composable
private fun CarCockpitActiveMainStage(
    currentSong: Song,
    layoutSpec: CarCockpitLayoutSpec,
    renderCaps: CarRenderCapabilities,
    playerState: PlayerUiState,
    smoothPositionProvider: () -> Long,
    isFavorite: Boolean,
    cabinMode: CarCabinAcousticMode,
    accentPrimary: Color,
    accentSecondary: Color,
    isDrawerOpen: Boolean,
    isOccludedByFullOverlay: Boolean = false,
    activeDrawer: CarDrawerType?,
    onToggleNightEyeCare: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekToLyricLine: (Int) -> Unit,
    onToggleFavorite: () -> Unit,
    onDislikeFmSong: () -> Unit,
    onToggleCoverStyle: () -> Unit,
    onToggleTranslation: () -> Unit,
    onTogglePhonetic: () -> Unit,
    onOpenQualityPicker: () -> Unit,
    onOpenCabinAcoustic: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDrawer: (CarDrawerType) -> Unit
) {

    val isScreenActiveAndVisible = rememberIsScreenActiveAndVisible()
    val isStageRenderActive = isScreenActiveAndVisible && !isDrawerOpen && !isOccludedByFullOverlay
    val carReducedMotion = LocalReducedMotionEnabled.current
    var vinylRotationDeg by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(
        playerState.isPlaying,
        playerState.loading,
        playerState.coverStyle,
        isStageRenderActive,
        renderCaps.enableAnimatedBackground,
        renderCaps.backgroundMaxFps,
        carReducedMotion
    ) {
        if (playerState.isPlaying &&
            !playerState.loading &&
            playerState.coverStyle == CoverStyle.VINYL &&
            isStageRenderActive &&
            renderCaps.enableAnimatedBackground &&
            !carReducedMotion
        ) {
            var lastNanos = 0L
            val maxFps = renderCaps.backgroundMaxFps
            val throttleSleepMs = if (maxFps in 1..55) ((1000L / maxFps) - 2L).coerceAtLeast(1L) else 0L
            val rawIntervalNanos = if (maxFps > 0) (1_000_000_000L / maxFps) else 33_333_333L
            val minIntervalNanos = (rawIntervalNanos - 2_000_000L).coerceAtLeast(0L)
            val maxDtSec = if (throttleSleepMs > 0L) 0.12f else 0.10f
            var lastTick = 0L
            while (isActive) {
                withFrameNanos { nanos ->
                    if (throttleSleepMs == 0L && minIntervalNanos > 0L && lastTick > 0L && (nanos - lastTick) < minIntervalNanos) {
                        return@withFrameNanos
                    }
                    lastTick = nanos
                    val dt = if (lastNanos == 0L) 0.016f else ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0.002f, maxDtSec)
                    lastNanos = nanos
                    vinylRotationDeg = (vinylRotationDeg + dt * 20f) % 360f
                }
                if (throttleSleepMs > 0L) {
                    delay(throttleSleepMs)
                }
            }
        }
    }

    when (layoutSpec.mode) {
        CarCockpitLayoutMode.ULTRA_WIDE_COCKPIT,
        CarCockpitLayoutMode.STANDARD_LANDSCAPE_COCKPIT -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = layoutSpec.horizontalPadding, vertical = layoutSpec.verticalPadding),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .then(
                            if (layoutSpec.maxStageWidth != Dp.Unspecified) {
                                Modifier.widthIn(max = layoutSpec.maxStageWidth)
                            } else {
                                Modifier
                            }
                        )
                        .fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 左区 45%：主驾黄金盲操区（支持左右滑手势切歌）
                    CarDriverLeftZone(
                        song = currentSong,
                        playerState = playerState,
                        layoutSpec = layoutSpec,
                        renderCaps = renderCaps,
                        smoothPositionProvider = smoothPositionProvider,
                        vinylRotationProvider = { vinylRotationDeg },
                        isFavorite = isFavorite,
                        cabinMode = cabinMode,
                        accentPrimary = accentPrimary,
                        accentSecondary = accentSecondary,
                        isRenderActive = isStageRenderActive,
                        onTogglePlay = onTogglePlay,
                        onPrevious = onPrevious,
                        onNext = onNext,
                        onSeekTo = onSeekTo,
                        onToggleFavorite = onToggleFavorite,
                        onDislikeFmSong = onDislikeFmSong,
                        onToggleCoverStyle = onToggleCoverStyle,
                        onOpenQualityPicker = onOpenQualityPicker,
                        onOpenCabinAcoustic = onOpenCabinAcoustic,
                        onToggleNightEyeCare = onToggleNightEyeCare,
                        onOpenSettings = onOpenSettings,
                        onOpenQueue = { onOpenDrawer(CarDrawerType.PLAY_QUEUE) },
                        modifier = Modifier
                            .weight(layoutSpec.leftPaneWeight)
                            .fillMaxHeight()
                            .padding(end = 22.dp)
                    )

                    // 右区 55%：光学景深巨幕 KRC 逐字提词器 + 右边缘悬浮音源胶囊条（临界阻尼 1.0f 零回弹）
                    val lyricRecedeScale by animateFloatAsState(
                        targetValue = if (isDrawerOpen && !carReducedMotion) 0.94f else 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = ConceptMotion.SPATIAL_PAGE_STIFFNESS,
                            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                        ),
                        visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD,
                        label = "carLyricRecedeScale"
                    )
                    val lyricRecedeAlpha by animateFloatAsState(
                        targetValue = if (isDrawerOpen) 0.20f else 1f,
                        animationSpec = tween(220, easing = ConceptMotion.EmphasizedDecelerate),
                        label = "carLyricRecedeAlpha"
                    )
                    Row(
                        modifier = Modifier
                            .weight(1f - layoutSpec.leftPaneWeight)
                            .fillMaxHeight(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .graphicsLayer {
                                    scaleX = lyricRecedeScale
                                    scaleY = lyricRecedeScale
                                    alpha = lyricRecedeAlpha
                                }
                        ) {
                            CarOpticalDepthLyricStage(
                                lyricData = playerState.currentLyric,
                                currentLyricIndex = playerState.currentLyricIndex,
                                currentPositionMs = playerState.currentPositionMs,
                                durationMs = playerState.durationMs,
                                isPlaying = playerState.isPlaying,
                                showTranslation = playerState.showTranslation,
                                showPhonetic = playerState.showPhonetic,
                                smoothPositionProvider = smoothPositionProvider,
                                lyricOffsetMs = playerState.effectiveLyricOffsetMs,
                                activeFontSp = layoutSpec.lyricActiveFontSp,
                                inactiveFontSp = layoutSpec.lyricInactiveFontSp,
                                enableDepthBlur = renderCaps.enableLyricDepthBlur,
                                isRenderActive = isStageRenderActive,
                                accentPrimary = accentPrimary,
                                accentSecondary = accentSecondary,
                                onSeekTo = onSeekTo,
                                onSeekToLyricLine = onSeekToLyricLine,
                                onToggleTranslation = onToggleTranslation,
                                onTogglePhonetic = onTogglePhonetic
                            )
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        // 右边缘悬浮半透明音源胶囊条（不用时极简隐形，点开即呼出毛玻璃抽屉）
                        CarRightSourceEdgeDock(
                            activeDrawer = activeDrawer,
                            accentColor = accentSecondary,
                            onSelectSource = onOpenDrawer
                        )
                    }
                }
            }
        }

        CarCockpitLayoutMode.PORTRAIT_COCKPIT -> {
            // 比亚迪 DiLink 旋转竖屏大舞台：上区封面盲操 + 下区巨幕歌词 + 底边缘悬浮音源胶囊条
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = layoutSpec.horizontalPadding, vertical = layoutSpec.verticalPadding),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CarDriverLeftZone(
                    song = currentSong,
                    playerState = playerState,
                    layoutSpec = layoutSpec,
                    renderCaps = renderCaps,
                    smoothPositionProvider = smoothPositionProvider,
                    vinylRotationProvider = { vinylRotationDeg },
                    isFavorite = isFavorite,
                    cabinMode = cabinMode,
                    accentPrimary = accentPrimary,
                    accentSecondary = accentSecondary,
                    isRenderActive = isStageRenderActive,
                    onTogglePlay = onTogglePlay,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onSeekTo = onSeekTo,
                    onToggleFavorite = onToggleFavorite,
                    onDislikeFmSong = onDislikeFmSong,
                    onToggleCoverStyle = onToggleCoverStyle,
                    onOpenQualityPicker = onOpenQualityPicker,
                    onOpenCabinAcoustic = onOpenCabinAcoustic,
                    onToggleNightEyeCare = onToggleNightEyeCare,
                    onOpenSettings = onOpenSettings,
                    onOpenQueue = { onOpenDrawer(CarDrawerType.PLAY_QUEUE) },
                    modifier = Modifier
                        .widthIn(max = layoutSpec.maxStageWidth)
                        .fillMaxWidth()
                        .weight(0.54f)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .widthIn(max = layoutSpec.maxStageWidth)
                        .fillMaxWidth()
                        .weight(0.38f)
                ) {
                    CarOpticalDepthLyricStage(
                        lyricData = playerState.currentLyric,
                        currentLyricIndex = playerState.currentLyricIndex,
                        currentPositionMs = playerState.currentPositionMs,
                        durationMs = playerState.durationMs,
                        isPlaying = playerState.isPlaying,
                        showTranslation = playerState.showTranslation,
                        showPhonetic = playerState.showPhonetic,
                        smoothPositionProvider = smoothPositionProvider,
                        lyricOffsetMs = playerState.effectiveLyricOffsetMs,
                        activeFontSp = layoutSpec.lyricActiveFontSp,
                        inactiveFontSp = layoutSpec.lyricInactiveFontSp,
                        enableDepthBlur = renderCaps.enableLyricDepthBlur,
                        isRenderActive = isStageRenderActive,
                        accentPrimary = accentPrimary,
                        accentSecondary = accentSecondary,
                        onSeekTo = onSeekTo,
                        onSeekToLyricLine = onSeekToLyricLine,
                        onToggleTranslation = onToggleTranslation,
                        onTogglePhonetic = onTogglePhonetic
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                CarBottomCompactSourceStrip(
                    activeDrawer = activeDrawer,
                    accentColor = accentSecondary,
                    onSelectSource = onOpenDrawer
                )
            }
        }

        CarCockpitLayoutMode.COMPACT_SPLIT_CARD -> {
            // 1/3 或 1/2 导航分屏极简竖向悬浮卡片：大封面 + 两行超大歌词 + 三颗盲操大控键
            CarCompactSplitCardStage(
                song = currentSong,
                playerState = playerState,
                layoutSpec = layoutSpec,
                renderCaps = renderCaps,
                isFavorite = isFavorite,
                cabinMode = cabinMode,
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                isRenderActive = isStageRenderActive,
                onTogglePlay = onTogglePlay,
                onPrevious = onPrevious,
                onNext = onNext,
                onToggleFavorite = onToggleFavorite,
                onOpenCabinAcoustic = onOpenCabinAcoustic,
                onToggleNightEyeCare = onToggleNightEyeCare,
                onOpenDrawer = onOpenDrawer,
                onOpenSettings = onOpenSettings
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CarDriverLeftZone(
    song: Song,
    playerState: PlayerUiState,
    layoutSpec: CarCockpitLayoutSpec,
    renderCaps: CarRenderCapabilities,
    smoothPositionProvider: () -> Long,
    vinylRotationProvider: () -> Float,
    isFavorite: Boolean,
    cabinMode: CarCabinAcousticMode,
    accentPrimary: Color,
    accentSecondary: Color,
    isRenderActive: Boolean = true,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleFavorite: () -> Unit,
    onDislikeFmSong: () -> Unit,
    onToggleCoverStyle: () -> Unit,
    onOpenQualityPicker: () -> Unit,
    onOpenCabinAcoustic: () -> Unit,
    onToggleNightEyeCare: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenQueue: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val carReducedMotion = LocalReducedMotionEnabled.current
    val effectiveMarqueeActive = isRenderActive && isScreenVisible && !carReducedMotion
    val swipeOffsetX = remember { Animatable(0f) }
    var swipeHintText by remember { mutableStateOf<String?>(null) }

    BoxWithConstraints(
        modifier = modifier.pointerInput(song.id) {
            var totalDx = 0f
            var triggered = false
            detectHorizontalDragGestures(
                onDragStart = {
                    totalDx = 0f
                    triggered = false
                },
                onDragEnd = {
                    scope.launch {
                        swipeOffsetX.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium))
                    }
                    swipeHintText = null
                },
                onDragCancel = {
                    scope.launch { swipeOffsetX.animateTo(0f) }
                    swipeHintText = null
                },
                onHorizontalDrag = { _, dragAmount ->
                    if (triggered) return@detectHorizontalDragGestures
                    totalDx += dragAmount
                    val visualDx = (totalDx * 0.28f).coerceIn(-68f, 68f)
                    scope.launch { swipeOffsetX.snapTo(visualDx) }
                    swipeHintText = when {
                        totalDx <= -85f -> "松手下一首 ›"
                        totalDx >= 85f -> "‹ 松手上一首"
                        else -> null
                    }
                    if (abs(totalDx) >= 150f) {
                        triggered = true
                        if (totalDx < 0f) onNext() else onPrevious()
                        scope.launch {
                            swipeOffsetX.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium))
                        }
                        swipeHintText = null
                    }
                }
            )
        }
    ) {
        val availW = maxWidth
        val availH = maxHeight
        val isCompactHeight = availH < 440.dp
        val isTightWidth = availW < 340.dp
        val topActionBtnSize = if (isCompactHeight || isTightWidth) 36.dp else 42.dp

        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 顶部精简状态微章栏（音质 / 64-bit 座舱声场 / 夜间护眼 / 极简设置）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (isTightWidth) 6.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 音质徽章（点击直接切换）
                    val isHiRes = playerState.currentQualityLabel.contains("Hi-Res", ignoreCase = true)
                    val qColor = if (isHiRes) VipGold else accentSecondary
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = qColor.copy(alpha = 0.20f),
                        modifier = Modifier
                            .border(1.dp, qColor.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                            .softCardClickable(shape = RoundedCornerShape(12.dp), onClick = onOpenQualityPicker)
                    ) {
                        Text(
                            text = playerState.currentQualityLabel.ifBlank { "高品 320K" },
                            fontSize = if (isTightWidth) 11.5.sp else 12.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = qColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(
                                horizontal = if (isTightWidth) 8.dp else 11.dp,
                                vertical = if (isCompactHeight) 5.dp else 7.dp
                            )
                        )
                    }

                    // 64-bit 座舱声场胶囊
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color.White.copy(alpha = 0.10f),
                        modifier = Modifier
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(12.dp))
                            .softCardClickable(shape = RoundedCornerShape(12.dp), onClick = onOpenCabinAcoustic)
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = if (isTightWidth) 8.dp else 11.dp,
                                vertical = if (isCompactHeight) 5.dp else 7.dp
                            ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                tint = ConceptCyanAccent,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = cabinMode.shortBadge,
                                fontSize = if (isTightWidth) 11.5.sp else 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // 一键夜间纯黑防眩光护眼态
                    Surface(
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.10f),
                        modifier = Modifier
                            .size(topActionBtnSize)
                            .softCardClickable(shape = CircleShape, onClick = onToggleNightEyeCare)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.DarkMode,
                                contentDescription = "夜间护眼",
                                tint = Color.White.copy(alpha = 0.88f),
                                modifier = Modifier.size(if (isCompactHeight || isTightWidth) 18.dp else 20.dp)
                            )
                        }
                    }
                    // 极简设置入口
                    Surface(
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.10f),
                        modifier = Modifier
                            .size(topActionBtnSize)
                            .softCardClickable(shape = CircleShape, onClick = onOpenSettings)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = "座舱设置",
                                tint = Color.White.copy(alpha = 0.88f),
                                modifier = Modifier.size(if (isCompactHeight || isTightWidth) 18.dp else 20.dp)
                            )
                        }
                    }
                }
            }

            // 中部主角大封面 / 黑胶唱盘（按可用高宽自适应缩放，矮屏绝不溢出裁切）
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(vertical = if (isCompactHeight) 4.dp else 8.dp)
                    .graphicsLayer { translationX = swipeOffsetX.value },
                contentAlignment = Alignment.Center
            ) {
                val coverSide = minOf(maxWidth * 0.78f, maxHeight * 0.92f).coerceIn(56.dp, 286.dp)
                Box(
                    modifier = Modifier.softCardClickable(
                        shape = RoundedCornerShape(28.dp),
                        clip = false,
                        pressScale = 0.97f,
                        onClick = onToggleCoverStyle
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    if (playerState.coverStyle == CoverStyle.VINYL && renderCaps.enableAnimatedBackground) {
                        val vinylScale = (coverSide.value / 332f).coerceIn(0.32f, 1.05f)
                        MasterVinylTurntableView(
                            coverUrl = song.coverUrl,
                            isPlaying = playerState.isPlaying && !playerState.loading,
                            accentColor = accentPrimary,
                            rotationProvider = vinylRotationProvider,
                            scale = vinylScale
                        )
                    } else {
                        val coverMotionActive = playerState.isPlaying && !playerState.loading && renderCaps.enableAnimatedBackground
                        val roundedCoverMotionState = rememberRoundedCoverMotionState(
                            isPlaying = coverMotionActive,
                            songKey = song.coverUrl,
                            activeAndVisible = isRenderActive,
                            maxFps = renderCaps.backgroundMaxFps
                        )
                        StaticRoundedSquareCoverView(
                            coverUrl = song.coverUrl,
                            isPlaying = coverMotionActive,
                            accentColor = accentPrimary,
                            secondaryAccentColor = accentSecondary,
                            motionState = roundedCoverMotionState,
                            coverSize = coverSide,
                            cornerRadius = if (coverSide < 120.dp) 18.dp else 28.dp
                        )
                    }
                }

                // 左右滑动切歌轻提示胶囊
                this@Column.AnimatedVisibility(
                    visible = swipeHintText != null,
                    enter = fadeIn(tween(120)),
                    exit = fadeOut(tween(150)),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xD80A1220)
                    ) {
                        Text(
                            text = swipeHintText.orEmpty(),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = ConceptCyanAccent,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // 歌曲大字标题与歌手（跑马灯接入 isRenderActive 门控，后台/抽屉遮挡零帧唤醒）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = song.title.ifBlank { "未知歌曲" },
                    fontSize = if (isCompactHeight) 20.sp else 25.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.basicMarquee(
                        iterations = if (effectiveMarqueeActive) Int.MAX_VALUE else 0
                    )
                )
                Spacer(modifier = Modifier.height(if (isCompactHeight) 2.dp else 4.dp))
                Text(
                    text = song.artist.ifBlank { "未知歌手" },
                    fontSize = if (isCompactHeight) 13.5.sp else 15.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(if (isCompactHeight) 4.dp else 8.dp))

            // 叶节点隔离的加粗流光进度条（不触发父组件重组）
            CarIsolatedProgressBar(
                durationMs = playerState.durationMs,
                isPlaying = playerState.isPlaying,
                isRenderActive = isRenderActive,
                animateEffect = isRenderActive && renderCaps.enableAnimatedBackground,
                smoothPositionProvider = smoothPositionProvider,
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                onSeekTo = onSeekTo
            )

            Spacer(modifier = Modifier.height(if (isCompactHeight) 6.dp else 10.dp))

            // 超大盲操控播坞（窄栏或矮屏按可用宽度等比安全缩放，保证所有控钮完整可达）
            val buttonCount = if (playerState.isPersonalFmQueue) 6 else 5
            val basePlay = if (isCompactHeight) minOf(layoutSpec.primaryPlayButtonDp, 62.dp) else layoutSpec.primaryPlayButtonDp
            val baseSec = if (isCompactHeight) minOf(layoutSpec.secondaryControlButtonDp, 52.dp) else layoutSpec.secondaryControlButtonDp
            val baseFav = (baseSec - 6.dp).coerceAtLeast(44.dp)
            val baseDislike = (baseSec - 8.dp).coerceAtLeast(42.dp)
            val rawDockWidth = basePlay + 8.dp + baseSec * 2 + baseFav * 2 +
                (if (playerState.isPersonalFmQueue) baseDislike else 0.dp) +
                6.dp * (buttonCount - 1)
            val dockScale = if (availW > 0.dp && rawDockWidth > availW) {
                (availW / rawDockWidth).coerceIn(0.65f, 1f)
            } else {
                1f
            }
            val playBtnDp = (basePlay * dockScale).coerceAtLeast(46.dp)
            val secBtnDp = (baseSec * dockScale).coerceAtLeast(40.dp)
            val favBtnDp = (baseFav * dockScale).coerceAtLeast(36.dp)
            val dislikeBtnDp = (baseDislike * dockScale).coerceAtLeast(36.dp)
            val heightIconFactor = if (isCompactHeight) 0.86f else 1f
            val playIconDp = (42.dp * dockScale * heightIconFactor).coerceAtLeast(24.dp)
            val secIconDp = (34.dp * dockScale * heightIconFactor).coerceAtLeast(20.dp)
            val auxIconDp = (28.dp * dockScale * heightIconFactor).coerceAtLeast(18.dp)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                // 私人 FM 队列下提供一键「不喜欢」负反馈（B2）；否则展示红心收藏（A2）
                CarBlindControlButton(
                    icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDesc = "喜欢",
                    sizeDp = favBtnDp,
                    iconSizeDp = auxIconDp,
                    tint = if (isFavorite) ConceptCoralAccent else Color.White.copy(alpha = 0.88f),
                    bgColor = if (isFavorite) ConceptCoralAccent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.10f),
                    onClick = onToggleFavorite
                )

                if (playerState.isPersonalFmQueue) {
                    CarBlindControlButton(
                        icon = Icons.Rounded.ThumbDownOffAlt,
                        contentDesc = "不喜欢并切歌",
                        sizeDp = dislikeBtnDp,
                        iconSizeDp = auxIconDp,
                        tint = Color.White.copy(alpha = 0.82f),
                        bgColor = Color.White.copy(alpha = 0.09f),
                        onClick = onDislikeFmSong
                    )
                }

                CarBlindControlButton(
                    icon = Icons.Rounded.SkipPrevious,
                    contentDesc = "上一首",
                    sizeDp = secBtnDp,
                    tint = Color.White,
                    bgColor = Color.White.copy(alpha = 0.12f),
                    iconSizeDp = secIconDp,
                    onClick = onPrevious
                )

                // 核心超大播放/暂停球（缓冲连接期间外缘叠加零重组流光旋转弧）
                CarPlayButtonWithBufferingHalo(
                    sizeDp = playBtnDp,
                    isPlaying = playerState.isPlaying,
                    isBuffering = playerState.loading && playerState.isPlaying,
                    accentPrimary = accentPrimary,
                    accentSecondary = accentSecondary,
                    iconSizeDp = playIconDp,
                    onClick = onTogglePlay
                )

                CarBlindControlButton(
                    icon = Icons.Rounded.SkipNext,
                    contentDesc = "下一首",
                    sizeDp = secBtnDp,
                    tint = Color.White,
                    bgColor = Color.White.copy(alpha = 0.12f),
                    iconSizeDp = secIconDp,
                    onClick = onNext
                )

                CarBlindControlButton(
                    icon = Icons.AutoMirrored.Rounded.QueueMusic,
                    contentDesc = "待播队列",
                    sizeDp = favBtnDp,
                    iconSizeDp = auxIconDp,
                    tint = Color.White.copy(alpha = 0.88f),
                    bgColor = Color.White.copy(alpha = 0.10f),
                    onClick = onOpenQueue
                )
            }
        }
    }
}

@Composable
internal fun CarPlayButtonWithBufferingHalo(
    sizeDp: Dp,
    isPlaying: Boolean,
    isBuffering: Boolean,
    accentPrimary: Color,
    accentSecondary: Color,
    iconSizeDp: Dp = 42.dp,
    onClick: () -> Unit
) {
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val reducedMotion = LocalReducedMotionEnabled.current
    var showHalo by remember { mutableStateOf(false) }
    LaunchedEffect(isBuffering) {
        if (isBuffering) {
            delay(160L)
            showHalo = true
        } else {
            showHalo = false
        }
    }
    val haloAlphaState = animateFloatAsState(
        targetValue = if (showHalo && !reducedMotion) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (showHalo) 220 else 260,
            easing = FastOutSlowInEasing
        ),
        label = "carPlayHaloAlpha"
    )
    val shouldSpin by remember {
        derivedStateOf { showHalo || haloAlphaState.value > 0.01f }
    }
    val spinAnim = remember { Animatable(0f) }
    LaunchedEffect(shouldSpin, isScreenVisible, reducedMotion) {
        if (shouldSpin && isScreenVisible && !reducedMotion) {
            while (isActive) {
                spinAnim.animateTo(
                    targetValue = spinAnim.value + 360f,
                    animationSpec = tween(durationMillis = 1040, easing = LinearEasing)
                )
            }
        }
    }
    val cometBrush = remember(accentPrimary, accentSecondary) {
        Brush.sweepGradient(
            0.00f to Color.Transparent,
            0.06f to accentPrimary.copy(alpha = 0.05f),
            0.30f to accentSecondary.copy(alpha = 0.52f),
            0.52f to Color.White.copy(alpha = 0.92f),
            0.60f to Color.White,
            0.66f to Color.Transparent,
            1.00f to Color.Transparent
        )
    }

    Box(
        modifier = Modifier.size(sizeDp + 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = accentPrimary,
            shadowElevation = 10.dp,
            modifier = Modifier
                .size(sizeDp)
                .border(1.5.dp, Color.White.copy(alpha = 0.32f), CircleShape)
                .softCardClickable(shape = CircleShape, pressScale = 0.92f, onClick = onClick)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            listOf(accentPrimary, accentSecondary)
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "暂停" else "播放",
                    tint = Color.White,
                    modifier = Modifier.size(iconSizeDp)
                )
            }
        }
        if (shouldSpin) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val alpha = haloAlphaState.value.coerceIn(0f, 1f)
                if (alpha > 0.005f) {
                    val strokePx = 2.8.dp.toPx()
                    drawCircle(
                        color = Color.White.copy(alpha = 0.14f * alpha),
                        style = Stroke(width = strokePx)
                    )
                    val headDeg = (spinAnim.value % 360f) - 90f
                    rotate(degrees = headDeg - 215f) {
                        drawArc(
                            brush = cometBrush,
                            startAngle = 20f,
                            sweepAngle = 195f,
                            useCenter = false,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round),
                            alpha = alpha
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CarIsolatedProgressBar(
    durationMs: Long,
    isPlaying: Boolean,
    isRenderActive: Boolean = true,
    animateEffect: Boolean = true,
    smoothPositionProvider: () -> Long,
    accentPrimary: Color,
    accentSecondary: Color,
    onSeekTo: (Long) -> Unit
) {
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val effectiveRenderActive = isRenderActive && isScreenVisible
    val displayPosMsState = remember { mutableLongStateOf(smoothPositionProvider()) }
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isPlaying, effectiveRenderActive, durationMs, smoothPositionProvider) {
        displayPosMsState.longValue = smoothPositionProvider()
        if (isPlaying && effectiveRenderActive) {
            while (isActive) {
                if (!isDragging) {
                    displayPosMsState.longValue = smoothPositionProvider()
                }
                delay(250L)
            }
        }
    }

    val safeDur = durationMs.coerceAtLeast(1L)
    val fractionProvider = remember(safeDur) {
        {
            if (isDragging) {
                dragFraction
            } else {
                (displayPosMsState.longValue.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)
            }
        }
    }
    val shownSec by remember(safeDur) {
        derivedStateOf {
            val ms = if (isDragging) (dragFraction * safeDur).toLong() else displayPosMsState.longValue
            ms.coerceAtLeast(0L) / 1000L
        }
    }

    CometTailProgressBar(
        fraction = 0f,
        fractionProvider = fractionProvider,
        isPlaying = isPlaying && effectiveRenderActive,
        isInteracting = isDragging,
        currentTimeText = formatDuration(shownSec * 1000L),
        totalTimeText = formatDuration(durationMs),
        climaxStartFrac = 0f,
        climaxEndFrac = 0f,
        highlightClimaxRange = false,
        accentPrimary = accentPrimary,
        accentSecondary = accentSecondary,
        compact = false,
        animateEffect = animateEffect && isScreenVisible,
        onDragStart = { f ->
            isDragging = true
            dragFraction = f.coerceIn(0f, 1f)
        },
        onDrag = { f ->
            dragFraction = f.coerceIn(0f, 1f)
        },
        onDragEnd = {
            val targetMs = (dragFraction * durationMs).toLong().coerceIn(0L, durationMs.coerceAtLeast(0L))
            isDragging = false
            displayPosMsState.longValue = targetMs
            onSeekTo(targetMs)
        }
    )
}

/**
 * 巨幕级光学景深 KRC 逐字提词器：
 * - 高配 API 31+ 启用 GPU RenderEffect 渐进景深模糊，低配/老车机（API < 31 / ECO）平滑降级为透明渐变景深；
 * - 仅当歌曲含外文译文或音译时，在右上角浮现极简「译」「音」微胶囊（A8）。
 */
@Composable
private fun CarOpticalDepthLyricStage(
    lyricData: LyricData,
    currentLyricIndex: Int,
    currentPositionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    showTranslation: Boolean,
    showPhonetic: Boolean,
    smoothPositionProvider: () -> Long,
    lyricOffsetMs: Long,
    activeFontSp: Float,
    inactiveFontSp: Float,
    enableDepthBlur: Boolean,
    isRenderActive: Boolean = true,
    accentPrimary: Color,
    accentSecondary: Color,
    onSeekTo: (Long) -> Unit,
    onSeekToLyricLine: (Int) -> Unit,
    onToggleTranslation: () -> Unit,
    onTogglePhonetic: () -> Unit
) {
    val listState = rememberLazyListState()
    val isScreenActiveAndVisible = rememberIsScreenActiveAndVisible()
    val effectiveRenderActive = isRenderActive && isScreenActiveAndVisible
    val adjustedPosProvider = remember(smoothPositionProvider, lyricOffsetMs) {
        { (smoothPositionProvider() + lyricOffsetMs).coerceAtLeast(0L) }
    }
    val timeline = remember(lyricData, durationMs) {
        lyricData.buildTimeline(songDurationMs = durationMs)
    }
    val activeTimelineIndex = com.concept.music.ui.components.rememberActiveTimelineIndex(
        timeline = timeline,
        currentLyricIndex = currentLyricIndex,
        currentPositionMs = (currentPositionMs + lyricOffsetMs).coerceAtLeast(0L),
        isPlaying = isPlaying,
        isRenderActive = effectiveRenderActive,
        positionProvider = adjustedPosProvider
    )

    // 用户手滑歌词 3.5s 抑制窗口：防止手滑浏览歌词时刚一换行就被强制弹回当前句
    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    var isUserScrollingLyrics by remember { mutableStateOf(false) }

    LaunchedEffect(timeline) {
        isUserScrollingLyrics = false
    }

    LaunchedEffect(isDragged) {
        if (isDragged) {
            isUserScrollingLyrics = true
        }
    }

    LaunchedEffect(isUserScrollingLyrics, isDragged, listState.isScrollInProgress) {
        if (isUserScrollingLyrics && !isDragged && !listState.isScrollInProgress) {
            delay(3_500L)
            isUserScrollingLyrics = false
        }
    }

    LaunchedEffect(activeTimelineIndex, timeline.items.size, isUserScrollingLyrics, effectiveRenderActive) {
        if (!isUserScrollingLyrics && effectiveRenderActive && activeTimelineIndex in timeline.items.indices) {
            runCatching {
                listState.animateScrollToItem(
                    index = (activeTimelineIndex - 1).coerceAtLeast(0),
                    scrollOffset = -40
                )
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (timeline.isEmpty) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "纯音乐或暂无歌词 · 静享座舱声场",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.56f),
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 84.dp, bottom = 120.dp, start = 8.dp, end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                itemsIndexed(
                    items = timeline.items,
                    key = { _, item -> "car_${item.stableKey}" }
                ) { idx, item ->
                    val isActiveLine = idx == activeTimelineIndex
                    val distance = if (activeTimelineIndex >= 0) abs(idx - activeTimelineIndex) else 1
                    val lineAlpha = when {
                        isActiveLine -> 1f
                        distance == 1 -> 0.54f
                        distance == 2 -> 0.30f
                        else -> 0.16f
                    }
                    val blurDp = if (enableDepthBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !isActiveLine) {
                        when (distance) {
                            1 -> 1.6f
                            2 -> 3.4f
                            else -> 5.2f
                        }
                    } else {
                        0f
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .graphicsLayer {
                                if (blurDp > 0.05f) {
                                    applyQuantizedSymmetricalBlur(blurDp)
                                }
                            }
                            .softCardClickable(
                                shape = RoundedCornerShape(14.dp),
                                pressScale = 0.985f,
                                onClick = {
                                    isUserScrollingLyrics = false
                                    when (item) {
                                        is com.concept.music.data.model.LyricTimelineItem.Vocal -> onSeekToLyricLine(item.lyricLineIndex)
                                        is com.concept.music.data.model.LyricTimelineItem.Interlude -> onSeekTo(item.startTimeMs)
                                    }
                                }
                            )
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        when (item) {
                            is com.concept.music.data.model.LyricTimelineItem.Interlude -> {
                                com.concept.music.ui.components.LyricTimelineInterludeRow(
                                    interlude = item,
                                    isCurrent = isActiveLine,
                                    isPlaying = isPlaying,
                                    isRenderActive = effectiveRenderActive,
                                    lyricPositionProvider = adjustedPosProvider,
                                    lyricFontSize = activeFontSp * 0.85f,
                                    distanceAlpha = lineAlpha,
                                    activePrimaryColor = accentPrimary,
                                    activeSecondaryColor = accentSecondary,
                                    horizontalAlignment = Alignment.Start
                                )
                            }
                            is com.concept.music.data.model.LyricTimelineItem.Vocal -> {
                                val line = item.line
                                if (isActiveLine) {
                                    CarActiveKaraokeLineText(
                                        line = line,
                                        isPlaying = isPlaying,
                                        isRenderActive = effectiveRenderActive,
                                        smoothPositionProvider = smoothPositionProvider,
                                        lyricOffsetMs = lyricOffsetMs,
                                        fontSizeSp = activeFontSp,
                                        accentPrimary = accentPrimary,
                                        accentSecondary = accentSecondary
                                    )
                                } else {
                                    Text(
                                        text = line.text,
                                        fontSize = inactiveFontSp.sp,
                                        lineHeight = (inactiveFontSp * 1.35f).sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White.copy(alpha = lineAlpha)
                                    )
                                }

                                if (showPhonetic && !line.phonetic.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = line.phonetic,
                                        fontSize = (if (isActiveLine) activeFontSp * 0.56f else inactiveFontSp * 0.70f).sp,
                                        fontWeight = FontWeight.Medium,
                                        color = accentSecondary.copy(alpha = if (isActiveLine) 0.85f else lineAlpha * 0.8f)
                                    )
                                }
                                if (showTranslation && !line.translation.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = line.translation,
                                        fontSize = (if (isActiveLine) activeFontSp * 0.62f else inactiveFontSp * 0.74f).sp,
                                        lineHeight = (if (isActiveLine) activeFontSp * 0.85f else inactiveFontSp * 0.95f).sp,
                                        fontWeight = if (isActiveLine) FontWeight.SemiBold else FontWeight.Normal,
                                        color = Color.White.copy(alpha = if (isActiveLine) 0.84f else lineAlpha * 0.85f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // A8：仅当当前歌曲存在外文译文或音译时，在歌词区右上角浮现极简微胶囊
        if (lyricData.hasTranslation || lyricData.hasPhonetic) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 4.dp, end = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (lyricData.hasTranslation) {
                    CarTinyLyricTogglePill(
                        label = "译",
                        active = showTranslation,
                        accent = accentSecondary,
                        onClick = onToggleTranslation
                    )
                }
                if (lyricData.hasPhonetic) {
                    CarTinyLyricTogglePill(
                        label = "音",
                        active = showPhonetic,
                        accent = accentPrimary,
                        onClick = onTogglePhonetic
                    )
                }
            }
        }
    }
}

@Composable
private fun CarActiveKaraokeLineText(
    line: LyricLine,
    isPlaying: Boolean,
    isRenderActive: Boolean = true,
    smoothPositionProvider: () -> Long,
    lyricOffsetMs: Long,
    fontSizeSp: Float,
    accentPrimary: Color,
    accentSecondary: Color
) {
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val effectiveRenderActive = isRenderActive && isScreenVisible
    val words = line.words
    if (words.isEmpty()) {
        Text(
            text = line.text,
            fontSize = fontSizeSp.sp,
            lineHeight = (fontSizeSp * 1.32f).sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White
        )
        return
    }

    fun computeWordStateSignature(adjustedMs: Long): Long {
        var hash = 1125899906842597L
        for (word in words) {
            val endMs = word.startTimeMs + word.durationMs.coerceAtLeast(1L)
            val state = when {
                adjustedMs >= endMs -> 2L
                adjustedMs >= word.startTimeMs -> 1L
                else -> 0L
            }
            hash = hash * 31L + state
        }
        return hash
    }

    fun computeNextWordBoundaryDelayMs(adjustedMs: Long): Long {
        var nearest = Long.MAX_VALUE
        for (word in words) {
            val start = word.startTimeMs
            val end = start + word.durationMs.coerceAtLeast(1L)
            if (start > adjustedMs && start < nearest) nearest = start
            if (end > adjustedMs && end < nearest) nearest = end
        }
        return if (nearest == Long.MAX_VALUE) {
            1_000L
        } else {
            (nearest - adjustedMs + 8L).coerceIn(18L, 2_000L)
        }
    }

    val initialAdjustedMs = remember(line.startTimeMs, lyricOffsetMs) {
        smoothPositionProvider() + lyricOffsetMs
    }
    var wordStateSig by remember(line.startTimeMs, words) {
        mutableLongStateOf(computeWordStateSignature(initialAdjustedMs))
    }
    var renderAdjustedMs by remember(line.startTimeMs, words) {
        mutableLongStateOf(initialAdjustedMs)
    }

    // 离散三态着色按下一字起止边界精确休眠，仅当字态签名变化时触发 AnnotatedString 重建与 Text 重排
    LaunchedEffect(line.startTimeMs, words, isPlaying, effectiveRenderActive, lyricOffsetMs, smoothPositionProvider) {
        val nowMs = smoothPositionProvider() + lyricOffsetMs
        val initSig = computeWordStateSignature(nowMs)
        if (initSig != wordStateSig) {
            renderAdjustedMs = nowMs
            wordStateSig = initSig
        }
        if (isPlaying && effectiveRenderActive) {
            var curMs = nowMs
            while (isActive) {
                delay(computeNextWordBoundaryDelayMs(curMs))
                curMs = smoothPositionProvider() + lyricOffsetMs
                val nextSig = computeWordStateSignature(curMs)
                if (nextSig != wordStateSig) {
                    renderAdjustedMs = curMs
                    wordStateSig = nextSig
                }
            }
        }
    }

    val highlightColor = remember(accentPrimary, accentSecondary) {
        accentSecondary.readableOnDarkSurface(0.58f)
    }

    val annotated = remember(words, wordStateSig, highlightColor) {
        val sampleMs = renderAdjustedMs
        buildAnnotatedString {
            for (word in words) {
                val endMs = word.startTimeMs + word.durationMs.coerceAtLeast(1L)
                val sung = sampleMs >= endMs
                val singing = sampleMs in word.startTimeMs until endMs
                val color = when {
                    sung -> Color.White
                    singing -> highlightColor
                    else -> Color.White.copy(alpha = 0.44f)
                }
                withStyle(SpanStyle(color = color)) {
                    append(word.text)
                }
            }
        }
    }

    Text(
        text = annotated,
        fontSize = fontSizeSp.sp,
        lineHeight = (fontSizeSp * 1.32f).sp,
        fontWeight = FontWeight.ExtraBold
    )
}

@Composable
private fun CarRightSourceEdgeDock(
    activeDrawer: CarDrawerType?,
    accentColor: Color,
    onSelectSource: (CarDrawerType) -> Unit
) {
    val sourceItems = remember {
        listOf(
            CarDrawerType.PERSONAL_FM,
            CarDrawerType.DAILY_RECOMMEND,
            CarDrawerType.MY_LIBRARY,
            CarDrawerType.RADIO,
            CarDrawerType.CHARTS,
            CarDrawerType.SEARCH
        )
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color(0x9E0B1324),
        modifier = Modifier
            .width(86.dp)
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(24.dp))
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(vertical = 10.dp, horizontal = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            sourceItems.forEach { item ->
                val selected = activeDrawer == item
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (selected) accentColor.copy(alpha = 0.24f) else Color.Transparent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .softCardClickable(shape = RoundedCornerShape(16.dp), onClick = { onSelectSource(item) })
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 9.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.label,
                            tint = if (selected) accentColor else Color.White.copy(alpha = 0.82f),
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = item.label,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                            color = if (selected) accentColor else Color.White.copy(alpha = 0.78f),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CarBottomCompactSourceStrip(
    activeDrawer: CarDrawerType?,
    accentColor: Color,
    onSelectSource: (CarDrawerType) -> Unit
) {
    val sourceItems = remember {
        listOf(
            CarDrawerType.PERSONAL_FM,
            CarDrawerType.DAILY_RECOMMEND,
            CarDrawerType.MY_LIBRARY,
            CarDrawerType.RADIO,
            CarDrawerType.CHARTS,
            CarDrawerType.SEARCH
        )
    }
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = Color(0xAE0B1324),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(22.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            sourceItems.forEach { item ->
                val selected = activeDrawer == item
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) accentColor.copy(alpha = 0.22f) else Color.Transparent)
                        .softCardClickable(shape = RoundedCornerShape(14.dp), onClick = { onSelectSource(item) })
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = item.label,
                        tint = if (selected) accentColor else Color.White.copy(alpha = 0.82f),
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = item.label,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) accentColor else Color.White.copy(alpha = 0.78f),
                        maxLines = 1
                    )
                }
            }
        }
    }
}
