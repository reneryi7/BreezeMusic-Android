package com.concept.music.ui.components

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricLine
import com.concept.music.data.model.Song
import com.concept.music.data.vip.VipManager
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.max

/**
 * 2K 超清 (2160 × 3120+) 海报离屏渲染引擎：
 * - 采用 2.0x 矢量超采样矩阵 (`POSTER_EXPORT_SCALE = 2f`)，基础分辨率达 2160 × 3120；
 * - 若选中歌词折行较多，自动动态延展逻辑画布高度，杜绝歌词与底栏重叠；
 * - 封面请求自动升级为 1000px 高清源并以 1600×1600 尺寸解码；
 * - 歌名、歌手、专辑名与页脚标语全部采用像素宽度自适应字号缩放与智能多行折行，零截断呈现。
 */
internal suspend fun renderAndSavePosterToGallery(
    context: Context,
    song: Song,
    lines: List<LyricLine>,
    template: PosterTemplateStyle,
    includeTranslation: Boolean,
    centerAlign: Boolean,
    showWaveform: Boolean,
    dateStr: String
): Uri? {
    val cleanAlbum = resolveCleanPosterAlbumName(song)
    val logicalWidth = POSTER_BASE_LOGICAL_WIDTH

    // 预估歌词总高度，若歌词较长则自动增高海报画布
    val dummyTypeface = if (template == PosterTemplateStyle.MINIMAL_GALLERY) {
        Typeface.create(Typeface.SERIF, Typeface.BOLD)
    } else if (template == PosterTemplateStyle.RETRO_POLAROID) {
        Typeface.create(Typeface.SERIF, Typeface.ITALIC)
    } else {
        Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val lyricsStartX = when (template) {
        PosterTemplateStyle.VINYL_ARCHIVE -> if (centerAlign) logicalWidth / 2f else 176f
        PosterTemplateStyle.EDITORIAL_MAGAZINE -> if (centerAlign) logicalWidth / 2f else 136f
        PosterTemplateStyle.MINIMAL_GALLERY -> if (centerAlign) logicalWidth / 2f else 136f
        PosterTemplateStyle.RETRO_POLAROID -> if (centerAlign) logicalWidth / 2f else 148f
        PosterTemplateStyle.AURORA_GLASS -> if (centerAlign) logicalWidth / 2f else 148f
    }
    val lyricsStartY = when (template) {
        PosterTemplateStyle.VINYL_ARCHIVE -> 530f
        PosterTemplateStyle.EDITORIAL_MAGAZINE -> 470f
        PosterTemplateStyle.MINIMAL_GALLERY -> 495f
        PosterTemplateStyle.RETRO_POLAROID -> 865f
        PosterTemplateStyle.AURORA_GLASS -> 478f
    }
    val bottomReservedHeight = when (template) {
        PosterTemplateStyle.EDITORIAL_MAGAZINE -> 320f
        PosterTemplateStyle.AURORA_GLASS -> 270f
        else -> 220f
    }
    val measuredLyricsHeight = measureCanvasLyricsTotalHeight(
        lines = lines,
        includeTranslation = includeTranslation,
        centerAlign = centerAlign,
        startX = lyricsStartX,
        logicalWidth = logicalWidth,
        typeface = dummyTypeface
    )
    val logicalHeight = max(
        POSTER_BASE_LOGICAL_HEIGHT,
        (lyricsStartY + measuredLyricsHeight + bottomReservedHeight).toInt()
    )

    val bitmapWidth = (logicalWidth * POSTER_EXPORT_SCALE).toInt()
    val bitmapHeight = (logicalHeight * POSTER_EXPORT_SCALE).toInt()
    val bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.scale(POSTER_EXPORT_SCALE, POSTER_EXPORT_SCALE)

    // 加载高分辨率封面位图（优先尝试升级后的 1000px 高清封面，若失败则回退原 coverUrl）
    val coverBitmap: Bitmap? = if (song.coverUrl.isNotBlank()) {
        val highResUrl = upgradePosterCoverUrl(song.coverUrl)
        loadPosterCoverBitmap(context, highResUrl)
            ?: if (highResUrl != song.coverUrl) loadPosterCoverBitmap(context, song.coverUrl) else null
    } else null

    val width = logicalWidth
    val height = logicalHeight

    // 1. 底层背景
    val bgPaint = newHiResPaint().apply {
        shader = LinearGradient(
            0f, 0f, width.toFloat(), height.toFloat(),
            template.bgColors,
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

    val cardRect = RectF(64f, 76f, width - 64f, height - 76f)
    val cardPaint = newHiResPaint().apply { color = template.cardColor }

    when (template) {
        PosterTemplateStyle.VINYL_ARCHIVE -> {
            canvas.drawRoundRect(cardRect, 52f, 52f, cardPaint)
            val borderPaint = newHiResPaint().apply {
                color = template.accentColor
                alpha = 95
                style = Paint.Style.STROKE
                strokeWidth = 3f
            }
            canvas.drawRoundRect(cardRect, 52f, 52f, borderPaint)

            // 探出式黑胶唱盘 + 专辑封套
            val discCenterX = 330f
            val discCenterY = 250f
            val vinylPaint = newHiResPaint().apply { color = 0xFF0A0D14.toInt() }
            canvas.drawCircle(discCenterX, discCenterY, 102f, vinylPaint)
            val groovePaint = newHiResPaint().apply {
                color = template.accentColor
                alpha = 110
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
            }
            canvas.drawCircle(discCenterX, discCenterY, 82f, groovePaint)
            canvas.drawCircle(discCenterX, discCenterY, 62f, groovePaint)
            val labelPaint = newHiResPaint().apply { color = template.accentColor }
            canvas.drawCircle(discCenterX, discCenterY, 30f, labelPaint)

            val sleeveRect = RectF(132f, 146f, 340f, 354f)
            drawClippedCover(canvas, coverBitmap, sleeveRect, 26f, template.accentColor)

            // 右侧标题与完整「歌手 · 《专辑》」自适应排版（可用宽度 468..964 = 496px）
            val rightTextX = 468f
            val rightMaxWidth = (cardRect.right - 48f) - rightTextX
            val tagPaint = newHiResPaint().apply {
                color = template.accentColor
                textSize = 23f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            canvas.drawText("MASTER VINYL · 45 RPM", rightTextX, 186f, tagPaint)

            val titlePaint = newHiResPaint().apply {
                color = template.primaryTextColor
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val titleEndY = drawFittedTextBlock(
                canvas = canvas,
                text = song.title,
                x = rightTextX,
                firstBaselineY = 244f,
                maxWidth = rightMaxWidth,
                baseTextSize = 46f,
                minTextSize = 26f,
                maxLines = 2,
                paint = titlePaint,
                lineSpacingFactor = 1.18f
            )

            val subPaint = newHiResPaint().apply {
                color = template.secondaryTextColor
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            }
            val artistAlbumSub = formatPosterArtistAlbumSubtitle(song.artist, cleanAlbum)
            drawFittedTextBlock(
                canvas = canvas,
                text = artistAlbumSub,
                x = rightTextX,
                firstBaselineY = titleEndY + 42f,
                maxWidth = rightMaxWidth,
                baseTextSize = 29f,
                minTextSize = 19f,
                maxLines = 2,
                paint = subPaint,
                lineSpacingFactor = 1.20f
            )

            // 鎏金分割线
            val divPaint = newHiResPaint().apply {
                color = template.accentColor
                alpha = 90
                strokeWidth = 2.5f
            }
            canvas.drawLine(132f, 412f, width - 132f, 412f, divPaint)

            // 左侧金色引线 + 歌词
            val lyricsEndY = drawCanvasLyrics(
                canvas = canvas,
                lines = lines,
                includeTranslation = includeTranslation,
                centerAlign = centerAlign,
                startX = if (centerAlign) width / 2f else 176f,
                startY = 530f,
                logicalWidth = width,
                primaryColor = template.primaryTextColor,
                secondaryColor = template.secondaryTextColor,
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            )
            if (!centerAlign) {
                val barPaint = newHiResPaint().apply {
                    color = template.accentColor
                    strokeWidth = 8f
                    strokeCap = Paint.Cap.ROUND
                }
                val barBottom = max(920f, (lyricsEndY - 24f).coerceAtMost(height - 220f))
                canvas.drawLine(140f, 485f, 140f, barBottom, barPaint)
            }
            drawCanvasFooter(
                canvas = canvas,
                width = width,
                height = height,
                text = "CAT. NO. BM-${song.id.take(6).uppercase()} · HIGH FIDELITY",
                accentColor = template.accentColor,
                showWaveform = showWaveform
            )
        }

        PosterTemplateStyle.EDITORIAL_MAGAZINE -> {
            // 全画幅背景封面
            canvas.save()
            val clip = Path().apply { addRoundRect(cardRect, 52f, 52f, Path.Direction.CW) }
            canvas.clipPath(clip)
            if (coverBitmap != null) {
                drawCenterCropBitmap(canvas, coverBitmap, cardRect)
            }
            val scrimPaint = newHiResPaint().apply {
                shader = LinearGradient(
                    0f, cardRect.top, 0f, cardRect.bottom,
                    intArrayOf(0xB80E0816.toInt(), 0xD8140C20.toInt(), 0xF50B0612.toInt()),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(cardRect, scrimPaint)

            // 巨型半透明引号
            val quotePaint = newHiResPaint().apply {
                color = template.accentColor
                alpha = 55
                textSize = 280f
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            }
            canvas.drawText("“", 118f, 480f, quotePaint)

            // 杂志大刊头
            val mastheadPaint = newHiResPaint().apply {
                color = template.primaryTextColor
                textSize = 54f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val subMastPaint = newHiResPaint().apply {
                color = template.secondaryTextColor
                textSize = 24f
            }
            canvas.drawText("CONCEPT PICTORIAL", 132f, 188f, mastheadPaint)
            canvas.drawText("MUSIC & LYRIC EDITORIAL // $dateStr", 132f, 230f, subMastPaint)

            // 歌词
            drawCanvasLyrics(
                canvas = canvas,
                lines = lines,
                includeTranslation = includeTranslation,
                centerAlign = centerAlign,
                startX = if (centerAlign) width / 2f else 136f,
                startY = 470f,
                logicalWidth = width,
                primaryColor = template.primaryTextColor,
                secondaryColor = template.secondaryTextColor,
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            )

            // 底部杂志社论署名栏（自适应歌名与歌手/专辑，绝不截断）
            val bottomBox = RectF(124f, height - 292f, width - 124f, height - 126f)
            val boxPaint = newHiResPaint().apply { color = 0x33FFFFFF }
            canvas.drawRoundRect(bottomBox, 32f, 32f, boxPaint)
            val miniCoverRect = RectF(152f, height - 260f, 254f, height - 158f)
            drawClippedCover(canvas, coverBitmap, miniCoverRect, 20f, template.accentColor)

            val textRightLimit = if (showWaveform) (bottomBox.right - 185f) else (bottomBox.right - 32f)
            val bottomTextMaxWidth = (textRightLimit - 280f).coerceAtLeast(320f)
            val bTitlePaint = newHiResPaint().apply {
                color = template.primaryTextColor
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val titleEndY = drawFittedTextBlock(
                canvas = canvas,
                text = song.title,
                x = 280f,
                firstBaselineY = height - 216f,
                maxWidth = bottomTextMaxWidth,
                baseTextSize = 36f,
                minTextSize = 22f,
                maxLines = 2,
                paint = bTitlePaint,
                lineSpacingFactor = 1.15f
            )

            val bArtistPaint = newHiResPaint().apply {
                color = template.accentColor
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val editorialSub = if (cleanAlbum.isNotBlank()) {
                "BY ${song.artist.uppercase()} · 《$cleanAlbum》"
            } else {
                "BY ${song.artist.uppercase()}"
            }
            drawFittedTextBlock(
                canvas = canvas,
                text = editorialSub,
                x = 280f,
                firstBaselineY = titleEndY + 34f,
                maxWidth = bottomTextMaxWidth,
                baseTextSize = 24f,
                minTextSize = 16f,
                maxLines = 2,
                paint = bArtistPaint,
                lineSpacingFactor = 1.15f
            )

            if (showWaveform) {
                drawCanvasWaveformBars(
                    canvas = canvas,
                    startX = bottomBox.right - 165f,
                    centerY = bottomBox.centerY(),
                    accentColor = template.accentColor
                )
            }
            canvas.restore()
        }

        PosterTemplateStyle.MINIMAL_GALLERY -> {
            // 宣纸外粗内细双线古典画框
            canvas.drawRoundRect(cardRect, 36f, 36f, cardPaint)
            val outerStroke = newHiResPaint().apply {
                color = 0xFF44403C.toInt()
                style = Paint.Style.STROKE
                strokeWidth = 5f
            }
            val innerStroke = newHiResPaint().apply {
                color = 0xFFA8A29E.toInt()
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }
            canvas.drawRoundRect(cardRect, 36f, 36f, outerStroke)
            val innerRect = RectF(cardRect.left + 18f, cardRect.top + 18f, cardRect.right - 18f, cardRect.bottom - 18f)
            canvas.drawRoundRect(innerRect, 26f, 26f, innerStroke)

            val serifBold = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            val serifNormal = Typeface.create(Typeface.SERIF, Typeface.NORMAL)

            // 右上圆相封面
            val circleRect = RectF(width - 310f, 156f, width - 142f, 324f)
            drawClippedCover(canvas, coverBitmap, circleRect, 84f, template.accentColor)
            val circleBorder = newHiResPaint().apply {
                color = 0xFF292524.toInt()
                style = Paint.Style.STROKE
                strokeWidth = 4f
            }
            canvas.drawOval(circleRect, circleBorder)

            val headerMaxWidth = (circleRect.left - 32f) - 136f
            val headerPaint = newHiResPaint().apply {
                color = template.secondaryTextColor
                textSize = 25f
                typeface = serifNormal
            }
            canvas.drawText("「 岁 月 留 声 · 词 境 」", 136f, 184f, headerPaint)

            val titlePaint = newHiResPaint().apply {
                color = template.primaryTextColor
                typeface = serifBold
            }
            val titleEndY = drawFittedTextBlock(
                canvas = canvas,
                text = song.title,
                x = 136f,
                firstBaselineY = 246f,
                maxWidth = headerMaxWidth,
                baseTextSize = 48f,
                minTextSize = 26f,
                maxLines = 2,
                paint = titlePaint,
                lineSpacingFactor = 1.16f
            )

            val subPaint = newHiResPaint().apply {
                color = template.secondaryTextColor
                typeface = serifNormal
            }
            val minimalSub = formatPosterArtistAlbumSubtitle(song.artist, cleanAlbum)
            val subEndY = drawFittedTextBlock(
                canvas = canvas,
                text = minimalSub,
                x = 136f,
                firstBaselineY = titleEndY + 42f,
                maxWidth = headerMaxWidth,
                baseTextSize = 29f,
                minTextSize = 19f,
                maxLines = 2,
                paint = subPaint,
                lineSpacingFactor = 1.18f
            )

            val dividerY = max(384f, subEndY + 34f)
            val linePaint = newHiResPaint().apply {
                color = 0xFFD6D3D1.toInt()
                strokeWidth = 2f
            }
            canvas.drawLine(136f, dividerY, width - 136f, dividerY, linePaint)

            drawCanvasLyrics(
                canvas = canvas,
                lines = lines,
                includeTranslation = includeTranslation,
                centerAlign = centerAlign,
                startX = if (centerAlign) width / 2f else 136f,
                startY = dividerY + 105f,
                logicalWidth = width,
                primaryColor = template.primaryTextColor,
                secondaryColor = template.secondaryTextColor,
                typeface = serifBold
            )

            // 朱砂红印章
            val sealRect = RectF(136f, height - 196f, 200f, height - 132f)
            val sealPaint = newHiResPaint().apply { color = template.accentColor }
            canvas.drawRoundRect(sealRect, 10f, 10f, sealPaint)
            val sealTextPaint = newHiResPaint().apply {
                color = 0xFFFFFFFF.toInt()
                textSize = 26f
                typeface = serifBold
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("微风", sealRect.centerX(), sealRect.centerY() + 10f, sealTextPaint)

            val footTextPaint = newHiResPaint().apply {
                color = template.secondaryTextColor
                textSize = 27f
                typeface = serifNormal
            }
            canvas.drawText("$dateStr · 酷狗概念版典藏", 222f, height - 154f, footTextPaint)
            if (showWaveform) {
                drawCanvasWaveformBars(
                    canvas = canvas,
                    startX = width - 290f,
                    centerY = height - 164f,
                    accentColor = template.accentColor
                )
            }
        }

        PosterTemplateStyle.RETRO_POLAROID -> {
            // 经典拍立得相纸
            val polaroidRect = RectF(88f, 92f, width - 88f, height - 92f)
            canvas.drawRoundRect(polaroidRect, 28f, 28f, cardPaint)

            // 大画幅方形取景窗
            val photoRect = RectF(140f, 144f, width - 140f, 770f)
            drawClippedCover(canvas, coverBitmap, photoRect, 16f, template.accentColor)

            // 底部暗角渐变遮罩，保证白色叠字清晰可读
            val photoScrim = newHiResPaint().apply {
                shader = LinearGradient(
                    0f, photoRect.bottom - 220f, 0f, photoRect.bottom,
                    intArrayOf(0x00000000, 0xAA000000.toInt()),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.save()
            val photoClip = Path().apply { addRoundRect(photoRect, 16f, 16f, Path.Direction.CW) }
            canvas.clipPath(photoClip)
            canvas.drawRect(photoRect.left, photoRect.bottom - 220f, photoRect.right, photoRect.bottom, photoScrim)
            canvas.restore()

            val stampText = "'${dateStr.takeLast(8).replace(".", " ")}"
            val stampPaint = newHiResPaint().apply {
                color = 0xFFFF8A2B.toInt()
                textSize = 32f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textAlign = Paint.Align.RIGHT
                setShadowLayer(6f, 0f, 2f, 0x99000000.toInt())
            }
            canvas.drawText(stampText, photoRect.right - 28f, photoRect.bottom - 28f, stampPaint)

            val stampWidth = stampPaint.measureText(stampText)
            val photoTextMaxWidth = (photoRect.width() - 56f - stampWidth - 24f).coerceAtLeast(320f)

            val photoArtistPaint = newHiResPaint().apply {
                color = 0xEEFFFFFF.toInt()
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                setShadowLayer(6f, 0f, 2f, 0x99000000.toInt())
            }
            val polaroidSub = formatPosterArtistAlbumSubtitle(song.artist, cleanAlbum)
            drawFittedTextBlock(
                canvas = canvas,
                text = polaroidSub,
                x = photoRect.left + 28f,
                firstBaselineY = photoRect.bottom - 28f,
                maxWidth = photoTextMaxWidth,
                baseTextSize = 25f,
                minTextSize = 17f,
                maxLines = 1,
                paint = photoArtistPaint
            )

            val photoTitlePaint = newHiResPaint().apply {
                color = 0xFFFFFFFF.toInt()
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setShadowLayer(8f, 0f, 3f, 0x99000000.toInt())
            }
            drawFittedTextBlock(
                canvas = canvas,
                text = song.title,
                x = photoRect.left + 28f,
                firstBaselineY = photoRect.bottom - 68f,
                maxWidth = photoTextMaxWidth,
                baseTextSize = 38f,
                minTextSize = 22f,
                maxLines = 1,
                paint = photoTitlePaint
            )

            // 相纸下巴区歌词
            drawCanvasLyrics(
                canvas = canvas,
                lines = lines,
                includeTranslation = includeTranslation,
                centerAlign = centerAlign,
                startX = if (centerAlign) width / 2f else 148f,
                startY = 865f,
                logicalWidth = width,
                primaryColor = template.primaryTextColor,
                secondaryColor = template.secondaryTextColor,
                typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
            )

            val polaroidFooter = if (cleanAlbum.isNotBlank()) {
                "INSTANT FILM · 《$cleanAlbum》 — ${song.artist}"
            } else {
                "INSTANT FILM · ${song.title} — ${song.artist}"
            }
            drawCanvasFooter(
                canvas = canvas,
                width = width,
                height = height,
                text = polaroidFooter,
                accentColor = template.accentColor,
                showWaveform = showWaveform,
                leftMargin = 148f,
                rightMargin = 148f
            )
        }

        PosterTemplateStyle.AURORA_GLASS -> {
            canvas.drawRoundRect(cardRect, 52f, 52f, cardPaint)
            val borderPaint = newHiResPaint().apply {
                color = template.accentColor
                alpha = 150
                style = Paint.Style.STROKE
                strokeWidth = 3.5f
            }
            canvas.drawRoundRect(cardRect, 52f, 52f, borderPaint)

            // 顶部赛博 HUD
            val hudCoverRect = RectF(132f, 152f, 276f, 296f)
            drawClippedCover(canvas, coverBitmap, hudCoverRect, 28f, template.accentColor)
            canvas.drawRoundRect(hudCoverRect, 28f, 28f, borderPaint)

            val hudMaxWidth = (cardRect.right - 52f) - 308f
            val titlePaint = newHiResPaint().apply {
                color = template.primaryTextColor
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val titleEndY = drawFittedTextBlock(
                canvas = canvas,
                text = song.title,
                x = 308f,
                firstBaselineY = 208f,
                maxWidth = hudMaxWidth,
                baseTextSize = 44f,
                minTextSize = 25f,
                maxLines = 2,
                paint = titlePaint,
                lineSpacingFactor = 1.15f
            )

            val subPaint = newHiResPaint().apply {
                color = template.accentColor
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
            val auroraSub = if (cleanAlbum.isNotBlank()) {
                "${song.artist} · 《$cleanAlbum》 // 24-BIT AUDIO"
            } else {
                "${song.artist} // 24-BIT AUDIO STREAM"
            }
            drawFittedTextBlock(
                canvas = canvas,
                text = auroraSub,
                x = 308f,
                firstBaselineY = titleEndY + 40f,
                maxWidth = hudMaxWidth,
                baseTextSize = 25f,
                minTextSize = 16.5f,
                maxLines = 2,
                paint = subPaint,
                lineSpacingFactor = 1.18f
            )

            // 首句荧光高亮底框：根据第 1 句歌词实际折行高度动态计算底框尺寸，确保主词与译文完全包裹在内
            val auroraLyricsStartX = if (centerAlign) width / 2f else 148f
            val auroraLyricsStartY = 478f
            val auroraBoldTypeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            if (lines.isNotEmpty()) {
                val firstBlockBottomY = measureFirstLyricHighlightBottomY(
                    firstLine = lines[0],
                    totalSelectedCount = lines.size,
                    includeTranslation = includeTranslation,
                    centerAlign = centerAlign,
                    startX = auroraLyricsStartX,
                    startY = auroraLyricsStartY,
                    logicalWidth = width,
                    typeface = auroraBoldTypeface
                )
                val hlRect = RectF(124f, auroraLyricsStartY - 62f, width - 124f, firstBlockBottomY)
                val hlFill = newHiResPaint().apply {
                    color = template.accentColor
                    alpha = 38
                }
                val hlStroke = newHiResPaint().apply {
                    color = template.accentColor
                    alpha = 110
                    style = Paint.Style.STROKE
                    strokeWidth = 2f
                }
                canvas.drawRoundRect(hlRect, 24f, 24f, hlFill)
                canvas.drawRoundRect(hlRect, 24f, 24f, hlStroke)
            }

            drawCanvasLyrics(
                canvas = canvas,
                lines = lines,
                includeTranslation = includeTranslation,
                centerAlign = centerAlign,
                startX = auroraLyricsStartX,
                startY = auroraLyricsStartY,
                logicalWidth = width,
                primaryColor = template.primaryTextColor,
                secondaryColor = template.secondaryTextColor,
                typeface = auroraBoldTypeface,
                firstLineHighlightColor = template.accentColor
            )

            // 底部模拟时间轴进度条
            val barY = height - 210f
            val trackBg = newHiResPaint().apply {
                color = 0x33FFFFFF
                strokeWidth = 8f
                strokeCap = Paint.Cap.ROUND
            }
            val trackFg = newHiResPaint().apply {
                color = template.accentColor
                strokeWidth = 8f
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawLine(240f, barY, width - 240f, barY, trackBg)
            canvas.drawLine(240f, barY, 640f, barY, trackFg)
            canvas.drawCircle(640f, barY, 12f, trackFg)

            drawCanvasFooter(
                canvas = canvas,
                width = width,
                height = height,
                text = "CYBER AUDIO // BREEZE MUSIC · $dateStr",
                accentColor = template.accentColor,
                showWaveform = showWaveform
            )
        }
    }

    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "BreezePoster_${template.name}_${System.currentTimeMillis()}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ConceptMusic")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: run {
        if (!bitmap.isRecycled) bitmap.recycle()
        return null
    }
    return try {
        resolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        if (Build.VERSION.SDK_INT >= 29) {
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        }
        uri
    } catch (_: Exception) {
        resolver.delete(uri, null, null)
        null
    } finally {
        if (!bitmap.isRecycled) {
            bitmap.recycle()
        }
    }
}

private fun newHiResPaint(): Paint = Paint(
    Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.FILTER_BITMAP_FLAG
)

private suspend fun loadPosterCoverBitmap(context: Context, url: String): Bitmap? {
    if (url.isBlank()) return null
    return runCatching {
        val req = ImageRequest.Builder(context)
            .data(url)
            .size(1600, 1600)
            .allowHardware(false)
            .build()
        val res = context.imageLoader.execute(req)
        ((res as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
    }.getOrNull()
}

private fun drawCenterCropBitmap(canvas: Canvas, bitmap: Bitmap, dstRect: RectF) {
    val bw = bitmap.width.toFloat().coerceAtLeast(1f)
    val bh = bitmap.height.toFloat().coerceAtLeast(1f)
    val dw = dstRect.width()
    val dh = dstRect.height()
    val scale = max(dw / bw, dh / bh)
    val scaledW = bw * scale
    val scaledH = bh * scale
    val left = dstRect.left + (dw - scaledW) * 0.5f
    val top = dstRect.top + (dh - scaledH) * 0.5f
    val target = RectF(left, top, left + scaledW, top + scaledH)
    canvas.drawBitmap(bitmap, null, target, newHiResPaint())
}

private fun drawClippedCover(
    canvas: Canvas,
    coverBitmap: Bitmap?,
    rect: RectF,
    cornerRadius: Float,
    fallbackColor: Int
) {
    if (coverBitmap != null) {
        canvas.save()
        val clipPath = Path().apply {
            addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)
        }
        canvas.clipPath(clipPath)
        drawCenterCropBitmap(canvas, coverBitmap, rect)
        canvas.restore()
    } else {
        val placeholderPaint = newHiResPaint().apply {
            color = fallbackColor
            alpha = 65
        }
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, placeholderPaint)
    }
}

/**
 * 自适应宽度文本排版：
 * 1. 先尝试从 `baseTextSize` 平滑缩小至 `minTextSize`，若单行能完整放下则单行绘制；
 * 2. 若在 `minTextSize` 下仍超出 `maxWidth` 且 `maxLines > 1`，则自动在较大可读字号下拆分为多行，
 *    若拆分行数超过 `maxLines` 则继续微调字号，直到全部文本完整放入 `maxLines` 行内，彻底杜绝截断缺字。
 * @return 最后一行的基线 Y 坐标
 */
internal fun drawFittedTextBlock(
    canvas: Canvas?,
    text: String,
    x: Float,
    firstBaselineY: Float,
    maxWidth: Float,
    baseTextSize: Float,
    minTextSize: Float,
    maxLines: Int = 2,
    paint: Paint,
    lineSpacingFactor: Float = 1.18f
): Float {
    val cleaned = text.trim()
    if (cleaned.isEmpty()) return firstBaselineY
    val safeWidth = maxWidth.coerceAtLeast(160f)

    // 1. 尝试单行自适应字号
    var candidateSize = baseTextSize
    val singleLineFloor = if (maxLines <= 1) minTextSize.coerceAtMost(13f) else minTextSize
    while (candidateSize >= singleLineFloor) {
        paint.textSize = candidateSize
        if (paint.measureText(cleaned) <= safeWidth) {
            canvas?.drawText(cleaned, x, firstBaselineY, paint)
            return firstBaselineY
        }
        candidateSize -= 1.0f
    }

    if (maxLines <= 1) {
        // 即使极长单行文本，也通过缩放使其完整放入 maxWidth
        val measured = paint.measureText(cleaned).coerceAtLeast(1f)
        if (measured > safeWidth) {
            paint.textSize = (paint.textSize * (safeWidth / measured)).coerceAtLeast(11f)
        }
        canvas?.drawText(cleaned, x, firstBaselineY, paint)
        return firstBaselineY
    }

    // 2. 多行自适应折行：从较舒适的字号开始尝试，确保拆分后总行数 <= maxLines
    var multiLineSize = (baseTextSize * 0.84f).coerceAtLeast(minTextSize)
    var wrappedLines = breakTextIntoLines(cleaned, paint.apply { textSize = multiLineSize }, safeWidth)
    while (wrappedLines.size > maxLines && multiLineSize > 14f) {
        multiLineSize -= 1.0f
        paint.textSize = multiLineSize
        wrappedLines = breakTextIntoLines(cleaned, paint, safeWidth)
    }
    if (wrappedLines.size > maxLines) {
        // 若仍超出 maxLines，将剩余文本合并到最后一行并按宽度缩放字号，保证零丢失
        val head = wrappedLines.take(maxLines - 1)
        val tail = wrappedLines.drop(maxLines - 1).joinToString(" ")
        wrappedLines = head + tail
        val tailWidth = paint.measureText(tail)
        if (tailWidth > safeWidth) {
            paint.textSize = (paint.textSize * (safeWidth / tailWidth)).coerceAtLeast(12f)
        }
    }

    var currentY = firstBaselineY
    val stepY = paint.textSize * lineSpacingFactor
    wrappedLines.forEachIndexed { idx, lineStr ->
        if (idx > 0) currentY += stepY
        canvas?.drawText(lineStr, x, currentY, paint)
    }
    return currentY
}

internal fun breakTextIntoLines(text: String, paint: Paint, maxWidth: Float): List<String> {
    val cleaned = text.trim()
    if (cleaned.isEmpty()) return emptyList()
    val result = mutableListOf<String>()
    var offset = 0
    val len = cleaned.length
    val safeMaxWidth = maxWidth.coerceAtLeast(180f)
    while (offset < len) {
        val count = paint.breakText(cleaned, offset, len, true, safeMaxWidth, null)
        if (count <= 0) break
        var end = offset + count
        if (end < len && cleaned[end - 1].isLetterOrDigit() && cleaned[end].isLetterOrDigit()) {
            val lastSpace = cleaned.lastIndexOf(' ', end - 1)
            if (lastSpace > offset) {
                end = lastSpace + 1
            }
        }
        val segment = cleaned.substring(offset, end).trim()
        if (segment.isNotEmpty()) {
            result.add(segment)
        }
        offset = end
        while (offset < len && cleaned[offset] == ' ') {
            offset++
        }
    }
    return result
}

internal fun measureFirstLyricHighlightBottomY(
    firstLine: LyricLine,
    totalSelectedCount: Int,
    includeTranslation: Boolean,
    centerAlign: Boolean,
    startX: Float,
    startY: Float,
    logicalWidth: Int,
    typeface: Typeface
): Float {
    val lyricMainPaint = newHiResPaint().apply {
        textSize = if (totalSelectedCount <= 3) 48f else 40f
        this.typeface = typeface
    }
    val lyricTransPaint = newHiResPaint().apply {
        textSize = 28f
    }
    val availableWidth = if (centerAlign) (logicalWidth - 280f) else (logicalWidth - startX * 2f)
    val mainLineStep = if (totalSelectedCount <= 3) 60f else 50f
    val transLineStep = 38f
    var cursorY = startY
    val wrappedMain = breakTextIntoLines(firstLine.text, lyricMainPaint, availableWidth)
    cursorY += wrappedMain.size.coerceAtLeast(1) * mainLineStep
    if (includeTranslation && !firstLine.translation.isNullOrBlank()) {
        val wrappedTrans = breakTextIntoLines(firstLine.translation, lyricTransPaint, availableWidth)
        cursorY += wrappedTrans.size * transLineStep + 6f
    }
    return cursorY - 12f
}

private fun measureCanvasLyricsTotalHeight(
    lines: List<LyricLine>,
    includeTranslation: Boolean,
    centerAlign: Boolean,
    startX: Float,
    logicalWidth: Int,
    typeface: Typeface
): Float {
    if (lines.isEmpty()) return 200f
    val lyricMainPaint = newHiResPaint().apply {
        textSize = if (lines.size <= 3) 48f else 40f
        this.typeface = typeface
    }
    val lyricTransPaint = newHiResPaint().apply {
        textSize = 28f
    }
    val availableWidth = if (centerAlign) (logicalWidth - 280f) else (logicalWidth - startX * 2f)
    val mainLineStep = if (lines.size <= 3) 60f else 50f
    val transLineStep = 38f
    var total = 0f
    lines.take(6).forEach { ln ->
        val wrappedMain = breakTextIntoLines(ln.text, lyricMainPaint, availableWidth)
        total += wrappedMain.size.coerceAtLeast(1) * mainLineStep
        if (includeTranslation && !ln.translation.isNullOrBlank()) {
            val wrappedTrans = breakTextIntoLines(ln.translation, lyricTransPaint, availableWidth)
            total += wrappedTrans.size * transLineStep + 6f
        }
        total += 26f
    }
    return total
}

private fun drawCanvasLyrics(
    canvas: Canvas,
    lines: List<LyricLine>,
    includeTranslation: Boolean,
    centerAlign: Boolean,
    startX: Float,
    startY: Float,
    logicalWidth: Int,
    primaryColor: Int,
    secondaryColor: Int,
    typeface: Typeface,
    firstLineHighlightColor: Int? = null
): Float {
    val lyricMainPaint = newHiResPaint().apply {
        color = primaryColor
        textSize = if (lines.size <= 3) 48f else 40f
        this.typeface = typeface
        textAlign = if (centerAlign) Paint.Align.CENTER else Paint.Align.LEFT
    }
    val lyricTransPaint = newHiResPaint().apply {
        color = secondaryColor
        textSize = 28f
        textAlign = if (centerAlign) Paint.Align.CENTER else Paint.Align.LEFT
    }
    val availableWidth = if (centerAlign) (logicalWidth - 280f) else (logicalWidth - startX * 2f)
    val mainLineStep = if (lines.size <= 3) 60f else 50f
    val transLineStep = 38f
    var cursorY = startY
    lines.take(6).forEachIndexed { idx, ln ->
        lyricMainPaint.color = if (idx == 0 && firstLineHighlightColor != null) firstLineHighlightColor else primaryColor
        val wrappedMain = breakTextIntoLines(ln.text, lyricMainPaint, availableWidth)
        wrappedMain.forEach { subLine ->
            canvas.drawText(subLine, startX, cursorY, lyricMainPaint)
            cursorY += mainLineStep
        }
        if (includeTranslation && !ln.translation.isNullOrBlank()) {
            val wrappedTrans = breakTextIntoLines(ln.translation, lyricTransPaint, availableWidth)
            wrappedTrans.forEach { subTrans ->
                canvas.drawText(subTrans, startX, cursorY, lyricTransPaint)
                cursorY += transLineStep
            }
            cursorY += 6f
        }
        cursorY += 26f
    }
    return cursorY
}

private fun drawCanvasWaveformBars(
    canvas: Canvas,
    startX: Float,
    centerY: Float,
    accentColor: Int
) {
    val barPaint = newHiResPaint().apply {
        color = accentColor
        alpha = 205
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
    }
    val waveHeights = floatArrayOf(18f, 36f, 24f, 44f, 28f, 40f, 20f, 34f, 26f, 16f)
    var bx = startX
    for (wh in waveHeights) {
        canvas.drawLine(bx, centerY - wh / 2f, bx, centerY + wh / 2f, barPaint)
        bx += 15f
    }
}

private fun drawCanvasFooter(
    canvas: Canvas,
    width: Int,
    height: Int,
    text: String,
    accentColor: Int,
    showWaveform: Boolean,
    leftMargin: Float = 136f,
    rightMargin: Float = 136f
) {
    val footerY = height - 138f
    val waveformStartX = width - rightMargin - 150f
    val maxFooterTextWidth = if (showWaveform) {
        (waveformStartX - leftMargin - 24f).coerceAtLeast(360f)
    } else {
        (width - leftMargin - rightMargin).coerceAtLeast(480f)
    }
    val footerPaint = newHiResPaint().apply {
        color = accentColor
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    drawFittedTextBlock(
        canvas = canvas,
        text = text,
        x = leftMargin,
        firstBaselineY = footerY,
        maxWidth = maxFooterTextWidth,
        baseTextSize = 25f,
        minTextSize = 14f,
        maxLines = 1,
        paint = footerPaint
    )

    if (showWaveform) {
        drawCanvasWaveformBars(
            canvas = canvas,
            startX = waveformStartX,
            centerY = footerY - 10f,
            accentColor = accentColor
        )
    }
}
