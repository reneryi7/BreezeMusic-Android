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

/**
 * 智能识别当前播放歌曲是否为纯中文歌曲（或无需展示翻译按钮）
 * 规则：
 * 1. 若歌词本身没有任何翻译内容 (!lyricData.hasTranslation 且所有行 translation 为空)，则不显示翻译按钮；
 * 2. 若歌曲主歌词不包含日文假名、韩文谚文，且拉丁字母占比极低（主要为中文汉字），判定为中文歌，自动隐藏翻译按钮。
 */
/**
 * 格式化播放页进度条上方评论计数：
 * - 小于 1000 显示准确数值（如 856）
 * - 大于等于 1000 用 k 为单位保留一位小数（如 1.1k）
 * - 大于等于 10000 用 w 为单位保留一位小数（如 1.2w）
 */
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

internal const val ROUNDED_COVER_INITIAL_REST_PHASE_RAD = (PI / 4.0).toFloat()
internal const val ROUNDED_COVER_SYMMETRY_PERIOD_RAD = (PI / 2.0).toFloat()
internal const val ROUNDED_COVER_TWO_PI_RAD = (PI * 2.0).toFloat()
internal const val ROUNDED_COVER_MIN_STOP_GLIDE_RAD = (PI / 12.0).toFloat() // 最小前向滑行角位移 15°，避免过近急刹
internal const val ROUNDED_COVER_CRUISE_OMEGA_RAD_PER_SEC = (2.0 * PI / 8.0).toFloat() // 巡航角速度 45°/s (8s/圈，每 2s 转过一个 90° 对称周期)
internal const val ROUNDED_COVER_SPIN_UP_DURATION_SEC = 0.68f
private const val ROUNDED_COVER_DECEL_EXPONENT = 2.2f

/**
 * 圆角方形封面流光动效 Draw-Phase 零重组状态容器：
 * - [dispersionPhase]：连续相位角（弧度），暂停/播放切换时严格保持 C1 连续，绝不重置回 0°；
 * - [haloPulse]：光晕呼吸缩放因子，随播放/暂停平滑收放；
 * - [playTransition]：0f（静止暂停态）到 1f（饱满播放态）的连续插值因子；
 * - 通过持有 State 仅在 `graphicsLayer` / `drawBehind` / `drawWithContent` 中延迟读取，彻底消除 120Hz 全树重组！
 */
@Stable
internal class RoundedCoverMotionState private constructor(
    private val phaseState: FloatState?,
    private val breathPhaseState: FloatState?,
    private val playTransitionState: State<Float>?,
    private val coverScaleState: State<Float>?,
    private val staticPhase: Float = 0f,
    private val staticHaloPulse: Float = 1f,
    private val staticPlayTransition: Float = 0f,
    private val staticCoverScale: Float = 1.0f,
    private val sharedShaderCache: RoundedCoverShaderCache? = null
) {
    constructor(
        dispersionPhase: Float,
        haloPulse: Float,
        playTransition: Float,
        coverScale: Float = 1.0f
    ) : this(
        phaseState = null,
        breathPhaseState = null,
        playTransitionState = null,
        coverScaleState = null,
        staticPhase = dispersionPhase,
        staticHaloPulse = haloPulse,
        staticPlayTransition = playTransition,
        staticCoverScale = coverScale
    )

    internal constructor(
        phaseState: FloatState,
        breathPhaseState: FloatState,
        playTransitionState: State<Float>,
        coverScaleState: State<Float>,
        sharedShaderCache: RoundedCoverShaderCache? = null
    ) : this(
        phaseState = phaseState,
        breathPhaseState = breathPhaseState,
        playTransitionState = playTransitionState,
        coverScaleState = coverScaleState,
        staticPhase = 0f,
        staticHaloPulse = 1f,
        staticPlayTransition = 0f,
        staticCoverScale = 1.0f,
        sharedShaderCache = sharedShaderCache
    )

    val dispersionPhase: Float get() = phaseState?.floatValue ?: staticPhase
    val playTransition: Float get() = playTransitionState?.value ?: staticPlayTransition
    val coverScale: Float get() = coverScaleState?.value ?: staticCoverScale
    val haloPulse: Float
        get() {
            val pt = playTransitionState?.value ?: return staticHaloPulse
            val bp = breathPhaseState?.floatValue ?: 0f
            return 0.94f + pt * (0.065f + 0.055f * sin(bp))
        }

    // 惰性零分配原生 Shader 缓存：仅在真正进入 Android DrawScope 绘制时初始化，纯 JVM 单元测试零副作用
    internal val shaderCache: RoundedCoverShaderCache by lazy { sharedShaderCache ?: RoundedCoverShaderCache() }
}

/**
 * 方案 A：计算「播放 -> 暂停」时顺势向前滑行归位的最近 45° (mod 90°) 对角交错对称目标角（弧度）。
 * - 正方形流光框具有 90° (π/2) 四重旋转对称性，因此 45°、135°、225°、315° 几何形态完全一致；
 * - 暂停瞬间绝不瞬移或倒转，而是顺着当前旋转方向锁定前方最近的 k*(π/2) + π/4 对称角平顺滑行停靠。
 */
internal fun computeRoundedCoverSymmetryStopTargetRad(
    currentPhaseRad: Float,
    currentVelocityRadPerSec: Float = ROUNDED_COVER_CRUISE_OMEGA_RAD_PER_SEC
): Float {
    val period = ROUNDED_COVER_SYMMETRY_PERIOD_RAD
    val offset = ROUNDED_COVER_INITIAL_REST_PHASE_RAD
    val normalizedIndex = (currentPhaseRad - offset) / period
    val ceilIndex = kotlin.math.ceil(normalizedIndex.toDouble() - 1e-5).toInt()
    val candidate = ceilIndex * period + offset
    val delta = (candidate - currentPhaseRad).coerceAtLeast(0f)

    if (currentVelocityRadPerSec <= 0.02f && delta < 0.02f) {
        return candidate
    }
    val velocityRatio = (currentVelocityRadPerSec / ROUNDED_COVER_CRUISE_OMEGA_RAD_PER_SEC).coerceIn(0.25f, 1.0f)
    val minGlide = ROUNDED_COVER_MIN_STOP_GLIDE_RAD * velocityRatio
    return if (delta < minGlide) {
        candidate + period
    } else {
        candidate
    }
}

/**
 * 根据前向滑行角位移 Δθ 与当前角速度计算自然的阻尼减速时长（秒）。
 */
internal fun computeRoundedCoverDecelDurationSec(
    deltaRad: Float,
    currentVelocityRadPerSec: Float = ROUNDED_COVER_CRUISE_OMEGA_RAD_PER_SEC
): Float {
    if (deltaRad <= 1e-4f) return 0f
    val velocityFactor = (currentVelocityRadPerSec / ROUNDED_COVER_CRUISE_OMEGA_RAD_PER_SEC).coerceIn(0.45f, 1.15f)
    val rawDuration = (0.58f + 0.56f * deltaRad) / velocityFactor
    return rawDuration.coerceIn(0.68f, 1.52f)
}

/**
 * 计算「暂停 -> 播放」渐进加速阶段在 [elapsedSec] 时刻的瞬时角速度（smoothstep S 型平滑加速，0 阶跃）。
 */
internal fun computeRoundedCoverSpinUpVelocity(
    startOmegaRadPerSec: Float,
    elapsedSec: Float,
    targetOmegaRadPerSec: Float = ROUNDED_COVER_CRUISE_OMEGA_RAD_PER_SEC,
    durationSec: Float = ROUNDED_COVER_SPIN_UP_DURATION_SEC
): Float {
    if (durationSec <= 0f) return targetOmegaRadPerSec
    val u = (elapsedSec / durationSec).coerceIn(0f, 1f)
    val smooth = u * u * (3f - 2f * u)
    return startOmegaRadPerSec + (targetOmegaRadPerSec - startOmegaRadPerSec) * smooth
}

/**
 * 计算「播放 -> 暂停」阻尼减速阶段在 [elapsedSec] 时刻的瞬时相位角与瞬时角速度：
 * - 采用 p(s) = θ0 + Δθ * (1 - (1 - s)^n)，满足 p(0) = θ0, p(1) = θ_target, ω(1) = 0；
 * - 速度导数 ω(s) 全程严格单调递减至 0，无过冲、无回弹、无瞬移。
 */
internal fun evaluateRoundedCoverDecelerationStep(
    startPhaseRad: Float,
    targetPhaseRad: Float,
    durationSec: Float,
    elapsedSec: Float
): Pair<Float, Float> {
    val deltaRad = (targetPhaseRad - startPhaseRad).coerceAtLeast(0f)
    if (deltaRad <= 1e-5f || durationSec <= 1e-4f) {
        return targetPhaseRad to 0f
    }
    val s = (elapsedSec / durationSec).coerceIn(0f, 1f)
    val rem = 1f - s
    val remPow = Math.pow(rem.toDouble(), ROUNDED_COVER_DECEL_EXPONENT.toDouble()).toFloat()
    val remDerivPow = Math.pow(rem.toDouble(), (ROUNDED_COVER_DECEL_EXPONENT - 1f).toDouble()).toFloat()
    val phase = startPhaseRad + deltaRad * (1f - remPow)
    val velocity = if (s >= 1f) 0f else (ROUNDED_COVER_DECEL_EXPONENT * deltaRad / durationSec) * remDerivPow
    return phase to velocity
}

@Composable
internal fun rememberRoundedCoverMotionState(
    isPlaying: Boolean,
    songKey: Any? = null,
    activeAndVisible: Boolean = true,
    maxFps: Int = 0
): RoundedCoverMotionState {
    // 跨曲复用离屏预烘焙纹理与原生 Shader 缓存，避免每次切歌丢弃 ~1.25MB Bitmap 重新分配
    val sharedShaderCache = remember { RoundedCoverShaderCache() }
    val phaseState = remember(songKey) { mutableFloatStateOf(ROUNDED_COVER_INITIAL_REST_PHASE_RAD) }
    val velocityRef = remember(songKey) { FloatArray(1) }
    val breathPhaseState = remember(songKey) { mutableFloatStateOf(0f) }
    val hasEverPlayedRef = remember(songKey) { BooleanArray(1) { isPlaying } }

    val playTransitionState = animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(durationMillis = 560, easing = FastOutSlowInEasing),
        label = "roundedCoverPlayTransition"
    )
    val coverScaleState = animateFloatAsState(
        targetValue = if (isPlaying) 1.0f else 0.92f,
        animationSpec = ConceptMotion.gentleBounceSpring(),
        label = "squareCoverScale"
    )

    val isScreenActiveAndVisible = com.concept.music.ui.theme.rememberIsScreenActiveAndVisible()
    val effectiveActiveAndVisible = activeAndVisible && isScreenActiveAndVisible
    val coverReducedMotion = com.concept.music.ui.theme.LocalReducedMotionEnabled.current
    LaunchedEffect(isPlaying, songKey, effectiveActiveAndVisible, coverReducedMotion, maxFps) {
        if (!effectiveActiveAndVisible || coverReducedMotion) return@LaunchedEffect
        val twoPi = ROUNDED_COVER_TWO_PI_RAD
        val throttleSleepMs = if (maxFps in 1..55) ((1000L / maxFps) - 2L).coerceAtLeast(1L) else 0L
        val maxPlayingDt = if (throttleSleepMs > 0L) 0.12f else 0.08f
        if (isPlaying) {
            hasEverPlayedRef[0] = true
            val startOmega = velocityRef[0].coerceAtLeast(0f)
            var elapsedSec = 0f
            var lastFrameNanos = -1L
            while (isActive) {
                withFrameNanos { frameNanos ->
                    val dt = if (lastFrameNanos < 0L) {
                        0f
                    } else {
                        ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, maxPlayingDt)
                    }
                    lastFrameNanos = frameNanos
                    elapsedSec += dt
                    val currentOmega = computeRoundedCoverSpinUpVelocity(
                        startOmegaRadPerSec = startOmega,
                        elapsedSec = elapsedSec
                    )
                    velocityRef[0] = currentOmega
                    phaseState.floatValue = (phaseState.floatValue + currentOmega * dt) % twoPi
                    breathPhaseState.floatValue = (breathPhaseState.floatValue + dt * (twoPi / 6.0f)) % twoPi
                }
                if (throttleSleepMs > 0L) {
                    kotlinx.coroutines.delay(throttleSleepMs)
                }
            }
        } else if (hasEverPlayedRef[0] || velocityRef[0] > 0.005f) {
            val startPhase = phaseState.floatValue
            val startVelocity = velocityRef[0].coerceAtLeast(0.15f)
            val targetPhase = computeRoundedCoverSymmetryStopTargetRad(
                currentPhaseRad = startPhase,
                currentVelocityRadPerSec = startVelocity
            )
            val deltaRad = (targetPhase - startPhase).coerceAtLeast(0f)
            val durationSec = computeRoundedCoverDecelDurationSec(
                deltaRad = deltaRad,
                currentVelocityRadPerSec = startVelocity
            )
            if (durationSec > 0f && deltaRad > 1e-4f) {
                var elapsedSec = 0f
                var lastFrameNanos = -1L
                val maxDecelDt = if (throttleSleepMs > 0L) 0.10f else 0.05f
                while (isActive && elapsedSec < durationSec) {
                    withFrameNanos { frameNanos ->
                        val dt = if (lastFrameNanos < 0L) {
                            0f
                        } else {
                            ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, maxDecelDt)
                        }
                        lastFrameNanos = frameNanos
                        elapsedSec = (elapsedSec + dt).coerceAtMost(durationSec)
                        val (nextPhase, nextVel) = evaluateRoundedCoverDecelerationStep(
                            startPhaseRad = startPhase,
                            targetPhaseRad = targetPhase,
                            durationSec = durationSec,
                            elapsedSec = elapsedSec
                        )
                        phaseState.floatValue = nextPhase
                        velocityRef[0] = nextVel
                        breathPhaseState.floatValue = (breathPhaseState.floatValue + dt * (twoPi / 6.0f) * (1f - elapsedSec / durationSec)) % twoPi
                    }
                    if (throttleSleepMs > 0L && elapsedSec < durationSec) {
                        kotlinx.coroutines.delay(throttleSleepMs)
                    }
                }
            }
            phaseState.floatValue = ((targetPhase % twoPi) + twoPi) % twoPi
            velocityRef[0] = 0f
        }
    }

    return remember(phaseState, breathPhaseState, playTransitionState, coverScaleState, sharedShaderCache) {
        RoundedCoverMotionState(
            phaseState = phaseState,
            breathPhaseState = breathPhaseState,
            playTransitionState = playTransitionState,
            coverScaleState = coverScaleState,
            sharedShaderCache = sharedShaderCache
        )
    }
}

/**
 * 圆角封面零分配原生 Shader/离屏预烘焙纹理缓存池：
 * - 100% 还原 v1.5.6 原设计视觉（封面下 4 层旋转棱镜圆角方框 + 7 层二次方羽化三通道色散柔光晕 + 2.5D 对角扫光棱镜边）；
 * - 彻底根治 60/120Hz 播放态下每帧分配 JNI Shader 以及旋转描边圆角矩形触发 Skia CPU SW Path Mask 暴涨的问题；
 * - 仅在切歌主题色、圆角半径或封面尺寸变更时离屏烘焙一次纹理；播放期间每帧仅执行 5 次纯 GPU 贴图/填充与矩阵变换，
 *   0 SW Path Mask 增长、0 每帧 JNI 分配、0 Compose 重组，且兼容硬件与软件 Canvas。
 */
internal class RoundedCoverShaderCache {
    private var lastFastPrimaryExactArgb: Int = 0
    private var lastFastSecondaryExactArgb: Int = 0
    private var lastFastPrimaryQuantArgb: Int = 0
    private var lastFastSecondaryQuantArgb: Int = 0
    private var lastFastColorUpdateNanos: Long = 0L

    private var lastRimPrimaryExactArgb: Int = 0
    private var lastRimSecondaryExactArgb: Int = 0
    private var lastRimUpdateNanos: Long = 0L

    private var lastFramePrimaryExactArgb: Int = 0
    private var lastFrameSecondaryExactArgb: Int = 0
    private var lastFrameBakeNanos: Long = 0L

    @Volatile
    private var forceExactSyncRequested: Boolean = false

    private var lastWidth: Float = -1f
    private var lastHeight: Float = -1f
    private var lastCornerPx: Float = -1f
    private var lastDensity: Float = -1f

    companion object {
        // 柔光色散 ColorFilter 走 6-bit 量化 + ~30Hz (34ms) 轻量平滑着色（零位图烘焙）；
        // 512x512 旋转棱镜方框纹理避免每 80ms 在 UI 线程重烘焙：仅在几何变更、超过 260ms 温和中段刷新，或色变稳定后单次精确烘焙。
        private const val RGB_QUANTIZE_MASK: Int = 0xFFFCFCFC.toInt()
        private const val MIN_FAST_HALO_COLOR_INTERVAL_NANOS: Long = 34_000_000L
        private const val MIN_RIM_SHADER_INTERVAL_NANOS: Long = 110_000_000L
        private const val MIN_FRAME_BITMAP_REBAKE_INTERVAL_NANOS: Long = 260_000_000L
    }

    private var shadowShader: android.graphics.RadialGradient? = null
    private var surfaceSheenShader: android.graphics.LinearGradient? = null
    private var rimLinearShader: android.graphics.LinearGradient? = null
    private var innerRimShader: android.graphics.LinearGradient? = null

    // 离屏单次烘焙的 7 层二次方羽化边缘柔光模板（纯白通道，搭配三色缓存 ColorFilter 零分配复用）
    var bakedSoftHaloBitmap: android.graphics.Bitmap? = null
        private set
    var haloPadPx: Float = 0f
        private set

    // 离屏单次烘焙的 4 层棱镜彩虹圆角方框纹理（播放期通过 GPU 矩阵旋转，零 SW Path Mask）
    var bakedRotatingFrameBitmap: android.graphics.Bitmap? = null
        private set
    var framePadPx: Float = 0f
        private set

    val shadowPaint: android.graphics.Paint by lazy {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.FILL
        }
    }
    val cyanHaloPaint: android.graphics.Paint by lazy {
        android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG
        )
    }
    val magentaHaloPaint: android.graphics.Paint by lazy {
        android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG
        )
    }
    val violetHaloPaint: android.graphics.Paint by lazy {
        android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG
        )
    }
    val rotatingFramePaint: android.graphics.Paint by lazy {
        android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG
        )
    }
    val surfaceSheenPaint: android.graphics.Paint by lazy {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.FILL
        }
    }
    val outerRimPaint: android.graphics.Paint by lazy {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
        }
    }
    val innerRimPaint: android.graphics.Paint by lazy {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
        }
    }
    val rotMatrix: android.graphics.Matrix by lazy { android.graphics.Matrix() }
    val rectF: android.graphics.RectF by lazy { android.graphics.RectF() }

    var prismCyanArgb: Int = 0
        private set
    var prismMagentaArgb: Int = 0
        private set
    var prismVioletArgb: Int = 0
        private set

    fun requestExactColorSync() {
        forceExactSyncRequested = true
    }

    fun hasPendingColorUpdate(
        accentPrimary: Color,
        accentSecondary: Color
    ): Boolean {
        if (shadowShader == null) return false
        val pExact = accentPrimary.toArgb()
        val sExact = accentSecondary.toArgb()
        return pExact != lastFastPrimaryExactArgb ||
            sExact != lastFastSecondaryExactArgb ||
            pExact != lastRimPrimaryExactArgb ||
            sExact != lastRimSecondaryExactArgb ||
            pExact != lastFramePrimaryExactArgb ||
            sExact != lastFrameSecondaryExactArgb
    }

    fun ensurePrepared(
        w: Float,
        h: Float,
        cornerPx: Float,
        density: Float,
        accentPrimary: Color,
        accentSecondary: Color,
        forceRebuild: Boolean = false
    ) {
        val pExact = accentPrimary.toArgb()
        val sExact = accentSecondary.toArgb()
        val pQuant = pExact and RGB_QUANTIZE_MASK
        val sQuant = sExact and RGB_QUANTIZE_MASK
        val geometrySame = kotlin.math.abs(w - lastWidth) < 0.5f &&
            kotlin.math.abs(h - lastHeight) < 0.5f &&
            kotlin.math.abs(cornerPx - lastCornerPx) < 0.5f &&
            kotlin.math.abs(density - lastDensity) < 0.01f
        val effectiveForce = forceRebuild || forceExactSyncRequested
        val allExactSynced = shadowShader != null &&
            bakedSoftHaloBitmap != null &&
            bakedRotatingFrameBitmap != null &&
            surfaceSheenShader != null &&
            geometrySame &&
            pExact == lastFastPrimaryExactArgb &&
            sExact == lastFastSecondaryExactArgb &&
            pExact == lastRimPrimaryExactArgb &&
            sExact == lastRimSecondaryExactArgb &&
            pExact == lastFramePrimaryExactArgb &&
            sExact == lastFrameSecondaryExactArgb
        if (allExactSynced) {
            forceExactSyncRequested = false
            return
        }

        val nowNanos = System.nanoTime()
        val needGeometryBake = !geometrySame ||
            bakedSoftHaloBitmap == null ||
            bakedRotatingFrameBitmap == null ||
            shadowShader == null ||
            surfaceSheenShader == null

        val needFastHaloUpdate = needGeometryBake ||
            effectiveForce ||
            ((pQuant != lastFastPrimaryQuantArgb || sQuant != lastFastSecondaryQuantArgb) &&
                (nowNanos - lastFastColorUpdateNanos) >= MIN_FAST_HALO_COLOR_INTERVAL_NANOS)

        val needRimAndShadowUpdate = needGeometryBake ||
            effectiveForce ||
            ((pExact != lastRimPrimaryExactArgb || sExact != lastRimSecondaryExactArgb) &&
                (nowNanos - lastRimUpdateNanos) >= MIN_RIM_SHADER_INTERVAL_NANOS)

        val needFrameBitmapRebake = needGeometryBake ||
            effectiveForce ||
            ((pExact != lastFramePrimaryExactArgb || sExact != lastFrameSecondaryExactArgb) &&
                (nowNanos - lastFrameBakeNanos) >= MIN_FRAME_BITMAP_REBAKE_INTERVAL_NANOS)

        if (!needFastHaloUpdate && !needRimAndShadowUpdate && !needFrameBitmapRebake) {
            return
        }

        if (effectiveForce) {
            forceExactSyncRequested = false
        }

        lastWidth = w
        lastHeight = h
        lastCornerPx = cornerPx
        lastDensity = density

        // v1.5.6 原版三原色高明度棱镜色散光谱通道
        val prismCyan = lerp(lerp(accentSecondary, Color(0xFF00F0FF), 0.62f), Color.White, 0.22f)
        val prismMagenta = lerp(lerp(accentPrimary, Color(0xFFFF3E8E), 0.56f), Color.White, 0.20f)
        val prismViolet = lerp(lerp(lerp(accentPrimary, accentSecondary, 0.5f), Color(0xFFA29BFE), 0.58f), Color.White, 0.22f)

        // 1. 轻量级三通道色散柔光 ColorFilter 平滑更新（0 位图烘焙开销）
        if (needFastHaloUpdate) {
            lastFastColorUpdateNanos = nowNanos
            lastFastPrimaryExactArgb = pExact
            lastFastSecondaryExactArgb = sExact
            lastFastPrimaryQuantArgb = pQuant
            lastFastSecondaryQuantArgb = sQuant

            prismCyanArgb = prismCyan.toArgb()
            prismMagentaArgb = prismMagenta.toArgb()
            prismVioletArgb = prismViolet.toArgb()

            cyanHaloPaint.colorFilter = android.graphics.PorterDuffColorFilter(
                prismCyanArgb,
                android.graphics.PorterDuff.Mode.SRC_IN
            )
            magentaHaloPaint.colorFilter = android.graphics.PorterDuffColorFilter(
                prismMagentaArgb,
                android.graphics.PorterDuff.Mode.SRC_IN
            )
            violetHaloPaint.colorFilter = android.graphics.PorterDuffColorFilter(
                prismVioletArgb,
                android.graphics.PorterDuff.Mode.SRC_IN
            )
        }

        // 2. 仅在尺寸/圆角变化时烘焙 7 层二次方羽化纯白边缘光晕模板（256px，~256KB）与纯几何表层受光面
        val cx = w * 0.5f
        val cy = h * 0.5f
        if (needGeometryBake) {
            haloPadPx = 30f * density
            if (bakedSoftHaloBitmap == null || !geometrySame) {
                bakedSoftHaloBitmap = bakeSoftDispersionHaloMask(
                    w = w,
                    h = h,
                    cornerPx = cornerPx,
                    density = density,
                    padPx = haloPadPx,
                    reuseBitmap = bakedSoftHaloBitmap
                )
            }
            if (surfaceSheenShader == null || !geometrySame) {
                surfaceSheenShader = android.graphics.LinearGradient(
                    0f,
                    0f,
                    w,
                    h,
                    intArrayOf(
                        Color.White.copy(alpha = 0.13f).toArgb(),
                        android.graphics.Color.TRANSPARENT,
                        Color.Black.copy(alpha = 0.22f).toArgb()
                    ),
                    floatArrayOf(0f, 0.5f, 1f),
                    android.graphics.Shader.TileMode.CLAMP
                )
                surfaceSheenPaint.shader = surfaceSheenShader
            }
        }

        // 3. 轻量底部悬浮影 + 表层 2.5D 对角扫光棱镜高光边（按 110ms 温和节流 + 稳态精确回落）
        if (needRimAndShadowUpdate) {
            lastRimUpdateNanos = nowNanos
            lastRimPrimaryExactArgb = pExact
            lastRimSecondaryExactArgb = sExact

            val deepShadowColor = lerp(accentPrimary, Color.Black, 0.68f)
            val shadowRadius = (w * 0.68f).coerceAtLeast(1f)
            shadowShader = android.graphics.RadialGradient(
                cx,
                h * 0.58f,
                shadowRadius,
                intArrayOf(
                    deepShadowColor.copy(alpha = 0.62f).toArgb(),
                    deepShadowColor.copy(alpha = 0.28f).toArgb(),
                    android.graphics.Color.TRANSPARENT
                ),
                floatArrayOf(0.0f, 0.64f, 1.0f),
                android.graphics.Shader.TileMode.CLAMP
            )
            shadowPaint.shader = shadowShader

            val rimCyan = lerp(accentSecondary, Color(0xFF00F0FF), 0.58f)
            val rimMagenta = lerp(accentPrimary, Color(0xFFFF3E8E), 0.52f)
            val rimViolet = lerp(accentPrimary, Color(0xFFA29BFE), 0.50f)
            rimLinearShader = android.graphics.LinearGradient(
                0f,
                cy,
                w,
                cy,
                intArrayOf(
                    Color.White.copy(alpha = 0.72f).toArgb(),
                    rimCyan.copy(alpha = 0.68f).toArgb(),
                    rimMagenta.copy(alpha = 0.62f).toArgb(),
                    rimViolet.copy(alpha = 0.66f).toArgb(),
                    Color.White.copy(alpha = 0.54f).toArgb()
                ),
                floatArrayOf(0.00f, 0.25f, 0.50f, 0.75f, 1.00f),
                android.graphics.Shader.TileMode.CLAMP
            )
            outerRimPaint.shader = rimLinearShader
            outerRimPaint.strokeWidth = 1.8f * density

            innerRimShader = android.graphics.LinearGradient(
                0f,
                0f,
                w,
                h,
                intArrayOf(
                    rimCyan.copy(alpha = 0.26f).toArgb(),
                    Color.White.copy(alpha = 0.16f).toArgb(),
                    rimMagenta.copy(alpha = 0.22f).toArgb()
                ),
                floatArrayOf(0f, 0.5f, 1f),
                android.graphics.Shader.TileMode.CLAMP
            )
            innerRimPaint.shader = innerRimShader
            innerRimPaint.strokeWidth = 0.85f * density
        }

        // 4. 512x512 4 层旋转棱镜彩虹圆角方框纹理：避免 80ms 频繁 UI 线程烘焙，仅在几何变更、>=260ms 温和中段或稳态防抖后精确烘焙
        if (needFrameBitmapRebake) {
            lastFrameBakeNanos = nowNanos
            lastFramePrimaryExactArgb = pExact
            lastFrameSecondaryExactArgb = sExact
            val prismGold = lerp(lerp(accentPrimary, Color(0xFFFFD166), 0.48f), Color.White, 0.20f)
            val frameCyanArgb = prismCyan.toArgb()
            val frameMagentaArgb = prismMagenta.toArgb()
            val frameVioletArgb = prismViolet.toArgb()

            framePadPx = 14f * density
            bakedRotatingFrameBitmap = bakeRotatingPrismaticFrame(
                w = w,
                h = h,
                cornerPx = cornerPx,
                density = density,
                padPx = framePadPx,
                reuseBitmap = bakedRotatingFrameBitmap,
                sweepColors = intArrayOf(
                    frameCyanArgb,
                    lerp(accentPrimary, Color.White, 0.18f).toArgb(),
                    frameMagentaArgb,
                    prismGold.toArgb(),
                    frameVioletArgb,
                    lerp(accentSecondary, Color.White, 0.18f).toArgb(),
                    Color.White.copy(alpha = 0.94f).toArgb(),
                    frameCyanArgb
                ),
                sweepPositions = floatArrayOf(0.00f, 0.16f, 0.33f, 0.50f, 0.66f, 0.83f, 0.92f, 1.00f)
            )
        }
    }

    private fun bakeSoftDispersionHaloMask(
        w: Float,
        h: Float,
        cornerPx: Float,
        density: Float,
        padPx: Float,
        reuseBitmap: android.graphics.Bitmap? = null
    ): android.graphics.Bitmap? = runCatching {
        val logicalW = (w + padPx * 2f).coerceAtLeast(1f)
        val logicalH = (h + padPx * 2f).coerceAtLeast(1f)
        val maxDim = maxOf(logicalW, logicalH)
        val targetMaxTex = 256f
        val scale = (targetMaxTex / maxDim).coerceAtMost(1f)
        val texW = (logicalW * scale).roundToInt().coerceIn(64, 256)
        val texH = (logicalH * scale).roundToInt().coerceIn(64, 256)

        val bmp = if (
            reuseBitmap != null &&
            !reuseBitmap.isRecycled &&
            reuseBitmap.isMutable &&
            reuseBitmap.width == texW &&
            reuseBitmap.height == texH &&
            reuseBitmap.config == android.graphics.Bitmap.Config.ARGB_8888
        ) {
            reuseBitmap.eraseColor(android.graphics.Color.TRANSPARENT)
            reuseBitmap
        } else {
            android.graphics.Bitmap.createBitmap(texW, texH, android.graphics.Bitmap.Config.ARGB_8888)
        }
        val canvas = android.graphics.Canvas(bmp)
        canvas.scale(texW / logicalW, texH / logicalH)

        val fillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.FILL
            color = android.graphics.Color.WHITE
        }
        val r = android.graphics.RectF()
        val maxSpreadPx = 28f * density
        val shellCount = 7
        for (i in shellCount downTo 1) {
            val t = i.toFloat() / shellCount.toFloat()
            val outset = maxSpreadPx * t
            val shellAlpha = ((1f - t * 0.76f) * (1f - t * 0.76f) * 0.155f).coerceIn(0.010f, 0.20f)
            val rCorner = (cornerPx + outset).coerceAtLeast(4f)
            fillPaint.alpha = (shellAlpha * 255f).roundToInt().coerceIn(1, 255)
            r.set(padPx - outset, padPx - outset, padPx + w + outset, padPx + h + outset)
            canvas.drawRoundRect(r, rCorner, rCorner, fillPaint)
        }
        bmp
    }.getOrNull()

    private fun bakeRotatingPrismaticFrame(
        w: Float,
        h: Float,
        cornerPx: Float,
        density: Float,
        padPx: Float,
        reuseBitmap: android.graphics.Bitmap? = null,
        sweepColors: IntArray,
        sweepPositions: FloatArray
    ): android.graphics.Bitmap? = runCatching {
        val logicalW = (w + padPx * 2f).coerceAtLeast(1f)
        val logicalH = (h + padPx * 2f).coerceAtLeast(1f)
        val maxDim = maxOf(logicalW, logicalH)
        val targetMaxTex = 512f
        val scale = (targetMaxTex / maxDim).coerceAtMost(1f)
        val texW = (logicalW * scale).roundToInt().coerceIn(96, 512)
        val texH = (logicalH * scale).roundToInt().coerceIn(96, 512)

        val bmp = if (
            reuseBitmap != null &&
            !reuseBitmap.isRecycled &&
            reuseBitmap.isMutable &&
            reuseBitmap.width == texW &&
            reuseBitmap.height == texH &&
            reuseBitmap.config == android.graphics.Bitmap.Config.ARGB_8888
        ) {
            reuseBitmap.eraseColor(android.graphics.Color.TRANSPARENT)
            reuseBitmap
        } else {
            android.graphics.Bitmap.createBitmap(texW, texH, android.graphics.Bitmap.Config.ARGB_8888)
        }
        val canvas = android.graphics.Canvas(bmp)
        canvas.scale(texW / logicalW, texH / logicalH)

        val centerX = logicalW * 0.5f
        val centerY = logicalH * 0.5f
        val strokePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            shader = android.graphics.SweepGradient(centerX, centerY, sweepColors, sweepPositions)
        }
        val r = android.graphics.RectF()
        for (ring in 1..4) {
            val ringOutset = (1.2f + ring * 2.1f) * density
            val ringAlpha = (0.44f / ring).coerceIn(0.05f, 0.48f)
            val strokeW = (5.2f - ring * 0.9f).coerceAtLeast(1.2f) * density
            strokePaint.strokeWidth = strokeW
            strokePaint.alpha = (ringAlpha * 255f).roundToInt().coerceIn(1, 255)
            val rCorner = (cornerPx + ringOutset).coerceAtLeast(4f)
            r.set(padPx - ringOutset, padPx - ringOutset, padPx + w + ringOutset, padPx + h + ringOutset)
            canvas.drawRoundRect(r, rCorner, rCorner, strokePaint)
        }
        bmp
    }.getOrNull()

    fun applyRimRotation(deg: Float, cx: Float, cy: Float) {
        rotMatrix.setRotate(deg, cx, cy)
        rimLinearShader?.setLocalMatrix(rotMatrix)
    }
}

private val SharedFallbackCoverShaderCache by lazy { RoundedCoverShaderCache() }

/**
 * 圆角封面多光谱棱镜边缘色散光晕绘制引擎 (Chromatic Dispersion Edge Halo):
 * - 100% 还原 v1.5.6 原版视觉：7 层二次方柔和弥散三通道色散光晕 + 封面下方 4 层旋转棱镜圆角流光方框；
 * - 100% 硬件纹理渲染路径（单次离屏预烘焙纹理 + GPU 旋转与滤色贴图），
 *   0 每帧 JNI Shader 分配、0 SW Path Mask 软件路径光栅化增长，60Hz/120Hz 全速丝滑零掉帧。
 */
internal fun DrawScope.drawRoundedCoverEdgeDispersionHalo(
    cornerPx: Float,
    accentPrimary: Color,
    accentSecondary: Color,
    dispersionPhase: Float,
    haloPulse: Float,
    isPlaying: Boolean,
    playTransition: Float = if (isPlaying) 1f else 0f,
    shaderCache: RoundedCoverShaderCache = SharedFallbackCoverShaderCache
) {
    val w = size.width
    val h = size.height
    if (w <= 4f || h <= 4f) return
    val p = playTransition.coerceIn(0f, 1f)
    val cx = w * 0.5f
    val cy = h * 0.5f
    val activityBoost = 0.66f + 0.34f * p

    shaderCache.ensurePrepared(
        w = w,
        h = h,
        cornerPx = cornerPx,
        density = density,
        accentPrimary = accentPrimary,
        accentSecondary = accentSecondary
    )

    val dispAmp = (3.8f + 2.7f * p).dp.toPx() * haloPulse * 0.65f
    val cyanDx = cos(dispersionPhase) * dispAmp
    val cyanDy = sin(dispersionPhase) * dispAmp
    val magentaDx = cos(dispersionPhase + 2.094f) * dispAmp
    val magentaDy = sin(dispersionPhase + 2.094f) * dispAmp
    val violetDx = cos(dispersionPhase + 4.188f) * dispAmp
    val violetDy = sin(dispersionPhase + 4.188f) * dispAmp

    val deg = ((dispersionPhase * 180f / PI.toFloat()) % 360f + 360f) % 360f

    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        val rect = shaderCache.rectF

        // 1. 底部深邃悬浮立体暗影（0 每帧 Shader 分配）
        val shadowPaint = shaderCache.shadowPaint
        shadowPaint.alpha = ((0.68f + 0.32f * p) * 255f).roundToInt().coerceIn(0, 255)
        nc.drawCircle(cx, h * 0.58f, (w * 0.68f).coerceAtLeast(1f), shadowPaint)

        // 2. 沿圆角矩形边缘展开的 7 层二次方羽化三通道色散光场（预烘焙柔光纹理 + 3 次纯 GPU 贴图）
        val softHaloBmp = shaderCache.bakedSoftHaloBitmap
        if (softHaloBmp != null && !softHaloBmp.isRecycled) {
            val halfW = (w * 0.5f + shaderCache.haloPadPx) * haloPulse
            val halfH = (h * 0.5f + shaderCache.haloPadPx) * haloPulse

            val cyanPaint = shaderCache.cyanHaloPaint
            cyanPaint.alpha = (activityBoost * 255f).roundToInt().coerceIn(0, 255)
            rect.set(cx + cyanDx - halfW, cy + cyanDy - halfH, cx + cyanDx + halfW, cy + cyanDy + halfH)
            nc.drawBitmap(softHaloBmp, null, rect, cyanPaint)

            val magentaPaint = shaderCache.magentaHaloPaint
            magentaPaint.alpha = (activityBoost * 0.95f * 255f).roundToInt().coerceIn(0, 255)
            rect.set(cx + magentaDx - halfW, cy + magentaDy - halfH, cx + magentaDx + halfW, cy + magentaDy + halfH)
            nc.drawBitmap(softHaloBmp, null, rect, magentaPaint)

            val violetPaint = shaderCache.violetHaloPaint
            violetPaint.alpha = (activityBoost * 0.92f * 255f).roundToInt().coerceIn(0, 255)
            rect.set(cx + violetDx - halfW, cy + violetDy - halfH, cx + violetDx + halfW, cy + violetDy + halfH)
            nc.drawBitmap(softHaloBmp, null, rect, violetPaint)
        }

        // 3. 封面下方旋转的 4 层棱镜彩虹圆角方框（预烘焙纹理 + 纯 GPU 矩阵旋转，零 SW Path Mask）
        val frameBmp = shaderCache.bakedRotatingFrameBitmap
        if (frameBmp != null && !frameBmp.isRecycled) {
            val framePaint = shaderCache.rotatingFramePaint
            framePaint.alpha = (activityBoost * 255f).roundToInt().coerceIn(0, 255)
            val halfFrameW = (w * 0.5f + shaderCache.framePadPx) * haloPulse
            val halfFrameH = (h * 0.5f + shaderCache.framePadPx) * haloPulse
            nc.save()
            nc.translate(cx, cy)
            nc.rotate(deg)
            rect.set(-halfFrameW, -halfFrameH, halfFrameW, halfFrameH)
            nc.drawBitmap(frameBmp, null, rect, framePaint)
            nc.restore()
        }
    }
}

/**
 * 圆角封面表层 2.5D 棱镜色散折射倒角高光边 (Prismatic Chamfered Bevel Rim)
 * 全链路复用预编译 LinearGradient + LocalMatrix 旋转，100% 还原 v1.5.6 斜向棱镜扫光且 0 JNI 分配。
 */
internal fun DrawScope.drawRoundedCoverPrismaticRim(
    cornerPx: Float,
    accentPrimary: Color,
    accentSecondary: Color,
    dispersionPhase: Float,
    isPlaying: Boolean,
    playTransition: Float = if (isPlaying) 1f else 0f,
    shaderCache: RoundedCoverShaderCache = SharedFallbackCoverShaderCache
) {
    val w = size.width
    val h = size.height
    if (w <= 4f || h <= 4f) return
    val p = playTransition.coerceIn(0f, 1f)
    val cx = w * 0.5f
    val cy = h * 0.5f

    shaderCache.ensurePrepared(
        w = w,
        h = h,
        cornerPx = cornerPx,
        density = density,
        accentPrimary = accentPrimary,
        accentSecondary = accentSecondary
    )

    val deg = ((dispersionPhase * 180f / PI.toFloat()) % 360f + 360f) % 360f
    val halfStroke = 0.9f * density
    val innerInset = 2.4f * density

    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        val rect = shaderCache.rectF

        // 1. 表层微受光柔面与暗角
        nc.drawRect(0f, 0f, w, h, shaderCache.surfaceSheenPaint)

        // 2. 外沿多光谱棱镜色散折射高光边框（预编译 LinearGradient + LocalMatrix 旋转）
        shaderCache.applyRimRotation(deg, cx, cy)
        val outerPaint = shaderCache.outerRimPaint
        outerPaint.alpha = ((0.66f + 0.34f * p) * 255f).roundToInt().coerceIn(0, 255)
        rect.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke)
        val outerR = (cornerPx - halfStroke).coerceAtLeast(2f)
        nc.drawRoundRect(rect, outerR, outerR, outerPaint)

        // 3. 内侧晶莹次级折射细线
        rect.set(innerInset, innerInset, w - innerInset, h - innerInset)
        val innerR = (cornerPx - innerInset).coerceAtLeast(2f)
        nc.drawRoundRect(rect, innerR, innerR, shaderCache.innerRimPaint)
    }
}

@Composable
internal fun StaticRoundedSquareCoverView(
    coverUrl: String,
    isPlaying: Boolean,
    accentColor: Color,
    secondaryAccentColor: Color = ConceptCyanAccent,
    motionState: RoundedCoverMotionState? = null,
    coverSize: androidx.compose.ui.unit.Dp = 276.dp,
    cornerRadius: androidx.compose.ui.unit.Dp = 30.dp
) {
    val resolvedMotionState = motionState ?: rememberRoundedCoverMotionState(
        isPlaying = isPlaying,
        songKey = coverUrl
    )
    // 颜色渐变稳定后（180ms 防抖）执行单次精确同步补绘：
    // 过渡期不高频重烘焙 512x512 棱镜方框，稳态/暂停/减弱动态下确保 100% 精准命中最终封面主题色
    val finalColorSyncRevision = remember { mutableIntStateOf(0) }
    val primaryExactArgb = accentColor.toArgb()
    val secondaryExactArgb = secondaryAccentColor.toArgb()
    val latestAccentColorState = rememberUpdatedState(accentColor)
    val latestSecondaryAccentColorState = rememberUpdatedState(secondaryAccentColor)
    LaunchedEffect(primaryExactArgb, secondaryExactArgb, resolvedMotionState) {
        kotlinx.coroutines.delay(180L)
        if (resolvedMotionState.shaderCache.hasPendingColorUpdate(
                latestAccentColorState.value,
                latestSecondaryAccentColorState.value
            )
        ) {
            resolvedMotionState.shaderCache.requestExactColorSync()
            finalColorSyncRevision.intValue++
        }
    }

    // 100% 延迟至 graphicsLayer / drawBehind / drawWithContent 绘制阶段读取相位、缩放与主题色，播放期 0 次重组
    Box(
        modifier = Modifier
            .size(coverSize)
            .graphicsLayer {
                val s = resolvedMotionState.coverScale
                scaleX = s
                scaleY = s
                clip = false
            }
            .drawBehind {
                @Suppress("UNUSED_VARIABLE")
                val syncRev = finalColorSyncRevision.intValue
                drawRoundedCoverEdgeDispersionHalo(
                    cornerPx = cornerRadius.toPx(),
                    accentPrimary = latestAccentColorState.value,
                    accentSecondary = latestSecondaryAccentColorState.value,
                    dispersionPhase = resolvedMotionState.dispersionPhase,
                    haloPulse = resolvedMotionState.haloPulse,
                    isPlaying = isPlaying,
                    playTransition = resolvedMotionState.playTransition,
                    shaderCache = resolvedMotionState.shaderCache
                )
            }
            .clip(RoundedCornerShape(cornerRadius))
            .background(Color(0xFF151A26))
            .drawWithContent {
                @Suppress("UNUSED_VARIABLE")
                val syncRev = finalColorSyncRevision.intValue
                drawContent()
                drawRoundedCoverPrismaticRim(
                    cornerPx = cornerRadius.toPx(),
                    accentPrimary = latestAccentColorState.value,
                    accentSecondary = latestSecondaryAccentColorState.value,
                    dispersionPhase = resolvedMotionState.dispersionPhase,
                    isPlaying = isPlaying,
                    playTransition = resolvedMotionState.playTransition,
                    shaderCache = resolvedMotionState.shaderCache
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Crossfade(
            targetState = coverUrl,
            animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
            label = "squareCoverArtworkCrossfade"
        ) { activeCoverUrl ->
            val squareCoverModel = rememberOptimizedAsyncImageModel(
                rawUrl = activeCoverUrl,
                sizePx = 640,
                targetCdnSize = "480"
            )
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                if (squareCoverModel != null) {
                    AsyncImage(
                        model = squareCoverModel,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.4f),
                        modifier = Modifier.size(68.dp)
                    )
                }
            }
        }
    }
}
