package com.concept.music.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.softCardClickable

/**
 * 原创「微风声纹音符 (Breeze Sonic Note)」纯 UI 矢量图标：
 * - 中心为圆润饱满的微斜实心八分音符（象征音乐旋律），两侧环绕对称双弧声波（象征声纹拾音）；
 * - 避免普通麦克风图标在搜索栏旁被误解为“语音输入”；
 * - 支持静态入口态与实时分贝律动态（通过 pulseLevelProvider 在 Draw-Phase 延迟读取，零重组）。
 */
@Composable
fun BreezeAudioMatchIcon(
    modifier: Modifier = Modifier,
    tint: Color? = null,
    pulseLevelProvider: () -> Float = { 0f }
) {
    val isDark = LocalIsDarkTheme.current
    val primaryColor = tint ?: if (isDark) Color(0xFF5CA8FF) else ConceptPrimary
    val accentColor = tint ?: if (isDark) Color(0xFF2CE3C6) else ConceptCyanAccent

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val minDim = minOf(w, h)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val pulse = pulseLevelProvider().coerceIn(0f, 1f)

        val mainBrush = if (tint != null) {
            Brush.linearGradient(listOf(tint, tint), start = Offset.Zero, end = Offset(w, h))
        } else {
            Brush.linearGradient(
                colors = listOf(primaryColor, accentColor),
                start = Offset(w * 0.12f, h * 0.14f),
                end = Offset(w * 0.88f, h * 0.86f)
            )
        }

        val innerArcStroke = (minDim * 0.088f).coerceAtLeast(1.4.dp.toPx())
        val outerArcStroke = (minDim * 0.078f).coerceAtLeast(1.2.dp.toPx())

        // 1. 左侧与右侧内弧声波
        val innerRadius = minDim * (0.295f + pulse * 0.028f)
        val innerTopLeft = Offset(cx - innerRadius, cy - innerRadius)
        val innerSize = Size(innerRadius * 2f, innerRadius * 2f)
        val innerAlpha = (0.90f + pulse * 0.10f).coerceAtMost(1f)
        drawArc(
            brush = mainBrush,
            startAngle = 144f,
            sweepAngle = 72f,
            useCenter = false,
            topLeft = innerTopLeft,
            size = innerSize,
            alpha = innerAlpha,
            style = Stroke(width = innerArcStroke, cap = StrokeCap.Round)
        )
        drawArc(
            brush = mainBrush,
            startAngle = -36f,
            sweepAngle = 72f,
            useCenter = false,
            topLeft = innerTopLeft,
            size = innerSize,
            alpha = innerAlpha,
            style = Stroke(width = innerArcStroke, cap = StrokeCap.Round)
        )

        // 2. 左侧与右侧外弧声波（柔和半透层次，拾音时随振幅灵动外扩）
        val outerRadius = minDim * (0.425f + pulse * 0.045f)
        val outerTopLeft = Offset(cx - outerRadius, cy - outerRadius)
        val outerSize = Size(outerRadius * 2f, outerRadius * 2f)
        val outerAlpha = (0.46f + pulse * 0.42f).coerceAtMost(0.95f)
        drawArc(
            brush = mainBrush,
            startAngle = 138f,
            sweepAngle = 84f,
            useCenter = false,
            topLeft = outerTopLeft,
            size = outerSize,
            alpha = outerAlpha,
            style = Stroke(width = outerArcStroke, cap = StrokeCap.Round)
        )
        drawArc(
            brush = mainBrush,
            startAngle = -42f,
            sweepAngle = 84f,
            useCenter = false,
            topLeft = outerTopLeft,
            size = outerSize,
            alpha = outerAlpha,
            style = Stroke(width = outerArcStroke, cap = StrokeCap.Round)
        )

        // 3. 中心圆润微斜实心音符（符头 + 符干 + 微风弧尾）
        val headCenter = Offset(cx - minDim * 0.055f, cy + minDim * 0.145f)
        val headW = minDim * 0.215f
        val headH = minDim * 0.165f
        rotate(degrees = -20f, pivot = headCenter) {
            drawOval(
                brush = mainBrush,
                topLeft = Offset(headCenter.x - headW * 0.5f, headCenter.y - headH * 0.5f),
                size = Size(headW, headH)
            )
        }

        val stemX = headCenter.x + headW * 0.38f
        val stemBottomY = headCenter.y - headH * 0.08f
        val stemTopY = cy - minDim * 0.215f
        val stemStroke = (minDim * 0.095f).coerceAtLeast(1.6.dp.toPx())

        val notePath = Path().apply {
            moveTo(stemX, stemBottomY)
            lineTo(stemX, stemTopY)
            cubicTo(
                stemX + minDim * 0.09f,
                stemTopY + minDim * 0.02f,
                stemX + minDim * 0.15f,
                stemTopY + minDim * 0.085f,
                stemX + minDim * 0.155f,
                stemTopY + minDim * 0.165f
            )
        }
        drawPath(
            path = notePath,
            brush = mainBrush,
            style = Stroke(width = stemStroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/**
 * 发现页 / 搜索页共用的无边框纯 UI 听歌识曲圆形入口按钮
 */
@Composable
fun AudioMatchEntryIconButton(
    onClick: () -> Unit,
    containerSize: Dp = 36.dp,
    iconSize: Dp = 20.dp,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = conceptFloatingCardColor(),
        shadowElevation = 0.dp,
        modifier = modifier
            .size(containerSize)
            .semantics {
                contentDescription = "听歌识曲"
                role = Role.Button
            }
            .softCardClickable(shape = CircleShape, onClick = onClick)
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            BreezeAudioMatchIcon(
                modifier = Modifier.size(iconSize)
            )
        }
    }
}
