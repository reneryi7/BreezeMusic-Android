package com.concept.music.ui.components

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.BuildConfig
import com.concept.music.service.*
import com.concept.music.ui.settings.LyricOffsetCustomInputDialog
import com.concept.music.ui.theme.*
import kotlin.math.roundToInt

/**
 * 首次连接疑似车载蓝牙时的单次底部高定询问浮层（仅在 `phone` 构建变体挂载）：
 * 一次点击永久记住（加入我的车机白名单自动挂载声学 / 标记普通蓝牙耳机永不再扰）。
 */
@Composable
fun IsolatedCarBluetoothPromptHost(
    visible: Boolean = true,
    onDecisionApplied: () -> Unit = {}
) {
    if (BuildConfig.IS_TABLET_FLAVOR || !visible) return
    val context = LocalContext.current
    val carState by CarSessionManager.state.collectAsState()
    val candidate = carState.pendingPromptCandidate
    var cachedCandidate by remember { mutableStateOf(candidate) }
    if (candidate != null) {
        cachedCandidate = candidate
    }
    val promptVisible = candidate != null && carState.featureEnabled && !carState.isCarModeActive

    ConceptSoftFloatingVisibility(
        visible = promptVisible,
        slideOffsetYDp = 26.dp,
        modifier = Modifier.fillMaxSize()
    ) { progressProvider ->
        val activeCandidate = cachedCandidate ?: return@ConceptSoftFloatingVisibility
        Box(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 86.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .conceptSoftPopupShadow(
                        cornerRadius = 24.dp,
                        isDark = true,
                        ambientAlphaMultiplier = 1.0f,
                        progressProvider = progressProvider
                    )
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = Color(0xFF101827),
                    contentColor = Color.White,
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            alpha = (progressProvider() * 1.45f).coerceIn(0f, 1f)
                        }
                ) {
                Column(
                    modifier = Modifier
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    ConceptCyanAccent.copy(alpha = 0.14f),
                                    Color.Transparent
                                )
                            )
                        )
                        .padding(horizontal = 18.dp, vertical = 16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(ConceptCyanAccent.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DirectionsCar,
                                contentDescription = null,
                                tint = ConceptCyanAccent,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "检测到车载蓝牙「${activeCandidate.displayName}」",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 14.5.sp,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "是否开启主驾皇帝位声场、导航平滑闪避与中控蓝牙歌词？下车自动还原。",
                                fontSize = 11.5.sp,
                                lineHeight = 15.5.sp,
                                color = Color.White.copy(alpha = 0.74f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color.White.copy(alpha = 0.08f),
                            modifier = Modifier
                                .weight(1f)
                                .softCardClickable(
                                    shape = RoundedCornerShape(12.dp),
                                    onClick = {
                                        CarSessionManager.dismissPendingPromptAsNonCar(context)
                                        onDecisionApplied()
                                    }
                                )
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "不是车机 (不再提示)",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White.copy(alpha = 0.80f)
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = ConceptCyanAccent.copy(alpha = 0.24f),
                            modifier = Modifier
                                .weight(1f)
                                .softCardClickable(
                                    shape = RoundedCornerShape(12.dp),
                                    onClick = {
                                        CarSessionManager.confirmPendingPromptAsCar(context)
                                        onDecisionApplied()
                                        Toast.makeText(
                                            context,
                                            "已开启车载模式 · 断开车机后自动还原日常音效",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                )
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = ConceptCyanAccent,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "设为我的车机",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = ConceptCyanAccent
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

/**
 * 播放页顶部「车载模式」胶囊点击弹出的座舱声学快捷控制面板：
 * 大字号、高对比度、无边框大触控热区，支持一秒切换四款座舱声场与蓝牙呼吸歌词。
 */
@Composable
fun CarModeQuickControlSheet(
    onDismiss: () -> Unit,
    onSyncLyricOffset: () -> Unit = {}
) {
    val context = LocalContext.current
    val carState by CarSessionManager.state.collectAsState()
    var showQuickCarOffsetDialog by remember { mutableStateOf(false) }

    ConceptAdaptiveBottomSheetContainer(
        onDismiss = onDismiss,
        zIndex = 96f,
        maxCardWidth = 540.dp,
        portraitMaxHeight = 680.dp,
        wrapContentHeight = true,
        containerColor = Color(0xFF0E1522),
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
                            .background(ConceptCyanAccent.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DirectionsCar,
                            contentDescription = null,
                            tint = ConceptCyanAccent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "车载模式",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 17.sp,
                            color = Color.White
                        )
                        Text(
                            text = "${carState.activeConnectionSource.label} · ${carState.activeCarDeviceName.ifBlank { "日常音效已保护" }}",
                            fontSize = 12.sp,
                            color = ConceptCyanAccent
                        )
                    }
                }
            }

            Text(
                text = "座舱音效模式",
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
                                    ConceptCyanAccent.copy(alpha = 0.22f)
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
                                                    .background(ConceptCyanAccent)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                        }
                                        Text(
                                            text = mode.label,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 14.sp,
                                            color = if (selected) ConceptCyanAccent else Color.White,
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
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = "蓝牙设备实时歌词",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp,
                                color = Color.White
                            )
                            Text(
                                text = "向车机中控/支持歌词的蓝牙设备同步当前歌词",
                                fontSize = 11.sp,
                                color = Color.White.copy(alpha = 0.62f)
                            )
                        }
                        Switch(
                            checked = carState.carBluetoothLyricEnabled,
                            onCheckedChange = { CarSessionManager.setCarBluetoothLyricEnabled(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = ConceptCyanAccent
                            )
                        )
                    }

                    AnimatedVisibility(
                        visible = carState.carBluetoothLyricEnabled,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val secText = String.format(java.util.Locale.getDefault(), "%+.1fs", carState.carLyricOffsetMs / 1000f)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "车机歌词快慢微调",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White.copy(alpha = 0.80f),
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                )
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = ConceptCyanAccent.copy(alpha = 0.18f),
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
                                            text = if (carState.carLyricOffsetMs == 0L) "0.0s" else secText,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = ConceptCyanAccent
                                        )
                                        Icon(
                                            imageVector = Icons.Rounded.Edit,
                                            contentDescription = "手动输入",
                                            tint = ConceptCyanAccent,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(
                                    "延后 0.1s" to (carState.carLyricOffsetMs - 100L),
                                    "归零" to 0L,
                                    "提前 0.1s" to (carState.carLyricOffsetMs + 100L)
                                ).forEach { (btnLabel, targetMs) ->
                                    val isResetActive = btnLabel == "归零" && carState.carLyricOffsetMs == 0L
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isResetActive) ConceptCyanAccent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.08f),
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
                                            modifier = Modifier.padding(vertical = 8.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = btnLabel,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isResetActive) ConceptCyanAccent else Color.White.copy(alpha = 0.88f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val pct = (carState.navDuckingTargetGain * 100f).roundToInt()
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = "导航播报时不打断音乐 ($pct%)",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp,
                                color = Color.White
                            )
                            Text(
                                text = "地图播报时自动轻柔压低音乐，播完平滑恢复",
                                fontSize = 11.sp,
                                color = Color.White.copy(alpha = 0.62f)
                            )
                        }
                        Switch(
                            checked = carState.smartNavDuckingEnabled,
                            onCheckedChange = { CarSessionManager.setSmartNavDuckingEnabled(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = ConceptMintAccent
                            )
                        )
                    }
                }
            }

            if (carState.activeConnectionSource == CarConnectionSource.CONFIRMED_BLUETOOTH &&
                carState.currentBluetoothSinks.isNotEmpty()
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color.White.copy(alpha = 0.07f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .softCardClickable(
                            shape = RoundedCornerShape(14.dp),
                            onClick = {
                                CarSessionManager.markActiveCarDeviceAsNonCar(context)
                                onSyncLyricOffset()
                                requestDismiss()
                                Toast.makeText(context, "已将该设备记为普通蓝牙设备并还原日常音效", Toast.LENGTH_SHORT).show()
                            }
                        )
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 11.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Headphones,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.82f),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "这不是车机？切换为普通蓝牙并记住",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.5.sp,
                            color = Color.White.copy(alpha = 0.86f)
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
            accentColor = ConceptCyanAccent,
            onConfirm = { value ->
                CarSessionManager.setCarLyricOffsetMs(value)
                onSyncLyricOffset()
            },
            onDismiss = { showQuickCarOffsetDialog = false }
        )
    }
}
