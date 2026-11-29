package com.concept.music.ui.components

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.Song
import com.concept.music.service.DesktopLyricColorScheme
import com.concept.music.service.DesktopLyricRenderRow
import com.concept.music.service.SystemLyricBridge
import com.concept.music.service.resolveDesktopLyricLayoutPlan
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.rememberIsLifecycleStarted
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.PlayMode
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 顶部 7 键无边框、圆润饱满矢量控制栏：
 * 左上角：[锁定, 播放顺序] | 正中：[上一首, 暂停/播放, 下一首] | 右上角：[设置, X]
 */
@Composable
internal fun DesktopPlumpTopControlBar(
    isPlaying: Boolean,
    playMode: PlayMode,
    isSettingsOpen: Boolean,
    accentColor: Color,
    onLockClick: () -> Unit,
    onCyclePlayModeClick: () -> Unit,
    onPreviousClick: () -> Unit,
    onTogglePlayClick: () -> Unit,
    onNextClick: () -> Unit,
    onToggleSettingsClick: () -> Unit,
    onCloseClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp)
    ) {
        // 左上角组：锁定、播放顺序
        Row(
            modifier = Modifier.align(Alignment.CenterStart),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .softClickable(pressScale = 0.84f, onClick = onLockClick),
                contentAlignment = Alignment.Center
            ) {
                PlumpDesktopLockCanvasIcon(
                    color = VipGold,
                    modifier = Modifier.size(19.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .softClickable(pressScale = 0.84f, onClick = onCyclePlayModeClick),
                contentAlignment = Alignment.Center
            ) {
                PlumpDesktopPlayModeCanvasIcon(
                    playMode = playMode,
                    color = if (playMode == PlayMode.REPEAT_ALL) Color.White.copy(alpha = 0.94f) else accentColor,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // 正中央组：上一首、暂停/播放、下一首
        Row(
            modifier = Modifier.align(Alignment.Center),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .softClickable(pressScale = 0.84f, onClick = onPreviousClick),
                contentAlignment = Alignment.Center
            ) {
                PlumpDesktopSkipCanvasIcon(
                    isNext = false,
                    color = Color.White.copy(alpha = 0.95f),
                    modifier = Modifier.size(20.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(40.dp)
                    .softClickable(pressScale = 0.84f, onClick = onTogglePlayClick),
                contentAlignment = Alignment.Center
            ) {
                PlumpDesktopPlayPauseCanvasIcon(
                    isPlaying = isPlaying,
                    color = accentColor,
                    modifier = Modifier.size(24.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .softClickable(pressScale = 0.84f, onClick = onNextClick),
                contentAlignment = Alignment.Center
            ) {
                PlumpDesktopSkipCanvasIcon(
                    isNext = true,
                    color = Color.White.copy(alpha = 0.95f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // 右上角组：设置、关闭 (X)
        Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .softClickable(pressScale = 0.84f, onClick = onToggleSettingsClick),
                contentAlignment = Alignment.Center
            ) {
                PlumpDesktopSettingsCanvasIcon(
                    color = if (isSettingsOpen) accentColor else Color.White.copy(alpha = 0.94f),
                    knobColor = accentColor,
                    modifier = Modifier.size(20.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .softClickable(pressScale = 0.84f, onClick = onCloseClick),
                contentAlignment = Alignment.Center
            ) {
                PlumpDesktopCloseCanvasIcon(
                    color = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.size(17.dp)
                )
            }
        }
    }
}

@Composable
private fun PlumpDesktopLockCanvasIcon(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 2.2.dp.toPx()
        drawArc(
            color = color,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.28f, h * 0.10f),
            size = Size(w * 0.44f, h * 0.50f),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.16f, h * 0.44f),
            size = Size(w * 0.68f, h * 0.48f),
            cornerRadius = CornerRadius(w * 0.18f, w * 0.18f)
        )
    }
}

@Composable
private fun PlumpDesktopPlayModeCanvasIcon(
    playMode: PlayMode,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 2.2.dp.toPx()
        when (playMode) {
            PlayMode.REPEAT_ALL, PlayMode.REPEAT_ONE -> {
                val pad = w * 0.14f
                val arcSize = Size(w - pad * 2f, h - pad * 2f)
                drawArc(
                    color = color,
                    startAngle = -155f,
                    sweepAngle = 130f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                drawArc(
                    color = color,
                    startAngle = 25f,
                    sweepAngle = 130f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                val topTip = Offset(w * 0.78f, h * 0.26f)
                drawLine(color, topTip, Offset(topTip.x - 3.6.dp.toPx(), topTip.y - 0.8.dp.toPx()), stroke, StrokeCap.Round)
                drawLine(color, topTip, Offset(topTip.x - 0.8.dp.toPx(), topTip.y + 3.6.dp.toPx()), stroke, StrokeCap.Round)

                val botTip = Offset(w * 0.22f, h * 0.74f)
                drawLine(color, botTip, Offset(botTip.x + 3.6.dp.toPx(), botTip.y + 0.8.dp.toPx()), stroke, StrokeCap.Round)
                drawLine(color, botTip, Offset(botTip.x + 0.8.dp.toPx(), botTip.y - 3.6.dp.toPx()), stroke, StrokeCap.Round)

                if (playMode == PlayMode.REPEAT_ONE) {
                    drawLine(color, Offset(w * 0.50f, h * 0.34f), Offset(w * 0.50f, h * 0.66f), stroke, StrokeCap.Round)
                }
            }
            PlayMode.SHUFFLE -> {
                val p1 = Path().apply {
                    moveTo(w * 0.15f, h * 0.30f)
                    cubicTo(w * 0.45f, h * 0.30f, w * 0.55f, h * 0.70f, w * 0.85f, h * 0.70f)
                }
                val p2 = Path().apply {
                    moveTo(w * 0.15f, h * 0.70f)
                    cubicTo(w * 0.45f, h * 0.70f, w * 0.55f, h * 0.30f, w * 0.85f, h * 0.30f)
                }
                drawPath(p1, color, style = Stroke(width = stroke, cap = StrokeCap.Round))
                drawPath(p2, color, style = Stroke(width = stroke, cap = StrokeCap.Round))
                val tipTop = Offset(w * 0.86f, h * 0.30f)
                drawLine(color, tipTop, Offset(tipTop.x - 3.2.dp.toPx(), tipTop.y - 2.6.dp.toPx()), stroke, StrokeCap.Round)
                drawLine(color, tipTop, Offset(tipTop.x - 3.2.dp.toPx(), tipTop.y + 2.6.dp.toPx()), stroke, StrokeCap.Round)
                val tipBot = Offset(w * 0.86f, h * 0.70f)
                drawLine(color, tipBot, Offset(tipBot.x - 3.2.dp.toPx(), tipBot.y - 2.6.dp.toPx()), stroke, StrokeCap.Round)
                drawLine(color, tipBot, Offset(tipBot.x - 3.2.dp.toPx(), tipBot.y + 2.6.dp.toPx()), stroke, StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun PlumpDesktopSkipCanvasIcon(
    isNext: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val barW = w * 0.16f
        val barH = h * 0.66f
        val barTop = (h - barH) / 2f
        val strokeJoin = 2.6.dp.toPx()

        if (isNext) {
            val tri = Path().apply {
                moveTo(w * 0.18f, h * 0.20f)
                lineTo(w * 0.68f, h * 0.50f)
                lineTo(w * 0.18f, h * 0.80f)
                close()
            }
            drawPath(tri, color)
            drawPath(tri, color, style = Stroke(width = strokeJoin, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.72f, barTop),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        } else {
            val tri = Path().apply {
                moveTo(w * 0.82f, h * 0.20f)
                lineTo(w * 0.32f, h * 0.50f)
                lineTo(w * 0.82f, h * 0.80f)
                close()
            }
            drawPath(tri, color)
            drawPath(tri, color, style = Stroke(width = strokeJoin, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.12f, barTop),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

@Composable
private fun PlumpDesktopPlayPauseCanvasIcon(
    isPlaying: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (isPlaying) {
            val barW = w * 0.24f
            val barH = h * 0.72f
            val top = (h - barH) / 2f
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.18f, top),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.58f, top),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        } else {
            val strokeJoin = 3.2.dp.toPx()
            val tri = Path().apply {
                moveTo(w * 0.24f, h * 0.16f)
                lineTo(w * 0.84f, h * 0.50f)
                lineTo(w * 0.24f, h * 0.84f)
                close()
            }
            drawPath(tri, color)
            drawPath(tri, color, style = Stroke(width = strokeJoin, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
private fun PlumpDesktopSettingsCanvasIcon(
    color: Color,
    knobColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 2.2.dp.toPx()
        drawLine(color, Offset(w * 0.14f, h * 0.32f), Offset(w * 0.86f, h * 0.32f), stroke, StrokeCap.Round)
        drawCircle(knobColor, radius = 3.2.dp.toPx(), center = Offset(w * 0.64f, h * 0.32f))

        drawLine(color, Offset(w * 0.14f, h * 0.68f), Offset(w * 0.86f, h * 0.68f), stroke, StrokeCap.Round)
        drawCircle(color, radius = 3.2.dp.toPx(), center = Offset(w * 0.36f, h * 0.68f))
    }
}

@Composable
private fun PlumpDesktopCloseCanvasIcon(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 2.4.dp.toPx()
        drawLine(color, Offset(w * 0.18f, h * 0.18f), Offset(w * 0.82f, h * 0.82f), stroke, StrokeCap.Round)
        drawLine(color, Offset(w * 0.82f, h * 0.18f), Offset(w * 0.18f, h * 0.82f), stroke, StrokeCap.Round)
    }
}

/**
 * 底部平滑延伸的设置面板（仅包含「歌词颜色」与「歌词字号」两项）
 */
@Composable
internal fun DesktopExpandableSettingsSection(
    selectedScheme: DesktopLyricColorScheme,
    dynamicCoverPrimaryHex: Long,
    dynamicCoverSecondaryHex: Long,
    fontSizeSp: Float,
    accentColor: Color,
    onSelectScheme: (DesktopLyricColorScheme) -> Unit,
    onChangeFontSize: (Float) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.SpaceEvenly
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.6.dp)
                .background(Color.White.copy(alpha = 0.12f))
        )

        // 1. 歌词颜色
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "颜色",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                DesktopLyricColorScheme.entries.forEach { scheme ->
                    val selected = scheme == selectedScheme
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .softClickable(pressScale = 0.85f) { onSelectScheme(scheme) },
                        contentAlignment = Alignment.Center
                    ) {
                        if (selected) {
                            Box(
                                modifier = Modifier
                                    .size(25.dp)
                                    .clip(CircleShape)
                                    .border(1.8.dp, Color.White, CircleShape)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(19.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        if (scheme == DesktopLyricColorScheme.DYNAMIC_COVER) {
                                            listOf(Color(dynamicCoverPrimaryHex), Color(dynamicCoverSecondaryHex))
                                        } else {
                                            listOf(Color(scheme.playedStartHex), Color(scheme.playedEndHex))
                                        }
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(Color.White)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. 歌词字号
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "字号",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.width(14.dp))
            Text(
                text = "A-",
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier
                    .softClickable(pressScale = 0.85f) {
                        onChangeFontSize((fontSizeSp - 1f).coerceIn(15f, 26f))
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
            Slider(
                value = fontSizeSp.coerceIn(15f, 26f),
                onValueChange = { raw ->
                    val stepped = (raw * 2f).roundToInt() / 2f
                    onChangeFontSize(stepped)
                },
                valueRange = 15f..26f,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = accentColor,
                    inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(26.dp)
            )
            Text(
                text = "${fontSizeSp.roundToInt()}sp",
                color = accentColor,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
            Text(
                text = "A+",
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier
                    .softClickable(pressScale = 0.85f) {
                        onChangeFontSize((fontSizeSp + 1f).coerceIn(15f, 26f))
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}
