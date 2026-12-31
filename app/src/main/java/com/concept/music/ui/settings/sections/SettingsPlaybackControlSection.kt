package com.concept.music.ui.settings

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.concept.music.BuildConfig
import com.concept.music.data.model.AudioQuality
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AudioCacheManager
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.AudioFocusMode
import com.concept.music.service.HeadsetClickSensitivity
import com.concept.music.service.MusicDownloadManager
import com.concept.music.ui.theme.*
import com.concept.music.ui.viewmodel.CoverStyle
import com.concept.music.ui.viewmodel.LyricAlignment
import com.concept.music.ui.viewmodel.MusicPlayerViewModel
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt


@OptIn(ExperimentalLayoutApi::class)
internal fun LazyListScope.settingsPlaybackControlSectionItems(
    uiState: SettingsPlayerSlice,
    viewModel: MusicPlayerViewModel,
    context: android.content.Context,
    isEn: Boolean,
    systemAutoRotateEnabled: Boolean,
    wiredAdvancedExpanded: Boolean,
    onToggleWiredAdvancedExpanded: () -> Unit
) {
    val playbackSpeed = uiState.playbackSpeed
    val playbackPitch = uiState.playbackPitch
    val linkPitchToSpeed = uiState.linkPitchToSpeed
    val sleepStopAfterCurrentSong = uiState.sleepStopAfterCurrentSong
    val sleepPendingStopAtTrackEnd = uiState.sleepPendingStopAtTrackEnd
    val sleepExitAppOnFinish = uiState.sleepExitAppOnFinish
    val climaxModeEnabled = uiState.climaxModeEnabled
    val crossfadeSeconds = uiState.crossfadeSeconds
    val manualSkipCrossfadeEnabled = uiState.manualSkipCrossfadeEnabled
    val pauseOnHeadsetDisconnect = uiState.pauseOnHeadsetDisconnect
    val audioFocusMode = uiState.audioFocusMode
    val wiredHeadsetControlEnabled = uiState.wiredHeadsetControlEnabled
    val swapHeadsetDoubleTripleClick = uiState.swapHeadsetDoubleTripleClick
    val headsetClickSensitivity = uiState.headsetClickSensitivity
    val autoPlayOnHeadsetConnect = uiState.autoPlayOnHeadsetConnect
    val autoPlayOnWiredConnect = uiState.autoPlayOnWiredConnect
    val autoPlayOnBluetoothConnect = uiState.autoPlayOnBluetoothConnect
    val autoPlayOnStartup = uiState.autoPlayOnStartup
    val smoothPlayPauseFade = uiState.smoothPlayPauseFade
    val motionOrientationPermissionEnabled = uiState.motionOrientationPermissionEnabled
    // 卡片 0：播放体验与切歌过渡（合并原音质页的淡入淡出/副歌速刷与启动续播/横屏感应）
    item {
        SettingsSectionCard(
            title = if (isEn) "Playback & Transitions" else "播放体验与过渡",
            icon = Icons.Rounded.Tune
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = if (isEn) "Crossfade" else "交叉淡入淡出",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = if (isEn) {
                            if (crossfadeSeconds == 0) {
                                "Off · Zero overhead"
                            } else {
                                "Dual-deck equal-power mix (${crossfadeSeconds}s)"
                            }
                        } else if (crossfadeSeconds == 0) {
                            "已关闭 · 单轨直通零额外占用"
                        } else {
                            "自动连播末尾 ${crossfadeSeconds} 秒双轨等功率平滑混音"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = if (isEn) {
                        if (crossfadeSeconds == 0) "Off" else "${crossfadeSeconds}s"
                    } else {
                        if (crossfadeSeconds == 0) "关闭" else "${crossfadeSeconds} 秒"
                    },
                    color = if (crossfadeSeconds == 0) MaterialTheme.colorScheme.onSurfaceVariant else ConceptPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
                )
            }
            com.concept.music.ui.theme.ConceptSmoothCollapsible(
                expanded = crossfadeSeconds > 0,
                modifier = Modifier.fillMaxWidth()
            ) {
                CrossfadeEqualPowerCurvePreview(
                    crossfadeSeconds = crossfadeSeconds,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 2.dp)
                        .height(44.dp)
                )
            }
            Slider(
                value = crossfadeSeconds.toFloat(),
                onValueChange = { viewModel.setCrossfadeSeconds(kotlin.math.round(it).toInt()) },
                valueRange = 0f..12f,
                steps = 11,
                colors = SliderDefaults.colors(thumbColor = ConceptPrimary, activeTrackColor = ConceptPrimary)
            )

            Spacer(modifier = Modifier.height(6.dp))

            SettingToggleRow(
                title = "手动切歌平滑交叉",
                subtitle = if (isEn) "~1s smooth crossfade when skipping tracks" else "点击下一首、上一首或点歌时，约 1 秒柔和交接不生硬",
                checked = manualSkipCrossfadeEnabled,
                onCheckedChange = { viewModel.setManualSkipCrossfadeEnabled(it) },
                englishTitle = "Manual Skip Crossfade"
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            SettingToggleRow(
                title = if (isEn) "Play/Pause Fade" else "播放/暂停音量渐入渐出",
                subtitle = if (isEn) "" else "点击播放或暂停时音量柔和过渡，不突兀",
                checked = smoothPlayPauseFade,
                onCheckedChange = { viewModel.setSmoothPlayPauseFade(it) }
            )

            Spacer(modifier = Modifier.height(10.dp))

            SettingToggleRow(
                title = if (isEn) "Resume on Launch" else "启动时自动续播",
                subtitle = if (isEn) "" else "打开应用后自动恢复上次正在听的歌曲",
                checked = autoPlayOnStartup,
                onCheckedChange = { viewModel.setAutoPlayOnStartup(it) }
            )

            Spacer(modifier = Modifier.height(10.dp))

            SettingToggleRow(
                title = if (isEn) "Chorus Preview" else "副歌速刷",
                subtitle = if (isEn) "" else "切歌时直接从高潮副歌段落开始试听",
                checked = climaxModeEnabled,
                onCheckedChange = { viewModel.setClimaxMode(it) },
                thumbColor = VipGold
            )

            Spacer(modifier = Modifier.height(10.dp))

            SettingToggleRow(
                title = if (isEn) "Auto Landscape Player" else "横放手机自动进入横屏播放",
                subtitle = if (isEn) "" else if (systemAutoRotateEnabled) {
                    "打开播放页横放手机时自动切换横屏（与权限管理「横屏感应」同步）"
                } else {
                    "需先在手机下拉栏开启「自动旋转」（当前系统未开启；与权限管理「横屏感应」同步）"
                },
                checked = motionOrientationPermissionEnabled,
                onCheckedChange = { enabled ->
                    viewModel.setMotionOrientationPermissionEnabled(enabled)
                }
            )
        }
    }

    // 卡片 1：倍速、音调与睡眠定时（由原独立分类精简合并，保留局部倒计时订阅隔离防重组）
    item(key = "sleep_timer_card") {
        val sleepTimerRemainingSec by remember(viewModel) {
            viewModel.uiState.map { it.sleepTimerRemainingSec }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = viewModel.uiState.value.sleepTimerRemainingSec)
        val sleepTimerSelectedPresetMinutes by remember(viewModel) {
            viewModel.uiState.map { it.sleepTimerSelectedPresetMinutes }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = viewModel.uiState.value.sleepTimerSelectedPresetMinutes)
        val isSleepActive = sleepTimerRemainingSec > 0L || sleepPendingStopAtTrackEnd
        val sleepStatusText = if (isEn) {
            when {
                sleepTimerRemainingSec > 0L -> "${sleepTimerRemainingSec / 60}m ${sleepTimerRemainingSec % 60}s remaining" +
                    if (sleepExitAppOnFinish) " · exit app" else ""
                sleepPendingStopAtTrackEnd -> if (sleepExitAppOnFinish) "Exits app after current track" else "Stops after current track"
                else -> "Off"
            }
        } else {
            when {
                sleepTimerRemainingSec > 0L -> "剩余 ${sleepTimerRemainingSec / 60}分${sleepTimerRemainingSec % 60}秒" +
                    if (sleepExitAppOnFinish) " · 到点关闭应用" else ""
                sleepPendingStopAtTrackEnd -> if (sleepExitAppOnFinish) "播完当前歌曲后退出并关闭应用" else "播完当前歌曲后停止"
                else -> "定时未开启"
            }
        }
        SettingsSectionCard(
            title = if (isEn) "Speed & Sleep Timer" else "倍速与睡眠定时",
            icon = Icons.Rounded.Bedtime
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (isEn) {
                        "Speed ${String.format(Locale.getDefault(), "%.2f", playbackSpeed)}x · Pitch ${String.format(Locale.getDefault(), "%.2f", playbackPitch)}x"
                    } else {
                        "倍速 ${String.format(Locale.getDefault(), "%.2f", playbackSpeed)}x · 音调 ${String.format(Locale.getDefault(), "%.2f", playbackPitch)}x"
                    },
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (playbackSpeed != 1.0f || playbackPitch != 1.0f) {
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(onClick = { viewModel.resetSpeedAndPitch() }) {
                        Text(if (isEn) "Reset" else "恢复原速", color = ConceptPrimary, maxLines = 1, softWrap = false)
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { preset ->
                    ConceptBorderlessChoicePill(
                        selected = abs(playbackSpeed - preset) < 0.03f,
                        label = "${preset}x",
                        accentColor = ConceptPrimary,
                        onClick = { viewModel.setPlaybackSpeed(preset) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            SettingToggleRow(
                title = if (isEn) "Link Pitch to Speed" else "变速联动变调",
                subtitle = if (isEn) "" else "音调随倍速同步升降",
                checked = linkPitchToSpeed,
                onCheckedChange = { viewModel.setLinkPitchToSpeed(it) }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(if (isEn) "Sleep Timer" else "睡眠定时关闭", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                    Text(
                        text = sleepStatusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isSleepActive) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isSleepActive) {
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(onClick = { viewModel.cancelSleepTimer() }) {
                        Text(if (isEn) "Turn Off" else "取消定时", color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false)
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(15, 30, 45, 60, 90).forEach { mins ->
                    val isPresetActive = sleepTimerRemainingSec > 0L && sleepTimerSelectedPresetMinutes == mins
                    ConceptBorderlessChoicePill(
                        selected = isPresetActive,
                        label = if (isEn) "$mins min" else "${mins}分钟",
                        accentColor = ConceptPrimary,
                        onClick = {
                            viewModel.setSleepTimer(mins, sleepStopAfterCurrentSong, sleepExitAppOnFinish)
                            Toast.makeText(
                                context,
                                if (isEn) {
                                    if (sleepExitAppOnFinish) "Sleep timer: $mins min (exit app)" else "Sleep timer: $mins min"
                                } else {
                                    if (sleepExitAppOnFinish) "已设置 $mins 分钟后停止并关闭应用" else "已设置 $mins 分钟后停止"
                                },
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                }
                ConceptBorderlessChoicePill(
                    selected = sleepPendingStopAtTrackEnd && sleepTimerRemainingSec == 0L,
                    label = if (isEn) "End of track" else "播完本首",
                    accentColor = ConceptPrimary,
                    onClick = {
                        viewModel.setSleepTimer(0, true, sleepExitAppOnFinish)
                        Toast.makeText(
                            context,
                            if (isEn) {
                                if (sleepExitAppOnFinish) "Exits app after current track" else "Stops after current track"
                            } else {
                                if (sleepExitAppOnFinish) "将在当前歌曲播完后退出并关闭应用" else "将在当前歌曲播完后暂停"
                            },
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            SettingToggleRow(
                title = if (isEn) "Finish Current Track" else "播完当前歌曲再停",
                subtitle = if (isEn) "" else "倒计时结束后等待当前歌曲自然播完",
                checked = sleepStopAfterCurrentSong,
                onCheckedChange = { viewModel.setSleepStopAfterCurrentSongPreference(it) }
            )
            Spacer(modifier = Modifier.height(8.dp))
            SettingToggleRow(
                title = if (isEn) "Exit & Close App" else "播完退出并关闭应用",
                subtitle = if (isEn) "" else "定时结束停止播放后自动退出并关闭应用",
                checked = sleepExitAppOnFinish,
                onCheckedChange = { viewModel.setSleepExitAppOnFinishPreference(it) }
            )
        }
    }

    // 卡片 2：与其他应用的声音共存
    item {
        SettingsSectionCard(
            title = "与其他应用的声音共存",
            icon = Icons.Rounded.Layers,
            englishTitle = "Audio Focus"
        ) {
            if (!isEn) {
                Text(
                    text = "选择其他应用发声或导航播报时，音乐的播放方式",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.8.sp,
                    lineHeight = 16.5.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
            }

            val focusChoices = if (isEn) {
                listOf(
                    Triple(AudioFocusMode.EXCLUSIVE, "Exclusive", "Pause when other apps play audio"),
                    Triple(AudioFocusMode.DUCK, "Duck", "Lower volume during prompts"),
                    Triple(AudioFocusMode.MIX, "Mix", "Keep playing with other apps")
                )
            } else {
                listOf(
                    Triple(
                        AudioFocusMode.EXCLUSIVE,
                        "常规独占（音频焦点）",
                        "其他应用出声时自动暂停音乐，导航播报或消息提示时自动暂避"
                    ),
                    Triple(
                        AudioFocusMode.DUCK,
                        "导航或提示音时柔和降音",
                        "其他应用发声时不中断音乐，自动轻轻压低音乐音量作为背景伴奏"
                    ),
                    Triple(
                        AudioFocusMode.MIX,
                        "与其他应用同时播放",
                        "刷视频、玩游戏或发语音时，音乐保持原音量同时播放不打断"
                    )
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                focusChoices.forEach { (mode, modeTitle, modeDesc) ->
                    val selected = audioFocusMode == mode
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) {
                            ConceptCoralAccent.copy(alpha = 0.14f)
                        } else {
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
                        },
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                viewModel.setAudioFocusMode(mode)
                                Toast.makeText(context, if (isEn) modeTitle else "已切换为：$modeTitle", Toast.LENGTH_SHORT).show()
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = modeTitle,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = if (selected) ConceptCoralAccent else MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = modeDesc,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    viewModel.setAudioFocusMode(mode)
                                    Toast.makeText(context, if (isEn) modeTitle else "已切换为：$modeTitle", Toast.LENGTH_SHORT).show()
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = ConceptCoralAccent)
                            )
                        }
                    }
                }
            }
        }
    }

    if (!BuildConfig.IS_CAR_FLAVOR) {
        // 卡片 3：USB DAC 硬件独占输出（归属「播放与外设」，与耳机线控同属外接音频硬件）
        item {
            val usbState by com.concept.music.service.UsbExclusiveAudioManager.state.collectAsStateWithLifecycle()
            var showFullScaleConfirmDialog by remember { mutableStateOf(false) }
            val isUserSpaceHardware = usbState.activeMode == com.concept.music.service.UsbExclusiveActiveMode.USB_HOST_UAC_EXCLUSIVE
            val isApi34BitPerfect = usbState.activeMode == com.concept.music.service.UsbExclusiveActiveMode.BIT_PERFECT_API34
            val isDirectFallback = usbState.activeMode == com.concept.music.service.UsbExclusiveActiveMode.USB_DIRECT_FALLBACK
            val needsUsbAuth = usbState.isWaitingOrDeniedUsbPermission && !isUserSpaceHardware

            val badgeColor = when {
                isUserSpaceHardware -> ConceptMintAccent
                isApi34BitPerfect -> ConceptCyanAccent
                needsUsbAuth -> ConceptAmberAccent
                isDirectFallback -> ConceptCyanAccent
                usbState.connectedUsbDevice != null -> ConceptPrimary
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
                    if (usbState.permissionState == com.concept.music.service.usb.UsbPermissionState.DENIED) {
                        if (isEn) "USB Auth Denied" else "USB 未授权"
                    } else {
                        if (isEn) "Awaiting USB Auth" else "等待 USB 授权"
                    }
                }
                isDirectFallback -> if (isEn) "USB System Direct" else "USB 系统直连"
                usbState.connectedUsbDevice != null -> if (isEn) "DAC Ready" else "已连接"
                else -> if (isEn) "Not Connected" else "未接入"
            }

            SettingsSectionCard(
                title = if (isEn) "USB Exclusive Playback" else "USB 独占输出（外接 DAC）",
                icon = Icons.Rounded.Usb
            ) {
                SettingToggleRow(
                    title = if (isEn) "USB DAC Exclusive Output" else "USB DAC 硬件独占直通",
                    subtitle = if (isEn) {
                        "User-space UAC1/UAC2 hardware takeover bypasses Android SRC on Android 8–17; auto-restores system audio & DSP on exit"
                    } else {
                        "通过 USB Host 直管外接 DAC 绕过系统重采样与通知混音（全机型支持 24/32-bit 源码输出）；关闭独占立即归还系统音频无需重插"
                    },
                    checked = usbState.isPreferenceEnabled,
                    onCheckedChange = { enabled ->
                        com.concept.music.service.UsbExclusiveAudioManager.setPreferenceEnabled(context, enabled)
                        Toast.makeText(
                            context,
                            if (enabled) {
                                if (isEn) "USB exclusive mode enabled" else "已开启 USB 独占输出（接入 USB DAC 自动接管）"
                            } else {
                                if (isEn) "USB exclusive disabled, system audio restored" else "已关闭 USB 独占并归还系统音频"
                            },
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )

                Spacer(modifier = Modifier.height(10.dp))

                // 双模式切换（保留硬件直管独占 vs 系统直连保留通知音）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    com.concept.music.ui.components.UsbModeChoiceTile(
                        title = if (isEn) "Hardware Exclusive" else "硬件直管独占（推荐）",
                        subtitle = if (isEn) "Bypass Android SRC" else "USB 授权直驱 · 绕过系统混音",
                        selected = usbState.engineMode == com.concept.music.service.usb.UsbExclusiveEngineMode.HARDWARE_EXCLUSIVE,
                        accentColor = ConceptMintAccent,
                        onClick = {
                            com.concept.music.service.UsbExclusiveAudioManager.setEngineMode(
                                context,
                                com.concept.music.service.usb.UsbExclusiveEngineMode.HARDWARE_EXCLUSIVE
                            )
                        },
                        modifier = Modifier.weight(1f)
                    )
                    com.concept.music.ui.components.UsbModeChoiceTile(
                        title = if (isEn) "System Direct" else "系统直连",
                        subtitle = if (isEn) "Keep notifications" else "保留微信/来电提示音",
                        selected = usbState.engineMode == com.concept.music.service.usb.UsbExclusiveEngineMode.SYSTEM_DIRECT_ONLY,
                        accentColor = ConceptCyanAccent,
                        onClick = {
                            com.concept.music.service.UsbExclusiveAudioManager.setEngineMode(
                                context,
                                com.concept.music.service.usb.UsbExclusiveEngineMode.SYSTEM_DIRECT_ONLY
                            )
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = conceptElevatedSurfaceColor(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = usbState.connectedUsbDevice?.productName
                                    ?: if (isEn) "No USB DAC detected" else "未检测到外接 USB DAC / 小尾巴",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = badgeColor.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = badgeLabel,
                                    color = badgeColor,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    softWrap = false,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp)
                                )
                            }
                        }

                        if (isUserSpaceHardware && usbState.uacVersionLabel.isNotBlank()) {
                            val protoText = buildString {
                                append(usbState.uacVersionLabel)
                                if (usbState.isAsyncFeedbackActive) {
                                    append(if (isEn) " · Async Feedback" else " · 异步时钟反馈")
                                }
                            }
                            Text(
                                text = if (isEn) "Protocol: $protoText" else "硬件协议：$protoText",
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        val rateStr = com.concept.music.service.UsbExclusiveAudioManager.formatSampleRateShortLabel(
                            usbState.negotiatedSampleRateHz.takeIf { it > 0 } ?: usbState.trackSampleRateHz
                        )
                        val encStr = usbState.negotiatedEncodingLabel.ifBlank { usbState.trackEncodingLabel }
                        val formatLine = listOf(rateStr, encStr).filter { it.isNotBlank() }.joinToString(" · ")
                        if (usbState.isExclusiveActive && formatLine.isNotBlank()) {
                            Text(
                                text = if (isEn) "Output format: $formatLine · DSP bypassed" else "源码规格：$formatLine · 已自动旁路软件音效",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = badgeColor,
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
                            )
                        }

                        val hwRates = usbState.connectedUsbDevice?.supportedSampleRates.orEmpty()
                        if (hwRates.isNotEmpty()) {
                            val hwText = hwRates.take(8).joinToString(" / ") {
                                com.concept.music.service.UsbExclusiveAudioManager.formatSampleRateShortLabel(it)
                            }
                            Text(
                                text = if (isEn) "DAC rates: $hwText" else "硬件支持采样率：$hwText",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (needsUsbAuth) {
                            Button(
                                onClick = {
                                    com.concept.music.service.UsbExclusiveAudioManager.requestUsbHostPermission(context)
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ConceptAmberAccent,
                                    contentColor = Color(0xFF1F1600)
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isEn) "Authorize USB DAC Access" else "授权访问 DAC（启用硬件独占）",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }

                        if (usbState.statusReason.isNotBlank()) {
                            Text(
                                text = usbState.statusReason,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // 音量控制与兼容模式（硬件音量 / 无硬件FU自动软件防炸耳 / 0 dB+软件高精调音 / 0 dB 满幅锁定）
                if (isUserSpaceHardware && (usbState.hardwareVolumeSupported || usbState.isSoftwareVolumeFallback || usbState.volumeFixedFullScale)) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when {
                                usbState.hardwareVolumeMode == com.concept.music.service.usb.UsbHardwareVolumeMode.FIXED_0DB_SOFTWARE_VOL ->
                                    if (isEn) "DAC 0 dB + Software Vol" else "0 dB 硬件 + 软件高精调音"
                                usbState.isSoftwareVolumeFallback ->
                                    if (isEn) "DAC Software Safe Vol" else "DAC 软调防炸耳音量"
                                else ->
                                    if (isEn) "DAC Hardware Volume" else "DAC 硬件音量"
                            },
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                        val pctText = "${(usbState.hardwareVolumePercent * 100f).roundToInt()}%"
                        val dbText = usbState.hardwareVolumeDbLabel
                        Text(
                            text = if (usbState.volumeFixedFullScale) {
                                if (isEn) "Locked · 0.0 dB" else "满幅锁定 · 0.0 dB"
                            } else if (dbText.isNotBlank()) {
                                "$pctText ($dbText)"
                            } else pctText,
                            color = if (usbState.volumeFixedFullScale) ConceptAmberAccent else ConceptMintAccent,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.5.sp,
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
                        )
                    }
                    Slider(
                        value = if (usbState.volumeFixedFullScale) 1f else usbState.hardwareVolumePercent,
                        onValueChange = { next ->
                            com.concept.music.service.UsbExclusiveAudioManager.setHardwareVolumeNormalized(next)
                        },
                        enabled = !usbState.volumeFixedFullScale,
                        valueRange = 0f..1f,
                        colors = SliderDefaults.colors(
                            thumbColor = ConceptMintAccent,
                            activeTrackColor = ConceptMintAccent
                        )
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                com.concept.music.ui.components.UsbHardwareVolumeModeSelector(
                    currentMode = usbState.hardwareVolumeMode,
                    isEn = isEn,
                    onSelectMode = { nextMode ->
                        if (nextMode == com.concept.music.service.usb.UsbHardwareVolumeMode.FIXED_0DB_LOCK) {
                            showFullScaleConfirmDialog = true
                        } else {
                            com.concept.music.service.UsbExclusiveAudioManager.setHardwareVolumeMode(context, nextMode)
                        }
                    }
                )

                Spacer(modifier = Modifier.height(10.dp))
                com.concept.music.ui.components.UsbDiagnosticsCollapsibleCard(isEn = isEn)
            }

            if (showFullScaleConfirmDialog) {
                com.concept.music.ui.components.UsbFullScaleVolumeConfirmDialog(
                    isEn = isEn,
                    onDismiss = { showFullScaleConfirmDialog = false },
                    onConfirm = {
                        showFullScaleConfirmDialog = false
                        com.concept.music.service.UsbExclusiveAudioManager.setVolumeFixedFullScale(context, true)
                        Toast.makeText(
                            context,
                            if (isEn) "Locked DAC hardware output at 0 dB" else "已锁定 DAC 硬件输出为 0 dB 满幅直出",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            }
        }
    }

    item {
        SettingsSectionCard(
            title = if (isEn) "Headset Controls" else "耳机插拔与有线线控",
            icon = Icons.Rounded.Headphones
        ) {
            SettingToggleRow(
                title = if (isEn) "Wired Multi-Click Skip" else "有线耳机线控切歌",
                subtitle = if (isEn) "" else "通过有线耳机暂停键（中键）双击/三击切换上下首",
                checked = wiredHeadsetControlEnabled,
                onCheckedChange = { enabled ->
                    viewModel.setWiredHeadsetControlEnabled(enabled)
                    val msg = if (isEn) {
                        if (enabled) "Wired skip enabled" else "Wired skip disabled"
                    } else if (enabled) {
                        "已开启有线耳机双击/三击切歌"
                    } else {
                        "已关闭有线耳机多击切歌"
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            )

            if (wiredHeadsetControlEnabled) {
                Spacer(modifier = Modifier.height(10.dp))

                SettingToggleRow(
                    title = if (isEn) "Swap Double / Triple Click" else "交换双击/三击切歌方向",
                    subtitle = if (isEn) "" else if (swapHeadsetDoubleTripleClick) "当前：双击上一首 · 三击下一首" else "当前：双击下一首 · 三击上一首（默认）",
                    checked = swapHeadsetDoubleTripleClick,
                    onCheckedChange = { swapped ->
                        viewModel.setSwapHeadsetDoubleTripleClick(swapped)
                    }
                )

                Spacer(modifier = Modifier.height(8.dp))

                ConceptBorderlessChoicePill(
                    selected = wiredAdvancedExpanded,
                    label = if (isEn) {
                        if (wiredAdvancedExpanded) "Hide Sensitivity" else "Click Sensitivity"
                    } else {
                        if (wiredAdvancedExpanded) "收起连击速度与按键说明" else "更多线控微调与按键说明"
                    },
                    accentColor = ConceptCoralAccent,
                    leadingIcon = if (wiredAdvancedExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.Tune,
                    onClick = { onToggleWiredAdvancedExpanded() }
                )

                com.concept.music.ui.theme.ConceptSmoothCollapsible(
                    expanded = wiredAdvancedExpanded,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp)
                    ) {
                        Text(
                            text = "连击判定速度",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            HeadsetClickSensitivity.entries.forEach { sens ->
                                ConceptBorderlessChoicePill(
                                    selected = headsetClickSensitivity == sens,
                                    label = sens.label,
                                    accentColor = ConceptCoralAccent,
                                    onClick = { viewModel.setHeadsetClickSensitivity(sens) }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        val doubleActionText = if (swapHeadsetDoubleTripleClick) "切换上一首" else "切换下一首"
                        val tripleActionText = if (swapHeadsetDoubleTripleClick) "切换下一首" else "切换上一首"
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.62f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "有线耳机按键操作说明（${headsetClickSensitivity.label}）",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = ConceptCoralAccent
                                )
                                Text(
                                    text = "• 单击暂停键（中键）：播放 / 暂停\n• 双击暂停键（中键）：$doubleActionText\n• 三击暂停键（中键）：$tripleActionText",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            SettingToggleRow(
                title = if (isEn) "Pause on Disconnect" else "断开耳机自动暂停",
                subtitle = if (isEn) "" else "拔出有线耳机或蓝牙断开时自动暂停播放",
                checked = pauseOnHeadsetDisconnect,
                onCheckedChange = { viewModel.setPauseOnHeadsetDisconnect(it) }
            )

            Spacer(modifier = Modifier.height(10.dp))

            SettingToggleRow(
                title = if (isEn) "Auto-Play on Connect" else "连接耳机自动开始播放",
                subtitle = if (isEn) "" else "插入有线耳机或连上蓝牙耳机时自动恢复播放",
                checked = autoPlayOnHeadsetConnect,
                onCheckedChange = { enabled ->
                    viewModel.setAutoPlayOnHeadsetConnect(enabled)
                    val msg = if (isEn) {
                        if (enabled) "Auto-play enabled" else "Auto-play disabled"
                    } else if (enabled) {
                        "已开启连接耳机自动播放"
                    } else {
                        "已关闭连接耳机自动播放"
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            )

            if (autoPlayOnHeadsetConnect) {
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ConceptBorderlessChoicePill(
                        selected = autoPlayOnWiredConnect,
                        label = if (isEn) "Wired" else "有线耳机插入自动播",
                        accentColor = ConceptCoralAccent,
                        onClick = { viewModel.setAutoPlayOnWiredConnect(!autoPlayOnWiredConnect) }
                    )
                    ConceptBorderlessChoicePill(
                        selected = autoPlayOnBluetoothConnect,
                        label = if (isEn) "Bluetooth" else "蓝牙耳机连接自动播",
                        accentColor = ConceptCoralAccent,
                        onClick = { viewModel.setAutoPlayOnBluetoothConnect(!autoPlayOnBluetoothConnect) }
                    )
                }
            }
        }
    }
}

/**
 * 静态零动画双轨等功率交叉淡入淡出波形示意图：
 * 直观呈现上一曲余弦淡出（cos）与下一曲正弦淡入（sin）的重叠混音窗口比例，无持续帧刷新开销。
 */
@Composable
internal fun CrossfadeEqualPowerCurvePreview(
    crossfadeSeconds: Int,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val surfaceBg = if (isDark) Color.White.copy(alpha = 0.045f) else Color(0xFF0F1D33).copy(alpha = 0.035f)
    val guideColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val outColor = ConceptPrimary
    val inColor = ConceptCyanAccent
    val overlapRatio = (crossfadeSeconds.coerceIn(1, 12) / 12f).coerceIn(0.14f, 0.72f)
    val outPath = remember { androidx.compose.ui.graphics.Path() }
    val inPath = remember { androidx.compose.ui.graphics.Path() }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(surfaceBg)
    ) {
        androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
            val padX = 12.dp.toPx()
            val padY = 8.dp.toPx()
            val w = (size.width - padX * 2f).coerceAtLeast(1f)
            val h = (size.height - padY * 2f).coerceAtLeast(1f)
            val topY = padY
            val bottomY = padY + h

            val overlapW = w * overlapRatio
            val overlapStart = padX + (w - overlapW) * 0.5f
            val overlapEnd = overlapStart + overlapW

            // 重叠混音区间柔光底纹
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        outColor.copy(alpha = if (isDark) 0.14f else 0.10f),
                        inColor.copy(alpha = if (isDark) 0.14f else 0.10f)
                    ),
                    startX = overlapStart,
                    endX = overlapEnd
                ),
                topLeft = androidx.compose.ui.geometry.Offset(overlapStart, 0f),
                size = androidx.compose.ui.geometry.Size(overlapW, size.height)
            )
            drawLine(
                color = guideColor,
                start = androidx.compose.ui.geometry.Offset(padX, bottomY),
                end = androidx.compose.ui.geometry.Offset(padX + w, bottomY),
                strokeWidth = 1.dp.toPx()
            )

            val samples = 24
            outPath.reset()
            outPath.moveTo(padX, topY)
            outPath.lineTo(overlapStart, topY)
            for (i in 1..samples) {
                val t = i.toFloat() / samples.toFloat()
                val (outG, _) = com.concept.music.service.CrossfadePolicy.computeEqualPowerGains(t)
                val x = overlapStart + overlapW * t
                val y = bottomY - h * outG
                outPath.lineTo(x, y)
            }

            inPath.reset()
            inPath.moveTo(overlapStart, bottomY)
            for (i in 1..samples) {
                val t = i.toFloat() / samples.toFloat()
                val (_, inG) = com.concept.music.service.CrossfadePolicy.computeEqualPowerGains(t)
                val x = overlapStart + overlapW * t
                val y = bottomY - h * inG
                inPath.lineTo(x, y)
            }
            inPath.lineTo(padX + w, topY)

            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(
                width = 2.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            drawPath(path = outPath, color = outColor, style = stroke)
            drawPath(path = inPath, color = inColor, style = stroke)
        }
    }
}
