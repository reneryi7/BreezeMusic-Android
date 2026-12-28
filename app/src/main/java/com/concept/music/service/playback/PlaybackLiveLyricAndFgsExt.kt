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


internal fun PlaybackService.scheduleTransientNetworkRetry(exoPlayer: Player) {
    if (carNetworkRetryCount >= 3 || exoPlayer.currentMediaItem == null) return
    val delayMs = when (carNetworkRetryCount) {
        0 -> 1_000L
        1 -> 2_500L
        else -> 5_000L
    }
    carNetworkRetryCount += 1
    carNetworkRetryRunnable?.let { PlaybackService.mainHandler?.removeCallbacks(it) }
    val retryRunnable = Runnable {
        val activeP = player ?: return@Runnable
        if (activeP === exoPlayer && activeP.currentMediaItem != null) {
            runCatching {
                activeP.prepare()
                activeP.playWhenReady = true
            }
        }
    }
    carNetworkRetryRunnable = retryRunnable
    PlaybackService.mainHandler?.postDelayed(retryRunnable, delayMs)
}

internal fun PlaybackService.isActiveMediaOutputRoutedToCarBluetooth(carState: CarInterconnectState): Boolean {
    if (carState.activeConnectionSource != CarConnectionSource.CONFIRMED_BLUETOOTH) return false
    val am = audioManager ?: (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.also { audioManager = it }
    if (am != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val routed = runCatching {
            val attrs = android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            am.getAudioDevicesForAttributes(attrs)
        }.getOrNull()
        if (!routed.isNullOrEmpty()) {
            return routed.any { dev ->
                val name = runCatching { dev.productName?.toString().orEmpty() }.getOrDefault("")
                val addr = runCatching { dev.address.orEmpty() }.getOrDefault("")
                PlaybackService.isRoutedDeviceMatchingActiveCar(
                    routedDeviceType = dev.type,
                    routedProductName = name,
                    routedAddress = addr,
                    carState = carState
                )
            }
        }
    }
    return PlaybackService.isBluetoothAudioOutputConnected || connectedCarBusIds.isNotEmpty()
}

@OptIn(UnstableApi::class)
internal fun PlaybackService.resolveCurrentLiveLyricMode(): LiveLyricMetadataMode {
    val car = CarSessionManager.state.value
    val isStandaloneCar = CarSessionManager.isStandaloneCarFlavor()
    val isPhoneCarSupported = CarSessionManager.isPhoneCarFeatureSupported()
    val hasNotifPermission = AppPermissionManager.isPermissionEnabled(AppPermissionType.NOTIFICATION_MEDIA)
    val routedToCarBt = if (!isStandaloneCar &&
        isPhoneCarSupported &&
        car.isCarModeActive &&
        car.carBluetoothLyricEnabled &&
        car.activeConnectionSource == CarConnectionSource.CONFIRMED_BLUETOOTH
    ) {
        isActiveMediaOutputRoutedToCarBluetooth(car)
    } else {
        false
    }
    val resolved = PlaybackService.resolveLiveLyricMetadataMode(
        isStandaloneCarFlavor = isStandaloneCar,
        isPhoneCarFeatureSupported = isPhoneCarSupported,
        carState = car,
        hasNotificationMediaPermission = hasNotifPermission,
        isRoutedToCarBluetooth = routedToCarBt
    )
    return if (resolved == LiveLyricMetadataMode.NOTIFICATION_CARD &&
        !ExternalLyricEcosystemBridge.isNotificationLiveLyricEnabled
    ) {
        LiveLyricMetadataMode.NONE
    } else {
        resolved
    }
}

@OptIn(UnstableApi::class)
internal fun PlaybackService.isCarBluetoothLyricActive(): Boolean {
    return resolveCurrentLiveLyricMode() == LiveLyricMetadataMode.CAR_BLUETOOTH_AVRCP
}

internal fun PlaybackService.resolveCarAdjustedLyricPositionMs(rawPosMs: Long): Long {
    val car = CarSessionManager.state.value
    val hwAllowed = AppPermissionManager.isPermissionEnabled(AppPermissionType.AUDIO_HARDWARE)
    // 直接实时合并基础手动偏移 + 权威车载偏移，彻底消除修改车机滑块瞬间的协程快照竞态
    val baseSongOffset = if (PlaybackCoordinator.onTogglePlayDelegate != null) {
        SystemLyricBridge.manualLyricOffsetMsSnapshot
    } else {
        runCatching {
            applicationContext.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE)
                .getLong("lyric_offset_ms", 0L)
        }.getOrDefault(0L)
    }
    val carOffset = if (hwAllowed) {
        car.carLyricOffsetMs.coerceIn(
            CarSessionManager.CAR_LYRIC_OFFSET_MIN_MS,
            CarSessionManager.CAR_LYRIC_OFFSET_MAX_MS
        )
    } else 0L
    val effectiveOffset = (baseSongOffset + carOffset).coerceIn(-10_000L, 10_000L)
    return (rawPosMs + effectiveOffset).coerceAtLeast(0L)
}

internal fun PlaybackService.resolveNotificationAdjustedLyricPositionMs(rawPosMs: Long): Long {
    val effectiveOffset = if (PlaybackCoordinator.onTogglePlayDelegate != null) {
        SystemLyricBridge.lyricOffsetMsSnapshot
    } else {
        SystemLyricBridge.computePersistedBackgroundEffectiveOffset(applicationContext).second
    }
    return (rawPosMs + effectiveOffset).coerceAtLeast(0L)
}

internal fun PlaybackService.resolveAdjustedLyricPositionMs(rawPosMs: Long, mode: LiveLyricMetadataMode): Long {
    return when (mode) {
        LiveLyricMetadataMode.CAR_BLUETOOTH_AVRCP -> resolveCarAdjustedLyricPositionMs(rawPosMs)
        LiveLyricMetadataMode.NOTIFICATION_CARD -> resolveNotificationAdjustedLyricPositionMs(rawPosMs)
        LiveLyricMetadataMode.NONE -> rawPosMs.coerceAtLeast(0L)
    }
}

internal fun PlaybackService.buildCurrentLiveLyricSnapshot(baseMeta: MediaMetadata): CarAvrcpMetadataSnapshot {
    val p = player
    val mode = resolveCurrentLiveLyricMode()
    val isPlayingNow = p?.isPlaying == true
    val activeMediaId = p?.currentMediaItem?.mediaId.orEmpty()
    val bridgeSong = SystemLyricBridge.currentSongSnapshot
    val matchedBridgeSong = bridgeSong?.takeIf { activeMediaId.isBlank() || it.id == activeMediaId }
    val resolvedSong = matchedBridgeSong
        ?: buildFallbackSongFromMediaItem(p?.currentMediaItem, p?.duration?.takeIf { it > 0L } ?: 0L)
    val lyricData = if (matchedBridgeSong != null) {
        SystemLyricBridge.currentLyricSnapshot
    } else {
        com.concept.music.data.model.LyricData.Empty
    }
    val fallbackTitle = baseMeta.title?.toString()?.takeIf { it.isNotBlank() }
        ?: baseMeta.displayTitle?.toString()?.takeIf { it.isNotBlank() }
        ?: "微风音乐"
    val fallbackArtist = baseMeta.artist?.toString()?.takeIf { it.isNotBlank() }
        ?: baseMeta.subtitle?.toString()?.takeIf { it.isNotBlank() }
        ?: "未知歌手"
    if (resolvedSong == null || mode == LiveLyricMetadataMode.NONE) {
        return CarAvrcpMetadataSnapshot(
            avrTitle = fallbackTitle,
            avrArtist = fallbackArtist,
            notificationTitle = fallbackTitle,
            notificationArtist = fallbackArtist
        )
    }
    val adjustedPos = resolveAdjustedLyricPositionMs(p?.currentPosition ?: 0L, mode)
    return when (mode) {
        LiveLyricMetadataMode.CAR_BLUETOOTH_AVRCP -> {
            val carState = CarSessionManager.state.value
            CarAvrcpLyricFormatter.formatMetadataSnapshot(
                song = resolvedSong,
                lyricData = lyricData,
                adjustedPositionMs = adjustedPos,
                enableCarLyric = isPlayingNow,
                interludeStyle = carState.carInterludeStyle,
                showLyricInNotification = !CarSessionManager.isStandaloneCarFlavor()
            )
        }
        LiveLyricMetadataMode.NOTIFICATION_CARD -> {
            CarAvrcpLyricFormatter.formatNotificationCardSnapshot(
                song = resolvedSong,
                lyricData = lyricData,
                adjustedPositionMs = adjustedPos,
                // 播放中息屏仅停 ticker 省电，不再把歌词强改回歌名，避免亮屏首帧先显歌名再闪切歌词；
                // 暂停（isPlayingNow == false）时依然平滑回显原歌名与原歌手。
                isPlaying = isPlayingNow,
                fallbackTitle = fallbackTitle,
                fallbackArtist = fallbackArtist
            )
        }
        LiveLyricMetadataMode.NONE -> CarAvrcpMetadataSnapshot(
            avrTitle = fallbackTitle,
            avrArtist = fallbackArtist,
            notificationTitle = fallbackTitle,
            notificationArtist = fallbackArtist
        )
    }
}


internal fun PlaybackService.refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush: Boolean = false) {
    ensureScreenStateReceiverRegistered()
    val h = PlaybackService.mainHandler
    h?.removeCallbacks(carAvrcpLyricRunnable)
    refreshWidgetLyricTicker()
    val p = player
    val mode = resolveCurrentLiveLyricMode()
    // 非车机模式下手机黑屏期间不执行无意义的周期推送，锁屏亮屏时立即补推当前歌词行
    val suppressWhileScreenOff = mode == LiveLyricMetadataMode.NOTIFICATION_CARD &&
        !isScreenInteractive &&
        p?.isPlaying == true
    val retryThrottleDelayMs = if (suppressWhileScreenOff) {
        0L
    } else {
        carForwardingPlayer?.pushAvrcpMetadataIfChanged(force = forceImmediatePush) ?: 0L
    }
    if (p != null && PlaybackService.shouldRunLiveLyricTicker(p.isPlaying, mode, isScreenInteractive)) {
        val activeMediaId = p.currentMediaItem?.mediaId.orEmpty()
        val bridgeSong = SystemLyricBridge.currentSongSnapshot
        val lyricData = if (bridgeSong != null && (activeMediaId.isBlank() || bridgeSong.id == activeMediaId)) {
            SystemLyricBridge.currentLyricSnapshot
        } else {
            com.concept.music.data.model.LyricData.Empty
        }
        val adjustedPos = resolveAdjustedLyricPositionMs(p.currentPosition, mode)
        val boundaryDelayMs = CarAvrcpLyricFormatter.computeNextWakeupDelayMs(
            lyricData = lyricData,
            adjustedPositionMs = adjustedPos,
            playbackSpeed = p.playbackParameters.speed
        )
        val delayMs = when {
            retryThrottleDelayMs > 0L && boundaryDelayMs > 0L -> minOf(retryThrottleDelayMs, boundaryDelayMs)
            retryThrottleDelayMs > 0L -> retryThrottleDelayMs
            boundaryDelayMs > 0L -> boundaryDelayMs
            else -> -1L
        }
        if (delayMs > 0L) {
            h?.postDelayed(carAvrcpLyricRunnable, delayMs)
        }
    }
}

internal fun PlaybackService.stopCarAvrcpLyricTicker() {
    PlaybackService.mainHandler?.removeCallbacks(carAvrcpLyricRunnable)
}


internal fun PlaybackService.handleScreenBecameInteractive() {
    val wasInteractive = isScreenInteractive
    isScreenInteractive = true
    syncDynamicAudioOffloadInternal(allowDeferredExitOnScreenOn = true)
    SystemLyricBridge.onScreenInteractiveStateChanged(true)
    ServiceSleepTimerController.wakeUpForVisibleSync()
    if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
        FocusPodManager.wakeUpForVisibleSync()
    }
    val playingNow = player?.isPlaying == true
    if (playingNow && SystemLyricBridge.state.value.floatingCapsuleEnabled) {
        startBackgroundDesktopLyricProgressTicker()
    }
    if (!wasInteractive) {
        com.concept.music.widget.BreezeWidgetManager.onScreenInteractiveResumed(applicationContext)
        refreshWidgetLyricTicker()
    }
    // 点亮锁屏瞬间仅在歌词内容实际变化时补推当前句（避免无条件 force=true 触发二次重绘与跑马灯复位）；
    // 并在 350ms 后做轻量非强制校验，兜底锁屏媒体卡片晚于 Display.STATE_ON / ACTION_SCREEN_ON 挂载的场景。
    refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = false)
    screenWakeLyricConfirmRunnable?.let { PlaybackService.mainHandler?.removeCallbacks(it) }
    if (playingNow) {
        val confirmTask = Runnable {
            screenWakeLyricConfirmRunnable = null
            if (isScreenInteractive && player?.isPlaying == true) {
                refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = false)
            }
        }
        screenWakeLyricConfirmRunnable = confirmTask
        PlaybackService.mainHandler?.postDelayed(confirmTask, 350L)
    } else {
        screenWakeLyricConfirmRunnable = null
    }
}


internal fun PlaybackService.ensureScreenStateReceiverRegistered() {
    if (screenStateReceiverRegistered) return
    isScreenInteractive = runCatching {
        val pm = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        pm?.isInteractive ?: true
    }.getOrDefault(true)
    SystemLyricBridge.onScreenInteractiveStateChanged(isScreenInteractive)
    runCatching {
        val filter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            screenStateReceiver,
            filter,
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        screenStateReceiverRegistered = true
        SystemLyricBridge.setExternalScreenMonitorActive(applicationContext, true)
    }
    if (!displayWakeListenerRegistered) {
        runCatching {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager
            if (dm != null) {
                lastDisplayWakeState = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.state
                    ?: android.view.Display.STATE_UNKNOWN
                dm.registerDisplayListener(displayWakeListener, PlaybackService.mainHandler)
                displayWakeListenerRegistered = true
            }
        }
    }
}


internal fun PlaybackService.startBackgroundDesktopLyricProgressTicker() {
    ensureScreenStateReceiverRegistered()
    val h = PlaybackService.mainHandler ?: return
    h.removeCallbacks(bgLyricProgressRunnable)
    if (PlaybackCoordinator.onTogglePlayDelegate != null) return
    if (player?.isPlaying == true &&
        SystemLyricBridge.state.value.floatingCapsuleEnabled &&
        SystemLyricBridge.isScreenInteractive(applicationContext)
    ) {
        h.post(bgLyricProgressRunnable)
    }
}

internal fun PlaybackService.stopBackgroundDesktopLyricProgressTicker() {
    PlaybackService.mainHandler?.removeCallbacks(bgLyricProgressRunnable)
}


internal fun PlaybackService.refreshWidgetLyricTicker() {
    if (com.concept.music.BuildConfig.IS_CAR_FLAVOR) return
    ensureScreenStateReceiverRegistered()
    val h = PlaybackService.mainHandler ?: return
    h.removeCallbacks(widgetLyricTickRunnable)
    val p = player ?: return
    if (!p.isPlaying || !SystemLyricBridge.isScreenInteractive(applicationContext)) return
    if (!com.concept.music.widget.BreezeWidgetManager.hasActiveLyricWidget(applicationContext)) return
    h.post(widgetLyricTickRunnable)
}

internal fun PlaybackService.stopWidgetLyricTicker() {
    PlaybackService.mainHandler?.removeCallbacks(widgetLyricTickRunnable)
}

internal fun PlaybackService.buildFallbackSongFromMediaItem(
    item: androidx.media3.common.MediaItem?,
    durationMs: Long
): com.concept.music.data.model.Song? {
    val id = item?.mediaId?.takeIf { it.isNotBlank() } ?: return null
    val meta = item.mediaMetadata
    val title = meta.title?.toString()?.trim().orEmpty()
    val artist = meta.artist?.toString()?.trim().orEmpty()
    if (title.isBlank() && artist.isBlank()) return null
    return com.concept.music.data.model.Song(
        id = id,
        title = title,
        artist = artist,
        album = meta.albumTitle?.toString()?.trim().orEmpty(),
        coverUrl = meta.artworkUri?.toString().orEmpty(),
        durationMs = durationMs.coerceAtLeast(0L)
    )
}


internal fun PlaybackService.scheduleListenStatsTick() {
    if (com.concept.music.BuildConfig.IS_CAR_FLAVOR) return
    val h = PlaybackService.mainHandler ?: return
    h.removeCallbacks(listenStatsTickRunnable)
    val p = player ?: return
    if (!p.isPlaying) return
    val nextDelayMs = ListenStatsCoordinator.computeNextTickDelayMs()
    if (nextDelayMs > 0L) {
        h.postDelayed(listenStatsTickRunnable, nextDelayMs)
    }
}

internal fun PlaybackService.stopListenStatsTick() {
    PlaybackService.mainHandler?.removeCallbacks(listenStatsTickRunnable)
}

@OptIn(UnstableApi::class)
internal fun PlaybackService.refreshMediaSessionCustomLayoutInternal() {
    val session = mediaSession ?: return
    val lyricSt = SystemLyricBridge.state.value
    val notifPerm = AppPermissionManager.isPermissionEnabled(AppPermissionType.NOTIFICATION_MEDIA)
    val favSnap = PlaybackCoordinator.currentSongFavoriteSnapshot
    val verifiedIds = session.connectedControllers
        .asSequence()
        .filter { isVerifiedSystemOrSelfController(it) }
        .map { "${it.packageName}:${it.uid}:${it.controllerVersion}" }
        .sorted()
        .joinToString(",")
    val isEn = com.concept.music.util.AppLanguageManager.isEnglishUiNow
    val sig = "$favSnap|${lyricSt.floatingCapsuleEnabled}|${lyricSt.floatingCapsuleLocked}|$notifPerm|$isEn|$verifiedIds"
    if (sig == lastAppliedCustomLayoutSig) {
        return
    }
    lastAppliedCustomLayoutSig = sig
    val buttons = PlaybackService.buildNotificationCustomLayout(
        isFavorite = favSnap,
        lyricEnabled = lyricSt.floatingCapsuleEnabled,
        lyricLocked = lyricSt.floatingCapsuleLocked
    )
    runCatching {
        // Media3 setCustomLayout(buttons) 内部已向所有已连接控制器及 LegacyStub 广播，移除逐控制器重复下发避免双发 PlaybackStateCompat
        session.setCustomLayout(buttons)
        forceNextNotificationUpdate = true
        onUpdateNotification(session, player?.isPlaying == true)
    }
}

internal fun PlaybackService.buildFgsBootstrapNotification(): Notification {
    ensureMediaNotificationChannel()
    val contentIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE
    )
    val locCtx = com.concept.music.util.AppLanguageManager.localizedContext(this)
    return NotificationCompat.Builder(this, PlaybackService.MEDIA_NOTIFICATION_CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notif_breeze_small)
        .setContentTitle(locCtx.getString(R.string.app_name))
        .setContentText(locCtx.getString(R.string.media_notification_channel_name))
        .setContentIntent(contentIntent)
        .setOngoing(true)
        .setSilent(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .build()
}

internal fun PlaybackService.promoteToForegroundForBootstrap(): Boolean {
    ensureMediaNotificationChannel()
    val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
    } else {
        0
    }
    return try {
        ServiceCompat.startForeground(
            this,
            PlaybackService.MEDIA_NOTIFICATION_ID,
            buildFgsBootstrapNotification(),
            fgsType
        )
        isForegroundNotificationActive = true
        true
    } catch (_: SecurityException) {
        false
    } catch (_: IllegalStateException) {
        // 覆盖 Android 12+ ForegroundServiceStartNotAllowedException，避免 API 26~30 类加载校验异常
        false
    } catch (_: Throwable) {
        false
    }
}

internal fun PlaybackService.isPlayerActivelyPlayingOrBuffering(): Boolean {
    val p = player ?: return false
    return p.isPlaying ||
        (p.playWhenReady && (p.playbackState == Player.STATE_BUFFERING || p.playbackState == Player.STATE_READY))
}

internal fun PlaybackService.cancelFgsBootstrapTimeout() {
    fgsBootstrapTimeoutRunnable?.let { PlaybackService.mainHandler?.removeCallbacks(it) }
    fgsBootstrapTimeoutRunnable = null
}

internal fun PlaybackService.stopBootstrapForegroundAndSelfIfIdle(startId: Int? = null) {
    cancelFgsBootstrapTimeout()
    if (isPlayerActivelyPlayingOrBuffering()) return
    if (isForegroundNotificationActive) {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        isForegroundNotificationActive = false
    }
    runCatching {
        if (startId != null) stopSelf(startId) else stopSelf()
    }
}

internal fun PlaybackService.scheduleFgsBootstrapTimeout(startId: Int) {
    cancelFgsBootstrapTimeout()
    if (isPlayerActivelyPlayingOrBuffering()) return
    val watchdog = Runnable {
        fgsBootstrapTimeoutRunnable = null
        if (!isPlayerActivelyPlayingOrBuffering()) {
            stopBootstrapForegroundAndSelfIfIdle(startId)
        }
    }
    fgsBootstrapTimeoutRunnable = watchdog
    val h = PlaybackService.mainHandler
    if (h != null) {
        h.postDelayed(watchdog, PlaybackService.FGS_BOOTSTRAP_IDLE_TIMEOUT_MS)
    } else {
        watchdog.run()
    }
}

