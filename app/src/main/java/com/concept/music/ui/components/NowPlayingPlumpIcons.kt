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

@Composable
internal fun PlumpLandscapeModeCanvasIcon(
    color: Color,
    accentColor: Color,
    iconSize: androidx.compose.ui.unit.Dp = if (com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice) 29.dp else 24.dp
) {
    Canvas(modifier = Modifier.size(iconSize)) {
        val w = size.width
        val h = size.height
        val stroke = 2.2.dp.toPx() * (w / 24.dp.toPx()).coerceIn(0.85f, 1.35f)
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.10f, h * 0.24f),
            size = Size(w * 0.80f, h * 0.52f),
            cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        drawLine(accentColor, Offset(w * 0.26f, h * 0.58f), Offset(w * 0.42f, h * 0.40f), stroke * 0.9f, StrokeCap.Round)
        drawLine(accentColor, Offset(w * 0.26f, h * 0.58f), Offset(w * 0.40f, h * 0.58f), stroke * 0.9f, StrokeCap.Round)
        drawLine(accentColor, Offset(w * 0.26f, h * 0.58f), Offset(w * 0.26f, h * 0.44f), stroke * 0.9f, StrokeCap.Round)

        drawLine(color, Offset(w * 0.74f, h * 0.42f), Offset(w * 0.58f, h * 0.60f), stroke * 0.9f, StrokeCap.Round)
        drawLine(color, Offset(w * 0.74f, h * 0.42f), Offset(w * 0.60f, h * 0.42f), stroke * 0.9f, StrokeCap.Round)
        drawLine(color, Offset(w * 0.74f, h * 0.42f), Offset(w * 0.74f, h * 0.56f), stroke * 0.9f, StrokeCap.Round)
    }
}

internal fun createPlumpPlayTrianglePath(
    centerX: Float,
    centerY: Float,
    size: Float
): Path {
    val halfH = size * 0.50f
    val leftX = centerX - size * 0.42f
    val rightX = centerX + size * 0.48f
    val topY = centerY - halfH
    val bottomY = centerY + halfH
    val corner = size * 0.19f

    val p1 = Offset(leftX, topY)
    val p2 = Offset(rightX, centerY)
    val p3 = Offset(leftX, bottomY)

    fun moveAlong(from: Offset, to: Offset, dist: Float): Offset {
        val dx = to.x - from.x
        val dy = to.y - from.y
        val len = kotlin.math.sqrt(dx * dx + dy * dy).coerceAtLeast(0.001f)
        val r = (dist / len).coerceIn(0f, 0.45f)
        return Offset(from.x + dx * r, from.y + dy * r)
    }

    val p1a = moveAlong(p1, p3, corner)
    val p1b = moveAlong(p1, p2, corner)
    val p2a = moveAlong(p2, p1, corner)
    val p2b = moveAlong(p2, p3, corner)
    val p3a = moveAlong(p3, p2, corner)
    val p3b = moveAlong(p3, p1, corner)

    return Path().apply {
        moveTo(p1b.x, p1b.y)
        lineTo(p2a.x, p2a.y)
        quadraticBezierTo(p2.x, p2.y, p2b.x, p2b.y)
        lineTo(p3a.x, p3a.y)
        quadraticBezierTo(p3.x, p3.y, p3b.x, p3b.y)
        lineTo(p1a.x, p1a.y)
        quadraticBezierTo(p1.x, p1.y, p1b.x, p1b.y)
        close()
    }
}

/**
 * 连续几何插值播放/暂停形变绘制 (True Geometric Play/Pause Morph):
 * - 彻底淘汰 `morphProgress > 0.5f` 瞬间硬切；
 * - `morphProgress = 0f`（暂停态，显示饱满圆角播放三角） <-> `morphProgress = 1f`（播放态，分裂并延展为双圆角暂停竖柱）；
 * - 通过左右两组圆润四边几何路径连续线性插值，实现 120fps 丝滑无缝形变。
 */
internal fun DrawScope.drawContinuousPlayPauseMorph(
    morphProgress: Float,
    color: Color
) {
    val w = size.width
    val h = size.height
    if (w <= 2f || h <= 2f) return
    val p = morphProgress.coerceIn(0f, 1f)

    if (p <= 0.02f) {
        val triPath = createPlumpPlayTrianglePath(
            centerX = w * 0.54f,
            centerY = h * 0.50f,
            size = min(w, h) * 0.84f
        )
        drawPath(path = triPath, color = color)
        return
    }
    if (p >= 0.98f) {
        val barW = w * 0.24f
        val barH = h * 0.72f
        val topY = (h - barH) / 2f
        val leftX = w * 0.18f
        val rightX = w - leftX - barW
        val radius = CornerRadius(barW / 2f, barW / 2f)
        drawRoundRect(
            color = color,
            topLeft = Offset(leftX, topY),
            size = Size(barW, barH),
            cornerRadius = radius
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(rightX, topY),
            size = Size(barW, barH),
            cornerRadius = radius
        )
        return
    }

    fun lerpF(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    // 左半路径：从三角左半梯形平滑过渡到左暂停竖条
    val lTopLeftX = lerpF(w * 0.19f, w * 0.18f, p)
    val lTopLeftY = lerpF(h * 0.14f, h * 0.14f, p)
    val lTopRightX = lerpF(w * 0.53f, w * 0.42f, p)
    val lTopRightY = lerpF(h * 0.32f, h * 0.14f, p)
    val lBotRightX = lerpF(w * 0.53f, w * 0.42f, p)
    val lBotRightY = lerpF(h * 0.68f, h * 0.86f, p)
    val lBotLeftX = lerpF(w * 0.19f, w * 0.18f, p)
    val lBotLeftY = lerpF(h * 0.86f, h * 0.86f, p)

    // 右半路径：从三角右尖端平滑分裂延展为右暂停竖条
    val gapProgress = ((p - 0.10f) / 0.90f).coerceIn(0f, 1f)
    val rTopLeftX = lerpF(w * 0.51f, w * 0.58f, gapProgress)
    val rTopLeftY = lerpF(h * 0.31f, h * 0.14f, p)
    val rTopRightX = lerpF(w * 0.87f, w * 0.82f, p)
    val rTopRightY = lerpF(h * 0.50f, h * 0.14f, p)
    val rBotRightX = lerpF(w * 0.87f, w * 0.82f, p)
    val rBotRightY = lerpF(h * 0.50f, h * 0.86f, p)
    val rBotLeftX = lerpF(w * 0.51f, w * 0.58f, gapProgress)
    val rBotLeftY = lerpF(h * 0.69f, h * 0.86f, p)

    val strokeJoinRadius = min(w, h) * 0.11f

    val leftMorphPath = Path().apply {
        moveTo(lTopLeftX, lTopLeftY)
        lineTo(lTopRightX, lTopRightY)
        lineTo(lBotRightX, lBotRightY)
        lineTo(lBotLeftX, lBotLeftY)
        close()
    }
    val rightMorphPath = Path().apply {
        moveTo(rTopLeftX, rTopLeftY)
        lineTo(rTopRightX, rTopRightY)
        lineTo(rBotRightX, rBotRightY)
        lineTo(rBotLeftX, rBotLeftY)
        close()
    }

    drawPath(path = leftMorphPath, color = color)
    drawPath(
        path = leftMorphPath,
        color = color,
        style = Stroke(width = strokeJoinRadius, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
    drawPath(path = rightMorphPath, color = color)
    drawPath(
        path = rightMorphPath,
        color = color,
        style = Stroke(width = strokeJoinRadius, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
}

// =========================================================================================
// 圆润饱满重绘图标组件库 (Plump & Rounded Custom Canvas Icons)
// =========================================================================================

@Composable
internal fun PlumpHeartCanvasIcon(
    isFavorite: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.50f, h * 0.85f)
            cubicTo(w * 0.10f, h * 0.60f, w * 0.06f, h * 0.25f, w * 0.28f, h * 0.16f)
            cubicTo(w * 0.42f, h * 0.10f, w * 0.50f, h * 0.22f, w * 0.50f, h * 0.28f)
            cubicTo(w * 0.50f, h * 0.22f, w * 0.58f, h * 0.10f, w * 0.72f, h * 0.16f)
            cubicTo(w * 0.94f, h * 0.25f, w * 0.90f, h * 0.60f, w * 0.50f, h * 0.85f)
            close()
        }
        if (isFavorite) {
            drawPath(path = path, color = color)
        } else {
            drawPath(
                path = path,
                color = color,
                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

@Composable
internal fun PlumpPosterSparkleCanvasIcon(
    color: Color,
    accentColor: Color,
    iconSize: androidx.compose.ui.unit.Dp = 22.dp
) {
    Canvas(modifier = Modifier.size(iconSize)) {
        val w = size.width
        val h = size.height
        val stroke = 2.2.dp.toPx() * (w / 22.dp.toPx()).coerceIn(0.85f, 1.35f)
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.12f, h * 0.12f),
            size = Size(w * 0.76f, h * 0.76f),
            cornerRadius = CornerRadius(w * 0.24f, w * 0.24f),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        drawLine(color, Offset(w * 0.28f, h * 0.44f), Offset(w * 0.68f, h * 0.44f), stroke, StrokeCap.Round)
        drawLine(accentColor, Offset(w * 0.28f, h * 0.62f), Offset(w * 0.54f, h * 0.62f), stroke, StrokeCap.Round)
        drawCircle(accentColor, radius = w * 0.08f, center = Offset(w * 0.68f, h * 0.28f))
    }
}

@Composable
internal fun PlumpPlaylistAddCanvasIcon(
    color: Color,
    accentColor: Color,
    iconSize: androidx.compose.ui.unit.Dp = 24.dp
) {
    Canvas(modifier = Modifier.size(iconSize)) {
        val w = size.width
        val h = size.height
        val stroke = 2.5.dp.toPx() * (w / 24.dp.toPx()).coerceIn(0.85f, 1.35f)
        drawLine(color, Offset(w * 0.14f, h * 0.26f), Offset(w * 0.78f, h * 0.26f), stroke, StrokeCap.Round)
        drawLine(color, Offset(w * 0.14f, h * 0.50f), Offset(w * 0.56f, h * 0.50f), stroke, StrokeCap.Round)
        drawLine(color, Offset(w * 0.14f, h * 0.74f), Offset(w * 0.46f, h * 0.74f), stroke, StrokeCap.Round)
        drawLine(accentColor, Offset(w * 0.74f, h * 0.52f), Offset(w * 0.74f, h * 0.84f), stroke, StrokeCap.Round)
        drawLine(accentColor, Offset(w * 0.58f, h * 0.68f), Offset(w * 0.90f, h * 0.68f), stroke, StrokeCap.Round)
    }
}

@Composable
internal fun PlumpAudioWaveCanvasIcon(
    color: Color,
    accentColor: Color,
    iconSize: androidx.compose.ui.unit.Dp = if (com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice) 29.dp else 24.dp
) {
    Canvas(modifier = Modifier.size(iconSize)) {
        val w = size.width
        val h = size.height
        val pillW = w * 0.13f
        val xs = listOf(0.15f, 0.34f, 0.53f, 0.72f)
        val hs = listOf(0.36f, 0.76f, 0.56f, 0.36f)
        xs.forEachIndexed { idx, xr ->
            val bh = h * hs[idx]
            val top = (h - bh) / 2f
            drawRoundRect(
                color = if (idx == 1) accentColor else color,
                topLeft = Offset(w * xr, top),
                size = Size(pillW, bh),
                cornerRadius = CornerRadius(pillW / 2f, pillW / 2f)
            )
        }
    }
}

@Composable
internal fun PlumpDesktopLyricCanvasIcon(
    enabled: Boolean,
    color: Color,
    accentColor: Color,
    iconSize: androidx.compose.ui.unit.Dp = if (com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice) 29.dp else 24.dp
) {
    Canvas(modifier = Modifier.size(iconSize)) {
        val w = size.width
        val h = size.height
        val stroke = 2.3.dp.toPx() * (w / 24.dp.toPx()).coerceIn(0.85f, 1.35f)
        if (enabled) {
            drawRoundRect(
                color = color.copy(alpha = 0.20f),
                topLeft = Offset(w * 0.12f, h * 0.18f),
                size = Size(w * 0.76f, h * 0.64f),
                cornerRadius = CornerRadius(w * 0.22f, w * 0.22f)
            )
        }
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.12f, h * 0.18f),
            size = Size(w * 0.76f, h * 0.64f),
            cornerRadius = CornerRadius(w * 0.22f, w * 0.22f),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        drawLine(color, Offset(w * 0.28f, h * 0.42f), Offset(w * 0.72f, h * 0.42f), stroke, StrokeCap.Round)
        drawLine(if (enabled) accentColor else color, Offset(w * 0.28f, h * 0.60f), Offset(w * 0.56f, h * 0.60f), stroke, StrokeCap.Round)
    }
}

@Composable
internal fun PlumpMoreDotsCanvasIcon(
    color: Color,
    iconSize: androidx.compose.ui.unit.Dp = if (com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice) 29.dp else 24.dp
) {
    Canvas(modifier = Modifier.size(iconSize)) {
        val w = size.width
        val h = size.height
        val r = w * 0.088f
        drawCircle(color, radius = r, center = Offset(w * 0.23f, h * 0.5f))
        drawCircle(color, radius = r, center = Offset(w * 0.50f, h * 0.5f))
        drawCircle(color, radius = r, center = Offset(w * 0.77f, h * 0.5f))
    }
}
