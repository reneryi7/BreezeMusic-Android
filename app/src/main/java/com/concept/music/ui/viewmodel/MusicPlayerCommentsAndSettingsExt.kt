package com.concept.music.ui.viewmodel

import android.app.Application
import android.content.ComponentName
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.concept.music.data.kugou.KugouCsccReporter
import com.concept.music.data.kugou.deleteComment
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.CommentTargetType
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongComment
import com.concept.music.data.model.SongDetailInfo
import com.concept.music.data.vip.ListeningGradeManager
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AmbientSoundManager
import com.concept.music.service.AudioCacheManager
import com.concept.music.service.ConceptMusicWidgetUpdater
import com.concept.music.service.ListenStatsCoordinator
import com.concept.music.service.PlaybackCoordinator
import com.concept.music.service.AudioFocusMode
import com.concept.music.service.HeadsetClickSensitivity
import com.concept.music.service.PlaybackService
import com.concept.music.service.SystemLyricBridge
import com.google.common.util.concurrent.ListenableFuture
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random


internal fun MusicPlayerViewModel.setPreferredQualityImpl(quality: AudioQuality) {
    if (mutableState.value.preferredQuality == quality) return
    val currentSong = mutableState.value.currentSong
    mutableState.value = mutableState.value.copy(
        preferredQuality = quality,
        currentQualityLabel = if (currentSong?.isLocalSong == true) {
            formatLocalQualityCapsule(currentSong)
        } else {
            quality.label
        }
    )
    persistPlaybackStateAsync()
    if (currentSong == null || currentSong.isLocalSong) return
    val currentPosition = currentSmoothPositionMs().takeIf { it > 0L } ?: mutableState.value.currentPositionMs
    VipManager.music.clearSongPlaybackCache(currentSong)
    val updatedSong = currentSong.copy(playUrl = "")
    playSong(updatedSong, mutableState.value.playlistQueue, seekToPositionMs = currentPosition, preserveListenSession = true)
}

internal fun MusicPlayerViewModel.toggleTranslationImpl() {
    val nextShow = !mutableState.value.showTranslation
    mutableState.value = mutableState.value.copy(
        showTranslation = nextShow
    )
    SystemLyricBridge.syncFromAppSettings(showTranslation = nextShow)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.togglePhoneticImpl() {
    mutableState.value = mutableState.value.copy(
        showPhonetic = !mutableState.value.showPhonetic
    )
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.resolveNetworkAwarePreferredQuality(preferred: AudioQuality): AudioQuality {
    if (!mutableState.value.wifiOnlyLossless || preferred <= AudioQuality.HIGH) {
        return preferred
    }
    return runCatching {
        val cm = getApplication<Application>().getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
            as? android.net.ConnectivityManager ?: return@runCatching preferred
        val net = cm.activeNetwork ?: return@runCatching preferred
        val caps = cm.getNetworkCapabilities(net) ?: return@runCatching preferred
        val isMeteredCellular = caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
        if (isMeteredCellular) AudioQuality.HIGH else preferred
    }.getOrDefault(preferred)
}

internal fun MusicPlayerViewModel.setCoverStyleImpl(style: CoverStyle) {
    mutableState.value = mutableState.value.copy(coverStyle = style)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setPlayerBackgroundStyleImpl(style: PlayerBackgroundStyle) {
    mutableState.value = mutableState.value.copy(playerBackgroundStyle = style)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setDynamicCoverAccentEnabledImpl(enabled: Boolean) {
    mutableState.value = mutableState.value.copy(dynamicCoverAccentEnabled = enabled)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricTranslationScaleImpl(scale: Float) {
    mutableState.value = mutableState.value.copy(lyricTranslationScale = scale.coerceIn(0.65f, 0.95f))
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setSmoothPlayPauseFadeImpl(enabled: Boolean) {
    mutableState.value = mutableState.value.copy(smoothPlayPauseFade = enabled)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricFontSizeImpl(size: Float, syncToDesktop: Boolean = true) {
    val clamped = size.coerceIn(18f, 34f)
    mutableState.value = mutableState.value.copy(lyricFontSize = clamped)
    if (syncToDesktop) {
        SystemLyricBridge.syncFromAppSettings(inAppLyricFontSize = clamped)
    }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setMotionOrientationPermissionEnabledImpl(enabled: Boolean) {
    mutableState.value = mutableState.value.copy(motionOrientationPermissionEnabled = enabled)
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
    mutableState.value = mutableState.value.copy(motionOrientationPermissionEnabled = true)
    PlaybackService.updateHandleAudioBecomingNoisy(mutableState.value.pauseOnHeadsetDisconnect)
    syncEffectiveLyricOffsetToBridge()
    updateLyricIndex(currentSmoothPositionMs())
    PlaybackService.updateKeepPlayingOnTaskRemoved(mutableState.value.keepPlayingOnTaskRemoved)
    PlaybackService.refreshMediaNotificationCustomLayout()
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setAppPermissionEnabledImpl(type: com.concept.music.service.AppPermissionType, enabled: Boolean) {
    val appCtx = runCatching { getApplication<Application>() }.getOrNull()
    com.concept.music.service.AppPermissionManager.setPermissionEnabled(appCtx, type, enabled)
    when (type) {
        com.concept.music.service.AppPermissionType.MOTION_ORIENTATION -> {
            mutableState.value = mutableState.value.copy(motionOrientationPermissionEnabled = enabled)
            persistPlaybackStateAsync()
        }
        com.concept.music.service.AppPermissionType.AUDIO_HARDWARE -> {
            val effectiveNoisy = enabled && mutableState.value.pauseOnHeadsetDisconnect
            PlaybackService.updateHandleAudioBecomingNoisy(effectiveNoisy)
            syncEffectiveLyricOffsetToBridge()
            updateLyricIndex(currentSmoothPositionMs())
        }
        com.concept.music.service.AppPermissionType.BACKGROUND_GUARDIAN -> {
            val notifAllowed = com.concept.music.service.AppPermissionManager.isPermissionEnabled(
                com.concept.music.service.AppPermissionType.NOTIFICATION_MEDIA
            )
            val effectiveKeep = enabled && notifAllowed && mutableState.value.keepPlayingOnTaskRemoved
            PlaybackService.updateKeepPlayingOnTaskRemoved(effectiveKeep)
        }
        com.concept.music.service.AppPermissionType.NOTIFICATION_MEDIA -> {
            val bgAllowed = com.concept.music.service.AppPermissionManager.isPermissionEnabled(
                com.concept.music.service.AppPermissionType.BACKGROUND_GUARDIAN
            )
            val effectiveKeep = enabled && bgAllowed && mutableState.value.keepPlayingOnTaskRemoved
            PlaybackService.updateKeepPlayingOnTaskRemoved(effectiveKeep)
            PlaybackService.refreshMediaNotificationCustomLayout()
        }
        else -> {}
    }
}

internal fun MusicPlayerViewModel.setLyricAlignmentImpl(alignment: LyricAlignment) {
    mutableState.value = mutableState.value.copy(lyricAlignment = alignment)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricWordByWordImpl(enabled: Boolean) {
    mutableState.value = mutableState.value.copy(lyricWordByWord = enabled)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricBlurEnabledImpl(enabled: Boolean) {
    mutableState.value = mutableState.value.copy(lyricBlurEnabled = enabled)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricBlurIntensityImpl(intensity: Float) {
    mutableState.value = mutableState.value.copy(lyricBlurIntensity = intensity.coerceIn(0.3f, 2.0f))
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricLineSpacingImpl(spacing: Float) {
    mutableState.value = mutableState.value.copy(lyricLineSpacing = spacing.coerceIn(6f, 26f))
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricOffsetMsImpl(offsetMs: Long) {
    val clamped = offsetMs.coerceIn(MANUAL_LYRIC_OFFSET_MIN_MS, MANUAL_LYRIC_OFFSET_MAX_MS)
    mutableState.value = mutableState.value.copy(lyricOffsetMs = clamped)
    syncEffectiveLyricOffsetToBridge()
    val curPos = currentSmoothPositionMs()
    updateLyricIndex(curPos)
    SystemLyricBridge.onEffectiveLyricOffsetUpdated(curPos)
    PlaybackService.notifyCarAvrcpLyricDataUpdated()
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricHighlightThemeImpl(theme: LyricHighlightTheme, syncToDesktop: Boolean = true) {
    mutableState.value = mutableState.value.copy(lyricHighlightTheme = theme)
    if (syncToDesktop) {
        SystemLyricBridge.syncFromAppSettings(highlightTheme = theme)
    }
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricBackgroundDimImpl(dim: Float) {
    mutableState.value = mutableState.value.copy(lyricBackgroundDim = dim.coerceIn(0.35f, 0.92f))
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLyricKeepScreenOnImpl(enabled: Boolean) {
    mutableState.value = mutableState.value.copy(lyricKeepScreenOn = enabled)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setCrossfadeSecondsImpl(seconds: Int) {
    mutableState.value = mutableState.value.copy(crossfadeSeconds = seconds.coerceIn(0, 8))
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setVolumeNormalizationImpl(enabled: Boolean) {
    mutableState.value = mutableState.value.copy(volumeNormalization = enabled)
    com.concept.music.service.AudioEffectManager.setVolumeNormalizationEnabled(enabled)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setWifiOnlyLosslessImpl(enabled: Boolean) {
    mutableState.value = mutableState.value.copy(wifiOnlyLossless = enabled)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setPauseOnHeadsetDisconnectImpl(enabled: Boolean) {
    mutableState.value = mutableState.value.copy(pauseOnHeadsetDisconnect = enabled)
    val audioHardwareAllowed = com.concept.music.service.AppPermissionManager.isPermissionEnabled(
        com.concept.music.service.AppPermissionType.AUDIO_HARDWARE
    )
    PlaybackService.updateHandleAudioBecomingNoisy(enabled && audioHardwareAllowed)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setAudioFocusModeImpl(mode: AudioFocusMode) {
    val allowMix = mode != AudioFocusMode.EXCLUSIVE
    mutableState.value = mutableState.value.copy(
        audioFocusMode = mode,
        allowPlayWithOtherApps = allowMix
    )
    PlaybackService.updateAudioFocusMode(mode)
    persistPlaybackStateAsync()
}

/**
 * 车载会话期间临时切换音频焦点模式（不写盘覆盖用户日常 SharedPreferences 配置，下车无感还原）
 */
internal fun MusicPlayerViewModel.applyTransientCarAudioFocusMode(mode: AudioFocusMode) {
    val allowMix = mode != AudioFocusMode.EXCLUSIVE
    mutableState.value = mutableState.value.copy(
        audioFocusMode = mode,
        allowPlayWithOtherApps = allowMix
    )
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
    mutableState.value = mutableState.value.copy(wiredHeadsetControlEnabled = enabled)
    PlaybackService.updateWiredHeadsetControlEnabled(enabled)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setSwapHeadsetDoubleTripleClickImpl(swapped: Boolean) {
    mutableState.value = mutableState.value.copy(swapHeadsetDoubleTripleClick = swapped)
    PlaybackService.updateSwapHeadsetDoubleTripleClick(swapped)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setHeadsetClickSensitivityImpl(sensitivity: HeadsetClickSensitivity) {
    mutableState.value = mutableState.value.copy(headsetClickSensitivity = sensitivity)
    PlaybackService.updateHeadsetClickSensitivity(sensitivity)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setAutoPlayOnHeadsetConnectImpl(enabled: Boolean) {
    val st = mutableState.value
    mutableState.value = st.copy(autoPlayOnHeadsetConnect = enabled)
    PlaybackService.updateHeadsetAutoPlayConfig(
        enabled = enabled,
        wiredEnabled = st.autoPlayOnWiredConnect,
        bluetoothEnabled = st.autoPlayOnBluetoothConnect
    )
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setAutoPlayOnWiredConnectImpl(enabled: Boolean) {
    val st = mutableState.value
    mutableState.value = st.copy(autoPlayOnWiredConnect = enabled)
    PlaybackService.updateHeadsetAutoPlayConfig(
        enabled = st.autoPlayOnHeadsetConnect,
        wiredEnabled = enabled,
        bluetoothEnabled = st.autoPlayOnBluetoothConnect
    )
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setAutoPlayOnBluetoothConnectImpl(enabled: Boolean) {
    val st = mutableState.value
    mutableState.value = st.copy(autoPlayOnBluetoothConnect = enabled)
    PlaybackService.updateHeadsetAutoPlayConfig(
        enabled = st.autoPlayOnHeadsetConnect,
        wiredEnabled = st.autoPlayOnWiredConnect,
        bluetoothEnabled = enabled
    )
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setBluetoothLyricOffsetEnabledImpl(enabled: Boolean) {
    mutableState.value = mutableState.value.copy(bluetoothLyricOffsetEnabled = enabled)
    syncEffectiveLyricOffsetToBridge()
    val curPos = currentSmoothPositionMs()
    updateLyricIndex(curPos)
    SystemLyricBridge.onEffectiveLyricOffsetUpdated(curPos)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setBluetoothLyricOffsetMsImpl(offsetMs: Long) {
    val clamped = offsetMs.coerceIn(BLUETOOTH_LYRIC_OFFSET_MIN_MS, BLUETOOTH_LYRIC_OFFSET_MAX_MS)
    mutableState.value = mutableState.value.copy(bluetoothLyricOffsetMs = clamped)
    syncEffectiveLyricOffsetToBridge()
    val curPos = currentSmoothPositionMs()
    updateLyricIndex(curPos)
    SystemLyricBridge.onEffectiveLyricOffsetUpdated(curPos)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setKeepPlayingOnTaskRemovedImpl(enabled: Boolean) {
    mutableState.value = mutableState.value.copy(keepPlayingOnTaskRemoved = enabled)
    PlaybackService.updateKeepPlayingOnTaskRemoved(enabled)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setAutoPlayOnStartupImpl(enabled: Boolean) {
    mutableState.value = mutableState.value.copy(autoPlayOnStartup = enabled)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setPlaybackSpeedImpl(speed: Float) {
    val clampedSpeed = ((speed * 20).toInt() / 20f).coerceIn(0.5f, 2.0f)
    val current = mutableState.value
    val newPitch = if (current.linkPitchToSpeed) clampedSpeed else current.playbackPitch
    mutableState.update {
        it.copy(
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
    val clampedPitch = ((pitch * 20).toInt() / 20f).coerceIn(0.5f, 2.0f)
    val current = mutableState.value
    mutableState.update {
        it.copy(
            playbackPitch = clampedPitch,
            linkPitchToSpeed = false
        )
    }
    activePlayer?.playbackParameters = PlaybackParameters(current.playbackSpeed, clampedPitch)
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.setLinkPitchToSpeedImpl(linked: Boolean) {
    val current = mutableState.value
    val newPitch = if (linked) current.playbackSpeed else 1.0f
    mutableState.update {
        it.copy(
            linkPitchToSpeed = linked,
            playbackPitch = newPitch
        )
    }
    activePlayer?.playbackParameters = PlaybackParameters(current.playbackSpeed, newPitch)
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
    mutableState.value = mutableState.value.copy(sleepStopAfterCurrentSong = enabled)
    prefs.edit().putBoolean("sleep_stop_after_song_pref", enabled).apply()
    if (playerOverride == null) {
        PlaybackService.updateSleepStopAfterCurrentSongPref(enabled)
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

internal fun MusicPlayerViewModel.setSleepTimerImpl(minutes: Int, stopAfterCurrentSong: Boolean = mutableState.value.sleepStopAfterCurrentSong) {
    sleepTimerJob?.cancel()
    activePlayer?.volume = 1f

    prefs.edit().putBoolean("sleep_stop_after_song_pref", stopAfterCurrentSong).apply()

    if (minutes <= 0 && !stopAfterCurrentSong) {
        if (playerOverride == null) {
            PlaybackService.cancelServiceSleepTimer()
        }
        mutableState.value = mutableState.value.copy(
            sleepTimerRemainingSec = 0L,
            sleepPendingStopAtTrackEnd = false
        )
        prefetchNextSong(mutableState.value.playlistQueue, mutableState.value.currentIndex)
        return
    }

    if (minutes <= 0 && stopAfterCurrentSong) {
        trimPrefetchedMediaItems()
        if (playerOverride == null) {
            PlaybackService.startServiceSleepTimer(0, stopAfterCurrentSong = true)
        }
        mutableState.value = mutableState.value.copy(
            sleepTimerRemainingSec = 0L,
            sleepStopAfterCurrentSong = true,
            sleepPendingStopAtTrackEnd = true
        )
        return
    }

    val totalSec = minutes * 60L
    mutableState.value = mutableState.value.copy(
        sleepTimerRemainingSec = totalSec,
        sleepStopAfterCurrentSong = stopAfterCurrentSong,
        sleepPendingStopAtTrackEnd = stopAfterCurrentSong
    )

    // 生产环境委托 PlaybackService 持有后台定时关闭，Activity 被划掉或销毁后依然精准停播
    if (playerOverride == null) {
        PlaybackService.startServiceSleepTimer(minutes, stopAfterCurrentSong)
        return
    }

    sleepTimerJob = viewModelScope.launch {
        var remaining = totalSec
        while (remaining > 0L) {
            delay(1_000L)
            remaining -= 1L
            mutableState.value = mutableState.value.copy(sleepTimerRemainingSec = remaining)

            if (!mutableState.value.sleepStopAfterCurrentSong && remaining in 1L..5L) {
                activePlayer?.volume = (remaining / 5f).coerceIn(0.1f, 1f)
            }
        }

        if (!mutableState.value.sleepStopAfterCurrentSong) {
            activePlayer?.pause()
            activePlayer?.volume = 1f
            mutableState.value = mutableState.value.copy(
                sleepTimerRemainingSec = 0L,
                sleepPendingStopAtTrackEnd = false
            )
        } else {
            trimPrefetchedMediaItems()
            mutableState.value = mutableState.value.copy(
                sleepTimerRemainingSec = 0L,
                sleepPendingStopAtTrackEnd = true
            )
        }
    }
}

internal fun MusicPlayerViewModel.cancelSleepTimerImpl() {
    sleepTimerJob?.cancel()
    if (playerOverride == null) {
        PlaybackService.cancelServiceSleepTimer()
    }
    activePlayer?.volume = 1f
    mutableState.value = mutableState.value.copy(
        sleepTimerRemainingSec = 0L,
        sleepPendingStopAtTrackEnd = false
    )
    prefetchNextSong(mutableState.value.playlistQueue, mutableState.value.currentIndex)
}

internal fun MusicPlayerViewModel.toggleClimaxModeImpl() {
    setClimaxMode(!mutableState.value.climaxModeEnabled)
}

internal fun MusicPlayerViewModel.setClimaxModeImpl(enabled: Boolean) {
    val current = mutableState.value
    mutableState.value = current.copy(
        climaxModeEnabled = enabled,
        climaxUnlockedForCurrentSong = false
    )
    persistPlaybackStateAsync()

    val song = current.currentSong ?: return
    val player = activePlayer ?: return
    if (enabled) {
        val climaxStart = song.effectiveClimaxStartMs
        val climaxEnd = song.effectiveClimaxEndMs
        val curPos = currentSmoothPositionMs()
        if (curPos < climaxStart || curPos >= climaxEnd) {
            player.seekTo(climaxStart)
            triggerClimaxSmoothFadeIn()
            updatePositionSnapshot(positionMs = climaxStart)
            mutableState.value = mutableState.value.copy(currentPositionMs = climaxStart)
        }
    } else {
        climaxFadeInJob?.cancel()
        player.volume = 1f
    }
}

internal fun MusicPlayerViewModel.unlockFullTrackForCurrentSongImpl() {
    climaxFadeInJob?.cancel()
    activePlayer?.volume = 1f
    mutableState.value = mutableState.value.copy(
        climaxUnlockedForCurrentSong = true
    )
}

internal fun MusicPlayerViewModel.toggleAccompanyModeImpl() {
    val nextAccompany = !mutableState.value.accompanyModeEnabled
    mutableState.value = mutableState.value.copy(accompanyModeEnabled = nextAccompany)
    val currentSong = mutableState.value.currentSong ?: return
    val currentPosition = currentSmoothPositionMs().takeIf { it > 0L } ?: mutableState.value.currentPositionMs
    val updatedSong = currentSong.copy(playUrl = "")
    playSong(updatedSong, mutableState.value.playlistQueue, seekToPositionMs = currentPosition, preserveListenSession = true)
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
    val currentTarget = mutableState.value.commentTargetSong ?: mutableState.value.currentSong
    val isSameTarget = currentTarget != null && (currentTarget.id == song.id || (song.hash.isNotBlank() && currentTarget.hash == song.hash))
    mutableState.value = mutableState.value.copy(
        commentTargetSong = if (song.id == mutableState.value.currentSong?.id) null else song,
        comments = if (isSameTarget) mutableState.value.comments else emptyList(),
        commentCount = if (isSameTarget) mutableState.value.commentCount else 0,
        commentsPage = 1,
        commentsHasMore = true
    )
    loadComments(isRefresh = true)
}

internal fun MusicPlayerViewModel.closeCommentsForTargetSongImpl() {
    if (mutableState.value.commentTargetSong != null) {
        commentsJob?.cancel()
        mutableState.value = mutableState.value.copy(
            commentTargetSong = null,
            comments = emptyList(),
            commentCount = 0,
            commentsPage = 1,
            commentsHasMore = true
        )
        if (mutableState.value.currentSong != null) {
            loadComments(isRefresh = true)
        }
    }
}

internal fun MusicPlayerViewModel.setCommentTypeImpl(type: String) {
    if (mutableState.value.commentType == type) return
    mutableState.value = mutableState.value.copy(
        commentType = type,
        commentsPage = 1,
        comments = emptyList(),
        commentsHasMore = true
    )
    loadComments(isRefresh = true)
}

internal fun MusicPlayerViewModel.loadCommentsImpl(isRefresh: Boolean = false) {
    val song = mutableState.value.commentTargetSong ?: mutableState.value.currentSong ?: return
    if (song.isLocalSong) {
        mutableState.value = mutableState.value.copy(
            comments = emptyList(),
            commentsLoading = false,
            commentsHasMore = false,
            commentCount = 0
        )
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
        mutableState.value = mutableState.value.copy(
            commentsLoading = true,
            commentsPage = if (isRefresh) 1 else mutableState.value.commentsPage
        )
        runCatching {
            val list = VipManager.music.songComments(song, type = type, page = page, pageSize = 30)
            val activeSong = mutableState.value.commentTargetSong ?: mutableState.value.currentSong
            if (activeSong == null || (activeSong.id != targetSongId && activeSong.hash != targetSongHash)) {
                return@launch
            }
            val current = if (isRefresh) emptyList<SongComment>() else mutableState.value.comments
            val merged: List<SongComment> = (current + list).distinctBy { it.id }
            val serverCount = VipManager.music.lastSongCommentCount
            val prevCount = if (isRefresh) 0 else mutableState.value.commentCount
            val count = when {
                serverCount > 0 -> maxOf(serverCount, merged.size)
                merged.isNotEmpty() -> maxOf(prevCount, merged.size)
                else -> prevCount
            }
            val addedNewItems = isRefresh || merged.size > current.size
            mutableState.value = mutableState.value.copy(
                comments = merged,
                commentsLoading = false,
                commentsPage = page,
                commentsHasMore = list.size >= 8 && addedNewItems,
                commentCount = count
            )
        }.onFailure { e ->
            if (e is kotlinx.coroutines.CancellationException) throw e
            mutableState.value = mutableState.value.copy(commentsLoading = false)
        }
    }
}

internal fun MusicPlayerViewModel.loadCommentRepliesImpl(commentId: String) {
    val song = mutableState.value.commentTargetSong ?: mutableState.value.currentSong ?: return
    if (commentId.isBlank()) return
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

internal fun MusicPlayerViewModel.syncCommentReplyCountImpl(commentId: String, actualCount: Int, latestReplies: List<SongComment>? = null) {
    if (commentId.isBlank() || actualCount < 0) return
    val updatedList = mutableState.value.comments.map { cmt ->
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
    mutableState.value = mutableState.value.copy(comments = updatedList)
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

    viewModelScope.launch {
        runCatching {
            val newComment = VipManager.music.postSongComment(
                song = song,
                content = content.trim(),
                replyToCommentId = replyToCommentId,
                replyToUserName = replyToUserName
            )
            val currentList = mutableState.value.comments.toMutableList()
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
            mutableState.value = mutableState.value.copy(
                comments = currentList,
                commentCount = mutableState.value.commentCount + 1
            )
            onComplete(true, if (replyToCommentId != null) "回复已发布" else "评论已发布")
        }.onFailure { err ->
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
            val activeCommentSongId = (mutableState.value.commentTargetSong ?: mutableState.value.currentSong)?.id
            if (activeCommentSongId == song.id) {
                var removedCount = 0
                val updated = mutableState.value.comments.mapNotNull { root ->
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
                mutableState.value = mutableState.value.copy(
                    comments = updated,
                    commentCount = (mutableState.value.commentCount - removedCount.coerceAtLeast(1)).coerceAtLeast(0)
                )
            }
            onComplete(true, "评论已删除")
        }.onFailure { err ->
            onComplete(false, err.message ?: "删除评论失败，请稍后重试")
        }
    }
}

internal fun MusicPlayerViewModel.likeCommentImpl(commentId: String) {
    var targetNewLikeState: Boolean? = null
    val currentList = mutableState.value.comments.map { comment ->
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
    mutableState.value = mutableState.value.copy(comments = currentList)
    val song = mutableState.value.commentTargetSong ?: mutableState.value.currentSong
    val liked = targetNewLikeState
    if (song != null && liked != null) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { VipManager.music.likeSongComment(song, commentId, liked) }
        }
    }
}
