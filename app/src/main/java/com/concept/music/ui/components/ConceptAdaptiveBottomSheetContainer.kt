package com.concept.music.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptOverlaySheetScope
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalGlobalOverlayCoversNavContent
import com.concept.music.ui.theme.conceptSheetContainerColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Stable
class ConceptAdaptiveSheetScope(
    private val overlayScope: ConceptOverlaySheetScope,
    private val columnScope: ColumnScope
) {
    val requestDismiss: () -> Unit
        get() = overlayScope.requestDismiss

    fun Modifier.sheetVerticalDragGesture(): Modifier =
        with(overlayScope) { this@sheetVerticalDragGesture.sheetVerticalDragGesture() }

    fun Modifier.weight(weight: Float, fill: Boolean = true): Modifier =
        with(columnScope) { this@weight.weight(weight, fill) }
}

/**
 * 全应用统一的手机/平板自适应浮层抽屉容器：
 * - 自动感知 `LocalConceptAdaptiveInfo.isLargeScreenDevice` 与横屏状态；
 * - 新增 `wrapContentHeight` 支持：短菜单类抽屉（如「歌单管理」）按内容真实高度紧贴渲染，杜绝底部大片留白。
 */
@Composable
fun ConceptAdaptiveBottomSheetContainer(
    onDismiss: () -> Unit,
    onDismissStart: () -> Unit = {},
    zIndex: Float = 90f,
    maxCardWidth: Dp = 560.dp,
    portraitMinHeight: Dp = 320.dp,
    portraitMaxHeight: Dp = 620.dp,
    wrapContentHeight: Boolean = false,
    containerColor: Color = conceptSheetContainerColor(),
    showDragHandle: Boolean = true,
    dismissable: Boolean = true,
    onInterceptDismiss: ((requestDismiss: () -> Unit) -> Unit)? = null,
    content: @Composable ConceptAdaptiveSheetScope.(isCardMode: Boolean) -> Unit
) {
    val configuration = LocalConfiguration.current
    val adaptiveInfo = LocalConceptAdaptiveInfo.current
    val isLandscape = configuration.screenWidthDp > configuration.screenHeightDp
    val isCardMode = isLandscape || adaptiveInfo.isLargeScreenDevice
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val latestOnInterceptDismiss by rememberUpdatedState(onInterceptDismiss)
    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current

    val panelShape = if (isCardMode) {
        RoundedCornerShape(26.dp)
    } else {
        RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    }

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        onDismissStart = onDismissStart,
        isLandscape = isCardMode,
        contentAlignment = if (isCardMode) Alignment.Center else Alignment.BottomCenter,
        zIndex = zIndex,
        dismissable = dismissable
    ) {
        if (onInterceptDismiss != null) {
            BackHandler(enabled = !isCoveredByGlobalOverlay) {
                latestOnInterceptDismiss?.invoke(requestDismiss)
            }
        }
        val sheetPanelContent: @Composable () -> Unit = {
            Surface(
                shape = panelShape,
                color = containerColor,
                contentColor = textPrimary,
                shadowElevation = 24.dp,
                modifier = Modifier
                    .then(
                        if (isCardMode) {
                            Modifier
                                .statusBarsPadding()
                                .navigationBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 16.dp)
                                .widthIn(max = maxCardWidth)
                                .fillMaxWidth()
                                .then(
                                    if (wrapContentHeight) {
                                        Modifier.heightIn(max = 660.dp).wrapContentHeight()
                                    } else {
                                        Modifier
                                            .heightIn(min = portraitMinHeight, max = 660.dp)
                                            .fillMaxHeight(if (isLandscape) 0.88f else 0.78f)
                                    }
                                )
                        } else {
                            Modifier
                                .widthIn(max = maxCardWidth)
                                .fillMaxWidth()
                                .then(
                                    if (wrapContentHeight) {
                                        Modifier.heightIn(max = portraitMaxHeight).wrapContentHeight()
                                    } else {
                                        Modifier.heightIn(min = portraitMinHeight, max = portraitMaxHeight)
                                    }
                                )
                        }
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                CompositionLocalProvider(LocalContentColor provides textPrimary) {
                    Column(
                        modifier = Modifier
                            .then(if (wrapContentHeight) Modifier.fillMaxWidth().wrapContentHeight() else Modifier.fillMaxSize())
                            .padding(horizontal = 18.dp, vertical = 8.dp)
                            .then(if (!isCardMode) Modifier.navigationBarsPadding() else Modifier)
                    ) {
                        if (showDragHandle && !isCardMode) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .sheetVerticalDragGesture()
                                    .padding(top = 4.dp, bottom = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(40.dp)
                                        .height(4.dp)
                                        .clip(CircleShape)
                                        .background(textSecondary.copy(alpha = 0.28f))
                                )
                            }
                        }
                        val adaptiveSheetScope = remember(this@ConceptAnimatedOverlaySheet, this@Column) {
                            ConceptAdaptiveSheetScope(
                                overlayScope = this@ConceptAnimatedOverlaySheet,
                                columnScope = this@Column
                            )
                        }
                        adaptiveSheetScope.content(isCardMode)
                    }
                }
            }
        }
        if (onInterceptDismiss != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { latestOnInterceptDismiss?.invoke(requestDismiss) }
                    ),
                contentAlignment = if (isCardMode) Alignment.Center else Alignment.BottomCenter
            ) {
                sheetPanelContent()
            }
        } else {
            sheetPanelContent()
        }
    }
}

/**
 * 严格对标 `PlayQueueBottomSheet` 物理手感的 LazyColumn 平滑弹簧拖拽重排控制器：
 * - 拖拽项支持跟手位移 + `animateFloatAsState(1.028f)` 浮起 + 松手无过冲弹簧落位；
 * - 邻项通过 `targetNeighborShiftPxForIndex(idx)` 驱动各自独立 `Animatable(0f)` 弹簧平滑让位，零阶跃生硬感；
 * - 独立边缘自动滚屏协程在手指贴近顶/底边时按帧持续丝滑滚屏并同步追踪目标槽位；
 * - 跨行换位时触发轻量 `onTargetIndexChanged` 触觉反馈回调。
 */
@Stable
class ConceptListDragReorderState(
    private val listState: LazyListState,
    private val scope: CoroutineScope,
    private val defaultRowHeightPx: Float,
    private val itemCountProvider: () -> Int,
    private val onCommitMove: (fromIndex: Int, toIndex: Int) -> Unit,
    private val headerItemCountProvider: () -> Int = { 0 },
    private val onTargetIndexChanged: (() -> Unit)? = null
) {
    var dragStartIndex by mutableStateOf<Int?>(null)
        private set
    var dragTargetIndex by mutableStateOf<Int?>(null)
        private set
    var dragOffsetY by mutableFloatStateOf(0f)
        private set
    var isSettlingDrop by mutableStateOf(false)
        private set
    val settleDropAnim = Animatable(0f)

    private var edgeAutoScrollJob: Job? = null
    private var settleDropJob: Job? = null
    private var activeEdgeVelocityPx: Float = 0f
    private var pointerViewportY: Float = Float.NaN

    val isDragging: Boolean
        get() = dragStartIndex != null

    fun resolveRowStridePx(): Float {
        val headerCount = headerItemCountProvider().coerceAtLeast(0)
        val allVisible = listState.layoutInfo.visibleItemsInfo
        var firstOffset = Int.MIN_VALUE
        var firstSize = 0
        for (i in 0 until allVisible.size) {
            val info = allVisible[i]
            if (info.index < headerCount) continue
            if (firstOffset == Int.MIN_VALUE) {
                firstOffset = info.offset
                firstSize = info.size
            } else {
                val diff = (info.offset - firstOffset).toFloat()
                if (diff > 24f) return diff
                break
            }
        }
        return (if (firstSize > 0) firstSize.toFloat() else defaultRowHeightPx).coerceAtLeast(40f)
    }

    private fun updateTargetFromOffset() {
        val startIdx = dragStartIndex ?: return
        val lastIdx = (itemCountProvider() - 1).coerceAtLeast(0)
        val stride = resolveRowStridePx()
        var currentShift = (dragTargetIndex ?: startIdx) - startIdx
        val rawShift = dragOffsetY / stride
        while (rawShift - currentShift >= 0.48f && startIdx + currentShift < lastIdx) {
            currentShift += 1
        }
        while (rawShift - currentShift <= -0.48f && startIdx + currentShift > 0) {
            currentShift -= 1
        }
        val nextTarget = (startIdx + currentShift).coerceIn(0, lastIdx)
        if (nextTarget != dragTargetIndex) {
            dragTargetIndex = nextTarget
            onTargetIndexChanged?.invoke()
        }
    }

    private fun updateEdgeAutoScrollVelocity() {
        val startIdx = dragStartIndex ?: run {
            stopEdgeAutoScroll()
            return
        }
        val layoutInfo = listState.layoutInfo
        val vpStart = layoutInfo.viewportStartOffset.toFloat()
        val vpEnd = layoutInfo.viewportEndOffset.toFloat()
        if (vpEnd <= vpStart) {
            activeEdgeVelocityPx = 0f
            return
        }
        val stride = resolveRowStridePx()
        // 始终基于跟踪的指针相对 LazyColumn 视口坐标计算边缘滚屏速度，
        // 彻底摆脱对起始项留在 visibleItemsInfo 的依赖，确保跨屏长距离拖拽持续滚屏。
        val effectivePointerY = if (!pointerViewportY.isNaN()) {
            pointerViewportY
        } else {
            val headerCount = headerItemCountProvider().coerceAtLeast(0)
            val startInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == startIdx + headerCount }
            if (startInfo != null) {
                (startInfo.offset + dragOffsetY + startInfo.size / 2f).also { pointerViewportY = it }
            } else {
                activeEdgeVelocityPx = 0f
                return
            }
        }
        val maxEdgeZone = ((vpEnd - vpStart) * 0.32f).coerceAtLeast(44f)
        val edgeZone = (stride * 1.45f).coerceIn(64f, maxEdgeZone)
        activeEdgeVelocityPx = when {
            effectivePointerY < vpStart + edgeZone && listState.canScrollBackward -> {
                val ratio = ((vpStart + edgeZone - effectivePointerY) / edgeZone).coerceIn(0.15f, 1f)
                -(10f + 16f * ratio)
            }
            effectivePointerY > vpEnd - edgeZone && listState.canScrollForward -> {
                val ratio = ((effectivePointerY - (vpEnd - edgeZone)) / edgeZone).coerceIn(0.15f, 1f)
                (10f + 16f * ratio)
            }
            else -> 0f
        }
        if (activeEdgeVelocityPx != 0f && edgeAutoScrollJob?.isActive != true) {
            edgeAutoScrollJob = scope.launch {
                var lastFrameNanos = 0L
                while (isActive && dragStartIndex != null && !isSettlingDrop && activeEdgeVelocityPx != 0f) {
                    val frameNanos = withFrameNanos { it }
                    val dtMs = if (lastFrameNanos == 0L) {
                        8.33f
                    } else {
                        ((frameNanos - lastFrameNanos) / 1_000_000f).coerceIn(2f, 34f)
                    }
                    lastFrameNanos = frameNanos
                    val step = activeEdgeVelocityPx * (dtMs / 16.6667f)
                    val consumed = listState.scrollBy(step)
                    if (consumed != 0f && dragStartIndex != null && !isSettlingDrop) {
                        val sIdx = dragStartIndex ?: break
                        val liveCount = itemCountProvider()
                        if (liveCount <= 0) break
                        val lastIdx = (liveCount - 1).coerceAtLeast(0)
                        val rowStride = resolveRowStridePx()
                        dragOffsetY = (dragOffsetY + consumed).coerceIn(
                            -sIdx * rowStride - rowStride * 0.25f,
                            (lastIdx - sIdx) * rowStride + rowStride * 0.25f
                        )
                        updateTargetFromOffset()
                        updateEdgeAutoScrollVelocity()
                    } else {
                        break
                    }
                }
            }
        }
    }

    private fun stopEdgeAutoScroll() {
        activeEdgeVelocityPx = 0f
        edgeAutoScrollJob?.cancel()
        edgeAutoScrollJob = null
    }

    fun cancelDrag() {
        stopEdgeAutoScroll()
        settleDropJob?.cancel()
        settleDropJob = null
        dragStartIndex = null
        dragTargetIndex = null
        dragOffsetY = 0f
        pointerViewportY = Float.NaN
        isSettlingDrop = false
    }

    fun startDrag(index: Int, initialTouchOffsetInItemY: Float? = null) {
        val count = itemCountProvider()
        if (isSettlingDrop || index !in 0 until count) return
        stopEdgeAutoScroll()
        settleDropJob?.cancel()
        settleDropJob = null
        val headerCount = headerItemCountProvider().coerceAtLeast(0)
        val layoutInfo = listState.layoutInfo
        val startInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index + headerCount }
        pointerViewportY = if (startInfo != null) {
            val localOffset = initialTouchOffsetInItemY?.coerceIn(0f, startInfo.size.toFloat())
                ?: (startInfo.size / 2f)
            startInfo.offset + localOffset
        } else {
            (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2f
        }
        dragStartIndex = index
        dragTargetIndex = index
        dragOffsetY = 0f
    }

    fun onDragDelta(deltaY: Float) {
        val startIdx = dragStartIndex ?: return
        if (isSettlingDrop) return
        val count = itemCountProvider()
        if (count <= 0) {
            cancelDrag()
            return
        }
        val lastIdx = (count - 1).coerceAtLeast(0)
        val layoutInfo = listState.layoutInfo
        val vpStart = layoutInfo.viewportStartOffset.toFloat()
        val vpEnd = layoutInfo.viewportEndOffset.toFloat()
        if (pointerViewportY.isNaN()) {
            val headerCount = headerItemCountProvider().coerceAtLeast(0)
            val startInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == startIdx + headerCount }
            pointerViewportY = if (startInfo != null) {
                startInfo.offset + dragOffsetY + startInfo.size / 2f
            } else {
                (vpStart + vpEnd) / 2f
            }
        }
        pointerViewportY = (pointerViewportY + deltaY).coerceIn(vpStart - 120f, vpEnd + 120f)
        dragOffsetY += deltaY
        val stride = resolveRowStridePx()
        val minOff = -startIdx * stride
        val maxOff = (lastIdx - startIdx) * stride
        dragOffsetY = dragOffsetY.coerceIn(minOff - stride * 0.25f, maxOff + stride * 0.25f)
        updateTargetFromOffset()
        updateEdgeAutoScrollVelocity()
    }

    fun finishDrag() {
        val startIdx = dragStartIndex ?: return
        if (isSettlingDrop) return
        stopEdgeAutoScroll()
        val initialCount = itemCountProvider()
        if (initialCount <= 0 || startIdx !in 0 until initialCount) {
            cancelDrag()
            return
        }
        val lastIdx = (initialCount - 1).coerceAtLeast(0)
        val targetIdx = (dragTargetIndex ?: startIdx).coerceIn(0, lastIdx)
        val stride = resolveRowStridePx()
        val targetSettle = (targetIdx - startIdx) * stride
        isSettlingDrop = true
        settleDropJob?.cancel()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                settleDropAnim.snapTo(dragOffsetY)
                settleDropAnim.animateTo(
                    targetValue = targetSettle,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                )
                val liveCount = itemCountProvider()
                if (liveCount > 0 && startIdx in 0 until liveCount) {
                    val safeTargetIdx = targetIdx.coerceIn(0, liveCount - 1)
                    if (startIdx != safeTargetIdx) {
                        onCommitMove(startIdx, safeTargetIdx)
                    }
                }
            } finally {
                dragStartIndex = null
                dragTargetIndex = null
                dragOffsetY = 0f
                pointerViewportY = Float.NaN
                isSettlingDrop = false
                if (settleDropJob === coroutineContext[Job]) {
                    settleDropJob = null
                }
            }
        }
        settleDropJob = job
        job.start()
    }

    /**
     * 供每一行计算邻项平滑让位的目标 Y 偏移（配合每行独立 `Animatable(0f)` 弹簧过渡，彻底消除阶跃卡顿）
     */
    fun targetNeighborShiftPxForIndex(index: Int): Float {
        val startIdx = dragStartIndex ?: return 0f
        val targetIdx = dragTargetIndex ?: startIdx
        if (index == startIdx) return 0f
        val stride = resolveRowStridePx()
        return when {
            startIdx < targetIdx && index in (startIdx + 1)..targetIdx -> -stride
            targetIdx < startIdx && index in targetIdx until startIdx -> stride
            else -> 0f
        }
    }

    /**
     * 拖拽过程中实时预览每一行当前对应的目标序号（0-based）
     */
    fun displayOrderIndexFor(index: Int): Int {
        val startIdx = dragStartIndex ?: return index
        val targetIdx = dragTargetIndex ?: startIdx
        return when {
            index == startIdx -> targetIdx
            startIdx < targetIdx && index in (startIdx + 1)..targetIdx -> index - 1
            targetIdx < startIdx && index in targetIdx until startIdx -> index + 1
            else -> index
        }
    }

    /**
     * 拖拽项自身的实时 Y 位移（拖拽中跟随手指，释放时跟随 `settleDropAnim` 弹簧落位）
     */
    fun activeDragTranslationY(): Float =
        if (isSettlingDrop) settleDropAnim.value else dragOffsetY
}
