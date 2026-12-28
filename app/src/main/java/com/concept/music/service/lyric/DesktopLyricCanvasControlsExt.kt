package com.concept.music.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.CornerPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import com.concept.music.data.model.LyricLine
import com.concept.music.ui.components.evaluateInterludeDotState
import com.concept.music.ui.lyric.LyricMotionEngine
import com.concept.music.ui.lyric.LyricMotionSpec
import com.concept.music.ui.viewmodel.PlayMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin


internal fun NativeDesktopLyricView.ellipsizeToWidth(text: String, paint: Paint, maxWidth: Float): String {
    if (text.isEmpty() || paint.measureText(text) <= maxWidth) return text
    val ellipsisW = paint.measureText("…")
    val targetW = (maxWidth - ellipsisW).coerceAtLeast(1f)
    var fitChars = paint.breakText(text, true, targetW, null).coerceAtLeast(1)
    if (fitChars < text.length && Character.isHighSurrogate(text[fitChars - 1])) {
        fitChars = (fitChars - 1).coerceAtLeast(0)
    }
    return if (fitChars >= text.length) text else text.substring(0, fitChars) + "…"
}

/**
 * 顶部 7 键无边框、圆润饱满矢量控制栏：
 * 从左到右依次为：
 * - 左上角：锁定 (Lock)、播放顺序 (PlayMode)
 * - 正中央：上一首 (Prev)、暂停/播放 (Play/Pause)、下一首 (Next)
 * - 右上角：设置 (Settings)、关闭 (X)
 */
internal fun NativeDesktopLyricView.drawTopPlumpControlBar(
    canvas: Canvas,
    leftBound: Float,
    rightBound: Float,
    topY: Float,
    barHeight: Float,
    alpha: Float,
    accentColor: Int
) {
    val cy = topY + barHeight / 2f
    val centerX = (leftBound + rightBound) / 2f
    val whiteColor = ((alpha * 242).roundToInt().coerceIn(0, 255) shl 24) or 0xFFFFFF
    val activeColor = ((alpha * 255).roundToInt().coerceIn(0, 255) shl 24) or (accentColor and 0x00FFFFFF)
    val goldColor = ((alpha * 255).roundToInt().coerceIn(0, 255) shl 24) or 0xFFD166

    val lockCx = leftBound + 26f * d
    val modeCx = leftBound + 62f * d
    val prevCx = centerX - 44f * d
    val playCx = centerX
    val nextCx = centerX + 44f * d
    val settingsCx = rightBound - 62f * d
    val closeCx = rightBound - 26f * d
    val hitR = 18f * d

    // 1. 锁定按钮（左上角第 1 个：圆润饱满挂锁，无边框）
    drawPlumpLockIcon(canvas, lockCx, cy, 18f * d, goldColor)
    if (alpha > 0.5f) {
        recordHitRegion(lockCx - hitR, cy - hitR, lockCx + hitR, cy + hitR, NativeDesktopLyricView.HIT_LOCK)
    }

    // 2. 播放顺序按钮（左上角第 2 个：列表循环 / 单曲循环 / 随机播放，圆润双弧箭头，无边框）
    val modeColor = if (SystemLyricBridge.playModeSnapshot == PlayMode.REPEAT_ALL) whiteColor else activeColor
    drawPlumpPlayModeIcon(canvas, modeCx, cy, 19f * d, SystemLyricBridge.playModeSnapshot, modeColor)
    if (alpha > 0.5f) {
        recordHitRegion(modeCx - hitR, cy - hitR, modeCx + hitR, cy + hitR, NativeDesktopLyricView.HIT_PLAY_MODE)
    }

    // 3. 上一首（居中左：圆润大圆角三角 + 圆角竖柱，无边框）
    drawPlumpSkipIcon(canvas, prevCx, cy, 19f * d, isNext = false, color = whiteColor)
    if (alpha > 0.5f) {
        recordHitRegion(prevCx - hitR, cy - hitR, prevCx + hitR, cy + hitR, NativeDesktopLyricView.HIT_PREV)
    }

    // 4. 暂停/播放（正中：饱满圆润大号播放三角 / 双圆角胶囊暂停柱，无边框）
    drawPlumpPlayPauseIcon(
        canvas = canvas,
        cx = playCx,
        cy = cy,
        sizePx = 23f * d,
        isPlaying = SystemLyricBridge.isPlayingSnapshot,
        color = activeColor
    )
    if (alpha > 0.5f) {
        recordHitRegion(playCx - hitR * 1.15f, cy - hitR, playCx + hitR * 1.15f, cy + hitR, NativeDesktopLyricView.HIT_PLAY_PAUSE)
    }

    // 5. 下一首（居中右：圆润大圆角三角 + 圆角竖柱，无边框）
    drawPlumpSkipIcon(canvas, nextCx, cy, 19f * d, isNext = true, color = whiteColor)
    if (alpha > 0.5f) {
        recordHitRegion(nextCx - hitR, cy - hitR, nextCx + hitR, cy + hitR, NativeDesktopLyricView.HIT_NEXT)
    }

    // 6. 设置（右上角左：圆润饱满双轨圆头滑块图标，展开设置时高亮主题色，无边框）
    val settingsColor = if (showSettingsPanel) activeColor else whiteColor
    drawPlumpSettingsIcon(canvas, settingsCx, cy, 19f * d, settingsColor, activeColor)
    if (alpha > 0.5f) {
        recordHitRegion(settingsCx - hitR, cy - hitR, settingsCx + hitR, cy + hitR, NativeDesktopLyricView.HIT_SETTINGS)
    }

    // 7. 关闭 X（右上角右：圆润饱满粗圆头交叉图标，无边框）
    drawPlumpCloseIcon(canvas, closeCx, cy, 16f * d, whiteColor)
    if (alpha > 0.5f) {
        recordHitRegion(closeCx - hitR, cy - hitR, closeCx + hitR, cy + hitR, NativeDesktopLyricView.HIT_CLOSE)
    }
}

internal fun NativeDesktopLyricView.drawPlumpLockIcon(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
    val bw = size * 0.66f
    val bh = size * 0.50f
    iconFillPaint.color = color
    tempRect.set(cx - bw / 2f, cy - size * 0.04f, cx + bw / 2f, cy - size * 0.04f + bh)
    canvas.drawRoundRect(tempRect, 3.2f * d, 3.2f * d, iconFillPaint)

    iconStrokePaint.color = color
    iconStrokePaint.strokeWidth = 2.2f * d
    val shackleW = size * 0.42f
    tempRect.set(cx - shackleW / 2f, cy - size * 0.44f, cx + shackleW / 2f, cy + size * 0.06f)
    canvas.drawArc(tempRect, 180f, 180f, false, iconStrokePaint)
}

internal fun NativeDesktopLyricView.drawPlumpPlayModeIcon(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    size: Float,
    mode: PlayMode,
    color: Int
) {
    iconStrokePaint.color = color
    iconStrokePaint.strokeWidth = 2.2f * d
    val r = size * 0.38f
    when (mode) {
        PlayMode.REPEAT_ALL, PlayMode.REPEAT_ONE -> {
            tempRect.set(cx - r, cy - r, cx + r, cy + r)
            canvas.drawArc(tempRect, -155f, 130f, false, iconStrokePaint)
            canvas.drawArc(tempRect, 25f, 130f, false, iconStrokePaint)

            val tipTopX = cx + r * 0.78f
            val tipTopY = cy - r * 0.52f
            canvas.drawLine(tipTopX, tipTopY, tipTopX - 3.6f * d, tipTopY - 0.8f * d, iconStrokePaint)
            canvas.drawLine(tipTopX, tipTopY, tipTopX - 0.8f * d, tipTopY + 3.6f * d, iconStrokePaint)

            val tipBotX = cx - r * 0.78f
            val tipBotY = cy + r * 0.52f
            canvas.drawLine(tipBotX, tipBotY, tipBotX + 3.6f * d, tipBotY + 0.8f * d, iconStrokePaint)
            canvas.drawLine(tipBotX, tipBotY, tipBotX + 0.8f * d, tipBotY - 3.6f * d, iconStrokePaint)

            if (mode == PlayMode.REPEAT_ONE) {
                canvas.drawLine(cx, cy - r * 0.42f, cx, cy + r * 0.42f, iconStrokePaint)
            }
        }
        PlayMode.SHUFFLE -> {
            val leftX = cx - r
            val rightX = cx + r
            val topY = cy - r * 0.55f
            val botY = cy + r * 0.55f
            tempPath.reset()
            tempPath.moveTo(leftX, topY)
            tempPath.cubicTo(cx - r * 0.1f, topY, cx + r * 0.1f, botY, rightX, botY)
            canvas.drawPath(tempPath, iconStrokePaint)

            tempPath.reset()
            tempPath.moveTo(leftX, botY)
            tempPath.cubicTo(cx - r * 0.1f, botY, cx + r * 0.1f, topY, rightX, topY)
            canvas.drawPath(tempPath, iconStrokePaint)

            canvas.drawLine(rightX, topY, rightX - 3.2f * d, topY - 2.6f * d, iconStrokePaint)
            canvas.drawLine(rightX, topY, rightX - 3.2f * d, topY + 2.6f * d, iconStrokePaint)
            canvas.drawLine(rightX, botY, rightX - 3.2f * d, botY - 2.6f * d, iconStrokePaint)
            canvas.drawLine(rightX, botY, rightX - 3.2f * d, botY + 2.6f * d, iconStrokePaint)
        }
    }
}

internal fun NativeDesktopLyricView.drawPlumpSkipIcon(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    size: Float,
    isNext: Boolean,
    color: Int
) {
    iconFillPaint.color = color
    val barW = size * 0.16f
    val barH = size * 0.66f
    val triH = size * 0.68f
    val triW = size * 0.54f

    if (isNext) {
        tempPath.reset()
        tempPath.moveTo(cx - size * 0.34f, cy - triH / 2f)
        tempPath.lineTo(cx - size * 0.34f + triW, cy)
        tempPath.lineTo(cx - size * 0.34f, cy + triH / 2f)
        tempPath.close()
        canvas.drawPath(tempPath, iconFillPaint)

        tempRect.set(cx + size * 0.22f, cy - barH / 2f, cx + size * 0.22f + barW, cy + barH / 2f)
        canvas.drawRoundRect(tempRect, barW / 2f, barW / 2f, iconFillPaint)
    } else {
        tempPath.reset()
        tempPath.moveTo(cx + size * 0.34f, cy - triH / 2f)
        tempPath.lineTo(cx + size * 0.34f - triW, cy)
        tempPath.lineTo(cx + size * 0.34f, cy + triH / 2f)
        tempPath.close()
        canvas.drawPath(tempPath, iconFillPaint)

        tempRect.set(cx - size * 0.22f - barW, cy - barH / 2f, cx - size * 0.22f, cy + barH / 2f)
        canvas.drawRoundRect(tempRect, barW / 2f, barW / 2f, iconFillPaint)
    }
}

internal fun NativeDesktopLyricView.drawPlumpPlayPauseIcon(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    sizePx: Float,
    isPlaying: Boolean,
    color: Int
) {
    iconFillPaint.color = color
    if (isPlaying) {
        val barW = sizePx * 0.24f
        val barH = sizePx * 0.72f
        val gap = sizePx * 0.18f
        tempRect.set(cx - gap / 2f - barW, cy - barH / 2f, cx - gap / 2f, cy + barH / 2f)
        canvas.drawRoundRect(tempRect, barW / 2f, barW / 2f, iconFillPaint)
        tempRect.set(cx + gap / 2f, cy - barH / 2f, cx + gap / 2f + barW, cy + barH / 2f)
        canvas.drawRoundRect(tempRect, barW / 2f, barW / 2f, iconFillPaint)
    } else {
        val triW = sizePx * 0.68f
        val triH = sizePx * 0.76f
        val left = cx - triW * 0.42f
        tempPath.reset()
        tempPath.moveTo(left, cy - triH / 2f)
        tempPath.lineTo(left + triW, cy)
        tempPath.lineTo(left, cy + triH / 2f)
        tempPath.close()
        canvas.drawPath(tempPath, iconFillPaint)
    }
}

internal fun NativeDesktopLyricView.drawPlumpSettingsIcon(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    size: Float,
    color: Int,
    knobAccentColor: Int
) {
    iconStrokePaint.color = color
    iconStrokePaint.strokeWidth = 2.2f * d
    val halfW = size * 0.40f
    val topY = cy - size * 0.20f
    val botY = cy + size * 0.20f
    canvas.drawLine(cx - halfW, topY, cx + halfW, topY, iconStrokePaint)
    canvas.drawLine(cx - halfW, botY, cx + halfW, botY, iconStrokePaint)

    swatchPaint.color = knobAccentColor
    canvas.drawCircle(cx + halfW * 0.35f, topY, 3.1f * d, swatchPaint)
    swatchPaint.color = color
    canvas.drawCircle(cx - halfW * 0.35f, botY, 3.1f * d, swatchPaint)
}

internal fun NativeDesktopLyricView.drawPlumpCloseIcon(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
    iconStrokePaint.color = color
    iconStrokePaint.strokeWidth = 2.3f * d
    val r = size * 0.34f
    canvas.drawLine(cx - r, cy - r, cx + r, cy + r, iconStrokePaint)
    canvas.drawLine(cx + r, cy - r, cx - r, cy + r, iconStrokePaint)
}

/**
 * 底部平滑展开设置面板（仅保留「歌词颜色」与「歌词字号」两个设置项）
 */
internal fun NativeDesktopLyricView.drawExpandableSettingsPanel(
    canvas: Canvas,
    leftBound: Float,
    rightBound: Float,
    topY: Float,
    alpha: Float,
    accentColor: Int,
    state: SystemLyricState
) {
    val alphaInt = (alpha * 255).roundToInt().coerceIn(0, 255)
    dividerPaint.color = ((alpha * 32).roundToInt() shl 24) or 0xFFFFFF
    canvas.drawLine(leftBound + 18f * d, topY, rightBound - 18f * d, topY, dividerPaint)

    val padX = leftBound + 18f * d
    val contentRight = rightBound - 18f * d
    labelPaint.color = ((alpha * 215).roundToInt() shl 24) or 0xFFFFFF
    labelPaint.textSize = 11.5f * sp

    // 第一行：歌词颜色（圆润饱满色球）
    val row1Cy = topY + 23f * d
    canvas.drawText("颜色", padX, row1Cy + 4f * d, labelPaint)

    val schemes = DesktopLyricColorScheme.entries
    val swatchStartLeft = padX + 42f * d
    val swatchAvailableW = (contentRight - swatchStartLeft).coerceAtLeast(140f * d)
    val swatchStep = swatchAvailableW / schemes.size.toFloat()
    val swatchR = 9.5f * d
    var dynamicHexSig = 17L
    for (item in schemes) {
        dynamicHexSig = dynamicHexSig * 31L + state.swatchStartHex(item)
        dynamicHexSig = dynamicHexSig * 31L + state.swatchEndHex(item)
    }
    val shaders = if (cachedSwatchShaders != null &&
        cachedSwatchShaders!!.size == schemes.size &&
        abs(cachedSwatchStartLeft - swatchStartLeft) < 0.5f &&
        abs(cachedSwatchStep - swatchStep) < 0.5f &&
        abs(cachedSwatchRowCy - row1Cy) < 0.5f &&
        cachedSwatchAlphaInt == alphaInt &&
        cachedSwatchCoverHex == dynamicHexSig
    ) {
        cachedSwatchShaders!!
    } else {
        Array<LinearGradient?>(schemes.size) { idx ->
            val item = schemes[idx]
            val scx = swatchStartLeft + swatchStep * (idx + 0.5f)
            val cStart = (alphaInt shl 24) or (state.swatchStartHex(item).toInt() and 0x00FFFFFF)
            val cEnd = (alphaInt shl 24) or (state.swatchEndHex(item).toInt() and 0x00FFFFFF)
            LinearGradient(
                scx - swatchR, row1Cy - swatchR, scx + swatchR, row1Cy + swatchR,
                cStart, cEnd, Shader.TileMode.CLAMP
            )
        }.also {
            cachedSwatchStartLeft = swatchStartLeft
            cachedSwatchStep = swatchStep
            cachedSwatchRowCy = row1Cy
            cachedSwatchAlphaInt = alphaInt
            cachedSwatchCoverHex = dynamicHexSig
            cachedSwatchShaders = it
        }
    }

    schemes.forEachIndexed { idx, item ->
        val scx = swatchStartLeft + swatchStep * (idx + 0.5f)
        val selected = state.desktopColorScheme == item

        if (selected) {
            iconStrokePaint.color = ((alpha * 235).roundToInt() shl 24) or 0xFFFFFF
            iconStrokePaint.strokeWidth = 1.8f * d
            canvas.drawCircle(scx, row1Cy, swatchR + 3.2f * d, iconStrokePaint)
        }

        swatchPaint.shader = shaders[idx]
        canvas.drawCircle(scx, row1Cy, swatchR, swatchPaint)
        swatchPaint.shader = null

        if (selected) {
            swatchPaint.color = (alphaInt shl 24) or 0xFFFFFF
            canvas.drawCircle(scx, row1Cy, 3.0f * d, swatchPaint)
        }

        if (alpha > 0.5f) {
            recordHitRegion(
                scx - 16f * d, row1Cy - 15f * d, scx + 16f * d, row1Cy + 15f * d,
                NativeDesktopLyricView.HIT_COLOR_SCHEME, item
            )
        }
    }

    // 第二行：歌词字号（圆润无框 A- / 平滑进度条 / 字号读数 / A+）
    val row2Cy = topY + 62f * d
    canvas.drawText("字号", padX, row2Cy + 4f * d, labelPaint)

    val minusCx = padX + 54f * d
    val plusCx = contentRight - 14f * d
    val sizeInt = state.desktopFontSize.roundToInt()
    if (sizeInt != cachedFontSizeLabelInt) {
        cachedFontSizeLabelInt = sizeInt
        cachedFontSizeLabelText = "${sizeInt}sp"
    }
    val sizeValueText = cachedFontSizeLabelText
    labelPaint.color = (alphaInt shl 24) or (accentColor and 0x00FFFFFF)
    val valTextW = labelPaint.measureText(sizeValueText)
    val valTextX = plusCx - 24f * d - valTextW

    labelPaint.color = ((alpha * 240).roundToInt() shl 24) or 0xFFFFFF
    labelPaint.textSize = 13f * sp
    canvas.drawText("A-", minusCx - 8f * d, row2Cy + 4.5f * d, labelPaint)
    canvas.drawText("A+", plusCx - 8f * d, row2Cy + 4.5f * d, labelPaint)

    labelPaint.color = (alphaInt shl 24) or (accentColor and 0x00FFFFFF)
    labelPaint.textSize = 11.5f * sp
    canvas.drawText(sizeValueText, valTextX, row2Cy + 4f * d, labelPaint)

    val trackLeft = minusCx + 16f * d
    val trackRight = (valTextX - 12f * d).coerceAtLeast(trackLeft + 48f * d)
    val trackH = 5f * d
    fontSliderTrackRect.set(trackLeft, row2Cy - 14f * d, trackRight, row2Cy + 14f * d)

    // 轨道底色
    swatchPaint.color = ((alpha * 54).roundToInt() shl 24) or 0xFFFFFF
    tempRect.set(trackLeft, row2Cy - trackH / 2f, trackRight, row2Cy + trackH / 2f)
    canvas.drawRoundRect(tempRect, trackH / 2f, trackH / 2f, swatchPaint)

    // 激活进度与圆润滑块
    val frac = ((state.desktopFontSize - 15f) / (26f - 15f)).coerceIn(0f, 1f)
    val activeRight = trackLeft + (trackRight - trackLeft) * frac
    swatchPaint.color = (alphaInt shl 24) or (accentColor and 0x00FFFFFF)
    tempRect.set(trackLeft, row2Cy - trackH / 2f, activeRight, row2Cy + trackH / 2f)
    canvas.drawRoundRect(tempRect, trackH / 2f, trackH / 2f, swatchPaint)

    swatchPaint.color = (alphaInt shl 24) or 0xFFFFFF
    canvas.drawCircle(activeRight, row2Cy, 6.5f * d, swatchPaint)
    swatchPaint.color = (alphaInt shl 24) or (accentColor and 0x00FFFFFF)
    canvas.drawCircle(activeRight, row2Cy, 3.5f * d, swatchPaint)

    if (alpha > 0.5f) {
        recordHitRegion(minusCx - 18f * d, row2Cy - 16f * d, minusCx + 14f * d, row2Cy + 16f * d, NativeDesktopLyricView.HIT_FONT_MINUS)
        recordHitRegion(plusCx - 14f * d, row2Cy - 16f * d, plusCx + 18f * d, row2Cy + 16f * d, NativeDesktopLyricView.HIT_FONT_PLUS)
    }
}

internal fun NativeDesktopLyricView.updateFontSizeFromTouchX(touchX: Float) {
    if (fontSliderTrackRect.isEmpty) return
    val w = (fontSliderTrackRect.width()).coerceAtLeast(1f)
    val frac = ((touchX - fontSliderTrackRect.left) / w).coerceIn(0f, 1f)
    val rawSize = 15f + frac * (26f - 15f)
    val stepped = (rawSize * 2f).roundToInt() / 2f
    if (abs(stepped - SystemLyricBridge.state.value.desktopFontSize) < 0.05f) return
    SystemLyricBridge.setDesktopFontSize(stepped)
}

