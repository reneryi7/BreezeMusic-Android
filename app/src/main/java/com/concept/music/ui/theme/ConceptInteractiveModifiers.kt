package com.concept.music.ui.theme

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
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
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
    private var currentProgress: Float = 0f
    private var pressAnim: Animatable<Float, *>? = null
    private var animJob: Job? = null
    private var cachedLayerPaint: Paint? = null
    private var cachedRectSize: Size = Size.Unspecified
    private var cachedLayerRect: Rect = Rect.Zero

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
        currentProgress = 0f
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
            currentProgress = 0f
            return
        }
        animJob?.cancel()
        val anim = pressAnim ?: Animatable(currentProgress).also { pressAnim = it }
        val target = if (pressed) 1f else 0f
        val spec = if (pressed) ConceptMotion.softPressSpring<Float>() else ConceptMotion.softReleaseSpring<Float>()
        animJob = coroutineScope.launch {
            anim.animateTo(
                targetValue = target,
                animationSpec = spec
            ) {
                currentProgress = value.coerceIn(0f, 1.15f)
                invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val p = currentProgress
        if (p <= 0.002f) {
            drawContent()
            return
        }
        val s = (1f + (pressScale - 1f) * p).coerceIn(0.84f, 1.02f)
        // 纯 2D 矩阵 GPU 缩放反馈（彻底移除每按必建的 canvas.saveLayer 离屏 FBO，消除 136MB Scratch RenderTarget 抖动）
        scale(scaleX = s, scaleY = s, pivot = center) {
            this@draw.drawContent()
        }
    }
}

/**
 * 柔和唯美无框按钮/胶囊点击反馈修饰符（零 `Modifier.composed` 开销 + 惰性按压激活 + 100% Draw 阶段渲染）
 * 适用于小图标、胶囊按钮等紧凑控件（默认 `pressScale = 0.92f`、`pressAlpha = 0.84f`）。
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.softClickable(
    enabled: Boolean = true,
    pressScale: Float = 0.92f,
    pressAlpha: Float = 0.84f,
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
 * 全宽列表行柔和按压反馈修饰符（克制 `0.985f` 微缩 + `0.94f` 微透，避免整行大幅度内缩失衡）
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.softRowClickable(
    enabled: Boolean = true,
    pressScale: Float = 0.985f,
    pressAlpha: Float = 0.94f,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
): Modifier = softClickable(
    enabled = enabled,
    pressScale = pressScale,
    pressAlpha = pressAlpha,
    onLongClick = onLongClick,
    onClick = onClick
)

/**
 * 柔和圆润卡片点击反馈修饰符（中大卡片默认 `0.975f` 微缩 + `0.92f` 微透）：
 * - 当用于需要展示外侧光晕阴影的卡片时，传入 clip = false 以保留外围柔和立体光晕；
 * - 普通无阴影水彩卡片默认 clip = true。
 */
fun Modifier.softCardClickable(
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(24.dp),
    clip: Boolean = true,
    pressScale: Float = 0.975f,
    pressAlpha: Float = 0.92f,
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
 * 全站统一柔滑水平分类内容切换过渡动画（L2 内容视口专属）：
 * - 严格沿水平轴舒展滑移（入场 `min(fullWidth * 13%, 140px)`，退场 `min(fullWidth * 10%, 104px)`），
 *   叠加 `0.985f ↔ 1.0f` 极微景深呼吸，柔和不生硬；
 * - 采用加长 ~18% 的临界阻尼 `ConceptMotion.categoryContentSpring()` 零过冲落位；
 * - 采用更舒缓的防重影交叉淡变（退 `130ms`，进延迟 `25ms` 后 `220ms` 柔和浮现）；
 * - `SizeTransform(clip = false, sizeAnimationSpec = { _, _ -> snap() })` 避免在 `LazyColumn` 内引发高度震荡。
 */
fun conceptCategoryContentTransition(direction: Int): ContentTransform {
    val dir = if (direction >= 0) 1 else -1
    // 去除 scaleIn/scaleOut（避免中文字体 Font Cache 重光栅）并收紧交叉淡变节奏，切分类更干脆利落
    return ContentTransform(
        targetContentEnter = slideInHorizontally(
            animationSpec = ConceptMotion.categoryContentSpring()
        ) { fullWidth -> dir * (fullWidth * 0.12f).toInt().coerceAtMost(128) } +
            fadeIn(
                animationSpec = tween(
                    durationMillis = 220,
                    delayMillis = 20,
                    easing = ConceptMotion.EmphasizedDecelerate
                )
            ),
        initialContentExit = slideOutHorizontally(
            animationSpec = ConceptMotion.categoryContentSpring()
        ) { fullWidth -> -dir * (fullWidth * 0.10f).toInt().coerceAtMost(96) } +
            fadeOut(
                animationSpec = tween(
                    durationMillis = 135,
                    easing = ConceptMotion.EmphasizedAccelerate
                )
            ),
        sizeTransform = SizeTransform(
            clip = false,
            sizeAnimationSpec = { _, _ -> snap() }
        )
    )
}

/**
 * 全站统一同平面列表内容柔滑 GPU 水平切换修饰符（仅作用于 L2 内容视口，时长 +18%）：
 * - 与 `conceptCategoryContentTransition` 保持一致的舒展位移（`min(fullW * 13%, 46.dp)`）、
 *   `0.985f -> 1.0f` 极微景深呼吸与柔和淡显 (`0.46f -> 1.0f`)；
 * - 搭载轻柔相位包络水平微虚化 (`computeSoftCategoryBlurPx`，峰值 `5.0.dp`，落地前 15% 提前归零释放 RenderEffect)，
 *   既柔化快速切页流动感，又绝不糊屏或触发末帧清晰度跳变；
 * - 尊重系统「移除动画」(`LocalReducedMotionEnabled`)，车机端与开启减弱动效时自动零模糊退化。
 */
@Composable
fun rememberCategorySwitchGraphicModifier(
    selectedIndex: Int,
    applyMotionBlur: Boolean = false
): Modifier {
    val reducedMotion = LocalReducedMotionEnabled.current
    var prevIndex by remember { mutableIntStateOf(selectedIndex) }
    var direction by remember { mutableIntStateOf(1) }
    val anim = remember {
        Animatable(
            initialValue = 1f,
            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        )
    }
    val isPendingSwitch = selectedIndex != prevIndex
    val currentDir = if (isPendingSwitch) {
        if (selectedIndex >= prevIndex) 1 else -1
    } else {
        direction
    }

    LaunchedEffect(selectedIndex, reducedMotion) {
        if (selectedIndex != prevIndex) {
            direction = if (selectedIndex >= prevIndex) 1 else -1
            prevIndex = selectedIndex
            anim.snapTo(0f)
            if (reducedMotion) {
                anim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 85, easing = ConceptMotion.EmphasizedDecelerate)
                )
            } else {
                anim.animateTo(
                    targetValue = 1f,
                    animationSpec = ConceptMotion.categoryContentSpring(
                        visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                    )
                )
            }
        }
    }

    // 稳态零 RenderNode 快路径：切页动画停稳后直接返回空 Modifier，消除列表页常驻的 30~45 个闲置硬件离屏层
    val isTransitionActive by remember(selectedIndex) {
        androidx.compose.runtime.derivedStateOf { selectedIndex != prevIndex || anim.value < 0.999f }
    }
    if (!isTransitionActive) return Modifier

    val isLegacyApi = android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.R
    return Modifier.graphicsLayer {
        val rawP = if (selectedIndex != prevIndex) 0f else anim.value
        val clampedP = rawP.coerceIn(0f, 1f)
        val inv = 1f - clampedP
        if (inv > 0.001f) {
            val fullW = size.width.takeIf { it > 0f } ?: (360f * density)
            val maxShiftPx = minOf(fullW * 0.12f, 42f * density)
            translationX = if (reducedMotion) 0f else currentDir * inv * maxShiftPx
            translationY = 0f
            scaleX = 1f
            scaleY = 1f
            // 使用 ModulateAlpha（API <= 30 进一步保持 alpha = 1f 纯滑移）彻底消除每行列表项切页时的离屏 FBO 与字体重光栅
            alpha = if (isLegacyApi && !reducedMotion) 1f else (0.55f + 0.45f * clampedP).coerceIn(0f, 1f)
            val blurX = if (!isLegacyApi && !reducedMotion && applyMotionBlur && !com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                computeSoftCategoryBlurPx(progress = clampedP, density = density, maxBlurDp = 5.0f)
            } else {
                0f
            }
            compositingStrategy = if (blurX > 0f) CompositingStrategy.Auto else CompositingStrategy.ModulateAlpha
            applyDirectionalMotionBlur(blurX = blurX, blurY = 0f)
        } else {
            translationX = 0f
            translationY = 0f
            scaleX = 1f
            scaleY = 1f
            alpha = 1f
            compositingStrategy = CompositingStrategy.Auto
            applyDirectionalMotionBlur(blurX = 0f, blurY = 0f)
        }
    }
}

/**
 * 分类 Tag 栏正下方 L2 内容区专属轻手势左右切换修饰符：
 * - 【作用域铁律】：仅允许挂载在分类 Tag 栏正下方、带 `clipToBounds()` 的内容视口容器上，严禁包裹页面顶栏或 Tag 栏；
 * - 切页时可选施加轻柔相位包络水平微虚化（`enableSwitchSoftBlur`，峰值 `4.5.dp`、落地前 15% 提前归零释放 RenderEffect），
 *   与 `rememberCategorySwitchGraphicModifier` 共享同一视觉语言，避免历史 28px 强糊屏问题；
 * - 拖动反馈保持上限 `16.dp` 的柔和非线性微阻尼，松手通过临界阻尼零过冲平滑归位；
 * - 滑动触发阈值密度自适应 `72.dp`（兼容传入自定义阈值）。
 */
fun Modifier.horizontalCategorySwipe(
    currentIndex: Int,
    itemCount: Int = 0,
    totalCount: Int = itemCount,
    swipeThresholdPx: Float = -1f,
    enabled: Boolean = true,
    enableSwitchSoftBlur: Boolean = true,
    onSelectIndex: (Int) -> Unit,
    onSwipeRightAtStart: (() -> Unit)? = null,
    onSwipeBackAtFirst: (() -> Unit)? = onSwipeRightAtStart
): Modifier = composed {
    val curIdx by rememberUpdatedState(currentIndex)
    val count by rememberUpdatedState(if (itemCount > 0) itemCount else totalCount)
    val isEnabled by rememberUpdatedState(enabled)
    val onSelect by rememberUpdatedState(onSelectIndex)
    val onBack by rememberUpdatedState(onSwipeRightAtStart ?: onSwipeBackAtFirst)
    val reducedMotion by rememberUpdatedState(LocalReducedMotionEnabled.current)
    val density = LocalDensity.current
    val effectiveThresholdPx = remember(swipeThresholdPx, density) {
        if (swipeThresholdPx > 0f) swipeThresholdPx else with(density) { 72.dp.toPx() }
    }
    val maxFeedbackPx = remember(density) { with(density) { 16.dp.toPx() } }
    val touchSlopPx = remember(density) { with(density) { 10.dp.toPx() } }
    val scope = rememberCoroutineScope()
    val dragFeedbackX = remember {
        Animatable(
            initialValue = 0f,
            visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
        )
    }
    var prevObservedIdx by remember { mutableIntStateOf(currentIndex) }
    val softBlurProgress = remember {
        Animatable(
            initialValue = 1f,
            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        )
    }

    LaunchedEffect(currentIndex, enableSwitchSoftBlur, reducedMotion) {
        if (currentIndex != prevObservedIdx) {
            prevObservedIdx = currentIndex
            val supportsHardwareBlur = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
            if (supportsHardwareBlur && enableSwitchSoftBlur && !reducedMotion && !com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                softBlurProgress.snapTo(0f)
                softBlurProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = ConceptMotion.categoryContentSpring(
                        visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                    )
                )
            } else {
                softBlurProgress.snapTo(1f)
            }
        }
    }

    this
        .graphicsLayer {
            val dx = dragFeedbackX.value
            translationX = if (!reducedMotion && abs(dx) > 0.35f) dx else 0f
            val blurX = if (enableSwitchSoftBlur && !reducedMotion && !com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                computeSoftCategoryBlurPx(progress = softBlurProgress.value, density = this.density, maxBlurDp = 4.5f)
            } else {
                0f
            }
            applyDirectionalMotionBlur(blurX = blurX, blurY = if (blurX > 0f) 0.5f else 0f)
        }
        .pointerInput(effectiveThresholdPx, maxFeedbackPx) {
            var totalDx = 0f
            var triggered = false
            var dragAnimJob: Job? = null
            val settleBack: () -> Unit = {
                dragAnimJob?.cancel()
                dragAnimJob = scope.launch {
                    dragFeedbackX.animateTo(
                        targetValue = 0f,
                        animationSpec = ConceptMotion.gentleBounceSpring(
                            visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                        )
                    )
                }
            }
            try {
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragAnimJob?.cancel()
                        dragAnimJob = null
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
                        if (!isEnabled || change.isConsumed || triggered || count <= 1) return@detectHorizontalDragGestures
                        totalDx += dragAmount
                        if (abs(totalDx) < touchSlopPx) return@detectHorizontalDragGestures
                        val canGoNext = curIdx < count - 1
                        val canGoPrev = curIdx > 0 || onBack != null
                        val resistance = when {
                            totalDx < 0f && !canGoNext -> 0.05f
                            totalDx > 0f && !canGoPrev -> 0.05f
                            else -> 0.14f
                        }
                        if (!reducedMotion) {
                            val rawOffset = totalDx * resistance
                            // 渐进软上限：越接近 maxFeedbackPx 阻尼越大，绝不生硬撞墙
                            val dampened = (maxFeedbackPx * kotlin.math.tanh((rawOffset / maxFeedbackPx).toDouble())).toFloat()
                            dragAnimJob?.cancel()
                            dragAnimJob = scope.launch { dragFeedbackX.snapTo(dampened) }
                        }
                        if (totalDx <= -effectiveThresholdPx) {
                            if (canGoNext) {
                                triggered = true
                                change.consume()
                                settleBack()
                                onSelect(curIdx + 1)
                            }
                        } else if (totalDx >= effectiveThresholdPx) {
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
            } finally {
                settleBack()
            }
        }
}

/**
 * 适用于「顶部 Hero + 分类 Tag 栏随单列 LazyColumn 自然纵向滚动」页面的 L2 严格隔离手势桥接控制器（方案 4A）：
 * - 在 Tag 栏底部调用 `markL1BoundaryBottom()` 记录分界线 Y 坐标；
 * - 在 `LazyColumn` 上调用 `l2GestureHost(...)`：仅当起手落点位于 Tag 栏下方（L2 区域）时才响应左右轻滑，
 *   绝不在 Hero 卡片或 Tag 栏本体上触发误滑，更绝不晃动整个 `LazyColumn`；
 * - 在 Tag 栏下方所有 L2 条目上挂载 `l2ContentVisualModifier()`，使拖动回弹反馈（≤ 14.dp）与切页过渡
 *   100% 严格限定在 L2 内容区内，L0 顶栏与 L1 Tag 栏纹丝不动。
 */
@Stable
class CategoryL2SwipeController(
    internal val dragFeedbackX: Animatable<Float, *>
) {
    internal var containerTopInRootPx: Float = 0f
    internal var boundaryBottomInRootPx: Float = 0f
    internal var maxFeedbackPx: Float = 1f

    fun markL1BoundaryBottom(): Modifier = Modifier.onPlaced { coords ->
        boundaryBottomInRootPx = coords.positionInRoot().y + coords.size.height
    }

    /**
     * 绘制期读取的 1:1 拖拽预偏比例（范围 -0.42f..+0.42f）：
     * 手指向左划 (`dragFeedbackX < 0`) 指向下一个 Tab (`+delta`)，向右划 (`dragFeedbackX > 0`) 指向上一个 Tab (`-delta`)。
     * 传入 `ConceptSlidingCategoryTabs(swipePreviewOffsetProvider = ...)` 即可在不触发重组的前提下让上方横条 1:1 跟手预偏。
     */
    fun swipePreviewDelta(): Float {
        val maxPx = maxFeedbackPx
        if (maxPx <= 0.5f) return 0f
        return (-dragFeedbackX.value / maxPx).coerceIn(-1f, 1f) * 0.42f
    }

    fun l2ContentVisualModifier(reducedMotion: Boolean): Modifier = Modifier
        .clipToBounds()
        .graphicsLayer {
            val dx = dragFeedbackX.value
            translationX = if (!reducedMotion && abs(dx) > 0.35f) dx else 0f
        }
}

@Composable
fun rememberCategoryL2SwipeController(): CategoryL2SwipeController {
    val feedback = remember {
        Animatable(
            initialValue = 0f,
            visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
        )
    }
    return remember(feedback) { CategoryL2SwipeController(feedback) }
}

fun Modifier.categoryL2SwipeHost(
    controller: CategoryL2SwipeController,
    currentIndex: Int,
    itemCount: Int,
    enabled: Boolean = true,
    onSelectIndex: (Int) -> Unit
): Modifier = composed {
    val curIdx by rememberUpdatedState(currentIndex)
    val count by rememberUpdatedState(itemCount)
    val isEnabled by rememberUpdatedState(enabled)
    val onSelect by rememberUpdatedState(onSelectIndex)
    val reducedMotion by rememberUpdatedState(LocalReducedMotionEnabled.current)
    val density = LocalDensity.current
    val effectiveThresholdPx = remember(density) { with(density) { 72.dp.toPx() } }
    val maxFeedbackPx = remember(density) { with(density) { 14.dp.toPx() } }
    controller.maxFeedbackPx = maxFeedbackPx
    val touchSlopPx = remember(density) { with(density) { 10.dp.toPx() } }
    val scope = rememberCoroutineScope()

    this
        .onPlaced { coords ->
            controller.containerTopInRootPx = coords.positionInRoot().y
        }
        .pointerInput(controller, effectiveThresholdPx, maxFeedbackPx) {
            var totalDx = 0f
            var triggered = false
            var startedBelowTagBar = false
            var dragAnimJob: Job? = null
            val settleBack: () -> Unit = {
                dragAnimJob?.cancel()
                dragAnimJob = scope.launch {
                    controller.dragFeedbackX.animateTo(
                        targetValue = 0f,
                        animationSpec = ConceptMotion.gentleBounceSpring(
                            visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                        )
                    )
                }
            }
            try {
                detectHorizontalDragGestures(
                    onDragStart = { startOffset ->
                        dragAnimJob?.cancel()
                        dragAnimJob = null
                        totalDx = 0f
                        triggered = false
                        val l2MinLocalY = (controller.boundaryBottomInRootPx - controller.containerTopInRootPx).coerceAtLeast(0f)
                        startedBelowTagBar = isEnabled && startOffset.y >= l2MinLocalY
                    },
                    onDragEnd = {
                        totalDx = 0f
                        triggered = false
                        startedBelowTagBar = false
                        settleBack()
                    },
                    onDragCancel = {
                        totalDx = 0f
                        triggered = false
                        startedBelowTagBar = false
                        settleBack()
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        if (!startedBelowTagBar || !isEnabled || change.isConsumed || triggered || count <= 1) {
                            return@detectHorizontalDragGestures
                        }
                        totalDx += dragAmount
                        if (abs(totalDx) < touchSlopPx) return@detectHorizontalDragGestures
                        val canGoNext = curIdx < count - 1
                        val canGoPrev = curIdx > 0
                        val resistance = when {
                            totalDx < 0f && !canGoNext -> 0.05f
                            totalDx > 0f && !canGoPrev -> 0.05f
                            else -> 0.14f
                        }
                        if (!reducedMotion) {
                            val rawOffset = totalDx * resistance
                            val dampened = (maxFeedbackPx * kotlin.math.tanh((rawOffset / maxFeedbackPx).toDouble())).toFloat()
                            dragAnimJob?.cancel()
                            dragAnimJob = scope.launch { controller.dragFeedbackX.snapTo(dampened) }
                        }
                        if (totalDx <= -effectiveThresholdPx && canGoNext) {
                            triggered = true
                            change.consume()
                            settleBack()
                            onSelect(curIdx + 1)
                        } else if (totalDx >= effectiveThresholdPx && canGoPrev) {
                            triggered = true
                            change.consume()
                            settleBack()
                            onSelect(curIdx - 1)
                        }
                    }
                )
            } finally {
                settleBack()
            }
        }
}

/**
 * 全站 `HorizontalPager` 零 FBO 灵动微动效风格分级：
 * - `BREEZE_DEPTH`（第一梯队 · 全屏内容流）：1:1 物理跟手 + 轻盈微景深呼吸（scale `0.968..1.0`）+ 微浮升（`8.dp`）+ 轻视差收束，赋予流式内容灵动层次感；
 * - `CONSOLE_PRECISION`（第二梯队 · 精密控制台/工作台）：仪器面板般克制微收束（scale `0.988..1.0`）+ 极轻视差，无漂浮感、利落稳重。
 * 严守零全屏离屏 FBO 红线：全程 `alpha = 1f`、零 `RenderEffect` 模糊、静止态（`abs(offset) < 0.001f`）严格归零单位矩阵。
 */
enum class ConceptPagerMotionStyle {
    BREEZE_DEPTH,
    CONSOLE_PRECISION
}

@OptIn(ExperimentalFoundationApi::class)
fun Modifier.conceptPagerPageMotion(
    pagerState: PagerState,
    page: Int,
    style: ConceptPagerMotionStyle = ConceptPagerMotionStyle.BREEZE_DEPTH,
    reducedMotion: Boolean = false
): Modifier = this.graphicsLayer {
    if (reducedMotion) {
        scaleX = 1f
        scaleY = 1f
        translationX = 0f
        translationY = 0f
        return@graphicsLayer
    }
    val rawOffset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
    val clamped = rawOffset.coerceIn(-1f, 1f)
    val absOffset = abs(clamped)
    if (absOffset < 0.001f) {
        scaleX = 1f
        scaleY = 1f
        translationX = 0f
        translationY = 0f
        return@graphicsLayer
    }
    when (style) {
        ConceptPagerMotionStyle.BREEZE_DEPTH -> {
            val scale = 1f - 0.032f * absOffset
            scaleX = scale
            scaleY = scale
            translationX = -clamped * size.width * 0.035f
            translationY = absOffset * 8.dp.toPx()
            transformOrigin = TransformOrigin(if (clamped > 0f) 0.72f else 0.28f, 0.45f)
        }
        ConceptPagerMotionStyle.CONSOLE_PRECISION -> {
            val scale = 1f - 0.012f * absOffset
            scaleX = scale
            scaleY = scale
            translationX = -clamped * size.width * 0.018f
            translationY = 0f
            transformOrigin = TransformOrigin(0.5f, 0.5f)
        }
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
 * 可滚动分类栏视口居中目标滚动像素纯函数：
 * 直接基于真实可见视口宽度 `viewportWidthPx` 计算，彻底杜绝复用重挂载阶段 `rowWidthPx == 0` 导致反向偏移的问题。
 */
internal fun computeCenteredTabScrollTarget(
    tabCenterPx: Float,
    viewportWidthPx: Int,
    maxScrollPx: Int
): Int {
    if (maxScrollPx <= 0 || viewportWidthPx <= 0 || tabCenterPx <= 0f) return 0
    return (tabCenterPx - viewportWidthPx / 2f)
        .roundToInt()
        .coerceIn(0, maxScrollPx)
}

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
    pagerProgressProvider: (() -> Float)? = null,
    swipePreviewOffsetProvider: (() -> Float)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null
) {
    if (tabs.isEmpty()) return
    val density = LocalDensity.current
    val selectedIndex = remember(tabs, selectedKey) {
        tabs.indexOfFirst { it.key == selectedKey }.coerceAtLeast(0)
    }
    val currentSelectedIndexState = rememberUpdatedState(selectedIndex)

    // 记录每个标题在父 Row 中的水平中心坐标 (px)、行总宽度与外层真实可视视口宽
    val tabCentersPx = remember(tabs.size) { FloatArray(tabs.size) }
    var rowWidthPx by remember(tabs.size) { mutableIntStateOf(0) }
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    var layoutVersion by remember(tabs.size) { mutableIntStateOf(0) }
    val scrollState = rememberScrollState()

    // 可横向滚动模式下，选中项切换或 LazyColumn 复用重挂载后自动平滑居中，避免复用归零错位与字重微抖打断
    LaunchedEffect(scrollable, tabs.size) {
        if (!scrollable) return@LaunchedEffect
        var hasAlignedInitial = false
        snapshotFlow {
            val _ver = layoutVersion // 订阅坐标更新
            val idx = currentSelectedIndexState.value
            val center = if (idx in tabCentersPx.indices) tabCentersPx[idx] else 0f
            val effectiveViewport = viewportWidthPx.takeIf { it > 0 } ?: scrollState.viewportSize
            val maxScroll = scrollState.maxValue
            // 仅在真实视口与条目坐标均就绪后产出有效居中目标
            if (effectiveViewport > 0 && maxScroll > 0 && center > 0f && _ver >= 0) {
                idx to computeCenteredTabScrollTarget(center, effectiveViewport, maxScroll)
            } else {
                null
            }
        }
            .distinctUntilChanged { old, new ->
                when {
                    old == null && new == null -> true
                    old == null || new == null -> false
                    else -> old.first == new.first && abs(old.second - new.second) <= 6
                }
            }
            .collectLatest { snapshot ->
                val (_, targetScroll) = snapshot ?: return@collectLatest
                if (!hasAlignedInitial) {
                    hasAlignedInitial = true
                    scrollState.scrollTo(targetScroll)
                } else {
                    scrollState.animateScrollTo(targetScroll)
                }
            }
    }

    // 判断是否为多色分类栏（如新歌速递为单色，排行榜/我的页/搜索页为多色）
    val isMultiColor = remember(tabs) {
        tabs.map { it.accentColor.value }.distinct().size > 1
    }

    // 丝滑弹簧驱动的浮点索引，实现横条左右连续滑动与水滴拉伸（显式传入亚像素收敛阈值）
    val animatedIndexState = animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = ConceptMotion.expressiveSpring(visibilityThreshold = 0.001f),
        visibilityThreshold = 0.001f,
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

    val fadeEdgeModifier = if (scrollable && android.os.Build.VERSION.SDK_INT > 30) {
        Modifier
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithCache {
                val fadeWidthPx = 20.dp.toPx().coerceAtMost(size.width * 0.25f)
                val leftFadeBrush = if (fadeWidthPx > 1f) {
                    Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, Color.Black),
                        startX = 0f,
                        endX = fadeWidthPx
                    )
                } else null
                val rightFadeBrush = if (fadeWidthPx > 1f) {
                    Brush.horizontalGradient(
                        colors = listOf(Color.Black, Color.Transparent),
                        startX = size.width - fadeWidthPx,
                        endX = size.width
                    )
                } else null
                val fadeSize = Size(fadeWidthPx, size.height)
                val rightTopLeft = Offset(size.width - fadeWidthPx, 0f)
                onDrawWithContent {
                    drawContent()
                    if (fadeWidthPx > 1f) {
                        if (leftFadeBrush != null && scrollState.canScrollBackward) {
                            drawRect(
                                brush = leftFadeBrush,
                                topLeft = Offset.Zero,
                                size = fadeSize,
                                blendMode = BlendMode.DstIn
                            )
                        }
                        if (rightFadeBrush != null && scrollState.canScrollForward) {
                            drawRect(
                                brush = rightFadeBrush,
                                topLeft = rightTopLeft,
                                size = fadeSize,
                                blendMode = BlendMode.DstIn
                            )
                        }
                    }
                }
            }
    } else {
        Modifier
    }

    Row(
        modifier = if (fillWidth || trailingContent != null) modifier.fillMaxWidth() else modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom
    ) {
        Column(
            modifier = Modifier
                .then(if (trailingContent != null) Modifier.weight(1f, fill = false) else Modifier)
                .onSizeChanged { sz ->
                    if (sz.width != viewportWidthPx) {
                        viewportWidthPx = sz.width
                    }
                }
                .then(fadeEdgeModifier)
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
                modifier = Modifier.onPlaced { coords ->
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
                            .onPlaced { coords ->
                                val center = coords.positionInParent().x + coords.size.width / 2f
                                if (abs(tabCentersPx[index] - center) > 1.5f) {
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
                val baseIndex = pagerProgressProvider?.invoke() ?: animatedIndexState.value
                val previewDelta = if (pagerProgressProvider == null) {
                    (swipePreviewOffsetProvider?.invoke() ?: 0f).coerceIn(-0.48f, 0.48f)
                } else {
                    0f
                }
                val animatedIndex = baseIndex + previewDelta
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
    val isLifecycleStarted = rememberIsLifecycleStarted()
    var spinTurns by remember { mutableIntStateOf(0) }
    LaunchedEffect(spinTrigger) {
        if (spinTrigger > 0) {
            spinTurns += 1
        }
    }
    LaunchedEffect(isRefreshing, isLifecycleStarted) {
        if (isRefreshing && isLifecycleStarted) {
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

    Box(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            if (w <= 1f || h <= 1f) return@drawWithCache onDrawBehind {}
            val minDim = minOf(w, h)
            val strokeW = (minDim * 0.115f).coerceAtLeast(2.2f).coerceAtMost(minDim * 0.25f)
            val pad = strokeW * 1.35f
            val arcSize = Size((w - pad * 2f).coerceAtLeast(0f), (h - pad * 2f).coerceAtLeast(0f))
            if (arcSize.width <= 0.5f || arcSize.height <= 0.5f) return@drawWithCache onDrawBehind {}
            val topLeft = Offset((w - arcSize.width) / 2f, (h - arcSize.height) / 2f)
            val radius = (minOf(arcSize.width, arcSize.height) / 2f).coerceAtLeast(0f)
            val center = Offset(w / 2f, h / 2f)
            val arcStroke = Stroke(width = strokeW, cap = StrokeCap.Round)
            val arrowStroke = Stroke(width = strokeW * 0.95f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val arrowLen = strokeW * 1.55f
            val arrowPath = Path().apply {
                for (endAngleDeg in floatArrayOf(158f, 338f)) {
                    val rad = endAngleDeg * (PI.toFloat() / 180f)
                    val tipX = center.x + radius * cos(rad)
                    val tipY = center.y + radius * sin(rad)
                    val wing1Rad = (endAngleDeg - 142f) * (PI.toFloat() / 180f)
                    val wing2Rad = (endAngleDeg - 42f) * (PI.toFloat() / 180f)
                    moveTo(tipX + arrowLen * cos(wing1Rad), tipY + arrowLen * sin(wing1Rad))
                    lineTo(tipX, tipY)
                    lineTo(tipX + arrowLen * cos(wing2Rad), tipY + arrowLen * sin(wing2Rad))
                }
            }
            onDrawBehind {
                rotate(degrees = animatedSpinState.value, pivot = center) {
                    drawArc(
                        color = tint,
                        startAngle = 22f,
                        sweepAngle = 136f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = arcStroke
                    )
                    drawArc(
                        color = tint,
                        startAngle = 202f,
                        sweepAngle = 136f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = arcStroke
                    )
                    drawPath(
                        path = arrowPath,
                        color = tint,
                        style = arrowStroke
                    )
                }
            }
        }
    )
}
