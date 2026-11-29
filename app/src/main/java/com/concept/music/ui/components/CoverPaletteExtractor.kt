package com.concept.music.ui.components

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.OrientationEventListener
import android.graphics.drawable.BitmapDrawable
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatAlignLeft
import androidx.compose.material.icons.automirrored.rounded.FormatAlignRight
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricTimelineItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongDetailInfo
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.SystemLyricBridge
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.SystemBarAppearanceEffect
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.conceptSheetSpringEntrance
import com.concept.music.ui.theme.isConceptDarkTheme
import com.concept.music.ui.theme.rememberIsLifecycleStarted
import com.concept.music.ui.theme.rememberIsScreenActiveAndVisible
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.CoverStyle
import com.concept.music.ui.viewmodel.LyricAlignment
import com.concept.music.ui.viewmodel.LyricHighlightTheme
import com.concept.music.ui.viewmodel.PlayMode
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import com.concept.music.ui.viewmodel.SavedPlayQueue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.lerp
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import kotlin.math.min
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.pow
import com.concept.music.util.BoundedLruCache
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

internal data class CoverExtractedPalette(
    val meshPrimary: Color,
    val meshSecondary: Color,
    val meshTertiary: Color = Color(0xFF191B38),
    val dominantAccent: Color,
    val secondaryAccent: Color,
    val tertiaryAccent: Color = Color(0xFF8B7CFF)
)

internal val coverPaletteMemoryCache = BoundedLruCache<String, CoverExtractedPalette>(96)
private val coverPaletteCoalesceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
private val inFlightCoverPalettes = ConcurrentHashMap<String, Deferred<CoverExtractedPalette?>>()

internal fun extractCoverMeshColorsFromPixels(
    pixels: IntArray,
    width: Int,
    height: Int
): CoverExtractedPalette? {
    if (width <= 0 || height <= 0 || pixels.size < width * height) return null

    var r1 = 0L; var g1 = 0L; var b1 = 0L; var count1 = 0L
    var r2 = 0L; var g2 = 0L; var b2 = 0L; var count2 = 0L
    var r3 = 0L; var g3 = 0L; var b3 = 0L; var count3 = 0L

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

    return CoverExtractedPalette(
        meshPrimary = c1,
        meshSecondary = c2,
        meshTertiary = c3,
        dominantAccent = dominantAccent,
        secondaryAccent = secondaryAccent,
        tertiaryAccent = tertiaryAccent
    )
}

internal fun extractCoverMeshColorsFromBitmap(bitmap: Bitmap): CoverExtractedPalette? {
    val srcW = bitmap.width
    val srcH = bitmap.height
    if (srcW <= 0 || srcH <= 0) return null
    val sampleBmp = if (srcW > 48 || srcH > 48) {
        Bitmap.createScaledBitmap(bitmap, 48, 48, true)
    } else {
        bitmap
    }
    return try {
        val w = sampleBmp.width
        val h = sampleBmp.height
        val pixels = IntArray(w * h)
        sampleBmp.getPixels(pixels, 0, w, 0, 0, w, h)
        extractCoverMeshColorsFromPixels(pixels, w, h)
    } finally {
        if (sampleBmp !== bitmap && !sampleBmp.isRecycled) {
            sampleBmp.recycle()
        }
    }
}

internal suspend fun extractCoverMeshColors(
    context: Context,
    coverUrl: String
): CoverExtractedPalette? {
    if (coverUrl.isBlank()) return null
    coverPaletteMemoryCache[coverUrl]?.let { return it }
    val appCtx = context.applicationContext ?: context
    val created = coverPaletteCoalesceScope.async {
        try {
            coverPaletteMemoryCache[coverUrl]?.let { return@async it }
            val request = ImageRequest.Builder(appCtx)
                .data(coverUrl)
                .size(48, 48)
                .precision(coil.size.Precision.EXACT)
                .memoryCacheKey("${coverUrl}#palette_48")
                .allowHardware(false)
                .build()
            val result = appCtx.imageLoader.execute(request)
            val bitmap = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
                ?: return@async null
            extractCoverMeshColorsFromBitmap(bitmap)?.also { palette ->
                coverPaletteMemoryCache[coverUrl] = palette
            }
        } catch (_: Exception) {
            null
        } finally {
            inFlightCoverPalettes.remove(coverUrl)
        }
    }
    val existing = inFlightCoverPalettes.putIfAbsent(coverUrl, created)
    val activeDeferred = if (existing != null) {
        created.cancel()
        existing
    } else {
        created
    }
    return activeDeferred.await()
}
