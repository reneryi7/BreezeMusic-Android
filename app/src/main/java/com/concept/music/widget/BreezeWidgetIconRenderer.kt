package com.concept.music.widget

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import com.concept.music.ui.viewmodel.PlayMode
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt


/**
 * 绘制圆润饱满、触感温润的丝绒主播放/暂停核心按钮（Material 3 Expressive 形态美学）：
 * - 暂停态：丰盈浑圆鹅卵球体，内置真贝塞尔大圆角实心播放三角；
 * - 播放态：饱满枕状大圆角软方（Squircle），内置双圆润厚实胶囊暂停柱；
 * - 彻底去除生硬塑料白边与阶梯跳变进度外环，保留极柔和的同色漫反射底光。
 */
internal fun BreezeWidgetRenderer.renderPlayButtonImpl(
    sizePx: Int,
    isPlaying: Boolean,
    palette: BreezeWidgetPalette
): Bitmap {
    val s = sizePx.coerceIn(64, 176)
    val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val cx = s * 0.5f
    val cy = s * 0.5f
    val bodyR = s * 0.435f

    // 1. 底部柔和同色漫反射氛围影，赋予立体悬浮饱满感
    val glowAlpha = if (palette.isDarkSurface) 0.34f else 0.28f
    val ambientPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            cx, cy + s * 0.04f, s * 0.495f,
            intArrayOf(
                withAlpha(palette.playButtonEnd, glowAlpha),
                withAlpha(palette.playButtonStart, glowAlpha * 0.35f),
                0x00000000
            ),
            floatArrayOf(0.45f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawCircle(cx, cy + s * 0.04f, s * 0.495f, ambientPaint)

    // 2. 丝绒柔光主体（播放态：圆润饱满 Squircle；暂停态：丰盈正圆）
    val bodyRect = RectF(cx - bodyR, cy - bodyR, cx + bodyR, cy + bodyR)
    val cornerR = if (isPlaying) bodyR * 0.72f else bodyR
    val midColor = lerp(palette.playButtonStart, palette.playButtonEnd, 0.50f)
    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            bodyRect.left, bodyRect.top, bodyRect.right, bodyRect.bottom,
            intArrayOf(
                palette.playButtonStart.toArgb(),
                midColor.toArgb(),
                palette.playButtonEnd.toArgb()
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawRoundRect(bodyRect, cornerR, cornerR, bgPaint)

    // 3. 极克制的丝绸顶面柔漫光（温润哑光手感，绝无塑料感硬高光）
    val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            cx - bodyR * 0.16f, cy - bodyR * 0.45f, bodyR * 1.20f,
            intArrayOf(0x28FFFFFF, 0x08FFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawRoundRect(bodyRect, cornerR, cornerR, sheenPaint)

    // 4. 圆润饱满几何播放/暂停图形
    val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.playButtonIcon.toArgb()
        style = Paint.Style.FILL
    }
    if (isPlaying) {
        val barW = bodyR * 0.295f
        val barH = bodyR * 0.78f
        val gap = bodyR * 0.145f
        val r = barW * 0.5f
        val leftBar = RectF(cx - gap - barW, cy - barH * 0.5f, cx - gap, cy + barH * 0.5f)
        val rightBar = RectF(cx + gap, cy - barH * 0.5f, cx + gap + barW, cy + barH * 0.5f)
        canvas.drawRoundRect(leftBar, r, r, iconPaint)
        canvas.drawRoundRect(rightBar, r, r, iconPaint)
    } else {
        val triR = bodyR * 0.50f
        val shiftX = bodyR * 0.08f
        val playPath = createRoundedPolygonPath(
            points = listOf(
                (cx - triR * 0.64f + shiftX) to (cy - triR * 0.86f),
                (cx + triR * 1.00f + shiftX) to cy,
                (cx - triR * 0.64f + shiftX) to (cy + triR * 0.86f)
            ),
            cornerRadius = triR * 0.36f
        )
        canvas.drawPath(playPath, iconPaint)
    }
    return out
}

/**
 * 绘制纯粹无框圆润饱满 UI 控钮图标（收藏红心 / 上一首 / 下一首 / 播放模式）：
 * - 彻底去除圆形按钮框与底衬，仅呈现饱满精雕纯图形，视觉极简呼吸感强；
 * - 增大核心图形比例并在深色表面下附极微暗底防撞色，确保任何封面底图上依然清晰锐利。
 */
internal fun BreezeWidgetRenderer.renderControlButtonImpl(
    icon: BreezeWidgetControlIcon,
    sizePx: Int,
    palette: BreezeWidgetPalette
): Bitmap {
    val s = sizePx.coerceIn(52, 132)
    val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val cx = s * 0.5f
    val cy = s * 0.5f

    when (icon) {
        BreezeWidgetControlIcon.PREV -> {
            val unit = s * 0.34f
            drawSkipIcon(canvas, cx, cy, unit, palette.controlIconTint.toArgb(), palette.isDarkSurface, isNext = false)
        }
        BreezeWidgetControlIcon.NEXT -> {
            val unit = s * 0.34f
            drawSkipIcon(canvas, cx, cy, unit, palette.controlIconTint.toArgb(), palette.isDarkSurface, isNext = true)
        }
        BreezeWidgetControlIcon.FAVORITE_OFF -> {
            val unit = s * 0.33f
            drawHeartIcon(canvas, cx, cy, unit, palette, filled = false)
        }
        BreezeWidgetControlIcon.FAVORITE_ON -> {
            val unit = s * 0.33f
            drawHeartIcon(canvas, cx, cy, unit, palette, filled = true)
        }
        BreezeWidgetControlIcon.PLAY_MODE_LIST -> {
            val unit = s * 0.31f
            drawPlayModeIcon(canvas, cx, cy, unit, palette.controlSecondaryTint.toArgb(), palette.isDarkSurface, PlayMode.REPEAT_ALL)
        }
        BreezeWidgetControlIcon.PLAY_MODE_SINGLE -> {
            val unit = s * 0.31f
            drawPlayModeIcon(canvas, cx, cy, unit, palette.accentPrimary.toArgb(), palette.isDarkSurface, PlayMode.REPEAT_ONE)
        }
        BreezeWidgetControlIcon.PLAY_MODE_SHUFFLE -> {
            val unit = s * 0.31f
            drawPlayModeIcon(canvas, cx, cy, unit, palette.accentPrimary.toArgb(), palette.isDarkSurface, PlayMode.SHUFFLE)
        }
    }
    return out
}

internal fun BreezeWidgetRenderer.drawSkipIcon(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    unit: Float,
    tintArgb: Int,
    isDarkSurface: Boolean,
    isNext: Boolean
) {
    val dir = if (isNext) 1f else -1f

    val triPath = createRoundedPolygonPath(
        points = listOf(
            (cx - dir * unit * 0.80f) to (cy - unit * 0.70f),
            (cx + dir * unit * 0.34f) to cy,
            (cx - dir * unit * 0.80f) to (cy + unit * 0.70f)
        ),
        cornerRadius = unit * 0.34f
    )
    val barW = unit * 0.35f
    val barH = unit * 1.38f
    val barX = if (isNext) cx + unit * 0.42f else cx - unit * 0.42f - barW
    val barRect = RectF(barX, cy - barH * 0.5f, barX + barW, cy + barH * 0.5f)
    val barR = barW * 0.5f

    // 深色表面极微浮雕底影，保障流光亮封面下无框图标依然锐利清晰
    if (isDarkSurface) {
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x2A000000
            style = Paint.Style.FILL
        }
        canvas.save()
        canvas.translate(0f, max(1.4f, unit * 0.06f))
        canvas.drawPath(triPath, shadowPaint)
        canvas.drawRoundRect(barRect, barR, barR, shadowPaint)
        canvas.restore()
    }

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tintArgb
        style = Paint.Style.FILL
    }
    canvas.drawPath(triPath, fillPaint)
    canvas.drawRoundRect(barRect, barR, barR, fillPaint)
}

internal fun BreezeWidgetRenderer.drawHeartIcon(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    unit: Float,
    palette: BreezeWidgetPalette,
    filled: Boolean
) {
    val w = unit * 2.18f
    val h = unit * 2.04f
    val left = cx - w * 0.5f
    val top = cy - h * 0.47f

    // 顶部双瓣丰盈饱满、底部柔和收圆（无尖刺棱角）
    val path = Path().apply {
        moveTo(cx, top + h * 0.88f)
        cubicTo(
            left - w * 0.05f, top + h * 0.60f,
            left - w * 0.04f, top + h * 0.11f,
            left + w * 0.27f, top + h * 0.08f
        )
        cubicTo(
            left + w * 0.41f, top + h * 0.06f,
            left + w * 0.48f, top + h * 0.19f,
            cx, top + h * 0.28f
        )
        cubicTo(
            left + w * 0.52f, top + h * 0.19f,
            left + w * 0.59f, top + h * 0.06f,
            left + w * 0.73f, top + h * 0.08f
        )
        cubicTo(
            left + w * 1.04f, top + h * 0.11f,
            left + w * 1.05f, top + h * 0.60f,
            cx, top + h * 0.88f
        )
        close()
    }
    if (filled) {
        // 极柔和无边界红心微光气晕（非圆形按钮框，仅赋予已收藏态细腻生命感）
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy + h * 0.04f, w * 0.66f,
                intArrayOf(withAlpha(palette.favoriteActive, if (palette.isDarkSurface) 0.26f else 0.18f), 0x00000000),
                floatArrayOf(0.25f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy + h * 0.04f, w * 0.66f, glowPaint)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                left, top, left + w, top + h,
                intArrayOf(0xFFFF7E9F.toInt(), 0xFFFF4D78.toInt(), 0xFFE6305E.toInt()),
                floatArrayOf(0f, 0.50f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawPath(path, fillPaint)

        // 左上温润釉面短高光弧
        val gloss = Path().apply {
            moveTo(left + w * 0.21f, top + h * 0.36f)
            cubicTo(left + w * 0.19f, top + h * 0.23f, left + w * 0.27f, top + h * 0.17f, left + w * 0.36f, top + h * 0.19f)
        }
        val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(2.2f, unit * 0.14f)
            strokeCap = Paint.Cap.ROUND
            color = 0x7AFFFFFF.toInt()
        }
        canvas.drawPath(gloss, glossPaint)
    } else {
        val strokeW = max(3.0f, unit * 0.24f)
        if (palette.isDarkSurface) {
            val shadowStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeW
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                color = 0x26000000
            }
            canvas.save()
            canvas.translate(0f, max(1.2f, unit * 0.05f))
            canvas.drawPath(path, shadowStroke)
            canvas.restore()
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeW
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            color = palette.controlSecondaryTint.toArgb()
        }
        canvas.drawPath(path, strokePaint)
    }
}

internal fun BreezeWidgetRenderer.drawPlayModeIcon(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    unit: Float,
    tintArgb: Int,
    isDarkSurface: Boolean,
    mode: PlayMode
) {
    val stroke = max(2.8f, unit * 0.23f)
    fun drawGlyphWithColor(colorArgb: Int) {
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorArgb
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorArgb
            style = Paint.Style.FILL
        }
        when (mode) {
            PlayMode.SHUFFLE -> {
                val p1 = Path().apply {
                    moveTo(cx - unit * 0.86f, cy + unit * 0.52f)
                    cubicTo(cx - unit * 0.16f, cy + unit * 0.52f, cx + unit * 0.10f, cy - unit * 0.52f, cx + unit * 0.62f, cy - unit * 0.52f)
                }
                val p2 = Path().apply {
                    moveTo(cx - unit * 0.86f, cy - unit * 0.52f)
                    cubicTo(cx - unit * 0.16f, cy - unit * 0.52f, cx + unit * 0.10f, cy + unit * 0.52f, cx + unit * 0.62f, cy + unit * 0.52f)
                }
                canvas.drawPath(p1, strokePaint)
                canvas.drawPath(p2, strokePaint)
                drawRoundedArrowHead(canvas, cx + unit * 0.64f, cy - unit * 0.52f, unit * 0.36f, pointingRight = true, headPaint)
                drawRoundedArrowHead(canvas, cx + unit * 0.64f, cy + unit * 0.52f, unit * 0.36f, pointingRight = true, headPaint)
            }
            PlayMode.REPEAT_ALL, PlayMode.REPEAT_ONE -> {
                val halfW = unit * 0.80f
                val halfH = unit * 0.56f
                val cornerR = unit * 0.38f
                val topY = cy - halfH
                val botY = cy + halfH

                val topArc = Path().apply {
                    moveTo(cx - halfW, cy - unit * 0.08f)
                    lineTo(cx - halfW, topY + cornerR)
                    quadTo(cx - halfW, topY, cx - halfW + cornerR, topY)
                    lineTo(cx + unit * 0.54f, topY)
                }
                val botArc = Path().apply {
                    moveTo(cx + halfW, cy + unit * 0.08f)
                    lineTo(cx + halfW, botY - cornerR)
                    quadTo(cx + halfW, botY, cx + halfW - cornerR, botY)
                    lineTo(cx - unit * 0.54f, botY)
                }
                canvas.drawPath(topArc, strokePaint)
                canvas.drawPath(botArc, strokePaint)

                drawRoundedArrowHead(canvas, cx + unit * 0.56f, topY, unit * 0.35f, pointingRight = true, headPaint)
                drawRoundedArrowHead(canvas, cx - unit * 0.56f, botY, unit * 0.35f, pointingRight = false, headPaint)

                if (mode == PlayMode.REPEAT_ONE) {
                    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = colorArgb
                        textSize = unit * 0.88f
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                        textAlign = Paint.Align.CENTER
                    }
                    val fm = textPaint.fontMetrics
                    val textY = cy - (fm.ascent + fm.descent) * 0.5f
                    canvas.drawText("1", cx, textY, textPaint)
                }
            }
        }
    }

    if (isDarkSurface) {
        canvas.save()
        canvas.translate(0f, max(1.2f, unit * 0.05f))
        drawGlyphWithColor(0x26000000)
        canvas.restore()
    }
    drawGlyphWithColor(tintArgb)
}

internal fun BreezeWidgetRenderer.drawRoundedArrowHead(
    canvas: Canvas,
    baseX: Float,
    centerY: Float,
    size: Float,
    pointingRight: Boolean,
    paint: Paint
) {
    val dir = if (pointingRight) 1f else -1f
    val path = createRoundedPolygonPath(
        points = listOf(
            (baseX - dir * size * 0.25f) to (centerY - size * 0.88f),
            (baseX + dir * size * 0.95f) to centerY,
            (baseX - dir * size * 0.25f) to (centerY + size * 0.88f)
        ),
        cornerRadius = size * 0.28f
    )
    canvas.drawPath(path, paint)
}

/**
 * 通过二次贝塞尔圆角构造真正圆润饱满的多边形路径（彻底消除尖角和描边膨胀锯齿）。
 */
internal fun BreezeWidgetRenderer.createRoundedPolygonPath(
    points: List<Pair<Float, Float>>,
    cornerRadius: Float
): Path {
    val path = Path()
    val n = points.size
    if (n < 3) return path
    for (i in 0 until n) {
        val prev = points[(i - 1 + n) % n]
        val curr = points[i]
        val next = points[(i + 1) % n]

        val dx1 = prev.first - curr.first
        val dy1 = prev.second - curr.second
        val len1 = hypot(dx1, dy1).coerceAtLeast(1e-3f)

        val dx2 = next.first - curr.first
        val dy2 = next.second - curr.second
        val len2 = hypot(dx2, dy2).coerceAtLeast(1e-3f)

        val r = min(cornerRadius, min(len1, len2) * 0.44f)
        val startX = curr.first + (dx1 / len1) * r
        val startY = curr.second + (dy1 / len1) * r
        val endX = curr.first + (dx2 / len2) * r
        val endY = curr.second + (dy2 / len2) * r

        if (i == 0) {
            path.moveTo(startX, startY)
        } else {
            path.lineTo(startX, startY)
        }
        path.quadTo(curr.first, curr.second, endX, endY)
    }
    path.close()
    return path
}

/**
 * 绘制克制温润的全胶囊音质徽标（Hi-Res / SQ / HQ / FLAC），去除生硬边框。
 */
internal fun BreezeWidgetRenderer.renderQualityBadgeImpl(
    badgeText: String,
    palette: BreezeWidgetPalette,
    heightPx: Int = 34
): Bitmap {
    val clean = badgeText.trim().take(8)
    val (bgColor, fgColor) = resolveQualityBadgeColorPair(clean, palette)
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fgColor.toArgb()
        textSize = heightPx * 0.54f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    val textW = textPaint.measureText(clean)
    val padH = heightPx * 0.46f
    val w = (textW + padH * 2f).roundToInt().coerceIn(heightPx + 8, 196)
    val out = Bitmap.createBitmap(w, heightPx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val radius = heightPx * 0.5f
    val rect = RectF(0f, 0f, w.toFloat(), heightPx.toFloat())
    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = bgColor.toArgb()
    }
    canvas.drawRoundRect(rect, radius, radius, bgPaint)

    val fm = textPaint.fontMetrics
    val baseline = heightPx * 0.5f - (fm.ascent + fm.descent) * 0.5f
    canvas.drawText(clean, w * 0.5f, baseline, textPaint)
    return out
}
