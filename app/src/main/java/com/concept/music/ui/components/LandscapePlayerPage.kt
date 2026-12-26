package com.concept.music.ui.components

import android.os.Build
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricLine
import com.concept.music.data.model.LyricTimelineItem
import com.concept.music.data.model.Song
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.applyQuantizedSymmetricalBlur
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.CoverStyle
import com.concept.music.ui.viewmodel.LyricAlignment
import com.concept.music.ui.viewmodel.LyricHighlightTheme
import com.concept.music.ui.viewmodel.PlayMode
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

internal data class LandscapeLyricAlignmentLayout(
    val columnAlignment: Alignment.Horizontal,
    val textAlign: TextAlign,
    val flowArrangement: Arrangement.Horizontal,
    val transformOriginX: Float,
    val listStartPaddingDp: Float,
    val listEndPaddingDp: Float
)

internal fun resolveLandscapeLyricAlignmentLayout(
    alignment: LyricAlignment,
    isTabletLandscape: Boolean
): LandscapeLyricAlignmentLayout {
    val defaultEnd = if (isTabletLandscape) 44f else 36f
    val rightActionReserve = if (isTabletLandscape) 48f else 40f
    return when (alignment) {
        LyricAlignment.LEFT -> LandscapeLyricAlignmentLayout(
            columnAlignment = Alignment.Start,
            textAlign = TextAlign.Start,
            flowArrangement = Arrangement.Start,
            transformOriginX = 0f,
            listStartPaddingDp = 0f,
            listEndPaddingDp = defaultEnd
        )
        LyricAlignment.CENTER -> LandscapeLyricAlignmentLayout(
            columnAlignment = Alignment.CenterHorizontally,
            textAlign = TextAlign.Center,
            flowArrangement = Arrangement.Center,
            transformOriginX = 0.5f,
            listStartPaddingDp = defaultEnd,
            listEndPaddingDp = defaultEnd
        )
        LyricAlignment.RIGHT -> LandscapeLyricAlignmentLayout(
            columnAlignment = Alignment.End,
            textAlign = TextAlign.End,
            flowArrangement = Arrangement.End,
            transformOriginX = 1f,
            listStartPaddingDp = 0f,
            listEndPaddingDp = rightActionReserve
        )
    }
}

/**
 * 现代沉浸式全屏横屏播放页面 (LandscapePlayerPage)：
 * 1. 界面视觉重心聚焦于「大画幅 3D 专辑封面 / 拟真黑胶」与「全高 KRC 逐字流光歌词」左右合体舞台；
 * 2. 彻底重构左下方歌名与歌手布局：采用「上歌名 + 下歌手」双层独立无限跑马灯结构（`iterations = Int.MAX_VALUE`），
 *    彻底根治歌手名过长挤占导致短歌名（如 Vibe）宽度归零消失、以及跑马灯滚动 3 次后半截停滞（如 Need Som）的问题；
 * 3. 支持长按封面快捷呼出高清原图预览与纯图标下载按钮；
 * 4. 针对平板横屏（`isTabletLandscapePlayer`）深度自适应：放大封面与控播坞尺寸、收敛纵向间距消除断层，
 *    并无感融合封面页专属辅助工具栏（音质切换、加入歌单、歌词海报、桌面歌词、蝰蛇音效、评论计数、更多设置），清除重复按钮。
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun LandscapePlayerPage(
    song: Song,
    isPlaying: Boolean,
    currentPositionMs: Long,
    rawPositionMs: Long,
    durationMs: Long,
    lyricPositionProvider: () -> Long = { currentPositionMs },
    rawPositionProvider: () -> Long = { rawPositionMs },
    playMode: PlayMode,
    coverStyle: CoverStyle = CoverStyle.SQUARE,
    portraitCoverStyle: CoverStyle = coverStyle,
    rotationProvider: () -> Float = { 0f },
    playerBackgroundStyle: PlayerBackgroundStyle = PlayerBackgroundStyle.COVER_BLUR,
    landscapeImmersiveBackgroundStyle: PlayerBackgroundStyle? = null,
    lyricData: LyricData,
    currentLyricIndex: Int,
    isFavorite: Boolean,
    showTranslation: Boolean,
    showTranslationButton: Boolean,
    showPhonetic: Boolean,
    showPhoneticButton: Boolean,
    lyricFontSize: Float,
    lyricTranslationScale: Float,
    lyricAlignment: LyricAlignment = LyricAlignment.LEFT,
    lyricWordByWord: Boolean,
    lyricBlurEnabled: Boolean,
    lyricBlurIntensity: Float,
    lyricLineSpacing: Float,
    lyricHighlightTheme: LyricHighlightTheme,
    climaxStartMs: Long,
    climaxEndMs: Long,
    highlightClimaxRange: Boolean,
    accentPrimary: Color = ConceptPrimary,
    accentSecondary: Color = ConceptCyanAccent,
    currentQualityLabel: String = "",
    commentCount: Int = 0,
    viperEnabled: Boolean = false,
    desktopLyricEnabled: Boolean = false,
    onExitLandscape: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekToLyricLine: (Int) -> Unit,
    onToggleFavorite: () -> Unit,
    onCyclePlayMode: () -> Unit,
    onOpenQueue: () -> Unit,
    onToggleTranslation: () -> Unit,
    onTogglePhonetic: () -> Unit,
    onOpenLyricSettings: () -> Unit,
    onSelectCoverStyle: (CoverStyle) -> Unit = {},
    onSelectPlayerBackgroundStyle: (PlayerBackgroundStyle) -> Unit = {},
    onSelectLandscapeImmersiveBackgroundStyle: (PlayerBackgroundStyle?) -> Unit = {},
    onLongPressCover: () -> Unit = {},
    onQualityClick: () -> Unit = {},
    onAddToPlaylist: () -> Unit = {},
    onOpenLyricPoster: () -> Unit = {},
    onToggleDesktopLyric: () -> Unit = {},
    onOpenAudioEffect: () -> Unit = {},
    onOpenComments: () -> Unit = {},
    onOpenMoreSheet: () -> Unit = {},
    onCoverStagePositioned: (LayoutCoordinates) -> Unit = {},
    onVinylSwipeActiveChanged: (Boolean) -> Unit = {},
    isRenderActive: Boolean = true
) {
    val context = LocalContext.current
    val adaptiveInfo = LocalConceptAdaptiveInfo.current
    val isTabletLandscape = adaptiveInfo.isLargeScreenDevice
    var showBgPickerMenu by remember { mutableStateOf(false) }
    val isPortraitImmersiveMode = portraitCoverStyle == CoverStyle.IMMERSIVE
    var coverSwitchHintText by remember { mutableStateOf<String?>(null) }
    var coverSwitchHintSeq by remember { mutableIntStateOf(0) }
    LaunchedEffect(coverSwitchHintSeq) {
        if (coverSwitchHintSeq > 0) {
            delay(1350L)
            coverSwitchHintText = null
        }
    }
    val topBarHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current

    val readableAccentPrimary = remember(accentPrimary) { accentPrimary.readableOnDarkSurface(0.46f) }
    val readableAccentSecondary = remember(accentSecondary) { accentSecondary.readableOnDarkSurface(0.50f) }

    val activePrimaryColor = if (lyricHighlightTheme == LyricHighlightTheme.DYNAMIC_COVER) {
        readableAccentPrimary
    } else {
        Color(lyricHighlightTheme.primaryHex)
    }
    val activeSecondaryColor = if (lyricHighlightTheme == LyricHighlightTheme.DYNAMIC_COVER) {
        readableAccentSecondary
    } else {
        Color(lyricHighlightTheme.secondaryHex)
    }

    // 横屏同时支持手机与平板在「拟真黑胶唱盘」与「圆角立体封面」之间一键平滑切换；
    // 处于黑胶态时自动挂起圆角封面色散动画，避免无意义的后台帧循环
    val isVinylLandscapeCover = coverStyle == CoverStyle.VINYL
    val isUsingRoundedLandscapeCover = !isVinylLandscapeCover
    val coverMotionState = rememberRoundedCoverMotionState(
        isPlaying = isPlaying,
        songKey = song.id.ifBlank { song.coverUrl },
        activeAndVisible = isRenderActive && isUsingRoundedLandscapeCover
    )

    val coverPlayScaleState = animateFloatAsState(
        targetValue = if (isPlaying) 1.0f else 0.92f,
        animationSpec = ConceptMotion.gentleBounceSpring(),
        label = "landscapeCoverPlayScale"
    )

    val effectiveLyricFontSize = if (isTabletLandscape) (lyricFontSize + 2f).coerceAtMost(36f) else lyricFontSize

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                horizontal = if (isTabletLandscape) 36.dp else 24.dp,
                vertical = if (isTabletLandscape) 18.dp else 8.dp
            )
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // =========================================================================
            // 左区 (weight 0.46f)：大尺寸主角封面 + 底部沉降式统一控播舞台
            // =========================================================================
            val favBurstScaleState = animateFloatAsState(
                targetValue = if (isFavorite) 1.14f else 1.0f,
                animationSpec = ConceptMotion.expressiveSpring(),
                label = "landCoverFavScale"
            )
            Column(
                modifier = Modifier
                    .weight(if (isTabletLandscape) 0.47f else 0.45f)
                    .fillMaxHeight()
                    .padding(
                        start = if (isTabletLandscape) 12.dp else 0.dp,
                        end = if (isTabletLandscape) 22.dp else 16.dp,
                        top = if (isTabletLandscape) 24.dp else 0.dp,
                        bottom = if (isTabletLandscape) 6.dp else 0.dp
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                val landCoverSwipeScope = rememberCoroutineScope()
                val landCoverDragX = remember {
                    Animatable(
                        initialValue = 0f,
                        visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                    )
                }
                val landVinylDiscAlpha = remember { Animatable(1f) }
                var isLandVinylDragging by remember { mutableStateOf(false) }
                var isLandVinylSwapping by remember { mutableStateOf(false) }
                var landVinylSwapJob by remember { mutableStateOf<Job?>(null) }
                val latestIsVinylLandscape by rememberUpdatedState(isVinylLandscapeCover)
                val latestLandOnNext by rememberUpdatedState(onNext)
                val latestLandOnPrevious by rememberUpdatedState(onPrevious)
                val isLandVinylTonearmLifted = isVinylLandscapeCover && (isLandVinylDragging || isLandVinylSwapping)
                val latestOnLandVinylSwipeActiveChanged by rememberUpdatedState(onVinylSwipeActiveChanged)
                LaunchedEffect(isLandVinylTonearmLifted) {
                    latestOnLandVinylSwipeActiveChanged(isLandVinylTonearmLifted)
                }
                DisposableEffect(Unit) {
                    onDispose { latestOnLandVinylSwipeActiveChanged(false) }
                }
                val landDensity = LocalDensity.current
                val landHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
                val landSwipeThresholdPx = remember(landDensity) { with(landDensity) { 64.dp.toPx() } }
                val landSwipeMaxPx = remember(landDensity) { with(landDensity) { 104.dp.toPx() } }
                val landVinylSlideOutPx = remember(landDensity) { with(landDensity) { 184.dp.toPx() } }
                val landVinylSlideInPx = remember(landDensity) { with(landDensity) { 148.dp.toPx() } }
                LaunchedEffect(song.id) {
                    if (!isLandVinylSwapping && abs(landCoverDragX.value) > 0.1f) {
                        landCoverDragX.animateTo(
                            targetValue = 0f,
                            animationSpec = ConceptMotion.gentleBounceSpring(
                                visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                            )
                        )
                    }
                }
                LaunchedEffect(isVinylLandscapeCover) {
                    if (!isVinylLandscapeCover) {
                        landVinylSwapJob?.cancel()
                        landVinylSwapJob = null
                        isLandVinylDragging = false
                        isLandVinylSwapping = false
                        if (landVinylDiscAlpha.value < 0.99f) {
                            landVinylDiscAlpha.snapTo(1f)
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(max = if (isTabletLandscape) 460.dp else 360.dp)
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 4.dp)
                        .onPlaced(onCoverStagePositioned)
                        .pointerInput(song.id) {
                            detectTapGestures(
                                onDoubleTap = {
                                    landHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                    onToggleFavorite()
                                },
                                onLongPress = { onLongPressCover() }
                            )
                        }
                        .pointerInput(song.id, landSwipeThresholdPx, landSwipeMaxPx) {
                            var rawDx = 0f
                            var crossed = false
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    rawDx = 0f
                                    crossed = false
                                    if (latestIsVinylLandscape) {
                                        landVinylSwapJob?.cancel()
                                        landVinylSwapJob = null
                                        isLandVinylSwapping = false
                                        isLandVinylDragging = true
                                        landCoverSwipeScope.launch {
                                            if (landVinylDiscAlpha.value < 0.99f) landVinylDiscAlpha.snapTo(1f)
                                        }
                                    }
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    rawDx += dragAmount * 0.72f
                                    val dampened = (landSwipeMaxPx * kotlin.math.tanh((rawDx / landSwipeMaxPx).toDouble())).toFloat()
                                    val nowCrossed = abs(dampened) >= landSwipeThresholdPx
                                    if (nowCrossed && !crossed) {
                                        crossed = true
                                        landHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                    } else if (!nowCrossed) {
                                        crossed = false
                                    }
                                    landCoverSwipeScope.launch { landCoverDragX.snapTo(dampened) }
                                },
                                onDragCancel = {
                                    rawDx = 0f
                                    crossed = false
                                    landCoverSwipeScope.launch {
                                        landCoverDragX.animateTo(
                                            targetValue = 0f,
                                            animationSpec = ConceptMotion.gentleBounceSpring(
                                                visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                            )
                                        )
                                        isLandVinylDragging = false
                                    }
                                },
                                onDragEnd = {
                                    val finalDx = landCoverDragX.value
                                    rawDx = 0f
                                    crossed = false
                                    if (latestIsVinylLandscape) {
                                        if (finalDx < -landSwipeThresholdPx || finalDx > landSwipeThresholdPx) {
                                            val dir = if (finalDx < 0f) -1f else 1f
                                            isLandVinylSwapping = true
                                            isLandVinylDragging = false
                                            landVinylSwapJob?.cancel()
                                            lateinit var launchedLandSwapJob: kotlinx.coroutines.Job
                                            launchedLandSwapJob = landCoverSwipeScope.launch {
                                                try {
                                                    val fadeOutJob = launch {
                                                        landVinylDiscAlpha.animateTo(0f, tween(145, easing = FastOutSlowInEasing))
                                                    }
                                                    landCoverDragX.animateTo(
                                                        targetValue = landVinylSlideOutPx * dir,
                                                        animationSpec = tween(150, easing = FastOutSlowInEasing)
                                                    )
                                                    fadeOutJob.join()
                                                    if (dir < 0f) latestLandOnNext() else latestLandOnPrevious()
                                                    landCoverDragX.snapTo(-landVinylSlideInPx * dir)
                                                    val fadeInJob = launch {
                                                        landVinylDiscAlpha.animateTo(1f, tween(190, easing = FastOutSlowInEasing))
                                                    }
                                                    landCoverDragX.animateTo(
                                                        targetValue = 0f,
                                                        animationSpec = ConceptMotion.gentleBounceSpring(
                                                            visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                                        )
                                                    )
                                                    fadeInJob.join()
                                                    delay(40L)
                                                } finally {
                                                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                                                        if (landVinylSwapJob === launchedLandSwapJob) {
                                                            if (landVinylDiscAlpha.value < 0.99f) {
                                                                landVinylDiscAlpha.snapTo(1f)
                                                            }
                                                            isLandVinylSwapping = false
                                                        }
                                                    }
                                                }
                                            }
                                            landVinylSwapJob = launchedLandSwapJob
                                        } else {
                                            landCoverSwipeScope.launch {
                                                landCoverDragX.animateTo(
                                                    targetValue = 0f,
                                                    animationSpec = ConceptMotion.gentleBounceSpring(
                                                        visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                                    )
                                                )
                                                isLandVinylDragging = false
                                            }
                                        }
                                    } else {
                                        if (finalDx < -landSwipeThresholdPx) {
                                            latestLandOnNext()
                                        } else if (finalDx > landSwipeThresholdPx) {
                                            latestLandOnPrevious()
                                        }
                                        landCoverSwipeScope.launch {
                                            landCoverDragX.animateTo(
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
                    BoxWithConstraints(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                if (isVinylLandscapeCover) {
                                    // 横屏黑胶外层静止，确保唱臂云台固定在机身，仅由唱盘内部平移黑胶盘体
                                    translationX = 0f
                                    rotationZ = 0f
                                    scaleX = 1f
                                    scaleY = 1f
                                } else {
                                    val dx = landCoverDragX.value
                                    translationX = dx
                                    rotationZ = (dx / 40f).coerceIn(-6f, 6f)
                                    val s = (1f - (abs(dx) / 2400f)).coerceIn(0.95f, 1f)
                                    scaleX = s
                                    scaleY = s
                                }
                                clip = false
                            }
                    ) {
                        val coverSide = if (isTabletLandscape) {
                            minOf(maxWidth * 0.76f, maxHeight * 0.92f).coerceIn(160.dp, 304.dp)
                        } else {
                            minOf(maxWidth * 0.74f, maxHeight * 0.88f).coerceIn(152.dp, 238.dp)
                        }
                        // 圆心严格居中对齐横屏圆角封面中心（alignDiscToCenter = true）：按配重锤顶部(204dp)与右托架(180dp)等比约束缩放
                        val vinylScale = if (isTabletLandscape) {
                            minOf(
                                (maxWidth * 0.88f) / 360.dp,
                                (maxHeight * 0.96f) / 408.dp
                            ).coerceIn(0.50f, 1.06f)
                        } else {
                            minOf(
                                (maxWidth * 0.96f) / 360.dp,
                                (maxHeight * 1.00f) / 408.dp
                            ).coerceIn(0.45f, 0.96f)
                        }
                        val cornerRadiusDp = if (isTabletLandscape) 30.dp else 26.dp
                        val quantizedLandscapeVinylProgress by remember(rawPositionProvider, durationMs) {
                            derivedStateOf {
                                if (durationMs > 0L) {
                                    ((rawPositionProvider() * 200L) / durationMs).coerceIn(0L, 200L) / 200f
                                } else {
                                    0.32f
                                }
                            }
                        }

                        AnimatedContent(
                            targetState = isVinylLandscapeCover,
                            transitionSpec = {
                                ((fadeIn(tween(260, easing = ConceptMotion.EmphasizedDecelerate)) +
                                    scaleIn(initialScale = 0.88f, animationSpec = ConceptMotion.expressiveSpring())) togetherWith
                                    (fadeOut(tween(170)) +
                                        scaleOut(targetScale = 0.90f, animationSpec = tween(170))))
                                    .using(SizeTransform(clip = false))
                            },
                            contentAlignment = Alignment.Center,
                            label = "landscapeCoverStyleMorph"
                        ) { showVinylStage ->
                            if (showVinylStage) {
                                // 手机/平板横屏统一复用带精密液压平衡唱臂的 MasterVinylTurntableView：
                                // 圆心与圆角封面 100% 重合，且滑动切歌时唱臂固定抬起避让、仅唱片平滑滑移
                                MasterVinylTurntableView(
                                    coverUrl = song.coverUrl,
                                    isPlaying = isPlaying,
                                    accentColor = accentPrimary,
                                    rotationProvider = rotationProvider,
                                    scale = vinylScale,
                                    progressProvider = { quantizedLandscapeVinylProgress },
                                    alignDiscToCenter = true,
                                    discDragXProvider = { landCoverDragX.value },
                                    discAlphaProvider = { landVinylDiscAlpha.value },
                                    tonearmForceLifted = isLandVinylTonearmLifted
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(coverSide)
                                        .graphicsLayer {
                                            val phase = coverMotionState.dispersionPhase
                                            val pt = coverMotionState.playTransition
                                            val tilt = sin(phase) * (0.55f + 1.05f * pt)
                                            val cScale = coverPlayScaleState.value
                                            rotationY = tilt
                                            rotationX = -tilt * 0.50f
                                            scaleX = cScale
                                            scaleY = cScale
                                            cameraDistance = 14f * density
                                            clip = false
                                        }
                                        .drawBehind {
                                            drawRoundedCoverEdgeDispersionHalo(
                                                cornerPx = cornerRadiusDp.toPx(),
                                                accentPrimary = accentPrimary,
                                                accentSecondary = accentSecondary,
                                                dispersionPhase = coverMotionState.dispersionPhase,
                                                haloPulse = coverMotionState.haloPulse,
                                                isPlaying = isPlaying,
                                                playTransition = coverMotionState.playTransition,
                                                shaderCache = coverMotionState.shaderCache
                                            )
                                        }
                                        .clip(RoundedCornerShape(cornerRadiusDp))
                                        .background(Color(0xFF151A26))
                                        .drawWithContent {
                                            drawContent()
                                            drawRoundedCoverPrismaticRim(
                                                cornerPx = cornerRadiusDp.toPx(),
                                                accentPrimary = accentPrimary,
                                                accentSecondary = accentSecondary,
                                                dispersionPhase = coverMotionState.dispersionPhase,
                                                isPlaying = isPlaying,
                                                playTransition = coverMotionState.playTransition,
                                                shaderCache = coverMotionState.shaderCache
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Crossfade(
                                        targetState = song.coverUrl,
                                        animationSpec = tween(durationMillis = 320, easing = ConceptMotion.EmphasizedDecelerate),
                                        label = "landscapeCoverCrossfade"
                                    ) { activeCoverUrl ->
                                        val landCoverModel = rememberOptimizedAsyncImageModel(
                                            rawUrl = activeCoverUrl,
                                            sizePx = 640,
                                            targetCdnSize = "480"
                                        )
                                        Box(
                                            modifier = Modifier.fillMaxSize(),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (landCoverModel != null) {
                                                AsyncImage(
                                                    model = landCoverModel,
                                                    contentDescription = song.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Rounded.MusicNote,
                                                    contentDescription = null,
                                                    tint = Color.White.copy(alpha = 0.4f),
                                                    modifier = Modifier.size(52.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 平板横屏：右侧竖向三按钮（收藏 / 添加到歌单 / 歌词海报）锚定在封面舞台右下角（与手机版封面页位置关系一致，且不挤占封面纵向高度）
                        if (isTabletLandscape) {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(bottom = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(CircleShape)
                                        .graphicsLayer {
                                            val fbs = favBurstScaleState.value
                                            scaleX = fbs
                                            scaleY = fbs
                                        }
                                        .softClickable(pressScale = 0.82f, onClick = onToggleFavorite),
                                    contentAlignment = Alignment.Center
                                ) {
                                    PlumpHeartCanvasIcon(
                                        isFavorite = isFavorite,
                                        color = if (isFavorite) Color(0xFFFF4D6D) else Color.White.copy(alpha = 0.88f),
                                        modifier = Modifier.size(24.dp)
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(CircleShape)
                                        .softClickable(pressScale = 0.84f, onClick = onAddToPlaylist),
                                    contentAlignment = Alignment.Center
                                ) {
                                    PlumpPlaylistAddCanvasIcon(
                                        color = Color.White.copy(alpha = 0.88f),
                                        accentColor = readableAccentPrimary,
                                        iconSize = 25.dp
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(CircleShape)
                                        .softClickable(pressScale = 0.84f, onClick = onOpenLyricPoster),
                                    contentAlignment = Alignment.Center
                                ) {
                                    PlumpPosterSparkleCanvasIcon(
                                        color = Color.White.copy(alpha = 0.86f),
                                        accentColor = readableAccentPrimary,
                                        iconSize = 23.dp
                                    )
                                }
                            }
                        }
                    }
                }

                // 底部一体化控播坞（独立隔离高频进度刷新 + 歌名/歌手双层独立无限跑马灯）
                LandscapeBottomControlDock(
                    song = song,
                    isPlaying = isPlaying,
                    isRenderActive = isRenderActive,
                    rawPositionMs = rawPositionMs,
                    rawPositionProvider = rawPositionProvider,
                    durationMs = durationMs,
                    playMode = playMode,
                    isFavorite = isFavorite,
                    climaxStartMs = climaxStartMs,
                    climaxEndMs = climaxEndMs,
                    highlightClimaxRange = highlightClimaxRange,
                    accentPrimary = accentPrimary,
                    accentSecondary = accentSecondary,
                    isTabletLandscape = isTabletLandscape,
                    currentQualityLabel = currentQualityLabel,
                    commentCount = commentCount,
                    viperEnabled = viperEnabled,
                    desktopLyricEnabled = desktopLyricEnabled,
                    onToggleFavorite = onToggleFavorite,
                    onSeekTo = onSeekTo,
                    onCyclePlayMode = {
                        onCyclePlayMode()
                        val nextDesc = when (playMode) {
                            PlayMode.REPEAT_ALL -> "已切换为单曲循环"
                            PlayMode.REPEAT_ONE -> "已切换为随机播放"
                            PlayMode.SHUFFLE -> "已切换为列表循环"
                        }
                        Toast.makeText(context, nextDesc, Toast.LENGTH_SHORT).show()
                    },
                    onPrevious = onPrevious,
                    onTogglePlay = onTogglePlay,
                    onNext = onNext,
                    onOpenQueue = onOpenQueue,
                    onQualityClick = onQualityClick,
                    onAddToPlaylist = onAddToPlaylist,
                    onOpenLyricPoster = onOpenLyricPoster,
                    onToggleDesktopLyric = onToggleDesktopLyric,
                    onOpenAudioEffect = onOpenAudioEffect,
                    onOpenComments = onOpenComments,
                    onOpenMoreSheet = onOpenMoreSheet
                )
            }

            // =========================================================================
            // 右区 (weight 0.54f~0.55f)：全高沉浸式 KRC 逐字流光歌词
            // =========================================================================
            BoxWithConstraints(
                modifier = Modifier
                    .weight(if (isTabletLandscape) 0.54f else 0.55f)
                    .fillMaxHeight()
                    .padding(start = if (isTabletLandscape) 18.dp else 10.dp)
            ) {
                val containerHeightDp = maxHeight
                val density = androidx.compose.ui.platform.LocalDensity.current
                val estimatedHalfItemDp = ((effectiveLyricFontSize + 18f) * 0.5f).dp
                val dynamicVerticalPadDp = ((containerHeightDp * 0.5f) - estimatedHalfItemDp).coerceAtLeast(88.dp)

                val timeline = remember(lyricData, durationMs) {
                    lyricData.buildTimeline(songDurationMs = durationMs)
                }
                val activeTimelineIndex = rememberActiveTimelineIndex(
                    timeline = timeline,
                    currentLyricIndex = currentLyricIndex,
                    currentPositionMs = currentPositionMs,
                    isPlaying = isPlaying,
                    isRenderActive = isRenderActive,
                    positionProvider = lyricPositionProvider
                )

                Crossfade(
                    targetState = timeline.isEmpty,
                    animationSpec = tween(durationMillis = 200),
                    modifier = Modifier.fillMaxSize(),
                    label = "landscapeLyricEmptyCrossfade"
                ) { isLandLyricEmpty ->
                Box(modifier = Modifier.fillMaxSize()) {
                if (isLandLyricEmpty) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = com.concept.music.util.breezeText("纯音乐或暂无歌词", "No lyrics / Instrumental"),
                            color = Color.White.copy(alpha = 0.55f),
                            fontSize = if (isTabletLandscape) 17.sp else 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                } else {
                    val listState = rememberLazyListState()
                    val isDragged by listState.interactionSource.collectIsDraggedAsState()
                    var isUserScrubbing by remember { mutableStateOf(false) }

                    LaunchedEffect(isDragged) {
                        if (isDragged) isUserScrubbing = true
                    }
                    LaunchedEffect(isUserScrubbing, isDragged, listState.isScrollInProgress) {
                        if (isUserScrubbing && !isDragged && !listState.isScrollInProgress) {
                            delay(3000L)
                            isUserScrubbing = false
                        }
                    }

                    LaunchedEffect(song.id, timeline.items.size) {
                        if (timeline.items.isNotEmpty()) {
                            val initIdx = activeTimelineIndex.coerceIn(0, timeline.items.lastIndex)
                            listState.scrollToItem(index = initIdx, scrollOffset = 0)
                        }
                    }

                    LaunchedEffect(activeTimelineIndex, isUserScrubbing, timeline.items.size) {
                        if (!isUserScrubbing && timeline.items.isNotEmpty()) {
                            val targetIdx = activeTimelineIndex.coerceIn(0, timeline.items.lastIndex)
                            val layoutInfo = listState.layoutInfo
                            val viewportStart = layoutInfo.viewportStartOffset
                            val viewportEnd = layoutInfo.viewportEndOffset
                            val viewportH = (viewportEnd - viewportStart).takeIf { it > 0 }
                                ?: with(density) { containerHeightDp.toPx().toInt() }.coerceAtLeast(320)
                            val viewportCenterY = (viewportStart + viewportEnd) / 2
                            val targetItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == targetIdx }

                            if (targetItem != null) {
                                val itemCenterY = targetItem.offset + (targetItem.size / 2)
                                val deltaPx = (itemCenterY - viewportCenterY).toFloat()
                                if (abs(deltaPx) > 2f) {
                                    listState.animateScrollBy(
                                        value = deltaPx,
                                        animationSpec = tween(durationMillis = 380, easing = ConceptMotion.LyricSmoothScrollEasing)
                                    )
                                }
                            } else {
                                val avgItemHeightPx = layoutInfo.visibleItemsInfo
                                    .takeIf { it.isNotEmpty() }
                                    ?.map { it.size }
                                    ?.average()
                                    ?.toInt()
                                    ?: with(density) { (effectiveLyricFontSize + 28f).dp.toPx().toInt() }
                                val topPadPx = layoutInfo.beforeContentPadding
                                val desiredTopInViewport = (viewportH - avgItemHeightPx) / 2
                                val centerScrollOffset = topPadPx - desiredTopInViewport
                                listState.animateScrollToItem(
                                    index = targetIdx,
                                    scrollOffset = centerScrollOffset
                                )
                                val settledLayout = listState.layoutInfo
                                val settledCenter = (settledLayout.viewportStartOffset + settledLayout.viewportEndOffset) / 2
                                val settledItem = settledLayout.visibleItemsInfo.firstOrNull { it.index == targetIdx }
                                if (settledItem != null) {
                                    val fineDelta = ((settledItem.offset + settledItem.size / 2) - settledCenter).toFloat()
                                    if (abs(fineDelta) > 2f) {
                                        listState.animateScrollBy(
                                            value = fineDelta,
                                            animationSpec = tween(durationMillis = 220, easing = ConceptMotion.LyricSmoothScrollEasing)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val scrubTimelineIndex by remember(timeline.items) {
                        derivedStateOf {
                            if (!isUserScrubbing) return@derivedStateOf -1
                            val layoutInfo = listState.layoutInfo
                            val visibleItems = layoutInfo.visibleItemsInfo
                            if (visibleItems.isEmpty()) {
                                activeTimelineIndex.coerceIn(0, (timeline.items.size - 1).coerceAtLeast(0))
                            } else {
                                val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
                                visibleItems.minByOrNull { item ->
                                    abs((item.offset + item.size / 2) - viewportCenter)
                                }?.index?.coerceIn(0, (timeline.items.size - 1).coerceAtLeast(0)) ?: 0
                            }
                        }
                    }

                    val supportsHardwareBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    val alignLayout = remember(lyricAlignment, isTabletLandscape) {
                        resolveLandscapeLyricAlignmentLayout(lyricAlignment, isTabletLandscape)
                    }
                    val seekToTimelineItem: (LyricTimelineItem) -> Unit = { item ->
                        when (item) {
                            is LyricTimelineItem.Vocal -> onSeekToLyricLine(item.lyricLineIndex)
                            is LyricTimelineItem.Interlude -> onSeekTo(item.startTimeMs)
                        }
                    }

                    val landscapeEdgeFadeMod = if (Build.VERSION.SDK_INT > 30) {
                        Modifier
                            .graphicsLayer {
                                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                            }
                            .drawWithCache {
                                val fadeH = (size.height * 0.14f).coerceIn(24.dp.toPx(), 64.dp.toPx())
                                val topFadeBrush = Brush.verticalGradient(
                                    0.0f to Color.Transparent,
                                    1.0f to Color.Black,
                                    startY = 0f,
                                    endY = fadeH
                                )
                                val bottomStartY = (size.height - fadeH).coerceAtLeast(0f)
                                val bottomFadeBrush = Brush.verticalGradient(
                                    0.0f to Color.Black,
                                    1.0f to Color.Transparent,
                                    startY = bottomStartY,
                                    endY = size.height
                                )
                                onDrawWithContent {
                                    drawContent()
                                    drawRect(
                                        brush = topFadeBrush,
                                        size = Size(size.width, fadeH),
                                        blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                                    )
                                    drawRect(
                                        brush = bottomFadeBrush,
                                        topLeft = Offset(0f, bottomStartY),
                                        size = Size(size.width, fadeH),
                                        blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                                    )
                                }
                            }
                    } else {
                        Modifier
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                start = alignLayout.listStartPaddingDp.dp,
                                end = alignLayout.listEndPaddingDp.dp
                            )
                            .then(landscapeEdgeFadeMod),
                        contentPadding = PaddingValues(vertical = dynamicVerticalPadDp),
                        horizontalAlignment = alignLayout.columnAlignment
                    ) {
                        itemsIndexed(
                            items = timeline.items,
                            key = { _, item -> "land_${item.stableKey}" },
                            contentType = { _, item ->
                                when (item) {
                                    is LyricTimelineItem.Vocal -> "landscape_lyric_line"
                                    is LyricTimelineItem.Interlude -> "landscape_lyric_interlude"
                                }
                            }
                        ) { index, item ->
                            val effectiveActiveIdx = activeTimelineIndex.coerceAtLeast(0)
                            val isCurrent = index == activeTimelineIndex
                            val isScrubTarget = isUserScrubbing && index == scrubTimelineIndex
                            val distance = abs(index - effectiveActiveIdx)

                            val lineScaleState = animateFloatAsState(
                                targetValue = when {
                                    isCurrent -> 1.05f
                                    isScrubTarget -> 1.0f
                                    else -> (0.93f - distance * 0.022f).coerceAtLeast(0.86f)
                                },
                                animationSpec = ConceptMotion.spatialPageSpring(
                                    visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                                ),
                                visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD,
                                label = "landLyricScale"
                            )
                            val targetDepthBlurVal = if (lyricBlurEnabled && !isUserScrubbing && !isCurrent) {
                                when (distance) {
                                    1 -> 0.72f * lyricBlurIntensity
                                    2 -> 1.40f * lyricBlurIntensity
                                    else -> 2.40f * lyricBlurIntensity
                                }.coerceIn(0f, 5f)
                            } else 0f
                            val depthBlurState = if (supportsHardwareBlur) {
                                animateFloatAsState(
                                    targetValue = targetDepthBlurVal,
                                    animationSpec = tween(durationMillis = 360, easing = ConceptMotion.LyricSmoothScrollEasing),
                                    label = "landLyricDepthBlur"
                                )
                            } else null
                            val targetDistanceAlpha = when {
                                isCurrent -> 1.0f
                                isScrubTarget -> 0.92f
                                distance == 1 -> if (supportsHardwareBlur) 0.56f else 0.50f
                                distance == 2 -> if (supportsHardwareBlur) 0.34f else 0.28f
                                else -> if (supportsHardwareBlur) 0.16f else 0.12f
                            }
                            val distanceAlphaState = animateFloatAsState(
                                targetValue = targetDistanceAlpha,
                                animationSpec = tween(durationMillis = 360, easing = ConceptMotion.LyricSmoothScrollEasing),
                                label = "landLyricDistanceAlpha"
                            )

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        val s = lineScaleState.value
                                        val blurVal = if (supportsHardwareBlur && depthBlurState != null) depthBlurState.value else 0f
                                        scaleX = s
                                        scaleY = s
                                        alpha = if (isCurrent) 1f else distanceAlphaState.value
                                        clip = false
                                        compositingStrategy = if (blurVal * this.density > 0.45f) {
                                            androidx.compose.ui.graphics.CompositingStrategy.Auto
                                        } else {
                                            androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                                        }
                                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(alignLayout.transformOriginX, 0.5f)
                                        if (supportsHardwareBlur && depthBlurState != null) {
                                            applyQuantizedSymmetricalBlur(blurVal)
                                        }
                                    }
                                    .background(
                                        color = if (isScrubTarget) activePrimaryColor.copy(alpha = 0.10f) else Color.Transparent,
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .softClickable(
                                        pressScale = 0.98f,
                                        onClick = {
                                            isUserScrubbing = false
                                            seekToTimelineItem(item)
                                        }
                                    )
                                    .padding(
                                        vertical = if (item is LyricTimelineItem.Interlude) {
                                            (lyricLineSpacing * 0.58f).coerceAtLeast(5f).dp
                                        } else {
                                            (lyricLineSpacing * 0.85f).dp
                                        },
                                        horizontal = 8.dp
                                    )
                            ) {
                                when (item) {
                                    is LyricTimelineItem.Interlude -> {
                                        LyricTimelineInterludeRow(
                                            interlude = item,
                                            isCurrent = isCurrent,
                                            isPlaying = isPlaying,
                                            isRenderActive = isRenderActive,
                                            lyricPositionProvider = lyricPositionProvider,
                                            lyricFontSize = effectiveLyricFontSize,
                                            distanceAlpha = if (isCurrent) 1f else 0.85f,
                                            activePrimaryColor = activePrimaryColor,
                                            activeSecondaryColor = activeSecondaryColor,
                                            horizontalAlignment = alignLayout.columnAlignment
                                        )
                                    }
                                    is LyricTimelineItem.Vocal -> {
                                        val line = item.line
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalAlignment = alignLayout.columnAlignment
                                        ) {
                                            val phoneticText = line.phonetic
                                            if (showPhonetic && showPhoneticButton && !phoneticText.isNullOrBlank()) {
                                                val phoneticFontSize = (effectiveLyricFontSize * lyricTranslationScale * 0.85f).coerceAtLeast(11.5f)
                                                Text(
                                                    text = phoneticText,
                                                    textAlign = alignLayout.textAlign,
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        color = if (isCurrent) activePrimaryColor.copy(alpha = 0.90f) else Color.White.copy(alpha = 0.72f),
                                                        fontSize = phoneticFontSize.sp,
                                                        lineHeight = (phoneticFontSize * 1.38f).sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        textMotion = androidx.compose.ui.text.style.TextMotion.Animated
                                                    ),
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                                Spacer(modifier = Modifier.height(3.dp))
                                            }

                                            if (isCurrent && line.hasWordTiming && lyricWordByWord) {
                                                LandscapeActiveKaraokeWords(
                                                    line = line,
                                                    isPlaying = isPlaying,
                                                    isRenderActive = isRenderActive,
                                                    lyricPositionProvider = lyricPositionProvider,
                                                    lyricFontSize = effectiveLyricFontSize,
                                                    activePrimaryColor = activePrimaryColor,
                                                    activeSecondaryColor = activeSecondaryColor,
                                                    horizontalArrangement = alignLayout.flowArrangement
                                                )
                                            } else {
                                                Text(
                                                    text = line.text,
                                                    textAlign = alignLayout.textAlign,
                                                    style = MaterialTheme.typography.bodyLarge.copy(
                                                        fontWeight = FontWeight.ExtraBold,
                                                        color = if (isCurrent) activePrimaryColor else Color.White,
                                                        fontSize = effectiveLyricFontSize.sp,
                                                        lineHeight = (effectiveLyricFontSize + 8f).sp,
                                                        textMotion = androidx.compose.ui.text.style.TextMotion.Animated
                                                    ),
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }

                                            val trans = line.translation
                                            if (showTranslation && showTranslationButton && !trans.isNullOrBlank()) {
                                                val transFontSize = (effectiveLyricFontSize * lyricTranslationScale).coerceAtLeast(13f)
                                                Spacer(modifier = Modifier.height(5.dp))
                                                Text(
                                                    text = trans,
                                                    textAlign = alignLayout.textAlign,
                                                    style = MaterialTheme.typography.bodyMedium.copy(
                                                        color = if (isCurrent) activePrimaryColor.copy(alpha = 0.88f) else Color.White.copy(alpha = 0.82f),
                                                        fontSize = transFontSize.sp,
                                                        lineHeight = (transFontSize * 1.42f).sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        textMotion = androidx.compose.ui.text.style.TextMotion.Animated
                                                    ),
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = isUserScrubbing && scrubTimelineIndex in timeline.items.indices,
                        enter = fadeIn(tween(150)),
                        exit = fadeOut(tween(150)),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth()
                            .padding(
                                start = alignLayout.listStartPaddingDp.dp,
                                end = alignLayout.listEndPaddingDp.dp
                            )
                    ) {
                        val targetTimelineItem = timeline.items.getOrNull(scrubTimelineIndex)
                        val targetTimeMs = targetTimelineItem?.startTimeMs ?: 0L
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color(0xD90E1624)
                                ) {
                                    Text(
                                        text = formatPlayerDuration(targetTimeMs),
                                        color = activePrimaryColor,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .width(20.dp)
                                        .height(1.5.dp)
                                        .background(Brush.horizontalGradient(listOf(activePrimaryColor.copy(alpha = 0.65f), Color.Transparent)))
                                )
                            }
                            Spacer(modifier = Modifier.weight(1f))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .width(20.dp)
                                        .height(1.5.dp)
                                        .background(Brush.horizontalGradient(listOf(Color.Transparent, activePrimaryColor.copy(alpha = 0.65f))))
                                )
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .heightIn(min = 42.dp)
                                        .softClickable(pressScale = 0.90f) {
                                            isUserScrubbing = false
                                            if (targetTimelineItem != null) {
                                                seekToTimelineItem(targetTimelineItem)
                                            }
                                        }
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = activePrimaryColor.copy(alpha = 0.28f)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                                        ) {
                                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
                                            Text("播放", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                }
                }
            }
        }

        // =========================================================================
        // 悬浮无框沉浸式四角按钮层
        // =========================================================================
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .size(44.dp)
                .softClickable(pressScale = 0.82f, onClick = onExitLandscape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "返回",
                tint = Color.White.copy(alpha = 0.86f),
                modifier = Modifier.size(22.dp)
            )
        }

        // 顶部居中轻提示胶囊（切换黑胶 / 圆角封面时 1.35s 柔和显隐，替代生硬系统 Toast）
        AnimatedVisibility(
            visible = coverSwitchHintText != null,
            enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.92f, animationSpec = ConceptMotion.expressiveSpring()),
            exit = fadeOut(tween(220)) + scaleOut(targetScale = 0.94f, animationSpec = tween(220)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xCC0D1422)
            ) {
                Text(
                    text = coverSwitchHintText.orEmpty(),
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 5.dp)
                )
            }
        }

        // 右上角沉浸式视觉定制双按钮组（黑胶/圆角一键切换 + 动态背景选择）
        Column(
            modifier = Modifier.align(Alignment.TopEnd),
            horizontalAlignment = Alignment.End
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .softClickable(
                            pressScale = 0.82f,
                            onClick = {
                                topBarHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                showBgPickerMenu = false
                                val targetStyle = if (isVinylLandscapeCover) CoverStyle.SQUARE else CoverStyle.VINYL
                                onSelectCoverStyle(targetStyle)
                                coverSwitchHintText = if (targetStyle == CoverStyle.VINYL) "已切换为黑胶唱片" else "已切换为圆角封面"
                                coverSwitchHintSeq++
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    LandscapeVinylToggleCanvasIcon(
                        isVinyl = isVinylLandscapeCover,
                        accentColor = readableAccentPrimary,
                        secondaryColor = readableAccentSecondary
                    )
                    if (isVinylLandscapeCover) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 5.dp)
                                .size(width = 10.dp, height = 2.dp)
                                .clip(CircleShape)
                                .background(readableAccentPrimary)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .softClickable(
                            pressScale = 0.82f,
                            onClick = { showBgPickerMenu = !showBgPickerMenu }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    LandscapeBackgroundPrismCanvasIcon(
                        accentColor = if (showBgPickerMenu) readableAccentPrimary else Color.White.copy(alpha = 0.86f),
                        secondaryColor = readableAccentSecondary
                    )
                }
            }

            AnimatedVisibility(
                visible = showBgPickerMenu,
                enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.90f, animationSpec = ConceptMotion.expressiveSpring()),
                exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.90f, animationSpec = ConceptMotion.spatialSheetSpring())
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xEB0E1524),
                    modifier = Modifier.padding(top = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isPortraitImmersiveMode) {
                            val immersiveSelected = landscapeImmersiveBackgroundStyle == null
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (immersiveSelected) accentPrimary.copy(alpha = 0.26f) else Color.White.copy(alpha = 0.05f),
                                modifier = Modifier.softCardClickable(shape = RoundedCornerShape(10.dp)) {
                                    onSelectLandscapeImmersiveBackgroundStyle(null)
                                }
                            ) {
                                Text(
                                    text = "沉浸微澜",
                                    color = if (immersiveSelected) readableAccentPrimary else Color.White.copy(alpha = 0.82f),
                                    fontSize = 11.sp,
                                    fontWeight = if (immersiveSelected) FontWeight.ExtraBold else FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                )
                            }
                        }
                        PlayerBackgroundStyle.entries.forEach { bgStyle ->
                            val selected = if (isPortraitImmersiveMode) {
                                landscapeImmersiveBackgroundStyle == bgStyle
                            } else {
                                playerBackgroundStyle == bgStyle
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) accentPrimary.copy(alpha = 0.26f) else Color.White.copy(alpha = 0.05f),
                                modifier = Modifier.softCardClickable(shape = RoundedCornerShape(10.dp)) {
                                    if (isPortraitImmersiveMode) {
                                        onSelectLandscapeImmersiveBackgroundStyle(bgStyle)
                                    } else {
                                        onSelectPlayerBackgroundStyle(bgStyle)
                                    }
                                }
                            ) {
                                Text(
                                    text = bgStyle.label,
                                    color = if (selected) readableAccentPrimary else Color.White.copy(alpha = 0.82f),
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AnimatedVisibility(
                visible = showTranslationButton,
                enter = scaleIn(animationSpec = ConceptMotion.expressiveSpring()) + fadeIn(),
                exit = scaleOut() + fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .softClickable(pressScale = 0.82f, onClick = onToggleTranslation),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "译",
                        color = if (showTranslation) activePrimaryColor else Color.White.copy(alpha = 0.72f),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    if (showTranslation) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 5.dp)
                                .size(width = 10.dp, height = 2.dp)
                                .clip(CircleShape)
                                .background(activePrimaryColor)
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = showPhoneticButton,
                enter = scaleIn(animationSpec = ConceptMotion.expressiveSpring()) + fadeIn(),
                exit = scaleOut() + fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .softClickable(pressScale = 0.82f, onClick = onTogglePhonetic),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "音",
                        color = if (showPhonetic) activePrimaryColor else Color.White.copy(alpha = 0.72f),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    if (showPhonetic) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 5.dp)
                                .size(width = 10.dp, height = 2.dp)
                                .clip(CircleShape)
                                .background(activePrimaryColor)
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .size(42.dp)
                    .softClickable(pressScale = 0.82f, onClick = onOpenLyricSettings),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(19.dp)) {
                    val w = size.width
                    val h = size.height
                    val stroke = 2.0.dp.toPx()
                    val c = Color.White.copy(alpha = 0.86f)
                    drawLine(c, Offset(w * 0.12f, h * 0.32f), Offset(w * 0.88f, h * 0.32f), stroke, StrokeCap.Round)
                    drawCircle(activePrimaryColor, radius = 2.8.dp.toPx(), center = Offset(w * 0.65f, h * 0.32f))

                    drawLine(c, Offset(w * 0.12f, h * 0.68f), Offset(w * 0.88f, h * 0.68f), stroke, StrokeCap.Round)
                    drawCircle(c, radius = 2.8.dp.toPx(), center = Offset(w * 0.35f, h * 0.68f))
                }
            }
        }
    }
}

/**
 * 横屏激活行局部零重组 Draw-Phase 逐字流光渲染器
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LandscapeActiveKaraokeWords(
    line: LyricLine,
    isPlaying: Boolean,
    isRenderActive: Boolean = true,
    lyricPositionProvider: () -> Long,
    lyricFontSize: Float,
    activePrimaryColor: Color,
    activeSecondaryColor: Color,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start
) {
    val dimColor = remember { Color.White.copy(alpha = 0.40f) }
    com.concept.music.ui.lyric.UnifiedKaraokeLineCanvas(
        words = line.words,
        initialPositionMs = lyricPositionProvider(),
        isPlaying = isPlaying,
        isRenderActive = isRenderActive,
        lyricPositionProvider = lyricPositionProvider,
        fontSizeSp = lyricFontSize,
        lineHeightSp = lyricFontSize + 8f,
        horizontalArrangement = horizontalArrangement,
        activePrimaryColor = activePrimaryColor,
        activeSecondaryColor = activeSecondaryColor,
        dimColor = dimColor,
        spec = com.concept.music.ui.lyric.LyricMotionSpec.DEDICATED_PAGE
    )
}
