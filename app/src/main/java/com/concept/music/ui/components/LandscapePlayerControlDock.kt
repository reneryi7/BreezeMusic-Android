package com.concept.music.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.data.model.Song
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.PlayMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min

/**
 * 横屏左下方一体化控播坞：
 * 1. 手机端与平板端全面优化：
 *    - 平板端（`isTabletLandscape = true`）：
 *      ① 按钮 UI 100% 统一为手机版重绘 Canvas 图标（`PlumpHeartCanvasIcon`、`PlumpPlaylistAddCanvasIcon`、`PlumpPosterSparkleCanvasIcon`、
 *         `PlumpDesktopLyricCanvasIcon`、`PlumpAudioWaveCanvasIcon`、`RedesignedCommentCountButton`、`PlumpMoreDotsCanvasIcon`、
 *         `AnimatedPlayModeButton`、`RedrawnSkipButton`、`AnimatedPlayPauseCenterButton`、`RedrawnQueueButton`）；
 *      ② 左侧展示歌名、歌手与音质胶囊，右侧将「收藏、添加到歌单、歌词海报」三个按钮竖向排列（与手机版封面页右下角完全一致）；
 *      ③ 进度条上方功能栏（桌面歌词、蝰蛇音效、带计数评论、更多）与下方五大播放控件整体下移至底部黄金操控区并放大尺寸；
 *      ④ 歌曲当前时长与总时长放置到进度条首尾两端；
 *    - 手机端（`isTabletLandscape = false`）：
 *      保持「上歌名 + 下歌手」双层独立无限跑马灯，并将歌曲时长放置到进度条首尾两端。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LandscapeBottomControlDock(
    song: Song,
    isPlaying: Boolean,
    isRenderActive: Boolean = true,
    rawPositionMs: Long,
    rawPositionProvider: () -> Long,
    durationMs: Long,
    playMode: PlayMode,
    isFavorite: Boolean,
    climaxStartMs: Long,
    climaxEndMs: Long,
    highlightClimaxRange: Boolean,
    accentPrimary: Color,
    accentSecondary: Color,
    isTabletLandscape: Boolean = false,
    currentQualityLabel: String = "",
    commentCount: Int = 0,
    viperEnabled: Boolean = false,
    desktopLyricEnabled: Boolean = false,
    onToggleFavorite: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onCyclePlayMode: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onOpenQueue: () -> Unit,
    onQualityClick: () -> Unit = {},
    onAddToPlaylist: () -> Unit = {},
    onOpenLyricPoster: () -> Unit = {},
    onToggleDesktopLyric: () -> Unit = {},
    onOpenAudioEffect: () -> Unit = {},
    onOpenComments: () -> Unit = {},
    onOpenMoreSheet: () -> Unit = {}
) {
    var isInteractingWithBar by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestOnSeekTo by rememberUpdatedState(onSeekTo)
    var settledSeekTargetMs by remember(song.id) { mutableLongStateOf(-1L) }
    var settledSeekTimestampMs by remember(song.id) { mutableLongStateOf(0L) }

    fun sampleLandscapePos(): Long {
        val rawPos = rawPositionProvider().takeIf { it > 0L } ?: rawPositionMs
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

    val isScreenVisible = com.concept.music.ui.theme.rememberIsScreenActiveAndVisible()
    val livePosMsState = remember(song.id) { mutableLongStateOf(sampleLandscapePos()) }

    // 仅在非活跃轮询期或外部显著跳变（如外部 Seek/切句对齐）时同步，避免 rawPositionMs 作为主轮询 key 导致每次换句取消重启协程
    LaunchedEffect(rawPositionMs) {
        if (!isInteractingWithBar && !(isPlaying && isScreenVisible && isRenderActive)) {
            livePosMsState.longValue = sampleLandscapePos()
        }
    }
    LaunchedEffect(song.id, isPlaying, isScreenVisible, isRenderActive, isInteractingWithBar) {
        if (!isInteractingWithBar) {
            livePosMsState.longValue = sampleLandscapePos()
        }
        if (isPlaying && isScreenVisible && isRenderActive && !isInteractingWithBar) {
            while (isActive) {
                livePosMsState.longValue = sampleLandscapePos()
                kotlinx.coroutines.delay(66L)
            }
        }
    }

    // 零 15Hz 整栏重组：进度比例通过 fractionProvider 延迟到 Canvas Draw-Phase 读取；时间文本按整秒派生并隔离至叶节点
    val progressFractionProvider: () -> Float = remember(durationMs) {
        {
            if (isInteractingWithBar) {
                dragFraction
            } else if (durationMs > 0L) {
                (livePosMsState.longValue.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
        }
    }
    val displayTimeSecState = remember(durationMs) {
        derivedStateOf {
            val ms = if (isInteractingWithBar) (dragFraction * durationMs).toLong() else livePosMsState.longValue
            (ms.coerceAtLeast(0L) / 1000L)
        }
    }

    val favScaleState = animateFloatAsState(
        targetValue = if (isFavorite) 1.16f else 1.0f,
        animationSpec = ConceptMotion.expressiveSpring(),
        label = "landFavScale"
    )
    val readableAccentPrimary = remember(accentPrimary) { accentPrimary.readableOnDarkSurface(0.45f) }
    val readableAccentSecondary = remember(accentSecondary) { accentSecondary.readableOnDarkSurface(0.48f) }

    if (isTabletLandscape) {
        Column(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth(0.96f),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 1. 顶部歌曲信息区（大号歌名 + 歌手与音质胶囊同行对齐；右侧三按钮已锚定于上方封面舞台右下角，不占用底部纵向高度）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = song.title.ifBlank { "未知歌曲" },
                    color = Color.White,
                    fontSize = 20.sp,
                    lineHeight = 25.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    modifier = Modifier
                        .fillMaxWidth()
                        .basicMarquee(
                            iterations = if (isRenderActive && isScreenVisible) Int.MAX_VALUE else 0,
                            delayMillis = 1500,
                            initialDelayMillis = 1200,
                            velocity = 26.dp
                        )
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = song.artist.ifBlank { "未知歌手" },
                        color = Color.White.copy(alpha = 0.74f),
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .basicMarquee(
                                iterations = if (isRenderActive && isScreenVisible) Int.MAX_VALUE else 0,
                                delayMillis = 1800,
                                initialDelayMillis = 1400,
                                velocity = 22.dp
                            )
                    )

                    if (currentQualityLabel.isNotBlank()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        val isGoldQuality = currentQualityLabel.contains("Hi-Res", ignoreCase = true) ||
                            currentQualityLabel.contains("母带", ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = if (isGoldQuality) VipGold.copy(alpha = 0.22f) else accentPrimary.copy(alpha = 0.22f),
                            modifier = Modifier.softCardClickable(shape = RoundedCornerShape(7.dp), onClick = onQualityClick)
                        ) {
                            Text(
                                text = formatDisplayQualityLabel(currentQualityLabel, com.concept.music.util.LocalIsEnglishUi.current),
                                color = if (isGoldQuality) VipGold else readableAccentPrimary,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 2. 进度条上方功能栏（统一采用手机版重绘 Canvas 图标：桌面歌词、蝰蛇音效、带计数评论、更多）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlayerActionIconButton(onClick = onToggleDesktopLyric) {
                    Box(contentAlignment = Alignment.Center) {
                        PlumpDesktopLyricCanvasIcon(
                            enabled = desktopLyricEnabled,
                            color = if (desktopLyricEnabled) readableAccentPrimary else Color.White.copy(alpha = 0.88f),
                            accentColor = readableAccentSecondary,
                            iconSize = 25.dp
                        )
                        if (desktopLyricEnabled) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 4.dp, y = (-2).dp)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(readableAccentSecondary)
                            )
                        }
                    }
                }

                PlayerActionIconButton(onClick = onOpenAudioEffect) {
                    Box(contentAlignment = Alignment.Center) {
                        PlumpAudioWaveCanvasIcon(
                            color = if (viperEnabled) readableAccentPrimary else Color.White.copy(alpha = 0.88f),
                            accentColor = if (viperEnabled) readableAccentSecondary else readableAccentPrimary,
                            iconSize = 25.dp
                        )
                        if (viperEnabled) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 4.dp, y = (-2).dp)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(readableAccentSecondary)
                            )
                        }
                    }
                }

                RedesignedCommentCountButton(
                    commentCount = commentCount,
                    accentColor = readableAccentPrimary,
                    onClick = onOpenComments
                )

                PlayerActionIconButton(onClick = onOpenMoreSheet) {
                    PlumpMoreDotsCanvasIcon(
                        color = Color.White.copy(alpha = 0.88f),
                        iconSize = 25.dp
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // 3. 彗星拖尾进度条 + 歌曲时长置于进度条首尾两端
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LandscapeSecondsTimeLabel(
                    secondsState = displayTimeSecState,
                    color = if (isInteractingWithBar) readableAccentPrimary else Color.White.copy(alpha = 0.62f),
                    fontSize = 12.sp,
                    fontWeight = if (isInteractingWithBar) FontWeight.Bold else FontWeight.Medium
                )

                Box(modifier = Modifier.weight(1f)) {
                    CometTailProgressBar(
                        fraction = 0f,
                        fractionProvider = progressFractionProvider,
                        isPlaying = isPlaying,
                        isInteracting = isInteractingWithBar,
                        currentTimeText = if (isInteractingWithBar) formatPlayerDuration((dragFraction * durationMs).toLong()) else "",
                        totalTimeText = formatPlayerDuration(durationMs),
                        climaxStartFrac = if (durationMs > 0L && climaxEndMs > climaxStartMs) {
                            (climaxStartMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        } else 0f,
                        climaxEndFrac = if (durationMs > 0L && climaxEndMs > climaxStartMs) {
                            (climaxEndMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        } else 0f,
                        highlightClimaxRange = highlightClimaxRange,
                        accentPrimary = accentPrimary,
                        accentSecondary = accentSecondary,
                        compact = false,
                        animateEffect = isRenderActive,
                        onDragStart = {
                            isInteractingWithBar = true
                            dragFraction = it
                        },
                        onDrag = { dragFraction = it },
                        onDragEnd = {
                            val targetMs = (dragFraction * latestDurationMs).toLong().coerceIn(0L, latestDurationMs.coerceAtLeast(0L))
                            settledSeekTargetMs = targetMs
                            settledSeekTimestampMs = android.os.SystemClock.elapsedRealtime()
                            livePosMsState.longValue = targetMs
                            latestOnSeekTo(targetMs)
                            isInteractingWithBar = false
                        },
                        onDragCancel = {
                            isInteractingWithBar = false
                        }
                    )
                }

                Text(
                    text = formatPlayerDuration(durationMs),
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            // 4. 下方五大播放控件（100% 统一为手机版大尺寸重绘按钮）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AnimatedPlayModeButton(
                    playMode = playMode,
                    accentColor = readableAccentPrimary,
                    onClick = onCyclePlayMode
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
                    accentColor = readableAccentPrimary,
                    onClick = onOpenQueue
                )
            }
        }
    } else {
        // 手机横屏模式：保持紧凑双层歌名/歌手无限跑马灯 + 歌曲时长置于进度条首尾
        Column(
            modifier = Modifier
                .widthIn(max = 336.dp)
                .fillMaxWidth(0.95f),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = song.title.ifBlank { "未知歌曲" },
                        color = Color.White,
                        fontSize = 14.5.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        modifier = Modifier
                            .fillMaxWidth()
                            .basicMarquee(
                                iterations = if (isRenderActive && isScreenVisible) Int.MAX_VALUE else 0,
                                delayMillis = 1500,
                                initialDelayMillis = 1200,
                                velocity = 26.dp
                            )
                    )

                    Text(
                        text = song.artist.ifBlank { "未知歌手" },
                        color = Color.White.copy(alpha = 0.66f),
                        fontSize = 11.5.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier
                            .fillMaxWidth()
                            .basicMarquee(
                                iterations = if (isRenderActive && isScreenVisible) Int.MAX_VALUE else 0,
                                delayMillis = 1800,
                                initialDelayMillis = 1400,
                                velocity = 22.dp
                            )
                    )
                }

                val favHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .graphicsLayer {
                            val s = favScaleState.value
                            scaleX = s
                            scaleY = s
                        }
                        .softClickable(
                            pressScale = 0.78f,
                            onClick = {
                                favHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                onToggleFavorite()
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    PlumpHeartCanvasIcon(
                        isFavorite = isFavorite,
                        color = if (isFavorite) Color(0xFFFF4D6D) else Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(17.5.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LandscapeSecondsTimeLabel(
                    secondsState = displayTimeSecState,
                    color = if (isInteractingWithBar) readableAccentPrimary else Color.White.copy(alpha = 0.56f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Box(modifier = Modifier.weight(1f)) {
                    CometTailProgressBar(
                        fraction = 0f,
                        fractionProvider = progressFractionProvider,
                        isPlaying = isPlaying,
                        isInteracting = isInteractingWithBar,
                        currentTimeText = if (isInteractingWithBar) formatPlayerDuration((dragFraction * durationMs).toLong()) else "",
                        totalTimeText = formatPlayerDuration(durationMs),
                        climaxStartFrac = if (durationMs > 0L && climaxEndMs > climaxStartMs) {
                            (climaxStartMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        } else 0f,
                        climaxEndFrac = if (durationMs > 0L && climaxEndMs > climaxStartMs) {
                            (climaxEndMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        } else 0f,
                        highlightClimaxRange = highlightClimaxRange,
                        accentPrimary = accentPrimary,
                        accentSecondary = accentSecondary,
                        compact = true,
                        animateEffect = isRenderActive,
                        onDragStart = {
                            isInteractingWithBar = true
                            dragFraction = it
                        },
                        onDrag = { dragFraction = it },
                        onDragEnd = {
                            val targetMs = (dragFraction * latestDurationMs).toLong().coerceIn(0L, latestDurationMs.coerceAtLeast(0L))
                            settledSeekTargetMs = targetMs
                            settledSeekTimestampMs = android.os.SystemClock.elapsedRealtime()
                            livePosMsState.longValue = targetMs
                            latestOnSeekTo(targetMs)
                            isInteractingWithBar = false
                        },
                        onDragCancel = {
                            isInteractingWithBar = false
                        }
                    )
                }

                Text(
                    text = formatPlayerDuration(durationMs),
                    color = Color.White.copy(alpha = 0.56f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                )
            }

            LandscapeCompactControlRow(
                playMode = playMode,
                isPlaying = isPlaying,
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                onCyclePlayMode = onCyclePlayMode,
                onPrevious = onPrevious,
                onTogglePlay = onTogglePlay,
                onNext = onNext,
                onOpenQueue = onOpenQueue
            )
        }
    }
}

/**
 * 手机横屏专属紧凑低重心播放控制栏
 */
@Composable
private fun LandscapeCompactControlRow(
    playMode: PlayMode,
    isPlaying: Boolean,
    accentPrimary: Color,
    accentSecondary: Color,
    onCyclePlayMode: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onOpenQueue: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val readableAccentPrimary = remember(accentPrimary) { accentPrimary.readableOnDarkSurface(0.45f) }
    val prevNudge = remember { Animatable(0f) }
    val nextNudge = remember { Animatable(0f) }
    val morphProgressState = animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = ConceptMotion.expressiveSpring(),
        label = "landPlayMorph"
    )

    val landDockHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .softClickable(
                    pressScale = 0.84f,
                    onClick = {
                        landDockHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                        onCyclePlayMode()
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = playMode,
                transitionSpec = {
                    (scaleIn(initialScale = 0.7f, animationSpec = ConceptMotion.expressiveSpring()) + fadeIn(tween(140))) togetherWith
                        (scaleOut(targetScale = 0.7f) + fadeOut(tween(110)))
                },
                label = "landPlayModeMorph"
            ) { mode ->
                Canvas(modifier = Modifier.size(19.dp)) {
                    val w = size.width
                    val h = size.height
                    val stroke = 2.0.dp.toPx()
                    val tint = Color.White.copy(alpha = 0.84f)
                    when (mode) {
                        PlayMode.REPEAT_ALL -> {
                            val pad = w * 0.14f
                            val rectSize = Size(w - pad * 2, h - pad * 2)
                            drawArc(tint, -155f, 130f, false, Offset(pad, pad), rectSize, style = Stroke(stroke, cap = StrokeCap.Round))
                            drawArc(tint, 25f, 130f, false, Offset(pad, pad), rectSize, style = Stroke(stroke, cap = StrokeCap.Round))
                            val topTip = Offset(w * 0.78f, h * 0.26f)
                            drawLine(tint, topTip, Offset(topTip.x - 3.4.dp.toPx(), topTip.y - 0.8.dp.toPx()), stroke, StrokeCap.Round)
                            drawLine(tint, topTip, Offset(topTip.x - 0.8.dp.toPx(), topTip.y + 3.4.dp.toPx()), stroke, StrokeCap.Round)
                            val botTip = Offset(w * 0.22f, h * 0.74f)
                            drawLine(tint, botTip, Offset(botTip.x + 3.4.dp.toPx(), botTip.y + 0.8.dp.toPx()), stroke, StrokeCap.Round)
                            drawLine(tint, botTip, Offset(botTip.x + 0.8.dp.toPx(), botTip.y - 3.4.dp.toPx()), stroke, StrokeCap.Round)
                        }
                        PlayMode.REPEAT_ONE -> {
                            val pad = w * 0.14f
                            val rectSize = Size(w - pad * 2, h - pad * 2)
                            drawArc(readableAccentPrimary, -155f, 130f, false, Offset(pad, pad), rectSize, style = Stroke(stroke, cap = StrokeCap.Round))
                            drawArc(readableAccentPrimary, 25f, 130f, false, Offset(pad, pad), rectSize, style = Stroke(stroke, cap = StrokeCap.Round))
                            drawLine(Color.White, Offset(w * 0.50f, h * 0.34f), Offset(w * 0.50f, h * 0.66f), stroke, StrokeCap.Round)
                        }
                        PlayMode.SHUFFLE -> {
                            val path1 = Path().apply {
                                moveTo(w * 0.15f, h * 0.32f)
                                cubicTo(w * 0.45f, h * 0.32f, w * 0.55f, h * 0.68f, w * 0.85f, h * 0.68f)
                            }
                            val path2 = Path().apply {
                                moveTo(w * 0.15f, h * 0.68f)
                                cubicTo(w * 0.45f, h * 0.68f, w * 0.55f, h * 0.32f, w * 0.85f, h * 0.32f)
                            }
                            drawPath(path1, tint, style = Stroke(stroke, cap = StrokeCap.Round))
                            drawPath(path2, readableAccentPrimary, style = Stroke(stroke, cap = StrokeCap.Round))
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .size(44.dp)
                .graphicsLayer { translationX = prevNudge.value }
                .softClickable(
                    pressScale = 0.84f,
                    onClick = {
                        scope.launch {
                            prevNudge.animateTo(-8f, tween(80))
                            prevNudge.animateTo(0f, ConceptMotion.expressiveSpring())
                        }
                        onPrevious()
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(21.dp)) {
                val w = size.width
                val h = size.height
                val barW = w * 0.145f
                val barH = h * 0.60f
                val barTop = (h - barH) / 2f
                rotate(degrees = 180f, pivot = Offset(w / 2f, h / 2f)) {
                    val triPath = createPlumpPlayTrianglePath(w * 0.40f, h * 0.50f, min(w, h) * 0.66f)
                    drawPath(triPath, Color.White.copy(alpha = 0.92f))
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.92f),
                        topLeft = Offset(w * 0.72f, barTop),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .size(44.dp)
                .softClickable(pressScale = 0.86f, onClick = onTogglePlay),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                lerp(accentPrimary, Color.White, 0.12f),
                                accentPrimary,
                                lerp(accentPrimary, accentSecondary, 0.68f)
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(17.dp)) {
                    drawContinuousPlayPauseMorph(
                        morphProgress = morphProgressState.value,
                        color = Color.White
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .size(44.dp)
                .graphicsLayer { translationX = nextNudge.value }
                .softClickable(
                    pressScale = 0.84f,
                    onClick = {
                        scope.launch {
                            nextNudge.animateTo(8f, tween(80))
                            nextNudge.animateTo(0f, ConceptMotion.expressiveSpring())
                        }
                        onNext()
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(21.dp)) {
                val w = size.width
                val h = size.height
                val barW = w * 0.145f
                val barH = h * 0.60f
                val barTop = (h - barH) / 2f
                val triPath = createPlumpPlayTrianglePath(w * 0.40f, h * 0.50f, min(w, h) * 0.66f)
                drawPath(triPath, Color.White.copy(alpha = 0.92f))
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.92f),
                    topLeft = Offset(w * 0.72f, barTop),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                )
            }
        }

        Box(
            modifier = Modifier
                .size(44.dp)
                .softClickable(pressScale = 0.84f, onClick = onOpenQueue),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(19.dp)) {
                val w = size.width
                val h = size.height
                val stroke = 2.0.dp.toPx()
                val c = Color.White.copy(alpha = 0.84f)
                drawLine(c, Offset(w * 0.15f, h * 0.25f), Offset(w * 0.85f, h * 0.25f), stroke, StrokeCap.Round)
                drawLine(c, Offset(w * 0.15f, h * 0.52f), Offset(w * 0.58f, h * 0.52f), stroke, StrokeCap.Round)
                drawLine(c, Offset(w * 0.15f, h * 0.78f), Offset(w * 0.58f, h * 0.78f), stroke, StrokeCap.Round)
                drawCircle(readableAccentPrimary, radius = 2.3.dp.toPx(), center = Offset(w * 0.75f, h * 0.76f))
                drawLine(readableAccentPrimary, Offset(w * 0.82f, h * 0.76f), Offset(w * 0.82f, h * 0.48f), stroke * 0.9f, StrokeCap.Round)
                drawLine(readableAccentPrimary, Offset(w * 0.82f, h * 0.48f), Offset(w * 0.92f, h * 0.54f), stroke * 0.9f, StrokeCap.Round)
            }
        }
    }
}

/**
 * 自研横屏右上角「拟真黑胶 / 圆角封面」一键切换无框矢量图标：
 * 与相邻的流光棱镜背景图标保持一致的 20dp 光学尺寸与 1.8dp 描边语汇，
 * 激活黑胶态时盘芯与唱臂以封面动态流光色点亮，非激活态保持克制半透纯白。
 */
@Composable
internal fun LandscapeVinylToggleCanvasIcon(
    isVinyl: Boolean,
    accentColor: Color,
    secondaryColor: Color
) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        val stroke = 1.75.dp.toPx()
        val discCenter = Offset(w * 0.45f, h * 0.54f)
        val discR = w * 0.36f
        val discColor = if (isVinyl) accentColor else Color.White.copy(alpha = 0.86f)
        val armColor = if (isVinyl) secondaryColor else Color.White.copy(alpha = 0.86f)

        // 1. 黑胶外圈
        drawCircle(
            color = discColor,
            radius = discR,
            center = discCenter,
            style = Stroke(width = stroke)
        )

        // 2. 盘面微沟槽高光弧（上下对称微弧，强化唱片识别度）
        val grooveR = discR * 0.64f
        val grooveTopLeft = Offset(discCenter.x - grooveR, discCenter.y - grooveR)
        val grooveSize = Size(grooveR * 2f, grooveR * 2f)
        drawArc(
            color = discColor.copy(alpha = if (isVinyl) 0.68f else 0.48f),
            startAngle = 128f,
            sweepAngle = 56f,
            useCenter = false,
            topLeft = grooveTopLeft,
            size = grooveSize,
            style = Stroke(width = stroke * 0.62f, cap = StrokeCap.Round)
        )
        drawArc(
            color = discColor.copy(alpha = if (isVinyl) 0.68f else 0.48f),
            startAngle = -52f,
            sweepAngle = 46f,
            useCenter = false,
            topLeft = grooveTopLeft,
            size = grooveSize,
            style = Stroke(width = stroke * 0.62f, cap = StrokeCap.Round)
        )

        // 3. 中心标签圆环与主轴微点
        drawCircle(
            color = if (isVinyl) secondaryColor else Color.White.copy(alpha = 0.88f),
            radius = discR * 0.28f,
            center = discCenter,
            style = Stroke(width = stroke * 0.85f)
        )
        drawCircle(
            color = if (isVinyl) Color.White else Color.White.copy(alpha = 0.72f),
            radius = w * 0.042f,
            center = discCenter
        )

        // 4. 右上精密唱臂与转轴（激活态呈现落针姿态，非激活态略微外扬）
        val pivot = Offset(w * 0.85f, h * 0.18f)
        val stylus = if (isVinyl) Offset(w * 0.72f, h * 0.49f) else Offset(w * 0.82f, h * 0.48f)
        drawCircle(
            color = armColor,
            radius = w * 0.068f,
            center = pivot
        )
        drawLine(
            color = armColor,
            start = pivot,
            end = stylus,
            strokeWidth = stroke * 0.86f,
            cap = StrokeCap.Round
        )
    }
}

/**
 * 自研横屏右上角「流光棱镜背景切换」无框矢量图标
 */
@Composable
internal fun LandscapeBackgroundPrismCanvasIcon(
    accentColor: Color,
    secondaryColor: Color
) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        val stroke = 1.8.dp.toPx()
        val white = Color.White.copy(alpha = 0.88f)

        drawRoundRect(
            color = white,
            topLeft = Offset(w * 0.12f, h * 0.16f),
            size = Size(w * 0.76f, h * 0.68f),
            cornerRadius = CornerRadius(w * 0.20f, w * 0.20f),
            style = Stroke(width = stroke)
        )

        val wavePath = Path().apply {
            moveTo(w * 0.16f, h * 0.66f)
            cubicTo(
                w * 0.36f, h * 0.42f,
                w * 0.56f, h * 0.74f,
                w * 0.84f, h * 0.46f
            )
        }
        drawPath(
            path = wavePath,
            brush = Brush.horizontalGradient(listOf(accentColor, secondaryColor)),
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        drawCircle(
            color = accentColor,
            radius = w * 0.09f,
            center = Offset(w * 0.36f, h * 0.36f)
        )
    }
}

@Composable
private fun LandscapeSecondsTimeLabel(
    secondsState: State<Long>,
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
    fontWeight: FontWeight
) {
    val sec = secondsState.value
    Text(
        text = formatPlayerDuration(sec * 1000L),
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
    )
}

internal fun formatPlayerDuration(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(java.util.Locale.getDefault(), "%02d:%02d", minutes, seconds)
}
