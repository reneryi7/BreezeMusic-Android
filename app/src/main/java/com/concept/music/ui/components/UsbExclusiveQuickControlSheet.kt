package com.concept.music.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.service.UsbExclusiveActiveMode
import com.concept.music.service.UsbExclusiveAudioManager
import com.concept.music.service.usb.UsbExclusiveEngineMode
import com.concept.music.service.usb.UsbHardwareVolumeMode
import com.concept.music.service.usb.UsbPermissionState
import com.concept.music.ui.theme.*
import com.concept.music.util.LocalIsEnglishUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 播放页顶栏「USB 硬件独占 / 待授权 USB / USB 直连」胶囊快捷控制面板：
 * - 透明展示真实工作模式（USB 硬件独占 · UAC2 / 系统 Bit-Perfect / 等待 USB 授权 / USB 系统直连）；
 * - 支持「硬件直管独占（推荐）」与「系统直连（保留通知音）」双模式实时切换；
 * - 支持一键拉起系统 USB Host 硬件直管授权弹窗；
 * - 支持 DAC 硬件音量实时调节（等宽 dB 刻度）与默认关闭、需二次确认的「0 dB 满幅直出锁定」。
 */
@Composable
internal fun UsbExclusiveQuickControlSheet(
    accentColor: Color = ConceptPrimary,
    secondaryAccentColor: Color = ConceptCyanAccent,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isEn = LocalIsEnglishUi.current
    val scope = rememberCoroutineScope()
    val usbState by UsbExclusiveAudioManager.state.collectAsStateWithLifecycle()
    val primaryRoles = rememberAnimatedCoverColorRoles(targetSeedColor = accentColor)
    val secondaryRoles = rememberAnimatedCoverColorRoles(targetSeedColor = secondaryAccentColor)
    var showFullScaleConfirmDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            UsbExclusiveAudioManager.refreshConnectedDevices(context)
        }
    }

    val isUserSpaceHardware = usbState.activeMode == UsbExclusiveActiveMode.USB_HOST_UAC_EXCLUSIVE
    val isApi34BitPerfect = usbState.activeMode == UsbExclusiveActiveMode.BIT_PERFECT_API34
    val isDirectFallback = usbState.activeMode == UsbExclusiveActiveMode.USB_DIRECT_FALLBACK
    val needsUsbAuth = usbState.isWaitingOrDeniedUsbPermission && !isUserSpaceHardware

    val badgeColor = when {
        isUserSpaceHardware -> ConceptMintAccent
        isApi34BitPerfect -> ConceptCyanAccent
        needsUsbAuth -> ConceptAmberAccent
        isDirectFallback -> secondaryRoles.primary
        usbState.connectedUsbDevice != null -> primaryRoles.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val badgeLabel = when {
        isUserSpaceHardware -> {
            val uac = usbState.uacVersionLabel.replace(" ", "").ifBlank { "UAC" }
            if (!usbState.isHardwareStreamActive) {
                if (isEn) "USB Ready · $uac" else "硬件已接管 · 待播切钟"
            } else {
                if (isEn) "USB Exclusive · $uac" else "USB 硬件独占 · $uac"
            }
        }
        isApi34BitPerfect -> if (isEn) "System Bit-Perfect" else "系统 Bit-Perfect"
        needsUsbAuth -> {
            if (usbState.permissionState == UsbPermissionState.DENIED) {
                if (isEn) "USB Auth Denied" else "USB 未授权"
            } else {
                if (isEn) "Awaiting USB Auth" else "等待 USB 授权"
            }
        }
        isDirectFallback -> if (isEn) "USB System Direct" else "USB 系统直连"
        usbState.connectedUsbDevice != null -> if (isEn) "DAC Ready" else "已连接"
        else -> if (isEn) "Not Connected" else "未接入"
    }

    val cardBg = conceptElevatedSurfaceColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    ConceptAdaptiveBottomSheetContainer(
        onDismiss = onDismiss,
        zIndex = 96f,
        portraitMinHeight = 240.dp,
        portraitMaxHeight = 620.dp,
        wrapContentHeight = true
    ) { _ ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .sheetVerticalDragGesture(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(badgeColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Usb,
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isEn) "USB DAC Exclusive Output" else "USB 独占输出控制",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = primaryText,
                        maxLines = 1
                    )
                    Text(
                        text = usbState.connectedUsbDevice?.productName
                            ?: if (isEn) "No USB DAC detected" else "未检测到外接 USB DAC / 小尾巴",
                        fontSize = 12.sp,
                        color = subText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = cardBg,
                    modifier = Modifier
                        .size(36.dp)
                        .softClickable {
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    UsbExclusiveAudioManager.refreshConnectedDevices(context)
                                }
                                Toast.makeText(
                                    context,
                                    if (isEn) "USB audio devices refreshed" else "已重新扫描外接 USB 音频设备",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "重新探测",
                            tint = subText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = cardBg,
                    modifier = Modifier
                        .size(36.dp)
                        .softClickable(onClick = requestDismiss)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = subText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. 硬件输出链路状态卡
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = cardBg,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isEn) "Output Status" else "当前路由状态",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = subText
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = badgeColor.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = badgeLabel,
                                color = badgeColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp)
                            )
                        }
                    }

                    if (isUserSpaceHardware && usbState.uacVersionLabel.isNotBlank()) {
                        val protoLine = buildString {
                            append(usbState.uacVersionLabel)
                            if (usbState.isAsyncFeedbackActive) {
                                append(if (isEn) " · Async Clock" else " · 异步时钟")
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isEn) "Hardware Protocol" else "硬件协议",
                                fontSize = 12.sp,
                                color = subText
                            )
                            Text(
                                text = protoLine,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = primaryText
                            )
                        }
                    }

                    val rateStr = UsbExclusiveAudioManager.formatSampleRateShortLabel(
                        usbState.negotiatedSampleRateHz.takeIf { it > 0 } ?: usbState.trackSampleRateHz
                    )
                    val encStr = usbState.negotiatedEncodingLabel.ifBlank { usbState.trackEncodingLabel }
                    val formatLine = listOf(rateStr, encStr).filter { it.isNotBlank() }.joinToString(" · ")
                    if (formatLine.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isEn) "Signal Format" else "源码规格",
                                fontSize = 12.sp,
                                color = subText
                            )
                            Text(
                                text = formatLine,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (usbState.isExclusiveActive) badgeColor else primaryText,
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
                            )
                        }
                    }

                    val hwRates = usbState.connectedUsbDevice?.supportedSampleRates.orEmpty()
                    if (hwRates.isNotEmpty()) {
                        val hwText = hwRates.take(8).joinToString(" / ") {
                            UsbExclusiveAudioManager.formatSampleRateShortLabel(it)
                        }
                        Text(
                            text = if (isEn) "DAC supported rates: $hwText" else "DAC 硬件支持：$hwText",
                            fontSize = 11.5.sp,
                            color = subText,
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // 一键拉起系统 USB Host 独占授权弹窗按钮
                    if (needsUsbAuth) {
                        Button(
                            onClick = {
                                UsbExclusiveAudioManager.requestUsbHostPermission(context)
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ConceptAmberAccent,
                                contentColor = Color(0xFF1F1600)
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Security,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isEn) "Authorize USB DAC Access" else "授权访问 DAC（启用真·硬件独占）",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }

                    if (usbState.isDspBypassedByUsb) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(badgeColor.copy(alpha = 0.11f))
                                .padding(horizontal = 10.dp, vertical = 7.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                tint = badgeColor,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (isEn) {
                                    "Software DSP & crossfade auto-bypassed; auto-restored on exit"
                                } else {
                                    "已自动旁路软件音效与交叉淡变；关闭独占立即归还系统音频无需重插"
                                },
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = primaryText.copy(alpha = 0.88f)
                            )
                        }
                    }

                    if (usbState.statusReason.isNotBlank()) {
                        Text(
                            text = usbState.statusReason,
                            fontSize = 11.sp,
                            lineHeight = 15.5.sp,
                            color = subText
                        )
                    }
                }
            }

            // 2. DAC 音量控制与兼容模式（硬件独占激活时展示，支持硬件音量 / 无硬件FU自动软件防炸耳 / 0 dB+软件急救 / 0 dB 满幅锁定）
            if (isUserSpaceHardware) {
                val volMode = usbState.hardwareVolumeMode
                val isSoftwareCompat = volMode == UsbHardwareVolumeMode.FIXED_0DB_SOFTWARE_VOL ||
                    usbState.isSoftwareVolumeFallback
                val isLockedFullScale = volMode == UsbHardwareVolumeMode.FIXED_0DB_LOCK
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = cardBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (usbState.hardwareVolumeSupported || isSoftwareCompat || isLockedFullScale) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.VolumeUp,
                                        contentDescription = null,
                                        tint = ConceptMintAccent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = when {
                                            volMode == UsbHardwareVolumeMode.FIXED_0DB_SOFTWARE_VOL ->
                                                if (isEn) "DAC 0 dB + Software Vol" else "0 dB 硬件 + 软件高精调音"
                                            usbState.isSoftwareVolumeFallback ->
                                                if (isEn) "DAC Software Safe Vol" else "DAC 软调防炸耳音量"
                                            else ->
                                                if (isEn) "DAC Hardware Volume" else "DAC 硬件音量"
                                        },
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = primaryText
                                    )
                                }
                                val pctText = "${(usbState.hardwareVolumePercent * 100f).roundToInt()}%"
                                val dbText = usbState.hardwareVolumeDbLabel
                                Text(
                                    text = if (isLockedFullScale) {
                                        if (isEn) "Locked · 0.0 dB" else "满幅锁定 · 0.0 dB"
                                    } else if (dbText.isNotBlank()) {
                                        "$pctText ($dbText)"
                                    } else pctText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (isLockedFullScale) ConceptAmberAccent else ConceptMintAccent,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
                                )
                            }

                            Slider(
                                value = if (isLockedFullScale) 1f else usbState.hardwareVolumePercent,
                                onValueChange = { next ->
                                    UsbExclusiveAudioManager.setHardwareVolumeNormalized(next)
                                },
                                enabled = !isLockedFullScale,
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = ConceptMintAccent,
                                    activeTrackColor = ConceptMintAccent
                                )
                            )
                        }

                        UsbHardwareVolumeModeSelector(
                            currentMode = volMode,
                            isEn = isEn,
                            onSelectMode = { nextMode ->
                                if (nextMode == UsbHardwareVolumeMode.FIXED_0DB_LOCK) {
                                    showFullScaleConfirmDialog = true
                                } else {
                                    UsbExclusiveAudioManager.setHardwareVolumeMode(context, nextMode)
                                }
                            }
                        )
                    }
                }
            }

            // 3. 总开关与双模式切换卡片
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = cardBg,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = if (isEn) "Enable USB Exclusive Mode" else "USB DAC 独占直通开关",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = primaryText
                            )
                            Text(
                                text = if (isEn) {
                                    "Auto-activates when an external USB DAC is connected"
                                } else {
                                    "接入外接 USB DAC 时自动接管；关闭即恢复原音效与系统路由"
                                },
                                fontSize = 11.5.sp,
                                color = subText
                            )
                        }
                        Switch(
                            checked = usbState.isPreferenceEnabled,
                            onCheckedChange = { enabled ->
                                UsbExclusiveAudioManager.setPreferenceEnabled(context, enabled)
                                Toast.makeText(
                                    context,
                                    if (enabled) {
                                        if (isEn) "USB exclusive mode enabled" else "已开启 USB 独占直通"
                                    } else {
                                        if (isEn) "USB exclusive disabled, system audio restored" else "已关闭 USB 独占并归还系统音频"
                                    },
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = if (isUserSpaceHardware || isApi34BitPerfect) Color.White else primaryRoles.onPrimary,
                                checkedTrackColor = if (isUserSpaceHardware || isApi34BitPerfect) badgeColor else primaryRoles.primary
                            )
                        )
                    }

                    // 双模式切换胶囊（硬件直管独占 vs 系统直连保留通知音）
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (isEn) "Output Engine Mode" else "工作模式",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = subText
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            UsbModeChoiceTile(
                                title = if (isEn) "Hardware Exclusive" else "硬件直管独占",
                                subtitle = if (isEn) "Bypass SRC · Recommended" else "绕过系统 SRC · 推荐",
                                selected = usbState.engineMode == UsbExclusiveEngineMode.HARDWARE_EXCLUSIVE,
                                accentColor = ConceptMintAccent,
                                onClick = {
                                    UsbExclusiveAudioManager.setEngineMode(context, UsbExclusiveEngineMode.HARDWARE_EXCLUSIVE)
                                },
                                modifier = Modifier.weight(1f)
                            )
                            UsbModeChoiceTile(
                                title = if (isEn) "System Direct" else "系统直连",
                                subtitle = if (isEn) "Keep notifications" else "保留来电/微信提示音",
                                selected = usbState.engineMode == UsbExclusiveEngineMode.SYSTEM_DIRECT_ONLY,
                                accentColor = secondaryRoles.primary,
                                onClick = {
                                    UsbExclusiveAudioManager.setEngineMode(context, UsbExclusiveEngineMode.SYSTEM_DIRECT_ONLY)
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
            // 4. 折叠式硬件诊断信息（默认关闭 0 开销，按需展开刷新并一键复制）
            UsbDiagnosticsCollapsibleCard(isEn = isEn)
            Spacer(modifier = Modifier.height(6.dp))
        }
    }

    if (showFullScaleConfirmDialog) {
        UsbFullScaleVolumeConfirmDialog(
            isEn = isEn,
            onDismiss = { showFullScaleConfirmDialog = false },
            onConfirm = {
                showFullScaleConfirmDialog = false
                UsbExclusiveAudioManager.setVolumeFixedFullScale(context, true)
                Toast.makeText(
                    context,
                    if (isEn) "Locked DAC hardware output at 0 dB" else "已锁定 DAC 硬件输出为 0 dB 满幅直出",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }
}

@Composable
internal fun UsbModeChoiceTile(
    title: String,
    subtitle: String,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val bg = if (selected) {
        accentColor.copy(alpha = if (isDark) 0.20f else 0.14f)
    } else {
        MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.45f else 0.72f)
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bg,
        modifier = modifier.softCardClickable(shape = RoundedCornerShape(14.dp), onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                fontSize = 12.5.sp,
                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                color = if (selected) accentColor else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontSize = 10.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun UsbFullScaleVolumeConfirmDialog(
    isEn: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (isEn) "Enable 0 dB Full-Scale Output?" else "确认开启 0 dB 满幅直出锁定？",
                fontWeight = FontWeight.ExtraBold
            )
        },
        text = {
            Text(
                text = if (isEn) {
                    "This locks your USB DAC hardware gain to 0.0 dB (maximum line level). Direct use with sensitive IEMs or headphones may cause sudden loud volume and hearing discomfort. Enable only when connected to an external amplifier with its own physical volume knob."
                } else {
                    "开启后将把 USB DAC 硬件增益固定在 0.0 dB 最大电平输出，且手机音量键不再衰减音量。\n\n直推高敏耳塞/耳机可能造成瞬间爆音或听力损伤，仅建议在外接带独立物理音量旋钮的耳放或台放时开启。"
                },
                lineHeight = 20.sp
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = if (isEn) "Confirm 0 dB Lock" else "已知悉风险，确认开启",
                    color = ConceptCoralAccent,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isEn) "Cancel" else "取消")
            }
        }
    )
}

@Composable
internal fun UsbHardwareVolumeModeSelector(
    currentMode: UsbHardwareVolumeMode,
    isEn: Boolean,
    onSelectMode: (UsbHardwareVolumeMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = if (isEn) "Volume Control Compatibility" else "音量兼容模式（无声/音量异常时可切换）",
            fontSize = 11.2.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            UsbModeChoiceTile(
                title = if (isEn) "Hardware" else "硬件音量",
                subtitle = if (isEn) "Bit-Perfect" else "默认推荐",
                selected = currentMode == UsbHardwareVolumeMode.AUTO_HARDWARE,
                accentColor = ConceptMintAccent,
                onClick = { onSelectMode(UsbHardwareVolumeMode.AUTO_HARDWARE) },
                modifier = Modifier.weight(1f)
            )
            UsbModeChoiceTile(
                title = if (isEn) "0 dB + Soft" else "0 dB+软件",
                subtitle = if (isEn) "Fix mute bug" else "防固件静音",
                selected = currentMode == UsbHardwareVolumeMode.FIXED_0DB_SOFTWARE_VOL,
                accentColor = ConceptCyanAccent,
                onClick = { onSelectMode(UsbHardwareVolumeMode.FIXED_0DB_SOFTWARE_VOL) },
                modifier = Modifier.weight(1f)
            )
            UsbModeChoiceTile(
                title = if (isEn) "0 dB Lock" else "0 dB 锁定",
                subtitle = if (isEn) "Ext. amp" else "外接台放",
                selected = currentMode == UsbHardwareVolumeMode.FIXED_0DB_LOCK,
                accentColor = ConceptAmberAccent,
                onClick = { onSelectMode(UsbHardwareVolumeMode.FIXED_0DB_LOCK) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
internal fun UsbDiagnosticsCollapsibleCard(
    isEn: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var diagText by remember { mutableStateOf("") }
    val cardBg = conceptElevatedSurfaceColor()
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    LaunchedEffect(expanded) {
        if (expanded) {
            diagText = withContext(Dispatchers.IO) {
                UsbExclusiveAudioManager.buildDiagnosticsReport()
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = cardBg,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .softRowClickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BugReport,
                        contentDescription = null,
                        tint = subText,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (isEn) "Hardware Diagnostics" else "硬件诊断信息（一键复制）",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = subText,
                    modifier = Modifier.size(18.dp)
                )
            }

            ConceptSmoothCollapsible(
                expanded = expanded,
                modifier = Modifier.fillMaxWidth()
            ) {
                val scope = rememberCoroutineScope()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = diagText.ifBlank { if (isEn) "Loading..." else "读取中..." },
                            fontSize = 10.5.sp,
                            lineHeight = 14.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = subText,
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                            modifier = Modifier
                                .weight(1f)
                                .softCardClickable(shape = RoundedCornerShape(10.dp)) {
                                    scope.launch {
                                        diagText = withContext(Dispatchers.IO) {
                                            UsbExclusiveAudioManager.buildDiagnosticsReport()
                                        }
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = subText, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (isEn) "Refresh" else "刷新诊断",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = ConceptMintAccent.copy(alpha = 0.16f),
                            modifier = Modifier
                                .weight(1f)
                                .softCardClickable(shape = RoundedCornerShape(10.dp)) {
                                    scope.launch {
                                        val latest = withContext(Dispatchers.IO) {
                                            UsbExclusiveAudioManager.buildDiagnosticsReport()
                                        }
                                        diagText = latest
                                        runCatching {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            cm?.setPrimaryClip(ClipData.newPlainText("BreezeMusic USB Diagnostics", latest))
                                        }
                                        Toast.makeText(
                                            context,
                                            if (isEn) "USB diagnostics copied" else "已复制 USB 硬件诊断信息",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = ConceptMintAccent, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (isEn) "Copy Report" else "一键复制",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = ConceptMintAccent
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
