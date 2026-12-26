package com.concept.music.ui.components

import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.AudioEffectState
import com.concept.music.service.ReverbMode
import com.concept.music.ui.theme.*
import java.util.Locale
import kotlin.math.abs

/**
 * 极简清晰版「声场调音」(`AcousticFieldTuningTab`)：
 * - 去掉冗长说明横幅与逐项营销提示，核心听感滑杆一屏直达、即拖即听；
 * - 发烧友级底层声学参数完整保留在默认收起的「进阶声学参数」折叠卡中，互不干扰。
 */
@Composable
internal fun AcousticFieldTuningTab(
    state: AudioEffectState
) {
    val context = LocalContext.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val cardBg = conceptFloatingCardColor()
    val elevatedBg = conceptElevatedSurfaceColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    val toneWarmthBalance = remember(state.analogWarmthStrength, state.trebleAirStrength) {
        AudioEffectManager.computeToneWarmthBalance(state)
    }

    val chevronRotationState = animateFloatAsState(
        targetValue = if (advancedExpanded) 180f else 0f,
        animationSpec = if (reducedMotion) {
            tween(durationMillis = 100)
        } else {
            ConceptMotion.expressiveSpring(
                visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
            )
        },
        label = "acousticAdvChevron"
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. 核心听感微调（恢复原版分色图标头，各滑杆色彩与顶部四维声学条一一呼应）
        item(key = "acoustic_core_controls") {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = cardBg,
                contentColor = primaryText,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ConceptPrimary.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = null,
                                    tint = ConceptPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "核心听感微调",
                                    color = primaryText,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "与顶部四维声学条实时联动 · 拖动即刻生效",
                                    color = subText,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Surface(
                            shape = CircleShape,
                            color = if (state.isSoundFieldModified) ConceptPrimary.copy(alpha = 0.14f) else elevatedBg,
                            modifier = Modifier.softCardClickable(shape = CircleShape) {
                                AudioEffectManager.resetSoundFieldToCurrentBaseline()
                                Toast.makeText(context, "已重置声场参数", Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Text(
                                text = "重置",
                                fontSize = 11.5.sp,
                                color = if (state.isSoundFieldModified) ConceptPrimary else subText,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    if (state.isOfficialIrsActive) {
                        ParameterSliderItem(
                            title = "官方音效浓度",
                            valueText = "${state.irsWetMix / 10}%",
                            value = state.irsWetMix.toFloat(),
                            valueRange = 0f..1000f,
                            enabled = true,
                            accentColor = VipGold,
                            onValueChange = { AudioEffectManager.setIrsWetMix(it.toInt()) }
                        )
                    }

                    ParameterSliderItem(
                        title = "低音增强",
                        valueText = "${state.bassBoostStrength / 10}%",
                        value = state.bassBoostStrength.toFloat(),
                        valueRange = 0f..1000f,
                        enabled = true,
                        accentColor = ConceptCoralAccent,
                        onValueChange = { AudioEffectManager.setBassBoostStrength(it.toInt()) }
                    )

                    ParameterSliderItem(
                        title = "空间环绕",
                        valueText = "${state.virtualizerStrength / 10}%",
                        value = state.virtualizerStrength.toFloat(),
                        valueRange = 0f..1000f,
                        enabled = true,
                        accentColor = ConceptCyanAccent,
                        onValueChange = { AudioEffectManager.setVirtualizerStrength(it.toInt()) }
                    )

                    ParameterSliderItem(
                        title = "人声清晰",
                        valueText = "${state.vocalClarityStrength / 10}%",
                        value = state.vocalClarityStrength.toFloat(),
                        valueRange = 0f..1000f,
                        enabled = true,
                        accentColor = ConceptPrimary,
                        onValueChange = { AudioEffectManager.setVocalClarityStrength(it.toInt()) }
                    )

                    val toneLabel = when {
                        abs(toneWarmthBalance) <= 6 -> "均衡"
                        toneWarmthBalance < 0 -> "清亮 ${abs(toneWarmthBalance)}%"
                        else -> "温润 +${toneWarmthBalance}%"
                    }
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ParameterSliderItem(
                            title = "音色冷暖",
                            valueText = toneLabel,
                            value = toneWarmthBalance.toFloat(),
                            valueRange = -100f..100f,
                            enabled = true,
                            accentColor = ConceptAmberAccent,
                            onValueChange = { AudioEffectManager.setToneWarmthBalance(it.toInt()) }
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("清亮", fontSize = 10.5.sp, color = subText)
                            Text("均衡", fontSize = 10.5.sp, color = subText)
                            Text("温润", fontSize = 10.5.sp, color = subText)
                        }
                    }
                }
            }
        }

        // 2. 空间声学混响（恢复原版青蓝图标头质感）
        item(key = "acoustic_reverb") {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = cardBg,
                contentColor = primaryText,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ConceptCyanAccent.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Stadium,
                                    contentDescription = null,
                                    tint = ConceptCyanAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "空间声学混响",
                                    color = primaryText,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 15.sp,
                                    maxLines = 1
                                )
                                Text(
                                    text = "独立声学厅堂矩阵 · 洁净防人声浑浊",
                                    color = subText,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (state.reverbMode == ReverbMode.NONE) elevatedBg else ConceptCyanAccent.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = state.reverbMode.label,
                                color = if (state.reverbMode == ReverbMode.NONE) subText else ConceptCyanAccent,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.5.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(ReverbMode.entries, key = { it.name }) { mode ->
                            val isSelected = state.reverbMode == mode
                            val selInk = resolveContrastInkOnAccent(ConceptCyanAccent)
                            Surface(
                                color = if (isSelected) ConceptCyanAccent else elevatedBg,
                                contentColor = if (isSelected) selInk else subText,
                                shape = CircleShape,
                                modifier = Modifier.softCardClickable(
                                    enabled = true,
                                    shape = CircleShape,
                                    onClick = { AudioEffectManager.setReverbMode(mode) }
                                )
                            ) {
                                Text(
                                    text = mode.label,
                                    color = if (isSelected) selInk else subText,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium,
                                    softWrap = false,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.5.dp)
                                )
                            }
                        }
                    }

                    SmoothCollapsibleSectionContainer(expanded = state.reverbMode != ReverbMode.NONE) {
                        Column(modifier = Modifier.padding(top = 2.dp)) {
                            ParameterSliderItem(
                                title = "混响浓度",
                                valueText = "${state.reverbWetMix / 10}%",
                                value = state.reverbWetMix.toFloat(),
                                valueRange = 0f..1000f,
                                enabled = true,
                                accentColor = ConceptCyanAccent,
                                onValueChange = { AudioEffectManager.setReverbWetMix(it.toInt()) }
                            )
                        }
                    }
                }
            }
        }

        // 3. 进阶声学参数（默认收起，配原版流派图标头与对应分色滑杆）
        item(key = "acoustic_professional_advanced") {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = cardBg,
                contentColor = primaryText,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .softRowClickable { advancedExpanded = !advancedExpanded }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(VipGold.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = VipGold,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "进阶声学参数",
                                    color = primaryText,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = "低频分频 / 瞬态 / 双耳纵深 / 胆机与响度",
                                    color = subText,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (advancedExpanded) "收起" else "展开",
                                color = subText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Icon(
                                imageVector = Icons.Rounded.ExpandMore,
                                contentDescription = if (advancedExpanded) "收起进阶参数" else "展开进阶参数",
                                tint = subText,
                                modifier = Modifier
                                    .size(20.dp)
                                    .graphicsLayer { rotationZ = chevronRotationState.value }
                            )
                        }
                    }

                    SmoothCollapsibleSectionContainer(expanded = advancedExpanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HorizontalDivider(color = primaryText.copy(alpha = 0.07f))

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "低频分频频点",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = primaryText
                                )
                                Text(
                                    text = "${state.bassCutoffHz} Hz",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = ConceptCoralAccent,
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
                                )
                            }

                            val cutoffOptions = remember {
                                listOf(40, 55, 60, 75, 95, 110)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                cutoffOptions.forEach { hz ->
                                    val selected = state.bassCutoffHz == hz
                                    Surface(
                                        shape = CircleShape,
                                        color = if (selected) ConceptCoralAccent else elevatedBg,
                                        modifier = Modifier
                                            .weight(1f)
                                            .softCardClickable(shape = CircleShape) {
                                                AudioEffectManager.setBassCutoffHz(hz)
                                            }
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.padding(vertical = 6.dp)
                                        ) {
                                            Text(
                                                text = "$hz",
                                                color = if (selected) Color.White else subText,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                softWrap = false,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }

                            ParameterSliderItem(
                                title = "低频瞬态冲击",
                                valueText = "${state.bassPunchStrength / 10}%",
                                value = state.bassPunchStrength.toFloat(),
                                valueRange = 0f..1000f,
                                enabled = true,
                                accentColor = ConceptCoralAccent,
                                onValueChange = { AudioEffectManager.setBassPunchStrength(it.toInt()) }
                            )

                            ParameterSliderItem(
                                title = "瞬态微动态",
                                valueText = "${state.transientAttackStrength / 10}%",
                                value = state.transientAttackStrength.toFloat(),
                                valueRange = 0f..1000f,
                                enabled = true,
                                accentColor = ConceptCoralAccent,
                                onValueChange = { AudioEffectManager.setTransientAttackStrength(it.toInt()) }
                            )

                            ParameterSliderItem(
                                title = "舞台纵深",
                                valueText = "${state.soundstageDepthStrength / 10}%",
                                value = state.soundstageDepthStrength.toFloat(),
                                valueRange = 0f..1000f,
                                enabled = true,
                                accentColor = ConceptCyanAccent,
                                onValueChange = { AudioEffectManager.setSoundstageDepthStrength(it.toInt()) }
                            )

                            ParameterSliderItem(
                                title = "耳机交叉馈送",
                                valueText = "${state.crossfeedStrength / 10}%",
                                value = state.crossfeedStrength.toFloat(),
                                valueRange = 0f..1000f,
                                enabled = true,
                                accentColor = ConceptCyanAccent,
                                onValueChange = { AudioEffectManager.setCrossfeedStrength(it.toInt()) }
                            )

                            ParameterSliderItem(
                                title = "360° 环绕速率",
                                valueText = if (state.surroundRotationSpeed == 0) "关闭" else "${state.surroundRotationSpeed}%",
                                value = state.surroundRotationSpeed.toFloat(),
                                valueRange = 0f..100f,
                                enabled = true,
                                accentColor = ConceptCyanAccent,
                                onValueChange = { AudioEffectManager.setSurroundRotationSpeed(it.toInt()) }
                            )

                            if (state.reverbMode != ReverbMode.NONE) {
                                ParameterSliderItem(
                                    title = "混响预延迟",
                                    valueText = "${state.reverbPreDelayMs} ms",
                                    value = state.reverbPreDelayMs.toFloat(),
                                    valueRange = 0f..80f,
                                    enabled = true,
                                    accentColor = ConceptMintAccent,
                                    onValueChange = { AudioEffectManager.setReverbPreDelayMs(it.toInt()) }
                                )

                                ParameterSliderItem(
                                    title = "混响高频阻尼",
                                    valueText = "${state.reverbDamping / 10}%",
                                    value = state.reverbDamping.toFloat(),
                                    valueRange = 50f..900f,
                                    enabled = true,
                                    accentColor = ConceptMintAccent,
                                    onValueChange = { AudioEffectManager.setReverbDamping(it.toInt()) }
                                )
                            }

                            ParameterSliderItem(
                                title = "人声齿音柔化",
                                valueText = "${state.deEsserStrength / 10}%",
                                value = state.deEsserStrength.toFloat(),
                                valueRange = 0f..1000f,
                                enabled = true,
                                accentColor = ConceptVioletAccent,
                                onValueChange = { AudioEffectManager.setDeEsserStrength(it.toInt()) }
                            )

                            ParameterSliderItem(
                                title = "极高频空气泛音",
                                valueText = "${state.trebleAirStrength / 10}%",
                                value = state.trebleAirStrength.toFloat(),
                                valueRange = 0f..1000f,
                                enabled = true,
                                accentColor = ConceptVioletAccent,
                                onValueChange = { AudioEffectManager.setTrebleAirStrength(it.toInt()) }
                            )

                            ParameterSliderItem(
                                title = "模拟胆机温暖度",
                                valueText = "${state.analogWarmthStrength / 10}%",
                                value = state.analogWarmthStrength.toFloat(),
                                valueRange = 0f..1000f,
                                enabled = true,
                                accentColor = VipGold,
                                onValueChange = { AudioEffectManager.setAnalogWarmthStrength(it.toInt()) }
                            )

                            ParameterSliderItem(
                                title = "动态响度增益",
                                valueText = String.format(Locale.getDefault(), "+%.1f dB", state.loudnessGainMb / 100f),
                                value = state.loudnessGainMb.toFloat(),
                                valueRange = 0f..1500f,
                                enabled = true,
                                accentColor = ConceptAmberAccent,
                                onValueChange = { AudioEffectManager.setLoudnessGain(it.toInt()) }
                            )

                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 2.dp),
                                color = primaryText.copy(alpha = 0.08f)
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "夜间小音量等响度补偿",
                                    color = primaryText,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).padding(end = 12.dp)
                                )
                                Switch(
                                    checked = state.equalLoudnessCompensation,
                                    onCheckedChange = { AudioEffectManager.setEqualLoudnessCompensation(it) },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = ConceptPrimary
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AcousticMetricMiniBar(
    label: String,
    percent: Int,
    color: Color,
    modifier: Modifier = Modifier
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val animatedFracState = animateFloatAsState(
        targetValue = (percent / 100f).coerceIn(0f, 1f),
        animationSpec = if (reducedMotion) {
            tween(durationMillis = 100)
        } else {
            ConceptMotion.spatialSheetSpring(
                visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
            )
        },
        label = "metric_$label"
    )
    val trackBgColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(
                text = "$percent%",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = color,
                softWrap = false,
                maxLines = 1,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.5.dp)
        ) {
            val w = size.width
            val h = size.height
            val r = CornerRadius(h / 2f, h / 2f)
            drawRoundRect(
                color = trackBgColor,
                size = Size(w, h),
                cornerRadius = r
            )
            val fillW = (w * animatedFracState.value.coerceIn(0f, 1f)).coerceIn(0f, w)
            if (fillW > 0.5f) {
                drawRoundRect(
                    color = color,
                    size = Size(fillW, h),
                    cornerRadius = r
                )
            }
        }
    }
}

@Composable
internal fun ParameterSliderItem(
    title: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    accentColor: Color,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            Text(
                text = valueText,
                color = accentColor,
                fontWeight = FontWeight.Bold,
                fontSize = 12.5.sp,
                softWrap = false,
                maxLines = 1,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = accentColor.copy(alpha = 0.16f)
            ),
            modifier = Modifier.height(32.dp)
        )
    }
}
