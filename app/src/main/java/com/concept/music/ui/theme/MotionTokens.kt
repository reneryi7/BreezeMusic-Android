package com.concept.music.ui.theme

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch

/**
 * 全局统一分层物理动效规范中心（零过冲临界阻尼体系 · 120fps 纯净锐利渲染）：
 * - 空间转场与抽屉弹簧 (Spatial Springs)：全面采用临界阻尼 (`Spring.DampingRatioNoBouncy = 1.0f`) 与亚像素收敛阈值，
 *   消除一切末尾过冲抖动、果冻拉伸与末帧硬跳，到达最佳位置即丝滑稳停；
 * - 分类内容与悬浮窗弹簧 (Category & Floating Springs)：统一临界阻尼轻盈落位，自然克制不用力过猛；
 * - 微交互弹簧 (Micro Springs)：仅用于胶囊指示条、红心收藏等极轻量小元素，赋予温润指尖回弹；
 * - 尊重系统「移除动画」(`LocalReducedMotionEnabled`)：开启时自动退化为极轻纯淡入淡出。
 */
object ConceptMotion {
    // 归一化 0f..1f 进度的亚像素收敛阈值（2K 屏 1440px/2200px 抽屉跨度下末帧残差均 < 0.5px，彻底杜绝末帧硬跳）
    const val NORMALIZED_VISIBILITY_THRESHOLD = 0.0002f
    // 像素域位移动画的亚像素收敛阈值
    const val PIXEL_VISIBILITY_THRESHOLD = 0.5f

    // 独立页面与二级子页切换弹簧：临界阻尼零过冲，舒展丝滑
    const val SPATIAL_PAGE_DAMPING = Spring.DampingRatioNoBouncy
    const val SPATIAL_PAGE_STIFFNESS = 340f

    // 独立页与页内二级页（M3 Expressive 轻盈融合推入）统一节奏时长
    const val PAGE_ENTER_DURATION_MS = 420
    const val PAGE_EXIT_DURATION_MS = 360
    const val SUBPAGE_ENTER_DURATION_MS = 380
    const val SUBPAGE_EXIT_DURATION_MS = 340

    // 底部抽屉面板升降弹簧：临界阻尼零过冲（丝滑弹出到最佳位置即停，无多余回弹抖动）
    const val SPATIAL_SHEET_DAMPING = Spring.DampingRatioNoBouncy
    const val SPATIAL_SHEET_STIFFNESS = 440f

    // 底部导航栏「发现 ↔ 我的」同平面左右滑动弹簧：临界阻尼零过冲（0px 越界回弹与边缝暴露）
    const val COPLANAR_TAB_DAMPING = Spring.DampingRatioNoBouncy
    const val COPLANAR_TAB_STIFFNESS = 460f

    // 分类标题下方内容同平面切换弹簧：临界阻尼零过冲，时长较旧版拉长 ~19%，更柔顺舒展
    const val CATEGORY_CONTENT_DAMPING = Spring.DampingRatioNoBouncy
    const val CATEGORY_CONTENT_STIFFNESS = 340f

    // 居中悬浮窗口/底部悬浮条零过冲绽放弹簧
    const val FLOATING_POPUP_DAMPING = Spring.DampingRatioNoBouncy
    const val FLOATING_POPUP_STIFFNESS = 760f

    // 锚点小弹窗灵动绽放弹簧（温润微弹：阻尼 0.71f、刚度 350f，0.86 → ~1.02 → 1.0 轻盈落位）
    const val ANCHORED_POPUP_DAMPING = 0.71f
    const val ANCHORED_POPUP_STIFFNESS = 350f

    // 轻量微交互（胶囊滑块、图标形变、红心收藏）保留克制温润弹性
    const val EXPRESSIVE_MICRO_DAMPING = 0.88f
    const val EXPRESSIVE_MICRO_STIFFNESS = 420f

    // 手势松手归位弹簧：临界阻尼零过冲平滑回位
    const val GENTLE_BOUNCE_DAMPING = Spring.DampingRatioNoBouncy
    const val GENTLE_BOUNCE_STIFFNESS = 520f

    /** 页面路由推入/返回与设置二级子页切换弹簧（临界阻尼零过冲） */
    fun <T> spatialPageSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = SPATIAL_PAGE_DAMPING,
        stiffness = SPATIAL_PAGE_STIFFNESS,
        visibilityThreshold = visibilityThreshold
    )

    /** 底部抽屉面板升降弹簧（临界阻尼零过冲，丝滑到达即停） */
    fun <T> spatialSheetSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = SPATIAL_SHEET_DAMPING,
        stiffness = SPATIAL_SHEET_STIFFNESS,
        visibilityThreshold = visibilityThreshold
    )

    /** 主页面（发现 ↔ 我的）同平面左右滑动弹簧 */
    fun <T> coplanarTabSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = COPLANAR_TAB_DAMPING,
        stiffness = COPLANAR_TAB_STIFFNESS,
        visibilityThreshold = visibilityThreshold
    )

    /** 分类标题下方内容同平面切换弹簧（临界阻尼零过冲，舒展柔顺） */
    fun <T> categoryContentSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = CATEGORY_CONTENT_DAMPING,
        stiffness = CATEGORY_CONTENT_STIFFNESS,
        visibilityThreshold = visibilityThreshold
    )

    /** 居中悬浮窗口 / 底部悬浮条零过冲绽放弹簧 */
    fun <T> floatingPopupSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = FLOATING_POPUP_DAMPING,
        stiffness = FLOATING_POPUP_STIFFNESS,
        visibilityThreshold = visibilityThreshold
    )

    /** 全站锚点小弹窗灵动微弹绽放弹簧（日推历史、歌单排序、本地音质/排序及右上角锚点菜单） */
    fun <T> anchoredPopupSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = ANCHORED_POPUP_DAMPING,
        stiffness = ANCHORED_POPUP_STIFFNESS,
        visibilityThreshold = visibilityThreshold
    )

    /** 图标形变、胶囊滑块、红心收藏等克制微交互弹簧 */
    fun <T> expressiveSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = EXPRESSIVE_MICRO_DAMPING,
        stiffness = EXPRESSIVE_MICRO_STIFFNESS,
        visibilityThreshold = visibilityThreshold
    )

    /** 松手归位弹簧（临界阻尼零过冲，用于手势拖拽取消恢复） */
    fun <T> gentleBounceSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = GENTLE_BOUNCE_DAMPING,
        stiffness = GENTLE_BOUNCE_STIFFNESS,
        visibilityThreshold = visibilityThreshold
    )

    /** 按下瞬间柔和收敛弹簧 */
    fun <T> softPressSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 460f,
        visibilityThreshold = visibilityThreshold
    )

    /** 松手柔和恢复弹簧（近临界克制回正，无生硬回弹） */
    fun <T> softReleaseSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = 0.94f,
        stiffness = 420f,
        visibilityThreshold = visibilityThreshold
    )

    /** 120Hz 高定长尾丝滑减速曲线（用于沉浸页垂直升起等场景） */
    val SpatialSilkDecelerate = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)

    /** M3 Expressive 轻盈融合页面转场曲线：起步柔缓（天然吸收目标页首帧布局耗时，无瞬移感），中段流畅加速，尾段超长丝滑减速 */
    val ExpressivePageEasing = CubicBezierEasing(0.18f, 0.12f, 0.12f, 1.0f)

    /** 丝滑入场减速曲线（舒展柔和、前快后慢） */
    val GentleSpatialEnterEasing = CubicBezierEasing(0.18f, 0.92f, 0.24f, 1.0f)

    /** 丝滑退场平滑曲线（自然收拢、干脆利落） */
    val GentleSpatialExitEasing = CubicBezierEasing(0.30f, 0.0f, 0.26f, 1.0f)

    /** M3 Emphasized Decelerate 曲线（入场透明度与色彩展开） */
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.70f, 0.10f, 1.0f)

    /** M3 Emphasized Accelerate 曲线（退场收敛） */
    val EmphasizedAccelerate = CubicBezierEasing(0.30f, 0.0f, 0.80f, 0.15f)

    /** 120Hz 柔和滚动推进曲线（用于逐字歌词黄金焦点平滑滚动） */
    val LyricSmoothScrollEasing = CubicBezierEasing(0.22f, 0.90f, 0.28f, 1.0f)
}

/**
 * 分类 L2 内容切换轻柔相位包络水平微虚化计算器（Android 12+ GPU RenderEffect）：
 * - 仅在进度 `0.01f..0.85f` 区间按 `sin(normalized * π)` 包络平滑起伏，峰值克制在 `maxBlurDp`（默认 `5.0.dp`）；
 * - 落地前最后 15%（`>= 0.85f`）提前严格归零并释放 RenderEffect，既柔化切换流动感，又杜绝糊屏与末帧锐度跳变。
 */
internal fun computeSoftCategoryBlurPx(
    progress: Float,
    density: Float,
    maxBlurDp: Float = 5.0f
): Float {
    val p = progress.coerceIn(0f, 1f)
    if (p <= 0.01f || p >= 0.85f) return 0f
    val normalized = (p / 0.85f).coerceIn(0f, 1f)
    val envelope = kotlin.math.sin(normalized * kotlin.math.PI.toFloat()).coerceIn(0f, 1f)
    val blurPx = envelope * maxBlurDp * density
    return if (blurPx < 0.55f) 0f else blurPx.coerceAtMost(16f)
}

// 缓存量化后的 GPU RenderEffect（0.5px 粒度，64 项 LRU），消除 120Hz 过渡帧高频 JNI 创建
private val directionalBlurEffectLock = Any()
private val directionalBlurEffectCache = object : LinkedHashMap<Int, RenderEffect>(80, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, RenderEffect>?): Boolean {
        return size > 64
    }
}

/**
 * 120Hz RenderNode 硬件加速各向同性量化模糊（专供独立/横屏歌词页景深虚化）：
 * - 以 0.5px 量化粒度复用全局 64 项 LRU `RenderEffect` 缓存，彻底消灭 120Hz 换句期间
 *   8–14 行歌词每帧重建 `Modifier.blur()` JNI 对象的 GPU/CPU 抖动；
 * - 半径 <= 0.45px 时立即归零 `renderEffect = null`，保障激活行 100% 锐利且零离屏模糊开销。
 */
internal fun GraphicsLayerScope.applyQuantizedSymmetricalBlur(blurDp: Float) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val radiusPx = (blurDp * density).coerceIn(0f, 24f)
        if (radiusPx > 0.45f) {
            val q = kotlin.math.round(radiusPx.coerceAtLeast(0.5f) * 2f).toInt()
            val key = (q shl 8) or q
            renderEffect = synchronized(directionalBlurEffectLock) {
                directionalBlurEffectCache[key] ?: AndroidRenderEffect.createBlurEffect(
                    q * 0.5f,
                    q * 0.5f,
                    Shader.TileMode.CLAMP
                ).asComposeRenderEffect().also { directionalBlurEffectCache[key] = it }
            }
        } else {
            renderEffect = null
        }
    }
}

/**
 * 120Hz RenderNode 硬件加速方向性动态虚化 (Directional Motion Blur)：
 * - 仅在运动过渡途中 (`blurX > 0.45f || blurY > 0.45f`) 挂载 GPU RenderEffect；
 * - 动画静止后立即恢复 `renderEffect = null`，确保常规浏览时 0 离屏模糊开销。
 */
fun GraphicsLayerScope.applyDirectionalMotionBlur(
    blurX: Float,
    blurY: Float = 0.8f
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val bx = blurX.coerceIn(0f, 28f)
        val by = blurY.coerceIn(0f, 20f)
        renderEffect = if (bx > 0.45f || by > 0.45f) {
            val qx = kotlin.math.round(bx.coerceAtLeast(0.5f) * 2f).toInt()
            val qy = kotlin.math.round(by.coerceAtLeast(0.5f) * 2f).toInt()
            val key = (qx shl 8) or qy
            synchronized(directionalBlurEffectLock) {
                directionalBlurEffectCache[key] ?: AndroidRenderEffect.createBlurEffect(
                    qx * 0.5f,
                    qy * 0.5f,
                    Shader.TileMode.CLAMP
                ).asComposeRenderEffect().also { directionalBlurEffectCache[key] = it }
            }
        } else {
            null
        }
    }
}

/**
 * 自研玻璃拟态抽屉/弹窗动画作用域：
 * 提供带完整退场动画闭环的 `requestDismiss()` 与顶部手势下滑修饰符 `sheetVerticalDragGesture()`。
 */
@Stable
class ConceptOverlaySheetScope internal constructor(
    val requestDismiss: () -> Unit,
    private val onDragDelta: (Float) -> Unit,
    private val onDragFinish: () -> Unit,
    private val onDragCancel: () -> Unit,
    private val canDrag: () -> Boolean
) {
    /**
     * 挂载于竖屏底部抽屉顶部手势横条或标题栏区域，支持跟手阻尼下滑与超阈值顺滑关闭
     */
    fun Modifier.sheetVerticalDragGesture(): Modifier = this.pointerInput(this@ConceptOverlaySheetScope) {
        detectVerticalDragGestures(
            onVerticalDrag = { change, dragAmount ->
                if (!canDrag()) return@detectVerticalDragGestures
                if (dragAmount > 0f || canDrag()) {
                    change.consume()
                }
                onDragDelta(dragAmount)
            },
            onDragCancel = { onDragCancel() },
            onDragEnd = { onDragFinish() }
        )
    }
}

/**
 * 标识当前 `NavHost` 内容区域（或车机底层抽屉）上方是否存在更高层级的激活全局浮层
 * （如全屏播放页、评论页、蝰蛇音效浮层、全局队列/歌曲菜单/弹窗等）。
 *
 * 位于 `NavHost` 路由内部的局部 `BackHandler` 与页内抽屉必须结合 `!LocalGlobalOverlayCoversNavContent.current`
 * 进行门控，防止因 `NavBackStackEntry` 生命周期晚于全局宿主而在 `OnBackPressedDispatcher` 栈顶抢先拦截返回事件。
 */
val LocalGlobalOverlayCoversNavContent = compositionLocalOf { false }

/**
 * 通用自研零抖动浮层与抽屉动画宿主容器 (ConceptAnimatedOverlaySheet)：
 * - 零独立 DialogWindow 创建开销，消除打开/关闭首帧卡顿；
 * - 所有动画进度与手势位移 100% 延迟至 `Modifier.graphicsLayer` GPU 绘制阶段读取，过渡全程 0 次内容重组；
 * - 全面采用临界阻尼弹簧 (`Spring.DampingRatioNoBouncy = 1.0f`) + 亚像素收敛阈值 (`0.00025f` / `0.5f px`)：
 *   - 竖屏抽屉 (`!isLandscape`)：纯单调丝滑升起至最佳位置即稳停，彻底去除过冲拉伸抖动与横向缩放露缝；
 *   - 居中浮窗 (`isLandscape = true`)：零过冲轻绽放 (`0.94f -> 1.0f`) + 微上浮 + 提前收敛透明度，彻底去除运动虚化跳变；
 *   - 跟手下拉：向下跟手、向上零负位移拉伸；取消回弹临界阻尼稳停；超阈值关闭单一路衔接离屏，遮罩与面板严丝合缝。
 */
@Composable
fun ConceptAnimatedOverlaySheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    isLandscape: Boolean = false,
    scrimAlpha: Float = if (isLandscape) 0.56f else 0.50f,
    zIndex: Float = 85f,
    dismissDragThresholdPx: Float = 115f,
    contentAlignment: Alignment = if (isLandscape) Alignment.Center else Alignment.BottomCenter,
    onDismissStart: () -> Unit = {},
    content: @Composable ConceptOverlaySheetScope.() -> Unit
) {
    val scope = rememberCoroutineScope()
    val reducedMotion = LocalReducedMotionEnabled.current
    val progress = remember {
        Animatable(
            initialValue = 0f,
            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        )
    }
    val dragOffsetY = remember {
        Animatable(
            initialValue = 0f,
            visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
        )
    }
    // 使用非 Snapshot 普通数组槽位保存测量高度，严禁在 graphicsLayer 绘制阶段写 Snapshot State 触发二次失效
    val panelHeightPxRef = remember { FloatArray(1) }
    var isDismissing by remember { mutableStateOf(false) }

    val triggerAnimatedDismiss: () -> Unit = remember(scope, onDismiss, onDismissStart, isLandscape, reducedMotion) {
        {
            if (!isDismissing) {
                isDismissing = true
                onDismissStart()
                scope.launch {
                    progress.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = when {
                                reducedMotion -> 90
                                isLandscape -> 190
                                else -> 240
                            },
                            easing = ConceptMotion.GentleSpatialExitEasing
                        )
                    )
                    onDismiss()
                }
            }
        }
    }

    LaunchedEffect(visible, reducedMotion) {
        if (visible && !isDismissing) {
            if (reducedMotion) {
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 100, easing = ConceptMotion.EmphasizedDecelerate)
                )
            } else if (isLandscape) {
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = ConceptMotion.floatingPopupSpring(
                        visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                    )
                )
            } else {
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = ConceptMotion.spatialSheetSpring(
                        visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                    )
                )
            }
        } else if (!visible && !isDismissing) {
            isDismissing = true
            onDismissStart()
            progress.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = when {
                        reducedMotion -> 90
                        isLandscape -> 190
                        else -> 240
                    },
                    easing = ConceptMotion.GentleSpatialExitEasing
                )
            )
            onDismiss()
        }
    }

    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current
    BackHandler(enabled = visible && !isDismissing && !isCoveredByGlobalOverlay) {
        triggerAnimatedDismiss()
    }

    val sheetScope = remember(isLandscape, dismissDragThresholdPx, triggerAnimatedDismiss, onDismissStart, reducedMotion) {
        ConceptOverlaySheetScope(
            requestDismiss = triggerAnimatedDismiss,
            onDragDelta = { delta ->
                if (!isLandscape && !isDismissing) {
                    val current = dragOffsetY.value
                    // 向下跟手下拉；向上到达顶部即严格贴停于 0f，不制造多余的负向拉伸抖动
                    val next = (current + delta * 0.94f).coerceIn(0f, 2400f)
                    if (next != current) {
                        scope.launch { dragOffsetY.snapTo(next) }
                    }
                }
            },
            onDragFinish = {
                if (!isLandscape && !isDismissing) {
                    if (dragOffsetY.value > dismissDragThresholdPx) {
                        isDismissing = true
                        onDismissStart()
                        scope.launch {
                            // 将当前拖拽位移折算回单一路 progress，平滑衔接离屏（彻底消除双倍位移冲出与遮罩脱节）
                            val effectiveH = panelHeightPxRef[0].takeIf { it > 80f } ?: 1200f
                            val remainingProgress = (progress.value.coerceIn(0f, 1f) - (dragOffsetY.value / effectiveH))
                                .coerceIn(0.02f, 1f)
                            progress.snapTo(remainingProgress)
                            dragOffsetY.snapTo(0f)
                            val exitDuration = if (reducedMotion) {
                                80
                            } else {
                                (230f * remainingProgress).toInt().coerceIn(120, 230)
                            }
                            progress.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(
                                    durationMillis = exitDuration,
                                    easing = ConceptMotion.GentleSpatialExitEasing
                                )
                            )
                            onDismiss()
                        }
                    } else {
                        scope.launch {
                            dragOffsetY.animateTo(
                                targetValue = 0f,
                                animationSpec = ConceptMotion.gentleBounceSpring(
                                    visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                )
                            )
                        }
                    }
                }
            },
            onDragCancel = {
                if (!isLandscape && !isDismissing) {
                    scope.launch {
                        dragOffsetY.animateTo(
                            targetValue = 0f,
                            animationSpec = ConceptMotion.gentleBounceSpring(
                                visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                            )
                        )
                    }
                }
            },
            canDrag = { !isLandscape && !isDismissing }
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .zIndex(zIndex),
        contentAlignment = contentAlignment
    ) {
        // 全屏沉浸式背景遮罩（绘制阶段动态透明度，0 重组）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = progress.value.coerceIn(0f, 1f)
                    val effectiveH = panelHeightPxRef[0].takeIf { it > 80f } ?: 1200f
                    val dragDecay = (dragOffsetY.value.coerceAtLeast(0f) / effectiveH).coerceIn(0f, 0.85f)
                    alpha = (p * (1f - dragDecay)).coerceIn(0f, 1f)
                }
                .background(Color.Black.copy(alpha = scrimAlpha))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = triggerAnimatedDismiss
                )
        )

        // 面板主体容器（绘制阶段执行临界阻尼零过冲升降/轻绽放与跟手拖拽位移，0 重组）
        Box(
            contentAlignment = contentAlignment,
            modifier = Modifier.graphicsLayer {
                val clampedP = progress.value.coerceIn(0f, 1f)
                val positiveDragY = dragOffsetY.value.coerceAtLeast(0f)
                if (size.height > 80f) {
                    panelHeightPxRef[0] = size.height
                }
                if (isLandscape) {
                    val s = if (reducedMotion) 1f else (0.94f + 0.06f * clampedP)
                    scaleX = s
                    scaleY = s
                    translationY = if (reducedMotion) 0f else (1f - clampedP) * 16f * density
                    alpha = (clampedP * 1.45f).coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(0.5f, 0.52f)
                } else {
                    val fullH = size.height.takeIf { it > 80f } ?: (500f * density)
                    val enterOffsetY = if (reducedMotion) 0f else (1f - clampedP) * fullH
                    translationY = enterOffsetY + positiveDragY
                    scaleX = 1f
                    scaleY = 1f
                    alpha = if (reducedMotion) clampedP else (0.35f + 0.65f * clampedP).coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(0.5f, 1.0f)
                }
            }
        ) {
            sheetScope.content()
        }
    }
}
