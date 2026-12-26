package com.concept.music.ui.components

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import androidx.annotation.RequiresApi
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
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
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.argbToOklab as themeArgbToOklab
import com.concept.music.ui.theme.lerpOklabToArgb as themeLerpOklabToArgb
import com.concept.music.ui.theme.linearToSrgbFast
import com.concept.music.ui.theme.oklabToArgb
import com.concept.music.ui.theme.rememberIsPowerSaveMode
import com.concept.music.ui.theme.rememberIsScreenActiveAndVisible
import com.concept.music.ui.theme.smoothstepFloat
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal fun wrapDeg(deg: Double): Float = (((deg % 360.0) + 360.0) % 360.0).toFloat()

internal fun wrapRad(rad: Double): Float {
    val twoPi = 2.0 * PI
    return (((rad % twoPi) + twoPi) % twoPi).toFloat()
}

internal fun smoothstep(edge0: Float, edge1: Float, x: Float): Float =
    smoothstepFloat(edge0, edge1, x)

/**
 * 零分配纯原始值 sRGB ARGB -> Björn Ottosson OKLab 感知色彩空间转换（委托共享 LUT 底座，保持包内与单测完全兼容）。
 */
internal fun argbToOklab(argb: Int, out: FloatArray, offset: Int = 0) {
    themeArgbToOklab(argb, out, offset)
}

/**
 * 零分配纯原始值 OKLab 线性插值反算 sRGB ARGB（委托共享保亮度软色域回拉底座）。
 */
internal fun lerpOklabToArgb(
    labA: FloatArray,
    offsetA: Int,
    labB: FloatArray,
    offsetB: Int,
    t: Float,
    alphaByte: Int = 255
): Int = themeLerpOklabToArgb(labA, offsetA, labB, offsetB, t, alphaByte)

private const val DEG_TO_RAD_D = PI / 180.0
private const val OKLAB_MID_BANK_THRESHOLD = 0.16f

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

/**
 * 统一判定播放页 4 款动态背景的歌词页压暗态：
 * - 仅竖屏全屏歌词页（showLyricView && !effectiveLandscape）叠加歌词压暗层与自定义暗度；
 * - 横屏播放页与竖屏封面页保持一致清晰度与辉光通透感（不影响横屏歌词自身的景深模糊）。
 */
internal data class NowPlayingBackgroundLyricDimState(
    val applyLyricDimOverlay: Boolean,
    val dimAlpha: Float
)

internal fun resolveNowPlayingBackgroundLyricDimState(
    showLyricView: Boolean,
    effectiveLandscape: Boolean,
    lyricBackgroundDim: Float
): NowPlayingBackgroundLyricDimState {
    val applyDim = showLyricView && !effectiveLandscape
    val dimAlpha = if (applyDim) lyricBackgroundDim.coerceIn(0.40f, 0.92f) else 0.78f
    return NowPlayingBackgroundLyricDimState(
        applyLyricDimOverlay = applyDim,
        dimAlpha = dimAlpha
    )
}

internal const val RHYTHM_HALO_LANDSCAPE_SCRIM_MID_ALPHA = 0.18f
internal const val RHYTHM_HALO_LANDSCAPE_SCRIM_EDGE_ALPHA = 0.26f

private val coverBlurScrimCacheLock = Any()
private val coverBlurScrimCache = object : LinkedHashMap<String, ImageBitmap>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean = size > 12
}

/**
 * 内存回收时清空背景虚化暗幕缓存表引用（不主动 recycle，由 GC 安全释放）。
 */
internal fun clearCoverBlurScrimCache() {
    synchronized(coverBlurScrimCacheLock) {
        coverBlurScrimCache.clear()
    }
}

private fun getOrBakeCoverBlurScrim(
    meshPrimaryArgb: Int,
    meshSecondaryArgb: Int,
    showLyricView: Boolean,
    dimAlpha: Float,
    isLandscape: Boolean
): ImageBitmap {
    // 量化颜色与暗度，消除切歌与微调时的冗余烘焙（每张 128x256 仅 128KB，LRU 上限 12 张 ~1.5MB）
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
    paint.shader = LinearGradient(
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

@RequiresApi(Build.VERSION_CODES.Q)
private object Api29BlendHelper {
    fun setScreen(paint: Paint) {
        paint.blendMode = BlendMode.SCREEN
    }

    fun clear(paint: Paint) {
        paint.blendMode = null
    }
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
 * 流体极光 / 液态丝绸单团物理气团动力学状态（固定 2 槽预分配，零堆分配）。
 */
private class FluidGasBlobState(
    var x: Float,
    var y: Float,
    var vx: Float,
    var vy: Float,
    val seed: Float,
    var smoothAngleRad: Float,
    var smoothStretch: Float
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
 * 3. 流体极光（液态丝绸）采用「2 主 1 辅」3 气团非线性流体动力学：低共享洋流 + 独立无理频局部涡旋 + 群体质心防偏角锚点 + 22–36s 舒缓错相成对偶遇交融与抗扎堆舒展机制，在竖屏/横屏下持续无规则流动、自然交融又徐徐分开；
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
    /** 流体极光慢包络音频呼吸（副歌丝绸折光舒展，主歌静谧；无遥测/暂停时归 0） */
    var fluidAudioBloom: Float = 0f
        private set
    var fluidBassBreath: Float = 0f
        private set
    /** 暗夜星尘高频星芒轻闪与银河星云慢呼吸（无遥测/暂停时归 0） */
    var starHighSparkle: Float = 0f
        private set
    var starNebulaBloom: Float = 0f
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

    fun finishPaletteTransitionImmediate() {
        paletteTransitionProgress = 1f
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

    private val fluidBlobs: Array<FluidGasBlobState> = arrayOf(
        FluidGasBlobState(
            x = 0.28f,
            y = 0.27f,
            vx = 0.028f,
            vy = 0.020f,
            seed = 1.37f,
            smoothAngleRad = 0.62f,
            smoothStretch = 1.16f
        ),
        FluidGasBlobState(
            x = 0.74f,
            y = 0.56f,
            vx = -0.026f,
            vy = -0.021f,
            seed = 5.83f,
            smoothAngleRad = -2.44f,
            smoothStretch = 1.15f
        ),
        FluidGasBlobState(
            x = 0.38f,
            y = 0.78f,
            vx = 0.022f,
            vy = -0.025f,
            seed = 9.41f,
            smoothAngleRad = -0.85f,
            smoothStretch = 1.12f
        )
    )

    private val fluidPairFx = FloatArray(AURORA_ORB_COUNT)
    private val fluidPairFy = FloatArray(AURORA_ORB_COUNT)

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
        syncFluidOrbsSnapshot()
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
     * 推进一帧仿真状态，返回是否仍需要继续驱动帧循环（暂停并完全静定或 COVER_BLUR 换色收敛后返回 false 以立即停止 0 FPS）。
     */
    fun step(
        dtSec: Float,
        isPlaying: Boolean,
        style: PlayerBackgroundStyle,
        telemetryActive: Boolean = false,
        rawTelemetryBass: Float = 0f,
        rawTelemetryMid: Float = 0f,
        rawTelemetryHigh: Float = 0f,
        rawTelemetryBeat: Float = 0f,
        paletteTransitionDurationSec: Float = PALETTE_CROSSFADE_DURATION_SEC
    ): Boolean {
        val safeDt = dtSec.coerceIn(0.001f, 0.08f)
        val safeTransitionDur = paletteTransitionDurationSec.coerceAtLeast(0.04f)
        if (trackSwitchGraceSec > 0f) {
            trackSwitchGraceSec = (trackSwitchGraceSec - safeDt).coerceAtLeast(0f)
        }
        if (onsetSuppressSec > 0f) {
            onsetSuppressSec = (onsetSuppressSec - safeDt).coerceAtLeast(0f)
        }

        // 双槽切歌色板 680ms（减弱动态 120ms）丝滑过渡时钟（暂停态与 COVER_BLUR 均可平滑走完后停帧 0 FPS）
        var paletteTransitionActive = false
        if (paletteTransitionProgress < 1f) {
            paletteTransitionProgress = (paletteTransitionProgress + safeDt / safeTransitionDur).coerceAtMost(1f)
            paletteTransitionActive = paletteTransitionProgress < 0.999f
        }

        // COVER_BLUR 仅在切歌/显隐暗幕溶色期间短暂推进，收敛后立即回落 0 FPS（即使音乐正在播放）
        if (style == PlayerBackgroundStyle.COVER_BLUR) {
            return paletteTransitionActive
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

        fun softKneeShared(x: Float): Float {
            val c = x.coerceIn(0f, 1f)
            return ((c / (c + 0.56f)) * 1.56f).coerceIn(0f, 1f)
        }
        fun expAlphaShared(dt: Float, tauSec: Float): Float =
            (1.0 - exp((-dt / tauSec).toDouble())).toFloat().coerceIn(0.008f, 0.95f)

        // 流体极光与暗夜星尘轻音乐呼吸包络（无遥测时稳定为 0，保持纯物理轨迹完全确定；暂停态平缓归零不阻滞 0 FPS）
        when (style) {
            PlayerBackgroundStyle.FLUID_AURORA -> {
                val targetFluidBloom = if (telemetryActive && isPlaying) {
                    val composite = (
                        softKneeShared(rawTelemetryBass) * 0.44f +
                            softKneeShared(rawTelemetryMid) * 0.36f +
                            softKneeShared(rawTelemetryHigh) * 0.20f
                        ).coerceIn(0f, 1f)
                    composite * playMomentum
                } else {
                    0f
                }
                val targetFluidBass = if (telemetryActive && isPlaying) {
                    softKneeShared(rawTelemetryBass) * playMomentum
                } else {
                    0f
                }
                val bloomTau = when {
                    targetFluidBloom > fluidAudioBloom -> 1.65f
                    isPlaying -> 3.10f
                    else -> 0.48f
                }
                val bassTau = when {
                    targetFluidBass > fluidBassBreath -> 0.24f
                    isPlaying -> 0.65f
                    else -> 0.42f
                }
                fluidAudioBloom += (targetFluidBloom - fluidAudioBloom) * expAlphaShared(safeDt, bloomTau)
                fluidBassBreath += (targetFluidBass - fluidBassBreath) * expAlphaShared(safeDt, bassTau)
                if (!isPlaying && fluidAudioBloom < 0.002f) fluidAudioBloom = 0f
                if (!isPlaying && fluidBassBreath < 0.002f) fluidBassBreath = 0f
                if (fluidAudioBloom > 0.002f || fluidBassBreath > 0.002f) {
                    keepRunning = true
                }
            }
            PlayerBackgroundStyle.STARLIGHT_NEBULA -> {
                val targetHighSparkle = if (telemetryActive && isPlaying) {
                    softKneeShared(rawTelemetryHigh) * playMomentum
                } else {
                    0f
                }
                val targetNebulaBloom = if (telemetryActive && isPlaying) {
                    val composite = (
                        softKneeShared(rawTelemetryBass) * 0.34f +
                            softKneeShared(rawTelemetryMid) * 0.40f +
                            softKneeShared(rawTelemetryHigh) * 0.26f
                        ).coerceIn(0f, 1f)
                    composite * playMomentum
                } else {
                    0f
                }
                val sparkleTau = when {
                    targetHighSparkle > starHighSparkle -> 0.045f
                    isPlaying -> 0.28f
                    else -> 0.38f
                }
                val nebulaTau = when {
                    targetNebulaBloom > starNebulaBloom -> 1.70f
                    isPlaying -> 3.20f
                    else -> 0.46f
                }
                starHighSparkle += (targetHighSparkle - starHighSparkle) * expAlphaShared(safeDt, sparkleTau)
                starNebulaBloom += (targetNebulaBloom - starNebulaBloom) * expAlphaShared(safeDt, nebulaTau)
                if (!isPlaying && starHighSparkle < 0.002f) starHighSparkle = 0f
                if (!isPlaying && starNebulaBloom < 0.002f) starNebulaBloom = 0f
                if (starHighSparkle > 0.002f || starNebulaBloom > 0.002f) {
                    keepRunning = true
                }
            }
            else -> Unit
        }

        if (effectiveDt > 0f) {
            val flowEffectiveDt = if (style == PlayerBackgroundStyle.FLUID_AURORA && fluidAudioBloom > 0.002f) {
                (effectiveDt * (1f + fluidAudioBloom * 0.22f)).coerceAtMost(0.08f)
            } else {
                effectiveDt
            }
            elapsedSec += flowEffectiveDt.toDouble()
            when (style) {
                PlayerBackgroundStyle.FLUID_AURORA -> stepFluidGasPhysics(flowEffectiveDt)
                PlayerBackgroundStyle.STARLIGHT_NEBULA -> {
                    updateNebulaCloudsSnapshot()
                    stepStarfield(effectiveDt)
                }
                PlayerBackgroundStyle.RHYTHM_HALO -> updateRhythmAmbientOrbsSnapshot()
                PlayerBackgroundStyle.COVER_BLUR -> Unit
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
        val highBreathGain = 1f + starHighSparkle * when (star.layer) {
            2 -> 0.40f
            1 -> 0.22f
            else -> 0.08f
        }
        return (baseLayerAlpha * lifeEnvelope * edgeFade * twinkle * highBreathGain).coerceIn(0f, 0.98f)
    }

    /**
     * 「2 主 1 辅」3 气团液态丝绸物理仿真（迁移学习自 BreezeMusic Desktop `fluid_aurora` 三核架构，专为移动端竖/横屏深度调优）：
     * - 低共享洋流 + 独立非对称无理频局部涡旋，避免靠拢气团被同向吹进同一角落；
     * - 群体质心居中回拉力（Centroid Anchor），令整体构图重心稳居中腹，绝不出现集体逃往一角导致半屏空黑；
     * - 22–36s 舒缓错相成对偶遇交融 + 抗三体同时扎堆护栏：同一时刻至多 1 对进入柔和交融窗，第 3 团在对侧自然平衡；
     * - 低帧率（24/30fps）自动 2 子步积分确保轨迹与 120fps 高度一致且绝对平滑。
     */
    private fun stepFluidGasPhysics(effectiveDt: Float) {
        val subSteps = if (effectiveDt > 0.025f) 2 else 1
        val subDt = effectiveDt / subSteps.toFloat()
        val tBase = elapsedSec - effectiveDt.toDouble()

        val b0 = fluidBlobs[0]
        val b1 = fluidBlobs[1]
        val b2 = fluidBlobs[2]

        for (stepIdx in 1..subSteps) {
            val t = tBase + (subDt * stepIdx).toDouble()

            fluidPairFx[0] = 0f; fluidPairFy[0] = 0f
            fluidPairFx[1] = 0f; fluidPairFy[1] = 0f
            fluidPairFx[2] = 0f; fluidPairFy[2] = 0f

            // 三对互不通约低频非周期偶遇亲和波（~24..38s 舒缓起伏，偶遇交融而不高频弹撞）
            val aff0 = (0.56 * sin(t * 0.185 + 0.40) + 0.44 * sin(t * 0.185 * GOLDEN_RATIO + 2.30)).toFloat()
            val aff1 = (0.56 * sin(t * 0.163 + 2.55) + 0.44 * sin(t * 0.163 * SQRT_2 + 0.90)).toFloat()
            val aff2 = (0.56 * sin(t * 0.207 + 4.45) + 0.44 * sin(t * 0.207 * SQRT_3 + 3.10)).toFloat()

            // C1 光滑 Softmax 软竞争门控（彻底消除离散单对硬切换引发的突兀力阶跃）
            val e0 = exp((aff0 * 5.6f).toDouble()).toFloat()
            val e1 = exp((aff1 * 5.6f).toDouble()).toFloat()
            val e2 = exp((aff2 * 5.6f).toDouble()).toFloat()
            val eSum = e0 + e1 + e2 + 1.45f

            val swirlSign = sin(t * 0.15 * SQRT_2 + 0.85).toFloat()

            for (pIdx in 0 until 3) {
                val i = when (pIdx) {
                    0 -> 0
                    1 -> 1
                    else -> 2
                }
                val j = when (pIdx) {
                    0 -> 1
                    1 -> 2
                    else -> 0
                }
                val aff = when (pIdx) {
                    0 -> aff0
                    1 -> aff1
                    else -> aff2
                }
                val share = when (pIdx) {
                    0 -> e0 / eSum
                    1 -> e1 / eSum
                    else -> e2 / eSum
                }
                val rawWindow = smoothstepFloat(0.22f, 0.82f, aff)
                val mergeWeight = smoothstepFloat(0.22f, 0.64f, rawWindow * share * 1.95f)

                val bi = fluidBlobs[i]
                val bj = fluidBlobs[j]
                val dx = bi.x - bj.x
                val dy = bi.y - bj.y
                val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat() + 0.0001f
                val nx = dx / dist
                val ny = dy / dist
                val tx = -ny
                val ty = nx

                // 交融窗受力：柔和引力拉近 + 切向缠绕错身 + 极近核芯防塌缩软斥力
                var mergeFx = 0f
                var mergeFy = 0f
                if (dist > 0.16f) {
                    val pull = (dist - 0.16f).coerceAtMost(0.48f) * 0.36f
                    mergeFx -= nx * pull
                    mergeFy -= ny * pull
                }
                if (dist < 0.52f) {
                    val shear = swirlSign * (0.52f - dist) * 0.16f
                    mergeFx += tx * shear
                    mergeFy += ty * shear
                }
                if (dist < 0.15f) {
                    val corePush = (0.15f - dist) * 1.15f
                    mergeFx += nx * corePush
                    mergeFy += ny * corePush
                }

                // 舒展态受力：维持自然构图间距，徐徐拉开已交融过的气团并由第 3 团对侧平衡
                var comfortFx = 0f
                var comfortFy = 0f
                val comfortDist = 0.48f
                if (dist < comfortDist) {
                    val push = (comfortDist - dist) * 0.56f
                    comfortFx += nx * push
                    comfortFy += ny * push
                    val shear = swirlSign * (comfortDist - dist) * 0.09f
                    comfortFx += tx * shear
                    comfortFy += ty * shear
                }

                val fx = comfortFx * (1f - mergeWeight) + mergeFx * mergeWeight
                val fy = comfortFy * (1f - mergeWeight) + mergeFy * mergeWeight
                fluidPairFx[i] += fx
                fluidPairFy[i] += fy
                fluidPairFx[j] -= fx
                fluidPairFy[j] -= fy
            }

            // 群体质心防偏角锚点：确保三团整体几何重心稳居画布中腹，杜绝集体扎堆跑进角落导致半屏空旷
            val centroidX = (b0.x + b1.x + b2.x) / 3f
            val centroidY = (b0.y + b1.y + b2.y) / 3f
            val centroidFx = (0.50f - centroidX) * 0.64f
            val centroidFy = (0.50f - centroidY) * 0.58f

            val damp = exp((-1.75f * subDt).toDouble()).toFloat()
            for (i in 0 until AURORA_ORB_COUNT) {
                val b = fluidBlobs[i]
                val s = b.seed.toDouble()
                val freqScale = when (i) {
                    0 -> GOLDEN_RATIO
                    1 -> SQRT_3
                    else -> SQRT_2
                }
                val freqScaleY = when (i) {
                    0 -> SQRT_2
                    1 -> GOLDEN_RATIO
                    else -> SQRT_3
                }

                // 轻柔共享背景暗流 + 各自独立非对称无理频微涡旋（避免近距双团被同向洋流打包吹向墙角）
                val gx = (
                    0.032 * cos(b.y * 3.2 + t * 0.19) +
                        0.022 * sin((b.x + b.y) * 2.6 - t * 0.14 * GOLDEN_RATIO)
                    ).toFloat()
                val gy = (
                    -0.032 * sin(b.x * 3.1 - t * 0.17 * SQRT_2) +
                        0.022 * cos((b.x - b.y) * 2.7 + t * 0.13 * SQRT_3)
                    ).toFloat()

                val lx = (
                    0.074 * cos(b.y * 4.1 - t * (0.19 + 0.035 * i) + s) +
                        0.048 * sin(t * 0.16 * freqScale + s * 1.3)
                    ).toFloat()
                val ly = (
                    -0.074 * sin(b.x * 3.9 + t * (0.17 + 0.032 * i) + s) +
                        0.048 * cos(t * 0.14 * freqScaleY - s * 1.1)
                    ).toFloat()

                // 柔边界容器回拉力（宽松舒展，边界平缓托住，零硬折返）
                var containFx = (0.5f - b.x) * 0.10f
                var containFy = (0.5f - b.y) * 0.08f
                if (b.x < 0.16f) containFx += (0.16f - b.x) * 1.30f
                else if (b.x > 0.84f) containFx -= (b.x - 0.84f) * 1.30f
                if (b.y < 0.15f) containFy += (0.15f - b.y) * 1.30f
                else if (b.y > 0.85f) containFy -= (b.y - 0.85f) * 1.30f

                val fx = gx + lx + containFx + centroidFx + fluidPairFx[i]
                val fy = gy + ly + containFy + centroidFy + fluidPairFy[i]

                b.vx = (b.vx + fx * subDt) * damp
                b.vy = (b.vy + fy * subDt) * damp

                val speed = hypot(b.vx.toDouble(), b.vy.toDouble()).toFloat()
                val maxSpeed = 0.15f
                if (speed > maxSpeed) {
                    val scale = maxSpeed / speed
                    b.vx *= scale
                    b.vy *= scale
                }

                b.x = (b.x + b.vx * subDt).coerceIn(0.10f, 0.90f)
                b.y = (b.y + b.vy * subDt).coerceIn(0.10f, 0.90f)

                // 椭圆主轴采用 π-周期（180°轴对称）最短角差追踪 + 速度平滑门控 + 角速度软限幅：
                // 彻底消灭速度反向或低速拐弯时椭圆猛甩 180° 导致的形态跳变
                val velAlignWeight = smoothstepFloat(0.014f, 0.068f, speed)
                val idleDriftRate = when (i) {
                    0 -> 0.10f
                    1 -> -0.09f
                    else -> 0.08f
                }
                val rawAngleDelta = if (velAlignWeight > 0.001f) {
                    val velAngle = atan2(b.vy.toDouble(), b.vx.toDouble())
                    // 2 倍角求最短轴对称夹角 ∈ [-π/2, +π/2]，速度反向 180° 时夹角为 0，零甩尾
                    val piSymDelta = (
                        0.5 * atan2(
                            sin(2.0 * (velAngle - b.smoothAngleRad.toDouble())),
                            cos(2.0 * (velAngle - b.smoothAngleRad.toDouble()))
                        )
                        ).toFloat()
                    val followGain = (1.0 - exp((-1.05 * subDt).toDouble())).toFloat()
                    piSymDelta * followGain * velAlignWeight + idleDriftRate * subDt * (1f - velAlignWeight)
                } else {
                    idleDriftRate * subDt
                }
                val maxAngStep = 0.52f * subDt
                b.smoothAngleRad += rawAngleDelta.coerceIn(-maxAngStep, maxAngStep)

                // 低速转向时形态温和收圆，仅顺流加速时柔顺舒展，彻底消除任何形变突跳
                val speedStretch = smoothstepFloat(0.015f, 0.125f, speed) * 0.19f
                val breathStretch = 0.055f * sin(t * 0.27 * freqScale + s).toFloat()
                val targetStretch = (1.05f + speedStretch + breathStretch).coerceIn(1.02f, 1.30f)
                val stretchFollow = (1.0 - exp((-1.8 * subDt).toDouble())).toFloat()
                b.smoothStretch += (targetStretch - b.smoothStretch) * stretchFollow
            }
        }

        syncFluidOrbsSnapshot()
    }

    /**
     * 将 3 个物理气团状态同步至对外可观测快照 [auroraOrbs]（「2 主 1 辅」体量分级，供 AGSL、Canvas 降级与回归测试统一读取）。
     */
    private fun syncFluidOrbsSnapshot() {
        val t = elapsedSec
        for (i in 0 until AURORA_ORB_COUNT) {
            val b = fluidBlobs[i]
            val baseRadius = when (i) {
                0 -> 0.342
                1 -> 0.332
                else -> 0.282
            }
            val breathAmp = when (i) {
                0 -> 0.030
                1 -> 0.028
                else -> 0.024
            }
            val breathPhase = when (i) {
                0 -> t * 0.27 * GOLDEN_RATIO
                1 -> t * 0.24 * SQRT_3 + 1.8
                else -> t * 0.22 * SQRT_2 + 3.5
            }
            val radius = (baseRadius + breathAmp * sin(breathPhase) + 0.014 * cos(t * 0.18 * SQRT_2 + b.seed)).toFloat()
            val stretch = b.smoothStretch.coerceIn(1.02f, 1.30f)
            val baseAlpha = if (i == 2) 0.78 else 0.90
            auroraOrbs[i].apply {
                normX = b.x
                normY = b.y
                radiusRatio = radius
                scaleX = stretch
                scaleY = (1f / sqrt(stretch)).coerceIn(0.75f, 1f)
                rotationDeg = wrapDeg(b.smoothAngleRad.toDouble() / DEG_TO_RAD_D)
                alphaScale = (baseAlpha + 0.10 * sin(t * 0.22 + b.seed * 1.4)).toFloat()
            }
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
            rotationDeg = wrapDeg(t * 2.1 + 15.0 * sin(t * 0.061 * GOLDEN_RATIO))
            alphaScale = (0.86 + 0.16 * sin(t * 0.163)).toFloat()
        }
        nebulaClouds[1].apply {
            normX = (0.72 - 0.10 * sin(t * 0.127 * SQRT_2 + 1.2) + 0.05 * cos(t * 0.103 * SQRT_3)).toFloat()
            normY = (0.64 + 0.09 * cos(t * 0.137 * GOLDEN_RATIO + 0.5) + 0.04 * sin(t * 0.089 * PI * 0.25)).toFloat()
            radiusRatio = (0.54 + 0.05 * cos(t * 0.167 * SQRT_3 + 1.1)).toFloat()
            scaleX = (0.92 + 0.14 * sin(t * 0.097 * GOLDEN_RATIO)).toFloat()
            scaleY = (1.15 + 0.12 * cos(t * 0.083 * SQRT_2)).toFloat()
            rotationDeg = wrapDeg(-t * 1.9 + 18.0 * cos(t * 0.053 * SQRT_3))
            alphaScale = (0.84 + 0.16 * cos(t * 0.149 + 1.7)).toFloat()
        }
        nebulaClouds[2].apply {
            normX = (0.48 + 0.12 * sin(t * 0.113 * SQRT_3 + 2.4) + 0.04 * cos(t * 0.139 * PI * 0.25)).toFloat()
            normY = (0.48 - 0.08 * cos(t * 0.109 * SQRT_2 + 0.9) + 0.05 * sin(t * 0.131 * GOLDEN_RATIO)).toFloat()
            radiusRatio = (0.48 + 0.06 * sin(t * 0.193 * SQRT_2 + 2.0)).toFloat()
            scaleX = (1.18 + 0.14 * sin(t * 0.079 * SQRT_3)).toFloat()
            scaleY = (0.86 + 0.12 * cos(t * 0.097 * GOLDEN_RATIO)).toFloat()
            rotationDeg = wrapDeg(t * 1.7 + 14.0 * sin(t * 0.067 * SQRT_2))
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
        const val AURORA_ORB_COUNT = 3
        const val NEBULA_CLOUD_COUNT = 3
        const val RHYTHM_AMBIENT_ORB_COUNT = 3
        const val RHYTHM_SHOCKWAVE_POOL_SIZE = 4
        const val RHYTHM_PARTICLE_COUNT = 26
        const val RHYTHM_SHOCKWAVE_COOLDOWN_SEC = 0.30f
        const val RHYTHM_WAVE_SEGMENTS = 64
        const val PALETTE_CROSSFADE_DURATION_SEC = 0.68f
        const val REDUCED_MOTION_CROSSFADE_DURATION_SEC = 0.12f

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
 * 流体极光（「2 主 1 辅」3 气团液态丝绸）单套 Canvas 降级色板包（供 API 26–32 或软件 Canvas 兜底使用，含 3 气团 + 动态交融气桥）。
 */
private class FluidAuroraCanvasBank(
    val bgLinearShader: LinearGradient,
    val orbShaders: Array<RadialGradient>,
    val bridgeShader: RadialGradient
)

/**
 * Android 13+ (API 33+) 硬件降采样「2 主 1 辅」3 气团液态丝绸 AGSL 渲染器（迁移学习自 BreezeMusic Desktop `fluid_aurora`）：
 * - 3 个物理气团（主/副饱满双核 + 轻柔第三辅团）共享同一份双层 2/3-octave Value Noise FBM 域扭曲 + 多项式平滑并集 `smin` 液态交融；
 * - 全程运行于固定复用的低分辨率离屏 `RenderNode`（短边 224px / 低功耗档 160px，像素量仅为 2K 屏的 ~3.2%，显存 < 0.45 MB），
 *   经硬件双线性放大 + 屏幕级抖动绘制至主画布，120Hz 全程极低 GPU 负载且零对象分配；
 * - 懒编译（不影响冷启动）、自动捕获驱动异常回退 Canvas 三气团降级路径、切离风格/销毁即时释放显存。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class FluidSilkAgslRendererApi33 {
    private var runtimeShader: RuntimeShader? = null
    private var shaderInitFailed: Boolean = false
    private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val upscalePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val renderNode = RenderNode("BreezeFluidSilkBg")
    private var lastOffW: Int = 0
    private var lastOffH: Int = 0

    private fun ensureShader(): RuntimeShader? {
        if (shaderInitFailed) return null
        runtimeShader?.let { return it }
        return runCatching {
            RuntimeShader(FLUID_SILK_AGSL_SRC).also {
                runtimeShader = it
                shaderPaint.shader = it
            }
        }.onFailure { err ->
            shaderInitFailed = true
            android.util.Log.w("BreezeFluidSilk", "AGSL FluidSilk compile failed, falling back to Canvas", err)
        }.getOrNull()
    }

    fun draw(
        nativeCanvas: android.graphics.Canvas,
        dstW: Float,
        dstH: Float,
        elapsedSec: Double,
        orb0: AmbientFluidOrbSnapshot,
        orb1: AmbientFluidOrbSnapshot,
        orb2: AmbientFluidOrbSnapshot,
        rgb27: FloatArray,
        audioBloom: Float,
        audioBass: Float,
        lowBudget: Boolean
    ): Boolean {
        if (!nativeCanvas.isHardwareAccelerated) return false
        val shader = ensureShader() ?: return false

        val shortTarget = if (lowBudget) 160 else 256
        val longCap = if (lowBudget) 384 else 600
        val offW: Int
        val offH: Int
        if (dstW <= dstH) {
            offW = shortTarget
            offH = (shortTarget * (dstH / dstW.coerceAtLeast(1f))).roundToInt().coerceIn(shortTarget, longCap)
        } else {
            offH = shortTarget
            offW = (shortTarget * (dstW / dstH.coerceAtLeast(1f))).roundToInt().coerceIn(shortTarget, longCap)
        }

        if (lastOffW != offW || lastOffH != offH) {
            renderNode.setPosition(0, 0, offW, offH)
            renderNode.setUseCompositingLayer(true, upscalePaint)
            lastOffW = offW
            lastOffH = offH
        }

        val ang0Rad = (orb0.rotationDeg.toDouble() * DEG_TO_RAD_D).toFloat()
        val ang1Rad = (orb1.rotationDeg.toDouble() * DEG_TO_RAD_D).toFloat()
        val ang2Rad = (orb2.rotationDeg.toDouble() * DEG_TO_RAD_D).toFloat()

        shader.setFloatUniform("uRes", offW.toFloat(), offH.toFloat())
        shader.setFloatUniform("uTime", elapsedSec.toFloat())
        shader.setFloatUniform("uBlob0", orb0.normX, orb0.normY, orb0.radiusRatio * 0.88f, ang0Rad)
        shader.setFloatUniform("uBlob1", orb1.normX, orb1.normY, orb1.radiusRatio * 0.88f, ang1Rad)
        shader.setFloatUniform("uBlob2", orb2.normX, orb2.normY, orb2.radiusRatio * 0.88f, ang2Rad)
        shader.setFloatUniform("uMorph", orb0.scaleX, orb1.scaleX, orb2.scaleX, 1.0f)
        shader.setFloatUniform("uAudio", audioBloom.coerceIn(0f, 1f), audioBass.coerceIn(0f, 1f))
        shader.setFloatUniform("uBgTop", rgb27[0], rgb27[1], rgb27[2])
        shader.setFloatUniform("uBgBot", rgb27[3], rgb27[4], rgb27[5])
        shader.setFloatUniform("uCol0", rgb27[6], rgb27[7], rgb27[8])
        shader.setFloatUniform("uCol1", rgb27[9], rgb27[10], rgb27[11])
        shader.setFloatUniform("uCol2", rgb27[12], rgb27[13], rgb27[14])
        shader.setFloatUniform("uCol0Edge", rgb27[15], rgb27[16], rgb27[17])
        shader.setFloatUniform("uCol1Edge", rgb27[18], rgb27[19], rgb27[20])
        shader.setFloatUniform("uCol2Edge", rgb27[21], rgb27[22], rgb27[23])
        shader.setFloatUniform("uColBridge", rgb27[24], rgb27[25], rgb27[26])

        val rec = renderNode.beginRecording(offW, offH)
        try {
            rec.drawRect(0f, 0f, offW.toFloat(), offH.toFloat(), shaderPaint)
        } finally {
            renderNode.endRecording()
        }

        nativeCanvas.save()
        nativeCanvas.scale(dstW / offW.toFloat(), dstH / offH.toFloat())
        nativeCanvas.drawRenderNode(renderNode)
        nativeCanvas.restore()
        return true
    }

    fun releaseOffscreen() {
        renderNode.discardDisplayList()
        lastOffW = 0
        lastOffH = 0
    }

    companion object {
        private const val FLUID_SILK_AGSL_SRC = """
            uniform float2 uRes;
            uniform float  uTime;
            uniform float4 uBlob0;
            uniform float4 uBlob1;
            uniform float4 uBlob2;
            uniform float4 uMorph;
            uniform float2 uAudio;
            uniform float3 uBgTop;
            uniform float3 uBgBot;
            uniform float3 uCol0;
            uniform float3 uCol1;
            uniform float3 uCol2;
            uniform float3 uCol0Edge;
            uniform float3 uCol1Edge;
            uniform float3 uCol2Edge;
            uniform float3 uColBridge;

            float hash21(float2 p) {
                float3 p3 = fract(float3(p.x, p.y, p.x) * 0.1031);
                p3 += dot(p3, float3(p3.y, p3.z, p3.x) + 33.33);
                return fract((p3.x + p3.y) * p3.z);
            }

            // Interleaved Gradient Noise (IGN) 抗 OLED 暗部 8-bit 渐变色带微粒抖动
            float ignDither(float2 p) {
                return fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715))));
            }

            float vnoise(float2 p) {
                float2 i = floor(p);
                float2 f = fract(p);
                // 五阶 Quintic C2 连续插值：彻底消除三阶 Hermite 跨整数格点时的二阶导数折痕
                float2 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
                return mix(
                    mix(hash21(i), hash21(i + float2(1.0, 0.0)), u.x),
                    mix(hash21(i + float2(0.0, 1.0)), hash21(i + float2(1.0, 1.0)), u.x),
                    u.y
                );
            }

            float fbm2(float2 p) {
                float2x2 m = float2x2(0.80, -0.60, 0.60, 0.80);
                float v = 0.64 * vnoise(p);
                p = m * p * 2.03 + float2(1.7, 9.2);
                v += 0.36 * vnoise(p);
                return v;
            }

            float fbm3(float2 p) {
                float2x2 m = float2x2(0.80, -0.60, 0.60, 0.80);
                float v = 0.56 * vnoise(p);
                p = m * p * 2.02 + float2(1.7, 9.2);
                v += 0.29 * vnoise(p);
                p = m * p * 2.04 + float2(8.3, 2.8);
                v += 0.15 * vnoise(p);
                return v;
            }

            float smin(float a, float b, float k) {
                float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
                return mix(b, a, h) - k * h * (1.0 - h);
            }

            float blobSdf(float2 wp, float2 center, float radius, float angleRad, float stretch) {
                float2 rel = wp - center;
                float c = cos(angleRad);
                float s = sin(angleRad);
                float2 rot = float2(rel.x * c + rel.y * s, -rel.x * s + rel.y * c);
                float safeStretch = max(stretch, 1.0);
                rot = float2(rot.x / safeStretch, rot.y * sqrt(safeStretch));
                return length(rot) - radius;
            }

            half3 softKneeDark(half3 col) {
                half maxCh = max(col.r, max(col.g, col.b));
                half chKnee = 0.78;
                half chCeil = 0.92;
                if (maxCh > chKnee) {
                    half over = (maxCh - chKnee) / (chCeil - chKnee);
                    half mappedMax = chKnee + (chCeil - chKnee) * (over / (half(1.0) + over));
                    col *= (mappedMax / max(maxCh, half(0.001)));
                }
                half luma = dot(col, half3(0.2126, 0.7152, 0.0722));
                half lKnee = 0.64;
                half lCeil = 0.78;
                if (luma > lKnee) {
                    half overL = (luma - lKnee) / (lCeil - lKnee);
                    half mappedL = lKnee + (lCeil - lKnee) * (overL / (half(1.0) + overL));
                    col *= (mappedL / max(luma, half(0.001)));
                }
                return clamp(col, half(0.0), half(1.0));
            }

            half4 main(float2 fragCoord) {
                float2 safeRes = max(uRes, float2(1.0));
                float2 uv = fragCoord / safeRes;
                float minDim = min(safeRes.x, safeRes.y);
                float2 axisScale = mix(float2(1.0), safeRes / max(minDim, 1.0), 0.56);
                float2 p = (uv - 0.5) * axisScale;

                float t = uTime * 0.24;
                float2 q = float2(
                    fbm2(p * 1.36 + float2(t * 0.42, -t * 0.28)),
                    fbm2(p * 1.36 + float2(-t * 0.31, t * 0.36) + float2(5.2, 1.3))
                );
                float2 r = float2(
                    fbm3(p * 1.84 + 1.28 * q + float2(1.7, 9.2) + float2(t * 0.23, -t * 0.18)),
                    fbm3(p * 1.84 + 1.28 * q + float2(8.3, 2.8) + float2(-t * 0.19, t * 0.22))
                );
                float2 wp = p + (r - 0.5) * 0.35 + (q - 0.5) * 0.13;

                float2 b0 = (uBlob0.xy - 0.5) * axisScale;
                float2 b1 = (uBlob1.xy - 0.5) * axisScale;
                float2 b2 = (uBlob2.xy - 0.5) * axisScale;

                float d0 = blobSdf(wp, b0, uBlob0.z, uBlob0.w, uMorph.x);
                float d1 = blobSdf(wp, b1, uBlob1.z, uBlob1.w, uMorph.y);
                float d2 = blobSdf(wp, b2, uBlob2.z, uBlob2.w, uMorph.z);

                float kMerge = 0.32;
                float d01 = smin(d0, d1, kMerge);
                float dAll = smin(d01, d2, kMerge);

                half w0 = half(exp(-max(0.0, d0 + 0.22) * 4.3));
                half w1 = half(exp(-max(0.0, d1 + 0.22) * 4.3));
                half w2 = half(exp(-max(0.0, d2 + 0.20) * 4.6)) * half(0.82);
                half wSum = w0 + w1 + w2 + half(0.0001);

                half core0 = half(smoothstep(0.15, -0.22, d0));
                half core1 = half(smoothstep(0.15, -0.22, d1));
                half core2 = half(smoothstep(0.12, -0.20, d2)) * half(0.84);
                // 光滑概率并集：彻底消除 max() 在双核等值交线处的导数折角
                half coreMask = clamp(
                    half(1.0) - (half(1.0) - core0) * (half(1.0) - core1) * (half(1.0) - core2),
                    half(0.0),
                    half(1.0)
                );

                half grad0 = clamp(half(0.24) + half(0.76) * core0 + half(0.14 * (q.x - 0.5)), half(0.0), half(1.0));
                half grad1 = clamp(half(0.24) + half(0.76) * core1 + half(0.14 * (r.y - 0.5)), half(0.0), half(1.0));
                half grad2 = clamp(half(0.22) + half(0.78) * core2 + half(0.14 * (q.y - 0.5)), half(0.0), half(1.0));
                half3 g0 = mix(half3(uCol0Edge), half3(uCol0), grad0);
                half3 g1 = mix(half3(uCol1Edge), half3(uCol1), grad1);
                half3 g2 = mix(half3(uCol2Edge), half3(uCol2), grad2);
                half3 blobColor = (g0 * w0 + g1 * w1 + g2 * w2) / wSum;

                half overlap = half(smoothstep(0.08, 0.72, float(w0 * w1 + w1 * w2 + w2 * w0) * 4.2));
                half3 bridgeTint = mix(blobColor, half3(uColBridge), half(0.42));
                half3 mergedColor = mix(blobColor, bridgeTint, overlap * half(0.52));

                half bodyMask = half(smoothstep(0.38, -0.20, dAll));
                half wispMask = half(smoothstep(0.66, -0.02, dAll) * (0.35 + 0.65 * r.x));
                half gasDensity = clamp(wispMask * half(0.28) + bodyMask * half(0.68) + coreMask * half(0.21), half(0.0), half(0.95));

                // 丝绸流光褶皱与轻音乐呼吸：沿 FBM 域扭曲等势线提炼双轴折光丝带与气团柔雾轮廓辉光
                // 采用代数连乘与硬件 sqrt 替代 pow(0.0, y)，既削减移动端 GPU 超越函数开销又消除 Mali/Adreno 0 底数未定义风险
                float foldA = sin((wp.x * 2.85 - wp.y * 2.15) + r.x * 4.40 - q.y * 2.60 + t * 0.42);
                float foldB = cos((wp.x * 1.95 + wp.y * 3.05) + q.x * 3.60 + r.y * 2.35 - t * 0.34);
                float ridgeA = max(0.0, 1.0 - abs(foldA));
                float ridgeA2 = ridgeA * ridgeA;
                float ridgeB = max(0.0, 1.0 - abs(foldB));
                float ridgeB2 = ridgeB * ridgeB;
                half silkRidge = half(
                    (ridgeA2 * ridgeA * sqrt(ridgeA)) * 0.62 +
                    (ridgeB2 * ridgeB2) * 0.44
                );
                half contourRim = half(smoothstep(0.28, -0.05, abs(dAll))) * bodyMask;
                half audioGlow = half(1.0 + uAudio.x * 0.42 + uAudio.y * 0.20);
                half3 silkTint = mix(mergedColor, half3(uColBridge), half(0.46));
                half3 silkHighlight = mix(silkTint, half3(1.0), half(0.18));

                half bgMix = half(smoothstep(0.0, 1.0, uv.y + (q.y - 0.5) * 0.16));
                half3 stage = mix(half3(uBgTop), half3(uBgBot), bgMix);

                stage = mix(stage, mergedColor * half(0.92), gasDensity);
                stage += (half3(1.0) - stage) * mergedColor * ((coreMask * half(0.13) + overlap * half(0.14)) * audioGlow);
                stage += (half3(1.0) - stage) * silkHighlight * (silkRidge * (bodyMask * half(0.14) + overlap * half(0.10)) * audioGlow);
                stage += (half3(1.0) - stage) * silkTint * (contourRim * half(0.075) * audioGlow);

                half vig = half(smoothstep(1.48, 0.24, length(p)));
                stage *= mix(half(0.75), half(1.0), vig) * half(uMorph.w);
                stage = softKneeDark(stage);

                half dither = half((ignDither(fragCoord) - 0.5) * (1.8 / 255.0));
                stage = clamp(stage + dither, half(0.0), half(1.0));

                return half4(stage, half(1.0));
            }
        """
    }
}

/**
 * Android 13+ (API 33+) 硬件降采样「银河丝缕星云 (Galactic Milky Way Filaments)」AGSL 渲染器：
 * - 在深空夜幕基底上雕琢斜向贯穿的柔和银河光带、暗宇宙尘埃裂隙与 3 团无理频漫游丝缕星云；
 * - 接入超平缓音频情绪呼吸与 IGN 抗 OLED 暗部色带微粒；
 * - 固定复用低分辨率离屏 `RenderNode`（短边 224px / 低功耗档 160px，显存 < 0.45 MB），0 帧堆分配，切离风格即刻释放。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class StarlightNebulaAgslRendererApi33 {
    private var runtimeShader: RuntimeShader? = null
    private var shaderInitFailed: Boolean = false
    private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val upscalePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val renderNode = RenderNode("BreezeStarlightNebulaBg")
    private var lastOffW: Int = 0
    private var lastOffH: Int = 0

    private fun ensureShader(): RuntimeShader? {
        if (shaderInitFailed) return null
        runtimeShader?.let { return it }
        return runCatching {
            RuntimeShader(STARLIGHT_NEBULA_AGSL_SRC).also {
                runtimeShader = it
                shaderPaint.shader = it
            }
        }.onFailure { err ->
            shaderInitFailed = true
            android.util.Log.w("BreezeStarlight", "AGSL StarlightNebula compile failed, falling back to Canvas", err)
        }.getOrNull()
    }

    fun draw(
        nativeCanvas: android.graphics.Canvas,
        dstW: Float,
        dstH: Float,
        elapsedSec: Double,
        cloud0: AmbientFluidOrbSnapshot,
        cloud1: AmbientFluidOrbSnapshot,
        cloud2: AmbientFluidOrbSnapshot,
        rgb18: FloatArray,
        nebulaBloom: Float,
        highSparkle: Float,
        lowBudget: Boolean
    ): Boolean {
        if (!nativeCanvas.isHardwareAccelerated) return false
        val shader = ensureShader() ?: return false

        val shortTarget = if (lowBudget) 160 else 224
        val longCap = if (lowBudget) 384 else 540
        val offW: Int
        val offH: Int
        if (dstW <= dstH) {
            offW = shortTarget
            offH = (shortTarget * (dstH / dstW.coerceAtLeast(1f))).roundToInt().coerceIn(shortTarget, longCap)
        } else {
            offH = shortTarget
            offW = (shortTarget * (dstW / dstH.coerceAtLeast(1f))).roundToInt().coerceIn(shortTarget, longCap)
        }

        if (lastOffW != offW || lastOffH != offH) {
            renderNode.setPosition(0, 0, offW, offH)
            renderNode.setUseCompositingLayer(true, upscalePaint)
            lastOffW = offW
            lastOffH = offH
        }

        shader.setFloatUniform("uRes", offW.toFloat(), offH.toFloat())
        shader.setFloatUniform("uTime", elapsedSec.toFloat())
        shader.setFloatUniform("uCloud0", cloud0.normX, cloud0.normY, cloud0.radiusRatio, cloud0.alphaScale)
        shader.setFloatUniform("uCloud1", cloud1.normX, cloud1.normY, cloud1.radiusRatio, cloud1.alphaScale)
        shader.setFloatUniform("uCloud2", cloud2.normX, cloud2.normY, cloud2.radiusRatio, cloud2.alphaScale)
        shader.setFloatUniform("uAudio", nebulaBloom.coerceIn(0f, 1f), highSparkle.coerceIn(0f, 1f))
        shader.setFloatUniform("uBgTop", rgb18[0], rgb18[1], rgb18[2])
        shader.setFloatUniform("uBgBot", rgb18[3], rgb18[4], rgb18[5])
        shader.setFloatUniform("uCol0", rgb18[6], rgb18[7], rgb18[8])
        shader.setFloatUniform("uCol1", rgb18[9], rgb18[10], rgb18[11])
        shader.setFloatUniform("uCol2", rgb18[12], rgb18[13], rgb18[14])
        shader.setFloatUniform("uColBand", rgb18[15], rgb18[16], rgb18[17])

        val rec = renderNode.beginRecording(offW, offH)
        try {
            rec.drawRect(0f, 0f, offW.toFloat(), offH.toFloat(), shaderPaint)
        } finally {
            renderNode.endRecording()
        }

        nativeCanvas.save()
        nativeCanvas.scale(dstW / offW.toFloat(), dstH / offH.toFloat())
        nativeCanvas.drawRenderNode(renderNode)
        nativeCanvas.restore()
        return true
    }

    fun releaseOffscreen() {
        renderNode.discardDisplayList()
        lastOffW = 0
        lastOffH = 0
    }

    companion object {
        private const val STARLIGHT_NEBULA_AGSL_SRC = """
            uniform float2 uRes;
            uniform float  uTime;
            uniform float4 uCloud0;
            uniform float4 uCloud1;
            uniform float4 uCloud2;
            uniform float2 uAudio;
            uniform float3 uBgTop;
            uniform float3 uBgBot;
            uniform float3 uCol0;
            uniform float3 uCol1;
            uniform float3 uCol2;
            uniform float3 uColBand;

            float hash21(float2 p) {
                float3 p3 = fract(float3(p.x, p.y, p.x) * 0.1031);
                p3 += dot(p3, float3(p3.y, p3.z, p3.x) + 33.33);
                return fract((p3.x + p3.y) * p3.z);
            }

            float ignDither(float2 p) {
                return fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715))));
            }

            float vnoise(float2 p) {
                float2 i = floor(p);
                float2 f = fract(p);
                float2 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
                return mix(
                    mix(hash21(i), hash21(i + float2(1.0, 0.0)), u.x),
                    mix(hash21(i + float2(0.0, 1.0)), hash21(i + float2(1.0, 1.0)), u.x),
                    u.y
                );
            }

            float fbm3(float2 p) {
                float2x2 m = float2x2(0.80, -0.60, 0.60, 0.80);
                float v = 0.54 * vnoise(p);
                p = m * p * 2.04 + float2(3.1, 7.4);
                v += 0.30 * vnoise(p);
                p = m * p * 2.05 + float2(8.7, 2.3);
                v += 0.16 * vnoise(p);
                return v;
            }

            half4 main(float2 fragCoord) {
                float2 safeRes = max(uRes, float2(1.0));
                float2 uv = fragCoord / safeRes;
                float minDim = min(safeRes.x, safeRes.y);
                float2 axisScale = mix(float2(1.0), safeRes / max(minDim, 1.0), 0.58);
                float2 p = (uv - 0.5) * axisScale;

                float t = uTime * 0.095;

                // 深空夜幕垂直基底（轻融暗空主/辅星云微光）
                half3 stage = mix(half3(uBgTop), half3(uBgBot), half(smoothstep(0.0, 1.0, uv.y)));

                // 斜向银河坐标系（约 -28° 倾角，兼顾竖屏与横屏宇宙纵深）
                float2 gal = float2(p.x * 0.883 - p.y * 0.469, p.x * 0.469 + p.y * 0.883);
                float warp1 = fbm3(gal * 2.15 + float2(t * 0.22, -t * 0.14));
                float warp2 = fbm3(gal * 3.85 + float2(warp1 * 1.45 - t * 0.16, t * 0.19));
                float dustLane = fbm3(gal * 4.40 + float2(-warp1 * 1.25 + 4.1, warp2 * 0.95 - t * 0.11));

                // 银河主光带包络 + 宇宙暗尘裂隙（逼真丝缕纵深，绝非单一椭圆斑）
                float bandCoord = gal.y + (warp1 - 0.5) * 0.28 + sin(gal.x * 2.2 + t * 0.25) * 0.05;
                float bandCoordSq = bandCoord * bandCoord;
                float bandEnv = exp(-bandCoordSq * 7.8);
                float filament = smoothstep(0.24, 0.82, warp2) * (0.58 + 0.42 * warp1);
                float darkRift = 1.0 - smoothstep(0.36, 0.72, dustLane) * exp(-bandCoordSq * 24.0) * 0.56;
                half audioLift = half(1.0 + uAudio.x * 0.28 + uAudio.y * 0.14);
                half galaxyMask = half(bandEnv * filament * darkRift) * audioLift;

                half3 galaxyTint = mix(half3(uColBand), half3(uCol0), half(smoothstep(-0.6, 0.6, gal.x)));
                stage += (half3(1.0) - stage) * galaxyTint * (galaxyMask * half(0.32));

                // 3 团无理频漫游封面取色丝缕星云（直接以平方距离 dot(dv, dv)/r^2 省去 3 次每像素 sqrt，数学 100% 等价）
                float2 c0 = (uCloud0.xy - 0.5) * axisScale;
                float2 c1 = (uCloud1.xy - 0.5) * axisScale;
                float2 c2 = (uCloud2.xy - 0.5) * axisScale;
                float2 cloudWarp = float2((warp1 - 0.5) * 0.22, (warp2 - 0.5) * 0.22);

                float2 dv0 = (p + cloudWarp) - c0;
                float2 dv1 = (p - cloudWarp * 0.85) - c1;
                float2 dv2 = (p + cloudWarp * 0.70) - c2;
                float r0 = max(0.26, uCloud0.z * 0.85);
                float r1 = max(0.26, uCloud1.z * 0.85);
                float r2 = max(0.24, uCloud2.z * 0.85);
                float d0Sq = dot(dv0, dv0) / (r0 * r0);
                float d1Sq = dot(dv1, dv1) / (r1 * r1);
                float d2Sq = dot(dv2, dv2) / (r2 * r2);

                half n0 = half(exp(-d0Sq * 2.35) * (0.48 + 0.52 * warp2) * uCloud0.w) * audioLift;
                half n1 = half(exp(-d1Sq * 2.35) * (0.48 + 0.52 * warp1) * uCloud1.w) * audioLift;
                half n2 = half(exp(-d2Sq * 2.50) * (0.45 + 0.55 * dustLane) * uCloud2.w) * audioLift;

                stage += (half3(1.0) - stage) * half3(uCol0) * (n0 * half(0.26));
                stage += (half3(1.0) - stage) * half3(uCol1) * (n1 * half(0.23));
                stage += (half3(1.0) - stage) * half3(uCol2) * (n2 * half(0.20));

                // 柔和深空边界暗角 + IGN 抗 OLED 暗部色带微粒
                half vig = half(smoothstep(1.52, 0.20, length(p)));
                stage *= mix(half(0.76), half(1.0), vig);

                half dither = half((ignDither(fragCoord) - 0.5) * (1.8 / 255.0));
                stage = clamp(stage + dither, half(0.0), half(1.0));
                return half4(stage, half(1.0));
            }
        """
    }
}

/**
 * 律动光晕着色器中点关键帧包（仅在互补色跨度 Δab > 0.16 时构建，0 位图分配）。
 */
private class RhythmShaderBundle(
    val bgLinearShader: LinearGradient,
    val backdropShaders: Array<RadialGradient>,
    val coreHaloShader: RadialGradient,
    val outerHaloShader: RadialGradient,
    val ringSweepShaders: Array<SweepGradient>,
    val orbitalSweepShader: SweepGradient
)

/**
 * 律动光晕单套专辑色板不可变渲染包（每切一首歌仅一次性构建，切歌期间通过双槽等功率交叉淡化实现 120fps 零阶梯溶色）。
 */
private class RhythmPaletteBank(
    val signature: Long,
    val shaders: RhythmShaderBundle,
    val sparkBitmaps: Array<Bitmap>,
    val sparkCompositeBitmaps: Array<Bitmap>,
    val sparkCoreColors: IntArray,
    val ringAccentColors: IntArray,
    val accentLabs: FloatArray,
    val sparkLabs: FloatArray,
    val rawLabs: FloatArray
)

/**
 * 暗夜星尘星云着色器中点关键帧包（仅在互补色跨度 Δab > 0.16 时构建，0 位图分配）。
 */
private class StarlightShaderBundle(
    val bgLinearShader: LinearGradient,
    val nebulaShaders: Array<RadialGradient>
)

/**
 * 暗夜星尘单套专辑色板不可变渲染包（每切一首歌仅一次性烘焙 1 组 32x32 亮星精灵，切歌期 0 重建）。
 */
private class StarlightNebulaPaletteBank(
    val signature: Long,
    val shaders: StarlightShaderBundle,
    val starHaloBitmaps: Array<Bitmap>,
    val starCompositeBitmaps: Array<Bitmap>,
    val starSpikeBitmaps: Array<Bitmap>,
    val starCoreColors: IntArray,
    val starLabs: FloatArray,
    val rawLabs: FloatArray
)

/**
 * 原生 Skia 单位渐变着色器、AGSL 渲染器与全四模式 Draw-Phase 双槽 OKLab 溶色池：
 * - 所有 4 种背景均支持 C0 连续连切快照烘焙（绝无 90ms 丢色或中段打断倒跳）；
 * - 每帧 Draw-Phase 严格 0 堆分配；
 * - 所有 `SCREEN` 混合模式均成对重置，杜绝污染后续绘制。
 */
private class AmbientShaderPool {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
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
    private val screenPorterDuff = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    private val tmpLab = FloatArray(3)

    // 预分配每帧溶色缓存槽（避免切歌 680ms 期循环内重复 OKLab 反算）
    val frameAccentMidColors = IntArray(3)
    val frameAccentOuterColors = IntArray(3)
    val frameSparkMidColors = IntArray(5)
    val frameSparkOuterColors = IntArray(5)
    val frameStarColors = IntArray(5)

    // ===== FLUID_AURORA 双槽 OKLab 状态（「2 主 1 辅」3 气团液态丝绸 AGSL + Canvas 降级 + 680ms 连续 OKLab 溶色） =====
    private val fluidCurRawLabs = FloatArray(18)
    private val fluidIncRawLabs = FloatArray(18)
    private val fluidMidRawLabs = FloatArray(18)
    private val fluidLiveLabs = FloatArray(18)
    private val fluidAgslRgb27 = FloatArray(27)
    private var fluidAgslRendererAny: Any? = null
    private var fluidInitialized: Boolean = false
    val isFluidInitialized: Boolean
        get() = fluidInitialized
    private var fluidHasIncoming: Boolean = false
    private var fluidHasMid: Boolean = false
    private var fluidCurrentSig: Long = Long.MIN_VALUE
    private var fluidTargetSig: Long = Long.MIN_VALUE
    private var fluidCanvasBanksDirty: Boolean = true
    var fluidCanvasCurBank: FluidAuroraCanvasBank? = null
        private set
    var fluidCanvasMidBank: FluidAuroraCanvasBank? = null
        private set
    var fluidCanvasIncBank: FluidAuroraCanvasBank? = null
        private set

    // ===== RHYTHM_HALO 双槽 + 可选 OKLab 中点包 =====
    var rhythmCurrentBank: RhythmPaletteBank? = null
        private set
    var rhythmMidBundle: RhythmShaderBundle? = null
        private set
    var rhythmIncomingBank: RhythmPaletteBank? = null
        private set

    // ===== STARLIGHT_NEBULA 双槽 + 可选 OKLab 中点包 + API 33+ 银河星云 AGSL =====
    var starlightCurrentBank: StarlightNebulaPaletteBank? = null
        private set
    var starlightMidBundle: StarlightShaderBundle? = null
        private set
    var starlightIncomingBank: StarlightNebulaPaletteBank? = null
        private set
    private val starlightLiveLabs = FloatArray(18)
    private val starlightAgslRgb18 = FloatArray(18)
    private var starlightAgslRendererAny: Any? = null

    // ===== COVER_BLUR 双槽暗幕位图状态 =====
    var coverBlurCurScrim: ImageBitmap? = null
        private set
    var coverBlurIncScrim: ImageBitmap? = null
        private set
    private val coverBlurCurMeshLabs = FloatArray(6)
    private val coverBlurIncMeshLabs = FloatArray(6)
    private var coverBlurCurDim: Float = 0.5f
    private var coverBlurIncDim: Float = 0.5f
    private var coverBlurCurShowLyric: Boolean = false
    private var coverBlurIncShowLyric: Boolean = false
    private var coverBlurCurLandscape: Boolean = false
    private var coverBlurCurKey: String = ""
    private var coverBlurTargetKey: String = ""

    fun enableScreenBlend(targetPaint: Paint, allowLegacyApi26: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Api29BlendHelper.setScreen(targetPaint)
        } else if (allowLegacyApi26) {
            targetPaint.xfermode = screenPorterDuff
        }
    }

    fun clearBlendMode(targetPaint: Paint) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Api29BlendHelper.clear(targetPaint)
        } else {
            targetPaint.xfermode = null
        }
    }

    fun hasAnyPendingIncoming(): Boolean =
        fluidHasIncoming || rhythmIncomingBank != null || starlightIncomingBank != null || coverBlurIncScrim != null

    fun commitAllIncomingBanks() {
        if (fluidHasIncoming) {
            fluidIncRawLabs.copyInto(fluidCurRawLabs)
            fluidCurrentSig = fluidTargetSig
            fluidHasIncoming = false
            fluidHasMid = false
            if (fluidCanvasIncBank != null) {
                fluidCanvasCurBank = fluidCanvasIncBank
                fluidCanvasIncBank = null
                fluidCanvasMidBank = null
            } else {
                fluidCanvasBanksDirty = true
            }
        }
        rhythmIncomingBank?.let { incoming ->
            rhythmCurrentBank = incoming
            rhythmIncomingBank = null
            rhythmMidBundle = null
        }
        starlightIncomingBank?.let { incoming ->
            starlightCurrentBank = incoming
            starlightIncomingBank = null
            starlightMidBundle = null
        }
        coverBlurIncScrim?.let { incoming ->
            coverBlurCurScrim = incoming
            coverBlurIncScrim = null
            coverBlurIncMeshLabs.copyInto(coverBlurCurMeshLabs)
            coverBlurCurDim = coverBlurIncDim
            coverBlurCurShowLyric = coverBlurIncShowLyric
            coverBlurCurKey = coverBlurTargetKey
        }
    }

    fun trimFluidOffscreenResources() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (fluidAgslRendererAny as? FluidSilkAgslRendererApi33)?.releaseOffscreen()
        }
    }

    fun trimStarlightOffscreenResources() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (starlightAgslRendererAny as? StarlightNebulaAgslRendererApi33)?.releaseOffscreen()
        }
    }

    fun release() {
        trimFluidOffscreenResources()
        trimStarlightOffscreenResources()
        fluidAgslRendererAny = null
        starlightAgslRendererAny = null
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

    private fun chromaLabDist(labA: FloatArray, offA: Int, labB: FloatArray, offB: Int): Float {
        val da = labB[offB + 1] - labA[offA + 1]
        val db = labB[offB + 2] - labA[offA + 2]
        return sqrt(da * da + db * db)
    }

    private fun packRawLabs6(
        meshPrimary: Color,
        meshSecondary: Color,
        meshTertiary: Color,
        accentPrimary: Color,
        accentSecondary: Color,
        accentTertiary: Color
    ): FloatArray {
        val out = FloatArray(18)
        argbToOklab(meshPrimary.toArgb(), out, 0)
        argbToOklab(meshSecondary.toArgb(), out, 3)
        argbToOklab(meshTertiary.toArgb(), out, 6)
        argbToOklab(accentPrimary.toArgb(), out, 9)
        argbToOklab(accentSecondary.toArgb(), out, 12)
        argbToOklab(accentTertiary.toArgb(), out, 15)
        return out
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

    /**
     * 预烘焙近景亮星精致「四芒十字星芒」精灵（48x48 ARGB_8888，每切歌仅构建 1 次共 ~46KB，绘制期 0 堆分配）：
     * 融合柔光晕、纤细渐隐四芒衍射尖刺、微弱 45° 副芒与高光晶核，打破单一圆点感。
     */
    private fun bakeFourPointStarSprites(colors: Array<Color>): Array<Bitmap> {
        val size = 48
        val c = size * 0.5f
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rayPath = Path()
        return Array(colors.size) { idx ->
            val baseColor = colors[idx]
            val brightCore = lerp(baseColor, Color.White, 0.58f)
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)

            // 1. 柔和星云光晕
            haloPaint.shader = RadialGradient(
                c, c, c * 0.72f,
                intArrayOf(
                    brightCore.copy(alpha = 0.44f).toArgb(),
                    baseColor.copy(alpha = 0.16f).toArgb(),
                    0x00000000
                ),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(c, c, c * 0.72f, haloPaint)

            // 2. 纤细四芒主衍射尖刺（水平 + 垂直对称梭形渐隐）
            val rayLen = c * 0.94f
            val rayHalfW = c * 0.082f
            rayPaint.shader = RadialGradient(
                c, c, rayLen,
                intArrayOf(
                    Color.White.copy(alpha = 0.95f).toArgb(),
                    brightCore.copy(alpha = 0.52f).toArgb(),
                    baseColor.copy(alpha = 0.10f).toArgb(),
                    0x00000000
                ),
                floatArrayOf(0f, 0.28f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            )
            rayPath.rewind()
            rayPath.moveTo(c - rayLen, c)
            rayPath.quadTo(c - rayHalfW, c - rayHalfW * 0.7f, c, c - rayHalfW)
            rayPath.quadTo(c + rayHalfW, c - rayHalfW * 0.7f, c + rayLen, c)
            rayPath.quadTo(c + rayHalfW, c + rayHalfW * 0.7f, c, c + rayHalfW)
            rayPath.quadTo(c - rayHalfW, c + rayHalfW * 0.7f, c - rayLen, c)
            rayPath.close()
            canvas.drawPath(rayPath, rayPaint)

            rayPath.rewind()
            rayPath.moveTo(c, c - rayLen)
            rayPath.quadTo(c + rayHalfW * 0.7f, c - rayHalfW, c + rayHalfW, c)
            rayPath.quadTo(c + rayHalfW * 0.7f, c + rayHalfW, c, c + rayLen)
            rayPath.quadTo(c - rayHalfW * 0.7f, c + rayHalfW, c - rayHalfW, c)
            rayPath.quadTo(c - rayHalfW * 0.7f, c - rayHalfW, c, c - rayLen)
            rayPath.close()
            canvas.drawPath(rayPath, rayPaint)

            // 3. 极轻 45° 副星芒提神
            val diagLen = c * 0.40f
            val diagW = c * 0.055f
            canvas.save()
            canvas.rotate(45f, c, c)
            rayPaint.alpha = 115
            rayPath.rewind()
            rayPath.moveTo(c - diagLen, c)
            rayPath.lineTo(c, c - diagW)
            rayPath.lineTo(c + diagLen, c)
            rayPath.lineTo(c, c + diagW)
            rayPath.close()
            canvas.drawPath(rayPath, rayPaint)
            rayPath.rewind()
            rayPath.moveTo(c, c - diagLen)
            rayPath.lineTo(c + diagW, c)
            rayPath.lineTo(c, c + diagLen)
            rayPath.lineTo(c - diagW, c)
            rayPath.close()
            canvas.drawPath(rayPath, rayPaint)
            rayPaint.alpha = 255
            canvas.restore()

            // 4. 晶莹亮核
            corePaint.color = brightCore.toArgb()
            canvas.drawCircle(c, c, c * 0.145f, corePaint)
            bmp
        }
    }

    // =========================================================================
    // 1. FLUID_AURORA 双槽 OKLab 引擎（AGSL 零重建 + Canvas 懒建 3-stop 丝带）
    // =========================================================================

    private fun writeFluidRawLabs(
        meshPrimary: Color,
        meshSecondary: Color,
        meshTertiary: Color,
        accentPrimary: Color,
        accentSecondary: Color,
        accentTertiary: Color,
        outLabs: FloatArray
    ) {
        argbToOklab(meshPrimary.toArgb(), outLabs, 0)
        argbToOklab(meshSecondary.toArgb(), outLabs, 3)
        argbToOklab(meshTertiary.toArgb(), outLabs, 6)
        argbToOklab(accentPrimary.toArgb(), outLabs, 9)
        argbToOklab(accentSecondary.toArgb(), outLabs, 12)
        argbToOklab(accentTertiary.toArgb(), outLabs, 15)
    }

    fun ensureFluidDualSlotPalette(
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
            meshPrimary, meshSecondary, meshTertiary, accentPrimary, accentSecondary, accentTertiary
        )
        if (!fluidInitialized || forceImmediateSwap) {
            writeFluidRawLabs(
                meshPrimary, meshSecondary, meshTertiary,
                accentPrimary, accentSecondary, accentTertiary,
                fluidCurRawLabs
            )
            fluidCurrentSig = sig
            fluidTargetSig = sig
            fluidInitialized = true
            fluidHasIncoming = false
            fluidHasMid = false
            fluidCanvasBanksDirty = true
            return false
        }
        val activeTargetSig = if (fluidHasIncoming) fluidTargetSig else fluidCurrentSig
        if (activeTargetSig == sig) return false

        // C0 连续打断保护：若上一轮溶色正在进行中，先将此刻肉眼所见的精确 OKLab 插值快照落为新起点
        if (fluidHasIncoming) {
            when {
                currentTransitionProgress >= 0.99f -> {
                    fluidIncRawLabs.copyInto(fluidCurRawLabs)
                    fluidCurrentSig = fluidTargetSig
                }
                currentTransitionProgress > 0.01f -> {
                    val liveU = smoothstepFloat(0f, 1f, currentTransitionProgress)
                    for (k in 0 until 18) {
                        fluidCurRawLabs[k] = fluidCurRawLabs[k] + (fluidIncRawLabs[k] - fluidCurRawLabs[k]) * liveU
                    }
                    fluidCurrentSig = Long.MIN_VALUE
                }
            }
        }

        writeFluidRawLabs(
            meshPrimary, meshSecondary, meshTertiary,
            accentPrimary, accentSecondary, accentTertiary,
            fluidIncRawLabs
        )
        fluidTargetSig = sig
        fluidHasIncoming = true

        val deltaAb = maxOf(
            chromaLabDist(fluidCurRawLabs, 9, fluidIncRawLabs, 9),
            chromaLabDist(fluidCurRawLabs, 12, fluidIncRawLabs, 12)
        )
        fluidHasMid = deltaAb > OKLAB_MID_BANK_THRESHOLD
        if (fluidHasMid) {
            for (k in 0 until 18) {
                fluidMidRawLabs[k] = (fluidCurRawLabs[k] + fluidIncRawLabs[k]) * 0.5f
            }
        }
        fluidCanvasBanksDirty = true
        return true
    }

    fun isFluidCrossfading(rawBlend: Float): Boolean =
        fluidHasIncoming && rawBlend > 0.001f && rawBlend < 0.999f

    private fun writeOklabToRgbFloat3(l: Float, a: Float, b: Float, out: FloatArray, offset: Int) {
        if (l.isNaN() || a.isNaN() || b.isNaN()) {
            out[offset] = 0f
            out[offset + 1] = 0f
            out[offset + 2] = 0f
            return
        }
        val l_ = l + 0.3963377774f * a + 0.2158037573f * b
        val m_ = l - 0.1055613458f * a - 0.0638541728f * b
        val s_ = l - 0.0894841775f * a - 1.2914855480f * b

        val lc = l_ * l_ * l_
        val mc = m_ * m_ * m_
        val sc = s_ * s_ * s_

        var linR = 4.0767416621f * lc - 3.3077115913f * mc + 0.2309699292f * sc
        var linG = -1.2684380046f * lc + 2.6097574011f * mc - 0.3413193965f * sc
        var linB = -0.0041960863f * lc - 0.7034186147f * mc + 1.7076147010f * sc

        if (linR < 0f || linG < 0f || linB < 0f || linR > 1f || linG > 1f || linB > 1f) {
            val y = (0.2126f * linR + 0.7152f * linG + 0.0722f * linB).coerceIn(0f, 1f)
            var scale = 1f
            if (linR < 0f) scale = if (y > 1e-6f) minOf(scale, y / (y - linR)) else 0f
            if (linG < 0f) scale = if (y > 1e-6f) minOf(scale, y / (y - linG)) else 0f
            if (linB < 0f) scale = if (y > 1e-6f) minOf(scale, y / (y - linB)) else 0f
            if (linR > 1f) scale = if (y < 1f - 1e-6f) minOf(scale, (1f - y) / (linR - y)) else 0f
            if (linG > 1f) scale = if (y < 1f - 1e-6f) minOf(scale, (1f - y) / (linG - y)) else 0f
            if (linB > 1f) scale = if (y < 1f - 1e-6f) minOf(scale, (1f - y) / (linB - y)) else 0f
            scale = scale.coerceIn(0f, 1f)
            linR = (y + (linR - y) * scale).coerceIn(0f, 1f)
            linG = (y + (linG - y) * scale).coerceIn(0f, 1f)
            linB = (y + (linB - y) * scale).coerceIn(0f, 1f)
        }
        out[offset] = linearToSrgbFast(linR)
        out[offset + 1] = linearToSrgbFast(linG)
        out[offset + 2] = linearToSrgbFast(linB)
    }

    /**
     * 零分配求解「2 主 1 辅」3 气团液态丝绸 9 组实时 OKLab 暗室校准颜色
     * （bgTop, bgBot, col0, col1, col2, col0Edge, col1Edge, col2Edge, colBridge），
     * 切歌或开关「智能取色」期间逐帧真 OKLab 连续过渡，零重建、零灰泥带。
     */
    private fun resolveFluidLiveRgb27(rawBlend: Float) {
        val u = if (fluidHasIncoming) smoothstepFloat(0f, 1f, rawBlend) else 0f
        if (u <= 0.0005f || !fluidHasIncoming) {
            fluidCurRawLabs.copyInto(fluidLiveLabs)
        } else if (u >= 0.9995f) {
            fluidIncRawLabs.copyInto(fluidLiveLabs)
        } else {
            for (k in 0 until 18) {
                fluidLiveLabs[k] = fluidCurRawLabs[k] + (fluidIncRawLabs[k] - fluidCurRawLabs[k]) * u
            }
        }

        val mpL = fluidLiveLabs[0]; val mpA = fluidLiveLabs[1]; val mpB = fluidLiveLabs[2]
        val msL = fluidLiveLabs[3]; val msA = fluidLiveLabs[4]; val msB = fluidLiveLabs[5]
        val mtL = fluidLiveLabs[6]; val mtA = fluidLiveLabs[7]; val mtB = fluidLiveLabs[8]
        val apL = fluidLiveLabs[9]; val apA = fluidLiveLabs[10]; val apB = fluidLiveLabs[11]
        val asL = fluidLiveLabs[12]; val asA = fluidLiveLabs[13]; val asB = fluidLiveLabs[14]
        val atL = fluidLiveLabs[15]; val atA = fluidLiveLabs[16]; val atB = fluidLiveLabs[17]

        // 1. 深邃暗空上下底色（轻融封面暗底与主/副色，保留剧场纵深并响应智能取色开关）
        val bgTopL = (0.145f + mpL * 0.16f).coerceIn(0.14f, 0.22f)
        val bgTopA = mpA * 0.42f + apA * 0.16f
        val bgTopB = mpB * 0.42f + apB * 0.16f - 0.014f
        writeOklabToRgbFloat3(bgTopL, bgTopA, bgTopB, fluidAgslRgb27, 0)

        val bgBotL = (0.125f + (msL * 0.65f + mtL * 0.35f) * 0.15f).coerceIn(0.12f, 0.20f)
        val bgBotA = (msA * 0.65f + mtA * 0.35f) * 0.40f + asA * 0.15f
        val bgBotB = (msB * 0.65f + mtB * 0.35f) * 0.40f + asB * 0.15f - 0.016f
        writeOklabToRgbFloat3(bgBotL, bgBotA, bgBotB, fluidAgslRgb27, 3)

        // 2. 三气团中心浓润色（主/副饱满核心 + 第三辅团略克制柔和，层次分明不抢镜）
        val c0L = apL.coerceIn(0.50f, 0.72f)
        val c0A = apA * 1.04f
        val c0B = apB * 1.04f
        writeOklabToRgbFloat3(c0L, c0A, c0B, fluidAgslRgb27, 6)

        val c1L = asL.coerceIn(0.49f, 0.71f)
        val c1A = asA * 1.04f
        val c1B = asB * 1.04f
        writeOklabToRgbFloat3(c1L, c1A, c1B, fluidAgslRgb27, 9)

        val c2L = atL.coerceIn(0.45f, 0.66f)
        val c2A = atA * 0.96f
        val c2B = atB * 0.96f
        writeOklabToRgbFloat3(c2L, c2A, c2B, fluidAgslRgb27, 12)

        // 3. 三气团外缘柔雾渐变色（中心鲜活 -> 外缘深邃丝绒气雾）
        val e0L = (c0L * 0.48f + mpL * 0.38f + c1L * 0.10f).coerceIn(0.28f, 0.46f)
        val e0A = c0A * 0.58f + mpA * 0.30f + c1A * 0.12f
        val e0B = c0B * 0.58f + mpB * 0.30f + c1B * 0.12f
        writeOklabToRgbFloat3(e0L, e0A, e0B, fluidAgslRgb27, 15)

        val e1L = (c1L * 0.48f + msL * 0.38f + c2L * 0.10f).coerceIn(0.27f, 0.45f)
        val e1A = c1A * 0.58f + msA * 0.30f + c2A * 0.12f
        val e1B = c1B * 0.58f + msB * 0.30f + c2B * 0.12f
        writeOklabToRgbFloat3(e1L, e1A, e1B, fluidAgslRgb27, 18)

        val e2L = (c2L * 0.46f + mtL * 0.40f + c0L * 0.10f).coerceIn(0.24f, 0.42f)
        val e2A = c2A * 0.54f + mtA * 0.34f + c0A * 0.12f
        val e2B = c2B * 0.54f + mtB * 0.34f + c0B * 0.12f
        writeOklabToRgbFloat3(e2L, e2A, e2B, fluidAgslRgb27, 21)

        // 4. 三体交融桥提亮色（OKLab 三色通透调和中点，消除互补色交融发灰）
        val brL = (c0L * 0.38f + c1L * 0.38f + c2L * 0.24f + 0.04f).coerceIn(0.54f, 0.74f)
        val brA = c0A * 0.38f + c1A * 0.38f + c2A * 0.24f
        val brB = c0B * 0.38f + c1B * 0.38f + c2B * 0.24f
        writeOklabToRgbFloat3(brL, brA, brB, fluidAgslRgb27, 24)
    }

    fun drawFluidSilkAgslIfSupported(
        nativeCanvas: android.graphics.Canvas,
        w: Float,
        h: Float,
        elapsedSec: Double,
        orbs: Array<AmbientFluidOrbSnapshot>,
        rawBlend: Float,
        audioBloom: Float,
        audioBass: Float,
        lowBudget: Boolean
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || orbs.size < 3) return false
        resolveFluidLiveRgb27(rawBlend)
        val renderer = (fluidAgslRendererAny as? FluidSilkAgslRendererApi33)
            ?: FluidSilkAgslRendererApi33().also { fluidAgslRendererAny = it }
        return renderer.draw(
            nativeCanvas = nativeCanvas,
            dstW = w,
            dstH = h,
            elapsedSec = elapsedSec,
            orb0 = orbs[0],
            orb1 = orbs[1],
            orb2 = orbs[2],
            rgb27 = fluidAgslRgb27,
            audioBloom = audioBloom,
            audioBass = audioBass,
            lowBudget = lowBudget
        )
    }

    private fun resolveStarlightLiveRgb18(rawBlend: Float): Boolean {
        val cur = starlightCurrentBank ?: return false
        val inc = starlightIncomingBank
        val u = if (inc != null) smoothstepFloat(0f, 1f, rawBlend) else 0f
        if (inc == null || u <= 0.0005f) {
            cur.rawLabs.copyInto(starlightLiveLabs)
        } else if (u >= 0.9995f) {
            inc.rawLabs.copyInto(starlightLiveLabs)
        } else {
            for (k in 0 until 18) {
                starlightLiveLabs[k] = cur.rawLabs[k] + (inc.rawLabs[k] - cur.rawLabs[k]) * u
            }
        }
        val mpL = starlightLiveLabs[0]; val mpA = starlightLiveLabs[1]; val mpB = starlightLiveLabs[2]
        val msA = starlightLiveLabs[4]; val msB = starlightLiveLabs[5]
        val mtL = starlightLiveLabs[6]; val mtA = starlightLiveLabs[7]; val mtB = starlightLiveLabs[8]
        val apL = starlightLiveLabs[9]; val apA = starlightLiveLabs[10]; val apB = starlightLiveLabs[11]
        val asL = starlightLiveLabs[12]; val asA = starlightLiveLabs[13]; val asB = starlightLiveLabs[14]
        val atL = starlightLiveLabs[15]; val atA = starlightLiveLabs[16]; val atB = starlightLiveLabs[17]

        // 深邃宇宙夜幕上下基底（保持深夜纯净感，轻融封面深色相）
        writeOklabToRgbFloat3((0.105f + mpL * 0.14f).coerceIn(0.10f, 0.17f), mpA * 0.42f, mpB * 0.42f - 0.015f, starlightAgslRgb18, 0)
        writeOklabToRgbFloat3((0.085f + mtL * 0.12f).coerceIn(0.08f, 0.15f), mtA * 0.36f, mtB * 0.36f - 0.016f, starlightAgslRgb18, 3)

        // 三团封面星云丝缕色
        writeOklabToRgbFloat3(apL.coerceIn(0.52f, 0.74f), apA * 1.02f, apB * 1.02f, starlightAgslRgb18, 6)
        writeOklabToRgbFloat3(asL.coerceIn(0.48f, 0.72f), asA * 1.00f, asB * 1.00f, starlightAgslRgb18, 9)
        writeOklabToRgbFloat3(atL.coerceIn(0.46f, 0.68f), atA * 0.96f, atB * 0.96f, starlightAgslRgb18, 12)

        // 银河尘雾光带基准色（冷银微光 + 封面主副调和中点，层次静谧高级）
        val bandL = (0.48f + (apL + asL) * 0.14f).coerceIn(0.54f, 0.72f)
        val bandA = (apA * 0.36f + asA * 0.32f + msA * 0.18f) * 0.76f
        val bandB = (apB * 0.36f + asB * 0.32f + msB * 0.18f) * 0.76f - 0.018f
        writeOklabToRgbFloat3(bandL, bandA, bandB, starlightAgslRgb18, 15)
        return true
    }

    fun drawStarlightNebulaAgslIfSupported(
        nativeCanvas: android.graphics.Canvas,
        w: Float,
        h: Float,
        elapsedSec: Double,
        clouds: Array<AmbientFluidOrbSnapshot>,
        rawBlend: Float,
        nebulaBloom: Float,
        highSparkle: Float,
        lowBudget: Boolean
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || clouds.size < 3) return false
        if (!resolveStarlightLiveRgb18(rawBlend)) return false
        val renderer = (starlightAgslRendererAny as? StarlightNebulaAgslRendererApi33)
            ?: StarlightNebulaAgslRendererApi33().also { starlightAgslRendererAny = it }
        return renderer.draw(
            nativeCanvas = nativeCanvas,
            dstW = w,
            dstH = h,
            elapsedSec = elapsedSec,
            cloud0 = clouds[0],
            cloud1 = clouds[1],
            cloud2 = clouds[2],
            rgb18 = starlightAgslRgb18,
            nebulaBloom = nebulaBloom,
            highSparkle = highSparkle,
            lowBudget = lowBudget
        )
    }

    private fun buildLegacyFluidCanvasBankFromRawLabs(rawLabs: FloatArray): FluidAuroraCanvasBank {
        val meshPrimary = Color(oklabToArgb(rawLabs[0], rawLabs[1], rawLabs[2], 255))
        val meshSecondary = Color(oklabToArgb(rawLabs[3], rawLabs[4], rawLabs[5], 255))
        val meshTertiary = Color(oklabToArgb(rawLabs[6], rawLabs[7], rawLabs[8], 255))
        val accentPrimary = Color(oklabToArgb(rawLabs[9].coerceIn(0.50f, 0.72f), rawLabs[10], rawLabs[11], 255))
        val accentSecondary = Color(oklabToArgb(rawLabs[12].coerceIn(0.49f, 0.71f), rawLabs[13], rawLabs[14], 255))
        val accentTertiary = Color(oklabToArgb(rawLabs[15].coerceIn(0.45f, 0.66f), rawLabs[16], rawLabs[17], 255))
        val bridgeMidColor = Color(
            oklabToArgb(
                (rawLabs[9] * 0.38f + rawLabs[12] * 0.38f + rawLabs[15] * 0.24f + 0.04f).coerceIn(0.54f, 0.74f),
                rawLabs[10] * 0.38f + rawLabs[13] * 0.38f + rawLabs[16] * 0.24f,
                rawLabs[11] * 0.38f + rawLabs[14] * 0.38f + rawLabs[17] * 0.24f,
                255
            )
        )

        fun blendOverAbyss(fg: Color, alpha: Float): Int {
            val inv = 1f - alpha
            val r = ((fg.red * alpha + (0x06 / 255f) * inv) * 255f + 0.5f).toInt().coerceIn(0, 255)
            val g = ((fg.green * alpha + (0x0A / 255f) * inv) * 255f + 0.5f).toInt().coerceIn(0, 255)
            val b = ((fg.blue * alpha + (0x14 / 255f) * inv) * 255f + 0.5f).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        val bgLinearShader = LinearGradient(
            0f, 0f, 0f, 1f,
            intArrayOf(
                0xFF060A14.toInt(),
                blendOverAbyss(meshPrimary, 0.62f),
                blendOverAbyss(meshSecondary, 0.56f),
                0xFF050811.toInt()
            ),
            floatArrayOf(0f, 1f / 3f, 2f / 3f, 1f),
            Shader.TileMode.CLAMP
        )
        // 「2 主 1 辅」3 气团（中心浓润、外缘柔雾扩散）+ 最近配对动态交融气桥
        val orbShaders = arrayOf(
            RadialGradient(
                0f, 0f, 1f,
                intArrayOf(
                    accentPrimary.copy(alpha = 0.62f).toArgb(),
                    accentPrimary.copy(alpha = 0.34f).toArgb(),
                    meshPrimary.copy(alpha = 0.16f).toArgb(),
                    0x00000000
                ),
                floatArrayOf(0f, 0.34f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            ),
            RadialGradient(
                0f, 0f, 1f,
                intArrayOf(
                    accentSecondary.copy(alpha = 0.60f).toArgb(),
                    accentSecondary.copy(alpha = 0.32f).toArgb(),
                    meshSecondary.copy(alpha = 0.15f).toArgb(),
                    0x00000000
                ),
                floatArrayOf(0f, 0.34f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            ),
            RadialGradient(
                0f, 0f, 1f,
                intArrayOf(
                    accentTertiary.copy(alpha = 0.48f).toArgb(),
                    accentTertiary.copy(alpha = 0.24f).toArgb(),
                    meshTertiary.copy(alpha = 0.13f).toArgb(),
                    0x00000000
                ),
                floatArrayOf(0f, 0.34f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            )
        )
        val bridgeShader = unitRadial(
            bridgeMidColor.copy(alpha = 0.42f),
            bridgeMidColor.copy(alpha = 0.15f)
        )
        return FluidAuroraCanvasBank(
            bgLinearShader = bgLinearShader,
            orbShaders = orbShaders,
            bridgeShader = bridgeShader
        )
    }

    fun ensureFluidCanvasBanksSynced() {
        if (!fluidCanvasBanksDirty && fluidCanvasCurBank != null) return
        fluidCanvasCurBank = buildLegacyFluidCanvasBankFromRawLabs(fluidCurRawLabs)
        if (fluidHasIncoming) {
            fluidCanvasIncBank = buildLegacyFluidCanvasBankFromRawLabs(fluidIncRawLabs)
            fluidCanvasMidBank = if (fluidHasMid) buildLegacyFluidCanvasBankFromRawLabs(fluidMidRawLabs) else null
        } else {
            fluidCanvasIncBank = null
            fluidCanvasMidBank = null
        }
        fluidCanvasBanksDirty = false
    }

    // =========================================================================
    // 2. RHYTHM_HALO 双槽 + OKLab 暗谷/高光校准 + 可选 midBank
    // =========================================================================

    private fun buildRhythmShaderBundle(
        meshPrimary: Color,
        meshSecondary: Color,
        meshTertiary: Color,
        accentPrimary: Color,
        accentSecondary: Color,
        accentTertiary: Color
    ): RhythmShaderBundle {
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
                luminousHighlight.copy(alpha = 0.42f).toArgb(),
                accentPrimary.copy(alpha = 0.30f).toArgb(),
                accentSecondary.copy(alpha = 0.14f).toArgb(),
                0x00000000
            ),
            floatArrayOf(0f, 0.34f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )
        val outerHaloShader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(
                accentPrimary.copy(alpha = 0.18f).toArgb(),
                accentSecondary.copy(alpha = 0.24f).toArgb(),
                accentTertiary.copy(alpha = 0.11f).toArgb(),
                0x00000000
            ),
            floatArrayOf(0f, 0.36f, 0.72f, 1f),
            Shader.TileMode.CLAMP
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

        return RhythmShaderBundle(
            bgLinearShader = bgLinearShader,
            backdropShaders = backdropShaders,
            coreHaloShader = coreHaloShader,
            outerHaloShader = outerHaloShader,
            ringSweepShaders = ringSweepShaders,
            orbitalSweepShader = orbitalSweepShader
        )
    }

    private val staticRhythmHaloTail: Array<Bitmap> by lazy {
        bakeGlowSprites(arrayOf(Color(0xFFFFF5DC), Color.White), haloAlpha = 0.42f)
    }
    private val staticRhythmCompositeTail: Array<Bitmap> by lazy {
        bakeGlowSprites(arrayOf(Color(0xFFFFF5DC), Color.White), haloAlpha = 0.42f, coreDotRadiusRatio = 0.29f)
    }
    private val staticStarHaloTail: Array<Bitmap> by lazy {
        bakeGlowSprites(arrayOf(Color(0xFFFFF4D6), Color.White), haloAlpha = 0.34f)
    }
    private val staticStarCompositeTail: Array<Bitmap> by lazy {
        bakeGlowSprites(arrayOf(Color(0xFFFFF4D6), Color.White), haloAlpha = 0.36f, coreDotRadiusRatio = 0.31f)
    }
    private val staticStarSpikeTail: Array<Bitmap> by lazy {
        bakeFourPointStarSprites(arrayOf(Color(0xFFFFF4D6), Color.White))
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
        val shaders = buildRhythmShaderBundle(
            meshPrimary, meshSecondary, meshTertiary,
            accentPrimary, accentSecondary, accentTertiary
        )
        val warmSpark = Color(0xFFFFF5DC)
        val dynamicColors = arrayOf(accentPrimary, accentSecondary, accentTertiary)
        val sparkColors = arrayOf(accentPrimary, accentSecondary, accentTertiary, warmSpark, Color.White)
        val dynSpark = bakeGlowSprites(dynamicColors, haloAlpha = 0.42f)
        val dynComposite = bakeGlowSprites(dynamicColors, haloAlpha = 0.42f, coreDotRadiusRatio = 0.29f)
        val tailHalo = staticRhythmHaloTail
        val tailComposite = staticRhythmCompositeTail
        val sparkBitmaps = arrayOf(dynSpark[0], dynSpark[1], dynSpark[2], tailHalo[0], tailHalo[1])
        val sparkCompositeBitmaps = arrayOf(dynComposite[0], dynComposite[1], dynComposite[2], tailComposite[0], tailComposite[1])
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
        val rawLabs = packRawLabs6(
            meshPrimary, meshSecondary, meshTertiary,
            accentPrimary, accentSecondary, accentTertiary
        )

        return RhythmPaletteBank(
            signature = sig,
            shaders = shaders,
            sparkBitmaps = sparkBitmaps,
            sparkCompositeBitmaps = sparkCompositeBitmaps,
            sparkCoreColors = sparkCoreColors,
            ringAccentColors = ringAccentColors,
            accentLabs = accentLabs,
            sparkLabs = sparkLabs,
            rawLabs = rawLabs
        )
    }

    /**
     * 后台线程预烘焙律动光晕色板与星点精灵，彻底消除连切歌曲期间主线程同步 Raster 引起的 120Hz 掉帧；
     * 若切歌期间被新歌协程打断则自动丢弃，仅在主线程原子发布。
     */
    suspend fun ensureRhythmDualSlotPaletteAsync(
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
            meshPrimary, meshSecondary, meshTertiary, accentPrimary, accentSecondary, accentTertiary
        )
        val cur = rhythmCurrentBank
        val prevIncoming = rhythmIncomingBank
        if (cur != null && !forceImmediateSwap) {
            val activeTargetSig = prevIncoming?.signature ?: cur.signature
            if (activeTargetSig == sig) return false
        }
        val prepared = withContext(Dispatchers.Default) {
            if (cur == null || forceImmediateSwap) {
                Triple(
                    buildRhythmPaletteBank(sig, meshPrimary, meshSecondary, meshTertiary, accentPrimary, accentSecondary, accentTertiary),
                    null as RhythmPaletteBank?,
                    null as RhythmShaderBundle?
                )
            } else {
                val nextCurrent: RhythmPaletteBank = if (prevIncoming != null) {
                    when {
                        currentTransitionProgress >= 0.99f -> prevIncoming
                        currentTransitionProgress > 0.01f -> {
                            val liveU = smoothstepFloat(0f, 1f, currentTransitionProgress)
                            val snapMp = Color(lerpOklabToArgb(cur.rawLabs, 0, prevIncoming.rawLabs, 0, liveU))
                            val snapMs = Color(lerpOklabToArgb(cur.rawLabs, 3, prevIncoming.rawLabs, 3, liveU))
                            val snapMt = Color(lerpOklabToArgb(cur.rawLabs, 6, prevIncoming.rawLabs, 6, liveU))
                            val snapAp = Color(lerpOklabToArgb(cur.rawLabs, 9, prevIncoming.rawLabs, 9, liveU))
                            val snapAs = Color(lerpOklabToArgb(cur.rawLabs, 12, prevIncoming.rawLabs, 12, liveU))
                            val snapAt = Color(lerpOklabToArgb(cur.rawLabs, 15, prevIncoming.rawLabs, 15, liveU))
                            buildRhythmPaletteBank(Long.MIN_VALUE, snapMp, snapMs, snapMt, snapAp, snapAs, snapAt)
                        }
                        else -> cur
                    }
                } else {
                    cur
                }
                val incoming = buildRhythmPaletteBank(
                    sig, meshPrimary, meshSecondary, meshTertiary, accentPrimary, accentSecondary, accentTertiary
                )
                val deltaAb = maxOf(
                    chromaLabDist(nextCurrent.rawLabs, 9, incoming.rawLabs, 9),
                    chromaLabDist(nextCurrent.rawLabs, 12, incoming.rawLabs, 12)
                )
                val midBundle = if (deltaAb > OKLAB_MID_BANK_THRESHOLD) {
                    buildRhythmShaderBundle(
                        meshPrimary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 0, incoming.rawLabs, 0, 0.5f)),
                        meshSecondary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 3, incoming.rawLabs, 3, 0.5f)),
                        meshTertiary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 6, incoming.rawLabs, 6, 0.5f)),
                        accentPrimary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 9, incoming.rawLabs, 9, 0.5f)),
                        accentSecondary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 12, incoming.rawLabs, 12, 0.5f)),
                        accentTertiary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 15, incoming.rawLabs, 15, 0.5f))
                    )
                } else {
                    null
                }
                Triple(nextCurrent, incoming, midBundle)
            }
        }
        rhythmCurrentBank = prepared.first
        rhythmIncomingBank = prepared.second
        rhythmMidBundle = prepared.third
        return prepared.second != null
    }

    /**
     * 律动光晕双槽色板更新（已移除 90ms 丢色节流 + 中段打断 C0 连续 OKLab 快照 + 互补色 OKLab midBundle）。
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
            meshPrimary, meshSecondary, meshTertiary, accentPrimary, accentSecondary, accentTertiary
        )
        val cur = rhythmCurrentBank
        if (cur == null || forceImmediateSwap) {
            rhythmCurrentBank = buildRhythmPaletteBank(
                sig, meshPrimary, meshSecondary, meshTertiary, accentPrimary, accentSecondary, accentTertiary
            )
            rhythmIncomingBank = null
            rhythmMidBundle = null
            return false
        }
        val activeTargetSig = rhythmIncomingBank?.signature ?: cur.signature
        if (activeTargetSig == sig) return false

        // C0 连续快照：连切中段打断时精确计算当前肉眼所见 OKLab 6 色作为新起点，绝不倒跳或前跳
        val prevIncoming = rhythmIncomingBank
        val nextCurrent: RhythmPaletteBank = if (prevIncoming != null) {
            when {
                currentTransitionProgress >= 0.99f -> prevIncoming
                currentTransitionProgress > 0.01f -> {
                    val liveU = smoothstepFloat(0f, 1f, currentTransitionProgress)
                    val snapMp = Color(lerpOklabToArgb(cur.rawLabs, 0, prevIncoming.rawLabs, 0, liveU))
                    val snapMs = Color(lerpOklabToArgb(cur.rawLabs, 3, prevIncoming.rawLabs, 3, liveU))
                    val snapMt = Color(lerpOklabToArgb(cur.rawLabs, 6, prevIncoming.rawLabs, 6, liveU))
                    val snapAp = Color(lerpOklabToArgb(cur.rawLabs, 9, prevIncoming.rawLabs, 9, liveU))
                    val snapAs = Color(lerpOklabToArgb(cur.rawLabs, 12, prevIncoming.rawLabs, 12, liveU))
                    val snapAt = Color(lerpOklabToArgb(cur.rawLabs, 15, prevIncoming.rawLabs, 15, liveU))
                    buildRhythmPaletteBank(
                        Long.MIN_VALUE, snapMp, snapMs, snapMt, snapAp, snapAs, snapAt
                    )
                }
                else -> cur
            }
        } else {
            cur
        }

        val incoming = buildRhythmPaletteBank(
            sig, meshPrimary, meshSecondary, meshTertiary, accentPrimary, accentSecondary, accentTertiary
        )
        val deltaAb = maxOf(
            chromaLabDist(nextCurrent.rawLabs, 9, incoming.rawLabs, 9),
            chromaLabDist(nextCurrent.rawLabs, 12, incoming.rawLabs, 12)
        )
        rhythmCurrentBank = nextCurrent
        rhythmIncomingBank = incoming
        rhythmMidBundle = if (deltaAb > OKLAB_MID_BANK_THRESHOLD) {
            buildRhythmShaderBundle(
                meshPrimary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 0, incoming.rawLabs, 0, 0.5f)),
                meshSecondary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 3, incoming.rawLabs, 3, 0.5f)),
                meshTertiary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 6, incoming.rawLabs, 6, 0.5f)),
                accentPrimary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 9, incoming.rawLabs, 9, 0.5f)),
                accentSecondary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 12, incoming.rawLabs, 12, 0.5f)),
                accentTertiary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 15, incoming.rawLabs, 15, 0.5f))
            )
        } else {
            null
        }
        return true
    }

    // =========================================================================
    // 3. STARLIGHT_NEBULA 全 Draw-Phase 双槽 OKLab 引擎（每切歌仅 1 次星尘贴图烘焙）
    // =========================================================================

    private fun buildStarlightShaderBundle(
        meshPrimary: Color,
        meshSecondary: Color,
        meshTertiary: Color,
        accentPrimary: Color,
        accentSecondary: Color,
        accentTertiary: Color
    ): StarlightShaderBundle {
        fun blendOverStarAbyss(fg: Color, alpha: Float): Int {
            val inv = 1f - alpha
            val r = ((fg.red * alpha + (0x04 / 255f) * inv) * 255f + 0.5f).toInt().coerceIn(0, 255)
            val g = ((fg.green * alpha + (0x07 / 255f) * inv) * 255f + 0.5f).toInt().coerceIn(0, 255)
            val b = ((fg.blue * alpha + (0x11 / 255f) * inv) * 255f + 0.5f).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        val bgLinearShader = LinearGradient(
            0f, 0f, 0f, 1f,
            intArrayOf(
                0xFF040711.toInt(),
                blendOverStarAbyss(meshPrimary, 0.80f),
                blendOverStarAbyss(meshTertiary, 0.68f),
                0xFF03050B.toInt()
            ),
            floatArrayOf(0f, 1f / 3f, 2f / 3f, 1f),
            Shader.TileMode.CLAMP
        )
        val nebulaShaders = arrayOf(
            unitRadial(accentPrimary.copy(alpha = 0.26f), meshPrimary.copy(alpha = 0.16f)),
            unitRadial(accentSecondary.copy(alpha = 0.21f), meshSecondary.copy(alpha = 0.14f)),
            unitRadial(accentTertiary.copy(alpha = 0.19f), meshTertiary.copy(alpha = 0.10f))
        )
        return StarlightShaderBundle(
            bgLinearShader = bgLinearShader,
            nebulaShaders = nebulaShaders
        )
    }

    private fun buildStarlightPaletteBank(
        sig: Long,
        meshPrimary: Color,
        meshSecondary: Color,
        meshTertiary: Color,
        accentPrimary: Color,
        accentSecondary: Color,
        accentTertiary: Color
    ): StarlightNebulaPaletteBank {
        val shaders = buildStarlightShaderBundle(
            meshPrimary, meshSecondary, meshTertiary,
            accentPrimary, accentSecondary, accentTertiary
        )
        val warmStar = Color(0xFFFFF4D6)
        val dynamicColors = arrayOf(accentPrimary, accentSecondary, accentTertiary)
        val starColors = arrayOf(accentPrimary, accentSecondary, accentTertiary, warmStar, Color.White)
        val dynHalo = bakeGlowSprites(dynamicColors, haloAlpha = 0.34f)
        val dynComposite = bakeGlowSprites(dynamicColors, haloAlpha = 0.36f, coreDotRadiusRatio = 0.31f)
        val dynSpike = bakeFourPointStarSprites(dynamicColors)
        val tailHalo = staticStarHaloTail
        val tailComposite = staticStarCompositeTail
        val tailSpike = staticStarSpikeTail
        val starHaloBitmaps = arrayOf(dynHalo[0], dynHalo[1], dynHalo[2], tailHalo[0], tailHalo[1])
        val starCompositeBitmaps = arrayOf(dynComposite[0], dynComposite[1], dynComposite[2], tailComposite[0], tailComposite[1])
        val starSpikeBitmaps = arrayOf(dynSpike[0], dynSpike[1], dynSpike[2], tailSpike[0], tailSpike[1])
        val starCoreColors = IntArray(5) { i -> starColors[i].toArgb() }
        val starLabs = FloatArray(15)
        for (i in 0 until 5) {
            argbToOklab(starCoreColors[i], starLabs, i * 3)
        }
        val rawLabs = packRawLabs6(
            meshPrimary, meshSecondary, meshTertiary,
            accentPrimary, accentSecondary, accentTertiary
        )
        return StarlightNebulaPaletteBank(
            signature = sig,
            shaders = shaders,
            starHaloBitmaps = starHaloBitmaps,
            starCompositeBitmaps = starCompositeBitmaps,
            starSpikeBitmaps = starSpikeBitmaps,
            starCoreColors = starCoreColors,
            starLabs = starLabs,
            rawLabs = rawLabs
        )
    }

    /**
     * 后台线程预烘焙星尘色板与四芒星芒精灵（复用常量暖白/纯白精灵 -40% 位图分配，且零阻塞主线程 120Hz 切歌动效）。
     */
    suspend fun ensureStarlightDualSlotPaletteAsync(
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
            meshPrimary, meshSecondary, meshTertiary, accentPrimary, accentSecondary, accentTertiary
        )
        val cur = starlightCurrentBank
        val prevIncoming = starlightIncomingBank
        if (cur != null && !forceImmediateSwap) {
            val activeTargetSig = prevIncoming?.signature ?: cur.signature
            if (activeTargetSig == sig) return false
        }
        val prepared = withContext(Dispatchers.Default) {
            if (cur == null || forceImmediateSwap) {
                Triple(
                    buildStarlightPaletteBank(sig, meshPrimary, meshSecondary, meshTertiary, accentPrimary, accentSecondary, accentTertiary),
                    null as StarlightNebulaPaletteBank?,
                    null as StarlightShaderBundle?
                )
            } else {
                val nextCurrent: StarlightNebulaPaletteBank = if (prevIncoming != null) {
                    when {
                        currentTransitionProgress >= 0.99f -> prevIncoming
                        currentTransitionProgress > 0.01f -> {
                            val liveU = smoothstepFloat(0f, 1f, currentTransitionProgress)
                            val snapMp = Color(lerpOklabToArgb(cur.rawLabs, 0, prevIncoming.rawLabs, 0, liveU))
                            val snapMs = Color(lerpOklabToArgb(cur.rawLabs, 3, prevIncoming.rawLabs, 3, liveU))
                            val snapMt = Color(lerpOklabToArgb(cur.rawLabs, 6, prevIncoming.rawLabs, 6, liveU))
                            val snapAp = Color(lerpOklabToArgb(cur.rawLabs, 9, prevIncoming.rawLabs, 9, liveU))
                            val snapAs = Color(lerpOklabToArgb(cur.rawLabs, 12, prevIncoming.rawLabs, 12, liveU))
                            val snapAt = Color(lerpOklabToArgb(cur.rawLabs, 15, prevIncoming.rawLabs, 15, liveU))
                            buildStarlightPaletteBank(Long.MIN_VALUE, snapMp, snapMs, snapMt, snapAp, snapAs, snapAt)
                        }
                        else -> cur
                    }
                } else {
                    cur
                }
                val incoming = buildStarlightPaletteBank(
                    sig, meshPrimary, meshSecondary, meshTertiary, accentPrimary, accentSecondary, accentTertiary
                )
                val deltaAb = maxOf(
                    chromaLabDist(nextCurrent.rawLabs, 9, incoming.rawLabs, 9),
                    chromaLabDist(nextCurrent.rawLabs, 12, incoming.rawLabs, 12)
                )
                val midBundle = if (deltaAb > OKLAB_MID_BANK_THRESHOLD) {
                    buildStarlightShaderBundle(
                        meshPrimary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 0, incoming.rawLabs, 0, 0.5f)),
                        meshSecondary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 3, incoming.rawLabs, 3, 0.5f)),
                        meshTertiary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 6, incoming.rawLabs, 6, 0.5f)),
                        accentPrimary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 9, incoming.rawLabs, 9, 0.5f)),
                        accentSecondary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 12, incoming.rawLabs, 12, 0.5f)),
                        accentTertiary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 15, incoming.rawLabs, 15, 0.5f))
                    )
                } else {
                    null
                }
                Triple(nextCurrent, incoming, midBundle)
            }
        }
        starlightCurrentBank = prepared.first
        starlightIncomingBank = prepared.second
        starlightMidBundle = prepared.third
        return prepared.second != null
    }

    fun ensureStarlightDualSlotPalette(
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
            meshPrimary, meshSecondary, meshTertiary, accentPrimary, accentSecondary, accentTertiary
        )
        val cur = starlightCurrentBank
        if (cur == null || forceImmediateSwap) {
            starlightCurrentBank = buildStarlightPaletteBank(
                sig, meshPrimary, meshSecondary, meshTertiary, accentPrimary, accentSecondary, accentTertiary
            )
            starlightIncomingBank = null
            starlightMidBundle = null
            return false
        }
        val activeTargetSig = starlightIncomingBank?.signature ?: cur.signature
        if (activeTargetSig == sig) return false

        val prevIncoming = starlightIncomingBank
        val nextCurrent: StarlightNebulaPaletteBank = if (prevIncoming != null) {
            when {
                currentTransitionProgress >= 0.99f -> prevIncoming
                currentTransitionProgress > 0.01f -> {
                    val liveU = smoothstepFloat(0f, 1f, currentTransitionProgress)
                    val snapMp = Color(lerpOklabToArgb(cur.rawLabs, 0, prevIncoming.rawLabs, 0, liveU))
                    val snapMs = Color(lerpOklabToArgb(cur.rawLabs, 3, prevIncoming.rawLabs, 3, liveU))
                    val snapMt = Color(lerpOklabToArgb(cur.rawLabs, 6, prevIncoming.rawLabs, 6, liveU))
                    val snapAp = Color(lerpOklabToArgb(cur.rawLabs, 9, prevIncoming.rawLabs, 9, liveU))
                    val snapAs = Color(lerpOklabToArgb(cur.rawLabs, 12, prevIncoming.rawLabs, 12, liveU))
                    val snapAt = Color(lerpOklabToArgb(cur.rawLabs, 15, prevIncoming.rawLabs, 15, liveU))
                    buildStarlightPaletteBank(
                        Long.MIN_VALUE, snapMp, snapMs, snapMt, snapAp, snapAs, snapAt
                    )
                }
                else -> cur
            }
        } else {
            cur
        }

        val incoming = buildStarlightPaletteBank(
            sig, meshPrimary, meshSecondary, meshTertiary, accentPrimary, accentSecondary, accentTertiary
        )
        val deltaAb = maxOf(
            chromaLabDist(nextCurrent.rawLabs, 9, incoming.rawLabs, 9),
            chromaLabDist(nextCurrent.rawLabs, 12, incoming.rawLabs, 12)
        )
        starlightCurrentBank = nextCurrent
        starlightIncomingBank = incoming
        starlightMidBundle = if (deltaAb > OKLAB_MID_BANK_THRESHOLD) {
            buildStarlightShaderBundle(
                meshPrimary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 0, incoming.rawLabs, 0, 0.5f)),
                meshSecondary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 3, incoming.rawLabs, 3, 0.5f)),
                meshTertiary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 6, incoming.rawLabs, 6, 0.5f)),
                accentPrimary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 9, incoming.rawLabs, 9, 0.5f)),
                accentSecondary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 12, incoming.rawLabs, 12, 0.5f)),
                accentTertiary = Color(lerpOklabToArgb(nextCurrent.rawLabs, 15, incoming.rawLabs, 15, 0.5f))
            )
        } else {
            null
        }
        return true
    }

    // =========================================================================
    // 4. COVER_BLUR 双槽暗幕位图交叉淡化（每切歌最多 1 次烘焙，完成后 0 FPS）
    // =========================================================================

    private fun buildCoverBlurKey(
        meshPrimaryArgb: Int,
        meshSecondaryArgb: Int,
        showLyricView: Boolean,
        dimAlpha: Float,
        isLandscape: Boolean
    ): String {
        val pQ = meshPrimaryArgb and 0xFFF8F8F8.toInt()
        val sQ = meshSecondaryArgb and 0xFFF8F8F8.toInt()
        val dimQ = (dimAlpha * 50f).roundToInt()
        return "$pQ|$sQ|$showLyricView|$dimQ|$isLandscape"
    }

    fun ensureCoverBlurDualSlotScrim(
        meshPrimary: Color,
        meshSecondary: Color,
        showLyricView: Boolean,
        dimAlpha: Float,
        isLandscape: Boolean,
        currentTransitionProgress: Float,
        forceImmediateSwap: Boolean = false
    ): Boolean {
        val pArgb = meshPrimary.toArgb()
        val sArgb = meshSecondary.toArgb()
        val key = buildCoverBlurKey(pArgb, sArgb, showLyricView, dimAlpha, isLandscape)

        val cur = coverBlurCurScrim
        if (cur == null || forceImmediateSwap || coverBlurCurLandscape != isLandscape) {
            coverBlurCurScrim = getOrBakeCoverBlurScrim(pArgb, sArgb, showLyricView, dimAlpha, isLandscape)
            coverBlurIncScrim = null
            argbToOklab(pArgb, coverBlurCurMeshLabs, 0)
            argbToOklab(sArgb, coverBlurCurMeshLabs, 3)
            coverBlurCurDim = dimAlpha
            coverBlurCurShowLyric = showLyricView
            coverBlurCurLandscape = isLandscape
            coverBlurCurKey = key
            coverBlurTargetKey = key
            return false
        }

        val activeTargetKey = if (coverBlurIncScrim != null) coverBlurTargetKey else coverBlurCurKey
        if (activeTargetKey == key) return false

        // 连切 C0 连续快照
        val prevInc = coverBlurIncScrim
        if (prevInc != null) {
            when {
                currentTransitionProgress >= 0.99f -> {
                    coverBlurCurScrim = prevInc
                    coverBlurIncMeshLabs.copyInto(coverBlurCurMeshLabs)
                    coverBlurCurDim = coverBlurIncDim
                    coverBlurCurShowLyric = coverBlurIncShowLyric
                    coverBlurCurKey = coverBlurTargetKey
                }
                currentTransitionProgress > 0.01f -> {
                    val liveU = smoothstepFloat(0f, 1f, currentTransitionProgress)
                    val snapP = lerpOklabToArgb(coverBlurCurMeshLabs, 0, coverBlurIncMeshLabs, 0, liveU)
                    val snapS = lerpOklabToArgb(coverBlurCurMeshLabs, 3, coverBlurIncMeshLabs, 3, liveU)
                    val snapDim = coverBlurCurDim + (coverBlurIncDim - coverBlurCurDim) * liveU
                    val snapShowLyric = if (liveU >= 0.5f) coverBlurIncShowLyric else coverBlurCurShowLyric
                    coverBlurCurScrim = getOrBakeCoverBlurScrim(snapP, snapS, snapShowLyric, snapDim, isLandscape)
                    argbToOklab(snapP, coverBlurCurMeshLabs, 0)
                    argbToOklab(snapS, coverBlurCurMeshLabs, 3)
                    coverBlurCurDim = snapDim
                    coverBlurCurShowLyric = snapShowLyric
                    coverBlurCurKey = ""
                }
            }
        }

        coverBlurIncScrim = getOrBakeCoverBlurScrim(pArgb, sArgb, showLyricView, dimAlpha, isLandscape)
        argbToOklab(pArgb, coverBlurIncMeshLabs, 0)
        argbToOklab(sArgb, coverBlurIncMeshLabs, 3)
        coverBlurIncDim = dimAlpha
        coverBlurIncShowLyric = showLyricView
        coverBlurTargetKey = key
        return true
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
        if (alphaScale <= 0.004f) return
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
 * 重构版多模式沉浸式动态背景组件（全四模式 Draw-Phase 零重组双槽 OKLab 溶色 + 零 FBO 硬件 Scissor 裁剪 + API 33+ 单 Pass AGSL 丝绸极光）：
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
    val reducedMotionEnabled = LocalReducedMotionEnabled.current

    val effectiveRenderActive = renderActive && isScreenVisible && enableAnimatedEffect
    val paletteTransitionDurationSec = if (reducedMotionEnabled) {
        AmbientBackgroundSimulation.REDUCED_MOTION_CROSSFADE_DURATION_SEC
    } else {
        AmbientBackgroundSimulation.PALETTE_CROSSFADE_DURATION_SEC
    }

    // 仿真状态与原生着色器池持久常驻，切歌或暂停恢复均平滑衔接不重置
    val simulation = remember { AmbientBackgroundSimulation() }
    val shaderPool = remember { AmbientShaderPool() }
    DisposableEffect(Unit) {
        onDispose {
            shaderPool.release()
        }
    }

    // 仅在 Canvas Draw-Phase 读取的帧版本号，确保 120 FPS 渲染期间 0 次 Recomposition
    var frameRevision by remember { mutableLongStateOf(0L) }
    val paletteSettleRevisionState = remember { mutableLongStateOf(0L) }
    var paletteWakeRevision by remember { mutableLongStateOf(0L) }
    var lastAppliedStyle by remember { mutableStateOf<PlayerBackgroundStyle?>(null) }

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

    val latestShowLyric by rememberUpdatedState(showLyricView)
    val latestDimAlpha by rememberUpdatedState(dimAlpha)
    val latestCoverLandscapeRef = remember { booleanArrayOf(false) }

    // 全四模式统一 Draw-Phase 双槽 OKLab 溶色触发器（零 90ms/120ms 丢色、C0 连续打断快照、静态模式直落）
    LaunchedEffect(backgroundStyle, targetPaletteSig, enableAnimatedEffect) {
        val styleSwitched = lastAppliedStyle != null && lastAppliedStyle != backgroundStyle
        lastAppliedStyle = backgroundStyle
        if (backgroundStyle != PlayerBackgroundStyle.FLUID_AURORA) {
            shaderPool.trimFluidOffscreenResources()
        }
        if (backgroundStyle != PlayerBackgroundStyle.STARLIGHT_NEBULA) {
            shaderPool.trimStarlightOffscreenResources()
        }
        val forceImmediate = !enableAnimatedEffect || styleSwitched

        val started = when (backgroundStyle) {
            PlayerBackgroundStyle.FLUID_AURORA -> shaderPool.ensureFluidDualSlotPalette(
                meshPrimary = meshColorPrimary,
                meshSecondary = meshColorSecondary,
                meshTertiary = meshColorTertiary,
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                accentTertiary = accentTertiary,
                currentTransitionProgress = simulation.paletteTransitionProgress,
                forceImmediateSwap = forceImmediate
            )
            PlayerBackgroundStyle.RHYTHM_HALO -> shaderPool.ensureRhythmDualSlotPaletteAsync(
                meshPrimary = meshColorPrimary,
                meshSecondary = meshColorSecondary,
                meshTertiary = meshColorTertiary,
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                accentTertiary = accentTertiary,
                currentTransitionProgress = simulation.paletteTransitionProgress,
                forceImmediateSwap = forceImmediate
            )
            PlayerBackgroundStyle.STARLIGHT_NEBULA -> shaderPool.ensureStarlightDualSlotPaletteAsync(
                meshPrimary = meshColorPrimary,
                meshSecondary = meshColorSecondary,
                meshTertiary = meshColorTertiary,
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                accentTertiary = accentTertiary,
                currentTransitionProgress = simulation.paletteTransitionProgress,
                forceImmediateSwap = forceImmediate
            )
            PlayerBackgroundStyle.COVER_BLUR -> shaderPool.ensureCoverBlurDualSlotScrim(
                meshPrimary = meshColorPrimary,
                meshSecondary = meshColorSecondary,
                showLyricView = latestShowLyric,
                dimAlpha = latestDimAlpha,
                isLandscape = latestCoverLandscapeRef[0],
                currentTransitionProgress = simulation.paletteTransitionProgress,
                forceImmediateSwap = forceImmediate
            )
        }
        if (started && enableAnimatedEffect) {
            simulation.startPaletteTransition()
            paletteWakeRevision++
        } else if (forceImmediate) {
            simulation.finishPaletteTransitionImmediate()
        }
        paletteSettleRevisionState.longValue++
    }

    // COVER_BLUR 专属歌词页/暗度切换平滑暗幕溶色（其他 3 种模式由 Draw-Phase 实时响应，不重建色板）
    LaunchedEffect(backgroundStyle, showLyricView, dimAlpha, enableAnimatedEffect) {
        if (backgroundStyle != PlayerBackgroundStyle.COVER_BLUR) return@LaunchedEffect
        val forceImmediate = !enableAnimatedEffect
        val started = shaderPool.ensureCoverBlurDualSlotScrim(
            meshPrimary = meshColorPrimary,
            meshSecondary = meshColorSecondary,
            showLyricView = showLyricView,
            dimAlpha = dimAlpha,
            isLandscape = latestCoverLandscapeRef[0],
            currentTransitionProgress = simulation.paletteTransitionProgress,
            forceImmediateSwap = forceImmediate
        )
        if (started && enableAnimatedEffect) {
            simulation.startPaletteTransition()
            paletteWakeRevision++
        } else if (forceImmediate) {
            simulation.finishPaletteTransitionImmediate()
        }
        paletteSettleRevisionState.longValue++
    }

    val latestStyle by rememberUpdatedState(backgroundStyle)
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestFocalProvider by rememberUpdatedState(focalNormCenterProvider)
    val latestTransitionDurationSec by rememberUpdatedState(paletteTransitionDurationSec)

    // 三端统一按需门控 DSP 频谱遥测：仅在播放页真正可见、处于播放态且为三款动态背景时通过引用计数激活采样；
    // 律动光晕为强实时遥测（立刻退出硬件 Offload），流体极光/暗夜星尘为轻呼吸遥测（亮屏不强拆在途 Offload，消除亮屏微顿）
    DisposableEffect(effectiveRenderActive, isPlaying, backgroundStyle) {
        val wantTelemetry = effectiveRenderActive && isPlaying && backgroundStyle != PlayerBackgroundStyle.COVER_BLUR
        val urgentOffloadExit = backgroundStyle == PlayerBackgroundStyle.RHYTHM_HALO
        if (wantTelemetry) {
            com.concept.music.service.AudioRhythmTelemetry.acquireConsumer(urgentOffloadExit = urgentOffloadExit)
        }
        onDispose {
            if (wantTelemetry) {
                com.concept.music.service.AudioRhythmTelemetry.releaseConsumer(urgentOffloadExit = urgentOffloadExit)
            }
        }
    }

    val targetFps = resolveAmbientBackgroundTargetFps(
        explicitMaxFps = maxFps,
        isPowerSaveMode = isPowerSaveMode
    )

    // 严格受 effectiveRenderActive 门控：不在播放页、被全屏浮层遮挡、息屏、暂停静定或 COVER_BLUR 溶色收敛后立即退出循环 (0 FPS)
    LaunchedEffect(backgroundStyle, isPlaying, effectiveRenderActive, targetFps, paletteWakeRevision) {
        if (!effectiveRenderActive) {
            return@LaunchedEffect
        }
        val shouldStartLoop = when (backgroundStyle) {
            PlayerBackgroundStyle.COVER_BLUR -> simulation.isPaletteTransitioning()
            else -> isPlaying ||
                simulation.playMomentum > 0.002f ||
                simulation.isPaletteTransitioning() ||
                (backgroundStyle == PlayerBackgroundStyle.FLUID_AURORA &&
                    (simulation.fluidAudioBloom > 0.002f || simulation.fluidBassBreath > 0.002f)) ||
                (backgroundStyle == PlayerBackgroundStyle.STARLIGHT_NEBULA &&
                    (simulation.starHighSparkle > 0.002f || simulation.starNebulaBloom > 0.002f)) ||
                (backgroundStyle == PlayerBackgroundStyle.RHYTHM_HALO &&
                    (simulation.liveBassEnergy > 0.09f ||
                        simulation.liveBeatImpulse > 0.005f ||
                        abs(simulation.macroAuraBloom - 0.16f) > 0.006f ||
                        simulation.hasActiveRhythmShockwaves()))
        }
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
                val telemetryActive = styleNow != PlayerBackgroundStyle.COVER_BLUR &&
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
                    rawTelemetryBeat = if (telemetryActive) com.concept.music.service.AudioRhythmTelemetry.beatImpulse else 0f,
                    paletteTransitionDurationSec = latestTransitionDurationSec
                )
                if (!simulation.isPaletteTransitioning() && shaderPool.hasAnyPendingIncoming()) {
                    shaderPool.commitAllIncomingBanks()
                }
                frameRevision++
            }
            if (!keepRunning) {
                break
            }
        }
    }

    // 采用 AnimatedContent + 零 FBO 硬件 Scissor clipToBounds() 包裹四种背景预设，彻底消除退场越界色彩层
    val bgStyleTransitionMs = if (com.concept.music.ui.theme.LocalReducedMotionEnabled.current) 100 else 420
    AnimatedContent(
        targetState = backgroundStyle,
        transitionSpec = {
            fadeIn(animationSpec = tween(durationMillis = bgStyleTransitionMs, easing = FastOutSlowInEasing))
                .togetherWith(fadeOut(animationSpec = tween(durationMillis = bgStyleTransitionMs, easing = FastOutSlowInEasing)))
        },
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds(),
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
                                .allowHardware(Build.VERSION.SDK_INT < 34)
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
                    // Draw-Phase 双槽暗幕位图交叉淡化（每切歌最多烘焙 1 张 128KB Bitmap，收敛后 0 FPS）
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        @Suppress("UNUSED_VARIABLE")
                        val rev = frameRevision
                        @Suppress("UNUSED_VARIABLE")
                        val settleRev = paletteSettleRevisionState.longValue
                        val dstW = size.width.roundToInt().coerceAtLeast(1)
                        val dstH = size.height.roundToInt().coerceAtLeast(1)
                        val isLandscapeCanvas = dstW > dstH
                        if (latestCoverLandscapeRef[0] != isLandscapeCanvas || shaderPool.coverBlurCurScrim == null) {
                            latestCoverLandscapeRef[0] = isLandscapeCanvas
                            shaderPool.ensureCoverBlurDualSlotScrim(
                                meshPrimary = meshColorPrimary,
                                meshSecondary = meshColorSecondary,
                                showLyricView = showLyricView,
                                dimAlpha = dimAlpha,
                                isLandscape = isLandscapeCanvas,
                                currentTransitionProgress = 1f,
                                forceImmediateSwap = true
                            )
                        }
                        val curScrim = shaderPool.coverBlurCurScrim ?: return@Canvas
                        val incScrim = shaderPool.coverBlurIncScrim
                        val rawBlend = if (incScrim != null) simulation.paletteTransitionProgress.coerceIn(0f, 1f) else 0f
                        val isCrossfading = incScrim != null && rawBlend > 0.001f && rawBlend < 0.999f
                        val dstSize = IntSize(dstW, dstH)

                        if (!isCrossfading || incScrim == null) {
                            drawImage(
                                image = curScrim,
                                dstSize = dstSize,
                                filterQuality = FilterQuality.Medium
                            )
                        } else {
                            val u = smoothstepFloat(0f, 1f, rawBlend)
                            val alphaOld = (1f - u).coerceIn(0f, 1f).pow(0.88f)
                            val alphaNew = u.coerceIn(0f, 1f).pow(0.88f)
                            if (alphaOld > 0.004f) {
                                drawImage(
                                    image = curScrim,
                                    dstSize = dstSize,
                                    alpha = alphaOld,
                                    filterQuality = FilterQuality.Medium
                                )
                            }
                            if (alphaNew > 0.004f) {
                                drawImage(
                                    image = incScrim,
                                    dstSize = dstSize,
                                    alpha = alphaNew,
                                    filterQuality = FilterQuality.Medium
                                )
                            }
                        }
                    }
                }

                PlayerBackgroundStyle.FLUID_AURORA -> {
                    // 双气团液态丝绸流体引擎（API 33+ 降采样离屏 RenderNode AGSL 单 Pass 丝绸流场 + API 26–32 双气团动态交融气桥降级）
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        @Suppress("UNUSED_VARIABLE")
                        val rev = frameRevision
                        @Suppress("UNUSED_VARIABLE")
                        val settleRev = paletteSettleRevisionState.longValue
                        val w = size.width
                        val h = size.height
                        if (w <= 2f || h <= 2f) return@Canvas
                        val maxDim = maxOf(w, h)

                        if (!shaderPool.isFluidInitialized) {
                            shaderPool.ensureFluidDualSlotPalette(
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

                        val rawBlend = simulation.paletteTransitionProgress.coerceIn(0f, 1f)
                        val lowBudget = targetFps in 1..30

                        drawIntoCanvas { canvas ->
                            val nc = canvas.nativeCanvas
                            nc.save()
                            nc.clipRect(0f, 0f, w, h)
                            try {
                                val drawnByAgsl = shaderPool.drawFluidSilkAgslIfSupported(
                                    nativeCanvas = nc,
                                    w = w,
                                    h = h,
                                    elapsedSec = simulation.elapsedSec,
                                    orbs = simulation.auroraOrbs,
                                    rawBlend = rawBlend,
                                    audioBloom = simulation.fluidAudioBloom,
                                    audioBass = simulation.fluidBassBreath,
                                    lowBudget = lowBudget
                                )
                                if (!drawnByAgsl) {
                                    shaderPool.ensureFluidCanvasBanksSynced()
                                    val curBank = shaderPool.fluidCanvasCurBank
                                    if (curBank != null) {
                                        val incBank = shaderPool.fluidCanvasIncBank
                                        val midBank = shaderPool.fluidCanvasMidBank
                                        val isCrossfading = shaderPool.isFluidCrossfading(rawBlend) && incBank != null
                                        val u = smoothstepFloat(0f, 1f, rawBlend)

                                        if (!isCrossfading || incBank == null) {
                                            shaderPool.drawUnitVerticalGradient(nc, curBank.bgLinearShader, w, h, 1f)
                                        } else if (midBank != null) {
                                            if (u <= 0.5f) {
                                                shaderPool.drawUnitVerticalGradient(nc, curBank.bgLinearShader, w, h, 1f)
                                                shaderPool.drawUnitVerticalGradient(nc, midBank.bgLinearShader, w, h, u * 2f)
                                            } else {
                                                shaderPool.drawUnitVerticalGradient(nc, midBank.bgLinearShader, w, h, 1f)
                                                shaderPool.drawUnitVerticalGradient(nc, incBank.bgLinearShader, w, h, (u - 0.5f) * 2f)
                                            }
                                        } else {
                                            shaderPool.drawUnitVerticalGradient(nc, curBank.bgLinearShader, w, h, 1f)
                                            shaderPool.drawUnitVerticalGradient(nc, incBank.bgLinearShader, w, h, u)
                                        }

                                        val orbs = simulation.auroraOrbs
                                        val canvasAudioLift = 1f + simulation.fluidAudioBloom * 0.14f
                                        shaderPool.enableScreenBlend(shaderPool.paint, allowLegacyApi26 = false)
                                        try {
                                            for (i in 0 until minOf(curBank.orbShaders.size, orbs.size)) {
                                                val orb = orbs[i]
                                                val cx = w * orb.normX
                                                val cy = h * orb.normY
                                                val baseR = maxDim * (orb.radiusRatio * 1.48f)
                                                val boostedAlpha = (orb.alphaScale * canvasAudioLift).coerceAtMost(1f)
                                                if (!isCrossfading || incBank == null) {
                                                    shaderPool.drawTransformedOrb(
                                                        nativeCanvas = nc,
                                                        shader = curBank.orbShaders[i],
                                                        cx = cx,
                                                        cy = cy,
                                                        baseRadius = baseR,
                                                        scaleX = orb.scaleX,
                                                        scaleY = orb.scaleY,
                                                        rotationDeg = orb.rotationDeg,
                                                        alphaScale = boostedAlpha
                                                    )
                                                } else {
                                                    val bankA: FluidAuroraCanvasBank
                                                    val bankB: FluidAuroraCanvasBank
                                                    val localU: Float
                                                    if (midBank != null) {
                                                        if (u <= 0.5f) {
                                                            bankA = curBank; bankB = midBank; localU = u * 2f
                                                        } else {
                                                            bankA = midBank; bankB = incBank; localU = (u - 0.5f) * 2f
                                                        }
                                                    } else {
                                                        bankA = curBank; bankB = incBank; localU = u
                                                    }
                                                    val wA = (1f - localU).coerceIn(0f, 1f)
                                                    val wB = localU.coerceIn(0f, 1f)
                                                    if (wA > 0.004f) {
                                                        shaderPool.drawTransformedOrb(
                                                            nc, bankA.orbShaders[i], cx, cy, baseR,
                                                            orb.scaleX, orb.scaleY, orb.rotationDeg, boostedAlpha * wA
                                                        )
                                                    }
                                                    if (wB > 0.004f) {
                                                        shaderPool.drawTransformedOrb(
                                                            nc, bankB.orbShaders[i], cx, cy, baseR,
                                                            orb.scaleX, orb.scaleY, orb.rotationDeg, boostedAlpha * wB
                                                        )
                                                    }
                                                }
                                            }
                                            // 三团中任意一对靠近时各自平滑浮现动态交融光桥（消除单桥最近对切换瞬移）
                                            if (orbs.size >= 3) {
                                                val bankNow = if (!isCrossfading || incBank == null || u < 0.5f) curBank else incBank
                                                for (pi in 0 until 3) {
                                                    for (pj in (pi + 1) until 3) {
                                                        val oa = orbs[pi]
                                                        val ob = orbs[pj]
                                                        val dx = ob.normX - oa.normX
                                                        val dy = ob.normY - oa.normY
                                                        val pairDist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                                                        val mergeStrength = smoothstepFloat(0.50f, 0.16f, pairDist)
                                                        if (mergeStrength > 0.01f) {
                                                            val mx = w * (oa.normX + ob.normX) * 0.5f
                                                            val my = h * (oa.normY + ob.normY) * 0.5f
                                                            val bridgeDeg = wrapDeg(atan2((dy * h).toDouble(), (dx * w).toDouble()) / DEG_TO_RAD_D)
                                                            val bridgeR = maxDim * (0.28f + 0.14f * mergeStrength)
                                                            shaderPool.drawTransformedOrb(
                                                                nativeCanvas = nc,
                                                                shader = bankNow.bridgeShader,
                                                                cx = mx,
                                                                cy = my,
                                                                baseRadius = bridgeR,
                                                                scaleX = 1.42f,
                                                                scaleY = 0.72f,
                                                                rotationDeg = bridgeDeg,
                                                                alphaScale = mergeStrength * 0.72f
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        } finally {
                                            shaderPool.clearBlendMode(shaderPool.paint)
                                        }
                                    }
                                }
                            } finally {
                                nc.restore()
                            }
                        }

                        if (showLyricView) {
                            drawRect(color = Color(0xFF060911).copy(alpha = (dimAlpha * 0.48f).coerceIn(0.18f, 0.68f)))
                        }
                    }
                }

                PlayerBackgroundStyle.RHYTHM_HALO -> {
                    // 永续演化六层零分配 120Hz 声浪光环引擎 + 双槽/三关键帧径向波前 OKLab 丝滑切歌过渡 + 零 FBO 硬件 Scissor 裁剪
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
                            0.46f to Color.Transparent,
                            0.72f to Color(0xFF040710).copy(alpha = RHYTHM_HALO_LANDSCAPE_SCRIM_MID_ALPHA),
                            1.0f to Color(0xFF040710).copy(alpha = RHYTHM_HALO_LANDSCAPE_SCRIM_EDGE_ALPHA)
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
                        val isLowApi = Build.VERSION.SDK_INT <= Build.VERSION_CODES.R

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
                        val midBundle = shaderPool.rhythmMidBundle
                        val rawBlend = if (incBank != null) simulation.paletteTransitionProgress.coerceIn(0f, 1f) else 0f
                        val isCrossfading = incBank != null && rawBlend > 0.001f && rawBlend < 0.999f

                        // 内到外径向波前溶色相位 + 可选 OKLab 中点关键帧（C0 连续零发灰、零额外 DrawCall）
                        val uInner = if (isCrossfading) smoothstepFloat(0.00f, 0.84f, rawBlend) else 0f
                        val uMid = if (isCrossfading) smoothstepFloat(0.07f, 0.92f, rawBlend) else 0f
                        val uOuter = if (isCrossfading) smoothstepFloat(0.14f, 1.00f, rawBlend) else 0f

                        val innerA: RhythmShaderBundle
                        val innerB: RhythmShaderBundle?
                        val localUInner: Float
                        val midA: RhythmShaderBundle
                        val midB: RhythmShaderBundle?
                        val localUMid: Float
                        val outerA: RhythmShaderBundle
                        val outerB: RhythmShaderBundle?
                        val localUOuter: Float
                        if (isCrossfading && incBank != null) {
                            if (midBundle != null) {
                                if (uInner <= 0.5f) {
                                    innerA = curBank.shaders; innerB = midBundle; localUInner = uInner * 2f
                                } else {
                                    innerA = midBundle; innerB = incBank.shaders; localUInner = (uInner - 0.5f) * 2f
                                }
                                if (uMid <= 0.5f) {
                                    midA = curBank.shaders; midB = midBundle; localUMid = uMid * 2f
                                } else {
                                    midA = midBundle; midB = incBank.shaders; localUMid = (uMid - 0.5f) * 2f
                                }
                                if (uOuter <= 0.5f) {
                                    outerA = curBank.shaders; outerB = midBundle; localUOuter = uOuter * 2f
                                } else {
                                    outerA = midBundle; outerB = incBank.shaders; localUOuter = (uOuter - 0.5f) * 2f
                                }
                            } else {
                                innerA = curBank.shaders; innerB = incBank.shaders; localUInner = uInner
                                midA = curBank.shaders; midB = incBank.shaders; localUMid = uMid
                                outerA = curBank.shaders; outerB = incBank.shaders; localUOuter = uOuter
                            }
                        } else {
                            innerA = curBank.shaders; innerB = null; localUInner = 0f
                            midA = curBank.shaders; midB = null; localUMid = 0f
                            outerA = curBank.shaders; outerB = null; localUOuter = 0f
                        }

                        val wOldInner = if (innerB != null) cos(localUInner * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 1f
                        val wNewInner = if (innerB != null) sin(localUInner * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 0f
                        val wOldMid = if (midB != null) cos(localUMid * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 1f
                        val wNewMid = if (midB != null) sin(localUMid * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 0f
                        val wOldOuter = if (outerB != null) cos(localUOuter * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 1f
                        val wNewOuter = if (outerB != null) sin(localUOuter * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 0f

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
                            nc.save()
                            nc.clipRect(0f, 0f, w, h)
                            try {
                                // ===== L0A：深空三色垂直氛围基底（零离屏 FBO 直接硬件渐变 + C0 连续双槽溶色） =====
                                if (outerB == null) {
                                    shaderPool.drawUnitVerticalGradient(nc, outerA.bgLinearShader, w, h, 1f)
                                } else {
                                    val bgOldA = (1f - localUOuter).coerceIn(0f, 1f).pow(0.85f)
                                    val bgNewA = localUOuter.coerceIn(0f, 1f).pow(0.85f)
                                    shaderPool.drawUnitVerticalGradient(nc, outerA.bgLinearShader, w, h, bgOldA)
                                    shaderPool.drawUnitVerticalGradient(nc, outerB.bgLinearShader, w, h, bgNewA)
                                }

                                // ===== L0B：3 团无理频慢漂偏心三色星云（API 29+ SCREEN 光学通透叠加，finally 严守清态） =====
                                val bgOrbs = simulation.rhythmAmbientOrbs
                                val bassBreathScale = 1f + (bass * 0.08f + bloom * 0.06f) * m
                                val orbCount = if (isLowApi) minOf(2, bgOrbs.size) else bgOrbs.size
                                shaderPool.enableScreenBlend(shaderPool.paint, allowLegacyApi26 = false)
                                try {
                                    for (i in 0 until orbCount) {
                                        val orb = bgOrbs[i]
                                        val baseOrbAlpha = (orb.alphaScale * (0.76f + bloom * 0.22f)).coerceIn(0f, 1f)
                                        val ox = w * orb.normX
                                        val oy = h * orb.normY
                                        val orad = maxDim * orb.radiusRatio * bassBreathScale
                                        shaderPool.drawTransformedOrb(
                                            nativeCanvas = nc,
                                            shader = outerA.backdropShaders[i % outerA.backdropShaders.size],
                                            cx = ox,
                                            cy = oy,
                                            baseRadius = orad,
                                            scaleX = orb.scaleX,
                                            scaleY = orb.scaleY,
                                            rotationDeg = orb.rotationDeg,
                                            alphaScale = baseOrbAlpha * wOldOuter
                                        )
                                        if (outerB != null && wNewOuter > 0.004f) {
                                            shaderPool.drawTransformedOrb(
                                                nativeCanvas = nc,
                                                shader = outerB.backdropShaders[i % outerB.backdropShaders.size],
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
                                } finally {
                                    shaderPool.clearBlendMode(shaderPool.paint)
                                }

                                // ===== L1–L5 光学日冕提纯（统一 API 29+ SCREEN 真实光学叠加，精简拥挤细线、强化日冕体积光与带光尾节拍波纹） =====
                                shaderPool.enableScreenBlend(shaderPool.paint, allowLegacyApi26 = false)
                                shaderPool.enableScreenBlend(shaderPool.rhythmStrokePaint, allowLegacyApi26 = false)
                                shaderPool.enableScreenBlend(shaderPool.rhythmGlowStrokePaint, allowLegacyApi26 = false)
                                shaderPool.enableScreenBlend(shaderPool.starCorePaint, allowLegacyApi26 = false)
                                try {
                                    // ===== L1：低频双核日冕柔雾体积光 + 宽域旋转日冕晕带 =====
                                    val haloScale = pulse * (1f - m) +
                                        (0.95f + bloom * 0.10f + bass * 0.24f + beat * 0.10f).coerceIn(0.92f, 1.32f) * m
                                    val outerHaloRot = wrapDeg(outerDegUnbounded * 0.25)
                                    val outerHaloAlpha = (0.72f + (bass * 0.22f + bloom * 0.14f) * m).coerceIn(0f, 0.98f)
                                    val coreHaloAlpha = (0.76f + (bass * 0.22f + beat * 0.11f + bloom * 0.10f) * m).coerceIn(0f, 1f)

                                    shaderPool.drawTransformedOrb(
                                        nativeCanvas = nc,
                                        shader = midA.outerHaloShader,
                                        cx = cx,
                                        cy = cy,
                                        baseRadius = baseR * 2.08f * haloScale,
                                        scaleX = 1.05f + 0.045f * cos(phaseA).toFloat(),
                                        scaleY = 0.95f + 0.045f * sin(phaseB).toFloat(),
                                        rotationDeg = outerHaloRot,
                                        alphaScale = outerHaloAlpha * wOldMid
                                    )
                                    if (midB != null && wNewMid > 0.004f) {
                                        shaderPool.drawTransformedOrb(
                                            nativeCanvas = nc,
                                            shader = midB.outerHaloShader,
                                            cx = cx,
                                            cy = cy,
                                            baseRadius = baseR * 2.08f * haloScale,
                                            scaleX = 1.05f + 0.045f * cos(phaseA).toFloat(),
                                            scaleY = 0.95f + 0.045f * sin(phaseB).toFloat(),
                                            rotationDeg = outerHaloRot,
                                            alphaScale = outerHaloAlpha * wNewMid
                                        )
                                    }

                                    shaderPool.drawTransformedOrb(
                                        nativeCanvas = nc,
                                        shader = innerA.coreHaloShader,
                                        cx = cx,
                                        cy = cy,
                                        baseRadius = baseR * 1.44f * haloScale,
                                        scaleX = 1f,
                                        scaleY = 1f,
                                        rotationDeg = 0f,
                                        alphaScale = coreHaloAlpha * wOldInner
                                    )
                                    if (innerB != null && wNewInner > 0.004f) {
                                        shaderPool.drawTransformedOrb(
                                            nativeCanvas = nc,
                                            shader = innerB.coreHaloShader,
                                            cx = cx,
                                            cy = cy,
                                            baseRadius = baseR * 1.44f * haloScale,
                                            scaleX = 1f,
                                            scaleY = 1f,
                                            rotationDeg = 0f,
                                            alphaScale = coreHaloAlpha * wNewInner
                                        )
                                    }

                                    // 宽域柔和旋转日冕光雾环带（令封面四周呈真实太阳日冕般通透晕染）
                                    val wideSweepRot = wrapDeg(innerDegUnbounded * 0.55)
                                    val wideGlowAlpha = (0.15f + (mid * 0.09f + bass * 0.06f + bloom * 0.05f) * m) * detailAttenuation
                                    shaderPool.drawSweepCircle(
                                        nativeCanvas = nc,
                                        shader = innerA.ringSweepShaders[0],
                                        cx = cx,
                                        cy = cy,
                                        radius = baseR * 1.18f * haloScale,
                                        rotationDeg = wideSweepRot,
                                        coreStrokePx = 0f,
                                        glowStrokePx = baseR * 0.44f,
                                        coreAlpha = 0f,
                                        glowAlpha = wideGlowAlpha * wOldInner
                                    )
                                    if (innerB != null && wNewInner > 0.004f) {
                                        shaderPool.drawSweepCircle(
                                            nativeCanvas = nc,
                                            shader = innerB.ringSweepShaders[0],
                                            cx = cx,
                                            cy = cy,
                                            radius = baseR * 1.18f * haloScale,
                                            rotationDeg = wideSweepRot,
                                            coreStrokePx = 0f,
                                            glowStrokePx = baseR * 0.44f,
                                            coreAlpha = 0f,
                                            glowAlpha = wideGlowAlpha * wNewInner
                                        )
                                    }

                                    // ===== L2：提纯双主光学同心光环（拉开 1.04 / 1.48 径向疏朗层次 + SCREEN 辉光 + 节拍棱镜色散） =====
                                    for (ringIdx in 1 downTo 0) {
                                        val isOuterCrown = ringIdx == 1
                                        val ringEnergy = if (isOuterCrown) {
                                            bass * 0.54f + mid * 0.22f + beat * 0.30f
                                        } else {
                                            mid * 0.46f + high * 0.34f + beat * 0.22f
                                        }
                                        val activeScale = (0.96f + bloom * 0.06f + ringEnergy * 0.22f).coerceIn(0.93f, 1.24f)
                                        val dynamicScale = pulse * (1f - m) + activeScale * m
                                        val baseFactor = if (isOuterCrown) 1.48f else 1.04f
                                        val r = baseR * baseFactor * dynamicScale

                                        val driftMag = baseR * (if (isOuterCrown) 0.020f else 0.013f) * (0.45f + 0.55f * m)
                                        val ringCx = cx + (if (isOuterCrown) cos(phaseC * 0.82 + 2.1) else cos(phaseA * 1.12)).toFloat() * driftMag
                                        val ringCy = cy + (if (isOuterCrown) sin(phaseC * 0.82 + 2.1) else sin(phaseA * 1.12)).toFloat() * driftMag

                                        val shaderIdx = if (isOuterCrown) 1 else 0
                                        val rotDeg = if (isOuterCrown) {
                                            wrapDeg(outerDegUnbounded * 0.88 + 64.0)
                                        } else {
                                            wrapDeg(innerDegUnbounded)
                                        }
                                        val bundleA = if (isOuterCrown) outerA else innerA
                                        val bundleB = if (isOuterCrown) outerB else innerB
                                        val wOldR = if (isOuterCrown) wOldOuter else wOldInner
                                        val wNewR = if (isOuterCrown) wNewOuter else wNewInner

                                        val coreAlpha = (((if (isOuterCrown) 0.34f else 0.44f) + ringEnergy * 0.28f * m) * bloomGain * detailAttenuation)
                                            .coerceIn(0.10f, 0.62f)
                                        val glowAlpha = (coreAlpha * 0.44f).coerceIn(0.05f, 0.28f)
                                        val coreWidth = (if (isOuterCrown) 1.35f else 1.55f) * dpPx
                                        val glowWidth = (if (isOuterCrown) 8.2f else 9.2f) * dpPx

                                        shaderPool.drawSweepCircle(
                                            nativeCanvas = nc,
                                            shader = bundleA.ringSweepShaders[shaderIdx],
                                            cx = ringCx,
                                            cy = ringCy,
                                            radius = r,
                                            rotationDeg = rotDeg,
                                            coreStrokePx = coreWidth,
                                            glowStrokePx = glowWidth,
                                            coreAlpha = coreAlpha * wOldR,
                                            glowAlpha = glowAlpha * wOldR
                                        )
                                        if (bundleB != null && wNewR > 0.004f) {
                                            shaderPool.drawSweepCircle(
                                                nativeCanvas = nc,
                                                shader = bundleB.ringSweepShaders[shaderIdx],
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

                                        // 外冠环节拍瞬间光学棱镜微色散外缘（SCREEN 柔和色散光晕，绝无硬线杂乱感）
                                        if (isOuterCrown && splitFactor > 0.03f) {
                                            val splitOffsetPx = (1.6f + splitFactor * 4.4f) * dpPx
                                            val splitAlpha = (splitFactor * 0.32f * detailAttenuation).coerceIn(0f, 0.34f)
                                            val splitArgb = if (isCrossfading && incBank != null) {
                                                shaderPool.frameAccentMidColors[2]
                                            } else {
                                                curBank.ringAccentColors[2]
                                            }
                                            shaderPool.rhythmGlowStrokePaint.shader = null
                                            shaderPool.rhythmGlowStrokePaint.color = splitArgb
                                            shaderPool.rhythmGlowStrokePaint.strokeWidth = 5.4f * dpPx
                                            shaderPool.rhythmGlowStrokePaint.alpha = (splitAlpha * 0.42f * 255f).roundToInt().coerceIn(0, 255)
                                            nc.drawCircle(ringCx, ringCy, r + splitOffsetPx, shaderPool.rhythmGlowStrokePaint)

                                            shaderPool.rhythmStrokePaint.shader = null
                                            shaderPool.rhythmStrokePaint.color = splitArgb
                                            shaderPool.rhythmStrokePaint.strokeWidth = 1.15f * dpPx
                                            shaderPool.rhythmStrokePaint.alpha = (splitAlpha * 255f).roundToInt().coerceIn(0, 255)
                                            nc.drawCircle(ringCx, ringCy, r + splitOffsetPx, shaderPool.rhythmStrokePaint)
                                        }
                                    }

                                    // ===== L3：单主轴有机谐波光学声波环（位于双主环黄金中带 1.24 * baseR，三级 SCREEN 辉光立体透亮） =====
                                    val waveStep = 2
                                    val wavePath = shaderPool.rhythmWavePath
                                    val morphW2 = (0.35f + 0.35f * sin(phaseA * 0.92).toFloat())
                                    val morphW3 = (0.55f + 0.35f * cos(phaseB * 0.76 + 0.8).toFloat())
                                    val morphW5 = (0.50f + 0.38f * sin(phaseC * 0.84 + 1.6).toFloat())
                                    val morphW7 = (0.32f + 0.34f * cos(phaseD * 0.95 + 2.3).toFloat())

                                    val masterWaveR = baseR * (1.24f + bloom * 0.045f + mid * 0.095f * m + bass * 0.06f * m)
                                    val masterAmpBase = (0.016f + (mid * 0.036f + high * 0.014f + bass * 0.016f + bloom * 0.008f) * m)
                                        .coerceAtMost(0.068f)
                                    AmbientBackgroundSimulation.buildHarmonicWavePath(
                                        outPath = wavePath,
                                        cx = cx,
                                        cy = cy,
                                        baseRadius = masterWaveR,
                                        amp2 = masterAmpBase * 0.42f * morphW2,
                                        phase2Rad = phaseA * 2.1,
                                        amp3 = masterAmpBase * morphW3,
                                        phase3Rad = t * 0.78 + phaseB * 0.6,
                                        amp5 = masterAmpBase * 0.64f * morphW5,
                                        phase5Rad = -t * 1.24 + 0.9,
                                        amp7 = masterAmpBase * 0.30f * morphW7,
                                        phase7Rad = t * 1.76 + 1.8,
                                        step = waveStep
                                    )
                                    val masterWaveRot = wrapDeg(innerDegUnbounded * 1.15 + 42.0)
                                    val masterWaveCoreA = ((0.26f + (mid * 0.28f + high * 0.08f + bloom * 0.06f) * m) * detailAttenuation)
                                        .coerceIn(0.10f, 0.56f)
                                    val masterWaveMidGlowA = (masterWaveCoreA * 0.40f).coerceIn(0.04f, 0.24f)
                                    val masterWaveCoronaA = (masterWaveCoreA * 0.18f).coerceIn(0.02f, 0.12f)

                                    // 宽域外溢日冕柔光 + 中层辉光 + 晶莹声浪主丝
                                    shaderPool.drawSweepPath(
                                        nativeCanvas = nc,
                                        path = wavePath,
                                        shader = innerA.ringSweepShaders[0],
                                        cx = cx,
                                        cy = cy,
                                        rotationDeg = masterWaveRot,
                                        coreStrokePx = 0f,
                                        glowStrokePx = 11.5f * dpPx,
                                        coreAlpha = 0f,
                                        glowAlpha = masterWaveCoronaA * wOldInner
                                    )
                                    shaderPool.drawSweepPath(
                                        nativeCanvas = nc,
                                        path = wavePath,
                                        shader = innerA.ringSweepShaders[0],
                                        cx = cx,
                                        cy = cy,
                                        rotationDeg = masterWaveRot,
                                        coreStrokePx = 1.35f * dpPx,
                                        glowStrokePx = 4.8f * dpPx,
                                        coreAlpha = masterWaveCoreA * wOldInner,
                                        glowAlpha = masterWaveMidGlowA * wOldInner
                                    )
                                    if (innerB != null && wNewInner > 0.004f) {
                                        shaderPool.drawSweepPath(
                                            nativeCanvas = nc,
                                            path = wavePath,
                                            shader = innerB.ringSweepShaders[0],
                                            cx = cx,
                                            cy = cy,
                                            rotationDeg = masterWaveRot,
                                            coreStrokePx = 0f,
                                            glowStrokePx = 11.5f * dpPx,
                                            coreAlpha = 0f,
                                            glowAlpha = masterWaveCoronaA * wNewInner
                                        )
                                        shaderPool.drawSweepPath(
                                            nativeCanvas = nc,
                                            path = wavePath,
                                            shader = innerB.ringSweepShaders[0],
                                            cx = cx,
                                            cy = cy,
                                            rotationDeg = masterWaveRot,
                                            coreStrokePx = 1.35f * dpPx,
                                            glowStrokePx = 4.8f * dpPx,
                                            coreAlpha = masterWaveCoreA * wNewInner,
                                            glowAlpha = masterWaveMidGlowA * wNewInner
                                        )
                                    }

                                    // ===== L4A：外扩空灵 3D 倾斜星环轨道（1.66 * baseR 避开主环干扰） + 双反向光珠 =====
                                    val orbitMajorR = baseR * (1.66f + bloom * 0.05f + bass * 0.07f * m)
                                    val orbitFlatRatio = simulation.rhythmOrbitFlatRatio
                                    val tiltDeg = simulation.rhythmOrbitTiltDeg
                                    val orbitAlpha = ((0.18f + (mid * 0.13f + high * 0.09f + bloom * 0.05f) * m) * detailAttenuation)
                                        .coerceIn(0.07f, 0.36f)
                                    val orbitSweepRot = wrapDeg(innerDegUnbounded * 0.72)

                                    nc.save()
                                    try {
                                        nc.translate(cx, cy)
                                        nc.rotate(tiltDeg)
                                        nc.scale(1f, orbitFlatRatio)
                                        shaderPool.drawSweepCircle(
                                            nativeCanvas = nc,
                                            shader = midA.orbitalSweepShader,
                                            cx = 0f,
                                            cy = 0f,
                                            radius = orbitMajorR,
                                            rotationDeg = orbitSweepRot,
                                            coreStrokePx = 1.10f * dpPx,
                                            glowStrokePx = 5.2f * dpPx,
                                            coreAlpha = orbitAlpha * wOldMid,
                                            glowAlpha = orbitAlpha * 0.42f * wOldMid
                                        )
                                        if (midB != null && wNewMid > 0.004f) {
                                            shaderPool.drawSweepCircle(
                                                nativeCanvas = nc,
                                                shader = midB.orbitalSweepShader,
                                                cx = 0f,
                                                cy = 0f,
                                                radius = orbitMajorR,
                                                rotationDeg = orbitSweepRot,
                                                coreStrokePx = 1.10f * dpPx,
                                                glowStrokePx = 5.2f * dpPx,
                                                coreAlpha = orbitAlpha * wNewMid,
                                                glowAlpha = orbitAlpha * 0.42f * wNewMid
                                            )
                                        }
                                    } finally {
                                        nc.restore()
                                    }

                                    // 双星珠采用互不通约反向角速度（1.0 与 -0.618034），SCREEN 辉光晶莹通透
                                    val tiltRad = tiltDeg * DEG_TO_RAD_D
                                    val cosTilt = cos(tiltRad).toFloat()
                                    val sinTilt = sin(tiltRad).toFloat()
                                    val pearlBaseRad = innerDegUnbounded * DEG_TO_RAD_D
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
                                        val pAlpha = ((0.56f + (high * 0.34f + bloom * 0.08f) * m) * detailAttenuation).coerceIn(0.20f, 0.92f)
                                        val pAlphaInt = (pAlpha * 255f).roundToInt().coerceIn(0, 255)
                                        val pr = (if (pearlIdx == 0) 2.25f else 1.75f) * dpPx
                                        val haloR = pr * 4.8f
                                        dstRect.set(wx - haloR, wy - haloR, wx + haloR, wy + haloR)
                                        val colorSlot = if (pearlIdx == 0) 3 else 1
                                        haloPaint.alpha = pAlphaInt
                                        if (!isCrossfading || incBank == null) {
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

                                    // ===== L4C：带内侧光尾的光学节拍波纹（前缘锐利微光 + 中层辉光 + 内侧渐隐柔光拖尾） =====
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
                                        val swR = baseR * (0.82f + easeOut * 1.24f)
                                        val fadeEnvelope = sin(p * PI).toFloat().coerceAtLeast(0f) * (1f - p).pow(1.42f)
                                        val swAlpha = (fadeEnvelope * sw.strength * 0.42f * detailAttenuation).coerceIn(0f, 0.38f)
                                        if (swAlpha <= 0.005f) continue

                                        val slot = sw.colorSlot % 3
                                        val swColor = if (isCrossfading && incBank != null) {
                                            shaderPool.frameAccentMidColors[slot]
                                        } else {
                                            curBank.ringAccentColors[slot]
                                        }
                                        val thinFactor = (1f - p * 0.52f).coerceIn(0.42f, 1f)

                                        // 1. 内侧柔和拖尾光带（半径略落后于波前，模拟声波扩张后的余晖拖尾）
                                        val tailLagPx = (5.5f + p * 12.0f) * dpPx
                                        val tailR = (swR - tailLagPx).coerceAtLeast(baseR * 0.65f)
                                        shaderPool.rhythmGlowStrokePaint.color = swColor
                                        shaderPool.rhythmGlowStrokePaint.strokeWidth = (14.5f + p * 5.5f) * dpPx * thinFactor
                                        shaderPool.rhythmGlowStrokePaint.alpha = (swAlpha * 0.24f * 255f).roundToInt().coerceIn(0, 255)
                                        nc.drawCircle(cx, cy, tailR, shaderPool.rhythmGlowStrokePaint)

                                        // 2. 波前中层光学柔光晕
                                        shaderPool.rhythmGlowStrokePaint.strokeWidth = 7.8f * dpPx * thinFactor
                                        shaderPool.rhythmGlowStrokePaint.alpha = (swAlpha * 0.44f * 255f).roundToInt().coerceIn(0, 255)
                                        nc.drawCircle(cx, cy, swR, shaderPool.rhythmGlowStrokePaint)

                                        // 3. 波前晶莹锐利前缘（初生瞬间微泛暖白高光，随扩散渐融封面主色）
                                        val leadWhiteMix = ((1f - p * 3.4f).coerceIn(0f, 1f) * 0.42f)
                                        val leadColor = if (leadWhiteMix > 0.01f) {
                                            lerp(Color(swColor), Color(0xFFFFF8EE), leadWhiteMix).toArgb()
                                        } else {
                                            swColor
                                        }
                                        shaderPool.rhythmStrokePaint.color = leadColor
                                        shaderPool.rhythmStrokePaint.strokeWidth = 1.65f * dpPx * thinFactor
                                        shaderPool.rhythmStrokePaint.alpha = (swAlpha * 255f).roundToInt().coerceIn(0, 255)
                                        nc.drawCircle(cx, cy, swR, shaderPool.rhythmStrokePaint)
                                    }

                                    // ===== L5：极坐标轨道共振星尘粒子（SCREEN 光学星点 + 星核实时 OKLab 溶色） =====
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
                                            val haloR = dotR * (if (p.layer == 2) 4.0f else 3.0f)
                                            dstRect.set(px - haloR, py - haloR, px + haloR, py + haloR)
                                            haloPaint.alpha = alphaInt
                                            if (!isCrossfading || incBank == null) {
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
                                } finally {
                                    shaderPool.clearBlendMode(shaderPool.paint)
                                    shaderPool.clearBlendMode(shaderPool.rhythmStrokePaint)
                                    shaderPool.clearBlendMode(shaderPool.rhythmGlowStrokePaint)
                                    shaderPool.clearBlendMode(shaderPool.starCorePaint)
                                }
                            } finally {
                                nc.restore()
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
                    // 无限演化深空星尘：全 Draw-Phase 双槽 OKLab 溶色（1 次星尘烘焙/歌）+ 深空夜幕校准 + SCREEN 星云 + 硬件 Scissor 裁剪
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

                        // 冷启首帧立即可绘
                        if (shaderPool.starlightCurrentBank == null) {
                            shaderPool.ensureStarlightDualSlotPalette(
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
                        val curBank = shaderPool.starlightCurrentBank ?: return@Canvas
                        val incBank = shaderPool.starlightIncomingBank
                        val midBundle = shaderPool.starlightMidBundle
                        val rawBlend = if (incBank != null) simulation.paletteTransitionProgress.coerceIn(0f, 1f) else 0f
                        val isCrossfading = incBank != null && rawBlend > 0.001f && rawBlend < 0.999f

                        val uStars = if (isCrossfading) smoothstepFloat(0.04f, 0.90f, rawBlend) else 0f
                        val uBg = if (isCrossfading) smoothstepFloat(0.12f, 1.00f, rawBlend) else 0f
                        if (isCrossfading && incBank != null) {
                            for (slot in 0 until 5) {
                                val off = slot * 3
                                shaderPool.frameStarColors[slot] = lerpOklabToArgb(curBank.starLabs, off, incBank.starLabs, off, uStars)
                            }
                        }

                        val lowBudgetStar = targetFps in 1..30
                        val highSparkle = simulation.starHighSparkle
                        val nebulaBloom = simulation.starNebulaBloom

                        drawIntoCanvas { canvas ->
                            val nc = canvas.nativeCanvas
                            nc.save()
                            nc.clipRect(0f, 0f, w, h)
                            try {
                                // 1–2. 银河丝缕星云基底：API 33+ 硬件降采样 AGSL（斜向银河尘雾带 + 暗尘裂隙 + 3 团丝缕星云 + IGN 抗色带），
                                // API 26–32 自动优雅回退为深空夜幕 + 斜向银河柔光带 + 3 团 SCREEN 星云
                                val clouds = simulation.nebulaClouds
                                val drawnNebulaByAgsl = shaderPool.drawStarlightNebulaAgslIfSupported(
                                    nativeCanvas = nc,
                                    w = w,
                                    h = h,
                                    elapsedSec = simulation.elapsedSec,
                                    clouds = clouds,
                                    rawBlend = rawBlend,
                                    nebulaBloom = nebulaBloom,
                                    highSparkle = highSparkle,
                                    lowBudget = lowBudgetStar
                                )
                                if (!drawnNebulaByAgsl) {
                                    if (!isCrossfading || incBank == null) {
                                        shaderPool.drawUnitVerticalGradient(nc, curBank.shaders.bgLinearShader, w, h, 1f)
                                    } else if (midBundle != null) {
                                        if (uBg <= 0.5f) {
                                            shaderPool.drawUnitVerticalGradient(nc, curBank.shaders.bgLinearShader, w, h, 1f)
                                            shaderPool.drawUnitVerticalGradient(nc, midBundle.bgLinearShader, w, h, uBg * 2f)
                                        } else {
                                            shaderPool.drawUnitVerticalGradient(nc, midBundle.bgLinearShader, w, h, 1f)
                                            shaderPool.drawUnitVerticalGradient(nc, incBank.shaders.bgLinearShader, w, h, (uBg - 0.5f) * 2f)
                                        }
                                    } else {
                                        shaderPool.drawUnitVerticalGradient(nc, curBank.shaders.bgLinearShader, w, h, 1f)
                                        shaderPool.drawUnitVerticalGradient(nc, incBank.shaders.bgLinearShader, w, h, uBg)
                                    }

                                    val nebulaBreath = 1f + nebulaBloom * 0.18f
                                    shaderPool.enableScreenBlend(shaderPool.paint, allowLegacyApi26 = false)
                                    try {
                                        // Canvas 降级斜向银河光带（2 道交叠柔光带营造宇宙纵深）
                                        val bandBank = if (!isCrossfading || incBank == null || uBg < 0.5f) curBank else incBank
                                        shaderPool.drawTransformedOrb(
                                            nc, bandBank.shaders.nebulaShaders[0],
                                            w * 0.48f, h * 0.44f, maxDim * 0.44f,
                                            scaleX = 2.05f, scaleY = 0.40f, rotationDeg = -28f,
                                            alphaScale = (0.48f * nebulaBreath).coerceAtMost(0.75f)
                                        )
                                        shaderPool.drawTransformedOrb(
                                            nc, bandBank.shaders.nebulaShaders[1],
                                            w * 0.54f, h * 0.56f, maxDim * 0.38f,
                                            scaleX = 1.92f, scaleY = 0.34f, rotationDeg = -26f,
                                            alphaScale = (0.40f * nebulaBreath).coerceAtMost(0.68f)
                                        )

                                        for (i in clouds.indices) {
                                            val cloud = clouds[i]
                                            val cx = w * cloud.normX
                                            val cy = h * cloud.normY
                                            val baseR = maxDim * cloud.radiusRatio
                                            val boostedCloudAlpha = (cloud.alphaScale * nebulaBreath).coerceAtMost(1f)
                                            if (!isCrossfading || incBank == null) {
                                                shaderPool.drawTransformedOrb(
                                                    nc, curBank.shaders.nebulaShaders[i],
                                                    cx, cy, baseR, cloud.scaleX, cloud.scaleY, cloud.rotationDeg, boostedCloudAlpha
                                                )
                                            } else {
                                                val uCloud = when (i) {
                                                    0 -> smoothstepFloat(0.00f, 0.80f, rawBlend)
                                                    1 -> smoothstepFloat(0.10f, 0.90f, rawBlend)
                                                    else -> smoothstepFloat(0.18f, 1.00f, rawBlend)
                                                }
                                                val bA: StarlightShaderBundle
                                                val bB: StarlightShaderBundle
                                                val localU: Float
                                                if (midBundle != null) {
                                                    if (uCloud <= 0.5f) {
                                                        bA = curBank.shaders; bB = midBundle; localU = uCloud * 2f
                                                    } else {
                                                        bA = midBundle; bB = incBank.shaders; localU = (uCloud - 0.5f) * 2f
                                                    }
                                                } else {
                                                    bA = curBank.shaders; bB = incBank.shaders; localU = uCloud
                                                }
                                                val wA = cos(localU * PI * 0.5).coerceAtLeast(0.0).pow(1.08).toFloat()
                                                val wB = sin(localU * PI * 0.5).coerceAtLeast(0.0).pow(1.08).toFloat()
                                                if (wA > 0.004f) {
                                                    shaderPool.drawTransformedOrb(
                                                        nc, bA.nebulaShaders[i],
                                                        cx, cy, baseR, cloud.scaleX, cloud.scaleY, cloud.rotationDeg, boostedCloudAlpha * wA
                                                    )
                                                }
                                                if (wB > 0.004f) {
                                                    shaderPool.drawTransformedOrb(
                                                        nc, bB.nebulaShaders[i],
                                                        cx, cy, baseR, cloud.scaleX, cloud.scaleY, cloud.rotationDeg, boostedCloudAlpha * wB
                                                    )
                                                }
                                            }
                                        }
                                    } finally {
                                        shaderPool.clearBlendMode(shaderPool.paint)
                                    }
                                }

                                // 3. 连续物理星尘粒子池（近景亮星精致四芒星芒 + 高频呼吸微闪 + SCREEN 光学叠加，0 帧堆分配）
                                val stars = simulation.stars
                                val corePaint = shaderPool.starCorePaint
                                val haloPaint = shaderPool.paint
                                val dstRect = shaderPool.starDstRect
                                haloPaint.shader = null
                                val starCountF = stars.size.toFloat().coerceAtLeast(1f)

                                shaderPool.enableScreenBlend(haloPaint, allowLegacyApi26 = false)
                                shaderPool.enableScreenBlend(corePaint, allowLegacyApi26 = false)
                                try {
                                    for (i in stars.indices) {
                                        val star = stars[i]
                                        val starAlpha = simulation.computeStarAlpha(star)
                                        if (starAlpha <= 0.01f) continue

                                        val sx = w * star.x
                                        val sy = h * star.y
                                        val sr = star.baseRadiusDp * dpPx
                                        val slot = star.colorSlot
                                        val alphaInt = (starAlpha * 255f).roundToInt().coerceIn(0, 255)
                                        val useFourPointSpike = star.layer == 2 || (star.layer == 1 && i % 3 == 0)

                                        if (useFourPointSpike) {
                                            val spikeScale = if (star.layer == 2) {
                                                5.2f + highSparkle * 1.4f
                                            } else {
                                                3.6f + highSparkle * 0.8f
                                            }
                                            val spikeR = sr * spikeScale
                                            dstRect.set(sx - spikeR, sy - spikeR, sx + spikeR, sy + spikeR)
                                            haloPaint.alpha = alphaInt
                                            if (!isCrossfading || incBank == null) {
                                                nc.drawBitmap(curBank.starSpikeBitmaps[slot], null, dstRect, haloPaint)
                                            } else {
                                                val waveThreshold = (i.toFloat() / starCountF) * 0.72f + 0.14f
                                                val bmp = if (rawBlend >= waveThreshold) {
                                                    incBank.starSpikeBitmaps[slot]
                                                } else {
                                                    curBank.starSpikeBitmaps[slot]
                                                }
                                                nc.drawBitmap(bmp, null, dstRect, haloPaint)
                                                corePaint.color = shaderPool.frameStarColors[slot]
                                                corePaint.alpha = alphaInt
                                                nc.drawCircle(sx, sy, sr * 0.82f, corePaint)
                                            }
                                        } else if (star.layer >= 1) {
                                            val haloR = sr * (2.8f + highSparkle * 0.4f)
                                            dstRect.set(sx - haloR, sy - haloR, sx + haloR, sy + haloR)
                                            haloPaint.alpha = alphaInt
                                            if (!isCrossfading || incBank == null) {
                                                nc.drawBitmap(curBank.starCompositeBitmaps[slot], null, dstRect, haloPaint)
                                            } else {
                                                val waveThreshold = (i.toFloat() / starCountF) * 0.72f + 0.14f
                                                val bmp = if (rawBlend >= waveThreshold) {
                                                    incBank.starHaloBitmaps[slot]
                                                } else {
                                                    curBank.starHaloBitmaps[slot]
                                                }
                                                nc.drawBitmap(bmp, null, dstRect, haloPaint)
                                                corePaint.color = shaderPool.frameStarColors[slot]
                                                corePaint.alpha = alphaInt
                                                nc.drawCircle(sx, sy, sr, corePaint)
                                            }
                                        } else {
                                            corePaint.color = if (isCrossfading && incBank != null) {
                                                shaderPool.frameStarColors[slot]
                                            } else {
                                                curBank.starCoreColors[slot]
                                            }
                                            corePaint.alpha = alphaInt
                                            nc.drawCircle(sx, sy, sr, corePaint)
                                        }
                                    }
                                } finally {
                                    shaderPool.clearBlendMode(haloPaint)
                                    shaderPool.clearBlendMode(corePaint)
                                }
                            } finally {
                                nc.restore()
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
