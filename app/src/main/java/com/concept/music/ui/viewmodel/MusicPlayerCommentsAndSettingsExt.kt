package com.concept.music.ui.viewmodel

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.media3.common.PlaybackParameters
import com.concept.music.data.kugou.deleteComment
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.CommentTargetType
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongComment
import com.concept.music.data.vip.VipManager
import com.concept.music.service.PlaybackCoordinator
import com.concept.music.service.AudioFocusMode
import com.concept.music.service.HeadsetClickSensitivity
import com.concept.music.service.PlaybackService
import com.concept.music.service.SystemLyricBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
    val appCtx = runCatching { getApplication<Application>() }.getOrNull()
    return PlaybackCoordinator.resolveStartupNetworkAwareQuality(
        context = appCtx,
        preferred = preferred,
        wifiOnlyLossless = mutableState.value.wifiOnlyLossless
    )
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
        com.concept.music.service.AppPermissionType.NOTIFICATION_MEDIA -> {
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

internal fun MusicPlayerViewModel.setAutoPlayOnStartupImpl(enabled: Boolean) {
    mutableState.value = mutableState.value.copy(autoPlayOnStartup = enabled)
    persistPlaybackStateAsync()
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

    // 生产环境委托 PlaybackService 持有后台定时关闭，息屏或退至后台后依然精准停播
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
    mutableState.update { it.copy(accompanyModeEnabled = nextAccompany) }
    val st = mutableState.value
    val currentSong = st.currentSong ?: return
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
        mutableState.value.currentSong?.let { curSong ->
            refreshCurrentSongCommentCountImpl(curSong)
        }
    }
}

/**
 * 切歌时仅以单次轻量 GET (/mcomment/v1/cmt_count) 异步查询评论总数角标，
 * 避免后台预拉 30 条主评论与多路楼中楼回复（50~125 次 HTTP 请求）抢占切歌起播与歌词带宽；
 * 完整评论列表按需在用户真正点击打开评论页时加载。
 */
internal fun MusicPlayerViewModel.refreshCurrentSongCommentCountImpl(
    song: Song?,
    delayMs: Long = 260L
) {
    val target = song ?: return
    if (target.isLocalSong) {
        mutableState.update { cur ->
            if (cur.commentTargetSong == null && cur.currentSong?.id == target.id && cur.commentCount != 0) {
                cur.copy(commentCount = 0)
            } else cur
        }
        return
    }
    val targetId = target.id
    val targetHash = target.hash
    commentsJob?.cancel()
    commentsJob = viewModelScope.launch(Dispatchers.IO) {
        if (delayMs > 0L) delay(delayMs)
        val activeBefore = mutableState.value
        if (activeBefore.commentTargetSong != null) return@launch
        val activeSongBefore = activeBefore.currentSong
        if (activeSongBefore == null || (activeSongBefore.id != targetId && activeSongBefore.hash != targetHash)) {
            return@launch
        }
        val count = runCatching { VipManager.music.fetchSongCommentCount(target) }.getOrDefault(0)
        if (count > 0) {
            mutableState.update { cur ->
                val curActive = cur.currentSong
                if (cur.commentTargetSong != null ||
                    curActive == null ||
                    (curActive.id != targetId && curActive.hash != targetHash)
                ) {
                    cur
                } else if (cur.commentCount == maxOf(cur.commentCount, count)) {
                    cur
                } else {
                    cur.copy(commentCount = maxOf(cur.commentCount, count))
                }
            }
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
        mutableState.update {
            it.copy(
                commentsLoading = true,
                commentsPage = if (isRefresh) 1 else it.commentsPage
            )
        }
        runCatching {
            val list = VipManager.music.songComments(song, type = type, page = page, pageSize = 30)
            val activeSong = mutableState.value.commentTargetSong ?: mutableState.value.currentSong
            if (activeSong == null || (activeSong.id != targetSongId && activeSong.hash != targetSongHash)) {
                return@launch
            }
            val serverCount = VipManager.music.lastSongCommentCount
            mutableState.update { cur ->
                val activeNow = cur.commentTargetSong ?: cur.currentSong
                if (activeNow == null || (activeNow.id != targetSongId && activeNow.hash != targetSongHash)) {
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
        }.onFailure { e ->
            if (e is kotlinx.coroutines.CancellationException) throw e
            mutableState.update { it.copy(commentsLoading = false) }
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

    viewModelScope.launch {
        runCatching {
            val newComment = VipManager.music.postSongComment(
                song = song,
                content = content.trim(),
                replyToCommentId = replyToCommentId,
                replyToUserName = replyToUserName
            )
            mutableState.update { cur ->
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
