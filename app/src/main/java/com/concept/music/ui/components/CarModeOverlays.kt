package com.concept.music.ui.components

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.service.*
import com.concept.music.ui.settings.LyricOffsetCustomInputDialog
import com.concept.music.ui.theme.*
import kotlin.math.roundToInt

/**
 * 历史车载蓝牙底部询问浮层占位入口（保留公开函数签名以兼容宿主调用方）：
 * 现已升级为蓝牙设备四分类静默自动识别（耳机 / 音箱 / 手表 / 车机 / 普通外设），
 * 未知或非车机蓝牙默认安全走常规蓝牙外设、零弹窗打扰，用户可在「车载互联」设置页随时一键标记或改回。
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun IsolatedCarBluetoothPromptHost(
    visible: Boolean = true,
    onDecisionApplied: () -> Unit = {}
) {
    // 零弹窗打扰：不再在连接未知蓝牙或新蓝牙时自动弹出全屏/底部询问卡片
}

/**
 * 播放页顶部「车载模式」胶囊点击弹出的座舱声学快捷控制面板：
 * 大字号、高对比度、无边框大触控热区，支持一秒切换四款座舱声场与蓝牙呼吸歌词。
 */
@Composable
fun CarModeQuickControlSheet(
    accentColor: Color = ConceptCyanAccent,
    secondaryAccentColor: Color = ConceptPrimary,
    onDismiss: () -> Unit,
    onSyncLyricOffset: () -> Unit = {}
) {
    val context = LocalContext.current
    val carState by CarSessionManager.state.collectAsState()
    var showQuickCarOffsetDialog by remember { mutableStateOf(false) }
    val sheetBaseBg = Color(0xFF0E1522)
    val primaryRoles = rememberAnimatedCoverColorRoles(
        targetSeedColor = accentColor,
        isDark = true,
        baseSurfaceColor = sheetBaseBg
    )
    val secondaryRoles = rememberAnimatedCoverColorRoles(
        targetSeedColor = secondaryAccentColor,
        isDark = true,
        baseSurfaceColor = sheetBaseBg
    )
    val cabinAccent = primaryRoles.primary
    val cabinSecondary = secondaryRoles.primary

    ConceptAdaptiveBottomSheetContainer(
        onDismiss = onDismiss,
        zIndex = 96f,
        maxCardWidth = 540.dp,
        portraitMaxHeight = 680.dp,
        wrapContentHeight = true,
        containerColor = sheetBaseBg,
        showDragHandle = true
    ) { _ ->
        CompositionLocalProvider(LocalContentColor provides Color.White) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(cabinAccent.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DirectionsCar,
                            contentDescription = null,
                            tint = cabinAccent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "车载座舱声学中心",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 17.sp,
                            color = Color.White
                        )
                        Text(
                            text = "${carState.activeConnectionSource.label} · ${carState.activeCarDeviceName.ifBlank { "已自动保护日常音效" }}",
                            fontSize = 12.sp,
                            color = cabinAccent
                        )
                    }
                }
            }

            Text(
                text = "座舱声场预设",
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = Color.White.copy(alpha = 0.78f)
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CarCabinAcousticMode.entries.chunked(2).forEach { rowModes ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowModes.forEach { mode ->
                            val selected = carState.cabinAcousticMode == mode
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (selected) {
                                    cabinAccent.copy(alpha = 0.22f)
                                } else {
                                    Color.White.copy(alpha = 0.06f)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .softCardClickable(
                                        shape = RoundedCornerShape(16.dp),
                                        onClick = { CarSessionManager.setCabinAcousticMode(mode) }
                                    )
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (selected) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(cabinAccent)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                        }
                                        Text(
                                            text = mode.label,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 14.sp,
                                            color = if (selected) cabinAccent else Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = mode.shortBadge,
                                        fontSize = 11.2.sp,
                                        color = Color.White.copy(alpha = 0.62f),
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color.White.copy(alpha = 0.055f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = "车机中控与仪表盘同步歌词",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp,
                                color = Color.White
                            )
                            Text(
                                text = "前奏自动跳过制作信息 · 间奏优雅显示音符",
                                fontSize = 11.sp,
                                color = Color.White.copy(alpha = 0.62f)
                            )
                        }
                        Switch(
                            checked = carState.carBluetoothLyricEnabled,
                            onCheckedChange = { CarSessionManager.setCarBluetoothLyricEnabled(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = primaryRoles.onPrimary,
                                checkedTrackColor = cabinAccent
                            )
                        )
                    }

                    ConceptSmoothCollapsible(
                        expanded = carState.carBluetoothLyricEnabled,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val offsetSign = if (carState.carLyricOffsetMs > 0) "+" else ""
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "车机歌词延迟校准（负延后 · 正提前）",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White.copy(alpha = 0.80f)
                                )
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = cabinAccent.copy(alpha = 0.18f),
                                    modifier = Modifier.softCardClickable(
                                        shape = RoundedCornerShape(8.dp),
                                        onClick = { showQuickCarOffsetDialog = true }
                                    )
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    ) {
                                        Text(
                                            text = "${offsetSign}${carState.carLyricOffsetMs} ms",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = cabinAccent
                                        )
                                        Icon(
                                            imageVector = Icons.Rounded.Edit,
                                            contentDescription = "手动输入毫秒",
                                            tint = cabinAccent,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                            }
                            Slider(
                                value = carState.carLyricOffsetMs.toFloat().coerceIn(
                                    CarSessionManager.CAR_LYRIC_OFFSET_MIN_MS.toFloat(),
                                    CarSessionManager.CAR_LYRIC_OFFSET_MAX_MS.toFloat()
                                ),
                                onValueChange = { raw ->
                                    val snapped = ((raw / 50f).roundToInt() * 50L).coerceIn(
                                        CarSessionManager.CAR_LYRIC_OFFSET_MIN_MS,
                                        CarSessionManager.CAR_LYRIC_OFFSET_MAX_MS
                                    )
                                    CarSessionManager.setCarLyricOffsetMs(snapped)
                                    onSyncLyricOffset()
                                },
                                valueRange = CarSessionManager.CAR_LYRIC_OFFSET_MIN_MS.toFloat()..CarSessionManager.CAR_LYRIC_OFFSET_MAX_MS.toFloat(),
                                colors = SliderDefaults.colors(
                                    thumbColor = cabinAccent,
                                    activeTrackColor = cabinAccent,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.18f)
                                )
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    "-200" to (carState.carLyricOffsetMs - 200L),
                                    "-50" to (carState.carLyricOffsetMs - 50L),
                                    "默认" to -250L,
                                    "+50" to (carState.carLyricOffsetMs + 50L),
                                    "+200" to (carState.carLyricOffsetMs + 200L)
                                ).forEach { (btnLabel, targetMs) ->
                                    val isDefaultPill = btnLabel == "默认" && carState.carLyricOffsetMs == -250L
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isDefaultPill) cabinAccent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.08f),
                                        modifier = Modifier
                                            .weight(1f)
                                            .softCardClickable(
                                                shape = RoundedCornerShape(10.dp),
                                                onClick = {
                                                    CarSessionManager.setCarLyricOffsetMs(targetMs)
                                                    onSyncLyricOffset()
                                                }
                                            )
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(vertical = 7.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = btnLabel,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isDefaultPill) cabinAccent else Color.White.copy(alpha = 0.88f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        color = Color.White.copy(alpha = 0.08f)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val pct = (carState.navDuckingTargetGain * 100f).roundToInt()
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = "导航播报自动柔和降音 ($pct%)",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp,
                                color = Color.White
                            )
                            Text(
                                text = "导航说话时自然压低音乐并让出人声，听清每句路况提示",
                                fontSize = 11.sp,
                                color = Color.White.copy(alpha = 0.62f)
                            )
                        }
                        Switch(
                            checked = carState.smartNavDuckingEnabled,
                            onCheckedChange = { CarSessionManager.setSmartNavDuckingEnabled(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = secondaryRoles.onPrimary,
                                checkedTrackColor = cabinSecondary
                            )
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = ConceptCoralAccent.copy(alpha = 0.16f),
                modifier = Modifier
                    .fillMaxWidth()
                    .softCardClickable(
                        shape = RoundedCornerShape(14.dp),
                        onClick = {
                            CarSessionManager.disconnectCurrentCarSessionTemporarily(context)
                            onSyncLyricOffset()
                            requestDismiss()
                            Toast.makeText(context, "已临时退出车载模式并还原手机日常音效", Toast.LENGTH_SHORT).show()
                        }
                    )
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PowerSettingsNew,
                        contentDescription = null,
                        tint = ConceptCoralAccent,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "退出当前车载状态并还原日常音效",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.sp,
                        color = ConceptCoralAccent
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
        }
    }

    if (showQuickCarOffsetDialog) {
        LyricOffsetCustomInputDialog(
            title = "手动设置车载蓝牙歌词校准",
            directionHint = "车机歌词慢于歌声请填正数（如 +1200 提前推送）；声音慢于歌词请填负数（如 -1200 延后推送）。",
            currentMs = carState.carLyricOffsetMs,
            minMs = CarSessionManager.CAR_LYRIC_OFFSET_MIN_MS,
            maxMs = CarSessionManager.CAR_LYRIC_OFFSET_MAX_MS,
            accentColor = cabinAccent,
            onConfirm = { value ->
                CarSessionManager.setCarLyricOffsetMs(value)
                onSyncLyricOffset()
            },
            onDismiss = { showQuickCarOffsetDialog = false }
        )
    }
}
