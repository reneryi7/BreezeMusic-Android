package com.concept.music.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.ui.theme.*
import com.concept.music.ui.viewmodel.BLUETOOTH_LYRIC_OFFSET_MAX_MS
import com.concept.music.ui.viewmodel.BLUETOOTH_LYRIC_OFFSET_MIN_MS
import kotlin.math.roundToInt

@Composable
internal fun LyricOffsetCustomInputDialog(
    title: String,
    directionHint: String,
    currentMs: Long,
    minMs: Long,
    maxMs: Long,
    accentColor: Color = ConceptPrimary,
    onConfirm: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    var inputText by remember(currentMs) { mutableStateOf(currentMs.toString()) }
    val parsed = inputText.trim().toLongOrNull()
    val isOutOfRange = parsed != null && (parsed < minMs || parsed > maxMs)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = conceptSheetContainerColor(),
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = title,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 16.5.sp
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = directionHint,
                    fontSize = 12.sp,
                    lineHeight = 16.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { raw ->
                        val cleaned = raw.filterIndexed { index, c ->
                            c.isDigit() || (index == 0 && (c == '-' || c == '+'))
                        }
                        if (cleaned.length <= 7) {
                            inputText = cleaned
                        }
                    },
                    singleLine = true,
                    label = { Text("偏移毫秒 (${minMs} ~ +${maxMs} ms)") },
                    suffix = { Text("ms", fontWeight = FontWeight.Bold) },
                    isError = inputText.isNotBlank() && (parsed == null || isOutOfRange),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                if (isOutOfRange) {
                    Text(
                        text = "请输入 $minMs 到 +$maxMs 之间的整数毫秒值",
                        fontSize = 11.5.sp,
                        color = ConceptCoralAccent
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = parsed != null && !isOutOfRange,
                onClick = {
                    if (parsed != null) {
                        onConfirm(parsed.coerceIn(minMs, maxMs))
                        onDismiss()
                    }
                }
            ) {
                Text("应用", color = accentColor, fontWeight = FontWeight.ExtraBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BluetoothLyricCompensationSection(
    enabled: Boolean,
    offsetMs: Long,
    isBluetoothConnected: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onOffsetChange: (Long) -> Unit
) {
    var showCustomInput by remember { mutableStateOf(false) }
    var showMorePresets by rememberSaveable { mutableStateOf(false) }

    val isEnBt = com.concept.music.util.LocalIsEnglishUi.current
    SettingToggleRow(
        title = if (isEnBt) "Bluetooth Lyric Sync" else "蓝牙耳机/音箱歌词延迟校准",
        subtitle = if (isEnBt) "" else "连接蓝牙耳机或音箱时自动校准歌词时间，断开蓝牙自动恢复；车载中控延迟请在「车载互联」中单独调节",
        checked = enabled,
        onCheckedChange = onEnabledChange
    )

    if (enabled) {
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isEnBt) {
                    if (isBluetoothConnected) "Bluetooth connected · Active" else "Bluetooth disconnected"
                } else {
                    if (isBluetoothConnected) "蓝牙设备已连接 · 校准生效中" else "当前未连接蓝牙 · 连接后自动生效"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (isBluetoothConnected) ConceptCyanAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = ConceptPrimary.copy(alpha = 0.14f),
                modifier = Modifier.softCardClickable(
                    shape = RoundedCornerShape(10.dp),
                    onClick = { showCustomInput = true }
                )
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "${if (offsetMs > 0) "+" else ""}${offsetMs} ms",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.ExtraBold,
                            color = ConceptPrimary
                        ),
                        maxLines = 1,
                        softWrap = false
                    )
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "手动输入毫秒",
                        tint = ConceptPrimary,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }

        if (!isEnBt) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "歌词比声音快请往左调（负值），歌词比声音慢请往右调（正值）；点击右侧数值可手动输入",
                style = MaterialTheme.typography.bodySmall,
                fontSize = 11.sp,
                lineHeight = 15.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Slider(
            value = offsetMs.toFloat().coerceIn(
                BLUETOOTH_LYRIC_OFFSET_MIN_MS.toFloat(),
                BLUETOOTH_LYRIC_OFFSET_MAX_MS.toFloat()
            ),
            onValueChange = { raw ->
                val stepped = ((raw / 50f).roundToInt() * 50L).coerceIn(
                    BLUETOOTH_LYRIC_OFFSET_MIN_MS,
                    BLUETOOTH_LYRIC_OFFSET_MAX_MS
                )
                onOffsetChange(stepped)
            },
            valueRange = BLUETOOTH_LYRIC_OFFSET_MIN_MS.toFloat()..BLUETOOTH_LYRIC_OFFSET_MAX_MS.toFloat(),
            colors = SliderDefaults.colors(thumbColor = ConceptPrimary, activeTrackColor = ConceptPrimary)
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ConceptBorderlessChoicePill(
                selected = false,
                label = if (isEnBt) "-100ms" else "延后 100ms",
                accentColor = ConceptPrimary,
                onClick = { onOffsetChange(offsetMs - 100L) }
            )
            ConceptBorderlessChoicePill(
                selected = offsetMs == -200L,
                label = if (isEnBt) "Default -200ms" else "默认 -200ms",
                accentColor = ConceptPrimary,
                onClick = { onOffsetChange(-200L) }
            )
            ConceptBorderlessChoicePill(
                selected = false,
                label = if (isEnBt) "+100ms" else "提前 100ms",
                accentColor = ConceptPrimary,
                onClick = { onOffsetChange(offsetMs + 100L) }
            )
            ConceptBorderlessChoicePill(
                selected = showMorePresets,
                label = if (isEnBt) {
                    if (showMorePresets) "Less" else "More Presets"
                } else {
                    if (showMorePresets) "收起更多档位" else "精细微调与常用档位"
                },
                accentColor = ConceptCyanAccent,
                leadingIcon = if (showMorePresets) Icons.Rounded.ExpandLess else Icons.Rounded.Tune,
                onClick = { showMorePresets = !showMorePresets }
            )
        }

        AnimatedVisibility(
            visible = showMorePresets,
            enter = expandVertically(animationSpec = tween(220)) + fadeIn(animationSpec = tween(180)),
            exit = shrinkVertically(animationSpec = tween(200)) + fadeOut(animationSpec = tween(150))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ConceptBorderlessChoicePill(
                        selected = false,
                        label = "延后 200ms",
                        accentColor = ConceptPrimary,
                        onClick = { onOffsetChange(offsetMs - 200L) }
                    )
                    ConceptBorderlessChoicePill(
                        selected = false,
                        label = "延后 50ms",
                        accentColor = ConceptPrimary,
                        onClick = { onOffsetChange(offsetMs - 50L) }
                    )
                    ConceptBorderlessChoicePill(
                        selected = false,
                        label = "提前 50ms",
                        accentColor = ConceptPrimary,
                        onClick = { onOffsetChange(offsetMs + 50L) }
                    )
                    ConceptBorderlessChoicePill(
                        selected = false,
                        label = "提前 200ms",
                        accentColor = ConceptPrimary,
                        onClick = { onOffsetChange(offsetMs + 200L) }
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(-2000L, -1000L, -500L, -250L, 0L, 500L, 1000L).forEach { presetMs ->
                        ConceptBorderlessChoicePill(
                            selected = offsetMs == presetMs,
                            label = if (presetMs > 0) "+${presetMs}ms" else "${presetMs}ms",
                            accentColor = ConceptCyanAccent,
                            onClick = { onOffsetChange(presetMs) }
                        )
                    }
                }
            }
        }
    }

    if (showCustomInput) {
        LyricOffsetCustomInputDialog(
            title = "手动设置蓝牙延迟校准",
            directionHint = "声音慢/歌词偏快请填负数（如 -800 延后歌词等待声音）；歌词偏慢请填正数（如 +500 提前歌词）。",
            currentMs = offsetMs,
            minMs = BLUETOOTH_LYRIC_OFFSET_MIN_MS,
            maxMs = BLUETOOTH_LYRIC_OFFSET_MAX_MS,
            accentColor = ConceptPrimary,
            onConfirm = onOffsetChange,
            onDismiss = { showCustomInput = false }
        )
    }
}

@Composable
internal fun SettingsGroupHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium.copy(
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp
        ),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp)
    )
}

/**
 * 顶部轻量无边框设置搜索栏：
 * 支持按中文功能名、常用口语同义词与英文缩写实时检索全站设置并一键直达。
 */
@Composable
internal fun SettingsSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = conceptFloatingCardColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 0.dp,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = "搜索设置",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                modifier = Modifier.size(19.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = com.concept.music.util.breezeText(
                            "搜索设置，如 黑胶、音质、定时、蓝牙延迟…",
                            "Search settings (language, crossfade, EQ…)"
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        fontSize = 13.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(ConceptPrimary),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (query.isNotEmpty()) {
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                        .softCardClickable(shape = CircleShape) { onQueryChange("") },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "清空搜索",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

/**
 * M3 Inset-Grouped 统一分组容器：
 * 将同一语义分组的若干设置入口合入单个圆角表面块中，大幅提升扫读效率并消除独立大卡片堆叠造成的屏效浪费。
 */
@Composable
internal fun SettingsGroupedCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = conceptFloatingCardColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 0.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
internal fun SettingsGroupedDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 64.dp, end = 16.dp),
        thickness = 0.6.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
    )
}

@Composable
internal fun SettingsGroupedMenuRow(
    category: SettingsCategory,
    icon: ImageVector,
    accentColor: Color,
    statusText: String,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    val rowBg = if (selected) {
        accentColor.copy(alpha = 0.14f)
    } else {
        Color.Transparent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accentColor.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = category.title,
                tint = accentColor,
                modifier = Modifier.size(19.dp)
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        val isEnRow = com.concept.music.util.LocalIsEnglishUi.current
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (isEnRow) category.englishTitle else category.title,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            if (!isEnRow) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = category.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.8.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        if (statusText.isNotBlank()) {
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelMedium,
                color = accentColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = if (isEnRow) 136.dp else 112.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = "进入${category.title}",
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
internal fun SettingsSearchResultRow(
    entry: SettingsSearchEntry,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(entry.accentColor.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = entry.icon,
                contentDescription = entry.title,
                tint = entry.accentColor,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        val isEnSearchRow = com.concept.music.util.LocalIsEnglishUi.current
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (isEnSearchRow) entry.englishTitle else entry.title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.2.sp
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!isEnSearchRow) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = entry.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = if (isEnSearchRow) entry.englishBreadcrumb else entry.breadcrumb,
                style = MaterialTheme.typography.labelSmall,
                color = entry.accentColor,
                fontSize = 10.8.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = "跳转至${entry.title}",
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
internal fun SettingsMenuEntryCard(
    category: SettingsCategory,
    icon: ImageVector,
    accentColor: Color,
    statusText: String,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    val containerBg = if (selected) {
        accentColor.copy(alpha = 0.16f).compositeOver(conceptFloatingCardColor())
    } else {
        conceptFloatingCardColor()
    }
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = containerBg,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .softCardClickable(shape = RoundedCornerShape(22.dp), onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accentColor.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = category.title,
                    tint = accentColor,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = category.title,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.5.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = category.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            if (statusText.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = accentColor.copy(alpha = 0.13f)
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = accentColor,
                        fontSize = 11.2.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .widthIn(max = 108.dp)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = "进入${category.title}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * 现代无边框色阶选择胶囊 (ConceptBorderlessChoicePill)：
 * - 彻底摒弃传统 FilterChip / AssistChip 的生硬 1dp 外边框线；
 * - 采用柔和色阶背景填充 + 选中态呼吸圆点指示器 + `softCardClickable` 弹性按压缩放回弹。
 */
@Composable
internal fun ConceptBorderlessChoicePill(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = ConceptPrimary,
    leadingIcon: ImageVector? = null
) {
    val containerColor by androidx.compose.animation.animateColorAsState(
        targetValue = if (selected) {
            accentColor.copy(alpha = 0.18f)
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.055f)
        },
        animationSpec = tween(durationMillis = 180),
        label = "pillContainerColor"
    )
    val contentColor by androidx.compose.animation.animateColorAsState(
        targetValue = if (selected) {
            accentColor
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(durationMillis = 180),
        label = "pillContentColor"
    )

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier.softCardClickable(
            shape = RoundedCornerShape(12.dp),
            pressScale = 0.93f,
            onClick = onClick
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
            } else if (selected) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = label,
                fontSize = 12.2.sp,
                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * 现代无边框色阶操作按钮 (ConceptTonalActionButton)：
 * - 替代生硬的 OutlinedButton，使用主题色半透明柔光底座承载图标与文案，支持物理弹性按压反馈。
 */
@Composable
internal fun ConceptTonalActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = ConceptPrimary,
    icon: ImageVector? = null
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = accentColor.copy(alpha = 0.14f),
        contentColor = accentColor,
        modifier = modifier.softCardClickable(
            shape = RoundedCornerShape(12.dp),
            pressScale = 0.94f,
            onClick = onClick
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
            }
            Text(
                text = text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = accentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    thumbColor: Color = ConceptPrimary,
    englishTitle: String? = null
) {
    val displayTitle = if (com.concept.music.util.LocalIsEnglishUi.current && !englishTitle.isNullOrBlank()) {
        englishTitle
    } else {
        title
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                role = androidx.compose.ui.semantics.Role.Switch,
                onClick = { onCheckedChange(!checked) }
            )
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = displayTitle,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
            )
            if (subtitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 16.sp
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = thumbColor)
        )
    }
}

@Composable
internal fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    englishTitle: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val displaySectionTitle = if (com.concept.music.util.LocalIsEnglishUi.current && !englishTitle.isNullOrBlank()) {
        englishTitle
    } else {
        title
    }
    val sectionAccent = when {
        title.contains("外观") || title.contains("主题") || title.contains("视觉") ||
            title.contains("Language") || title.contains("Theme") || title.contains("Visuals") -> ConceptVioletAccent
        title.contains("推荐") || title.contains("语种") || title.contains("画像") || title.contains("口味") -> ConceptMintAccent
        title.contains("曲风") -> ConceptVioletAccent
        title.contains("屏蔽") -> ConceptCoralAccent
        title.contains("音质") || title.contains("音效") || title.contains("Audio") || title.contains("Quality") -> ConceptMintAccent
        title.contains("歌词") || title.contains("蓝牙") || title.contains("曲库") || title.contains("Lyrics") || title.contains("Bluetooth") || title.contains("Local") -> ConceptCyanAccent
        title.contains("外设") || title.contains("焦点") || title.contains("声音共存") || title.contains("耳机") || title.contains("播放") || title.contains("后台") ||
            title.contains("Playback") || title.contains("Focus") || title.contains("Headset") || title.contains("Speed") -> ConceptCoralAccent
        title.contains("缓存") || title.contains("存储") || title.contains("Storage") || title.contains("Cache") -> ConceptAmberAccent
        title.contains("反馈") || title.contains("Issue") || title.contains("规范") -> ConceptRoseAccent
        else -> ConceptPrimary
    }
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = conceptFloatingCardColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .width(3.5.dp)
                        .height(16.dp)
                        .clip(CircleShape)
                        .background(sectionAccent)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = sectionAccent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = displaySectionTitle,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp
                    )
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            content()
        }
    }
}
