package com.concept.music.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.Song
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.FrostedGlassVariant
import com.concept.music.ui.theme.LocalConceptBackdropState
import com.concept.music.ui.theme.colorOsFrostedGlass
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.rememberIsLifecycleStarted
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 独立圆角长条形上层悬浮播放控制条（Floating Capsule MiniPlayer）：
 * 采用圆润饱满重绘播放/暂停与播放队列矢量图标，保持全应用视觉风格高度统一。
 */
@Composable
fun MiniPlayerBar(
    currentSong: Song?,
    isPlaying: Boolean,
    currentPositionMs: Long = 0L,
    durationMs: Long = 0L,
    onTogglePlay: () -> Unit,
    onPreviousClick: () -> Unit = {},
    onNextClick: () -> Unit,
    onBarClick: () -> Unit,
    onQueueClick: () -> Unit,
    modifier: Modifier = Modifier,
    isVisibleOnScreen: Boolean = true,
    isLoading: Boolean = false,
    positionProvider: () -> Long = { currentPositionMs },
    freezeBackdrop: Boolean = false
) {
    if (currentSong == null) return

    val isDark = LocalIsDarkTheme.current
    val backdropState = com.concept.music.ui.theme.LocalConceptBackdropState.current
    val capsuleShape = remember { RoundedCornerShape(29.dp) }
    val vinylRimBrush = remember {
        Brush.radialGradient(listOf(Color(0xFF2B3242), Color(0xFF121620)))
    }

    val primaryTextColor = if (isDark) MaterialTheme.colorScheme.onSurface else Color(0xFF0F1D33)
    val subTextColor = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF0F1D33).copy(alpha = 0.70f)
    val goldColor = if (isDark) VipGold else Color(0xFFC47F00)

    val isLifecycleStarted = com.concept.music.ui.theme.rememberIsScreenActiveAndVisible()
    val reducedMotion = LocalReducedMotionEnabled.current
    val isLegacyGpu = android.os.Build.VERSION.SDK_INT <= 30
    // 仅在真正出声（!isLoading）时驱动黑胶旋转，缓冲连接阶段保持静止配合外圈流光弧明确传达「加载缓冲中」
    val effectiveMiniPlaying = isPlaying && !isLoading && isLifecycleStarted && isVisibleOnScreen && !reducedMotion
    val scope = rememberCoroutineScope()
    val rotationDegState = remember { mutableFloatStateOf(0f) }
    var wasMiniVinylPlaying by remember { mutableStateOf(effectiveMiniPlaying) }
    val dragOffsetX = remember {
        Animatable(
            initialValue = 0f,
            visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
        )
    }

    // 30fps 柔和相位旋转（GPU 纯矩阵 rotationZ，16s/圈 = 22.5°/s，36dp 迷你封面约 0.75°/帧 ≈ 0.69px/帧，
    // 直接驱动 mutableFloatStateOf 零 Animatable.snapTo MutatorMutex 开销；保留起转 480ms 二次加速 + 暂停 380ms 惯性收尾）
    LaunchedEffect(effectiveMiniPlaying, isPlaying, isLifecycleStarted, isVisibleOnScreen, reducedMotion) {
        if (effectiveMiniPlaying) {
            // 从静止起转时先执行 480ms 二次加速（末速度精准匹配 360°/16s = 22.5°/s，C1 角速度连续零顿挫）
            if (!wasMiniVinylPlaying) {
                wasMiniVinylPlaying = true
                val startDeg = rotationDegState.floatValue
                var startNanos = 0L
                val accelDurationNs = 480_000_000f
                while (isActive) {
                    val done = withFrameNanos { now ->
                        if (startNanos == 0L) startNanos = now
                        val f = ((now - startNanos) / accelDurationNs).coerceIn(0f, 1f)
                        rotationDegState.floatValue = (startDeg + 5.4f * f * f) % 360f
                        f >= 1f
                    }
                    if (done) break
                }
            }
            val throttleSleepMs = 26L // 精准对齐 60/120Hz VSYNC → 33.3ms (30fps)，避免发现/我的页静置播放时 120Hz Choreographer 空唤醒
            var lastNanos = 0L
            while (isActive) {
                val deltaDeg = withFrameNanos { frameNanos ->
                    val deg = if (lastNanos != 0L) {
                        val deltaSec = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.12f)
                        deltaSec * (360f / 16f)
                    } else 0f
                    lastNanos = frameNanos
                    deg
                }
                if (deltaDeg > 0f) {
                    rotationDegState.floatValue = (rotationDegState.floatValue + deltaDeg) % 360f
                }
                if (!com.concept.music.ui.theme.DisplayRefreshRateVoting.isInActiveInteractionWindow()) {
                    kotlinx.coroutines.delay(throttleSleepMs)
                }
            }
        } else if (wasMiniVinylPlaying && isLifecycleStarted && isVisibleOnScreen && !reducedMotion) {
            wasMiniVinylPlaying = false
            val startDeg = rotationDegState.floatValue
            var startNanos = 0L
            val decelDurationNs = 380_000_000f
            while (isActive) {
                val done = withFrameNanos { now ->
                    if (startNanos == 0L) startNanos = now
                    val f = ((now - startNanos) / decelDurationNs).coerceIn(0f, 1f)
                    val eased = ConceptMotion.EmphasizedDecelerate.transform(f)
                    rotationDegState.floatValue = (startDeg + 11f * eased) % 360f
                    f >= 1f
                }
                if (done) break
            }
        } else {
            wasMiniVinylPlaying = false
        }
    }

    val density = androidx.compose.ui.platform.LocalDensity.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val swipeThreshold = remember(density) { with(density) { 64.dp.toPx() } }
    val swipePreviewThreshold = remember(density) { with(density) { 20.dp.toPx() } }
    val maxDragPx = remember(density) { with(density) { 112.dp.toPx() } }

    // 切歌兜底复位：若外部切歌导致 pointerInput 重建，自动确保位移归零绝不卡死
    LaunchedEffect(currentSong.id) {
        if (abs(dragOffsetX.value) > 0.1f) {
            dragOffsetX.animateTo(
                targetValue = 0f,
                animationSpec = ConceptMotion.gentleBounceSpring(
                    visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                )
            )
        }
    }

    // 使用 derivedStateOf 将连续像素偏移离散化为 5 个区间状态 (-2, -1, 0, 1, 2)，手指横滑全程 0 次不必要重组
    val swipeStage by remember(swipeThreshold, swipePreviewThreshold) {
        derivedStateOf {
            val dx = dragOffsetX.value
            when {
                dx <= -swipeThreshold -> -2
                dx < -swipePreviewThreshold -> -1
                dx >= swipeThreshold -> 2
                dx > swipePreviewThreshold -> 1
                else -> 0
            }
        }
    }
    val isSwipingNext = swipeStage < 0
    val isSwipingPrev = swipeStage > 0
    val willTriggerSwitch = abs(swipeStage) == 2

    LaunchedEffect(willTriggerSwitch) {
        if (willTriggerSwitch) {
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        val adaptiveInfo = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
        Box(
            modifier = Modifier
                .then(
                    if (adaptiveInfo.miniPlayerMaxWidth != androidx.compose.ui.unit.Dp.Unspecified) {
                        Modifier.widthIn(max = adaptiveInfo.miniPlayerMaxWidth)
                    } else Modifier
                )
                .fillMaxWidth()
                .height(58.dp)
                .then(
                    if (isLegacyGpu) Modifier
                    else Modifier.conceptSoftPopupShadow(
                        cornerRadius = 29.dp,
                        isDark = isDark,
                        ambientAlphaMultiplier = if (isDark) 0.96f else 0.72f
                    )
                )
        ) {
        Surface(
            shape = capsuleShape,
            color = Color.Transparent,
            shadowElevation = 0.dp,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(currentSong.id, swipeThreshold, maxDragPx) {
                    var rawDx = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { rawDx = 0f },
                        onDragEnd = {
                            val finalOffset = dragOffsetX.value
                            rawDx = 0f
                            when {
                                finalOffset <= -swipeThreshold -> onNextClick()
                                finalOffset >= swipeThreshold -> onPreviousClick()
                            }
                            scope.launch {
                                dragOffsetX.animateTo(
                                    targetValue = 0f,
                                    animationSpec = ConceptMotion.gentleBounceSpring(
                                        visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                    )
                                )
                            }
                        },
                        onDragCancel = {
                            rawDx = 0f
                            scope.launch {
                                dragOffsetX.animateTo(
                                    targetValue = 0f,
                                    animationSpec = ConceptMotion.gentleBounceSpring(
                                        visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                    )
                                )
                            }
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            rawDx += dragAmount
                            val dampened = (maxDragPx * kotlin.math.tanh((rawDx / maxDragPx).toDouble())).toFloat()
                            scope.launch {
                                dragOffsetX.snapTo(dampened)
                            }
                        }
                    )
                }
                .softCardClickable(
                    shape = capsuleShape,
                    clip = false,
                    pressScale = 0.985f,
                    pressAlpha = 0.95f,
                    onClick = onBarClick
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .colorOsFrostedGlass(
                        backdropState = backdropState,
                        shape = capsuleShape,
                        isDark = isDark,
                        variant = FrostedGlassVariant.FLOATING_CAPSULE,
                        freezeBackdrop = freezeBackdrop
                    )
                    .padding(start = 9.dp, end = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            val d = dragOffsetX.value
                            translationX = d * 0.42f
                            alpha = (1f - (abs(d) / 340f)).coerceIn(0.35f, 1f)
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(vinylRimBrush)
                            .border(
                                width = 0.75.dp,
                                color = ConceptPrimary.copy(alpha = if (isDark) 0.24f else 0.18f),
                                shape = CircleShape
                            )
                            .padding(3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val miniCoverModel = rememberOptimizedAsyncImageModel(
                            rawUrl = currentSong.coverUrl,
                            sizePx = 132,
                            targetCdnSize = "150"
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    rotationZ = rotationDegState.floatValue
                                    shape = CircleShape
                                    clip = true
                                }
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            if (miniCoverModel != null) {
                                AsyncImage(
                                    model = miniCoverModel,
                                    contentDescription = currentSong.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.MusicNote,
                                    contentDescription = null,
                                    tint = ConceptPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (isDark) Color(0xFF141C2E) else Color.White)
                        )
                    }

                    Spacer(modifier = Modifier.width(11.dp))

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.Center
                    ) {
                        AnimatedContent(
                            targetState = currentSong,
                            contentKey = { it.id },
                            transitionSpec = {
                                (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                                    slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it / 3 })
                                    .togetherWith(
                                        fadeOut(tween(150, easing = FastOutSlowInEasing)) +
                                            slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { -it / 3 }
                                    )
                            },
                            label = "miniPlayerSongTitleTransition"
                        ) { displaySong ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = displaySong.title,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        color = primaryTextColor,
                                        fontSize = 14.sp
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                when {
                                    displaySong.isHiRes -> {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        BadgeTag(text = "Hi-Res", color = goldColor)
                                    }
                                    displaySong.isLossless -> {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        BadgeTag(text = "SQ", color = ConceptPrimary)
                                    }
                                    displaySong.quality == "320" -> {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        BadgeTag(text = "HQ", color = ConceptPrimary)
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(2.dp))

                        val subtitleHint = when {
                            isSwipingNext -> if (willTriggerSwitch) "松手切下一首 ▶" else "左滑切下一首"
                            isSwipingPrev -> if (willTriggerSwitch) "◀ 松手切上一首" else "右滑切上一首"
                            else -> currentSong.artist.ifBlank { "未知歌手" }
                        }
                        val subtitleColor = if (willTriggerSwitch) ConceptPrimary else subTextColor

                        Text(
                            text = subtitleHint,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = subtitleColor,
                                fontWeight = if (willTriggerSwitch) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 11.5.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                // 右侧双按钮区：圆润饱满播放/暂停与圆润播放队列按钮（44dp 舒适触控热区，视觉图标尺寸不变）
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    MiniPlayerPlayProgressButton(
                        songId = currentSong.id,
                        isPlaying = isPlaying,
                        isLoading = isLoading,
                        isDark = isDark,
                        isVisibleOnScreen = isVisibleOnScreen,
                        initialPositionMs = currentPositionMs,
                        durationMs = durationMs,
                        positionProvider = positionProvider,
                        onTogglePlay = onTogglePlay
                    )

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .softClickable(
                                pressScale = 0.88f,
                                pressAlpha = 0.80f,
                                onClick = onQueueClick
                            )
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (isDark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.66f),
                            border = if (isDark) null else androidx.compose.foundation.BorderStroke(0.6.dp, Color.White.copy(alpha = 0.85f)),
                            modifier = Modifier.size(36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                val iconTint = if (isDark) Color.White.copy(alpha = 0.90f) else ConceptPrimary
                                Canvas(modifier = Modifier.size(18.dp)) {
                                    val w = size.width
                                    val h = size.height
                                    val stroke = 2.1.dp.toPx()
                                    drawLine(iconTint, Offset(w * 0.16f, h * 0.26f), Offset(w * 0.80f, h * 0.26f), stroke, StrokeCap.Round)
                                    drawLine(iconTint, Offset(w * 0.16f, h * 0.50f), Offset(w * 0.62f, h * 0.50f), stroke, StrokeCap.Round)
                                    drawLine(iconTint, Offset(w * 0.16f, h * 0.74f), Offset(w * 0.48f, h * 0.74f), stroke, StrokeCap.Round)
                                    drawCircle(ConceptCyanAccent, radius = 2.6.dp.toPx(), center = Offset(w * 0.72f, h * 0.74f))
                                    drawLine(ConceptCyanAccent, Offset(w * 0.80f, h * 0.74f), Offset(w * 0.80f, h * 0.40f), stroke * 0.9f, StrokeCap.Round)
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

@Composable
private fun MiniPlayerPlayProgressButton(
    songId: String,
    isPlaying: Boolean,
    isLoading: Boolean,
    isDark: Boolean,
    isVisibleOnScreen: Boolean,
    initialPositionMs: Long,
    durationMs: Long,
    positionProvider: () -> Long,
    onTogglePlay: () -> Unit
) {
    val isLifecycleStarted = com.concept.music.ui.theme.rememberIsScreenActiveAndVisible()
    val reducedMotion = LocalReducedMotionEnabled.current
    // 延迟至 drawBehind 阶段读取已量化 2° 步长的进度角（仅角度实际跳变时写入，避免 5Hz 重复绘制失效，像素 100% 一致）
    fun computeQuantizedSweepDeg(posMs: Long): Int {
        if (durationMs <= 0L) return 0
        val fraction = (posMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        if (fraction <= 0.005f) return 0
        return (kotlin.math.round(fraction * 180f).toInt() * 2).coerceIn(2, 360)
    }
    val quantizedSweepDegState = remember { mutableIntStateOf(computeQuantizedSweepDeg(positionProvider())) }
    LaunchedEffect(songId, initialPositionMs, durationMs) {
        val next = computeQuantizedSweepDeg(positionProvider())
        if (quantizedSweepDegState.intValue != next) quantizedSweepDegState.intValue = next
    }
    LaunchedEffect(songId, isPlaying, isLoading, isLifecycleStarted, isVisibleOnScreen, durationMs, positionProvider) {
        val initDeg = computeQuantizedSweepDeg(positionProvider())
        if (quantizedSweepDegState.intValue != initDeg) quantizedSweepDegState.intValue = initDeg
        val pollMs = 200L
        if (isPlaying && !isLoading && isLifecycleStarted && isVisibleOnScreen) {
            while (isActive) {
                val nextDeg = computeQuantizedSweepDeg(positionProvider())
                if (quantizedSweepDegState.intValue != nextDeg) {
                    quantizedSweepDegState.intValue = nextDeg
                }
                kotlinx.coroutines.delay(pollMs)
            }
        }
    }

    // 160ms 瞬态防抖门控：缓存极速起播全程零闪烁；超过 160ms 的网络缓冲以 220ms 柔和淡入、出声时以 260ms 柔和淡出
    var showLoadingHalo by remember { mutableStateOf(false) }
    LaunchedEffect(isLoading) {
        if (isLoading) {
            kotlinx.coroutines.delay(160L)
            showLoadingHalo = true
        } else {
            showLoadingHalo = false
        }
    }
    val loadingHaloAlphaState = animateFloatAsState(
        targetValue = if (showLoadingHalo && !reducedMotion) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (showLoadingHalo) 220 else 260,
            easing = FastOutSlowInEasing
        ),
        label = "miniLoadingHaloAlpha"
    )
    val shouldSpinHalo by remember {
        derivedStateOf { showLoadingHalo || loadingHaloAlphaState.value > 0.01f }
    }

    // 缓冲态外圈彗星流光旋转角（独立 40dp Offscreen GPU 纹理纯矩阵旋转，0 SW Path Mask 重光栅，全设备原生满帧 60/120Hz）
    val loadingSpinAnim = remember { Animatable(0f) }
    LaunchedEffect(shouldSpinHalo, isLifecycleStarted, isVisibleOnScreen, reducedMotion) {
        if (shouldSpinHalo && isLifecycleStarted && isVisibleOnScreen && !reducedMotion) {
            while (isActive) {
                loadingSpinAnim.animateTo(
                    targetValue = loadingSpinAnim.value + 360f,
                    animationSpec = tween(durationMillis = 1020, easing = LinearEasing)
                )
            }
        }
    }

    val playPauseMorph by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = ConceptMotion.expressiveSpring(),
        label = "miniPlayPauseMorph"
    )
    val playButtonBgBrush = remember {
        Brush.linearGradient(listOf(ConceptPrimary, ConceptCyanAccent.copy(alpha = 0.9f)))
    }

    Box(
        modifier = Modifier
            .size(44.dp)
            .softClickable(
                pressScale = 0.88f,
                pressAlpha = 0.85f,
                onClick = onTogglePlay
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier.size(40.dp),
            contentAlignment = Alignment.Center
        ) {
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val strokeW = 2.2.dp.toPx()
                    val trackColor = ConceptPrimary.copy(alpha = if (isDark) 0.22f else 0.16f)
                    val trackStroke = Stroke(width = strokeW)
                    val arcStroke = Stroke(width = strokeW, cap = StrokeCap.Round)
                    val sweepBrush = Brush.sweepGradient(
                        listOf(ConceptPrimary, ConceptCyanAccent, ConceptPrimary)
                    )
                    onDrawBehind {
                        drawCircle(
                            color = trackColor,
                            style = trackStroke
                        )
                        val haloAlpha = loadingHaloAlphaState.value.coerceIn(0f, 1f)
                        val quantizedSweepDeg = quantizedSweepDegState.intValue
                        // 真实断点进度弧全程常驻不消失（量化至 2° 步长减少 SW Path Mask 碎片，缓冲期柔和降亮）
                        if (quantizedSweepDeg > 0) {
                            val baseProgressAlpha = (1f - 0.56f * haloAlpha).coerceIn(0.40f, 1f)
                            drawArc(
                                brush = sweepBrush,
                                startAngle = -90f,
                                sweepAngle = quantizedSweepDeg.toFloat(),
                                useCenter = false,
                                style = arcStroke,
                                alpha = baseProgressAlpha
                            )
                        }
                    }
                }
        )

        // 独立 40dp 静态彗星弧离屏缓存层：仅在缓冲态挂载，圆头弧形 Path 仅光栅化 1 次并由 GPU 纯矩阵 rotationZ 旋转，彻底根治 250+ SW Path Mask 抖动
        if (shouldSpinHalo) {
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        rotationZ = (loadingSpinAnim.value % 360f) - 305f
                        alpha = loadingHaloAlphaState.value.coerceIn(0f, 1f)
                        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                    }
                    .drawWithCache {
                        val loadingArcStroke = Stroke(width = 2.45.dp.toPx(), cap = StrokeCap.Round)
                        val cometSweepBrush = Brush.sweepGradient(
                            0.00f to Color.Transparent,
                            0.06f to ConceptPrimary.copy(alpha = 0.04f),
                            0.30f to ConceptPrimary.copy(alpha = 0.48f),
                            0.52f to ConceptCyanAccent.copy(alpha = 0.94f),
                            0.60f to Color(0xFFE0FCFF),
                            0.66f to Color.Transparent,
                            1.00f to Color.Transparent
                        )
                        onDrawBehind {
                            drawArc(
                                brush = cometSweepBrush,
                                startAngle = 20f,
                                sweepAngle = 195f,
                                useCenter = false,
                                style = loadingArcStroke
                            )
                        }
                    }
            )
        }

        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(playButtonBgBrush),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(15.dp)) {
                drawContinuousPlayPauseMorph(
                    morphProgress = playPauseMorph,
                    color = Color.White
                )
            }
        }
        }
    }
}
