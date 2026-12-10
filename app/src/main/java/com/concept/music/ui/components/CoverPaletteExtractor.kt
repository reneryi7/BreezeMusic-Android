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
import com.concept.music.util.BoundedLruCache
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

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
private val coverPaletteCoalesceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
private val inFlightCoverPalettes = ConcurrentHashMap<String, Deferred<CoverExtractedPalette?>>()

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
 * 对角三区 RGB 均值 + 24 桶 HSV 色相直方图封面取色（沿用 4f00e44 实现），
 * 提供 [DEFAULT_STATIC_COVER_PALETTE] 与 [resolveCachedCoverPaletteSync] 供评论页与平滑过渡复用。
 */
internal fun extractCoverMeshColorsFromPixels(
    pixels: IntArray,
    width: Int,
    height: Int
): CoverExtractedPalette? {
    if (width <= 0 || height <= 0 || pixels.size < width * height) return null

    var r1 = 0L; var g1 = 0L; var b1 = 0L; var count1 = 0L
    var r2 = 0L; var g2 = 0L; var b2 = 0L; var count2 = 0L
    var r3 = 0L; var g3 = 0L; var b3 = 0L; var count3 = 0L

    // 全屏沉浸渐变封面边缘自然融色采样（顶带 / 底带 / 底左 / 底右，同一次 48x48 遍历零额外开销）
    val topBandLimit = max(1, (height * 0.22f).toInt())
    val bottomBandStart = (height * 0.72f).toInt().coerceIn(0, height - 1)
    var topR = 0L; var topG = 0L; var topB = 0L; var topCnt = 0L
    var botR = 0L; var botG = 0L; var botB = 0L; var botCnt = 0L
    var botLR = 0L; var botLG = 0L; var botLB = 0L; var botLCnt = 0L
    var botRR = 0L; var botRG = 0L; var botRB = 0L; var botRCnt = 0L

    // 24-bin hue histogram for 3-color vivid accent extraction
    val hueWeights = FloatArray(24)
    val hueSatSum = FloatArray(24)
    val hueValSum = FloatArray(24)

    fun rgbToHsvPure(r: Int, g: Int, b: Int, out: FloatArray) {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val max = maxOf(rf, gf, bf)
        val minVal = minOf(rf, gf, bf)
        val delta = max - minVal
        val hRaw = when {
            delta <= 1e-5f -> 0f
            max == rf -> 60f * (((gf - bf) / delta) % 6f)
            max == gf -> 60f * (((bf - rf) / delta) + 2f)
            else -> 60f * (((rf - gf) / delta) + 4f)
        }
        out[0] = if (hRaw < 0f) hRaw + 360f else hRaw
        out[1] = if (max <= 1e-5f) 0f else delta / max
        out[2] = max
    }

    fun hsvToComposePure(h: Float, s: Float, v: Float): Color {
        val cleanH = ((h % 360f) + 360f) % 360f
        val cleanS = s.coerceIn(0f, 1f)
        val cleanV = v.coerceIn(0f, 1f)
        val c = cleanV * cleanS
        val x = c * (1f - abs(((cleanH / 60f) % 2f) - 1f))
        val m = cleanV - c
        val sector = (cleanH / 60f).toInt().coerceIn(0, 5)
        val (r1f, g1f, b1f) = when (sector) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return Color(
            red = (r1f + m).coerceIn(0f, 1f),
            green = (g1f + m).coerceIn(0f, 1f),
            blue = (b1f + m).coerceIn(0f, 1f),
            alpha = 1f
        )
    }

    val hsv = FloatArray(3)
    for (y in 0 until height) {
        val rowOffset = y * width
        for (x in 0 until width) {
            val pixel = pixels[rowOffset + x]
            val r = (pixel ushr 16) and 0xFF
            val g = (pixel ushr 8) and 0xFF
            val b = pixel and 0xFF
            when {
                x + y < (width + height) / 3 -> {
                    r1 += r; g1 += g; b1 += b; count1++
                }
                x + y < ((width + height) * 2) / 3 -> {
                    r2 += r; g2 += g; b2 += b; count2++
                }
                else -> {
                    r3 += r; g3 += g; b3 += b; count3++
                }
            }
            if (y < topBandLimit) {
                topR += r; topG += g; topB += b; topCnt++
            }
            if (y >= bottomBandStart) {
                botR += r; botG += g; botB += b; botCnt++
                if (x < width / 2) {
                    botLR += r; botLG += g; botLB += b; botLCnt++
                } else {
                    botRR += r; botRG += g; botRB += b; botRCnt++
                }
            }

            rgbToHsvPure(r, g, b, hsv)
            val hue = hsv[0]
            val sat = hsv[1]
            val v = hsv[2]
            if (sat >= 0.16f && v in 0.18f..0.97f) {
                val bin = ((hue / 15f).toInt()).coerceIn(0, 23)
                val centerBias = 1f - 0.28f * (abs(x - width * 0.5f) / (width * 0.5f).coerceAtLeast(1f))
                val weight = (sat * sat + 0.12f) * (v * 0.85f + 0.15f) * centerBias
                hueWeights[bin] += weight
                hueSatSum[bin] += sat * weight
                hueValSum[bin] += v * weight
            }
        }
    }

    fun normalizeForDarkMesh(rAvg: Int, gAvg: Int, bAvg: Int, hueShift: Float): Color {
        val tmpHsv = FloatArray(3)
        rgbToHsvPure(rAvg, gAvg, bAvg, tmpHsv)
        val h = (tmpHsv[0] + hueShift + 360f) % 360f
        val s = tmpHsv[1].coerceIn(0.38f, 0.74f)
        val v = tmpHsv[2].coerceIn(0.15f, 0.28f)
        return hsvToComposePure(h, s, v)
    }

    val c1 = if (count1 > 0) {
        normalizeForDarkMesh((r1 / count1).toInt(), (g1 / count1).toInt(), (b1 / count1).toInt(), 0f)
    } else Color(0xFF1A2C38)

    val c2 = if (count2 > 0) {
        normalizeForDarkMesh((r2 / count2).toInt(), (g2 / count2).toInt(), (b2 / count2).toInt(), 24f)
    } else Color(0xFF1B1932)

    val c3 = if (count3 > 0) {
        normalizeForDarkMesh((r3 / count3).toInt(), (g3 / count3).toInt(), (b3 / count3).toInt(), -28f)
    } else Color(0xFF162238)

    var bestBin = -1
    var bestWeight = 0f
    for (i in 0 until 24) {
        if (hueWeights[i] > bestWeight) {
            bestWeight = hueWeights[i]
            bestBin = i
        }
    }

    val dominantAccent: Color
    val secondaryAccent: Color
    val tertiaryAccent: Color
    if (bestBin != -1) {
        val domHue = (bestBin * 15f + 7.5f) % 360f
        val domSat = (hueSatSum[bestBin] / hueWeights[bestBin]).coerceIn(0.58f, 0.88f)
        val domVal = (hueValSum[bestBin] / hueWeights[bestBin]).coerceIn(0.82f, 0.96f)
        dominantAccent = hsvToComposePure(domHue, domSat, domVal)

        var secondBin = -1
        var secondWeight = 0f
        for (i in 0 until 24) {
            val dist = min(abs(i - bestBin), 24 - abs(i - bestBin))
            if (dist >= 2 && hueWeights[i] > secondWeight) {
                secondWeight = hueWeights[i]
                secondBin = i
            }
        }
        val secHue = if (secondBin != -1 && secondWeight > bestWeight * 0.16f) {
            (secondBin * 15f + 7.5f) % 360f
        } else {
            (domHue + 36f) % 360f
        }
        val secSat = if (secondBin != -1 && hueWeights[secondBin] > 0f) {
            (hueSatSum[secondBin] / hueWeights[secondBin]).coerceIn(0.55f, 0.90f)
        } else (domSat * 0.95f).coerceIn(0.55f, 0.90f)
        secondaryAccent = hsvToComposePure(secHue, secSat, 0.95f)

        var thirdBin = -1
        var thirdWeight = 0f
        for (i in 0 until 24) {
            val dist1 = min(abs(i - bestBin), 24 - abs(i - bestBin))
            val dist2 = if (secondBin != -1) min(abs(i - secondBin), 24 - abs(i - secondBin)) else 12
            if (dist1 >= 2 && dist2 >= 2 && hueWeights[i] > thirdWeight) {
                thirdWeight = hueWeights[i]
                thirdBin = i
            }
        }
        val terHue = if (thirdBin != -1 && thirdWeight > bestWeight * 0.10f) {
            (thirdBin * 15f + 7.5f) % 360f
        } else {
            (domHue + 288f) % 360f
        }
        val terSat = if (thirdBin != -1 && hueWeights[thirdBin] > 0f) {
            (hueSatSum[thirdBin] / hueWeights[thirdBin]).coerceIn(0.54f, 0.88f)
        } else (domSat * 0.92f).coerceIn(0.54f, 0.88f)
        tertiaryAccent = hsvToComposePure(terHue, terSat, 0.94f)
    } else {
        dominantAccent = ConceptPrimary
        secondaryAccent = ConceptCyanAccent
        tertiaryAccent = ConceptVioletAccent
    }

    fun linearChannel(c: Float): Float =
        if (c <= 0.04045f) c / 12.92f else Math.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()

    fun linearLum(c: Color): Float =
        0.2126f * linearChannel(c.red) + 0.7152f * linearChannel(c.green) + 0.0722f * linearChannel(c.blue)

    fun softenImmersiveEdge(rAvg: Int, gAvg: Int, bAvg: Int, maxSat: Float, nudgeMidContrast: Boolean): Color {
        val tmpHsv = FloatArray(3)
        rgbToHsvPure(rAvg, gAvg, bAvg, tmpHsv)
        val h = tmpHsv[0]
        val s = (tmpHsv[1] * 0.94f).coerceIn(0f, maxSat)
        var v = tmpHsv[2].coerceIn(0.10f, 0.95f)
        if (nudgeMidContrast) {
            val lum = linearLum(hsvToComposePure(h, s, v))
            // 避开 0.21~0.34 线性亮度盲区，使浅底深字与深底白字均稳定满足 WCAG AA 对比度
            if (lum in 0.21f..0.28f) {
                v = (v - 0.14f).coerceAtLeast(0.12f)
            } else if (lum > 0.28f && lum <= 0.35f) {
                v = (v + 0.12f).coerceAtMost(0.95f)
            }
        }
        return hsvToComposePure(h, s, v)
    }

    val immersiveTop = if (topCnt > 0) {
        softenImmersiveEdge((topR / topCnt).toInt(), (topG / topCnt).toInt(), (topB / topCnt).toInt(), 0.70f, false)
    } else c1

    val immersiveBot = if (botCnt > 0) {
        softenImmersiveEdge((botR / botCnt).toInt(), (botG / botCnt).toInt(), (botB / botCnt).toInt(), 0.58f, true)
    } else c2

    val immersiveBotDeep = if (botLCnt > 0 && botRCnt > 0) {
        val leftHsv = FloatArray(3)
        val rightHsv = FloatArray(3)
        rgbToHsvPure((botLR / botLCnt).toInt(), (botLG / botLCnt).toInt(), (botLB / botLCnt).toInt(), leftHsv)
        rgbToHsvPure((botRR / botRCnt).toInt(), (botRG / botRCnt).toInt(), (botRB / botRCnt).toInt(), rightHsv)
        // 选取更有氛围色彩的一侧与底带主色柔和融合，复刻酷狗官方双色弥散底景
        val pickLeft = leftHsv[1] >= rightHsv[1]
        val altR = if (pickLeft) (botLR / botLCnt).toInt() else (botRR / botRCnt).toInt()
        val altG = if (pickLeft) (botLG / botLCnt).toInt() else (botRG / botRCnt).toInt()
        val altB = if (pickLeft) (botLB / botLCnt).toInt() else (botRB / botRCnt).toInt()
        val blendR = (((botR / botCnt).toInt() * 0.45f) + (altR * 0.55f)).toInt()
        val blendG = (((botG / botCnt).toInt() * 0.45f) + (altG * 0.55f)).toInt()
        val blendB = (((botB / botCnt).toInt() * 0.45f) + (altB * 0.55f)).toInt()
        val baseDeep = softenImmersiveEdge(blendR, blendG, blendB, 0.56f, true)
        val deepHsv = FloatArray(3)
        rgbToHsvPure((baseDeep.red * 255).toInt(), (baseDeep.green * 255).toInt(), (baseDeep.blue * 255).toInt(), deepHsv)
        val shiftedH = (deepHsv[0] + if (pickLeft) -10f else 10f + 360f) % 360f
        val isLightBot = (0.2126f * immersiveBot.red + 0.7152f * immersiveBot.green + 0.0722f * immersiveBot.blue) >= 0.52f
        val adjustedV = if (isLightBot) {
            (deepHsv[2] + 0.05f).coerceIn(0.68f, 0.96f)
        } else {
            (deepHsv[2] - 0.06f).coerceIn(0.08f, 0.56f)
        }
        hsvToComposePure(shiftedH, (deepHsv[1] * 0.92f).coerceIn(0f, 0.55f), adjustedV)
    } else immersiveBot

    return CoverExtractedPalette(
        meshPrimary = c1,
        meshSecondary = c2,
        meshTertiary = c3,
        dominantAccent = dominantAccent,
        secondaryAccent = secondaryAccent,
        tertiaryAccent = tertiaryAccent,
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
        val sampleBmp = if (srcW > 48 || srcH > 48) {
            Bitmap.createScaledBitmap(readableBmp, 48, 48, true).also {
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
                .size(48, 48)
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
