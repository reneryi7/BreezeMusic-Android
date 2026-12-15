package com.concept.music.ui.components

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricTimelineItem
import com.concept.music.data.model.Song
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.rememberIsScreenActiveAndVisible
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.CoverStyle
import com.concept.music.ui.viewmodel.LyricHighlightTheme
import com.concept.music.ui.viewmodel.PlayMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
internal fun CoverPlayerPageContent(
    song: Song,
    isPlaying: Boolean,
    coverStyle: CoverStyle,
    rotationProvider: () -> Float,
    roundedCoverMotionState: RoundedCoverMotionState? = null,
    lyricData: LyricData,
    currentLyricIndex: Int,
    currentPositionMs: Long,
    lyricPositionProvider: () -> Long = { currentPositionMs },
    rawPositionProvider: () -> Long = { currentPositionMs },
    durationMs: Long,
    showTranslation: Boolean,
    showTranslationButton: Boolean,
    showPhonetic: Boolean,
    showPhoneticButton: Boolean = false,
    lyricWordByWord: Boolean = true,
    lyricHighlightTheme: LyricHighlightTheme = LyricHighlightTheme.ICE_BLUE,
    isFavorite: Boolean,
    playMode: PlayMode,
    commentCount: Int,
    viperEnabled: Boolean,
    desktopLyricEnabled: Boolean,
    climaxStartMs: Long,
    climaxEndMs: Long,
    highlightClimaxRange: Boolean,
    accentPrimary: Color,
    accentSecondary: Color,
    showDoubleTapHeart: Boolean,
    onTriggerDoubleTapHeart: () -> Unit,
    onClearDoubleTapHeart: () -> Unit,
    onOpenLyricView: () -> Unit,
    onOpenLyricPoster: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenAudioEffect: () -> Unit,
    onToggleDesktopLyric: () -> Unit,
    onEnterLandscape: () -> Unit,
    onOpenMoreSheet: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onCyclePlayMode: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenComments: () -> Unit,
    onLongPressCover: () -> Unit = {},
    onCoverStagePositioned: (LayoutCoordinates) -> Unit = {},
    onVinylSwipeActiveChanged: (Boolean) -> Unit = {},
    isRenderActive: Boolean = true
) {
    val favBurstAnim = remember { Animatable(1f) }
    var prevFavState by remember { mutableStateOf(isFavorite) }
    LaunchedEffect(isFavorite) {
        if (isFavorite != prevFavState) {
            prevFavState = isFavorite
            if (isFavorite) {
                favBurstAnim.snapTo(0.75f)
                favBurstAnim.animateTo(1.18f, ConceptMotion.expressiveSpring())
                favBurstAnim.animateTo(1.0f, ConceptMotion.gentleBounceSpring())
            } else {
                favBurstAnim.animateTo(0.90f, tween(90))
                favBurstAnim.animateTo(1.0f, ConceptMotion.gentleBounceSpring())
            }
        }
    }
    val coverSwipeScope = rememberCoroutineScope()
    val coverDragX = remember {
        Animatable(
            initialValue = 0f,
            visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
        )
    }
    val vinylDiscAlpha = remember { Animatable(1f) }
    var isVinylDragging by remember { mutableStateOf(false) }
    var isVinylSwapping by remember { mutableStateOf(false) }
    var vinylSwapJob by remember { mutableStateOf<Job?>(null) }
    val latestCoverStyle by rememberUpdatedState(coverStyle)
    val latestOnNext by rememberUpdatedState(onNext)
    val latestOnPrevious by rememberUpdatedState(onPrevious)
    val isVinylTonearmLifted = coverStyle == CoverStyle.VINYL && (isVinylDragging || isVinylSwapping)
    val latestOnVinylSwipeActiveChanged by rememberUpdatedState(onVinylSwipeActiveChanged)
    LaunchedEffect(isVinylTonearmLifted) {
        latestOnVinylSwipeActiveChanged(isVinylTonearmLifted)
    }
    DisposableEffect(Unit) {
        onDispose { latestOnVinylSwipeActiveChanged(false) }
    }
    var scrubPreviewPositionMs by remember { mutableStateOf<Long?>(null) }

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 1. 封面大舞台（扩大点击触发进入歌词范围至整个中央舞台区域；黑胶模式下唱针固定抬起避让，仅唱片跟手滑切）
        val coverSwipeDensity = LocalDensity.current
        val coverSwipeHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
        val coverSwipeThresholdPx = remember(coverSwipeDensity) { with(coverSwipeDensity) { 64.dp.toPx() } }
        val coverSwipeMaxPx = remember(coverSwipeDensity) { with(coverSwipeDensity) { 110.dp.toPx() } }
        val vinylSlideOutPx = remember(coverSwipeDensity) { with(coverSwipeDensity) { 196.dp.toPx() } }
        val vinylSlideInPx = remember(coverSwipeDensity) { with(coverSwipeDensity) { 156.dp.toPx() } }
        LaunchedEffect(song.id) {
            if (!isVinylSwapping && abs(coverDragX.value) > 0.1f) {
                coverDragX.animateTo(
                    targetValue = 0f,
                    animationSpec = ConceptMotion.gentleBounceSpring(
                        visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                    )
                )
            }
        }
        LaunchedEffect(coverStyle) {
            if (coverStyle != CoverStyle.VINYL) {
                vinylSwapJob?.cancel()
                vinylSwapJob = null
                isVinylDragging = false
                isVinylSwapping = false
                if (vinylDiscAlpha.value < 0.99f) {
                    vinylDiscAlpha.snapTo(1f)
                }
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onPlaced(onCoverStagePositioned)
                .pointerInput(song.id, isFavorite) {
                    detectTapGestures(
                        onTap = { onOpenLyricView() },
                        onDoubleTap = {
                            coverSwipeHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            onTriggerDoubleTapHeart()
                        },
                        onLongPress = { onLongPressCover() }
                    )
                }
                .pointerInput(song.id, coverSwipeThresholdPx, coverSwipeMaxPx) {
                    var rawDragDx = 0f
                    var crossedThreshold = false
                    detectHorizontalDragGestures(
                        onDragStart = {
                            rawDragDx = 0f
                            crossedThreshold = false
                            if (latestCoverStyle == CoverStyle.VINYL) {
                                // 支持随时打断上一轮换碟，立即平稳接管拖拽并防御性抬针
                                vinylSwapJob?.cancel()
                                vinylSwapJob = null
                                isVinylSwapping = false
                                isVinylDragging = true
                                coverSwipeScope.launch {
                                    if (vinylDiscAlpha.value < 0.99f) vinylDiscAlpha.snapTo(1f)
                                }
                            }
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            rawDragDx += dragAmount * 0.72f
                            val dampened = (coverSwipeMaxPx * kotlin.math.tanh((rawDragDx / coverSwipeMaxPx).toDouble())).toFloat()
                            val nowCrossed = abs(dampened) >= coverSwipeThresholdPx
                            if (nowCrossed && !crossedThreshold) {
                                crossedThreshold = true
                                coverSwipeHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            } else if (!nowCrossed) {
                                crossedThreshold = false
                            }
                            coverSwipeScope.launch {
                                coverDragX.snapTo(dampened)
                            }
                        },
                        onDragCancel = {
                            rawDragDx = 0f
                            crossedThreshold = false
                            coverSwipeScope.launch {
                                coverDragX.animateTo(
                                    targetValue = 0f,
                                    animationSpec = ConceptMotion.gentleBounceSpring(
                                        visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                    )
                                )
                                isVinylDragging = false
                            }
                        },
                        onDragEnd = {
                            val finalDx = coverDragX.value
                            rawDragDx = 0f
                            crossedThreshold = false
                            if (latestCoverStyle == CoverStyle.VINYL) {
                                if (finalDx < -coverSwipeThresholdPx || finalDx > coverSwipeThresholdPx) {
                                    val dir = if (finalDx < 0f) -1f else 1f
                                    isVinylSwapping = true
                                    isVinylDragging = false
                                    vinylSwapJob?.cancel()
                                    lateinit var launchedSwapJob: Job
                                    launchedSwapJob = coverSwipeScope.launch {
                                        try {
                                            val fadeOutJob = launch {
                                                vinylDiscAlpha.animateTo(0f, tween(145, easing = FastOutSlowInEasing))
                                            }
                                            coverDragX.animateTo(
                                                targetValue = vinylSlideOutPx * dir,
                                                animationSpec = tween(150, easing = FastOutSlowInEasing)
                                            )
                                            fadeOutJob.join()
                                            if (dir < 0f) latestOnNext() else latestOnPrevious()
                                            coverDragX.snapTo(-vinylSlideInPx * dir)
                                            val fadeInJob = launch {
                                                vinylDiscAlpha.animateTo(1f, tween(190, easing = FastOutSlowInEasing))
                                            }
                                            coverDragX.animateTo(
                                                targetValue = 0f,
                                                animationSpec = ConceptMotion.gentleBounceSpring(
                                                    visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                                )
                                            )
                                            fadeInJob.join()
                                            delay(40L)
                                        } finally {
                                            withContext(NonCancellable) {
                                                if (vinylSwapJob === launchedSwapJob) {
                                                    if (vinylDiscAlpha.value < 0.99f) {
                                                        vinylDiscAlpha.snapTo(1f)
                                                    }
                                                    isVinylSwapping = false
                                                }
                                            }
                                        }
                                    }
                                    vinylSwapJob = launchedSwapJob
                                } else {
                                    coverSwipeScope.launch {
                                        coverDragX.animateTo(
                                            targetValue = 0f,
                                            animationSpec = ConceptMotion.gentleBounceSpring(
                                                visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                            )
                                        )
                                        isVinylDragging = false
                                    }
                                }
                            } else {
                                if (finalDx < -coverSwipeThresholdPx) {
                                    latestOnNext()
                                } else if (finalDx > coverSwipeThresholdPx) {
                                    latestOnPrevious()
                                }
                                coverSwipeScope.launch {
                                    coverDragX.animateTo(
                                        targetValue = 0f,
                                        animationSpec = ConceptMotion.gentleBounceSpring(
                                            visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                        )
                                    )
                                }
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            LaunchedEffect(showDoubleTapHeart) {
                if (showDoubleTapHeart) {
                    delay(750L)
                    onClearDoubleTapHeart()
                }
            }

            val isLargeScreen = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (coverStyle == CoverStyle.VINYL) {
                            // 黑胶模式外层容器严禁平移，确保唱臂与底座严格固定，仅由 MasterVinylTurntableView 内部平移黑胶盘体
                            translationX = 0f
                            rotationZ = 0f
                            rotationY = 0f
                            scaleX = 1f
                            scaleY = 1f
                        } else {
                            val dx = coverDragX.value
                            translationX = dx
                            rotationZ = (dx / 38f).coerceIn(-6.5f, 6.5f)
                            rotationY = (-dx / 28f).coerceIn(-9f, 9f)
                            val s = (1f - (abs(dx) / 2400f)).coerceIn(0.94f, 1f)
                            scaleX = s
                            scaleY = s
                            cameraDistance = 14f * density
                        }
                        clip = false
                    },
                contentAlignment = Alignment.Center
            ) {
                // 圆心严格居中对齐圆角封面中心（alignDiscToCenter = true）：按圆心距顶部配重锤(204dp)与右托架(180dp)等比约束缩放，零裁切
                val vinylScale = if (isLargeScreen) {
                    minOf(
                        (maxWidth * 0.86f) / 360.dp,
                        (maxHeight * 0.92f) / 408.dp
                    ).coerceIn(0.86f, 1.32f)
                } else {
                    minOf(
                        (maxWidth * 0.96f) / 360.dp,
                        (maxHeight * 0.96f) / 408.dp
                    ).coerceIn(0.78f, 1.04f)
                }
                val squareCoverSize = if (isLargeScreen) {
                    minOf(maxWidth * 0.72f, maxHeight * 0.84f).coerceIn(276.dp, 392.dp)
                } else {
                    276.dp
                }
                val quantizedVinylProgress by remember(rawPositionProvider, durationMs) {
                    derivedStateOf {
                        if (durationMs > 0L) {
                            ((rawPositionProvider() * 200L) / durationMs).coerceIn(0L, 200L) / 200f
                        } else {
                            0.32f
                        }
                    }
                }

                when (coverStyle) {
                    CoverStyle.VINYL -> {
                        MasterVinylTurntableView(
                            coverUrl = song.coverUrl,
                            isPlaying = isPlaying,
                            accentColor = accentPrimary,
                            rotationProvider = rotationProvider,
                            scale = vinylScale,
                            progressProvider = { quantizedVinylProgress },
                            alignDiscToCenter = true,
                            discDragXProvider = { coverDragX.value },
                            discAlphaProvider = { vinylDiscAlpha.value },
                            tonearmForceLifted = isVinylTonearmLifted
                        )
                    }
                    CoverStyle.SQUARE, CoverStyle.IMMERSIVE -> {
                        StaticRoundedSquareCoverView(
                            coverUrl = song.coverUrl,
                            isPlaying = isPlaying,
                            accentColor = accentPrimary,
                            secondaryAccentColor = accentSecondary,
                            motionState = roundedCoverMotionState,
                            coverSize = squareCoverSize,
                            cornerRadius = if (isLargeScreen) 38.dp else 30.dp
                        )
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = showDoubleTapHeart,
                    enter = scaleIn(initialScale = 0.5f, animationSpec = spring(dampingRatio = 0.5f)) + fadeIn(tween(100)),
                    exit = scaleOut(targetScale = 1.3f, animationSpec = tween(280)) + fadeOut(tween(280))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = null,
                        tint = Color(0xFFFF4D6D).copy(alpha = 0.92f),
                        modifier = Modifier.size(if (isLargeScreen) 108.dp else 88.dp)
                    )
                }
            }

            // 右侧三按钮恒定锚定在封面舞台右下角（第1：收藏，第2：添加到歌单，第3：歌词海报），紧邻下方固定三行预览歌词区
            val sideBtnBoxSize = if (isLargeScreen) 48.dp else 44.dp
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(bottom = if (isLargeScreen) 8.dp else 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (isLargeScreen) 10.dp else 4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(sideBtnBoxSize)
                        .clip(CircleShape)
                        .graphicsLayer {
                            val favScale = favBurstAnim.value
                            scaleX = favScale
                            scaleY = favScale
                        }
                        .softClickable(
                            pressScale = 0.82f,
                            onClick = {
                                coverSwipeHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                onToggleFavorite()
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    PlumpHeartCanvasIcon(
                        isFavorite = isFavorite,
                        color = if (isFavorite) Color(0xFFFF4D6D) else Color.White.copy(alpha = 0.88f),
                        modifier = Modifier.size(if (isLargeScreen) 28.dp else 22.dp)
                    )
                }

                val readableAccentPrimary = remember(accentPrimary) { accentPrimary.readableOnDarkSurface(0.45f) }

                Box(
                    modifier = Modifier
                        .size(sideBtnBoxSize)
                        .clip(CircleShape)
                        .softClickable(
                            pressScale = 0.84f,
                            onClick = onAddToPlaylist
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    PlumpPlaylistAddCanvasIcon(
                        color = Color.White.copy(alpha = 0.88f),
                        accentColor = readableAccentPrimary,
                        iconSize = if (isLargeScreen) 30.dp else 24.dp
                    )
                }

                Box(
                    modifier = Modifier
                        .size(sideBtnBoxSize)
                        .clip(CircleShape)
                        .softClickable(
                            pressScale = 0.84f,
                            onClick = onOpenLyricPoster
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    PlumpPosterSparkleCanvasIcon(
                        color = Color.White.copy(alpha = 0.86f),
                        accentColor = readableAccentPrimary,
                        iconSize = if (isLargeScreen) 27.dp else 22.dp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        // 2. 全宽沉浸式歌词预览区（固定三行视口高度，杜绝抬高上方封面与按钮，支持 1行/2行/≥3行超长混动滚动；无极拖动进度条时实时联动预览对应时间歌词）
        val previewScrubPos = scrubPreviewPositionMs
        val effectivePreviewIndex = remember(previewScrubPos, currentLyricIndex, lyricData) {
            if (previewScrubPos != null && lyricData.lines.isNotEmpty()) {
                lyricData.getLineIndexAt(previewScrubPos).coerceAtLeast(0)
            } else {
                currentLyricIndex
            }
        }
        val effectivePreviewPosMs = previewScrubPos ?: currentPositionMs
        val effectivePreviewPosProvider: () -> Long = remember(previewScrubPos, lyricPositionProvider) {
            if (previewScrubPos != null) {
                { previewScrubPos }
            } else {
                lyricPositionProvider
            }
        }
        FullWidthLyricPreviewSection(
            lyricData = lyricData,
            currentLyricIndex = effectivePreviewIndex,
            currentPositionMs = effectivePreviewPosMs,
            durationMs = durationMs,
            isPlaying = isPlaying && previewScrubPos == null,
            isRenderActive = isRenderActive,
            positionProvider = effectivePreviewPosProvider,
            showTranslation = showTranslation && showTranslationButton,
            showPhonetic = showPhonetic && showPhoneticButton,
            lyricWordByWord = lyricWordByWord,
            lyricHighlightTheme = lyricHighlightTheme,
            accentPrimary = accentPrimary,
            accentSecondary = accentSecondary,
            onLyricClick = onOpenLyricView
        )

        Spacer(modifier = Modifier.height(10.dp))

        // 3. 进度条上方功能栏：「横屏播放、桌面歌词、蝰蛇音效、带计数评论按钮、更多」
        // （已按需求将【音效与桌面歌词互换位置】、【评论与横屏播放互换位置】）
        val barAccentPrimary = remember(accentPrimary) { accentPrimary.readableOnDarkSurface(0.45f) }
        val barAccentSecondary = remember(accentSecondary) { accentSecondary.readableOnDarkSurface(0.48f) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            PlayerActionIconButton(
                onClick = onEnterLandscape
            ) {
                PlumpLandscapeModeCanvasIcon(
                    color = Color.White.copy(alpha = 0.88f),
                    accentColor = barAccentPrimary
                )
            }

            PlayerActionIconButton(
                onClick = onToggleDesktopLyric
            ) {
                Box(contentAlignment = Alignment.Center) {
                    PlumpDesktopLyricCanvasIcon(
                        enabled = desktopLyricEnabled,
                        color = if (desktopLyricEnabled) barAccentPrimary else Color.White.copy(alpha = 0.88f),
                        accentColor = barAccentSecondary
                    )
                    if (desktopLyricEnabled) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-2).dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(barAccentSecondary)
                        )
                    }
                }
            }

            PlayerActionIconButton(
                onClick = onOpenAudioEffect
            ) {
                Box(contentAlignment = Alignment.Center) {
                    PlumpAudioWaveCanvasIcon(
                        color = if (viperEnabled) barAccentPrimary else Color.White.copy(alpha = 0.88f),
                        accentColor = if (viperEnabled) barAccentSecondary else barAccentPrimary
                    )
                    if (viperEnabled) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-2).dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(barAccentSecondary)
                        )
                    }
                }
            }

            RedesignedCommentCountButton(
                commentCount = commentCount,
                accentColor = barAccentPrimary,
                onClick = onOpenComments
            )

            PlayerActionIconButton(
                onClick = onOpenMoreSheet
            ) {
                PlumpMoreDotsCanvasIcon(
                    color = Color.White.copy(alpha = 0.88f)
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // 4. 现代自然光学彗星拖尾进度条 + 圆润饱满五大播放控件
        PlayerControlsSection(
            currentPositionMs = currentPositionMs,
            positionProvider = rawPositionProvider,
            durationMs = durationMs,
            climaxStartMs = climaxStartMs,
            climaxEndMs = climaxEndMs,
            highlightClimaxRange = highlightClimaxRange,
            isPlaying = isPlaying,
            isRenderActive = isRenderActive,
            playMode = playMode,
            accentPrimary = accentPrimary,
            accentSecondary = accentSecondary,
            onSeekTo = onSeekTo,
            onScrubPreviewMsChange = { scrubPreviewPositionMs = it },
            onTogglePlay = onTogglePlay,
            onPrevious = onPrevious,
            onNext = onNext,
            onCyclePlayMode = onCyclePlayMode,
            onQueueClick = onOpenQueue
        )

        Spacer(modifier = Modifier.height(2.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FullWidthLyricPreviewSection(
    lyricData: LyricData,
    currentLyricIndex: Int,
    currentPositionMs: Long,
    durationMs: Long = 0L,
    isPlaying: Boolean = true,
    isRenderActive: Boolean = true,
    positionProvider: () -> Long = { currentPositionMs },
    showTranslation: Boolean,
    showPhonetic: Boolean,
    lyricWordByWord: Boolean = true,
    lyricHighlightTheme: LyricHighlightTheme = LyricHighlightTheme.ICE_BLUE,
    accentPrimary: Color,
    accentSecondary: Color = ConceptCyanAccent,
    onLyricClick: () -> Unit
) {
    val timeline = remember(lyricData, durationMs) {
        lyricData.buildTimeline(songDurationMs = durationMs)
    }
    val activeTimelineIndex = rememberActiveTimelineIndex(
        timeline = timeline,
        currentLyricIndex = currentLyricIndex,
        currentPositionMs = currentPositionMs,
        isPlaying = isPlaying,
        isRenderActive = isRenderActive,
        positionProvider = positionProvider
    )
    val activeTimelineItem = timeline.items.getOrNull(activeTimelineIndex)
    val activeInterlude = activeTimelineItem as? LyricTimelineItem.Interlude
    val activeVocalItem = activeTimelineItem as? LyricTimelineItem.Vocal

    val currentLineObj = activeVocalItem?.line ?: lyricData.lines.getOrNull(currentLyricIndex)
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val effectiveRenderActive = isRenderActive && isScreenVisible
    val density = LocalDensity.current
    val activePrimaryColor = if (lyricHighlightTheme == LyricHighlightTheme.DYNAMIC_COVER) {
        accentPrimary.readableOnDarkSurface(minLuminance = 0.46f)
    } else {
        Color(lyricHighlightTheme.primaryHex)
    }
    val activeSecondaryColor = if (lyricHighlightTheme == LyricHighlightTheme.DYNAMIC_COVER) {
        accentSecondary.readableOnDarkSurface(minLuminance = 0.50f)
    } else {
        Color(lyricHighlightTheme.secondaryHex)
    }

    val isLargeScreen = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    val transitionKey = activeTimelineItem?.stableKey ?: "fallback_${currentLyricIndex}"
    val lineEnterAnim = remember { Animatable(1f) }
    LaunchedEffect(transitionKey) {
        lineEnterAnim.snapTo(0f)
        lineEnterAnim.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        )
    }

    // 固定三行总高度容器（顶部对齐歌词海报按钮正下方区域），绝不随歌词长短被动抬高上方封面与右侧三按钮；
    // 解除外层紧贴矩形裁切并启用 ModulateAlpha，确保首行逐字光晕与独立歌词页同样自然四周发散不被切出方框
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (isLargeScreen) 114.dp else 92.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onLyricClick
            )
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .graphicsLayer {
                val p = lineEnterAnim.value
                translationY = (1f - p) * 12f
                alpha = (0.32f + 0.68f * p).coerceIn(0f, 1f)
                clip = false
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
        horizontalAlignment = Alignment.Start,
        verticalArrangement = if (activeInterlude != null) Arrangement.Center else Arrangement.Top
    ) {
        if (activeInterlude != null) {
            // 方案 A：三点作为独立的持久化歌词时间轴行，主行单独展示零跳变流光三点，下方副行柔和预告下一句即将开唱的歌词
            val dotDiameterDp = if (isLargeScreen) 12.dp else 10.dp
            val dotSpacingDp = if (isLargeScreen) 12.dp else 10.dp
            val haloTrimDp = dotDiameterDp * 1.1f
            val upcomingVocalText = activeInterlude.nextVocalLineIndex
                ?.let { lyricData.lines.getOrNull(it)?.text }
                ?.trim()
                .orEmpty()

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset(x = -haloTrimDp),
                contentAlignment = Alignment.CenterStart
            ) {
                SeamlessInterludeDots(
                    progressProvider = {
                        val dur = activeInterlude.durationMs
                        if (dur <= 0L) 1f
                        else ((positionProvider() - activeInterlude.startTimeMs).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    },
                    isActiveLine = true,
                    isPlaying = isPlaying,
                    isRenderActive = effectiveRenderActive,
                    dotDiameterDp = dotDiameterDp,
                    dotSpacingDp = dotSpacingDp,
                    activePrimaryColor = activePrimaryColor,
                    activeSecondaryColor = activeSecondaryColor
                )
            }

            if (upcomingVocalText.isNotBlank()) {
                Spacer(modifier = Modifier.height(if (isLargeScreen) 6.dp else 4.dp))
                Text(
                    text = upcomingVocalText,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = Color.White.copy(alpha = 0.66f),
                        fontSize = if (isLargeScreen) 18.sp else 15.sp,
                        lineHeight = if (isLargeScreen) 24.sp else 21.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        } else {
            val activeVocalIdx = activeVocalItem?.lyricLineIndex ?: currentLyricIndex
            val mainText = currentLineObj?.text?.takeIf { it.isNotBlank() }
                ?: com.concept.music.util.breezeText("轻触展开全屏歌词", "Tap for lyrics")
            val phoneticText = if (showPhonetic) currentLineObj?.phonetic?.takeIf { it.isNotBlank() } else null
            val subText = if (showTranslation && !currentLineObj?.translation.isNullOrBlank()) {
                currentLineObj?.translation.orEmpty()
            } else {
                lyricData.lines.getOrNull(activeVocalIdx + 1)?.text.orEmpty()
            }

            val mainFontSp = if (isLargeScreen) 23.5.sp else 19.5.sp
            val mainLineHeightSp = if (isLargeScreen) 32.sp else 26.5.sp
            val singleLinePx = with(density) { mainLineHeightSp.toPx() }.coerceAtLeast(1f)
            val threeLineViewportPx = singleLinePx * 3.05f
            val wordTopYMap = remember(activeVocalIdx, mainText) { mutableStateMapOf<Int, Float>() }
            val previewMeasurer = rememberTextMeasurer(cacheSize = 32)
            val previewBodyLarge = MaterialTheme.typography.bodyLarge
            val previewMainStyle = remember(previewBodyLarge, mainFontSp, mainLineHeightSp) {
                previewBodyLarge.copy(
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = mainFontSp,
                    lineHeight = mainLineHeightSp
                )
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val availWidthPx = if (constraints.hasBoundedWidth) constraints.maxWidth.coerceAtLeast(1) else 1080
                val estimatedMainHeightPx = remember(mainText, previewMainStyle, availWidthPx) {
                    previewMeasurer.measure(
                        text = mainText,
                        style = previewMainStyle,
                        constraints = Constraints(maxWidth = availWidthPx)
                    ).size.height
                }
                var measuredMainHeightPx by remember(activeVocalIdx, mainText, estimatedMainHeightPx) {
                    mutableIntStateOf(estimatedMainHeightPx)
                }

                val actualLineCount = remember(measuredMainHeightPx, singleLinePx) {
                    if (measuredMainHeightPx <= 0) 1
                    else (measuredMainHeightPx.toFloat() / singleLinePx).roundToInt().coerceAtLeast(1)
                }
                // 当主歌词行数 >= 3 行时（超长歌词），三行视口全部用于渲染当前句并开启混动滚动，不显示下一句或翻译
                val isSuperLongLyric = actualLineCount >= 3

                val maxScrollPx = (measuredMainHeightPx.toFloat() - threeLineViewportPx).coerceAtLeast(0f)
                var activeWordIdxForScroll by remember(activeVocalIdx, mainText) { mutableIntStateOf(0) }
                val targetScrollPx = if (!isSuperLongLyric || maxScrollPx <= 1f || currentLineObj == null) {
                    0f
                } else if (currentLineObj.hasWordTiming && currentLineObj.words.isNotEmpty() && lyricWordByWord) {
                    val activeWordY = wordTopYMap[activeWordIdxForScroll] ?: 0f
                    if (activeWordY <= singleLinePx * 0.85f) {
                        0f
                    } else {
                        (activeWordY - singleLinePx).coerceIn(0f, maxScrollPx)
                    }
                } else {
                    val nextStartMs = lyricData.lines.getOrNull(activeVocalIdx + 1)?.startTimeMs
                        ?: (currentLineObj.startTimeMs + 5000L)
                    val lineDurationMs = (currentLineObj.durationMs.takeIf { it > 0L }
                        ?: (nextStartMs - currentLineObj.startTimeMs)).coerceAtLeast(2500L)
                    val lineProgress = ((currentPositionMs - currentLineObj.startTimeMs).toFloat() / lineDurationMs.toFloat())
                        .coerceIn(0f, 1f)
                    val scrollFraction = ((lineProgress - 0.20f) / 0.68f).coerceIn(0f, 1f)
                    (scrollFraction * maxScrollPx).coerceIn(0f, maxScrollPx)
                }

                val animatedScrollYState = animateFloatAsState(
                    targetValue = if (isSuperLongLyric) targetScrollPx else 0f,
                    animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
                    label = "superLongLyricScrollY"
                )

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.Start
                ) {
                    if (!phoneticText.isNullOrBlank() && actualLineCount == 1) {
                        Text(
                            text = phoneticText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = activePrimaryColor.copy(alpha = 0.88f),
                                fontSize = if (isLargeScreen) 15.sp else 12.5.sp,
                                lineHeight = if (isLargeScreen) 19.sp else 16.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                    }

                    // 常规 1~2 行歌词零裁切自由散发自然光晕；仅超长 ≥3 行混动滚动时按滚动边界动态保留 18dp 辉光安全缓冲，
                    // 彻底根除紧贴单行字高硬裁切造成的矩形方框光晕缺陷，同时零额外离屏 FBO 开销
                    val lyricViewportClipMod = if (isSuperLongLyric) {
                        Modifier.drawWithContent {
                            val scrollY = animatedScrollYState.value
                            val horizBleed = 18.dp.toPx()
                            val topBleed = if (scrollY <= 1f) 18.dp.toPx() else 0f
                            val bottomBleed = if (scrollY >= maxScrollPx - 1f) 18.dp.toPx() else 0f
                            clipRect(
                                left = -horizBleed,
                                top = -topBleed,
                                right = size.width + horizBleed,
                                bottom = size.height + bottomBleed
                            ) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    } else {
                        Modifier
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(lyricViewportClipMod)
                            .layout { measurable, constraints ->
                                val unboundedConstraints = constraints.copy(
                                    minHeight = 0,
                                    maxHeight = Constraints.Infinity
                                )
                                val placeable = measurable.measure(unboundedConstraints)
                                val maxViewportHeightPx = threeLineViewportPx.roundToInt()
                                val viewportHeight = placeable.height.coerceAtMost(maxViewportHeightPx)
                                layout(placeable.width, viewportHeight) {
                                    val yOffset = if (placeable.height > maxViewportHeightPx) {
                                        -animatedScrollYState.value.roundToInt()
                                    } else {
                                        0
                                    }
                                    placeable.placeRelative(0, yOffset)
                                }
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { measuredSize ->
                                    if (measuredSize.height > 0 && measuredMainHeightPx != measuredSize.height) {
                                        measuredMainHeightPx = measuredSize.height
                                    }
                                }
                        ) {
                            if (currentLineObj != null && currentLineObj.hasWordTiming && currentLineObj.words.isNotEmpty() && lyricWordByWord) {
                                IsolatedPreviewKaraokeFlowRow(
                                    line = currentLineObj,
                                    currentPositionMs = currentPositionMs,
                                    isPlaying = isPlaying,
                                    effectiveRenderActive = effectiveRenderActive,
                                    positionProvider = positionProvider,
                                    activePrimaryColor = activePrimaryColor,
                                    activeSecondaryColor = activeSecondaryColor,
                                    mainFontSp = mainFontSp,
                                    mainLineHeightSp = mainLineHeightSp,
                                    isSuperLongLyric = isSuperLongLyric,
                                    wordTopYMap = wordTopYMap,
                                    maxWordWidthPx = availWidthPx,
                                    onActiveWordIndexChanged = { idx ->
                                        if (activeWordIdxForScroll != idx) {
                                            activeWordIdxForScroll = idx
                                        }
                                    }
                                )
                            } else {
                                Text(
                                    text = mainText,
                                    style = previewMainStyle.copy(
                                        color = if (currentLineObj != null) activePrimaryColor else Color.White
                                    ),
                                    maxLines = Int.MAX_VALUE,
                                    overflow = TextOverflow.Clip,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }

                    // 仅当主歌词为 1 行或 2 行时，在下方展示独立副行（翻译或下一句预告），彻底与间奏三点分离
                    if (!isSuperLongLyric && subText.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = subText,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = Color.White.copy(alpha = 0.68f),
                                fontSize = if (isLargeScreen) 18.sp else 15.sp,
                                lineHeight = if (isLargeScreen) 24.sp else 21.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerControlsSection(
    currentPositionMs: Long,
    positionProvider: () -> Long = { currentPositionMs },
    durationMs: Long,
    climaxStartMs: Long = 0L,
    climaxEndMs: Long = 0L,
    highlightClimaxRange: Boolean = false,
    isPlaying: Boolean,
    isRenderActive: Boolean = true,
    playMode: PlayMode,
    accentPrimary: Color = ConceptPrimary,
    accentSecondary: Color = ConceptCyanAccent,
    onSeekTo: (Long) -> Unit,
    onScrubPreviewMsChange: ((Long?) -> Unit)? = null,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onCyclePlayMode: () -> Unit,
    onQueueClick: () -> Unit
) {
    val context = LocalContext.current
    var isInteractingWithBar by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestOnSeekTo by rememberUpdatedState(onSeekTo)
    val latestOnScrubPreviewMsChange by rememberUpdatedState(onScrubPreviewMsChange)
    var settledSeekTargetMs by remember { mutableLongStateOf(-1L) }
    var settledSeekTimestampMs by remember { mutableLongStateOf(0L) }

    fun sampleWithSeekHold(): Long {
        val rawPos = positionProvider()
        val nowElapsed = android.os.SystemClock.elapsedRealtime()
        return if (settledSeekTargetMs >= 0L && nowElapsed - settledSeekTimestampMs in 0L..550L) {
            if (kotlin.math.abs(rawPos - settledSeekTargetMs) <= 800L) {
                settledSeekTargetMs = -1L
                rawPos
            } else {
                settledSeekTargetMs
            }
        } else {
            settledSeekTargetMs = -1L
            rawPos
        }
    }

    val readableControlAccent = remember(accentPrimary) { accentPrimary.readableOnDarkSurface(0.45f) }
    val isLargeScreen = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 将 15Hz 进度采样严格隔离在进度条与时间栏子组件内部，底部 5 个播控按钮播放全程 0 次重组
        IsolatedProgressBarAndTimeRow(
            currentPositionMs = currentPositionMs,
            durationMs = durationMs,
            positionProvider = positionProvider,
            isPlaying = isPlaying,
            isRenderActive = isRenderActive,
            climaxStartMs = climaxStartMs,
            climaxEndMs = climaxEndMs,
            highlightClimaxRange = highlightClimaxRange,
            accentPrimary = accentPrimary,
            accentSecondary = accentSecondary,
            readableControlAccent = readableControlAccent,
            isLargeScreen = isLargeScreen,
            isInteractingWithBar = isInteractingWithBar,
            dragFraction = dragFraction,
            sampleWithSeekHold = { sampleWithSeekHold() },
            onDragStart = { startFrac ->
                val clampedFrac = startFrac.coerceIn(0f, 1f)
                isInteractingWithBar = true
                dragFraction = clampedFrac
                latestOnScrubPreviewMsChange?.invoke((clampedFrac * latestDurationMs).toLong())
            },
            onDrag = { newFrac ->
                val clampedFrac = newFrac.coerceIn(0f, 1f)
                dragFraction = clampedFrac
                latestOnScrubPreviewMsChange?.invoke((clampedFrac * latestDurationMs).toLong())
            },
            onDragEnd = {
                val targetMs = (dragFraction * latestDurationMs).toLong().coerceIn(0L, latestDurationMs.coerceAtLeast(0L))
                settledSeekTargetMs = targetMs
                settledSeekTimestampMs = android.os.SystemClock.elapsedRealtime()
                latestOnSeekTo(targetMs)
                isInteractingWithBar = false
                latestOnScrubPreviewMsChange?.invoke(null)
            },
            onDragCancel = {
                isInteractingWithBar = false
                latestOnScrubPreviewMsChange?.invoke(null)
            }
        )

        Spacer(modifier = Modifier.height(if (isLargeScreen) 14.dp else 10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AnimatedPlayModeButton(
                playMode = playMode,
                accentColor = readableControlAccent,
                onClick = {
                    onCyclePlayMode()
                    val nextDesc = if (com.concept.music.util.AppLanguageManager.isEnglishUiNow) {
                        when (playMode) {
                            PlayMode.REPEAT_ALL -> "Repeat One"
                            PlayMode.REPEAT_ONE -> "Shuffle"
                            PlayMode.SHUFFLE -> "Repeat All"
                        }
                    } else {
                        when (playMode) {
                            PlayMode.REPEAT_ALL -> "已切换为单曲循环"
                            PlayMode.REPEAT_ONE -> "已切换为随机播放"
                            PlayMode.SHUFFLE -> "已切换为列表循环"
                        }
                    }
                    Toast.makeText(context, nextDesc, Toast.LENGTH_SHORT).show()
                }
            )

            RedrawnSkipButton(
                isNext = false,
                onClick = onPrevious
            )

            AnimatedPlayPauseCenterButton(
                isPlaying = isPlaying,
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                isRenderActive = isRenderActive,
                onClick = onTogglePlay
            )

            RedrawnSkipButton(
                isNext = true,
                onClick = onNext
            )

            RedrawnQueueButton(
                accentColor = readableControlAccent,
                onClick = onQueueClick
            )
        }
    }
}

@Composable
private fun IsolatedProgressBarAndTimeRow(
    currentPositionMs: Long,
    durationMs: Long,
    positionProvider: () -> Long,
    isPlaying: Boolean,
    isRenderActive: Boolean,
    climaxStartMs: Long,
    climaxEndMs: Long,
    highlightClimaxRange: Boolean,
    accentPrimary: Color,
    accentSecondary: Color,
    readableControlAccent: Color,
    isLargeScreen: Boolean,
    isInteractingWithBar: Boolean,
    dragFraction: Float,
    sampleWithSeekHold: () -> Long,
    onDragStart: (Float) -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit
) {
    val sampledPositionMsState = remember { mutableLongStateOf(sampleWithSeekHold()) }
    LaunchedEffect(currentPositionMs) {
        if (!isInteractingWithBar) {
            sampledPositionMsState.longValue = sampleWithSeekHold()
        }
    }
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    // 原生满帧 VSYNC 进度采样（仅在 Canvas 绘制阶段读取，秒级时间文案通过 derivedStateOf 门控，全程 0 重组却可 60/120fps 逐像素顺滑推进）
    LaunchedEffect(isPlaying, isScreenVisible, isRenderActive, isInteractingWithBar, positionProvider) {
        if (isPlaying && isScreenVisible && isRenderActive && !isInteractingWithBar) {
            while (isActive) {
                withFrameMillis {
                    sampledPositionMsState.longValue = sampleWithSeekHold()
                }
            }
        } else if (!isInteractingWithBar) {
            sampledPositionMsState.longValue = sampleWithSeekHold()
        }
    }

    val currentSecond by remember(isInteractingWithBar, dragFraction, durationMs) {
        derivedStateOf {
            val ms = if (isInteractingWithBar) {
                (dragFraction * durationMs).toLong()
            } else {
                sampledPositionMsState.longValue
            }
            ms / 1000L
        }
    }
    val currentTimeText = remember(currentSecond) { formatDuration(currentSecond * 1000L) }
    val totalTimeText = remember(durationMs / 1000L) { formatDuration(durationMs) }
    val fractionProvider: () -> Float = remember(isInteractingWithBar, dragFraction, durationMs) {
        {
            if (isInteractingWithBar) {
                dragFraction.coerceIn(0f, 1f)
            } else if (durationMs > 0L) {
                (sampledPositionMsState.longValue.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
        }
    }

    CometTailProgressBar(
        fraction = if (isInteractingWithBar) dragFraction else 0f,
        fractionProvider = fractionProvider,
        isPlaying = isPlaying,
        isInteracting = isInteractingWithBar,
        currentTimeText = currentTimeText,
        totalTimeText = totalTimeText,
        climaxStartFrac = if (durationMs > 0L && climaxEndMs > climaxStartMs) {
            (climaxStartMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else 0f,
        climaxEndFrac = if (durationMs > 0L && climaxEndMs > climaxStartMs) {
            (climaxEndMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else 0f,
        highlightClimaxRange = highlightClimaxRange,
        accentPrimary = accentPrimary,
        accentSecondary = accentSecondary,
        animateEffect = isRenderActive,
        onDragStart = onDragStart,
        onDrag = onDrag,
        onDragEnd = {
            sampledPositionMsState.longValue = (dragFraction * durationMs).toLong().coerceIn(0L, durationMs.coerceAtLeast(0L))
            onDragEnd()
        },
        onDragCancel = onDragCancel
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = currentTimeText,
            style = MaterialTheme.typography.bodySmall.copy(
                color = if (isInteractingWithBar) readableControlAccent else Color.White.copy(alpha = 0.60f),
                fontSize = if (isLargeScreen) 13.5.sp else 11.5.sp,
                fontWeight = if (isInteractingWithBar) FontWeight.Bold else FontWeight.Medium
            )
        )
        Text(
            text = totalTimeText,
            style = MaterialTheme.typography.bodySmall.copy(
                color = Color.White.copy(alpha = 0.60f),
                fontSize = if (isLargeScreen) 13.5.sp else 11.5.sp,
                fontWeight = FontWeight.Medium
            )
        )
    }
}

/**
 * 局部隔离的 120Hz 逐字流光预览行：
 * - 将 `withFrameMillis` 高频位置采样圈定在本组件内部，避免外层 3 行预览容器（音译/翻译/副行/容器动效）每帧重组；
 * - 逐字拆分至独立 `PreviewKaraokeWordCell`：已唱完 (`progress == 1f`) 与未唱到 (`progress == 0f`) 的字块参数恒定，
 *   Compose 自动跳过重组，每帧仅重绘当前正在演唱的 1 个字块。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IsolatedPreviewKaraokeFlowRow(
    line: com.concept.music.data.model.LyricLine,
    currentPositionMs: Long,
    isPlaying: Boolean,
    effectiveRenderActive: Boolean,
    positionProvider: () -> Long,
    activePrimaryColor: Color,
    activeSecondaryColor: Color,
    mainFontSp: androidx.compose.ui.unit.TextUnit,
    mainLineHeightSp: androidx.compose.ui.unit.TextUnit,
    isSuperLongLyric: Boolean,
    wordTopYMap: MutableMap<Int, Float>,
    maxWordWidthPx: Int = 0,
    onActiveWordIndexChanged: (Int) -> Unit
) {
    val dimColor = remember { Color.White.copy(alpha = 0.44f) }
    val onWordTopY: ((Int, Float) -> Unit)? = remember(isSuperLongLyric, wordTopYMap) {
        if (isSuperLongLyric) {
            { idx, topY -> wordTopYMap[idx] = topY }
        } else {
            null
        }
    }
    com.concept.music.ui.lyric.UnifiedKaraokeLineCanvas(
        words = line.words,
        initialPositionMs = currentPositionMs,
        isPlaying = isPlaying,
        isRenderActive = effectiveRenderActive,
        lyricPositionProvider = positionProvider,
        fontSizeSp = mainFontSp.value,
        lineHeightSp = mainLineHeightSp.value,
        horizontalArrangement = Arrangement.Start,
        activePrimaryColor = activePrimaryColor,
        activeSecondaryColor = activeSecondaryColor,
        dimColor = dimColor,
        spec = com.concept.music.ui.lyric.LyricMotionSpec.DEDICATED_PAGE,
        isSuperLongLyric = isSuperLongLyric,
        onWordTopY = onWordTopY,
        onActiveWordIndexChanged = if (isSuperLongLyric) onActiveWordIndexChanged else null
    )
}
