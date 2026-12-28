package com.concept.music.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 纯函数范围连选计算器：
 * 基于起手前的完整快照 `initialSelection`、锚点索引 `anchorIndex`、当前划到索引 `currentIndex` 以及
 * 本次手势方向动作 `selectAction`（`true` 批量勾选 / `false` 批量取消）精确计算目标选中集合。
 * 不松手反向回划时，离开 `[min(anchor, current)..max(anchor, current)]` 的条目会自动恢复为起手前状态。
 */
internal fun <K> computeDragRangeSelection(
    orderedKeys: List<K>,
    initialSelection: Set<K>,
    anchorIndex: Int,
    currentIndex: Int,
    selectAction: Boolean,
    isKeySelectable: (K) -> Boolean = { true }
): Set<K> {
    if (orderedKeys.isEmpty()) return initialSelection
    val clampedAnchor = anchorIndex.coerceIn(0, orderedKeys.lastIndex)
    val clampedCurrent = currentIndex.coerceIn(0, orderedKeys.lastIndex)
    val start = min(clampedAnchor, clampedCurrent)
    val end = max(clampedAnchor, clampedCurrent)
    val result = LinkedHashSet<K>(initialSelection.size + (end - start + 1))
    result.addAll(initialSelection)
    for (i in start..end) {
        val key = orderedKeys[i]
        if (!isKeySelectable(key)) continue
        if (selectAction) {
            result.add(key)
        } else {
            result.remove(key)
        }
    }
    return result
}

/**
 * 纯函数边缘自动滚屏速度计算器（像素/秒）：
 * 触点落入顶部或底部 `edgeZonePx` 敏感区时按非线性曲线平滑加速，离开边缘区立即返回 0f。
 */
internal fun computeDragAutoScrollSpeedPxPerSec(
    pointerY: Float,
    viewportHeight: Float,
    edgeZonePx: Float,
    maxSpeedPxPerSec: Float
): Float {
    if (viewportHeight <= 1f || edgeZonePx <= 1f || maxSpeedPxPerSec <= 1f) return 0f
    return when {
        pointerY < edgeZonePx -> {
            val depth = ((edgeZonePx - pointerY) / edgeZonePx).coerceIn(0f, 1.35f)
            -maxSpeedPxPerSec * depth.coerceAtMost(1f).pow(1.35f)
        }
        pointerY > viewportHeight - edgeZonePx -> {
            val depth = ((pointerY - (viewportHeight - edgeZonePx)) / edgeZonePx).coerceIn(0f, 1.35f)
            maxSpeedPxPerSec * depth.coerceAtMost(1f).pow(1.35f)
        }
        else -> 0f
    }
}

/**
 * 120Hz 滑动范围连选状态容器：
 * 将 `userScrollEnabled = !dragSelectState.isDragSelecting` 挂载到对应 `LazyColumn`，
 * 即可在连选期间锁止系统 Fling 抢夺，松手瞬间恢复流畅单指滚屏。
 */
@Stable
class ConceptDragRangeSelectState {
    var isDragSelecting: Boolean by mutableStateOf(false)
        internal set
    var activeAnchorIndex: Int by mutableIntStateOf(-1)
        internal set
    var activeCurrentIndex: Int by mutableIntStateOf(-1)
        internal set
}

@Composable
fun rememberConceptDragRangeSelectState(): ConceptDragRangeSelectState =
    remember { ConceptDragRangeSelectState() }

private fun hitTestSelectableDataIndex(
    listState: LazyListState,
    pointerLocalY: Float,
    itemInfoToDataIndex: (LazyListItemInfo) -> Int,
    clampToVisibleEdges: Boolean
): Int {
    val layoutInfo = listState.layoutInfo
    val visibleItems = layoutInfo.visibleItemsInfo
    if (visibleItems.isEmpty()) return -1
    val contentY = pointerLocalY - layoutInfo.beforeContentPadding

    var firstSelectableDataIdx = -1
    var firstSelectableTop = Int.MAX_VALUE
    var lastSelectableDataIdx = -1
    var lastSelectableBottom = Int.MIN_VALUE

    for (i in visibleItems.indices) {
        val info = visibleItems[i]
        val dataIdx = itemInfoToDataIndex(info)
        if (dataIdx < 0) continue
        val top = info.offset
        val bottom = top + info.size
        if (contentY >= top && contentY < bottom) {
            return dataIdx
        }
        if (top < firstSelectableTop) {
            firstSelectableTop = top
            firstSelectableDataIdx = dataIdx
        }
        if (bottom > lastSelectableBottom) {
            lastSelectableBottom = bottom
            lastSelectableDataIdx = dataIdx
        }
    }

    if (!clampToVisibleEdges) return -1
    if (firstSelectableDataIdx >= 0 && contentY < firstSelectableTop) return firstSelectableDataIdx
    if (lastSelectableDataIdx >= 0 && contentY >= lastSelectableBottom) return lastSelectableDataIdx
    return -1
}

/**
 * 全站统一 120Hz 手指滑动连续多选宿主修饰符：
 * 1. **多选态左侧勾选列直接滑选**：在 `0..leftHotZoneWidth`（默认 `64.dp`）区域手指按下并上下拖动，直接开启连续勾选/取消；
 *    中间歌名区域保持正常上下滚屏与单击勾选，互不干扰。
 * 2. **任意位置长按直接连选**：长按任意歌曲行触发轻震动后无需松手，直接上下拖动即可一次性划选一片曲目
 *    （非多选态下自动调用 `onEnterMultiSelect` 进入多选并无缝衔接连续滑选）。
 * 3. **反向回划自动撤销 + 120Hz 近边缘自动滚屏**：不松手回划自动还原刚经过的条目；触点靠近列表顶/底部
 *    `edgeAutoScrollZone` 时自动以帧率自适应速度顺畅滚动并实时扩大选中范围。
 */
fun <K> Modifier.conceptDragRangeSelectHost(
    state: ConceptDragRangeSelectState,
    listState: LazyListState,
    enabled: Boolean = true,
    isMultiSelectMode: Boolean,
    orderedKeys: List<K>,
    selectedKeys: Set<K>,
    onSelectionChange: (Set<K>) -> Unit,
    itemInfoToDataIndex: (LazyListItemInfo) -> Int,
    onEnterMultiSelect: ((K) -> Unit)? = null,
    isKeySelectable: (K) -> Boolean = { true },
    leftHotZoneWidth: Dp = 64.dp,
    edgeAutoScrollZone: Dp = 64.dp
): Modifier = composed {
    val latestEnabled by rememberUpdatedState(enabled)
    val latestIsMultiSelectMode by rememberUpdatedState(isMultiSelectMode)
    val latestOrderedKeys by rememberUpdatedState(orderedKeys)
    val latestSelectedKeys by rememberUpdatedState(selectedKeys)
    val latestOnSelectionChange by rememberUpdatedState(onSelectionChange)
    val latestItemInfoToDataIndex by rememberUpdatedState(itemInfoToDataIndex)
    val latestOnEnterMultiSelect by rememberUpdatedState(onEnterMultiSelect)
    val latestIsKeySelectable by rememberUpdatedState(isKeySelectable)

    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val leftHotZonePx = remember(density, leftHotZoneWidth) { with(density) { leftHotZoneWidth.toPx() } }
    val edgeZonePx = remember(density, edgeAutoScrollZone) { with(density) { edgeAutoScrollZone.toPx() } }
    val maxAutoScrollPxPerSec = remember(density) { with(density) { 640.dp.toPx() } }

    this.pointerInput(state, listState, leftHotZonePx, edgeZonePx, maxAutoScrollPxPerSec) {
        val touchSlop = viewConfiguration.touchSlop
        val longPressMs = (viewConfiguration.longPressTimeoutMillis - 25L).coerceAtLeast(280L)

        awaitPointerEventScope {
            while (true) {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (!latestEnabled || latestOrderedKeys.isEmpty()) continue

                val anchorIdx = hitTestSelectableDataIndex(
                    listState = listState,
                    pointerLocalY = down.position.y,
                    itemInfoToDataIndex = latestItemInfoToDataIndex,
                    clampToVisibleEdges = false
                )
                val anchorKey = latestOrderedKeys.getOrNull(anchorIdx)
                if (anchorIdx < 0 || anchorKey == null || !latestIsKeySelectable(anchorKey)) continue

                val startedInLeftStrip = latestIsMultiSelectMode && down.position.x <= leftHotZonePx
                val canLongPressSweep = latestIsMultiSelectMode || latestOnEnterMultiSelect != null
                if (!startedInLeftStrip && !canLongPressSweep) continue

                var initialSelectionSnapshot: Set<K> = emptySet()
                var selectAction = true
                var currentPointerY = down.position.y
                var shouldStartSweep = false

                if (startedInLeftStrip) {
                    // 多选态左侧热区：垂直位移越过 touchSlop 即刻进入连续滑选；轻点则放行给行点击
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val dx = change.position.x - down.position.x
                        val dy = change.position.y - down.position.y
                        if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.15f) {
                            break
                        }
                        if (abs(dy) >= touchSlop && abs(dy) >= abs(dx)) {
                            change.consume()
                            initialSelectionSnapshot = latestSelectedKeys
                            selectAction = !initialSelectionSnapshot.contains(anchorKey)
                            currentPointerY = change.position.y
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            shouldStartSweep = true
                            break
                        }
                    }
                } else {
                    // 任意区域长按不松手进入连续滑选（普通态自动切换至多选态）
                    val interrupted = withTimeoutOrNull(longPressMs) {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                            if (!change.pressed || change.isConsumed) return@withTimeoutOrNull true
                            if ((change.position - down.position).getDistance() > touchSlop) {
                                return@withTimeoutOrNull true
                            }
                        }
                        @Suppress("UNREACHABLE_CODE")
                        true
                    }
                    if (interrupted == null && latestEnabled) {
                        val liveAnchorKey = latestOrderedKeys.getOrNull(anchorIdx)
                        if (liveAnchorKey != null && latestIsKeySelectable(liveAnchorKey)) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (!latestIsMultiSelectMode) {
                                initialSelectionSnapshot = emptySet()
                                selectAction = true
                                latestOnEnterMultiSelect?.invoke(liveAnchorKey)
                            } else {
                                initialSelectionSnapshot = latestSelectedKeys
                                selectAction = !initialSelectionSnapshot.contains(liveAnchorKey)
                            }
                            currentPointerY = down.position.y
                            shouldStartSweep = true
                        }
                    }
                }

                if (!shouldStartSweep) continue

                // 正式进入连续范围连选闭环
                state.isDragSelecting = true
                state.activeAnchorIndex = anchorIdx
                var lastHitIdx = anchorIdx
                state.activeCurrentIndex = anchorIdx

                fun applyRangeToIndex(hitIdx: Int, playHaptic: Boolean) {
                    val keys = latestOrderedKeys
                    if (keys.isEmpty()) return
                    val clampedHit = hitIdx.coerceIn(0, keys.lastIndex)
                    val nextSelection = computeDragRangeSelection(
                        orderedKeys = keys,
                        initialSelection = initialSelectionSnapshot,
                        anchorIndex = anchorIdx,
                        currentIndex = clampedHit,
                        selectAction = selectAction,
                        isKeySelectable = latestIsKeySelectable
                    )
                    if (clampedHit != lastHitIdx) {
                        lastHitIdx = clampedHit
                        state.activeCurrentIndex = clampedHit
                        if (playHaptic) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                    latestOnSelectionChange(nextSelection)
                }

                // 起手即刻应用首项与当前触点范围
                val initialHit = hitTestSelectableDataIndex(
                    listState = listState,
                    pointerLocalY = currentPointerY,
                    itemInfoToDataIndex = latestItemInfoToDataIndex,
                    clampToVisibleEdges = true
                )
                applyRangeToIndex(if (initialHit >= 0) initialHit else anchorIdx, playHaptic = false)

                // 120Hz 边缘自动滚屏协程（仅在手指按住连选期间存在，抬手即刻取消归零 0 FPS）
                val autoScrollJob: Job = scope.launch {
                    var lastNanos = 0L
                    while (isActive && state.isDragSelecting) {
                        withFrameNanos { frameNanos ->
                            if (lastNanos != 0L) {
                                val dtSec = ((frameNanos - lastNanos).coerceIn(0L, 48_000_000L)) / 1_000_000_000f
                                val vpHeight = size.height.toFloat()
                                val speed = computeDragAutoScrollSpeedPxPerSec(
                                    pointerY = currentPointerY,
                                    viewportHeight = vpHeight,
                                    edgeZonePx = edgeZonePx,
                                    maxSpeedPxPerSec = maxAutoScrollPxPerSec
                                )
                                if (abs(speed) > 1f) {
                                    val canScroll = if (speed < 0f) listState.canScrollBackward else listState.canScrollForward
                                    if (canScroll) {
                                        val delta = speed * dtSec
                                        launch {
                                            val consumed = listState.scrollBy(delta)
                                            if (abs(consumed) > 0.25f && state.isDragSelecting) {
                                                val scrolledHit = hitTestSelectableDataIndex(
                                                    listState = listState,
                                                    pointerLocalY = currentPointerY,
                                                    itemInfoToDataIndex = latestItemInfoToDataIndex,
                                                    clampToVisibleEdges = true
                                                )
                                                if (scrolledHit >= 0 && scrolledHit != lastHitIdx) {
                                                    applyRangeToIndex(scrolledHit, playHaptic = true)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            lastNanos = frameNanos
                        }
                    }
                }

                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                        currentPointerY = change.position.y
                        val hit = hitTestSelectableDataIndex(
                            listState = listState,
                            pointerLocalY = currentPointerY,
                            itemInfoToDataIndex = latestItemInfoToDataIndex,
                            clampToVisibleEdges = true
                        )
                        if (hit >= 0 && hit != lastHitIdx) {
                            applyRangeToIndex(hit, playHaptic = true)
                        }
                    }
                } finally {
                    autoScrollJob.cancel()
                    state.isDragSelecting = false
                    state.activeAnchorIndex = -1
                    state.activeCurrentIndex = -1
                }
            }
        }
    }
}

/**
 * 统一轻弹性多选复选框图标（选中瞬间轻微 Q 弹缩放，零边框、零离屏层）。
 */
@Composable
fun ConceptMultiSelectCheckboxIcon(
    selected: Boolean,
    accentColor: Color,
    modifier: Modifier = Modifier,
    unselectedTint: Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val scaleState = animateFloatAsState(
        targetValue = if (selected) 1.06f else 0.94f,
        animationSpec = spring(
            dampingRatio = if (reducedMotion) 1f else 0.62f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "conceptMultiSelectCheckScale"
    )
    Icon(
        imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
        contentDescription = if (selected) "已选中" else "未选中",
        tint = if (selected) accentColor else unselectedTint,
        modifier = modifier.graphicsLayer {
            val s = if (reducedMotion) 1f else scaleState.value
            scaleX = s
            scaleY = s
        }
    )
}
