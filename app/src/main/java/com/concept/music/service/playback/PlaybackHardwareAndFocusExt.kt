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


internal fun PlaybackService.postSyncDynamicAudioOffload(allowDeferredExitOnScreenOn: Boolean = false) {
    val mainLooper = Looper.getMainLooper()
    if (mainLooper == null || Looper.myLooper() == mainLooper) {
        syncDynamicAudioOffloadInternal(allowDeferredExitOnScreenOn = allowDeferredExitOnScreenOn)
    } else {
        PlaybackService.mainHandler?.post {
            syncDynamicAudioOffloadInternal(allowDeferredExitOnScreenOn = allowDeferredExitOnScreenOn)
        }
    }
}

internal fun PlaybackService.applyAudioOffloadModeToPlayer(dualPlayer: DualDeckCrossfadePlayer, enable: Boolean) {
    if (lastAppliedAudioOffloadEnabled == enable) return
    lastAppliedAudioOffloadEnabled = enable
    runCatching {
        val offloadPrefs = if (enable) {
            androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.Builder()
                .setAudioOffloadMode(androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED)
                .setIsGaplessSupportRequired(true)
                .setIsSpeedChangeSupportRequired(false)
                .build()
        } else {
            androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.Builder()
                .setAudioOffloadMode(androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED)
                .build()
        }
        dualPlayer.applyAudioOffloadPreferences(offloadPrefs)
    }
}

internal fun PlaybackService.syncDynamicAudioOffloadInternal(allowDeferredExitOnScreenOn: Boolean = false) {
    val exo = player ?: return
    val isPureBypass = AudioEffectManager.isPureBypassState()
    val telemetryActive = AudioRhythmTelemetry.telemetrySamplingEnabled
    val params = exo.playbackParameters
    val duckGain = PlaybackService.audioFocusDuckGain
    val crossfadeSec = if (exo.isActiveCrossfading()) maxOf(crossfadeSecondsSnapshot, 1) else crossfadeSecondsSnapshot
    val climaxActive = climaxModeEnabledSnapshot
    val usbExclusiveActive = UsbExclusiveAudioManager.state.value.isExclusiveActive
    val isMultiTrackAccompany = exo.currentMediaItem?.mediaMetadata?.extras
        ?.getBoolean(PlaybackCoordinator.EXTRA_IS_MULTITRACK_ACCOMPANY, false) == true
    val wantOffload = !isMultiTrackAccompany && PlaybackService.shouldEnableDynamicAudioOffload(
        isPureBypass = isPureBypass,
        telemetrySamplingEnabled = telemetryActive,
        playbackSpeed = params.speed,
        playbackPitch = params.pitch,
        focusDuckGain = duckGain,
        crossfadeSeconds = crossfadeSec,
        climaxFadeActive = climaxActive,
        isScreenInteractive = isScreenInteractive,
        usbExclusiveActive = usbExclusiveActive
    )
    if (!wantOffload) {
        offloadEnterDebounceRunnable?.let { PlaybackService.mainHandler?.removeCallbacks(it) }
        offloadEnterDebounceRunnable = null
        if (lastAppliedAudioOffloadEnabled) {
            val hardMustExit = !isPureBypass ||
                isMultiTrackAccompany ||
                AudioRhythmTelemetry.requiresImmediateOffloadExit ||
                usbExclusiveActive ||
                kotlin.math.abs(params.speed - 1.0f) >= 0.005f ||
                kotlin.math.abs(params.pitch - 1.0f) >= 0.005f ||
                duckGain < 0.99f ||
                crossfadeSec > 0 ||
                climaxActive ||
                !exo.isPlaying
            // 仅点亮锁屏查看时间且仍为纯直通/非紧急遥测时，延后至下次切歌或暂停再退出 Offload，消除亮屏瞬间音频微顿
            if (hardMustExit || !allowDeferredExitOnScreenOn) {
                applyAudioOffloadModeToPlayer(exo, enable = false)
            }
        }
        return
    }
    if (lastAppliedAudioOffloadEnabled) return
    if (!exo.isPlaying) {
        offloadEnterDebounceRunnable?.let { PlaybackService.mainHandler?.removeCallbacks(it) }
        offloadEnterDebounceRunnable = null
        applyAudioOffloadModeToPlayer(exo, enable = true)
        return
    }
    // 熄屏后延迟 3 秒再下沉硬件 Offload，避免短按熄屏又立刻亮屏引发频繁音轨重选
    if (offloadEnterDebounceRunnable == null) {
        val task = Runnable {
            offloadEnterDebounceRunnable = null
            val curPlayer = player ?: return@Runnable
            val stillMultiTrackAcc = curPlayer.currentMediaItem?.mediaMetadata?.extras
                ?.getBoolean(PlaybackCoordinator.EXTRA_IS_MULTITRACK_ACCOMPANY, false) == true
            val stillWant = !stillMultiTrackAcc && PlaybackService.shouldEnableDynamicAudioOffload(
                isPureBypass = AudioEffectManager.isPureBypassState(),
                telemetrySamplingEnabled = AudioRhythmTelemetry.telemetrySamplingEnabled,
                playbackSpeed = curPlayer.playbackParameters.speed,
                playbackPitch = curPlayer.playbackParameters.pitch,
                focusDuckGain = PlaybackService.audioFocusDuckGain,
                crossfadeSeconds = if (curPlayer.isActiveCrossfading()) maxOf(crossfadeSecondsSnapshot, 1) else crossfadeSecondsSnapshot,
                climaxFadeActive = climaxModeEnabledSnapshot,
                isScreenInteractive = isScreenInteractive,
                usbExclusiveActive = UsbExclusiveAudioManager.state.value.isExclusiveActive
            )
            if (stillWant) {
                applyAudioOffloadModeToPlayer(curPlayer, enable = true)
            }
        }
        offloadEnterDebounceRunnable = task
        PlaybackService.mainHandler?.postDelayed(task, PlaybackService.AUDIO_OFFLOAD_ENTER_DEBOUNCE_MS)
    }
}

internal fun PlaybackService.syncDynamicWakeMode() {
    val p = player ?: return
    val item = p.currentMediaItem
    val uri = item?.localConfiguration?.uri
    val scheme = uri?.scheme?.lowercase(java.util.Locale.ROOT).orEmpty()
    val isLocalUri = scheme == "file" || scheme == "content" || scheme == "android.resource"
    val cacheKey = item?.localConfiguration?.customCacheKey.orEmpty()
    val isFullyCached = !isLocalUri && cacheKey.isNotBlank() && AudioCacheManager.isFullyCachedFast(cacheKey)
    val dur = p.duration.takeIf { it > 0L } ?: 0L
    val targetMode = PlaybackService.resolveOptimalWakeMode(
        guardianEnabled = backgroundGuardianEnabledSnapshot,
        isLocalUri = isLocalUri,
        isFullyCached = isFullyCached,
        isLoading = p.isLoading,
        bufferedPositionMs = p.bufferedPosition,
        durationMs = dur,
        currentPositionMs = p.currentPosition.coerceAtLeast(0L)
    )
    if (targetMode != lastAppliedWakeMode) {
        lastAppliedWakeMode = targetMode
        runCatching { p.setWakeMode(targetMode) }
    }
}

internal fun PlaybackService.applyAudioFocusModeInternal(mode: AudioFocusMode) {
    val p = player ?: return
    // 双轨内部 ExoPlayer 统一禁用独立焦权管理，由服务级统一协调器管控全部 3 种模式
    p.setAudioAttributes(p.audioAttributes, false)
    when (mode) {
        AudioFocusMode.EXCLUSIVE,
        AudioFocusMode.DUCK -> {
            if (mode != AudioFocusMode.DUCK) {
                PlaybackService.audioFocusDuckGain = 1.0f
            }
            if (p.isPlaying || p.playWhenReady) {
                if (!hasActiveAudioFocus) {
                    requestUnifiedAudioFocus()
                }
            }
        }
        AudioFocusMode.MIX -> {
            abandonUnifiedAudioFocusRequest()
            PlaybackService.audioFocusDuckGain = 1.0f
        }
    }
}

internal fun PlaybackService.requestUnifiedAudioFocus() {
    val am = audioManager ?: (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.also { audioManager = it } ?: return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val req = unifiedFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAcceptsDelayedFocusGain(true)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(unifiedAudioFocusChangeListener, PlaybackService.mainHandler ?: Handler(Looper.getMainLooper()))
            .build()
            .also { unifiedFocusRequest = it }
        runCatching { am.requestAudioFocus(req) }
            .onSuccess { res ->
                when (res) {
                    AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> {
                        hasActiveAudioFocus = true
                        pausedForTransientFocusLoss = false
                    }
                    AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> {
                        // 来电通话中延迟授焦：立即暂停并等待 AUDIOFOCUS_GAIN 回调，绝不无视来电继续出声
                        hasActiveAudioFocus = false
                        pausedForTransientFocusLoss = true
                        PlaybackService.audioFocusDuckGain = 1.0f
                        pausePlayerForTransientFocusLoss()
                    }
                    else -> {
                        // AUDIOFOCUS_REQUEST_FAILED：拒绝授焦时暂停，避免无视通话强行出声
                        hasActiveAudioFocus = false
                        pausedForTransientFocusLoss = false
                        PlaybackService.audioFocusDuckGain = 1.0f
                        player?.pause()
                    }
                }
            }
    }
}

internal fun PlaybackService.abandonUnifiedAudioFocusRequest() {
    duckReleaseHoldRunnable?.let { PlaybackService.mainHandler?.removeCallbacks(it) }
    duckReleaseHoldRunnable = null
    hasActiveAudioFocus = false
    pausedForTransientFocusLoss = false
    val am = audioManager ?: return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        unifiedFocusRequest?.let { req ->
            runCatching { am.abandonAudioFocusRequest(req) }
        }
    }
}

internal fun PlaybackService.setupAudioDeviceMonitor() {
    val am = (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.also { audioManager = it } ?: return
    val appCtx = applicationContext

    val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            if (addedDevices == null) return
            var newlyAddedWired = false
            var newlyAddedBluetooth = false
            var newlyAddedCarBus = false
            for (dev in addedDevices) {
                if (!dev.isSink) continue
                if (PlaybackService.isWiredHeadsetDeviceType(dev.type)) {
                    if (connectedWiredIds.add(dev.id) && initialDeviceEnumerationDone) {
                        newlyAddedWired = true
                    }
                }
                if (PlaybackService.isBluetoothAudioDeviceType(dev.type)) {
                    if (connectedBluetoothIds.add(dev.id) && initialDeviceEnumerationDone) {
                        newlyAddedBluetooth = true
                    }
                }
                if (PlaybackService.isCarBusAudioDeviceType(dev.type)) {
                    if (connectedCarBusIds.add(dev.id) && initialDeviceEnumerationDone) {
                        newlyAddedCarBus = true
                    }
                }
            }
            initialDeviceEnumerationDone = true
            val fallbackBtConnected = connectedBluetoothIds.isNotEmpty()
            val newlyAddedCarSink = newlyAddedBluetooth || newlyAddedCarBus
            val eventSeq = audioDeviceEventSeq.incrementAndGet()
            serviceIoScope.launch(audioDeviceSerialDispatcher) {
                if (!newlyAddedWired && !newlyAddedBluetooth && !newlyAddedCarBus &&
                    eventSeq != audioDeviceEventSeq.get()
                ) {
                    return@launch
                }
                val btConnectedNow = PlaybackService.resolveActiveBluetoothAudioOutput(am, fallbackBtConnected)
                if (eventSeq == audioDeviceEventSeq.get() && PlaybackService.isBluetoothAudioOutputConnected != btConnectedNow) {
                    PlaybackService.isBluetoothAudioOutputConnected = btConnectedNow
                    PlaybackService.onBluetoothConnectionChanged?.invoke(btConnectedNow)
                    SystemLyricBridge.refreshBackgroundEffectiveOffset(appCtx)
                }
                if (eventSeq == audioDeviceEventSeq.get() || newlyAddedCarSink) {
                    CarSessionManager.reevaluateActiveConnections(
                        context = appCtx,
                        newlyAddedBluetooth = newlyAddedCarSink,
                        isInitialBoot = false
                    )
                }
                if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR &&
                    (eventSeq == audioDeviceEventSeq.get() || newlyAddedWired)
                ) {
                    val outputsNow = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
                    UsbExclusiveAudioManager.onAudioDevicesChanged(appCtx, outputsNow)
                }
                // 若新增蓝牙/车机总线设备已归属车机响应链路，严格交由车载专属自动续播开关 (`autoPlayOnCarConnect`) 独立控制
                val handledByCarPolicy = newlyAddedCarSink &&
                    CarSessionManager.state.value.activeConnectionSource == CarConnectionSource.CONFIRMED_BLUETOOTH
                withContext(Dispatchers.Main.immediate) {
                    if (PlaybackService.activeServiceInstance !== this@setupAudioDeviceMonitor) return@withContext
                    refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = false)
                    if (!handledByCarPolicy &&
                        PlaybackService.autoPlayOnHeadsetConnectEnabled &&
                        AppPermissionManager.isPermissionEnabled(AppPermissionType.AUDIO_HARDWARE)
                    ) {
                        val shouldTriggerWired = newlyAddedWired && PlaybackService.autoPlayOnWiredConnectEnabled
                        val shouldTriggerBt = newlyAddedBluetooth && PlaybackService.autoPlayOnBluetoothConnectEnabled
                        if (shouldTriggerWired || shouldTriggerBt) {
                            PlaybackCoordinator.handleResumeOnHeadsetConnected(appCtx, player)
                        }
                    }
                }
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (removedDevices == null) return
            for (dev in removedDevices) {
                connectedWiredIds.remove(dev.id)
                connectedBluetoothIds.remove(dev.id)
                connectedCarBusIds.remove(dev.id)
            }
            val fallbackBtConnected = connectedBluetoothIds.isNotEmpty()
            val eventSeq = audioDeviceEventSeq.incrementAndGet()
            serviceIoScope.launch(audioDeviceSerialDispatcher) {
                if (eventSeq != audioDeviceEventSeq.get()) return@launch
                val btConnectedNow = PlaybackService.resolveActiveBluetoothAudioOutput(am, fallbackBtConnected)
                if (eventSeq != audioDeviceEventSeq.get()) return@launch
                if (PlaybackService.isBluetoothAudioOutputConnected != btConnectedNow) {
                    PlaybackService.isBluetoothAudioOutputConnected = btConnectedNow
                    PlaybackService.onBluetoothConnectionChanged?.invoke(btConnectedNow)
                    SystemLyricBridge.refreshBackgroundEffectiveOffset(appCtx)
                }
                CarSessionManager.reevaluateActiveConnections(
                    context = appCtx,
                    newlyAddedBluetooth = false,
                    isInitialBoot = false
                )
                if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                    val outputsNow = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
                    UsbExclusiveAudioManager.onAudioDevicesChanged(appCtx, outputsNow)
                }
                withContext(Dispatchers.Main.immediate) {
                    if (PlaybackService.activeServiceInstance !== this@setupAudioDeviceMonitor) return@withContext
                    refreshCarAvrcpLyricTickerAndMetadata(forceImmediatePush = false)
                }
            }
        }
    }
    audioDeviceCallback = callback

    // 将冷启动初始音频设备枚举（Binder IPC）移出主线程并走单线程串行执行器，拿到初始快照后再切回主线程注册监听
    val initSeq = audioDeviceEventSeq.incrementAndGet()
    serviceIoScope.launch(audioDeviceSerialDispatcher) {
        val initWired = LinkedHashSet<Int>()
        val initBt = LinkedHashSet<Int>()
        val initCarBus = LinkedHashSet<Int>()
        var btConnected = false
        var initOutputs: Array<AudioDeviceInfo>? = null
        runCatching {
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            initOutputs = outputs
            for (dev in outputs) {
                if (!dev.isSink) continue
                if (PlaybackService.isWiredHeadsetDeviceType(dev.type)) initWired.add(dev.id)
                if (PlaybackService.isBluetoothAudioDeviceType(dev.type)) initBt.add(dev.id)
                if (PlaybackService.isCarBusAudioDeviceType(dev.type)) initCarBus.add(dev.id)
            }
            btConnected = PlaybackService.resolveActiveBluetoothAudioOutput(am, initBt.isNotEmpty())
        }
        if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
            UsbExclusiveAudioManager.onAudioDevicesChanged(appCtx, initOutputs)
        }
        withContext(Dispatchers.Main.immediate) {
            if (PlaybackService.activeServiceInstance !== this@setupAudioDeviceMonitor || player == null) return@withContext
            if (audioDeviceEventSeq.get() == initSeq) {
                connectedWiredIds.clear()
                connectedWiredIds.addAll(initWired)
                connectedBluetoothIds.clear()
                connectedBluetoothIds.addAll(initBt)
                connectedCarBusIds.clear()
                connectedCarBusIds.addAll(initCarBus)
                PlaybackService.isBluetoothAudioOutputConnected = btConnected
                PlaybackService.onBluetoothConnectionChanged?.invoke(btConnected)
            }
            runCatching {
                am.registerAudioDeviceCallback(callback, PlaybackService.mainHandler)
            }
        }
        SystemLyricBridge.refreshBackgroundEffectiveOffset(appCtx)
    }
}

internal fun PlaybackService.ensureMediaNotificationChannel(forceUpdate: Boolean = false) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    if (!forceUpdate && PlaybackService.mediaNotificationChannelEnsured.get()) return
    runCatching {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager ?: return
        val locCtx = com.concept.music.util.AppLanguageManager.localizedContext(this)
        if (forceUpdate || nm.getNotificationChannel(PlaybackService.MEDIA_NOTIFICATION_CHANNEL_ID) == null) {
            val channel = android.app.NotificationChannel(
                PlaybackService.MEDIA_NOTIFICATION_CHANNEL_ID,
                locCtx.getString(R.string.media_notification_channel_name),
                android.app.NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = locCtx.getString(R.string.media_notification_channel_desc)
                setShowBadge(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
        }
        PlaybackService.mediaNotificationChannelEnsured.set(true)
    }
}

