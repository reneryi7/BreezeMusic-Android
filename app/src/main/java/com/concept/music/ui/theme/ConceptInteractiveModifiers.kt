package com.concept.music.ui.theme

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.PowerManager
import android.view.View
import androidx.core.content.ContextCompat
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * 零分配、零缓冲、零订阅的共享空 InteractionSource 单例：
 * 传入 `Modifier.clickable(interactionSource = NoOpInteractionSource, indication = null, ...)` 时，
 * 完全规避 `Modifier.composed` 开销与每行 `MutableInteractionSource()` 的 `SharedFlow` 分配。
 */
private object NoOpInteractionSource : MutableInteractionSource {
    override val interactions: Flow<Interaction> = emptyFlow()
    override suspend fun emit(interaction: Interaction) {}
    override fun tryEmit(interaction: Interaction): Boolean = true
}

/**
 * 基于 `ModifierNodeElement` + `PointerInputModifierNode` + `DrawModifierNode` 的零重组、惰性按压微回弹节点：
 * - 彻底移除 `Modifier.composed` 与逐行预分配的 `MutableInteractionSource`；
 * - 列表滑动期间：0 协程启动、0 Flow 收集、0 `Animatable` 预分配、0 离屏图层（RenderNode）分配；
 * - 仅当手指真实按在条目上时才惰性创建 `Animatable` 并通过 `DrawModifierNode` 执行弹簧缩放，滚屏或松手立即回弹。
 */
private data class SoftBouncePressElement(
    val enabled: Boolean = true,
    val pressScale: Float = 0.93f,
    val pressAlpha: Float = 0.76f
) : ModifierNodeElement<SoftBouncePressNode>() {
    override fun create(): SoftBouncePressNode {
        return SoftBouncePressNode(
            enabled = enabled,
            pressScale = pressScale,
            pressAlpha = pressAlpha
        )
    }

    override fun update(node: SoftBouncePressNode) {
        node.updateParams(
            enabled = enabled,
            pressScale = pressScale,
            pressAlpha = pressAlpha
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "softBouncePress"
        properties["enabled"] = enabled
        properties["pressScale"] = pressScale
        properties["pressAlpha"] = pressAlpha
    }
}

private class SoftBouncePressNode(
    private var enabled: Boolean,
    private var pressScale: Float,
    private var pressAlpha: Float
) : Modifier.Node(), PointerInputModifierNode, DrawModifierNode {
    private var isPressed: Boolean = false
    private var currentScale: Float = 1f
    private var scaleAnim: Animatable<Float, *>? = null
    private var animJob: Job? = null

    override val shouldAutoInvalidate: Boolean get() = false

    fun updateParams(
        enabled: Boolean,
        pressScale: Float,
        pressAlpha: Float
    ) {
        val disabledNow = this.enabled && !enabled
        this.enabled = enabled
        this.pressScale = pressScale
        this.pressAlpha = pressAlpha
        if (disabledNow && isPressed) {
            animateToPressed(false)
        }
    }

    override fun onDetach() {
        animJob?.cancel()
        animJob = null
        isPressed = false
        currentScale = 1f
        super.onDetach()
    }

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize
    ) {
        if (!enabled) return
        if (pass != PointerEventPass.Main) return
        when (pointerEvent.type) {
            PointerEventType.Press -> {
                val change = pointerEvent.changes.firstOrNull() ?: return
                if (!change.isConsumed &&
                    change.position.x in 0f..bounds.width.toFloat() &&
                    change.position.y in 0f..bounds.height.toFloat()
                ) {
                    animateToPressed(true)
                }
            }
            PointerEventType.Move -> {
                if (isPressed) {
                    val change = pointerEvent.changes.firstOrNull()
                    val outOfBounds = change == null ||
                        change.isConsumed ||
                        !change.pressed ||
                        change.position.x < -12f ||
                        change.position.x > bounds.width + 12f ||
                        change.position.y < -12f ||
                        change.position.y > bounds.height + 12f
                    if (outOfBounds) {
                        animateToPressed(false)
                    }
                }
            }
            PointerEventType.Release, PointerEventType.Exit -> {
                if (isPressed && pointerEvent.changes.none { it.pressed }) {
                    animateToPressed(false)
                }
            }
        }
    }

    override fun onCancelPointerInput() {
        if (isPressed) {
            animateToPressed(false)
        }
    }

    private fun animateToPressed(pressed: Boolean) {
        if (isPressed == pressed) return
        isPressed = pressed
        if (!isAttached) {
            currentScale = 1f
            return
        }
        animJob?.cancel()
        val anim = scaleAnim ?: Animatable(currentScale).also { scaleAnim = it }
        val target = if (pressed) pressScale else 1f
        val spec = if (pressed) ConceptMotion.softPressSpring<Float>() else ConceptMotion.softReleaseSpring<Float>()
        animJob = coroutineScope.launch {
            anim.animateTo(
                targetValue = target,
                animationSpec = spec
            ) {
                currentScale = value
                invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val s = currentScale
        if (s >= 0.999f) {
            drawContent()
        } else {
            scale(scaleX = s, scaleY = s, pivot = center) {
                this@draw.drawContent()
            }
        }
    }
}

/**
 * 柔和唯美无框点击反馈修饰符（零 `Modifier.composed` 开销 + 惰性按压激活 + 100% Draw 阶段渲染）
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.softClickable(
    enabled: Boolean = true,
    pressScale: Float = 0.93f,
    pressAlpha: Float = 0.76f,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
): Modifier {
    val clickModifier = if (onLongClick != null) {
        Modifier.combinedClickable(
            interactionSource = NoOpInteractionSource,
            indication = null,
            enabled = enabled,
            onLongClick = onLongClick,
            onClick = onClick
        )
    } else {
        Modifier.clickable(
            interactionSource = NoOpInteractionSource,
            indication = null,
            enabled = enabled,
            onClick = onClick
        )
    }
    return this
        .then(SoftBouncePressElement(enabled = enabled, pressScale = pressScale, pressAlpha = pressAlpha))
        .then(clickModifier)
}

/**
 * 柔和圆润卡片/列表项点击反馈修饰符：
 * - 当用于需要展示外侧 3D 边缘光晕阴影的日推卡片时，传入 clip = false 以保留外围柔和立体光晕；
 * - 普通无阴影水彩卡片默认 clip = true。
 */
fun Modifier.softCardClickable(
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(24.dp),
    clip: Boolean = true,
    pressScale: Float = 0.975f,
    pressAlpha: Float = 0.90f,
    onClick: () -> Unit
): Modifier {
    val clipped = if (clip) this.clip(shape) else this
    return clipped
        .then(SoftBouncePressElement(enabled = enabled, pressScale = pressScale, pressAlpha = pressAlpha))
        .clickable(
            interactionSource = NoOpInteractionSource,
            indication = null,
            enabled = enabled,
            onClick = onClick
        )
}

/**
 * 全站统一纯水平分类内容切换过渡动画（严格沿水平轴平移 + 轻盈淡入淡出，彻底去除偏心斜角缩放）：
 * 通过 `SizeTransform(clip = false, sizeAnimationSpec = { _, _ -> snap() })` 避免在 `LazyColumn` 内引发高度弹簧震荡。
 */
fun conceptCategoryContentTransition(direction: Int): ContentTransform {
    val dir = if (direction >= 0) 1 else -1
    return ContentTransform(
        targetContentEnter = slideInHorizontally(
            animationSpec = ConceptMotion.categoryContentSpring()
        ) { fullWidth -> dir * (fullWidth / 5) } +
            fadeIn(animationSpec = tween(durationMillis = 200, easing = ConceptMotion.EmphasizedDecelerate)),
        initialContentExit = slideOutHorizontally(
            animationSpec = ConceptMotion.categoryContentSpring()
        ) { fullWidth -> -dir * (fullWidth / 6) } +
            fadeOut(animationSpec = tween(durationMillis = 160, easing = ConceptMotion.EmphasizedAccelerate)),
        sizeTransform = SizeTransform(
            clip = false,
            sizeAnimationSpec = { _, _ -> snap() }
        )
    )
}

/**
 * 针对同平面分类内容流的 120fps GPU 弹性灵动切换 + 左右方向性运动虚化修饰符（与搜索结果页、新歌速递独立页同款动效）：
 * - 同步首帧状态检测 (`selectedIndex != prevIndex`)，消除 `LaunchedEffect` 启动前的 1 帧闪烁；
 * - 将 `anim.value` 的读取严格封装在 `Modifier.graphicsLayer { ... }` 内部，切换分类时 0 次宿主重组；
 * - 采用与 `conceptCategoryContentTransition` 完全一致的水平位移 (`dir * (fullWidth / 4)`)、水平缩放 (`0.94f -> 1f`)、
 *   焦点中心 (`TransformOrigin(0.72f / 0.28f, 0.50f)`) 及 `ConceptMotion.categoryContentSpring()` 弹性配速；
 * - 保持 `scaleY = 1f` 与 `translationY = 0f`，使 `LazyColumn` 内多行条目切换时严丝合缝如单一整体平面般同步滑移，绝不产生行间裂隙；
 * - 根据切换进度实时通过 `applyDirectionalMotionBlur` 施加与 `horizontalCategorySwipe` 完全一致的水平方向运动虚化 (`14f * density`)，定格后自动归零。
 */
@Composable
fun rememberCategorySwitchGraphicModifier(
    selectedIndex: Int,
    applyMotionBlur: Boolean = true
): Modifier {
    var prevIndex by remember { mutableIntStateOf(selectedIndex) }
    var direction by remember { mutableIntStateOf(1) }
    val anim = remember { Animatable(1f) }
    val isPendingSwitch = selectedIndex != prevIndex
    val currentDir = if (isPendingSwitch) {
        if (selectedIndex >= prevIndex) 1 else -1
    } else {
        direction
    }

    LaunchedEffect(selectedIndex) {
        if (selectedIndex != prevIndex) {
            direction = if (selectedIndex >= prevIndex) 1 else -1
            prevIndex = selectedIndex
            anim.snapTo(0f)
            anim.animateTo(
                targetValue = 1f,
                animationSpec = ConceptMotion.categoryContentSpring()
            )
        }
    }

    return Modifier.graphicsLayer {
        val rawP = if (selectedIndex != prevIndex) 0f else anim.value
        val clampedP = rawP.coerceIn(0f, 1f)
        val dir = currentDir
        val inv = 1f - rawP
        if (abs(inv) > 0.002f) {
            val fullW = size.width.takeIf { it > 0f } ?: (360f * density)
            translationX = dir * inv * (fullW * 0.20f)
            translationY = 0f
            scaleX = 1f
            scaleY = 1f
            alpha = (0.24f + 0.76f * clampedP).coerceIn(0f, 1f)
            transformOrigin = TransformOrigin.Center
            if (applyMotionBlur) {
                val motionBlurX = (abs(inv) * 12f * density).coerceIn(0f, 18f)
                applyDirectionalMotionBlur(blurX = motionBlurX, blurY = 0f)
            } else {
                applyDirectionalMotionBlur(blurX = 0f, blurY = 0f)
            }
        } else {
            translationX = 0f
            translationY = 0f
            scaleX = 1f
            scaleY = 1f
            alpha = 1f
            applyDirectionalMotionBlur(blurX = 0f, blurY = 0f)
        }
    }
}

/**
 * 抽屉 / BottomSheet 内容灵动弹出入场修饰符：
 * 【阶段延迟修复】：将 `progress.value` 严格移入 `graphicsLayer` 闭包内部读取，彻底消除入场期间的逐帧重组。
 */
fun Modifier.conceptSheetSpringEntrance(): Modifier = composed {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = ConceptMotion.spatialSheetSpring()
        )
    }
    this.graphicsLayer {
        val p = progress.value
        val s = 0.95f + 0.05f * p
        scaleX = s
        scaleY = s
        translationY = (1f - p) * 42f * density
        alpha = p.coerceIn(0f, 1f)
        transformOrigin = TransformOrigin(0.5f, 0.92f)
    }
}

fun Modifier.horizontalCategorySwipe(
    currentIndex: Int,
    itemCount: Int = 0,
    totalCount: Int = itemCount,
    swipeThresholdPx: Float = 125f,
    onSelectIndex: (Int) -> Unit,
    onSwipeRightAtStart: (() -> Unit)? = null,
    onSwipeBackAtFirst: (() -> Unit)? = onSwipeRightAtStart
): Modifier = composed {
    val curIdx by rememberUpdatedState(currentIndex)
    val count by rememberUpdatedState(if (itemCount > 0) itemCount else totalCount)
    val onSelect by rememberUpdatedState(onSelectIndex)
    val onBack by rememberUpdatedState(onSwipeRightAtStart ?: onSwipeBackAtFirst)
    val scope = rememberCoroutineScope()
    val dragFeedbackX = remember { Animatable(0f) }
    var prevObservedIndex by remember { mutableIntStateOf(currentIndex) }
    val switchBlurPulse = remember { Animatable(0f) }

    LaunchedEffect(currentIndex) {
        if (currentIndex != prevObservedIndex) {
            prevObservedIndex = currentIndex
            switchBlurPulse.snapTo(1f)
            switchBlurPulse.animateTo(
                targetValue = 0f,
                animationSpec = ConceptMotion.categoryContentSpring()
            )
        }
    }

    this
        .graphicsLayer {
            val dx = dragFeedbackX.value
            val pulse = switchBlurPulse.value.coerceIn(0f, 1f)
            if (abs(dx) > 0.5f) {
                translationX = dx
            } else {
                translationX = 0f
            }
            val blurX = (pulse * 14f + (abs(dx) / 40f) * 6f) * density
            applyDirectionalMotionBlur(blurX = blurX, blurY = blurX * 0.08f)
        }
        .pointerInput(Unit) {
            var totalDx = 0f
            var triggered = false
            val settleBack: () -> Unit = {
                if (abs(dragFeedbackX.value) > 0.01f) {
                    scope.launch {
                        dragFeedbackX.animateTo(
                            targetValue = 0f,
                            animationSpec = ConceptMotion.gentleBounceSpring()
                        )
                    }
                }
            }
            detectHorizontalDragGestures(
                onDragStart = {
                    totalDx = 0f
                    triggered = false
                },
                onDragEnd = {
                    totalDx = 0f
                    triggered = false
                    settleBack()
                },
                onDragCancel = {
                    totalDx = 0f
                    triggered = false
                    settleBack()
                },
                onHorizontalDrag = { change, dragAmount ->
                    if (triggered || count <= 1) return@detectHorizontalDragGestures
                    totalDx += dragAmount
                    if (abs(totalDx) < 14f) return@detectHorizontalDragGestures
                    val canGoNext = curIdx < count - 1
                    val canGoPrev = curIdx > 0 || onBack != null
                    val resistance = when {
                        totalDx < 0f && !canGoNext -> 0.08f
                        totalDx > 0f && !canGoPrev -> 0.08f
                        else -> 0.26f
                    }
                    scope.launch {
                        dragFeedbackX.snapTo(
                            (dragFeedbackX.value + dragAmount * resistance).coerceIn(-40f, 40f)
                        )
                    }
                    if (totalDx <= -swipeThresholdPx) {
                        if (canGoNext) {
                            triggered = true
                            change.consume()
                            settleBack()
                            onSelect(curIdx + 1)
                        }
                    } else if (totalDx >= swipeThresholdPx) {
                        if (curIdx > 0) {
                            triggered = true
                            change.consume()
                            settleBack()
                            onSelect(curIdx - 1)
                        } else if (onBack != null) {
                            triggered = true
                            change.consume()
                            settleBack()
                            onBack?.invoke()
                        }
                    }
                }
            )
        }
}

/**
 * 开放式分类标题导航项数据模型
 */
@Immutable
data class ConceptCategoryTabItem(
    val key: String,
    val label: String,
    val countText: String = "",
    val accentColor: Color = ConceptPrimary
)

/**
 * 丝滑流体分类标题栏（支持左右滑动动画 + 多彩横条渐变过渡 + 120fps 零重排 GPU 缩放）
 */
@Composable
fun ConceptSlidingCategoryTabs(
    tabs: List<ConceptCategoryTabItem>,
    selectedKey: String,
    onSelectTab: (String) -> Unit,
    modifier: Modifier = Modifier,
    itemSpacing: Dp = 22.dp,
    fontSize: TextUnit = 14.sp,
    indicatorWidth: Dp = 20.dp,
    indicatorHeight: Dp = 3.dp,
    fillWidth: Boolean = true,
    scrollable: Boolean = false,
    trailingContent: (@Composable RowScope.() -> Unit)? = null
) {
    if (tabs.isEmpty()) return
    val density = LocalDensity.current
    val selectedIndex = remember(tabs, selectedKey) {
        tabs.indexOfFirst { it.key == selectedKey }.coerceAtLeast(0)
    }

    // 记录每个标题在父 Row 中的水平中心坐标 (px) 与行总宽度
    val tabCentersPx = remember(tabs.size) { FloatArray(tabs.size) }
    var rowWidthPx by remember(tabs.size) { mutableIntStateOf(0) }
    var layoutVersion by remember(tabs.size) { mutableIntStateOf(0) }
    val scrollState = rememberScrollState()

    // 可横向滚动模式下，选中项切换时自动平滑滚动到可见居中区域，避免窄屏/大字号下末尾 Tab 不可见
    LaunchedEffect(selectedIndex, scrollable, layoutVersion) {
        if (scrollable && selectedIndex in tabCentersPx.indices) {
            val center = tabCentersPx[selectedIndex]
            if (center > 0f && scrollState.maxValue > 0) {
                val targetScroll = (center - (rowWidthPx - scrollState.maxValue) / 2f)
                    .toInt()
                    .coerceIn(0, scrollState.maxValue)
                scrollState.animateScrollTo(targetScroll)
            }
        }
    }

    // 判断是否为多色分类栏（如新歌速递为单色，排行榜/我的页/搜索页为多色）
    val isMultiColor = remember(tabs) {
        tabs.map { it.accentColor.value }.distinct().size > 1
    }

    // 丝滑弹簧驱动的浮点索引，实现横条左右连续滑动与水滴拉伸
    val animatedIndexState = animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = ConceptMotion.expressiveSpring(),
        label = "categoryTabSlideIndex"
    )

    val targetAccent = tabs[selectedIndex].accentColor
    val neighborIndex = if (selectedIndex < tabs.lastIndex) selectedIndex + 1 else (selectedIndex - 1).coerceAtLeast(0)
    val neighborAccent = tabs[neighborIndex].accentColor

    // 领先端与拖尾端采用不同刚度的弹簧色彩动画，移动过程中自然拉出柔和渐变流光
    val leadColor by animateColorAsState(
        targetValue = targetAccent,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "tabLeadColor"
    )
    val trailColor by animateColorAsState(
        targetValue = if (isMultiColor) lerp(targetAccent, neighborAccent, 0.36f) else targetAccent,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "tabTrailColor"
    )

    Row(
        modifier = if (fillWidth || trailingContent != null) modifier.fillMaxWidth() else modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom
    ) {
        Column(
            modifier = Modifier
                .then(if (trailingContent != null) Modifier.weight(1f, fill = false) else Modifier)
                .then(
                    if (scrollable) {
                        Modifier
                            .horizontalScroll(scrollState)
                            .padding(start = 2.dp, end = 6.dp)
                    } else {
                        Modifier
                    }
                )
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(itemSpacing),
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier.onGloballyPositioned { coords ->
                    if (coords.size.width != rowWidthPx) {
                        rowWidthPx = coords.size.width
                        layoutVersion++
                    }
                }
            ) {
                tabs.forEachIndexed { index, item ->
                    val isSelected = index == selectedIndex
                    val textColor by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                        },
                        animationSpec = tween(durationMillis = 220, easing = ConceptMotion.EmphasizedDecelerate),
                        label = "tabTextColor_$index"
                    )
                    val countColor by animateColorAsState(
                        targetValue = if (isSelected) {
                            item.accentColor
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.58f)
                        },
                        animationSpec = tween(durationMillis = 220, easing = ConceptMotion.EmphasizedDecelerate),
                        label = "tabCountColor_$index"
                    )
                    val textScaleState = animateFloatAsState(
                        targetValue = if (isSelected) 1.06f else 1.0f,
                        animationSpec = ConceptMotion.expressiveSpring(),
                        label = "tabTextScale_$index"
                    )

                    Box(
                        contentAlignment = Alignment.BottomCenter,
                        modifier = Modifier
                            .onGloballyPositioned { coords ->
                                val center = coords.positionInParent().x + coords.size.width / 2f
                                if (abs(tabCentersPx[index] - center) > 0.5f) {
                                    tabCentersPx[index] = center
                                    layoutVersion++
                                }
                            }
                            .softClickable(
                                pressScale = 0.92f,
                                pressAlpha = 0.76f,
                                onClick = { onSelectTab(item.key) }
                            )
                            .padding(top = 4.dp, bottom = 5.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            modifier = Modifier.graphicsLayer {
                                val s = textScaleState.value
                                scaleX = s
                                scaleY = s
                                val pivotX = when {
                                    tabs.size == 1 -> 0.5f
                                    index == 0 -> 0f
                                    index == tabs.lastIndex -> 1f
                                    else -> 0.5f
                                }
                                transformOrigin = TransformOrigin(pivotX, 0.85f)
                            }
                        ) {
                            Text(
                                text = item.label,
                                color = textColor,
                                fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium,
                                fontSize = fontSize,
                                maxLines = 1,
                                softWrap = false
                            )
                            if (item.countText.isNotEmpty()) {
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = item.countText,
                                    color = countColor,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(bottom = 1.5.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 底部左右丝滑移动指示横条（Canvas 硬件加速绘制，0 布局抖动）
            val baseIndicatorWidthPx = with(density) { indicatorWidth.toPx() }
            val extraStretchPx = with(density) { 14.dp.toPx() }
            val canvasWidthDp = with(density) { rowWidthPx.coerceAtLeast(1).toDp() }
            Canvas(
                modifier = Modifier
                    .width(canvasWidthDp)
                    .height(indicatorHeight)
            ) {
                val _ver = layoutVersion // 订阅坐标测量更新
                if (tabs.isEmpty()) return@Canvas
                val animatedIndex = animatedIndexState.value
                val clamped = animatedIndex.coerceIn(0f, tabs.lastIndex.toFloat())
                val lowerIdx = clamped.toInt().coerceIn(0, tabs.lastIndex)
                val upperIdx = (lowerIdx + 1).coerceIn(0, tabs.lastIndex)
                val fraction = (clamped - lowerIdx).coerceIn(0f, 1f)

                val c1 = tabCentersPx[lowerIdx]
                val c2 = tabCentersPx[upperIdx]
                val currentCenterPx = if (c1 > 0f && c2 > 0f) {
                    c1 + (c2 - c1) * fraction
                } else {
                    c1.coerceAtLeast(baseIndicatorWidthPx / 2f)
                }

                // 滑动中途产生柔和流体拉伸
                val stretch = sin(fraction * PI.toFloat()) * extraStretchPx
                val barW = baseIndicatorWidthPx + stretch
                val barH = size.height
                val leftX = (currentCenterPx - barW / 2f).coerceAtLeast(0f)

                if (isMultiColor) {
                    val cLower = tabs[lowerIdx].accentColor
                    val cUpper = tabs[upperIdx].accentColor
                    val dynamicLeftColor = if (fraction > 0.01f) {
                        lerp(cLower, cUpper, (fraction * 0.65f).coerceIn(0f, 1f))
                    } else {
                        leadColor
                    }
                    val dynamicRightColor = if (fraction > 0.01f) {
                        lerp(cLower, cUpper, (0.35f + fraction * 0.65f).coerceIn(0f, 1f))
                    } else {
                        trailColor
                    }
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(dynamicLeftColor, dynamicRightColor),
                            startX = leftX,
                            endX = leftX + barW
                        ),
                        topLeft = Offset(leftX, 0f),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barH / 2f, barH / 2f)
                    )
                } else {
                    drawRoundRect(
                        color = leadColor,
                        topLeft = Offset(leftX, 0f),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barH / 2f, barH / 2f)
                    )
                }
            }
        }

        if (trailingContent != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                content = trailingContent
            )
        }
    }
}

/**
 * 重新设计的圆润对称双弧流光刷新图标（替代生硬的系统默认单箭头 Refresh 图标，支持丝滑旋转动画）
 */
@Composable
fun ConceptFluidRefreshIcon(
    tint: Color,
    rotationDegrees: Float = 0f,
    isRefreshing: Boolean = false,
    spinTrigger: Int = 0,
    modifier: Modifier = Modifier
) {
    var spinTurns by remember { mutableIntStateOf(0) }
    LaunchedEffect(spinTrigger) {
        if (spinTrigger > 0) {
            spinTurns += 1
        }
    }
    LaunchedEffect(isRefreshing) {
        if (isRefreshing) {
            while (true) {
                spinTurns += 1
                kotlinx.coroutines.delay(650L)
            }
        }
    }
    val animatedSpinState = animateFloatAsState(
        targetValue = spinTurns * 360f + rotationDegrees,
        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
        label = "conceptFluidRefreshSpin"
    )

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeW = (w * 0.115f).coerceAtLeast(2.2f)
        val pad = strokeW * 1.35f
        val arcSize = Size(w - pad * 2f, h - pad * 2f)
        val topLeft = Offset(pad, pad)
        val radius = arcSize.width / 2f
        val center = Offset(w / 2f, h / 2f)

        rotate(degrees = animatedSpinState.value, pivot = center) {
            // 上半圆润流线弧 (22° -> 158°)
            drawArc(
                color = tint,
                startAngle = 22f,
                sweepAngle = 136f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeW, cap = StrokeCap.Round)
            )
            // 下半圆润流线弧 (202° -> 338°)
            drawArc(
                color = tint,
                startAngle = 202f,
                sweepAngle = 136f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeW, cap = StrokeCap.Round)
            )

            // 绘制两个对称的圆润箭头翼
            val arrowLen = strokeW * 1.55f
            listOf(158f, 338f).forEach { endAngleDeg ->
                val rad = endAngleDeg * (PI.toFloat() / 180f)
                val tipX = center.x + radius * cos(rad)
                val tipY = center.y + radius * sin(rad)
                val wing1Rad = (endAngleDeg - 142f) * (PI.toFloat() / 180f)
                val wing2Rad = (endAngleDeg - 42f) * (PI.toFloat() / 180f)
                val path = Path().apply {
                    moveTo(tipX + arrowLen * cos(wing1Rad), tipY + arrowLen * sin(wing1Rad))
                    lineTo(tipX, tipY)
                    lineTo(tipX + arrowLen * cos(wing2Rad), tipY + arrowLen * sin(wing2Rad))
                }
                drawPath(
                    path = path,
                    color = tint,
                    style = Stroke(width = strokeW * 0.95f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
    }
}
