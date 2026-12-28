package com.concept.music.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.rememberCoverColorRoles
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.SavedPlayQueue
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tanh
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel

/**
 * 3D 最近队列叠卡橡皮筋越界阻尼纯函数：
 * 在合法索引 `[0..maxIndex]` 内保持 1:1 跟手；超出首尾边界时施加平滑 `tanh` 橡皮筋阻力（最大允许 `±0.28` 卡位弹性）。
 */
internal fun applyDeckRubberBand(rawIndex: Float, maxIndex: Int): Float {
    val maxF = maxIndex.coerceAtLeast(0).toFloat()
    return when {
        rawIndex < 0f -> -0.28f * tanh((-rawIndex / 0.42f).toDouble()).toFloat()
        rawIndex > maxF -> maxF + 0.28f * tanh(((rawIndex - maxF) / 0.42f).toDouble()).toFloat()
        else -> rawIndex
    }
}

/**
 * 3D 最近队列叠卡惯性甩切落点计算纯函数（基于 `VelocityTracker` 实时水平速度）：
 * - 轻快一甩（`|vx| >= flingThresholdPxPerSec`）即顺势切换上/下一张卡（高速大甩最多顺滑跨 2 卡）；
 * - 慢拖超过 `28%` 步距亦可自然翻页，彻底消除旧版「短滑必弹回」的发涩手感。
 */
internal fun resolveDeckFlingTarget(
    startIndex: Int,
    currentFocus: Float,
    velocityPxPerSec: Float,
    flingThresholdPxPerSec: Float,
    maxIndex: Int
): Int {
    if (maxIndex <= 0) return 0
    val absVel = abs(velocityPxPerSec)
    val rawTarget = when {
        absVel >= flingThresholdPxPerSec * 2.6f -> {
            // 高速大甩：顺势跨越 2 张卡
            val step = if (velocityPxPerSec < 0f) 2 else -2
            startIndex + step
        }
        absVel >= flingThresholdPxPerSec -> {
            // 轻快甩动：顺势前进/后退 1 张卡
            val step = if (velocityPxPerSec < 0f) 1 else -1
            startIndex + step
        }
        else -> {
            val deltaFromStart = currentFocus - startIndex
            when {
                deltaFromStart >= 0.28f -> startIndex + 1
                deltaFromStart <= -0.28f -> startIndex - 1
                else -> currentFocus.roundToInt()
            }
        }
    }
    return rawTarget.coerceIn(0, maxIndex)
}

/**
 * 3D 错位重叠卡片队列挑选页面 (RecentQueuesStaggeredDeckPage)：
 * 支持最多 5 个最近播放队列，采用 `VelocityTracker` 真实物理惯性甩切、密度自适应步距、首尾柔顺橡皮筋阻尼、
 * 随时可打断临界阻尼弹簧与全绘制期连续 3D 渲染与流体指示点。
 */
@Composable
internal fun RecentQueuesStaggeredDeckPage(
    recentQueues: List<SavedPlayQueue>,
    activeQueueId: String,
    accentColor: Color,
    secondaryAccentColor: Color,
    cardBg: Color,
    textPrimary: Color,
    textSecondary: Color,
    isLandscape: Boolean,
    onSelectQueue: (String) -> Unit,
    onDeleteQueue: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val densityObj = LocalDensity.current
    val density = densityObj.density
    val haptic = LocalHapticFeedback.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val roles = rememberCoverColorRoles(accentColor)

    if (recentQueues.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("暂无最近播放队列记录", color = textSecondary, fontSize = 13.sp)
        }
        return
    }

    val initialIdx = remember(recentQueues, activeQueueId) {
        recentQueues.indexOfFirst { it.id == activeQueueId }.takeIf { it >= 0 } ?: 0
    }
    val animatedFocusIndex = remember {
        Animatable(
            initialValue = initialIdx.toFloat(),
            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        )
    }
    var settleJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(recentQueues.size) {
        val clamped = animatedFocusIndex.value.coerceIn(0f, (recentQueues.size - 1).coerceAtLeast(0).toFloat())
        animatedFocusIndex.snapTo(clamped)
    }

    // 密度自适应单卡步距与惯性甩切速度阈值
    val stridePx = remember(densityObj, isLandscape) {
        with(densityObj) { (if (isLandscape) 210.dp else 186.dp).toPx() }
    }
    val flingThresholdPxPerSec = remember(densityObj) {
        with(densityObj) { 380.dp.toPx() }
    }
    val deckSettleSpring = remember {
        spring<Float>(
            dampingRatio = 0.86f,
            stiffness = 320f,
            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        )
    }

    // 使用 derivedStateOf 隔离焦点索引整数态：横滑连续拖拽期间绝不触发全弹窗重组
    val activeFocusInt by remember(recentQueues.size) {
        derivedStateOf {
            animatedFocusIndex.value.roundToInt().coerceIn(0, (recentQueues.size - 1).coerceAtLeast(0))
        }
    }

    fun animateDeckTo(targetIdx: Int, initialVelocityPagesPerSec: Float = 0f) {
        val clamped = targetIdx.coerceIn(0, (recentQueues.size - 1).coerceAtLeast(0))
        settleJob?.cancel()
        settleJob = scope.launch {
            if (reducedMotion) {
                animatedFocusIndex.snapTo(clamped.toFloat())
            } else {
                animatedFocusIndex.animateTo(
                    targetValue = clamped.toFloat(),
                    animationSpec = deckSettleSpring,
                    initialVelocity = initialVelocityPagesPerSec.coerceIn(-9f, 9f)
                )
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 3D 错位重叠卡片舞台
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isLandscape) 225.dp else 286.dp)
                .pointerInput(recentQueues.size, stridePx, flingThresholdPxPerSec) {
                    val velocityTracker = VelocityTracker()
                    var dragStartIdx = 0
                    var rawUnclampedFocus = 0f
                    var lastHapticIdx = -1
                    detectHorizontalDragGestures(
                        onDragStart = {
                            settleJob?.cancel()
                            settleJob = null
                            velocityTracker.resetTracking()
                            rawUnclampedFocus = animatedFocusIndex.value
                            dragStartIdx = rawUnclampedFocus.roundToInt().coerceIn(0, recentQueues.lastIndex)
                            lastHapticIdx = dragStartIdx
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            rawUnclampedFocus += -dragAmount / stridePx
                            val rubberBanded = applyDeckRubberBand(rawUnclampedFocus, recentQueues.lastIndex)
                            val crossedIdx = rubberBanded.roundToInt().coerceIn(0, recentQueues.lastIndex)
                            if (crossedIdx != lastHapticIdx) {
                                lastHapticIdx = crossedIdx
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            scope.launch { animatedFocusIndex.snapTo(rubberBanded) }
                        },
                        onDragEnd = {
                            val vx = velocityTracker.calculateVelocity().x
                            val target = resolveDeckFlingTarget(
                                startIndex = dragStartIdx,
                                currentFocus = animatedFocusIndex.value,
                                velocityPxPerSec = vx,
                                flingThresholdPxPerSec = flingThresholdPxPerSec,
                                maxIndex = recentQueues.lastIndex
                            )
                            val initialPageVel = -vx / stridePx
                            animateDeckTo(target, initialVelocityPagesPerSec = initialPageVel)
                        },
                        onDragCancel = {
                            val target = animatedFocusIndex.value.roundToInt().coerceIn(0, recentQueues.lastIndex)
                            animateDeckTo(target, initialVelocityPagesPerSec = 0f)
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            recentQueues.forEachIndexed { idx, savedQueue ->
                val isFocused = idx == activeFocusInt
                val staticDistance = abs(idx - activeFocusInt)
                val isCurrentPlayingQueue = savedQueue.id == activeQueueId || (activeQueueId.isBlank() && idx == 0)
                val coverSong = savedQueue.songs.getOrNull(savedQueue.currentIndex) ?: savedQueue.songs.firstOrNull()
                val cardShape = RoundedCornerShape(22.dp)

                Surface(
                    shape = cardShape,
                    color = cardBg,
                    modifier = Modifier
                        .zIndex(10f - staticDistance)
                        .width(if (isLandscape) 330.dp else 288.dp)
                        .fillMaxHeight(0.94f)
                        .graphicsLayer {
                            // 严格在 Draw/Layer 阶段读取 animatedFocusIndex.value 并驱动 3D 变换与阴影，拖拽全程 0 次重组
                            val relativeOffset = idx - animatedFocusIndex.value
                            val absOffset = abs(relativeOffset)
                            val cardScale = (1f - absOffset * 0.10f).coerceIn(0.74f, 1f)
                            val cardAlpha = (1f - absOffset * 0.22f).coerceIn(0.38f, 1f)
                            cameraDistance = 16f * density
                            translationX = relativeOffset * 58f * density
                            translationY = absOffset * 12f * density
                            scaleX = cardScale
                            scaleY = cardScale
                            rotationY = (-relativeOffset * 11.5f).coerceIn(-26f, 26f)
                            rotationZ = (relativeOffset * 2.2f).coerceIn(-6.5f, 6.5f)
                            alpha = cardAlpha
                            shadowElevation = (20f - absOffset * 5f).coerceAtLeast(4f) * density
                            shape = cardShape
                            clip = true
                        }
                        .drawWithContent {
                            drawContent()
                            // 背面卡片柔暗压光层（纯 Draw-Phase 零重组，强化前后立体聚焦层次）
                            val absOffset = abs(idx - animatedFocusIndex.value)
                            val dimAlpha = (absOffset * 0.14f).coerceIn(0f, 0.26f)
                            if (dimAlpha > 0.005f) {
                                drawRect(color = Color.Black.copy(alpha = dimAlpha))
                            }
                        }
                        .softCardClickable(shape = cardShape) {
                            if (!isFocused) {
                                animateDeckTo(idx)
                            } else {
                                onSelectQueue(savedQueue.id)
                            }
                        }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        if (isFocused) roles.primaryContainer else roles.primaryContainer.copy(alpha = 0.35f),
                                        cardBg
                                    )
                                )
                            )
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // 卡片头部：队列封面 + 标题 + 删除按钮
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(roles.secondaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                if (coverSong != null && coverSong.coverUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = rememberOptimizedAsyncImageModel(rawUrl = coverSong.coverUrl, sizePx = 140, targetCdnSize = "150"),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = null, tint = roles.onSecondaryContainer)
                                }
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Surface(
                                        shape = RoundedCornerShape(5.dp),
                                        color = if (isCurrentPlayingQueue) roles.primary else textPrimary.copy(alpha = 0.1f)
                                    ) {
                                        Text(
                                            text = if (isCurrentPlayingQueue) "当前队列" else "队列 #${idx + 1}",
                                            color = if (isCurrentPlayingQueue) roles.onPrimary else textSecondary,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "共 ${savedQueue.songs.size} 首",
                                        color = textSecondary,
                                        fontSize = 10.5.sp
                                    )
                                }
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = savedQueue.title,
                                    color = textPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { onDeleteQueue(savedQueue.id) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "删除此队列",
                                    tint = textSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        // 卡片曲目预览列表（已移除底部冗余按钮，点击卡片即刻切换播放）
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(top = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val maxPreview = if (isLandscape) 4 else 5
                            savedQueue.songs.take(maxPreview).forEachIndexed { sIdx, s ->
                                val isCurSong = sIdx == savedQueue.currentIndex
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isCurSong) roles.primaryContainer else Color.Transparent)
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = (sIdx + 1).toString().padStart(2, '0'),
                                        color = if (isCurSong) roles.onPrimaryContainer else textSecondary.copy(alpha = 0.6f),
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.width(20.dp)
                                    )
                                    Text(
                                        text = s.title,
                                        color = if (isCurSong) roles.onPrimaryContainer else textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = if (isCurSong) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = s.artist,
                                        color = if (isCurSong) roles.onPrimaryContainerSubtle else textSecondary,
                                        fontSize = 10.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 76.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // 底部卡片位置指示点（Draw-Phase 1:1 流体宽度/颜色实时跟手拉伸，支持点击跳切）
        val dotCount = recentQueues.size
        val dotHeightDp = 6.dp
        val dotBaseDp = 6.dp
        val dotActiveExtraDp = 16.dp
        val dotGapDp = 6.dp
        val totalDotsWidthDp = dotBaseDp * dotCount + dotActiveExtraDp + dotGapDp * (dotCount - 1).coerceAtLeast(0)
        Box(
            modifier = Modifier
                .width(totalDotsWidthDp)
                .height(18.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .width(totalDotsWidthDp)
                    .height(dotHeightDp)
            ) {
                val focus = animatedFocusIndex.value.coerceIn(0f, (dotCount - 1).coerceAtLeast(0).toFloat())
                val baseW = dotBaseDp.toPx()
                val extraW = dotActiveExtraDp.toPx()
                val gap = dotGapDp.toPx()
                val h = size.height
                val r = CornerRadius(h / 2f, h / 2f)
                val inactiveColor = textSecondary.copy(alpha = 0.28f)
                var cursorX = 0f
                for (i in 0 until dotCount) {
                    val proximity = (1f - abs(i - focus)).coerceIn(0f, 1f)
                    val w = baseW + extraW * proximity
                    val c = lerp(inactiveColor, roles.primary, proximity)
                    drawRoundRect(
                        color = c,
                        topLeft = Offset(cursorX, 0f),
                        size = Size(w, h),
                        cornerRadius = r
                    )
                    cursorX += w + gap
                }
            }
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                for (idx in 0 until dotCount) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .softClickable { animateDeckTo(idx) }
                    )
                }
            }
        }
    }
}
