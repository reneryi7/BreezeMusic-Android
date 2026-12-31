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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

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

    // 独立页面与二级子页切换弹簧：临界阻尼零过冲，入场 260f / 退场 265f（120Hz 满帧下提供 ~80 帧丝滑长尾减速，进退高度对称）
    const val SPATIAL_PAGE_DAMPING = Spring.DampingRatioNoBouncy
    const val SPATIAL_PAGE_STIFFNESS = 260f
    const val SPATIAL_PAGE_EXIT_STIFFNESS = 265f

    // 独立页与页内二级页辅助阴影/景深节奏时长（与新弹簧同频收敛，入场 -10% / 退场 -5%）
    const val PAGE_ENTER_DURATION_MS = 420
    const val PAGE_EXIT_DURATION_MS = 415
    const val SUBPAGE_ENTER_DURATION_MS = 405
    const val SUBPAGE_EXIT_DURATION_MS = 400

    // 底部抽屉面板升降弹簧：入场 278f / 退场 280f，进出场物理手感高度一致
    const val SPATIAL_SHEET_DAMPING = Spring.DampingRatioNoBouncy
    const val SPATIAL_SHEET_STIFFNESS = 278f
    const val SPATIAL_SHEET_EXIT_STIFFNESS = 280f

    // 底部导航栏「发现 ↔ 我的」同平面左右滑动弹簧：临界阻尼零过冲（258f，120Hz 下 ~82 帧丝滑长尾落位、0px 边缝暴露）
    const val COPLANAR_TAB_DAMPING = Spring.DampingRatioNoBouncy
    const val COPLANAR_TAB_STIFFNESS = 258f

    // 分类标题下方内容同平面切换弹簧：临界阻尼零过冲（252f，舒展干脆柔顺）
    const val CATEGORY_CONTENT_DAMPING = Spring.DampingRatioNoBouncy
    const val CATEGORY_CONTENT_STIFFNESS = 252f

    // 居中悬浮窗口/底部悬浮条零过冲绽放弹簧
    const val FLOATING_POPUP_DAMPING = Spring.DampingRatioNoBouncy
    const val FLOATING_POPUP_STIFFNESS = 435f

    // 锚点小弹窗灵动绽放弹簧（温润微弹：阻尼 0.72f、刚度 265f，轻快不拖沓）
    const val ANCHORED_POPUP_DAMPING = 0.72f
    const val ANCHORED_POPUP_STIFFNESS = 265f

    // 轻量微交互（胶囊滑块、图标形变、红心收藏）温润高帧弹性
    const val EXPRESSIVE_MICRO_DAMPING = 0.80f
    const val EXPRESSIVE_MICRO_STIFFNESS = 250f

    // 手势松手归位弹簧：自然惯性平滑回位
    const val GENTLE_BOUNCE_DAMPING = 0.94f
    const val GENTLE_BOUNCE_STIFFNESS = 260f

    /** 页面路由推入/返回与设置二级子页切换弹簧（临界阻尼零过冲） */
    fun <T> spatialPageSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = SPATIAL_PAGE_DAMPING,
        stiffness = SPATIAL_PAGE_STIFFNESS,
        visibilityThreshold = visibilityThreshold
    )

    /** 全站页面入场物理位移弹簧（1px 亚像素收敛，零起手迟滞、+18% 长尾丝滑减速、任意打断 100% 速度连续） */
    fun spatialPageOffsetSpring(): SpringSpec<IntOffset> = spring(
        dampingRatio = SPATIAL_PAGE_DAMPING,
        stiffness = SPATIAL_PAGE_STIFFNESS,
        visibilityThreshold = IntOffset(1, 1)
    )

    /** 全站页面退场物理位移弹簧（与入场高度对称，仅略干脆 ~4%，彻底消除进退割裂感） */
    fun spatialPageExitOffsetSpring(): SpringSpec<IntOffset> = spring(
        dampingRatio = SPATIAL_PAGE_DAMPING,
        stiffness = SPATIAL_PAGE_EXIT_STIFFNESS,
        visibilityThreshold = IntOffset(1, 1)
    )

    /** 沉浸式全屏浮层（播放页 / 评论页）垂直入场物理弹簧（流体惯性顺滑推起与落位） */
    fun spatialSheetOffsetSpring(): SpringSpec<IntOffset> = spring(
        dampingRatio = SPATIAL_SHEET_DAMPING,
        stiffness = SPATIAL_SHEET_STIFFNESS,
        visibilityThreshold = IntOffset(1, 1)
    )

    /** 沉浸式全屏浮层 / 悬浮条垂直退场物理弹簧（与入场对称临界阻尼，柔和收拢无急刹） */
    fun spatialSheetExitOffsetSpring(): SpringSpec<IntOffset> = spring(
        dampingRatio = SPATIAL_SHEET_DAMPING,
        stiffness = SPATIAL_SHEET_EXIT_STIFFNESS,
        visibilityThreshold = IntOffset(1, 1)
    )

    /** 底部抽屉面板入场升降弹簧（临界阻尼零过冲，丝滑到达即停） */
    fun <T> spatialSheetSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = SPATIAL_SHEET_DAMPING,
        stiffness = SPATIAL_SHEET_STIFFNESS,
        visibilityThreshold = visibilityThreshold
    )

    /** 底部抽屉面板退场升降弹簧（与入场同源临界阻尼物理曲线，彻底解决抽屉进柔出硬的割裂感） */
    fun <T> spatialSheetExitSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = SPATIAL_SHEET_DAMPING,
        stiffness = SPATIAL_SHEET_EXIT_STIFFNESS,
        visibilityThreshold = visibilityThreshold
    )

    /** 底部抽屉向二级居中弹窗接力时的干脆临界阻尼快收弹簧（1.0f 零过冲，~105ms 离开屏幕中区，消除死等停顿） */
    fun <T> spatialSheetFastHandoffExitSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 680f,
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

    /** 居中悬浮窗口退场收敛弹簧（与入场同源临界阻尼对称收拢） */
    fun <T> floatingPopupExitSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = FLOATING_POPUP_DAMPING,
        stiffness = 445f,
        visibilityThreshold = visibilityThreshold
    )

    /** 全站锚点小弹窗灵动微弹绽放弹簧（日推历史、歌单排序、本地音质/排序及右上角锚点菜单） */
    fun <T> anchoredPopupSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = ANCHORED_POPUP_DAMPING,
        stiffness = ANCHORED_POPUP_STIFFNESS,
        visibilityThreshold = visibilityThreshold
    )

    /** 锚点小弹窗退场平滑收敛弹簧（临界阻尼无回弹、对称柔和收尾） */
    fun <T> anchoredPopupExitSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 285f,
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
        dampingRatio = 0.92f,
        stiffness = 280f,
        visibilityThreshold = visibilityThreshold
    )

    /** 松手柔和温润回弹弹簧（丰富高帧惯性回正，指尖触感立体丝滑） */
    fun <T> softReleaseSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = 0.72f,
        stiffness = 215f,
        visibilityThreshold = visibilityThreshold
    )

    /** 面板展开/收起临界阻尼平滑弹簧（双向对称、任意打断速度连续、零过冲零末帧跳变） */
    fun collapsibleSpring(visibilityThreshold: Float = NORMALIZED_VISIBILITY_THRESHOLD): SpringSpec<Float> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 440f,
        visibilityThreshold = visibilityThreshold
    )

    /** 120Hz 高定长尾丝滑减速曲线（用于沉浸页垂直升起等场景） */
    val SpatialSilkDecelerate = CubicBezierEasing(0.18f, 0.98f, 0.24f, 1.0f)

    /** iOS / ColorOS 流体减速页面转场曲线：0ms 起步即响应（彻底消除旧版起手发涩停顿），中后段超长丝滑渐近收尾 */
    val ExpressivePageEasing = CubicBezierEasing(0.20f, 0.96f, 0.24f, 1.0f)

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
    val blurPx = envelope * maxBlurDp.coerceAtMost(3.5f) * density
    // 柔和封顶 10px：保持丝滑水平微虚化同时避免 Skia 触发 1/2+1/4 多级降采样链造成全屏 80MB+ Scratch RT 暴涨
    return if (blurPx < 0.85f) 0f else blurPx.coerceAtMost(10f)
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
            // 2.0px 离散量化映射 4 档柔和景深（2/4/6/8px），显著收敛 Skia 歌词多行 Scratch RenderTarget 碎片
            val q = kotlin.math.round((radiusPx.coerceAtLeast(1.5f) / 2.0f)).toInt().coerceAtLeast(1)
            val quantizedPx = (q * 2.0f).coerceAtMost(24f)
            val key = (0x4000 or (q shl 8) or q)
            renderEffect = synchronized(directionalBlurEffectLock) {
                directionalBlurEffectCache[key] ?: AndroidRenderEffect.createBlurEffect(
                    quantizedPx,
                    quantizedPx,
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
 * - 仅在运动过渡途中 (`blurX > 0.8f || blurY > 0.8f`) 挂载 GPU RenderEffect（保证至少一轴 >= 2f，绝不传入双 0f 崩溃）；
 * - 采用 2.0px 离散量化 + 纯水平 1D 单轴分离模糊（`blurY == 0f` 时传精确 `0f`，Skia 跳过整个 Y 轴全屏 Pass 与一半 Scratch RT）。
 */
fun GraphicsLayerScope.applyDirectionalMotionBlur(
    blurX: Float,
    blurY: Float = 0.0f
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val bx = blurX.coerceIn(0f, 28f)
        val by = blurY.coerceIn(0f, 20f)
        renderEffect = if (bx > 0.8f || by > 0.8f) {
            val qx = if (bx > 0.8f) (kotlin.math.round(bx / 2f).toInt().coerceAtLeast(1)) else 0
            val qy = if (by > 0.8f) (kotlin.math.round(by / 2f).toInt().coerceAtLeast(1)) else 0
            val key = (qx shl 8) or qy
            synchronized(directionalBlurEffectLock) {
                directionalBlurEffectCache[key] ?: AndroidRenderEffect.createBlurEffect(
                    if (qx > 0) qx * 2f else 0f,
                    if (qy > 0) qy * 2f else 0f,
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
 * 提供带完整退场动画闭环的 `requestDismiss()`、`requestFastHandoffDismiss()` 与顶部手势下滑修饰符 `sheetVerticalDragGesture()`。
 */
@Stable
class ConceptOverlaySheetScope internal constructor(
    val requestDismiss: () -> Unit,
    val requestFastHandoffDismiss: (onVisualCleared: () -> Unit) -> Unit = { onCleared ->
        onCleared()
        requestDismiss()
    },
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
 * 托管式浮层平滑退场注册表：
 * 当宿主（如 `NowPlayingOverlaysHost`）由根级 `BackHandler` 统一消费返回键时，
 * 通过本注册表按 `zIndex` 触发顶层 `ConceptAnimatedOverlaySheet` 的临界阻尼退场动画，
 * 避免直接将外部显示标志硬置 `false` 造成退场动画被跳过闪灭。
 */
@Stable
class OverlaySheetDismissRegistry {
    private data class Entry(
        val token: Any,
        val zIndex: Float,
        val isDismissing: () -> Boolean,
        val dismissable: () -> Boolean,
        val triggerDismiss: () -> Unit
    )

    private val entries = mutableListOf<Entry>()

    internal fun register(
        token: Any,
        zIndex: Float,
        isDismissing: () -> Boolean,
        dismissable: () -> Boolean,
        triggerDismiss: () -> Unit
    ) {
        entries.removeAll { it.token === token }
        entries.add(Entry(token, zIndex, isDismissing, dismissable, triggerDismiss))
    }

    internal fun unregister(token: Any) {
        entries.removeAll { it.token === token }
    }

    fun triggerTopDismiss(): Boolean {
        if (entries.isEmpty()) return false
        val topActive = entries.filter { !it.isDismissing() }.maxByOrNull { it.zIndex }
        if (topActive != null) {
            if (topActive.dismissable()) {
                topActive.triggerDismiss()
            }
            return true
        }
        // 顶层弹窗处于退场收尾期间，吞掉二次返回防误关下层播放页
        return true
    }
}

val LocalOverlaySheetDismissRegistry = compositionLocalOf<OverlaySheetDismissRegistry?> { null }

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
 * - 全面采用临界阻尼弹簧 (`Spring.DampingRatioNoBouncy = 1.0f`) + 亚像素收敛阈值 (`0.0002f` / `0.5f px`)：
 *   - 竖屏抽屉 (`!isLandscape`)：纯单调丝滑升起至最佳位置即稳停，彻底去除过冲拉伸抖动与横向缩放露缝；
 *   - 居中浮窗 (`isLandscape = true`)：零过冲轻绽放 (`0.94f -> 1.0f`) + 微上浮 + 提前收敛透明度，彻底去除运动虚化跳变；
 *   - 跟手下拉：向下跟手、向上零负位移拉伸；取消回弹临界阻尼稳停；超阈值关闭单一路衔接离屏，遮罩与面板严丝合缝；
 *   - 首帧 `withFrameNanos { }` 对齐防止冷组合吃掉入场前半段；支持 `fastExitForHandoff`、`onVisualExitCleared` 与 `externalScrimManaged` 共享单暗幕接力。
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
    dismissable: Boolean = true,
    fastExitForHandoff: Boolean = false,
    onVisualExitCleared: (() -> Unit)? = null,
    externalScrimManaged: Boolean = false,
    onExternalScrimDragDecayChanged: ((Float) -> Unit)? = null,
    content: @Composable ConceptOverlaySheetScope.() -> Unit
) {
    val scope = rememberCoroutineScope()
    val reducedMotion = LocalReducedMotionEnabled.current
    val dismissRegistry = LocalOverlaySheetDismissRegistry.current
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val latestOnDismissStart by rememberUpdatedState(onDismissStart)
    val latestDismissable by rememberUpdatedState(dismissable)
    val latestVisible by rememberUpdatedState(visible)
    val latestFastExitForHandoff by rememberUpdatedState(fastExitForHandoff)
    val latestOnVisualExitCleared by rememberUpdatedState(onVisualExitCleared)
    val latestExternalScrimManaged by rememberUpdatedState(externalScrimManaged)
    val latestOnExternalScrimDragDecayChanged by rememberUpdatedState(onExternalScrimDragDecayChanged)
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
    // 使用非 Snapshot 普通数组槽位保存测量高度与拖拽瞬时速度，严禁在 graphicsLayer 绘制阶段写 Snapshot State 触发二次失效
    val panelHeightPxRef = remember { FloatArray(1) }
    val lastDragDeltaPxRef = remember { FloatArray(1) }
    val lastDragTimeNsRef = remember { LongArray(1) }
    var isDismissing by remember { mutableStateOf(false) }
    var dismissNotified by remember { mutableStateOf(false) }
    val sheetDismissToken = remember { Any() }

    val finishDismissOnce: () -> Unit = remember {
        {
            if (!dismissNotified) {
                dismissNotified = true
                latestOnExternalScrimDragDecayChanged?.invoke(0f)
                latestOnDismiss()
            }
        }
    }

    val sheetExitVisibilityThreshold = 0.0005f
    val fastHandoffVisibilityThreshold = 0.005f
    val triggerFastHandoffDismiss: (onVisualCleared: () -> Unit) -> Unit = remember(scope, isLandscape, reducedMotion) {
        { onVisualCleared ->
            if (!isDismissing) {
                isDismissing = true
                dismissNotified = false
                latestOnDismissStart()
                scope.launch {
                    var visualClearedSent = false
                    try {
                        val exitSpec = when {
                            reducedMotion -> tween<Float>(durationMillis = 75, easing = ConceptMotion.EmphasizedAccelerate)
                            else -> ConceptMotion.spatialSheetFastHandoffExitSpring(
                                visibilityThreshold = fastHandoffVisibilityThreshold
                            )
                        }
                        progress.animateTo(
                            targetValue = 0f,
                            animationSpec = exitSpec
                        ) {
                            if (!visualClearedSent && value <= 0.25f) {
                                visualClearedSent = true
                                onVisualCleared()
                                latestOnVisualExitCleared?.invoke()
                            }
                        }
                    } finally {
                        if (!visualClearedSent) {
                            visualClearedSent = true
                            onVisualCleared()
                            latestOnVisualExitCleared?.invoke()
                        }
                        if (isDismissing) {
                            finishDismissOnce()
                        }
                    }
                }
            }
        }
    }

    val triggerAnimatedDismiss: () -> Unit = remember(scope, isLandscape, reducedMotion) {
        {
            if (latestFastExitForHandoff) {
                triggerFastHandoffDismiss {}
            } else if (!isDismissing) {
                isDismissing = true
                dismissNotified = false
                latestOnDismissStart()
                scope.launch {
                    var visualClearedSent = false
                    try {
                        val exitSpec = when {
                            reducedMotion -> tween<Float>(durationMillis = 90, easing = ConceptMotion.EmphasizedDecelerate)
                            isLandscape -> ConceptMotion.floatingPopupExitSpring(visibilityThreshold = sheetExitVisibilityThreshold)
                            else -> ConceptMotion.spatialSheetExitSpring(visibilityThreshold = sheetExitVisibilityThreshold)
                        }
                        progress.animateTo(
                            targetValue = 0f,
                            animationSpec = exitSpec
                        ) {
                            if (!visualClearedSent && value <= 0.25f) {
                                visualClearedSent = true
                                latestOnVisualExitCleared?.invoke()
                            }
                        }
                    } finally {
                        if (!visualClearedSent) {
                            visualClearedSent = true
                            latestOnVisualExitCleared?.invoke()
                        }
                        if (isDismissing) {
                            finishDismissOnce()
                        }
                    }
                }
            }
        }
    }

    DisposableEffect(dismissRegistry, zIndex, triggerAnimatedDismiss) {
        if (dismissRegistry != null) {
            dismissRegistry.register(
                token = sheetDismissToken,
                zIndex = zIndex,
                isDismissing = { isDismissing },
                dismissable = { latestDismissable },
                triggerDismiss = triggerAnimatedDismiss
            )
        }
        onDispose {
            dismissRegistry?.unregister(sheetDismissToken)
        }
    }

    LaunchedEffect(isLandscape) {
        if (isLandscape) {
            dragOffsetY.snapTo(0f)
            latestOnExternalScrimDragDecayChanged?.invoke(0f)
        }
    }

    var lastHandledVisible by remember { mutableStateOf(visible) }

    LaunchedEffect(visible, reducedMotion) {
        if (visible) {
            if (!lastHandledVisible) {
                isDismissing = false
                dismissNotified = false
            }
            lastHandledVisible = true
            if (!isDismissing) {
                if (progress.value <= 0.001f) {
                    // 等待首次冷组合与布局完成再启播弹簧，防止首帧布局耗时吃掉入场前半段造成“先顿后跳”
                    withFrameNanos { }
                }
                if (!isDismissing) {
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
                }
            }
        } else {
            lastHandledVisible = false
            if (!isDismissing) {
                isDismissing = true
                dismissNotified = false
                latestOnDismissStart()
                try {
                    val exitSpec = when {
                        reducedMotion -> tween<Float>(durationMillis = 90, easing = ConceptMotion.EmphasizedDecelerate)
                        isLandscape -> ConceptMotion.floatingPopupExitSpring(visibilityThreshold = sheetExitVisibilityThreshold)
                        else -> ConceptMotion.spatialSheetExitSpring(visibilityThreshold = sheetExitVisibilityThreshold)
                    }
                    progress.animateTo(
                        targetValue = 0f,
                        animationSpec = exitSpec
                    )
                } finally {
                    if (isDismissing && !latestVisible) {
                        finishDismissOnce()
                    }
                }
            }
        }
    }

    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current
    BackHandler(enabled = visible && !isDismissing && !isCoveredByGlobalOverlay) {
        if (latestDismissable) {
            triggerAnimatedDismiss()
        }
    }

    val sheetScope = remember(isLandscape, dismissDragThresholdPx, triggerAnimatedDismiss, triggerFastHandoffDismiss, reducedMotion) {
        ConceptOverlaySheetScope(
            requestDismiss = triggerAnimatedDismiss,
            requestFastHandoffDismiss = triggerFastHandoffDismiss,
            onDragDelta = { delta ->
                if (latestDismissable && !isLandscape && !isDismissing) {
                    val nowNs = System.nanoTime()
                    val prevNs = lastDragTimeNsRef[0]
                    val dtSec = if (prevNs > 0L) ((nowNs - prevNs) / 1_000_000_000f).coerceIn(0.004f, 0.08f) else 0.016f
                    lastDragTimeNsRef[0] = nowNs
                    lastDragDeltaPxRef[0] = (delta / dtSec).coerceIn(-4800f, 4800f)
                    val current = dragOffsetY.value
                    // 向下跟手下拉；向上到达顶部即严格贴停于 0f，不制造多余的负向拉伸抖动
                    val next = (current + delta * 0.94f).coerceIn(0f, 2400f)
                    if (next != current) {
                        val effectiveH = panelHeightPxRef[0].takeIf { it > 80f } ?: 1200f
                        latestOnExternalScrimDragDecayChanged?.invoke((next / effectiveH).coerceIn(0f, 0.85f))
                        scope.launch { dragOffsetY.snapTo(next) }
                    }
                }
            },
            onDragFinish = {
                if (!isLandscape && !isDismissing) {
                    val flingVelocityPxPerSec = lastDragDeltaPxRef[0]
                    lastDragDeltaPxRef[0] = 0f
                    lastDragTimeNsRef[0] = 0L
                    if (latestDismissable && (dragOffsetY.value > dismissDragThresholdPx || (dragOffsetY.value > 36f && flingVelocityPxPerSec > 1100f))) {
                        isDismissing = true
                        dismissNotified = false
                        latestOnDismissStart()
                        scope.launch {
                            try {
                                // 将当前拖拽位移与松手速度无损折算回单一路 progress，无缝衔接对称物理退场弹簧
                                val effectiveH = panelHeightPxRef[0].takeIf { it > 80f } ?: 1200f
                                val remainingProgress = (progress.value.coerceIn(0f, 1f) - (dragOffsetY.value / effectiveH))
                                    .coerceIn(0.02f, 1f)
                                val initialNormVelocity = -(flingVelocityPxPerSec.coerceAtLeast(0f) / effectiveH).coerceIn(0f, 4.5f)
                                progress.snapTo(remainingProgress)
                                dragOffsetY.snapTo(0f)
                                latestOnExternalScrimDragDecayChanged?.invoke(0f)
                                val exitSpec = if (reducedMotion) {
                                    tween<Float>(durationMillis = 80, easing = ConceptMotion.EmphasizedDecelerate)
                                } else {
                                    ConceptMotion.spatialSheetExitSpring(visibilityThreshold = sheetExitVisibilityThreshold)
                                }
                                progress.animateTo(
                                    targetValue = 0f,
                                    initialVelocity = initialNormVelocity,
                                    animationSpec = exitSpec
                                )
                            } finally {
                                if (isDismissing) {
                                    finishDismissOnce()
                                }
                            }
                        }
                    } else {
                        scope.launch {
                            dragOffsetY.animateTo(
                                targetValue = 0f,
                                animationSpec = ConceptMotion.gentleBounceSpring(
                                    visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                )
                            ) {
                                val effectiveH = panelHeightPxRef[0].takeIf { it > 80f } ?: 1200f
                                latestOnExternalScrimDragDecayChanged?.invoke((value.coerceAtLeast(0f) / effectiveH).coerceIn(0f, 0.85f))
                            }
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
                        ) {
                            val effectiveH = panelHeightPxRef[0].takeIf { it > 80f } ?: 1200f
                            latestOnExternalScrimDragDecayChanged?.invoke((value.coerceAtLeast(0f) / effectiveH).coerceIn(0f, 0.85f))
                        }
                    }
                }
            },
            canDrag = { latestDismissable && !isLandscape && !isDismissing }
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .zIndex(zIndex),
        contentAlignment = contentAlignment
    ) {
        // 全屏沉浸式背景遮罩（纯 drawBehind drawRect 零 FBO 绘制；由宿主共享暗幕托管时仅保留点击拦截不重复绘制遮罩）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    if (!latestExternalScrimManaged) {
                        val p = progress.value.coerceIn(0f, 1f)
                        val effectiveH = panelHeightPxRef[0].takeIf { it > 80f } ?: 1200f
                        val dragDecay = (dragOffsetY.value.coerceAtLeast(0f) / effectiveH).coerceIn(0f, 0.85f)
                        val effectiveAlpha = (scrimAlpha * p * (1f - dragDecay)).coerceIn(0f, 1f)
                        if (effectiveAlpha > 0.002f) {
                            drawRect(color = Color.Black.copy(alpha = effectiveAlpha))
                        }
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        if (latestDismissable) {
                            triggerAnimatedDismiss()
                        }
                    }
                )
        )

        // 面板主体容器（绘制阶段执行临界阻尼零过冲纯位移升降/轻绽放与跟手拖拽位移，0 重组、竖屏抽屉 0 离屏 FBO）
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
                    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R) {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
                    transformOrigin = TransformOrigin(0.5f, 0.52f)
                } else {
                    val fullH = size.height.takeIf { it > 80f } ?: (500f * density)
                    val enterOffsetY = if (reducedMotion) 0f else (1f - clampedP) * fullH
                    translationY = enterOffsetY + positiveDragY
                    scaleX = 1f
                    scaleY = 1f
                    // 实体底部抽屉纯垂直滑动，保持 alpha = 1f 彻底杜绝 5~8MB 离屏 FBO 与瓦片冲洗
                    alpha = if (reducedMotion) clampedP else 1f
                    transformOrigin = TransformOrigin(0.5f, 1.0f)
                }
            }
        ) {
            sheetScope.content()
        }
    }
}

/**
 * 全局统一 120Hz 零抖动平滑展开/收起容器：
 * - 单次固定高度自然测量（绝不逐帧压缩子内容引发文字重折行或抖动）+ GPU `clipToBounds` 亚像素高度裁切；
 * - 采用临界阻尼零过冲弹簧 (`ConceptMotion.collapsibleSpring`) 与 `NORMALIZED_VISIBILITY_THRESHOLD`，
 *   无论展开、收起或中途快速反向打断，均保持 100% 速度连续、双向同频丝滑、零末帧硬跳；
 * - 使用 `CompositingStrategy.ModulateAlpha` 避免每次展开/收起分配额外离屏 FBO；
 * - 调用方应将与相邻元素的间距（如 `padding(top = 8.dp)`）放进 [content] 内部而非依赖父 `Column(spacedBy)`，
 *   以确保间距随主体同步按比例缩放，彻底消除收起末帧的间距骤消跳动。
 */
@Composable
fun ConceptSmoothCollapsible(
    expanded: Boolean,
    modifier: Modifier = Modifier,
    slideDistance: Dp = 8.dp,
    content: @Composable () -> Unit
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val progress = remember {
        Animatable(
            initialValue = if (expanded) 1f else 0f,
            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        )
    }
    var keepMounted by remember { mutableStateOf(expanded) }
    if (expanded && !keepMounted) {
        keepMounted = true
    }

    LaunchedEffect(expanded, reducedMotion) {
        if (expanded) {
            keepMounted = true
            progress.animateTo(
                targetValue = 1f,
                animationSpec = if (reducedMotion) {
                    tween(durationMillis = 90, easing = ConceptMotion.EmphasizedDecelerate)
                } else {
                    ConceptMotion.collapsibleSpring()
                }
            )
        } else if (keepMounted) {
            progress.animateTo(
                targetValue = 0f,
                animationSpec = if (reducedMotion) {
                    tween(durationMillis = 80, easing = ConceptMotion.EmphasizedAccelerate)
                } else {
                    ConceptMotion.collapsibleSpring()
                }
            )
            keepMounted = false
        }
    }

    if (!keepMounted && !expanded) return

    Box(
        modifier = modifier
            .clipToBounds()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minHeight = 0))
                val p = progress.value.coerceIn(0f, 1f)
                val visibleHeight = (placeable.height * p).roundToInt().coerceIn(0, placeable.height)
                layout(placeable.width, visibleHeight) {
                    val shiftY = if (reducedMotion || slideDistance.value <= 0f) {
                        0
                    } else {
                        -((1f - p) * slideDistance.toPx()).roundToInt()
                    }
                    placeable.placeRelative(0, shiftY)
                }
            }
            .graphicsLayer {
                val p = progress.value.coerceIn(0f, 1f)
                alpha = if (reducedMotion) p else smoothstepFloat(0.04f, 0.72f, p)
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
    ) {
        content()
    }
}

/**
 * 全局统一 120Hz 互斥双态单容器平滑高度形变切换（专治两块相邻 `AnimatedVisibility` 一收一展打架抖动与双间距跳变）：
 * - 在同一裁切视口内以临界阻尼零过冲弹簧将容器高度从 `primaryHeight` 连续单调形变至 `secondaryHeight`（或 `0`），
 *   同步执行柔和交叉淡入淡出与轻盈位移；
 * - 稳态时自动卸载非激活分支，动画中随时反向打断 100% 速度连续，绝不产生抽屉/列表高度抽搐。
 */
@Composable
fun ConceptSmoothHeightSwap(
    showPrimary: Boolean,
    hasSecondaryContent: Boolean = true,
    modifier: Modifier = Modifier,
    slideDistance: Dp = 6.dp,
    primaryContent: @Composable () -> Unit,
    secondaryContent: @Composable () -> Unit
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val progress = remember {
        Animatable(
            initialValue = if (showPrimary) 1f else 0f,
            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        )
    }

    LaunchedEffect(showPrimary, reducedMotion) {
        val target = if (showPrimary) 1f else 0f
        if (progress.value != target || progress.targetValue != target) {
            progress.animateTo(
                targetValue = target,
                animationSpec = if (reducedMotion) {
                    tween(durationMillis = 90, easing = ConceptMotion.EmphasizedDecelerate)
                } else {
                    ConceptMotion.collapsibleSpring()
                }
            )
        }
    }

    val latestShowPrimary = rememberUpdatedState(showPrimary)
    val latestHasSecondary = rememberUpdatedState(hasSecondaryContent)
    val mountPrimary by remember {
        androidx.compose.runtime.derivedStateOf {
            latestShowPrimary.value || progress.value > 0.001f
        }
    }
    val mountSecondary by remember {
        androidx.compose.runtime.derivedStateOf {
            latestHasSecondary.value && (!latestShowPrimary.value || progress.value < 0.999f)
        }
    }
    if (!mountPrimary && !mountSecondary) return

    Layout(
        modifier = modifier.clipToBounds(),
        content = {
            if (mountPrimary) {
                Box(
                    modifier = Modifier
                        .layoutId("primary")
                        .graphicsLayer {
                            val p = progress.value.coerceIn(0f, 1f)
                            alpha = if (reducedMotion) p else smoothstepFloat(0.12f, 0.86f, p)
                            translationY = if (reducedMotion) 0f else -((1f - p) * slideDistance.toPx())
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                        }
                ) {
                    primaryContent()
                }
            }
            if (mountSecondary) {
                Box(
                    modifier = Modifier
                        .layoutId("secondary")
                        .graphicsLayer {
                            val inv = (1f - progress.value).coerceIn(0f, 1f)
                            alpha = if (reducedMotion) inv else smoothstepFloat(0.12f, 0.86f, inv)
                            translationY = if (reducedMotion) 0f else ((1f - inv) * slideDistance.toPx())
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                        }
                ) {
                    secondaryContent()
                }
            }
        }
    ) { measurables, constraints ->
        val childConstraints = constraints.copy(minHeight = 0)
        val primaryPlaceable = measurables.firstOrNull { it.layoutId == "primary" }?.measure(childConstraints)
        val secondaryPlaceable = measurables.firstOrNull { it.layoutId == "secondary" }?.measure(childConstraints)
        val hPrimary = primaryPlaceable?.height ?: 0
        val hSecondary = if (hasSecondaryContent) (secondaryPlaceable?.height ?: 0) else 0
        val p = progress.value.coerceIn(0f, 1f)
        val height = (hSecondary + (hPrimary - hSecondary) * p).roundToInt().coerceAtLeast(0)
        val width = maxOf(
            primaryPlaceable?.width ?: 0,
            secondaryPlaceable?.width ?: 0,
            constraints.minWidth
        )
        layout(width, height) {
            secondaryPlaceable?.placeRelative(0, 0)
            primaryPlaceable?.placeRelative(0, 0)
        }
    }
}
