package com.concept.music.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.compositeOver
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// 1025 项 sRGB -> Linear LUT + 线性插值：精度误差 < 2e-7（远超 8-bit sRGB 分辨率），完全消除热路径 Math.pow(2.4)
private const val SRGB_LUT_STEPS = 1024
private val SRGB_TO_LINEAR_LUT: FloatArray = FloatArray(SRGB_LUT_STEPS + 1) { i ->
    val v = i.toFloat() / SRGB_LUT_STEPS.toFloat()
    if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
}

/**
 * 256 项精确 IEC 61966-2-1 8-bit sRGB 字节 -> 线性光强查表（1 KB 常驻，供全端 OKLab/OKLCH 零分配复用）。
 */
internal val SRGB_BYTE_TO_LINEAR: FloatArray = FloatArray(256) { i ->
    val v = i / 255f
    if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
}

private val TONE_TO_LUMINANCE_LUT: FloatArray = FloatArray(101) { tone ->
    when {
        tone <= 0 -> 0f
        tone >= 100 -> 1f
        tone > 8 -> ((tone + 16f) / 116f).let { it * it * it }.coerceIn(0f, 1f)
        else -> (tone / 903.296f).coerceIn(0f, 1f)
    }
}

private inline fun srgbChannelToLinearFast(c: Float): Float {
    if (!(c > 0f)) return 0f
    if (c >= 1f) return 1f
    val scaled = c * SRGB_LUT_STEPS
    val idx = scaled.toInt()
    if (idx >= SRGB_LUT_STEPS) return 1f
    val frac = scaled - idx
    val y0 = SRGB_TO_LINEAR_LUT[idx]
    return y0 + (SRGB_TO_LINEAR_LUT[idx + 1] - y0) * frac
}

/**
 * 零 `pow()` 极速线性光强 -> sRGB 编码（Chilliant 3-sqrt 级联近似，误差 < 0.0003，8-bit 像素与精确 1/2.4 幂完全等价）。
 */
internal fun linearToSrgbFast(v: Float): Float {
    if (!(v > 0f)) return 0f
    if (v >= 1f) return 1f
    if (v <= 0.0031308f) return (12.92f * v).coerceIn(0f, 1f)
    val s1 = sqrt(v)
    val s2 = sqrt(s1)
    val s3 = sqrt(s2)
    return (0.662002687f * s1 + 0.684122060f * s2 - 0.323583601f * s3 - 0.022541147f * v).coerceIn(0f, 1f)
}

/**
 * GLSL 风格三阶 Hermite 平滑步进（同时兼容 `edge0 < edge1` 正向与 `edge0 > edge1` 反向区间）。
 */
internal fun smoothstepFloat(edge0: Float, edge1: Float, x: Float): Float {
    val span = edge1 - edge0
    if (abs(span) <= 1e-6f) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / span).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * 零分配纯原始值 8-bit ARGB -> Björn Ottosson 精确 OKLab（写入 `out[offset..offset+2]`）。
 */
internal fun argbToOklab(argb: Int, out: FloatArray, offset: Int = 0) {
    val r = SRGB_BYTE_TO_LINEAR[(argb ushr 16) and 0xFF]
    val g = SRGB_BYTE_TO_LINEAR[(argb ushr 8) and 0xFF]
    val b = SRGB_BYTE_TO_LINEAR[argb and 0xFF]

    val l = cbrt((0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b).coerceAtLeast(0f).toDouble()).toFloat()
    val m = cbrt((0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b).coerceAtLeast(0f).toDouble()).toFloat()
    val s = cbrt((0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b).coerceAtLeast(0f).toDouble()).toFloat()

    out[offset] = 0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s
    out[offset + 1] = 1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s
    out[offset + 2] = 0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s
}

/**
 * 将 OKLab `(l, a, b)` 转换为 8-bit ARGB：越界时执行保亮度软色域回拉，杜绝逐通道硬截断引发的色偏。
 */
internal fun oklabToArgb(l: Float, a: Float, b: Float, alpha: Int = 255): Int {
    val alphaBits = (alpha and 0xFF) shl 24
    if (l.isNaN() || a.isNaN() || b.isNaN()) return alphaBits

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

    val rByte = (linearToSrgbFast(linR) * 255f + 0.5f).toInt().coerceIn(0, 255)
    val gByte = (linearToSrgbFast(linG) * 255f + 0.5f).toInt().coerceIn(0, 255)
    val bByte = (linearToSrgbFast(linB) * 255f + 0.5f).toInt().coerceIn(0, 255)
    return alphaBits or (rByte shl 16) or (gByte shl 8) or bByte
}

internal fun oklabToComposeColor(l: Float, a: Float, b: Float, alpha: Float = 1f): Color {
    val cleanAlpha = if (alpha.isNaN()) 1f else alpha.coerceIn(0f, 1f)
    if (l.isNaN() || a.isNaN() || b.isNaN()) return Color(0f, 0f, 0f, cleanAlpha)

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

    return Color(
        red = linearToSrgbFast(linR),
        green = linearToSrgbFast(linG),
        blue = linearToSrgbFast(linB),
        alpha = cleanAlpha
    )
}

/**
 * 零堆分配判定 OKLab `(l, a, b)` 是否完整落在标准 sRGB 色域内。
 */
internal fun isOklabInSrgbGamut(l: Float, a: Float, b: Float): Boolean {
    val l_ = l + 0.3963377774f * a + 0.2158037573f * b
    val m_ = l - 0.1055613458f * a - 0.0638541728f * b
    val s_ = l - 0.0894841775f * a - 1.2914855480f * b
    val lc = l_ * l_ * l_
    val mc = m_ * m_ * m_
    val sc = s_ * s_ * s_
    val linR = 4.0767416621f * lc - 3.3077115913f * mc + 0.2309699292f * sc
    if (linR < 0f || linR > 1f) return false
    val linG = -1.2684380046f * lc + 2.6097574011f * mc - 0.3413193965f * sc
    if (linG < 0f || linG > 1f) return false
    val linB = -0.0041960863f * lc - 0.7034186147f * mc + 1.7076147010f * sc
    return linB >= 0f && linB <= 1f
}

/**
 * 零堆分配求解指定 OKLab 明度 [l] 与色相方向 ([cosH], [sinH]) 下 sRGB 色域允许的最大合法色度 `C_max`（9 步二分，精度 < 0.0007）。
 */
internal fun maxSrgbChromaAtOklabL(l: Float, cosH: Float, sinH: Float): Float {
    if (!(l > 0.001f) || l >= 0.999f) return 0f
    var lo = 0f
    var hi = 0.36f
    repeat(9) {
        val mid = (lo + hi) * 0.5f
        if (isOklabInSrgbGamut(l, mid * cosH, mid * sinH)) {
            lo = mid
        } else {
            hi = mid
        }
    }
    return lo
}

/**
 * 零堆分配计算 OKLab `(l, a, b)` 对应的 WCAG 相对感知亮度 Y (0.0 ~ 1.0)。
 */
internal fun oklabRelativeLuminanceFast(l: Float, a: Float, b: Float): Float {
    val l_ = l + 0.3963377774f * a + 0.2158037573f * b
    val m_ = l - 0.1055613458f * a - 0.0638541728f * b
    val s_ = l - 0.0894841775f * a - 1.2914855480f * b
    val lc = l_ * l_ * l_
    val mc = m_ * m_ * m_
    val sc = s_ * s_ * s_
    val linR = (4.0767416621f * lc - 3.3077115913f * mc + 0.2309699292f * sc).coerceIn(0f, 1f)
    val linG = (-1.2684380046f * lc + 2.6097574011f * mc - 0.3413193965f * sc).coerceIn(0f, 1f)
    val linB = (-0.0041960863f * lc - 0.7034186147f * mc + 1.7076147010f * sc).coerceIn(0f, 1f)
    return 0.2126f * linR + 0.7152f * linG + 0.0722f * linB
}

/**
 * 将 Compose [Color] 转为 Björn Ottosson OKLCH `[L, C, H_deg]`（`H_deg ∈ [0, 360)`）。
 */
internal fun composeColorToOklch(color: Color): FloatArray {
    val sColor = if (color.colorSpace == ColorSpaces.Srgb) color else color.convert(ColorSpaces.Srgb)
    val r = srgbChannelToLinearFast(sColor.red)
    val g = srgbChannelToLinearFast(sColor.green)
    val b = srgbChannelToLinearFast(sColor.blue)
    val lc = cbrt((0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b).coerceAtLeast(0f).toDouble()).toFloat()
    val mc = cbrt((0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b).coerceAtLeast(0f).toDouble()).toFloat()
    val sc = cbrt((0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b).coerceAtLeast(0f).toDouble()).toFloat()
    val labL = 0.2104542553f * lc + 0.7936177850f * mc - 0.0040720468f * sc
    val labA = 1.9779984951f * lc - 2.4285922050f * mc + 0.4505937099f * sc
    val labB = 0.0259040371f * lc + 0.7827717662f * mc - 0.8086757660f * sc
    val c = hypot(labA, labB)
    val hDeg = if (c <= 1e-5f) {
        0f
    } else {
        (((atan2(labB.toDouble(), labA.toDouble()) * (180.0 / PI)) + 360.0) % 360.0).toFloat()
    }
    return floatArrayOf(labL, c, hDeg)
}

/**
 * 由 OKLCH `(l, c, hueDeg)` 构造 Compose [Color]，越界自动执行保亮度软色域回拉。
 */
internal fun oklchToComposeColor(l: Float, c: Float, hueDeg: Float, alpha: Float = 1f): Color {
    val rad = hueDeg.toDouble() * (PI / 180.0)
    val safeC = c.coerceAtLeast(0f)
    return oklabToComposeColor(
        l = l,
        a = (safeC * cos(rad)).toFloat(),
        b = (safeC * sin(rad)).toFloat(),
        alpha = alpha
    )
}

/**
 * 零分配纯原始值 OKLab 线性插值反算 sRGB ARGB：彻底消除互补色过渡中的灰暗泥泞带。
 */
internal fun lerpOklabToArgb(
    labA: FloatArray,
    offA: Int,
    labB: FloatArray,
    offB: Int,
    t: Float,
    alpha: Int = 255
): Int {
    val u = t.coerceIn(0f, 1f)
    val l = labA[offA] + (labB[offB] - labA[offA]) * u
    val a = labA[offA + 1] + (labB[offB + 1] - labA[offA + 1]) * u
    val b = labA[offA + 2] + (labB[offB + 2] - labA[offA + 2]) * u
    return oklabToArgb(l, a, b, alpha)
}

/**
 * 零堆分配 Compose [Color] OKLab 平滑插值（RGB 在 OKLab 感知空间线性插值，Alpha 线性插值）。
 */
internal fun lerpOklabColor(from: Color, to: Color, t: Float): Color {
    if (t.isNaN() || t <= 0f) return from
    if (t >= 1f || from == to) return to

    val sFrom = if (from.colorSpace == ColorSpaces.Srgb) from else from.convert(ColorSpaces.Srgb)
    val sTo = if (to.colorSpace == ColorSpaces.Srgb) to else to.convert(ColorSpaces.Srgb)

    val r0 = srgbChannelToLinearFast(sFrom.red)
    val g0 = srgbChannelToLinearFast(sFrom.green)
    val b0 = srgbChannelToLinearFast(sFrom.blue)
    val l0c = cbrt((0.4122214708f * r0 + 0.5363325363f * g0 + 0.0514459929f * b0).coerceAtLeast(0f).toDouble()).toFloat()
    val m0c = cbrt((0.2119034982f * r0 + 0.6806995451f * g0 + 0.1073969566f * b0).coerceAtLeast(0f).toDouble()).toFloat()
    val s0c = cbrt((0.0883024619f * r0 + 0.2817188376f * g0 + 0.6299787005f * b0).coerceAtLeast(0f).toDouble()).toFloat()
    val labL0 = 0.2104542553f * l0c + 0.7936177850f * m0c - 0.0040720468f * s0c
    val labA0 = 1.9779984951f * l0c - 2.4285922050f * m0c + 0.4505937099f * s0c
    val labB0 = 0.0259040371f * l0c + 0.7827717662f * m0c - 0.8086757660f * s0c

    val r1 = srgbChannelToLinearFast(sTo.red)
    val g1 = srgbChannelToLinearFast(sTo.green)
    val b1 = srgbChannelToLinearFast(sTo.blue)
    val l1c = cbrt((0.4122214708f * r1 + 0.5363325363f * g1 + 0.0514459929f * b1).coerceAtLeast(0f).toDouble()).toFloat()
    val m1c = cbrt((0.2119034982f * r1 + 0.6806995451f * g1 + 0.1073969566f * b1).coerceAtLeast(0f).toDouble()).toFloat()
    val s1c = cbrt((0.0883024619f * r1 + 0.2817188376f * g1 + 0.6299787005f * b1).coerceAtLeast(0f).toDouble()).toFloat()
    val labL1 = 0.2104542553f * l1c + 0.7936177850f * m1c - 0.0040720468f * s1c
    val labA1 = 1.9779984951f * l1c - 2.4285922050f * m1c + 0.4505937099f * s1c
    val labB1 = 0.0259040371f * l1c + 0.7827717662f * m1c - 0.8086757660f * s1c

    val l = labL0 + (labL1 - labL0) * t
    val a = labA0 + (labA1 - labA0) * t
    val b = labB0 + (labB1 - labB0) * t
    val alpha = sFrom.alpha + (sTo.alpha - sFrom.alpha) * t
    return oklabToComposeColor(l, a, b, alpha)
}

private data class CoverRolesCacheKey(
    val seedRaw: Long,
    val surfaceRaw: Long,
    val isDark: Boolean
)

private data class ReadableColorCacheKey(
    val colorRaw: Long,
    val minLumBits: Int
)

private object CoverColorRolesCache {
    private const val MAX_ENTRIES = 256

    private val rolesLock = Any()
    private val rolesCache = object : LinkedHashMap<CoverRolesCacheKey, CoverColorRoles>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CoverRolesCacheKey, CoverColorRoles>?): Boolean =
            size > MAX_ENTRIES
    }
    private val readableLock = Any()
    private val readableCache = object : LinkedHashMap<ReadableColorCacheKey, Color>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ReadableColorCacheKey, Color>?): Boolean =
            size > MAX_ENTRIES
    }
    private val subtleLock = Any()
    private val subtleCache = object : LinkedHashMap<ReadableColorCacheKey, Color>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ReadableColorCacheKey, Color>?): Boolean =
            size > MAX_ENTRIES
    }

    fun getOrPutRoles(key: CoverRolesCacheKey, compute: () -> CoverColorRoles): CoverColorRoles {
        synchronized(rolesLock) {
            rolesCache[key]?.let { return it }
        }
        val created = compute()
        synchronized(rolesLock) {
            rolesCache[key] = created
        }
        return created
    }

    fun getOrPutReadable(key: ReadableColorCacheKey, compute: () -> Color): Color {
        synchronized(readableLock) {
            readableCache[key]?.let { return it }
        }
        val created = compute()
        synchronized(readableLock) {
            readableCache[key] = created
        }
        return created
    }

    fun getOrPutSubtle(key: ReadableColorCacheKey, compute: () -> Color): Color {
        synchronized(subtleLock) {
            subtleCache[key]?.let { return it }
        }
        val created = compute()
        synchronized(subtleLock) {
            subtleCache[key] = created
        }
        return created
    }

    fun clearAll() {
        synchronized(rolesLock) { rolesCache.clear() }
        synchronized(readableLock) { readableCache.clear() }
        synchronized(subtleLock) { subtleCache.clear() }
    }
}

/**
 * 内存回收时释放封面色阶与可读性计算缓存（纯值缓存，按需瞬时重建，零副作用）。
 */
internal fun clearCoverColorRolesCache() {
    CoverColorRolesCache.clearAll()
}

/**
 * 计算颜色的 WCAG 2.1 相对感知亮度 (Relative Luminance, 0.0 ~ 1.0)。
 */
fun Color.perceptualLuminance(): Float {
    return 0.2126f * srgbChannelToLinearFast(red) +
        0.7152f * srgbChannelToLinearFast(green) +
        0.0722f * srgbChannelToLinearFast(blue)
}

/**
 * 计算两个颜色之间的 WCAG 2.1 对比度 (1.0 ~ 21.0)。
 */
fun Color.wcagContrastRatio(other: Color): Float {
    val l1 = this.perceptualLuminance()
    val l2 = other.perceptualLuminance()
    val lighter = maxOf(l1, l2)
    val darker = minOf(l1, l2)
    return (lighter + 0.05f) / (darker + 0.05f)
}

/**
 * 将 CIE L* 明度色阶 (Tone 0 ~ 100) 映射为 WCAG 相对感知亮度 Y (0.0 ~ 1.0)。
 */
internal fun toneToRelativeLuminance(tone: Int): Float = TONE_TO_LUMINANCE_LUT[tone.coerceIn(0, 100)]

/**
 * 将 WCAG 相对感知亮度 Y (0.0 ~ 1.0) 反解为 CIE L* 明度色阶 (Tone 0.0 ~ 100.0)。
 */
internal fun relativeLuminanceToTone(y: Float): Float {
    val clamped = y.coerceIn(0f, 1f)
    return if (clamped > 0.008856f) {
        (116f * Math.cbrt(clamped.toDouble()).toFloat() - 16f).coerceIn(0f, 100f)
    } else {
        (903.296f * clamped).coerceIn(0f, 100f)
    }
}

internal fun composeColorToHsv(color: Color): FloatArray {
    val r = color.red.coerceIn(0f, 1f)
    val g = color.green.coerceIn(0f, 1f)
    val b = color.blue.coerceIn(0f, 1f)
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    val v = max
    val s = if (max <= 1e-5f) 0f else delta / max
    val hRaw = when {
        delta <= 1e-5f -> 0f
        max == r -> 60f * (((g - b) / delta) % 6f)
        max == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }
    val h = if (hRaw < 0f) hRaw + 360f else hRaw
    return floatArrayOf(h, s, v)
}

internal fun hsvToComposeColor(h: Float, s: Float, v: Float, alpha: Float = 1f): Color {
    val cleanH = ((h % 360f) + 360f) % 360f
    val cleanS = s.coerceIn(0f, 1f)
    val cleanV = v.coerceIn(0f, 1f)
    val c = cleanV * cleanS
    val hDiv60 = cleanH / 60f
    val x = c * (1f - abs((hDiv60 % 2f) - 1f))
    val m = cleanV - c
    val r1: Float
    val g1: Float
    val b1: Float
    when (hDiv60.toInt().coerceIn(0, 5)) {
        0 -> { r1 = c; g1 = x; b1 = 0f }
        1 -> { r1 = x; g1 = c; b1 = 0f }
        2 -> { r1 = 0f; g1 = c; b1 = x }
        3 -> { r1 = 0f; g1 = x; b1 = c }
        4 -> { r1 = x; g1 = 0f; b1 = c }
        else -> { r1 = c; g1 = 0f; b1 = x }
    }
    return Color(
        red = (r1 + m).coerceIn(0f, 1f),
        green = (g1 + m).coerceIn(0f, 1f),
        blue = (b1 + m).coerceIn(0f, 1f),
        alpha = alpha.coerceIn(0f, 1f)
    )
}

/**
 * 封面种子色（Seed Color）的 13 级明度色阶调色板（OKLCH 感知恒定色相 Tonal Palette，Tone 0 ~ Tone 100）：
 * - 在 Björn Ottosson OKLCH 感知空间完全锁定种子色感知色相（ΔH_oklch = 0°），彻底消除 HSV 压暗黄色发绿与提亮蓝色发紫的色偏；
 * - 按 CIE L* 感知明度扩展出从纯黑（Tone 0）到纯白（Tone 100）的 13 级色阶：
 *   [0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 95, 99, 100]；
 * - 黑白/纯银灰（`oklchC <= 0.014f`）保持忠实中性色阶，低彩水墨/马卡龙/奶油种子（`0.014f < oklchC < 0.095f`）
 *   采用 C1 连续低彩保真曲线，彻底根除旧版 `0.04 -> 0.48` 饱和度悬崖暴冲；
 * - 常规至高彩种子保持醇厚骨干（上限 `0.195f`）与高明度清透稀释上限，并始终保证深浅双模式 WCAG AA+ 对比度。
 */
@Immutable
data class CoverTonalPalette(
    val seed: Color,
    val hue: Float,
    val seedSaturation: Float
) {
    private val seedOklch: FloatArray = composeColorToOklch(seed)
    internal val oklchChroma: Float get() = seedOklch[1]
    internal val oklchHueDeg: Float get() = seedOklch[2]

    val tone20: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { tone(20) }
    val tone30: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { tone(30) }
    val tone40: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { tone(40) }
    val tone50: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { tone(50) }
    val tone80: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { tone(80) }
    val tone90: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { tone(90) }
    val tone95: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { tone(95) }
    val tone100: Color = Color.White

    /**
     * 获取指定明度色阶 (0..100) 对应的颜色，在 OKLCH 空间严格保持感知色相不变并精确对齐目标相对亮度。
     */
    fun tone(targetTone: Int): Color {
        val clampedTone = targetTone.coerceIn(0, 100)
        if (clampedTone <= 0) return Color.Black
        if (clampedTone >= 100) return Color.White

        val targetY = TONE_TO_LUMINANCE_LUT[clampedTone]
        val c0 = seedOklch[1]

        // 纯黑白 / 无彩色直接以 a=b=0 精确反算中性明度，零色偏且零二分开销
        if (c0 <= 1e-4f) {
            val neutralL = cbrt(targetY.toDouble()).toFloat().coerceIn(0f, 1f)
            return oklabToComposeColor(neutralL, 0f, 0f)
        }

        val hRad = seedOklch[2].toDouble() * (PI / 180.0)
        val cosH = cos(hRad).toFloat()
        val sinH = sin(hRad).toFloat()

        val targetChroma = if (c0 <= 0.014f) {
            // 极低彩银灰/微冷暖黑白封面：保持忠实极低中性彩度
            c0
        } else {
            // C1 连续低彩保真曲线：0.014 -> 0.095 平滑过渡，彻底消除旧版 0.04 悬崖暴冲
            val t = smoothstepFloat(0.014f, 0.095f, c0)
            val baseC = (c0 * (1.0f + 0.14f * t)).coerceAtMost(0.195f)
            when {
                clampedTone >= 99 -> baseC.coerceAtMost(0.018f)
                clampedTone >= 95 -> baseC.coerceAtMost(0.045f)
                clampedTone >= 90 -> baseC.coerceAtMost(0.088f)
                clampedTone >= 80 -> baseC.coerceAtMost(0.145f)
                else -> baseC
            }
        }

        var loL = 0f
        var hiL = 1f
        repeat(13) {
            val midL = (loL + hiL) * 0.5f
            val clampedC = minOf(targetChroma, maxSrgbChromaAtOklabL(midL, cosH, sinH) * 0.96f)
            val y = oklabRelativeLuminanceFast(midL, clampedC * cosH, clampedC * sinH)
            if (y < targetY) {
                loL = midL
            } else {
                hiL = midL
            }
        }
        val finalL = (loL + hiL) * 0.5f
        val finalC = minOf(targetChroma, maxSrgbChromaAtOklabL(finalL, cosH, sinH) * 0.96f)
        return oklabToComposeColor(finalL, finalC * cosH, finalC * sinH)
    }

    companion object {
        val STANDARD_TONES = intArrayOf(0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 95, 99, 100)
    }
}

/**
 * 将任意封面取色种子色扩展为 13 级明度色阶调色板 [CoverTonalPalette]。
 */
fun Color.toTonalPalette(): CoverTonalPalette {
    val r = red.coerceIn(0f, 1f)
    val g = green.coerceIn(0f, 1f)
    val b = blue.coerceIn(0f, 1f)
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    val s = if (max <= 1e-5f) 0f else delta / max
    val hRaw = when {
        delta <= 1e-5f -> 0f
        max == r -> 60f * (((g - b) / delta) % 6f)
        max == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }
    val h = if (hRaw < 0f) hRaw + 360f else hRaw
    return CoverTonalPalette(
        seed = this,
        hue = h,
        seedSaturation = s
    )
}

/**
 * 封面取色语义化色彩角色（Color Roles）：
 * - 在“取色结果（Seed Color）”与“UI 渲染”之间解耦，根据深色模式/日间浅色模式分别绑定最适配的色阶；
 * - 彻底解决深色模式下深蓝/深紫种子色叠在深色卡片上看不清、以及日间浅色模式下浅字叠浅底看不清的问题。
 */
@Immutable
data class CoverColorRoles(
    val seed: Color,
    val palette: CoverTonalPalette,
    val isDark: Boolean,
    /** 主强调色（Dark: Tone 80 清透亮色；Light: Tone 40 醇厚深色），用于滑块激活轨、高亮文字、选中标签 */
    val primary: Color,
    /** 实心 Primary 按钮/胶囊上的文字与图标色（Dark: Tone 20；Light: Tone 100） */
    val onPrimary: Color,
    /** 激活态卡片/瓷砖/胶囊容器填充色（Dark: Tone 30 融合暗底；Light: Tone 90 融合浅底） */
    val primaryContainer: Color,
    /** 激活态容器内的主标题与主图标色（Dark: Tone 90 极清亮色；Light: Tone 20 浓郁深色） */
    val onPrimaryContainer: Color,
    /** 激活态容器内的副标题与次级说明色（Dark: Tone 80；Light: Tone 30） */
    val onPrimaryContainerSubtle: Color,
    /** 次级激活胶囊/徽标底色 */
    val secondaryContainer: Color,
    /** 次级激活胶囊/徽标文字与图标色 */
    val onSecondaryContainer: Color,
    /** 播放页深色舞台（流光封面/黑胶舞台）上的高亮歌词与前景强调色（恒取 Tone 80） */
    val stageLyricPrimary: Color
)

/**
 * 根据当前深浅主题模式将封面种子色映射为语义化 [CoverColorRoles]。
 */
fun Color.toCoverColorRoles(
    isDark: Boolean,
    baseSurface: Color = if (isDark) Color(0xFF111826) else Color(0xFFF8FBFF)
): CoverColorRoles {
    val key = CoverRolesCacheKey(this.value.toLong(), baseSurface.value.toLong(), isDark)
    return CoverColorRolesCache.getOrPutRoles(key) {
        val palette = this.toTonalPalette()
        val stageLyric = palette.tone80
        if (isDark) {
            val primaryContainer = palette.tone30.copy(alpha = 0.68f).compositeOver(baseSurface)
            val secondaryContainer = palette.tone20.copy(alpha = 0.72f).compositeOver(baseSurface)
            CoverColorRoles(
                seed = this,
                palette = palette,
                isDark = true,
                primary = palette.tone80,
                onPrimary = palette.tone20,
                primaryContainer = primaryContainer,
                onPrimaryContainer = palette.tone90,
                onPrimaryContainerSubtle = palette.tone80,
                secondaryContainer = secondaryContainer,
                onSecondaryContainer = palette.tone80,
                stageLyricPrimary = stageLyric
            )
        } else {
            val primaryContainer = palette.tone90.copy(alpha = 0.88f).compositeOver(baseSurface)
            val secondaryContainer = palette.tone90.copy(alpha = 0.76f).compositeOver(baseSurface)
            CoverColorRoles(
                seed = this,
                palette = palette,
                isDark = false,
                primary = palette.tone40,
                onPrimary = palette.tone100,
                primaryContainer = primaryContainer,
                onPrimaryContainer = palette.tone20,
                onPrimaryContainerSubtle = palette.tone30,
                secondaryContainer = secondaryContainer,
                onSecondaryContainer = palette.tone30,
                stageLyricPrimary = stageLyric
            )
        }
    }
}

/**
 * Composable 便捷记忆函数：自动感知当前概念版深浅主题 (`isConceptDarkTheme()`) 与弹窗基底色，
 * 将封面种子色 [seedColor] 映射为语义化 [CoverColorRoles]。
 */
@Composable
fun rememberCoverColorRoles(
    seedColor: Color,
    isDark: Boolean = isConceptDarkTheme(),
    baseSurface: Color = conceptSheetContainerColor()
): CoverColorRoles {
    return remember(seedColor, isDark, baseSurface) {
        seedColor.toCoverColorRoles(isDark = isDark, baseSurface = baseSurface)
    }
}

private val OklabColorTransitionEasing = CubicBezierEasing(0.20f, 0.0f, 0.16f, 1.0f)

/**
 * 前景控件/歌词/图标通用 OKLab 平滑颜色过渡（480ms，感知等亮无灰泥；系统开启减弱动态自动收敛至 <= 100ms）。
 * Compose 1.6+ `animateColorAsState` 内部采用 `Color.VectorConverter(targetValue.colorSpace)` 于 OKLab 空间插值。
 */
@Composable
fun rememberOklabAnimatedColorState(
    targetColor: Color,
    durationMs: Int = 480,
    label: String = "oklabColor"
): State<Color> {
    val reducedMotion = LocalReducedMotionEnabled.current
    val effectiveDuration = if (reducedMotion) minOf(durationMs, 100).coerceAtLeast(0) else durationMs.coerceAtLeast(0)
    return animateColorAsState(
        targetValue = targetColor,
        animationSpec = tween(
            durationMillis = effectiveDuration,
            easing = OklabColorTransitionEasing
        ),
        label = label
    )
}

/**
 * 对两套 [CoverColorRoles] 的全部语义色彩槽位执行 OKLab 感知线性插值，保持 `isDark = to.isDark`。
 */
fun lerpCoverColorRolesOklab(
    from: CoverColorRoles,
    to: CoverColorRoles,
    t: Float
): CoverColorRoles {
    if (from == to) return to
    val u = if (t.isNaN()) 1f else t.coerceIn(0f, 1f)
    if (u <= 0f) return from
    if (u >= 1f) return to
    return CoverColorRoles(
        seed = lerpOklabColor(from.seed, to.seed, u),
        palette = to.palette,
        isDark = to.isDark,
        primary = lerpOklabColor(from.primary, to.primary, u),
        onPrimary = lerpOklabColor(from.onPrimary, to.onPrimary, u),
        primaryContainer = lerpOklabColor(from.primaryContainer, to.primaryContainer, u),
        onPrimaryContainer = lerpOklabColor(from.onPrimaryContainer, to.onPrimaryContainer, u),
        onPrimaryContainerSubtle = lerpOklabColor(from.onPrimaryContainerSubtle, to.onPrimaryContainerSubtle, u),
        secondaryContainer = lerpOklabColor(from.secondaryContainer, to.secondaryContainer, u),
        onSecondaryContainer = lerpOklabColor(from.onSecondaryContainer, to.onSecondaryContainer, u),
        stageLyricPrimary = lerpOklabColor(from.stageLyricPrimary, to.stageLyricPrimary, u)
    )
}

/**
 * 面向弹窗/抽屉/开关的 OKLab 语义角色动画：
 * - 先对离散目标种子一次性解析 [CoverColorRoles]，再以单 `Animatable(0f -> 1f)` 在 OKLab 空间平滑插值所有语义槽位，
 *   彻底根除把动画中间态种子喂入 `rememberCoverColorRoles` 引起的 1 帧色度悬崖闪跳；
 * - 深浅主题 (`isDark`) 翻转时立即无闪烁落位；中段连切/开关打断时实时快照当前插值态作为新起点，全程 C0 连续。
 */
@Composable
fun rememberAnimatedCoverColorRoles(
    targetSeedColor: Color,
    isDark: Boolean = LocalIsDarkTheme.current,
    baseSurfaceColor: Color = conceptSheetContainerColor(),
    durationMs: Int = 480
): CoverColorRoles {
    val targetRoles = remember(targetSeedColor, isDark, baseSurfaceColor) {
        targetSeedColor.toCoverColorRoles(isDark = isDark, baseSurface = baseSurfaceColor)
    }
    val reducedMotion = LocalReducedMotionEnabled.current
    val effectiveDuration = if (reducedMotion) minOf(durationMs, 100).coerceAtLeast(0) else durationMs.coerceAtLeast(0)
    val latestDurationMs by rememberUpdatedState(effectiveDuration)

    val progress = remember { Animatable(1f) }
    var fromRoles by remember { mutableStateOf(targetRoles) }
    var toRoles by remember { mutableStateOf(targetRoles) }

    LaunchedEffect(targetRoles) {
        if (targetRoles == toRoles && progress.value >= 0.999f) return@LaunchedEffect
        val animDuration = latestDurationMs
        if (toRoles.isDark != targetRoles.isDark || animDuration <= 0) {
            fromRoles = targetRoles
            toRoles = targetRoles
            progress.snapTo(1f)
        } else {
            val liveCurrent = lerpCoverColorRolesOklab(fromRoles, toRoles, progress.value)
            fromRoles = liveCurrent
            toRoles = liveCurrent
            progress.snapTo(0f)
            toRoles = targetRoles
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = animDuration,
                    easing = OklabColorTransitionEasing
                )
            )
        }
    }

    if (toRoles.isDark != targetRoles.isDark) {
        return targetRoles
    }
    val curProgress = progress.value
    if (curProgress >= 0.999f || fromRoles == toRoles) {
        return toRoles
    }
    return lerpCoverColorRolesOklab(fromRoles, toRoles, curProgress)
}

/**
 * 动态取色深色背景前景内容可读性增强算法（基于 13 级明度色阶 Tonal Palette）：
 * - 在完全锁定原取色色相 (Hue) 不变的前提下，将过暗的种子色映射至对应明度色阶（默认约 Tone 80），
 *   既保留鲜明的封面取色色相特征，又消除深色舞台/背景上的阅读吃力问题。
 */
fun Color.readableOnDarkSurface(minLuminance: Float = 0.42f): Color {
    val key = ReadableColorCacheKey(this.value.toLong(), minLuminance.toBits())
    return CoverColorRolesCache.getOrPutReadable(key) {
        if (this.perceptualLuminance() >= minLuminance) {
            this
        } else {
            val targetTone = ceil(relativeLuminanceToTone(minLuminance)).toInt().coerceIn(71, 95)
            this.toTonalPalette().tone(targetTone).copy(alpha = this.alpha)
        }
    }
}

/**
 * 动态取色深色卡片内次级副标题/说明文案可读性增强：
 * - 基于 13 级色阶映射至 Tone 80~92 明度区间，确保小字号副标题在深色背景上清晰通透。
 */
fun Color.readableSubtleOnDarkSurface(minLuminance: Float = 0.54f): Color {
    val key = ReadableColorCacheKey(this.value.toLong(), minLuminance.toBits())
    return CoverColorRolesCache.getOrPutSubtle(key) {
        val targetTone = ceil(relativeLuminanceToTone(minLuminance)).toInt().coerceIn(80, 92)
        this.toTonalPalette().tone(targetTone).copy(alpha = 0.94f)
    }
}

/**
 * 动态取色浅色沉浸背景前景内容可读性增强算法（用于浅色「沉浸渐变」封面舞台）：
 * - 锁定原色相不变，将过亮种子色压降至低明度 Tone 16~38，保障 WCAG AA+ 对比度。
 */
fun Color.readableOnLightSurface(maxLuminance: Float = 0.16f): Color {
    val key = ReadableColorCacheKey(this.value.toLong() xor 0x5A5A5A5AL, maxLuminance.toBits())
    return CoverColorRolesCache.getOrPutReadable(key) {
        if (this.perceptualLuminance() <= maxLuminance) {
            this
        } else {
            val targetTone = floor(relativeLuminanceToTone(maxLuminance)).toInt().coerceIn(16, 38)
            this.toTonalPalette().tone(targetTone).copy(alpha = this.alpha)
        }
    }
}
