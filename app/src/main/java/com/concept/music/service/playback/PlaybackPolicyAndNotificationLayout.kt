package com.concept.music.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import com.concept.music.MainActivity
import com.concept.music.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicLong


internal val FFMPEG_EXCLUSIVE_LOSSLESS_MIMES = setOf(
    "audio/ape",
    "audio/x-ape",
    "audio/alac",
    "audio/x-alac",
    "audio/x-wavpack",
    "audio/tta",
    "audio/x-tta"
)

/**
 * P2-1 智能音频解码分流判定（兼顾旧机型零崩溃与新机型硬件省电解码 / Offload）：
 * - APE / ALAC / WavPack / TTA 始终优先走 FFmpeg 软解；
 * - FLAC：Android 8–12 (API <= 31) 全量优先 FFmpeg（彻底规避旧机型损坏的 `c2.android.flac.decoder`）；
 *   Android 12L–16 (API >= 32) 仅 24-bit/32-bit/Float 或 >48kHz Hi-Res FLAC 优先 FFmpeg，
 *   标准 16-bit <=48kHz FLAC 放行硬件 `MediaCodecAudioRenderer`（并保留 `EXTENSION_RENDERER_MODE_ON` 自动回退 FFmpeg）；
 * - MP3 / AAC / Opus / Vorbis / OGG 优先走硬件 `MediaCodecAudioRenderer`（支持熄屏 Audio Offload）。
 */
@OptIn(UnstableApi::class)
internal fun shouldPreferFfmpegForFormatPolicy(
    mimeType: String?,
    pcmEncoding: Int,
    sampleRate: Int,
    sdkInt: Int = Build.VERSION.SDK_INT
): Boolean {
    val mime = mimeType?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
    if (mime.isEmpty()) return false
    if (mime in FFMPEG_EXCLUSIVE_LOSSLESS_MIMES) return true
    if (mime == androidx.media3.common.MimeTypes.AUDIO_FLAC || mime == "audio/x-flac") {
        if (sdkInt <= Build.VERSION_CODES.S) return true
        val isHighBitDepth = pcmEncoding == C.ENCODING_PCM_24BIT ||
            pcmEncoding == C.ENCODING_PCM_32BIT ||
            pcmEncoding == C.ENCODING_PCM_FLOAT ||
            pcmEncoding == C.ENCODING_PCM_24BIT_BIG_ENDIAN ||
            pcmEncoding == C.ENCODING_PCM_32BIT_BIG_ENDIAN
        return isHighBitDepth || sampleRate > 48_000
    }
    return false
}

/**
 * P2-1 熄屏动态 Media3 Audio Offload 资格判定：
 * - 仅 Android 11+ (API 30+，具备成熟 gapless offload 支持) 且非车机独立包；
 * - 必须处于熄屏态、纯直通 DSP（无 EQ/响度均衡/声道偏移/座舱声学）、无律动遥测采样、
 *   1.0x 变速/变调、无焦点闪避、无跨曲淡入淡出与高潮速刷包络。
 */
internal fun shouldEnableDynamicAudioOffloadPolicy(
    sdkInt: Int = Build.VERSION.SDK_INT,
    isCarFlavor: Boolean = com.concept.music.BuildConfig.IS_CAR_FLAVOR,
    isPureBypass: Boolean,
    telemetrySamplingEnabled: Boolean,
    playbackSpeed: Float,
    playbackPitch: Float,
    focusDuckGain: Float,
    crossfadeSeconds: Int,
    climaxFadeActive: Boolean,
    isScreenInteractive: Boolean,
    usbExclusiveActive: Boolean = false
): Boolean {
    if (sdkInt < Build.VERSION_CODES.R) return false
    if (isCarFlavor) return false
    if (usbExclusiveActive) return false
    if (isScreenInteractive) return false
    if (!isPureBypass || telemetrySamplingEnabled) return false
    if (!playbackSpeed.isFinite() || !playbackPitch.isFinite()) return false
    if (kotlin.math.abs(playbackSpeed - 1.0f) >= 0.005f || kotlin.math.abs(playbackPitch - 1.0f) >= 0.005f) {
        return false
    }
    if (!focusDuckGain.isFinite() || focusDuckGain < 0.99f) return false
    if (crossfadeSeconds > 0 || climaxFadeActive) return false
    return true
}


/**
 * 纯函数计算当前播放态最优 ExoPlayer WakeMode：
 * - 守护权限关闭且非车机包：`C.WAKE_MODE_NONE`；
 * - 本地音频 / SimpleCache 已完整落盘 / 非加载态且已缓冲至曲末 1 秒内 /
 *   非加载态且内存余量充足（>= 15s 缓冲平台期，待 `onIsLoadingChanged(true)` 时再即时回升）：
 *   `C.WAKE_MODE_LOCAL`（仅保留 CPU 唤醒锁，释放 `WifiLock` 放行 Wi-Fi DTIM 深度休眠）；
 * - 其余在线流式缓冲或低余量阶段：`C.WAKE_MODE_NETWORK`。
 */
internal fun resolveOptimalWakeModePolicy(
    guardianEnabled: Boolean,
    isLocalUri: Boolean,
    isFullyCached: Boolean,
    isLoading: Boolean,
    bufferedPositionMs: Long,
    durationMs: Long,
    currentPositionMs: Long = 0L
): Int {
    if (!guardianEnabled) return C.WAKE_MODE_NONE
    val fullyBufferedInRam = !isLoading && durationMs > 0L && bufferedPositionMs >= (durationMs - 1_000L)
    val bufferedAheadIdle = !isLoading &&
        bufferedPositionMs > 0L &&
        currentPositionMs >= 0L &&
        (bufferedPositionMs - currentPositionMs) >= 15_000L
    return if (isLocalUri || isFullyCached || fullyBufferedInRam || bufferedAheadIdle) {
        C.WAKE_MODE_LOCAL
    } else {
        C.WAKE_MODE_NETWORK
    }
}


/**
 * 构建统一适配全版本 Android (8~16) 媒体通知栏、锁屏卡片、控制中心媒体面板及各厂商“灵动岛”
 * （OPPO ColorOS 流体云、小米 HyperOS 超级岛、vivo OriginOS 原子岛、荣耀 MagicOS 灵动胶囊、三星 OneUI Now Bar 等）的自定义控制按钮布局：
 * - 左下角（Slot 0）：收藏红心按钮（实时同步已收藏/未收藏图标状态，并注入 Media3 兼容心形语义图标 extras）；
 * - 右下角（Slot 1）：桌面歌词与解锁合并按钮——未锁定态始终显示桌面歌词开关图标（开启/关闭），
 *   仅在桌面歌词已开启且处于锁定时切换为解锁按钮，杜绝未锁定却提前露出解锁图标的不合理交互；
 * - 车机独立包（IS_CAR_FLAVOR）已剥离跨应用悬浮窗桌面歌词，保持车机媒体通知纯净（收藏由标准 HeartRating 承载）。
 */
internal fun buildNotificationCustomLayoutPolicy(
    isFavorite: Boolean = PlaybackCoordinator.currentSongFavoriteSnapshot,
    lyricEnabled: Boolean = SystemLyricBridge.state.value.floatingCapsuleEnabled,
    lyricLocked: Boolean = SystemLyricBridge.state.value.floatingCapsuleLocked
): List<CommandButton> {
    if (com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
        return emptyList()
    }
    if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.NOTIFICATION_MEDIA)) {
        return emptyList()
    }
    val favoriteExtras = PlaybackService.buildFavoriteCommandExtras(isFavorite)
    val favoriteBtn = CommandButton.Builder()
        .setDisplayName(
            if (isFavorite) {
                com.concept.music.util.AppLanguageManager.text("取消收藏", "Unfavorite")
            } else {
                com.concept.music.util.AppLanguageManager.text("收藏歌曲", "Favorite")
            }
        )
        .setSessionCommand(SessionCommand(PlaybackService.ACTION_CUSTOM_TOGGLE_FAVORITE, favoriteExtras))
        .setExtras(Bundle(favoriteExtras))
        .setIconResId(if (isFavorite) R.drawable.ic_notif_favorite_on else R.drawable.ic_notif_favorite_off)
        .setEnabled(true)
        .build()

    val showUnlock = lyricEnabled && lyricLocked
    val lyricOrUnlockBtn = CommandButton.Builder()
        .setDisplayName(
            when {
                showUnlock -> com.concept.music.util.AppLanguageManager.text("解锁桌面歌词", "Unlock Lyrics")
                lyricEnabled -> com.concept.music.util.AppLanguageManager.text("关闭桌面歌词", "Hide Lyrics")
                else -> com.concept.music.util.AppLanguageManager.text("开启桌面歌词", "Lyrics")
            }
        )
        .setSessionCommand(PlaybackService.SESSION_COMMAND_DESKTOP_LYRIC_OR_UNLOCK)
        .setIconResId(
            when {
                showUnlock -> R.drawable.ic_notif_lyric_locked
                lyricEnabled -> R.drawable.ic_notif_lyric_on
                else -> R.drawable.ic_notif_lyric_off
            }
        )
        .setEnabled(true)
        .build()

    return listOf(favoriteBtn, lyricOrUnlockBtn)
}

/**
 * 为 Android 8~12 低版本及沿用传统 Notification.Action 的 ROM 通知栏/锁屏卡片重排五键顺序：
 * 将 Media3 默认生成的 `[上一曲, 播放/暂停, 下一曲, 收藏, 桌面歌词/解锁]` 重排为与 Android 13+ / 控制中心完全一致的
 * 对称五键布局 `[收藏, 上一曲, 播放/暂停, 下一曲, 桌面歌词/解锁]`，同时保留中间三键的 Compact View 折叠索引不变。
 */
internal fun reorderLegacyNotificationMediaButtonsPolicy(
    defaultButtons: List<CommandButton>,
    customLayout: List<CommandButton>
): com.google.common.collect.ImmutableList<CommandButton> {
    if (customLayout.isEmpty()) {
        return com.google.common.collect.ImmutableList.copyOf(defaultButtons)
    }
    val transportButtons = defaultButtons.filter { it.sessionCommand == null }
    val resolvedCustom = defaultButtons.filter { it.sessionCommand != null }
        .ifEmpty { customLayout.filter { it.isEnabled } }
    if (transportButtons.isEmpty() || resolvedCustom.isEmpty()) {
        return com.google.common.collect.ImmutableList.copyOf(defaultButtons)
    }
    val builder = com.google.common.collect.ImmutableList.builder<CommandButton>()
    builder.add(resolvedCustom.first())
    builder.addAll(transportButtons)
    if (resolvedCustom.size > 1) {
        for (i in 1 until resolvedCustom.size) {
            builder.add(resolvedCustom[i])
        }
    }
    return builder.build()
}


internal fun isWiredHeadsetDeviceTypePolicy(type: Int): Boolean = when (type) {
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_USB_DEVICE,
    AudioDeviceInfo.TYPE_USB_ACCESSORY -> true
    else -> false
}

internal fun isBluetoothAudioDeviceTypePolicy(type: Int): Boolean = when (type) {
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
    AudioDeviceInfo.TYPE_BLE_BROADCAST -> true
    else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && type == AudioDeviceInfo.TYPE_HEARING_AID
}

internal fun resolveActiveBluetoothAudioOutputPolicy(am: AudioManager, fallbackConnected: Boolean): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val routed = runCatching {
            val attrs = android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            am.getAudioDevicesForAttributes(attrs)
        }.getOrNull()
        if (!routed.isNullOrEmpty()) {
            return routed.any { isBluetoothAudioDeviceTypePolicy(it.type) }
        }
    }
    return fallbackConnected
}


internal fun isCarBusAudioDeviceTypePolicy(type: Int): Boolean {
    return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && type == AudioDeviceInfo.TYPE_BUS
}

/**
 * 校验是否应激活车载蓝牙 AVRCP 呼吸歌词推送：
 * - 独立车机变体：仅在 `STANDALONE_CAR_UNIT` 且用户显式开启车机歌词时生效；
 * - 手机变体：严格限定 `CONFIRMED_BLUETOOTH` 且当前媒体输出确实路由在车载蓝牙/车机总线上
 *   （彻底排除 `PROJECTION_HOST` 车联投屏和 `MANUAL_PREVIEW` 手动预览误推 AVRCP 歌词）；
 * - 平板变体：永不激活车载 AVRCP 歌词。
 */
internal fun shouldEnableCarAvrcpLyricPolicy(
    isStandaloneCarFlavor: Boolean,
    isPhoneCarFeatureSupported: Boolean,
    carState: CarInterconnectState,
    hasNotificationMediaPermission: Boolean,
    isRoutedToCarBluetooth: Boolean
): Boolean {
    if (!hasNotificationMediaPermission) return false
    if (!carState.isCarModeActive || !carState.carBluetoothLyricEnabled) return false
    if (isStandaloneCarFlavor) {
        return carState.activeConnectionSource == CarConnectionSource.STANDALONE_CAR_UNIT
    }
    if (!isPhoneCarFeatureSupported) return false
    return carState.activeConnectionSource == CarConnectionSource.CONFIRMED_BLUETOOTH &&
        isRoutedToCarBluetooth
}

/**
 * 计算当前实时歌词元数据输出模式（免开关、与媒体通知权限直接绑定）：
 * - 开启媒体通知权限且命中真实车载蓝牙路由 -> `CAR_BLUETOOTH_AVRCP`；
 * - 开启媒体通知权限、非独立车机变体且非车联投屏宿主 -> 默认启用 `NOTIFICATION_CARD` 锁屏/通知卡片实时歌词；
 * - 其他情况 -> `NONE`（原样透传曲目元数据）。
 */
internal fun resolveLiveLyricMetadataModePolicy(
    isStandaloneCarFlavor: Boolean,
    isPhoneCarFeatureSupported: Boolean,
    carState: CarInterconnectState,
    hasNotificationMediaPermission: Boolean,
    isRoutedToCarBluetooth: Boolean
): LiveLyricMetadataMode {
    if (!hasNotificationMediaPermission) return LiveLyricMetadataMode.NONE
    if (shouldEnableCarAvrcpLyricPolicy(
            isStandaloneCarFlavor = isStandaloneCarFlavor,
            isPhoneCarFeatureSupported = isPhoneCarFeatureSupported,
            carState = carState,
            hasNotificationMediaPermission = hasNotificationMediaPermission,
            isRoutedToCarBluetooth = isRoutedToCarBluetooth
        )
    ) {
        return LiveLyricMetadataMode.CAR_BLUETOOTH_AVRCP
    }
    if (isStandaloneCarFlavor) return LiveLyricMetadataMode.NONE
    if (isPhoneCarFeatureSupported &&
        carState.isCarModeActive &&
        carState.activeConnectionSource == CarConnectionSource.PROJECTION_HOST
    ) {
        return LiveLyricMetadataMode.NONE
    }
    return LiveLyricMetadataMode.NOTIFICATION_CARD
}

/**
 * 实时歌词低功耗调度器运行判定：
 * - `CAR_BLUETOOTH_AVRCP`：熄屏仍继续推送（行车时手机息屏但车机中控/仪表盘亮屏）；
 * - `NOTIFICATION_CARD`：仅亮屏运行，黑屏（SCREEN_OFF）立即暂停零唤醒省电，亮屏瞬间补推。
 */
internal fun shouldRunLiveLyricTickerPolicy(
    isPlaying: Boolean,
    mode: LiveLyricMetadataMode,
    isScreenInteractive: Boolean
): Boolean {
    if (!isPlaying) return false
    return when (mode) {
        LiveLyricMetadataMode.NONE -> false
        LiveLyricMetadataMode.CAR_BLUETOOTH_AVRCP -> true
        LiveLyricMetadataMode.NOTIFICATION_CARD -> isScreenInteractive
    }
}

/**
 * 根据当前实际媒体路由设备信息校验是否真的输出到车载蓝牙（非扬声器、非有线耳机、非同连的非车机耳机/音箱/手表）
 */
internal fun isRoutedDeviceMatchingActiveCarPolicy(
    routedDeviceType: Int,
    routedProductName: String,
    routedAddress: String,
    carState: CarInterconnectState
): Boolean {
    if (carState.activeConnectionSource != CarConnectionSource.CONFIRMED_BLUETOOTH) return false
    if (isCarBusAudioDeviceTypePolicy(routedDeviceType)) return true
    if (!isBluetoothAudioDeviceTypePolicy(routedDeviceType)) return false

    val cleanAddr = routedAddress.trim()
    val cleanName = routedProductName.trim()
    val matchedSink = carState.currentBluetoothSinks.firstOrNull { sink ->
        (cleanAddr.isNotBlank() && sink.macAddress.isNotBlank() &&
            sink.macAddress.equals(cleanAddr, ignoreCase = true)) ||
            (cleanName.isNotBlank() && sink.displayName.equals(cleanName, ignoreCase = true))
    }
    if (matchedSink != null) {
        return CarSessionManager.isSinkEffectiveCar(matchedSink, carState.knownDevices)
    }
    // 若系统隐藏了路由设备名/地址（未授附近蓝牙权限场景），只要当前已确认活跃车载蓝牙且路由确为蓝牙音频即放行
    return carState.currentBluetoothSinks.any { sink ->
        CarSessionManager.isSinkEffectiveCar(sink, carState.knownDevices)
    }
}

