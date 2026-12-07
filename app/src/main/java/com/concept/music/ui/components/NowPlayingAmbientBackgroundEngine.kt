package com.concept.music.ui.components

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.rememberIsPowerSaveMode
import com.concept.music.ui.theme.rememberIsScreenActiveAndVisible
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 决策动态背景目标渲染帧率上限（返回值 `0` 表示不限帧，跟随屏幕原生满帧刷新率，如 120 FPS）：
 * - 显式指定 [explicitMaxFps] > 0 时优先遵守（如车机 CarPerformanceProfile 分级 60 / 30 FPS）；
 * - 系统开启省电模式时自动降至 24 FPS；
 * - 手机/平板常态不限帧（返回 0），跟随屏幕原生 120Hz VSYNC 满帧运行，避免主窗口提交 60 buffers/s 触发 SurfaceFlinger/LTPO 全应用降频。
 */
internal fun resolveAmbientBackgroundTargetFps(
    explicitMaxFps: Int,
    isPowerSaveMode: Boolean
): Int {
    if (explicitMaxFps > 0) return explicitMaxFps.coerceIn(10, 120)
    return if (isPowerSaveMode) 24 else 0
}

private val coverBlurScrimCacheLock = Any()
private val coverBlurScrimCache = object : LinkedHashMap<String, ImageBitmap>(12, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean = size > 8
}

private fun getOrBakeCoverBlurScrim(
    meshPrimaryArgb: Int,
    meshSecondaryArgb: Int,
    showLyricView: Boolean,
    dimAlpha: Float,
    isLandscape: Boolean
): ImageBitmap {
    // 量化颜色与暗度，消除颜色渐变期间高频重建（每个 128x256 仅 128KB，LRU 最多 8 份 <1MB）
    val pQ = meshPrimaryArgb and 0xFFF8F8F8.toInt()
    val sQ = meshSecondaryArgb and 0xFFF8F8F8.toInt()
    val dimQ = (dimAlpha * 50f).roundToInt()
    val key = "$pQ|$sQ|$showLyricView|$dimQ|$isLandscape"
    synchronized(coverBlurScrimCacheLock) {
        coverBlurScrimCache[key]?.let { return it }
    }

    val bmpW = if (isLandscape) 256 else 128
    val bmpH = if (isLandscape) 128 else 256
    val w = bmpW.toFloat()
    val h = bmpH.toFloat()
    val maxDim = maxOf(w, h)
    val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

    val safeDim = dimAlpha.coerceIn(0f, 1f)
    paint.shader = android.graphics.LinearGradient(
        0f,
        0f,
        0f,
        h,
        intArrayOf(
            Color(0xFF070B12).copy(alpha = safeDim).toArgb(),
            Color(0xFF0D1422).copy(alpha = (safeDim + 0.06f).coerceAtMost(0.95f)).toArgb(),
            Color(0xFF060910).copy(alpha = (safeDim + 0.12f).coerceAtMost(0.97f)).toArgb()
        ),
        floatArrayOf(0f, 0.5f, 1f),
        Shader.TileMode.CLAMP
    )
    canvas.drawRect(0f, 0f, w, h, paint)

    val topGlowColor = Color(pQ).copy(alpha = if (showLyricView) 0.44f else 0.56f).toArgb()
    paint.shader = RadialGradient(
        w * 0.22f,
        h * 0.20f,
        (maxDim * 0.55f).coerceAtLeast(1f),
        intArrayOf(topGlowColor, 0x00000000),
        null,
        Shader.TileMode.CLAMP
    )
    canvas.drawRect(0f, 0f, w, h, paint)

    val bottomGlowColor = Color(sQ).copy(alpha = if (showLyricView) 0.38f else 0.48f).toArgb()
    paint.shader = RadialGradient(
        w * 0.78f,
        h * 0.76f,
        (maxDim * 0.60f).coerceAtLeast(1f),
        intArrayOf(bottomGlowColor, 0x00000000),
        null,
        Shader.TileMode.CLAMP
    )
    canvas.drawRect(0f, 0f, w, h, paint)

    // 保持 128x256 ARGB_8888 非硬件位图（仅 128KB/张，HWUI 自动缓存纹理且 100% 兼容软件 Canvas 截图/回退绘制，绝不抛 HARDWARE IllegalStateException）
    val img = bitmap.asImageBitmap()
    synchronized(coverBlurScrimCacheLock) {
        coverBlurScrimCache[key] = img
    }
    return img
}

/**
 * 单颗星尘连续物理粒子状态（预分配池复用，每帧零内存分配）。
 */
internal class AmbientStarParticle(
    var x: Float,
    var y: Float,
    var vx: Float,
    var vy: Float,
    var baseRadiusDp: Float,
    var layer: Int,         // 0=远景微尘, 1=中景柔星, 2=近景亮星
    var colorSlot: Int,     // 0..4 对应主色/副色/第三色/暖白/纯白
    var ageSec: Float,
    var lifeSec: Float,
    var twinkleFreq: Double,
    var twinklePhase: Double,
    var swirlScale: Float
)

/**
 * 流体极光 / 星云单团光场快照（预分配池复用，零分配）。
 */
internal class AmbientFluidOrbSnapshot(
    var normX: Float = 0.5f,
    var normY: Float = 0.5f,
    var radiusRatio: Float = 0.5f,
    var scaleX: Float = 1f,
    var scaleY: Float = 1f,
    var rotationDeg: Float = 0f,
    var alphaScale: Float = 1f
)

/**
 * 无限持续演化、永不首尾重置的动态背景纯数值仿真引擎：
 * 1. 使用 Double 精度单调递增演化时间 [elapsedSec]，完全取消 `% twoPi` 周期归零，彻底消除 ~11.5s / ~18s 画面瞬跳与重播感；
 * 2. 星尘背景采用真实连续物理粒子系统 + 无理数倍频缓慢旋转的深空涡流微风 + 独立随机错开的生命周期自然淡入淡出重生；
 * 3. 流体极光采用 5 团无理数倍频（1, φ, √2, √3, π/4）准周期双谐波复合轨迹 + 缓变椭圆拉伸与旋转，呈现永不闭合、持续演化的液态极光；
 * 4. 播放 <-> 暂停具备平滑物理动量阻尼（~880ms 柔顺停稳），静止后彻底停止推进以实现 0 FPS 零功耗。
 */
internal class AmbientBackgroundSimulation(
    seed: Int = 0x5A3C91E7
) {
    private var rngState: Int = if (seed == 0) 0x5A3C91E7 else seed

    /** 无界双精度演化时钟（秒），连续运行数百年无精度损失、永不重置 */
    var elapsedSec: Double = 14.37
        private set

    /** 播放 <-> 暂停平滑物理动量 [0f, 1f] */
    var playMomentum: Float = 0f
        private set

    /** 律动光晕三频实时能量与节拍脉冲 */
    var liveBassEnergy: Float = 0.08f
        private set
    var liveMidEnergy: Float = 0.06f
        private set
    var liveHighEnergy: Float = 0.05f
        private set
    var liveBeatImpulse: Float = 0f
        private set

    val stars: Array<AmbientStarParticle> = Array(STAR_COUNT) { idx ->
        createInitialStar(idx)
    }

    val auroraOrbs: Array<AmbientFluidOrbSnapshot> = Array(AURORA_ORB_COUNT) {
        AmbientFluidOrbSnapshot()
    }

    val nebulaClouds: Array<AmbientFluidOrbSnapshot> = Array(NEBULA_CLOUD_COUNT) {
        AmbientFluidOrbSnapshot()
    }

    init {
        updateFluidOrbsSnapshot()
        updateNebulaCloudsSnapshot()
    }

    private fun nextUnitFloat(): Float {
        var x = rngState
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        rngState = x
        return ((x ushr 8) and 0x00FFFFFF).toFloat() / 16777216f
    }

    private fun nextRange(minVal: Float, maxVal: Float): Float {
        return minVal + (maxVal - minVal) * nextUnitFloat()
    }

    private fun createInitialStar(index: Int): AmbientStarParticle {
        val layer = when {
            index < 24 -> 0
            index < 44 -> 1
            else -> 2
        }
        val life = nextRange(16f, 38f)
        // 初始生命周期均匀错开，杜绝任何时刻出现群体同步生灭
        val initialAge = ((index.toFloat() + nextUnitFloat()) / STAR_COUNT.toFloat()) * life
        val particle = AmbientStarParticle(
            x = nextRange(0.02f, 0.98f),
            y = nextRange(0.02f, 0.98f),
            vx = 0f,
            vy = 0f,
            baseRadiusDp = 1f,
            layer = layer,
            colorSlot = index % 5,
            ageSec = initialAge,
            lifeSec = life,
            twinkleFreq = 0.55 + nextUnitFloat() * 1.35,
            twinklePhase = nextUnitFloat() * 6.2831853,
            swirlScale = 0.6f + nextUnitFloat() * 0.9f
        )
        assignParticleKinematics(particle, layer)
        return particle
    }

    private fun assignParticleKinematics(p: AmbientStarParticle, layer: Int) {
        // 视差深度决定颗粒大小与基础漫游速率
        val speedScale = when (layer) {
            0 -> 0.52f
            1 -> 0.88f
            else -> 1.32f
        }
        val angle = nextRange(0f, (2.0 * PI).toFloat())
        val baseDrift = nextRange(0.0025f, 0.0068f) * speedScale
        p.vx = cos(angle) * baseDrift
        p.vy = sin(angle) * baseDrift - 0.0052f * speedScale
        p.baseRadiusDp = when (layer) {
            0 -> nextRange(0.85f, 1.25f)
            1 -> nextRange(1.30f, 1.85f)
            else -> nextRange(1.85f, 2.55f)
        }
        p.colorSlot = (nextUnitFloat() * 5f).toInt().coerceIn(0, 4)
        p.twinkleFreq = 0.48 + nextUnitFloat() * 1.42
        p.twinklePhase = nextUnitFloat() * 6.2831853
        p.swirlScale = (0.55f + nextUnitFloat() * 0.95f) * speedScale
    }

    private fun respawnStar(p: AmbientStarParticle, windX: Float, windY: Float, outOfBounds: Boolean) {
        p.ageSec = 0f
        p.lifeSec = nextRange(16f, 38f)
        if (outOfBounds) {
            // 若是飘出屏幕边界，则在逆风边缘或屏幕随机柔光区悄然诞生，维持空间密度均衡
            val spawnFromEdge = nextUnitFloat() < 0.58f
            if (spawnFromEdge) {
                if (abs(windY) >= abs(windX)) {
                    p.x = nextRange(0.03f, 0.97f)
                    p.y = if (windY <= 0f) nextRange(0.92f, 1.03f) else nextRange(-0.03f, 0.08f)
                } else {
                    p.x = if (windX >= 0f) nextRange(-0.03f, 0.08f) else nextRange(0.92f, 1.03f)
                    p.y = nextRange(0.03f, 0.97f)
                }
            } else {
                p.x = nextRange(0.04f, 0.96f)
                p.y = nextRange(0.04f, 0.96f)
            }
        } else {
            // 自然寿终：在全屏任意新坐标以 alpha=0 悄然浮现
            p.x = nextRange(0.04f, 0.96f)
            p.y = nextRange(0.04f, 0.96f)
        }
        assignParticleKinematics(p, p.layer)
    }

    /**
     * 推进一帧仿真状态，返回是否仍需要继续驱动帧循环（暂停并完全静定后返回 false 以立即停止 0 FPS）。
     */
    fun step(
        dtSec: Float,
        isPlaying: Boolean,
        style: PlayerBackgroundStyle,
        telemetryActive: Boolean = false,
        rawTelemetryBass: Float = 0f,
        rawTelemetryMid: Float = 0f,
        rawTelemetryHigh: Float = 0f,
        rawTelemetryBeat: Float = 0f
    ): Boolean {
        val safeDt = dtSec.coerceIn(0.001f, 0.08f)
        val targetMomentum = if (isPlaying) 1f else 0f
        // 平滑指数阻尼：暂停约 880ms 丝滑停稳，恢复播放柔和提速
        val dampRate = if (targetMomentum > playMomentum) 4.4f else 3.8f
        val alpha = 1f - exp((-dampRate * safeDt).toDouble()).toFloat()
        playMomentum = (playMomentum + (targetMomentum - playMomentum) * alpha).coerceIn(0f, 1f)
        if (!isPlaying && playMomentum < 0.0015f) {
            playMomentum = 0f
        }

        val effectiveDt = safeDt * playMomentum
        var keepRunning = playMomentum > 0.0015f

        if (effectiveDt > 0f) {
            elapsedSec += effectiveDt.toDouble()
            when (style) {
                PlayerBackgroundStyle.FLUID_AURORA -> updateFluidOrbsSnapshot()
                PlayerBackgroundStyle.STARLIGHT_NEBULA -> {
                    updateNebulaCloudsSnapshot()
                    stepStarfield(effectiveDt)
                }
                else -> Unit
            }
        }

        if (style == PlayerBackgroundStyle.RHYTHM_HALO) {
            val t = elapsedSec
            val rawBass = if (telemetryActive) rawTelemetryBass else (0.24f + 0.14f * (0.5f + 0.5f * sin(t * 2.213).toFloat()))
            val rawMid = if (telemetryActive) rawTelemetryMid else (0.20f + 0.12f * (0.5f + 0.5f * cos(t * 1.789 + 0.7).toFloat()))
            val rawHigh = if (telemetryActive) rawTelemetryHigh else (0.16f + 0.10f * (0.5f + 0.5f * sin(t * 2.917 + 1.4).toFloat()))
            val rawBeat = if (telemetryActive) rawTelemetryBeat else (0.12f * ((0.5f + 0.5f * sin(t * 2.571).toFloat()).pow(3)))

            val m = playMomentum
            val targetBass = 0.08f + (rawBass - 0.08f) * m
            val targetMid = 0.06f + (rawMid - 0.06f) * m
            val targetHigh = 0.05f + (rawHigh - 0.05f) * m
            val targetBeat = rawBeat * m

            val dtScale = (safeDt / 0.016f).coerceIn(0.4f, 3.0f)
            val riseBass = (0.28f * dtScale).coerceAtMost(0.85f)
            val fallBass = (0.10f * dtScale).coerceAtMost(0.55f)
            val riseMid = (0.25f * dtScale).coerceAtMost(0.85f)
            val fallMid = (0.10f * dtScale).coerceAtMost(0.55f)
            val riseHigh = (0.30f * dtScale).coerceAtMost(0.85f)
            val fallHigh = (0.12f * dtScale).coerceAtMost(0.55f)
            val riseBeat = (0.36f * dtScale).coerceAtMost(0.90f)
            val fallBeat = (0.12f * dtScale).coerceAtMost(0.55f)

            liveBassEnergy += (targetBass - liveBassEnergy) * (if (targetBass > liveBassEnergy) riseBass else fallBass)
            liveMidEnergy += (targetMid - liveMidEnergy) * (if (targetMid > liveMidEnergy) riseMid else fallMid)
            liveHighEnergy += (targetHigh - liveHighEnergy) * (if (targetHigh > liveHighEnergy) riseHigh else fallHigh)
            liveBeatImpulse += (targetBeat - liveBeatImpulse) * (if (targetBeat > liveBeatImpulse) riseBeat else fallBeat)

            if (abs(liveBassEnergy - 0.08f) > 0.004f || liveBeatImpulse > 0.004f) {
                keepRunning = true
            }
        }

        return keepRunning || isPlaying
    }

    private fun stepStarfield(effectiveDt: Float) {
        val t = elapsedSec
        // 全局深空星际微风：风向以无理频超慢演变，彻底打破线性单调循环
        val windAngle = t * 0.0431 + 0.72 * sin(t * 0.0269)
        val windX = (cos(windAngle) * 0.0078).toFloat()
        val windY = (-0.0105 + sin(windAngle) * 0.0048).toFloat()

        for (i in stars.indices) {
            val s = stars[i]
            val layerFactor = when (s.layer) {
                0 -> 0.55f
                1 -> 0.92f
                else -> 1.32f
            }
            // 局部柔性涡流：随空间位置与无界时间平滑变化
            val curlX = sin(t * 0.1732 + s.y * 4.6 + s.twinklePhase).toFloat() * 0.0046f * s.swirlScale
            val curlY = cos(t * 0.1319 + s.x * 4.2 - s.twinklePhase * 0.7).toFloat() * 0.0038f * s.swirlScale

            s.x += (s.vx + windX * layerFactor + curlX) * effectiveDt
            s.y += (s.vy + windY * layerFactor + curlY) * effectiveDt
            s.ageSec += effectiveDt

            val outOfBounds = s.x < -0.06f || s.x > 1.06f || s.y < -0.06f || s.y > 1.06f
            if (s.ageSec >= s.lifeSec || outOfBounds) {
                respawnStar(s, windX, windY, outOfBounds)
            }
        }
    }

    /**
     * 计算单颗星尘当前的综合不透明度（自然生命周期淡入淡出 * 边界平滑渐隐 * 无理频柔和闪烁）。
     */
    fun computeStarAlpha(star: AmbientStarParticle): Float {
        val lifeRatio = (star.ageSec / star.lifeSec).coerceIn(0f, 1f)
        val lifeEnvelope = sin(lifeRatio * PI).toFloat().coerceAtLeast(0f).pow(0.65f)
        val edgeX = minOf((star.x + 0.06f) / 0.10f, (1.06f - star.x) / 0.10f).coerceIn(0f, 1f)
        val edgeY = minOf((star.y + 0.06f) / 0.10f, (1.06f - star.y) / 0.10f).coerceIn(0f, 1f)
        val edgeFade = edgeX * edgeY
        val twinkle = 0.34f + 0.66f * (0.5f + 0.5f * sin(elapsedSec * star.twinkleFreq + star.twinklePhase).toFloat())
        val baseLayerAlpha = when (star.layer) {
            0 -> 0.44f
            1 -> 0.66f
            else -> 0.90f
        }
        return (baseLayerAlpha * lifeEnvelope * edgeFade * twinkle).coerceIn(0f, 0.95f)
    }

    /**
     * 更新 5 团无理数倍频准周期液态流体极光坐标与形变快照（永远不重合、永不首尾拼接重置）。
     */
    private fun updateFluidOrbsSnapshot() {
        val t = elapsedSec
        val phi = GOLDEN_RATIO
        val sqrt2 = SQRT_2
        val sqrt3 = SQRT_3
        val piOver4 = PI * 0.25

        // Orb 0：主色核心流光团
        auroraOrbs[0].apply {
            normX = (0.34 + 0.22 * cos(t * 0.181) + 0.09 * sin(t * 0.181 * phi + 1.1)).toFloat()
            normY = (0.28 + 0.16 * sin(t * 0.149 * sqrt2) + 0.07 * cos(t * 0.113 * sqrt3 + 0.5)).toFloat()
            radiusRatio = (0.64 + 0.09 * sin(t * 0.233 * phi)).toFloat()
            scaleX = (1.16 + 0.16 * cos(t * 0.137 * sqrt2)).toFloat()
            scaleY = (0.88 + 0.14 * sin(t * 0.163 * sqrt3)).toFloat()
            rotationDeg = ((t * 4.3 + 22.0 * sin(t * 0.089 * phi)) % 360.0).toFloat()
            alphaScale = (0.86 + 0.18 * sin(t * 0.197 + 0.4)).toFloat()
        }

        // Orb 1：副色对流极光团
        auroraOrbs[1].apply {
            normX = (0.72 + 0.20 * sin(t * 0.157 * sqrt2 + 1.4) + 0.08 * cos(t * 0.127 * sqrt3)).toFloat()
            normY = (0.48 + 0.18 * cos(t * 0.167 * phi + 0.8) + 0.07 * sin(t * 0.109 * piOver4)).toFloat()
            radiusRatio = (0.60 + 0.08 * cos(t * 0.211 * sqrt3 + 1.2)).toFloat()
            scaleX = (0.90 + 0.18 * sin(t * 0.151 * phi)).toFloat()
            scaleY = (1.18 + 0.16 * cos(t * 0.121 * sqrt2)).toFloat()
            rotationDeg = ((-t * 3.7 + 26.0 * cos(t * 0.073 * sqrt3)) % 360.0).toFloat()
            alphaScale = (0.84 + 0.18 * cos(t * 0.179 + 1.9)).toFloat()
        }

        // Orb 2：第三极光点缀色深层漫游团
        auroraOrbs[2].apply {
            normX = (0.42 + 0.24 * sin(t * 0.139 * sqrt3 + 2.3) + 0.08 * cos(t * 0.173 * piOver4)).toFloat()
            normY = (0.76 + 0.14 * cos(t * 0.143 * sqrt2 + 0.6) + 0.06 * sin(t * 0.191 * phi)).toFloat()
            radiusRatio = (0.66 + 0.09 * sin(t * 0.193 * sqrt2 + 2.1)).toFloat()
            scaleX = (1.22 + 0.15 * sin(t * 0.117 * sqrt3)).toFloat()
            scaleY = (0.85 + 0.15 * cos(t * 0.149 * phi)).toFloat()
            rotationDeg = ((t * 3.1 + 19.0 * sin(t * 0.097 * sqrt2)) % 360.0).toFloat()
            alphaScale = (0.82 + 0.20 * sin(t * 0.161 + 3.1)).toFloat()
        }

        // Orb 3：高光交融过渡团（连接主副色，防止画面出现静态暗洞）
        auroraOrbs[3].apply {
            normX = (0.60 - 0.21 * cos(t * 0.163 * piOver4 + 0.9) + 0.09 * sin(t * 0.113 * sqrt2)).toFloat()
            normY = (0.30 + 0.19 * sin(t * 0.131 * sqrt3 + 2.0) + 0.06 * cos(t * 0.179 * phi)).toFloat()
            radiusRatio = (0.54 + 0.07 * cos(t * 0.227 * phi + 0.7)).toFloat()
            scaleX = (1.12 + 0.18 * cos(t * 0.141 * piOver4)).toFloat()
            scaleY = (0.92 + 0.16 * sin(t * 0.119 * sqrt2)).toFloat()
            rotationDeg = ((-t * 4.9 + 24.0 * sin(t * 0.083 * sqrt3)) % 360.0).toFloat()
            alphaScale = (0.78 + 0.22 * cos(t * 0.149 + 2.4)).toFloat()
        }

        // Orb 4：缓慢流转的广域极光绸带光晕
        auroraOrbs[4].apply {
            normX = (0.50 + 0.18 * cos(t * 0.107 * sqrt3 + 3.7) + 0.10 * sin(t * 0.169 * phi)).toFloat()
            normY = (0.56 + 0.16 * sin(t * 0.123 * piOver4 + 1.3) + 0.08 * cos(t * 0.151 * sqrt2)).toFloat()
            radiusRatio = (0.58 + 0.08 * sin(t * 0.173 * sqrt3 + 0.9)).toFloat()
            scaleX = (1.38 + 0.20 * sin(t * 0.103 * phi)).toFloat()
            scaleY = (0.72 + 0.14 * cos(t * 0.137 * sqrt2)).toFloat()
            rotationDeg = ((t * 2.6 + 32.0 * cos(t * 0.067 * piOver4)) % 360.0).toFloat()
            alphaScale = (0.76 + 0.24 * sin(t * 0.137 + 4.2)).toFloat()
        }
    }

    /**
     * 更新 3 团深空星云无理频连续漫游快照。
     */
    private fun updateNebulaCloudsSnapshot() {
        val t = elapsedSec
        nebulaClouds[0].apply {
            normX = (0.30 + 0.11 * cos(t * 0.141) + 0.05 * sin(t * 0.141 * GOLDEN_RATIO + 0.8)).toFloat()
            normY = (0.30 + 0.09 * sin(t * 0.119 * SQRT_2) + 0.04 * cos(t * 0.097 * SQRT_3)).toFloat()
            radiusRatio = (0.58 + 0.06 * sin(t * 0.181 * GOLDEN_RATIO)).toFloat()
            scaleX = (1.14 + 0.12 * cos(t * 0.091 * SQRT_2)).toFloat()
            scaleY = (0.90 + 0.10 * sin(t * 0.107 * SQRT_3)).toFloat()
            rotationDeg = ((t * 2.1 + 15.0 * sin(t * 0.061 * GOLDEN_RATIO)) % 360.0).toFloat()
            alphaScale = (0.86 + 0.16 * sin(t * 0.163)).toFloat()
        }
        nebulaClouds[1].apply {
            normX = (0.72 - 0.10 * sin(t * 0.127 * SQRT_2 + 1.2) + 0.05 * cos(t * 0.103 * SQRT_3)).toFloat()
            normY = (0.64 + 0.09 * cos(t * 0.137 * GOLDEN_RATIO + 0.5) + 0.04 * sin(t * 0.089 * PI * 0.25)).toFloat()
            radiusRatio = (0.54 + 0.05 * cos(t * 0.167 * SQRT_3 + 1.1)).toFloat()
            scaleX = (0.92 + 0.14 * sin(t * 0.097 * GOLDEN_RATIO)).toFloat()
            scaleY = (1.15 + 0.12 * cos(t * 0.083 * SQRT_2)).toFloat()
            rotationDeg = ((-t * 1.9 + 18.0 * cos(t * 0.053 * SQRT_3)) % 360.0).toFloat()
            alphaScale = (0.84 + 0.16 * cos(t * 0.149 + 1.7)).toFloat()
        }
        nebulaClouds[2].apply {
            normX = (0.48 + 0.12 * sin(t * 0.113 * SQRT_3 + 2.4) + 0.04 * cos(t * 0.139 * PI * 0.25)).toFloat()
            normY = (0.48 - 0.08 * cos(t * 0.109 * SQRT_2 + 0.9) + 0.05 * sin(t * 0.131 * GOLDEN_RATIO)).toFloat()
            radiusRatio = (0.48 + 0.06 * sin(t * 0.193 * SQRT_2 + 2.0)).toFloat()
            scaleX = (1.18 + 0.14 * sin(t * 0.079 * SQRT_3)).toFloat()
            scaleY = (0.86 + 0.12 * cos(t * 0.097 * GOLDEN_RATIO)).toFloat()
            rotationDeg = ((t * 1.7 + 14.0 * sin(t * 0.067 * SQRT_2)) % 360.0).toFloat()
            alphaScale = (0.82 + 0.18 * sin(t * 0.131 + 2.8)).toFloat()
        }
    }

    fun computeRhythmPulse(): Float {
        val m = playMomentum
        return 0.96f + (0.04f + 0.12f * m) * (0.5f + 0.5f * sin(elapsedSec * 2.317).toFloat())
    }

    companion object {
        const val STAR_COUNT = 56
        const val AURORA_ORB_COUNT = 5
        const val NEBULA_CLOUD_COUNT = 3

        private const val GOLDEN_RATIO = 1.618033988749895
        private const val SQRT_2 = 1.4142135623730951
        private const val SQRT_3 = 1.7320508075688772
    }
}

/**
 * 原生 Skia 单位径向渐变着色器缓存池：
 * 仅在封面提取主题色发生变化时重建，每帧仅通过 Matrix 做仿射缩放/旋转/平移变换，实现 0 字节每帧内存分配。
 */
private class AmbientShaderPool {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val starCorePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    val matrix = Matrix()
    val starDstRect = RectF()

    private var cachedOrbSig: Long = Long.MIN_VALUE
    private var cachedNebulaSig: Long = Long.MIN_VALUE
    private var cachedRhythmSig: Long = Long.MIN_VALUE
    private var cachedOledSig: Long = Long.MIN_VALUE
    private var lastRebuildNanos: Long = 0L
    var orbShaders: Array<RadialGradient> = emptyArray()
        private set
    var nebulaShaders: Array<RadialGradient> = emptyArray()
        private set
    // 预渲染 5 张 32x32 轻量星尘光晕纹理图，替代高频每帧 32 次 RadialGradient.setLocalMatrix 克隆
    var starHaloBitmaps: Array<Bitmap> = emptyArray()
        private set
    var starCoreColors: IntArray = IntArray(5)
        private set
    var rhythmHaloShader: RadialGradient? = null
        private set
    var deepOledShader: RadialGradient? = null
        private set

    fun computePaletteSignature(
        meshPrimary: Color,
        meshSecondary: Color,
        meshTertiary: Color,
        accentPrimary: Color,
        accentSecondary: Color,
        accentTertiary: Color
    ): Long {
        val mp = meshPrimary.toArgb() and 0xFFF8F8F8.toInt()
        val ms = meshSecondary.toArgb() and 0xFFF8F8F8.toInt()
        val mt = meshTertiary.toArgb() and 0xFFF8F8F8.toInt()
        val ap = accentPrimary.toArgb() and 0xFFF8F8F8.toInt()
        val asec = accentSecondary.toArgb() and 0xFFF8F8F8.toInt()
        val at = accentTertiary.toArgb() and 0xFFF8F8F8.toInt()

        return (mp.toLong() * 31L + ms.toLong()) * 31L +
            (mt.toLong() * 31L + ap.toLong()) * 17L +
            (asec.toLong() * 31L + at.toLong())
    }

    fun isPaletteStaleForStyle(sig: Long, activeStyle: PlayerBackgroundStyle): Boolean = when (activeStyle) {
        PlayerBackgroundStyle.FLUID_AURORA -> orbShaders.size != 5 || cachedOrbSig != sig
        PlayerBackgroundStyle.STARLIGHT_NEBULA -> nebulaShaders.size != 3 || starHaloBitmaps.size != 5 || cachedNebulaSig != sig
        PlayerBackgroundStyle.RHYTHM_HALO -> rhythmHaloShader == null || cachedRhythmSig != sig
        PlayerBackgroundStyle.DEEP_OLED -> deepOledShader == null || cachedOledSig != sig
        PlayerBackgroundStyle.COVER_BLUR -> false
    }

    fun ensurePalette(
        meshPrimary: Color,
        meshSecondary: Color,
        meshTertiary: Color,
        accentPrimary: Color,
        accentSecondary: Color,
        accentTertiary: Color,
        activeStyle: PlayerBackgroundStyle = PlayerBackgroundStyle.FLUID_AURORA,
        forceRebuild: Boolean = false
    ) {
        // 按需仅为当前激活的背景风格构建 JNI RadialGradient 与贴图，配合 5-bit 色彩量化 + 120ms 最小重建间隔，
        // 彻底消除切歌变色期间 15 个闲置 JNI 着色器与 5 张 CPU 32x32 位图的重复分配风暴。
        val sig = computePaletteSignature(
            meshPrimary = meshPrimary,
            meshSecondary = meshSecondary,
            meshTertiary = meshTertiary,
            accentPrimary = accentPrimary,
            accentSecondary = accentSecondary,
            accentTertiary = accentTertiary
        )

        if (!isPaletteStaleForStyle(sig, activeStyle)) return

        val hasAnyCacheForStyle = when (activeStyle) {
            PlayerBackgroundStyle.FLUID_AURORA -> orbShaders.size == 5
            PlayerBackgroundStyle.STARLIGHT_NEBULA -> nebulaShaders.size == 3 && starHaloBitmaps.size == 5
            PlayerBackgroundStyle.RHYTHM_HALO -> rhythmHaloShader != null
            PlayerBackgroundStyle.DEEP_OLED -> deepOledShader != null
            PlayerBackgroundStyle.COVER_BLUR -> true
        }
        val nowNanos = System.nanoTime()
        if (!forceRebuild && hasAnyCacheForStyle && (nowNanos - lastRebuildNanos) < 120_000_000L) {
            return
        }
        lastRebuildNanos = nowNanos

        fun unitRadial(c0: Color, c1: Color? = null): RadialGradient {
            return if (c1 != null) {
                RadialGradient(
                    0f, 0f, 1f,
                    intArrayOf(c0.toArgb(), c1.toArgb(), 0x00000000),
                    floatArrayOf(0f, 0.54f, 1f),
                    Shader.TileMode.CLAMP
                )
            } else {
                RadialGradient(
                    0f, 0f, 1f,
                    intArrayOf(c0.toArgb(), 0x00000000),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        }

        when (activeStyle) {
            PlayerBackgroundStyle.FLUID_AURORA -> {
                cachedOrbSig = sig
                orbShaders = arrayOf(
                    unitRadial(accentPrimary.copy(alpha = 0.44f), meshPrimary.copy(alpha = 0.24f)),
                    unitRadial(accentSecondary.copy(alpha = 0.40f), meshSecondary.copy(alpha = 0.22f)),
                    unitRadial(accentTertiary.copy(alpha = 0.38f), meshTertiary.copy(alpha = 0.26f)),
                    unitRadial(accentTertiary.copy(alpha = 0.26f), accentPrimary.copy(alpha = 0.14f)),
                    unitRadial(accentSecondary.copy(alpha = 0.24f), accentTertiary.copy(alpha = 0.12f))
                )
            }
            PlayerBackgroundStyle.STARLIGHT_NEBULA -> {
                cachedNebulaSig = sig
                nebulaShaders = arrayOf(
                    unitRadial(accentPrimary.copy(alpha = 0.26f), meshPrimary.copy(alpha = 0.16f)),
                    unitRadial(accentSecondary.copy(alpha = 0.21f), meshSecondary.copy(alpha = 0.14f)),
                    unitRadial(accentTertiary.copy(alpha = 0.19f), meshTertiary.copy(alpha = 0.10f))
                )
                val warmStar = Color(0xFFFFF4D6)
                val starColors = arrayOf(accentPrimary, accentSecondary, accentTertiary, warmStar, Color.White)
                val spriteSize = 32
                val spriteCenter = spriteSize * 0.5f
                val spritePaint = Paint(Paint.ANTI_ALIAS_FLAG)
                // 双缓冲离屏新建后原子替换引用，绝不在 UI 线程对已提交给 HWUI RenderThread 的旧位图原地 eraseColor(0)
                val nextBitmaps = Array(5) { idx ->
                    val bmp = Bitmap.createBitmap(spriteSize, spriteSize, Bitmap.Config.ARGB_8888)
                    val c = android.graphics.Canvas(bmp)
                    spritePaint.shader = RadialGradient(
                        spriteCenter,
                        spriteCenter,
                        spriteCenter,
                        intArrayOf(starColors[idx].copy(alpha = 0.34f).toArgb(), 0x00000000),
                        floatArrayOf(0f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    c.drawCircle(spriteCenter, spriteCenter, spriteCenter, spritePaint)
                    bmp
                }
                val nextCoreColors = IntArray(5) { i -> starColors[i].toArgb() }
                starHaloBitmaps = nextBitmaps
                starCoreColors = nextCoreColors
            }
            PlayerBackgroundStyle.RHYTHM_HALO -> {
                cachedRhythmSig = sig
                rhythmHaloShader = unitRadial(accentPrimary.copy(alpha = 0.42f), accentSecondary.copy(alpha = 0.24f))
            }
            PlayerBackgroundStyle.DEEP_OLED -> {
                cachedOledSig = sig
                deepOledShader = unitRadial(accentPrimary.copy(alpha = 0.18f))
            }
            PlayerBackgroundStyle.COVER_BLUR -> Unit
        }
    }

    fun drawTransformedOrb(
        nativeCanvas: android.graphics.Canvas,
        shader: RadialGradient,
        cx: Float,
        cy: Float,
        baseRadius: Float,
        scaleX: Float,
        scaleY: Float,
        rotationDeg: Float,
        alphaScale: Float
    ) {
        val rx = (baseRadius * scaleX).coerceAtLeast(1f)
        val ry = (baseRadius * scaleY).coerceAtLeast(1f)
        matrix.reset()
        matrix.postScale(rx, ry)
        if (rotationDeg != 0f) {
            matrix.postRotate(rotationDeg)
        }
        matrix.postTranslate(cx, cy)
        shader.setLocalMatrix(matrix)
        paint.shader = shader
        paint.alpha = (alphaScale.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val boundR = maxOf(rx, ry)
        nativeCanvas.drawCircle(cx, cy, boundR, paint)
    }
}

/**
 * 重构版多模式沉浸式动态背景组件（支持全链路离页/遮挡/息屏零渲染门控 + Draw-Phase 零重组 + 常态原生满帧 120 FPS / 省电 24 FPS / 车机 60·30 FPS）：
 * - [renderActive]：由上层播放页可见性、全屏遮挡（评论/音效/海报/预览等）共同决定；为 false 时立即停止帧循环与频谱采样。
 */
@Composable
internal fun NowPlayingSelectableBackground(
    coverUrl: String,
    backgroundStyle: PlayerBackgroundStyle,
    isPlaying: Boolean,
    showLyricView: Boolean,
    dimAlpha: Float,
    meshColorPrimary: Color,
    meshColorSecondary: Color,
    meshColorTertiary: Color = Color(0xFF191B38),
    accentPrimary: Color,
    accentSecondary: Color,
    accentTertiary: Color = ConceptVioletAccent,
    maxFps: Int = 0,
    enableAnimatedEffect: Boolean = true,
    renderActive: Boolean = true
) {
    val context = LocalContext.current
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val isPowerSaveMode = rememberIsPowerSaveMode()

    val effectiveRenderActive = renderActive && isScreenVisible && enableAnimatedEffect
    val isAnimatedBackground = effectiveRenderActive && (
        backgroundStyle == PlayerBackgroundStyle.FLUID_AURORA ||
            backgroundStyle == PlayerBackgroundStyle.RHYTHM_HALO ||
            backgroundStyle == PlayerBackgroundStyle.STARLIGHT_NEBULA
        )

    // 仿真状态与原生着色器池持久常驻，切歌或暂停恢复均平滑衔接不重置
    val simulation = remember { AmbientBackgroundSimulation() }
    val shaderPool = remember { AmbientShaderPool() }

    // 仅在 Canvas Draw-Phase 读取的帧版本号，确保 120 FPS 渲染期间 0 次 Recomposition
    var frameRevision by remember { mutableLongStateOf(0L) }
    // 颜色渐变停稳后补绘一次最终帧（防止暂停态、减弱动效或 DEEP_OLED 模式凝固在 120ms 节流前的混浊中间色）
    val paletteSettleRevisionState = remember { mutableLongStateOf(0L) }
    val targetPaletteSig = shaderPool.computePaletteSignature(
        meshPrimary = meshColorPrimary,
        meshSecondary = meshColorSecondary,
        meshTertiary = meshColorTertiary,
        accentPrimary = accentPrimary,
        accentSecondary = accentSecondary,
        accentTertiary = accentTertiary
    )
    LaunchedEffect(backgroundStyle, targetPaletteSig) {
        if (backgroundStyle == PlayerBackgroundStyle.COVER_BLUR) return@LaunchedEffect
        kotlinx.coroutines.delay(140L)
        if (shaderPool.isPaletteStaleForStyle(targetPaletteSig, backgroundStyle)) {
            paletteSettleRevisionState.longValue++
        }
    }

    val latestStyle by rememberUpdatedState(backgroundStyle)
    val latestIsPlaying by rememberUpdatedState(isPlaying)

    // 三端统一按需门控 DSP 频谱遥测：仅在播放页真正可见且处于「律动光晕」模式时通过引用计数激活采样，离页/遮挡/息屏/切后台立即旁路
    DisposableEffect(effectiveRenderActive, backgroundStyle) {
        val wantTelemetry = effectiveRenderActive && backgroundStyle == PlayerBackgroundStyle.RHYTHM_HALO
        if (wantTelemetry) {
            com.concept.music.service.AudioRhythmTelemetry.acquireConsumer()
        }
        onDispose {
            if (wantTelemetry) {
                com.concept.music.service.AudioRhythmTelemetry.releaseConsumer()
            }
        }
    }

    val targetFps = resolveAmbientBackgroundTargetFps(
        explicitMaxFps = maxFps,
        isPowerSaveMode = isPowerSaveMode
    )

    // 严格受 effectiveRenderActive 门控：不在播放页、被全屏浮层遮挡、息屏、或暂停静定后立即退出循环 (0 FPS)
    LaunchedEffect(backgroundStyle, isPlaying, effectiveRenderActive, targetFps) {
        if (!isAnimatedBackground) {
            return@LaunchedEffect
        }
        val shouldStartLoop = isPlaying ||
            simulation.playMomentum > 0.002f ||
            (backgroundStyle == PlayerBackgroundStyle.RHYTHM_HALO &&
                (simulation.liveBassEnergy > 0.09f || simulation.liveBeatImpulse > 0.005f))
        if (!shouldStartLoop) {
            return@LaunchedEffect
        }

        // 全设备默认原生满帧 VSYNC（60Hz/120Hz+），仅在省电模式或显式限帧（targetFps > 0）时主动降频；
        // 低帧率档（如 24/30fps）先挂起协程休眠一个帧间隔再接入 withFrameNanos，彻底消除 120Hz Choreographer 无效空唤醒
        val effectiveLoopFps = if (targetFps > 0) targetFps.coerceIn(10, 120) else 0
        val frameIntervalMs = if (effectiveLoopFps > 0) (1000L / effectiveLoopFps).coerceAtLeast(8L) else 0L
        val minFrameIntervalNanos = if (effectiveLoopFps > 0) {
            val rawIntervalNanos = 1_000_000_000L / effectiveLoopFps
            (rawIntervalNanos - 2_000_000L).coerceAtLeast(0L)
        } else {
            0L
        }
        var lastNanos = 0L
        var lastEmittedNanos = 0L
        var lastEmitSystemNanos = 0L

        while (isActive) {
            if (frameIntervalMs > 0L && lastEmitSystemNanos > 0L) {
                val elapsedMs = (System.nanoTime() - lastEmitSystemNanos) / 1_000_000L
                val sleepMs = frameIntervalMs - elapsedMs - 2L
                if (sleepMs > 0L) {
                    kotlinx.coroutines.delay(sleepMs)
                }
            }
            var keepRunning = false
            withFrameNanos { nanos ->
                if (minFrameIntervalNanos > 0L && lastEmittedNanos > 0L && (nanos - lastEmittedNanos) < minFrameIntervalNanos) {
                    keepRunning = true
                    return@withFrameNanos
                }
                lastEmittedNanos = nanos
                lastEmitSystemNanos = System.nanoTime()
                val dt = if (lastNanos == 0L) 0.0083f else ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.08f)
                lastNanos = nanos

                val styleNow = latestStyle
                val playingNow = latestIsPlaying
                val telemetryActive = styleNow == PlayerBackgroundStyle.RHYTHM_HALO &&
                    playingNow &&
                    com.concept.music.service.AudioRhythmTelemetry.isActive()

                keepRunning = simulation.step(
                    dtSec = dt,
                    isPlaying = playingNow,
                    style = styleNow,
                    telemetryActive = telemetryActive,
                    rawTelemetryBass = if (telemetryActive) com.concept.music.service.AudioRhythmTelemetry.bassEnergy else 0f,
                    rawTelemetryMid = if (telemetryActive) com.concept.music.service.AudioRhythmTelemetry.midEnergy else 0f,
                    rawTelemetryHigh = if (telemetryActive) com.concept.music.service.AudioRhythmTelemetry.highEnergy else 0f,
                    rawTelemetryBeat = if (telemetryActive) com.concept.music.service.AudioRhythmTelemetry.beatImpulse else 0f
                )
                frameRevision++
            }
            if (!keepRunning) {
                break
            }
        }
    }

    // 采用 AnimatedContent 包裹五种背景预设，确保切换背景时平滑淡入淡出且图层独立无残留
    AnimatedContent(
        targetState = backgroundStyle,
        transitionSpec = {
            fadeIn(animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing))
                .togetherWith(fadeOut(animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing)))
        },
        modifier = Modifier.fillMaxSize(),
        label = "NowPlayingBackgroundStyleTransition"
    ) { activeStyle ->
        Box(modifier = Modifier.fillMaxSize()) {
            when (activeStyle) {
                PlayerBackgroundStyle.COVER_BLUR -> {
                    if (coverUrl.isNotEmpty()) {
                        val bgImageModel = remember(coverUrl, context) {
                            val normalizedBg = normalizeKugouThumbUrl(coverUrl, "400").ifBlank { coverUrl }
                            val managedLocal = com.concept.music.data.repository.PlaylistCoverOverrideRepository
                                .resolveVerifiedManagedCoverFile(context, normalizedBg)
                            ImageRequest.Builder(context)
                                .data(managedLocal ?: normalizedBg)
                                .size(400, 400)
                                .precision(coil.size.Precision.INEXACT)
                                .memoryCacheKey("${normalizedBg}_s400")
                                .diskCacheKey(normalizedBg)
                                .allowHardware(android.os.Build.VERSION.SDK_INT < 34)
                                .crossfade(160)
                                .build()
                        }
                        AsyncImage(
                            model = bgImageModel,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.Medium,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawWithCache {
                                val dstW = size.width.roundToInt().coerceAtLeast(1)
                                val dstH = size.height.roundToInt().coerceAtLeast(1)
                                val bakedScrim = getOrBakeCoverBlurScrim(
                                    meshPrimaryArgb = meshColorPrimary.toArgb(),
                                    meshSecondaryArgb = meshColorSecondary.toArgb(),
                                    showLyricView = showLyricView,
                                    dimAlpha = dimAlpha,
                                    isLandscape = dstW > dstH
                                )
                                val dstSize = IntSize(dstW, dstH)
                                onDrawBehind {
                                    drawImage(
                                        image = bakedScrim,
                                        dstSize = dstSize,
                                        filterQuality = FilterQuality.Medium
                                    )
                                }
                            }
                    )
                }

                PlayerBackgroundStyle.FLUID_AURORA -> {
                    // 无限演化三色液态极光：无理数倍频准周期 5 核光场 + 椭圆丝带形变 + 原生 Shader Matrix 零分配绘制
                    val baseBgBrush = remember(meshColorPrimary, meshColorSecondary) {
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFF060A14),
                                meshColorPrimary.copy(alpha = 0.72f),
                                meshColorSecondary.copy(alpha = 0.64f),
                                Color(0xFF050811)
                            )
                        )
                    }
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        @Suppress("UNUSED_VARIABLE")
                        val rev = frameRevision
                        @Suppress("UNUSED_VARIABLE")
                        val settleRev = paletteSettleRevisionState.longValue
                        val w = size.width
                        val h = size.height
                        if (w <= 2f || h <= 2f) return@Canvas
                        val maxDim = maxOf(w, h)

                        drawRect(brush = baseBgBrush)

                        shaderPool.ensurePalette(
                            meshPrimary = meshColorPrimary,
                            meshSecondary = meshColorSecondary,
                            meshTertiary = meshColorTertiary,
                            accentPrimary = accentPrimary,
                            accentSecondary = accentSecondary,
                            accentTertiary = accentTertiary,
                            activeStyle = PlayerBackgroundStyle.FLUID_AURORA
                        )

                        drawIntoCanvas { canvas ->
                            val nc = canvas.nativeCanvas
                            val orbs = simulation.auroraOrbs
                            val shaders = shaderPool.orbShaders
                            val orbLimit = if (android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.R) {
                                minOf(3, orbs.size)
                            } else {
                                orbs.size
                            }
                            for (i in 0 until orbLimit) {
                                val orb = orbs[i]
                                shaderPool.drawTransformedOrb(
                                    nativeCanvas = nc,
                                    shader = shaders[i],
                                    cx = w * orb.normX,
                                    cy = h * orb.normY,
                                    baseRadius = maxDim * orb.radiusRatio,
                                    scaleX = orb.scaleX,
                                    scaleY = orb.scaleY,
                                    rotationDeg = orb.rotationDeg,
                                    alphaScale = orb.alphaScale
                                )
                            }
                        }

                        if (showLyricView) {
                            drawRect(color = Color(0xFF060911).copy(alpha = (dimAlpha * 0.55f).coerceIn(0.20f, 0.78f)))
                        }
                    }
                }

                PlayerBackgroundStyle.RHYTHM_HALO -> {
                    val baseBgBrush = remember(meshColorPrimary) {
                        Brush.verticalGradient(
                            colors = listOf(
                                meshColorPrimary.copy(alpha = 0.85f),
                                Color(0xFF080D18),
                                Color(0xFF05080F)
                            )
                        )
                    }
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        @Suppress("UNUSED_VARIABLE")
                        val rev = frameRevision
                        @Suppress("UNUSED_VARIABLE")
                        val settleRev = paletteSettleRevisionState.longValue
                        if (size.width <= 2f || size.height <= 2f) return@Canvas

                        drawRect(brush = baseBgBrush)
                        val center = Offset(size.width * 0.5f, size.height * 0.40f)
                        val baseR = size.width * 0.36f
                        val pulse = simulation.computeRhythmPulse()
                        val m = simulation.playMomentum

                        shaderPool.ensurePalette(
                            meshPrimary = meshColorPrimary,
                            meshSecondary = meshColorSecondary,
                            meshTertiary = meshColorTertiary,
                            accentPrimary = accentPrimary,
                            accentSecondary = accentSecondary,
                            accentTertiary = accentTertiary,
                            activeStyle = PlayerBackgroundStyle.RHYTHM_HALO
                        )
                        val haloShader = shaderPool.rhythmHaloShader

                        for (ring in 3 downTo 1) {
                            val ringEnergy = when (ring) {
                                3 -> simulation.liveBassEnergy * 0.55f + simulation.liveBeatImpulse * 0.35f
                                2 -> simulation.liveMidEnergy * 0.50f + simulation.liveBassEnergy * 0.25f + simulation.liveBeatImpulse * 0.25f
                                else -> simulation.liveHighEnergy * 0.45f + simulation.liveMidEnergy * 0.30f + simulation.liveBeatImpulse * 0.22f
                            }
                            val activeScale = (0.94f + ringEnergy * 0.34f).coerceIn(0.90f, 1.32f)
                            val dynamicPulse = pulse * (1f - m) + activeScale * m
                            val r = baseR * (1f + ring * 0.24f) * dynamicPulse
                            val alphaBoost = 1f + ringEnergy * 0.55f * m
                            val targetRingAlpha = ((0.22f * alphaBoost) / ring).coerceAtMost(0.42f)
                            if (haloShader != null) {
                                drawIntoCanvas { canvas ->
                                    shaderPool.drawTransformedOrb(
                                        nativeCanvas = canvas.nativeCanvas,
                                        shader = haloShader,
                                        cx = center.x,
                                        cy = center.y,
                                        baseRadius = r,
                                        scaleX = 1f,
                                        scaleY = 1f,
                                        rotationDeg = 0f,
                                        alphaScale = (targetRingAlpha / 0.42f).coerceIn(0f, 1f)
                                    )
                                }
                            }
                            drawCircle(
                                color = accentPrimary.copy(alpha = ((0.15f * alphaBoost) / ring).coerceAtMost(0.32f)),
                                center = center,
                                radius = r * 0.78f,
                                style = Stroke(width = 1.4.dp.toPx())
                            )
                        }
                        if (showLyricView) {
                            drawRect(color = Color(0xFF050811).copy(alpha = (dimAlpha * 0.55f).coerceIn(0.20f, 0.78f)))
                        }
                    }
                }

                PlayerBackgroundStyle.STARLIGHT_NEBULA -> {
                    // 无限演化深空星尘：连续物理微风粒子系统 + 无理频漫游星云 + 原生着色器零分配渲染
                    val baseBgBrush = remember(meshColorPrimary, meshColorTertiary) {
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFF040711),
                                meshColorPrimary.copy(alpha = 0.80f),
                                meshColorTertiary.copy(alpha = 0.68f),
                                Color(0xFF03050B)
                            )
                        )
                    }
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        @Suppress("UNUSED_VARIABLE")
                        val rev = frameRevision
                        @Suppress("UNUSED_VARIABLE")
                        val settleRev = paletteSettleRevisionState.longValue
                        val w = size.width
                        val h = size.height
                        if (w <= 2f || h <= 2f) return@Canvas
                        val maxDim = maxOf(w, h)
                        val dpPx = density

                        drawRect(brush = baseBgBrush)

                        shaderPool.ensurePalette(
                            meshPrimary = meshColorPrimary,
                            meshSecondary = meshColorSecondary,
                            meshTertiary = meshColorTertiary,
                            accentPrimary = accentPrimary,
                            accentSecondary = accentSecondary,
                            accentTertiary = accentTertiary,
                            activeStyle = PlayerBackgroundStyle.STARLIGHT_NEBULA
                        )

                        drawIntoCanvas { canvas ->
                            val nc = canvas.nativeCanvas

                            // 1. 无理频漫游深空星云（3 团持续缓变，永不重置）
                            val clouds = simulation.nebulaClouds
                            val nebShaders = shaderPool.nebulaShaders
                            for (i in clouds.indices) {
                                val cloud = clouds[i]
                                shaderPool.drawTransformedOrb(
                                    nativeCanvas = nc,
                                    shader = nebShaders[i],
                                    cx = w * cloud.normX,
                                    cy = h * cloud.normY,
                                    baseRadius = maxDim * cloud.radiusRatio,
                                    scaleX = cloud.scaleX,
                                    scaleY = cloud.scaleY,
                                    rotationDeg = cloud.rotationDeg,
                                    alphaScale = cloud.alphaScale
                                )
                            }

                            // 2. 连续物理星尘粒子池（复用预渲染 32x32 光晕贴图，0 Shader 克隆、0 分配高速绘制）
                            val stars = simulation.stars
                            val haloBitmaps = shaderPool.starHaloBitmaps
                            val coreColors = shaderPool.starCoreColors
                            val corePaint = shaderPool.starCorePaint
                            val haloPaint = shaderPool.paint
                            val dstRect = shaderPool.starDstRect
                            haloPaint.shader = null

                            for (i in stars.indices) {
                                val star = stars[i]
                                val starAlpha = simulation.computeStarAlpha(star)
                                if (starAlpha <= 0.01f) continue

                                val sx = w * star.x
                                val sy = h * star.y
                                val sr = star.baseRadiusDp * dpPx
                                val slot = star.colorSlot
                                val alphaInt = (starAlpha * 255f).roundToInt().coerceIn(0, 255)

                                if (star.layer >= 1 && slot < haloBitmaps.size) {
                                    val haloR = sr * (if (star.layer == 2) 3.6f else 2.8f)
                                    dstRect.set(sx - haloR, sy - haloR, sx + haloR, sy + haloR)
                                    haloPaint.alpha = alphaInt
                                    nc.drawBitmap(haloBitmaps[slot], null, dstRect, haloPaint)
                                }

                                corePaint.color = coreColors[slot]
                                corePaint.alpha = alphaInt
                                nc.drawCircle(sx, sy, sr, corePaint)
                            }
                        }

                        if (showLyricView) {
                            drawRect(color = Color(0xFF050811).copy(alpha = (dimAlpha * 0.50f).coerceIn(0.18f, 0.75f)))
                        }
                    }
                }

                PlayerBackgroundStyle.DEEP_OLED -> {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        @Suppress("UNUSED_VARIABLE")
                        val settleRev = paletteSettleRevisionState.longValue
                        drawRect(color = Color(0xFF04060A))
                        val dimFactor = (1.35f - dimAlpha).coerceIn(0.25f, 1.0f)
                        shaderPool.ensurePalette(
                            meshPrimary = meshColorPrimary,
                            meshSecondary = meshColorSecondary,
                            meshTertiary = meshColorTertiary,
                            accentPrimary = accentPrimary,
                            accentSecondary = accentSecondary,
                            accentTertiary = accentTertiary,
                            activeStyle = PlayerBackgroundStyle.DEEP_OLED
                        )
                        val oledShader = shaderPool.deepOledShader
                        if (oledShader != null && size.width > 2f && size.height > 2f) {
                            val alphaRatio = ((if (showLyricView) 0.14f else 0.18f) * dimFactor / 0.18f).coerceIn(0f, 1f)
                            drawIntoCanvas { canvas ->
                                shaderPool.drawTransformedOrb(
                                    nativeCanvas = canvas.nativeCanvas,
                                    shader = oledShader,
                                    cx = size.width * 0.5f,
                                    cy = size.height * 0.38f,
                                    baseRadius = size.width * 0.62f,
                                    scaleX = 1f,
                                    scaleY = 1f,
                                    rotationDeg = 0f,
                                    alphaScale = alphaRatio
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
