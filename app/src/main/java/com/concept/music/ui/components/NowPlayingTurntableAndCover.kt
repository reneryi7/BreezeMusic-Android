package com.concept.music.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import coil.compose.AsyncImage
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.VipGold
import androidx.compose.ui.graphics.lerp
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.pow

internal const val VINYL_STAGE_BASE_WIDTH_DP = 356f
internal const val VINYL_STAGE_BASE_HEIGHT_DP = 376f
internal const val VINYL_DISC_BASE_DIAMETER_DP = 304f
internal const val VINYL_COVER_RATIO = 0.56f

// Technics SL-1200 正超距几何顺应映射（以黑胶半径 R = 1.0f 归一化）
internal const val TONEARM_PIVOT_REL_X = 0.84f
internal const val TONEARM_PIVOT_REL_Y = -1.06f
internal const val TONEARM_EFFECTIVE_LEN_REL = 1.448f
internal const val TONEARM_HEADSHELL_OFFSET_DEG = 22.8f
internal const val TONEARM_PAUSED_RADIUS_REL = 1.155f
internal const val TONEARM_PLAY_OUTER_RADIUS_REL = 0.89f
internal const val TONEARM_PLAY_INNER_RADIUS_REL = 0.68f

/**
 * 基于余弦定理精确反算唱臂旋转角（相对竖直向下 +Y 轴顺时针为正）：
 * - 保证播放全过程唱针尖 100% 落在 [0.68R, 0.89R] 黑色调制沟槽带内，与 0.56R 中心专辑封面保持 ≥ 0.12R 安全余量；
 * - 配合 22.8° 唱头内偏角与正超距 (+0.0955R)，实现全轨 < ±1.5° 切线误差；
 * - 暂停态退至 1.19R（唱片外缘外侧 0.19R），稳停于外侧驻停托架。
 */
internal fun computeMasterTonearmAngleDeg(
    isPlaying: Boolean,
    progress: Float = 0.32f
): Float {
    val d = hypot(TONEARM_PIVOT_REL_X.toDouble(), TONEARM_PIVOT_REL_Y.toDouble()).toFloat()
    val l = TONEARM_EFFECTIVE_LEN_REL
    val r = if (isPlaying) {
        val p = progress.coerceIn(0f, 1f)
        TONEARM_PLAY_OUTER_RADIUS_REL + (TONEARM_PLAY_INNER_RADIUS_REL - TONEARM_PLAY_OUTER_RADIUS_REL) * p
    } else {
        TONEARM_PAUSED_RADIUS_REL
    }
    val cosAlpha = ((d * d + l * l - r * r) / (2f * d * l)).coerceIn(-1f, 1f)
    val alphaDeg = (acos(cosAlpha.toDouble()) * (180.0 / PI)).toFloat()
    val thetaPivotToCenterDeg = (atan2((-TONEARM_PIVOT_REL_Y).toDouble(), (-TONEARM_PIVOT_REL_X).toDouble()) * (180.0 / PI)).toFloat()
    val armAngleFromPlusX = thetaPivotToCenterDeg - alphaDeg
    return armAngleFromPlusX - 90f
}

private val bakedVinylDiscLock = Any()
@Volatile
private var bakedVinylDiscTexture: ImageBitmap? = null

/**
 * 离屏预烘焙高分辨率（768×768）旋转黑胶本体纹理（全局单次烘焙复用，播放期每帧 0 分配）：
 * - 仅烘焙随盘旋转的物理材质（冷黑曜石石墨基底、外缘倒角唇边、导入纹、60 道非均匀调制微沟槽、
 *   3 道曲间静音平滑环带、内圈光滑死蜡区、压纸标深凹台阶及极微弱确定性表面微纹）；
 * - 各向异性“蝴蝶结”光学反光、外缘菲涅尔高光与中心金属主轴高光全部留在 L2 静止光照层，绝不随盘转动！
 */
/**
 * 后台线程预热 768×768 旋转黑胶盘面纹理，消除首次点开全屏播放页时主线程同步绘制 140+ 沟槽圆环的掉帧毛刺。
 */
internal fun prewarmMasterVinylDiscTexture() {
    getOrBakeVinylDiscTexture()
}

private fun getOrBakeVinylDiscTexture(): ImageBitmap {
    bakedVinylDiscTexture?.let { return it }
    synchronized(bakedVinylDiscLock) {
        bakedVinylDiscTexture?.let { return it }
        val texSize = 768
        val bitmap = android.graphics.Bitmap.createBitmap(texSize, texSize, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val cx = texSize / 2f
        val cy = texSize / 2f
        val radius = texSize / 2f
        val pxScale = texSize / VINYL_DISC_BASE_DIAMETER_DP

        // 1. 冷黑曜石/石墨 PVC 径向底盘（严禁死纯黑 #000000，保留暗部微反差与盘面层次）
        val fillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.DITHER_FLAG)
        fillPaint.shader = android.graphics.RadialGradient(
            cx,
            cy,
            radius,
            intArrayOf(
                0xFF0D0F15.toInt(), // 内圈死蜡区更深更光滑
                0xFF0E1016.toInt(),
                0xFF151820.toInt(), // 主音轨区微泛冷石墨灰
                0xFF181C25.toInt(),
                0xFF13161E.toInt(),
                0xFF0B0D12.toInt()  // 最外缘压边收暗
            ),
            floatArrayOf(0.54f, 0.625f, 0.66f, 0.82f, 0.96f, 1.00f),
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, fillPaint)

        // 2. 确定性极淡压片微纹起伏（3% 以下微弱有机差异，随盘转过静止高光时呈现真实的丝滑转动感）
        val organicPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        organicPaint.shader = android.graphics.SweepGradient(
            cx,
            cy,
            intArrayOf(
                0x05DCE6F8, 0x00000000, 0x0604060A, 0x04DCE6F8,
                0x00000000, 0x0504060A, 0x04DCE6F8, 0x05DCE6F8
            ),
            floatArrayOf(0.00f, 0.14f, 0.29f, 0.44f, 0.60f, 0.76f, 0.90f, 1.00f)
        )
        canvas.drawCircle(cx, cy, radius * 0.985f, organicPaint)

        val groovePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
        }

        // 3. 外缘倒角唇边与导入区（0.962R ~ 0.996R）
        groovePaint.color = Color(0xFF040508).copy(alpha = 0.65f).toArgb()
        groovePaint.strokeWidth = 1.6f * pxScale
        canvas.drawCircle(cx, cy, radius * 0.986f, groovePaint)

        groovePaint.color = Color(0xFFDCE6F8).copy(alpha = 0.085f).toArgb()
        groovePaint.strokeWidth = 0.85f * pxScale
        canvas.drawCircle(cx, cy, radius * 0.980f, groovePaint)

        // 稀疏导入纹（Lead-in）
        listOf(0.974f, 0.968f).forEach { frac ->
            groovePaint.color = Color(0xFFDCE5F5).copy(alpha = 0.045f).toArgb()
            groovePaint.strokeWidth = 0.55f * pxScale
            canvas.drawCircle(cx, cy, radius * frac, groovePaint)
        }

        // 4. 调制主音轨区（0.638R ~ 0.960R）：60 道明暗双线交替微沟槽 + 3 条光滑曲间静音间隔带
        val trackGapCenters = floatArrayOf(0.878f, 0.782f, 0.696f)
        val trackGapHalfWidth = 0.0095f
        val grooveCount = 60
        val innerTrackR = 0.638f
        val outerTrackR = 0.960f
        for (i in 0..grooveCount) {
            val t = i.toFloat() / grooveCount.toFloat()
            val frac = innerTrackR + (outerTrackR - innerTrackR) * t
            val inTrackGap = trackGapCenters.any { kotlin.math.abs(frac - it) < trackGapHalfWidth }
            if (inTrackGap) continue

            // 确定性伪随机调制，模拟真实唱片不同乐段强弱动态（大动态鼓点槽宽、抒情段槽细）
            val mod = sin(i * 1.73 + 0.4).toFloat() * 0.5f + 0.5f
            val rPx = radius * frac

            // 暗槽谷底线
            groovePaint.color = Color(0xFF040508).copy(alpha = 0.22f + 0.16f * mod).toArgb()
            groovePaint.strokeWidth = (0.58f + 0.30f * mod) * pxScale
            canvas.drawCircle(cx, cy, rPx, groovePaint)

            // 亮槽脊线（外偏半像素形成立体 V 形微槽折射）
            groovePaint.color = Color(0xFFDCE5F5).copy(alpha = 0.034f + 0.052f * mod).toArgb()
            groovePaint.strokeWidth = (0.44f + 0.24f * mod) * pxScale
            canvas.drawCircle(cx, cy, rPx + 0.45f * pxScale, groovePaint)
        }

        // 绘制 3 条曲间静音平滑带（Track Gaps / Rills）：微暗平滑底 + 极细居中单槽，高级感灵魂细节
        trackGapCenters.forEach { gapFrac ->
            groovePaint.color = Color(0xFF090B10).copy(alpha = 0.58f).toArgb()
            groovePaint.strokeWidth = (radius * trackGapHalfWidth * 1.85f)
            canvas.drawCircle(cx, cy, radius * gapFrac, groovePaint)

            groovePaint.color = Color(0xFFE4ECFA).copy(alpha = 0.065f).toArgb()
            groovePaint.strokeWidth = 0.5f * pxScale
            canvas.drawCircle(cx, cy, radius * (gapFrac + trackGapHalfWidth * 0.85f), groovePaint)

            groovePaint.color = Color(0xFFE4ECFA).copy(alpha = 0.042f).toArgb()
            groovePaint.strokeWidth = 0.45f * pxScale
            canvas.drawCircle(cx, cy, radius * gapFrac, groovePaint)
        }

        // 5. 内圈光滑死蜡 / 导出纹区（Dead Wax / Lead-out：0.578R ~ 0.635R）
        groovePaint.color = Color(0xFF0B0D12).copy(alpha = 0.72f).toArgb()
        groovePaint.strokeWidth = radius * (0.634f - 0.578f)
        canvas.drawCircle(cx, cy, radius * 0.606f, groovePaint)

        // 死蜡外边界过渡线 + 2 道稀疏导出纹 + 锁定终结圈
        groovePaint.color = Color(0xFFDCE6F8).copy(alpha = 0.075f).toArgb()
        groovePaint.strokeWidth = 0.65f * pxScale
        canvas.drawCircle(cx, cy, radius * 0.634f, groovePaint)

        listOf(0.614f, 0.596f).forEach { frac ->
            groovePaint.color = Color(0xFFDCE5F5).copy(alpha = 0.036f).toArgb()
            groovePaint.strokeWidth = 0.48f * pxScale
            canvas.drawCircle(cx, cy, radius * frac, groovePaint)
        }

        // 6. 中心纸质标签压接凸脊与深凹咬合阶梯（0.558R ~ 0.578R，摒弃廉价彩边圆圈）
        groovePaint.color = Color(0xFF040507).copy(alpha = 0.90f).toArgb()
        groovePaint.strokeWidth = 3.0f * pxScale
        canvas.drawCircle(cx, cy, radius * 0.568f, groovePaint)

        groovePaint.color = Color(0xFFE2E9F6).copy(alpha = 0.13f).toArgb()
        groovePaint.strokeWidth = 0.85f * pxScale
        canvas.drawCircle(cx, cy, radius * 0.578f, groovePaint)

        groovePaint.color = Color(0xFFE2E9F6).copy(alpha = 0.08f).toArgb()
        groovePaint.strokeWidth = 0.7f * pxScale
        canvas.drawCircle(cx, cy, radius * 0.560f, groovePaint)

        val finalBitmap = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            android.os.Build.VERSION.SDK_INT < 34
        ) {
            runCatching { bitmap.copy(android.graphics.Bitmap.Config.HARDWARE, false) }
                .getOrNull()
                ?.also { bitmap.recycle() }
                ?: bitmap
        } else {
            bitmap
        }
        val img = finalBitmap.asImageBitmap()
        bakedVinylDiscTexture = img
        return img
    }
}

@Composable
internal fun MasterVinylTurntableView(
    coverUrl: String,
    isPlaying: Boolean,
    accentColor: Color,
    rotationProvider: () -> Float,
    scale: Float = 1f,
    progressProvider: () -> Float = { 0.32f },
    alignDiscToCenter: Boolean = false,
    discDragXProvider: () -> Float = { 0f },
    discAlphaProvider: () -> Float = { 1f },
    tonearmForceLifted: Boolean = false
) {
    val s = scale.coerceIn(0.45f, 1.60f)
    // 硅油液压阻尼唱臂动画（Hydraulic Cueing Tonearm）：
    // - 使用 engageState ∈ [0f, 1f] 驱动落针/抬针，实际播放角度在 Draw 阶段结合实时进度 progressProvider() 零重组计算；
    // - 当处于切歌滑动/换碟态（tonearmForceLifted = true）时，唱臂以干脆的 260ms 防御性抬针动作迅捷离盘避让，
    //   滑动过程中云台底座与唱臂绝对静止不动，仅下方黑胶盘体横向抽离滑切，松手落位后再以液压阻尼平稳落针；
    // - 暂停态平滑退至唱片外缘外侧 1.155R 停泊托架，播放态沉稳落入黑胶调制沟槽带 [0.68R, 0.89R]。
    val hydraulicPlayEasing = remember { CubicBezierEasing(0.20f, 0.88f, 0.24f, 1.0f) }
    val hydraulicPauseEasing = remember { CubicBezierEasing(0.40f, 0.04f, 0.22f, 1.0f) }
    val effectiveTonearmEngaged = isPlaying && !tonearmForceLifted
    val engageProgressState = animateFloatAsState(
        targetValue = if (effectiveTonearmEngaged) 1f else 0f,
        animationSpec = when {
            effectiveTonearmEngaged -> tween(durationMillis = 640, easing = hydraulicPlayEasing)
            tonearmForceLifted -> tween(durationMillis = 260, easing = FastOutSlowInEasing)
            else -> tween(durationMillis = 1040, easing = hydraulicPauseEasing)
        },
        label = "masterTonearmEngage"
    )
    // 抬臂高度状态（0f = 落针贴轨，1f = 抬针离盘）：驱动高度耦合动态投影与针尖接触闭塞影
    val stylusLiftState = animateFloatAsState(
        targetValue = if (effectiveTonearmEngaged) 0f else 1f,
        animationSpec = when {
            effectiveTonearmEngaged -> tween(durationMillis = 480, easing = FastOutSlowInEasing)
            tonearmForceLifted -> tween(durationMillis = 220, easing = FastOutSlowInEasing)
            else -> tween(durationMillis = 560, easing = FastOutSlowInEasing)
        },
        label = "masterStylusLift"
    )

    val stageW = (VINYL_STAGE_BASE_WIDTH_DP * s).dp
    val stageH = (VINYL_STAGE_BASE_HEIGHT_DP * s).dp
    val discDiameter = (VINYL_DISC_BASE_DIAMETER_DP * s).dp
    val discCenterOffsetX = ((169f - VINYL_STAGE_BASE_WIDTH_DP * 0.5f) * s).dp
    val discCenterOffsetY = ((210f - VINYL_STAGE_BASE_HEIGHT_DP * 0.5f) * s).dp
    val coverDiameter = (VINYL_DISC_BASE_DIAMETER_DP * VINYL_COVER_RATIO * s).dp
    // 当 alignDiscToCenter = true 时，整座唱盘以零占位微调抵消 (-9, +22)dp 偏置，
    // 使黑胶唱片圆心与同舞台圆角方形封面中心 100% 像素级重合（横竖屏与律动光晕完全同轴）
    val stageAlignOffsetX = if (alignDiscToCenter) -discCenterOffsetX else 0.dp
    val stageAlignOffsetY = if (alignDiscToCenter) -discCenterOffsetY else 0.dp
    val latestAccentColorState = rememberUpdatedState(accentColor)

    Box(
        modifier = Modifier
            .size(width = stageW, height = stageH)
            .offset(x = stageAlignOffsetX, y = stageAlignOffsetY)
            .graphicsLayer { clip = false },
        contentAlignment = Alignment.Center
    ) {
        // ==================== L0：静止底座背光（独立 drawBehind 随动）、双层悬浮投影与极淡烟熏托盘环（静态 drawWithCache 永不随色重建） ====================
        Spacer(
            modifier = Modifier
                .offset(x = discCenterOffsetX, y = discCenterOffsetY)
                .size((VINYL_DISC_BASE_DIAMETER_DP * 1.18f * s).dp)
                .drawBehind {
                    val unitPx = s.dp.toPx()
                    val centerPt = Offset(size.width * 0.5f, size.height * 0.5f)
                    val discR = (VINYL_DISC_BASE_DIAMETER_DP * 0.5f) * unitPx
                    val haloR = (discR * 1.18f).coerceAtLeast(1f)
                    val liveAccent = latestAccentColorState.value
                    // 1. 柔和专辑氛围背光（Draw-Phase 独立绘制，与下方静态阴影/托盘缓存彻底解耦）
                    drawCircle(
                        brush = Brush.radialGradient(
                            colorStops = arrayOf(
                                0.00f to liveAccent.copy(alpha = 0.22f),
                                0.74f to liveAccent.copy(alpha = 0.10f),
                                0.90f to Color.Black.copy(alpha = 0.28f),
                                1.00f to Color.Transparent
                            ),
                            center = centerPt,
                            radius = haloR
                        ),
                        radius = haloR,
                        center = centerPt
                    )
                }
                .drawWithCache {
                    val unitPx = s.dp.toPx()
                    val centerPt = Offset(size.width * 0.5f, size.height * 0.5f)
                    val discR = (VINYL_DISC_BASE_DIAMETER_DP * 0.5f) * unitPx
                    val platterR = discR * 1.022f

                    // 2. 偏右下定向悬浮深影（与左上主光源严格反向；与 accentColor 无关，切歌永不重建）
                    val dropShadowCenter = Offset(centerPt.x + 4f * unitPx, centerPt.y + 11f * unitPx)
                    val dropShadowBrush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.00f to Color(0xFF040508).copy(alpha = 0.74f),
                            0.78f to Color(0xFF040508).copy(alpha = 0.48f),
                            0.94f to Color(0xFF040508).copy(alpha = 0.14f),
                            1.00f to Color.Transparent
                        ),
                        center = dropShadowCenter,
                        radius = (discR * 1.11f).coerceAtLeast(1f)
                    )
                    // 3. 精工暗阳极铝托盘底缘（1.022R，紧致收边不发浑；与 accentColor 无关，切歌永不重建）
                    val platterFill = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.93f to Color(0xFF090B10).copy(alpha = 0.78f),
                            0.985f to Color(0xFF1A1E28).copy(alpha = 0.72f),
                            1.00f to Color(0xFF0D1016).copy(alpha = 0.60f)
                        ),
                        center = centerPt,
                        radius = platterR.coerceAtLeast(1f)
                    )
                    val platterRimBrush = Brush.sweepGradient(
                        colorStops = arrayOf(
                            0.00f to Color.White.copy(alpha = 0.06f),
                            0.16f to Color.Black.copy(alpha = 0.48f),
                            0.45f to Color.White.copy(alpha = 0.08f),
                            0.625f to Color(0xFFEAF1FC).copy(alpha = 0.26f), // 左上 225° 托盘金属倒角受光
                            0.82f to Color.White.copy(alpha = 0.09f),
                            1.00f to Color.White.copy(alpha = 0.06f)
                        ),
                        center = centerPt
                    )
                    val platterRimStroke = Stroke(width = 1.0f * unitPx)

                    onDrawBehind {
                        drawCircle(brush = dropShadowBrush, radius = discR * 1.12f, center = dropShadowCenter)
                        drawCircle(brush = platterFill, radius = platterR, center = centerPt)
                        drawCircle(brush = platterRimBrush, radius = platterR, center = centerPt, style = platterRimStroke)
                    }
                }
        )

        // ==================== L1 + L2 独立滑动唱片总成（切歌时仅黑胶盘体与盘面光学反射跟手滑移，底座与唱臂严格固定不动） ====================
        val bakedVinylBitmap = remember { getOrBakeVinylDiscTexture() }
        Box(
            modifier = Modifier
                .offset(x = discCenterOffsetX, y = discCenterOffsetY)
                .size(discDiameter)
                .graphicsLayer {
                    val dx = discDragXProvider()
                    translationX = dx
                    rotationZ = (dx / 56f).coerceIn(-4.5f, 4.5f)
                    val dragScale = (1f - (kotlin.math.abs(dx) / 2800f)).coerceIn(0.95f, 1f)
                    scaleX = dragScale
                    scaleY = dragScale
                    alpha = discAlphaProvider().coerceIn(0f, 1f)
                    clip = false
                },
            contentAlignment = Alignment.Center
        ) {
        // ==================== L1：随盘匀速旋转的黑胶实体与中心纸质专辑标签 ====================
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { rotationZ = rotationProvider() },
            contentAlignment = Alignment.Center
        ) {
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val dstSize = IntSize(
                            size.width.roundToInt().coerceAtLeast(1),
                            size.height.roundToInt().coerceAtLeast(1)
                        )
                        onDrawBehind {
                            if (size.minDimension <= 2f) return@onDrawBehind
                            drawImage(
                                image = bakedVinylBitmap,
                                dstSize = dstSize,
                                filterQuality = FilterQuality.Medium
                            )
                        }
                    }
            )

            // 中心纸质唱片标签（占盘径 56%，哑光纸标压入凹槽 + 热压微凸内环）
            Box(
                modifier = Modifier
                    .size(coverDiameter)
                    .clip(CircleShape)
                    .background(Color(0xFF161922)),
                contentAlignment = Alignment.Center
            ) {
                Crossfade(
                    targetState = coverUrl,
                    animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
                    label = "vinylCoverArtworkCrossfade"
                ) { activeCoverUrl ->
                    val turntableCoverModel = rememberOptimizedAsyncImageModel(
                        rawUrl = activeCoverUrl,
                        sizePx = 640,
                        targetCdnSize = "480"
                    )
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        if (turntableCoverModel != null) {
                            AsyncImage(
                                model = turntableCoverModel,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.42f),
                                modifier = Modifier.size((54f * s).dp)
                            )
                        }
                    }
                }

                // 纸质标签外缘内收咬合暗角 + 内侧热压浮雕凸环（随盘旋转的物理纸标细节）
                Spacer(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithCache {
                            val unitPx = s.dp.toPx()
                            val labelR = size.minDimension * 0.5f
                            val centerPt = Offset(size.width * 0.5f, size.height * 0.5f)
                            val edgeVignette = Brush.radialGradient(
                                colorStops = arrayOf(
                                    0.86f to Color.Transparent,
                                    0.97f to Color.Black.copy(alpha = 0.22f),
                                    1.00f to Color.Black.copy(alpha = 0.52f)
                                ),
                                center = centerPt,
                                radius = labelR.coerceAtLeast(1f)
                            )
                            val pressedRidgeR = labelR * 0.46f
                            val ridgeStroke = Stroke(width = 0.85f * unitPx)
                            onDrawBehind {
                                drawCircle(brush = edgeVignette, radius = labelR, center = centerPt)
                                drawCircle(
                                    color = Color.White.copy(alpha = 0.13f),
                                    radius = pressedRidgeR,
                                    center = Offset(centerPt.x - 0.5f * unitPx, centerPt.y - 0.5f * unitPx),
                                    style = ridgeStroke
                                )
                                drawCircle(
                                    color = Color.Black.copy(alpha = 0.24f),
                                    radius = pressedRidgeR,
                                    center = Offset(centerPt.x + 0.5f * unitPx, centerPt.y + 0.5f * unitPx),
                                    style = ridgeStroke
                                )
                            }
                        }
                )
            }
        }

        // ==================== L2：静止光学反射层（蝴蝶结各向异性高光 + 菲涅尔倒角边 + 金属中心主轴） ====================
        // 严格静止不随唱片旋转，但位于滑动唱片总成内部以跟随盘体水平滑移（避免唱片滑出后光斑悬空穿帮）；
        // 采用环形 Stroke 将蝴蝶结反光严格限定在黑胶沟槽环带（0.562R..0.992R），
        // 既实现 0 Offscreen FBO 开销，又完全保护中心哑光专辑封面的清晰度与通透感！
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val unitPx = s.dp.toPx()
                    val centerPt = Offset(size.width * 0.5f, size.height * 0.5f)
                    val outerR = size.minDimension * 0.5f
                    val innerGrooveR = outerR * (VINYL_COVER_RATIO + 0.004f)
                    val outerGrooveR = outerR * 0.993f
                    val grooveMidR = (innerGrooveR + outerGrooveR) * 0.5f
                    val grooveRingStroke = Stroke(width = (outerGrooveR - innerGrooveR).coerceAtLeast(1f))

                    val ambientTint = lerp(Color(0xFFD8E4F8), accentColor, 0.42f)

                    // 1. 宽叶各向异性双锥“蝴蝶结”高光（主叶 38° / 218° 冷银白 + 辅叶 128° / 308° 极淡专辑氛围染）
                    val broadAnisotropicBrush = Brush.sweepGradient(
                        colorStops = arrayOf(
                            0.000f to Color.Transparent,
                            0.062f to Color(0xFFDCE6F8).copy(alpha = 0.045f),
                            0.106f to Color(0xFFECF3FC).copy(alpha = 0.175f), // 38° 右下对称主叶
                            0.148f to Color(0xFFDCE6F8).copy(alpha = 0.045f),
                            0.225f to Color.Transparent,
                            0.355f to ambientTint.copy(alpha = 0.065f),       // 128° 次级氛围反光辅叶
                            0.480f to Color.Transparent,
                            0.560f to Color(0xFFDCE6F8).copy(alpha = 0.055f),
                            0.606f to Color(0xFFF2F7FF).copy(alpha = 0.215f), // 218° 左上主受光叶（略亮更真实）
                            0.650f to Color(0xFFDCE6F8).copy(alpha = 0.055f),
                            0.730f to Color.Transparent,
                            0.855f to ambientTint.copy(alpha = 0.075f),       // 308° 次级氛围反光辅叶
                            1.000f to Color.Transparent
                        ),
                        center = centerPt
                    )

                    // 2. 窄核心 GGX 锐利高光尖峰（±6.5° 叠加，强化黑胶微槽丝绸光泽立体感）
                    val coreSpecularBrush = Brush.sweepGradient(
                        colorStops = arrayOf(
                            0.000f to Color.Transparent,
                            0.088f to Color.Transparent,
                            0.106f to Color(0xFFF6FAFF).copy(alpha = 0.085f),
                            0.124f to Color.Transparent,
                            0.588f to Color.Transparent,
                            0.606f to Color(0xFFFFFFFF).copy(alpha = 0.115f),
                            0.624f to Color.Transparent,
                            1.000f to Color.Transparent
                        ),
                        center = centerPt
                    )

                    // 3. 外缘倒角菲涅尔捕光弧（左上 225° 清晰银白轮廓，暗色背景下黑胶边界如切割黑曜石般锐利）
                    val rimFresnelBrush = Brush.sweepGradient(
                        colorStops = arrayOf(
                            0.000f to Color.White.copy(alpha = 0.07f),
                            0.125f to Color.Black.copy(alpha = 0.45f),
                            0.380f to Color.White.copy(alpha = 0.08f),
                            0.615f to Color(0xFFF2F7FF).copy(alpha = 0.30f),
                            0.780f to Color.White.copy(alpha = 0.10f),
                            1.000f to Color.White.copy(alpha = 0.07f)
                        ),
                        center = centerPt
                    )
                    val rimStroke = Stroke(width = 1.4f * unitPx)

                    // 4. 中心哑光纸标极柔和顶光漫反射（不喧宾夺主，自然衔接统一光照方向）
                    val labelSoftLight = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.065f),
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.09f)
                        ),
                        start = Offset(centerPt.x - innerGrooveR, centerPt.y - innerGrooveR),
                        end = Offset(centerPt.x + innerGrooveR, centerPt.y + innerGrooveR)
                    )

                    // 5. 静止抛光金属中心主轴（Spindle Pin）与固定定向微影
                    val collarOuterR = outerR * 0.068f
                    val holeDarkR = outerR * 0.048f
                    val pinR = outerR * 0.031f
                    val spindlePinBrush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.00f to Color(0xFFFFFFFF),
                            0.32f to Color(0xFFC5CDD9),
                            0.68f to Color(0xFF565E6D),
                            1.00f to Color(0xFF21252D)
                        ),
                        center = Offset(centerPt.x - pinR * 0.32f, centerPt.y - pinR * 0.32f),
                        radius = (pinR * 1.45f).coerceAtLeast(1f)
                    )
                    val spindleShadowCenter = Offset(centerPt.x + 1.5f * unitPx, centerPt.y + 2.0f * unitPx)
                    val spindleShadowBrush = Brush.radialGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.62f), Color.Transparent),
                        center = spindleShadowCenter,
                        radius = (pinR * 1.85f).coerceAtLeast(1f)
                    )
                    val collarRimStroke = Stroke(width = 0.8f * unitPx)

                    onDrawBehind {
                        if (size.minDimension <= 2f) return@onDrawBehind
                        drawCircle(brush = broadAnisotropicBrush, radius = grooveMidR, center = centerPt, style = grooveRingStroke)
                        drawCircle(brush = coreSpecularBrush, radius = grooveMidR, center = centerPt, style = grooveRingStroke)
                        drawCircle(brush = rimFresnelBrush, radius = outerR - rimStroke.width * 0.5f, center = centerPt, style = rimStroke)
                        drawCircle(brush = labelSoftLight, radius = outerR * VINYL_COVER_RATIO, center = centerPt)

                        // 金属主轴孔倒角 + 抛光主轴销 + 固定微投影
                        drawCircle(color = Color(0xCC0A0D13), radius = collarOuterR, center = centerPt)
                        drawCircle(color = Color.White.copy(alpha = 0.14f), radius = collarOuterR, center = centerPt, style = collarRimStroke)
                        drawCircle(color = Color(0xFF06080C), radius = holeDarkR, center = centerPt)
                        drawCircle(brush = spindleShadowBrush, radius = pinR * 1.85f, center = spindleShadowCenter)
                        drawCircle(brush = spindlePinBrush, radius = pinR, center = centerPt)
                    }
                }
        )
        } // end sliding vinyl disc + static gloss assembly

        // ==================== L3 & L4：精密正超距 S 形拉丝钛银唱臂与高度耦合动态投影 ====================
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { }
                .drawWithCache {
                    val unitPx = s.dp.toPx()
                    val discR = (VINYL_DISC_BASE_DIAMETER_DP * 0.5f) * unitPx
                    val discCenter = Offset(169f * unitPx, 210f * unitPx)
                    val pivot = Offset(
                        discCenter.x + TONEARM_PIVOT_REL_X * discR,
                        discCenter.y + TONEARM_PIVOT_REL_Y * discR
                    )
                    val effLen = TONEARM_EFFECTIVE_LEN_REL * discR
                    val pausedAngleDeg = computeMasterTonearmAngleDeg(isPlaying = false)

                    // 计算 22.8° 切线内偏角唱头盖与 S 形臂管无缝衔接点（在未旋转局部坐标系，原点为 pivot，+Y 向下）
                    val offsetRad = TONEARM_HEADSHELL_OFFSET_DEG * (PI / 180.0)
                    val headDirX = (-sin(offsetRad)).toFloat() // 指向左下方（顺时针内偏 22.8°）
                    val headDirY = cos(offsetRad).toFloat()
                    val headshellLen = 0.255f * discR
                    val collarJoint = Offset(
                        pivot.x - headDirX * headshellLen,
                        pivot.y + effLen - headDirY * headshellLen
                    )
                    val stylusTip = Offset(pivot.x, pivot.y + effLen)

                    // 经典 Technics SL-1200 风格 S 形缓曲臂管（终点切线严格等于 headDir，与唱头零折角衔接！）
                    val ctrl1 = Offset(pivot.x + 2.2f * unitPx, pivot.y + effLen * 0.31f)
                    val ctrl2 = Offset(
                        collarJoint.x - headDirX * (effLen * 0.26f),
                        collarJoint.y - headDirY * (effLen * 0.26f)
                    )
                    val sArmPath = Path().apply {
                        moveTo(pivot.x, pivot.y)
                        cubicTo(ctrl1.x, ctrl1.y, ctrl2.x, ctrl2.y, collarJoint.x, collarJoint.y)
                    }
                    // 偏移 -0.95dp 的细锐高光脊路径（塑造 3D 圆柱拉丝钛金属光泽）
                    val ridgeShiftX = -0.95f * unitPx
                    val ridgeShiftY = -0.55f * unitPx
                    val sArmHighlightPath = Path().apply {
                        moveTo(pivot.x + ridgeShiftX, pivot.y + ridgeShiftY)
                        cubicTo(
                            ctrl1.x + ridgeShiftX, ctrl1.y + ridgeShiftY,
                            ctrl2.x + ridgeShiftX, ctrl2.y + ridgeShiftY,
                            collarJoint.x + ridgeShiftX, collarJoint.y + ridgeShiftY
                        )
                    }

                    // 驻停托架中心：严格按三次贝塞尔曲线 B(t) 在 t = 0.54 处求值并绕 pivot 旋转至暂停态角，
                    // 确保暂停时 S 形钛银臂管 100% 严丝合缝落入 U 形托槽正中央！
                    val tRest = 0.54f
                    val omt = 1f - tRest
                    val restCurveX = omt * omt * omt * pivot.x +
                        3f * omt * omt * tRest * ctrl1.x +
                        3f * omt * tRest * tRest * ctrl2.x +
                        tRest * tRest * tRest * collarJoint.x
                    val restCurveY = omt * omt * omt * pivot.y +
                        3f * omt * omt * tRest * ctrl1.y +
                        3f * omt * tRest * tRest * ctrl2.y +
                        tRest * tRest * tRest * collarJoint.y
                    val restSampleLocalX = restCurveX - pivot.x
                    val restSampleLocalY = restCurveY - pivot.y
                    val pausedRad = pausedAngleDeg * (PI / 180.0)
                    val cosP = cos(pausedRad).toFloat()
                    val sinP = sin(pausedRad).toFloat()
                    val cradleCenter = Offset(
                        pivot.x + restSampleLocalX * cosP - restSampleLocalY * sinP,
                        pivot.y + restSampleLocalX * sinP + restSampleLocalY * cosP
                    )

                    // 万向云台底座画刷（3 层同心精密车削金属）
                    val plinthOuterR = 23.5f * unitPx
                    val plinthMidR = 17.5f * unitPx
                    val gimbalWellR = 11.0f * unitPx
                    val plinthShadowBrush = Brush.radialGradient(
                        colors = listOf(Color(0xFF040508).copy(alpha = 0.72f), Color.Transparent),
                        center = Offset(pivot.x + 2.5f * unitPx, pivot.y + 4.5f * unitPx),
                        radius = (plinthOuterR * 1.38f).coerceAtLeast(1f)
                    )
                    val plinthOuterBrush = Brush.radialGradient(
                        colors = listOf(Color(0xFF2B313D), Color(0xFF161922), Color(0xFF0F1218)),
                        center = Offset(pivot.x - 4f * unitPx, pivot.y - 4f * unitPx),
                        radius = (plinthOuterR * 1.2f).coerceAtLeast(1f)
                    )
                    val plinthLatheSweep = Brush.sweepGradient(
                        colorStops = arrayOf(
                            0.00f to Color(0xFF474F5E),
                            0.14f to Color(0xFFB7C0D0),
                            0.28f to Color(0xFF2D3340),
                            0.52f to Color(0xFF3E4554),
                            0.64f to Color(0xFFDDE4F0),
                            0.78f to Color(0xFF2A303C),
                            1.00f to Color(0xFF474F5E)
                        ),
                        center = pivot
                    )
                    val gimbalWellBrush = Brush.radialGradient(
                        colors = listOf(Color(0xFF0D1016), Color(0xFF1F242E)),
                        center = pivot,
                        radius = gimbalWellR.coerceAtLeast(1f)
                    )
                    val pivotCapBrush = Brush.radialGradient(
                        colors = listOf(Color(0xFFF6F9FF), Color(0xFF9EA7B8), Color(0xFF3E4452)),
                        center = Offset(pivot.x - 1.8f * unitPx, pivot.y - 1.8f * unitPx),
                        radius = (7.2f * unitPx).coerceAtLeast(1f)
                    )
                    // 微型防滑力旋钮（Anti-Skate Dial）位于云台右上肩部
                    val antiSkateCenter = Offset(pivot.x + 15.5f * unitPx, pivot.y - 11.5f * unitPx)
                    val antiSkateR = 4.6f * unitPx

                    // 尾部滚花配重锤画刷（横向 5 停点圆柱金属着色）
                    val weightWidth = 15.6f * unitPx
                    val weightHeight = 20.5f * unitPx
                    val weightTopLeft = Offset(pivot.x - weightWidth * 0.5f, pivot.y - 38.5f * unitPx)
                    val weightCylBrush = Brush.horizontalGradient(
                        colorStops = arrayOf(
                            0.00f to Color(0xFF1C2029),
                            0.26f to Color(0xFF565E6E),
                            0.40f to Color(0xFF8C96A8),
                            0.68f to Color(0xFF282D38),
                            1.00f to Color(0xFF181B22)
                        ),
                        startX = weightTopLeft.x,
                        endX = weightTopLeft.x + weightWidth
                    )
                    val stubCylBrush = Brush.horizontalGradient(
                        colors = listOf(Color(0xFF485060), Color(0xFFC5CDD9), Color(0xFF3A404D)),
                        startX = pivot.x - 2.4f * unitPx,
                        endX = pivot.x + 2.4f * unitPx
                    )

                    // 臂管 3 层圆柱拉丝钛银画刷与描边
                    val armShadowContourStroke = Stroke(width = 5.4f * unitPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val armMetalBodyStroke = Stroke(width = 4.1f * unitPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val armSpecularRidgeStroke = Stroke(width = 1.25f * unitPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val armBodyBrush = Brush.linearGradient(
                        colors = listOf(Color(0xFFB5BECE), Color(0xFFE2E8F2), Color(0xFF8F98AA), Color(0xFFD6DEE9)),
                        start = pivot,
                        end = collarJoint
                    )

                    // 唱头盖（在以 collarJoint 为原点、顺时针旋转 22.8° 后的正交局部坐标系中绘制，极度工整精密！）
                    val headshellBodyPath = Path().apply {
                        // 从 SME 锁环下方 y=5.5dp 延伸至 y=34.5dp 的流线斜切梯形唱头壳
                        moveTo(-5.0f * unitPx, 5.5f * unitPx)
                        lineTo(5.0f * unitPx, 5.5f * unitPx)
                        lineTo(6.6f * unitPx, 13.5f * unitPx)
                        lineTo(6.0f * unitPx, 31.5f * unitPx)
                        lineTo(3.8f * unitPx, 35.0f * unitPx)
                        lineTo(-3.8f * unitPx, 35.0f * unitPx)
                        lineTo(-6.0f * unitPx, 31.5f * unitPx)
                        lineTo(-6.6f * unitPx, 13.5f * unitPx)
                        close()
                    }
                    val fingerLiftPath = Path().apply {
                        // 右侧优雅弧形金属指拨柄（Finger Lift Tab）
                        moveTo(5.4f * unitPx, 14.5f * unitPx)
                        cubicTo(
                            11.5f * unitPx, 15.5f * unitPx,
                            15.5f * unitPx, 18.0f * unitPx,
                            16.4f * unitPx, 22.8f * unitPx
                        )
                    }
                    val headshellBrush = Brush.linearGradient(
                        colors = listOf(Color(0xFF353B47), Color(0xFF21262F), Color(0xFF151820)),
                        start = Offset(-6.6f * unitPx, 5.5f * unitPx),
                        end = Offset(6.6f * unitPx, 35.0f * unitPx)
                    )
                    val smeCollarBrush = Brush.horizontalGradient(
                        colorStops = arrayOf(
                            0.00f to Color(0xFF424A58),
                            0.35f to Color(0xFFEBF0F8),
                            0.72f to Color(0xFF6B7485),
                            1.00f to Color(0xFF2C313B)
                        ),
                        startX = -3.8f * unitPx,
                        endX = 3.8f * unitPx
                    )
                    val headshellRimStroke = Stroke(width = 0.85f * unitPx, join = StrokeJoin.Round)
                    val fingerLiftStroke = Stroke(width = 1.65f * unitPx, cap = StrokeCap.Round)
                    val fingerLiftHighlightStroke = Stroke(width = 0.65f * unitPx, cap = StrokeCap.Round)
                    val rimThinStroke = Stroke(width = 0.9f * unitPx)
                    val cradleArcStroke = Stroke(width = 2.0f * unitPx, cap = StrokeCap.Round)
                    val cradleArcTopLeft = Offset(cradleCenter.x - 4.8f * unitPx, cradleCenter.y - 4.8f * unitPx)
                    val cradleArcSize = Size(9.6f * unitPx, 9.6f * unitPx)
                    val knurlStrokeWidth = 0.7f * unitPx

                    var cachedShadowLift = Float.NaN
                    var cachedArmShadowCoreStroke = Stroke(width = 5.6f * unitPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    var cachedArmShadowSoftStroke = Stroke(width = 10.5f * unitPx, cap = StrokeCap.Round, join = StrokeJoin.Round)

                    onDrawBehind {
                        if (size.minDimension <= 2f) return@onDrawBehind
                        val engage = engageProgressState.value
                        val stylusLift = stylusLiftState.value
                        val playAngleDeg = computeMasterTonearmAngleDeg(isPlaying = true, progress = progressProvider())
                        val armAngle = pausedAngleDeg + (playAngleDeg - pausedAngleDeg) * engage

                        // 1. 极简外侧驻停托架（精准承托暂停态臂管正中央，不侵占黑胶边缘）
                        drawCircle(color = Color(0xFF07090E).copy(alpha = 0.72f), radius = 7.4f * unitPx, center = Offset(cradleCenter.x + 1f * unitPx, cradleCenter.y + 1.5f * unitPx))
                        drawCircle(color = Color(0xFF1A1F2A), radius = 6.2f * unitPx, center = cradleCenter)
                        drawCircle(color = Color.White.copy(alpha = 0.14f), radius = 6.2f * unitPx, center = cradleCenter, style = rimThinStroke)
                        drawArc(
                            color = Color(0xFF9EA8BA).copy(alpha = 0.75f),
                            startAngle = 20f,
                            sweepAngle = 140f,
                            useCenter = false,
                            topLeft = cradleArcTopLeft,
                            size = cradleArcSize,
                            style = cradleArcStroke
                        )

                        // 2. 万向云台固定底座（底座不随臂旋转，含防滑力微旋钮）
                        drawCircle(brush = plinthShadowBrush, radius = plinthOuterR * 1.38f, center = Offset(pivot.x + 2.5f * unitPx, pivot.y + 4.5f * unitPx))
                        drawCircle(brush = plinthOuterBrush, radius = plinthOuterR, center = pivot)
                        drawCircle(color = Color.White.copy(alpha = 0.16f), radius = plinthOuterR, center = pivot, style = rimThinStroke)
                        // 微型防滑力旋钮
                        drawCircle(color = Color(0xFF141821), radius = antiSkateR, center = antiSkateCenter)
                        drawCircle(color = Color(0xFFA7B0C0).copy(alpha = 0.45f), radius = antiSkateR, center = antiSkateCenter, style = rimThinStroke)
                        drawLine(
                            color = Color(0xFFE2E8F0).copy(alpha = 0.75f),
                            start = antiSkateCenter,
                            end = Offset(antiSkateCenter.x + antiSkateR * 0.55f, antiSkateCenter.y - antiSkateR * 0.55f),
                            strokeWidth = 0.9f * unitPx,
                            cap = StrokeCap.Round
                        )
                        // 中层车削金属拉丝环 + 内轴承井
                        drawCircle(brush = plinthLatheSweep, radius = plinthMidR, center = pivot)
                        drawCircle(color = Color.Black.copy(alpha = 0.45f), radius = plinthMidR, center = pivot, style = rimThinStroke)
                        drawCircle(brush = gimbalWellBrush, radius = gimbalWellR, center = pivot)

                        // 3. 高度耦合双层羽化动态投射阴影层（阴影偏移向量固定指向右下方，不随旋转翻转方向！）
                        val shadowDx = (2.4f + 5.0f * stylusLift) * unitPx
                        val shadowDy = (4.2f + 7.2f * stylusLift) * unitPx
                        val shadowAlpha = (0.46f - 0.24f * stylusLift).coerceIn(0.16f, 0.50f)
                        if (cachedShadowLift != stylusLift) {
                            cachedShadowLift = stylusLift
                            cachedArmShadowCoreStroke = Stroke(
                                width = (5.4f + 2.2f * stylusLift) * unitPx,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                            cachedArmShadowSoftStroke = Stroke(
                                width = (9.8f + 5.6f * stylusLift) * unitPx,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        }
                        withTransform({
                            translate(left = shadowDx, top = shadowDy)
                            rotate(degrees = armAngle, pivot = pivot)
                        }) {
                            // 外层柔散羽化影 + 内层核心影，抬臂时呈现真实离盘柔焦感
                            drawPath(
                                path = sArmPath,
                                color = Color(0xFF040508).copy(alpha = shadowAlpha * 0.34f),
                                style = cachedArmShadowSoftStroke
                            )
                            drawPath(
                                path = sArmPath,
                                color = Color(0xFF040508).copy(alpha = shadowAlpha * 0.66f),
                                style = cachedArmShadowCoreStroke
                            )
                            withTransform({
                                translate(left = collarJoint.x, top = collarJoint.y)
                                rotate(degrees = TONEARM_HEADSHELL_OFFSET_DEG, pivot = Offset.Zero)
                            }) {
                                drawPath(
                                    path = headshellBodyPath,
                                    color = Color(0xFF040508).copy(alpha = shadowAlpha * 0.85f)
                                )
                            }
                        }

                        // 4. 旋转唱臂实体总成（配重锤 + 3D 圆柱 S 形钛银臂管 + SME 锁环 + 切角唱头盖 + 指拨柄 + 针尖接触影）
                        rotate(degrees = armAngle, pivot = pivot) {
                            // 4a. 落针接触闭塞点影（仅在落针贴轨时出现，牢牢确立针尖压在沟槽上的物理锚点）
                            val contactAlpha = (1f - stylusLift).coerceIn(0f, 1f) * 0.65f
                            if (contactAlpha > 0.02f) {
                                drawCircle(
                                    color = Color(0xFF030406).copy(alpha = contactAlpha),
                                    radius = 3.6f * unitPx,
                                    center = Offset(stylusTip.x + 0.8f * unitPx, stylusTip.y + 1.4f * unitPx)
                                )
                            }

                            // 4b. 尾部短轴与机加工滚花配重锤
                            drawRoundRect(
                                brush = stubCylBrush,
                                topLeft = Offset(pivot.x - 2.3f * unitPx, pivot.y - 42.5f * unitPx),
                                size = Size(4.6f * unitPx, 42.5f * unitPx),
                                cornerRadius = CornerRadius(2.0f * unitPx, 2.0f * unitPx)
                            )
                            drawRoundRect(
                                brush = weightCylBrush,
                                topLeft = weightTopLeft,
                                size = Size(weightWidth, weightHeight),
                                cornerRadius = CornerRadius(2.6f * unitPx, 2.6f * unitPx)
                            )
                            // 配重锤横向滚花细纹 + Dieter Rams 极简刻度环与指示点
                            for (k in 1..4) {
                                val ky = weightTopLeft.y + (weightHeight * 0.16f) * k
                                drawLine(
                                    color = Color.Black.copy(alpha = 0.42f),
                                    start = Offset(weightTopLeft.x + 1.2f * unitPx, ky),
                                    end = Offset(weightTopLeft.x + weightWidth - 1.2f * unitPx, ky),
                                    strokeWidth = knurlStrokeWidth
                                )
                                drawLine(
                                    color = Color.White.copy(alpha = 0.10f),
                                    start = Offset(weightTopLeft.x + 1.2f * unitPx, ky + 0.7f * unitPx),
                                    end = Offset(weightTopLeft.x + weightWidth - 1.2f * unitPx, ky + 0.7f * unitPx),
                                    strokeWidth = knurlStrokeWidth * 0.8f
                                )
                            }
                            // 前端针压刻度环（深色收口 + 极克制暖银刻度点）
                            val ringY = weightTopLeft.y + weightHeight - 3.2f * unitPx
                            drawRect(
                                color = Color(0xFF10131A),
                                topLeft = Offset(weightTopLeft.x + 0.5f * unitPx, ringY),
                                size = Size(weightWidth - 1.0f * unitPx, 3.0f * unitPx)
                            )
                            drawCircle(
                                color = Color(0xFFE5A93B).copy(alpha = 0.88f),
                                radius = 1.0f * unitPx,
                                center = Offset(pivot.x, ringY + 1.5f * unitPx)
                            )

                            // 4c. 3 层圆柱拉丝钛银 S 形臂管（底层暗廓 + 缎面钛身 + 左上镜面高光脊）
                            drawPath(path = sArmPath, color = Color(0xFF282E3A), style = armShadowContourStroke)
                            drawPath(path = sArmPath, brush = armBodyBrush, style = armMetalBodyStroke)
                            drawPath(path = sArmHighlightPath, color = Color(0xFFF7FAFF).copy(alpha = 0.82f), style = armSpecularRidgeStroke)

                            // 4d. SME 锁环 + 22.8° 切线偏角斜切唱头盖 + 弯曲金属指拨柄 + 唱头鼻尖
                            withTransform({
                                translate(left = collarJoint.x, top = collarJoint.y)
                                rotate(degrees = TONEARM_HEADSHELL_OFFSET_DEG, pivot = Offset.Zero)
                            }) {
                                // 弯曲金属指拨柄（位于唱头盖右侧边缘）
                                drawPath(path = fingerLiftPath, color = Color(0xFF7B8496), style = fingerLiftStroke)
                                drawPath(path = fingerLiftPath, color = Color(0xFFF2F6FC).copy(alpha = 0.75f), style = fingerLiftHighlightStroke)

                                // SME 金属卡口锁环
                                drawRoundRect(
                                    brush = smeCollarBrush,
                                    topLeft = Offset(-3.8f * unitPx, -1.2f * unitPx),
                                    size = Size(7.6f * unitPx, 7.2f * unitPx),
                                    cornerRadius = CornerRadius(1.6f * unitPx, 1.6f * unitPx)
                                )
                                drawLine(
                                    color = Color.Black.copy(alpha = 0.45f),
                                    start = Offset(-3.6f * unitPx, 2.4f * unitPx),
                                    end = Offset(3.6f * unitPx, 2.4f * unitPx),
                                    strokeWidth = 0.8f * unitPx
                                )

                                // 哑光黑斜切梯形唱头盖本体 + 金属微倒角边框
                                drawPath(path = headshellBodyPath, brush = headshellBrush)
                                drawPath(
                                    path = headshellBodyPath,
                                    color = Color(0xFFE2E8F0).copy(alpha = 0.24f),
                                    style = headshellRimStroke
                                )

                                // 精密机加工平行减重滑槽、左肩微倒角高光棱与哑光钛紧固横栓（工业 Hi-Fi 质感）
                                drawLine(
                                    color = Color(0xFFF0F5FF).copy(alpha = 0.30f),
                                    start = Offset(-4.5f * unitPx, 7.0f * unitPx),
                                    end = Offset(-5.6f * unitPx, 29.5f * unitPx),
                                    strokeWidth = 0.9f * unitPx,
                                    cap = StrokeCap.Round
                                )
                                drawLine(
                                    color = Color(0xFF0C0E14),
                                    start = Offset(-2.3f * unitPx, 12.0f * unitPx),
                                    end = Offset(-2.3f * unitPx, 25.5f * unitPx),
                                    strokeWidth = 1.25f * unitPx,
                                    cap = StrokeCap.Round
                                )
                                drawLine(
                                    color = Color(0xFF0C0E14),
                                    start = Offset(2.3f * unitPx, 12.0f * unitPx),
                                    end = Offset(2.3f * unitPx, 25.5f * unitPx),
                                    strokeWidth = 1.25f * unitPx,
                                    cap = StrokeCap.Round
                                )
                                // 柔和缎面钛微横条紧固件（低反差工业精密件）
                                drawRoundRect(
                                    color = Color(0xFF949FB2).copy(alpha = 0.68f),
                                    topLeft = Offset(-3.3f * unitPx, 17.5f * unitPx),
                                    size = Size(2.0f * unitPx, 3.2f * unitPx),
                                    cornerRadius = CornerRadius(0.7f * unitPx, 0.7f * unitPx)
                                )
                                drawRoundRect(
                                    color = Color(0xFF949FB2).copy(alpha = 0.68f),
                                    topLeft = Offset(1.3f * unitPx, 17.5f * unitPx),
                                    size = Size(2.0f * unitPx, 3.2f * unitPx),
                                    cornerRadius = CornerRadius(0.7f * unitPx, 0.7f * unitPx)
                                )
                                // 顶部精致横梁装饰细纹
                                drawLine(
                                    color = Color(0xFFD6DEE9).copy(alpha = 0.22f),
                                    start = Offset(-3.5f * unitPx, 9.2f * unitPx),
                                    end = Offset(3.5f * unitPx, 9.2f * unitPx),
                                    strokeWidth = 0.75f * unitPx,
                                    cap = StrokeCap.Round
                                )

                                // 唱头鼻尖（从唱头盖前端探出约 3.8dp，正对精确落点 stylusTip）
                                drawRoundRect(
                                    color = Color(0xFF14171F),
                                    topLeft = Offset(-2.6f * unitPx, 34.4f * unitPx),
                                    size = Size(5.2f * unitPx, 4.4f * unitPx),
                                    cornerRadius = CornerRadius(1.2f * unitPx, 1.2f * unitPx)
                                )
                                // 极克制的香槟铂金唱针前缘指示细线（播放时微微点亮，质感高级不廉价）
                                drawLine(
                                    color = lerp(Color(0xFFF3D59B), Color(0xFF94A3B8).copy(alpha = 0.55f), stylusLift),
                                    start = Offset(-1.5f * unitPx, 37.8f * unitPx),
                                    end = Offset(1.5f * unitPx, 37.8f * unitPx),
                                    strokeWidth = 1.3f * unitPx,
                                    cap = StrokeCap.Round
                                )
                            }

                            // 4e. 万向轴承桥架与微螺丝（随臂同步微转）
                            drawRoundRect(
                                color = Color(0xFF282E3A),
                                topLeft = Offset(pivot.x - 10.5f * unitPx, pivot.y - 3.6f * unitPx),
                                size = Size(21.0f * unitPx, 7.2f * unitPx),
                                cornerRadius = CornerRadius(3.2f * unitPx, 3.2f * unitPx)
                            )
                            drawCircle(color = Color(0xFFD2DAE6), radius = 1.3f * unitPx, center = Offset(pivot.x - 7.6f * unitPx, pivot.y))
                            drawCircle(color = Color(0xFFD2DAE6), radius = 1.3f * unitPx, center = Offset(pivot.x + 7.6f * unitPx, pivot.y))
                        }

                        // 5. 顶层中心轴承高光顶盖（固定光照方向）
                        drawCircle(brush = pivotCapBrush, radius = 6.2f * unitPx, center = pivot)
                        drawCircle(color = Color.White.copy(alpha = 0.25f), radius = 6.2f * unitPx, center = pivot, style = rimThinStroke)
                    }
                }
        )
    }
}

