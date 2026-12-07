package com.concept.music.ui.car

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.service.CarCabinAcousticMode
import com.concept.music.service.CarSessionManager
import com.concept.music.ui.theme.CarRenderCapabilities
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.rememberIsLifecycleStarted
import com.concept.music.ui.theme.softCardClickable
import kotlin.math.abs
import kotlin.math.sin

/**
 * 64-bit 车机座舱声学可视化卡片（俯视「车厢皇帝位」声场光环 + 智能导航语音闪避快捷调节）：
 * - 严格践行车机极简安全原则：只呈现 4 大车载声学模式与 3 档导航闪避，彻底剥离 26 款手机蝰蛇与 10 段工程滑杆；
 * - 车厢轮廓与四座几何通过 `drawWithCache` 缓存，ECO 省电档自动静态化零帧循环唤醒。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CarCabinAcousticOverlayCard(
    renderCaps: CarRenderCapabilities,
    accentColor: Color,
    onDismiss: () -> Unit
) {
    val carState by CarSessionManager.state.collectAsState()
    val isStarted = rememberIsLifecycleStarted()
    val animateWaves = isStarted && renderCaps.enableAnimatedBackground

    val wavePhaseState = if (animateWaves) {
        val infinite = rememberInfiniteTransition(label = "carCabinWave")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "carCabinWavePhase"
        )
    } else {
        remember { androidx.compose.runtime.mutableFloatStateOf(0.35f) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB8040812))
            .softCardClickable(shape = RoundedCornerShape(0.dp), clip = false, pressScale = 1f, onClick = onDismiss)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(30.dp),
            color = Color(0xF50B1322),
            contentColor = Color.White,
            modifier = Modifier
                .widthIn(max = 860.dp)
                .fillMaxWidth(0.94f)
                .heightIn(max = 580.dp)
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(30.dp))
                .softCardClickable(shape = RoundedCornerShape(30.dp), clip = false, pressScale = 1f, onClick = {})
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val isNarrowSplit = maxWidth < 540.dp
                val hPad = if (isNarrowSplit) 16.dp else 24.dp
                val vPad = if (isNarrowSplit) 16.dp else 20.dp

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = hPad, vertical = vPad),
                    verticalArrangement = Arrangement.spacedBy(if (isNarrowSplit) 14.dp else 16.dp)
                ) {
                    // 顶栏
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (isNarrowSplit) 38.dp else 44.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(ConceptCyanAccent.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.GraphicEq,
                                    contentDescription = null,
                                    tint = ConceptCyanAccent,
                                    modifier = Modifier.size(if (isNarrowSplit) 21.dp else 24.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "64-bit 座舱声学矩阵",
                                    fontSize = if (isNarrowSplit) 17.5.sp else 20.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "实时母带 DSP · 当前：${carState.cabinAcousticMode.label}",
                                    fontSize = 12.5.sp,
                                    color = ConceptCyanAccent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Surface(
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.10f),
                            modifier = Modifier
                                .size(if (isNarrowSplit) 40.dp else 46.dp)
                                .softCardClickable(shape = CircleShape, onClick = onDismiss)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "关闭",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    // 中央主体：宽屏左画布右盲操卡；窄分屏（< 540.dp）自动切换上下纵向布局防挤压
                    if (isNarrowSplit) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CarCabinAcousticCanvasPanel(
                                mode = carState.cabinAcousticMode,
                                accentColor = accentColor,
                                wavePhaseProvider = { wavePhaseState.value },
                                innerPaddingDp = 12.dp,
                                modifier = Modifier
                                    .width(184.dp)
                                    .height(192.dp)
                            )
                            CarCabinAcousticModeCardsColumn(
                                activeMode = carState.cabinAcousticMode,
                                isCompact = true,
                                onSelectMode = { CarSessionManager.setCabinAcousticMode(it) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CarCabinAcousticCanvasPanel(
                                mode = carState.cabinAcousticMode,
                                accentColor = accentColor,
                                wavePhaseProvider = { wavePhaseState.value },
                                innerPaddingDp = 16.dp,
                                modifier = Modifier
                                    .width(230.dp)
                                    .height(270.dp)
                            )
                            CarCabinAcousticModeCardsColumn(
                                activeMode = carState.cabinAcousticMode,
                                isCompact = false,
                                onSelectMode = { CarSessionManager.setCabinAcousticMode(it) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    // 底部：智能导航语音平滑闪避快捷条
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = Color.White.copy(alpha = 0.06f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = if (isNarrowSplit) 14.dp else 18.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Navigation,
                                        contentDescription = null,
                                        tint = ConceptMintAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = "智能导航语音平滑闪避",
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "180ms 渐隐 · 350ms 防抽搐保持 · 650ms 渐显恢复",
                                            fontSize = 12.sp,
                                            color = Color.White.copy(alpha = 0.62f)
                                        )
                                    }
                                }
                                Switch(
                                    checked = carState.smartNavDuckingEnabled,
                                    onCheckedChange = { CarSessionManager.setSmartNavDuckingEnabled(it) },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = ConceptMintAccent
                                    )
                                )
                            }

                            if (carState.smartNavDuckingEnabled) {
                                val gainOptions = listOf("轻柔 20%" to 0.20f, "均衡 28%" to 0.28f, "饱满 40%" to 0.40f)
                                if (isNarrowSplit) {
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        gainOptions.forEach { (label, gain) ->
                                            val active = abs(carState.navDuckingTargetGain - gain) < 0.025f
                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = if (active) ConceptMintAccent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.07f),
                                                modifier = Modifier.softCardClickable(
                                                    shape = RoundedCornerShape(14.dp),
                                                    onClick = { CarSessionManager.setNavDuckingTargetGain(gain) }
                                                )
                                            ) {
                                                Box(
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = label,
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (active) ConceptMintAccent else Color.White.copy(alpha = 0.80f),
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = if (carState.navSpectralDuckingEnabled) {
                                                ConceptCyanAccent.copy(alpha = 0.22f)
                                            } else {
                                                Color.White.copy(alpha = 0.07f)
                                            },
                                            modifier = Modifier.softCardClickable(
                                                shape = RoundedCornerShape(14.dp),
                                                onClick = {
                                                    CarSessionManager.setNavSpectralDuckingEnabled(!carState.navSpectralDuckingEnabled)
                                                }
                                            )
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = "1.85kHz 人声避让",
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (carState.navSpectralDuckingEnabled) ConceptCyanAccent else Color.White.copy(alpha = 0.65f),
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        gainOptions.forEach { (label, gain) ->
                                            val active = abs(carState.navDuckingTargetGain - gain) < 0.025f
                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = if (active) ConceptMintAccent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.07f),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .softCardClickable(
                                                        shape = RoundedCornerShape(14.dp),
                                                        onClick = { CarSessionManager.setNavDuckingTargetGain(gain) }
                                                    )
                                            ) {
                                                Box(
                                                    modifier = Modifier.padding(vertical = 10.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = label,
                                                        fontSize = 13.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (active) ConceptMintAccent else Color.White.copy(alpha = 0.80f),
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = if (carState.navSpectralDuckingEnabled) {
                                                ConceptCyanAccent.copy(alpha = 0.22f)
                                            } else {
                                                Color.White.copy(alpha = 0.07f)
                                            },
                                            modifier = Modifier
                                                .softCardClickable(
                                                    shape = RoundedCornerShape(14.dp),
                                                    onClick = {
                                                        CarSessionManager.setNavSpectralDuckingEnabled(!carState.navSpectralDuckingEnabled)
                                                    }
                                                )
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = "1.85kHz 人声避让",
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (carState.navSpectralDuckingEnabled) ConceptCyanAccent else Color.White.copy(alpha = 0.65f),
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CarCabinAcousticCanvasPanel(
    mode: CarCabinAcousticMode,
    accentColor: Color,
    wavePhaseProvider: () -> Float,
    innerPaddingDp: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.radialGradient(
                    listOf(
                        accentColor.copy(alpha = 0.16f),
                        Color(0xFF070C17)
                    )
                )
            )
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(24.dp)),
        contentAlignment = Alignment.Center
    ) {
        CabinTopDownAcousticCanvas(
            mode = mode,
            wavePhaseProvider = wavePhaseProvider,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPaddingDp)
        )
    }
}

@Composable
private fun CarCabinAcousticModeCardsColumn(
    activeMode: CarCabinAcousticMode,
    isCompact: Boolean,
    onSelectMode: (CarCabinAcousticMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        CarCabinAcousticMode.entries.forEach { mode ->
            val selected = activeMode == mode
            val highlight = when (mode) {
                CarCabinAcousticMode.DRIVER_SWEET_SPOT -> ConceptCyanAccent
                CarCabinAcousticMode.FULL_CABIN_SURROUND -> ConceptMintAccent
                CarCabinAcousticMode.CAR_SUBWOOFER -> ConceptCoralAccent
                CarCabinAcousticMode.DIRECT_BYPASS -> ConceptPrimary
            }
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (selected) highlight.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = if (selected) 1.5.dp else 1.dp,
                        color = if (selected) highlight.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.07f),
                        shape = RoundedCornerShape(18.dp)
                    )
                    .softCardClickable(
                        shape = RoundedCornerShape(18.dp),
                        onClick = { onSelectMode(mode) }
                    )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (selected) highlight else Color.White.copy(alpha = 0.25f))
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = mode.label,
                            fontSize = if (isCompact) 15.sp else 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (selected) highlight else Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = mode.subtitle,
                            fontSize = 12.sp,
                            color = Color.White.copy(alpha = 0.68f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CabinTopDownAcousticCanvas(
    mode: CarCabinAcousticMode,
    wavePhaseProvider: () -> Float,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val bodyLeft = w * 0.16f
            val bodyRight = w * 0.84f
            val bodyTop = h * 0.06f
            val bodyBottom = h * 0.94f
            val bodyW = bodyRight - bodyLeft
            val bodyH = bodyBottom - bodyTop

            val windshieldPath = Path().apply {
                moveTo(bodyLeft + bodyW * 0.14f, bodyTop + bodyH * 0.24f)
                quadraticBezierTo(w * 0.50f, bodyTop + bodyH * 0.14f, bodyRight - bodyW * 0.14f, bodyTop + bodyH * 0.24f)
            }
            val rearGlassPath = Path().apply {
                moveTo(bodyLeft + bodyW * 0.18f, bodyBottom - bodyH * 0.18f)
                quadraticBezierTo(w * 0.50f, bodyBottom - bodyH * 0.12f, bodyRight - bodyW * 0.18f, bodyBottom - bodyH * 0.18f)
            }

            val seatW = bodyW * 0.26f
            val seatH = bodyH * 0.17f
            val frontY = bodyTop + bodyH * 0.34f
            val rearY = bodyTop + bodyH * 0.60f
            val leftSeatX = bodyLeft + bodyW * 0.15f
            val rightSeatX = bodyRight - bodyW * 0.15f - seatW

            val driverCenter = Offset(leftSeatX + seatW * 0.5f, frontY + seatH * 0.5f)
            val cabinCenter = Offset(w * 0.5f, bodyTop + bodyH * 0.52f)
            val trunkCenter = Offset(w * 0.5f, bodyBottom - bodyH * 0.12f)

            // 预缓存不变的几何与画笔，onDrawBehind 120Hz 绘制阶段 0 对象分配
            val bodyTopLeft = Offset(bodyLeft, bodyTop)
            val bodySize = Size(bodyW, bodyH)
            val bodyCorner = CornerRadius(bodyW * 0.32f, bodyW * 0.32f)
            val seatSize = Size(seatW, seatH)
            val seatCorner = CornerRadius(8.dp.toPx(), 8.dp.toPx())
            val seatPositions = arrayOf(
                Offset(leftSeatX, frontY),
                Offset(rightSeatX, frontY),
                Offset(leftSeatX, rearY),
                Offset(rightSeatX, rearY)
            )
            val bodyStroke = Stroke(width = 1.6.dp.toPx())
            val windshieldStroke = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
            val rearGlassStroke = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round)
            val seatStroke = Stroke(width = 1.1.dp.toPx())
            val waveStroke = Stroke(width = 2.dp.toPx())
            val subWaveStroke = Stroke(width = 2.6.dp.toPx())
            val driverArcStroke = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
            val bypassStroke = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
            val dotRadiusPx = 5.dp.toPx()
            val leftDoorCenter = Offset(bodyLeft + 6.dp.toPx(), frontY + seatH * 0.5f)
            val rightDoorCenter = Offset(bodyRight - 6.dp.toPx(), frontY + seatH * 0.5f)
            val bypassStartX = bodyLeft + 14.dp.toPx()
            val bypassEndX = bodyRight - 14.dp.toPx()
            val bypassAmpPx = 10.dp.toPx()
            val reusableWavePath = Path()

            onDrawBehind {
                val wavePhase = wavePhaseProvider()
                // 车身外轮廓
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.05f),
                    topLeft = bodyTopLeft,
                    size = bodySize,
                    cornerRadius = bodyCorner
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.24f),
                    topLeft = bodyTopLeft,
                    size = bodySize,
                    cornerRadius = bodyCorner,
                    style = bodyStroke
                )
                // 前后风挡弧线
                drawPath(
                    path = windshieldPath,
                    color = Color.White.copy(alpha = 0.22f),
                    style = windshieldStroke
                )
                drawPath(
                    path = rearGlassPath,
                    color = Color.White.copy(alpha = 0.15f),
                    style = rearGlassStroke
                )

                // 四张座椅轮廓
                for (seatIdx in seatPositions.indices) {
                    val topLeft = seatPositions[seatIdx]
                    val isDriver = seatIdx == 0
                    val seatHighlight = when {
                        mode == CarCabinAcousticMode.DRIVER_SWEET_SPOT && isDriver -> ConceptCyanAccent
                        mode == CarCabinAcousticMode.FULL_CABIN_SURROUND -> ConceptMintAccent
                        mode == CarCabinAcousticMode.CAR_SUBWOOFER -> ConceptCoralAccent
                        else -> Color.White.copy(alpha = 0.45f)
                    }
                    drawRoundRect(
                        color = seatHighlight.copy(alpha = if (isDriver || mode == CarCabinAcousticMode.FULL_CABIN_SURROUND) 0.24f else 0.08f),
                        topLeft = topLeft,
                        size = seatSize,
                        cornerRadius = seatCorner
                    )
                    drawRoundRect(
                        color = seatHighlight.copy(alpha = 0.55f),
                        topLeft = topLeft,
                        size = seatSize,
                        cornerRadius = seatCorner,
                        style = seatStroke
                    )
                }

                // 动态声场波纹
                when (mode) {
                    CarCabinAcousticMode.DRIVER_SWEET_SPOT -> {
                        for (i in 0 until 3) {
                            val p = (wavePhase + i / 3f) % 1f
                            val r = bodyW * (0.14f + p * 0.48f)
                            val a = (1f - p).coerceIn(0f, 1f) * 0.65f
                            drawCircle(
                                color = ConceptCyanAccent.copy(alpha = a),
                                radius = r,
                                center = driverCenter,
                                style = waveStroke
                            )
                        }
                        // 仪表台声像抬升光弧
                        drawPath(
                            path = windshieldPath,
                            color = ConceptCyanAccent.copy(alpha = 0.72f),
                            style = driverArcStroke
                        )
                        drawCircle(
                            color = ConceptCyanAccent,
                            radius = dotRadiusPx,
                            center = driverCenter
                        )
                    }
                    CarCabinAcousticMode.FULL_CABIN_SURROUND -> {
                        for (i in 0 until 3) {
                            val p = (wavePhase + i / 3f) % 1f
                            val r = bodyW * (0.18f + p * 0.62f)
                            val a = (1f - p).coerceIn(0f, 1f) * 0.62f
                            drawCircle(
                                color = ConceptMintAccent.copy(alpha = a),
                                radius = r,
                                center = cabinCenter,
                                style = waveStroke
                            )
                        }
                        drawCircle(
                            color = ConceptMintAccent,
                            radius = dotRadiusPx,
                            center = cabinCenter
                        )
                    }
                    CarCabinAcousticMode.CAR_SUBWOOFER -> {
                        for (i in 0 until 3) {
                            val p = (wavePhase + i / 3f) % 1f
                            val r = bodyW * (0.16f + p * 0.60f)
                            val a = (1f - p).coerceIn(0f, 1f) * 0.68f
                            drawCircle(
                                color = ConceptCoralAccent.copy(alpha = a),
                                radius = r,
                                center = trunkCenter,
                                style = subWaveStroke
                            )
                        }
                        // 左右车门低频共鸣光点
                        drawCircle(ConceptCoralAccent.copy(alpha = 0.75f), dotRadiusPx, leftDoorCenter)
                        drawCircle(ConceptCoralAccent.copy(alpha = 0.75f), dotRadiusPx, rightDoorCenter)
                    }
                    CarCabinAcousticMode.DIRECT_BYPASS -> {
                        val y = cabinCenter.y
                        reusableWavePath.reset()
                        val steps = 28
                        for (i in 0..steps) {
                            val t = i / steps.toFloat()
                            val x = bypassStartX + (bypassEndX - bypassStartX) * t
                            val amp = bypassAmpPx * sin((t * 3f + wavePhase * 2f) * Math.PI).toFloat()
                            if (i == 0) reusableWavePath.moveTo(x, y + amp) else reusableWavePath.lineTo(x, y + amp)
                        }
                        drawPath(
                            path = reusableWavePath,
                            color = ConceptPrimary.copy(alpha = 0.85f),
                            style = bypassStroke
                        )
                    }
                }
            }
        }
    )
}
