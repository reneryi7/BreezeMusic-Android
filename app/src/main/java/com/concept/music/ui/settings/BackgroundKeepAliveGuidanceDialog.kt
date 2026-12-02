package com.concept.music.ui.settings

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.SettingsApplications
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.service.BackgroundKeepAliveAdapter
import com.concept.music.service.BackgroundKeepAliveDiagnostics
import com.concept.music.ui.theme.ConceptAmberAccent
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.softClickable
import com.concept.music.widget.WidgetHostRom

private val KEEP_ALIVE_ROM_TABS = listOf(
    WidgetHostRom.COLOR_OS to "ColorOS",
    WidgetHostRom.HYPER_OS_MIUI to "澎湃OS",
    WidgetHostRom.ORIGIN_OS to "OriginOS",
    WidgetHostRom.HARMONY_EMUI to "鸿蒙",
    WidgetHostRom.MAGIC_OS to "荣耀",
    WidgetHostRom.ONE_UI to "One UI",
    WidgetHostRom.FLYME to "Flyme",
    WidgetHostRom.AOSP_OTHER to "原生"
)

/**
 * 全厂商后台播放保活与划卡防中断适配向导弹窗：
 * - 实时呈现本机 3 大系统健康维度（通知与渠道 / 电池白名单 / 后台限制状态）；
 * - 默认锁定本机识别到的 ROM（支持切换查阅 8 大主流系统），诚实透明说明划卡强杀成因并提供一键直达跳转与分步清单。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BackgroundKeepAliveGuidanceDialog(
    diagnostics: BackgroundKeepAliveDiagnostics,
    onRequestNotificationPermission: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onRequestBatteryWhitelist: () -> Unit,
    onOpenOemBatterySettings: (WidgetHostRom) -> Unit,
    onOpenOemAutoStartSettings: (WidgetHostRom) -> Unit,
    onOpenAppDetails: () -> Unit,
    onDismiss: () -> Unit
) {
    var viewingRom by remember(diagnostics.rom) { mutableStateOf(diagnostics.rom) }
    val guidance = remember(viewingRom) {
        BackgroundKeepAliveAdapter.buildOemKeepAliveGuidance(viewingRom)
    }
    val scrollState = rememberScrollState()

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = guidance.title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    shape = CircleShape,
                    color = ConceptPrimary.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = "已识别本机系统：${diagnostics.rom.displayName}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ConceptPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 1. 本机 3 项实时系统体检卡片
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.045f)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "本机实时体检",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            KeepAliveDiagnosticRow(
                                label = "通知与媒体播放渠道",
                                ok = diagnostics.isNotificationReady,
                                statusText = when {
                                    !diagnostics.isNotificationMediaAppEnabled -> "应用内已关闭"
                                    !diagnostics.hasPostNotificationsPermission -> "未授予通知权限"
                                    !diagnostics.areSystemNotificationsEnabled -> "系统通知已关"
                                    !diagnostics.isMediaChannelEnabled -> "播放渠道已屏蔽"
                                    else -> "已就绪"
                                }
                            )
                            KeepAliveDiagnosticRow(
                                label = "AOSP 电池优化白名单",
                                ok = diagnostics.isIgnoringBatteryOptimizations,
                                statusText = if (diagnostics.isIgnoringBatteryOptimizations) "已忽略电池优化" else "未加入白名单"
                            )
                            KeepAliveDiagnosticRow(
                                label = "系统后台运行限制",
                                ok = !diagnostics.isBackgroundRestricted,
                                statusText = if (diagnostics.isBackgroundRestricted) "已被系统限制" else "未受系统限制",
                                errorTint = ConceptCoralAccent
                            )
                        }
                    }

                    // 2. 8 大系统指引快捷切换胶囊
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        KEEP_ALIVE_ROM_TABS.forEach { (romOption, shortLabel) ->
                            val isSelected = viewingRom == romOption
                            val isDetected = diagnostics.rom == romOption
                            Surface(
                                shape = CircleShape,
                                color = if (isSelected) {
                                    ConceptPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
                                },
                                modifier = Modifier.softClickable(
                                    pressScale = 0.94f,
                                    onClick = { viewingRom = romOption }
                                )
                            ) {
                                Text(
                                    text = if (isDetected) "$shortLabel·本机" else shortLabel,
                                    fontSize = 10.5.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    // 3. 系统机制说明卡片
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = ConceptPrimary.copy(alpha = 0.09f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 11.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = null,
                                tint = ConceptPrimary,
                                modifier = Modifier
                                    .padding(top = 1.dp)
                                    .size(16.dp)
                            )
                            Text(
                                text = guidance.swipeKillExplanation,
                                fontSize = 11.5.sp,
                                lineHeight = 16.5.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    // 4. 分步配置清单
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Text(
                                text = "${guidance.shortRomLabel} 推荐配置步骤",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            guidance.checklistSteps.forEachIndexed { index, step ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = if (index == guidance.checklistSteps.lastIndex) {
                                            ConceptVioletAccent.copy(alpha = 0.18f)
                                        } else {
                                            ConceptPrimary.copy(alpha = 0.16f)
                                        },
                                        modifier = Modifier
                                            .padding(top = 1.dp)
                                            .size(19.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = "${index + 1}",
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (index == guidance.checklistSteps.lastIndex) ConceptVioletAccent else ConceptPrimary
                                            )
                                        }
                                    }
                                    Text(
                                        text = step,
                                        fontSize = 12.sp,
                                        lineHeight = 16.5.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    // 5. 一键直达系统配置操作区
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        if (!diagnostics.isNotificationReady) {
                            Button(
                                onClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        !diagnostics.hasPostNotificationsPermission
                                    ) {
                                        onRequestNotificationPermission()
                                    } else {
                                        onOpenNotificationSettings()
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ConceptAmberAccent,
                                    contentColor = Color(0xFF1A1200)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.NotificationsActive,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        !diagnostics.hasPostNotificationsPermission
                                    ) "立即授予系统通知权限" else "开启媒体播放通知渠道",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    if (!diagnostics.isIgnoringBatteryOptimizations) {
                                        onRequestBatteryWhitelist()
                                    } else {
                                        onOpenOemBatterySettings(viewingRom)
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.BatteryChargingFull,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (!diagnostics.isIgnoringBatteryOptimizations) {
                                        "加入电池白名单"
                                    } else {
                                        guidance.batteryButtonLabel
                                    },
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }

                            if (guidance.supportsAutoStartJump && guidance.autoStartButtonLabel != null) {
                                FilledTonalButton(
                                    onClick = { onOpenOemAutoStartSettings(viewingRom) },
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.RocketLaunch,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = guidance.autoStartButtonLabel,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                            } else {
                                FilledTonalButton(
                                    onClick = onOpenAppDetails,
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.SettingsApplications,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "应用信息页",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        if (guidance.supportsAutoStartJump) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onOpenNotificationSettings,
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        text = "通知与渠道",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                                OutlinedButton(
                                    onClick = onOpenAppDetails,
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        text = "应用信息页",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("我知道了", fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
private fun KeepAliveDiagnosticRow(
    label: String,
    ok: Boolean,
    statusText: String,
    errorTint: Color = ConceptAmberAccent
) {
    val tint = if (ok) ConceptMintAccent else errorTint
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = tint.copy(alpha = 0.14f)
        ) {
            Text(
                text = statusText,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                color = tint,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
            )
        }
    }
}
