package com.concept.music.ui.theme

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.Color as AndroidColor
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * ColorOS 16 相册风格「高透色玉质磨砂玻璃」材质层级规格：
 * - [FLOATING_CAPSULE]：悬浮胶囊（`MiniPlayerBar`、平板左侧悬浮 `BottomNavBar`、歌单/云盘/本地批量多选悬浮条）；
 * - [DOCKED_BOTTOM_BAR]：手机贴底全宽导航栏（同源背景模糊，叠层不透明度略高以确立上方悬浮条主次层次）。
 */
enum class FrostedGlassVariant {
    FLOATING_CAPSULE,
    DOCKED_BOTTOM_BAR
}

/**
 * 实时 Backdrop 共享录制状态（零第三方依赖，100% 兼容 Kotlin 1.9.24 + Compose 1.6.8）：
 * - 通过 Android 12+ (API 31+) 原生硬件 `RenderNode` **单次录制、零双绘** 捕获底层滚动内容；
 * - 支持 `Bitmap.Config.HARDWARE` 位图直通 GPU 零拷贝；
 * - 兄弟节点隔离：前景胶囊自身动画（如 30fps 黑胶旋转）**不触发** `sourceVersion` 递增，静置模糊功耗 **0 ms**；
 * - **Choreographer VSync 对齐**：滚动脏帧在下一显示帧精确投递，胶囊位置变化通过 `boundsTickState` 即时同步；
 * - **严禁自递归**：页面内悬浮多选条（如歌单详情页）必须在其列表层挂载**局部** `rememberConceptBackdropState()`，
 *   切勿直接引用包裹整个 `NavHost` 的全局 `LocalConceptBackdropState`。
 */
@Stable
class ConceptBackdropState {
    internal val mainHandler = Handler(Looper.getMainLooper())
    internal val frameTickState = mutableLongStateOf(0L)
    internal val boundsTickState = mutableLongStateOf(0L)

    @Volatile
    internal var sourceVersion: Long = 0L
        private set

    @Volatile
    internal var pendingTickPosted: Boolean = false

    @Volatile
    internal var isCaptureValid: Boolean = false

    @Volatile
    internal var sourceRootOffset: Offset = Offset.Zero

    @Volatile
    internal var sourceWidth: Int = 0

    @Volatile
    internal var sourceHeight: Int = 0

    internal var renderNodeAny: Any? = null

    private fun flushFrameTick() {
        pendingTickPosted = false
        val v = sourceVersion
        if (frameTickState.longValue != v) {
            frameTickState.longValue = v
        }
    }

    private val postTickRunnable = Runnable { flushFrameTick() }

    private val choreographerCallback = Choreographer.FrameCallback { flushFrameTick() }

    internal fun obtainSourceNodeApi31(): RenderNode? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val existing = renderNodeAny as? RenderNode
        if (existing != null) return existing
        return RenderNode("BreezeBackdropSource").also {
            it.setClipToBounds(true)
            renderNodeAny = it
        }
    }

    internal fun notifySourceRecorded() {
        sourceVersion += 1L
        isCaptureValid = true
        if (!pendingTickPosted) {
            pendingTickPosted = true
            val postedToVsync = runCatching {
                if (Looper.myLooper() != null) {
                    Choreographer.getInstance().postFrameCallback(choreographerCallback)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
            if (!postedToVsync) {
                mainHandler.post(postTickRunnable)
            }
        }
    }

    internal fun notifyBoundsChanged() {
        boundsTickState.longValue += 1L
    }

    internal fun markCaptureBypassed() {
        isCaptureValid = false
    }

    internal fun freezeLastCaptureOrBypass() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val node = renderNodeAny as? RenderNode
            if (node != null && node.hasDisplayList() && isCaptureValid) {
                // 进出全屏播放页 / 退出多选态退场动画期间冻结末帧显示列表，彻底消除瞬间闪白
                return
            }
        }
        isCaptureValid = false
    }

    fun release() {
        runCatching {
            if (Looper.myLooper() != null) {
                Choreographer.getInstance().removeFrameCallback(choreographerCallback)
            }
        }
        mainHandler.removeCallbacks(postTickRunnable)
        pendingTickPosted = false
        isCaptureValid = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (renderNodeAny as? RenderNode)?.discardDisplayList()
        }
        renderNodeAny = null
    }
}

val LocalConceptBackdropState = staticCompositionLocalOf<ConceptBackdropState?> { null }

@Composable
fun rememberConceptBackdropState(): ConceptBackdropState {
    val state = remember { ConceptBackdropState() }
    androidx.compose.runtime.DisposableEffect(state) {
        onDispose { state.release() }
    }
    return state
}

/**
 * 标记作为实时磨砂玻璃采样源的底层容器（单次录制 `drawContent()`，随后直接回放 `RenderNode`，绝不双绘）。
 */
fun Modifier.conceptBackdropSource(
    state: ConceptBackdropState,
    enabled: Boolean = true
): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        state.markCaptureBypassed()
        return this
    }
    if (!enabled) {
        state.freezeLastCaptureOrBypass()
        return this
    }
    return this
        .onGloballyPositioned { coords ->
            if (coords.isAttached) {
                val nextOffset = coords.positionInRoot()
                val prev = state.sourceRootOffset
                if (abs(prev.x - nextOffset.x) > 0.4f || abs(prev.y - nextOffset.y) > 0.4f) {
                    state.sourceRootOffset = nextOffset
                    state.notifyBoundsChanged()
                }
            }
        }
        .drawWithContent {
            val prevCanvas = drawContext.canvas
            val prevNative = prevCanvas.nativeCanvas
            val w = size.width.roundToInt()
            val h = size.height.roundToInt()
            if (!prevNative.isHardwareAccelerated || w <= 0 || h <= 0 || w > 8192 || h > 8192) {
                state.markCaptureBypassed()
                drawContent()
                return@drawWithContent
            }
            val node = state.obtainSourceNodeApi31()
            if (node == null) {
                state.markCaptureBypassed()
                drawContent()
                return@drawWithContent
            }
            val recorded = runCatching {
                node.setPosition(0, 0, w, h)
                val recordingCanvas = node.beginRecording(w, h)
                try {
                    drawContext.canvas = Canvas(recordingCanvas)
                    drawContent()
                } finally {
                    drawContext.canvas = prevCanvas
                    node.endRecording()
                }
                true
            }.getOrDefault(false)
            if (recorded && node.hasDisplayList()) {
                state.sourceWidth = w
                state.sourceHeight = h
                state.notifySourceRecorded()
                prevNative.drawRenderNode(node)
            } else {
                state.markCaptureBypassed()
                drawContent()
            }
        }
}

/**
 * 共享微颗粒单色噪点贴图（64×64, ~16KB），以 1× 原生分辨率叠加消除 8-bit 渐变色带，避免降采样放大产生糊斑。
 */
private object FrostedNoiseCache {
    @Volatile
    private var cachedBitmap: Bitmap? = null

    fun obtainShader(): BitmapShader {
        val existing = cachedBitmap
        val bmp = if (existing != null && !existing.isRecycled) {
            existing
        } else {
            val size = 64
            val pixels = IntArray(size * size)
            var seed = 0x9E3779B9.toInt()
            for (i in pixels.indices) {
                seed = seed xor (seed shl 13)
                seed = seed xor (seed ushr 17)
                seed = seed xor (seed shl 5)
                val v = (seed ushr 24) and 0xFF
                pixels[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
            Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).also {
                cachedBitmap = it
            }
        }
        return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
}

/**
 * API 33+ 单 Pass ColorOS 16 高透色玉质磨砂玻璃 AGSL RuntimeShader（OKLab 感知均匀色空间）：
 * 1. 使用标准 Rec.709 `(0.2126, 0.7152, 0.0722)` 与 Björn Ottosson OKLab 变换（`pow(max(x, 0.0), 1/3)` 兼容 AGSL 1.0）；
 * 2. 在 OKLab 中独立放大色度 `(a, b)` 并执行柔和色度上限防破色，避免传统 RGB 加法抬亮把彩色背景洗灰；
 * 3. **日间模式**：彩色封面保留高饱和柔雾水彩透色（低 `baseVeilAlpha`），仅对极暗底自适应抬升 OKLab 明度 `L` 与微增 `veil`，
 *    确保浅底清透洁白、彩底如水彩浸润、黑底呈柔雾蓝紫玉面且黑字恒清晰；
 * 4. **夜间模式**：保留深邃幽蓝烟熏质感，同时明显降低 `baseVeilAlpha` 释放霓虹封面透色，仅对极亮卡片柔压明度保白字可读；
 * 5. 移除降采样域噪点，改为最终合成阶段 1× 原生分辨率叠加微颗粒。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object ColorOsAgslGlass {
    private const val SHADER_SRC = """
        uniform shader content;
        uniform float chromaBoost;
        uniform float isDark;
        uniform float baseVeilAlpha;
        uniform float adaptiveVeilBoost;
        uniform float4 veilColor;

        float3 srgbToLinear(float3 c) {
            float3 cl = clamp(c, 0.0, 1.0);
            float3 lo = cl / 12.92;
            float3 hi = pow(max((cl + 0.055) / 1.055, float3(0.0)), float3(2.4));
            return mix(lo, hi, step(float3(0.04045), cl));
        }

        float3 linearToSrgb(float3 c) {
            float3 cl = clamp(c, 0.0, 1.0);
            float3 lo = cl * 12.92;
            float3 hi = 1.055 * pow(max(cl, float3(0.0)), float3(0.41666666)) - 0.055;
            return mix(lo, hi, step(float3(0.0031308), cl));
        }

        float3 linearSrgbToOklab(float3 rgb) {
            float l = 0.4122214708 * rgb.r + 0.5363325363 * rgb.g + 0.0514459929 * rgb.b;
            float m = 0.2119034982 * rgb.r + 0.6806995451 * rgb.g + 0.1073969566 * rgb.b;
            float s = 0.0883024619 * rgb.r + 0.2817188376 * rgb.g + 0.6299787005 * rgb.b;
            float l_ = pow(max(l, 0.0), 0.33333334);
            float m_ = pow(max(m, 0.0), 0.33333334);
            float s_ = pow(max(s, 0.0), 0.33333334);
            return float3(
                0.2104542553 * l_ + 0.7936177850 * m_ - 0.0040720468 * s_,
                1.9779984951 * l_ - 2.4285922050 * m_ + 0.4505937099 * s_,
                0.0259040371 * l_ + 0.7827717662 * m_ - 0.8086757660 * s_
            );
        }

        float3 oklabToLinearSrgb(float3 lab) {
            float l_ = lab.x + 0.3963377774 * lab.y + 0.2158037573 * lab.z;
            float m_ = lab.x - 0.1055613458 * lab.y - 0.0638541728 * lab.z;
            float s_ = lab.x - 0.0894841775 * lab.y - 1.2914855480 * lab.z;
            float l = l_ * l_ * l_;
            float m = m_ * m_ * m_;
            float s = s_ * s_ * s_;
            return float3(
                4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
                -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
                -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
            );
        }

        half4 main(float2 fragCoord) {
            half4 src = content.eval(fragCoord);
            float3 rgb = clamp(float3(src.rgb), 0.0, 1.0);
            float rec709Luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
            float3 lin = srgbToLinear(rgb);
            float3 lab = linearSrgbToOklab(lin);

            // 感知均匀色度增强 + 柔和色度软上限（保留鲜活色相、防止过曝溢色）
            float srcC = length(lab.yz);
            float2 boostedAb = lab.yz * chromaBoost;
            float maxC = isDark < 0.5 ? 0.235 : 0.245;
            float newC = length(boostedAb);
            if (newC > maxC) {
                boostedAb *= (maxC / newC);
            }

            float targetL = lab.x;
            float dynVeil = baseVeilAlpha;
            if (isDark < 0.5) {
                // 日间水彩玉质：
                // - 彩色中亮封面轻微抬升明度至通透马卡龙柔雾，同时略微降低 veil 放大透色感；
                // - 深黑星空（L < 0.58）在 OKLab 中抬升明度至 >= 0.71 且保留蓝紫色相，微增 veil 保黑字高对比。
                float darkWeight = smoothstep(0.58, 0.0, lab.x);
                float midWeight = smoothstep(0.94, 0.42, lab.x);
                targetL = max(lab.x + midWeight * 0.14, 0.76 * darkWeight + lab.x * (1.0 - darkWeight));
                targetL = mix(targetL, 0.968, smoothstep(0.88, 1.0, lab.x) * (1.0 - smoothstep(0.01, 0.08, srcC)));
                float colorRelieve = smoothstep(0.03, 0.14, srcC) * (1.0 - darkWeight * 0.65) * 0.07;
                dynVeil = clamp(baseVeilAlpha + darkWeight * adaptiveVeilBoost - colorRelieve, 0.18, 0.66);
            } else {
                // 夜间幽蓝烟熏：
                // - 保持深邃静谧的微蓝底色；
                // - 彩色封面保留柔和发光彩雾（略微减 veil）；
                // - 极亮纯白卡片（rec709Luma > 0.48）柔和压暗明度并抬升 veil 保白字舒适可读。
                float brightWeight = smoothstep(0.48, 1.0, max(lab.x, rec709Luma));
                float colorGlow = smoothstep(0.03, 0.14, srcC) * (1.0 - brightWeight * 0.5);
                targetL = mix(lab.x, min(lab.x * 0.54 + 0.12, 0.44), brightWeight);
                targetL = clamp(targetL + colorGlow * 0.045, 0.14, 0.52);
                dynVeil = clamp(baseVeilAlpha + brightWeight * adaptiveVeilBoost - colorGlow * 0.06, 0.28, 0.72);
            }

            float3 outLin = oklabToLinearSrgb(float3(clamp(targetL, 0.0, 1.0), boostedAb));
            // 色域柔和回缩：避免单通道超 1.0 或小于 0.0 造成高光色相偏移
            float grayLin = max(dot(clamp(outLin, 0.0, 2.0), float3(0.2126, 0.7152, 0.0722)), 0.0);
            float maxCh = max(max(outLin.r, outLin.g), outLin.b);
            if (maxCh > 1.0 && maxCh > grayLin + 0.0001) {
                float scaleHi = (1.0 - min(grayLin, 1.0)) / (maxCh - min(grayLin, 1.0));
                outLin = mix(float3(min(grayLin, 1.0)), outLin, clamp(scaleHi, 0.0, 1.0));
            }
            float minCh = min(min(outLin.r, outLin.g), outLin.b);
            if (minCh < 0.0 && grayLin > minCh + 0.0001) {
                float scaleLo = grayLin / (grayLin - minCh);
                outLin = mix(float3(grayLin), outLin, clamp(scaleLo, 0.0, 1.0));
            }

            float3 vibrantSrgb = linearToSrgb(outLin);
            float3 mixed = mix(vibrantSrgb, veilColor.rgb, dynVeil);
            return half4(half3(clamp(mixed, 0.0, 1.0)), 1.0h);
        }
    """

    @Volatile
    private var compilerFailed = false

    fun createGlassRenderEffect(
        blurRadiusDownsampledPx: Float,
        isDark: Boolean,
        variant: FrostedGlassVariant
    ): RenderEffect? {
        if (compilerFailed) return null
        return runCatching {
            val shader = RuntimeShader(SHADER_SRC)
            val chromaBoost = when {
                isDark && variant == FrostedGlassVariant.FLOATING_CAPSULE -> 1.72f
                isDark -> 1.54f
                variant == FrostedGlassVariant.FLOATING_CAPSULE -> 1.76f
                else -> 1.52f
            }
            val baseVeilAlpha = when {
                isDark && variant == FrostedGlassVariant.FLOATING_CAPSULE -> 0.40f
                isDark -> 0.54f
                variant == FrostedGlassVariant.FLOATING_CAPSULE -> 0.28f
                else -> 0.42f
            }
            val adaptiveVeilBoost = when {
                isDark && variant == FrostedGlassVariant.FLOATING_CAPSULE -> 0.22f
                isDark -> 0.16f
                variant == FrostedGlassVariant.FLOATING_CAPSULE -> 0.22f
                else -> 0.16f
            }
            shader.setFloatUniform("chromaBoost", chromaBoost)
            shader.setFloatUniform("isDark", if (isDark) 1f else 0f)
            shader.setFloatUniform("baseVeilAlpha", baseVeilAlpha)
            shader.setFloatUniform("adaptiveVeilBoost", adaptiveVeilBoost)
            if (isDark) {
                // 幽邃微蓝烟熏底色 (#111B2E)
                shader.setFloatUniform("veilColor", 0.067f, 0.106f, 0.180f, 1.0f)
            } else {
                // 洁净玉白微蓝底色 (#F9FBFF)，杜绝水泥灰感
                shader.setFloatUniform("veilColor", 0.976f, 0.984f, 1.000f, 1.0f)
            }
            val blur = RenderEffect.createBlurEffect(
                blurRadiusDownsampledPx,
                blurRadiusDownsampledPx,
                Shader.TileMode.MIRROR
            )
            val agsl = RenderEffect.createRuntimeShaderEffect(shader, "content")
            RenderEffect.createChainEffect(agsl, blur)
        }.onFailure {
            compilerFailed = true
        }.getOrNull()
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private class CapsuleBlurCacheHolder {
    val blurNode = RenderNode("BreezeFrostedGlass")
    var cachedSourceVersion = -1L
    var cachedRelLeft = Float.NaN
    var cachedRelTop = Float.NaN
    var cachedWidth = -1
    var cachedHeight = -1
    var cachedIsDark: Boolean? = null
    var cachedVariant: FrostedGlassVariant? = null
    var cachedBlurPxDown: Float = Float.NaN
    var cachedEffect: RenderEffect? = null
    var cachedUsesAgsl: Boolean = false
    val noisePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = FrostedNoiseCache.obtainShader()
    }
    val veilPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    val lumaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            blendMode = AndroidBlendMode.LUMINOSITY
        }
    }

    fun release() {
        blurNode.discardDisplayList()
        cachedEffect = null
    }
}

/**
 * 为悬浮胶囊或贴底导航栏赋予 ColorOS 16 风格「高透色玉质磨砂玻璃」材质：
 * - **API 33–36**：`0.33×` 降采样 `RenderEffect` 黄金半径模糊（悬浮 `22dp` / 贴底 `26dp`，保无锐边同时将彩色封面色块浓度提升 4×+）
 *   + OKLab 感知均匀色空间提色/自适应明度保护 + 1× 原生分辨率微颗粒噪点 + 窄幅边缘光学折光；
 * - **API 31–32**：`0.33×` 降采样 `createChainEffect(saturation, blur)`（先模糊再提饱和）+ `Luminosity` 柔化 + 轻盈乳白/深炭叠层 + 1× 噪点；
 * - **API 26–30 / 旁路回退**：温润玉质渐变 + 双层光学高光描边。
 */
fun Modifier.colorOsFrostedGlass(
    backdropState: ConceptBackdropState?,
    shape: Shape = RectangleShape,
    isDark: Boolean,
    variant: FrostedGlassVariant = FrostedGlassVariant.FLOATING_CAPSULE,
    blurRadiusDp: Dp = if (variant == FrostedGlassVariant.FLOATING_CAPSULE) 22.dp else 26.dp,
    showRimBorder: Boolean = true
): Modifier = composed {
    val fallbackBrush = remember(isDark, variant) {
        if (isDark) {
            val topA = if (variant == FrostedGlassVariant.FLOATING_CAPSULE) 0xE6 else 0xF2
            val botA = if (variant == FrostedGlassVariant.FLOATING_CAPSULE) 0xEC else 0xF6
            Brush.verticalGradient(
                listOf(
                    Color((topA shl 24) or 0x162236),
                    Color((botA shl 24) or 0x0F1828)
                )
            )
        } else {
            val topA = if (variant == FrostedGlassVariant.FLOATING_CAPSULE) 0xEB else 0xF4
            val botA = if (variant == FrostedGlassVariant.FLOATING_CAPSULE) 0xE4 else 0xF0
            Brush.verticalGradient(
                listOf(
                    Color((topA shl 24) or 0xFFFFFF),
                    Color((botA shl 24) or 0xF2F7FF)
                )
            )
        }
    }
    // 窄幅边缘折光高光（中间 24%..84% 完全透明，绝不全高叠白洗淡背景透色）
    val edgeSheenBrush = remember(isDark, variant) {
        if (isDark) {
            val topA = if (variant == FrostedGlassVariant.FLOATING_CAPSULE) 0.085f else 0.045f
            val botA = if (variant == FrostedGlassVariant.FLOATING_CAPSULE) 0.09f else 0.04f
            Brush.verticalGradient(
                0.00f to Color.White.copy(alpha = topA),
                0.22f to Color.Transparent,
                0.84f to Color.Transparent,
                1.00f to Color.Black.copy(alpha = botA)
            )
        } else {
            val topA = if (variant == FrostedGlassVariant.FLOATING_CAPSULE) 0.34f else 0.22f
            val botA = if (variant == FrostedGlassVariant.FLOATING_CAPSULE) 0.14f else 0.06f
            Brush.verticalGradient(
                0.00f to Color.White.copy(alpha = topA),
                0.24f to Color.Transparent,
                0.84f to Color.Transparent,
                1.00f to Color.White.copy(alpha = botA)
            )
        }
    }
    // 双层光学玻璃描边：日间外层极细冷灰锚定线（白底不糊边）+ 内层顶/底双折光亮白切面
    val outerAnchorBorderColor = remember(isDark, variant, showRimBorder) {
        if (!showRimBorder || variant == FrostedGlassVariant.DOCKED_BOTTOM_BAR) {
            null
        } else if (isDark) {
            Color(0xFF02060E).copy(alpha = 0.28f)
        } else {
            Color(0xFF0F1D33).copy(alpha = 0.085f)
        }
    }
    val innerRimBrush = remember(isDark, variant, showRimBorder) {
        if (!showRimBorder || variant == FrostedGlassVariant.DOCKED_BOTTOM_BAR) {
            null
        } else if (isDark) {
            Brush.verticalGradient(
                0.00f to Color.White.copy(alpha = 0.26f),
                0.45f to Color.White.copy(alpha = 0.08f),
                1.00f to Color(0xFF7FB4FF).copy(alpha = 0.07f)
            )
        } else {
            Brush.verticalGradient(
                0.00f to Color.White.copy(alpha = 0.95f),
                0.46f to Color.White.copy(alpha = 0.24f),
                1.00f to Color.White.copy(alpha = 0.56f)
            )
        }
    }

    val borderModifier = if (innerRimBrush != null) {
        Modifier
            .border(if (isDark) 0.75.dp else 0.9.dp, innerRimBrush, shape)
            .then(
                if (outerAnchorBorderColor != null) Modifier.border(0.5.dp, outerAnchorBorderColor, shape)
                else Modifier
            )
    } else {
        Modifier
    }

    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || backdropState == null) {
        return@composed this
            .clip(shape)
            .background(fallbackBrush)
            .then(borderModifier)
    }

    val density = LocalDensity.current
    val downscale = 0.33f
    val blurPxFull = with(density) { blurRadiusDp.toPx() }
    val blurPxDown = (blurPxFull * downscale).coerceIn(4f, 40f)
    val overscanDp = maxOf(32.dp, blurRadiusDp * 1.5f)
    val overscanPx = with(density) { overscanDp.toPx() }
    val holder = remember { CapsuleBlurCacheHolder() }
    val boundsRef = remember { arrayOf<Rect?>(null) }

    androidx.compose.runtime.DisposableEffect(holder) {
        onDispose { holder.release() }
    }

    this
        .onGloballyPositioned { coords ->
            if (coords.isAttached) {
                val next = coords.boundsInRoot()
                val prev = boundsRef[0]
                boundsRef[0] = next
                if (prev == null ||
                    abs(prev.left - next.left) > 0.4f ||
                    abs(prev.top - next.top) > 0.4f ||
                    abs(prev.width - next.width) > 0.4f ||
                    abs(prev.height - next.height) > 0.4f
                ) {
                    backdropState.notifyBoundsChanged()
                }
            }
        }
        .clip(shape)
        .drawBehind {
            // Draw-Phase 订阅滚动脏帧与位置脏帧计数（零 Compose 重组）
            @Suppress("UNUSED_VARIABLE")
            val tick = backdropState.frameTickState.longValue
            @Suppress("UNUSED_VARIABLE")
            val bTick = backdropState.boundsTickState.longValue
            val w = size.width.roundToInt()
            val h = size.height.roundToInt()
            val nc = drawContext.canvas.nativeCanvas
            val sourceNode = backdropState.renderNodeAny as? RenderNode
            val myBounds = boundsRef[0]
            if (!nc.isHardwareAccelerated ||
                !backdropState.isCaptureValid ||
                sourceNode == null ||
                !sourceNode.hasDisplayList() ||
                myBounds == null ||
                w <= 0 || h <= 0
            ) {
                drawRect(fallbackBrush)
                return@drawBehind
            }

            val relLeft = myBounds.left - backdropState.sourceRootOffset.x
            val relTop = myBounds.top - backdropState.sourceRootOffset.y
            val curVer = backdropState.sourceVersion
            val useAgsl = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

            if (holder.cachedEffect == null ||
                holder.cachedIsDark != isDark ||
                holder.cachedVariant != variant ||
                holder.cachedBlurPxDown.isNaN() ||
                abs(holder.cachedBlurPxDown - blurPxDown) > 0.25f
            ) {
                val agslEffect = if (useAgsl) {
                    ColorOsAgslGlass.createGlassRenderEffect(blurPxDown, isDark, variant)
                } else null
                holder.cachedUsesAgsl = agslEffect != null
                holder.cachedEffect = agslEffect ?: run {
                    val sat = when {
                        isDark && variant == FrostedGlassVariant.FLOATING_CAPSULE -> 1.72f
                        isDark -> 1.54f
                        variant == FrostedGlassVariant.FLOATING_CAPSULE -> 1.72f
                        else -> 1.52f
                    }
                    val cm = ColorMatrix().apply { setSaturation(sat) }
                    val satEffect = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(cm))
                    val blurEffect = RenderEffect.createBlurEffect(blurPxDown, blurPxDown, Shader.TileMode.MIRROR)
                    // createChainEffect(outer, inner)：先执行 blurEffect 再执行 satEffect，避免饱和色被模糊均值洗灰
                    RenderEffect.createChainEffect(satEffect, blurEffect)
                }
                holder.blurNode.setRenderEffect(holder.cachedEffect)
                holder.cachedIsDark = isDark
                holder.cachedVariant = variant
                holder.cachedBlurPxDown = blurPxDown
                holder.cachedSourceVersion = -1L
            }

            val needReRecord = holder.cachedSourceVersion != curVer ||
                holder.cachedWidth != w ||
                holder.cachedHeight != h ||
                abs(holder.cachedRelLeft - relLeft) > 0.4f ||
                abs(holder.cachedRelTop - relTop) > 0.4f ||
                !holder.blurNode.hasDisplayList()

            val pad = overscanPx
            val sampledW = ceil((w + pad * 2f) * downscale).toInt().coerceAtLeast(4)
            val sampledH = ceil((h + pad * 2f) * downscale).toInt().coerceAtLeast(4)

            if (needReRecord) {
                val ok = runCatching {
                    holder.blurNode.setPosition(0, 0, sampledW, sampledH)
                    holder.blurNode.setClipToBounds(true)
                    val rc = holder.blurNode.beginRecording(sampledW, sampledH)
                    try {
                        rc.drawColor(if (isDark) 0xFF0A0E17.toInt() else 0xFFF2F6FC.toInt())
                        rc.scale(downscale, downscale)
                        rc.translate(-(relLeft - pad), -(relTop - pad))
                        rc.drawRenderNode(sourceNode)
                    } finally {
                        holder.blurNode.endRecording()
                    }
                    true
                }.getOrDefault(false)
                if (!ok) {
                    drawRect(fallbackBrush)
                    return@drawBehind
                }
                holder.cachedSourceVersion = curVer
                holder.cachedRelLeft = relLeft
                holder.cachedRelTop = relTop
                holder.cachedWidth = w
                holder.cachedHeight = h
            }

            nc.save()
            nc.translate(-pad, -pad)
            nc.scale(1f / downscale, 1f / downscale)
            nc.drawRenderNode(holder.blurNode)
            nc.restore()

            if (!holder.cachedUsesAgsl) {
                // API 31–32（或 AGSL 异常回退）：轻盈 Luminosity 明度柔和对齐 + 低遮罩透色乳白/深炭叠层
                holder.lumaPaint.color = if (isDark) {
                    AndroidColor.argb(40, 17, 27, 46)
                } else {
                    AndroidColor.argb(34, 249, 251, 255)
                }
                nc.drawRect(0f, 0f, size.width, size.height, holder.lumaPaint)

                val veilA = when {
                    isDark && variant == FrostedGlassVariant.FLOATING_CAPSULE -> 122
                    isDark -> 152
                    variant == FrostedGlassVariant.FLOATING_CAPSULE -> 102
                    else -> 134
                }
                holder.veilPaint.color = if (isDark) {
                    AndroidColor.argb(veilA, 17, 27, 46)
                } else {
                    AndroidColor.argb(veilA, 249, 251, 255)
                }
                nc.drawRect(0f, 0f, size.width, size.height, holder.veilPaint)
            }

            // 窄幅上下边缘光学折光（不遮挡中部透色区）
            drawRect(edgeSheenBrush)

            // 统一以 1× 原生分辨率叠加细腻微颗粒噪点（防 8-bit 渐变色带，无 4× 放大糊斑）
            holder.noisePaint.alpha = if (isDark) 7 else 4
            nc.drawRect(0f, 0f, size.width, size.height, holder.noisePaint)
        }
        .then(borderModifier)
}
