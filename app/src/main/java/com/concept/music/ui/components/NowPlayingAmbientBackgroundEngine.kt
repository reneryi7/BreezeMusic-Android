package com.concept.music.ui.components

import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.rememberIsPowerSaveMode
import com.concept.music.ui.theme.rememberIsScreenActiveAndVisible
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal fun wrapDeg(deg: Double): Float = (((deg % 360.0) + 360.0) % 360.0).toFloat()

internal fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val span = (edge1 - edge0).coerceAtLeast(1e-5f)
    val t = ((x - edge0) / span).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * 零分配纯原始值 sRGB ARGB -> Björn Ottosson OKLab 感知色彩空间转换（写入预分配 FloatArray 连续 3 槽）。
 */
internal fun argbToOklab(argb: Int, out: FloatArray, offset: Int) {
    fun srgbToLinear(byteVal: Int): Float {
        val c = (byteVal and 0xFF) / 255f
        return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }
    val r = srgbToLinear(argb ushr 16)
    val g = srgbToLinear(argb ushr 8)
    val b = srgbToLinear(argb)

    val l = cbrt((0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b).coerceAtLeast(0f).toDouble()).toFloat()
    val m = cbrt((0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b).coerceAtLeast(0f).toDouble()).toFloat()
    val s = cbrt((0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b).coerceAtLeast(0f).toDouble()).toFloat()

    out[offset] = 0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s
    out[offset + 1] = 1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s
    out[offset + 2] = 0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s
}

/**
 * 零分配纯原始值 OKLab 线性插值反算 sRGB ARGB：彻底消除蓝青↔暖橘等互补色切歌时的灰暗泥泞死区。
 */
internal fun lerpOklabToArgb(
    labA: FloatArray,
    offsetA: Int,
    labB: FloatArray,
    offsetB: Int,
    t: Float,
    alphaByte: Int = 255
): Int {
    val u = t.coerceIn(0f, 1f)
    val l = labA[offsetA] + (labB[offsetB] - labA[offsetA]) * u
    val a = labA[offsetA + 1] + (labB[offsetB + 1] - labA[offsetA + 1]) * u
    val b = labA[offsetA + 2] + (labB[offsetB + 2] - labA[offsetA + 2]) * u

    val l_ = l + 0.3963377774f * a + 0.2158037573f * b
    val m_ = l - 0.1055613458f * a - 0.0638541728f * b
    val s_ = l - 0.0894841775f * a - 1.2914855480f * b

    val lc = l_ * l_ * l_
    val mc = m_ * m_ * m_
    val sc = s_ * s_ * s_

    val linR = (4.0767416621f * lc - 3.3077115913f * mc + 0.2309699292f * sc).coerceIn(0f, 1f)
    val linG = (-1.2684380046f * lc + 2.6097574011f * mc - 0.3413193965f * sc).coerceIn(0f, 1f)
    val linB = (-0.0041960863f * lc - 0.7034186147f * mc + 1.7076147010f * sc).coerceIn(0f, 1f)

    fun linearToSrgbByte(c: Float): Int {
        // 无 pow() 极速 Chilliant sqrt 级联近似（误差 < 0.0003，8-bit 像素与 1/2.4 幂完全等价）
        val s = if (c <= 0.0031308f) {
            12.92f * c
        } else {
            val s1 = sqrt(c)
            val s2 = sqrt(s1)
            val s3 = sqrt(s2)
            (0.662002687f * s1 + 0.684122060f * s2 - 0.323583601f * s3 - 0.022541147f * c).coerceIn(0f, 1f)
        }
        return (s * 255f + 0.5f).toInt().coerceIn(0, 255)
    }
    return ((alphaByte and 0xFF) shl 24) or
        (linearToSrgbByte(linR) shl 16) or
        (linearToSrgbByte(linG) shl 8) or
        linearToSrgbByte(linB)
}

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
 * 律动光晕单枚节拍扩散冲击波状态（固定 4 槽预分配池，每帧零内存分配）。
 */
internal class RhythmShockwave(
    var active: Boolean = false,
    var progress: Float = 0f,
    var durationSec: Float = 1.18f,
    var strength: Float = 0.6f,
    var colorSlot: Int = 0
)

/**
 * 律动光晕轨道共振星尘粒子（固定 26 槽预分配池，极坐标慢旋 + 鼓点径向轻推回弹，零内存分配）。
 */
internal class RhythmOrbitalParticle(
    var angleRad: Float,
    var angularVel: Float,
    var baseRadiusFactor: Float,
    var radialKick: Float,
    var sizeDp: Float,
    var layer: Int,
    var colorSlot: Int,
    var twinkleFreq: Double,
    var twinklePhase: Double,
    var driftPhase: Double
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

    /** 律动光晕三频实时能量、宏观热化动量、无界单调扫光角与 4 轴无理频持续演化相位 */
    var liveBassEnergy: Float = 0.08f
        private set
    var liveMidEnergy: Float = 0.06f
        private set
    var liveHighEnergy: Float = 0.05f
        private set
    var liveBeatImpulse: Float = 0f
        private set
    /** 无界双精度扫光累加角（严禁提前 `% 360` 再乘非整数倍频，彻底根除 14~20s 定时回跳） */
    var rhythmInnerSweepDeg: Double = 24.0
        private set
    var rhythmOuterSweepDeg: Double = 188.0
        private set
    var rhythmOrbitTiltDeg: Float = -20f
        private set
    var rhythmOrbitFlatRatio: Float = 0.40f
        private set
    var rhythmBeatSplitFactor: Float = 0f
        private set
    /** 宏观情绪热化动量 [0.16f, 1f]：副歌 2.6s 蓄能绽放、主歌/间奏 6.2s 柔缓余晖，绝不瞬间塌回静态圆环 */
    var macroAuraBloom: Float = 0.16f
        private set
    /** 4 轴互不通约无理频 DDS 相位累加器：持续推动偏心进动、3D 星轨章动、谐波形态权重与三色重心流转 */
    var evolutionPhaseA: Double = 3.17
        private set
    var evolutionPhaseB: Double = 7.42
        private set
    var evolutionPhaseC: Double = 11.89
        private set
    var evolutionPhaseD: Double = 5.63
        private set
    /** 真实 DSP 频谱平滑接入权重 [0f, 1f]，彻底消除静默/缓冲 600ms 硬切合成正弦的割裂感 */
    var telemetryBlend: Float = 0f
        private set
    /** 双槽切歌色板过渡进度 [0f, 1f]（在引擎 Draw-Phase 内部以 120Hz 丝滑推进，0 重组） */
    var paletteTransitionProgress: Float = 1f
        private set

    private var rhythmBeatBaseline: Float = 0.08f
    private var rhythmPrevRawBeat: Float = 0f
    private var rhythmShockwaveCooldownSec: Float = 0f
    private var rhythmNextShockwaveSlot: Int = 0
    private var rhythmNextShockwaveColor: Int = 0
    private var trackSwitchGraceSec: Float = 0f
    private var onsetSuppressSec: Float = 0f
    private var hasInitializedFocal: Boolean = false
    var smoothFocalNormX: Float = 0.50f
        private set
    var smoothFocalNormY: Float = 0.39f
        private set

    fun startPaletteTransition() {
        paletteTransitionProgress = 0f
    }

    fun isPaletteTransitioning(): Boolean = paletteTransitionProgress < 0.999f

    /**
     * 切歌平滑连续性通知：
     * 1. 启动 0.85s 缓冲巡航动量锁，避免短暂缓冲导致光晕急刹塌陷；
     * 2. 启动 0.42s 防误触节拍抑制窗，防止新歌首帧解码尖峰误炸白环；
     * 3. 保留宏观余晖与在途涟漪，并轻柔发射 1 道低透明度换色光波将新专辑色相推向画布四周。
     */
    fun notifyTrackChanged(isPlaying: Boolean) {
        if (isPlaying) {
            trackSwitchGraceSec = 0.85f
            onsetSuppressSec = 0.42f
            rhythmBeatBaseline = maxOf(rhythmBeatBaseline, 0.24f)
            spawnRhythmShockwave(strength = 0.46f, disturbParticles = false, durationOverrideSec = 1.12f)
        }
    }

    fun resolveSmoothedFocal(
        targetNormX: Float,
        targetNormY: Float,
        dtSec: Float,
        snapImmediate: Boolean = false
    ) {
        val safeX = targetNormX.coerceIn(0.10f, 0.90f)
        val safeY = targetNormY.coerceIn(0.12f, 0.88f)
        if (!hasInitializedFocal || snapImmediate) {
            hasInitializedFocal = true
            smoothFocalNormX = safeX
            smoothFocalNormY = safeY
            return
        }
        val a = (1.0 - exp((-dtSec.coerceIn(0.001f, 0.08f) / 0.075f).toDouble())).toFloat().coerceIn(0.05f, 1f)
        smoothFocalNormX += (safeX - smoothFocalNormX) * a
        smoothFocalNormY += (safeY - smoothFocalNormY) * a
        if (abs(smoothFocalNormX - safeX) < 0.0004f) smoothFocalNormX = safeX
        if (abs(smoothFocalNormY - safeY) < 0.0004f) smoothFocalNormY = safeY
    }

    val stars: Array<AmbientStarParticle> = Array(STAR_COUNT) { idx ->
        createInitialStar(idx)
    }

    val auroraOrbs: Array<AmbientFluidOrbSnapshot> = Array(AURORA_ORB_COUNT) {
        AmbientFluidOrbSnapshot()
    }

    val nebulaClouds: Array<AmbientFluidOrbSnapshot> = Array(NEBULA_CLOUD_COUNT) {
        AmbientFluidOrbSnapshot()
    }

    val rhythmAmbientOrbs: Array<AmbientFluidOrbSnapshot> = Array(RHYTHM_AMBIENT_ORB_COUNT) {
        AmbientFluidOrbSnapshot()
    }

    val rhythmShockwaves: Array<RhythmShockwave> = Array(RHYTHM_SHOCKWAVE_POOL_SIZE) {
        RhythmShockwave()
    }

    val rhythmParticles: Array<RhythmOrbitalParticle> = Array(RHYTHM_PARTICLE_COUNT) { idx ->
        createInitialRhythmParticle(idx)
    }

    init {
        updateFluidOrbsSnapshot()
        updateNebulaCloudsSnapshot()
        updateRhythmAmbientOrbsSnapshot()
    }

    private fun createInitialRhythmParticle(index: Int): RhythmOrbitalParticle {
        val layer = when {
            index < 10 -> 0
            index < 20 -> 1
            else -> 2
        }
        val direction = if (index % 3 == 0) -1f else 1f
        val speed = when (layer) {
            0 -> nextRange(0.06f, 0.13f)
            1 -> nextRange(0.11f, 0.20f)
            else -> nextRange(0.16f, 0.28f)
        } * direction
        return RhythmOrbitalParticle(
            angleRad = nextRange(0f, (2.0 * PI).toFloat()),
            angularVel = speed,
            baseRadiusFactor = when (layer) {
                0 -> nextRange(0.84f, 1.16f)
                1 -> nextRange(1.12f, 1.46f)
                else -> nextRange(1.38f, 1.72f)
            },
            radialKick = 0f,
            sizeDp = when (layer) {
                0 -> nextRange(1.05f, 1.45f)
                1 -> nextRange(1.40f, 1.95f)
                else -> nextRange(1.80f, 2.45f)
            },
            layer = layer,
            colorSlot = index % 5,
            twinkleFreq = 0.72 + nextUnitFloat() * 1.48,
            twinklePhase = nextUnitFloat() * 6.2831853,
            driftPhase = nextUnitFloat() * 6.2831853
        )
    }

    fun hasActiveRhythmShockwaves(): Boolean {
        for (i in rhythmShockwaves.indices) {
            if (rhythmShockwaves[i].active) return true
        }
        return false
    }

    private fun spawnRhythmShockwave(
        strength: Float,
        disturbParticles: Boolean = true,
        durationOverrideSec: Float? = null
    ) {
        var slot = -1
        for (i in rhythmShockwaves.indices) {
            if (!rhythmShockwaves[i].active) {
                slot = i
                break
            }
        }
        if (slot < 0) {
            slot = rhythmNextShockwaveSlot
            rhythmNextShockwaveSlot = (rhythmNextShockwaveSlot + 1) % rhythmShockwaves.size
        }
        val clampedStrength = strength.coerceIn(0.38f, 1.0f)
        rhythmShockwaves[slot].apply {
            active = true
            progress = 0f
            durationSec = durationOverrideSec ?: (1.30f - clampedStrength * 0.24f).coerceIn(1.02f, 1.34f)
            this.strength = clampedStrength
            colorSlot = rhythmNextShockwaveColor
        }
        rhythmNextShockwaveColor = (rhythmNextShockwaveColor + 1) % 3

        if (disturbParticles) {
            // 节拍瞬间给轨道微粒施加克制的径向弹性轻推（保持圆环呼应感而不炸屏）
            for (i in rhythmParticles.indices) {
                val p = rhythmParticles[i]
                val layerGain = when (p.layer) {
                    0 -> 0.055f
                    1 -> 0.085f
                    else -> 0.115f
                }
                p.radialKick = (p.radialKick + clampedStrength * layerGain).coerceAtMost(0.16f)
            }
        }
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
        if (trackSwitchGraceSec > 0f) {
            trackSwitchGraceSec = (trackSwitchGraceSec - safeDt).coerceAtLeast(0f)
        }
        if (onsetSuppressSec > 0f) {
            onsetSuppressSec = (onsetSuppressSec - safeDt).coerceAtLeast(0f)
        }

        // 双槽切歌色板 680ms 丝滑过渡时钟（暂停态也可平滑走完换色再停帧 0 FPS）
        var paletteTransitionActive = false
        if (paletteTransitionProgress < 1f) {
            paletteTransitionProgress = (paletteTransitionProgress + safeDt / PALETTE_CROSSFADE_DURATION_SEC).coerceAtMost(1f)
            paletteTransitionActive = paletteTransitionProgress < 0.999f
        }

        val rawTargetMomentum = if (isPlaying) 1f else 0f
        // 切歌缓冲宽限期内维持温和巡航动量（≥ 0.48），避免缓冲瞬断导致光晕先猛塌再弹起
        val targetMomentum = if (trackSwitchGraceSec > 0f) maxOf(rawTargetMomentum, 0.48f) else rawTargetMomentum
        // 平滑指数阻尼：暂停约 900ms 丝滑静泊，恢复播放柔和提速
        val dampRate = if (targetMomentum > playMomentum) 4.2f else 3.4f
        val alpha = 1f - exp((-dampRate * safeDt).toDouble()).toFloat()
        playMomentum = (playMomentum + (targetMomentum - playMomentum) * alpha).coerceIn(0f, 1f)
        if (!isPlaying && trackSwitchGraceSec <= 0f && playMomentum < 0.0015f) {
            playMomentum = 0f
        }

        val effectiveDt = safeDt * playMomentum
        var keepRunning = playMomentum > 0.0015f || paletteTransitionActive

        if (effectiveDt > 0f) {
            elapsedSec += effectiveDt.toDouble()
            when (style) {
                PlayerBackgroundStyle.FLUID_AURORA -> updateFluidOrbsSnapshot()
                PlayerBackgroundStyle.STARLIGHT_NEBULA -> {
                    updateNebulaCloudsSnapshot()
                    stepStarfield(effectiveDt)
                }
                PlayerBackgroundStyle.RHYTHM_HALO -> updateRhythmAmbientOrbsSnapshot()
                else -> Unit
            }
        }

        if (style == PlayerBackgroundStyle.RHYTHM_HALO) {
            val t = elapsedSec
            fun softKnee(x: Float): Float {
                val c = x.coerceIn(0f, 1f)
                return ((c / (c + 0.56f)) * 1.56f).coerceIn(0f, 1f)
            }
            fun expAlpha(dt: Float, tauSec: Float): Float =
                (1.0 - exp((-dt / tauSec).toDouble())).toFloat().coerceIn(0.008f, 0.95f)

            // 连续遥测软混合权重：消除 600ms 静音/缓冲硬切合成循环的突兀跳变
            val targetTelBlend = if (telemetryActive) 1f else 0f
            telemetryBlend += (targetTelBlend - telemetryBlend) * expAlpha(safeDt, if (telemetryActive) 0.16f else 0.48f)

            // 超柔和无理频底层自然呼吸（仅在无遥测或极轻静默段提供温润生命力，绝不发射突兀机械假节拍）
            val ambientBass = 0.22f + 0.10f * (0.5f + 0.5f * sin(t * 1.173 + 0.4 * sin(t * 0.431)).toFloat())
            val ambientMid = 0.19f + 0.09f * (0.5f + 0.5f * cos(t * 0.941 * GOLDEN_RATIO + 0.7).toFloat())
            val ambientHigh = 0.15f + 0.08f * (0.5f + 0.5f * sin(t * 1.387 * SQRT_2 + 1.4).toFloat())
            val ambientBeat = 0.08f * ((0.5f + 0.5f * sin(t * 1.291 + 0.5 * cos(t * 0.517)).toFloat()).pow(3))

            val realBass = softKnee(rawTelemetryBass)
            val realMid = softKnee(rawTelemetryMid)
            val realHigh = softKnee(rawTelemetryHigh)
            val realBeat = rawTelemetryBeat.coerceIn(0f, 1f)

            val rawBass = ambientBass + (realBass - ambientBass) * telemetryBlend
            val rawMid = ambientMid + (realMid - ambientMid) * telemetryBlend
            val rawHigh = ambientHigh + (realHigh - ambientHigh) * telemetryBlend
            val rawBeat = ambientBeat + (realBeat - ambientBeat) * telemetryBlend

            val m = playMomentum
            val targetBass = 0.08f + (rawBass - 0.08f) * m
            val targetMid = 0.06f + (rawMid - 0.06f) * m
            val targetHigh = 0.05f + (rawHigh - 0.05f) * m
            val targetBeat = rawBeat * m

            // 严格帧率无关非对称包络 + 暂停释音展宽（暂停时拉长至 0.55~0.75s 丝滑归于平静，杜绝猛缩抽搐）
            val bassReleaseTau = if (isPlaying) 0.220f else 0.620f
            val midReleaseTau = if (isPlaying) 0.190f else 0.580f
            val highReleaseTau = if (isPlaying) 0.095f else 0.480f
            val beatReleaseTau = if (isPlaying) 0.170f else 0.450f

            liveBassEnergy += (targetBass - liveBassEnergy) * expAlpha(safeDt, if (targetBass > liveBassEnergy) 0.028f else bassReleaseTau)
            liveMidEnergy += (targetMid - liveMidEnergy) * expAlpha(safeDt, if (targetMid > liveMidEnergy) 0.050f else midReleaseTau)
            liveHighEnergy += (targetHigh - liveHighEnergy) * expAlpha(safeDt, if (targetHigh > liveHighEnergy) 0.018f else highReleaseTau)
            liveBeatImpulse += (targetBeat - liveBeatImpulse) * expAlpha(safeDt, if (targetBeat > liveBeatImpulse) 0.016f else beatReleaseTau)
            rhythmBeatSplitFactor += (liveBeatImpulse - rhythmBeatSplitFactor) * expAlpha(
                safeDt,
                if (liveBeatImpulse > rhythmBeatSplitFactor) 0.024f else if (isPlaying) 0.210f else 0.480f
            )

            // 宏观情绪热化记忆：副歌 2.6s 渐进盛放、主歌 6.2s 余晖呼吸、暂停 1.15s 温柔沉静至 0.16f
            val compositeE = (liveBassEnergy * 0.45f + liveMidEnergy * 0.35f + liveHighEnergy * 0.20f).coerceIn(0f, 1f)
            val bloomTarget = if (isPlaying || trackSwitchGraceSec > 0f) {
                ((compositeE / (compositeE + 0.34f)) * 1.34f).coerceIn(0.16f, 1f)
            } else {
                0.16f
            }
            val bloomTau = when {
                bloomTarget > macroAuraBloom -> 2.60f
                isPlaying -> 6.20f
                else -> 1.15f
            }
            macroAuraBloom += (bloomTarget - macroAuraBloom) * expAlpha(safeDt, bloomTau)

            // 无界单调 DDS 扫光角与 4 轴无理频演化相位（暂停时原位冻结，恢复播放零跳变续演，百年永不回跳）
            if (effectiveDt > 0f) {
                val bloomBoost = 0.72f + 0.56f * macroAuraBloom
                rhythmInnerSweepDeg += ((10.8f * bloomBoost + liveMidEnergy * 18f + liveBeatImpulse * 18f) * effectiveDt).toDouble()
                rhythmOuterSweepDeg -= ((7.6f * bloomBoost + liveHighEnergy * 15f + liveBassEnergy * 9f) * effectiveDt).toDouble()

                val driftDt = (0.42 + 1.08 * macroAuraBloom) * effectiveDt.toDouble()
                evolutionPhaseA += 0.118 * driftDt
                evolutionPhaseB += 0.118 * GOLDEN_RATIO * driftDt
                evolutionPhaseC += 0.118 * SQRT_2 * driftDt
                evolutionPhaseD += 0.118 * SQRT_3 * driftDt

                // 3D 星轨双轴准周期章动（倾角与扁平投影同步非周期演化，不再是单正弦来回摆动）
                rhythmOrbitTiltDeg = (-19.5 + 11.5 * sin(evolutionPhaseA * 1.35) + 5.5 * cos(evolutionPhaseB * 0.85)).toFloat()
                rhythmOrbitFlatRatio = (0.39 + 0.095 * sin(evolutionPhaseC * 1.12 + 0.6) + 0.045 * cos(evolutionPhaseD * 0.78)).toFloat()
                    .coerceIn(0.26f, 0.54f)
            }

            // 节拍冲击波上升沿 + 自适应本底阈值 + 0.30s 防频闪不应期门控 + 切歌抑制窗（遵循 WCAG 2.3.1）
            rhythmShockwaveCooldownSec = (rhythmShockwaveCooldownSec - safeDt).coerceAtLeast(0f)
            rhythmBeatBaseline += (rawBeat - rhythmBeatBaseline) * expAlpha(safeDt, 0.480f)
            if (isPlaying && m > 0.35f && rhythmShockwaveCooldownSec <= 0f && onsetSuppressSec <= 0f) {
                if (telemetryActive) {
                    val onsetThreshold = maxOf(0.24f, rhythmBeatBaseline * 1.38f + 0.065f)
                    val risingEdge = (rawBeat - rhythmPrevRawBeat) > 0.022f
                    if (rawBeat > onsetThreshold && risingEdge) {
                        val strength = ((rawBeat - rhythmBeatBaseline) * 1.75f + liveBassEnergy * 0.35f).coerceIn(0.42f, 1.0f)
                        spawnRhythmShockwave(strength)
                        rhythmShockwaveCooldownSec = RHYTHM_SHOCKWAVE_COOLDOWN_SEC
                    }
                }
            }
            rhythmPrevRawBeat = rawBeat

            // 在途冲击波使用 safeDt 推进，确保暂停时平滑扩张淡出至 0 后彻底停帧
            var anyShockwaveActive = false
            for (i in rhythmShockwaves.indices) {
                val sw = rhythmShockwaves[i]
                if (!sw.active) continue
                sw.progress += safeDt / sw.durationSec
                if (sw.progress >= 1f) {
                    sw.active = false
                    sw.progress = 0f
                } else {
                    anyShockwaveActive = true
                }
            }

            // 推进轨道共振微粒与径向轻推平滑回弹
            val kickDecay = expAlpha(safeDt, 0.280f)
            val twoPiF = (2.0 * PI).toFloat()
            val orbitSpeedBoost = 0.85f + macroAuraBloom * 0.42f + liveMidEnergy * 0.55f + liveHighEnergy * 0.35f
            for (i in rhythmParticles.indices) {
                val p = rhythmParticles[i]
                if (effectiveDt > 0f) {
                    var nextAngle = p.angleRad + p.angularVel * orbitSpeedBoost * effectiveDt
                    while (nextAngle >= twoPiF) nextAngle -= twoPiF
                    while (nextAngle < 0f) nextAngle += twoPiF
                    p.angleRad = nextAngle
                }
                if (p.radialKick > 0.0005f) {
                    p.radialKick *= (1f - kickDecay)
                    if (p.radialKick < 0.0005f) p.radialKick = 0f
                }
            }

            if (anyShockwaveActive ||
                abs(liveBassEnergy - 0.08f) > 0.004f ||
                abs(macroAuraBloom - 0.16f) > 0.006f ||
                liveBeatImpulse > 0.004f ||
                rhythmBeatSplitFactor > 0.004f
            ) {
                keepRunning = true
            }
        }

        return keepRunning || isPlaying || paletteTransitionActive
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

    /**
     * 更新律动光晕底层 3 团无理频慢漂偏心三色星云快照（持续流动交融，绝不僵化循环）。
     */
    private fun updateRhythmAmbientOrbsSnapshot() {
        val t = elapsedSec
        rhythmAmbientOrbs[0].apply {
            normX = (0.26 + 0.16 * cos(t * 0.119) + 0.07 * sin(t * 0.119 * GOLDEN_RATIO + 0.6)).toFloat()
            normY = (0.24 + 0.14 * sin(t * 0.103 * SQRT_2) + 0.06 * cos(t * 0.089 * SQRT_3)).toFloat()
            radiusRatio = (0.62 + 0.08 * sin(t * 0.161 * GOLDEN_RATIO)).toFloat()
            scaleX = (1.22 + 0.16 * cos(t * 0.097 * SQRT_2)).toFloat()
            scaleY = (0.86 + 0.14 * sin(t * 0.113 * SQRT_3)).toFloat()
            rotationDeg = wrapDeg(t * 2.6 + 18.0 * sin(t * 0.071 * GOLDEN_RATIO))
            alphaScale = (0.70 + 0.24 * sin(evolutionPhaseA * 0.88 + 0.5)).toFloat()
        }
        rhythmAmbientOrbs[1].apply {
            normX = (0.76 - 0.15 * sin(t * 0.113 * SQRT_2 + 1.3) + 0.06 * cos(t * 0.093 * SQRT_3)).toFloat()
            normY = (0.72 + 0.13 * cos(t * 0.127 * GOLDEN_RATIO + 0.9) + 0.06 * sin(t * 0.101 * PI * 0.25)).toFloat()
            radiusRatio = (0.60 + 0.07 * cos(t * 0.153 * SQRT_3 + 1.4)).toFloat()
            scaleX = (0.88 + 0.16 * sin(t * 0.107 * GOLDEN_RATIO)).toFloat()
            scaleY = (1.20 + 0.15 * cos(t * 0.089 * SQRT_2)).toFloat()
            rotationDeg = wrapDeg(-t * 2.3 + 20.0 * cos(t * 0.061 * SQRT_3))
            alphaScale = (0.68 + 0.26 * cos(evolutionPhaseB * 0.79 + 2.1)).toFloat()
        }
        rhythmAmbientOrbs[2].apply {
            normX = (0.50 + 0.18 * sin(t * 0.097 * SQRT_3 + 2.5) + 0.07 * cos(t * 0.131 * PI * 0.25)).toFloat()
            normY = (0.48 - 0.15 * cos(t * 0.107 * GOLDEN_RATIO + 1.2) + 0.06 * sin(t * 0.091 * SQRT_2)).toFloat()
            radiusRatio = (0.56 + 0.08 * sin(t * 0.149 * SQRT_2 + 1.8)).toFloat()
            scaleX = (1.16 + 0.17 * sin(t * 0.083 * SQRT_3)).toFloat()
            scaleY = (0.90 + 0.15 * cos(t * 0.101 * GOLDEN_RATIO)).toFloat()
            rotationDeg = wrapDeg(t * 1.9 + 22.0 * sin(t * 0.059 * SQRT_2))
            alphaScale = (0.62 + 0.28 * sin(evolutionPhaseC * 0.73 + 3.4)).toFloat()
        }
    }

    fun computeRhythmPulse(): Float {
        val m = playMomentum
        val wave = 0.5f + 0.34f * sin(elapsedSec * 1.73).toFloat() + 0.16f * cos(elapsedSec * 1.73 * GOLDEN_RATIO + 0.8).toFloat()
        return 0.96f + (0.04f + 0.09f * m) * wave
    }

    fun computeRhythmParticleAlpha(p: RhythmOrbitalParticle): Float {
        val twinkle = 0.36f + 0.64f * (0.5f + 0.5f * sin(elapsedSec * p.twinkleFreq + p.twinklePhase).toFloat())
        val highBoost = 1f + (liveHighEnergy * 0.38f + macroAuraBloom * 0.16f) * playMomentum
        val baseLayerAlpha = when (p.layer) {
            0 -> 0.42f
            1 -> 0.58f
            else -> 0.74f
        }
        return (baseLayerAlpha * twinkle * highBoost).coerceIn(0f, 0.90f)
    }

    companion object {
        const val STAR_COUNT = 56
        const val AURORA_ORB_COUNT = 5
        const val NEBULA_CLOUD_COUNT = 3
        const val RHYTHM_AMBIENT_ORB_COUNT = 3
        const val RHYTHM_SHOCKWAVE_POOL_SIZE = 4
        const val RHYTHM_PARTICLE_COUNT = 26
        const val RHYTHM_SHOCKWAVE_COOLDOWN_SEC = 0.30f
        const val RHYTHM_WAVE_SEGMENTS = 64
        const val PALETTE_CROSSFADE_DURATION_SEC = 0.68f

        private const val GOLDEN_RATIO = 1.618033988749895
        private const val SQRT_2 = 1.4142135623730951
        private const val SQRT_3 = 1.7320508075688772

        // 预计算极坐标单位圆与 2/3/5/7 阶角谐波三角查表（每帧 64 顶点纯乘加，0 堆分配）
        val RHYTHM_COS1 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> cos(2.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_SIN1 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> sin(2.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_COS2 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> cos(4.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_SIN2 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> sin(4.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_COS3 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> cos(6.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_SIN3 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> sin(6.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_COS5 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> cos(10.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_SIN5 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> sin(10.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_COS7 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> cos(14.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_SIN7 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> sin(14.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }

        /**
         * 零分配构建 C1 连续闭环极坐标 2/3/5/7 阶谐波声波环（复用 Path.rewind() 保留底层顶点缓冲区）。
         * 利用和角恒等式 sin(nθ + φ) = sin(nθ)cos(φ) + cos(nθ)sin(φ) 彻底消除顶点循环内的三角函数调用。
         */
        fun buildHarmonicWavePath(
            outPath: Path,
            cx: Float,
            cy: Float,
            baseRadius: Float,
            amp2: Float = 0f,
            phase2Rad: Double = 0.0,
            amp3: Float,
            phase3Rad: Double,
            amp5: Float,
            phase5Rad: Double,
            amp7: Float,
            phase7Rad: Double,
            step: Int = 1
        ) {
            outPath.rewind()
            val n = RHYTHM_WAVE_SEGMENTS
            val safeStep = if (step >= 2) 2 else 1
            val c2 = cos(phase2Rad).toFloat()
            val s2 = sin(phase2Rad).toFloat()
            val c3 = cos(phase3Rad).toFloat()
            val s3 = sin(phase3Rad).toFloat()
            val c5 = cos(phase5Rad).toFloat()
            val s5 = sin(phase5Rad).toFloat()
            val c7 = cos(phase7Rad).toFloat()
            val s7 = sin(phase7Rad).toFloat()

            val lastIdx = n - safeStep
            var rTmp = baseRadius * (
                1f +
                    amp2 * (RHYTHM_SIN2[lastIdx] * c2 + RHYTHM_COS2[lastIdx] * s2) +
                    amp3 * (RHYTHM_SIN3[lastIdx] * c3 + RHYTHM_COS3[lastIdx] * s3) +
                    amp5 * (RHYTHM_SIN5[lastIdx] * c5 + RHYTHM_COS5[lastIdx] * s5) +
                    amp7 * (RHYTHM_SIN7[lastIdx] * c7 + RHYTHM_COS7[lastIdx] * s7)
                )
            var prevX = cx + RHYTHM_COS1[lastIdx] * rTmp
            var prevY = cy + RHYTHM_SIN1[lastIdx] * rTmp

            rTmp = baseRadius * (
                1f +
                    amp2 * (RHYTHM_SIN2[0] * c2 + RHYTHM_COS2[0] * s2) +
                    amp3 * (RHYTHM_SIN3[0] * c3 + RHYTHM_COS3[0] * s3) +
                    amp5 * (RHYTHM_SIN5[0] * c5 + RHYTHM_COS5[0] * s5) +
                    amp7 * (RHYTHM_SIN7[0] * c7 + RHYTHM_COS7[0] * s7)
                )
            val firstX = cx + RHYTHM_COS1[0] * rTmp
            val firstY = cy + RHYTHM_SIN1[0] * rTmp
            val startMidX = (prevX + firstX) * 0.5f
            val startMidY = (prevY + firstY) * 0.5f
            outPath.moveTo(startMidX, startMidY)

            prevX = firstX
            prevY = firstY
            var idx = safeStep
            while (idx < n) {
                rTmp = baseRadius * (
                    1f +
                        amp2 * (RHYTHM_SIN2[idx] * c2 + RHYTHM_COS2[idx] * s2) +
                        amp3 * (RHYTHM_SIN3[idx] * c3 + RHYTHM_COS3[idx] * s3) +
                        amp5 * (RHYTHM_SIN5[idx] * c5 + RHYTHM_COS5[idx] * s5) +
                        amp7 * (RHYTHM_SIN7[idx] * c7 + RHYTHM_COS7[idx] * s7)
                    )
                val curX = cx + RHYTHM_COS1[idx] * rTmp
                val curY = cy + RHYTHM_SIN1[idx] * rTmp
                outPath.quadTo(prevX, prevY, (prevX + curX) * 0.5f, (prevY + curY) * 0.5f)
                prevX = curX
                prevY = curY
                idx += safeStep
            }
            outPath.quadTo(prevX, prevY, startMidX, startMidY)
            outPath.close()
        }
    }
}

/**
 * 律动光晕单套专辑色板不可变渲染包（每切一首歌仅一次性构建，切歌期间通过双槽等功率交叉淡化实现 120fps 零阶梯溶色）。
 */
private class RhythmPaletteBank(
    val signature: Long,
    val bgLinearShader: LinearGradient,
    val backdropShaders: Array<RadialGradient>,
    val coreHaloShader: RadialGradient,
    val outerHaloShader: RadialGradient,
    val ringSweepShaders: Array<SweepGradient>,
    val orbitalSweepShader: SweepGradient,
    val sparkBitmaps: Array<Bitmap>,
    val sparkCompositeBitmaps: Array<Bitmap>,
    val sparkCoreColors: IntArray,
    val ringAccentColors: IntArray,
    val accentLabs: FloatArray,
    val sparkLabs: FloatArray
)

/**
 * 原生 Skia 单位径向渐变着色器缓存池：
 * 仅在封面提取主题色发生变化时重建，每帧仅通过 Matrix 做仿射缩放/旋转/平移变换，实现 0 字节每帧内存分配。
 */
private class AmbientShaderPool {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    val starCorePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    val rhythmStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val rhythmGlowStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val matrix = Matrix()
    val sweepMatrix = Matrix()
    val bgMatrix = Matrix()
    val starDstRect = RectF()
    val arcRect = RectF()
    val rhythmWavePath = Path()
    // 预分配每帧溶色缓存槽（避免切歌 680ms 期循环内 36 次重复 OKLab 反算）
    val frameAccentMidColors = IntArray(3)
    val frameAccentOuterColors = IntArray(3)
    val frameSparkMidColors = IntArray(5)
    val frameSparkOuterColors = IntArray(5)

    private var cachedOrbSig: Long = Long.MIN_VALUE
    private var cachedNebulaSig: Long = Long.MIN_VALUE
    private var lastRebuildNanos: Long = 0L
    private var lastRhythmBankBuildNanos: Long = 0L
    var orbShaders: Array<RadialGradient> = emptyArray()
        private set
    var nebulaShaders: Array<RadialGradient> = emptyArray()
        private set
    // 预渲染 5 张 32x32 轻量星尘光晕纹理图（含亮核一体化图），单 drawBitmap 替代 drawBitmap+drawCircle，零 FBO 开销
    var starHaloBitmaps: Array<Bitmap> = emptyArray()
        private set
    var starCompositeBitmaps: Array<Bitmap> = emptyArray()
        private set
    var starCoreColors: IntArray = IntArray(5)
        private set

    // 律动光晕双槽色板库：切歌仅一次性构建 incomingBank，680ms 过渡期间零 Shader/Bitmap 重建、零阶梯跳色
    var rhythmCurrentBank: RhythmPaletteBank? = null
        private set
    var rhythmIncomingBank: RhythmPaletteBank? = null
        private set

    fun commitRhythmIncomingBank() {
        val incoming = rhythmIncomingBank ?: return
        rhythmCurrentBank = incoming
        rhythmIncomingBank = null
    }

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
        PlayerBackgroundStyle.RHYTHM_HALO -> {
            val activeTargetSig = rhythmIncomingBank?.signature ?: rhythmCurrentBank?.signature
            rhythmCurrentBank == null || activeTargetSig != sig
        }
        PlayerBackgroundStyle.COVER_BLUR -> false
    }

    private fun unitRadial(c0: Color, c1: Color? = null): RadialGradient {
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

    private fun bakeGlowSprites(
        colors: Array<Color>,
        haloAlpha: Float,
        coreDotRadiusRatio: Float = 0f
    ): Array<Bitmap> {
        val spriteSize = 32
        val spriteCenter = spriteSize * 0.5f
        val spritePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val coreDotPaint = if (coreDotRadiusRatio > 0f) Paint(Paint.ANTI_ALIAS_FLAG) else null
        return Array(colors.size) { idx ->
            val bmp = Bitmap.createBitmap(spriteSize, spriteSize, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bmp)
            spritePaint.shader = RadialGradient(
                spriteCenter,
                spriteCenter,
                spriteCenter,
                intArrayOf(colors[idx].copy(alpha = haloAlpha).toArgb(), 0x00000000),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            c.drawCircle(spriteCenter, spriteCenter, spriteCenter, spritePaint)
            if (coreDotPaint != null) {
                coreDotPaint.color = colors[idx].toArgb()
                c.drawCircle(spriteCenter, spriteCenter, spriteCenter * coreDotRadiusRatio, coreDotPaint)
            }
            bmp
        }
    }

    private fun buildRhythmPaletteBank(
        sig: Long,
        meshPrimary: Color,
        meshSecondary: Color,
        meshTertiary: Color,
        accentPrimary: Color,
        accentSecondary: Color,
        accentTertiary: Color
    ): RhythmPaletteBank {
        val luminousHighlight = lerp(accentPrimary, Color(0xFFFFF6E5), 0.42f)
        val crispSecondaryHighlight = lerp(accentSecondary, Color.White, 0.28f)
        val prismTertiary = lerp(accentTertiary, Color(0xFFEAF4FF), 0.22f)

        val bgLinearShader = LinearGradient(
            0f, 0f, 0f, 1f,
            intArrayOf(
                Color(0xFF050812).toArgb(),
                meshPrimary.copy(alpha = 0.78f).toArgb(),
                meshSecondary.copy(alpha = 0.56f).toArgb(),
                meshTertiary.copy(alpha = 0.44f).toArgb(),
                Color(0xFF040710).toArgb()
            ),
            floatArrayOf(0f, 0.28f, 0.54f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )

        val backdropShaders = arrayOf(
            unitRadial(accentPrimary.copy(alpha = 0.24f), meshPrimary.copy(alpha = 0.16f)),
            unitRadial(accentSecondary.copy(alpha = 0.23f), meshSecondary.copy(alpha = 0.15f)),
            unitRadial(accentTertiary.copy(alpha = 0.21f), meshTertiary.copy(alpha = 0.14f))
        )
        val coreHaloShader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(
                luminousHighlight.copy(alpha = 0.34f).toArgb(),
                accentPrimary.copy(alpha = 0.26f).toArgb(),
                accentSecondary.copy(alpha = 0.13f).toArgb(),
                0x00000000
            ),
            floatArrayOf(0f, 0.36f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        val outerHaloShader = unitRadial(
            accentSecondary.copy(alpha = 0.22f),
            accentTertiary.copy(alpha = 0.12f)
        )

        val ringStops = floatArrayOf(0f, 0.15f, 0.34f, 0.52f, 0.72f, 0.88f, 1f)
        val ringSweepShaders = arrayOf(
            SweepGradient(
                0f, 0f,
                intArrayOf(
                    luminousHighlight.copy(alpha = 0.92f).toArgb(),
                    accentPrimary.copy(alpha = 0.72f).toArgb(),
                    accentSecondary.copy(alpha = 0.24f).toArgb(),
                    accentTertiary.copy(alpha = 0.58f).toArgb(),
                    accentPrimary.copy(alpha = 0.16f).toArgb(),
                    crispSecondaryHighlight.copy(alpha = 0.68f).toArgb(),
                    luminousHighlight.copy(alpha = 0.92f).toArgb()
                ),
                ringStops
            ),
            SweepGradient(
                0f, 0f,
                intArrayOf(
                    crispSecondaryHighlight.copy(alpha = 0.84f).toArgb(),
                    accentPrimary.copy(alpha = 0.56f).toArgb(),
                    accentTertiary.copy(alpha = 0.14f).toArgb(),
                    luminousHighlight.copy(alpha = 0.78f).toArgb(),
                    accentSecondary.copy(alpha = 0.18f).toArgb(),
                    prismTertiary.copy(alpha = 0.64f).toArgb(),
                    crispSecondaryHighlight.copy(alpha = 0.84f).toArgb()
                ),
                ringStops
            ),
            SweepGradient(
                0f, 0f,
                intArrayOf(
                    prismTertiary.copy(alpha = 0.78f).toArgb(),
                    accentSecondary.copy(alpha = 0.38f).toArgb(),
                    accentPrimary.copy(alpha = 0.10f).toArgb(),
                    accentSecondary.copy(alpha = 0.62f).toArgb(),
                    accentTertiary.copy(alpha = 0.12f).toArgb(),
                    accentPrimary.copy(alpha = 0.54f).toArgb(),
                    prismTertiary.copy(alpha = 0.78f).toArgb()
                ),
                ringStops
            )
        )

        val orbitalSweepShader = SweepGradient(
            0f, 0f,
            intArrayOf(
                luminousHighlight.copy(alpha = 0.76f).toArgb(),
                accentSecondary.copy(alpha = 0.22f).toArgb(),
                accentPrimary.copy(alpha = 0.04f).toArgb(),
                prismTertiary.copy(alpha = 0.68f).toArgb(),
                accentTertiary.copy(alpha = 0.18f).toArgb(),
                accentSecondary.copy(alpha = 0.04f).toArgb(),
                luminousHighlight.copy(alpha = 0.76f).toArgb()
            ),
            floatArrayOf(0f, 0.14f, 0.34f, 0.50f, 0.64f, 0.84f, 1f)
        )

        val warmSpark = Color(0xFFFFF5DC)
        val sparkColors = arrayOf(accentPrimary, accentSecondary, accentTertiary, warmSpark, Color.White)
        val sparkBitmaps = bakeGlowSprites(sparkColors, haloAlpha = 0.42f)
        val sparkCompositeBitmaps = bakeGlowSprites(sparkColors, haloAlpha = 0.42f, coreDotRadiusRatio = 0.29f)
        val sparkCoreColors = IntArray(5) { i -> sparkColors[i].toArgb() }
        val ringAccentColors = intArrayOf(
            accentPrimary.toArgb(),
            accentSecondary.toArgb(),
            accentTertiary.toArgb()
        )
        val accentLabs = FloatArray(9)
        for (i in 0 until 3) {
            argbToOklab(ringAccentColors[i], accentLabs, i * 3)
        }
        val sparkLabs = FloatArray(15)
        for (i in 0 until 5) {
            argbToOklab(sparkCoreColors[i], sparkLabs, i * 3)
        }

        return RhythmPaletteBank(
            signature = sig,
            bgLinearShader = bgLinearShader,
            backdropShaders = backdropShaders,
            coreHaloShader = coreHaloShader,
            outerHaloShader = outerHaloShader,
            ringSweepShaders = ringSweepShaders,
            orbitalSweepShader = orbitalSweepShader,
            sparkBitmaps = sparkBitmaps,
            sparkCompositeBitmaps = sparkCompositeBitmaps,
            sparkCoreColors = sparkCoreColors,
            ringAccentColors = ringAccentColors,
            accentLabs = accentLabs,
            sparkLabs = sparkLabs
        )
    }

    /**
     * 律动光晕双槽色板更新：首次直装 currentBank，后续换歌仅一次性构建 incomingBank 并触发 680ms 120fps 等功率溶色。
     * 返回 true 表示本次启动了新一轮双槽色板过渡。
     */
    fun ensureRhythmDualSlotPalette(
        meshPrimary: Color,
        meshSecondary: Color,
        meshTertiary: Color,
        accentPrimary: Color,
        accentSecondary: Color,
        accentTertiary: Color,
        currentTransitionProgress: Float,
        forceImmediateSwap: Boolean = false
    ): Boolean {
        val sig = computePaletteSignature(
            meshPrimary = meshPrimary,
            meshSecondary = meshSecondary,
            meshTertiary = meshTertiary,
            accentPrimary = accentPrimary,
            accentSecondary = accentSecondary,
            accentTertiary = accentTertiary
        )
        val cur = rhythmCurrentBank
        if (cur == null) {
            rhythmCurrentBank = buildRhythmPaletteBank(
                sig, meshPrimary, meshSecondary, meshTertiary, accentPrimary, accentSecondary, accentTertiary
            )
            rhythmIncomingBank = null
            lastRhythmBankBuildNanos = System.nanoTime()
            return false
        }
        val activeTargetSig = rhythmIncomingBank?.signature ?: cur.signature
        if (activeTargetSig == sig) return false

        val nowNanos = System.nanoTime()
        // 兼容外部动画色值调用方（如车机）：若上一轮 incoming 才刚建不足 90ms，节流防风暴；手机/平板离散目标色直达零延迟
        if (!forceImmediateSwap && rhythmIncomingBank != null && (nowNanos - lastRhythmBankBuildNanos) < 90_000_000L) {
            return false
        }
        lastRhythmBankBuildNanos = nowNanos

        // 若切歌极快连点导致上一轮过渡尚未走完，优先保留视觉权重更高的一槽，避免色相倒跳闪烁
        val prevIncoming = rhythmIncomingBank
        if (prevIncoming != null && currentTransitionProgress >= 0.45f) {
            rhythmCurrentBank = prevIncoming
        }
        rhythmIncomingBank = buildRhythmPaletteBank(
            sig, meshPrimary, meshSecondary, meshTertiary, accentPrimary, accentSecondary, accentTertiary
        )
        return true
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
        if (activeStyle == PlayerBackgroundStyle.RHYTHM_HALO) {
            ensureRhythmDualSlotPalette(
                meshPrimary = meshPrimary,
                meshSecondary = meshSecondary,
                meshTertiary = meshTertiary,
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                accentTertiary = accentTertiary,
                currentTransitionProgress = 1f,
                forceImmediateSwap = forceRebuild
            )
            return
        }
        // 按需仅为当前激活的背景风格构建 JNI RadialGradient 与贴图，配合 5-bit 色彩量化 + 120ms 最小重建间隔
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
            PlayerBackgroundStyle.RHYTHM_HALO -> rhythmCurrentBank != null
            PlayerBackgroundStyle.COVER_BLUR -> true
        }
        val nowNanos = System.nanoTime()
        if (!forceRebuild && hasAnyCacheForStyle && (nowNanos - lastRebuildNanos) < 120_000_000L) {
            return
        }
        lastRebuildNanos = nowNanos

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
                // 双缓冲离屏新建后原子替换引用，绝不在 UI 线程对已提交给 HWUI RenderThread 的旧位图原地 eraseColor(0)
                starHaloBitmaps = bakeGlowSprites(starColors, haloAlpha = 0.34f)
                starCompositeBitmaps = bakeGlowSprites(starColors, haloAlpha = 0.34f, coreDotRadiusRatio = 0.31f)
                starCoreColors = IntArray(5) { i -> starColors[i].toArgb() }
            }
            PlayerBackgroundStyle.RHYTHM_HALO, PlayerBackgroundStyle.COVER_BLUR -> Unit
        }
    }

    fun drawUnitVerticalGradient(
        nativeCanvas: android.graphics.Canvas,
        shader: LinearGradient,
        w: Float,
        h: Float,
        alphaScale: Float
    ) {
        if (alphaScale <= 0.004f) return
        bgMatrix.reset()
        bgMatrix.postScale(1f, h.coerceAtLeast(1f))
        shader.setLocalMatrix(bgMatrix)
        bgPaint.shader = shader
        bgPaint.alpha = (alphaScale.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        nativeCanvas.drawRect(0f, 0f, w, h, bgPaint)
    }

    fun drawSweepCircle(
        nativeCanvas: android.graphics.Canvas,
        shader: SweepGradient,
        cx: Float,
        cy: Float,
        radius: Float,
        rotationDeg: Float,
        coreStrokePx: Float,
        glowStrokePx: Float,
        coreAlpha: Float,
        glowAlpha: Float
    ) {
        if (radius <= 1f) return
        sweepMatrix.reset()
        sweepMatrix.postRotate(rotationDeg)
        sweepMatrix.postTranslate(cx, cy)
        shader.setLocalMatrix(sweepMatrix)

        if (glowAlpha > 0.004f && glowStrokePx > 0.5f) {
            rhythmGlowStrokePaint.shader = shader
            rhythmGlowStrokePaint.strokeWidth = glowStrokePx
            rhythmGlowStrokePaint.alpha = (glowAlpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            nativeCanvas.drawCircle(cx, cy, radius, rhythmGlowStrokePaint)
        }
        if (coreAlpha > 0.004f && coreStrokePx > 0.2f) {
            rhythmStrokePaint.shader = shader
            rhythmStrokePaint.strokeWidth = coreStrokePx
            rhythmStrokePaint.alpha = (coreAlpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            nativeCanvas.drawCircle(cx, cy, radius, rhythmStrokePaint)
        }
    }

    fun drawSweepPath(
        nativeCanvas: android.graphics.Canvas,
        path: Path,
        shader: SweepGradient,
        cx: Float,
        cy: Float,
        rotationDeg: Float,
        coreStrokePx: Float,
        glowStrokePx: Float,
        coreAlpha: Float,
        glowAlpha: Float
    ) {
        sweepMatrix.reset()
        sweepMatrix.postRotate(rotationDeg)
        sweepMatrix.postTranslate(cx, cy)
        shader.setLocalMatrix(sweepMatrix)

        if (glowAlpha > 0.004f && glowStrokePx > 0.5f) {
            rhythmGlowStrokePaint.shader = shader
            rhythmGlowStrokePaint.strokeWidth = glowStrokePx
            rhythmGlowStrokePaint.alpha = (glowAlpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            nativeCanvas.drawPath(path, rhythmGlowStrokePaint)
        }
        if (coreAlpha > 0.004f && coreStrokePx > 0.2f) {
            rhythmStrokePaint.shader = shader
            rhythmStrokePaint.strokeWidth = coreStrokePx
            rhythmStrokePaint.alpha = (coreAlpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            nativeCanvas.drawPath(path, rhythmStrokePaint)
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
    renderActive: Boolean = true,
    songKey: String = "",
    focalNormCenterProvider: (() -> Offset?)? = null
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
    val paletteSettleRevisionState = remember { mutableLongStateOf(0L) }
    val targetPaletteSig = shaderPool.computePaletteSignature(
        meshPrimary = meshColorPrimary,
        meshSecondary = meshColorSecondary,
        meshTertiary = meshColorTertiary,
        accentPrimary = accentPrimary,
        accentSecondary = accentSecondary,
        accentTertiary = accentTertiary
    )

    // 切歌音频连续性通知（仅在曲目实际变更时触发，冷启动首曲不误触）
    val lastTrackedSongKey = remember { mutableListOf<String>() }
    val latestIsPlayingForTrack by rememberUpdatedState(isPlaying)
    LaunchedEffect(songKey) {
        if (songKey.isBlank()) return@LaunchedEffect
        val prev = lastTrackedSongKey.firstOrNull()
        if (prev != null && prev != songKey) {
            if (backgroundStyle == PlayerBackgroundStyle.RHYTHM_HALO) {
                simulation.notifyTrackChanged(isPlaying = latestIsPlayingForTrack)
            }
        }
        lastTrackedSongKey.clear()
        lastTrackedSongKey.add(songKey)
    }

    // 律动光晕双槽色板变更监听：每切歌仅一次性构建 incomingBank 并触发 680ms 120fps 等功率交叉淡化（即使暂停也能丝滑走完再 0 FPS）
    var rhythmPaletteWakeRevision by remember { mutableLongStateOf(0L) }
    LaunchedEffect(backgroundStyle, targetPaletteSig) {
        if (backgroundStyle == PlayerBackgroundStyle.COVER_BLUR) return@LaunchedEffect
        if (backgroundStyle == PlayerBackgroundStyle.RHYTHM_HALO) {
            val started = shaderPool.ensureRhythmDualSlotPalette(
                meshPrimary = meshColorPrimary,
                meshSecondary = meshColorSecondary,
                meshTertiary = meshColorTertiary,
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                accentTertiary = accentTertiary,
                currentTransitionProgress = simulation.paletteTransitionProgress
            )
            if (started) {
                simulation.startPaletteTransition()
                rhythmPaletteWakeRevision++
            }
            paletteSettleRevisionState.longValue++
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(140L)
        if (shaderPool.isPaletteStaleForStyle(targetPaletteSig, backgroundStyle)) {
            paletteSettleRevisionState.longValue++
        }
    }

    val latestStyle by rememberUpdatedState(backgroundStyle)
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestFocalProvider by rememberUpdatedState(focalNormCenterProvider)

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

    // 严格受 effectiveRenderActive 门控：不在播放页、被全屏浮层遮挡、息屏、或暂停静定且换色完成后立即退出循环 (0 FPS)
    LaunchedEffect(backgroundStyle, isPlaying, effectiveRenderActive, targetFps, rhythmPaletteWakeRevision) {
        if (!isAnimatedBackground) {
            return@LaunchedEffect
        }
        val shouldStartLoop = isPlaying ||
            simulation.playMomentum > 0.002f ||
            simulation.isPaletteTransitioning() ||
            (backgroundStyle == PlayerBackgroundStyle.RHYTHM_HALO &&
                (simulation.liveBassEnergy > 0.09f ||
                    simulation.liveBeatImpulse > 0.005f ||
                    abs(simulation.macroAuraBloom - 0.16f) > 0.006f ||
                    simulation.hasActiveRhythmShockwaves()))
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
                if (!simulation.isPaletteTransitioning() && shaderPool.rhythmIncomingBank != null) {
                    shaderPool.commitRhythmIncomingBank()
                }
                frameRevision++
            }
            if (!keepRunning) {
                break
            }
        }
    }

    // 采用 AnimatedContent 包裹四种背景预设，确保切换背景时平滑淡入淡出且图层独立无残留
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
                    // 永续演化六层零分配 120Hz 声浪光环引擎 + 双槽等功率径向波前 OKLab 丝滑切歌过渡：
                    // L0 深空三色流光氛围底 + 3 团无理频慢旋偏心三色星云
                    // L1 低频双核体积光晕 + 宏光晕热化呼吸 + 锥形扫光雾带
                    // L2 核心母题：3 层同心能量光环 × 无界双精度反向旋转扫光 + 微幅日冕进动 + 节拍棱镜微张
                    // L3 中频有机谐波声波环（2/3/5/7 阶形态权重无理频连续变幻，Path.rewind() 零分配）
                    // L4 倾斜星轨 3D 双轴章动与互不通约双星珠 + 非对称高频掠光短弧 + 上升沿门控扩散涟漪
                    // L5 极坐标轨道共振星尘粒子 + 实测封面焦点精确同轴 + 横竖屏分区阅读暗幕
                    val portraitBottomScrim = remember {
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.66f to Color.Transparent,
                            1.0f to Color(0xFF040710).copy(alpha = 0.42f)
                        )
                    }
                    val landscapeRightScrim = remember {
                        Brush.horizontalGradient(
                            0.0f to Color.Transparent,
                            0.42f to Color.Transparent,
                            0.68f to Color(0xFF040710).copy(alpha = 0.44f),
                            1.0f to Color(0xFF040710).copy(alpha = 0.52f)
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

                        val isLandscapeCanvas = w > h * 1.12f
                        // 优先采用封面舞台实测几何中心（圆角封面与黑胶唱片 100% 同圆心零偏移），竖屏全屏歌词页柔和回正至视觉居中
                        val measuredFocal = if (!showLyricView || isLandscapeCanvas) latestFocalProvider?.invoke() else null
                        val targetFocalX = measuredFocal?.x ?: (if (isLandscapeCanvas) 0.255f else 0.50f)
                        val targetFocalY = measuredFocal?.y ?: (
                            if (isLandscapeCanvas) 0.44f else if (showLyricView) 0.44f else 0.39f
                        )
                        val snapFocalNow = !isPlaying && simulation.playMomentum <= 0.002f && !simulation.isPaletteTransitioning()
                        simulation.resolveSmoothedFocal(
                            targetNormX = targetFocalX,
                            targetNormY = targetFocalY,
                            dtSec = 0.016f,
                            snapImmediate = snapFocalNow
                        )
                        val cx = w * simulation.smoothFocalNormX
                        val cy = h * simulation.smoothFocalNormY
                        val baseR = if (isLandscapeCanvas) {
                            minOf(w * 0.44f, h * 0.72f) * 0.44f
                        } else {
                            minOf(w, h) * 0.34f
                        }
                        val maxDim = maxOf(w, h)
                        val dpPx = density
                        val detailAttenuation = if (showLyricView && !isLandscapeCanvas) 0.64f else 1f
                        val isLowApi = android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.R

                        // 确保冷启首帧一定具备 currentBank；切歌过渡由 LaunchedEffect 一次性建立 incomingBank
                        if (shaderPool.rhythmCurrentBank == null) {
                            shaderPool.ensureRhythmDualSlotPalette(
                                meshPrimary = meshColorPrimary,
                                meshSecondary = meshColorSecondary,
                                meshTertiary = meshColorTertiary,
                                accentPrimary = accentPrimary,
                                accentSecondary = accentSecondary,
                                accentTertiary = accentTertiary,
                                currentTransitionProgress = 1f,
                                forceImmediateSwap = true
                            )
                        }
                        val curBank = shaderPool.rhythmCurrentBank ?: return@Canvas
                        val incBank = shaderPool.rhythmIncomingBank
                        val rawBlend = if (incBank != null) simulation.paletteTransitionProgress.coerceIn(0f, 1f) else 0f
                        val isCrossfading = incBank != null && rawBlend > 0.001f && rawBlend < 0.999f

                        // 内到外径向波前溶色相位 + 等功率交叉权重（中段绝不发暗塌陷，且零 saveLayer 离屏开销）
                        val uInner = if (isCrossfading) smoothstep(0.00f, 0.84f, rawBlend) else 0f
                        val uMid = if (isCrossfading) smoothstep(0.07f, 0.92f, rawBlend) else 0f
                        val uOuter = if (isCrossfading) smoothstep(0.14f, 1.00f, rawBlend) else 0f
                        val wOldInner = if (isCrossfading) cos(uInner * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 1f
                        val wNewInner = if (isCrossfading) sin(uInner * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 0f
                        val wOldMid = if (isCrossfading) cos(uMid * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 1f
                        val wNewMid = if (isCrossfading) sin(uMid * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 0f
                        val wOldOuter = if (isCrossfading) cos(uOuter * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 1f
                        val wNewOuter = if (isCrossfading) sin(uOuter * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 0f

                        // 切歌溶色期仅在循环外一次性预计算 3 组主色 + 5 组星尘 OKLab 插值色，避免粒子/短弧循环内重复反算
                        if (isCrossfading && incBank != null) {
                            for (slot in 0 until 3) {
                                val off = slot * 3
                                shaderPool.frameAccentMidColors[slot] = lerpOklabToArgb(curBank.accentLabs, off, incBank.accentLabs, off, uMid)
                                shaderPool.frameAccentOuterColors[slot] = lerpOklabToArgb(curBank.accentLabs, off, incBank.accentLabs, off, uOuter)
                            }
                            for (slot in 0 until 5) {
                                val off = slot * 3
                                shaderPool.frameSparkMidColors[slot] = lerpOklabToArgb(curBank.sparkLabs, off, incBank.sparkLabs, off, uMid)
                                shaderPool.frameSparkOuterColors[slot] = lerpOklabToArgb(curBank.sparkLabs, off, incBank.sparkLabs, off, uOuter)
                            }
                        }

                        val pulse = simulation.computeRhythmPulse()
                        val m = simulation.playMomentum
                        val bass = simulation.liveBassEnergy
                        val mid = simulation.liveMidEnergy
                        val high = simulation.liveHighEnergy
                        val beat = simulation.liveBeatImpulse
                        val splitFactor = simulation.rhythmBeatSplitFactor
                        val bloom = simulation.macroAuraBloom
                        val bloomGain = 0.86f + bloom * 0.28f
                        val t = simulation.elapsedSec
                        val phaseA = simulation.evolutionPhaseA
                        val phaseB = simulation.evolutionPhaseB
                        val phaseC = simulation.evolutionPhaseC
                        val phaseD = simulation.evolutionPhaseD
                        val innerDegUnbounded = simulation.rhythmInnerSweepDeg
                        val outerDegUnbounded = simulation.rhythmOuterSweepDeg

                        drawIntoCanvas { canvas ->
                            val nc = canvas.nativeCanvas

                            // ===== L0A：深空三色垂直氛围基底（零离屏 FBO 直接硬件渐变） =====
                            shaderPool.drawUnitVerticalGradient(nc, curBank.bgLinearShader, w, h, 1f)
                            if (isCrossfading && incBank != null) {
                                shaderPool.drawUnitVerticalGradient(nc, incBank.bgLinearShader, w, h, uOuter)
                            }

                            // ===== L0B：3 团无理频慢漂偏心三色星云（零 FBO 直接仿射渐变） =====
                            val bgOrbs = simulation.rhythmAmbientOrbs
                            val bassBreathScale = 1f + (bass * 0.08f + bloom * 0.06f) * m
                            val orbCount = if (isLowApi) minOf(2, bgOrbs.size) else bgOrbs.size
                            for (i in 0 until orbCount) {
                                val orb = bgOrbs[i]
                                val baseOrbAlpha = (orb.alphaScale * (0.76f + bloom * 0.22f)).coerceIn(0f, 1f)
                                val ox = w * orb.normX
                                val oy = h * orb.normY
                                val orad = maxDim * orb.radiusRatio * bassBreathScale
                                shaderPool.drawTransformedOrb(
                                    nativeCanvas = nc,
                                    shader = curBank.backdropShaders[i % curBank.backdropShaders.size],
                                    cx = ox,
                                    cy = oy,
                                    baseRadius = orad,
                                    scaleX = orb.scaleX,
                                    scaleY = orb.scaleY,
                                    rotationDeg = orb.rotationDeg,
                                    alphaScale = baseOrbAlpha * wOldOuter
                                )
                                if (isCrossfading && incBank != null && wNewOuter > 0.004f) {
                                    shaderPool.drawTransformedOrb(
                                        nativeCanvas = nc,
                                        shader = incBank.backdropShaders[i % incBank.backdropShaders.size],
                                        cx = ox,
                                        cy = oy,
                                        baseRadius = orad,
                                        scaleX = orb.scaleX,
                                        scaleY = orb.scaleY,
                                        rotationDeg = orb.rotationDeg,
                                        alphaScale = baseOrbAlpha * wNewOuter
                                    )
                                }
                            }

                            // ===== L1：低频双核体积光晕 + 宏光晕热化呼吸 + 宽域柔和扫光晕带 =====
                            val haloScale = pulse * (1f - m) +
                                (0.95f + bloom * 0.09f + bass * 0.22f + beat * 0.09f).coerceIn(0.92f, 1.30f) * m
                            val outerHaloRot = wrapDeg(outerDegUnbounded * 0.25)
                            val outerHaloAlpha = (0.68f + (bass * 0.20f + bloom * 0.12f) * m).coerceIn(0f, 0.96f)
                            val coreHaloAlpha = (0.70f + (bass * 0.20f + beat * 0.09f + bloom * 0.08f) * m).coerceIn(0f, 1f)

                            shaderPool.drawTransformedOrb(
                                nativeCanvas = nc,
                                shader = curBank.outerHaloShader,
                                cx = cx,
                                cy = cy,
                                baseRadius = baseR * 1.92f * haloScale,
                                scaleX = 1.04f + 0.04f * cos(phaseA).toFloat(),
                                scaleY = 0.96f + 0.04f * sin(phaseB).toFloat(),
                                rotationDeg = outerHaloRot,
                                alphaScale = outerHaloAlpha * wOldMid
                            )
                            if (isCrossfading && incBank != null && wNewMid > 0.004f) {
                                shaderPool.drawTransformedOrb(
                                    nativeCanvas = nc,
                                    shader = incBank.outerHaloShader,
                                    cx = cx,
                                    cy = cy,
                                    baseRadius = baseR * 1.92f * haloScale,
                                    scaleX = 1.04f + 0.04f * cos(phaseA).toFloat(),
                                    scaleY = 0.96f + 0.04f * sin(phaseB).toFloat(),
                                    rotationDeg = outerHaloRot,
                                    alphaScale = outerHaloAlpha * wNewMid
                                )
                            }

                            shaderPool.drawTransformedOrb(
                                nativeCanvas = nc,
                                shader = curBank.coreHaloShader,
                                cx = cx,
                                cy = cy,
                                baseRadius = baseR * 1.32f * haloScale,
                                scaleX = 1f,
                                scaleY = 1f,
                                rotationDeg = 0f,
                                alphaScale = coreHaloAlpha * wOldInner
                            )
                            if (isCrossfading && incBank != null && wNewInner > 0.004f) {
                                shaderPool.drawTransformedOrb(
                                    nativeCanvas = nc,
                                    shader = incBank.coreHaloShader,
                                    cx = cx,
                                    cy = cy,
                                    baseRadius = baseR * 1.32f * haloScale,
                                    scaleX = 1f,
                                    scaleY = 1f,
                                    rotationDeg = 0f,
                                    alphaScale = coreHaloAlpha * wNewInner
                                )
                            }

                            // 宽域柔和旋转光晕环带（严格在叶节点取模，永不回跳）
                            val wideSweepRot = wrapDeg(innerDegUnbounded * 0.55)
                            val wideGlowAlpha = (0.10f + (mid * 0.07f + bloom * 0.04f) * m) * detailAttenuation
                            shaderPool.drawSweepCircle(
                                nativeCanvas = nc,
                                shader = curBank.ringSweepShaders[0],
                                cx = cx,
                                cy = cy,
                                radius = baseR * 1.16f * haloScale,
                                rotationDeg = wideSweepRot,
                                coreStrokePx = 0f,
                                glowStrokePx = baseR * 0.34f,
                                coreAlpha = 0f,
                                glowAlpha = wideGlowAlpha * wOldInner
                            )
                            if (isCrossfading && incBank != null && wNewInner > 0.004f) {
                                shaderPool.drawSweepCircle(
                                    nativeCanvas = nc,
                                    shader = incBank.ringSweepShaders[0],
                                    cx = cx,
                                    cy = cy,
                                    radius = baseR * 1.16f * haloScale,
                                    rotationDeg = wideSweepRot,
                                    coreStrokePx = 0f,
                                    glowStrokePx = baseR * 0.34f,
                                    coreAlpha = 0f,
                                    glowAlpha = wideGlowAlpha * wNewInner
                                )
                            }

                            // ===== L2：核心同心能量光环 × 无界旋转棱镜扫光 + 极微幅日冕偏心呼吸 =====
                            for (ring in 3 downTo 1) {
                                val ringEnergy = when (ring) {
                                    3 -> bass * 0.56f + beat * 0.32f
                                    2 -> mid * 0.50f + bass * 0.24f + beat * 0.22f
                                    else -> high * 0.42f + mid * 0.30f + beat * 0.20f
                                }
                                val activeScale = (0.95f + bloom * 0.06f + ringEnergy * 0.24f).coerceIn(0.92f, 1.26f)
                                val dynamicScale = pulse * (1f - m) + activeScale * m
                                val r = baseR * (0.76f + ring * 0.26f) * dynamicScale

                                // 极微幅独立无理频日冕进动（≤ 1.8% baseR，保持同轴聚焦同时让环距关系永不冻结）
                                val driftMag = baseR * (0.008f + 0.009f * ring) * (0.45f + 0.55f * m)
                                val ringCx = cx + when (ring) {
                                    1 -> cos(phaseA * 1.15) * driftMag
                                    2 -> sin(phaseB * 0.92 + 1.2) * driftMag
                                    else -> cos(phaseC * 0.78 + 2.4) * driftMag
                                }.toFloat()
                                val ringCy = cy + when (ring) {
                                    1 -> sin(phaseA * 1.15) * driftMag
                                    2 -> cos(phaseB * 0.92 + 1.2) * driftMag
                                    else -> sin(phaseC * 0.78 + 2.4) * driftMag
                                }.toFloat()

                                val shaderIdx = (ring - 1).coerceIn(0, 2)
                                val rotDeg = when (ring) {
                                    1 -> wrapDeg(innerDegUnbounded)
                                    2 -> wrapDeg(outerDegUnbounded)
                                    else -> wrapDeg(innerDegUnbounded * 0.62 + 115.0)
                                }
                                val wOldR = when (ring) {
                                    1 -> wOldInner
                                    2 -> wOldMid
                                    else -> wOldOuter
                                }
                                val wNewR = when (ring) {
                                    1 -> wNewInner
                                    2 -> wNewMid
                                    else -> wNewOuter
                                }
                                val coreAlpha = (((0.40f + ringEnergy * 0.30f * m) * bloomGain / (0.72f + ring * 0.28f)) * detailAttenuation)
                                    .coerceIn(0.08f, 0.58f)
                                val glowAlpha = (coreAlpha * 0.32f).coerceIn(0.03f, 0.20f)
                                val coreWidth = (if (ring == 2) 1.75f else if (ring == 1) 1.45f else 1.25f) * dpPx
                                val glowWidth = (if (ring == 2) 6.5f else 5.2f) * dpPx

                                shaderPool.drawSweepCircle(
                                    nativeCanvas = nc,
                                    shader = curBank.ringSweepShaders[shaderIdx],
                                    cx = ringCx,
                                    cy = ringCy,
                                    radius = r,
                                    rotationDeg = rotDeg,
                                    coreStrokePx = coreWidth,
                                    glowStrokePx = glowWidth,
                                    coreAlpha = coreAlpha * wOldR,
                                    glowAlpha = glowAlpha * wOldR
                                )
                                if (isCrossfading && incBank != null && wNewR > 0.004f) {
                                    shaderPool.drawSweepCircle(
                                        nativeCanvas = nc,
                                        shader = incBank.ringSweepShaders[shaderIdx],
                                        cx = ringCx,
                                        cy = ringCy,
                                        radius = r,
                                        rotationDeg = rotDeg,
                                        coreStrokePx = coreWidth,
                                        glowStrokePx = glowWidth,
                                        coreAlpha = coreAlpha * wNewR,
                                        glowAlpha = glowAlpha * wNewR
                                    )
                                }

                                // 中主环节拍瞬间棱镜微色散外缘（采用 OKLab 实时插值色，切歌绝无色阶跳闪）
                                if (ring == 2 && splitFactor > 0.03f) {
                                    val splitOffsetPx = (1.4f + splitFactor * 3.8f) * dpPx
                                    val splitAlpha = (splitFactor * 0.26f * detailAttenuation).coerceIn(0f, 0.28f)
                                    val splitArgb = if (isCrossfading && incBank != null) {
                                        shaderPool.frameAccentMidColors[2]
                                    } else {
                                        curBank.ringAccentColors[2]
                                    }
                                    shaderPool.rhythmStrokePaint.shader = null
                                    shaderPool.rhythmStrokePaint.color = splitArgb
                                    shaderPool.rhythmStrokePaint.strokeWidth = 1.05f * dpPx
                                    shaderPool.rhythmStrokePaint.alpha = (splitAlpha * 255f).roundToInt().coerceIn(0, 255)
                                    nc.drawCircle(ringCx, ringCy, r + splitOffsetPx, shaderPool.rhythmStrokePaint)
                                }
                            }

                            // ===== L3：中频有机谐波声波环（2/3/5/7 阶形态权重无理频持续变幻，32 段 C1 闭环 >4.5× 奈奎斯特过采样，Skia 曲线细分降半） =====
                            val waveStep = 2
                            val wavePath = shaderPool.rhythmWavePath
                            val morphW2 = (0.35f + 0.35f * sin(phaseA * 0.92).toFloat())
                            val morphW3 = (0.55f + 0.35f * cos(phaseB * 0.76 + 0.8).toFloat())
                            val morphW5 = (0.50f + 0.38f * sin(phaseC * 0.84 + 1.6).toFloat())
                            val morphW7 = (0.32f + 0.34f * cos(phaseD * 0.95 + 2.3).toFloat())

                            // 内声浪环：中低频驱动 2/3/5/7 液态变幻声浪
                            val innerWaveR = baseR * (1.13f + bloom * 0.04f + mid * 0.09f * m + bass * 0.06f * m)
                            val innerAmpBase = (0.015f + (mid * 0.034f + bass * 0.016f + bloom * 0.008f) * m).coerceAtMost(0.062f)
                            AmbientBackgroundSimulation.buildHarmonicWavePath(
                                outPath = wavePath,
                                cx = cx,
                                cy = cy,
                                baseRadius = innerWaveR,
                                amp2 = innerAmpBase * 0.42f * morphW2,
                                phase2Rad = phaseA * 2.1,
                                amp3 = innerAmpBase * morphW3,
                                phase3Rad = t * 0.78 + phaseB * 0.6,
                                amp5 = innerAmpBase * 0.62f * morphW5,
                                phase5Rad = -t * 1.24 + 0.9,
                                amp7 = innerAmpBase * 0.28f * morphW7,
                                phase7Rad = t * 1.76 + 1.8,
                                step = waveStep
                            )
                            val innerWaveRot = wrapDeg(innerDegUnbounded * 1.15 + 42.0)
                            val innerWaveCoreA = ((0.22f + (mid * 0.26f + bloom * 0.06f) * m) * detailAttenuation).coerceIn(0.08f, 0.46f)
                            val innerWaveGlowA = ((0.08f + mid * 0.10f * m) * detailAttenuation).coerceIn(0.03f, 0.17f)
                            shaderPool.drawSweepPath(
                                nativeCanvas = nc,
                                path = wavePath,
                                shader = curBank.ringSweepShaders[0],
                                cx = cx,
                                cy = cy,
                                rotationDeg = innerWaveRot,
                                coreStrokePx = 1.35f * dpPx,
                                glowStrokePx = 4.6f * dpPx,
                                coreAlpha = innerWaveCoreA * wOldInner,
                                glowAlpha = innerWaveGlowA * wOldInner
                            )
                            if (isCrossfading && incBank != null && wNewInner > 0.004f) {
                                shaderPool.drawSweepPath(
                                    nativeCanvas = nc,
                                    path = wavePath,
                                    shader = incBank.ringSweepShaders[0],
                                    cx = cx,
                                    cy = cy,
                                    rotationDeg = innerWaveRot,
                                    coreStrokePx = 1.35f * dpPx,
                                    glowStrokePx = 4.6f * dpPx,
                                    coreAlpha = innerWaveCoreA * wNewInner,
                                    glowAlpha = innerWaveGlowA * wNewInner
                                )
                            }

                            // 外声浪细丝：中高频驱动反向波澜
                            val outerWaveR = baseR * (1.41f + bloom * 0.04f + high * 0.08f * m + mid * 0.06f * m)
                            val outerAmpBase = (0.011f + (high * 0.026f + mid * 0.014f) * m).coerceAtMost(0.046f)
                            AmbientBackgroundSimulation.buildHarmonicWavePath(
                                outPath = wavePath,
                                cx = cx,
                                cy = cy,
                                baseRadius = outerWaveR,
                                amp2 = outerAmpBase * 0.30f * (1f - morphW2 * 0.5f),
                                phase2Rad = -phaseC * 1.9 + 1.4,
                                amp3 = outerAmpBase * 0.46f * morphW3,
                                phase3Rad = -t * 0.67 + 2.2,
                                amp5 = outerAmpBase * 0.85f * morphW5,
                                phase5Rad = t * 1.13 + phaseD * 0.5,
                                amp7 = outerAmpBase * 0.58f * morphW7,
                                phase7Rad = -t * 1.69 + 1.1,
                                step = waveStep
                            )
                            val outerWaveRot = wrapDeg(outerDegUnbounded * 0.85 + 190.0)
                            val outerWaveCoreA = ((0.16f + (high * 0.21f + bloom * 0.05f) * m) * detailAttenuation).coerceIn(0.06f, 0.35f)
                            val outerWaveGlowA = ((0.06f + high * 0.08f * m) * detailAttenuation).coerceIn(0.02f, 0.13f)
                            shaderPool.drawSweepPath(
                                nativeCanvas = nc,
                                path = wavePath,
                                shader = curBank.ringSweepShaders[2],
                                cx = cx,
                                cy = cy,
                                rotationDeg = outerWaveRot,
                                coreStrokePx = 1.0f * dpPx,
                                glowStrokePx = 3.6f * dpPx,
                                coreAlpha = outerWaveCoreA * wOldMid,
                                glowAlpha = outerWaveGlowA * wOldMid
                            )
                            if (isCrossfading && incBank != null && wNewMid > 0.004f) {
                                shaderPool.drawSweepPath(
                                    nativeCanvas = nc,
                                    path = wavePath,
                                    shader = incBank.ringSweepShaders[2],
                                    cx = cx,
                                    cy = cy,
                                    rotationDeg = outerWaveRot,
                                    coreStrokePx = 1.0f * dpPx,
                                    glowStrokePx = 3.6f * dpPx,
                                    coreAlpha = outerWaveCoreA * wNewMid,
                                    glowAlpha = outerWaveGlowA * wNewMid
                                )
                            }

                            // ===== L4A：倾斜星环轨道 3D 双轴章动 + 互不通约角速度双星珠 =====
                            val orbitMajorR = baseR * (1.56f + bloom * 0.05f + bass * 0.07f * m)
                            val orbitFlatRatio = simulation.rhythmOrbitFlatRatio
                            val tiltDeg = simulation.rhythmOrbitTiltDeg
                            val orbitAlpha = ((0.20f + (mid * 0.13f + high * 0.08f + bloom * 0.05f) * m) * detailAttenuation)
                                .coerceIn(0.08f, 0.36f)
                            val orbitSweepRot = wrapDeg(innerDegUnbounded * 0.72)

                            nc.save()
                            nc.translate(cx, cy)
                            nc.rotate(tiltDeg)
                            nc.scale(1f, orbitFlatRatio)
                            shaderPool.drawSweepCircle(
                                nativeCanvas = nc,
                                shader = curBank.orbitalSweepShader,
                                cx = 0f,
                                cy = 0f,
                                radius = orbitMajorR,
                                rotationDeg = orbitSweepRot,
                                coreStrokePx = 1.35f * dpPx,
                                glowStrokePx = 4.4f * dpPx,
                                coreAlpha = orbitAlpha * wOldMid,
                                glowAlpha = orbitAlpha * 0.34f * wOldMid
                            )
                            if (isCrossfading && incBank != null && wNewMid > 0.004f) {
                                shaderPool.drawSweepCircle(
                                    nativeCanvas = nc,
                                    shader = incBank.orbitalSweepShader,
                                    cx = 0f,
                                    cy = 0f,
                                    radius = orbitMajorR,
                                    rotationDeg = orbitSweepRot,
                                    coreStrokePx = 1.35f * dpPx,
                                    glowStrokePx = 4.4f * dpPx,
                                    coreAlpha = orbitAlpha * wNewMid,
                                    glowAlpha = orbitAlpha * 0.34f * wNewMid
                                )
                            }
                            nc.restore()

                            // 双星珠采用互不通约反向角速度（1.0 与 -0.618034），打破机械 180° 对角死锁
                            val tiltRad = tiltDeg * (PI / 180.0)
                            val cosTilt = cos(tiltRad).toFloat()
                            val sinTilt = sin(tiltRad).toFloat()
                            val pearlBaseRad = innerDegUnbounded * (PI / 180.0)
                            val haloPaint = shaderPool.paint
                            val corePaint = shaderPool.starCorePaint
                            val dstRect = shaderPool.starDstRect
                            haloPaint.shader = null
                            for (pearlIdx in 0..1) {
                                val theta = if (pearlIdx == 0) {
                                    pearlBaseRad + 0.45
                                } else {
                                    -pearlBaseRad * 0.6180339887 + 2.71
                                }
                                val localX = (cos(theta) * orbitMajorR).toFloat()
                                val localY = (sin(theta) * orbitMajorR * orbitFlatRatio).toFloat()
                                val wx = cx + localX * cosTilt - localY * sinTilt
                                val wy = cy + localX * sinTilt + localY * cosTilt
                                val pAlpha = ((0.52f + (high * 0.34f + bloom * 0.08f) * m) * detailAttenuation).coerceIn(0.18f, 0.88f)
                                val pAlphaInt = (pAlpha * 255f).roundToInt().coerceIn(0, 255)
                                val pr = (if (pearlIdx == 0) 2.2f else 1.7f) * dpPx
                                val haloR = pr * 4.4f
                                dstRect.set(wx - haloR, wy - haloR, wx + haloR, wy + haloR)
                                val colorSlot = if (pearlIdx == 0) 3 else 1
                                haloPaint.alpha = pAlphaInt
                                if (!isCrossfading || incBank == null) {
                                    // 稳态单次 drawBitmap 同步绘制光晕与星核，省去双星珠 AA drawCircle
                                    nc.drawBitmap(curBank.sparkCompositeBitmaps[colorSlot], null, dstRect, haloPaint)
                                } else {
                                    val useIncomingSprite = uMid > (0.35f + pearlIdx * 0.30f)
                                    val spriteBmp = if (useIncomingSprite) {
                                        incBank.sparkBitmaps[colorSlot]
                                    } else {
                                        curBank.sparkBitmaps[colorSlot]
                                    }
                                    nc.drawBitmap(spriteBmp, null, dstRect, haloPaint)
                                    corePaint.color = shaderPool.frameSparkMidColors[colorSlot]
                                    corePaint.alpha = pAlphaInt
                                    nc.drawCircle(wx, wy, pr, corePaint)
                                }
                            }

                            // ===== L4B：非对称独立速度高频掠光短弧（无 120° 机械锁相 + OKLab 切歌插值） =====
                            val shimmerAlpha = ((0.09f + (high * 0.24f + beat * 0.08f + bloom * 0.05f) * m) * detailAttenuation)
                                .coerceIn(0.05f, 0.36f)
                            if (shimmerAlpha > 0.04f) {
                                val arcR = baseR * (1.66f + bloom * 0.04f + high * 0.06f * m)
                                val arcRect = shaderPool.arcRect
                                arcRect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
                                shaderPool.rhythmStrokePaint.shader = null
                                shaderPool.rhythmStrokePaint.strokeWidth = 1.25f * dpPx
                                for (arcIdx in 0..2) {
                                    val speedRatio = when (arcIdx) {
                                        0 -> 1.15
                                        1 -> 0.87
                                        else -> 1.37
                                    }
                                    val startAngle = wrapDeg(outerDegUnbounded * speedRatio + arcIdx * 127.0 + 18.0)
                                    val sweepBreath = 4.5f * sin(phaseA + arcIdx * 2.1).toFloat()
                                    val sweepAngle = (22f + (high * 18f + bloom * 8f) * m + sweepBreath).coerceIn(14f, 52f)
                                    val arcColor = if (isCrossfading && incBank != null) {
                                        shaderPool.frameAccentOuterColors[arcIdx]
                                    } else {
                                        curBank.ringAccentColors[arcIdx]
                                    }
                                    shaderPool.rhythmStrokePaint.color = arcColor
                                    shaderPool.rhythmStrokePaint.alpha = (shimmerAlpha * (if (arcIdx == 0) 1f else 0.78f) * 255f)
                                        .roundToInt().coerceIn(0, 255)
                                    nc.drawArc(arcRect, startAngle, sweepAngle, false, shaderPool.rhythmStrokePaint)
                                }
                            }

                            // ===== L4C：节拍上升沿门控扩散冲击波涟漪（在途波纹自动随 OKLab 融入新歌色系） =====
                            val shockwaves = simulation.rhythmShockwaves
                            val maxShockwaves = if (isLowApi) 2 else shockwaves.size
                            var drawnShockwaves = 0
                            shaderPool.rhythmGlowStrokePaint.shader = null
                            shaderPool.rhythmStrokePaint.shader = null
                            for (i in shockwaves.indices) {
                                val sw = shockwaves[i]
                                if (!sw.active) continue
                                if (drawnShockwaves >= maxShockwaves) break
                                drawnShockwaves++

                                val p = sw.progress.coerceIn(0f, 1f)
                                val easeOut = 1f - (1f - p).pow(2.35f)
                                val swR = baseR * (0.78f + easeOut * 1.16f)
                                val fadeEnvelope = sin(p * PI).toFloat().coerceAtLeast(0f) * (1f - p).pow(1.45f)
                                val swAlpha = (fadeEnvelope * sw.strength * 0.34f * detailAttenuation).coerceIn(0f, 0.30f)
                                if (swAlpha <= 0.005f) continue

                                val slot = sw.colorSlot % 3
                                val swColor = if (isCrossfading && incBank != null) {
                                    shaderPool.frameAccentMidColors[slot]
                                } else {
                                    curBank.ringAccentColors[slot]
                                }
                                val thinFactor = (1f - p * 0.55f).coerceIn(0.40f, 1f)

                                shaderPool.rhythmGlowStrokePaint.color = swColor
                                shaderPool.rhythmGlowStrokePaint.strokeWidth = 7.5f * dpPx * thinFactor
                                shaderPool.rhythmGlowStrokePaint.alpha = (swAlpha * 0.34f * 255f).roundToInt().coerceIn(0, 255)
                                nc.drawCircle(cx, cy, swR, shaderPool.rhythmGlowStrokePaint)

                                shaderPool.rhythmStrokePaint.color = swColor
                                shaderPool.rhythmStrokePaint.strokeWidth = 1.55f * dpPx * thinFactor
                                shaderPool.rhythmStrokePaint.alpha = (swAlpha * 255f).roundToInt().coerceIn(0, 255)
                                nc.drawCircle(cx, cy, swR, shaderPool.rhythmStrokePaint)
                            }

                            // ===== L5：极坐标轨道共振星尘粒子（星核实时 OKLab 溶色 + 精灵波次切换，零额外 DrawCall） =====
                            val particles = simulation.rhythmParticles
                            val particleLimit = if (isLowApi) 14 else particles.size
                            for (i in 0 until particleLimit) {
                                val p = particles[i]
                                val pAlpha = simulation.computeRhythmParticleAlpha(p) * detailAttenuation
                                if (pAlpha <= 0.015f) continue

                                val radialBreath = 1f + 0.045f * sin(t * 0.52 + p.driftPhase).toFloat()
                                val prOrbit = baseR * (p.baseRadiusFactor * radialBreath + p.radialKick)
                                val px = cx + cos(p.angleRad) * prOrbit
                                val py = cy + sin(p.angleRad) * prOrbit
                                if (px < -16f || px > w + 16f || py < -16f || py > h + 16f) continue

                                val dotR = p.sizeDp * dpPx * (1f + p.radialKick * 1.4f)
                                val slot = p.colorSlot
                                val alphaInt = (pAlpha * 255f).roundToInt().coerceIn(0, 255)

                                if (p.layer >= 1) {
                                    val haloR = dotR * (if (p.layer == 2) 3.8f else 2.9f)
                                    dstRect.set(px - haloR, py - haloR, px + haloR, py + haloR)
                                    haloPaint.alpha = alphaInt
                                    if (!isCrossfading || incBank == null) {
                                        // 稳态一体化光晕+亮核纹理，单 drawBitmap 省去每帧 16 次 AA drawCircle
                                        nc.drawBitmap(curBank.sparkCompositeBitmaps[slot], null, dstRect, haloPaint)
                                    } else {
                                        val particleWaveThreshold = (i.toFloat() / particleLimit.toFloat()) * 0.72f + 0.14f
                                        val bmp = if (rawBlend >= particleWaveThreshold) {
                                            incBank.sparkBitmaps[slot]
                                        } else {
                                            curBank.sparkBitmaps[slot]
                                        }
                                        nc.drawBitmap(bmp, null, dstRect, haloPaint)
                                        corePaint.color = shaderPool.frameSparkOuterColors[slot]
                                        corePaint.alpha = alphaInt
                                        nc.drawCircle(px, py, dotR, corePaint)
                                    }
                                } else {
                                    corePaint.color = if (isCrossfading && incBank != null) {
                                        shaderPool.frameSparkOuterColors[slot]
                                    } else {
                                        curBank.sparkCoreColors[slot]
                                    }
                                    corePaint.alpha = alphaInt
                                    nc.drawCircle(px, py, dotR, corePaint)
                                }
                            }
                        }

                        // ===== L6：横竖屏分区阅读保护暗幕（保证歌词与底栏高对比可读） =====
                        if (isLandscapeCanvas) {
                            drawRect(brush = landscapeRightScrim)
                        } else {
                            drawRect(brush = portraitBottomScrim)
                            if (showLyricView) {
                                drawRect(color = Color(0xFF050811).copy(alpha = (dimAlpha * 0.52f).coerceIn(0.20f, 0.76f)))
                            }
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
                            val compositeBitmaps = shaderPool.starCompositeBitmaps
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

                                if (star.layer >= 1 && slot < compositeBitmaps.size) {
                                    val haloR = sr * (if (star.layer == 2) 3.6f else 2.8f)
                                    dstRect.set(sx - haloR, sy - haloR, sx + haloR, sy + haloR)
                                    haloPaint.alpha = alphaInt
                                    nc.drawBitmap(compositeBitmaps[slot], null, dstRect, haloPaint)
                                } else {
                                    corePaint.color = coreColors[slot]
                                    corePaint.alpha = alphaInt
                                    nc.drawCircle(sx, sy, sr, corePaint)
                                }
                            }
                        }

                        if (showLyricView) {
                            drawRect(color = Color(0xFF050811).copy(alpha = (dimAlpha * 0.50f).coerceIn(0.18f, 0.75f)))
                        }
                    }
                }
            }
        }
    }
}
