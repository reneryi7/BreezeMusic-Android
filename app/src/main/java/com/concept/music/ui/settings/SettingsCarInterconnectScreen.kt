package com.concept.music.ui.settings

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.concept.music.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private data class CarSettingsBluetoothCandidate(
    val deviceKey: String,
    val displayName: String,
    val macAddress: String,
    val isConnectedNow: Boolean,
    val autoCategory: BluetoothDeviceCategory
)

/**
 * 手机端「车载互联与座舱声场」专属二级设置面板：
 * 集成连接状态总控、四款座舱声场、导航语音智能降音、车机中控同步歌词与蓝牙设备智能识别管理。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsCarInterconnectSection(
    onSyncLyricOffset: () -> Unit = {},
    onOpenPermissions: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val carState by CarSessionManager.state.collectAsStateWithLifecycle()
    val permissionState by AppPermissionManager.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    LaunchedEffect(permissionState.bluetoothCarEnabled) {
        withContext(Dispatchers.IO) {
            runCatching { CarSessionManager.init(context) }
            if (permissionState.bluetoothCarEnabled && AppPermissionManager.hasBluetoothConnectSystemPermission(context)) {
                runCatching { CarSessionManager.refreshPairedBluetoothDevices(context) }
            }
        }
    }

    val btPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val allGranted = result.values.all { it }
        if (allGranted || AppPermissionManager.hasBluetoothConnectSystemPermission(context)) {
            scope.launch(Dispatchers.IO) {
                runCatching { CarSessionManager.reevaluateActiveConnections(context) }
                runCatching { CarSessionManager.refreshPairedBluetoothDevices(context) }
            }
            Toast.makeText(context, "已同步已配对蓝牙设备列表", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "未授予附近蓝牙权限，仍可通过当前已连接音频设备名称自动识别", Toast.LENGTH_SHORT).show()
        }
    }

    Column {
        // 0. 权限关闭醒目提示横幅（当「车载蓝牙互联」在权限管理中被关闭时展示并提供一键开启与跳转）
        ConceptSmoothCollapsible(
            expanded = !permissionState.bluetoothCarEnabled,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp)
            ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = ConceptAmberAccent.copy(alpha = 0.14f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 0.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(ConceptAmberAccent.copy(alpha = 0.20f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = ConceptAmberAccent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "车载蓝牙互联权限已关闭",
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 14.5.sp
                                ),
                                color = ConceptAmberAccent
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "您已在「权限管理」关闭车载互联与蓝牙识别权限，自动识别车机、扫描已配对蓝牙设备与座舱声场自动联动已暂停。",
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 11.8.sp,
                                lineHeight = 16.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ConceptTonalActionButton(
                            text = "立即开启权限",
                            icon = Icons.Rounded.VerifiedUser,
                            accentColor = ConceptMintAccent,
                            onClick = {
                                AppPermissionManager.setPermissionEnabled(
                                    context,
                                    AppPermissionType.BLUETOOTH_CAR_INTERCONNECT,
                                    true
                                )
                                onSyncLyricOffset()
                                Toast.makeText(context, "已开启「车载互联与蓝牙识别」权限", Toast.LENGTH_SHORT).show()
                            }
                        )
                        if (onOpenPermissions != null) {
                            ConceptTonalActionButton(
                                text = "前往权限管理",
                                icon = Icons.Rounded.Settings,
                                accentColor = ConceptAmberAccent,
                                onClick = onOpenPermissions
                            )
                        }
                    }
                }
            }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {

        // 1. 车载互联状态总览与自动感知总控
        SettingsSectionCard(
            title = "车载互联状态与总控",
            icon = Icons.Rounded.DirectionsCar
        ) {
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
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (carState.isCarModeActive) ConceptCyanAccent
                                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                    )
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (carState.isCarModeActive) {
                                    "${carState.activeConnectionSource.label} · ${carState.activeCarDeviceName.ifBlank { "座舱运行中" }}"
                                } else {
                                    "当前为手机日常模式 · 已记忆车机 ${carState.confirmedCarCount} 台"
                                },
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 13.5.sp,
                                color = if (carState.isCarModeActive) ConceptCyanAccent else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Text(
                        text = if (carState.isCarModeActive) {
                            "已开启「${carState.cabinAcousticMode.label}」座舱声场，断开车机后会自动无感还原你的手机日常音效。"
                        } else {
                            "支持 Android Auto、华为 HiCar、小米 CarWith、ICCOA Carlink、百度 CarLife，并可自动区分蓝牙耳机、音箱、手表与车机。"
                        },
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (carState.isCarModeActive) {
                            ConceptTonalActionButton(
                                text = if (carState.manualPreviewActive) "关闭手动车载预览" else "临时退出车载模式",
                                icon = Icons.Rounded.PowerSettingsNew,
                                accentColor = ConceptCoralAccent,
                                onClick = {
                                    CarSessionManager.disconnectCurrentCarSessionTemporarily(context)
                                    onSyncLyricOffset()
                                    Toast.makeText(context, "已临时退出车载模式并还原手机日常音效", Toast.LENGTH_SHORT).show()
                                }
                            )
                        } else {
                            ConceptTonalActionButton(
                                text = "开启车载声学预览",
                                icon = Icons.Rounded.PlayCircleOutline,
                                accentColor = ConceptCyanAccent,
                                onClick = {
                                    if (!carState.featureEnabled) {
                                        CarSessionManager.setFeatureEnabled(context, true)
                                    }
                                    CarSessionManager.setManualPreviewActive(context, true)
                                    onSyncLyricOffset()
                                    Toast.makeText(context, "已进入车载座舱预览（随时可一键还原）", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            SettingToggleRow(
                title = "启用车载互联与自动识别",
                subtitle = "自动区分耳机、音箱、手表与车机；连上车机或车联投屏时自动开启座舱声场、导航降音与中控歌词，连普通外设静默不打扰",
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
                title = "连接车机蓝牙后自动续播",
                subtitle = "默认关闭以防上车突然出声；开启后仅在连上车机蓝牙时自动恢复上次播放队列",
                checked = carState.autoPlayOnCarConnect,
                thumbColor = ConceptMintAccent,
                onCheckedChange = { CarSessionManager.setAutoPlayOnCarConnect(it) }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            SettingToggleRow(
                title = "方向盘切歌按键即时响应",
                subtitle = "连接车机期间跳过耳机双击等待，方向盘按一下立刻切歌或暂停，不延迟",
                checked = carState.steeringWheelZeroLatencyEnabled,
                thumbColor = ConceptPrimary,
                onCheckedChange = { CarSessionManager.setSteeringWheelZeroLatencyEnabled(it) }
            )
        }

        // 2. 车载座舱声场
        SettingsSectionCard(
            title = "车载座舱声场",
            icon = Icons.Rounded.GraphicEq
        ) {
            Text(
                text = "针对车内驾驶位听感、车门共振与行驶路噪专门调校，仅在连接车机时临时生效，下车自动恢复日常耳机音效：",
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
                            Column(modifier = Modifier.weight(1f)) {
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
                                                text = "左舵主驾推荐",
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

        // 3. 智能导航语音降音
        SettingsSectionCard(
            title = "导航语音智能降音",
            icon = Icons.Rounded.Navigation
        ) {
            SettingToggleRow(
                title = "导航说话时柔和压低音乐",
                subtitle = "高德、百度地图播报路况时不中断音乐，自动平滑淡出淡入，连续播报不忽大忽小",
                checked = carState.smartNavDuckingEnabled,
                thumbColor = ConceptCoralAccent,
                onCheckedChange = { CarSessionManager.setSmartNavDuckingEnabled(it) }
            )

            ConceptSmoothCollapsible(
                expanded = carState.smartNavDuckingEnabled,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 12.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    )

                    var draftDuckGain by remember(carState.navDuckingTargetGain) {
                        mutableFloatStateOf(carState.navDuckingTargetGain)
                    }
                    val draftPct = (draftDuckGain * 100f).roundToInt()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "导航播报时背景音乐保留比例",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = "$draftPct%",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 13.sp,
                            color = ConceptCoralAccent
                        )
                    }

                    Slider(
                        value = draftDuckGain,
                        onValueChange = { draftDuckGain = it },
                        onValueChangeFinished = {
                            CarSessionManager.setNavDuckingTargetGain(draftDuckGain)
                        },
                        valueRange = 0.15f..0.50f,
                        colors = SliderDefaults.colors(
                            thumbColor = ConceptCoralAccent,
                            activeTrackColor = ConceptCoralAccent
                        )
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("轻柔 20%" to 0.20f, "均衡 28%" to 0.28f, "饱满 40%" to 0.40f).forEach { (label, v) ->
                            ConceptBorderlessChoicePill(
                                selected = kotlin.math.abs(carState.navDuckingTargetGain - v) < 0.02f,
                                label = label,
                                accentColor = ConceptCoralAccent,
                                onClick = { CarSessionManager.setNavDuckingTargetGain(v) }
                            )
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 12.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    )

                    SettingToggleRow(
                        title = "导航说话时自动柔和让出人声",
                        subtitle = "导航播报时自动为音乐里的人声部分腾出空间，不用把音乐压得很低也能听清路口提示",
                        checked = carState.navSpectralDuckingEnabled,
                        thumbColor = ConceptCoralAccent,
                        onCheckedChange = { CarSessionManager.setNavSpectralDuckingEnabled(it) }
                    )
                }
            }
        }

        // 4. 车机中控同步歌词与蓝牙设备识别管理
        SettingsSectionCard(
            title = "车机中控歌词与蓝牙设备管理",
            icon = Icons.Rounded.BluetoothAudio
        ) {
            SettingToggleRow(
                title = "车机中控与仪表盘同步歌词",
                subtitle = "连上车载蓝牙后在车机中控与仪表盘实时滚动唱词，前奏自动跳过作词作曲信息；手机锁屏通知卡片也默认同步显示实时歌词",
                checked = carState.carBluetoothLyricEnabled,
                thumbColor = ConceptCyanAccent,
                onCheckedChange = { CarSessionManager.setCarBluetoothLyricEnabled(it) }
            )

            ConceptSmoothCollapsible(
                expanded = carState.carBluetoothLyricEnabled,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "超过 5 秒长间奏中控显示样式",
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
                    var draftCarOffsetMs by remember(carState.carLyricOffsetMs) {
                        mutableLongStateOf(carState.carLyricOffsetMs)
                    }
                    val offsetSign = if (draftCarOffsetMs > 0) "+" else ""
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "车载蓝牙歌词延迟校准",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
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
                                    text = "${offsetSign}${draftCarOffsetMs} ms",
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 13.sp,
                                    color = ConceptCyanAccent
                                )
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "手动输入毫秒",
                                    tint = ConceptCyanAccent,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "车机歌词比歌声慢 → 调正值（提前推送）；车机声音比歌词慢 → 调负值（延后推送）；点右侧数值可手动输入",
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = draftCarOffsetMs.toFloat().coerceIn(
                            CarSessionManager.CAR_LYRIC_OFFSET_MIN_MS.toFloat(),
                            CarSessionManager.CAR_LYRIC_OFFSET_MAX_MS.toFloat()
                        ),
                        onValueChange = {
                            draftCarOffsetMs = ((it / 50f).roundToInt() * 50L).coerceIn(
                                CarSessionManager.CAR_LYRIC_OFFSET_MIN_MS,
                                CarSessionManager.CAR_LYRIC_OFFSET_MAX_MS
                            )
                        },
                        onValueChangeFinished = {
                            CarSessionManager.setCarLyricOffsetMs(draftCarOffsetMs)
                            onSyncLyricOffset()
                        },
                        valueRange = CarSessionManager.CAR_LYRIC_OFFSET_MIN_MS.toFloat()..CarSessionManager.CAR_LYRIC_OFFSET_MAX_MS.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = ConceptCyanAccent,
                            activeTrackColor = ConceptCyanAccent
                        )
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ConceptBorderlessChoicePill(
                            selected = false,
                            label = "延后 200ms",
                            accentColor = ConceptCyanAccent,
                            onClick = {
                                CarSessionManager.setCarLyricOffsetMs(carState.carLyricOffsetMs - 200L)
                                onSyncLyricOffset()
                            }
                        )
                        ConceptBorderlessChoicePill(
                            selected = false,
                            label = "延后 50ms",
                            accentColor = ConceptCyanAccent,
                            onClick = {
                                CarSessionManager.setCarLyricOffsetMs(carState.carLyricOffsetMs - 50L)
                                onSyncLyricOffset()
                            }
                        )
                        ConceptBorderlessChoicePill(
                            selected = carState.carLyricOffsetMs == -250L,
                            label = "默认 -250ms",
                            accentColor = ConceptCyanAccent,
                            onClick = {
                                CarSessionManager.setCarLyricOffsetMs(-250L)
                                onSyncLyricOffset()
                            }
                        )
                        ConceptBorderlessChoicePill(
                            selected = false,
                            label = "提前 50ms",
                            accentColor = ConceptCyanAccent,
                            onClick = {
                                CarSessionManager.setCarLyricOffsetMs(carState.carLyricOffsetMs + 50L)
                                onSyncLyricOffset()
                            }
                        )
                        ConceptBorderlessChoicePill(
                            selected = false,
                            label = "提前 200ms",
                            accentColor = ConceptCyanAccent,
                            onClick = {
                                CarSessionManager.setCarLyricOffsetMs(carState.carLyricOffsetMs + 200L)
                                onSyncLyricOffset()
                            }
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(-2000L, -1000L, -500L, 0L, 500L, 1000L, 2000L).forEach { presetMs ->
                            ConceptBorderlessChoicePill(
                                selected = carState.carLyricOffsetMs == presetMs,
                                label = if (presetMs > 0) "+${presetMs}ms" else "${presetMs}ms",
                                accentColor = ConceptCyanAccent,
                                onClick = {
                                    CarSessionManager.setCarLyricOffsetMs(presetMs)
                                    onSyncLyricOffset()
                                }
                            )
                        }
                    }

                    if (showCarOffsetInput) {
                        LyricOffsetCustomInputDialog(
                            title = "手动设置车载蓝牙歌词校准",
                            directionHint = "车机屏幕歌词慢于歌声请填正数（如 +1200 提前推送）；车机声音慢于歌词请填负数（如 -1200 延后推送）。",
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
                modifier = Modifier.padding(vertical = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "已连接 / 已配对蓝牙设备",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.ExtraBold)
                    )
                    Text(
                        text = "自动识别耳机、音箱、手表与车机；未知蓝牙默认按普通外设静默运行，可随时一键标记为车机或改回普通外设（永久记忆）",
                        fontSize = 11.2.sp,
                        lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                ConceptTonalActionButton(
                    text = "扫描配对蓝牙",
                    icon = Icons.AutoMirrored.Rounded.BluetoothSearching,
                    accentColor = ConceptCyanAccent,
                    onClick = {
                        if (!permissionState.bluetoothCarEnabled) {
                            Toast.makeText(context, "请先在「设置 -> 权限管理」中开启车载蓝牙识别权限", Toast.LENGTH_SHORT).show()
                            return@ConceptTonalActionButton
                        }
                        val reqPerms = AppPermissionManager.requiredBluetoothConnectRuntimePermissions()
                        if (reqPerms.isNotEmpty() && !AppPermissionManager.hasBluetoothConnectSystemPermission(context)) {
                            btPermissionLauncher.launch(reqPerms)
                        } else {
                            scope.launch(Dispatchers.IO) {
                                runCatching { CarSessionManager.reevaluateActiveConnections(context) }
                                runCatching { CarSessionManager.refreshPairedBluetoothDevices(context) }
                            }
                            Toast.makeText(context, "已刷新已连接与已配对蓝牙列表", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            val mergedCandidates = remember(
                carState.currentBluetoothSinks,
                carState.pairedBluetoothDevices,
                carState.knownDevices
            ) {
                val map = LinkedHashMap<String, CarSettingsBluetoothCandidate>()
                carState.currentBluetoothSinks.forEach { s ->
                    map[s.deviceKey] = CarSettingsBluetoothCandidate(
                        deviceKey = s.deviceKey,
                        displayName = s.displayName,
                        macAddress = s.macAddress,
                        isConnectedNow = true,
                        autoCategory = s.detectedCategory
                    )
                }
                carState.pairedBluetoothDevices.forEach { p ->
                    val existing = map[p.deviceKey]
                    if (existing == null) {
                        map[p.deviceKey] = CarSettingsBluetoothCandidate(
                            deviceKey = p.deviceKey,
                            displayName = p.displayName,
                            macAddress = p.macAddress,
                            isConnectedNow = false,
                            autoCategory = p.detectedCategory
                        )
                    } else if (existing.autoCategory == BluetoothDeviceCategory.UNKNOWN_PERIPHERAL &&
                        p.detectedCategory != BluetoothDeviceCategory.UNKNOWN_PERIPHERAL
                    ) {
                        map[p.deviceKey] = existing.copy(autoCategory = p.detectedCategory)
                    }
                }
                carState.knownDevices.forEach { rec ->
                    if (!map.containsKey(rec.deviceKey)) {
                        val fallbackCat = CarSessionManager.classifyBluetoothDevice(rec.displayName).category
                        map[rec.deviceKey] = CarSettingsBluetoothCandidate(
                            deviceKey = rec.deviceKey,
                            displayName = rec.displayName,
                            macAddress = rec.macAddress,
                            isConnectedNow = false,
                            autoCategory = fallbackCat
                        )
                    }
                }
                map.values.toList()
            }

            if (mergedCandidates.isEmpty()) {
                Text(
                    text = "暂未检测到蓝牙音频设备。连上蓝牙后会自动识别类型，或点击上方「扫描配对蓝牙」查看已配对设备并提前标记爱车。",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    mergedCandidates.forEach { candidate ->
                        val devKey = candidate.deviceKey
                        val displayName = candidate.displayName
                        val macAddr = candidate.macAddress
                        val isConnectedNow = candidate.isConnectedNow
                        val autoCategory = candidate.autoCategory
                        val existingRecord = carState.knownDevices.firstOrNull {
                            it.deviceKey == devKey ||
                                (macAddr.isNotBlank() && it.macAddress.equals(macAddr, ignoreCase = true))
                        }
                        val isManuallyCar = existingRecord?.classification == CarDeviceClassification.CONFIRMED_CAR
                        val isManuallyNonCar = existingRecord?.classification == CarDeviceClassification.IGNORED_NON_CAR
                        val isEffectiveCar = isManuallyCar ||
                            (!isManuallyNonCar && autoCategory == BluetoothDeviceCategory.CAR_HEAD_UNIT)

                        val displayBadgeCategory = when {
                            isManuallyCar -> BluetoothDeviceCategory.CAR_HEAD_UNIT
                            isManuallyNonCar && autoCategory == BluetoothDeviceCategory.CAR_HEAD_UNIT ->
                                BluetoothDeviceCategory.UNKNOWN_PERIPHERAL
                            else -> autoCategory
                        }

                        val deviceIcon = when (displayBadgeCategory) {
                            BluetoothDeviceCategory.CAR_HEAD_UNIT -> Icons.Rounded.DirectionsCar
                            BluetoothDeviceCategory.HEADPHONE -> Icons.Rounded.Headphones
                            BluetoothDeviceCategory.SPEAKER -> Icons.Rounded.Speaker
                            BluetoothDeviceCategory.WATCH_WEARABLE -> Icons.Rounded.Watch
                            BluetoothDeviceCategory.UNKNOWN_PERIPHERAL -> Icons.Rounded.Bluetooth
                        }
                        val badgeColor = when (displayBadgeCategory) {
                            BluetoothDeviceCategory.CAR_HEAD_UNIT -> ConceptCyanAccent
                            BluetoothDeviceCategory.HEADPHONE -> ConceptPrimary
                            BluetoothDeviceCategory.SPEAKER -> ConceptMintAccent
                            BluetoothDeviceCategory.WATCH_WEARABLE -> ConceptAmberAccent
                            BluetoothDeviceCategory.UNKNOWN_PERIPHERAL -> MaterialTheme.colorScheme.onSurfaceVariant
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isEffectiveCar) {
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
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = deviceIcon,
                                            contentDescription = null,
                                            tint = if (isEffectiveCar) ConceptCyanAccent else badgeColor,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = displayName,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.2.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = badgeColor.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = displayBadgeCategory.badgeText,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = badgeColor,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(3.dp))
                                    val subTag = buildString {
                                        if (isConnectedNow) append("当前已连接 · ")
                                        when {
                                            isManuallyCar -> {
                                                append("已手动标记为车机")
                                                if (autoCategory != BluetoothDeviceCategory.CAR_HEAD_UNIT) {
                                                    append("（原识别：${autoCategory.badgeText}）")
                                                }
                                            }
                                            isManuallyNonCar -> append("已手动设为普通外设 · 不触发车载模式")
                                            autoCategory == BluetoothDeviceCategory.CAR_HEAD_UNIT ->
                                                append("自动识别为车机 · 连接自动生效")
                                            else -> append("自动识别为${autoCategory.label} · 保持原音质与线控")
                                        }
                                    }
                                    Text(
                                        text = subTag,
                                        fontSize = 11.sp,
                                        lineHeight = 14.5.sp,
                                        color = if (isEffectiveCar) ConceptCyanAccent else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (isEffectiveCar) {
                                        ConceptBorderlessChoicePill(
                                            selected = true,
                                            label = "改回普通外设",
                                            accentColor = ConceptCoralAccent,
                                            onClick = {
                                                CarSessionManager.setDeviceClassification(
                                                    context = context,
                                                    deviceKey = existingRecord?.deviceKey ?: devKey,
                                                    displayName = displayName,
                                                    macAddress = macAddr,
                                                    classification = CarDeviceClassification.IGNORED_NON_CAR
                                                )
                                                onSyncLyricOffset()
                                                Toast.makeText(
                                                    context,
                                                    "已将「$displayName」改回普通外设，今后不再自动进入车载模式",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        )
                                    } else {
                                        ConceptBorderlessChoicePill(
                                            selected = false,
                                            label = "标记为车机",
                                            accentColor = ConceptCyanAccent,
                                            onClick = {
                                                CarSessionManager.setDeviceClassification(
                                                    context = context,
                                                    deviceKey = devKey,
                                                    displayName = displayName,
                                                    macAddress = macAddr,
                                                    classification = CarDeviceClassification.CONFIRMED_CAR
                                                )
                                                onSyncLyricOffset()
                                                Toast.makeText(
                                                    context,
                                                    "已将「$displayName」标记为车机，下次连接自动生效",
                                                    Toast.LENGTH_SHORT
                                                ).show()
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
