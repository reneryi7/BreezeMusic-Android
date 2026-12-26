package com.concept.music.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.graphics.Color
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.SRGB_BYTE_TO_LINEAR
import com.concept.music.ui.theme.maxSrgbChromaAtOklabL
import com.concept.music.ui.theme.oklabRelativeLuminanceFast
import com.concept.music.ui.theme.oklabToComposeColor
import com.concept.music.ui.theme.oklchToComposeColor
import com.concept.music.util.BoundedLruCache
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

internal data class CoverExtractedPalette(
    val meshPrimary: Color,
    val meshSecondary: Color,
    val meshTertiary: Color = Color(0xFF191B38),
    val dominantAccent: Color,
    val secondaryAccent: Color,
    val tertiaryAccent: Color = Color(0xFF8B7CFF),
    val immersiveTopColor: Color = Color(0xFF1C273A),
    val immersiveBottomColor: Color = Color(0xFF162031),
    val immersiveBottomDeepColor: Color = Color(0xFF101927)
)

internal val DEFAULT_STATIC_COVER_PALETTE = CoverExtractedPalette(
    meshPrimary = Color(0xFF0E1A2F),
    meshSecondary = Color(0xFF13233F),
    meshTertiary = Color(0xFF191B38),
    dominantAccent = ConceptPrimary,
    secondaryAccent = ConceptCyanAccent,
    tertiaryAccent = ConceptVioletAccent
)

internal val coverPaletteMemoryCache = BoundedLruCache<String, CoverExtractedPalette>(96)
private const val COVER_PALETTE_FAILURE_TTL_MS = 60_000L
private val failedCoverPaletteCache = BoundedLruCache<String, Long>(128)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private val coverPaletteCoalesceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(2))
private val inFlightCoverPalettes = ConcurrentHashMap<String, Deferred<CoverExtractedPalette?>>()

internal fun clearFailedCoverPaletteCache() {
    failedCoverPaletteCache.clear()
}

private const val EXTRACTION_SAMPLE_SIZE = 64
private const val GRID_SLOT_COUNT = 4096 // 4-bit/channel (16x16x16)
private const val KMEANS_MAX_K = 10
private const val KMEANS_MAX_ITERS = 10
private const val CHROMA_HIST_BINS = 64
private const val DEG_TO_RAD = (PI / 180.0).toFloat()
private const val RAD_TO_DEG = (180.0 / PI).toFloat()

private class OklabCluster(
    var l: Float,
    var a: Float,
    var b: Float,
    var c: Float,
    var h: Float,
    var area: Float,
    var weight: Float,
    var avgY: Float,
    var score: Float = 0f
)

private fun oklabHueDistDeg(h1: Float, h2: Float): Float {
    val d = abs(((h1 - h2) % 360f + 360f) % 360f)
    return min(d, 360f - d)
}

private fun oklabHueFromAb(a: Float, b: Float): Float {
    val c = hypot(a, b)
    if (c <= 1e-5f) return 0f
    val deg = atan2(b.toDouble(), a.toDouble()).toFloat() * RAD_TO_DEG
    return if (deg < 0f) deg + 360f else deg
}

private fun isSkinToneOklch(l: Float, c: Float, h: Float): Boolean {
    return h in 36f..68f && c in 0.032f..0.115f && l in 0.46f..0.84f
}

/**
 * 极轻量 OKLab 2-簇主导众数聚类（用于全屏沉浸渐变封面上下边缘融色）：
 * 自动将边缘背景与白色/黑色专辑标题文字或小角标拆分为两个簇，并输出像素权重最大的主导边缘背景色，
 * 避免简单 RGB 均值受文字干扰发灰产生接缝。
 */
private fun resolveDominantEdgeModeOklab(
    ls: FloatArray,
    asArr: FloatArray,
    bs: FloatArray,
    ws: FloatArray,
    count: Int,
    outLab: FloatArray
) {
    if (count <= 0) {
        outLab[0] = 0.22f
        outLab[1] = 0f
        outLab[2] = 0f
        return
    }
    var sumL = 0f
    var sumA = 0f
    var sumB = 0f
    var sumW = 0f
    for (i in 0 until count) {
        val w = ws[i]
        sumL += ls[i] * w
        sumA += asArr[i] * w
        sumB += bs[i] * w
        sumW += w
    }
    if (sumW <= 1e-6f) {
        outLab[0] = 0.22f
        outLab[1] = 0f
        outLab[2] = 0f
        return
    }
    val meanL = sumL / sumW
    val meanA = sumA / sumW
    val meanB = sumB / sumW

    // 寻找距均值最远的极值像素作为分裂探测点；若边缘本身高度均匀则直接返回加权均值
    var farIdx = 0
    var maxDistSq = -1f
    for (i in 0 until count) {
        val dL = ls[i] - meanL
        val dA = asArr[i] - meanA
        val dB = bs[i] - meanB
        val dSq = dL * dL + dA * dA + dB * dB
        if (dSq > maxDistSq) {
            maxDistSq = dSq
            farIdx = i
        }
    }
    if (maxDistSq < 0.0016f) { // ΔE < 0.04 高度均匀
        outLab[0] = meanL
        outLab[1] = meanA
        outLab[2] = meanB
        return
    }

    // 种子 0 取距 farIdx 最远点（通常是与文字相反的主体背景色），种子 1 取 farIdx
    var oppIdx = 0
    var maxOppDistSq = -1f
    val fL = ls[farIdx]
    val fA = asArr[farIdx]
    val fB = bs[farIdx]
    for (i in 0 until count) {
        val dL = ls[i] - fL
        val dA = asArr[i] - fA
        val dB = bs[i] - fB
        val dSq = dL * dL + dA * dA + dB * dB
        if (dSq > maxOppDistSq) {
            maxOppDistSq = dSq
            oppIdx = i
        }
    }

    var c0L = ls[oppIdx]; var c0A = asArr[oppIdx]; var c0B = bs[oppIdx]
    var c1L = fL; var c1A = fA; var c1B = fB
    var w0 = 0f
    var w1 = 0f

    repeat(5) {
        var s0L = 0f; var s0A = 0f; var s0B = 0f; var tw0 = 0f
        var s1L = 0f; var s1A = 0f; var s1B = 0f; var tw1 = 0f
        for (i in 0 until count) {
            val l = ls[i]; val a = asArr[i]; val b = bs[i]; val w = ws[i]
            val d0 = (l - c0L) * (l - c0L) + (a - c0A) * (a - c0A) + (b - c0B) * (b - c0B)
            val d1 = (l - c1L) * (l - c1L) + (a - c1A) * (a - c1A) + (b - c1B) * (b - c1B)
            if (d0 <= d1) {
                s0L += l * w; s0A += a * w; s0B += b * w; tw0 += w
            } else {
                s1L += l * w; s1A += a * w; s1B += b * w; tw1 += w
            }
        }
        w0 = tw0
        w1 = tw1
        if (tw0 > 1e-6f) {
            c0L = s0L / tw0; c0A = s0A / tw0; c0B = s0B / tw0
        }
        if (tw1 > 1e-6f) {
            c1L = s1L / tw1; c1A = s1A / tw1; c1B = s1B / tw1
        }
    }

    if (w0 >= w1) {
        outLab[0] = c0L; outLab[1] = c0A; outLab[2] = c0B
    } else {
        outLab[0] = c1L; outLab[1] = c1A; outLab[2] = c1B
    }
}

private fun softenImmersiveEdgeOklab(
    rawL: Float,
    rawA: Float,
    rawB: Float,
    maxChroma: Float,
    nudgeMidContrast: Boolean
): Color {
    val rawC = hypot(rawA, rawB)
    val scaleC = if (rawC > maxChroma && rawC > 1e-6f) maxChroma / rawC else 1f
    val a = rawA * scaleC * 0.94f
    val b = rawB * scaleC * 0.94f
    var l = rawL.coerceIn(0.16f, 0.94f)
    if (nudgeMidContrast) {
        val lum = oklabRelativeLuminanceFast(l, a, b)
        // 避开 0.13~0.36 线性相对亮度对比度盲区：
        // - 暗中调（0.13..0.28）温和沉降为深润底景（Y <= ~0.095），确保沉浸封面页动态取色与黑胶/歌词页一致而不被 WCAG 漂白；
        // - 亮中调（0.28..0.36）温和提亮至通透浅景（Y >= ~0.40），确保浅底 OKLCH Tone 40/36 清晰锐利不发黑。
        if (lum in 0.13f..0.28f) {
            val drop = 0.055f + 0.075f * ((lum - 0.13f) / 0.15f).coerceIn(0f, 1f)
            l = (l - drop).coerceAtLeast(0.16f)
        } else if (lum > 0.28f && lum <= 0.36f) {
            val lift = 0.090f - 0.035f * ((lum - 0.28f) / 0.08f).coerceIn(0f, 1f)
            l = (l + lift).coerceAtMost(0.94f)
        }
    }
    return oklabToComposeColor(l, a, b)
}

/**
 * 0ms 同步查询封面动态取色内存缓存（同时匹配原始 URL 与归一化 150px 缩略图 URL，绝不抛异常或触发 IO）。
 */
internal fun resolveCachedCoverPaletteSync(coverUrl: String?): CoverExtractedPalette? {
    if (coverUrl.isNullOrBlank()) return null
    coverPaletteMemoryCache[coverUrl]?.let { return it }
    val normalizedThumbUrl = normalizeKugouThumbUrl(coverUrl, "150")
    if (normalizedThumbUrl.isNotBlank() && normalizedThumbUrl != coverUrl) {
        coverPaletteMemoryCache[normalizedThumbUrl]?.let { return it }
    }
    return null
}

/**
 * 纯 Kotlin 零依赖 OKLab 3D 聚类封面取色引擎：
 * 1. 4-bit/通道 3D 网格预归并（4096 槽原生数组零装箱），并按 64 桶 O(N) 统计全图 OKLab 色度 90 分位 `p90(C)`；
 * 2. 确定性加权 K-Means++（`K <= 10`，最多 10 轮）+ 色相感知近簇合并，真实提取封面 1~3 个视觉主簇；
 * 3. 忠实中性黑白/极低彩封面识别（`p90(C) < 0.028` 且无显著鲜艳点缀簇 -> 高级银灰/炭黑中性色阶，杜绝蓝青误落与噪点爆彩）；
 * 4. 音乐封面启发式评分器（面积 × 感知色度 × 相对色域饱度 + 温和肤色降权），严禁 `+36°/+288°` 无中生有捏造假色；
 * 5. 保相对色度提亮（暗红/深蓝提亮不发灰）+ 明黄防发绿反橄榄暗底校准 + 沉浸渐变上下边缘 OKLab 2-簇众数去文字融色。
 */
internal fun extractCoverMeshColorsFromPixels(
    pixels: IntArray,
    width: Int,
    height: Int
): CoverExtractedPalette? {
    if (width <= 0 || height <= 0 || pixels.size < width * height) return null
    val totalPixels = width * height

    // 1. 4-bit/通道网格预归并（最多 4096 槽，通常占用 150~350 槽，零 HashMap 装箱）
    val slotToDense = IntArray(GRID_SLOT_COUNT) { -1 }
    var denseCap = min(totalPixels, 512).coerceAtLeast(16)
    var ptsSumL = FloatArray(denseCap)
    var ptsSumA = FloatArray(denseCap)
    var ptsSumB = FloatArray(denseCap)
    var ptsSumW = FloatArray(denseCap)
    var ptsSumY = FloatArray(denseCap)
    var ptsCount = IntArray(denseCap)
    var nPts = 0

    // O(N) 64 桶 OKLab 色度分布直方图（覆盖 C ∈ [0, 0.32]，精确求 p90(C) 无需排序）
    val chromaHist = IntArray(CHROMA_HIST_BINS)

    // 全屏沉浸渐变封面上下边缘带采样缓冲（顶 18% / 底 22% 边缘加权）
    val topBandLimit = max(1, (height * 0.18f).toInt())
    val bottomBandStart = (height * 0.78f).toInt().coerceIn(0, height - 1)
    val topMaxSamples = topBandLimit * width
    val botBandHeight = (height - bottomBandStart).coerceAtLeast(1)
    val botMaxSamples = botBandHeight * width
    val halfW = (width / 2).coerceAtLeast(1)
    val botLeftMaxSamples = (botBandHeight * halfW).coerceAtLeast(1)
    val botRightMaxSamples = (botBandHeight * (width - halfW).coerceAtLeast(1)).coerceAtLeast(1)

    val topLs = FloatArray(topMaxSamples)
    val topAs = FloatArray(topMaxSamples)
    val topBs = FloatArray(topMaxSamples)
    val topWs = FloatArray(topMaxSamples)
    var topN = 0

    val botLs = FloatArray(botMaxSamples)
    val botAs = FloatArray(botMaxSamples)
    val botBs = FloatArray(botMaxSamples)
    val botWs = FloatArray(botMaxSamples)
    var botN = 0

    val botLLs = FloatArray(botLeftMaxSamples)
    val botLAs = FloatArray(botLeftMaxSamples)
    val botLBs = FloatArray(botLeftMaxSamples)
    val botLWs = FloatArray(botLeftMaxSamples)
    var botLN = 0

    val botRLs = FloatArray(botRightMaxSamples)
    val botRAs = FloatArray(botRightMaxSamples)
    val botRBs = FloatArray(botRightMaxSamples)
    val botRWs = FloatArray(botRightMaxSamples)
    var botRN = 0

    val edgeX = if (width >= 16) max(1, (width * 0.06f).toInt()) else 0
    val edgeY = if (height >= 16) max(1, (height * 0.06f).toInt()) else 0
    val invHeightSpan = 1f / (height - 1).coerceAtLeast(1).toFloat()
    val invTopBand = 1f / topBandLimit.toFloat()
    val invBotBand = 1f / (height - bottomBandStart).coerceAtLeast(1).toFloat()

    var globalSumA = 0f
    var globalSumB = 0f
    var globalSumW = 0f

    for (y in 0 until height) {
        val rowOffset = y * width
        val inInnerY = y >= edgeY && y < height - edgeY
        val normY = y * invHeightSpan
        val isTopBand = y < topBandLimit
        val isBotBand = y >= bottomBandStart
        // 越靠近真实裁切边界权重越高（顶边 1.6 -> 0.6；底边 0.6 -> 1.6）
        val topEdgeWeight = if (isTopBand) 1.6f - 1.0f * (y * invTopBand) else 0f
        val botEdgeWeight = if (isBotBand) 0.6f + 1.0f * ((y - bottomBandStart) * invBotBand) else 0f

        for (x in 0 until width) {
            val pixel = pixels[rowOffset + x]
            val r = (pixel ushr 16) and 0xFF
            val g = (pixel ushr 8) and 0xFF
            val b = pixel and 0xFF

            val lr = SRGB_BYTE_TO_LINEAR[r]
            val lg = SRGB_BYTE_TO_LINEAR[g]
            val lb = SRGB_BYTE_TO_LINEAR[b]

            val lc = cbrt((0.4122214708f * lr + 0.5363325363f * lg + 0.0514459929f * lb).coerceAtLeast(0f).toDouble()).toFloat()
            val mc = cbrt((0.2119034982f * lr + 0.6806995451f * lg + 0.1073969566f * lb).coerceAtLeast(0f).toDouble()).toFloat()
            val sc = cbrt((0.0883024619f * lr + 0.2817188376f * lg + 0.6299787005f * lb).coerceAtLeast(0f).toDouble()).toFloat()

            val labL = 0.2104542553f * lc + 0.7936177850f * mc - 0.0040720468f * sc
            val labA = 1.9779984951f * lc - 2.4285922050f * mc + 0.4505937099f * sc
            val labB = 0.0259040371f * lc + 0.7827717662f * mc - 0.8086757660f * sc

            val chroma = hypot(labA, labB)
            val cBin = (chroma * 200f).toInt().coerceIn(0, CHROMA_HIST_BINS - 1)
            chromaHist[cBin]++

            val sw = if (inInnerY && x >= edgeX && x < width - edgeX) 1.0f else 0.72f
            globalSumA += labA * sw
            globalSumB += labB * sw
            globalSumW += sw

            val slot = ((r ushr 4) shl 8) or ((g ushr 4) shl 4) or (b ushr 4)
            var dIdx = slotToDense[slot]
            if (dIdx < 0) {
                if (nPts >= denseCap) {
                    val newCap = min(GRID_SLOT_COUNT, denseCap * 2)
                    ptsSumL = ptsSumL.copyOf(newCap)
                    ptsSumA = ptsSumA.copyOf(newCap)
                    ptsSumB = ptsSumB.copyOf(newCap)
                    ptsSumW = ptsSumW.copyOf(newCap)
                    ptsSumY = ptsSumY.copyOf(newCap)
                    ptsCount = ptsCount.copyOf(newCap)
                    denseCap = newCap
                }
                dIdx = nPts++
                slotToDense[slot] = dIdx
            }
            ptsSumL[dIdx] += labL * sw
            ptsSumA[dIdx] += labA * sw
            ptsSumB[dIdx] += labB * sw
            ptsSumW[dIdx] += sw
            ptsSumY[dIdx] += normY * sw
            ptsCount[dIdx]++

            if (isTopBand && topN < topMaxSamples) {
                topLs[topN] = labL; topAs[topN] = labA; topBs[topN] = labB; topWs[topN] = topEdgeWeight
                topN++
            }
            if (isBotBand && botN < botMaxSamples) {
                botLs[botN] = labL; botAs[botN] = labA; botBs[botN] = labB; botWs[botN] = botEdgeWeight
                botN++
                if (x < halfW) {
                    if (botLN < botLeftMaxSamples) {
                        botLLs[botLN] = labL; botLAs[botLN] = labA; botLBs[botLN] = labB; botLWs[botLN] = botEdgeWeight
                        botLN++
                    }
                } else {
                    if (botRN < botRightMaxSamples) {
                        botRLs[botRN] = labL; botRAs[botRN] = labA; botRBs[botRN] = labB; botRWs[botRN] = botEdgeWeight
                        botRN++
                    }
                }
            }
        }
    }

    if (nPts <= 0) return null

    // 归一化网格质心坐标
    val ptsL = FloatArray(nPts)
    val ptsA = FloatArray(nPts)
    val ptsB = FloatArray(nPts)
    val ptsW = FloatArray(nPts)
    val ptsY = FloatArray(nPts)
    val ptsC = FloatArray(nPts)
    var maxWIdx = 0
    var maxW = -1f
    for (i in 0 until nPts) {
        val w = ptsSumW[i].coerceAtLeast(1e-6f)
        val l = ptsSumL[i] / w
        val a = ptsSumA[i] / w
        val b = ptsSumB[i] / w
        ptsL[i] = l
        ptsA[i] = a
        ptsB[i] = b
        ptsW[i] = w
        ptsY[i] = ptsSumY[i] / w
        ptsC[i] = hypot(a, b)
        if (w > maxW) {
            maxW = w
            maxWIdx = i
        }
    }

    // 计算 p90(C)（O(64) 无排序）
    val p90Target = (totalPixels * 0.90f).toInt().coerceAtLeast(1)
    var accHist = 0
    var p90C = 0f
    for (bIdx in 0 until CHROMA_HIST_BINS) {
        accHist += chromaHist[bIdx]
        if (accHist >= p90Target) {
            p90C = (bIdx + 0.5f) / 200f
            break
        }
    }

    // 2. 计算沉浸渐变上下边缘主导众数融色（与主聚类解耦，黑白/彩色封面均精准贴合边缘）
    val topModeLab = FloatArray(3)
    val botModeLab = FloatArray(3)
    val botLModeLab = FloatArray(3)
    val botRModeLab = FloatArray(3)
    resolveDominantEdgeModeOklab(topLs, topAs, topBs, topWs, topN, topModeLab)
    resolveDominantEdgeModeOklab(botLs, botAs, botBs, botWs, botN, botModeLab)

    val immersiveTop = softenImmersiveEdgeOklab(
        rawL = topModeLab[0],
        rawA = topModeLab[1],
        rawB = topModeLab[2],
        maxChroma = 0.155f,
        nudgeMidContrast = false
    )
    val immersiveBot = softenImmersiveEdgeOklab(
        rawL = botModeLab[0],
        rawA = botModeLab[1],
        rawB = botModeLab[2],
        maxChroma = 0.135f,
        nudgeMidContrast = true
    )
    val immersiveBotDeep = if (botLN > 0 && botRN > 0) {
        resolveDominantEdgeModeOklab(botLLs, botLAs, botLBs, botLWs, botLN, botLModeLab)
        resolveDominantEdgeModeOklab(botRLs, botRAs, botRBs, botRWs, botRN, botRModeLab)
        val leftC = hypot(botLModeLab[1], botLModeLab[2])
        val rightC = hypot(botRModeLab[1], botRModeLab[2])
        val altLab = if (leftC >= rightC) botLModeLab else botRModeLab
        val blendL = botModeLab[0] * 0.45f + altLab[0] * 0.55f
        val blendA = botModeLab[1] * 0.45f + altLab[1] * 0.55f
        val blendB = botModeLab[2] * 0.45f + altLab[2] * 0.55f
        val isLightBot = oklabRelativeLuminanceFast(botModeLab[0], botModeLab[1], botModeLab[2]) >= 0.30f
        val deepL = if (isLightBot) {
            (blendL + 0.032f).coerceIn(0.66f, 0.95f)
        } else {
            (blendL - 0.048f).coerceIn(0.14f, 0.60f)
        }
        softenImmersiveEdgeOklab(
            rawL = deepL,
            rawA = blendA * 0.94f,
            rawB = blendB * 0.94f,
            maxChroma = 0.128f,
            nudgeMidContrast = true
        )
    } else {
        immersiveBot
    }

    // 3. 确定性加权 K-Means++（OKLab 空间，K <= 10，零随机性）
    val kCount = min(KMEANS_MAX_K, nPts)
    val centL = FloatArray(kCount)
    val centA = FloatArray(kCount)
    val centB = FloatArray(kCount)
    centL[0] = ptsL[maxWIdx]
    centA[0] = ptsA[maxWIdx]
    centB[0] = ptsB[maxWIdx]

    val minDistSq = FloatArray(nPts) { Float.MAX_VALUE }
    for (k in 1 until kCount) {
        val prevL = centL[k - 1]
        val prevA = centA[k - 1]
        val prevB = centB[k - 1]
        var bestNextIdx = 0
        var bestSeedScore = -1f
        for (i in 0 until nPts) {
            val dL = ptsL[i] - prevL
            val dA = ptsA[i] - prevA
            val dB = ptsB[i] - prevB
            val d2 = dL * dL + 1.65f * (dA * dA + dB * dB)
            if (d2 < minDistSq[i]) minDistSq[i] = d2
            val seedScore = minDistSq[i] * sqrt(ptsW[i]) * (0.28f + 3.6f * ptsC[i])
            if (seedScore > bestSeedScore) {
                bestSeedScore = seedScore
                bestNextIdx = i
            }
        }
        centL[k] = ptsL[bestNextIdx]
        centA[k] = ptsA[bestNextIdx]
        centB[k] = ptsB[bestNextIdx]
    }

    val assign = IntArray(nPts)
    val accL = FloatArray(kCount)
    val accA = FloatArray(kCount)
    val accB = FloatArray(kCount)
    val accW = FloatArray(kCount)
    val accY = FloatArray(kCount)
    val accCnt = IntArray(kCount)

    for (iter in 0 until KMEANS_MAX_ITERS) {
        var changed = false
        for (k in 0 until kCount) {
            accL[k] = 0f; accA[k] = 0f; accB[k] = 0f; accW[k] = 0f; accY[k] = 0f; accCnt[k] = 0
        }
        for (i in 0 until nPts) {
            val pL = ptsL[i]; val pA = ptsA[i]; val pB = ptsB[i]
            var bestK = 0
            var bestD = Float.MAX_VALUE
            for (k in 0 until kCount) {
                val dL = pL - centL[k]
                val dA = pA - centA[k]
                val dB = pB - centB[k]
                val d = dL * dL + 1.45f * (dA * dA + dB * dB)
                if (d < bestD) {
                    bestD = d
                    bestK = k
                }
            }
            if (assign[i] != bestK) {
                assign[i] = bestK
                changed = true
            }
            val w = ptsW[i]
            accL[bestK] += pL * w
            accA[bestK] += pA * w
            accB[bestK] += pB * w
            accW[bestK] += w
            accY[bestK] += ptsY[i] * w
            accCnt[bestK] += ptsCount[i]
        }
        for (k in 0 until kCount) {
            val tw = accW[k]
            if (tw > 1e-6f) {
                centL[k] = accL[k] / tw
                centA[k] = accA[k] / tw
                centB[k] = accB[k] / tw
            }
        }
        if (!changed && iter > 0) break
    }

    // 4. 构建簇并执行色相感知近簇合并（防止同色渐变碎裂，同时绝不合并异色高彩主簇）
    val rawClusters = ArrayList<OklabCluster>(kCount)
    val invTotalPx = 1f / totalPixels.toFloat()
    for (k in 0 until kCount) {
        val cnt = accCnt[k]
        val tw = accW[k]
        if (cnt <= 0 || tw <= 1e-6f) continue
        val clL = accL[k] / tw
        val clA = accA[k] / tw
        val clB = accB[k] / tw
        val clC = hypot(clA, clB)
        rawClusters.add(
            OklabCluster(
                l = clL,
                a = clA,
                b = clB,
                c = clC,
                h = oklabHueFromAb(clA, clB),
                area = cnt * invTotalPx,
                weight = tw,
                avgY = accY[k] / tw
            )
        )
    }
    if (rawClusters.isEmpty()) return null
    rawClusters.sortByDescending { it.area }

    val merged = ArrayList<OklabCluster>(rawClusters.size)
    for (cl in rawClusters) {
        var didMerge = false
        for (m in merged) {
            val dL = cl.l - m.l
            val dA = cl.a - m.a
            val dB = cl.b - m.b
            val de = sqrt(dL * dL + dA * dA + dB * dB)
            val bothChromatic = cl.c >= 0.045f && m.c >= 0.045f
            if (de < 0.045f && (!bothChromatic || oklabHueDistDeg(cl.h, m.h) < 26f)) {
                val totW = m.weight + cl.weight
                m.l = (m.l * m.weight + cl.l * cl.weight) / totW
                m.a = (m.a * m.weight + cl.a * cl.weight) / totW
                m.b = (m.b * m.weight + cl.b * cl.weight) / totW
                m.avgY = (m.avgY * m.weight + cl.avgY * cl.weight) / totW
                m.weight = totW
                m.area += cl.area
                m.c = hypot(m.a, m.b)
                m.h = oklabHueFromAb(m.a, m.b)
                didMerge = true
                break
            }
        }
        if (!didMerge) {
            merged.add(cl)
        }
    }

    // 5. 忠实中性黑白 / 极低彩封面通道（高级银灰炭黑，不做蓝青染色、不放大暗部噪点）
    val hasVividSpot = merged.any { it.c >= 0.075f && it.area >= 0.008f && it.l in 0.16f..0.94f }
    val isMonochrome = p90C < 0.028f && !hasVividSpot
    if (isMonochrome) {
        val meanA = if (globalSumW > 1e-6f) globalSumA / globalSumW else 0f
        val meanB = if (globalSumW > 1e-6f) globalSumB / globalSumW else 0f
        val meanC = hypot(meanA, meanB)
        val ta: Float
        val tb: Float
        if (meanC > 0.0035f) {
            val s = 0.0035f / meanC
            ta = meanA * s
            tb = meanB * s
        } else {
            ta = meanA * 0.40f
            tb = meanB * 0.40f
        }
        return CoverExtractedPalette(
            meshPrimary = oklabToComposeColor(0.22f, ta * 0.60f, tb * 0.60f),
            meshSecondary = oklabToComposeColor(0.17f, ta * 0.50f, tb * 0.50f),
            meshTertiary = oklabToComposeColor(0.27f, ta * 0.70f, tb * 0.70f),
            dominantAccent = oklabToComposeColor(0.84f, ta, tb),
            secondaryAccent = oklabToComposeColor(0.68f, ta * 0.85f, tb * 0.85f),
            tertiaryAccent = oklabToComposeColor(0.54f, ta * 0.70f, tb * 0.70f),
            immersiveTopColor = immersiveTop,
            immersiveBottomColor = immersiveBot,
            immersiveBottomDeepColor = immersiveBotDeep
        )
    }

    // 6. 音乐封面启发式评分器（面积 × 感知色度 × 相对色域饱度 + 温和人像肤色降权）
    val minCThresh = if (p90C >= 0.035f) 0.024f else 0.018f
    val candidates = ArrayList<OklabCluster>(merged.size)
    for (c in merged) {
        if (c.c >= minCThresh && c.l in 0.14f..0.945f && c.area >= 0.006f) {
            candidates.add(c)
        }
    }
    if (candidates.isEmpty()) {
        merged.sortedByDescending { it.c * sqrt(it.area) }.take(3).forEach { candidates.add(it) }
    }

    val hasStrongNonSkin = candidates.any {
        !isSkinToneOklch(it.l, it.c, it.h) && it.area >= 0.045f && it.c >= 0.065f
    }

    for (c in candidates) {
        val hRad = c.h * DEG_TO_RAD
        val cMax = max(0.04f, maxSrgbChromaAtOklabL(c.l, cos(hRad), sin(hRad)))
        val relC = (c.c / cMax).coerceAtMost(1f)
        val areaTerm = c.area.toDouble().pow(0.46).toFloat()
        val chromaTerm = c.c / (c.c + 0.070f)
        val lightTerm = when {
            c.l in 0.30f..0.86f -> 1.0f
            c.l < 0.30f -> 0.58f + 0.42f * ((c.l - 0.14f) / 0.16f).coerceIn(0f, 1f)
            else -> 0.62f + 0.38f * ((0.945f - c.l) / 0.085f).coerceIn(0f, 1f)
        }
        val skinMult = if (hasStrongNonSkin && isSkinToneOklch(c.l, c.c, c.h)) 0.56f else 1.0f
        c.score = areaTerm * (0.12f + 1.55f * chromaTerm + 0.45f * relC) * lightTerm * skinMult
    }
    candidates.sortByDescending { it.score }

    val p0 = candidates[0]
    var p1: OklabCluster? = null
    for (i in 1 until candidates.size) {
        val cand = candidates[i]
        if (oklabHueDistDeg(cand.h, p0.h) >= 34f &&
            cand.score >= p0.score * 0.24f &&
            cand.area >= 0.018f
        ) {
            p1 = cand
            break
        }
    }

    var p2: OklabCluster? = null
    if (p1 != null) {
        for (i in 1 until candidates.size) {
            val cand = candidates[i]
            if (cand === p1) continue
            if (oklabHueDistDeg(cand.h, p0.h) >= 32f &&
                oklabHueDistDeg(cand.h, p1.h) >= 32f &&
                cand.score >= p0.score * 0.18f &&
                cand.area >= 0.016f
            ) {
                p2 = cand
                break
            }
        }
    }

    // 保相对色度提亮：把高质感暗色（如暗猩红/深蓝）提至舞台强调明度时按原色域比例还原色度，同时绝不拉爆淡彩封面
    fun polishAccent(srcL: Float, srcC: Float, srcH: Float, minL: Float, maxL: Float): FloatArray {
        val hRad = srcH * DEG_TO_RAD
        val cosH = cos(hRad)
        val sinH = sin(hRad)
        val cMaxSrc = max(0.04f, maxSrgbChromaAtOklabL(srcL, cosH, sinH))
        val relC = (srcC / cMaxSrc).coerceAtMost(1f)
        val outL = (srcL * 0.45f + 0.40f).coerceIn(minL, maxL)
        val cMaxDst = max(0.04f, maxSrgbChromaAtOklabL(outL, cosH, sinH))
        val baseC = if (srcL < outL - 0.08f && relC >= 0.48f) {
            val liftedC = relC * cMaxDst * 0.88f
            max(srcC, min(liftedC, srcC * 1.55f))
        } else {
            srcC
        }
        val targetC = when {
            baseC < 0.055f -> min(0.082f, baseC * 1.15f)
            baseC < 0.120f -> min(0.175f, baseC * 1.10f)
            else -> min(0.220f, max(0.130f, baseC * 1.03f))
        }.coerceAtMost(cMaxDst * 0.96f)
        return floatArrayOf(outL, targetC, srcH)
    }

    // 深邃暗绒底色生成（含明黄防发绿反橄榄校准：压暗明黄时轻向暖琥珀金微移，绝不发绿发脏）
    fun makeDarkMesh(srcC: Float, srcH: Float, targetL: Float): Color {
        var adjH = srcH
        if (srcH in 86f..118f) {
            val t = (1f - abs(srcH - 102f) / 16f).coerceIn(0f, 1f)
            adjH = ((srcH - 13f * t) + 360f) % 360f
        }
        val outC = min(0.085f, srcC * 0.56f)
        return oklchToComposeColor(targetL, outC, adjH)
    }

    val acc0 = polishAccent(p0.l, p0.c, p0.h, 0.63f, 0.80f)
    val acc1: FloatArray
    val acc2: FloatArray

    if (p1 != null) {
        acc1 = polishAccent(p1.l, p1.c, p1.h, 0.59f, 0.78f)
        if (p2 != null) {
            acc2 = polishAccent(p2.l, p2.c, p2.h, 0.54f, 0.74f)
        } else {
            // 双色封面：第三色走真实 OKLab 桥接过渡色（互补色则取主色醇厚深阶避免中间发灰，绝不造假色）
            val r0 = acc0[2] * DEG_TO_RAD
            val r1 = acc1[2] * DEG_TO_RAD
            val a0 = acc0[1] * cos(r0); val b0 = acc0[1] * sin(r0)
            val a1 = acc1[1] * cos(r1); val b1 = acc1[1] * sin(r1)
            val dot = (a0 * a1 + b0 * b1) / (acc0[1] * acc1[1]).coerceAtLeast(1e-6f)
            acc2 = if (dot < -0.30f) {
                floatArrayOf(max(0.46f, acc0[0] - 0.14f), acc0[1] * 0.78f, acc0[2])
            } else {
                val mx = a0 * 0.55f + a1 * 0.45f
                val my = b0 * 0.55f + b1 * 0.45f
                floatArrayOf(
                    max(0.50f, (acc0[0] + acc1[0]) * 0.46f),
                    min(0.16f, hypot(mx, my) * 0.95f),
                    oklabHueFromAb(mx, my)
                )
            }
        }
    } else {
        // 单色封面：严禁 +36°/+288° 捏造假色，在真实同色族内构建优雅深浅层次
        val h0 = acc0[2]
        val hSec: Float
        val hTer: Float
        when {
            h0 in 86f..118f -> {
                // 明黄仅向暖琥珀金方向微移，杜绝偏绿
                hSec = (h0 - 11f + 360f) % 360f
                hTer = (h0 - 18f + 360f) % 360f
            }
            h0 in 10f..42f -> {
                hSec = (h0 - 6f + 360f) % 360f
                hTer = (h0 + 7f) % 360f
            }
            else -> {
                hSec = (h0 - 7f + 360f) % 360f
                hTer = (h0 + 7f) % 360f
            }
        }
        if (p90C < 0.025f && p0.area < 0.08f) {
            // 白底/黑底单色小点缀（如素描+红心）：第三色辅以高级微染银灰
            acc1 = floatArrayOf(max(0.52f, acc0[0] - 0.12f), acc0[1] * 0.74f, hSec)
            acc2 = floatArrayOf(0.64f, min(0.032f, acc0[1] * 0.20f), hTer)
        } else {
            acc1 = floatArrayOf(max(0.51f, acc0[0] - 0.12f), acc0[1] * 0.86f, hSec)
            acc2 = floatArrayOf(min(0.83f, acc0[0] + 0.09f), acc0[1] * 0.66f, hTer)
        }
    }

    // 上下空间构图对齐：若真第二色重心显著在主色上方，让顶区 meshPrimary 对应上色、底区 meshSecondary 对应下色
    val topMeshSrc = if (p1 != null && p1.avgY < p0.avgY - 0.10f) acc1 else acc0
    val botMeshSrc = if (p1 != null && p1.avgY < p0.avgY - 0.10f) acc0 else acc1

    return CoverExtractedPalette(
        meshPrimary = makeDarkMesh(topMeshSrc[1], topMeshSrc[2], 0.25f),
        meshSecondary = makeDarkMesh(botMeshSrc[1], botMeshSrc[2], 0.21f),
        meshTertiary = makeDarkMesh(acc2[1], acc2[2], 0.23f),
        dominantAccent = oklchToComposeColor(acc0[0], acc0[1], acc0[2]),
        secondaryAccent = oklchToComposeColor(acc1[0], acc1[1], acc1[2]),
        tertiaryAccent = oklchToComposeColor(acc2[0], acc2[1], acc2[2]),
        immersiveTopColor = immersiveTop,
        immersiveBottomColor = immersiveBot,
        immersiveBottomDeepColor = immersiveBotDeep
    )
}

internal fun extractCoverMeshColorsFromBitmap(bitmap: Bitmap): CoverExtractedPalette? {
    if (bitmap.isRecycled) return null
    val srcW = bitmap.width
    val srcH = bitmap.height
    if (srcW <= 0 || srcH <= 0) return null
    val isHardware = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
        bitmap.config == Bitmap.Config.HARDWARE
    var softwareCopy: Bitmap? = null
    var scaledCopy: Bitmap? = null
    return try {
        val readableBmp = if (isHardware) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)?.also { softwareCopy = it }
                ?: return null
        } else {
            bitmap
        }
        val sampleBmp = if (srcW > EXTRACTION_SAMPLE_SIZE || srcH > EXTRACTION_SAMPLE_SIZE) {
            Bitmap.createScaledBitmap(readableBmp, EXTRACTION_SAMPLE_SIZE, EXTRACTION_SAMPLE_SIZE, true).also {
                if (it !== readableBmp) scaledCopy = it
            }
        } else {
            readableBmp
        }
        if (sampleBmp.isRecycled) return null
        val w = sampleBmp.width
        val h = sampleBmp.height
        if (w <= 0 || h <= 0) return null
        val pixels = IntArray(w * h)
        sampleBmp.getPixels(pixels, 0, w, 0, 0, w, h)
        extractCoverMeshColorsFromPixels(pixels, w, h)
    } catch (_: Exception) {
        null
    } finally {
        scaledCopy?.let { if (!it.isRecycled) it.recycle() }
        softwareCopy?.let { if (!it.isRecycled) it.recycle() }
    }
}

internal suspend fun extractCoverMeshColors(
    context: Context,
    coverUrl: String
): CoverExtractedPalette? {
    if (coverUrl.isBlank()) return null
    resolveCachedCoverPaletteSync(coverUrl)?.let { return it }
    val normalizedThumbUrl = normalizeKugouThumbUrl(coverUrl, "150").ifBlank { coverUrl }
    val nowMs = System.currentTimeMillis()
    failedCoverPaletteCache[normalizedThumbUrl]?.let { failedAt ->
        if (nowMs - failedAt in 0L..COVER_PALETTE_FAILURE_TTL_MS) {
            return null
        }
        failedCoverPaletteCache.remove(normalizedThumbUrl)
    }
    val appCtx = context.applicationContext ?: context
    lateinit var created: Deferred<CoverExtractedPalette?>
    created = coverPaletteCoalesceScope.async(start = CoroutineStart.LAZY) {
        try {
            coverPaletteMemoryCache[normalizedThumbUrl]?.let {
                return@async it
            }
            val managedLocal = com.concept.music.data.repository.PlaylistCoverOverrideRepository
                .resolveVerifiedManagedCoverFile(appCtx, normalizedThumbUrl)
            val request = ImageRequest.Builder(appCtx)
                .data(managedLocal ?: normalizedThumbUrl)
                .size(EXTRACTION_SAMPLE_SIZE, EXTRACTION_SAMPLE_SIZE)
                .precision(coil.size.Precision.EXACT)
                .memoryCachePolicy(coil.request.CachePolicy.DISABLED)
                .diskCacheKey(normalizedThumbUrl)
                .allowHardware(false)
                .crossfade(false)
                .build()
            val result = appCtx.imageLoader.execute(request)
            val bitmap = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
            if (bitmap == null) {
                failedCoverPaletteCache[normalizedThumbUrl] = System.currentTimeMillis()
                return@async null
            }
            val extracted = extractCoverMeshColorsFromBitmap(bitmap)
            if (extracted != null) {
                failedCoverPaletteCache.remove(normalizedThumbUrl)
                coverPaletteMemoryCache[normalizedThumbUrl] = extracted
            } else {
                failedCoverPaletteCache[normalizedThumbUrl] = System.currentTimeMillis()
            }
            extracted
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            failedCoverPaletteCache[normalizedThumbUrl] = System.currentTimeMillis()
            null
        } finally {
            inFlightCoverPalettes.remove(normalizedThumbUrl, created)
        }
    }
    val existing = inFlightCoverPalettes.putIfAbsent(normalizedThumbUrl, created)
    val activeDeferred = if (existing != null) {
        created.cancel()
        existing
    } else {
        created.invokeOnCompletion {
            inFlightCoverPalettes.remove(normalizedThumbUrl, created)
        }
        created.start()
        created
    }
    return activeDeferred.await()
}
