package com.concept.music.ui.components

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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

/**
 * 专区二：声场调音（重新设计清爽专业调音台 UI：自适应双行六列分频频点矩阵、无换行单行参数滑杆、独立分区卡片）
 */
@Composable
internal fun AcousticFieldTuningTab(
    state: AudioEffectState
) {
    val context = LocalContext.current
    val isScreenVisible = com.concept.music.ui.theme.rememberIsScreenActiveAndVisible()
    androidx.compose.runtime.DisposableEffect(isScreenVisible) {
        if (isScreenVisible) {
            com.concept.music.service.AudioRhythmTelemetry.acquireConsumer()
        }
        onDispose {
            if (isScreenVisible) {
                com.concept.music.service.AudioRhythmTelemetry.releaseConsumer()
            }
        }
    }
    val cardBg = conceptFloatingCardColor()
    val elevatedBg = conceptElevatedSurfaceColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    var showProAcousticTuning by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 卡片 1：日常声场调音（高频四维简洁入口：低音 / 环绕 / 人声 / 混响 + 夜间清晰）
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = cardBg,
                contentColor = primaryText,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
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
                                    text = "常用听感调节",
                                    color = primaryText,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "拖动即可实时调节低音、环绕与人声清晰度",
                                    color = subText,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = ConceptPrimary.copy(alpha = 0.14f),
                            modifier = Modifier.softCardClickable(shape = RoundedCornerShape(10.dp)) {
                                AudioEffectManager.resetCurrentPresetToDefault()
                                Toast.makeText(context, "已恢复当前预设默认声场参数", Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Text(
                                text = "恢复默认",
                                fontSize = 11.5.sp,
                                color = ConceptPrimary,
                                fontWeight = FontWeight.ExtraBold,
                                softWrap = false,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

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
                        title = "环绕声场",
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

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = primaryText.copy(alpha = 0.08f)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp)
                        ) {
                            Text(
                                text = "夜间小音量清晰",
                                color = primaryText,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "音量较小时自动补偿高低音，晚上轻声听歌也清晰",
                                color = subText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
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

        // 卡片 2：空间混响氛围（日常直接切换房间/大厅氛围）
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = cardBg,
                contentColor = primaryText,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(ConceptVioletAccent.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stadium,
                                contentDescription = null,
                                tint = ConceptVioletAccent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "空间混响氛围",
                                color = primaryText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "模拟不同房间与音乐厅的现场回响感",
                                color = subText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(ReverbMode.entries) { mode ->
                            val isSelected = state.reverbMode == mode
                            Surface(
                                color = if (isSelected) ConceptPrimary else elevatedBg,
                                contentColor = if (isSelected) Color.White else subText,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.softCardClickable(
                                    enabled = true,
                                    shape = RoundedCornerShape(12.dp),
                                    onClick = { AudioEffectManager.setReverbMode(mode) }
                                )
                            ) {
                                Text(
                                    text = mode.label,
                                    color = if (isSelected) Color.White else subText,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    softWrap = false,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }

                    AnimatedVisibility(visible = state.reverbMode != ReverbMode.NONE) {
                        Column(modifier = Modifier.padding(top = 12.dp)) {
                            ParameterSliderItem(
                                title = "混响强度",
                                valueText = "${state.reverbWetMix / 10}%",
                                value = state.reverbWetMix.toFloat(),
                                valueRange = 0f..1000f,
                                enabled = true,
                                accentColor = ConceptPrimary,
                                onValueChange = { AudioEffectManager.setReverbWetMix(it.toInt()) }
                            )
                        }
                    }
                }
            }
        }

        // 折叠入口：专业声学微调（默认折叠，按需展开全部发烧级参数）
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = cardBg,
                contentColor = primaryText,
                modifier = Modifier
                    .fillMaxWidth()
                    .softCardClickable(shape = RoundedCornerShape(18.dp)) {
                        showProAcousticTuning = !showProAcousticTuning
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "专业声学微调",
                            color = primaryText,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "分频频点、耳机自然声场、齿音柔化、暖色调等进阶调节",
                            color = subText,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = if (showProAcousticTuning) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (showProAcousticTuning) "收起" else "展开",
                        tint = ConceptPrimary
                    )
                }
            }
        }

        if (showProAcousticTuning) {
        // 专业卡 1：低频弹性与分频频点
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = cardBg,
                contentColor = primaryText,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "低频弹性与分频细节",
                        color = primaryText,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    ParameterSliderItem(
                        title = "低频弹性冲击",
                        valueText = "${state.bassPunchStrength / 10}%",
                        value = state.bassPunchStrength.toFloat(),
                        valueRange = 0f..1000f,
                        enabled = true,
                        accentColor = ConceptAmberAccent,
                        onValueChange = { AudioEffectManager.setBassPunchStrength(it.toInt()) }
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "低音中心频点",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = subText,
                            maxLines = 1
                        )
                        Text(
                            text = "当前 ${state.bassCutoffHz} Hz",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = ConceptCoralAccent,
                            softWrap = false,
                            maxLines = 1
                        )
                    }

                    val cutoffOptions = remember {
                        listOf(
                            Triple(40, "40Hz", "极深潜"),
                            Triple(55, "55Hz", "影院"),
                            Triple(60, "60Hz", "黄金"),
                            Triple(75, "75Hz", "流行"),
                            Triple(95, "95Hz", "紧凑"),
                            Triple(110, "110Hz", "暖厚")
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        cutoffOptions.forEach { (hz, hzText, tagText) ->
                            val selected = state.bassCutoffHz == hz
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) ConceptCoralAccent.copy(alpha = 0.20f) else elevatedBg,
                                modifier = Modifier
                                    .weight(1f)
                                    .softCardClickable(enabled = true, shape = RoundedCornerShape(10.dp)) {
                                        AudioEffectManager.setBassCutoffHz(hz)
                                    }
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(vertical = 6.dp, horizontal = 2.dp)
                                ) {
                                    Text(
                                        text = hzText,
                                        color = if (selected) ConceptCoralAccent else primaryText,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        softWrap = false,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = tagText,
                                        color = if (selected) ConceptCoralAccent else subText,
                                        fontSize = 9.5.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        softWrap = false,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    ParameterSliderItem(
                        title = "鼓点清晰度",
                        valueText = "${state.transientAttackStrength / 10}%",
                        value = state.transientAttackStrength.toFloat(),
                        valueRange = 0f..1000f,
                        enabled = true,
                        accentColor = ConceptMintAccent,
                        onValueChange = { AudioEffectManager.setTransientAttackStrength(it.toInt()) }
                    )
                }
            }
        }

        // 专业卡 2：声场纵深与耳机自然声场
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = cardBg,
                contentColor = primaryText,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "声场纵深与空间细节",
                        color = primaryText,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    ParameterSliderItem(
                        title = "舞台距离感",
                        valueText = "${state.soundstageDepthStrength / 10}%",
                        value = state.soundstageDepthStrength.toFloat(),
                        valueRange = 0f..1000f,
                        enabled = true,
                        accentColor = ConceptPrimary,
                        onValueChange = { AudioEffectManager.setSoundstageDepthStrength(it.toInt()) }
                    )

                    ParameterSliderItem(
                        title = "耳机自然声场（减轻听歌疲劳）",
                        valueText = "${state.crossfeedStrength / 10}%",
                        value = state.crossfeedStrength.toFloat(),
                        valueRange = 0f..1000f,
                        enabled = true,
                        accentColor = ConceptMintAccent,
                        onValueChange = { AudioEffectManager.setCrossfeedStrength(it.toInt()) }
                    )

                    ParameterSliderItem(
                        title = "360° 环绕旋转速率",
                        valueText = if (state.surroundRotationSpeed == 0) "固定声场" else "${state.surroundRotationSpeed}%",
                        value = state.surroundRotationSpeed.toFloat(),
                        valueRange = 0f..100f,
                        enabled = true,
                        accentColor = ConceptVioletAccent,
                        onValueChange = { AudioEffectManager.setSurroundRotationSpeed(it.toInt()) }
                    )

                    if (state.reverbMode != ReverbMode.NONE) {
                        ParameterSliderItem(
                            title = "混响预延迟（人声前置）",
                            valueText = "${state.reverbPreDelayMs} ms",
                            value = state.reverbPreDelayMs.toFloat(),
                            valueRange = 0f..80f,
                            enabled = true,
                            accentColor = ConceptCyanAccent,
                            onValueChange = { AudioEffectManager.setReverbPreDelayMs(it.toInt()) }
                        )

                        ParameterSliderItem(
                            title = "混响高频柔和度",
                            valueText = "${state.reverbDamping / 10}%",
                            value = state.reverbDamping.toFloat(),
                            valueRange = 50f..900f,
                            enabled = true,
                            accentColor = ConceptVioletAccent,
                            onValueChange = { AudioEffectManager.setReverbDamping(it.toInt()) }
                        )
                    }
                }
            }
        }

        // 专业卡 3：高频柔化、空气感与温暖音色
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = cardBg,
                contentColor = primaryText,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "人声细节与音色润色",
                        color = primaryText,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    ParameterSliderItem(
                        title = "人声齿音柔化",
                        valueText = "${state.deEsserStrength / 10}%",
                        value = state.deEsserStrength.toFloat(),
                        valueRange = 0f..1000f,
                        enabled = true,
                        accentColor = ConceptCyanAccent,
                        onValueChange = { AudioEffectManager.setDeEsserStrength(it.toInt()) }
                    )

                    ParameterSliderItem(
                        title = "高频空气通透感",
                        valueText = "${state.trebleAirStrength / 10}%",
                        value = state.trebleAirStrength.toFloat(),
                        valueRange = 0f..1000f,
                        enabled = true,
                        accentColor = ConceptVioletAccent,
                        onValueChange = { AudioEffectManager.setTrebleAirStrength(it.toInt()) }
                    )

                    ParameterSliderItem(
                        title = "黑胶温暖音色",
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
                        accentColor = ConceptMintAccent,
                        onValueChange = { AudioEffectManager.setLoudnessGain(it.toInt()) }
                    )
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
    val animatedFrac by animateFloatAsState(
        targetValue = (percent / 100f).coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow),
        label = "metric_$label"
    )
    val trackBgColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(text = "$percent%", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = color, softWrap = false, maxLines = 1)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.5.dp)
        ) {
            val w = size.width
            val h = size.height
            val r = CornerRadius(h / 2f, h / 2f)
            drawRoundRect(
                color = trackBgColor,
                size = Size(w, h),
                cornerRadius = r
            )
            val fillW = (w * animatedFrac.coerceIn(0f, 1f)).coerceIn(0f, w)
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
                fontSize = 13.sp,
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
                fontSize = 12.sp,
                softWrap = false,
                maxLines = 1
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
