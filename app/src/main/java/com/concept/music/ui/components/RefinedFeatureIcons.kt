package com.concept.music.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.concept.music.ui.theme.LocalIsDarkTheme

/**
 * 「我的」页 2×2 核心快捷区与 VIP 权益中心的无边框柔光实心矢量图标库：
 * - 彻底摒弃生硬矩形外边框与单薄描边线条；
 * - 采用无边框弥散渐变底衬 + 饱满现代双色实心几何造型 + 柔和内高光，深浅双主题均温润高级。
 */
enum class LibraryShortcutGlyph {
    FAVORITE,
    HISTORY,
    CLOUD_DISK,
    LISTEN_RANK
}

@Composable
fun RefinedShortcutBadge(
    glyph: LibraryShortcutGlyph,
    accentColor: Color,
    size: Dp = 42.dp,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val baseBg = if (isDark) {
        accentColor.copy(alpha = 0.14f)
    } else {
        accentColor.copy(alpha = 0.11f)
    }

    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(14.dp),
        color = baseBg,
        shadowElevation = 0.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val w = this.size.width
                    val h = this.size.height
                    val cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx())
                    val bgBrush = Brush.linearGradient(
                        colors = listOf(
                            accentColor.copy(alpha = if (isDark) 0.22f else 0.16f),
                            accentColor.copy(alpha = if (isDark) 0.06f else 0.04f)
                        ),
                        start = Offset.Zero,
                        end = Offset(w, h)
                    )
                    // 在 drawWithCache 阶段一次性构建并缓存矢量 Path 与 Brush，消除每次重绘新建 Path 导致的 SW Path Mask 抖动
                    val heartPath = if (glyph == LibraryShortcutGlyph.FAVORITE) {
                        Path().apply {
                            moveTo(w * 0.50f, h * 0.77f)
                            cubicTo(w * 0.18f, h * 0.57f, w * 0.17f, h * 0.28f, w * 0.35f, h * 0.25f)
                            cubicTo(w * 0.435f, h * 0.235f, w * 0.485f, h * 0.295f, w * 0.50f, h * 0.345f)
                            cubicTo(w * 0.515f, h * 0.295f, w * 0.565f, h * 0.235f, w * 0.65f, h * 0.25f)
                            cubicTo(w * 0.83f, h * 0.28f, w * 0.82f, h * 0.57f, w * 0.50f, h * 0.77f)
                            close()
                        }
                    } else null
                    val heartGlossPath = if (glyph == LibraryShortcutGlyph.FAVORITE) {
                        Path().apply {
                            moveTo(w * 0.305f, h * 0.41f)
                            cubicTo(w * 0.295f, h * 0.34f, w * 0.34f, h * 0.305f, w * 0.39f, h * 0.315f)
                        }
                    } else null
                    val historyHandsPath = if (glyph == LibraryShortcutGlyph.HISTORY) {
                        val center = Offset(w * 0.50f, h * 0.50f)
                        val r = w * 0.285f
                        Path().apply {
                            moveTo(center.x, center.y - r * 0.48f)
                            lineTo(center.x, center.y)
                            lineTo(center.x + r * 0.40f, center.y + r * 0.22f)
                        }
                    } else null
                    val cloudPath = if (glyph == LibraryShortcutGlyph.CLOUD_DISK) {
                        Path().apply {
                            moveTo(w * 0.30f, h * 0.71f)
                            cubicTo(w * 0.16f, h * 0.71f, w * 0.14f, h * 0.50f, w * 0.275f, h * 0.465f)
                            cubicTo(w * 0.30f, h * 0.285f, w * 0.535f, h * 0.24f, w * 0.625f, h * 0.385f)
                            cubicTo(w * 0.72f, h * 0.365f, w * 0.82f, h * 0.45f, w * 0.805f, h * 0.565f)
                            cubicTo(w * 0.84f, h * 0.635f, w * 0.785f, h * 0.71f, w * 0.695f, h * 0.71f)
                            close()
                        }
                    } else null
                    val cloudFlagPath = if (glyph == LibraryShortcutGlyph.CLOUD_DISK) {
                        val stemX = w * 0.525f
                        Path().apply {
                            moveTo(stemX, h * 0.435f)
                            quadraticBezierTo(w * 0.61f, h * 0.455f, w * 0.605f, h * 0.515f)
                        }
                    } else null
                    val heartBrush = if (glyph == LibraryShortcutGlyph.FAVORITE) {
                        val brightTop = if (isDark) Color(0xFFFF85A8) else Color(0xFFFF6B93)
                        val deepBottom = if (isDark) Color(0xFFE83A6F) else accentColor
                        Brush.linearGradient(
                            colors = listOf(brightTop, deepBottom),
                            start = Offset(w * 0.28f, h * 0.24f),
                            end = Offset(w * 0.72f, h * 0.78f)
                        )
                    } else null
                    val historyBrush = if (glyph == LibraryShortcutGlyph.HISTORY) {
                        val lightBlue = if (isDark) Color(0xFF72BAFF) else Color(0xFF4BA2FF)
                        val deepBlue = if (isDark) Color(0xFF2E7CE8) else accentColor
                        val center = Offset(w * 0.50f, h * 0.50f)
                        val r = w * 0.285f
                        Brush.linearGradient(
                            colors = listOf(lightBlue, deepBlue),
                            start = Offset(center.x - r, center.y - r),
                            end = Offset(center.x + r, center.y + r)
                        )
                    } else null
                    val cloudBrush = if (glyph == LibraryShortcutGlyph.CLOUD_DISK) {
                        val topMint = if (isDark) Color(0xFF5CEFD8) else Color(0xFF2CDAB9)
                        val bottomTeal = if (isDark) Color(0xFF15B59B) else accentColor
                        Brush.linearGradient(
                            colors = listOf(topMint, bottomTeal),
                            start = Offset(w * 0.22f, h * 0.28f),
                            end = Offset(w * 0.78f, h * 0.74f)
                        )
                    } else null
                    val rankMidBrush = if (glyph == LibraryShortcutGlyph.LISTEN_RANK) {
                        val goldTop = if (isDark) Color(0xFFFFDF7A) else Color(0xFFFFBE3D)
                        val goldDeep = if (isDark) Color(0xFFE0961A) else accentColor
                        Brush.verticalGradient(
                            colors = listOf(goldTop, goldDeep),
                            startY = h * 0.28f,
                            endY = h * 0.75f
                        )
                    } else null
                    val glossStroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round)
                    val handsStroke = Stroke(width = 2.25.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val ringStroke = Stroke(width = 0.9.dp.toPx())
                    val flagStroke = Stroke(width = 2.0.dp.toPx(), cap = StrokeCap.Round)

                    onDrawBehind {
                        drawRoundRect(brush = bgBrush, cornerRadius = cornerRadius)
                        when (glyph) {
                            LibraryShortcutGlyph.FAVORITE -> {
                                if (heartPath != null && heartBrush != null) {
                                    drawPath(path = heartPath, brush = heartBrush)
                                }
                                if (heartGlossPath != null) {
                                    drawPath(path = heartGlossPath, color = Color.White.copy(alpha = 0.42f), style = glossStroke)
                                }
                            }
                            LibraryShortcutGlyph.HISTORY -> {
                                val center = Offset(w * 0.50f, h * 0.50f)
                                val r = w * 0.285f
                                if (historyBrush != null) {
                                    drawCircle(brush = historyBrush, radius = r, center = center)
                                }
                                drawCircle(color = Color.White.copy(alpha = 0.14f), radius = r * 0.74f, center = center, style = ringStroke)
                                val handColor = if (isDark) Color(0xFF0A192D) else Color.White
                                if (historyHandsPath != null) {
                                    drawPath(path = historyHandsPath, color = handColor, style = handsStroke)
                                }
                                drawCircle(color = handColor, radius = 1.8.dp.toPx(), center = center)
                            }
                            LibraryShortcutGlyph.CLOUD_DISK -> {
                                if (cloudPath != null && cloudBrush != null) {
                                    drawPath(path = cloudPath, brush = cloudBrush)
                                }
                                val noteTint = if (isDark) Color(0xFF062520) else Color.White
                                val stemX = w * 0.525f
                                drawCircle(color = noteTint, radius = w * 0.055f, center = Offset(w * 0.475f, h * 0.605f))
                                drawLine(
                                    color = noteTint,
                                    start = Offset(stemX, h * 0.605f),
                                    end = Offset(stemX, h * 0.435f),
                                    strokeWidth = 2.0.dp.toPx(),
                                    cap = StrokeCap.Round
                                )
                                if (cloudFlagPath != null) {
                                    drawPath(path = cloudFlagPath, color = noteTint, style = flagStroke)
                                }
                            }
                            LibraryShortcutGlyph.LISTEN_RANK -> {
                                val sideMintGold = if (isDark) Color(0xFFFFCC5C) else accentColor
                                val barW = w * 0.165f
                                val barRadius = CornerRadius(barW * 0.45f, barW * 0.45f)
                                val bottom = h * 0.75f
                                val leftTop = h * 0.46f
                                drawRoundRect(
                                    color = sideMintGold.copy(alpha = if (isDark) 0.58f else 0.52f),
                                    topLeft = Offset(w * 0.21f, leftTop),
                                    size = Size(barW, bottom - leftTop),
                                    cornerRadius = barRadius
                                )
                                val midTop = h * 0.28f
                                if (rankMidBrush != null) {
                                    drawRoundRect(
                                        brush = rankMidBrush,
                                        topLeft = Offset(w * 0.418f, midTop),
                                        size = Size(barW, bottom - midTop),
                                        cornerRadius = barRadius
                                    )
                                }
                                val rightTop = h * 0.55f
                                drawRoundRect(
                                    color = sideMintGold.copy(alpha = if (isDark) 0.38f else 0.36f),
                                    topLeft = Offset(w * 0.625f, rightTop),
                                    size = Size(barW, bottom - rightTop),
                                    cornerRadius = barRadius
                                )
                            }
                        }
                    }
                }
        )
    }
}

/**
 * VIP 权益中心左侧无边框实心立体流金皇冠徽章
 */
@Composable
fun RefinedVipCrownEmblem(
    size: Dp = 42.dp,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val goldBright = if (isDark) Color(0xFFFFE79A) else Color(0xFFFFC13B)
    val goldMid = if (isDark) Color(0xFFF3B73F) else Color(0xFFE49408)
    val goldDeep = if (isDark) Color(0xFFCA8312) else Color(0xFFB86B00)
    val bgTint = if (isDark) Color(0xFF2E2312) else Color(0xFFFFF3D4)

    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(14.dp),
        color = bgTint,
        shadowElevation = 0.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val w = this.size.width
                    val h = this.size.height
                    val cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx())
                    val bgBrush = Brush.linearGradient(
                        colors = listOf(
                            goldBright.copy(alpha = if (isDark) 0.20f else 0.28f),
                            goldDeep.copy(alpha = if (isDark) 0.04f else 0.06f)
                        ),
                        start = Offset.Zero,
                        end = Offset(w, h)
                    )
                    val crown = Path().apply {
                        moveTo(w * 0.23f, h * 0.68f)
                        lineTo(w * 0.185f, h * 0.38f)
                        lineTo(w * 0.365f, h * 0.495f)
                        lineTo(w * 0.50f, h * 0.275f)
                        lineTo(w * 0.635f, h * 0.495f)
                        lineTo(w * 0.815f, h * 0.38f)
                        lineTo(w * 0.77f, h * 0.68f)
                        close()
                    }
                    val crownBrush = Brush.linearGradient(
                        colors = listOf(goldBright, goldMid, goldDeep),
                        start = Offset(w * 0.22f, h * 0.26f),
                        end = Offset(w * 0.78f, h * 0.74f)
                    )
                    val highlightFacet = Path().apply {
                        moveTo(w * 0.50f, h * 0.275f)
                        lineTo(w * 0.365f, h * 0.495f)
                        lineTo(w * 0.23f, h * 0.68f)
                        lineTo(w * 0.50f, h * 0.68f)
                        close()
                    }
                    val baseBrush = Brush.horizontalGradient(listOf(goldDeep, goldBright, goldDeep))
                    val highlightColor = Color.White.copy(alpha = if (isDark) 0.16f else 0.22f)
                    onDrawBehind {
                        drawRoundRect(brush = bgBrush, cornerRadius = cornerRadius)
                        drawPath(path = crown, brush = crownBrush)
                        drawPath(path = highlightFacet, color = highlightColor)
                        drawRoundRect(
                            brush = baseBrush,
                            topLeft = Offset(w * 0.24f, h * 0.725f),
                            size = Size(w * 0.52f, h * 0.068f),
                            cornerRadius = CornerRadius(h * 0.034f, h * 0.034f)
                        )
                        drawCircle(color = goldBright, radius = w * 0.044f, center = Offset(w * 0.50f, h * 0.225f))
                        drawCircle(color = goldBright, radius = w * 0.036f, center = Offset(w * 0.18f, h * 0.335f))
                        drawCircle(color = goldBright, radius = w * 0.036f, center = Offset(w * 0.82f, h * 0.335f))
                    }
                }
        )
    }
}
