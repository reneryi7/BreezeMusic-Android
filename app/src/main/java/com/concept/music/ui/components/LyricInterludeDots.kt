package com.concept.music.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.roundToInt
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.concept.music.data.model.LyricTimeline
import com.concept.music.data.model.LyricTimelineItem
import com.concept.music.ui.theme.rememberIsScreenActiveAndVisible
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * 单颗间奏圆点的 C1 连续流光数学参数快照（纯函数计算，可独立单元测试）：
 *
 * 采用「外推羽化渐变带 + TileMode.Clamp」模型：
 * 渐变带总宽 [bandWidthRatio]（以单颗圆点直径 D 为单位）随 [dotProgress] ∈ [0, 1]
 * 从完全位于圆点左侧之外（endX = xLeft）连续平移至完全位于圆点右侧之外（startX = xRight）。
 *
 * - 当 dotProgress == 0f：整个圆点 [xLeft, xRight] 严格落于渐变带右侧 Clamp 区 -> 100% 纯 dimColor；
 * - 当 dotProgress ∈ (0f, 1f)：流光高亮锋面强度按 sin(p * π) 柔和绽放并在 p -> 1 时平滑归零融入主色；
 * - 当 dotProgress == 1f：整个圆点 [xLeft, xRight] 严格落于渐变带左侧 Clamp 区 -> 100% 纯 activePrimaryColor；
 *
 * 彻底消除传统 `if (p < 1f) Brush else SolidColor` 造成的最后一帧灰边突灭与色相瞬切。
 */
internal data class InterludeDotContinuousState(
    val dotProgress: Float,
    /** 渐变带左边界相对于圆点左边缘的归一化位置（单位：圆点直径 D；p=1 时为 1.0f） */
    val gradStartRatio: Float,
    /** 渐变带右边界相对于圆点左边缘的归一化位置（单位：圆点直径 D；p=0 时为 0.0f） */
    val gradEndRatio: Float,
    /** 流光高光锋面中副色的混合权重 [0, 0.78]，在 p=0 与 p=1 处严格收敛至 0f */
    val crestSecondaryMix: Float,
    /** 柔光外晕强度 [0, 1]，随点亮弧线与呼吸波 C1 连续变化 */
    val glowStrength: Float,
    /** 圆点弹性缩放倍数 */
    val scale: Float,
    /** 圆点垂直轻盈悬浮位移（单位：圆点半径 R） */
    val offsetYRadiusRatio: Float
)

internal const val INTERLUDE_DOT_GRADIENT_BAND_RATIO = 0.72f

internal fun evaluateInterludeDotState(
    overallProgress: Float,
    dotIndex: Int,
    breathPhaseRad: Double,
    breathAmplitude: Float
): InterludeDotContinuousState {
    val clampedOverall = overallProgress.coerceIn(0f, 1f)
    val p = (clampedOverall * 3f - dotIndex).coerceIn(0f, 1f)
    val band = INTERLUDE_DOT_GRADIENT_BAND_RATIO

    // 当 p=0 -> [-band, 0]；当 p=1 -> [1, 1 + band]，边界绝对连续无突变
    val gradStartRatio = -band + p * (1f + band)
    val gradEndRatio = gradStartRatio + band

    // 流光峰在 p=0 与 p=1 处平滑归零，保证收尾前已完全融入 activePrimaryColor
    val activeArc = sin(p * PI).toFloat().coerceAtLeast(0f)
    val crestSecondaryMix = (activeArc * 0.78f).coerceIn(0f, 0.78f)

    // 连续正弦呼吸波（无周期重置）
    val phaseSin = sin(breathPhaseRad - dotIndex * 0.92).toFloat()
    val breathWave = (phaseSin + 1f) * 0.5f
    val amp = breathAmplitude.coerceIn(0f, 1f)

    val glowStrength = (activeArc * 0.62f + p * (0.30f + 0.42f * breathWave * amp)).coerceIn(0f, 1f)
    val scale = 0.88f + 0.14f * p + 0.08f * activeArc + 0.05f * breathWave * p * amp
    val offsetYRadiusRatio = (-0.42f * activeArc - 0.28f * (0.30f + 0.70f * p) * phaseSin * amp)

    return InterludeDotContinuousState(
        dotProgress = p,
        gradStartRatio = gradStartRatio,
        gradEndRatio = gradEndRatio,
        crestSecondaryMix = crestSecondaryMix,
        glowStrength = glowStrength,
        scale = scale,
        offsetYRadiusRatio = offsetYRadiusRatio
    )
}

/**
 * 采样圆点在水平归一化位置 [sampleX] ∈ [0, 1] 处的精确理论色彩（供自动化测试检验相邻帧绝对连续性）。
 */
internal fun sampleInterludeDotColorAt(
    state: InterludeDotContinuousState,
    sampleX: Float,
    activePrimaryColor: Color,
    activeSecondaryColor: Color,
    dimColor: Color
): Color {
    val span = (state.gradEndRatio - state.gradStartRatio).coerceAtLeast(1e-5f)
    val u = ((sampleX - state.gradStartRatio) / span).coerceIn(0f, 1f)
    val crestColor = lerp(activePrimaryColor, activeSecondaryColor, state.crestSecondaryMix)
    val crestPos = 0.44f
    return if (u <= crestPos) {
        lerp(activePrimaryColor, crestColor, (u / crestPos).coerceIn(0f, 1f))
    } else {
        lerp(crestColor, dimColor, ((u - crestPos) / (1f - crestPos)).coerceIn(0f, 1f))
    }
}

/**
 * 精准按时间轴边界休眠唤醒的当前活跃节点索引追踪器（超低功耗）：
 * - 在歌词演唱期与间奏期均无需 120Hz 轮询驱动列表重组；
 * - 仅在跨越相邻节点（Vocal <-> Interlude）的精确时间边界时唤醒一次，
 *   并在暂停或不可见时立即休眠，确保 0 后台唤醒。
 */
@Composable
internal fun rememberActiveTimelineIndex(
    timeline: LyricTimeline,
    currentLyricIndex: Int,
    currentPositionMs: Long,
    isPlaying: Boolean,
    isRenderActive: Boolean = true,
    positionProvider: () -> Long,
    isScreenVisible: Boolean = rememberIsScreenActiveAndVisible()
): Int {
    val effectiveRenderActive = isRenderActive && isScreenVisible
    val latestProvider by rememberUpdatedState(positionProvider)
    var activeIndex by remember(timeline) {
        mutableIntStateOf(timeline.getItemIndexAt(latestProvider()))
    }

    // 外部歌词索引或拖动定位变化时立即同步
    LaunchedEffect(timeline, currentLyricIndex, currentPositionMs) {
        activeIndex = timeline.getItemIndexAt(latestProvider())
    }

    // 仅在播放且页面前后台均可见时按“下一时间轴边界”精准休眠唤醒；后台/息屏立即停帧省电
    LaunchedEffect(timeline, isPlaying, effectiveRenderActive) {
        val nowPos = latestProvider()
        activeIndex = timeline.getItemIndexAt(nowPos)
        if (!isPlaying || !effectiveRenderActive || timeline.isEmpty) return@LaunchedEffect

        while (isActive) {
            val pos = latestProvider()
            val resolved = timeline.getItemIndexAt(pos)
            if (resolved != activeIndex) {
                activeIndex = resolved
            }
            val nextBoundary = timeline.nextBoundaryMsAfter(pos)
            val sleepMs = if (nextBoundary != null) {
                // 留 18ms 余量确保越过边界，并限制最长 1000ms 以自动兼容倍速播放与 Seek
                ((nextBoundary - pos) + 18L).coerceIn(28L, 1_000L)
            } else {
                1_000L
            }
            delay(sleepMs)
        }
    }

    return activeIndex
}

/**
 * 零跳变矢量三点流光渲染核心 (SeamlessInterludeDots)：
 * - 纯 Canvas 矢量渲染（消除 Text("●") 字体左右留白与 Brush/SolidColor 切换闪烁）；
 * - Draw-Phase 延迟读取进度与呼吸相角，动画运行期 0 次 Recomposition；
 * - 严格受 [isRenderActive] 与屏幕交互状态门控：离页、遮挡、息屏、暂停、或非当前激活行时立即停帧 (0 FPS)。
 */
@Composable
internal fun SeamlessInterludeDots(
    progressProvider: () -> Float,
    isActiveLine: Boolean,
    isPlaying: Boolean,
    isRenderActive: Boolean = true,
    dotDiameterDp: Dp = 10.dp,
    dotSpacingDp: Dp = 10.dp,
    activePrimaryColor: Color,
    activeSecondaryColor: Color,
    inactiveColor: Color = Color.White.copy(alpha = 0.42f),
    modifier: Modifier = Modifier
) {
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val effectiveRenderActive = isRenderActive && isScreenVisible
    val latestProgressProvider by rememberUpdatedState(progressProvider)

    var breathPhaseRad by remember { mutableDoubleStateOf(0.0) }
    var breathAmplitude by remember { mutableFloatStateOf(if (isActiveLine && isPlaying) 1f else 0f) }
    var frameTick by remember { mutableLongStateOf(0L) }

    // 仅在当前行处于激活间奏且页面可见时运行轻量原生满帧（120 FPS）Draw-Phase 帧驱动；暂停时平滑阻尼归零后自动退出
    LaunchedEffect(isActiveLine, isPlaying, effectiveRenderActive) {
        if (!isActiveLine || !effectiveRenderActive) {
            if (!isActiveLine) {
                breathAmplitude = 0f
            }
            frameTick++
            return@LaunchedEffect
        }
        val shouldDrive = isPlaying || breathAmplitude > 0.005f
        if (!shouldDrive) {
            frameTick++
            return@LaunchedEffect
        }

        var lastNanos = 0L
        val angularVelocity = 4.65 // rad/s (~1.35s 柔和呼吸节奏，无界 Double 永不重置)

        while (isActive) {
            var keepRunning = false
            withFrameNanos { nanos ->
                val dt = if (lastNanos == 0L) 0.0083f else ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.08f)
                lastNanos = nanos

                val targetAmp = if (isPlaying) 1f else 0f
                val rate = if (targetAmp > breathAmplitude) 5.5f else 4.2f
                val step = 1f - exp((-rate * dt).toDouble()).toFloat()
                breathAmplitude = (breathAmplitude + (targetAmp - breathAmplitude) * step).coerceIn(0f, 1f)

                if (breathAmplitude > 0.002f) {
                    breathPhaseRad += dt.toDouble() * angularVelocity * breathAmplitude.toDouble()
                    keepRunning = true
                }
                frameTick++
            }
            if (!isPlaying && !keepRunning) break
        }
    }

    // 为外发光晕与上下呼吸预留安全画布边距，绝不裁切光晕
    val canvasWidth = dotDiameterDp * 3 + dotSpacingDp * 2 + dotDiameterDp * 2.2f
    val canvasHeight = dotDiameterDp * 2.8f

    // 预构建零分配原生 Shader 池（单位空间 LinearGradient + RadialGradient + 复用 Matrix/Paint），彻底消除 120Hz 每帧 6 次 Brush/JNI Shader 堆分配
    val shaderPool = remember(activePrimaryColor, activeSecondaryColor, inactiveColor) {
        val primaryArgb = activePrimaryColor.toArgb()
        val inactiveArgb = inactiveColor.toArgb()
        val stops = floatArrayOf(0.00f, 0.44f, 1.00f)
        val buckets = 16
        val bodyShaders = Array(buckets + 1) { idx ->
            val mix = (idx / buckets.toFloat()) * 0.78f
            val crestArgb = lerp(activePrimaryColor, activeSecondaryColor, mix).toArgb()
            android.graphics.LinearGradient(
                0f, 0f, 1f, 0f,
                intArrayOf(primaryArgb, crestArgb, inactiveArgb),
                stops,
                android.graphics.Shader.TileMode.CLAMP
            )
        }
        val haloShaders = Array(5) { idx ->
            val mix = (idx / 4f) * 0.39f
            val haloColor = lerp(activePrimaryColor, activeSecondaryColor, mix)
            android.graphics.RadialGradient(
                0f, 0f, 1f,
                intArrayOf(
                    haloColor.copy(alpha = 0.50f).toArgb(),
                    activePrimaryColor.copy(alpha = 0.20f).toArgb(),
                    0
                ),
                floatArrayOf(0.00f, 0.48f, 1.00f),
                android.graphics.Shader.TileMode.CLAMP
            )
        }
        object {
            val bodies = bodyShaders
            val halos = haloShaders
            val bodyPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            val haloPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            val matrix = android.graphics.Matrix()
        }
    }

    Canvas(
        modifier = modifier
            .width(canvasWidth)
            .height(canvasHeight)
    ) {
        // 仅在 Draw-Phase 读取 frameTick 与 progress，确保 0 Recomposition
        @Suppress("UNUSED_VARIABLE")
        val tick = frameTick
        val w = size.width
        val h = size.height
        if (w <= 2f || h <= 2f) return@Canvas

        val baseRadius = (dotDiameterDp.toPx() * 0.5f).coerceAtLeast(1.5f)
        val spacingPx = dotSpacingDp.toPx()
        val pitch = baseRadius * 2f + spacingPx
        val centerXBase = w * 0.5f - pitch
        val centerYBase = h * 0.5f

        if (!isActiveLine) {
            // 非激活态（常驻于歌词流中的过去/未来间奏占位）：静态 0 功耗矢量三点
            for (i in 0 until 3) {
                drawCircle(
                    color = inactiveColor,
                    radius = baseRadius * 0.88f,
                    center = Offset(centerXBase + i * pitch, centerYBase)
                )
            }
            return@Canvas
        }

        val overallProgress = latestProgressProvider().coerceIn(0f, 1f)
        val currentBreathPhase = breathPhaseRad
        val currentBreathAmp = breathAmplitude

        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            val matrix = shaderPool.matrix
            val haloPaint = shaderPool.haloPaint
            val bodyPaint = shaderPool.bodyPaint

            for (i in 0 until 3) {
                val dotState = evaluateInterludeDotState(
                    overallProgress = overallProgress,
                    dotIndex = i,
                    breathPhaseRad = currentBreathPhase,
                    breathAmplitude = currentBreathAmp
                )
                val r = baseRadius * dotState.scale
                val cx = centerXBase + i * pitch
                val cy = centerYBase + dotState.offsetYRadiusRatio * baseRadius

                // 1. 柔和外晕（复用预构建单位径向 Shader + Matrix 变换，0 分配）
                if (dotState.glowStrength > 0.01f) {
                    val haloRadius = (r * (2.15f + 0.55f * dotState.glowStrength)).coerceAtLeast(r + 1f)
                    val haloBucket = ((dotState.crestSecondaryMix / 0.78f) * 4f).roundToInt().coerceIn(0, 4)
                    val haloShader = shaderPool.halos[haloBucket]
                    matrix.reset()
                    matrix.setScale(haloRadius, haloRadius)
                    matrix.postTranslate(cx, cy)
                    haloShader.setLocalMatrix(matrix)
                    haloPaint.shader = haloShader
                    haloPaint.alpha = (dotState.glowStrength.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
                    nc.drawCircle(cx, cy, haloRadius, haloPaint)
                }

                // 2. 矢量圆点本体：统一外推渐变带 + TileMode.Clamp，端到端数学 C1 连续、0 跳变、0 分配
                val xLeft = cx - r
                val diameter = (r * 2f).coerceAtLeast(1f)
                val gradStartX = xLeft + dotState.gradStartRatio * diameter
                val gradSpan = ((dotState.gradEndRatio - dotState.gradStartRatio) * diameter).coerceAtLeast(0.5f)
                val bodyBucket = ((dotState.crestSecondaryMix / 0.78f) * 16f).roundToInt().coerceIn(0, 16)
                val bodyShader = shaderPool.bodies[bodyBucket]
                matrix.reset()
                matrix.setScale(gradSpan, 1f)
                matrix.postTranslate(gradStartX, 0f)
                bodyShader.setLocalMatrix(matrix)
                bodyPaint.shader = bodyShader
                nc.drawCircle(cx, cy, r, bodyPaint)
            }
        }
    }
}

/**
 * 持久化歌词列表中的「间奏三点独立行」组件：
 * - 遵循歌词对齐方式（居左 / 居中 / 居右），与普通歌词行和谐融合；
 * - 未播到或已播过时以柔和半透明三点安静占位，不弹出不消失、零列表高度跳动；
 * - 播放进入该间奏段时平滑放大取消模糊，执行零跳变三点流光扫光。
 */
@Composable
internal fun LyricTimelineInterludeRow(
    interlude: LyricTimelineItem.Interlude,
    isCurrent: Boolean,
    isPlaying: Boolean,
    isRenderActive: Boolean,
    lyricPositionProvider: () -> Long,
    lyricFontSize: Float,
    distanceAlpha: Float,
    activePrimaryColor: Color,
    activeSecondaryColor: Color,
    horizontalAlignment: Alignment.Horizontal,
    modifier: Modifier = Modifier
) {
    val dotDiameterDp = (lyricFontSize * 0.42f).coerceIn(8.5f, 13.5f).dp
    val dotSpacingDp = (lyricFontSize * 0.40f).coerceIn(8.dp.value, 13.dp.value).dp
    val inactiveDotAlpha = if (isCurrent) 0.40f else (distanceAlpha * 0.72f).coerceIn(0.16f, 0.54f)

    // 紧贴对齐边补偿画布左右外晕留白，使首颗/末颗圆点视觉边缘与上下歌词文本严格齐平
    val haloTrimDp = dotDiameterDp * 1.1f
    val rowArrangement = when (horizontalAlignment) {
        Alignment.CenterHorizontally -> Arrangement.Center
        Alignment.End -> Arrangement.End
        else -> Arrangement.Start
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = rowArrangement,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = when (horizontalAlignment) {
                Alignment.Start -> Modifier.offset(x = -haloTrimDp)
                Alignment.End -> Modifier.offset(x = haloTrimDp)
                else -> Modifier
            }
        ) {
            SeamlessInterludeDots(
                progressProvider = {
                    val dur = interlude.durationMs
                    if (dur <= 0L) 1f
                    else ((lyricPositionProvider() - interlude.startTimeMs).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                },
                isActiveLine = isCurrent,
                isPlaying = isPlaying,
                isRenderActive = isRenderActive,
                dotDiameterDp = dotDiameterDp,
                dotSpacingDp = dotSpacingDp,
                activePrimaryColor = activePrimaryColor,
                activeSecondaryColor = activeSecondaryColor,
                inactiveColor = Color.White.copy(alpha = inactiveDotAlpha)
            )
        }
    }
}
