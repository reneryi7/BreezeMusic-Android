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

internal const val DEG_TO_RAD_D = PI / 180.0
internal const val OKLAB_MID_BANK_THRESHOLD = 0.16f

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

internal fun getOrBakeCoverBlurScrim(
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
internal object Api29BlendHelper {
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
internal class FluidGasBlobState(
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

