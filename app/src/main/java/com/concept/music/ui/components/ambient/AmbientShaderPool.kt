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


/**
 * 律动光晕着色器中点关键帧包（仅在互补色跨度 Δab > 0.16 时构建，0 位图分配）。
 */
internal class RhythmShaderBundle(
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
internal class RhythmPaletteBank(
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
internal class StarlightShaderBundle(
    val bgLinearShader: LinearGradient,
    val nebulaShaders: Array<RadialGradient>
)

/**
 * 暗夜星尘单套专辑色板不可变渲染包（每切一首歌仅一次性烘焙 1 组 32x32 亮星精灵，切歌期 0 重建）。
 */
internal class StarlightNebulaPaletteBank(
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
internal class AmbientShaderPool {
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

