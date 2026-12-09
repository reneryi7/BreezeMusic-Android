package com.concept.music.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.softCardClickable

/**
 * 「我的」页核心快捷区、心流舱与 VIP 权益中心的无边框柔光实心矢量图标库：
 * - 彻底摒弃生硬矩形外边框与单薄描边线条；
 * - 采用无边框弥散渐变底衬 + 饱满现代双色实心几何造型 + 柔和内高光，深浅双主题均温润高级。
 */
enum class LibraryShortcutGlyph {
    FAVORITE,
    HISTORY,
    CLOUD_DISK,
    LISTEN_RANK,
    FOCUS_POD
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
                    val focusLeftPetalPath = if (glyph == LibraryShortcutGlyph.FOCUS_POD) {
                        Path().apply {
                            moveTo(w * 0.49f, h * 0.735f)
                            cubicTo(w * 0.29f, h * 0.735f, w * 0.175f, h * 0.575f, w * 0.205f, h * 0.425f)
                            cubicTo(w * 0.275f, h * 0.425f, w * 0.395f, h * 0.50f, w * 0.49f, h * 0.735f)
                            close()
                        }
                    } else null
                    val focusRightPetalPath = if (glyph == LibraryShortcutGlyph.FOCUS_POD) {
                        Path().apply {
                            moveTo(w * 0.51f, h * 0.735f)
                            cubicTo(w * 0.71f, h * 0.735f, w * 0.825f, h * 0.575f, w * 0.795f, h * 0.425f)
                            cubicTo(w * 0.725f, h * 0.425f, w * 0.605f, h * 0.50f, w * 0.51f, h * 0.735f)
                            close()
                        }
                    } else null
                    val focusCenterPetalPath = if (glyph == LibraryShortcutGlyph.FOCUS_POD) {
                        Path().apply {
                            moveTo(w * 0.50f, h * 0.225f)
                            cubicTo(w * 0.315f, h * 0.365f, w * 0.30f, h * 0.615f, w * 0.50f, h * 0.755f)
                            cubicTo(w * 0.70f, h * 0.615f, w * 0.685f, h * 0.365f, w * 0.50f, h * 0.225f)
                            close()
                        }
                    } else null
                    val focusGlossPath = if (glyph == LibraryShortcutGlyph.FOCUS_POD) {
                        Path().apply {
                            moveTo(w * 0.395f, h * 0.47f)
                            cubicTo(w * 0.39f, h * 0.39f, w * 0.425f, h * 0.325f, w * 0.468f, h * 0.29f)
                        }
                    } else null
                    val focusCenterBrush = if (glyph == LibraryShortcutGlyph.FOCUS_POD) {
                        val lightViolet = if (isDark) Color(0xFFC3B8FF) else Color(0xFFA08EFF)
                        val deepViolet = if (isDark) Color(0xFF725CF8) else accentColor
                        Brush.linearGradient(
                            colors = listOf(lightViolet, deepViolet),
                            start = Offset(w * 0.30f, h * 0.24f),
                            end = Offset(w * 0.70f, h * 0.76f)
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
                            LibraryShortcutGlyph.FOCUS_POD -> {
                                val sidePetalTint = if (isDark) {
                                    Color(0xFFAFA0FF).copy(alpha = 0.50f)
                                } else {
                                    accentColor.copy(alpha = 0.42f)
                                }
                                if (focusLeftPetalPath != null) {
                                    drawPath(path = focusLeftPetalPath, color = sidePetalTint)
                                }
                                if (focusRightPetalPath != null) {
                                    drawPath(path = focusRightPetalPath, color = sidePetalTint)
                                }
                                if (focusCenterPetalPath != null && focusCenterBrush != null) {
                                    drawPath(path = focusCenterPetalPath, brush = focusCenterBrush)
                                }
                                if (focusGlossPath != null) {
                                    drawPath(
                                        path = focusGlossPath,
                                        color = Color.White.copy(alpha = 0.38f),
                                        style = glossStroke
                                    )
                                }
                                val coreCenter = Offset(w * 0.50f, h * 0.56f)
                                val coreTint = if (isDark) Color(0xFF151232) else Color.White
                                drawCircle(
                                    color = coreTint.copy(alpha = if (isDark) 0.30f else 0.34f),
                                    radius = w * 0.12f,
                                    center = coreCenter,
                                    style = ringStroke
                                )
                                drawCircle(
                                    color = coreTint,
                                    radius = w * 0.062f,
                                    center = coreCenter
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

/**
 * 原创「巅峰榜单领奖台 (Breeze All Charts)」纯 UI 矢量图标：
 * - 三柱阶梯实心圆角柱状领奖台（左次高、中巅峰双色渐变、右低阶），配合顶峰柔光点，
 *   替代发现页「全部榜单」文字链，语义一眼可辨且无视觉文字噪音。
 */
@Composable
fun BreezeAllChartsIcon(
    modifier: Modifier = Modifier,
    tint: Color? = null
) {
    val isDark = LocalIsDarkTheme.current
    val peakTop = tint ?: if (isDark) Color(0xFFFF88A4) else ConceptCoralAccent
    val peakBottom = tint ?: if (isDark) Color(0xFF66B3FF) else ConceptPrimary
    val sideBase = tint ?: if (isDark) Color(0xFFD6E3F8) else Color(0xFF334766)

    Box(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val barW = w * 0.21f
            val barRadius = CornerRadius(barW * 0.48f, barW * 0.48f)
            val bottom = h * 0.86f
            val leftTop = h * 0.46f
            val midTop = h * 0.24f
            val rightTop = h * 0.58f
            val peakBrush = Brush.verticalGradient(
                colors = listOf(peakTop, peakBottom),
                startY = midTop,
                endY = bottom
            )
            onDrawBehind {
                // 左侧第二名柱
                drawRoundRect(
                    color = sideBase.copy(alpha = if (isDark) 0.68f else 0.62f),
                    topLeft = Offset(w * 0.12f, leftTop),
                    size = Size(barW, bottom - leftTop),
                    cornerRadius = barRadius
                )
                // 中央第一名巅峰柱（双色渐变）
                drawRoundRect(
                    brush = peakBrush,
                    topLeft = Offset(w * 0.395f, midTop),
                    size = Size(barW, bottom - midTop),
                    cornerRadius = barRadius
                )
                // 顶峰星点（呼应「巅峰排行榜」意象）
                drawCircle(
                    color = peakTop,
                    radius = w * 0.058f,
                    center = Offset(w * 0.50f, h * 0.115f)
                )
                // 右侧第三名柱
                drawRoundRect(
                    color = sideBase.copy(alpha = if (isDark) 0.42f else 0.38f),
                    topLeft = Offset(w * 0.67f, rightTop),
                    size = Size(barW, bottom - rightTop),
                    cornerRadius = barRadius
                )
            }
        }
    )
}

/**
 * 发现页「巅峰排行榜」模块右侧的无边框纯 UI 全部榜单入口按钮（彻底替代文字表达）
 */
@Composable
fun AllChartsEntryIconButton(
    onClick: () -> Unit,
    containerSize: Dp = 34.dp,
    iconSize: Dp = 18.dp,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = conceptFloatingCardColor(),
        shadowElevation = 0.dp,
        modifier = modifier
            .size(containerSize)
            .semantics {
                contentDescription = "全部榜单"
                role = Role.Button
            }
            .softCardClickable(shape = CircleShape, onClick = onClick)
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            BreezeAllChartsIcon(
                modifier = Modifier.size(iconSize)
            )
        }
    }
}
