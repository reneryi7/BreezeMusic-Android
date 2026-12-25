package com.concept.music.ui.components

import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.zIndex
import com.concept.music.service.AudiophileTargetCurve
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.AudioEffectState
import com.concept.music.service.PeqFilterType
import com.concept.music.service.SoundEffectSourceType
import com.concept.music.ui.theme.*
import java.util.Locale
import kotlin.math.abs

/**
 * 调音台 · 参数均衡工坊 (`ProfessionalEqualizerPage`)：
 * - 明确职责边界：独立互斥的「自制专属音效工坊」（彻底移除重复的流行/摇滚/古典曲风预设栏）；
 * - 直观核心区前置：Biquad 实时频响曲线 + 5 款声学实验室起步参考曲线 + 10 段带频区标签的直观推杆 + 「保存为我的音效」；
 * - 专业发烧参量（0.1dB 步进 / 5 种滤波器拓扑 / 中心频点 / Q 值 / HPF-LPF / 前置增益 / 声道平衡 / 防破音）完整收拢于默认折叠的「专业参量精调」卡内。
 */
@Composable
internal fun ProfessionalEqualizerPage(
    state: AudioEffectState
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val cardBg = conceptFloatingCardColor()
    val elevatedBg = conceptElevatedSurfaceColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    var proPeqExpanded by rememberSaveable { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var draftEffectName by remember { mutableStateOf("") }

    val activeCustomEffect = remember(state.activeCustomEffectId, state.savedCustomEffects) {
        state.savedCustomEffects.firstOrNull { it.id == state.activeCustomEffectId }
    }

    val effectiveCurveBands = remember(state) {
        AudioEffectManager.computeEffectiveTenBandsMb(state)
    }

    val selectedBandIdx = state.selectedPeqBandIndex.coerceIn(0, 9)
    val selectedBandLevelMb = state.tenBandLevels.getOrElse(selectedBandIdx) { 0 }
    val selectedBandQ = state.tenBandQFactors.getOrElse(selectedBandIdx) { 1.20f }
    val selectedBandHz = state.tenBandCenterHz.getOrElse(selectedBandIdx) { AudioEffectManager.DEFAULT_TEN_BAND_HZ[selectedBandIdx] }
    val selectedBandType = state.tenBandFilterTypes.getOrElse(selectedBandIdx) { PeqFilterType.PEAK }

    val proChevronRotation by animateFloatAsState(
        targetValue = if (proPeqExpanded) 180f else 0f,
        animationSpec = ConceptMotion.expressiveSpring(),
        label = "peqProChevron"
    )

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. 顶部工坊状态栏 + A/B 对比 + 归零 + 「保存为我的音效」主按钮
            item(key = "peq_workshop_header") {
                Surface(
                    shape = RoundedCornerShape(20.dp),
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
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = when {
                                            state.activeSourceType == SoundEffectSourceType.CUSTOM_EQ && activeCustomEffect != null ->
                                                "正在编辑：${activeCustomEffect.name}"
                                            state.activeSourceType == SoundEffectSourceType.CUSTOM_EQ ->
                                                "自定义均衡 · 未命名调音"
                                            else -> "自制专属音效工坊"
                                        },
                                        color = primaryText,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 14.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (state.isAbBypassActive) ConceptAmberAccent.copy(alpha = 0.20f)
                                        else if (state.activeSourceType == SoundEffectSourceType.CUSTOM_EQ) ConceptCyanAccent.copy(alpha = 0.16f)
                                        else elevatedBg
                                    ) {
                                        Text(
                                            text = when {
                                                state.isAbBypassActive -> "原音直通"
                                                state.activeSourceType == SoundEffectSourceType.CUSTOM_EQ -> "已生效"
                                                else -> "待调节"
                                            },
                                            color = when {
                                                state.isAbBypassActive -> ConceptAmberAccent
                                                state.activeSourceType == SoundEffectSourceType.CUSTOM_EQ -> ConceptCyanAccent
                                                else -> subText
                                            },
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            softWrap = false,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = if (state.activeSourceType != SoundEffectSourceType.CUSTOM_EQ && state.isEnabled) {
                                        "拖动下方均衡推杆或选用起步曲线，将切换为自制音效（不影响原「${state.activeDisplayName}」）"
                                    } else {
                                        "调出满意的频响曲线后，可命名保存到「音效中心 → 我的」随时切换"
                                    },
                                    color = subText,
                                    fontSize = 11.sp,
                                    lineHeight = 15.5.sp,
                                    maxLines = 2
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(11.dp),
                                color = ConceptPrimary,
                                modifier = Modifier
                                    .weight(1.35f)
                                    .softCardClickable(shape = RoundedCornerShape(11.dp)) {
                                        draftEffectName = activeCustomEffect?.name
                                            ?: "我的专属调音 ${state.savedCustomEffects.size + 1}"
                                        showSaveDialog = true
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.BookmarkAdd,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = if (activeCustomEffect != null) "更新/另存音效" else "保存为我的音效",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        softWrap = false,
                                        maxLines = 1
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(11.dp),
                                color = if (state.isAbBypassActive) ConceptAmberAccent else elevatedBg,
                                modifier = Modifier
                                    .weight(0.85f)
                                    .softCardClickable(shape = RoundedCornerShape(11.dp)) {
                                        AudioEffectManager.setAbBypassActive(!state.isAbBypassActive)
                                    }
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (state.isAbBypassActive) "A/B: 原音" else "A/B 对比",
                                        color = if (state.isAbBypassActive) Color(0xFF0A1018) else primaryText,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        softWrap = false,
                                        maxLines = 1
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(11.dp),
                                color = ConceptPrimary.copy(alpha = 0.13f),
                                modifier = Modifier
                                    .weight(0.65f)
                                    .softCardClickable(shape = RoundedCornerShape(11.dp)) {
                                        AudioEffectManager.resetPeqOnly()
                                        Toast.makeText(context, "已将 10 段均衡曲线归零", Toast.LENGTH_SHORT).show()
                                    }
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "归零",
                                        color = ConceptPrimary,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        softWrap = false,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. 实时 64-Bit 频响曲线 + 5 款实验室起步参考曲线
            item(key = "peq_curve_and_targets") {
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
                            Text(
                                text = "实时频响曲线",
                                color = primaryText,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 15.sp,
                                maxLines = 1
                            )
                            val hpfInfo = if (state.highPassCutoffHz >= 20) " · HPF ${state.highPassCutoffHz}Hz" else ""
                            val lpfInfo = if (state.lowPassCutoffHz < 19500) String.format(Locale.getDefault(), " · LPF %.1fkHz", state.lowPassCutoffHz / 1000f) else ""
                            Text(
                                text = "前置 ${String.format(Locale.getDefault(), "%+.1fdB", state.preampGainDb)}$hpfInfo$lpfInfo",
                                color = subText,
                                fontSize = 11.sp,
                                softWrap = false,
                                maxLines = 1
                            )
                        }

                        EqFrequencyResponseCurveCanvas(
                            state = state,
                            tenBandLevels = effectiveCurveBands,
                            preampDb = state.preampGainDb,
                            enabled = state.isEnabled && !state.isAbBypassActive,
                            selectedBandIndex = selectedBandIdx,
                            onSelectBand = { AudioEffectManager.setSelectedPeqBandIndex(it) }
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "实验室起步参考曲线",
                                color = primaryText,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "快速找个好底子再精调",
                                color = subText,
                                fontSize = 10.5.sp
                            )
                        }

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(AudiophileTargetCurve.entries) { target ->
                                val isMatched = state.activeSourceType == SoundEffectSourceType.CUSTOM_EQ &&
                                    state.tenBandLevels == target.tenBandMb &&
                                    state.tenBandFilterTypes == target.tenBandTypes
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isMatched) VipGold.copy(alpha = 0.22f) else elevatedBg,
                                    modifier = Modifier.softCardClickable(shape = RoundedCornerShape(12.dp)) {
                                        AudioEffectManager.applyAudiophileTargetCurve(target)
                                        Toast.makeText(context, "已载入起步曲线「${target.label}」", Toast.LENGTH_SHORT).show()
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
                    }
                }
            }

            // 3. 10 段直观推杆矩阵（标注通俗四大频区指引：超低音 / 低频厚度 / 人声核心 / 高频细节）
            item(key = "peq_ten_band_faders") {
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
                                maxLines = 1
                            )
                            Text(
                                text = "上下拖动自由塑形",
                                color = subText,
                                fontSize = 11.sp,
                                softWrap = false,
                                maxLines = 1
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // 通俗四大频段区域指引条（小白一眼看懂每段管什么）
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            BandRegionTag("超低音", ConceptCoralAccent, Modifier.weight(2f))
                            BandRegionTag("低频厚度", ConceptAmberAccent, Modifier.weight(2f))
                            BandRegionTag("人声核心", ConceptPrimary, Modifier.weight(3f))
                            BandRegionTag("高频细节", ConceptCyanAccent, Modifier.weight(3f))
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        val tenBands = state.tenBandLevels.let {
                            if (it.size == 10) it else List(10) { 0 }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            tenBands.forEachIndexed { index, level ->
                                val isBandSelected = index == selectedBandIdx
                                val bandType = state.tenBandFilterTypes.getOrElse(index) { PeqFilterType.PEAK }
                                val bandAccent = if (isBandSelected) ConceptCyanAccent else ConceptPrimary
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (isBandSelected) bandAccent.copy(alpha = 0.10f) else Color.Transparent)
                                        .softClickable { AudioEffectManager.setSelectedPeqBandIndex(index) }
                                        .padding(vertical = 4.dp)
                                ) {
                                    val dbVal = level / 100f
                                    Text(
                                        text = if (level > 0) String.format(Locale.getDefault(), "+%.1f", dbVal)
                                        else if (level < 0) String.format(Locale.getDefault(), "%.1f", dbVal)
                                        else "0.0",
                                        color = if (isBandSelected) bandAccent else if (level != 0) ConceptPrimary else subText,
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
                                            .background(if (isBandSelected) bandAccent.copy(alpha = 0.18f) else elevatedBg),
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
                                        color = if (isBandSelected) bandAccent else subText,
                                        fontSize = 9.5.sp,
                                        fontWeight = if (isBandSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                        softWrap = false,
                                        maxLines = 1
                                    )
                                    if (proPeqExpanded || bandType != PeqFilterType.PEAK) {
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
                    }
                }
            }

            // 4. 我的已存自制音效（与音效中心「我的」实时同步）
            item(key = "peq_saved_custom_effects") {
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
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "我的自制音效",
                                    color = primaryText,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 15.sp,
                                    maxLines = 1
                                )
                                Text(
                                    text = if (state.savedCustomEffects.isEmpty()) {
                                        "保存后将同步出现在「音效中心 → 我的」快捷选用"
                                    } else {
                                        "已保存 ${state.savedCustomEffects.size} 套，点击立即启用"
                                    },
                                    color = subText,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (state.savedCustomEffects.isNotEmpty() || state.customPeqSlots.isNotEmpty()) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = ConceptCoralAccent.copy(alpha = 0.14f),
                                    modifier = Modifier.softCardClickable(shape = RoundedCornerShape(8.dp)) {
                                        AudioEffectManager.clearAllCustomPeqSlots()
                                        Toast.makeText(context, "已清空全部自制音效存档", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Text(
                                        text = "清空全部",
                                        color = ConceptCoralAccent,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        softWrap = false,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.5.dp)
                                    )
                                }
                            }
                        }

                        if (state.savedCustomEffects.isEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = elevatedBg,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                        draftEffectName = "我的专属调音 1"
                                        showSaveDialog = true
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AddCircleOutline,
                                        contentDescription = null,
                                        tint = ConceptPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "将当前曲线保存为我的第一套自制音效",
                                        color = ConceptPrimary,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        } else {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                items(state.savedCustomEffects, key = { it.id }) { custom ->
                                    val isCurrent = state.isEnabled &&
                                        state.activeSourceType == SoundEffectSourceType.CUSTOM_EQ &&
                                        state.activeCustomEffectId == custom.id
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (isCurrent) ConceptPrimary.copy(alpha = 0.18f) else elevatedBg
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.softClickable {
                                                    AudioEffectManager.loadSavedCustomEffect(custom.id)
                                                    Toast.makeText(context, "已启用自制音效「${custom.name}」", Toast.LENGTH_SHORT).show()
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Equalizer,
                                                    contentDescription = null,
                                                    tint = if (isCurrent) ConceptPrimary else ConceptCyanAccent,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = custom.name,
                                                    color = if (isCurrent) ConceptPrimary else primaryText,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.Bold,
                                                    maxLines = 1
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(4.dp))
                                            IconButton(
                                                onClick = {
                                                    if (custom.id.startsWith("legacy_slot_")) {
                                                        val slotIdx = custom.id.removePrefix("legacy_slot_").toIntOrNull()
                                                        if (slotIdx != null) {
                                                            AudioEffectManager.deleteCustomPeqSlot(slotIdx)
                                                        } else {
                                                            AudioEffectManager.deleteSavedCustomEffect(custom.id)
                                                        }
                                                    } else {
                                                        AudioEffectManager.deleteSavedCustomEffect(custom.id)
                                                    }
                                                    Toast.makeText(context, "已删除「${custom.name}」", Toast.LENGTH_SHORT).show()
                                                },
                                                modifier = Modifier.size(26.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = "删除 ${custom.name}",
                                                    tint = subText,
                                                    modifier = Modifier.size(14.dp)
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

            // 5. 「专业参量精调」折叠卡（默认收起，完整保留 0.1dB / 滤波器拓扑 / 频点 / Q / HPF-LPF / Preamp / 平衡 / 防破音）
            item(key = "peq_professional_advanced") {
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
                                .softRowClickable { proPeqExpanded = !proPeqExpanded }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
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
                                        .background(ConceptCyanAccent.copy(alpha = 0.15f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.GraphicEq,
                                        contentDescription = null,
                                        tint = ConceptCyanAccent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "专业参量精调",
                                        color = primaryText,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 15.sp,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = "0.1dB 精调 · 滤波器拓扑 · Q 值频点 · 高低通 · 前置与平衡",
                                        color = subText,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = if (proPeqExpanded) "收起" else "展开",
                                    color = ConceptPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    softWrap = false,
                                    maxLines = 1
                                )
                                Spacer(modifier = Modifier.width(2.dp))
                                Icon(
                                    imageVector = Icons.Rounded.ExpandMore,
                                    contentDescription = if (proPeqExpanded) "收起专业参量" else "展开专业参量",
                                    tint = ConceptPrimary,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .graphicsLayer { rotationZ = proChevronRotation }
                                )
                            }
                        }

                        SmoothCollapsibleSectionContainer(expanded = proPeqExpanded) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                HorizontalDivider(color = primaryText.copy(alpha = 0.07f))

                                // 单频段发烧级参量精调工作台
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

                                        LazyRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            items(PeqFilterType.entries) { fType ->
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

                                // 高低通滤波与母带增益控制
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "高低通滤波与母带增益",
                                        color = primaryText,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.5.sp,
                                        maxLines = 1,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (abs(state.channelBalance) > 0.02f || abs(state.preampGainDb) > 0.05f || state.highPassCutoffHz > 0 || state.lowPassCutoffHz < 20000) {
                                        Surface(
                                            shape = RoundedCornerShape(9.dp),
                                            color = ConceptPrimary.copy(alpha = 0.14f),
                                            modifier = Modifier.softCardClickable(shape = RoundedCornerShape(9.dp)) {
                                                AudioEffectManager.setPreampGainDb(0f)
                                                AudioEffectManager.setChannelBalance(0f)
                                                AudioEffectManager.setHighPassCutoffHz(0)
                                                AudioEffectManager.setLowPassCutoffHz(20000)
                                            }
                                        ) {
                                            Text(
                                                text = "参数归零",
                                                color = ConceptPrimary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                softWrap = false,
                                                maxLines = 1,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.5.dp)
                                            )
                                        }
                                    }
                                }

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

                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 4.dp),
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
                                            .padding(end = 10.dp)
                                    ) {
                                        Text(
                                            text = "双声道耦合真包络防削波保护",
                                            color = primaryText,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "智能峰值余量校准 + 双声道平滑包络控峰，彻底杜绝破音",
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
                }
            }
        }

        // 无边框不透明「保存为我的音效」页内居中命名浮层（零原生 ModalBottomSheet / DropdownMenu）
        if (showSaveDialog) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(20f)
                    .background(Color.Black.copy(alpha = if (isDark) 0.54f else 0.32f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { showSaveDialog = false }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 24.dp)
                        .widthIn(max = 400.dp)
                        .fillMaxWidth()
                        .conceptSoftPopupShadow(cornerRadius = 24.dp, isDark = isDark)
                ) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = conceptSheetContainerColor(),
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            )
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text(
                                text = "保存为我的音效",
                                color = primaryText,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "起一个好记的名字，保存后可在「音效中心 → 我的」随时切换使用",
                                color = subText,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                            TextField(
                                value = draftEffectName,
                                onValueChange = { if (it.length <= 24) draftEffectName = it },
                                singleLine = true,
                                placeholder = { Text("例如：深夜人声、通勤重低音", fontSize = 13.sp) },
                                shape = RoundedCornerShape(14.dp),
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = elevatedBg,
                                    unfocusedContainerColor = elevatedBg,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                    cursorColor = ConceptPrimary
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = elevatedBg,
                                    modifier = Modifier
                                        .weight(1f)
                                        .softCardClickable(shape = RoundedCornerShape(12.dp)) {
                                            showSaveDialog = false
                                        }
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 11.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "取消",
                                            color = subText,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }

                                if (activeCustomEffect != null) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = ConceptPrimary.copy(alpha = 0.16f),
                                        modifier = Modifier
                                            .weight(1f)
                                            .softCardClickable(shape = RoundedCornerShape(12.dp)) {
                                                val saved = AudioEffectManager.saveNamedCustomEffect(
                                                    name = draftEffectName,
                                                    overwriteId = activeCustomEffect.id
                                                )
                                                showSaveDialog = false
                                                Toast.makeText(context, "已更新「${saved.name}」", Toast.LENGTH_SHORT).show()
                                            }
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(vertical = 11.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "覆盖更新",
                                                color = ConceptPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                        }
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = ConceptPrimary,
                                    modifier = Modifier
                                        .weight(1f)
                                        .softCardClickable(shape = RoundedCornerShape(12.dp)) {
                                            val saved = AudioEffectManager.saveNamedCustomEffect(
                                                name = draftEffectName,
                                                overwriteId = null
                                            )
                                            showSaveDialog = false
                                            Toast.makeText(context, "已保存至我的音效「${saved.name}」", Toast.LENGTH_SHORT).show()
                                        }
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 11.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (activeCustomEffect != null) "另存新建" else "保存",
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.ExtraBold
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

@Composable
private fun BandRegionTag(
    label: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = accent.copy(alpha = 0.11f),
        modifier = modifier
    ) {
        Text(
            text = label,
            color = accent,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            softWrap = false,
            maxLines = 1,
            modifier = Modifier.padding(vertical = 3.5.dp, horizontal = 2.dp)
        )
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

            drawPath(path = fillPath, brush = fillBrush)
            drawPath(
                path = strokePath,
                brush = strokeBrush,
                style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
            )

            val haloR = 7.5.dp.toPx()
            val selDotR = 4.4.dp.toPx()
            val dotR = 3.2.dp.toPx()
            val innerR = 1.8.dp.toPx()
            for (idx in 0 until 10) {
                val fc = bandFreqsHz[idx]
                val logXFrac = ((kotlin.math.ln(fc) - PEQ_MIN_LOG_FREQ) / logRange).toFloat().coerceIn(0.02f, 0.98f)
                val nodeDb = (bandMagsDb[idx] + preampOffset).coerceIn(-14f, 14f)
                val pt = Offset(x = w * logXFrac, y = midY - nodeDb * yScale)
                val isSel = idx == selectedBandIndex
                if (isSel) {
                    drawCircle(color = ConceptCyanAccent.copy(alpha = 0.32f), radius = haloR, center = pt)
                }
                drawCircle(color = if (isSel) ConceptCyanAccent else Color.White, radius = if (isSel) selDotR else dotR, center = pt)
                drawCircle(color = if (isSel) Color(0xFF0A1018) else lineColor, radius = innerR, center = pt)
            }
        }
    }
}
