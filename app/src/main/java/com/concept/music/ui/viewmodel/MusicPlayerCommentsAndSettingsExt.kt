package com.concept.music.ui.viewmodel

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.concept.music.BuildConfig
import androidx.lifecycle.viewModelScope
import androidx.media3.common.PlaybackParameters
import com.concept.music.data.kugou.deleteComment
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.CommentTargetType
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongComment
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.PlaybackCoordinator
import com.concept.music.service.AudioFocusMode
import com.concept.music.service.HeadsetClickSensitivity
import com.concept.music.service.PlaybackService
import com.concept.music.service.SystemLyricBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun MusicPlayerViewModel.setPreferredQualityImpl(quality: AudioQuality) {
    if (mutableState.value.preferredQuality == quality) return
    val currentSong = mutableState.value.currentSong
    mutableState.update { cur ->
        cur.copy(
            preferredQuality = quality,
            currentQualityLabel = if (cur.currentSong?.isLocalSong == true) {
                formatLocalQualityCapsule(cur.currentSong)
            } else {
                quality.label
            }
        )
    }
    persistPlaybackStateAsync()
    if (currentSong == null || currentSong.isLocalSong) return
    val st = mutableState.value
    VipManager.music.clearSongPlaybackCache(currentSong)
    // 暂停态修改默认音质仅记录偏好并清缓存，绝不意外打断暂停并触发多余网络流重载；下次播放自动生效
    if (!st.isPlaying && activePlayer?.isPlaying != true && resolveJob?.isActive != true) {
        activePlayer?.clearMediaItems()
        return
    }
    val currentPosition = currentSmoothPositionMs().takeIf { it > 0L } ?: st.currentPositionMs
    val updatedSong = currentSong.copy(playUrl = "")
    playSong(
        song = updatedSong,
        queue = st.playlistQueue,
        seekToPositionMs = currentPosition,
        preserveListenSession = true,
        isPersonalFm = st.isPersonalFmQueue,
        queueSourceKey = st.activeQueueSourceKey
    )
}

internal fun MusicPlayerViewModel.toggleTranslationImpl() {
    var nextShow = false
    mutableState.update { cur ->
        nextShow = !cur.showTranslation
        cur.copy(showTranslation = nextShow)
    }
    SystemLyricBridge.syncFromAppSettings(showTranslation = nextShow)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.togglePhoneticImpl() {
    mutableState.update { cur ->
        cur.copy(showPhonetic = !cur.showPhonetic)
    }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.resolveNetworkAwarePreferredQuality(preferred: AudioQuality): AudioQuality {
    val appCtx = runCatching { getApplication<Application>() }.getOrNull()
    return PlaybackCoordinator.resolveStartupNetworkAwareQuality(
        context = appCtx,
        preferred = preferred,
        wifiOnlyLossless = mutableState.value.wifiOnlyLossless
    )
}

internal fun MusicPlayerViewModel.setCoverStyleImpl(style: CoverStyle) {
    mutableState.update { it.copy(coverStyle = style) }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLandscapeCoverStyleImpl(style: CoverStyle) {
    val normalized = normalizeLandscapeCoverStyle(style)
    mutableState.update { it.copy(landscapeCoverStyle = normalized) }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setPlayerBackgroundStyleImpl(style: PlayerBackgroundStyle) {
    mutableState.update { it.copy(playerBackgroundStyle = style) }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLandscapeImmersiveBackgroundStyleImpl(style: PlayerBackgroundStyle?) {
    mutableState.update { it.copy(landscapeImmersiveBackgroundStyle = style) }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setDynamicCoverAccentEnabledImpl(enabled: Boolean) {
    mutableState.update { it.copy(dynamicCoverAccentEnabled = enabled) }
    SystemLyricBridge.setDynamicCoverAccentEnabled(enabled)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricTranslationScaleImpl(scale: Float) {
    if (!scale.isFinite()) return
    mutableState.update { it.copy(lyricTranslationScale = scale.coerceIn(0.65f, 0.95f)) }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setSmoothPlayPauseFadeImpl(enabled: Boolean) {
    mutableState.update { it.copy(smoothPlayPauseFade = enabled) }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricFontSizeImpl(size: Float, syncToDesktop: Boolean = true) {
    if (!size.isFinite()) return
    val clamped = size.coerceIn(18f, 34f)
    mutableState.update { it.copy(lyricFontSize = clamped) }
    if (syncToDesktop) {
        SystemLyricBridge.syncFromAppSettings(inAppLyricFontSize = clamped)
    }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setMotionOrientationPermissionEnabledImpl(enabled: Boolean) {
    mutableState.update { it.copy(motionOrientationPermissionEnabled = enabled) }
    com.concept.music.service.AppPermissionManager.setPermissionEnabled(
        runCatching { getApplication<Application>() }.getOrNull(),
        com.concept.music.service.AppPermissionType.MOTION_ORIENTATION,
        enabled
    )
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.restoreDefaultCorePermissionsImpl() {
    val appCtx = runCatching { getApplication<Application>() }.getOrNull()
    com.concept.music.service.AppPermissionManager.restoreDefaultCorePermissions(appCtx)
    mutableState.update {
        it.copy(
            motionOrientationPermissionEnabled = true,
            audioHardwarePermissionEnabled = true
        )
    }
    PlaybackService.updateHandleAudioBecomingNoisy(mutableState.value.pauseOnHeadsetDisconnect)
    syncEffectiveLyricOffsetToBridge()
    val curPos = currentSmoothPositionMs()
    updateLyricIndex(curPos)
    SystemLyricBridge.onEffectiveLyricOffsetUpdated(curPos)
    PlaybackService.notifyCarAvrcpLyricDataUpdated()
    PlaybackService.refreshMediaNotificationCustomLayout()
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setAppPermissionEnabledImpl(type: com.concept.music.service.AppPermissionType, enabled: Boolean) {
    val appCtx = runCatching { getApplication<Application>() }.getOrNull()
    com.concept.music.service.AppPermissionManager.setPermissionEnabled(appCtx, type, enabled)
    when (type) {
        com.concept.music.service.AppPermissionType.MOTION_ORIENTATION -> {
            mutableState.update { it.copy(motionOrientationPermissionEnabled = enabled) }
            persistPlaybackStateAsync()
        }
        com.concept.music.service.AppPermissionType.AUDIO_HARDWARE -> {
            mutableState.update { it.copy(audioHardwarePermissionEnabled = enabled) }
            val effectiveNoisy = enabled && mutableState.value.pauseOnHeadsetDisconnect
            PlaybackService.updateHandleAudioBecomingNoisy(effectiveNoisy)
            syncEffectiveLyricOffsetToBridge()
            val curPos = currentSmoothPositionMs()
            updateLyricIndex(curPos)
            SystemLyricBridge.onEffectiveLyricOffsetUpdated(curPos)
            PlaybackService.notifyCarAvrcpLyricDataUpdated()
        }
        com.concept.music.service.AppPermissionType.NOTIFICATION_MEDIA -> {
            PlaybackService.refreshMediaNotificationCustomLayout()
        }
        else -> {}
    }
}

internal fun MusicPlayerViewModel.setLyricAlignmentImpl(alignment: LyricAlignment) {
    mutableState.update { it.copy(lyricAlignment = alignment) }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricWordByWordImpl(enabled: Boolean) {
    mutableState.update { it.copy(lyricWordByWord = enabled) }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricBlurEnabledImpl(enabled: Boolean) {
    mutableState.update { it.copy(lyricBlurEnabled = enabled) }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricBlurIntensityImpl(intensity: Float) {
    if (!intensity.isFinite()) return
    mutableState.update { it.copy(lyricBlurIntensity = intensity.coerceIn(0.3f, 2.0f)) }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricLineSpacingImpl(spacing: Float) {
    if (!spacing.isFinite()) return
    mutableState.update { it.copy(lyricLineSpacing = spacing.coerceIn(6f, 26f)) }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricOffsetMsImpl(offsetMs: Long) {
    val clamped = offsetMs.coerceIn(MANUAL_LYRIC_OFFSET_MIN_MS, MANUAL_LYRIC_OFFSET_MAX_MS)
    mutableState.update { it.copy(lyricOffsetMs = clamped) }
    syncEffectiveLyricOffsetToBridge()
    val curPos = currentSmoothPositionMs()
    updateLyricIndex(curPos)
    SystemLyricBridge.onEffectiveLyricOffsetUpdated(curPos)
    PlaybackService.notifyCarAvrcpLyricDataUpdated()
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricHighlightThemeImpl(theme: LyricHighlightTheme, syncToDesktop: Boolean = true) {
    mutableState.update { it.copy(lyricHighlightTheme = theme) }
    if (syncToDesktop) {
        SystemLyricBridge.syncFromAppSettings(highlightTheme = theme)
    }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricBackgroundDimImpl(dim: Float) {
    if (!dim.isFinite()) return
    mutableState.update { it.copy(lyricBackgroundDim = dim.coerceIn(0.35f, 0.92f)) }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricKeepScreenOnImpl(enabled: Boolean) {
    mutableState.update { it.copy(lyricKeepScreenOn = enabled) }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setCrossfadeSecondsImpl(seconds: Int) {
    val clamped = seconds.coerceIn(
        com.concept.music.service.CrossfadePolicy.MIN_CROSSFADE_SECONDS,
        com.concept.music.service.CrossfadePolicy.MAX_CROSSFADE_SECONDS
    )
    val manualEnabled = mutableState.value.manualSkipCrossfadeEnabled
    mutableState.update { it.copy(crossfadeSeconds = clamped) }
    PlaybackService.updateCrossfadeSettings(
        crossfadeSeconds = clamped,
        manualSkipCrossfadeEnabled = manualEnabled,
        climaxModeEnabled = mutableState.value.climaxModeEnabled
    )
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setManualSkipCrossfadeEnabledImpl(enabled: Boolean) {
    val crossfadeSec = mutableState.value.crossfadeSeconds
    mutableState.update { it.copy(manualSkipCrossfadeEnabled = enabled) }
    PlaybackService.updateCrossfadeSettings(
        crossfadeSeconds = crossfadeSec,
        manualSkipCrossfadeEnabled = enabled,
        climaxModeEnabled = mutableState.value.climaxModeEnabled
    )
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setVolumeNormalizationImpl(enabled: Boolean) {
    mutableState.update { it.copy(volumeNormalization = enabled) }
    com.concept.music.service.AudioEffectManager.setVolumeNormalizationEnabled(enabled)
    com.concept.music.service.CarSessionManager.onUserManualVolumeNormalizationChanged()
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setWifiOnlyLosslessImpl(enabled: Boolean) {
    mutableState.update { it.copy(wifiOnlyLossless = enabled) }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setPauseOnHeadsetDisconnectImpl(enabled: Boolean) {
    mutableState.update { it.copy(pauseOnHeadsetDisconnect = enabled) }
    val audioHardwareAllowed = com.concept.music.service.AppPermissionManager.isPermissionEnabled(
        com.concept.music.service.AppPermissionType.AUDIO_HARDWARE
    )
    PlaybackService.updateHandleAudioBecomingNoisy(enabled && audioHardwareAllowed)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setAudioFocusModeImpl(mode: AudioFocusMode) {
    val allowMix = mode != AudioFocusMode.EXCLUSIVE
    persistedAudioFocusMode = mode
    mutableState.update {
        it.copy(
            audioFocusMode = mode,
            allowPlayWithOtherApps = allowMix
        )
    }
    PlaybackService.updateAudioFocusMode(mode)
    persistPlaybackStateAsync()
}

/**
 * 车载会话期间临时切换音频焦点模式（不改写 persistedAudioFocusMode 也不写盘覆盖用户日常 SharedPreferences 配置，下车无感还原）
 */
internal fun MusicPlayerViewModel.applyTransientCarAudioFocusMode(mode: AudioFocusMode) {
    val allowMix = mode != AudioFocusMode.EXCLUSIVE
    mutableState.update {
        it.copy(
            audioFocusMode = mode,
            allowPlayWithOtherApps = allowMix
        )
    }
    PlaybackService.updateAudioFocusMode(mode)
}

internal fun MusicPlayerViewModel.setAllowPlayWithOtherAppsImpl(enabled: Boolean) {
    val targetMode = if (enabled) {
        val cur = mutableState.value.audioFocusMode
        if (cur == AudioFocusMode.EXCLUSIVE) AudioFocusMode.MIX else cur
    } else {
        AudioFocusMode.EXCLUSIVE
    }
    setAudioFocusMode(targetMode)
}

internal fun MusicPlayerViewModel.setWiredHeadsetControlEnabledImpl(enabled: Boolean) {
    mutableState.update { it.copy(wiredHeadsetControlEnabled = enabled) }
    PlaybackService.updateWiredHeadsetControlEnabled(enabled)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setSwapHeadsetDoubleTripleClickImpl(swapped: Boolean) {
    mutableState.update { it.copy(swapHeadsetDoubleTripleClick = swapped) }
    PlaybackService.updateSwapHeadsetDoubleTripleClick(swapped)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setHeadsetClickSensitivityImpl(sensitivity: HeadsetClickSensitivity) {
    mutableState.update { it.copy(headsetClickSensitivity = sensitivity) }
    PlaybackService.updateHeadsetClickSensitivity(sensitivity)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setAutoPlayOnHeadsetConnectImpl(enabled: Boolean) {
    var wiredEnabled = true
    var btEnabled = true
    mutableState.update { st ->
        wiredEnabled = st.autoPlayOnWiredConnect
        btEnabled = st.autoPlayOnBluetoothConnect
        st.copy(autoPlayOnHeadsetConnect = enabled)
    }
    PlaybackService.updateHeadsetAutoPlayConfig(
        enabled = enabled,
        wiredEnabled = wiredEnabled,
        bluetoothEnabled = btEnabled
    )
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setAutoPlayOnWiredConnectImpl(enabled: Boolean) {
    var masterEnabled = false
    var btEnabled = true
    mutableState.update { st ->
        masterEnabled = st.autoPlayOnHeadsetConnect
        btEnabled = st.autoPlayOnBluetoothConnect
        st.copy(autoPlayOnWiredConnect = enabled)
    }
    PlaybackService.updateHeadsetAutoPlayConfig(
        enabled = masterEnabled,
        wiredEnabled = enabled,
        bluetoothEnabled = btEnabled
    )
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setAutoPlayOnBluetoothConnectImpl(enabled: Boolean) {
    var masterEnabled = false
    var wiredEnabled = true
    mutableState.update { st ->
        masterEnabled = st.autoPlayOnHeadsetConnect
        wiredEnabled = st.autoPlayOnWiredConnect
        st.copy(autoPlayOnBluetoothConnect = enabled)
    }
    PlaybackService.updateHeadsetAutoPlayConfig(
        enabled = masterEnabled,
        wiredEnabled = wiredEnabled,
        bluetoothEnabled = enabled
    )
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setBluetoothLyricOffsetEnabledImpl(enabled: Boolean) {
    mutableState.update { it.copy(bluetoothLyricOffsetEnabled = enabled) }
    syncEffectiveLyricOffsetToBridge()
    val curPos = currentSmoothPositionMs()
    updateLyricIndex(curPos)
    SystemLyricBridge.onEffectiveLyricOffsetUpdated(curPos)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setBluetoothLyricOffsetMsImpl(offsetMs: Long) {
    val clamped = offsetMs.coerceIn(BLUETOOTH_LYRIC_OFFSET_MIN_MS, BLUETOOTH_LYRIC_OFFSET_MAX_MS)
    mutableState.update { it.copy(bluetoothLyricOffsetMs = clamped) }
    syncEffectiveLyricOffsetToBridge()
    val curPos = currentSmoothPositionMs()
    updateLyricIndex(curPos)
    SystemLyricBridge.onEffectiveLyricOffsetUpdated(curPos)
    persistPlaybackStateAsync()
}

internal fun syncCarBootAutoResumeReceiverComponent(context: Context?, enabled: Boolean) {
    if (!BuildConfig.IS_CAR_FLAVOR || context == null) return
    runCatching {
        val appCtx = context.applicationContext ?: context
        val pm = appCtx.packageManager ?: return
        val component = ComponentName(appCtx, "com.concept.music.service.CarBootAutoResumeReceiver")
        val targetState = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        if (pm.getComponentEnabledSetting(component) != targetState) {
            pm.setComponentEnabledSetting(component, targetState, PackageManager.DONT_KILL_APP)
        }
    }
}

internal fun MusicPlayerViewModel.setAutoPlayOnStartupImpl(enabled: Boolean) {
    mutableState.update { it.copy(autoPlayOnStartup = enabled) }
    persistPlaybackStateAsync()
    syncCarBootAutoResumeReceiverComponent(
        runCatching { getApplication<Application>() }.getOrNull(),
        enabled
    )
}

internal fun MusicPlayerViewModel.setPersonalFmAutoAppendEnabledImpl(enabled: Boolean) {
    val prev = mutableState.value.personalFmAutoAppendEnabled
    mutableState.update { it.copy(personalFmAutoAppendEnabled = enabled) }
    persistPlaybackStateAsync()
    val st = mutableState.value
    if (!enabled) {
        personalFmTailRefillJob?.cancel()
        personalFmTailRefillJob = null
        if (prev && st.isPersonalFmQueue && st.playlistQueue.isNotEmpty()) {
            prefetchNextSong(st.playlistQueue, st.currentIndex)
        }
    } else if (!prev && st.isPersonalFmQueue && st.playMode != PlayMode.REPEAT_ONE && st.playlistQueue.isNotEmpty()) {
        if (st.playMode == PlayMode.REPEAT_ALL && st.currentIndex >= st.playlistQueue.lastIndex) {
            clearPrefetchedPlayerItems()
        }
        maybeTriggerPersonalFmInfiniteRefill(
            queue = st.playlistQueue,
            currentIndex = st.currentIndex,
            isPersonalFm = true,
            forceAtTail = st.currentIndex >= st.playlistQueue.lastIndex
        )
    }
}

internal fun MusicPlayerViewModel.setPlaybackSpeedImpl(speed: Float) {
    if (!speed.isFinite()) return
    val clampedSpeed = ((speed * 20).toInt() / 20f).coerceIn(0.5f, 2.0f)
    var newPitch = 1.0f
    mutableState.update { current ->
        newPitch = if (current.linkPitchToSpeed) clampedSpeed else current.playbackPitch
        current.copy(
            playbackSpeed = clampedSpeed,
            playbackPitch = newPitch
        )
    }
    SystemLyricBridge.playbackSpeedSnapshot = clampedSpeed
    updatePositionSnapshot(
        positionMs = currentSmoothPositionMs(),
        playbackSpeed = clampedSpeed
    )
    activePlayer?.playbackParameters = PlaybackParameters(clampedSpeed, newPitch)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setPlaybackPitchImpl(pitch: Float) {
    if (!pitch.isFinite()) return
    val clampedPitch = ((pitch * 20).toInt() / 20f).coerceIn(0.5f, 2.0f)
    var curSpeed = 1.0f
    mutableState.update { current ->
        curSpeed = current.playbackSpeed
        current.copy(
            playbackPitch = clampedPitch,
            linkPitchToSpeed = false
        )
    }
    activePlayer?.playbackParameters = PlaybackParameters(curSpeed, clampedPitch)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLinkPitchToSpeedImpl(linked: Boolean) {
    var curSpeed = 1.0f
    var newPitch = 1.0f
    mutableState.update { current ->
        curSpeed = current.playbackSpeed
        newPitch = if (linked) current.playbackSpeed else 1.0f
        current.copy(
            linkPitchToSpeed = linked,
            playbackPitch = newPitch
        )
    }
    activePlayer?.playbackParameters = PlaybackParameters(curSpeed, newPitch)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.resetSpeedAndPitchImpl() {
    mutableState.update {
        it.copy(
            playbackSpeed = 1.0f,
            playbackPitch = 1.0f,
            linkPitchToSpeed = false
        )
    }
    SystemLyricBridge.playbackSpeedSnapshot = 1.0f
    updatePositionSnapshot(
        positionMs = currentSmoothPositionMs(),
        playbackSpeed = 1.0f
    )
    activePlayer?.playbackParameters = PlaybackParameters(1.0f, 1.0f)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setSleepStopAfterCurrentSongPreferenceImpl(enabled: Boolean) {
    mutableState.update { it.copy(sleepStopAfterCurrentSong = enabled) }
    prefs.edit().putBoolean("sleep_stop_after_song_pref", enabled).apply()
    if (playerOverride == null) {
        PlaybackService.updateSleepStopAfterCurrentSongPref(enabled)
    }
}

internal fun MusicPlayerViewModel.setSleepExitAppOnFinishPreferenceImpl(enabled: Boolean) {
    mutableState.update { it.copy(sleepExitAppOnFinish = enabled) }
    prefs.edit().putBoolean("sleep_exit_app_on_finish_pref", enabled).apply()
    if (playerOverride == null) {
        PlaybackService.updateSleepExitAppOnFinishPref(enabled)
    }
}

internal fun MusicPlayerViewModel.trimPrefetchedMediaItems() {
    prefetchJob?.cancel()
    activePlayer?.let { player ->
        while (player.mediaItemCount > player.currentMediaItemIndex + 1) {
            player.removeMediaItem(player.mediaItemCount - 1)
        }
    }
}

private val SLEEP_TIMER_PRESET_MINUTES = setOf(15, 30, 45, 60, 90)

internal fun MusicPlayerViewModel.setSleepTimerImpl(
    minutes: Int,
    stopAfterCurrentSong: Boolean = mutableState.value.sleepStopAfterCurrentSong,
    exitAppOnFinish: Boolean = mutableState.value.sleepExitAppOnFinish
) {
    sleepTimerJob?.cancel()
    activePlayer?.volume = 1f

    prefs.edit()
        .putBoolean("sleep_stop_after_song_pref", stopAfterCurrentSong)
        .putBoolean("sleep_exit_app_on_finish_pref", exitAppOnFinish)
        .apply()

    if (minutes <= 0 && !stopAfterCurrentSong) {
        if (playerOverride == null) {
            PlaybackService.cancelServiceSleepTimer()
        }
        com.concept.music.service.ServiceSleepTimerController.updateSelectedPresetMinutes(0)
        mutableState.update {
            it.copy(
                sleepTimerRemainingSec = 0L,
                sleepTimerSelectedPresetMinutes = 0,
                sleepPendingStopAtTrackEnd = false,
                sleepExitAppOnFinish = exitAppOnFinish
            )
        }
        prefetchNextSong(mutableState.value.playlistQueue, mutableState.value.currentIndex)
        return
    }

    if (minutes <= 0 && stopAfterCurrentSong) {
        trimPrefetchedMediaItems()
        if (playerOverride == null) {
            PlaybackService.startServiceSleepTimer(
                minutes = 0,
                stopAfterCurrentSong = true,
                exitAppOnFinish = exitAppOnFinish
            )
        }
        com.concept.music.service.ServiceSleepTimerController.updateSelectedPresetMinutes(0)
        mutableState.update {
            it.copy(
                sleepTimerRemainingSec = 0L,
                sleepTimerSelectedPresetMinutes = 0,
                sleepStopAfterCurrentSong = true,
                sleepPendingStopAtTrackEnd = true,
                sleepExitAppOnFinish = exitAppOnFinish
            )
        }
        return
    }

    val totalSec = minutes * 60L
    val selectedPreset = if (minutes in SLEEP_TIMER_PRESET_MINUTES) minutes else 0
    mutableState.update {
        it.copy(
            sleepTimerRemainingSec = totalSec,
            sleepTimerSelectedPresetMinutes = selectedPreset,
            sleepStopAfterCurrentSong = stopAfterCurrentSong,
            sleepPendingStopAtTrackEnd = stopAfterCurrentSong,
            sleepExitAppOnFinish = exitAppOnFinish
        )
    }

    // 生产环境委托 PlaybackService 持有后台定时关闭，息屏或退至后台后依然精准停播
    if (playerOverride == null) {
        com.concept.music.service.ServiceSleepTimerController.updateSelectedPresetMinutes(selectedPreset)
        PlaybackService.startServiceSleepTimer(
            minutes = minutes,
            stopAfterCurrentSong = stopAfterCurrentSong,
            exitAppOnFinish = exitAppOnFinish
        )
        com.concept.music.service.ServiceSleepTimerController.updateSelectedPresetMinutes(selectedPreset)
        return
    }

    com.concept.music.service.ServiceSleepTimerController.updateSelectedPresetMinutes(selectedPreset)
    sleepTimerJob = viewModelScope.launch {
        var remaining = totalSec
        while (remaining > 0L) {
            delay(1_000L)
            remaining -= 1L
            mutableState.update { it.copy(sleepTimerRemainingSec = remaining) }

            if (!mutableState.value.sleepStopAfterCurrentSong && remaining in 1L..5L) {
                activePlayer?.volume = (remaining / 5f).coerceIn(0.1f, 1f)
            }
        }

        com.concept.music.service.ServiceSleepTimerController.updateSelectedPresetMinutes(0)
        if (!mutableState.value.sleepStopAfterCurrentSong) {
            val shouldExit = mutableState.value.sleepExitAppOnFinish
            activePlayer?.pause()
            activePlayer?.volume = 1f
            mutableState.update {
                it.copy(
                    sleepTimerRemainingSec = 0L,
                    sleepTimerSelectedPresetMinutes = 0,
                    sleepPendingStopAtTrackEnd = false
                )
            }
            if (shouldExit) {
                com.concept.music.service.ServiceSleepTimerController.onExitAppActionOverride?.invoke()
            }
        } else {
            trimPrefetchedMediaItems()
            mutableState.update {
                it.copy(
                    sleepTimerRemainingSec = 0L,
                    sleepTimerSelectedPresetMinutes = 0,
                    sleepPendingStopAtTrackEnd = true
                )
            }
        }
    }
}

internal fun MusicPlayerViewModel.cancelSleepTimerImpl() {
    sleepTimerJob?.cancel()
    if (playerOverride == null) {
        PlaybackService.cancelServiceSleepTimer()
    }
    com.concept.music.service.ServiceSleepTimerController.updateSelectedPresetMinutes(0)
    activePlayer?.volume = 1f
    mutableState.update {
        it.copy(
            sleepTimerRemainingSec = 0L,
            sleepTimerSelectedPresetMinutes = 0,
            sleepPendingStopAtTrackEnd = false
        )
    }
    prefetchNextSong(mutableState.value.playlistQueue, mutableState.value.currentIndex)
}

internal fun MusicPlayerViewModel.toggleClimaxModeImpl() {
    setClimaxMode(!mutableState.value.climaxModeEnabled)
}

internal fun MusicPlayerViewModel.setClimaxModeImpl(enabled: Boolean) {
    var currentSong: Song? = null
    mutableState.update { cur ->
        currentSong = cur.currentSong
        cur.copy(
            climaxModeEnabled = enabled,
            climaxUnlockedForCurrentSong = false
        )
    }
    PlaybackService.updateCrossfadeSettings(
        crossfadeSeconds = mutableState.value.crossfadeSeconds,
        manualSkipCrossfadeEnabled = mutableState.value.manualSkipCrossfadeEnabled,
        climaxModeEnabled = enabled
    )
    persistPlaybackStateAsync()

    val song = currentSong ?: return
    val player = activePlayer ?: return
    if (enabled) {
        val climaxStart = song.effectiveClimaxStartMs
        val climaxEnd = song.effectiveClimaxEndMs
        val curPos = currentSmoothPositionMs()
        if (curPos < climaxStart || curPos >= climaxEnd) {
            player.seekTo(climaxStart)
            triggerClimaxSmoothFadeIn()
            updatePositionSnapshot(positionMs = climaxStart)
            mutableState.update { it.copy(currentPositionMs = climaxStart) }
        }
    } else {
        climaxFadeInJob?.cancel()
        player.volume = 1f
    }
}

internal fun MusicPlayerViewModel.unlockFullTrackForCurrentSongImpl() {
    climaxFadeInJob?.cancel()
    activePlayer?.volume = 1f
    mutableState.update {
        it.copy(climaxUnlockedForCurrentSong = true)
    }
}

internal fun MusicPlayerViewModel.toggleAccompanyModeImpl() {
    val stBefore = mutableState.value
    val currentSong = stBefore.currentSong
    if (currentSong != null && (currentSong.isLocalSong || currentSong.isCloudSong)) {
        if (stBefore.accompanyModeEnabled) {
            PlaybackCoordinator.accompanyModeEnabledSnapshot = false
            mutableState.update {
                it.copy(
                    accompanyModeEnabled = false,
                    accompanySourceType = com.concept.music.data.kugou.AccompanySourceType.NONE
                )
            }
        }
        postError("本地/云盘歌曲无云端官方伴奏，可开启「实时消原音」体验伴奏")
        return
    }
    val nextAccompany = !stBefore.accompanyModeEnabled
    if (!nextAccompany) {
        // 关闭云端伴奏，切回原唱
        PlaybackCoordinator.accompanyModeEnabledSnapshot = false
        mutableState.update {
            it.copy(
                accompanyModeEnabled = false,
                accompanySourceType = com.concept.music.data.kugou.AccompanySourceType.NONE
            )
        }
        val st = mutableState.value
        val song = st.currentSong ?: return
        if (!st.isPlaying && activePlayer?.isPlaying != true && resolveJob?.isActive != true && !isPendingStartupAutoPlay) {
            activePlayer?.clearMediaItems()
            return
        }
        val currentPosition = currentSmoothPositionMs().takeIf { it > 0L } ?: st.currentPositionMs
        playSong(
            song = song.copy(playUrl = ""),
            queue = st.playlistQueue,
            seekToPositionMs = currentPosition,
            preserveListenSession = true,
            isPersonalFm = st.isPersonalFmQueue,
            queueSourceKey = st.activeQueueSourceKey
        )
        return
    }

    val song = currentSong
    if (song == null) {
        PlaybackCoordinator.accompanyModeEnabledSnapshot = true
        if (stBefore.realtimeVocalSuppressionEnabled) {
            AudioEffectManager.setRealtimeVocalSuppression(false)
        }
        mutableState.update {
            it.copy(
                accompanyModeEnabled = true,
                realtimeVocalSuppressionEnabled = false
            )
        }
        return
    }

    // 暂停态直接打开伴奏开关并清除旧缓冲，待下次点击播放按云端三层伴奏解析
    val isActivelyPlaying = stBefore.isPlaying || activePlayer?.isPlaying == true || resolveJob?.isActive == true || isPendingStartupAutoPlay
    if (!isActivelyPlaying) {
        PlaybackCoordinator.accompanyModeEnabledSnapshot = true
        if (stBefore.realtimeVocalSuppressionEnabled) {
            AudioEffectManager.setRealtimeVocalSuppression(false)
        }
        mutableState.update {
            it.copy(
                accompanyModeEnabled = true,
                realtimeVocalSuppressionEnabled = false
            )
        }
        activePlayer?.clearMediaItems()
        return
    }

    // 播放中开启云端官方伴奏：先在后台 IO 预探云端三层伴奏，保持当前原唱零中断；
    // 命中高质伴奏后再关闭互斥的「实时消原音」并无缝切流；无官方伴奏则零中断保留原唱并提示改用「实时消原音」
    val targetSongId = song.id
    viewModelScope.launch {
        val prefQuality = resolveNetworkAwarePreferredQuality(mutableState.value.preferredQuality)
        val playQuality = if (prefQuality in song.effectiveQualities) prefQuality else song.highestQuality
        val preProbe = withContext(Dispatchers.IO) {
            try {
                VipManager.music.resolvePlayback(song, playQuality, useAccompaniment = true)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
        }
        val stNow = mutableState.value
        if (stNow.currentSong?.id != targetSongId) return@launch
        if (preProbe == null || preProbe.url.isBlank()) {
            postError("《${song.title}》暂无云端官方伴奏，可开启「实时消原音」")
            return@launch
        }

        // 命中高质官方伴奏：与「实时消原音」互斥关闭避免二次损伤，然后平滑切入伴奏流
        PlaybackCoordinator.accompanyModeEnabledSnapshot = true
        if (stNow.realtimeVocalSuppressionEnabled) {
            AudioEffectManager.setRealtimeVocalSuppression(false)
        }
        val sourceHint = when (preProbe.accompanySourceType) {
            com.concept.music.data.kugou.AccompanySourceType.MAGIC_MULTITRACK -> "已切换 AI 魔法多轨伴奏"
            com.concept.music.data.kugou.AccompanySourceType.OFFICIAL_CATALOG -> "已切换官方高品伴奏"
            com.concept.music.data.kugou.AccompanySourceType.KTV_SING_POOL -> "已切换 KTV 原版伴奏"
            else -> "已开启 KTV 伴奏"
        }
        mutableState.update { cur ->
            cur.copy(
                accompanyModeEnabled = true,
                accompanySourceType = preProbe.accompanySourceType,
                realtimeVocalSuppressionEnabled = false,
                error = sourceHint,
                errorEventId = nextErrorEventId(cur.errorEventId)
            )
        }
        val currentPosition = currentSmoothPositionMs().takeIf { it > 0L } ?: stNow.currentPositionMs
        playSong(
            song = song.copy(playUrl = ""),
            queue = stNow.playlistQueue,
            seekToPositionMs = currentPosition,
            preserveListenSession = true,
            isPersonalFm = stNow.isPersonalFmQueue,
            queueSourceKey = stNow.activeQueueSourceKey
        )
    }
}

/**
 * 独立手动「实时消原音」端侧 64-bit STFT 人声抑制开关：
 * - 在线与本地歌曲均即时生效（0ms 重缓冲、0ms 歌词偏移）；
 * - 与云端「KTV 伴奏」互斥联动：开启时若正在播云端伴奏，自动切回高清原曲再实时消原音，避免双重损伤。
 */
internal fun MusicPlayerViewModel.toggleRealtimeVocalSuppressionImpl() {
    val stBefore = mutableState.value
    val nextEnabled = !stBefore.realtimeVocalSuppressionEnabled
    if (!nextEnabled) {
        AudioEffectManager.setRealtimeVocalSuppression(false, stBefore.realtimeVocalRetentionRatio)
        mutableState.update { it.copy(realtimeVocalSuppressionEnabled = false) }
        return
    }

    val usbBypassNow = AudioEffectManager.usbExclusiveHardwareBypass
    AudioEffectManager.setRealtimeVocalSuppression(true, stBefore.realtimeVocalRetentionRatio)

    val wasCloudAccompany = stBefore.accompanyModeEnabled
    if (wasCloudAccompany) {
        PlaybackCoordinator.accompanyModeEnabledSnapshot = false
    }
    mutableState.update { cur ->
        cur.copy(
            realtimeVocalSuppressionEnabled = true,
            accompanyModeEnabled = false,
            accompanySourceType = com.concept.music.data.kugou.AccompanySourceType.NONE,
            error = if (usbBypassNow) {
                "已开启实时消原音（当前 USB 硬件独占会旁路软件音效，关闭 USB 独占即可生效）"
            } else null,
            errorEventId = if (usbBypassNow) nextErrorEventId(cur.errorEventId) else cur.errorEventId
        )
    }

    // 若此前处于云端伴奏态，平滑切回高清原曲供端侧 STFT 实时消原音
    val song = stBefore.currentSong
    if (wasCloudAccompany && song != null && !song.isLocalSong) {
        val isActivelyPlaying = stBefore.isPlaying || activePlayer?.isPlaying == true || resolveJob?.isActive == true
        if (isActivelyPlaying) {
            val currentPosition = currentSmoothPositionMs().takeIf { it > 0L } ?: stBefore.currentPositionMs
            playSong(
                song = song.copy(playUrl = ""),
                queue = stBefore.playlistQueue,
                seekToPositionMs = currentPosition,
                preserveListenSession = true,
                isPersonalFm = stBefore.isPersonalFmQueue,
                queueSourceKey = stBefore.activeQueueSourceKey
            )
        } else {
            activePlayer?.clearMediaItems()
        }
    }
}

internal fun MusicPlayerViewModel.setRealtimeVocalRetentionRatioImpl(ratio: Float) {
    val clamped = if (ratio.isFinite()) ratio.coerceIn(0f, 0.5f) else 0f
    AudioEffectManager.setRealtimeVocalSuppression(
        enabled = mutableState.value.realtimeVocalSuppressionEnabled,
        vocalRetentionRatio = clamped
    )
    mutableState.update { it.copy(realtimeVocalRetentionRatio = clamped) }
}

internal fun MusicPlayerViewModel.triggerClimaxSmoothFadeIn() {
    climaxFadeInJob?.cancel()
    val player = activePlayer ?: return
    player.volume = 0.15f
    climaxFadeInJob = viewModelScope.launch {
        val steps = 8
        for (step in 1..steps) {
            delay(140L)
            activePlayer?.volume = (0.15f + (0.85f * step / steps)).coerceIn(0.15f, 1.0f)
        }
        activePlayer?.volume = 1.0f
    }
}

/**
 * 打开任意歌曲的评论页（不打断当前正在播放的歌曲，也不破坏当前播放队列）
 */
internal fun MusicPlayerViewModel.openCommentsForSongImpl(targetSong: Song?) {
    val song = targetSong ?: mutableState.value.currentSong ?: return
    commentsJob?.cancel()
    mutableState.update { cur ->
        val currentTarget = cur.commentTargetSong ?: cur.currentSong
        val isSameTarget = currentTarget != null &&
            (currentTarget.id == song.id || (song.hash.isNotBlank() && currentTarget.hash == song.hash))
        cur.copy(
            commentTargetSong = if (song.id == cur.currentSong?.id) null else song,
            comments = if (isSameTarget) cur.comments else emptyList(),
            commentsLoading = false,
            commentCount = if (isSameTarget) cur.commentCount else 0,
            commentsPage = 1,
            commentsHasMore = true
        )
    }
    loadComments(isRefresh = true)
}

internal fun MusicPlayerViewModel.closeCommentsForTargetSongImpl() {
    if (mutableState.value.commentTargetSong != null) {
        commentsJob?.cancel()
        var curSong: Song? = null
        mutableState.update { cur ->
            curSong = cur.currentSong
            cur.copy(
                commentTargetSong = null,
                comments = emptyList(),
                commentsLoading = false,
                commentCount = 0,
                commentsPage = 1,
                commentsHasMore = true
            )
        }
        curSong?.let {
            refreshCurrentSongCommentCountImpl(it)
        }
    } else if (mutableState.value.commentsLoading) {
        commentsJob?.cancel()
        mutableState.update { it.copy(commentsLoading = false) }
    }
}

/**
 * 切歌时使用独立 `commentCountJob` 经由 sum.comment.service.kugou.com 轻量查询评论总数角标：
 * - 先同步命中内存缓存零延迟回显角标，再按需异步刷新云端精确总数；
 * - 严格区分「网络/后台异常 (`null`)」与「服务端确认 0 评论 (`0`)」：失败时标记 `commentCountNeedsRetry`，
 *   在回到前台或展开播放页时自动静默补拉自愈，杜绝自动切歌后角标永久缺失。
 */
internal fun MusicPlayerViewModel.refreshCurrentSongCommentCountImpl(
    song: Song?,
    delayMs: Long = 120L,
    forceNetworkRefresh: Boolean = false
) {
    val target = song ?: return
    if (target.isLocalSong) {
        commentCountJob?.cancel()
        commentCountConfirmedSongId = target.id
        commentCountNeedsRetry = false
        mutableState.update { cur ->
            if (cur.commentTargetSong == null && cur.currentSong?.id == target.id && cur.commentCount != 0) {
                cur.copy(commentCount = 0)
            } else cur
        }
        return
    }
    val targetId = target.id
    val targetHash = target.hash
    val freshCount = runCatching { VipManager.music.getFreshSongCommentCount(target) }.getOrNull()
    val cachedCount = freshCount ?: runCatching { VipManager.music.getSongCommentCount(target) }.getOrDefault(0)
    if (cachedCount > 0) {
        mutableState.update { cur ->
            val curActive = cur.currentSong
            if (cur.commentTargetSong == null &&
                curActive != null &&
                (curActive.id == targetId || (targetHash.isNotBlank() && curActive.hash == targetHash)) &&
                cur.commentCount != cachedCount &&
                cur.commentCount < cachedCount
            ) {
                cur.copy(commentCount = cachedCount)
            } else cur
        }
    }
    // 若预取/缓存已处于 5 分钟新鲜期内（包含已确认的真实 0 评论）且非强制刷新，无需重复发请求，直接确认同步完成
    if (!forceNetworkRefresh && freshCount != null) {
        commentCountJob?.cancel()
        commentCountConfirmedSongId = targetId
        commentCountNeedsRetry = false
        return
    }

    fun matchesTargetSong(candidate: Song?): Boolean {
        if (candidate == null) return false
        return candidate.id == targetId || (targetHash.isNotBlank() && candidate.hash == targetHash)
    }

    commentCountJob?.cancel()
    commentCountJob = viewModelScope.launch(Dispatchers.IO) {
        if (delayMs > 0L) delay(delayMs)
        val activeBefore = mutableState.value
        if (activeBefore.commentTargetSong != null) return@launch
        if (!matchesTargetSong(activeBefore.currentSong)) {
            return@launch
        }
        val fetched = try {
            VipManager.music.fetchSongCommentCountResult(target)
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
        if (fetched == null) {
            if (matchesTargetSong(mutableState.value.currentSong)) {
                commentCountNeedsRetry = true
            }
            return@launch
        }
        val stillActive = mutableState.value
        if (stillActive.commentTargetSong != null) return@launch
        if (!matchesTargetSong(stillActive.currentSong)) {
            return@launch
        }
        commentCountConfirmedSongId = targetId
        commentCountNeedsRetry = false
        mutableState.update { cur ->
            if (cur.commentTargetSong != null || !matchesTargetSong(cur.currentSong)) {
                cur
            } else {
                val nextCount = maxOf(cur.commentCount, fetched)
                if (cur.commentCount == nextCount) cur else cur.copy(commentCount = nextCount)
            }
        }
    }
}

/**
 * 回到前台、展开播放页或状态对齐时调用：若当前歌曲评论数尚未确认拉取成功或上次息屏/弱网失败，自动静默补拉一次。
 */
internal fun MusicPlayerViewModel.ensureCurrentSongCommentCountSyncedImpl() {
    val st = mutableState.value
    if (st.commentTargetSong != null) return
    val current = st.currentSong ?: return
    if (current.isLocalSong) return
    if (commentCountJob?.isActive == true) return
    val alreadyConfirmed = commentCountConfirmedSongId == current.id && !commentCountNeedsRetry
    if (alreadyConfirmed && st.commentCount > 0) return
    if (!alreadyConfirmed || commentCountNeedsRetry) {
        refreshCurrentSongCommentCountImpl(
            song = current,
            delayMs = 0L,
            forceNetworkRefresh = commentCountNeedsRetry
        )
    }
}

internal fun MusicPlayerViewModel.setCommentTypeImpl(type: String) {
    if (mutableState.value.commentType == type) return
    commentsJob?.cancel()
    mutableState.update {
        it.copy(
            commentType = type,
            commentsPage = 1,
            comments = emptyList(),
            commentsLoading = false,
            commentsHasMore = true
        )
    }
    loadComments(isRefresh = true)
}

internal fun MusicPlayerViewModel.loadCommentsImpl(isRefresh: Boolean = false) {
    val song = mutableState.value.commentTargetSong ?: mutableState.value.currentSong ?: return
    if (song.isLocalSong) {
        commentsJob?.cancel()
        mutableState.update {
            it.copy(
                comments = emptyList(),
                commentsLoading = false,
                commentsHasMore = false,
                commentCount = 0
            )
        }
        return
    }
    if (!isRefresh && (mutableState.value.commentsLoading || !mutableState.value.commentsHasMore)) return
    if (isRefresh) {
        commentsJob?.cancel()
    }
    val page = if (isRefresh) 1 else mutableState.value.commentsPage + 1
    val type = mutableState.value.commentType
    val targetSongId = song.id
    val targetSongHash = song.hash

    commentsJob = viewModelScope.launch {
        val selfJob = coroutineContext[kotlinx.coroutines.Job]
        mutableState.update {
            it.copy(
                commentsLoading = true,
                commentsPage = if (isRefresh) 1 else it.commentsPage
            )
        }
        try {
            val list = VipManager.music.songComments(song, type = type, page = page, pageSize = 30)
            val activeSong = mutableState.value.commentTargetSong ?: mutableState.value.currentSong
            if (activeSong == null || (activeSong.id != targetSongId && (targetSongHash.isBlank() || activeSong.hash != targetSongHash))) {
                return@launch
            }
            val serverCount = VipManager.music.lastSongCommentCount
            mutableState.update { cur ->
                val activeNow = cur.commentTargetSong ?: cur.currentSong
                if (activeNow == null || (activeNow.id != targetSongId && (targetSongHash.isBlank() || activeNow.hash != targetSongHash))) {
                    cur
                } else {
                    val current = if (isRefresh) emptyList() else cur.comments
                    val merged: List<SongComment> = (current + list).distinctBy { it.id }
                    val prevCount = if (isRefresh) 0 else cur.commentCount
                    val count = when {
                        serverCount > 0 -> maxOf(serverCount, merged.size)
                        merged.isNotEmpty() -> maxOf(prevCount, merged.size)
                        else -> prevCount
                    }
                    val addedNewItems = isRefresh || merged.size > current.size
                    cur.copy(
                        comments = merged,
                        commentsLoading = false,
                        commentsPage = page,
                        commentsHasMore = list.size >= 8 && addedNewItems,
                        commentCount = count
                    )
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            // 统一由 finally 复位 commentsLoading
        } finally {
            if (commentsJob === selfJob) {
                mutableState.update { cur ->
                    if (cur.commentsLoading) cur.copy(commentsLoading = false) else cur
                }
            }
        }
    }
}

internal fun MusicPlayerViewModel.loadCommentRepliesImpl(commentId: String) {
    val song = mutableState.value.commentTargetSong ?: mutableState.value.currentSong ?: return
    if (commentId.isBlank()) return
    val targetSongId = song.id
    val targetSongHash = song.hash
    val existingSpecialChildId = mutableState.value.comments.find { it.id == commentId }?.specialChildId.orEmpty()
    viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            val replies = VipManager.music.songCommentReplies(
                song = song,
                commentId = commentId,
                page = 1,
                pageSize = 30,
                specialChildId = existingSpecialChildId
            )
            if (replies.isNotEmpty()) {
                mutableState.update { cur ->
                    val activeNow = cur.commentTargetSong ?: cur.currentSong
                    if (activeNow == null || (activeNow.id != targetSongId && (targetSongHash.isBlank() || activeNow.hash != targetSongHash))) {
                        cur
                    } else {
                        val updatedList = cur.comments.map { cmt ->
                            if (cmt.id == commentId) {
                                val mergedReplies = (cmt.replies + replies).distinctBy { it.id }
                                cmt.copy(
                                    replies = mergedReplies,
                                    replyCount = maxOf(cmt.replyCount, mergedReplies.size)
                                )
                            } else cmt
                        }
                        cur.copy(comments = updatedList)
                    }
                }
            }
        }
    }
}

internal fun MusicPlayerViewModel.syncCommentReplyCountImpl(commentId: String, actualCount: Int, latestReplies: List<SongComment>? = null) {
    if (commentId.isBlank() || actualCount < 0) return
    mutableState.update { cur ->
        val updatedList = cur.comments.map { cmt ->
            if (cmt.id == commentId) {
                val mergedReplies = if (!latestReplies.isNullOrEmpty()) {
                    (cmt.replies + latestReplies).distinctBy { it.id }
                } else {
                    cmt.replies
                }
                cmt.copy(
                    replyCount = actualCount,
                    replies = mergedReplies
                )
            } else cmt
        }
        cur.copy(comments = updatedList)
    }
}

internal fun MusicPlayerViewModel.postCommentImpl(
    content: String,
    replyToCommentId: String? = null,
    replyToUserName: String? = null,
    onComplete: (Boolean, String) -> Unit = { _, _ -> }
) {
    val song = mutableState.value.commentTargetSong ?: mutableState.value.currentSong ?: run {
        onComplete(false, "未选择当前歌曲")
        return
    }
    if (content.isBlank()) {
        onComplete(false, "评论内容不能为空")
        return
    }

    val targetSongId = song.id
    val targetSongHash = song.hash
    viewModelScope.launch {
        runCatching {
            val newComment = VipManager.music.postSongComment(
                song = song,
                content = content.trim(),
                replyToCommentId = replyToCommentId,
                replyToUserName = replyToUserName
            )
            mutableState.update { cur ->
                val activeNow = cur.commentTargetSong ?: cur.currentSong
                if (activeNow == null || (activeNow.id != targetSongId && (targetSongHash.isBlank() || activeNow.hash != targetSongHash))) {
                    cur
                } else {
                    val currentList = cur.comments.toMutableList()
                    if (replyToCommentId != null) {
                        val directRootIdx = currentList.indexOfFirst { it.id == replyToCommentId }
                        val subRootIdx = if (directRootIdx != -1) {
                            directRootIdx
                        } else {
                            currentList.indexOfFirst { root -> root.replies.any { it.id == replyToCommentId } }
                        }
                        if (subRootIdx != -1) {
                            val parent = currentList[subRootIdx]
                            val targetReplyId = if (replyToCommentId != parent.id) replyToCommentId else null
                            val enrichedNew = newComment.copy(
                                parentId = replyToCommentId,
                                rootId = parent.id,
                                replyTargetCommentId = targetReplyId
                            )
                            val updatedReplies = parent.replies + enrichedNew
                            currentList[subRootIdx] = parent.copy(
                                replyCount = parent.replyCount + 1,
                                replies = updatedReplies
                            )
                        } else {
                            currentList.add(0, newComment)
                        }
                    } else {
                        currentList.add(0, newComment)
                    }
                    cur.copy(
                        comments = currentList,
                        commentCount = cur.commentCount + 1
                    )
                }
            }
            onComplete(true, if (replyToCommentId != null) "回复已发布" else "评论已发布")
        }.onFailure { err ->
            if (err is kotlinx.coroutines.CancellationException) throw err
            onComplete(false, err.message ?: "评论发送失败，请稍后重试")
        }
    }
}

internal fun MusicPlayerViewModel.deleteSongCommentImpl(
    commentId: String,
    tid: String? = null,
    onComplete: (Boolean, String) -> Unit = { _, _ -> }
) {
    val song = mutableState.value.commentTargetSong ?: mutableState.value.currentSong ?: run {
        onComplete(false, "未选择目标歌曲")
        return
    }
    if (commentId.isBlank()) {
        onComplete(false, "评论标识无效")
        return
    }
    val numericTargetId = song.albumAudioId.takeIf { it > 0L }?.toString()
        ?: song.mixSongId.trim().takeIf { it.isNotBlank() && it.all(Char::isDigit) }
        ?: ""
    viewModelScope.launch {
        runCatching {
            val ok = VipManager.music.deleteComment(
                targetType = CommentTargetType.SONG,
                targetId = numericTargetId,
                commentId = commentId,
                tid = tid,
                song = song
            )
            if (!ok) {
                onComplete(false, "删除评论失败，请确认该评论由当前账号发布")
                return@launch
            }
            mutableState.update { cur ->
                val activeCommentSongId = (cur.commentTargetSong ?: cur.currentSong)?.id
                if (activeCommentSongId != song.id) {
                    cur
                } else {
                    var removedCount = 0
                    val updated = cur.comments.mapNotNull { root ->
                        if (root.id == commentId) {
                            removedCount += 1
                            null
                        } else {
                            val beforeSize = root.replies.size
                            val filteredReplies = root.replies.filterNot { it.id == commentId }
                            if (filteredReplies.size < beforeSize) {
                                removedCount += (beforeSize - filteredReplies.size)
                                root.copy(
                                    replies = filteredReplies,
                                    replyCount = (root.replyCount - (beforeSize - filteredReplies.size)).coerceAtLeast(0)
                                )
                            } else root
                        }
                    }
                    cur.copy(
                        comments = updated,
                        commentCount = (cur.commentCount - removedCount.coerceAtLeast(1)).coerceAtLeast(0)
                    )
                }
            }
            onComplete(true, "评论已删除")
        }.onFailure { err ->
            onComplete(false, err.message ?: "删除评论失败，请稍后重试")
        }
    }
}

internal fun MusicPlayerViewModel.likeCommentImpl(commentId: String) {
    var targetNewLikeState: Boolean? = null
    mutableState.update { cur ->
        val currentList = cur.comments.map { comment ->
            if (comment.id == commentId) {
                val nextLiked = !comment.isLiked
                targetNewLikeState = nextLiked
                val delta = if (nextLiked) 1 else -1
                comment.copy(
                    isLiked = nextLiked,
                    likeCount = (comment.likeCount + delta).coerceAtLeast(0)
                )
            } else {
                val updatedReplies = comment.replies.map { reply ->
                    if (reply.id == commentId) {
                        val nextLiked = !reply.isLiked
                        targetNewLikeState = nextLiked
                        val delta = if (nextLiked) 1 else -1
                        reply.copy(
                            isLiked = nextLiked,
                            likeCount = (reply.likeCount + delta).coerceAtLeast(0)
                        )
                    } else reply
                }
                comment.copy(replies = updatedReplies)
            }
        }
        cur.copy(comments = currentList)
    }
    val song = mutableState.value.commentTargetSong ?: mutableState.value.currentSong
    val liked = targetNewLikeState
    if (song != null && liked != null) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { VipManager.music.likeSongComment(song, commentId, liked) }
        }
    }
}
