package com.concept.music.widget

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 绘制小组件核心视觉舞台图（圆润饱满黑胶封套 / 菱形棱镜光晕封面 / 水彩队列三叠卡 / 迷你黑胶圆盘）。
 */
internal fun BreezeWidgetRenderer.renderArtworkStageImpl(
    sizeClass: BreezeWidgetSizeClass,
    style: BreezeWidgetStyle,
    primaryCover: Bitmap?,
    nextCover1: Bitmap?,
    nextCover2: Bitmap?,
    palette: BreezeWidgetPalette,
    isPlaying: Boolean
): Bitmap {
    return when (sizeClass) {
        BreezeWidgetSizeClass.CAPSULE_4X1 -> renderCompactArtwork(style, primaryCover, palette, isPlaying)
        BreezeWidgetSizeClass.SQUARE_2X2 -> renderSquareOrStageArtwork(
            widthPx = 256,
            heightPx = 196,
            style = style,
            primaryCover = primaryCover,
            nextCover1 = nextCover1,
            nextCover2 = nextCover2,
            palette = palette,
            isPlaying = isPlaying,
            alignLeft = true
        )
        BreezeWidgetSizeClass.CARD_4X2 -> renderSquareOrStageArtwork(
            widthPx = 280,
            heightPx = 224,
            style = style,
            primaryCover = primaryCover,
            nextCover1 = nextCover1,
            nextCover2 = nextCover2,
            palette = palette,
            isPlaying = isPlaying,
            alignLeft = false
        )
        BreezeWidgetSizeClass.STAGE_4X4 -> renderSquareOrStageArtwork(
            widthPx = 300,
            heightPx = 240,
            style = style,
            primaryCover = primaryCover,
            nextCover1 = nextCover1,
            nextCover2 = nextCover2,
            palette = palette,
            isPlaying = isPlaying,
            alignLeft = false
        )
    }
}

/**
 * 生成直角 `RGB_565` (2 B/px) 高清 1:1 封面图：
 * - 专供 API 31+ `LIQUID_EDITORIAL` 硬件 `clipToOutline`（`system_app_widget_inner_radius`）同心圆角容器与 2×2 全出血海报；
 * - 相比 `ARGB_8888` 节省 **50%** Binder IPC 内存，且零缩放锯齿；无封面时绘制现代极简微风流体渐变，告别 2010s 粗描边双音符。
 */
internal fun BreezeWidgetRenderer.renderRgb565SquareCover(
    sizePx: Int,
    primaryCover: Bitmap?,
    palette: BreezeWidgetPalette
): Bitmap {
    val s = sizePx.coerceIn(72, 320)
    val out = Bitmap.createBitmap(s, s, Bitmap.Config.RGB_565)
    val canvas = Canvas(out)
    val dst = RectF(0f, 0f, s.toFloat(), s.toFloat())
    if (primaryCover != null && !primaryCover.isRecycled && primaryCover.width > 0 && primaryCover.height > 0) {
        val sw = primaryCover.width
        val sh = primaryCover.height
        val crop = min(sw, sh)
        val left = (sw - crop) / 2
        val top = (sh - crop) / 2
        val src = android.graphics.Rect(left, top, left + crop, top + crop)
        canvas.drawBitmap(primaryCover, src, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
    } else {
        // 极简现代微风渐变占位（低饱和三色流体 + 精致细线单音律圆环）
        val bg = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, s.toFloat(), s.toFloat(),
                intArrayOf(
                    lerp(palette.cardBase, palette.glowPrimary, 0.55f).toArgb(),
                    lerp(palette.accentPrimary, palette.accentSecondary, 0.5f).toArgb(),
                    lerp(palette.cardGradientEnd, palette.glowTertiary, 0.45f).toArgb()
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(dst, bg)
        val cx = s * 0.5f
        val cy = s * 0.5f
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1.8f, s * 0.018f)
            color = Color.White.copy(alpha = 0.28f).toArgb()
        }
        canvas.drawCircle(cx, cy, s * 0.28f, ring)
        canvas.drawCircle(cx, cy, s * 0.16f, ring)
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.White.copy(alpha = 0.72f).toArgb()
        }
        canvas.drawCircle(cx, cy, s * 0.048f, dot)
    }
    return out
}

internal fun BreezeWidgetRenderer.renderCompactArtwork(
    style: BreezeWidgetStyle,
    primaryCover: Bitmap?,
    palette: BreezeWidgetPalette,
    isPlaying: Boolean
): Bitmap {
    val size = 128
    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)

    when (style) {
        BreezeWidgetStyle.LIQUID_EDITORIAL -> {
            // 黄金同心圆角（15%）极简封面 + 顶部细微玻璃高光
            val pad = size * 0.04f
            val rect = RectF(pad, pad, size - pad, size - pad)
            val corner = size * 0.16f
            drawRoundedArtwork(canvas, primaryCover, rect, corner, palette)
            val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = 1.5f
                shader = LinearGradient(
                    0f, rect.top, 0f, rect.bottom,
                    if (isPlaying) 0x66FFFFFF else 0x38FFFFFF,
                    0x08FFFFFF,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(rect, corner, corner, rim)
        }
        BreezeWidgetStyle.WATERCOLOR_GALLERY -> {
            // 轻盈微倾明信片双叠小卡
            val corner = size * 0.16f
            canvas.save()
            canvas.rotate(5.5f, size * 0.54f, size * 0.52f)
            val backRect = RectF(size * 0.18f, size * 0.14f, size * 0.90f, size * 0.86f)
            val backPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = withAlpha(palette.accentPrimary, if (palette.isDarkSurface) 0.42f else 0.28f)
            }
            canvas.drawRoundRect(backRect, corner, corner, backPaint)
            canvas.restore()

            canvas.save()
            canvas.rotate(-3.2f, size * 0.46f, size * 0.48f)
            val frontRect = RectF(size * 0.08f, size * 0.10f, size * 0.82f, size * 0.84f)
            drawRoundedArtwork(canvas, primaryCover, frontRect, corner, palette)
            val paperRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = 2.0f
                color = if (palette.isDarkSurface) 0x45FFFFFF else 0xEAFFFFFF.toInt()
            }
            canvas.drawRoundRect(frontRect, corner, corner, paperRim)
            canvas.restore()
        }
    }
    return out
}

internal fun BreezeWidgetRenderer.renderSquareOrStageArtwork(
    widthPx: Int,
    heightPx: Int,
    style: BreezeWidgetStyle,
    primaryCover: Bitmap?,
    nextCover1: Bitmap?,
    nextCover2: Bitmap?,
    palette: BreezeWidgetPalette,
    isPlaying: Boolean,
    alignLeft: Boolean = false
): Bitmap {
    val out = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val w = widthPx.toFloat()
    val h = heightPx.toFloat()

    when (style) {
        BreezeWidgetStyle.LIQUID_EDITORIAL -> {
            // 方向 A：现代杂志大方封（14% 同心黄金圆角，不再 22% 反超外框；保留柔和漫反射阴影与顶光折射）
            val coverSize = min(w, h) * 0.90f
            val left = if (alignLeft) w * 0.04f else (w - coverSize) * 0.5f
            val top = (h - coverSize) * 0.5f
            val corner = coverSize * 0.14f
            val coverRect = RectF(left, top, left + coverSize, top + coverSize)
            drawSoftRoundedShadow(canvas, coverRect, corner, palette.isDarkSurface)
            drawRoundedArtwork(canvas, primaryCover, coverRect, corner, palette)

            val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = 1.6f
                shader = LinearGradient(
                    coverRect.left, coverRect.top, coverRect.left, coverRect.bottom,
                    if (palette.isDarkSurface) (if (isPlaying) 0x52FFFFFF else 0x34FFFFFF) else 0xA8FFFFFF.toInt(),
                    0x06FFFFFF,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(coverRect, corner, corner, rimPaint)
        }

        BreezeWidgetStyle.WATERCOLOR_GALLERY -> {
            // 方向 C：轻盈水彩画廊 · 真实倾角 (-4.5° / +5.5°) 宣纸白边明信片三叠卡
            val frontSize = min(h * 0.78f, w * 0.64f)
            val totalW = frontSize * 1.28f
            val left0 = if (alignLeft) (w * 0.06f) else (w - totalW) * 0.48f
            val top0 = (h - frontSize) * 0.50f
            val paperBorderColor = if (palette.isDarkSurface) 0x38FFFFFF else 0xF2FFFFFF.toInt()
            val paperBorderW = max(1.8f, frontSize * 0.022f)

            // 第 3 张底卡（右倾 +7.5°）
            val s3 = frontSize * 0.78f
            val r3 = RectF(
                left0 + frontSize * 0.46f,
                top0 + (frontSize - s3) * 0.48f,
                left0 + frontSize * 0.46f + s3,
                top0 + (frontSize - s3) * 0.48f + s3
            )
            canvas.save()
            canvas.rotate(7.5f, r3.centerX(), r3.centerY())
            drawStackedCardLayer(
                canvas = canvas,
                bitmap = nextCover2,
                rect = r3,
                corner = s3 * 0.14f,
                fallbackStart = lerp(palette.glowTertiary, palette.cardBase, 0.24f),
                fallbackEnd = lerp(palette.glowSecondary, palette.cardGradientEnd, 0.28f),
                dimOverlayAlpha = if (palette.isDarkSurface) 0.28f else 0.14f
            )
            val b3 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = paperBorderW * 0.75f
                color = paperBorderColor
            }
            canvas.drawRoundRect(r3, s3 * 0.14f, s3 * 0.14f, b3)
            canvas.restore()

            // 第 2 张中卡（右倾 +4.5°）
            val s2 = frontSize * 0.88f
            val r2 = RectF(
                left0 + frontSize * 0.24f,
                top0 + (frontSize - s2) * 0.46f,
                left0 + frontSize * 0.24f + s2,
                top0 + (frontSize - s2) * 0.46f + s2
            )
            canvas.save()
            canvas.rotate(4.5f, r2.centerX(), r2.centerY())
            drawSoftRoundedShadow(canvas, r2, s2 * 0.14f, palette.isDarkSurface)
            drawStackedCardLayer(
                canvas = canvas,
                bitmap = nextCover1,
                rect = r2,
                corner = s2 * 0.14f,
                fallbackStart = lerp(palette.accentSecondary, palette.cardBase, 0.18f),
                fallbackEnd = lerp(palette.accentPrimary, palette.cardGradientEnd, 0.24f),
                dimOverlayAlpha = if (palette.isDarkSurface) 0.14f else 0.06f
            )
            val b2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = paperBorderW * 0.88f
                color = paperBorderColor
            }
            canvas.drawRoundRect(r2, s2 * 0.14f, s2 * 0.14f, b2)
            canvas.restore()

            // 主明信片（轻盈左倾 -3.8° + 宣纸白边 + 柔和漫影）
            val frontCorner = frontSize * 0.15f
            val rect1 = RectF(left0, top0, left0 + frontSize, top0 + frontSize)
            canvas.save()
            canvas.rotate(-3.8f, rect1.centerX(), rect1.centerY())
            drawSoftRoundedShadow(canvas, rect1, frontCorner, palette.isDarkSurface)
            drawRoundedArtwork(canvas, primaryCover, rect1, frontCorner, palette)
            val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = paperBorderW
                color = paperBorderColor
            }
            canvas.drawRoundRect(rect1, frontCorner, frontCorner, rim)
            canvas.restore()
        }
    }
    return out
}

internal fun BreezeWidgetRenderer.drawSoftRoundedShadow(
    canvas: Canvas,
    rect: RectF,
    corner: Float,
    isDark: Boolean
) {
    val outerColor = if (isDark) 0x26000000 else 0x100D2240
    val innerColor = if (isDark) 0x48000000 else 0x1E0D2240
    val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = outerColor }
    canvas.drawRoundRect(
        RectF(rect.left + 2f, rect.top + 6f, rect.right + 7f, rect.bottom + 10f),
        corner + 2f, corner + 2f, p1
    )
    val p2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = innerColor }
    canvas.drawRoundRect(
        RectF(rect.left + 3f, rect.top + 4f, rect.right + 5f, rect.bottom + 6f),
        corner, corner, p2
    )
}

internal fun BreezeWidgetRenderer.drawRealisticVinylDisc(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    radius: Float,
    centerCover: Bitmap?,
    palette: BreezeWidgetPalette
) {
    // 唱盘柔和外阴影
    val dropShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            cx + 2f, cy + 4f, radius * 1.13f,
            intArrayOf(if (palette.isDarkSurface) 0x52000000 else 0x240C1F3A, 0x00000000),
            floatArrayOf(0.72f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawCircle(cx + 2f, cy + 4f, radius * 1.13f, dropShadow)

    // 唱片暗黑基盘
    val baseDisc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            cx, cy, radius,
            intArrayOf(0xFF242A37.toInt(), 0xFF10141D.toInt(), 0xFF0A0C12.toInt()),
            floatArrayOf(0f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawCircle(cx, cy, radius, baseDisc)

    // 45° 斜向双扇丝绸反光高光
    val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = SweepGradient(
            cx, cy,
            intArrayOf(
                0x00FFFFFF,
                0x2CFFFFFF,
                0x05FFFFFF,
                0x00FFFFFF,
                0x24FFFFFF,
                0x00FFFFFF
            ),
            floatArrayOf(0f, 0.11f, 0.22f, 0.50f, 0.61f, 1f)
        )
    }
    canvas.drawCircle(cx, cy, radius * 0.96f, sheenPaint)

    // 细腻同心音槽环
    val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.9f
        color = 0x1EFFFFFF
    }
    val rings = floatArrayOf(0.46f, 0.56f, 0.66f, 0.76f, 0.85f, 0.93f)
    for (ratio in rings) {
        canvas.drawCircle(cx, cy, radius * ratio, groovePaint)
    }

    // 唱片中心小封面圆标
    drawCircularArtwork(canvas, centerCover, cx, cy, radius * 0.34f, palette)

    // 中心主轴金属小环与孔
    val spindleRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
        color = 0x9EFFFFFF.toInt()
    }
    canvas.drawCircle(cx, cy, radius * 0.115f, spindleRing)
    val spindleHole = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (palette.isDarkSurface) 0xFF0E1422.toInt() else 0xFFF4F7FD.toInt()
    }
    canvas.drawCircle(cx, cy, radius * 0.075f, spindleHole)
}

internal fun BreezeWidgetRenderer.drawDiamondPrismaticAura(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    coverSize: Float,
    cornerPx: Float,
    palette: BreezeWidgetPalette,
    isPlaying: Boolean
) {
    val activeBoost = if (isPlaying) 1.0f else 0.72f
    val radial = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            cx, cy, coverSize * 0.88f,
            intArrayOf(
                withAlpha(palette.accentPrimary, 0.32f * activeBoost),
                withAlpha(palette.accentSecondary, 0.14f * activeBoost),
                0x00000000
            ),
            floatArrayOf(0.25f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawCircle(cx, cy, coverSize * 0.88f, radial)

    canvas.save()
    canvas.rotate(45f, cx, cy)
    val diamondSide = coverSize * 0.90f
    val dRect = RectF(
        cx - diamondSide * 0.5f,
        cy - diamondSide * 0.5f,
        cx + diamondSide * 0.5f,
        cy + diamondSide * 0.5f
    )
    val sweep = SweepGradient(
        cx, cy,
        intArrayOf(
            withAlpha(palette.accentSecondary, 0.74f * activeBoost),
            withAlpha(palette.accentPrimary, 0.82f * activeBoost),
            withAlpha(palette.glowTertiary, 0.68f * activeBoost),
            withAlpha(Color.White, 0.62f * activeBoost),
            withAlpha(palette.accentSecondary, 0.74f * activeBoost)
        ),
        null
    )
    for (ring in 1..3) {
        val outset = (ring - 1) * 4.0f
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (3.6f - ring * 0.80f).coerceAtLeast(1.2f)
            shader = sweep
            alpha = ((0.52f / ring) * activeBoost * 255f).roundToInt().coerceIn(20, 170)
        }
        val r = RectF(
            dRect.left - outset,
            dRect.top - outset,
            dRect.right + outset,
            dRect.bottom + outset
        )
        canvas.drawRoundRect(r, cornerPx + outset, cornerPx + outset, ringPaint)
    }
    canvas.restore()
}

internal fun BreezeWidgetRenderer.drawStackedCardLayer(
    canvas: Canvas,
    bitmap: Bitmap?,
    rect: RectF,
    corner: Float,
    fallbackStart: Color,
    fallbackEnd: Color,
    dimOverlayAlpha: Float
) {
    if (bitmap != null && !bitmap.isRecycled) {
        drawRoundedArtworkRaw(canvas, bitmap, rect, corner)
        val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(Color.Black, dimOverlayAlpha)
        }
        canvas.drawRoundRect(rect, corner, corner, dimPaint)
    } else {
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                fallbackStart.toArgb(),
                fallbackEnd.toArgb(),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, corner, corner, fillPaint)
        val accentStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
            color = 0x26FFFFFF
        }
        canvas.drawRoundRect(rect, corner, corner, accentStroke)
    }
}

internal fun BreezeWidgetRenderer.drawRoundedArtwork(
    canvas: Canvas,
    bitmap: Bitmap?,
    rect: RectF,
    cornerRadius: Float,
    palette: BreezeWidgetPalette
) {
    if (bitmap != null && !bitmap.isRecycled) {
        drawRoundedArtworkRaw(canvas, bitmap, rect, cornerRadius)
    } else {
        drawPlaceholderArtwork(canvas, rect, cornerRadius, palette)
    }
}

internal fun BreezeWidgetRenderer.drawRoundedArtworkRaw(
    canvas: Canvas,
    bitmap: Bitmap,
    rect: RectF,
    cornerRadius: Float
) {
    val bw = bitmap.width.toFloat().coerceAtLeast(1f)
    val bh = bitmap.height.toFloat().coerceAtLeast(1f)
    val scale = max(rect.width() / bw, rect.height() / bh)
    val dx = rect.left + (rect.width() - bw * scale) * 0.5f
    val dy = rect.top + (rect.height() - bh * scale) * 0.5f
    val matrix = Matrix().apply {
        setScale(scale, scale)
        postTranslate(dx, dy)
    }
    val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        setLocalMatrix(matrix)
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        this.shader = shader
    }
    canvas.drawRoundRect(rect, cornerRadius, cornerRadius, paint)
}

internal fun BreezeWidgetRenderer.drawCircularArtwork(
    canvas: Canvas,
    bitmap: Bitmap?,
    cx: Float,
    cy: Float,
    radius: Float,
    palette: BreezeWidgetPalette
) {
    val rect = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
    if (bitmap != null && !bitmap.isRecycled) {
        drawRoundedArtworkRaw(canvas, bitmap, rect, radius)
    } else {
        drawPlaceholderArtwork(canvas, rect, radius, palette)
    }
}

/**
 * 现代艺术级微风默认专辑封套（空态与无封面时呈现丝绸极光海浪渐变与精雕圆润双音符徽记）。
 */
internal fun BreezeWidgetRenderer.drawPlaceholderArtwork(
    canvas: Canvas,
    rect: RectF,
    cornerRadius: Float,
    palette: BreezeWidgetPalette
) {
    canvas.save()
    val clipPath = Path().apply {
        addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)
    }
    canvas.clipPath(clipPath)

    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(0xFF28427D.toInt(), 0xFF3E5CB8.toInt(), 0xFF6B63C9.toInt()),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawRect(rect, bgPaint)

    // 右下角柔和暖桃极光晕 + 左上角清透冰蓝光斑
    val orb1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            rect.right - rect.width() * 0.16f,
            rect.bottom - rect.height() * 0.18f,
            rect.width() * 0.78f,
            intArrayOf(0x98FF9882.toInt(), 0x26C084FC, 0x00000000),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    val orb2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            rect.left + rect.width() * 0.22f,
            rect.top + rect.height() * 0.20f,
            rect.width() * 0.65f,
            intArrayOf(0x7056D8E8, 0x00000000),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawRect(rect, orb1)
    canvas.drawRect(rect, orb2)

    // 柔和丝绸微风波浪剪影
    val wavePath = Path().apply {
        moveTo(rect.left, rect.bottom - rect.height() * 0.24f)
        cubicTo(
            rect.left + rect.width() * 0.30f, rect.bottom - rect.height() * 0.42f,
            rect.left + rect.width() * 0.64f, rect.bottom - rect.height() * 0.08f,
            rect.right, rect.bottom - rect.height() * 0.28f
        )
        lineTo(rect.right, rect.bottom)
        lineTo(rect.left, rect.bottom)
        close()
    }
    val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x26FFFFFF
    }
    canvas.drawPath(wavePath, wavePaint)

    // 仅在标准专辑封套尺寸（非唱片中心迷你圆标）下绘制精雕圆润双音符徽记，避免与黑胶中心主轴孔重叠
    val cx = rect.centerX()
    val cy = rect.centerY()
    val s = min(rect.width(), rect.height())
    if (s >= 115f) {
        val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xF5FFFFFF.toInt()
            style = Paint.Style.FILL
        }
        val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xF5FFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = max(2.4f, s * 0.068f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val leftHeadX = cx - s * 0.14f
        val leftHeadY = cy + s * 0.16f
        val rightHeadX = cx + s * 0.13f
        val rightHeadY = cy + s * 0.10f
        val headRx = s * 0.095f
        val headRy = s * 0.078f

        canvas.drawOval(RectF(leftHeadX - headRx, leftHeadY - headRy, leftHeadX + headRx, leftHeadY + headRy), notePaint)
        canvas.drawOval(RectF(rightHeadX - headRx, rightHeadY - headRy, rightHeadX + headRx, rightHeadY + headRy), notePaint)

        val lStemX = leftHeadX + headRx * 0.72f
        val rStemX = rightHeadX + headRx * 0.72f
        val beamPath = Path().apply {
            moveTo(lStemX, leftHeadY)
            lineTo(lStemX, cy - s * 0.14f)
            lineTo(rStemX, cy - s * 0.21f)
            lineTo(rStemX, rightHeadY)
        }
        canvas.drawPath(beamPath, stemPaint)
    }
    canvas.restore()
}
