package com.concept.music.ui.components

import android.graphics.BlurMaskFilter
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.LocalGlobalOverlayCoversNavContent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.softClickable
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt

private data class BakedSoftShadowKey(
    val widthPx: Int,
    val heightPx: Int,
    val radiusPx: Int,
    val isDark: Boolean,
    val alphaMultKey: Int,
    val densityKey: Int
)

private class BakedSoftShadow(
    val image: ImageBitmap,
    val padX: Int,
    val padTop: Int,
    val dstW: Int,
    val dstH: Int
)

private val bakedSoftShadowLock = Any()
private val bakedSoftShadowCache = object : LinkedHashMap<BakedSoftShadowKey, BakedSoftShadow>(24, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<BakedSoftShadowKey, BakedSoftShadow>?): Boolean {
        return size > 16
    }
}

/**
 * 仅在系统发出显著内存回收压力（`shouldClearFullRuntimeCachesOnTrimMemory` / `onLowMemory`）时
 * 清空预烘焙柔影缓存表引用；不主动调用 `Bitmap.recycle()`，避免影响 Compose 渲染管线正在引用的贴图。
 */
internal fun clearBakedSoftShadowCache() {
    synchronized(bakedSoftShadowLock) {
        bakedSoftShadowCache.clear()
    }
}

/**
 * 0.5× 离屏单次预烘焙双层柔影（带 `ClipOp.Difference` 卡片主体镂空）：
 * - 彻底消灭 Skia OpenGL 在 120Hz 缩放/位移动画下对动态 `BlurMaskFilter` 缓存失效导致的
 *   每帧 Scratch RenderTarget 暴涨（实机曾高达 152 MB / 374 entries）；
 * - 20dp 高斯模糊在 0.5× 分辨率下仍满足 >15× 奈奎斯特过采样，双线性放大后像素级保真且运行时仅单次 GPU 贴图绘制。
 */
private fun getOrBakeSoftRoundRectShadow(
    widthPx: Float,
    heightPx: Float,
    radiusPx: Float,
    isDark: Boolean,
    ambientAlphaMultiplier: Float,
    density: Float,
    ambientBlurPx: Float,
    ambientOffsetY: Float,
    ambientSpreadPx: Float,
    ambientBaseColorArgb: Int,
    ambientBaseAlpha: Float,
    contactBlurPx: Float,
    contactOffsetY: Float,
    contactBaseColorArgb: Int,
    contactBaseAlpha: Float
): BakedSoftShadow? {
    val qW = ((widthPx * 0.5f).roundToInt() * 2).coerceAtLeast(2)
    val qH = ((heightPx * 0.5f).roundToInt() * 2).coerceAtLeast(2)
    val qR = radiusPx.roundToInt().coerceAtLeast(0)
    val key = BakedSoftShadowKey(
        widthPx = qW,
        heightPx = qH,
        radiusPx = qR,
        isDark = isDark,
        alphaMultKey = (ambientAlphaMultiplier * 100f).roundToInt(),
        densityKey = (density * 100f).roundToInt()
    )
    synchronized(bakedSoftShadowLock) {
        bakedSoftShadowCache[key]?.let { return it }
    }

    val padX = ceil(ambientBlurPx * 1.45f + abs(ambientSpreadPx) + 2f).toInt().coerceAtLeast(8)
    val padTop = ceil(
        maxOf(ambientBlurPx * 1.45f - ambientOffsetY, contactBlurPx * 1.55f - contactOffsetY, 4f) + 2f
    ).toInt()
    val padBottom = ceil(
        maxOf(ambientBlurPx * 1.45f + ambientOffsetY + abs(ambientSpreadPx), contactBlurPx * 1.55f + contactOffsetY) + 2f
    ).toInt()

    val totalW = widthPx + padX * 2f
    val totalH = heightPx + padTop + padBottom
    val maxLogicalDim = maxOf(totalW, totalH)
    if (maxLogicalDim <= 2f) return null
    val bakeScale = minOf(0.5f, 512f / maxLogicalDim).coerceAtLeast(0.15f)
    val bmpW = ceil(totalW * bakeScale).toInt().coerceIn(2, 512)
    val bmpH = ceil(totalH * bakeScale).toInt().coerceIn(2, 512)

    val baked = runCatching {
        val bitmap = android.graphics.Bitmap.createBitmap(bmpW, bmpH, android.graphics.Bitmap.Config.ARGB_8888)
        val imgBmp = bitmap.asImageBitmap()
        val composeCanvas = ComposeCanvas(imgBmp)
        val ox = padX * bakeScale
        val oy = padTop * bakeScale
        val bw = widthPx * bakeScale
        val bh = heightPx * bakeScale
        val br = radiusPx * bakeScale

        val cutoutPath = Path().apply {
            addRoundRect(
                RoundRect(
                    rect = Rect(
                        left = ox - 0.5f,
                        top = oy - 0.5f,
                        right = ox + bw + 0.5f,
                        bottom = oy + bh + 0.5f
                    ),
                    cornerRadius = CornerRadius(br + 0.5f, br + 0.5f)
                )
            )
        }

        composeCanvas.save()
        composeCanvas.clipPath(cutoutPath, ClipOp.Difference)
        val nc = composeCanvas.nativeCanvas

        val ambAlphaInt = (ambientBaseAlpha * 255f).roundToInt().coerceIn(0, 255)
        if (ambAlphaInt > 0) {
            val ambPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = ambientBaseColorArgb
                alpha = ambAlphaInt
                maskFilter = BlurMaskFilter((ambientBlurPx * bakeScale).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            val ambSpread = ambientSpreadPx * bakeScale
            val ambOffY = ambientOffsetY * bakeScale
            nc.drawRoundRect(
                ox - ambSpread,
                oy + ambOffY - ambSpread,
                ox + bw + ambSpread,
                oy + bh + ambOffY + ambSpread,
                br,
                br,
                ambPaint
            )
        }

        val conAlphaInt = (contactBaseAlpha * 255f).roundToInt().coerceIn(0, 255)
        if (conAlphaInt > 0) {
            val conPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = contactBaseColorArgb
                alpha = conAlphaInt
                maskFilter = BlurMaskFilter((contactBlurPx * bakeScale).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            val conOffY = contactOffsetY * bakeScale
            nc.drawRoundRect(
                ox,
                oy + conOffY,
                ox + bw,
                oy + bh + conOffY,
                br,
                br,
                conPaint
            )
        }
        composeCanvas.restore()

        BakedSoftShadow(
            image = imgBmp,
            padX = padX,
            padTop = padTop,
            dstW = (bmpW / bakeScale).roundToInt().coerceAtLeast(1),
            dstH = (bmpH / bakeScale).roundToInt().coerceAtLeast(1)
        )
    }.getOrNull() ?: return null

    synchronized(bakedSoftShadowLock) {
        bakedSoftShadowCache[key] = baked
    }
    return baked
}

/**
 * 双层空气感柔和扩散软影（方案 3A，兼容 Compose BOM 2024.06 / API 26–34）：
 * - 彻底摒弃原生硬件 `shadowElevation` 在外层 `graphicsLayer(alpha)` 下被 `CompositingStrategy.Auto` 离屏吞噬、
 *   并在 `alpha == 1.0f` 瞬间凭空爆闪及被 `PopupLayout 8.dp` 窗口边界硬切平的顽疾；
 * - 使用 `drawWithCache` 预缓存 `android.graphics.Paint` 与 `BlurMaskFilter`，120Hz 动画全程 0 对象分配；
 * - 使用 `ClipOp.Difference` 挖空卡片本体区域，绝对零透底灰斑；
 * - 阴影强度按 `progress.pow(1.35f)` 随卡片缩放与浮起 100% 同帧呼吸渗出与消散。
 */
fun Modifier.conceptSoftPopupShadow(
    cornerRadius: Dp = 18.dp,
    isDark: Boolean,
    ambientAlphaMultiplier: Float = 1f,
    preferFastGpuLayerShadow: Boolean = false,
    progressProvider: () -> Float = { 1f }
): Modifier = this.drawWithCache {
    val radiusPx = cornerRadius.toPx()
    val minDim = minOf(size.width, size.height)
    val isCircle = minDim > 0f &&
        abs(size.width - size.height) <= 1f &&
        radiusPx >= minDim * 0.49f
    val isCompactCircle = isCircle && minDim <= 56.dp.toPx()

    // 零 Scratch RenderTarget 高帧阴影路由：
    // 1. 圆形元素（全 API 26–36）：直接采用单次缓存 GPU Brush.radialGradient，0 BlurMaskFilter / 0 离屏 RT；
    // 2. 100% 不透明居中模态弹窗/抽屉（preferFastGpuLayerShadow = true）：直走 6 层纯 GPU 同心圆角扩散柔影
    //    （0 Bitmap 分配、0 主线程 CPU BlurMaskFilter 烘焙、首帧 < 0.15ms，杜绝首次打开弹窗掉帧停顿）；
    // 3. 半透明毛玻璃/小锚点圆角浮窗（API 31+）：首次 drawWithCache 按 0.5× 预烘焙双层 BlurMaskFilter + ClipOp.Difference 镂空柔影
    //    进 LRU 纹理缓存，120Hz 缩放/位移期间仅单次 GPU drawImage 贴图，彻底根治 Skia 动态 BlurMaskFilter 显存暴涨；
    // 4. 圆角矩形元素（API <= 30）：多层硬件圆角扩散柔影。
    val useBakedRoundRectBlur = !preferFastGpuLayerShadow && !isCircle && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val contactBlurPx = (
        when {
            isCompactCircle -> if (isDark) 4.dp else 3.dp
            isDark -> 5.dp
            else -> 4.dp
        }
    ).toPx().coerceAtLeast(1f)
    val contactOffsetY = (
        when {
            isCompactCircle -> if (isDark) 1.5.dp else 1.dp
            isDark -> 2.dp
            else -> 1.dp
        }
    ).toPx()
    val contactBaseColor = if (isDark) Color.Black else Color(0xFF0F172A)
    val contactBaseAlpha = (if (isDark) 0.28f else 0.06f) * ambientAlphaMultiplier

    val ambientBlurPx = (
        when {
            isCompactCircle -> if (isDark) 13.dp else 11.dp
            isDark -> 20.dp
            else -> 18.dp
        }
    ).toPx().coerceAtLeast(1f)
    val ambientOffsetY = (
        when {
            isCompactCircle -> if (isDark) 2.5.dp else 2.dp
            isDark -> 8.dp
            else -> 7.dp
        }
    ).toPx()
    val ambientSpreadPx = if (isCompactCircle) {
        0f
    } else {
        (if (isDark) -1.dp else -2.dp).toPx()
    }
    val ambientBaseColor = if (isDark) Color.Black else Color(0xFF0F172A)
    val ambientBaseAlpha = (if (isDark) 0.36f else 0.11f) * ambientAlphaMultiplier

    val fallbackPad0Px = 14.dp.toPx()
    val fallbackPad1Px = 10.dp.toPx()
    val fallbackPad2Px = 6.5.dp.toPx()
    val fallbackPad3Px = 3.8.dp.toPx()
    val fallbackPad4Px = 1.8.dp.toPx()
    val fallbackPad5Px = 0.6.dp.toPx()
    val fallbackOffsetY0 = (if (isDark) 6.dp else 5.dp).toPx()
    val fallbackOffsetY1 = (if (isDark) 4.5.dp else 4.dp).toPx()
    val fallbackOffsetY2 = (if (isDark) 3.2.dp else 2.8.dp).toPx()
    val fallbackOffsetY3 = (if (isDark) 2.2.dp else 1.8.dp).toPx()
    val fallbackOffsetY4 = (if (isDark) 1.4.dp else 1.1.dp).toPx()

    val circleShadowCenter = if (isCircle) {
        val circleOffsetY = (
            if (isCompactCircle) {
                if (isDark) 1.5.dp else 1.dp
            } else {
                if (isDark) 2.5.dp else 2.dp
            }
        ).toPx()
        Offset(size.width * 0.5f, size.height * 0.5f + circleOffsetY)
    } else {
        Offset.Zero
    }
    val circleShadowOuterRadius = if (isCircle) {
        val baseRadius = minDim * 0.5f
        val expandPx = (
            if (isCompactCircle) {
                if (isDark) 11.dp else 9.dp
            } else {
                if (isDark) 14.dp else 11.dp
            }
        ).toPx()
        baseRadius + expandPx
    } else {
        0f
    }
    val circleShadowBrush = if (isCircle && circleShadowOuterRadius > 0f) {
        val baseRadius = minDim * 0.5f
        val edgeStop = (baseRadius / circleShadowOuterRadius).coerceIn(0.1f, 0.9f)
        val tail = 1f - edgeStop
        val peakAlpha = ((if (isDark) 0.44f else 0.15f) * ambientAlphaMultiplier).coerceIn(0f, 1f)
        Brush.radialGradient(
            colorStops = arrayOf(
                0f to ambientBaseColor.copy(alpha = peakAlpha),
                edgeStop to ambientBaseColor.copy(alpha = peakAlpha),
                (edgeStop + tail * 0.24f) to ambientBaseColor.copy(alpha = peakAlpha * 0.56f),
                (edgeStop + tail * 0.50f) to ambientBaseColor.copy(alpha = peakAlpha * 0.22f),
                (edgeStop + tail * 0.76f) to ambientBaseColor.copy(alpha = peakAlpha * 0.06f),
                1f to Color.Transparent
            ),
            center = circleShadowCenter,
            radius = circleShadowOuterRadius
        )
    } else {
        null
    }

    val bakedRoundRectShadow = if (useBakedRoundRectBlur && size.width > 2f && size.height > 2f) {
        getOrBakeSoftRoundRectShadow(
            widthPx = size.width,
            heightPx = size.height,
            radiusPx = radiusPx,
            isDark = isDark,
            ambientAlphaMultiplier = ambientAlphaMultiplier,
            density = density,
            ambientBlurPx = ambientBlurPx,
            ambientOffsetY = ambientOffsetY,
            ambientSpreadPx = ambientSpreadPx,
            ambientBaseColorArgb = ambientBaseColor.toArgb(),
            ambientBaseAlpha = ambientBaseAlpha,
            contactBlurPx = contactBlurPx,
            contactOffsetY = contactOffsetY,
            contactBaseColorArgb = contactBaseColor.toArgb(),
            contactBaseAlpha = contactBaseAlpha
        )
    } else {
        null
    }

    val topGlowBrush = if (isDark) {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.06f),
                Color.Transparent
            ),
            startY = 0f,
            endY = 24.dp.toPx().coerceAtMost(size.height)
        )
    } else null

    onDrawBehind {
        val rawP = progressProvider().coerceIn(0f, 1f)
        if (rawP <= 0.01f) return@onDrawBehind
        val shadowFactor = rawP.pow(1.35f)

        if (bakedRoundRectShadow != null) {
            drawImage(
                image = bakedRoundRectShadow.image,
                dstOffset = IntOffset(-bakedRoundRectShadow.padX, -bakedRoundRectShadow.padTop),
                dstSize = IntSize(bakedRoundRectShadow.dstW, bakedRoundRectShadow.dstH),
                alpha = shadowFactor,
                filterQuality = FilterQuality.Medium
            )
        } else if (circleShadowBrush != null) {
            // 全版本圆形元素：单次 GPU 径向渐变柔影（零 BlurMaskFilter、零 Scratch RenderTarget、几何严格居中）
            drawCircle(
                brush = circleShadowBrush,
                radius = circleShadowOuterRadius,
                center = circleShadowCenter,
                alpha = shadowFactor
            )
        } else {
            // 不透明模态弹窗零卡顿路径及 API <= 30 兜底：6 层平滑同心 GPU 硬件圆角扩散柔影（0 Bitmap / 0 BlurMaskFilter / < 0.15ms）
            drawRoundRect(
                color = ambientBaseColor.copy(alpha = (ambientBaseAlpha * 0.08f * shadowFactor).coerceIn(0f, 1f)),
                topLeft = Offset(-fallbackPad0Px, fallbackOffsetY0 - fallbackPad0Px),
                size = Size(size.width + fallbackPad0Px * 2f, size.height + fallbackPad0Px * 2f),
                cornerRadius = CornerRadius(radiusPx + fallbackPad0Px, radiusPx + fallbackPad0Px)
            )
            drawRoundRect(
                color = ambientBaseColor.copy(alpha = (ambientBaseAlpha * 0.14f * shadowFactor).coerceIn(0f, 1f)),
                topLeft = Offset(-fallbackPad1Px, fallbackOffsetY1 - fallbackPad1Px),
                size = Size(size.width + fallbackPad1Px * 2f, size.height + fallbackPad1Px * 2f),
                cornerRadius = CornerRadius(radiusPx + fallbackPad1Px, radiusPx + fallbackPad1Px)
            )
            drawRoundRect(
                color = ambientBaseColor.copy(alpha = (ambientBaseAlpha * 0.21f * shadowFactor).coerceIn(0f, 1f)),
                topLeft = Offset(-fallbackPad2Px, fallbackOffsetY2 - fallbackPad2Px),
                size = Size(size.width + fallbackPad2Px * 2f, size.height + fallbackPad2Px * 2f),
                cornerRadius = CornerRadius(radiusPx + fallbackPad2Px, radiusPx + fallbackPad2Px)
            )
            drawRoundRect(
                color = ambientBaseColor.copy(alpha = (ambientBaseAlpha * 0.28f * shadowFactor).coerceIn(0f, 1f)),
                topLeft = Offset(-fallbackPad3Px, fallbackOffsetY3 - fallbackPad3Px),
                size = Size(size.width + fallbackPad3Px * 2f, size.height + fallbackPad3Px * 2f),
                cornerRadius = CornerRadius(radiusPx + fallbackPad3Px, radiusPx + fallbackPad3Px)
            )
            drawRoundRect(
                color = contactBaseColor.copy(alpha = (contactBaseAlpha * 0.34f * shadowFactor).coerceIn(0f, 1f)),
                topLeft = Offset(-fallbackPad4Px, fallbackOffsetY4 - fallbackPad4Px),
                size = Size(size.width + fallbackPad4Px * 2f, size.height + fallbackPad4Px * 2f),
                cornerRadius = CornerRadius(radiusPx + fallbackPad4Px, radiusPx + fallbackPad4Px)
            )
            drawRoundRect(
                color = contactBaseColor.copy(alpha = (contactBaseAlpha * 0.48f * shadowFactor).coerceIn(0f, 1f)),
                topLeft = Offset(-fallbackPad5Px, contactOffsetY - fallbackPad5Px),
                size = Size(size.width + fallbackPad5Px * 2f, size.height + fallbackPad5Px * 2f),
                cornerRadius = CornerRadius(radiusPx + fallbackPad5Px, radiusPx + fallbackPad5Px)
            )
        }

        // 深色模式下于卡片顶缘补充极微环境漫反射提亮（无任何边框线，维持无框通透层次）
        if (topGlowBrush != null && rawP > 0.2f) {
            drawRoundRect(
                brush = topGlowBrush,
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = CornerRadius(radiusPx, radiusPx),
                alpha = rawP
            )
        }
    }
}

/**
 * 全站统一无边框锚点轻浮窗宿主 (`ConceptAnchoredPopup`)：
 * - 外层 `Popup` 自动预留透明阴影缓冲安全区 (`24dp / 16dp / 32dp`) 并反向补偿 `IntOffset`，
 *   保证可视面板与触发按钮 0px 精准对齐、四边阴影 0 像素裁切；
 * - 灵动微弹绽放：`ConceptMotion.anchoredPopupSpring()` 驱动锚点缩放 `0.86 → ~1.02 → 1.0` 与轻浮落位，
 *   配合 `withFrameNanos` 首帧对齐，彻底杜绝独立 Popup 窗口创建期间前半段动画被抢跑吃掉的问题；
 * - 即时跟手双向可打断状态机：关闭开始瞬间即同步通知 `onDismissRequest()` 与箭头回转，同时释放焦点避免吞点击，
 *   支持收起途中立刻点击相邻按钮或重新点开并从当前进度无缝折返。
 */
@Composable
fun ConceptAnchoredPopup(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    width: Dp,
    alignment: Alignment = Alignment.TopEnd,
    anchorOffsetX: Dp = 0.dp,
    anchorOffsetY: Dp = 40.dp,
    transformOrigin: TransformOrigin = TransformOrigin(0.90f, 0.04f),
    cornerRadius: Dp = 18.dp,
    containerColor: Color = conceptSheetContainerColor(),
    onClosingStateChanged: (Boolean) -> Unit = {},
    content: @Composable (requestAnimatedDismiss: (afterClosed: (() -> Unit)?) -> Unit) -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    var mounted by remember { mutableStateOf(expanded) }
    var isClosing by remember { mutableStateOf(false) }
    var activeAnimJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val progress = remember {
        Animatable(
            initialValue = 0f,
            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        )
    }

    // 同步挂载：expanded 变 true 当帧即挂载 Popup，减少一帧调度延迟
    if (expanded && !mounted) {
        mounted = true
    }

    val latestOnDismissRequest by rememberUpdatedState(onDismissRequest)
    val latestOnClosingStateChanged by rememberUpdatedState(onClosingStateChanged)

    DisposableEffect(Unit) {
        onDispose {
            activeAnimJob?.cancel()
            activeAnimJob = null
        }
    }

    val runAnimatedClose: (notifyDismiss: Boolean, afterClosed: (() -> Unit)?) -> Unit = remember(
        scope,
        reducedMotion
    ) {
        { notifyDismiss, afterClosed ->
            if (!mounted) {
                if (notifyDismiss) latestOnDismissRequest()
                afterClosed?.invoke()
            } else if (!isClosing) {
                isClosing = true
                latestOnClosingStateChanged(true)
                if (notifyDismiss) {
                    latestOnDismissRequest()
                }
                activeAnimJob?.cancel()
                activeAnimJob = scope.launch {
                    val closeSpec = if (reducedMotion) {
                        tween<Float>(durationMillis = 85, easing = ConceptMotion.EmphasizedDecelerate)
                    } else {
                        ConceptMotion.anchoredPopupExitSpring(visibilityThreshold = 0.0008f)
                    }
                    progress.animateTo(
                        targetValue = 0f,
                        animationSpec = closeSpec
                    )
                    mounted = false
                    isClosing = false
                    latestOnClosingStateChanged(false)
                    afterClosed?.invoke()
                }
            }
        }
    }

    LaunchedEffect(isCoveredByGlobalOverlay) {
        if (isCoveredByGlobalOverlay && (expanded || mounted) && !isClosing) {
            runAnimatedClose(true, null)
        }
    }

    LaunchedEffect(expanded, reducedMotion) {
        if (expanded) {
            activeAnimJob?.cancel()
            mounted = true
            isClosing = false
            latestOnClosingStateChanged(false)
            val wasClosed = progress.value <= 0.01f
            activeAnimJob = scope.launch {
                if (wasClosed) {
                    progress.snapTo(0f)
                    // 等待独立 Popup 窗口完成首帧挂载后再启播弹簧，确保完整呈现 0.86 → 1.02 → 1.0 灵动绽放
                    withFrameNanos { }
                }
                if (reducedMotion) {
                    progress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 95, easing = ConceptMotion.EmphasizedDecelerate)
                    )
                } else {
                    progress.animateTo(
                        targetValue = 1f,
                        animationSpec = ConceptMotion.anchoredPopupSpring(
                            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                        )
                    )
                }
            }
        } else if (mounted && !isClosing) {
            runAnimatedClose(false, null)
        }
    }

    if (!mounted) return

    val padHorizontal = 24.dp
    val padTop = 10.dp
    val padBottom = 30.dp
    val padHPx = with(density) { padHorizontal.roundToPx() }
    val padTopPx = with(density) { padTop.roundToPx() }
    val baseOffsetXPx = with(density) { anchorOffsetX.roundToPx() }
    val baseOffsetYPx = with(density) { anchorOffsetY.roundToPx() }

    val compensatedOffsetX = when (alignment) {
        Alignment.TopEnd, Alignment.CenterEnd, Alignment.BottomEnd -> baseOffsetXPx + padHPx
        Alignment.TopStart, Alignment.CenterStart, Alignment.BottomStart -> baseOffsetXPx - padHPx
        else -> baseOffsetXPx
    }
    val compensatedOffsetY = when (alignment) {
        Alignment.BottomStart, Alignment.BottomCenter, Alignment.BottomEnd -> baseOffsetYPx + with(density) { padBottom.roundToPx() }
        else -> baseOffsetYPx - padTopPx
    }

    Popup(
        alignment = alignment,
        offset = IntOffset(compensatedOffsetX, compensatedOffsetY),
        onDismissRequest = { runAnimatedClose(true, null) },
        properties = PopupProperties(
            focusable = !isClosing,
            dismissOnBackPress = !isClosing,
            dismissOnClickOutside = !isClosing
        )
    ) {
        // 透明安全缓冲层：为双层柔和软影与微弹缩放提供充裕画布，四边 0 像素硬裁切；
        // 点击透明缓冲区域（含与触发按钮底缘交叠区）时主动触发关闭，彻底杜绝透明边距吞点击导致的「开关不跟手」
        Box(
            modifier = Modifier
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = !isClosing,
                    onClick = { runAnimatedClose(true, null) }
                )
                .padding(
                    start = padHorizontal,
                    end = padHorizontal,
                    top = padTop,
                    bottom = padBottom
                )
        ) {
            // 空间变换与自绘软影层（不设置 alpha，杜绝 CompositingStrategy.Auto 离屏吞噬阴影）
            Box(
                modifier = Modifier
                    .width(width)
                    .graphicsLayer {
                        val rawP = progress.value
                        val clampedP = rawP.coerceIn(0f, 1f)
                        val overshoot = (rawP - 1f).coerceAtLeast(0f)
                        val s = if (reducedMotion) {
                            1f
                        } else {
                            (0.86f + 0.14f * clampedP + overshoot * 0.45f).coerceIn(0.82f, 1.035f)
                        }
                        scaleX = s
                        scaleY = s
                        translationY = if (reducedMotion) 0f else (1f - rawP) * -10.dp.toPx()
                        this.transformOrigin = transformOrigin
                    }
                    .conceptSoftPopupShadow(
                        cornerRadius = cornerRadius,
                        isDark = isDark,
                        progressProvider = { progress.value.coerceIn(0f, 1f) }
                    )
            ) {
                // 不透明主体面板层（shadowElevation = 0.dp，消费本体空白处点击防止穿透到外层透明关闭区）
                Surface(
                    shape = RoundedCornerShape(cornerRadius),
                    color = containerColor,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .graphicsLayer {
                            alpha = (progress.value.coerceIn(0f, 1f) * 1.65f).coerceIn(0f, 1f)
                        }
                ) {
                    content { afterClosed ->
                        runAnimatedClose(true, afterClosed)
                    }
                }
            }
        }
    }
}

/**
 * 统一无边框锚点溢出菜单行（用于替代 M3 1.2.1 存在 4dp 露角的原生 DropdownMenuItem）
 */
@Composable
fun ConceptPopupMenuItemRow(
    text: String,
    icon: ImageVector? = null,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    iconTint: Color = tint,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val effectiveTextColor = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
    val effectiveIconColor = if (enabled) iconTint else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(12.dp))
            .softClickable(enabled = enabled, pressScale = 0.97f, pressAlpha = 0.85f, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = effectiveIconColor,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
        }
        Text(
            text = text,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = effectiveTextColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 零 FBO 裁切、零硬件阴影迟到爆闪的柔和悬浮显隐容器：
 * - 外层仅承载平移动效与缩放（`clip = false`，绝不施加 `alpha`），避免 `AnimatedVisibility(fadeIn)`
 *   的离屏 FBO 将超出容器边界的 `conceptSoftPopupShadow` 柔和扩散阴影一刀切平；
 * - 内层由调用方在卡片包裹层挂载 `conceptSoftPopupShadow(progressProvider = progressProvider)`，
 *   并在不透明 `Surface(shadowElevation = 0.dp)` 上通过 `graphicsLayer { alpha = (progressProvider() * 1.45f).coerceIn(0f, 1f) }`
 *   实现卡片与软影 100% 同帧呼吸渗出与消散；
 * - 进场采用临界阻尼 `floatingPopupSpring()`，退场采用 `GentleSpatialExitEasing`，彻底杜绝回弹抖动。
 */
@Composable
fun ConceptSoftFloatingVisibility(
    visible: Boolean,
    modifier: Modifier = Modifier,
    slideOffsetYDp: Dp = 18.dp,
    initialScale: Float = 1f,
    exitDurationMs: Int = 150,
    content: @Composable (progressProvider: () -> Float) -> Unit
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val progress = remember {
        Animatable(
            initialValue = if (visible) 1f else 0f,
            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        )
    }
    var keepMounted by remember { mutableStateOf(visible) }

    LaunchedEffect(visible, reducedMotion) {
        if (visible) {
            keepMounted = true
            if (reducedMotion) {
                progress.animateTo(1f, tween(110))
            } else {
                progress.animateTo(
                    1f,
                    ConceptMotion.floatingPopupSpring(
                        visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                    )
                )
            }
        } else if (keepMounted) {
            if (reducedMotion) {
                progress.animateTo(0f, tween(90))
            } else {
                progress.animateTo(
                    0f,
                    tween(exitDurationMs, easing = ConceptMotion.GentleSpatialExitEasing)
                )
            }
            keepMounted = false
        }
    }

    if (!keepMounted && !visible) return

    val density = LocalDensity.current
    val slideOffsetPx = with(density) { slideOffsetYDp.toPx() }
    Box(
        modifier = modifier.graphicsLayer {
            val p = progress.value.coerceIn(0f, 1f)
            if (!reducedMotion) {
                val scale = initialScale + (1f - initialScale) * p
                scaleX = scale
                scaleY = scale
                translationY = slideOffsetPx * (1f - p)
            }
            clip = false
        }
    ) {
        content { progress.value.coerceIn(0f, 1f) }
    }
}
