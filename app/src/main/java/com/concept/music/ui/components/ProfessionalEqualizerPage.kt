package com.concept.music.ui.components

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.AudioEffectState
import com.concept.music.service.EffectPreset
import com.concept.music.ui.theme.*
import java.util.Locale
import kotlin.math.abs

/**
 * 专区三：发烧级全能参量均衡器 (Audiophile 10-Band Parametric Equalizer)：
 * 重新设计 UI 布局，彻底解决徽章竖排挤压、频谱绿柱杂乱、副标题双行碰撞与 0.1dB 微调按钮换行问题。
 */
@Composable
internal fun ProfessionalEqualizerPage(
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

    val eqPresets = remember {
        listOf(
            EffectPreset.FLAT,
            EffectPreset.POP,
            EffectPreset.ROCK,
            EffectPreset.VIPER_DYNAMIC,
            EffectPreset.EQ_CLASSICAL,
            EffectPreset.EQ_JAZZ,
            EffectPreset.EQ_DANCE,
            EffectPreset.EQ_HIPHOP,
            EffectPreset.EQ_ACOUSTIC,
            EffectPreset.EQ_SOFT,
            EffectPreset.CUSTOM
        )
    }

    val effectiveCurveBands = remember(state) {
        AudioEffectManager.computeEffectiveTenBandsMb(state)
    }

    val selectedBandIdx = state.selectedPeqBandIndex.coerceIn(0, 9)
    val selectedBandLevelMb = state.tenBandLevels.getOrElse(selectedBandIdx) { 0 }
    val selectedBandQ = state.tenBandQFactors.getOrElse(selectedBandIdx) { 1.20f }
    val selectedBandHz = state.tenBandCenterHz.getOrElse(selectedBandIdx) { AudioEffectManager.DEFAULT_TEN_BAND_HZ[selectedBandIdx] }
    val selectedBandType = state.tenBandFilterTypes.getOrElse(selectedBandIdx) { com.concept.music.service.PeqFilterType.PEAK }
    var showProPeqTools by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. 实时 Biquad 传递函数频响曲线 + A/B 原音对比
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
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        ) {
                            Text(
                                text = "参量均衡频响曲线",
                                color = primaryText,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (state.isAbBypassActive) ConceptAmberAccent.copy(alpha = 0.20f) else ConceptCyanAccent.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = if (state.isAbBypassActive) "原音直通" else "实时生效",
                                    color = if (state.isAbBypassActive) ConceptAmberAccent else ConceptCyanAccent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    softWrap = false,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (state.isAbBypassActive) ConceptAmberAccent else elevatedBg,
                                modifier = Modifier.softCardClickable(shape = RoundedCornerShape(10.dp)) {
                                    AudioEffectManager.setAbBypassActive(!state.isAbBypassActive)
                                }
                            ) {
                                Text(
                                    text = if (state.isAbBypassActive) "A/B: 原音" else "A/B 对比",
                                    color = if (state.isAbBypassActive) Color(0xFF0A1018) else primaryText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    softWrap = false,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.5.dp)
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = ConceptPrimary.copy(alpha = 0.14f),
                                modifier = Modifier.softCardClickable(shape = RoundedCornerShape(10.dp)) {
                                    AudioEffectManager.resetPeqOnly()
                                    Toast.makeText(context, "已归零 10 段参量均衡器参数（保留声场调音）", Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Text(
                                    text = "归零",
                                    color = ConceptPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    softWrap = false,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.5.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    val hpfInfo = if (state.highPassCutoffHz >= 20) " · HPF ${state.highPassCutoffHz}Hz" else ""
                    val lpfInfo = if (state.lowPassCutoffHz < 19500) String.format(Locale.getDefault(), " · LPF %.1fkHz", state.lowPassCutoffHz / 1000f) else ""
                    Text(
                        text = "${state.currentPreset.label} · 前置增益 ${String.format(Locale.getDefault(), "%+.1f dB", state.preampGainDb)}$hpfInfo$lpfInfo",
                        color = subText,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    EqFrequencyResponseCurveCanvas(
                        state = state,
                        tenBandLevels = effectiveCurveBands,
                        preampDb = state.preampGainDb,
                        enabled = state.isEnabled && !state.isAbBypassActive,
                        selectedBandIndex = selectedBandIdx,
                        onSelectBand = { AudioEffectManager.setSelectedPeqBandIndex(it) }
                    )
                }
            }
        }

        // 2. 常用曲风预设（简洁单行，发烧友目标曲线与记忆槽收纳至进阶区）
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = cardBg,
                contentColor = primaryText,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "曲风均衡预设",
                        color = primaryText,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(eqPresets) { preset ->
                            val isSelected = state.isEnabled && state.currentPreset == preset
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isSelected) ConceptPrimary else elevatedBg,
                                contentColor = if (isSelected) Color.White else primaryText,
                                modifier = Modifier.softCardClickable(
                                    shape = RoundedCornerShape(12.dp),
                                    onClick = { AudioEffectManager.setPreset(preset) }
                                )
                            ) {
                                Text(
                                    text = preset.label,
                                    color = if (isSelected) Color.White else primaryText,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    softWrap = false,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. 10段频响推杆矩阵 + 防破音保护开关
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = cardBg,
                contentColor = primaryText,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(vertical = 16.dp, horizontal = 10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "10 段均衡推杆",
                            color = primaryText,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "上下拖动微调频段",
                            color = subText,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.sp,
                            softWrap = false,
                            maxLines = 1
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    val tenBands = state.tenBandLevels.let {
                        if (it.size == 10) it else List(10) { 0 }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        tenBands.forEachIndexed { index, level ->
                            val isBandSelected = index == selectedBandIdx
                            val bandType = state.tenBandFilterTypes.getOrElse(index) { com.concept.music.service.PeqFilterType.PEAK }
                            val bandAccent = if (isBandSelected && showProPeqTools) ConceptCyanAccent else ConceptPrimary
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isBandSelected && showProPeqTools) bandAccent.copy(alpha = 0.10f) else Color.Transparent)
                                    .softClickable { AudioEffectManager.setSelectedPeqBandIndex(index) }
                                    .padding(vertical = 4.dp)
                            ) {
                                val dbVal = level / 100f
                                Text(
                                    text = if (level > 0) String.format(Locale.getDefault(), "+%.1f", dbVal)
                                    else if (level < 0) String.format(Locale.getDefault(), "%.1f", dbVal)
                                    else "0.0",
                                    color = if (isBandSelected && showProPeqTools) bandAccent else if (level != 0) ConceptPrimary else subText,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    softWrap = false,
                                    maxLines = 1
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Box(
                                    modifier = Modifier
                                        .height(144.dp)
                                        .width(28.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (isBandSelected && showProPeqTools) bandAccent.copy(alpha = 0.18f) else elevatedBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(14.dp)
                                            .height(1.dp)
                                            .background(subText.copy(alpha = 0.25f))
                                    )
                                    Slider(
                                        value = level.toFloat(),
                                        onValueChange = { AudioEffectManager.setTenBandLevel(index, it.toInt()) },
                                        valueRange = -1000f..1000f,
                                        enabled = true,
                                        colors = SliderDefaults.colors(
                                            thumbColor = bandAccent,
                                            activeTrackColor = bandAccent,
                                            inactiveTrackColor = bandAccent.copy(alpha = 0.16f)
                                        ),
                                        modifier = Modifier
                                            .requiredWidth(130.dp)
                                            .requiredHeight(30.dp)
                                            .graphicsLayer {
                                                rotationZ = -90f
                                            }
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = AudioEffectManager.TEN_BAND_FREQUENCIES.getOrElse(index) { "" },
                                    color = if (isBandSelected && showProPeqTools) bandAccent else subText,
                                    fontSize = 9.5.sp,
                                    fontWeight = if (isBandSelected && showProPeqTools) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    softWrap = false,
                                    maxLines = 1
                                )
                                if (showProPeqTools) {
                                    Text(
                                        text = bandType.shortTag,
                                        color = if (isBandSelected) bandAccent else subText.copy(alpha = 0.65f),
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        softWrap = false,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 12.dp),
                        color = primaryText.copy(alpha = 0.08f)
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp)
                        ) {
                            Text(
                                text = "智能防破音保护",
                                color = primaryText,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "调高增益时自动平稳限幅，避免声音失真破音",
                                color = subText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = state.antiClippingEnabled,
                            onCheckedChange = { AudioEffectManager.setAntiClippingEnabled(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = ConceptPrimary
                            )
                        )
                    }
                }
            }
        }

        // 4. 进阶参量模式 (PEQ) 折叠开关
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = cardBg,
                contentColor = primaryText,
                modifier = Modifier
                    .fillMaxWidth()
                    .softCardClickable(shape = RoundedCornerShape(18.dp)) {
                        showProPeqTools = !showProPeqTools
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
                            text = "进阶参量模式 (PEQ)",
                            color = primaryText,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "哈曼等参考曲线、单频段 Q 值、高低通滤波、记忆槽 A/B/C",
                            color = subText,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = if (showProPeqTools) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (showProPeqTools) "收起" else "展开",
                        tint = ConceptPrimary
                    )
                }
            }
        }

        if (showProPeqTools) {
        // 进阶 1：发烧友声学目标参考曲线 & 自定义存档槽位 (A / B / C)
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = cardBg,
                contentColor = primaryText,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "目标参考曲线与记忆槽",
                            color = primaryText,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 14.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (state.customPeqSlots.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = ConceptCoralAccent.copy(alpha = 0.14f),
                                modifier = Modifier.softCardClickable(shape = RoundedCornerShape(8.dp)) {
                                    AudioEffectManager.clearAllCustomPeqSlots()
                                    Toast.makeText(context, "已清空并重置全部自定义记忆槽", Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Text(
                                    text = "重置全部槽位",
                                    color = ConceptCoralAccent,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    softWrap = false,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(com.concept.music.service.AudiophileTargetCurve.entries) { target ->
                            val isMatched = state.tenBandLevels == target.tenBandMb &&
                                state.tenBandFilterTypes == target.tenBandTypes
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isMatched) VipGold.copy(alpha = 0.22f) else elevatedBg,
                                modifier = Modifier.softCardClickable(shape = RoundedCornerShape(12.dp)) {
                                    AudioEffectManager.applyAudiophileTargetCurve(target)
                                    Toast.makeText(context, "已载入「${target.label}」: ${target.subtitle}", Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoGraph,
                                        contentDescription = null,
                                        tint = if (isMatched) VipGold else ConceptCyanAccent,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = target.label,
                                        color = if (isMatched) VipGold else primaryText,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        softWrap = false,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (slotIdx in 0..2) {
                            val slotChar = ('A' + slotIdx)
                            val savedSlot = state.customPeqSlots.firstOrNull { it.slotIndex == slotIdx }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (savedSlot != null) ConceptPrimary.copy(alpha = 0.14f) else elevatedBg,
                                modifier = Modifier.weight(1f)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .softClickable {
                                                if (savedSlot != null) {
                                                    AudioEffectManager.loadCustomPeqSlot(slotIdx)
                                                    Toast.makeText(context, "已载入调音槽位 $slotChar", Toast.LENGTH_SHORT).show()
                                                } else {
                                                    AudioEffectManager.saveCustomPeqSlot(slotIdx)
                                                    Toast.makeText(context, "已保存当前 PEQ 至槽位 $slotChar", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                    ) {
                                        Text(
                                            text = "记忆槽 $slotChar",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = if (savedSlot != null) ConceptPrimary else primaryText,
                                            softWrap = false,
                                            maxLines = 1
                                        )
                                        Text(
                                            text = if (savedSlot != null) "已存 · 载入" else "空 · 存入",
                                            fontSize = 9.5.sp,
                                            color = if (savedSlot != null) ConceptCyanAccent else subText,
                                            softWrap = false,
                                            maxLines = 1
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        IconButton(
                                            onClick = {
                                                AudioEffectManager.saveCustomPeqSlot(slotIdx)
                                                Toast.makeText(context, if (savedSlot != null) "已更新记忆槽 $slotChar" else "已存入记忆槽 $slotChar", Toast.LENGTH_SHORT).show()
                                            },
                                            modifier = Modifier.size(22.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Save,
                                                contentDescription = "保存到槽位 $slotChar",
                                                tint = ConceptPrimary,
                                                modifier = Modifier.size(13.5.dp)
                                            )
                                        }
                                        if (savedSlot != null) {
                                            IconButton(
                                                onClick = {
                                                    AudioEffectManager.deleteCustomPeqSlot(slotIdx)
                                                    Toast.makeText(context, "已删除/重置记忆槽 $slotChar", Toast.LENGTH_SHORT).show()
                                                },
                                                modifier = Modifier.size(22.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.DeleteOutline,
                                                    contentDescription = "删除重置槽位 $slotChar",
                                                    tint = ConceptCoralAccent,
                                                    modifier = Modifier.size(13.5.dp)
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

        // 进阶 2：单频段参量精调工作台 (Frequency / Q-Factor / Filter Topology / 0.1dB Gain)
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = cardBg,
                contentColor = primaryText,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // 单频段发烧级参量精调工作台 (Selected Band Parametric Inspector)
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = elevatedBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 6.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = ConceptCyanAccent.copy(alpha = 0.18f)
                                    ) {
                                        Text(
                                            text = "BAND ${selectedBandIdx + 1}",
                                            color = ConceptCyanAccent,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            softWrap = false,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    val freqLabel = if (selectedBandHz >= 1000f) {
                                        String.format(Locale.getDefault(), "%.2fkHz", selectedBandHz / 1000f)
                                    } else {
                                        String.format(Locale.getDefault(), "%.0fHz", selectedBandHz)
                                    }
                                    Text(
                                        text = "$freqLabel · Q=${String.format(Locale.getDefault(), "%.2f", selectedBandQ)}",
                                        color = primaryText,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 12.5.sp,
                                        softWrap = false,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                // 0.1dB 精密增益步进器（紧凑不换行）
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = cardBg,
                                        modifier = Modifier.softCardClickable(shape = RoundedCornerShape(8.dp)) {
                                            AudioEffectManager.setTenBandLevel(selectedBandIdx, selectedBandLevelMb - 10)
                                        }
                                    ) {
                                        Text(
                                            text = "-0.1",
                                            color = primaryText,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            softWrap = false,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                        )
                                    }
                                    Text(
                                        text = String.format(Locale.getDefault(), "%+.1fdB", selectedBandLevelMb / 100f),
                                        color = ConceptCyanAccent,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        softWrap = false,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 2.dp)
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = cardBg,
                                        modifier = Modifier.softCardClickable(shape = RoundedCornerShape(8.dp)) {
                                            AudioEffectManager.setTenBandLevel(selectedBandIdx, selectedBandLevelMb + 10)
                                        }
                                    ) {
                                        Text(
                                            text = "+0.1",
                                            color = primaryText,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            softWrap = false,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }

                            // 滤波器拓扑类型选择 (Peak / Low-Shelf / High-Shelf / Notch / Band-Pass)
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                items(com.concept.music.service.PeqFilterType.entries) { fType ->
                                    val selected = selectedBandType == fType
                                    Surface(
                                        shape = RoundedCornerShape(9.dp),
                                        color = if (selected) ConceptPrimary else cardBg,
                                        modifier = Modifier.softCardClickable(shape = RoundedCornerShape(9.dp)) {
                                            AudioEffectManager.setTenBandFilterType(selectedBandIdx, fType)
                                        }
                                    ) {
                                        Text(
                                            text = fType.label,
                                            color = if (selected) Color.White else subText,
                                            fontSize = 11.sp,
                                            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                                            softWrap = false,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }

                            // 中心频率连续微调滑杆
                            val nominalHz = AudioEffectManager.DEFAULT_TEN_BAND_HZ[selectedBandIdx]
                            val minFreq = (nominalHz * 0.55f).coerceAtLeast(20f)
                            val maxFreq = (nominalHz * 1.80f).coerceAtMost(20000f)
                            ParameterSliderItem(
                                title = "中心频点微调",
                                valueText = if (selectedBandHz >= 1000f) String.format(Locale.getDefault(), "%.2f kHz", selectedBandHz / 1000f)
                                else String.format(Locale.getDefault(), "%.1f Hz", selectedBandHz),
                                value = selectedBandHz.coerceIn(minFreq, maxFreq),
                                valueRange = minFreq..maxFreq,
                                enabled = true,
                                accentColor = ConceptCyanAccent,
                                onValueChange = { AudioEffectManager.setTenBandCenterFrequency(selectedBandIdx, it) }
                            )

                            // 品质因数 Q 值滑杆与快捷档位
                            ParameterSliderItem(
                                title = "品质因数 Q (频带宽度)",
                                valueText = String.format(Locale.getDefault(), "Q = %.2f · %s", selectedBandQ, when {
                                    selectedBandQ < 0.85f -> "宽频柔顺"
                                    selectedBandQ <= 1.8f -> "标准均衡"
                                    selectedBandQ <= 3.5f -> "窄带聚焦"
                                    else -> "手术刀陷波"
                                }),
                                value = selectedBandQ.coerceIn(0.30f, 8.00f),
                                valueRange = 0.30f..8.00f,
                                enabled = true,
                                accentColor = ConceptVioletAccent,
                                onValueChange = { AudioEffectManager.setTenBandQFactor(selectedBandIdx, it) }
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    0.71f to "0.71 宽频",
                                    1.20f to "1.20 标准",
                                    2.50f to "2.50 窄带",
                                    5.00f to "5.00 极窄"
                                ).forEach { (qPreset, qLabel) ->
                                    val isQSelected = abs(selectedBandQ - qPreset) < 0.08f
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isQSelected) ConceptVioletAccent.copy(alpha = 0.22f) else cardBg,
                                        modifier = Modifier
                                            .weight(1f)
                                            .softCardClickable(shape = RoundedCornerShape(8.dp)) {
                                                AudioEffectManager.setTenBandQFactor(selectedBandIdx, qPreset)
                                            }
                                    ) {
                                        Text(
                                            text = qLabel,
                                            color = if (isQSelected) ConceptVioletAccent else subText,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            textAlign = TextAlign.Center,
                                            softWrap = false,
                                            maxLines = 1,
                                            modifier = Modifier.padding(vertical = 5.5.dp, horizontal = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. 高低通边界滤波 (HPF / LPF) + 前置增益 + 声道平衡 + 防破音保护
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
                        Text(
                            text = "高低通滤波与母带增益控制",
                            color = primaryText,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (abs(state.channelBalance) > 0.02f || abs(state.preampGainDb) > 0.05f || state.highPassCutoffHz > 0 || state.lowPassCutoffHz < 20000) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = ConceptPrimary.copy(alpha = 0.14f),
                                modifier = Modifier.softCardClickable(shape = RoundedCornerShape(10.dp)) {
                                    AudioEffectManager.setPreampGainDb(0f)
                                    AudioEffectManager.setChannelBalance(0f)
                                    AudioEffectManager.setHighPassCutoffHz(0)
                                    AudioEffectManager.setLowPassCutoffHz(20000)
                                }
                            ) {
                                Text(
                                    text = "全部归零",
                                    color = ConceptPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    softWrap = false,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))

                    ParameterSliderItem(
                        title = "高通亚音速滤波 (HPF)",
                        valueText = if (state.highPassCutoffHz < 20) "关闭 · 全频直通" else "${state.highPassCutoffHz} Hz (-12dB/oct)",
                        value = state.highPassCutoffHz.toFloat(),
                        valueRange = 0f..120f,
                        enabled = true,
                        accentColor = ConceptCoralAccent,
                        onValueChange = { AudioEffectManager.setHighPassCutoffHz(it.toInt()) }
                    )

                    ParameterSliderItem(
                        title = "低通极高频滚降 (LPF)",
                        valueText = if (state.lowPassCutoffHz >= 19500) "20.0 kHz · 全频直通" else String.format(Locale.getDefault(), "%.1f kHz (-12dB/oct)", state.lowPassCutoffHz / 1000f),
                        value = state.lowPassCutoffHz.toFloat(),
                        valueRange = 8000f..20000f,
                        enabled = true,
                        accentColor = ConceptVioletAccent,
                        onValueChange = { AudioEffectManager.setLowPassCutoffHz(it.toInt()) }
                    )

                    ParameterSliderItem(
                        title = "前置放大增益 (Preamp)",
                        valueText = String.format(Locale.getDefault(), "%+.1f dB", state.preampGainDb),
                        value = state.preampGainDb,
                        valueRange = -12f..12f,
                        enabled = true,
                        accentColor = ConceptPrimary,
                        onValueChange = { AudioEffectManager.setPreampGainDb(it) }
                    )

                    val balPercent = (state.channelBalance * 100).toInt()
                    val balLabel = when {
                        abs(balPercent) <= 2 -> "居中 (L = R)"
                        balPercent < 0 -> "偏左 L ${abs(balPercent)}%"
                        else -> "偏右 R $balPercent%"
                    }
                    ParameterSliderItem(
                        title = "左右声道平衡 (Balance)",
                        valueText = balLabel,
                        value = state.channelBalance,
                        valueRange = -1f..1f,
                        enabled = true,
                        accentColor = ConceptCyanAccent,
                        onValueChange = { AudioEffectManager.setChannelBalance(it) }
                    )
                }
            }
        }
        }
    }
}

private val PEQ_MIN_LOG_FREQ = kotlin.math.ln(20.0)
private val PEQ_MAX_LOG_FREQ = kotlin.math.ln(20000.0)
private const val PEQ_CURVE_SAMPLE_COUNT = 96
private val PEQ_CURVE_FRACS = FloatArray(PEQ_CURVE_SAMPLE_COUNT) { i ->
    i.toFloat() / (PEQ_CURVE_SAMPLE_COUNT - 1)
}
private val PEQ_CURVE_FREQS_HZ = DoubleArray(PEQ_CURVE_SAMPLE_COUNT) { i ->
    kotlin.math.exp(PEQ_MIN_LOG_FREQ + PEQ_CURVE_FRACS[i] * (PEQ_MAX_LOG_FREQ - PEQ_MIN_LOG_FREQ))
}
private val PEQ_GRID_Y_FRACS = floatArrayOf(0.14f, 0.5f, 0.86f)

@Composable
private fun EqFrequencyResponseCurveCanvas(
    state: AudioEffectState,
    tenBandLevels: List<Int>,
    preampDb: Float,
    enabled: Boolean,
    selectedBandIndex: Int = 0,
    onSelectBand: (Int) -> Unit = {}
) {
    val elevatedBg = conceptElevatedSurfaceColor()
    val lineColor = if (enabled) ConceptPrimary else Color.Gray
    val glowColor = if (enabled) ConceptCyanAccent else Color.Gray

    val latestState by rememberUpdatedState(state)
    val latestOnSelectBand by rememberUpdatedState(onSelectBand)

    // 复用 Path、批量幅频缓冲与渐变画刷，消除 120Hz 拖动推杆时每帧 106 次单点重算及 Path/Brush 堆分配
    val strokePath = remember { Path() }
    val fillPath = remember { Path() }
    val curveMagsDb = remember { FloatArray(PEQ_CURVE_SAMPLE_COUNT) }
    val bandFreqsHz = remember { DoubleArray(10) }
    val bandMagsDb = remember { FloatArray(10) }
    val fillBrush = remember(lineColor, glowColor) {
        Brush.verticalGradient(
            colors = listOf(
                lineColor.copy(alpha = 0.28f),
                glowColor.copy(alpha = 0.08f),
                Color.Transparent
            )
        )
    }
    val strokeBrush = remember(lineColor, glowColor) {
        Brush.horizontalGradient(listOf(lineColor, glowColor, ConceptVioletAccent))
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(144.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(elevatedBg)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val logRange = PEQ_MAX_LOG_FREQ - PEQ_MIN_LOG_FREQ
                        var nearestIdx = 0
                        var minDist = Float.MAX_VALUE
                        for (idx in 0 until 10) {
                            val fc = latestState.tenBandCenterHz
                                .getOrElse(idx) { AudioEffectManager.DEFAULT_TEN_BAND_HZ[idx] }
                                .toDouble().coerceIn(20.0, 20000.0)
                            val xFrac = ((kotlin.math.ln(fc) - PEQ_MIN_LOG_FREQ) / logRange)
                                .toFloat().coerceIn(0.02f, 0.98f)
                            val dist = abs(offset.x - w * xFrac)
                            if (dist < minDist) {
                                minDist = dist
                                nearestIdx = idx
                            }
                        }
                        latestOnSelectBand(nearestIdx)
                    }
                }
        ) {
            val w = size.width
            val h = size.height
            val midY = h / 2f
            val logRange = PEQ_MAX_LOG_FREQ - PEQ_MIN_LOG_FREQ

            // 1. 绘制 +10dB / 0dB / -10dB 水平参考网格线与十段频点垂直参考虚线
            val midGridStrokePx = 1.2.dp.toPx()
            val minorGridStrokePx = 0.8.dp.toPx()
            val bandSelStrokePx = 1.2.dp.toPx()
            val bandDimStrokePx = 0.7.dp.toPx()
            for (g in PEQ_GRID_Y_FRACS.indices) {
                val frac = PEQ_GRID_Y_FRACS[g]
                val y = h * frac
                drawLine(
                    color = Color.White.copy(alpha = if (frac == 0.5f) 0.22f else 0.07f),
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = if (frac == 0.5f) midGridStrokePx else minorGridStrokePx
                )
            }

            for (idx in 0 until 10) {
                val fc = state.tenBandCenterHz.getOrElse(idx) { AudioEffectManager.DEFAULT_TEN_BAND_HZ[idx] }
                    .toDouble()
                    .coerceIn(20.0, 20000.0)
                bandFreqsHz[idx] = fc
                val xFrac = ((kotlin.math.ln(fc) - PEQ_MIN_LOG_FREQ) / logRange).toFloat().coerceIn(0.02f, 0.98f)
                val gx = w * xFrac
                drawLine(
                    color = if (idx == selectedBandIndex) ConceptCyanAccent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.05f),
                    start = Offset(gx, 0f),
                    end = Offset(gx, h),
                    strokeWidth = if (idx == selectedBandIndex) bandSelStrokePx else bandDimStrokePx
                )
            }

            // 2. 一次性批量评估 96 采样点 + 10 锚点的 Biquad 传递函数幅频响应 |H(e^jw)|
            val preampOffset = if (enabled) preampDb * 0.45f else 0f
            if (enabled) {
                AudioEffectManager.evaluatePeqMagnitudesBatch(PEQ_CURVE_FREQS_HZ, state, 48000.0, curveMagsDb)
                AudioEffectManager.evaluatePeqMagnitudesBatch(bandFreqsHz, state, 48000.0, bandMagsDb)
            } else {
                curveMagsDb.fill(0f)
                bandMagsDb.fill(0f)
            }

            strokePath.reset()
            val yScale = (h * 0.42f) / 14f
            for (i in 0 until PEQ_CURVE_SAMPLE_COUNT) {
                val totalDb = (curveMagsDb[i] + preampOffset).coerceIn(-14f, 14f)
                val x = w * PEQ_CURVE_FRACS[i]
                val y = midY - totalDb * yScale
                if (i == 0) {
                    strokePath.moveTo(x, y)
                } else {
                    strokePath.lineTo(x, y)
                }
            }

            fillPath.reset()
            fillPath.addPath(strokePath)
            fillPath.lineTo(w, h)
            fillPath.lineTo(0f, h)
            fillPath.close()

            drawPath(
                path = fillPath,
                brush = fillBrush
            )

            drawPath(
                path = strokePath,
                brush = strokeBrush,
                style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
            )

            // 3. 绘制 10 个频段的控制锚点（高亮当前选中的精调频段）
            val haloR = 7.5.dp.toPx()
            val selDotR = 4.4.dp.toPx()
            val dotR = 3.2.dp.toPx()
            val innerR = 1.8.dp.toPx()
            for (idx in 0 until 10) {
                val fc = bandFreqsHz[idx]
                val logXFrac = ((kotlin.math.ln(fc) - PEQ_MIN_LOG_FREQ) / logRange).toFloat().coerceIn(0.02f, 0.98f)
                val nodeDb = (bandMagsDb[idx] + preampOffset).coerceIn(-14f, 14f)
                val pt = Offset(
                    x = w * logXFrac,
                    y = midY - nodeDb * yScale
                )
                val isSel = idx == selectedBandIndex
                if (isSel) {
                    drawCircle(
                        color = ConceptCyanAccent.copy(alpha = 0.32f),
                        radius = haloR,
                        center = pt
                    )
                }
                drawCircle(
                    color = if (isSel) ConceptCyanAccent else Color.White,
                    radius = if (isSel) selDotR else dotR,
                    center = pt
                )
                drawCircle(
                    color = if (isSel) Color(0xFF0A1018) else lineColor,
                    radius = innerR,
                    center = pt
                )
            }
        }
    }
}
