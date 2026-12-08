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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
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
private val bakedVinylDiscLock = Any()
@Volatile
private var bakedVinylDiscTexture: ImageBitmap? = null

private fun getOrBakeVinylDiscTexture(): ImageBitmap {
    bakedVinylDiscTexture?.let { return it }
    synchronized(bakedVinylDiscLock) {
        bakedVinylDiscTexture?.let { return it }
        val texSize = 384
        val bitmap = android.graphics.Bitmap.createBitmap(texSize, texSize, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val cx = texSize / 2f
        val cy = texSize / 2f
        val radius = texSize / 2f

        val fillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.DITHER_FLAG)
        fillPaint.shader = android.graphics.RadialGradient(
            cx,
            cy,
            radius,
            intArrayOf(0xFF1E222B.toInt(), 0xFF101217.toInt(), 0xFF08090C.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, fillPaint)

        val sheenPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        sheenPaint.shader = android.graphics.SweepGradient(
            cx,
            cy,
            intArrayOf(
                Color.White.copy(alpha = 0.01f).toArgb(),
                Color.White.copy(alpha = 0.11f).toArgb(),
                Color.White.copy(alpha = 0.01f).toArgb(),
                Color.White.copy(alpha = 0.01f).toArgb(),
                Color.White.copy(alpha = 0.11f).toArgb(),
                Color.White.copy(alpha = 0.01f).toArgb(),
                Color.White.copy(alpha = 0.01f).toArgb()
            ),
            floatArrayOf(0.00f, 0.08f, 0.16f, 0.50f, 0.58f, 0.66f, 1.00f)
        )
        canvas.drawCircle(cx, cy, radius * 0.98f, sheenPaint)

        val groovePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
        }
        val innerR = radius * 0.64f
        val outerR = radius * 0.95f
        val step = (outerR - innerR) / 14f
        val pxScale = texSize / 266f
        for (i in 0..13) {
            val r = innerR + i * step
            val alpha = when {
                i == 0 || i == 13 -> 0.12f
                i % 4 == 0 -> 0.09f
                else -> 0.035f
            }
            groovePaint.color = Color.White.copy(alpha = alpha).toArgb()
            groovePaint.strokeWidth = (if (i % 4 == 0) 1.1f else 0.6f) * pxScale
            canvas.drawCircle(cx, cy, r, groovePaint)
        }

        val rimPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 2.0f * pxScale
            shader = android.graphics.LinearGradient(
                0f,
                0f,
                texSize.toFloat(),
                texSize.toFloat(),
                intArrayOf(
                    VipGold.copy(alpha = 0.65f).toArgb(),
                    ConceptPrimary.copy(alpha = 0.45f).toArgb(),
                    VipGold.copy(alpha = 0.65f).toArgb()
                ),
                null,
                android.graphics.Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius * 0.625f, rimPaint)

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
    scale: Float = 1f
) {
    val s = scale.coerceIn(0.50f, 1.60f)
    // 液压阻尼唱臂动画（Hydraulic Damped Tonearm）：
    // - 0f 为暂停态：唱臂垂直优雅停靠在右侧唱臂托架上，完全脱离黑胶盘面；
    // - 24f 为播放态：唱臂顺时针平稳旋入黑胶黄金声轨区；
    val HydraulicTonearmPlayEasing = remember { CubicBezierEasing(0.22f, 0.88f, 0.24f, 1.0f) }
    val HydraulicTonearmPauseEasing = remember { CubicBezierEasing(0.42f, 0.04f, 0.22f, 1.0f) }
    // 将唱臂旋转与抬臂高度保持为 State<Float>，仅在 drawWithCache 的 onDrawBehind 阶段读取，实现 1260ms 启停过渡 0 重组、0 Path/Brush 分配
    val armAngleState = animateFloatAsState(
        targetValue = if (isPlaying) 24f else 0f,
        animationSpec = if (isPlaying) {
            tween(durationMillis = 640, easing = HydraulicTonearmPlayEasing)
        } else {
            tween(durationMillis = 1260, easing = HydraulicTonearmPauseEasing)
        },
        label = "masterTonearmAngle"
    )
    // 抬臂高度状态：暂停移开时先柔顺抬起唱臂（投影拉远柔化），落针时贴合盘面
    val stylusLiftState = animateFloatAsState(
        targetValue = if (isPlaying) 0f else 1f,
        animationSpec = if (isPlaying) {
            tween(durationMillis = 480, easing = FastOutSlowInEasing)
        } else {
            tween(durationMillis = 620, easing = FastOutSlowInEasing)
        },
        label = "masterStylusLift"
    )
    val outerGlowBrush = remember {
        Brush.radialGradient(
            colors = listOf(
                Color(0xFF222836).copy(alpha = 0.45f),
                Color(0xFF0E121B).copy(alpha = 0.75f)
            )
        )
    }

    Box(
        modifier = Modifier.size(width = (312f * s).dp, height = (296f * s).dp),
        contentAlignment = Alignment.Center
    ) {
        // 黑胶主盘体略微左偏 (-8.dp * s)，为右侧精密液压唱臂与驻停托架留出黄金机械空间
        // 使用 2D 径向柔光阴影替代 28dp 硬件 3D Shadow，消除 834px 级高开销 HWUI 阴影网格，视觉同样深邃通透
        Box(
            modifier = Modifier
                .offset(x = (-8f * s).dp)
                .size((278f * s).dp)
                .drawWithCache {
                    val c = Offset(size.width * 0.5f, size.height * 0.54f)
                    val r = (size.minDimension * 0.62f).coerceAtLeast(1f)
                    val ambientHalo = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.00f to accentColor.copy(alpha = 0.34f),
                            0.72f to Color.Black.copy(alpha = 0.44f),
                            1.00f to Color.Transparent
                        ),
                        center = c,
                        radius = r
                    )
                    onDrawBehind {
                        drawCircle(brush = ambientHalo, radius = r, center = c)
                    }
                }
                .clip(CircleShape)
                .background(outerGlowBrush)
        )

        val bakedVinylBitmap = remember {
            getOrBakeVinylDiscTexture()
        }

        Box(
            modifier = Modifier
                .offset(x = (-8f * s).dp)
                .size((266f * s).dp)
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

            Box(
                modifier = Modifier
                    .size((164f * s).dp)
                    .clip(CircleShape)
                    .background(Color(0xFF181C26)),
                contentAlignment = Alignment.Center
            ) {
                Crossfade(
                    targetState = coverUrl,
                    animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
                    label = "vinylCoverArtworkCrossfade"
                ) { activeCoverUrl ->
                    val turntableCoverModel = rememberOptimizedAsyncImageModel(
                        rawUrl = activeCoverUrl,
                        sizePx = 512,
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
                                tint = Color.White.copy(alpha = 0.4f),
                                modifier = Modifier.size((54f * s).dp)
                            )
                        }
                    }
                }

                Spacer(
                    modifier = Modifier
                        .size((28f * s).dp)
                        .drawBehind {
                            val r = size.minDimension * 0.5f
                            drawCircle(color = Color(0xAA0A0D14), radius = r)
                            drawCircle(color = Color(0xFF07090E), radius = r * (10f / 28f))
                        }
                )
            }
        }

        // 右上精密液压平衡唱臂组件（独立 graphicsLayer RenderNode 隔离静态唱臂 + 仅在 stylusLift 变动时重建阴影路径，播放期 0 贝塞尔重构）
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { }
                .drawWithCache {
                    fun Float.sdp(): Float = (this * s).dp.toPx()
                    val pivot = Offset(size.width - 24f.sdp(), 34f.sdp())
                    val cradleCenter = Offset(pivot.x - 2f.sdp(), pivot.y + 72f.sdp())
                    val cradleArcTopLeft = Offset(cradleCenter.x - 5.5f.sdp(), cradleCenter.y - 5.5f.sdp())
                    val cradleArcSize = Size(11f.sdp(), 11f.sdp())
                    val cradleStroke = Stroke(width = 1.8f.sdp(), cap = StrokeCap.Round)
                    val pivotBaseBrush = Brush.radialGradient(
                        colors = listOf(Color(0xFF3E4759), Color(0xFF1A202C)),
                        center = pivot,
                        radius = 18f.sdp().coerceAtLeast(1f)
                    )
                    val pivotRimStroke = Stroke(width = 1f.sdp())
                    val weightEnd = Offset(pivot.x + 2f.sdp(), pivot.y - 23f.sdp())
                    val weightBrush = Brush.horizontalGradient(
                        listOf(Color(0xFF222836), Color(0xFF475569), Color(0xFF1E2430))
                    )
                    val weightTopLeft = Offset(pivot.x - 6f.sdp(), weightEnd.y)
                    val weightSize = Size(14f.sdp(), 11f.sdp())
                    val weightCorner = CornerRadius(3f.sdp(), 3f.sdp())
                    val armEnd = Offset(pivot.x - 4f.sdp(), pivot.y + 104f.sdp())
                    val sCurvePath = Path().apply {
                        moveTo(pivot.x, pivot.y)
                        cubicTo(
                            pivot.x + 5f.sdp(), pivot.y + 34f.sdp(),
                            pivot.x - 8f.sdp(), pivot.y + 68f.sdp(),
                            armEnd.x, armEnd.y
                        )
                    }
                    val shadowPath = Path()
                    val armMetalBrush = Brush.linearGradient(
                        colors = listOf(Color(0xFFF1F5F9), Color(0xFF94A3B8), Color(0xFFE2E8F0)),
                        start = pivot,
                        end = armEnd
                    )
                    val armStroke = Stroke(width = 3.8f.sdp(), cap = StrokeCap.Round)
                    val headTip = Offset(armEnd.x - 8f.sdp(), armEnd.y + 16f.sdp())
                    val goldLineStart = Offset(armEnd.x - 1.5f.sdp(), armEnd.y + 3f.sdp())
                    val goldLineEnd = Offset(headTip.x + 1.5f.sdp(), headTip.y - 2.5f.sdp())
                    val pivotCapBrush = Brush.linearGradient(
                        listOf(Color(0xFFF1F5F9), Color(0xFF64748B))
                    )
                    val unitPx = s.dp.toPx()
                    var cachedLift = Float.NaN
                    var cachedShadowStroke = Stroke(width = 5.8f * unitPx, cap = StrokeCap.Round)

                    onDrawBehind {
                        if (size.minDimension <= 2f) return@onDrawBehind
                        val armAngle = armAngleState.value
                        val stylusLift = stylusLiftState.value

                        // 1. 右侧唱臂驻停托架
                        drawCircle(color = Color(0xFF121722).copy(alpha = 0.85f), radius = 7.5f * unitPx, center = cradleCenter)
                        drawArc(
                            color = Color(0xFF94A3B8).copy(alpha = 0.65f),
                            startAngle = 15f,
                            sweepAngle = 150f,
                            useCenter = false,
                            topLeft = cradleArcTopLeft,
                            size = cradleArcSize,
                            style = cradleStroke
                        )

                        // 2. 唱臂金属轴承底座
                        drawCircle(color = Color(0xFF080B12).copy(alpha = 0.72f), radius = 21f * unitPx, center = pivot)
                        drawCircle(brush = pivotBaseBrush, radius = 17f * unitPx, center = pivot)
                        drawCircle(color = Color.White.copy(alpha = 0.24f), radius = 17f * unitPx, center = pivot, style = pivotRimStroke)

                        // 3. 液压旋转唱臂主体
                        rotate(degrees = armAngle, pivot = pivot) {
                            drawLine(
                                color = Color(0xFF78849B),
                                start = pivot,
                                end = weightEnd,
                                strokeWidth = 5.5f * unitPx,
                                cap = StrokeCap.Round
                            )
                            drawRoundRect(
                                brush = weightBrush,
                                topLeft = weightTopLeft,
                                size = weightSize,
                                cornerRadius = weightCorner
                            )

                            if (cachedLift != stylusLift) {
                                cachedLift = stylusLift
                                val shadowDx = (-2f - 2.5f * stylusLift) * unitPx
                                val shadowDy = (4f + 3.5f * stylusLift) * unitPx
                                shadowPath.reset()
                                shadowPath.moveTo(pivot.x + shadowDx * 0.3f, pivot.y + shadowDy * 0.3f)
                                shadowPath.cubicTo(
                                    pivot.x + 5f * unitPx + shadowDx, pivot.y + 34f * unitPx + shadowDy,
                                    pivot.x - 8f * unitPx + shadowDx, pivot.y + 68f * unitPx + shadowDy,
                                    armEnd.x + shadowDx, armEnd.y + shadowDy
                                )
                                cachedShadowStroke = Stroke(
                                    width = (5.8f + 1.5f * stylusLift) * unitPx,
                                    cap = StrokeCap.Round
                                )
                            }
                            drawPath(
                                path = shadowPath,
                                color = Color.Black.copy(alpha = 0.42f - 0.14f * stylusLift),
                                style = cachedShadowStroke
                            )

                            drawPath(path = sCurvePath, brush = armMetalBrush, style = armStroke)
                            drawLine(color = Color(0xFF1E293B), start = armEnd, end = headTip, strokeWidth = 7.8f * unitPx, cap = StrokeCap.Round)
                            drawLine(color = VipGold, start = goldLineStart, end = goldLineEnd, strokeWidth = 2.2f * unitPx, cap = StrokeCap.Round)
                            drawCircle(
                                color = lerp(ConceptCyanAccent, Color.White.copy(alpha = 0.45f), stylusLift),
                                radius = (2.6f - 0.4f * stylusLift) * unitPx,
                                center = headTip
                            )
                        }

                        // 4. 轴承中心高光顶盖
                        drawCircle(brush = pivotCapBrush, radius = 7.2f * unitPx, center = pivot)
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
    private var lastPrimaryQuantArgb: Int = 0
    private var lastSecondaryQuantArgb: Int = 0
    private var lastColorBakeNanos: Long = 0L
    private var lastWidth: Float = -1f
    private var lastHeight: Float = -1f
    private var lastCornerPx: Float = -1f
    private var lastDensity: Float = -1f

    companion object {
        private const val RGB_QUANTIZE_MASK: Int = 0xFFF8F8F8.toInt()
        private const val MIN_COLOR_REBAKE_INTERVAL_NANOS: Long = 80_000_000L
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

    fun hasPendingColorUpdate(
        accentPrimary: Color,
        accentSecondary: Color
    ): Boolean {
        if (shadowShader == null) return false
        val pQuant = accentPrimary.toArgb() and RGB_QUANTIZE_MASK
        val sQuant = accentSecondary.toArgb() and RGB_QUANTIZE_MASK
        return pQuant != lastPrimaryQuantArgb || sQuant != lastSecondaryQuantArgb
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
        val pQuant = accentPrimary.toArgb() and RGB_QUANTIZE_MASK
        val sQuant = accentSecondary.toArgb() and RGB_QUANTIZE_MASK
        val geometrySame = kotlin.math.abs(w - lastWidth) < 0.5f &&
            kotlin.math.abs(h - lastHeight) < 0.5f &&
            kotlin.math.abs(cornerPx - lastCornerPx) < 0.5f &&
            kotlin.math.abs(density - lastDensity) < 0.01f
        if (shadowShader != null &&
            pQuant == lastPrimaryQuantArgb &&
            sQuant == lastSecondaryQuantArgb &&
            geometrySame
        ) {
            return
        }
        val nowNanos = System.nanoTime()
        if (!forceRebuild &&
            shadowShader != null &&
            geometrySame &&
            (nowNanos - lastColorBakeNanos) < MIN_COLOR_REBAKE_INTERVAL_NANOS
        ) {
            return
        }
        val needRebakeHaloGeometry = bakedSoftHaloBitmap == null || !geometrySame
        lastColorBakeNanos = nowNanos
        lastPrimaryQuantArgb = pQuant
        lastSecondaryQuantArgb = sQuant
        lastWidth = w
        lastHeight = h
        lastCornerPx = cornerPx
        lastDensity = density

        // v1.5.6 原版三原色高明度棱镜色散光谱通道
        val prismCyan = lerp(lerp(accentSecondary, Color(0xFF00F0FF), 0.62f), Color.White, 0.22f)
        val prismMagenta = lerp(lerp(accentPrimary, Color(0xFFFF3E8E), 0.56f), Color.White, 0.20f)
        val prismViolet = lerp(lerp(lerp(accentPrimary, accentSecondary, 0.5f), Color(0xFFA29BFE), 0.58f), Color.White, 0.22f)
        val prismGold = lerp(lerp(accentPrimary, Color(0xFFFFD166), 0.48f), Color.White, 0.20f)
        val deepShadowColor = lerp(accentPrimary, Color.Black, 0.68f)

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

        val cx = w * 0.5f
        val cy = h * 0.5f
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

        // 1. 仅在尺寸/圆角变化时烘焙 7 层二次方羽化纯白边缘光晕模板（256px，~256KB）
        haloPadPx = 30f * density
        if (needRebakeHaloGeometry) {
            bakedSoftHaloBitmap = bakeSoftDispersionHaloMask(
                w = w,
                h = h,
                cornerPx = cornerPx,
                density = density,
                padPx = haloPadPx,
                reuseBitmap = bakedSoftHaloBitmap
            )
        }

        // 2. 切歌主题色或尺寸变更时单次烘焙 4 层旋转棱镜彩虹圆角方框纹理（<= 512px，0 播放期 SW Path Mask）
        framePadPx = 14f * density
        bakedRotatingFrameBitmap = bakeRotatingPrismaticFrame(
            w = w,
            h = h,
            cornerPx = cornerPx,
            density = density,
            padPx = framePadPx,
            reuseBitmap = bakedRotatingFrameBitmap,
            sweepColors = intArrayOf(
                prismCyanArgb,
                lerp(accentPrimary, Color.White, 0.18f).toArgb(),
                prismMagentaArgb,
                prismGold.toArgb(),
                prismVioletArgb,
                lerp(accentSecondary, Color.White, 0.18f).toArgb(),
                Color.White.copy(alpha = 0.94f).toArgb(),
                prismCyanArgb
            ),
            sweepPositions = floatArrayOf(0.00f, 0.16f, 0.33f, 0.50f, 0.66f, 0.83f, 0.92f, 1.00f)
        )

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

        // 3. v1.5.6 原版表层 2.5D 对角扫光棱镜高光边（预编译 LinearGradient + 每帧 LocalMatrix 旋转）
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
    // 颜色渐变结束后补绘一次最终帧：避免暂停/减弱动效时因 80ms 重烘焙节流凝固在中间过渡色
    val finalColorSyncRevision = remember { mutableIntStateOf(0) }
    val primaryQuantKey = accentColor.toArgb() and 0xFFF8F8F8.toInt()
    val secondaryQuantKey = secondaryAccentColor.toArgb() and 0xFFF8F8F8.toInt()
    LaunchedEffect(primaryQuantKey, secondaryQuantKey, resolvedMotionState) {
        kotlinx.coroutines.delay(96L)
        if (resolvedMotionState.shaderCache.hasPendingColorUpdate(accentColor, secondaryAccentColor)) {
            finalColorSyncRevision.intValue++
        }
    }

    // 100% 延迟至 graphicsLayer / drawBehind / drawWithContent 绘制阶段读取相位与缩放，120Hz 播放全程 0 次重组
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
                    accentPrimary = accentColor,
                    accentSecondary = secondaryAccentColor,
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
                    accentPrimary = accentColor,
                    accentSecondary = secondaryAccentColor,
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
