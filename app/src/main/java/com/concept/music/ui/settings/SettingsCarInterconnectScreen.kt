package com.concept.music.ui.settings

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.service.*
import com.concept.music.ui.components.ConceptAnchoredPopup
import com.concept.music.ui.components.ConceptPopupMenuItemRow
import com.concept.music.ui.theme.*
import java.util.Locale

/**
 * 手机端「车载模式」二级设置面板（极简人性化版）：
 * - 自动识别车机 / 耳机 / 音箱 / 手表并给出恰当响应，无需提前手动加白名单；
 * - 顶部「当前音频设备」卡片支持一键纠偏并永久记住；
 * - 内化方向盘 0ms 直通与导航人声频段避让为默认能力，移除晦涩参数。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsCarInterconnectSection(
    onSyncLyricOffset: () -> Unit = {}
) {
    val context = LocalContext.current
    val carState by CarSessionManager.state.collectAsState()
    val permissionState by AppPermissionManager.state.collectAsState()
    var showRememberedDevices by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        CarSessionManager.init(context)
        if (permissionState.bluetoothCarEnabled && AppPermissionManager.hasBluetoothConnectSystemPermission(context)) {
            CarSessionManager.refreshPairedBluetoothDevices(context)
        }
    }

    val btPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val allGranted = result.values.all { it }
        if (allGranted || AppPermissionManager.hasBluetoothConnectSystemPermission(context)) {
            CarSessionManager.reevaluateActiveConnections(context)
            CarSessionManager.refreshPairedBluetoothDevices(context)
            Toast.makeText(context, "已同步手机已配对蓝牙设备", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "未授予附近蓝牙权限，连接蓝牙时仍会自动识别", Toast.LENGTH_SHORT).show()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 1. 当前音频设备与车载模式总控
        SettingsSectionCard(
            title = "当前设备与车载状态",
            icon = Icons.Rounded.DirectionsCar
        ) {
            val activeSink = carState.currentBluetoothSinks.firstOrNull { !it.isScoOnly }
                ?: carState.currentBluetoothSinks.firstOrNull()
            val activeCategory = activeSink?.let { CarSessionManager.resolveEffectiveCategoryForSink(it) }
                ?: carState.activeBluetoothCategory
            var showCategoryPicker by remember { mutableStateOf(false) }

            val statusBrush = if (carState.isCarModeActive) {
                Brush.horizontalGradient(
                    listOf(
                        ConceptCyanAccent.copy(alpha = 0.20f),
                        ConceptPrimary.copy(alpha = 0.16f)
                    )
                )
            } else {
                Brush.horizontalGradient(
                    listOf(
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.03f)
                    )
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(statusBrush)
                    .padding(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        ) {
                            val devIcon = when {
                                carState.isCarModeActive || activeCategory == BluetoothAudioDeviceCategory.CAR_AUDIO -> Icons.Rounded.DirectionsCar
                                activeCategory == BluetoothAudioDeviceCategory.BLUETOOTH_SPEAKER -> Icons.Rounded.Speaker
                                activeCategory == BluetoothAudioDeviceCategory.WATCH_WEARABLE -> Icons.Rounded.Watch
                                activeCategory == BluetoothAudioDeviceCategory.HEADPHONE_EARBUD -> Icons.Rounded.Headphones
                                else -> Icons.Rounded.Smartphone
                            }
                            Icon(
                                imageVector = devIcon,
                                contentDescription = null,
                                tint = if (carState.isCarModeActive) ConceptCyanAccent else ConceptPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        carState.isCarModeActive -> carState.activeCarDeviceName.ifBlank { "车载模式运行中" }
                                        activeSink != null -> activeSink.displayName
                                        else -> "手机扬声器 / 日常模式"
                                    },
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 14.sp,
                                    color = if (carState.isCarModeActive) ConceptCyanAccent else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = when {
                                        carState.isCarModeActive -> "已自动开启「${carState.cabinAcousticMode.label}」· 下车自动恢复日常音效"
                                        activeCategory != null -> "已自动识别为${activeCategory.label} · ${activeCategory.description}"
                                        else -> "连上车机自动进入车载模式，连上耳机/音箱/手表自动匹配日常响应"
                                    },
                                    fontSize = 11.2.sp,
                                    lineHeight = 15.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (activeSink != null && activeCategory != null) {
                            Box {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = (if (activeCategory == BluetoothAudioDeviceCategory.CAR_AUDIO) ConceptCyanAccent else ConceptPrimary).copy(alpha = 0.16f),
                                    modifier = Modifier.softCardClickable(shape = RoundedCornerShape(10.dp)) {
                                        showCategoryPicker = true
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = activeCategory.shortLabel,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = if (activeCategory == BluetoothAudioDeviceCategory.CAR_AUDIO) ConceptCyanAccent else ConceptPrimary,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                        Icon(
                                            imageVector = Icons.Rounded.ArrowDropDown,
                                            contentDescription = "切换设备类型",
                                            tint = if (activeCategory == BluetoothAudioDeviceCategory.CAR_AUDIO) ConceptCyanAccent else ConceptPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                ConceptAnchoredPopup(
                                    expanded = showCategoryPicker,
                                    onDismissRequest = { showCategoryPicker = false },
                                    width = 236.dp,
                                    anchorOffsetY = 36.dp
                                ) { requestDismiss ->
                                    Column(
                                        modifier = Modifier.padding(vertical = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        BluetoothAudioDeviceCategory.entries.forEach { cat ->
                                            val isSelected = activeCategory == cat
                                            val catIcon = when (cat) {
                                                BluetoothAudioDeviceCategory.CAR_AUDIO -> Icons.Rounded.DirectionsCar
                                                BluetoothAudioDeviceCategory.HEADPHONE_EARBUD -> Icons.Rounded.Headphones
                                                BluetoothAudioDeviceCategory.BLUETOOTH_SPEAKER -> Icons.Rounded.Speaker
                                                BluetoothAudioDeviceCategory.WATCH_WEARABLE -> Icons.Rounded.Watch
                                            }
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(
                                                        if (isSelected) ConceptPrimary.copy(alpha = 0.12f)
                                                        else androidx.compose.ui.graphics.Color.Transparent
                                                    )
                                                    .softClickable(pressScale = 0.97f, pressAlpha = 0.85f) {
                                                        requestDismiss {
                                                            CarSessionManager.setDeviceCategory(
                                                                context = context,
                                                                deviceKey = activeSink.deviceKey,
                                                                displayName = activeSink.displayName,
                                                                macAddress = activeSink.macAddress,
                                                                category = cat
                                                            )
                                                            onSyncLyricOffset()
                                                            Toast.makeText(
                                                                context,
                                                                "已将「${activeSink.displayName}」记为${cat.label}",
                                                                Toast.LENGTH_SHORT
                                                            ).show()
                                                        }
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = catIcon,
                                                    contentDescription = null,
                                                    tint = if (isSelected) ConceptCyanAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(10.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = cat.label,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 13.sp,
                                                        color = if (isSelected) ConceptCyanAccent else MaterialTheme.colorScheme.onSurface,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = cat.description,
                                                        fontSize = 10.8.sp,
                                                        lineHeight = 14.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (carState.isCarModeActive) {
                            ConceptTonalActionButton(
                                text = if (carState.manualPreviewActive) "结束音效试听" else "临时退出车载模式",
                                icon = Icons.Rounded.PowerSettingsNew,
                                accentColor = ConceptCoralAccent,
                                onClick = {
                                    CarSessionManager.disconnectCurrentCarSessionTemporarily(context)
                                    onSyncLyricOffset()
                                    Toast.makeText(context, "已临时退出车载模式并恢复日常音效", Toast.LENGTH_SHORT).show()
                                }
                            )
                        } else {
                            ConceptTonalActionButton(
                                text = "试听车载音效",
                                icon = Icons.Rounded.PlayCircleOutline,
                                accentColor = ConceptCyanAccent,
                                onClick = {
                                    if (!carState.featureEnabled) {
                                        CarSessionManager.setFeatureEnabled(context, true)
                                    }
                                    CarSessionManager.setManualPreviewActive(context, true)
                                    onSyncLyricOffset()
                                    Toast.makeText(context, "已进入车载音效试听（随时可一键恢复）", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            SettingToggleRow(
                title = "上车自动开启车载模式",
                subtitle = "连上车载蓝牙、HiCar、CarWith、CarLife 或 Android Auto 时自动切换座舱体验，下车自动还原",
                checked = carState.featureEnabled,
                thumbColor = ConceptCyanAccent,
                onCheckedChange = {
                    CarSessionManager.setFeatureEnabled(context, it)
                    onSyncLyricOffset()
                }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            SettingToggleRow(
                title = "连上车载蓝牙后自动续播",
                subtitle = "默认关闭以防上车突兀出声；开启后连上车机自动恢复上次播放",
                checked = carState.autoPlayOnCarConnect,
                thumbColor = ConceptMintAccent,
                onCheckedChange = { CarSessionManager.setAutoPlayOnCarConnect(it) }
            )
        }

        // 2. 座舱音效选择
        SettingsSectionCard(
            title = "座舱音效",
            icon = Icons.Rounded.GraphicEq
        ) {
            Text(
                text = "仅在车载模式下生效，断开车机后自动恢复你的手机日常音效：",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.5.sp,
                lineHeight = 16.sp
            )
            Spacer(modifier = Modifier.height(10.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CarCabinAcousticMode.entries.forEach { mode ->
                    val selected = carState.cabinAcousticMode == mode
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (selected) {
                            ConceptMintAccent.copy(alpha = 0.16f)
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.045f)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .softCardClickable(
                                shape = RoundedCornerShape(16.dp),
                                onClick = { CarSessionManager.setCabinAcousticMode(mode) }
                            )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = mode.label,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 14.sp,
                                        color = if (selected) ConceptMintAccent else MaterialTheme.colorScheme.onSurface
                                    )
                                    if (mode == CarCabinAcousticMode.DRIVER_SWEET_SPOT) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = ConceptCyanAccent.copy(alpha = 0.18f)
                                        ) {
                                            Text(
                                                text = "推荐",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = ConceptCyanAccent,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = mode.subtitle,
                                    fontSize = 11.5.sp,
                                    lineHeight = 15.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            RadioButton(
                                selected = selected,
                                onClick = { CarSessionManager.setCabinAcousticMode(mode) },
                                colors = RadioButtonDefaults.colors(selectedColor = ConceptMintAccent)
                            )
                        }
                    }
                }
            }
        }

        // 3. 导航播报不打断音乐
        SettingsSectionCard(
            title = "导航播报配合",
            icon = Icons.Rounded.Navigation
        ) {
            SettingToggleRow(
                title = "导航播报时不打断音乐",
                subtitle = "地图语音播报时自动轻柔压低音乐并凸显导航人声，播完平滑恢复",
                checked = carState.smartNavDuckingEnabled,
                thumbColor = ConceptCoralAccent,
                onCheckedChange = { CarSessionManager.setSmartNavDuckingEnabled(it) }
            )

            AnimatedVisibility(
                visible = carState.smartNavDuckingEnabled,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "导航播报时背景音乐音量",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("很轻 20%" to 0.20f, "适中 28%" to 0.28f, "稍响 40%" to 0.40f).forEach { (label, v) ->
                            ConceptBorderlessChoicePill(
                                selected = kotlin.math.abs(carState.navDuckingTargetGain - v) < 0.04f,
                                label = label,
                                accentColor = ConceptCoralAccent,
                                onClick = { CarSessionManager.setNavDuckingTargetGain(v) }
                            )
                        }
                    }
                }
            }
        }

        // 4. 蓝牙设备歌词推送与设备类型管理
        SettingsSectionCard(
            title = "蓝牙设备歌词与识别记录",
            icon = Icons.Rounded.BluetoothAudio
        ) {
            SettingToggleRow(
                title = "蓝牙设备实时歌词",
                subtitle = "连接车机中控，或支持歌词显示的蓝牙耳机、音箱、手表时自动同步当前歌词（不影响手机通知栏）",
                checked = carState.carBluetoothLyricEnabled,
                thumbColor = ConceptCyanAccent,
                onCheckedChange = { CarSessionManager.setCarBluetoothLyricEnabled(it) }
            )

            AnimatedVisibility(
                visible = carState.carBluetoothLyricEnabled,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "间奏时蓝牙屏幕显示",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CarInterludeStyle.entries.forEach { style ->
                            ConceptBorderlessChoicePill(
                                selected = carState.carInterludeStyle == style,
                                label = style.label,
                                accentColor = ConceptCyanAccent,
                                onClick = { CarSessionManager.setCarInterludeStyle(style) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    var showCarOffsetInput by remember { mutableStateOf(false) }
                    val secLabel = if (carState.carLyricOffsetMs == 0L) {
                        "0.0s"
                    } else {
                        String.format(Locale.getDefault(), "%+.1fs", carState.carLyricOffsetMs / 1000f)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "车机歌词快慢微调",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = ConceptCyanAccent.copy(alpha = 0.14f),
                            modifier = Modifier.softCardClickable(
                                shape = RoundedCornerShape(10.dp),
                                onClick = { showCarOffsetInput = true }
                            )
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = secLabel,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 13.sp,
                                    color = ConceptCyanAccent
                                )
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "手动输入",
                                    tint = ConceptCyanAccent,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "车机歌词比歌声慢 → 点「提前」；歌词比歌声快 → 点「延后」；点数值可精调毫秒",
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ConceptBorderlessChoicePill(
                            selected = false,
                            label = "延后 0.1s",
                            accentColor = ConceptCyanAccent,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                CarSessionManager.setCarLyricOffsetMs(carState.carLyricOffsetMs - 100L)
                                onSyncLyricOffset()
                            }
                        )
                        ConceptBorderlessChoicePill(
                            selected = carState.carLyricOffsetMs == 0L,
                            label = "归零",
                            accentColor = ConceptCyanAccent,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                CarSessionManager.setCarLyricOffsetMs(0L)
                                onSyncLyricOffset()
                            }
                        )
                        ConceptBorderlessChoicePill(
                            selected = false,
                            label = "提前 0.1s",
                            accentColor = ConceptCyanAccent,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                CarSessionManager.setCarLyricOffsetMs(carState.carLyricOffsetMs + 100L)
                                onSyncLyricOffset()
                            }
                        )
                    }

                    if (showCarOffsetInput) {
                        LyricOffsetCustomInputDialog(
                            title = "手动设置车机歌词快慢",
                            directionHint = "歌词比歌声慢请填正数（如 +500 提前 0.5 秒）；歌词比歌声快请填负数（如 -500 延后 0.5 秒）。",
                            currentMs = carState.carLyricOffsetMs,
                            minMs = CarSessionManager.CAR_LYRIC_OFFSET_MIN_MS,
                            maxMs = CarSessionManager.CAR_LYRIC_OFFSET_MAX_MS,
                            accentColor = ConceptCyanAccent,
                            onConfirm = { value ->
                                CarSessionManager.setCarLyricOffsetMs(value)
                                onSyncLyricOffset()
                            },
                            onDismiss = { showCarOffsetInput = false }
                        )
                    }
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            // 折叠式蓝牙设备管理：平时零负担，需要手动调整老旧蓝牙接收器类型时展开即可
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .softCardClickable(shape = RoundedCornerShape(12.dp)) {
                        showRememberedDevices = !showRememberedDevices
                    }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "蓝牙设备类型管理",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = "如果极少数老旧接收器识别有误，可在这里手动改类型并永久记住",
                        fontSize = 11.2.sp,
                        lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (showRememberedDevices) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = "展开设备管理",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(
                visible = showRememberedDevices,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        ConceptTonalActionButton(
                            text = "同步手机已配对蓝牙",
                            icon = Icons.AutoMirrored.Rounded.BluetoothSearching,
                            accentColor = ConceptCyanAccent,
                            onClick = {
                                if (!permissionState.bluetoothCarEnabled) {
                                    Toast.makeText(context, "请先在「设置 -> 权限管理」中开启蓝牙识别权限", Toast.LENGTH_SHORT).show()
                                    return@ConceptTonalActionButton
                                }
                                val reqPerms = AppPermissionManager.requiredBluetoothConnectRuntimePermissions()
                                if (reqPerms.isNotEmpty() && !AppPermissionManager.hasBluetoothConnectSystemPermission(context)) {
                                    btPermissionLauncher.launch(reqPerms)
                                } else {
                                    CarSessionManager.reevaluateActiveConnections(context)
                                    CarSessionManager.refreshPairedBluetoothDevices(context)
                                    Toast.makeText(context, "已刷新已配对蓝牙列表", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }

                    val mergedCandidates = remember(
                        carState.currentBluetoothSinks,
                        carState.pairedBluetoothDevices,
                        carState.knownDevices
                    ) {
                        val map = LinkedHashMap<String, ConnectedBluetoothAudioSink>()
                        carState.currentBluetoothSinks.forEach { s -> map[s.deviceKey] = s }
                        carState.knownDevices.forEach { rec ->
                            if (!map.containsKey(rec.deviceKey)) {
                                map[rec.deviceKey] = ConnectedBluetoothAudioSink(
                                    deviceKey = rec.deviceKey,
                                    displayName = rec.displayName,
                                    macAddress = rec.macAddress,
                                    isHardwareCarAudioClass = rec.resolvedCategory() == BluetoothAudioDeviceCategory.CAR_AUDIO,
                                    deviceCategory = rec.resolvedCategory()
                                )
                            }
                        }
                        carState.pairedBluetoothDevices.forEach { p ->
                            if (!map.containsKey(p.deviceKey)) map[p.deviceKey] = p
                        }
                        map.values.toList()
                    }

                    if (mergedCandidates.isEmpty()) {
                        Text(
                            text = "暂未发现蓝牙音频设备，连接后会自动出现在这里。",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    } else {
                        mergedCandidates.forEach { sink ->
                            val resolvedCat = CarSessionManager.resolveEffectiveCategoryForSink(sink)
                            val isConnectedNow = carState.currentBluetoothSinks.any { it.deviceKey == sink.deviceKey }
                            var rowMenuOpen by remember(sink.deviceKey) { mutableStateOf(false) }

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (resolvedCat == BluetoothAudioDeviceCategory.CAR_AUDIO) {
                                    ConceptCyanAccent.copy(alpha = 0.14f)
                                } else {
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.045f)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(
                                            text = sink.displayName,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.2.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = buildString {
                                                if (isConnectedNow) append("已连接 · ")
                                                append(resolvedCat.label)
                                            },
                                            fontSize = 11.sp,
                                            color = if (resolvedCat == BluetoothAudioDeviceCategory.CAR_AUDIO) {
                                                ConceptCyanAccent
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }

                                    Box {
                                        ConceptBorderlessChoicePill(
                                            selected = resolvedCat == BluetoothAudioDeviceCategory.CAR_AUDIO,
                                            label = "${resolvedCat.shortLabel} ▾",
                                            accentColor = if (resolvedCat == BluetoothAudioDeviceCategory.CAR_AUDIO) ConceptCyanAccent else ConceptPrimary,
                                            onClick = { rowMenuOpen = true }
                                        )
                                        ConceptAnchoredPopup(
                                            expanded = rowMenuOpen,
                                            onDismissRequest = { rowMenuOpen = false },
                                            width = 186.dp,
                                            anchorOffsetY = 36.dp
                                        ) { requestDismiss ->
                                            Column(
                                                modifier = Modifier.padding(vertical = 2.dp),
                                                verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                BluetoothAudioDeviceCategory.entries.forEach { cat ->
                                                    val catIcon = when (cat) {
                                                        BluetoothAudioDeviceCategory.CAR_AUDIO -> Icons.Rounded.DirectionsCar
                                                        BluetoothAudioDeviceCategory.HEADPHONE_EARBUD -> Icons.Rounded.Headphones
                                                        BluetoothAudioDeviceCategory.BLUETOOTH_SPEAKER -> Icons.Rounded.Speaker
                                                        BluetoothAudioDeviceCategory.WATCH_WEARABLE -> Icons.Rounded.Watch
                                                    }
                                                    val isSel = resolvedCat == cat
                                                    ConceptPopupMenuItemRow(
                                                        text = cat.label,
                                                        icon = catIcon,
                                                        tint = if (isSel) ConceptCyanAccent else MaterialTheme.colorScheme.onSurface,
                                                        iconTint = if (isSel) ConceptCyanAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                                                        onClick = {
                                                            requestDismiss {
                                                                CarSessionManager.setDeviceCategory(
                                                                    context = context,
                                                                    deviceKey = sink.deviceKey,
                                                                    displayName = sink.displayName,
                                                                    macAddress = sink.macAddress,
                                                                    category = cat
                                                                )
                                                                onSyncLyricOffset()
                                                                Toast.makeText(context, "已设为「${cat.label}」", Toast.LENGTH_SHORT).show()
                                                            }
                                                        }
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
}
