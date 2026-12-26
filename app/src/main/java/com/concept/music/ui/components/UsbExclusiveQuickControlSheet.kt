package com.concept.music.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.service.UsbExclusiveActiveMode
import com.concept.music.service.UsbExclusiveAudioManager
import com.concept.music.ui.theme.*
import com.concept.music.util.LocalIsEnglishUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 播放页顶栏「USB 独占 / USB 直连」胶囊快捷控制面板（对齐车载座舱快捷面板体验）：
 * - 实时展示外接 USB DAC 型号、协商采样率/位深与硬件支持能力；
 * - 支持一键开关 USB 独占（关闭后无感恢复原有软件音效与交叉淡变）及手动重新探测外设（IO 线程执行，零主线程卡顿）。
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

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            UsbExclusiveAudioManager.refreshConnectedDevices(context)
        }
    }

    val isBitPerfect = usbState.activeMode == UsbExclusiveActiveMode.BIT_PERFECT_API34
    val isDirectFallback = usbState.activeMode == UsbExclusiveActiveMode.USB_DIRECT_FALLBACK
    val badgeColor = when {
        isBitPerfect -> ConceptMintAccent
        isDirectFallback -> secondaryRoles.primary
        usbState.connectedUsbDevice != null -> primaryRoles.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val badgeLabel = when {
        isBitPerfect -> if (isEn) "Bit-Perfect" else "源码独占"
        isDirectFallback -> if (isEn) "USB Direct" else "USB 高精度直连"
        usbState.connectedUsbDevice != null -> if (isEn) "DAC Ready" else "已连接"
        else -> if (isEn) "Not Connected" else "未接入"
    }

    val cardBg = conceptElevatedSurfaceColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    ConceptAdaptiveBottomSheetContainer(
        onDismiss = onDismiss,
        zIndex = 96f,
        portraitMinHeight = 200.dp,
        portraitMaxHeight = 460.dp,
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

        Spacer(modifier = Modifier.height(14.dp))

        // 硬件输出状态信息卡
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
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp)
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
                            text = if (isEn) "Signal Format" else "输出规格",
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
                    val hwText = hwRates.take(6).joinToString(" / ") {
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
                                "Software DSP & crossfade auto-bypassed for pure USB output"
                            } else {
                                "已自动旁路软件音效与交叉淡变；关闭或拔出后自动无感还原"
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

        Spacer(modifier = Modifier.height(10.dp))

        // 一键开关卡片
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = cardBg,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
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
                            "Manage full hardware options in Settings → Playback & Peripherals"
                        } else {
                            "更多硬件说明可在「设置 → 播放与外设」查看"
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
                                if (isEn) "USB exclusive disabled, DSP restored" else "已关闭 USB 独占并恢复原有音效"
                            },
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = if (isBitPerfect) Color.White else primaryRoles.onPrimary,
                        checkedTrackColor = if (isBitPerfect) badgeColor else primaryRoles.primary
                    )
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}
