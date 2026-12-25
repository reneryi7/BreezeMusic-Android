package com.concept.music.ui.components

import android.widget.Toast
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
import com.concept.music.service.SoundEffectSourceType
import com.concept.music.ui.theme.*
import java.util.Locale
import kotlin.math.abs

/**
 * 调音台 · 声场调音 (`AcousticFieldTuningTab`)：
 * - 明确职责边界：只对当前所选音效（官方 .irs / 耳机 / 内置 / 自制）进行二次修饰微调，绝不篡改当前音效名称；
 * - 小白一看就懂的核心高频项默认前置（音效浓度、低音力度、人声清晰、空间环绕、音色冷暖、空间混响）；
 * - 发烧友级底层声学参数完整保留在默认收起的「专业声学进阶」折叠卡内，零能力丢失。
 */
@Composable
internal fun AcousticFieldTuningTab(
    state: AudioEffectState
) {
    val context = LocalContext.current
    val cardBg = conceptFloatingCardColor()
    val elevatedBg = conceptElevatedSurfaceColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    val toneWarmthBalance = remember(state.analogWarmthStrength, state.trebleAirStrength) {
        AudioEffectManager.computeToneWarmthBalance(state)
    }

    val chevronRotation by animateFloatAsState(
        targetValue = if (advancedExpanded) 180f else 0f,
        animationSpec = ConceptMotion.expressiveSpring(),
        label = "acousticAdvChevron"
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. 顶部职责锚点横条：「正在微调：XXX」+「已微调」胶囊 +「还原默认」
        item(key = "acoustic_context_banner") {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = cardBg,
                contentColor = primaryText,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (state.isEnabled) "正在微调：${state.activeDisplayName}" else "直通原声",
                                color = primaryText,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (state.isSoundFieldModified) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = ConceptCyanAccent.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = "已微调",
                                        color = ConceptCyanAccent,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        softWrap = false,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = when {
                                !state.isEnabled -> "滑动任意参数将自动启用音效并实时生效"
                                state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE ->
                                    "声场调节仅修饰当前官方音效听感，不会替换或覆盖原音效"
                                state.activeSourceType == SoundEffectSourceType.CUSTOM_EQ ->
                                    "声场调节叠加在你的自制均衡之上，不会改动 10 段曲线"
                                else -> "声场调节仅微调当前音效的空间与氛围，还原即可恢复默认"
                            },
                            color = subText,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            maxLines = 2
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ConceptPrimary.copy(alpha = if (state.isSoundFieldModified) 0.18f else 0.10f),
                        modifier = Modifier.softCardClickable(shape = RoundedCornerShape(10.dp)) {
                            AudioEffectManager.resetSoundFieldToCurrentBaseline()
                            Toast.makeText(context, "已还原当前音效的默认声场参数", Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Text(
                            text = "还原默认",
                            fontSize = 12.sp,
                            color = ConceptPrimary,
                            fontWeight = FontWeight.ExtraBold,
                            softWrap = false,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }

        // 2. 核心直观微调卡（大白话命名 + 一句话效果说明）
        item(key = "acoustic_core_controls") {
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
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
                                text = "直观听感微调",
                                color = primaryText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1
                            )
                            Text(
                                text = "拖动滑杆即时微调当前音效的低音、人声、空间与音色",
                                color = subText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // 仅当当前启用官方 `.irs` 卷积音效时，首项置顶展示「音效浓度」
                    if (state.isOfficialIrsActive) {
                        FriendlyParameterSlider(
                            title = "音效浓度",
                            hint = "控制官方原生卷积音效的混合浓淡，85% 还原最自然",
                            valueText = "${state.irsWetMix / 10}%",
                            value = state.irsWetMix.toFloat(),
                            valueRange = 0f..1000f,
                            accentColor = VipGold,
                            onValueChange = { AudioEffectManager.setIrsWetMix(it.toInt()) }
                        )
                    }

                    FriendlyParameterSlider(
                        title = "低音力度",
                        hint = "让鼓点与低频更饱满有力，235Hz 自动净空防浑浊",
                        valueText = "${state.bassBoostStrength / 10}%",
                        value = state.bassBoostStrength.toFloat(),
                        valueRange = 0f..1000f,
                        accentColor = ConceptCoralAccent,
                        onValueChange = { AudioEffectManager.setBassBoostStrength(it.toInt()) }
                    )

                    FriendlyParameterSlider(
                        title = "人声清晰",
                        hint = "让歌手人声更靠前、更通透，减少伴奏发闷",
                        valueText = "${state.vocalClarityStrength / 10}%",
                        value = state.vocalClarityStrength.toFloat(),
                        valueRange = 0f..1000f,
                        accentColor = ConceptPrimary,
                        onValueChange = { AudioEffectManager.setVocalClarityStrength(it.toInt()) }
                    )

                    FriendlyParameterSlider(
                        title = "空间环绕",
                        hint = "拓宽左右横向声场，减轻耳机头中压迫感",
                        valueText = "${state.virtualizerStrength / 10}%",
                        value = state.virtualizerStrength.toFloat(),
                        valueRange = 0f..1000f,
                        accentColor = ConceptCyanAccent,
                        onValueChange = { AudioEffectManager.setVirtualizerStrength(it.toInt()) }
                    )

                    // 音色冷暖双向直观滑杆：清亮通透 ← 均衡 → 温润醇厚
                    val toneLabel = when {
                        abs(toneWarmthBalance) <= 6 -> "均衡中性"
                        toneWarmthBalance < 0 -> "清亮通透 ${abs(toneWarmthBalance)}%"
                        else -> "温润醇厚 +${toneWarmthBalance}%"
                    }
                    Column(modifier = Modifier.fillMaxWidth()) {
                        FriendlyParameterSlider(
                            title = "音色冷暖",
                            hint = "向左更清澈通透有空气感，向右更黑胶醇厚耐听",
                            valueText = toneLabel,
                            value = toneWarmthBalance.toFloat(),
                            valueRange = -100f..100f,
                            accentColor = if (toneWarmthBalance >= 0) ConceptAmberAccent else ConceptCyanAccent,
                            onValueChange = { AudioEffectManager.setToneWarmthBalance(it.toInt()) }
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("清亮通透", fontSize = 10.sp, color = subText)
                            Text("均衡", fontSize = 10.sp, color = subText)
                            Text("温润醇厚", fontSize = 10.sp, color = subText)
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 2.dp),
                        color = primaryText.copy(alpha = 0.07f)
                    )

                    // 空间混响快捷场景胶囊 + 单杆浓度
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "空间混响",
                                    color = primaryText,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.5.sp,
                                    maxLines = 1
                                )
                                Text(
                                    text = "营造房间、录音棚或音乐大厅的自然空间余韵",
                                    color = subText,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = state.reverbMode.label,
                                color = ConceptVioletAccent,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                softWrap = false,
                                maxLines = 1
                            )
                        }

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

                        SmoothCollapsibleSectionContainer(expanded = state.reverbMode != ReverbMode.NONE) {
                            Column(modifier = Modifier.padding(top = 4.dp)) {
                                ParameterSliderItem(
                                    title = "混响空间浓度",
                                    valueText = "${state.reverbWetMix / 10}%",
                                    value = state.reverbWetMix.toFloat(),
                                    valueRange = 0f..1000f,
                                    enabled = true,
                                    accentColor = ConceptVioletAccent,
                                    onValueChange = { AudioEffectManager.setReverbWetMix(it.toInt()) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. 「专业声学进阶」折叠卡（默认收起，全部发烧级底层参数零丢失）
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
                                    .background(ConceptVioletAccent.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = ConceptVioletAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "专业声学进阶",
                                    color = primaryText,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1
                                )
                                Text(
                                    text = "分频频点 · 交叉馈送 · 360° 轨迹 · 齿音柔化 · 等响度补偿",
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
                                color = ConceptPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                softWrap = false,
                                maxLines = 1
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Icon(
                                imageVector = Icons.Rounded.ExpandMore,
                                contentDescription = if (advancedExpanded) "收起进阶选项" else "展开进阶选项",
                                tint = ConceptPrimary,
                                modifier = Modifier
                                    .size(20.dp)
                                    .graphicsLayer { rotationZ = chevronRotation }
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

                            // 低频分频频点六档网格
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "低频分频谐振中心频点",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = primaryText,
                                    maxLines = 1
                                )
                                Text(
                                    text = "${state.bassCutoffHz} Hz",
                                    fontSize = 11.5.sp,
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
                                modifier = Modifier.fillMaxWidth(),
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
                                title = "低频瞬态弹性冲击",
                                valueText = "${state.bassPunchStrength / 10}%",
                                value = state.bassPunchStrength.toFloat(),
                                valueRange = 0f..1000f,
                                enabled = true,
                                accentColor = ConceptAmberAccent,
                                onValueChange = { AudioEffectManager.setBassPunchStrength(it.toInt()) }
                            )

                            ParameterSliderItem(
                                title = "瞬态微动态与鼓点清晰度",
                                valueText = "${state.transientAttackStrength / 10}%",
                                value = state.transientAttackStrength.toFloat(),
                                valueRange = 0f..1000f,
                                enabled = true,
                                accentColor = ConceptMintAccent,
                                onValueChange = { AudioEffectManager.setTransientAttackStrength(it.toInt()) }
                            )

                            ParameterSliderItem(
                                title = "舞台纵深与前后距离感",
                                valueText = "${state.soundstageDepthStrength / 10}%",
                                value = state.soundstageDepthStrength.toFloat(),
                                valueRange = 0f..1000f,
                                enabled = true,
                                accentColor = ConceptPrimary,
                                onValueChange = { AudioEffectManager.setSoundstageDepthStrength(it.toInt()) }
                            )

                            ParameterSliderItem(
                                title = "Bauer 耳机交叉馈送 (缓解听觉疲劳)",
                                valueText = "${state.crossfeedStrength / 10}%",
                                value = state.crossfeedStrength.toFloat(),
                                valueRange = 0f..1000f,
                                enabled = true,
                                accentColor = ConceptMintAccent,
                                onValueChange = { AudioEffectManager.setCrossfeedStrength(it.toInt()) }
                            )

                            ParameterSliderItem(
                                title = "360° 动态环绕轨迹速率",
                                valueText = if (state.surroundRotationSpeed == 0) "固定声场" else "${state.surroundRotationSpeed}%",
                                value = state.surroundRotationSpeed.toFloat(),
                                valueRange = 0f..100f,
                                enabled = true,
                                accentColor = ConceptVioletAccent,
                                onValueChange = { AudioEffectManager.setSurroundRotationSpeed(it.toInt()) }
                            )

                            if (state.reverbMode != ReverbMode.NONE) {
                                ParameterSliderItem(
                                    title = "混响预延迟 (拉开人声与混响距离)",
                                    valueText = "${state.reverbPreDelayMs} ms",
                                    value = state.reverbPreDelayMs.toFloat(),
                                    valueRange = 0f..80f,
                                    enabled = true,
                                    accentColor = ConceptCyanAccent,
                                    onValueChange = { AudioEffectManager.setReverbPreDelayMs(it.toInt()) }
                                )

                                ParameterSliderItem(
                                    title = "空间高频吸收阻尼",
                                    valueText = "${state.reverbDamping / 10}%",
                                    value = state.reverbDamping.toFloat(),
                                    valueRange = 50f..900f,
                                    enabled = true,
                                    accentColor = ConceptVioletAccent,
                                    onValueChange = { AudioEffectManager.setReverbDamping(it.toInt()) }
                                )
                            }

                            ParameterSliderItem(
                                title = "人声齿音柔化抑制 (6.2kHz)",
                                valueText = "${state.deEsserStrength / 10}%",
                                value = state.deEsserStrength.toFloat(),
                                valueRange = 0f..1000f,
                                enabled = true,
                                accentColor = ConceptCyanAccent,
                                onValueChange = { AudioEffectManager.setDeEsserStrength(it.toInt()) }
                            )

                            ParameterSliderItem(
                                title = "极高频空气泛音 (12kHz+)",
                                valueText = "${state.trebleAirStrength / 10}%",
                                value = state.trebleAirStrength.toFloat(),
                                valueRange = 0f..1000f,
                                enabled = true,
                                accentColor = ConceptVioletAccent,
                                onValueChange = { AudioEffectManager.setTrebleAirStrength(it.toInt()) }
                            )

                            ParameterSliderItem(
                                title = "黑胶与黄金胆机温暖度",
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
                                        .padding(end = 12.dp)
                                ) {
                                    Text(
                                        text = "夜间小音量等响度补偿",
                                        color = primaryText,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "低音量聆听时自动补偿高低频细节 (Fletcher-Munson)",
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
            }
        }
    }
}

@Composable
private fun FriendlyParameterSlider(
    title: String,
    hint: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    accentColor: Color,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            ) {
                Text(
                    text = title,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = hint,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = valueText,
                color = accentColor,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 12.5.sp,
                softWrap = false,
                maxLines = 1
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = accentColor.copy(alpha = 0.16f)
            ),
            modifier = Modifier.height(34.dp)
        )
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
