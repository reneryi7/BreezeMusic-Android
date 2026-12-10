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
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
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

private fun oklabToComposeColor(l: Float, a: Float, b: Float, alpha: Float = 1f): Color {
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

/**
 * 零堆分配 HSV -> WCAG 相对亮度计算（供 12 步二分查找使用，避免每次迭代构造 Triple 与 Color 对象）。
 */
private fun hsvPerceptualLuminanceFast(cleanH: Float, cleanS: Float, cleanV: Float): Float {
    val c = cleanV * cleanS
    val hDiv60 = cleanH / 60f
    val x = c * (1f - abs((hDiv60 % 2f) - 1f))
    val m = cleanV - c
    val r: Float
    val g: Float
    val b: Float
    when (hDiv60.toInt().coerceIn(0, 5)) {
        0 -> { r = c + m; g = x + m; b = m }
        1 -> { r = x + m; g = c + m; b = m }
        2 -> { r = m; g = c + m; b = x + m }
        3 -> { r = m; g = x + m; b = c + m }
        4 -> { r = x + m; g = m; b = c + m }
        else -> { r = c + m; g = m; b = x + m }
    }
    return 0.2126f * srgbChannelToLinearFast(r) +
        0.7152f * srgbChannelToLinearFast(g) +
        0.0722f * srgbChannelToLinearFast(b)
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
 * 封面种子色（Seed Color）的 13 级明度色阶调色板（Tonal Palette，Tone 0 ~ Tone 100）：
 * - 将封面取色结果视为“基酒（Seed Color）”，完全锁定其色相（Hue, ΔHue = 0°）；
 * - 按 CIE L* 感知明度扩展出从纯黑（Tone 0）到纯白（Tone 100）的 13 级色阶：
 *   [0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 95, 99, 100]；
 * - 低彩水墨/马卡龙/银灰种子（`0.04 < seedSaturation < 0.42`）采用平滑低彩保真曲线，彻底根除 `0.04` 处的饱和度悬崖暴冲；
 * - 高彩种子（`seedSaturation >= 0.42`）保持醇厚骨干 `[0.48, 0.88]` 与高明度清透稀释上限。
 */
@Immutable
data class CoverTonalPalette(
    val seed: Color,
    val hue: Float,
    val seedSaturation: Float
) {
    val tone20: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { tone(20) }
    val tone30: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { tone(30) }
    val tone40: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { tone(40) }
    val tone50: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { tone(50) }
    val tone80: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { tone(80) }
    val tone90: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { tone(90) }
    val tone95: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { tone(95) }
    val tone100: Color = Color.White

    /**
     * 获取指定明度色阶 (0..100) 对应的颜色，严格保持色相 [hue] 不变并对齐目标感知相对亮度。
     */
    fun tone(targetTone: Int): Color {
        val clampedTone = targetTone.coerceIn(0, 100)
        if (clampedTone <= 0) return Color.Black
        if (clampedTone >= 100) return Color.White

        val targetY = TONE_TO_LUMINANCE_LUT[clampedTone]
        val cleanH = ((hue % 360f) + 360f) % 360f
        // 无彩色/极低饱和度封面直接按目标相对亮度生成中性色阶
        if (seedSaturation <= 0.04f) {
            val cleanS = seedSaturation.coerceIn(0f, 1f)
            var lowV = 0f
            var highV = 1f
            repeat(12) {
                val midV = (lowV + highV) * 0.5f
                if (hsvPerceptualLuminanceFast(cleanH, cleanS, midV) < targetY) {
                    lowV = midV
                } else {
                    highV = midV
                }
            }
            return hsvToComposeColor(cleanH, cleanS, (lowV + highV) * 0.5f)
        }

        // 基酒色度骨干：高明度色阶（Tone 80+）按比例兑入苏打水适度收敛最高饱和度上限，保证清透不刺眼
        val baseSat = seedSaturation.coerceIn(0.48f, 0.88f)
        val maxSatForTone = when {
            clampedTone >= 99 -> baseSat.coerceAtMost(0.08f)
            clampedTone >= 95 -> baseSat.coerceAtMost(0.22f)
            clampedTone >= 90 -> baseSat.coerceAtMost(0.42f)
            clampedTone >= 80 -> baseSat.coerceAtMost(0.66f)
            else -> baseSat
        }

        val fullValY = hsvPerceptualLuminanceFast(cleanH, maxSatForTone, 1f)

        return if (targetY <= fullValY) {
            // 浓缩基酒阶段：保持同色相与醇厚饱和度 maxSatForTone，二分求解明度 V 精确命中 targetY
            var lowV = 0f
            var highV = 1f
            repeat(12) {
                val midV = (lowV + highV) * 0.5f
                val y = hsvPerceptualLuminanceFast(cleanH, maxSatForTone, midV)
                if (y < targetY) {
                    lowV = midV
                } else {
                    highV = midV
                }
            }
            hsvToComposeColor(cleanH, maxSatForTone, (lowV + highV) * 0.5f)
        } else {
            // 苏打水稀释阶段：固定明度 V = 1.0，在同色相下二分稀释饱和度 S 直至精确命中 targetY
            var lowS = 0f
            var highS = maxSatForTone
            repeat(12) {
                val midS = (lowS + highS) * 0.5f
                val y = hsvPerceptualLuminanceFast(cleanH, midS, 1f)
                if (y < targetY) {
                    // 饱和度越低，混入白光越多，相对亮度越高
                    highS = midS
                } else {
                    lowS = midS
                }
            }
            hsvToComposeColor(cleanH, (lowS + highS) * 0.5f, 1f)
        }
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
    return lerpCoverColorRolesOklab(fromRoles, toRoles, progress.value)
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
