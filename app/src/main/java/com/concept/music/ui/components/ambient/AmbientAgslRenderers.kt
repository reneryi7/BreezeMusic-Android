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
 * 流体极光（「2 主 1 辅」3 气团液态丝绸）单套 Canvas 降级色板包（供 API 26–32 或软件 Canvas 兜底使用，含 3 气团 + 动态交融气桥）。
 */
internal class FluidAuroraCanvasBank(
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
internal class FluidSilkAgslRendererApi33 {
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
        private const val FLUID_SILK_AGSL_SRC = """uniform float2 uRes;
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
}"""
    }
}

/**
 * Android 13+ (API 33+) 硬件降采样「银河丝缕星云 (Galactic Milky Way Filaments)」AGSL 渲染器：
 * - 在深空夜幕基底上雕琢斜向贯穿的柔和银河光带、暗宇宙尘埃裂隙与 3 团无理频漫游丝缕星云；
 * - 接入超平缓音频情绪呼吸与 IGN 抗 OLED 暗部色带微粒；
 * - 固定复用低分辨率离屏 `RenderNode`（短边 224px / 低功耗档 160px，显存 < 0.45 MB），0 帧堆分配，切离风格即刻释放。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class StarlightNebulaAgslRendererApi33 {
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
        private const val STARLIGHT_NEBULA_AGSL_SRC = """uniform float2 uRes;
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
half3 stage = mix(half3(uBgTop), half3(uBgBot), half(smoothstep(0.0, 1.0, uv.y)));
float2 gal = float2(p.x * 0.883 - p.y * 0.469, p.x * 0.469 + p.y * 0.883);
float warp1 = fbm3(gal * 2.15 + float2(t * 0.22, -t * 0.14));
float warp2 = fbm3(gal * 3.85 + float2(warp1 * 1.45 - t * 0.16, t * 0.19));
float dustLane = fbm3(gal * 4.40 + float2(-warp1 * 1.25 + 4.1, warp2 * 0.95 - t * 0.11));
float bandCoord = gal.y + (warp1 - 0.5) * 0.28 + sin(gal.x * 2.2 + t * 0.25) * 0.05;
float bandCoordSq = bandCoord * bandCoord;
float bandEnv = exp(-bandCoordSq * 7.8);
float filament = smoothstep(0.24, 0.82, warp2) * (0.58 + 0.42 * warp1);
float darkRift = 1.0 - smoothstep(0.36, 0.72, dustLane) * exp(-bandCoordSq * 24.0) * 0.56;
half audioLift = half(1.0 + uAudio.x * 0.28 + uAudio.y * 0.14);
half galaxyMask = half(bandEnv * filament * darkRift) * audioLift;
half3 galaxyTint = mix(half3(uColBand), half3(uCol0), half(smoothstep(-0.6, 0.6, gal.x)));
stage += (half3(1.0) - stage) * galaxyTint * (galaxyMask * half(0.32));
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
half vig = half(smoothstep(1.52, 0.20, length(p)));
stage *= mix(half(0.76), half(1.0), vig);
half dither = half((ignDither(fragCoord) - 0.5) * (1.8 / 255.0));
stage = clamp(stage + dither, half(0.0), half(1.0));
return half4(stage, half(1.0));
}"""
    }
}

