package com.concept.music.ui.components

import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.perceptualLuminance
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.PlayMode
import androidx.compose.ui.graphics.lerp
import kotlin.math.min
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin


private enum class OpticalBlendMode {
    SRC_OVER,
    SCREEN,
    PLUS,
    MULTIPLY
}

/**
 * API 33+ 零 `pow()` 解析式 SDF 凝光导光管着色器（ColorOS 17 凝光视效 × 微风海石导光管）：
 * - 单次原生 Quad 绘制即完成：左→右渐进式光能凝聚（静谧半透尾 → 高饱和主色体 → 终段 ~25% 炽白光刃）、
 *   无分支零 `pow()` Schlick 菲涅尔上高光丝 + 下内反射弯月、Beer-Lambert 下腹微暗深度，以及
 *   前陡后缓贴边焦散追光孤波与头部能量共鸣（`headSurge`）；
 * - 零离屏 FBO、零 `saveLayer`、每帧仅 2 次原始 `setFloatUniform`（`uGeom`/`uAnim`），Java 堆分配 = 0；
 * - 独立 `@RequiresApi(33)` 容器对象保证 Android 8–12 (minSdk 26) 绝不触发 `RuntimeShader` 类验证。
 */
@RequiresApi(android.os.Build.VERSION_CODES.TIRAMISU)
private object CondensedLightWaveguideAgsl {
    private const val SHADER_SRC = """uniform float4 uGeom;
uniform float4 uAnim;
uniform float4 uPrimary;
uniform float4 uSecondary;
float sdCapsule(float2 p, float2 a, float2 b, float r) {
float2 pa = p - a;
float2 ba = b - a;
float denom = dot(ba, ba);
float h = denom > 1e-4 ? clamp(dot(pa, ba) / denom, 0.0, 1.0) : 0.0;
return length(pa - ba * h) - r;
}
half4 main(float2 fragCoord) {
float barH = uGeom.y;
float headX = uGeom.z;
float cy = uGeom.w;
if (headX <= 0.5 || barH <= 0.5) return half4(0.0);
float chase = uAnim.x;
float interact = uAnim.z;
float surge = uAnim.w;
float isLight = uPrimary.w;
float isPlaying = uSecondary.w;
float r = barH * 0.5;
float effR = min(r, headX * 0.5);
float2 a = float2(effR, cy);
float2 b = float2(max(effR, headX - effR), cy);
float d = sdCapsule(fragCoord, a, b, effR);
float cov = smoothstep(0.75, -0.75, d);
if (cov <= 0.001) return half4(0.0);
float3 cPri = uPrimary.rgb;
float3 cSec = uSecondary.rgb;
float tX = clamp(fragCoord.x / max(headX, 1.0), 0.0, 1.0);
float distFromTipPx = max(0.0, headX - fragCoord.x);
float tipSpanPx = clamp(headX * 0.34, barH * 2.2, barH * 14.0);
float tipRaw = clamp(1.0 - distFromTipPx / max(tipSpanPx, 1.0), 0.0, 1.0);
float tipCondense = tipRaw * tipRaw * (3.0 - 2.0 * tipRaw);
float tipHot = tipCondense * tipCondense;
float uY = clamp((fragCoord.y - cy) / max(effR, 1.0), -1.0, 1.0);
float rho = clamp(1.0 + d / max(effR, 1.0), 0.0, 1.0);
float nz = sqrt(max(0.0, 1.0 - rho * rho));
float om = 1.0 - nz;
float om2 = om * om;
float fresnel = 0.04 + 0.96 * (om2 * om2);
float3 seaStone = mix(cPri, cSec, smoothstep(0.06, 0.82, tX));
float whiteCondense = mix(0.84, 0.34, isLight) * tipHot + mix(0.14, 0.05, isLight) * tipCondense * interact;
float3 rgb = mix(seaStone, float3(1.0), clamp(whiteCondense, 0.0, 0.92));
float bellyShade = smoothstep(0.12, 0.88, uY) * (1.0 - fresnel);
rgb *= (1.0 - mix(0.14, 0.22, isLight) * bellyShade * (1.0 - 0.65 * tipHot));
float topSpec = fresnel * smoothstep(0.10, -0.96, uY);
float botBounce = fresnel * smoothstep(-0.15, 0.96, uY);
rgb = mix(rgb, float3(1.0), topSpec * mix(0.54, 0.68, isLight));
rgb += mix(cSec, float3(1.0), 0.50) * botBounce * mix(0.28, 0.16, isLight) * (1.0 - 0.50 * tipHot);
float prismMask = tipCondense * fresnel * mix(0.11, 0.05, isLight);
rgb += float3(0.74, 0.96, 1.0) * (prismMask * smoothstep(0.15, -0.90, uY));
rgb += float3(1.0, 0.91, 0.82) * (prismMask * smoothstep(-0.15, 0.90, uY));
float endDx = max(0.0, fragCoord.x - b.x) / max(effR, 1.0);
float endRim = smoothstep(0.35, 0.96, endDx) * smoothstep(0.28, 0.95, rho);
rgb = mix(rgb, float3(1.0), clamp(endRim * (mix(0.32, 0.22, isLight) + 0.42 * interact), 0.0, 0.85));
float waveActive = mix(0.22, 1.0, isPlaying);
float beamSpan = clamp(headX * 0.42, barH * 5.0, barH * 22.0);
float beamCenter = -beamSpan * 0.45 + (headX + beamSpan * 0.90) * chase;
float dx = (fragCoord.x - beamCenter) / max(beamSpan, 1.0);
float invSigma = dx < 0.0 ? 2.55 : 5.60;
float gArg = dx * invSigma;
float wave = exp(-0.5 * gArg * gArg) * waveActive;
float rimFocus = 0.42 + 0.78 * (rho * rho);
float3 waveTint = mix(cSec, float3(1.0), 0.42 * wave + 0.30 * tipCondense);
float3 waveEnergy = waveTint * (wave * rimFocus * mix(0.46, 0.34, isLight));
waveEnergy += mix(cSec, float3(1.0), 0.72) * (tipHot * surge * mix(0.24, 0.14, isLight));
if (isLight > 0.5) {
rgb = 1.0 - (1.0 - rgb) * (1.0 - clamp(waveEnergy, 0.0, 0.78));
} else {
rgb = min(rgb + waveEnergy, float3(1.0));
}
float baseAlpha = mix(mix(0.58, 0.78, isLight), 1.0, smoothstep(0.0, 0.88, tX) * 0.65 + tipCondense * 0.35);
float finalAlpha = cov * clamp(baseAlpha + 0.14 * interact, 0.0, 1.0);
return half4(half3(rgb * finalAlpha), half(finalAlpha));
}"""

    fun createShaderOrNull(): android.graphics.RuntimeShader? = runCatching {
        android.graphics.RuntimeShader(SHADER_SRC)
    }.getOrNull()

    fun updateColorUniforms(
        shaderObj: Any,
        accentPrimary: Color,
        accentSecondary: Color,
        useLightSurface: Boolean,
        isPlaying: Boolean
    ) {
        val shader = shaderObj as android.graphics.RuntimeShader
        shader.setFloatUniform(
            "uPrimary",
            accentPrimary.red,
            accentPrimary.green,
            accentPrimary.blue,
            if (useLightSurface) 1f else 0f
        )
        shader.setFloatUniform(
            "uSecondary",
            accentSecondary.red,
            accentSecondary.green,
            accentSecondary.blue,
            if (isPlaying) 1f else 0f
        )
    }

    fun updateFrameUniforms(
        shaderObj: Any,
        paint: android.graphics.Paint,
        topY: Float,
        barH: Float,
        headX: Float,
        centerY: Float,
        chasingPhase: Float,
        pulseFactor: Float,
        interactBlend: Float,
        headSurge: Float
    ) {
        val shader = shaderObj as android.graphics.RuntimeShader
        shader.setFloatUniform("uGeom", topY, barH, headX, centerY)
        shader.setFloatUniform("uAnim", chasingPhase, pulseFactor, interactBlend, headSurge)
        // 零分配引用同步，避免部分 ROM Skia Paint Shader 指针陈旧缓存
        paint.shader = shader
    }
}

private class CometTailNativeRenderCache {
    companion object {
        // 6-bit RGB 量化步长 + ~30Hz (33ms) 节流：在 480ms 切歌溶色期内保持肉眼无感平滑，
        // 持久复用 Matrix / RectF / 三 Path / Paint / AGSL Shader 零每帧销毁重建，并在色变稳定后精确落位最终目标色。
        private const val RGB_QUANTIZE_MASK: Int = 0xFFFCFCFC.toInt()
        private const val MIN_SHADER_UPDATE_INTERVAL_NANOS: Long = 33_000_000L
    }

    val matrix = android.graphics.Matrix()
    val rectF = android.graphics.RectF()
    val outerPath = android.graphics.Path()
    val innerPath = android.graphics.Path()
    val fillClipPath = android.graphics.Path()
    val glintPath = android.graphics.Path()

    private val xferScreen = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SCREEN)
    private val xferPlus = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD)
    private val xferMultiply = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.MULTIPLY)

    val agslWaveguidePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    val forwardBleedPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    val progressPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    val fresnelProfilePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    val chasingBeamPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    val outerTailPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    val innerTailPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    val stardustGlowPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    val stardustCorePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    val tipGlintPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    val tipShadowPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    val headHaloPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }

    var waveguideAgslShader: Any? = null
        private set
    private var agslInitAttempted: Boolean = false

    var forwardBleedShader: android.graphics.LinearGradient? = null
        private set
    var progressShader: android.graphics.LinearGradient? = null
        private set
    var fresnelProfileShader: android.graphics.LinearGradient? = null
        private set
    var chasingBeamShader: android.graphics.LinearGradient? = null
        private set
    var outerTailShader: android.graphics.LinearGradient? = null
        private set
    var innerTailShader: android.graphics.LinearGradient? = null
        private set
    var tipShadowShader: android.graphics.LinearGradient? = null
        private set
    var headHaloShader: android.graphics.RadialGradient? = null
        private set

    private var initialized: Boolean = false
    private var lastUseLightSurface: Boolean = false
    private var lastIsPlayingForAgsl: Boolean = false
    private var lastPrimaryExactArgb: Int = 0
    private var lastSecondaryExactArgb: Int = 0
    private var lastPrimaryQuantArgb: Int = 0
    private var lastSecondaryQuantArgb: Int = 0
    private var lastShaderUpdateNanos: Long = 0L

    private fun applyBlend(paint: android.graphics.Paint, mode: OpticalBlendMode) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            paint.blendMode = when (mode) {
                OpticalBlendMode.SRC_OVER -> android.graphics.BlendMode.SRC_OVER
                OpticalBlendMode.SCREEN -> android.graphics.BlendMode.SCREEN
                OpticalBlendMode.PLUS -> android.graphics.BlendMode.PLUS
                OpticalBlendMode.MULTIPLY -> android.graphics.BlendMode.MULTIPLY
            }
        } else {
            paint.xfermode = when (mode) {
                OpticalBlendMode.SRC_OVER -> null
                OpticalBlendMode.SCREEN -> xferScreen
                OpticalBlendMode.PLUS -> xferPlus
                OpticalBlendMode.MULTIPLY -> xferMultiply
            }
        }
    }

    fun ensureAgslWaveguide(): Any? {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return null
        if (!agslInitAttempted) {
            agslInitAttempted = true
            waveguideAgslShader = CondensedLightWaveguideAgsl.createShaderOrNull()
        }
        return waveguideAgslShader
    }

    fun syncAgslPlayingFlagIfNeeded(
        accentPrimary: Color,
        accentSecondary: Color,
        useLightSurface: Boolean,
        isPlaying: Boolean
    ) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return
        val shader = waveguideAgslShader ?: return
        if (lastIsPlayingForAgsl != isPlaying) {
            lastIsPlayingForAgsl = isPlaying
            CondensedLightWaveguideAgsl.updateColorUniforms(
                shaderObj = shader,
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                useLightSurface = useLightSurface,
                isPlaying = isPlaying
            )
        }
    }

    fun needsExactColorSync(
        accentPrimary: Color,
        accentSecondary: Color,
        useLightSurface: Boolean
    ): Boolean {
        if (!initialized) return false
        return lastUseLightSurface != useLightSurface ||
            lastPrimaryExactArgb != accentPrimary.toArgb() ||
            lastSecondaryExactArgb != accentSecondary.toArgb()
    }

    fun ensureShaders(
        accentPrimary: Color,
        accentSecondary: Color,
        useLightSurface: Boolean,
        isPlaying: Boolean = true,
        forceExact: Boolean = false
    ) {
        val pExact = accentPrimary.toArgb()
        val sExact = accentSecondary.toArgb()
        if (initialized &&
            lastUseLightSurface == useLightSurface &&
            lastPrimaryExactArgb == pExact &&
            lastSecondaryExactArgb == sExact
        ) {
            syncAgslPlayingFlagIfNeeded(accentPrimary, accentSecondary, useLightSurface, isPlaying)
            return
        }
        val pQuant = pExact and RGB_QUANTIZE_MASK
        val sQuant = sExact and RGB_QUANTIZE_MASK
        val nowNanos = System.nanoTime()
        if (!forceExact && initialized && lastUseLightSurface == useLightSurface) {
            if (pQuant == lastPrimaryQuantArgb && sQuant == lastSecondaryQuantArgb) {
                syncAgslPlayingFlagIfNeeded(accentPrimary, accentSecondary, useLightSurface, isPlaying)
                return
            }
            if ((nowNanos - lastShaderUpdateNanos) < MIN_SHADER_UPDATE_INTERVAL_NANOS) {
                return
            }
        }

        initialized = true
        lastUseLightSurface = useLightSurface
        lastIsPlayingForAgsl = isPlaying
        lastPrimaryExactArgb = pExact
        lastSecondaryExactArgb = sExact
        lastPrimaryQuantArgb = pQuant
        lastSecondaryQuantArgb = sQuant
        lastShaderUpdateNanos = nowNanos

        // 同步 API 33+ AGSL 颜色 Uniform（受同一 6-bit 量化 + 30Hz 节流保护）
        ensureAgslWaveguide()?.let { shader ->
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                CondensedLightWaveguideAgsl.updateColorUniforms(
                    shaderObj = shader,
                    accentPrimary = accentPrimary,
                    accentSecondary = accentSecondary,
                    useLightSurface = useLightSurface,
                    isPlaying = isPlaying
                )
            }
        }

        // 深浅双态硬件混合管线：零 saveLayer，彻底消除暗色泛白发灰与浅色白底隐身
        applyBlend(forwardBleedPaint, if (useLightSurface) OpticalBlendMode.SRC_OVER else OpticalBlendMode.SCREEN)
        applyBlend(chasingBeamPaint, if (useLightSurface) OpticalBlendMode.SCREEN else OpticalBlendMode.PLUS)
        applyBlend(outerTailPaint, if (useLightSurface) OpticalBlendMode.SRC_OVER else OpticalBlendMode.SCREEN)
        applyBlend(innerTailPaint, if (useLightSurface) OpticalBlendMode.SRC_OVER else OpticalBlendMode.PLUS)
        applyBlend(stardustGlowPaint, if (useLightSurface) OpticalBlendMode.SRC_OVER else OpticalBlendMode.PLUS)
        applyBlend(stardustCorePaint, if (useLightSurface) OpticalBlendMode.SRC_OVER else OpticalBlendMode.PLUS)
        applyBlend(tipGlintPaint, if (useLightSurface) OpticalBlendMode.SRC_OVER else OpticalBlendMode.PLUS)
        applyBlend(headHaloPaint, if (useLightSurface) OpticalBlendMode.SRC_OVER else OpticalBlendMode.SCREEN)
        applyBlend(tipShadowPaint, OpticalBlendMode.MULTIPLY)

        val tailTipHighlight = if (useLightSurface) {
            lerp(accentSecondary, Color.White, 0.36f)
        } else {
            Color.White
        }

        // 点缀 ③ 未播玻璃管近前沿微透射导光（~12dp 极轻柔指数衰减，让已播与未播成为一整根连贯导光管）
        forwardBleedShader = android.graphics.LinearGradient(
            0f, 0f, 1f, 0f,
            if (useLightSurface) {
                intArrayOf(
                    accentSecondary.copy(alpha = 0.22f).toArgb(),
                    accentPrimary.copy(alpha = 0.08f).toArgb(),
                    android.graphics.Color.TRANSPARENT
                )
            } else {
                intArrayOf(
                    lerp(accentSecondary, Color.White, 0.62f).copy(alpha = 0.26f).toArgb(),
                    accentSecondary.copy(alpha = 0.09f).toArgb(),
                    android.graphics.Color.TRANSPARENT
                )
            },
            floatArrayOf(0.00f, 0.42f, 1.00f),
            android.graphics.Shader.TileMode.CLAMP
        ).also { forwardBleedPaint.shader = it }

        // 浅色表面前沿「渐变阴影衬托高光」微接触影（无圆点时锚定前沿立体感）
        tipShadowShader = android.graphics.LinearGradient(
            0f, 0f, 1f, 0f,
            intArrayOf(
                android.graphics.Color.TRANSPARENT,
                accentPrimary.copy(alpha = if (useLightSurface) 0.16f else 0f).toArgb(),
                android.graphics.Color.TRANSPARENT
            ),
            floatArrayOf(0.00f, 0.80f, 1.00f),
            android.graphics.Shader.TileMode.CLAMP
        ).also { tipShadowPaint.shader = it }

        // Tier 2/3 (API 26–32 & AGSL 回退) ColorOS 17 左→右渐进式凝光色带
        val progressColors = if (useLightSurface) {
            intArrayOf(
                accentPrimary.copy(alpha = 0.74f).toArgb(),
                lerp(accentPrimary, accentSecondary, 0.48f).copy(alpha = 0.94f).toArgb(),
                accentSecondary.copy(alpha = 0.98f).toArgb(),
                lerp(accentSecondary, Color.White, 0.28f).toArgb()
            )
        } else {
            intArrayOf(
                accentPrimary.copy(alpha = 0.56f).toArgb(),
                lerp(accentPrimary, accentSecondary, 0.52f).copy(alpha = 0.86f).toArgb(),
                lerp(accentSecondary, Color.White, 0.34f).copy(alpha = 0.96f).toArgb(),
                Color.White.copy(alpha = 0.98f).toArgb()
            )
        }
        progressShader = android.graphics.LinearGradient(
            0f, 0f, 1f, 0f,
            progressColors,
            floatArrayOf(0.00f, 0.54f, 0.84f, 1.00f),
            android.graphics.Shader.TileMode.CLAMP
        ).also { progressPaint.shader = it }

        // Tier 2 垂直单位空间 6-stop 圆柱菲涅尔折射剖面（上刀锋高光丝 → 中腹清透无雾 → 下微暗深度 → 底内反射弯月）
        fresnelProfileShader = android.graphics.LinearGradient(
            0f, 0f, 0f, 1f,
            if (useLightSurface) {
                intArrayOf(
                    Color.White.copy(alpha = 0.62f).toArgb(),
                    Color.White.copy(alpha = 0.14f).toArgb(),
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT,
                    Color(0xFF0A1424).copy(alpha = 0.18f).toArgb(),
                    Color.White.copy(alpha = 0.36f).toArgb()
                )
            } else {
                intArrayOf(
                    Color.White.copy(alpha = 0.50f).toArgb(),
                    Color.White.copy(alpha = 0.10f).toArgb(),
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT,
                    Color(0xFF040A14).copy(alpha = 0.14f).toArgb(),
                    lerp(accentSecondary, Color.White, 0.45f).copy(alpha = 0.28f).toArgb()
                )
            },
            floatArrayOf(0.00f, 0.18f, 0.42f, 0.68f, 0.86f, 1.00f),
            android.graphics.Shader.TileMode.CLAMP
        ).also { fresnelProfilePaint.shader = it }

        // Tier 2 非对称凝光追光孤波（前陡后缓 + 高饱和色光，配 PLUS/SCREEN 绝不洗白底色）
        chasingBeamShader = android.graphics.LinearGradient(
            0f, 0f, 1f, 0f,
            if (useLightSurface) {
                intArrayOf(
                    android.graphics.Color.TRANSPARENT,
                    accentSecondary.copy(alpha = 0.16f).toArgb(),
                    lerp(accentSecondary, Color.White, 0.48f).copy(alpha = 0.54f).toArgb(),
                    lerp(accentSecondary, Color.White, 0.66f).copy(alpha = 0.64f).toArgb(),
                    accentSecondary.copy(alpha = 0.22f).toArgb(),
                    android.graphics.Color.TRANSPARENT
                )
            } else {
                intArrayOf(
                    android.graphics.Color.TRANSPARENT,
                    accentPrimary.copy(alpha = 0.12f).toArgb(),
                    accentSecondary.copy(alpha = 0.36f).toArgb(),
                    lerp(accentSecondary, Color.White, 0.48f).copy(alpha = 0.52f).toArgb(),
                    accentSecondary.copy(alpha = 0.20f).toArgb(),
                    android.graphics.Color.TRANSPARENT
                )
            },
            floatArrayOf(0.00f, 0.28f, 0.62f, 0.78f, 0.90f, 1.00f),
            android.graphics.Shader.TileMode.CLAMP
        ).also { chasingBeamPaint.shader = it }

        // 原版标志性水滴外层羽化光流（暗色 SCREEN 澄澈发光，浅色零掺白高纯度；前沿 0.86 处达峰并在 1.00 透明收口，形成 ColorOS 17 利落亮度悬崖）
        outerTailShader = android.graphics.LinearGradient(
            0f, 0f, 1f, 0f,
            if (useLightSurface) {
                intArrayOf(
                    android.graphics.Color.TRANSPARENT,
                    accentPrimary.copy(alpha = 0.12f).toArgb(),
                    accentSecondary.copy(alpha = 0.26f).toArgb(),
                    accentPrimary.copy(alpha = 0.36f).toArgb(),
                    android.graphics.Color.TRANSPARENT
                )
            } else {
                intArrayOf(
                    android.graphics.Color.TRANSPARENT,
                    accentPrimary.copy(alpha = 0.14f).toArgb(),
                    accentSecondary.copy(alpha = 0.32f).toArgb(),
                    lerp(accentSecondary, Color.White, 0.45f).copy(alpha = 0.46f).toArgb(),
                    android.graphics.Color.TRANSPARENT
                )
            },
            floatArrayOf(0.00f, 0.34f, 0.70f, 0.88f, 1.00f),
            android.graphics.Shader.TileMode.CLAMP
        ).also { outerTailPaint.shader = it }

        // 原版标志性水滴内层凝光晶核尾（暗色 PLUS 加色汇聚至前沿，浅色纯净高亮）
        innerTailShader = android.graphics.LinearGradient(
            0f, 0f, 1f, 0f,
            if (useLightSurface) {
                intArrayOf(
                    android.graphics.Color.TRANSPARENT,
                    accentPrimary.copy(alpha = 0.36f).toArgb(),
                    accentSecondary.copy(alpha = 0.74f).toArgb(),
                    tailTipHighlight.copy(alpha = 0.92f).toArgb()
                )
            } else {
                intArrayOf(
                    android.graphics.Color.TRANSPARENT,
                    accentPrimary.copy(alpha = 0.22f).toArgb(),
                    accentSecondary.copy(alpha = 0.50f).toArgb(),
                    lerp(accentSecondary, Color.White, 0.74f).copy(alpha = 0.78f).toArgb()
                )
            },
            floatArrayOf(0.00f, 0.44f, 0.82f, 1.00f),
            android.graphics.Shader.TileMode.CLAMP
        ).also { innerTailPaint.shader = it }

        // 前沿扁长焦散柔晕（配合各向异性椭圆矩阵，还原 ColorOS 17 无圆点水平凝光晕雾）
        headHaloShader = android.graphics.RadialGradient(
            0f, 0f, 1f,
            if (useLightSurface) {
                intArrayOf(
                    accentPrimary.copy(alpha = 0.44f).toArgb(),
                    accentSecondary.copy(alpha = 0.24f).toArgb(),
                    accentPrimary.copy(alpha = 0.08f).toArgb(),
                    android.graphics.Color.TRANSPARENT
                )
            } else {
                intArrayOf(
                    Color.White.copy(alpha = 0.78f).toArgb(),
                    lerp(accentSecondary, Color.White, 0.56f).copy(alpha = 0.44f).toArgb(),
                    accentPrimary.copy(alpha = 0.16f).toArgb(),
                    android.graphics.Color.TRANSPARENT
                )
            },
            floatArrayOf(0.00f, 0.34f, 0.70f, 1.00f),
            android.graphics.Shader.TileMode.CLAMP
        ).also { headHaloPaint.shader = it }
    }
}

/**
 * 复用原生 Path 构筑极细四芒微风星芒（凹弧菱星，零堆分配，不张扬不突兀）
 */
private fun buildFourPointMicroStarPath(
    path: android.graphics.Path,
    cx: Float,
    cy: Float,
    leftRx: Float,
    rightRx: Float,
    ry: Float,
    waist: Float
) {
    path.rewind()
    path.moveTo(cx, cy - ry)
    path.quadTo(cx + waist, cy - waist, cx + rightRx, cy)
    path.quadTo(cx + waist, cy + waist, cx, cy + ry)
    path.quadTo(cx - waist, cy + waist, cx - leftRx, cy)
    path.quadTo(cx - waist, cy - waist, cx, cy - ry)
    path.close()
}

/**
 * 微风凝光彗星进度条 (CometTailProgressBar · 无圆点纯净凝光 × 原版彗星灵魂融合版):
 * - **无圆点纯凝光前沿**：彻底移除突兀的头部圆圈，前沿由渐进式炽白光刃与齐平收束于导光管内的内层水滴彗尾自然收口，
 *   配合各向异性水平扁长焦散柔雾，兼得 ColorOS 17 实拍的纤雅利落与微风原版水滴彗尾诗意；
 * - **四处克制光学微点缀（不张扬、零突兀）**：
 *   1. 未播玻璃管近前沿 `~12dp` 微透射导光，使已播与未播连为一体；
 *   2. API 33+ 零 `pow()` AGSL 前沿极轻海石微色散光缘（~11%）与拖动内弯月镜面弧；
 *   3. 前沿极细微风四芒星芒（随追光抵头 `headSurge` 轻闪，拖动时平滑隐去）；
 *   4. 6 枚错落微晶星尘（4 枚针尖微尘 + 2 枚极小柔和闪烁四芒微星，拖动时淡退至 22%）；
 * - **克制比例与 120Hz 零分配**：常态 `4.4dp` → 拖动 `6.8dp`，0 `saveLayer`、0 每帧堆/JNI 分配、暂停/离屏严格 0-FPS 停帧。
 */
@Composable
internal fun CometTailProgressBar(
    fraction: Float,
    isPlaying: Boolean,
    isInteracting: Boolean,
    currentTimeText: String,
    totalTimeText: String,
    climaxStartFrac: Float,
    climaxEndFrac: Float,
    highlightClimaxRange: Boolean,
    accentPrimary: Color = ConceptPrimary,
    accentSecondary: Color = ConceptCyanAccent,
    compact: Boolean = false,
    animateEffect: Boolean = true,
    useLightSurface: Boolean = false,
    trackBaseColor: Color? = null,
    scrubPillBgColor: Color? = null,
    scrubPillTextColor: Color = Color.White,
    fractionProvider: (() -> Float)? = null,
    onDragStart: (Float) -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit = onDragEnd
) {
    val isScreenVisible = com.concept.music.ui.theme.rememberIsScreenActiveAndVisible()
    val isReducedMotion = com.concept.music.ui.theme.LocalReducedMotionEnabled.current
    val cometHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val shouldAnimateComet = isPlaying && animateEffect && isScreenVisible && !isReducedMotion
    val isLegacyGpu = android.os.Build.VERSION.SDK_INT <= 30
    val runCometInfiniteAnim = shouldAnimateComet
    val runStardustAndWaveAnim = shouldAnimateComet && !isLegacyGpu
    val currentOnDragStart by rememberUpdatedState { frac: Float ->
        cometHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
        onDragStart(frac)
    }
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnDragCancel by rememberUpdatedState(onDragCancel)

    // 克制纤雅的 ColorOS 17 实测比例：常态 4.4dp → 拖动 6.8dp（~1.55×，精致跟手不臃肿）
    val trackHeightDpState = animateDpAsState(
        targetValue = if (compact) {
            if (isInteracting) 4.8.dp else 3.0.dp
        } else {
            if (isInteracting) 6.8.dp else 4.4.dp
        },
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMedium
        ),
        label = "condensedCometTrackHeight"
    )
    val interactBlendState = animateFloatAsState(
        targetValue = if (isInteracting) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.74f,
            stiffness = Spring.StiffnessMedium
        ),
        label = "condensedCometInteractBlend"
    )

    // 指尖轻柔微涟漪（按下起拖与松手落位瞬间各释放一次 380ms，结束后归 1f 严格 0 FPS）
    val rippleProgress = remember { Animatable(1f) }
    var hasObservedInteracting by remember { mutableStateOf(false) }
    LaunchedEffect(isInteracting, isReducedMotion) {
        if (!hasObservedInteracting) {
            hasObservedInteracting = true
            return@LaunchedEffect
        }
        if (isReducedMotion) {
            rippleProgress.snapTo(1f)
            return@LaunchedEffect
        }
        rippleProgress.snapTo(0f)
        rippleProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing)
        )
    }

    // 120Hz 零重组：无限动画状态仅在 Canvas Draw-Phase 读取；暂停/离屏/减弱动态时彻底停帧 0 FPS
    val cometPulseState: State<Float>
    val stardustPhaseState: State<Float>
    val chasingBeamPhaseState: State<Float>
    if (runCometInfiniteAnim) {
        val infiniteTransition = rememberInfiniteTransition(label = "cometCondensedOptics")
        cometPulseState = infiniteTransition.animateFloat(
            initialValue = 0.92f,
            targetValue = 1.10f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1350, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "cometBreath"
        )
        stardustPhaseState = if (runStardustAndWaveAnim) {
            infiniteTransition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1500, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "stardustPhase"
            )
        } else {
            remember { mutableFloatStateOf(0f) }
        }
        chasingBeamPhaseState = if (runStardustAndWaveAnim) {
            infiniteTransition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 2500, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "condensedChasingWave"
            )
        } else {
            remember { mutableFloatStateOf(0.86f) }
        }
    } else {
        cometPulseState = remember { mutableFloatStateOf(1.0f) }
        stardustPhaseState = remember { mutableFloatStateOf(0f) }
        chasingBeamPhaseState = remember { mutableFloatStateOf(0.86f) }
    }

    // 持久复用原生对象与 AGSL Shader，切歌溶色 6-bit 量化 + 30Hz 节流 + 48ms 稳态精确回落
    val cometNativeCache = remember { CometTailNativeRenderCache() }
    val shaderSyncRevision = remember { mutableIntStateOf(0) }
    val latestAccentPrimary by rememberUpdatedState(accentPrimary)
    val latestAccentSecondary by rememberUpdatedState(accentSecondary)
    val latestUseLightSurface by rememberUpdatedState(useLightSurface)
    val latestTrackBaseColor by rememberUpdatedState(trackBaseColor)
    val latestFraction by rememberUpdatedState(fraction)
    val latestFractionProvider by rememberUpdatedState(fractionProvider)
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    LaunchedEffect(accentPrimary, accentSecondary, useLightSurface) {
        kotlinx.coroutines.delay(48L)
        if (cometNativeCache.needsExactColorSync(accentPrimary, accentSecondary, useLightSurface)) {
            cometNativeCache.ensureShaders(
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                useLightSurface = useLightSurface,
                isPlaying = latestIsPlaying,
                forceExact = true
            )
            shaderSyncRevision.intValue++
        }
    }

    var containerWidthPx by remember { mutableIntStateOf(0) }
    var pillWidthPx by remember { mutableIntStateOf(0) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (compact) 24.dp else 44.dp)
            .onSizeChanged { sz ->
                if (sz.width != containerWidthPx) containerWidthPx = sz.width
            }
            .steplessHorizontalScrubGesture(
                onScrubStart = { startF -> currentOnDragStart(startF) },
                onScrubMove = { moveF -> currentOnDrag(moveF) },
                onScrubEnd = { currentOnDragEnd() },
                onScrubCancel = { currentOnDragCancel() }
            ),
        contentAlignment = Alignment.Center
    ) {
        // 1:1 跟手指尖水平追踪时间浮岛药丸（Draw-Phase 位移，零重组、自动避让左右边界）
        AnimatedVisibility(
            visible = isInteracting,
            enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.86f),
            exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.86f),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = if (compact) (-10).dp else (-12).dp)
        ) {
            Surface(
                shape = CircleShape,
                color = scrubPillBgColor ?: Color(0xE8121B2B),
                contentColor = scrubPillTextColor,
                border = androidx.compose.foundation.BorderStroke(
                    width = 0.6.dp,
                    color = if (useLightSurface) {
                        accentPrimary.copy(alpha = 0.22f)
                    } else {
                        Color.White.copy(alpha = 0.18f)
                    }
                ),
                modifier = Modifier
                    .onSizeChanged { sz ->
                        if (sz.width != pillWidthPx) pillWidthPx = sz.width
                    }
                    .graphicsLayer {
                        val cw = containerWidthPx.toFloat()
                        if (cw > 2f) {
                            val padPx = 4.dp.toPx()
                            val trackW = (cw - padPx * 2f).coerceAtLeast(1f)
                            val liveF = (latestFractionProvider?.invoke() ?: latestFraction).coerceIn(0f, 1f)
                            val headXInBox = padPx + trackW * liveF
                            val maxShift = ((cw - pillWidthPx.toFloat()) / 2f - 4.dp.toPx()).coerceAtLeast(0f)
                            translationX = (headXInBox - cw / 2f).coerceIn(-maxShift, maxShift)
                        }
                    }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .drawBehind {
                                drawCircle(color = lerp(latestAccentPrimary, latestAccentSecondary, 0.55f))
                            }
                    )
                    Text(
                        text = "$currentTimeText / $totalTimeText",
                        color = scrubPillTextColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        val climaxTint = remember(useLightSurface) {
            if (useLightSurface) Color(0xFFD48806) else VipGold
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
                .height(if (compact) 20.dp else 36.dp)
        ) {
            @Suppress("UNUSED_VARIABLE")
            val syncRev = shaderSyncRevision.intValue
            val drawAccentPrimary = latestAccentPrimary
            val drawAccentSecondary = latestAccentSecondary
            val drawLightSurface = latestUseLightSurface
            val drawPlaying = latestIsPlaying

            val w = size.width
            val h = size.height
            if (w <= 2f || h <= 2f) return@Canvas
            val centerY = h / 2f
            val barH = trackHeightDpState.value.toPx().coerceIn(2f, h)
            val barRadius = CornerRadius(barH / 2f, barH / 2f)
            val topY = centerY - barH / 2f
            val interactBlend = interactBlendState.value.coerceIn(0f, 1f)

            // L1. 静谧微玻璃底轨（深色温润通透不抢戏；浅色带顶部微暗凹槽阴影 + 底部接光边防发虚）
            val resolvedTrackBg = latestTrackBaseColor?.let { base ->
                val boosted = (base.alpha * (1f + 0.35f * interactBlend)).coerceAtMost(0.30f)
                base.copy(alpha = boosted)
            } ?: if (drawLightSurface) {
                Color(0xFF0F172A).copy(alpha = 0.10f + 0.05f * interactBlend)
            } else {
                Color.White.copy(alpha = 0.13f + 0.07f * interactBlend)
            }

            drawRoundRect(
                color = resolvedTrackBg,
                topLeft = Offset(0f, topY),
                size = Size(w, barH),
                cornerRadius = barRadius
            )
            val edgeInset = (barH * 0.40f).coerceAtMost(w * 0.2f)
            val edgeLen = (w - edgeInset * 2f).coerceAtLeast(0f)
            if (edgeLen > 2f) {
                if (drawLightSurface) {
                    val grooveH = (0.65.dp.toPx()).coerceAtMost(barH * 0.22f)
                    drawRoundRect(
                        color = Color(0xFF0F172A).copy(alpha = 0.10f + 0.04f * interactBlend),
                        topLeft = Offset(edgeInset, topY + 0.25.dp.toPx()),
                        size = Size(edgeLen, grooveH),
                        cornerRadius = CornerRadius(grooveH / 2f, grooveH / 2f),
                        blendMode = BlendMode.Multiply
                    )
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.56f),
                        topLeft = Offset(edgeInset, topY + barH - grooveH),
                        size = Size(edgeLen, grooveH),
                        cornerRadius = CornerRadius(grooveH / 2f, grooveH / 2f)
                    )
                } else {
                    val sheenH = (0.55.dp.toPx()).coerceAtMost(barH * 0.18f)
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.07f + 0.05f * interactBlend),
                        topLeft = Offset(edgeInset, topY + 0.3.dp.toPx()),
                        size = Size(edgeLen, sheenH),
                        cornerRadius = CornerRadius(sheenH / 2f, sheenH / 2f)
                    )
                }
            }

            // L2. 30s 副歌高潮琥珀凝光标示段
            if (climaxEndFrac > climaxStartFrac) {
                val cStart = (w * climaxStartFrac).coerceIn(0f, w)
                val cWidth = (w * (climaxEndFrac - climaxStartFrac)).coerceIn(4f, (w - cStart).coerceAtLeast(4f))
                if (highlightClimaxRange) {
                    drawRoundRect(
                        color = climaxTint.copy(alpha = if (drawLightSurface) 0.22f else 0.26f),
                        topLeft = Offset(cStart, centerY - barH * 0.96f),
                        size = Size(cWidth, barH * 1.92f),
                        cornerRadius = CornerRadius(barH, barH),
                        blendMode = if (drawLightSurface) BlendMode.SrcOver else BlendMode.Screen
                    )
                }
                drawRoundRect(
                    color = climaxTint.copy(alpha = if (highlightClimaxRange) 0.88f else 0.50f),
                    topLeft = Offset(cStart, topY),
                    size = Size(cWidth, barH),
                    cornerRadius = barRadius
                )
            }

            cometNativeCache.ensureShaders(
                accentPrimary = drawAccentPrimary,
                accentSecondary = drawAccentSecondary,
                useLightSurface = drawLightSurface,
                isPlaying = drawPlaying
            )

            val liveFraction = (fractionProvider?.invoke() ?: fraction).coerceIn(0f, 1f)
            val headX = (w * liveFraction).coerceIn(0f, w)
            val headCenter = Offset(headX, centerY)
            val pulseFactor = (if (drawPlaying) cometPulseState.value else 1f).coerceIn(0.90f, 1.12f)
            val currentStardustPhase = stardustPhaseState.value
            val chasingPhase = chasingBeamPhaseState.value
            val rippleP = rippleProgress.value.coerceIn(0f, 1f)

            // 追光波抵达前沿时向彗星光核平滑注入能量（凝光共鸣 headSurge）
            val headSurge = if (runStardustAndWaveAnim && chasingPhase > 0.76f) {
                val t = ((chasingPhase - 0.76f) / 0.24f).coerceIn(0f, 1f)
                val s = sin(t * PI.toFloat())
                s * s
            } else {
                0f
            }

            // 无圆点纯凝光前沿：所有光学尺寸围绕轨道自身高度 barH 优雅收敛，彻底告别突兀外挂圆珠
            val nc = drawContext.canvas.nativeCanvas
            val sm = cometNativeCache.matrix
            val rf = cometNativeCache.rectF
            val barHalfH = barH * 0.5f

            // L2.5 指尖微涟漪（仅按下/松手 380ms 内绘制，结束后严格 0 FPS）
            if (rippleP < 0.999f) {
                val maxRippleR = (if (compact) 12.dp else 18.dp).toPx()
                val curRippleR = (barHalfH * 1.25f) + (maxRippleR - barHalfH * 1.25f) * rippleP
                val rippleAlpha = ((1f - rippleP) * cos(rippleP * PI.toFloat() * 0.5f) * (if (drawLightSurface) 0.44f else 0.56f))
                    .coerceIn(0f, 0.60f)
                val rippleStroke = ((1.7f - 1.1f * rippleP).dp.toPx()).coerceAtLeast(0.7f)
                val rippleBlend = if (drawLightSurface) BlendMode.SrcOver else BlendMode.Screen
                drawCircle(
                    color = (if (drawLightSurface) drawAccentPrimary else lerp(drawAccentSecondary, Color.White, 0.55f))
                        .copy(alpha = rippleAlpha),
                    radius = curRippleR,
                    center = headCenter,
                    style = Stroke(width = rippleStroke),
                    blendMode = rippleBlend
                )
                drawCircle(
                    color = drawAccentSecondary.copy(alpha = rippleAlpha * 0.22f),
                    radius = curRippleR * 0.70f,
                    center = headCenter,
                    blendMode = rippleBlend
                )
            }

            // Tier 3（API <= 30 老旧 GPU）：无圆点零分配原生凝光渐变轨 + 简洁尾晕 + 齐平凝光尖端
            if (isLegacyGpu) {
                if (headX > 1f) {
                    val wakeLen = min(headX, 46.dp.toPx())
                    if (wakeLen > 4f) {
                        val wakeStart = (headX - wakeLen).coerceAtLeast(0f)
                        val wakeAlphaScale = 1f - 0.32f * interactBlend
                        drawRoundRect(
                            color = drawAccentSecondary.copy(alpha = (if (drawLightSurface) 0.22f else 0.20f) * wakeAlphaScale),
                            topLeft = Offset(wakeStart, centerY - barH * 0.80f),
                            size = Size(wakeLen, barH * 1.60f),
                            cornerRadius = CornerRadius(barH, barH)
                        )
                    }
                    sm.setScale(headX.coerceAtLeast(1f), 1f)
                    cometNativeCache.progressShader?.setLocalMatrix(sm)
                    rf.set(0f, topY, headX, topY + barH)
                    nc.drawRoundRect(rf, barRadius.x, barRadius.y, cometNativeCache.progressPaint)

                    // 齐平前沿亮白凝光刃（无突出圆圈）
                    val tipBladeW = min(headX, barH * 2.2f)
                    drawRoundRect(
                        color = (if (drawLightSurface) lerp(drawAccentSecondary, Color.White, 0.5f) else Color.White)
                            .copy(alpha = 0.72f),
                        topLeft = Offset((headX - tipBladeW).coerceAtLeast(0f), topY + barH * 0.14f),
                        size = Size(tipBladeW, barH * 0.72f),
                        cornerRadius = CornerRadius(barH * 0.36f, barH * 0.36f)
                    )
                }
                return@Canvas
            }

            val maxTailLen = min(headX, (if (compact) 68.dp else 108.dp).toPx())
            // 无圆点气动流线包络：外层彗尾轻盈包裹轨道、内层彗尾 100% 齐平收束于导光管右半圆内（绝无圆形凸起）
            val outerCapR = (barH * (1.28f - 0.36f * interactBlend) * pulseFactor * (1f + 0.06f * headSurge))
                .coerceAtLeast(barHalfH * 1.15f)
            val innerCapR = (barHalfH * (0.94f - 0.06f * interactBlend)).coerceAtLeast(1.2f)

            // 点缀 ③ 未播玻璃管近前沿微透射导光（前沿右侧 ~12dp 极柔折射光渗，使全轨如一根完整玻璃管）
            if (headX > 2f && headX < w - 1f) {
                val bleedOverlap = min(headX, barHalfH * 0.70f)
                val bleedStart = (headX - bleedOverlap).coerceAtLeast(0f)
                val bleedSpan = (if (compact) 9.dp else 13.dp).toPx()
                val bleedEnd = (headX + bleedSpan).coerceAtMost(w)
                val actualBleedW = (bleedEnd - bleedStart).coerceAtLeast(0f)
                if (actualBleedW > 2f) {
                    sm.setScale(actualBleedW, 1f)
                    sm.postTranslate(bleedStart, 0f)
                    cometNativeCache.forwardBleedShader?.setLocalMatrix(sm)
                    cometNativeCache.forwardBleedPaint.alpha = (255f * (0.76f + 0.24f * headSurge) * (1f - 0.30f * interactBlend))
                        .toInt().coerceIn(0, 255)
                    rf.set(bleedStart, topY, bleedEnd, topY + barH)
                    nc.drawRoundRect(rf, barRadius.x, barRadius.y, cometNativeCache.forwardBleedPaint)
                }
            }

            // 浅色表面前沿「渐变阴影衬托高光」微接触影（无圆点时优雅托起前沿光刃）
            if (drawLightSurface && headX > barH) {
                val shadowLen = min(headX, (if (compact) 28.dp else 44.dp).toPx())
                val shadowStart = (headX - shadowLen).coerceAtLeast(0f)
                sm.setScale(shadowLen.coerceAtLeast(2f), 1f)
                sm.postTranslate(shadowStart, 0f)
                cometNativeCache.tipShadowShader?.setLocalMatrix(sm)
                val shOffsetY = 0.85.dp.toPx()
                rf.set(shadowStart, topY + shOffsetY, headX, topY + barH + shOffsetY)
                nc.drawRoundRect(rf, barRadius.x, barRadius.y, cometNativeCache.tipShadowPaint)
            }

            // L3. ★原版微风灵魂：外层无缝水滴包络彗尾（圆弧重心微内收于前沿，尾雾柔和包裹、右缘透明利落收口）
            if (maxTailLen > 4f) {
                val tailStartX = (headX - maxTailLen).coerceAtLeast(0f)
                val outerArcCx = (headX - barH * 0.32f).coerceAtLeast(tailStartX + 2f)
                val arcLen = (outerArcCx - tailStartX).coerceAtLeast(2f)
                val oPath = cometNativeCache.outerPath
                oPath.rewind()
                oPath.moveTo(tailStartX, centerY)
                oPath.cubicTo(
                    tailStartX + arcLen * 0.44f, centerY - outerCapR * 0.14f,
                    tailStartX + arcLen * 0.82f, centerY - outerCapR,
                    outerArcCx, centerY - outerCapR
                )
                rf.set(
                    outerArcCx - outerCapR,
                    centerY - outerCapR,
                    outerArcCx + outerCapR,
                    centerY + outerCapR
                )
                oPath.arcTo(rf, -90f, 180f, false)
                oPath.cubicTo(
                    tailStartX + arcLen * 0.82f, centerY + outerCapR,
                    tailStartX + arcLen * 0.44f, centerY + outerCapR * 0.14f,
                    tailStartX, centerY
                )
                oPath.close()

                val outerSpan = ((outerArcCx + outerCapR) - tailStartX).coerceAtLeast(2f)
                sm.setScale(outerSpan, 1f)
                sm.postTranslate(tailStartX, 0f)
                cometNativeCache.outerTailShader?.setLocalMatrix(sm)
                cometNativeCache.outerTailPaint.alpha = (255f * (1f - 0.38f * interactBlend) * (1f + 0.10f * headSurge))
                    .toInt().coerceIn(0, 255)
                nc.drawPath(oPath, cometNativeCache.outerTailPaint)
            }

            // L4. ★ColorOS 17 核心：渐进式凝光海石液态导光管（API 33+ 单 Pass 零 pow() AGSL；API 31–32 零分配 Skia 回退）
            if (headX > 1f) {
                val agslShader = cometNativeCache.ensureAgslWaveguide()
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU && agslShader != null) {
                    CondensedLightWaveguideAgsl.updateFrameUniforms(
                        shaderObj = agslShader,
                        paint = cometNativeCache.agslWaveguidePaint,
                        topY = topY,
                        barH = barH,
                        headX = headX,
                        centerY = centerY,
                        chasingPhase = chasingPhase,
                        pulseFactor = pulseFactor,
                        interactBlend = interactBlend,
                        headSurge = headSurge
                    )
                    val aaPad = 1.5f
                    rf.set(
                        0f,
                        (topY - aaPad).coerceAtLeast(0f),
                        (headX + aaPad).coerceAtMost(w),
                        (topY + barH + aaPad).coerceAtMost(h)
                    )
                    nc.drawRect(rf, cometNativeCache.agslWaveguidePaint)
                } else {
                    // Tier 2 (API 31–32 / AGSL 回退)：渐进凝光色带 + 垂直 6-stop 圆柱菲涅尔 + PLUS/SCREEN 非对称追光
                    sm.setScale(headX.coerceAtLeast(1f), 1f)
                    cometNativeCache.progressShader?.setLocalMatrix(sm)
                    rf.set(0f, topY, headX, topY + barH)
                    nc.drawRoundRect(rf, barRadius.x, barRadius.y, cometNativeCache.progressPaint)

                    val clipP = cometNativeCache.fillClipPath
                    clipP.rewind()
                    clipP.addRoundRect(rf, barRadius.x, barRadius.y, android.graphics.Path.Direction.CW)
                    nc.save()
                    nc.clipPath(clipP)

                    // 垂直 6-stop 菲涅尔折射剖面（单次 drawRect，无泛白条）
                    sm.setScale(1f, barH.coerceAtLeast(1f))
                    sm.postTranslate(0f, topY)
                    cometNativeCache.fresnelProfileShader?.setLocalMatrix(sm)
                    nc.drawRect(rf, cometNativeCache.fresnelProfilePaint)

                    // 非对称定向追光波（PLUS / SCREEN 硬件混合，绝不洗白底色）
                    val beamSpan = min(maxOf(headX * 0.44f, 34.dp.toPx()), 88.dp.toPx())
                    val beamLeft = -beamSpan * 0.45f + (headX + beamSpan * 0.90f) * chasingPhase - beamSpan * 0.5f
                    sm.setScale(beamSpan.coerceAtLeast(2f), 1f)
                    sm.postTranslate(beamLeft, 0f)
                    cometNativeCache.chasingBeamShader?.setLocalMatrix(sm)
                    cometNativeCache.chasingBeamPaint.alpha = (255f * (if (drawPlaying) 1f else 0.26f)).toInt()
                    rf.set(beamLeft, topY, beamLeft + beamSpan, topY + barH)
                    nc.drawRect(rf, cometNativeCache.chasingBeamPaint)

                    nc.restore()
                }
            }

            // L5 & L6. ★原版微风灵魂：齐平内层凝光水滴晶核尾（右缘严丝合缝止于 headX）+ 错落微晶星尘与双枚极微菱形闪星
            if (maxTailLen > 4f) {
                val tailStartX = (headX - maxTailLen).coerceAtLeast(0f)
                val innerArcCx = (headX - innerCapR).coerceAtLeast(tailStartX + 1f)
                val coreStart = (tailStartX + maxTailLen * 0.22f).coerceAtMost((innerArcCx - 1f).coerceAtLeast(tailStartX))
                val coreSpanLen = (innerArcCx - coreStart).coerceAtLeast(1f)
                val iPath = cometNativeCache.innerPath
                iPath.rewind()
                iPath.moveTo(coreStart, centerY)
                iPath.cubicTo(
                    coreStart + coreSpanLen * 0.48f, centerY - innerCapR * 0.20f,
                    coreStart + coreSpanLen * 0.84f, centerY - innerCapR,
                    innerArcCx, centerY - innerCapR
                )
                rf.set(
                    innerArcCx - innerCapR,
                    centerY - innerCapR,
                    innerArcCx + innerCapR,
                    centerY + innerCapR
                )
                iPath.arcTo(rf, -90f, 180f, false)
                iPath.cubicTo(
                    coreStart + coreSpanLen * 0.84f, centerY + innerCapR,
                    coreStart + coreSpanLen * 0.48f, centerY + innerCapR * 0.20f,
                    coreStart, centerY
                )
                iPath.close()

                val innerSpan = ((innerArcCx + innerCapR) - coreStart).coerceAtLeast(2f)
                sm.setScale(innerSpan, 1f)
                sm.postTranslate(coreStart, 0f)
                cometNativeCache.innerTailShader?.setLocalMatrix(sm)
                cometNativeCache.innerTailPaint.alpha = (255f * (1f - 0.18f * interactBlend) * (1f + 0.16f * headSurge))
                    .toInt().coerceIn(0, 255)
                nc.drawPath(iPath, cometNativeCache.innerTailPaint)

                // 点缀 ②：6 枚错落微晶星尘（4 枚极细针尖微尘 + 2 枚微弱闪烁的 4 芒小菱星，拖动淡退至 22% 保持干练）
                val stardustVis = 1f - 0.78f * interactBlend
                if (stardustVis > 0.05f) {
                    val glowPaint = cometNativeCache.stardustGlowPaint
                    val corePaint = cometNativeCache.stardustCorePaint
                    val sparkPath = cometNativeCache.glintPath
                    for (i in 0 until 6) {
                        val pNorm = (currentStardustPhase + i * (1f / 6f)) % 1f
                        val distRatio = 1f - pNorm
                        val px = tailStartX + maxTailLen * (0.16f + 0.74f * distRatio)
                        val spread = distRatio * outerCapR * 0.68f
                        val dirSign = if (i % 2 == 0) 1f else -1f
                        val py = centerY + dirSign * sin(pNorm * PI.toFloat() * 2.0f + i * 1.15f) * spread
                        val isMiniStar = (i == 1 || i == 4)

                        if (isMiniStar && !compact) {
                            // 2 枚极小柔和闪烁 4 芒微星（半径 1.4~2.1dp，微光眨眼不喧宾夺主）
                            val twinkle = if (drawPlaying) {
                                val tw = sin(pNorm * PI.toFloat() * 2.0f + i)
                                0.48f + 0.52f * tw * tw
                            } else 0.72f
                            val starAlpha = (sin(distRatio * PI.toFloat()) * 0.72f * twinkle * stardustVis).coerceIn(0f, 0.76f)
                            val starR = (1.35f + 0.85f * distRatio).dp.toPx()
                            val starColor = if (!drawLightSurface) {
                                lerp(drawAccentSecondary, Color.White, 0.78f)
                            } else {
                                drawAccentPrimary
                            }
                            buildFourPointMicroStarPath(
                                path = sparkPath,
                                cx = px,
                                cy = py,
                                leftRx = starR,
                                rightRx = starR,
                                ry = starR,
                                waist = starR * 0.20f
                            )
                            corePaint.color = starColor.copy(alpha = starAlpha).toArgb()
                            nc.drawPath(sparkPath, corePaint)
                        } else {
                            val pAlpha = (sin(distRatio * PI.toFloat()) * 0.74f * stardustVis).coerceIn(0f, 0.78f)
                            val pRadius = (0.48f + 0.54f * distRatio).dp.toPx()
                            if (!drawLightSurface) {
                                glowPaint.color = drawAccentSecondary.copy(alpha = pAlpha * 0.24f).toArgb()
                                nc.drawCircle(px, py, pRadius * 2.0f, glowPaint)
                                val dotColor = if (i % 2 == 0) {
                                    lerp(drawAccentSecondary, Color.White, 0.74f)
                                } else {
                                    lerp(drawAccentPrimary, Color.White, 0.48f)
                                }
                                corePaint.color = dotColor.copy(alpha = pAlpha * 0.86f).toArgb()
                                nc.drawCircle(px, py, pRadius, corePaint)
                            } else {
                                val dotColor = if (i % 2 == 0) drawAccentPrimary else drawAccentSecondary
                                corePaint.color = dotColor.copy(alpha = pAlpha * 0.72f).toArgb()
                                nc.drawCircle(px, py, pRadius, corePaint)
                            }
                        }
                    }
                }
            }

            // L7. ★无圆点纯凝光前沿：扁长水平焦散柔雾（彻底删除实体圆圈）+ 点缀 ① 极细微风四芒星芒
            if (headX > 1.5f) {
                val haloRx = ((if (compact) 10.2.dp else 15.5.dp).toPx() * pulseFactor *
                    (1f - 0.30f * interactBlend) * (1f + 0.14f * headSurge)).coerceAtLeast(2f)
                val haloRy = (barH * (1.52f - 0.42f * interactBlend) * pulseFactor * (1f + 0.10f * headSurge))
                    .coerceAtLeast(barHalfH * 1.4f)
                val haloCx = (headX - barH * 0.42f).coerceIn(0f, w)
                sm.setScale(haloRx, haloRy)
                sm.postTranslate(haloCx, centerY)
                cometNativeCache.headHaloShader?.setLocalMatrix(sm)
                cometNativeCache.headHaloPaint.alpha = (255f * (1f - 0.32f * interactBlend)).toInt().coerceIn(0, 255)
                rf.set(haloCx - haloRx, centerY - haloRy, haloCx + haloRx, centerY + haloRy)
                nc.drawOval(rf, cometNativeCache.headHaloPaint)

                // 点缀 ①：前沿极细微风四芒星芒（向右迎风略短、向左拖尾稍展，随追光抵头 headSurge 轻盈一闪，拖动时平滑隐去）
                val glintVis = (1f - 0.88f * interactBlend) * (if (drawPlaying) 1f else 0.62f)
                if (glintVis > 0.05f && headX > barH * 1.3f) {
                    val glintX = (headX - barH * 0.24f).coerceIn(barHalfH, w - 1f)
                    val surgeLift = 1f + 0.24f * headSurge
                    val leftWing = (if (compact) 5.2.dp else 7.6.dp).toPx() * surgeLift
                    val rightWing = min((if (compact) 2.6.dp else 3.8.dp).toPx() * surgeLift, (w - glintX).coerceAtLeast(1f))
                    val vertWing = (if (compact) 3.0.dp else 4.4.dp).toPx() * surgeLift
                    val waist = (if (compact) 0.45.dp else 0.62.dp).toPx()

                    buildFourPointMicroStarPath(
                        path = cometNativeCache.glintPath,
                        cx = glintX,
                        cy = centerY,
                        leftRx = leftWing,
                        rightRx = rightWing,
                        ry = vertWing,
                        waist = waist
                    )
                    val glintAlpha = ((if (drawLightSurface) 0.42f else 0.54f) + 0.26f * headSurge) * glintVis
                    val glintColor = if (drawLightSurface) {
                        lerp(drawAccentPrimary, Color.White, 0.58f)
                    } else {
                        lerp(drawAccentSecondary, Color.White, 0.86f)
                    }
                    cometNativeCache.tipGlintPaint.color = glintColor.copy(alpha = glintAlpha.coerceIn(0f, 0.86f)).toArgb()
                    nc.drawPath(cometNativeCache.glintPath, cometNativeCache.tipGlintPaint)
                }
            }
        }
    }
}

