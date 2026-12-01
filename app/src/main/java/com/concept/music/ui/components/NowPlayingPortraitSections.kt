package com.concept.music.ui.components

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.OrientationEventListener
import android.graphics.drawable.BitmapDrawable
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.automirrored.rounded.FormatAlignLeft
import androidx.compose.material.icons.automirrored.rounded.FormatAlignRight
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricTimelineItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongDetailInfo
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.SystemLyricBridge
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.SystemBarAppearanceEffect
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.isConceptDarkTheme
import com.concept.music.ui.theme.rememberIsLifecycleStarted
import com.concept.music.ui.theme.rememberIsScreenActiveAndVisible
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.CoverStyle
import com.concept.music.ui.viewmodel.LyricAlignment
import com.concept.music.ui.viewmodel.LyricHighlightTheme
import com.concept.music.ui.viewmodel.PlayMode
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import com.concept.music.ui.viewmodel.SavedPlayQueue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.lerp
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import kotlin.math.min
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.pow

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
    val favScale = favBurstAnim.value
    val coverSwipeScope = rememberCoroutineScope()
    val coverDragX = remember { Animatable(0f) }
    var scrubPreviewPositionMs by remember { mutableStateOf<Long?>(null) }

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 1. 封面大舞台（扩大点击触发进入歌词范围至整个中央舞台区域）
        val coverSwipeDensity = LocalDensity.current
        val coverSwipeHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
        val coverSwipeThresholdPx = remember(coverSwipeDensity) { with(coverSwipeDensity) { 64.dp.toPx() } }
        val coverSwipeMaxPx = remember(coverSwipeDensity) { with(coverSwipeDensity) { 110.dp.toPx() } }
        LaunchedEffect(song.id) {
            if (abs(coverDragX.value) > 0.1f) {
                coverDragX.animateTo(
                    targetValue = 0f,
                    animationSpec = ConceptMotion.gentleBounceSpring(
                        visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                    )
                )
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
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
                            }
                        },
                        onDragEnd = {
                            val finalDx = coverDragX.value
                            rawDragDx = 0f
                            crossedThreshold = false
                            if (finalDx < -coverSwipeThresholdPx) {
                                onNext()
                            } else if (finalDx > coverSwipeThresholdPx) {
                                onPrevious()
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
                        val dx = coverDragX.value
                        translationX = dx
                        rotationZ = (dx / 38f).coerceIn(-6.5f, 6.5f)
                        rotationY = (-dx / 28f).coerceIn(-9f, 9f)
                        val s = (1f - (abs(dx) / 2400f)).coerceIn(0.94f, 1f)
                        scaleX = s
                        scaleY = s
                        cameraDistance = 14f * density
                    },
                contentAlignment = Alignment.Center
            ) {
                val vinylScale = if (isLargeScreen) {
                    minOf((maxWidth * 0.78f) / 312.dp, (maxHeight * 0.88f) / 296.dp).coerceIn(1.0f, 1.42f)
                } else {
                    1.0f
                }
                val squareCoverSize = if (isLargeScreen) {
                    minOf(maxWidth * 0.72f, maxHeight * 0.84f).coerceIn(276.dp, 392.dp)
                } else {
                    276.dp
                }

                when (coverStyle) {
                    CoverStyle.VINYL -> {
                        MasterVinylTurntableView(
                            coverUrl = song.coverUrl,
                            isPlaying = isPlaying,
                            accentColor = accentPrimary,
                            rotationProvider = rotationProvider,
                            scale = vinylScale
                        )
                    }
                    CoverStyle.SQUARE -> {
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
    val currentLineHasWordTiming = activeInterlude == null && currentLineObj?.hasWordTiming == true

    var sampledPositionMs by remember { mutableLongStateOf(positionProvider()) }
    LaunchedEffect(currentPositionMs, currentLyricIndex, activeTimelineIndex) {
        sampledPositionMs = positionProvider()
    }
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val effectiveRenderActive = isRenderActive && isScreenVisible
    LaunchedEffect(isPlaying, effectiveRenderActive, activeTimelineIndex, lyricWordByWord, currentLineHasWordTiming, positionProvider) {
        if (isPlaying && effectiveRenderActive && lyricWordByWord && currentLineHasWordTiming) {
            while (isActive) {
                withFrameMillis {
                    sampledPositionMs = positionProvider()
                }
            }
        } else {
            sampledPositionMs = positionProvider()
        }
    }
    val livePositionMs = sampledPositionMs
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

    // 固定三行总高度容器（顶部对齐歌词海报按钮正下方区域），绝不随歌词长短被动抬高上方封面与右侧三按钮
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (isLargeScreen) 114.dp else 92.dp)
            .clip(RoundedCornerShape(14.dp))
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
            val mainText = currentLineObj?.text?.takeIf { it.isNotBlank() } ?: "轻触展开全屏歌词"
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
            var measuredMainHeightPx by remember(activeVocalIdx, mainText) { mutableIntStateOf(0) }
            val wordTopYMap = remember(activeVocalIdx, mainText) { mutableStateMapOf<Int, Float>() }

            val actualLineCount = remember(measuredMainHeightPx, singleLinePx) {
                if (measuredMainHeightPx <= 0) 1
                else (measuredMainHeightPx.toFloat() / singleLinePx).roundToInt().coerceAtLeast(1)
            }
            // 当主歌词行数 >= 3 行时（超长歌词），三行视口全部用于渲染当前句并开启混动滚动，不显示下一句或翻译
            val isSuperLongLyric = actualLineCount >= 3

            val maxScrollPx = (measuredMainHeightPx.toFloat() - threeLineViewportPx).coerceAtLeast(0f)
            val targetScrollPx = if (!isSuperLongLyric || maxScrollPx <= 1f || currentLineObj == null) {
                0f
            } else if (currentLineObj.hasWordTiming && currentLineObj.words.isNotEmpty() && lyricWordByWord) {
                val activeWordIdx = currentLineObj.words.indexOfLast { livePositionMs >= it.startTimeMs }
                    .coerceAtLeast(0)
                val activeWordY = wordTopYMap[activeWordIdx] ?: 0f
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
                val lineProgress = ((livePositionMs - currentLineObj.startTimeMs).toFloat() / lineDurationMs.toFloat())
                    .coerceIn(0f, 1f)
                val scrollFraction = ((lineProgress - 0.20f) / 0.68f).coerceIn(0f, 1f)
                (scrollFraction * maxScrollPx).coerceIn(0f, maxScrollPx)
            }

            val animatedScrollY by animateFloatAsState(
                targetValue = if (isSuperLongLyric) targetScrollPx else 0f,
                animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
                label = "superLongLyricScrollY"
            )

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

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clipToBounds()
                    .layout { measurable, constraints ->
                        val unboundedConstraints = constraints.copy(
                            minHeight = 0,
                            maxHeight = Constraints.Infinity
                        )
                        val placeable = measurable.measure(unboundedConstraints)
                        if (measuredMainHeightPx != placeable.height) {
                            measuredMainHeightPx = placeable.height
                        }
                        val maxViewportHeightPx = threeLineViewportPx.roundToInt()
                        val viewportHeight = placeable.height.coerceAtMost(maxViewportHeightPx)
                        layout(placeable.width, viewportHeight) {
                            val yOffset = if (placeable.height > maxViewportHeightPx) {
                                -animatedScrollY.roundToInt()
                            } else {
                                0
                            }
                            placeable.placeRelative(0, yOffset)
                        }
                    }
            ) {
                if (currentLineObj != null && currentLineObj.hasWordTiming && currentLineObj.words.isNotEmpty() && lyricWordByWord) {
                    FlowRow(
                        horizontalArrangement = Arrangement.Start,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        currentLineObj.words.forEachIndexed { wordIndex, word ->
                            val wordProgress = when {
                                word.durationMs > 0L -> ((livePositionMs - word.startTimeMs).toFloat() / word.durationMs.toFloat()).coerceIn(0f, 1f)
                                livePositionMs >= word.startTimeMs -> 1f
                                else -> 0f
                            }
                            val isSinging = wordProgress in 0.01f..0.99f
                            val dimColor = Color.White.copy(alpha = 0.44f)

                            val annotatedWord = buildAnnotatedString {
                                if (wordProgress <= 0f) {
                                    withStyle(SpanStyle(color = dimColor)) {
                                        append(word.text)
                                    }
                                } else if (wordProgress >= 1f) {
                                    withStyle(SpanStyle(color = activePrimaryColor)) {
                                        append(word.text)
                                    }
                                } else {
                                    val leftStop = (wordProgress - 0.14f).coerceAtLeast(0f)
                                    val rightStop = (wordProgress + 0.14f).coerceAtMost(1f)
                                    withStyle(
                                        SpanStyle(
                                            brush = Brush.horizontalGradient(
                                                0.0f to activePrimaryColor,
                                                leftStop to activeSecondaryColor,
                                                rightStop to dimColor,
                                                1.0f to dimColor
                                            )
                                        )
                                    ) {
                                        append(word.text)
                                    }
                                }
                            }

                            val wave = if (isSinging) sin(wordProgress * PI.toFloat()) else 0f
                            val isLongNote = word.durationMs >= 700L && isSinging
                            val shimmer = if (isLongNote) 0.86f + 0.14f * sin(wordProgress * PI.toFloat() * 3f) else 1f

                            Text(
                                text = annotatedWord,
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = mainFontSp,
                                    lineHeight = mainLineHeightSp,
                                    shadow = if (isLongNote) {
                                        Shadow(
                                            color = activePrimaryColor.copy(alpha = (0.82f * wave * shimmer).coerceIn(0f, 1f)),
                                            offset = Offset.Zero,
                                            blurRadius = (18f * wave * shimmer + 5f).coerceAtLeast(1f)
                                        )
                                    } else null
                                ),
                                modifier = Modifier
                                    .onGloballyPositioned { coords ->
                                        wordTopYMap[wordIndex] = coords.positionInParent().y
                                    }
                                    .graphicsLayer {
                                        translationY = -2.8f * wave * shimmer
                                        val s = 1f + 0.034f * wave * shimmer
                                        scaleX = s
                                        scaleY = s
                                    }
                            )
                        }
                    }
                } else {
                    Text(
                        text = mainText,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            color = if (currentLineObj != null) activePrimaryColor else Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = mainFontSp,
                            lineHeight = mainLineHeightSp
                        ),
                        maxLines = Int.MAX_VALUE,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier.fillMaxWidth()
                    )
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

    var sampledPositionMs by remember { mutableLongStateOf(sampleWithSeekHold()) }

    LaunchedEffect(currentPositionMs) {
        if (!isInteractingWithBar) {
            sampledPositionMs = sampleWithSeekHold()
        }
    }
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    // 消除每 8ms 重建 animateFloatAsState 协程的 120Hz 全树重组风暴，仅在播放页前台无遮挡可见时按 66ms 节流采样驱动平滑进度
    LaunchedEffect(isPlaying, isScreenVisible, isRenderActive, isInteractingWithBar, positionProvider) {
        if (isPlaying && isScreenVisible && isRenderActive && !isInteractingWithBar) {
            while (isActive) {
                sampledPositionMs = sampleWithSeekHold()
                kotlinx.coroutines.delay(66L)
            }
        } else if (!isInteractingWithBar) {
            sampledPositionMs = sampleWithSeekHold()
        }
    }

    val livePositionMs = sampledPositionMs
    val currentFraction = if (durationMs > 0) {
        (livePositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val effectiveFraction = if (isInteractingWithBar) dragFraction else currentFraction
    val displayCurrentMs = if (isInteractingWithBar) (dragFraction * durationMs).toLong() else livePositionMs

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CometTailProgressBar(
            fraction = effectiveFraction,
            isPlaying = isPlaying,
            isInteracting = isInteractingWithBar,
            currentTimeText = formatDuration(displayCurrentMs),
            totalTimeText = formatDuration(durationMs),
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
                sampledPositionMs = targetMs
                latestOnSeekTo(targetMs)
                isInteractingWithBar = false
                latestOnScrubPreviewMsChange?.invoke(null)
            },
            onDragCancel = {
                isInteractingWithBar = false
                latestOnScrubPreviewMsChange?.invoke(null)
            }
        )

        val readableControlAccent = remember(accentPrimary) { accentPrimary.readableOnDarkSurface(0.45f) }
        val isLargeScreen = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = formatDuration(displayCurrentMs),
                style = MaterialTheme.typography.bodySmall.copy(
                    color = if (isInteractingWithBar) readableControlAccent else Color.White.copy(alpha = 0.60f),
                    fontSize = if (isLargeScreen) 13.5.sp else 11.5.sp,
                    fontWeight = if (isInteractingWithBar) FontWeight.Bold else FontWeight.Medium
                )
            )
            Text(
                text = formatDuration(durationMs),
                style = MaterialTheme.typography.bodySmall.copy(
                    color = Color.White.copy(alpha = 0.60f),
                    fontSize = if (isLargeScreen) 13.5.sp else 11.5.sp,
                    fontWeight = FontWeight.Medium
                )
            )
        }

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
                    val nextDesc = when (playMode) {
                        PlayMode.REPEAT_ALL -> "已切换为单曲循环"
                        PlayMode.REPEAT_ONE -> "已切换为随机播放"
                        PlayMode.SHUFFLE -> "已切换为列表循环"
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
