package com.concept.music.ui.viewmodel

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import com.concept.music.data.kugou.KugouCsccReporter
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.Song
import com.concept.music.data.vip.ListeningGradeManager
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AudioCacheManager
import com.concept.music.service.ConceptMusicWidgetUpdater
import com.concept.music.service.ListenStatsCoordinator
import com.concept.music.service.PlaybackCoordinator
import com.concept.music.service.AudioFocusMode
import com.concept.music.service.HeadsetClickSensitivity
import com.concept.music.service.PlaybackService
import com.concept.music.service.SystemLyricBridge
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


internal fun MusicPlayerViewModel.restorePersistedPlaybackState() {
    val savedCover = runCatching {
        val raw = prefs.getString("cover_style", CoverStyle.VINYL.name) ?: CoverStyle.VINYL.name
        CoverStyle.valueOf(raw)
    }.getOrDefault(CoverStyle.VINYL)
    val defaultLandscapeCover = normalizeLandscapeCoverStyle(savedCover)
    val savedLandscapeCover = runCatching {
        val rawLand = prefs.getString("landscape_cover_style", null)
        if (rawLand.isNullOrBlank()) defaultLandscapeCover else normalizeLandscapeCoverStyle(CoverStyle.valueOf(rawLand))
    }.getOrDefault(defaultLandscapeCover)
    val savedBgStyle = runCatching {
        val rawBg = prefs.getString("player_bg_style", PlayerBackgroundStyle.COVER_BLUR.name)
            ?: PlayerBackgroundStyle.COVER_BLUR.name
        PlayerBackgroundStyle.valueOf(rawBg)
    }.getOrDefault(PlayerBackgroundStyle.COVER_BLUR)
    val savedLandscapeImmersiveBgStyle = runCatching {
        val rawLandBg = prefs.getString("landscape_immersive_bg_style", null)
        if (rawLandBg.isNullOrBlank()) null else PlayerBackgroundStyle.valueOf(rawLandBg)
    }.getOrNull()
    val savedDynamicAccent = prefs.getBoolean("dynamic_cover_accent_enabled", true)
    SystemLyricBridge.setDynamicCoverAccentEnabled(savedDynamicAccent)
    val savedTransScale = prefs.getFloat("lyric_translation_scale", 0.84f).takeIf { it.isFinite() }?.coerceIn(0.65f, 0.95f) ?: 0.84f
    val savedSpeed = prefs.getFloat("playback_speed", 1.0f).takeIf { it.isFinite() }?.coerceIn(0.5f, 2.0f) ?: 1.0f
    val savedPitch = prefs.getFloat("playback_pitch", 1.0f).takeIf { it.isFinite() }?.coerceIn(0.5f, 2.0f) ?: 1.0f
    val savedLinkPitch = prefs.getBoolean("link_pitch_to_speed", false)
    SystemLyricBridge.playbackSpeedSnapshot = savedSpeed
    val savedSmoothFade = prefs.getBoolean("smooth_play_pause_fade", true)
    val savedPlayMode = runCatching {
        PlayMode.valueOf(prefs.getString("play_mode", PlayMode.REPEAT_ALL.name) ?: PlayMode.REPEAT_ALL.name)
    }.getOrDefault(PlayMode.REPEAT_ALL)
    val savedQuality = runCatching {
        AudioQuality.valueOf(prefs.getString("preferred_quality_v2", AudioQuality.HIGH.name) ?: AudioQuality.HIGH.name)
    }.getOrDefault(AudioQuality.HIGH)
    val savedShowTrans = prefs.getBoolean("show_translation_v3", false)
    val savedShowPhonetic = prefs.getBoolean("show_phonetic_v3", false)
    val savedFontSize = prefs.getFloat("lyric_font_size_v3", 24f).takeIf { it.isFinite() }?.coerceIn(18f, 34f) ?: 24f
    val savedMotionPerm = com.concept.music.service.AppPermissionManager.isPermissionEnabled(
        com.concept.music.service.AppPermissionType.MOTION_ORIENTATION
    )
    val savedAudioHardwarePerm = com.concept.music.service.AppPermissionManager.isPermissionEnabled(
        com.concept.music.service.AppPermissionType.AUDIO_HARDWARE
    )
    val savedAlign = runCatching {
        LyricAlignment.valueOf(prefs.getString("lyric_alignment_v2", LyricAlignment.LEFT.name) ?: LyricAlignment.LEFT.name)
    }.getOrDefault(LyricAlignment.LEFT)
    val savedWordByWord = prefs.getBoolean("lyric_word_by_word", true)
    val savedBlurEnabled = prefs.getBoolean("lyric_blur_enabled", true)
    val savedBlurIntensity = prefs.getFloat("lyric_blur_intensity", 1.0f).takeIf { it.isFinite() }?.coerceIn(0.3f, 2.0f) ?: 1.0f
    val savedLineSpacing = prefs.getFloat("lyric_line_spacing", 14f).takeIf { it.isFinite() }?.coerceIn(6f, 26f) ?: 14f
    val savedLyricOffset = prefs.getLong("lyric_offset_ms", 0L)
        .coerceIn(MANUAL_LYRIC_OFFSET_MIN_MS, MANUAL_LYRIC_OFFSET_MAX_MS)
    val rawHighlightTheme = prefs.getString("lyric_highlight_theme", null)
    val savedHighlightTheme = if (rawHighlightTheme.isNullOrBlank()) {
        LyricHighlightTheme.DYNAMIC_COVER
    } else {
        runCatching { LyricHighlightTheme.valueOf(rawHighlightTheme) }
            .getOrDefault(LyricHighlightTheme.DYNAMIC_COVER)
    }
    val savedBgDim = prefs.getFloat("lyric_bg_dim", 0.72f).takeIf { it.isFinite() }?.coerceIn(0.35f, 0.92f) ?: 0.72f
    val savedKeepScreenOn = prefs.getBoolean("lyric_keep_screen_on", true)

    val savedSleepStopAfterSong = prefs.getBoolean("sleep_stop_after_song_pref", false)
    val savedSleepExitAppOnFinish = prefs.getBoolean("sleep_exit_app_on_finish_pref", false)

    val savedClimaxMode = prefs.getBoolean("climax_mode_enabled", false)
    val savedCrossfade = prefs.getInt(
        "crossfade_seconds",
        com.concept.music.service.CrossfadePolicy.DEFAULT_CROSSFADE_SECONDS
    ).coerceIn(
        com.concept.music.service.CrossfadePolicy.MIN_CROSSFADE_SECONDS,
        com.concept.music.service.CrossfadePolicy.MAX_CROSSFADE_SECONDS
    )
    val savedManualSkipCrossfade = prefs.getBoolean("manual_skip_crossfade_enabled", false)
    com.concept.music.service.PlaybackService.updateCrossfadeSettings(
        crossfadeSeconds = savedCrossfade,
        manualSkipCrossfadeEnabled = savedManualSkipCrossfade,
        climaxModeEnabled = savedClimaxMode
    )
    val savedVolNorm = prefs.getBoolean("volume_normalization", true)
    com.concept.music.service.AudioEffectManager.setVolumeNormalizationEnabled(savedVolNorm)
    val savedWifiOnly = prefs.getBoolean("wifi_only_lossless", false)
    val savedPauseHeadset = prefs.getBoolean("pause_on_headset_disconnect", true)
    val savedAllowPlayWithOthers = prefs.getBoolean("allow_play_with_other_apps", false)
    val rawFocusMode = prefs.getString("audio_focus_mode", null)
    val savedAudioFocusMode = if (rawFocusMode != null) {
        runCatching { AudioFocusMode.valueOf(rawFocusMode) }.getOrDefault(
            if (savedAllowPlayWithOthers) AudioFocusMode.MIX else AudioFocusMode.EXCLUSIVE
        )
    } else {
        if (savedAllowPlayWithOthers) AudioFocusMode.MIX else AudioFocusMode.EXCLUSIVE
    }
    val effectiveAllowMix = savedAudioFocusMode != AudioFocusMode.EXCLUSIVE
    persistedAudioFocusMode = savedAudioFocusMode
    val savedWiredHeadsetControl = prefs.getBoolean("wired_headset_control_enabled", true)
    val savedSwapHeadsetButtons = prefs.getBoolean("swap_headset_double_triple_click", false)
    val savedSensitivity = runCatching {
        HeadsetClickSensitivity.valueOf(
            prefs.getString("headset_click_sensitivity", HeadsetClickSensitivity.STANDARD.name)
                ?: HeadsetClickSensitivity.STANDARD.name
        )
    }.getOrDefault(HeadsetClickSensitivity.STANDARD)
    val savedAutoPlayHeadset = prefs.getBoolean("auto_play_on_headset_connect", false)
    val savedAutoPlayWired = prefs.getBoolean("auto_play_on_wired_connect", true)
    val savedAutoPlayBt = prefs.getBoolean("auto_play_on_bluetooth_connect", true)
    val savedBtLyricOffsetEnabled = prefs.getBoolean("bluetooth_lyric_offset_enabled", false)
    val savedBtLyricOffsetMs = prefs.getLong("bluetooth_lyric_offset_ms", -200L)
        .coerceIn(BLUETOOTH_LYRIC_OFFSET_MIN_MS, BLUETOOTH_LYRIC_OFFSET_MAX_MS)

    PlaybackService.updateAudioFocusMode(savedAudioFocusMode)
    PlaybackService.updateWiredHeadsetControlEnabled(savedWiredHeadsetControl)
    PlaybackService.updateSwapHeadsetDoubleTripleClick(savedSwapHeadsetButtons)
    PlaybackService.updateHeadsetClickSensitivity(savedSensitivity)
    PlaybackService.updateHeadsetAutoPlayConfig(
        enabled = savedAutoPlayHeadset,
        wiredEnabled = savedAutoPlayWired,
        bluetoothEnabled = savedAutoPlayBt
    )
    val savedAutoPlay = prefs.getBoolean("auto_play_on_startup", com.concept.music.BuildConfig.IS_CAR_FLAVOR)
    val savedPersonalFmAutoAppend = prefs.getBoolean("personal_fm_auto_append_enabled", true)

    val userScopeKey = currentUser ?: "guest"
    val savedActiveQueueId = prefs.getString("saved_active_queue_id", "").orEmpty()
    val rawSavedSourceKey = prefs.getString("saved_queue_source_key_$userScopeKey", "").orEmpty().trim()
    val rawSavedIsPersonalFm = prefs.getBoolean("saved_is_personal_fm_$userScopeKey", false)
    val savedIsPersonalFm = rawSavedIsPersonalFm || rawSavedSourceKey == "personal_fm"
    val savedQueueSourceKey = rawSavedSourceKey.ifBlank { if (savedIsPersonalFm) "personal_fm" else "" }

    // 1. 主线程立即应用轻量级标量配置（0 JSON 反序列化开销，确保首帧立即完成渲染）
    updatePositionSnapshot(
        positionMs = 0L,
        durationMs = 0L,
        bufferedPositionMs = 0L,
        isPlaying = false
    )
    mutableState.update { cur ->
        cur.copy(
            coverStyle = savedCover,
            landscapeCoverStyle = savedLandscapeCover,
            playerBackgroundStyle = savedBgStyle,
            landscapeImmersiveBackgroundStyle = savedLandscapeImmersiveBgStyle,
            dynamicCoverAccentEnabled = savedDynamicAccent,
            lyricTranslationScale = savedTransScale,
            smoothPlayPauseFade = savedSmoothFade,
            playbackSpeed = savedSpeed,
            playbackPitch = savedPitch,
            linkPitchToSpeed = savedLinkPitch,
            playMode = savedPlayMode,
            preferredQuality = savedQuality,
            currentQualityLabel = savedQuality.label,
            showTranslation = savedShowTrans,
            showPhonetic = savedShowPhonetic,
            lyricFontSize = savedFontSize,
            motionOrientationPermissionEnabled = savedMotionPerm,
            audioHardwarePermissionEnabled = savedAudioHardwarePerm,
            lyricAlignment = savedAlign,
            lyricWordByWord = savedWordByWord,
            lyricBlurEnabled = savedBlurEnabled,
            lyricBlurIntensity = savedBlurIntensity,
            lyricLineSpacing = savedLineSpacing,
            lyricOffsetMs = savedLyricOffset,
            lyricHighlightTheme = savedHighlightTheme,
            lyricBackgroundDim = savedBgDim,
            lyricKeepScreenOn = savedKeepScreenOn,
            sleepStopAfterCurrentSong = savedSleepStopAfterSong,
            sleepExitAppOnFinish = savedSleepExitAppOnFinish,
            climaxModeEnabled = savedClimaxMode,
            crossfadeSeconds = savedCrossfade,
            manualSkipCrossfadeEnabled = savedManualSkipCrossfade,
            volumeNormalization = savedVolNorm,
            wifiOnlyLossless = savedWifiOnly,
            pauseOnHeadsetDisconnect = savedPauseHeadset,
            allowPlayWithOtherApps = effectiveAllowMix,
            audioFocusMode = savedAudioFocusMode,
            wiredHeadsetControlEnabled = savedWiredHeadsetControl,
            swapHeadsetDoubleTripleClick = savedSwapHeadsetButtons,
            headsetClickSensitivity = savedSensitivity,
            autoPlayOnHeadsetConnect = savedAutoPlayHeadset,
            autoPlayOnWiredConnect = savedAutoPlayWired,
            autoPlayOnBluetoothConnect = savedAutoPlayBt,
            bluetoothLyricOffsetEnabled = savedBtLyricOffsetEnabled,
            bluetoothLyricOffsetMs = savedBtLyricOffsetMs,
            isBluetoothAudioConnected = PlaybackService.isBluetoothAudioOutputConnected,
            autoPlayOnStartup = savedAutoPlay,
            personalFmAutoAppendEnabled = savedPersonalFmAutoAppend,
            activeQueueId = savedActiveQueueId,
            activeQueueSourceKey = savedQueueSourceKey,
            isPersonalFmQueue = savedIsPersonalFm
        )
    }
    SystemLyricBridge.syncFromAppSettings(
        highlightTheme = savedHighlightTheme,
        inAppLyricFontSize = savedFontSize,
        showTranslation = savedShowTrans,
        playMode = savedPlayMode
    )
    syncEffectiveLyricOffsetToBridge()

    // 2. 冷启动续播快路径：主线程仅读 <1KB 单曲快照，不触碰文件系统 stat/mkdirs；
    //    大体积队列与 5 组历史队列的磁盘存在性探测与 JSON 反序列化 100% 移入后台 Dispatchers.IO
    val appCtx = runCatching { getApplication<Application>().applicationContext }.getOrNull()
    val fastSongJson = prefs.getString("saved_current_song_json_$userScopeKey", null)
    val hasFastSongJson = !fastSongJson.isNullOrBlank() && fastSongJson.trimStart().startsWith("{")

    val restoreTargetUser = currentUser
    val rawSavedIndex = prefs.getInt("saved_current_index_$userScopeKey", prefs.getInt("saved_current_index", 0))
    val savedPosMs = prefs.getLong("saved_position_ms_$userScopeKey", prefs.getLong("saved_position_ms", 0L)).coerceAtLeast(0L)

    fun sanitizePersistedSong(rawSong: Song): Song =
        PlaybackCoordinator.sanitizePersistedStartupSong(rawSong, alreadySanitized = true)

    var fastAppliedSongId: String? = null
    if (savedAutoPlay && hasFastSongJson && fastSongJson != null) {
        // 使用零反射流式直读解析单曲快照，免去主线程初始化 GsonBuilder 反射引擎开销
        val fastSong = runCatching {
            com.concept.music.data.kugou.FastModelTypeAdapters.parseSongJson(fastSongJson)
                ?.let { sanitizePersistedSong(it) }
        }.getOrNull()
        if (fastSong != null && fastSong.id.isNotBlank()) {
            fastAppliedSongId = fastSong.id
            val effectiveFastQuality = fastSong.actualPlayQuality?.takeIf { it in fastSong.effectiveQualities }
                ?: if (savedQuality in fastSong.effectiveQualities) savedQuality else fastSong.highestQuality
            val optimisticStartupActive = playerOverride == null
            if (optimisticStartupActive) {
                isPendingStartupAutoPlay = true
            }
            updatePositionSnapshot(
                positionMs = savedPosMs,
                durationMs = fastSong.durationMs,
                bufferedPositionMs = 0L,
                isPlaying = optimisticStartupActive
            )
            mutableState.update { cur ->
                if (cur.currentSong != null) cur
                else cur.copy(
                    loading = optimisticStartupActive,
                    isPlaying = optimisticStartupActive,
                    currentQualityLabel = if (fastSong.isLocalSong) {
                        formatLocalQualityCapsule(fastSong)
                    } else {
                        effectiveFastQuality.label
                    },
                    playlistQueue = listOf(fastSong),
                    currentIndex = 0,
                    activeQueueSourceKey = savedQueueSourceKey,
                    isPersonalFmQueue = savedIsPersonalFm,
                    currentSong = fastSong,
                    currentPositionMs = savedPosMs,
                    durationMs = fastSong.durationMs,
                    songDetail = VipManager.music.songDetail(fastSong)
                )
            }
            scheduleStartupAutoPlayIfEligible()
        }
    }

    suspend fun loadAndMergeRecentQueuesDeferred(targetUser: String?) {
        // 延后读取 ~1MB 的 5 组历史队列 JSON（若用户提前打开队列抽屉/播放页，经由 recentQueuesWakeSignal 立即 0ms 唤醒）
        kotlinx.coroutines.withTimeoutOrNull(2_400L) { recentQueuesWakeSignal.await() }
        if (currentUser != targetUser) return
        val recentQueuesJson = PlaybackCoordinator.readPersistedRecentQueuesJson(appCtx, prefs, targetUser)
        val hasRecentJson = !recentQueuesJson.isNullOrBlank() && recentQueuesJson.trimStart().startsWith("[") && recentQueuesJson.trim() != "[]"
        val restoredRecentQueues: List<SavedPlayQueue> = if (hasRecentJson) {
            runCatching {
                val type = object : TypeToken<List<SavedPlayQueue>>() {}.type
                gson.fromJson<List<SavedPlayQueue>>(recentQueuesJson, type) ?: emptyList()
            }.getOrDefault(emptyList())
        } else emptyList()
        if (currentUser != targetUser) return
        val curSnapshot = mutableState.value
        val cleanedRecent = restoredRecentQueues.take(5).map { rq ->
            val needsSongSanitize = rq.songs.any { it.isHiRes && !it.isCloudSong && !it.isLocalSong }
            if (!needsSongSanitize) rq else rq.copy(songs = rq.songs.map { sanitizePersistedSong(it) })
        }
        val (syncedRecent, activeQueueId) = syncActiveQueueInRecent(
            queue = curSnapshot.playlistQueue,
            currentIndex = curSnapshot.currentIndex,
            currentActiveId = savedActiveQueueId,
            existingRecent = cleanedRecent,
            isPersonalFm = curSnapshot.isPersonalFmQueue,
            sourceKey = curSnapshot.activeQueueSourceKey
        )
        mutableState.update { cur ->
            cur.copy(recentQueues = syncedRecent, activeQueueId = activeQueueId)
        }
    }

    viewModelScope.launch(Dispatchers.IO) {
        if (!hasFastSongJson && !PlaybackCoordinator.hasPersistedQueueOrRecent(appCtx, prefs, restoreTargetUser)) {
            return@launch
        }
        val queueJson = PlaybackCoordinator.readPersistedQueueJson(appCtx, prefs, restoreTargetUser)
        val hasQueueJson = !queueJson.isNullOrBlank() && queueJson.trimStart().startsWith("[") && queueJson.trim() != "[]"
        val restoredQueue: List<Song> = if (hasQueueJson) {
            runCatching {
                val type = object : TypeToken<List<Song>>() {}.type
                gson.fromJson<List<Song>>(queueJson, type) ?: emptyList()
            }.getOrDefault(emptyList())
        } else emptyList()

        val sanitizedQueue = if (restoredQueue.any { it.isHiRes && !it.isCloudSong && !it.isLocalSong }) {
            restoredQueue.map { sanitizePersistedSong(it) }
        } else {
            restoredQueue
        }
        val savedIndex = rawSavedIndex.coerceIn(0, (sanitizedQueue.size - 1).coerceAtLeast(0))
        val restoredSong = sanitizedQueue.getOrNull(savedIndex)

        if (currentUser != restoreTargetUser) return@launch

        if (fastAppliedSongId != null) {
            // 快路径已启动续播：静默补齐完整播放队列与索引，不中断正在进行的解析与播放
            if (sanitizedQueue.isNotEmpty()) {
                val activeSongNow = mutableState.value.currentSong
                if (activeSongNow != null && activeSongNow.id == fastAppliedSongId) {
                    val matchedIdx = sanitizedQueue.indexOfFirst { it.id == fastAppliedSongId }
                        .takeIf { it >= 0 } ?: savedIndex
                    val mergedQueue = sanitizedQueue.mapIndexed { i, item ->
                        if (i == matchedIdx) activeSongNow else item
                    }
                    mergedQueue.forEach { queued -> songsByMediaId[mediaId(queued)] = queued }
                    mutableState.update { cur ->
                        if (cur.currentSong?.id != fastAppliedSongId) cur
                        else cur.copy(
                            playlistQueue = mergedQueue,
                            currentIndex = matchedIdx
                        )
                    }
                    PlaybackCoordinator.syncQueueSnapshot(mergedQueue, matchedIdx, mutableState.value.playMode.name)
                }
            }
            loadAndMergeRecentQueuesDeferred(restoreTargetUser)
            return@launch
        }

        // 若在后台恢复完成前用户已手动点歌或切换账号，则放弃覆盖当前活跃播放态
        if (mutableState.value.currentSong != null || mutableState.value.playlistQueue.isNotEmpty()) {
            return@launch
        }

        val effectiveRestoredQuality = if (restoredSong != null) {
            restoredSong.actualPlayQuality?.takeIf { it in restoredSong.effectiveQualities }
                ?: if (savedQuality in restoredSong.effectiveQualities) savedQuality else restoredSong.highestQuality
        } else savedQuality
        val initialPos = if (restoredSong != null) savedPosMs else 0L
        val initialDur = restoredSong?.durationMs ?: 0L
        val detail = restoredSong?.let { VipManager.music.songDetail(it) }

        if (savedAutoPlay && restoredSong != null) {
            // 升级后首次无单曲快照时：先落定队列与曲目立即触发起播，再延后解析历史队列
            val optimisticStartupActive = playerOverride == null
            if (optimisticStartupActive) {
                isPendingStartupAutoPlay = true
            }
            updatePositionSnapshot(
                positionMs = initialPos,
                durationMs = initialDur,
                bufferedPositionMs = 0L,
                isPlaying = optimisticStartupActive
            )
            mutableState.update { cur ->
                if (cur.currentSong != null || cur.playlistQueue.isNotEmpty()) cur
                else cur.copy(
                    loading = optimisticStartupActive,
                    isPlaying = optimisticStartupActive,
                    currentQualityLabel = if (restoredSong.isLocalSong) {
                        formatLocalQualityCapsule(restoredSong)
                    } else {
                        effectiveRestoredQuality.label
                    },
                    playlistQueue = sanitizedQueue,
                    currentIndex = savedIndex,
                    activeQueueId = savedActiveQueueId,
                    activeQueueSourceKey = savedQueueSourceKey,
                    isPersonalFmQueue = savedIsPersonalFm,
                    currentSong = restoredSong,
                    currentPositionMs = initialPos,
                    durationMs = initialDur,
                    songDetail = detail
                )
            }
            withContext(Dispatchers.Main) {
                scheduleStartupAutoPlayIfEligible()
            }
            loadAndMergeRecentQueuesDeferred(restoreTargetUser)
            return@launch
        }

        // 非自动播放模式：先立刻将当前曲目与当前播放队列发布至迷你条（0 阻塞等待 1MB 历史队列），再延后合并 5 组历史队列
        if (currentUser != restoreTargetUser || mutableState.value.currentSong != null || mutableState.value.playlistQueue.isNotEmpty()) {
            return@launch
        }

        updatePositionSnapshot(
            positionMs = initialPos,
            durationMs = initialDur,
            bufferedPositionMs = 0L,
            isPlaying = false
        )
        mutableState.update { cur ->
            if (cur.currentSong != null || cur.playlistQueue.isNotEmpty()) cur
            else cur.copy(
                currentQualityLabel = if (restoredSong?.isLocalSong == true) {
                    formatLocalQualityCapsule(restoredSong)
                } else {
                    effectiveRestoredQuality.label
                },
                playlistQueue = sanitizedQueue,
                currentIndex = savedIndex,
                activeQueueId = savedActiveQueueId,
                activeQueueSourceKey = savedQueueSourceKey,
                isPersonalFmQueue = savedIsPersonalFm,
                currentSong = restoredSong,
                currentPositionMs = initialPos,
                durationMs = initialDur,
                songDetail = detail
            )
        }

        if (restoredSong != null) {
            // 非自动播放冷启动不再无条件预解析 2 首在线曲目播放链接，避免用户仅浏览/搜索/设置时触发无效网络与射频尾态
            pushWidgetSongSnapshot(
                song = restoredSong,
                queue = sanitizedQueue,
                currentIndex = savedIndex,
                isPlaying = false,
                positionMs = initialPos,
                durationMs = initialDur,
                clearLyrics = false
            )
            // 严禁在 IO 线程直接读写 lyricJob / commentsJob，切回 Main 线程安全调度
            withContext(Dispatchers.Main) {
                if (currentUser == restoreTargetUser && mutableState.value.currentSong?.id == restoredSong.id) {
                    loadLyric(restoredSong)
                    if (!restoredSong.isLocalSong) {
                        // 错峰延后仅以轻量单接口拉取评论总数角标，绝不误调全量 loadComments 触发 7~11 次主评论与楼中楼请求
                        refreshCurrentSongCommentCountImpl(restoredSong, delayMs = 850L)
                    }
                }
            }
        }
        loadAndMergeRecentQueuesDeferred(restoreTargetUser)
    }
}

internal fun MusicPlayerViewModel.persistLastResolvedStartupTrack(
    songId: String,
    url: String,
    resolvedHash: String,
    quality: AudioQuality,
    cacheKey: String,
    isFreePart: Boolean,
    bitrateKbps: Int,
    fileSizeByte: Long,
    climaxStartMs: Long,
    climaxEndMs: Long
) {
    if (songId.isBlank() || url.isBlank() || cacheKey.isBlank()) return
    val userScopeKey = currentUser ?: "guest"
    val nowMs = System.currentTimeMillis()
    PlaybackCoordinator.persistAsync(prefs) {
        putString("saved_last_resolved_song_id_$userScopeKey", songId)
        putString("saved_last_resolved_url_$userScopeKey", url)
        putString("saved_last_resolved_hash_$userScopeKey", resolvedHash)
        putString("saved_last_resolved_quality_$userScopeKey", quality.name)
        putString("saved_last_resolved_cache_key_$userScopeKey", cacheKey)
        putBoolean("saved_last_resolved_free_$userScopeKey", isFreePart)
        putInt("saved_last_resolved_bitrate_$userScopeKey", bitrateKbps)
        putLong("saved_last_resolved_size_$userScopeKey", fileSizeByte)
        putLong("saved_last_resolved_climax_start_$userScopeKey", climaxStartMs)
        putLong("saved_last_resolved_climax_end_$userScopeKey", climaxEndMs)
        putLong("saved_last_resolved_at_ms_$userScopeKey", nowMs)
    }
}

internal fun MusicPlayerViewModel.tryBuildFullyCachedStartupResult(
    song: Song,
    preferredQuality: AudioQuality,
    seekPositionMs: Long = 0L
): com.concept.music.data.kugou.PlaybackResult? {
    if (playerOverride != null || song.isLocalSong) return null
    val userScopeKey = currentUser ?: "guest"
    val savedId = prefs.getString("saved_last_resolved_song_id_$userScopeKey", null) ?: return null
    if (savedId != song.id) return null
    val savedUrl = prefs.getString("saved_last_resolved_url_$userScopeKey", null)
        ?.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
        ?: return null
    val savedCacheKey = prefs.getString("saved_last_resolved_cache_key_$userScopeKey", null)
        ?.takeIf { it.isNotBlank() }
        ?: return null
    val savedQualityName = prefs.getString("saved_last_resolved_quality_$userScopeKey", null) ?: return null
    val savedQuality = runCatching { AudioQuality.valueOf(savedQualityName) }.getOrNull() ?: return null
    if (savedQuality.ordinal < preferredQuality.ordinal && preferredQuality in song.effectiveQualities) {
        return null
    }
    val appCtx = getApplication<Application>()
    val savedSize = prefs.getLong("saved_last_resolved_size_$userScopeKey", song.fileSizeByte)
    val fullyCached = AudioCacheManager.isFullyCached(appCtx, savedCacheKey)
    if (!fullyCached) {
        val resolvedAtMs = prefs.getLong("saved_last_resolved_at_ms_$userScopeKey", 0L)
        val urlStillFresh = resolvedAtMs > 0L &&
            (System.currentTimeMillis() - resolvedAtMs) in 0L..PlaybackCoordinator.FRESH_RESOLVED_URL_MAX_AGE_MS
        val resumeWindowCached = urlStillFresh && AudioCacheManager.hasPlayableResumeCacheWindow(
            context = appCtx,
            cacheKey = savedCacheKey,
            seekPositionMs = seekPositionMs,
            durationMs = song.durationMs,
            fallbackFileSizeBytes = savedSize
        )
        if (!resumeWindowCached) {
            return null
        }
    }
    return com.concept.music.data.kugou.PlaybackResult(
        url = savedUrl,
        actualQuality = savedQuality,
        bitrateKbps = prefs.getInt("saved_last_resolved_bitrate_$userScopeKey", song.bitrateKbps),
        fileSizeByte = savedSize,
        isFreePart = prefs.getBoolean("saved_last_resolved_free_$userScopeKey", false),
        resolvedHash = prefs.getString("saved_last_resolved_hash_$userScopeKey", null).orEmpty().ifBlank { song.hash },
        climaxStartMs = prefs.getLong("saved_last_resolved_climax_start_$userScopeKey", song.climaxStartMs),
        climaxEndMs = prefs.getLong("saved_last_resolved_climax_end_$userScopeKey", song.climaxEndMs)
    )
}

internal fun computeSettingsSignature(
    snapshot: PlayerUiState,
    persistedFocusMode: AudioFocusMode
): Int {
    val persistedAllowMix = persistedFocusMode != AudioFocusMode.EXCLUSIVE
    var h = snapshot.coverStyle.ordinal
    h = 31 * h + snapshot.landscapeCoverStyle.ordinal
    h = 31 * h + snapshot.playerBackgroundStyle.ordinal
    h = 31 * h + (snapshot.landscapeImmersiveBackgroundStyle?.ordinal ?: -1)
    h = 31 * h + snapshot.dynamicCoverAccentEnabled.hashCode()
    h = 31 * h + snapshot.lyricTranslationScale.toBits()
    h = 31 * h + snapshot.smoothPlayPauseFade.hashCode()
    h = 31 * h + snapshot.playbackSpeed.toBits()
    h = 31 * h + snapshot.playbackPitch.toBits()
    h = 31 * h + snapshot.linkPitchToSpeed.hashCode()
    h = 31 * h + snapshot.playMode.ordinal
    h = 31 * h + snapshot.preferredQuality.ordinal
    h = 31 * h + snapshot.showTranslation.hashCode()
    h = 31 * h + snapshot.showPhonetic.hashCode()
    h = 31 * h + snapshot.lyricFontSize.toBits()
    h = 31 * h + snapshot.motionOrientationPermissionEnabled.hashCode()
    h = 31 * h + snapshot.lyricAlignment.ordinal
    h = 31 * h + snapshot.lyricWordByWord.hashCode()
    h = 31 * h + snapshot.lyricBlurEnabled.hashCode()
    h = 31 * h + snapshot.lyricBlurIntensity.toBits()
    h = 31 * h + snapshot.lyricLineSpacing.toBits()
    h = 31 * h + snapshot.lyricOffsetMs.hashCode()
    h = 31 * h + snapshot.lyricHighlightTheme.ordinal
    h = 31 * h + snapshot.lyricBackgroundDim.toBits()
    h = 31 * h + snapshot.lyricKeepScreenOn.hashCode()
    h = 31 * h + snapshot.sleepStopAfterCurrentSong.hashCode()
    h = 31 * h + snapshot.sleepExitAppOnFinish.hashCode()
    h = 31 * h + snapshot.climaxModeEnabled.hashCode()
    h = 31 * h + snapshot.crossfadeSeconds
    h = 31 * h + snapshot.manualSkipCrossfadeEnabled.hashCode()
    h = 31 * h + snapshot.volumeNormalization.hashCode()
    h = 31 * h + snapshot.wifiOnlyLossless.hashCode()
    h = 31 * h + snapshot.pauseOnHeadsetDisconnect.hashCode()
    h = 31 * h + persistedAllowMix.hashCode()
    h = 31 * h + persistedFocusMode.ordinal
    h = 31 * h + snapshot.wiredHeadsetControlEnabled.hashCode()
    h = 31 * h + snapshot.swapHeadsetDoubleTripleClick.hashCode()
    h = 31 * h + snapshot.headsetClickSensitivity.ordinal
    h = 31 * h + snapshot.autoPlayOnHeadsetConnect.hashCode()
    h = 31 * h + snapshot.autoPlayOnWiredConnect.hashCode()
    h = 31 * h + snapshot.autoPlayOnBluetoothConnect.hashCode()
    h = 31 * h + snapshot.bluetoothLyricOffsetEnabled.hashCode()
    h = 31 * h + snapshot.bluetoothLyricOffsetMs.hashCode()
    h = 31 * h + snapshot.autoPlayOnStartup.hashCode()
    h = 31 * h + snapshot.personalFmAutoAppendEnabled.hashCode()
    return h
}

internal fun MusicPlayerViewModel.persistPlaybackStateAsync(immediate: Boolean = false) {
    val snapshot = mutableState.value
    val userScopeKey = currentUser ?: "guest"
    val appCtx = runCatching { getApplication<Application>().applicationContext }.getOrNull()
    val curSongKey = "${userScopeKey}|${snapshot.currentSong?.id.orEmpty()}|${snapshot.currentSong?.hash.orEmpty()}|${snapshot.currentSong?.actualPlayQuality?.name.orEmpty()}"
    val shouldWriteCurSong = curSongKey != lastPersistedCurrentSongKey
    PlaybackCoordinator.syncQueueSnapshot(snapshot.playlistQueue, snapshot.currentIndex, snapshot.playMode.name)

    // 轻量标量与配置写盘：立即模式/单测直接异步落盘；常规滑块与设置高频调整自动 180ms 防抖合并，彻底杜绝 SharedPreferences QueuedWork 写盘风暴
    fun enqueueScalarSettingsPersist(snap: PlayerUiState, scopeKey: String) {
        val snapPos = mutablePositionFlow.value.positionMs.takeIf { it > 0L } ?: snap.currentPositionMs
        val persistFocus = persistedAudioFocusMode
        val persistAllowMix = persistFocus != AudioFocusMode.EXCLUSIVE
        val snapSig = computeSettingsSignature(snap, persistFocus)
        val snapWriteSettings = snapSig != lastPersistedSettingsSignature
        val snapCurSongKey = "${scopeKey}|${snap.currentSong?.id.orEmpty()}|${snap.currentSong?.hash.orEmpty()}|${snap.currentSong?.actualPlayQuality?.name.orEmpty()}"
        val snapWriteCurSong = snapCurSongKey != lastPersistedCurrentSongKey
        PlaybackCoordinator.persistAsync(prefs) {
            if (snapWriteSettings) {
                putString("cover_style", snap.coverStyle.name)
                putString("landscape_cover_style", snap.landscapeCoverStyle.name)
                putString("player_bg_style", snap.playerBackgroundStyle.name)
                putString("landscape_immersive_bg_style", snap.landscapeImmersiveBackgroundStyle?.name.orEmpty())
                putBoolean("dynamic_cover_accent_enabled", snap.dynamicCoverAccentEnabled)
                putFloat("lyric_translation_scale", snap.lyricTranslationScale)
                putBoolean("smooth_play_pause_fade", snap.smoothPlayPauseFade)
                putFloat("playback_speed", snap.playbackSpeed)
                putFloat("playback_pitch", snap.playbackPitch)
                putBoolean("link_pitch_to_speed", snap.linkPitchToSpeed)
                putString("play_mode", snap.playMode.name)
                putString("preferred_quality_v2", snap.preferredQuality.name)
                putBoolean("show_translation_v3", snap.showTranslation)
                putBoolean("show_phonetic_v3", snap.showPhonetic)
                putFloat("lyric_font_size_v3", snap.lyricFontSize)
                putBoolean("motion_orientation_sensor_enabled", snap.motionOrientationPermissionEnabled)
                putString("lyric_alignment_v2", snap.lyricAlignment.name)
                putBoolean("lyric_word_by_word", snap.lyricWordByWord)
                putBoolean("lyric_blur_enabled", snap.lyricBlurEnabled)
                putFloat("lyric_blur_intensity", snap.lyricBlurIntensity)
                putFloat("lyric_line_spacing", snap.lyricLineSpacing)
                putLong("lyric_offset_ms", snap.lyricOffsetMs)
                putString("lyric_highlight_theme", snap.lyricHighlightTheme.name)
                putFloat("lyric_bg_dim", snap.lyricBackgroundDim)
                putBoolean("lyric_keep_screen_on", snap.lyricKeepScreenOn)
                putBoolean("sleep_stop_after_song_pref", snap.sleepStopAfterCurrentSong)
                putBoolean("sleep_exit_app_on_finish_pref", snap.sleepExitAppOnFinish)
                putBoolean("climax_mode_enabled", snap.climaxModeEnabled)
                putInt("crossfade_seconds", snap.crossfadeSeconds)
                putBoolean("manual_skip_crossfade_enabled", snap.manualSkipCrossfadeEnabled)
                putBoolean("volume_normalization", snap.volumeNormalization)
                putBoolean("wifi_only_lossless", snap.wifiOnlyLossless)
                putBoolean("pause_on_headset_disconnect", snap.pauseOnHeadsetDisconnect)
                putBoolean("allow_play_with_other_apps", persistAllowMix)
                putString("audio_focus_mode", persistFocus.name)
                putBoolean("wired_headset_control_enabled", snap.wiredHeadsetControlEnabled)
                putBoolean("swap_headset_double_triple_click", snap.swapHeadsetDoubleTripleClick)
                putString("headset_click_sensitivity", snap.headsetClickSensitivity.name)
                putBoolean("auto_play_on_headset_connect", snap.autoPlayOnHeadsetConnect)
                putBoolean("auto_play_on_wired_connect", snap.autoPlayOnWiredConnect)
                putBoolean("auto_play_on_bluetooth_connect", snap.autoPlayOnBluetoothConnect)
                putBoolean("bluetooth_lyric_offset_enabled", snap.bluetoothLyricOffsetEnabled)
                putLong("bluetooth_lyric_offset_ms", snap.bluetoothLyricOffsetMs)
                putBoolean("auto_play_on_startup", snap.autoPlayOnStartup)
                putBoolean("personal_fm_auto_append_enabled", snap.personalFmAutoAppendEnabled)
                lastPersistedSettingsSignature = snapSig
            }
            if (snapWriteCurSong) {
                val cleanCurSong = snap.currentSong?.let { s ->
                    if (s.isLocalSong || s.playUrl.isEmpty()) s else s.copy(playUrl = "")
                }
                if (cleanCurSong != null) {
                    putString("saved_current_song_json_$scopeKey", gson.toJson(cleanCurSong))
                } else {
                    remove("saved_current_song_json_$scopeKey")
                }
                lastPersistedCurrentSongKey = snapCurSongKey
            }
            putInt("saved_current_index_$scopeKey", snap.currentIndex)
            putLong("saved_position_ms_$scopeKey", snapPos)
            putBoolean("saved_is_personal_fm_$scopeKey", snap.isPersonalFmQueue)
            putString("saved_queue_source_key_$scopeKey", snap.activeQueueSourceKey)
            putString("saved_active_queue_id", snap.activeQueueId)
            putInt("saved_current_index", snap.currentIndex)
            putLong("saved_position_ms", snapPos)
        }
    }

    if (immediate || playerOverride != null || shouldWriteCurSong) {
        settingsPersistDebounceJob?.cancel()
        enqueueScalarSettingsPersist(snapshot, userScopeKey)
    } else {
        settingsPersistDebounceJob?.cancel()
        settingsPersistDebounceJob = viewModelScope.launch(Dispatchers.Default) {
            kotlinx.coroutines.delay(180L)
            enqueueScalarSettingsPersist(mutableState.value, currentUser ?: "guest")
        }
    }

    // 计算轻量双 64-bit FNV-1a + 长度内容指纹，替代常驻堆内的数 MB 队列 UTF-16 JSON 字符串
    fun computePayloadFingerprint(json: String): String {
        var h1 = -3750763034362895579L // 0xcbf29ce484222325
        var h2 = 0x9e3779b97f4a7c15uL.toLong()
        val prime = 1099511628211L
        for (i in 0 until json.length) {
            val ch = json[i].code.toLong()
            h1 = (h1 xor ch) * prime
            h2 = (h2 xor (ch + i.toLong())) * 0x100000001b3L
        }
        return "${json.length}:$h1:$h2"
    }

    // 大体积队列 + 最近 5 组历史队列序列化防抖合并（连续切歌期间合并为 1 次落盘，写盘后即释放完整 JSON 字符串）
    fun enqueueQueueFilesPersist(snap: PlayerUiState, scopeKey: String) {
        PlaybackCoordinator.persistAsync(prefs) {
            val scopeChanged = scopeKey != lastWrittenQueueUserKey
            val queueRefChanged = snap.playlistQueue !== lastSerializedQueueRef || lastWrittenQueueFingerprint == null
            val recentRefChanged = snap.recentQueues !== lastSerializedRecentQueuesRef || lastWrittenRecentFingerprint == null
            if (!scopeChanged && !queueRefChanged && !recentRefChanged) return@persistAsync

            val cleanQueue = snap.playlistQueue.map { s -> if (s.isLocalSong || s.playUrl.isEmpty()) s else s.copy(playUrl = "") }
            val queueJson = gson.toJson(cleanQueue)
            val queueFp = computePayloadFingerprint(queueJson)
            lastSerializedQueueRef = snap.playlistQueue

            val recentJson = gson.toJson(
                snap.recentQueues.take(5).map { rq ->
                    val hasDirtyUrl = rq.songs.any { !it.isLocalSong && it.playUrl.isNotEmpty() }
                    if (!hasDirtyUrl) rq else rq.copy(songs = rq.songs.map { s -> if (s.isLocalSong || s.playUrl.isEmpty()) s else s.copy(playUrl = "") })
                }
            )
            val recentFp = computePayloadFingerprint(recentJson)
            lastSerializedRecentQueuesRef = snap.recentQueues

            val queuePayloadsChanged = queueFp != lastWrittenQueueFingerprint ||
                recentFp != lastWrittenRecentFingerprint ||
                scopeChanged
            if (queuePayloadsChanged) {
                PlaybackCoordinator.writePersistedQueuePayloadsInIo(
                    context = appCtx,
                    editor = this,
                    userScopeKey = scopeKey,
                    queueJson = queueJson,
                    recentJson = recentJson
                )
                lastWrittenQueueFingerprint = queueFp
                lastWrittenRecentFingerprint = recentFp
                lastWrittenQueueUserKey = scopeKey
            }
        }
    }

    val queuesPotentiallyChanged = snapshot.playlistQueue !== lastSerializedQueueRef ||
        snapshot.recentQueues !== lastSerializedRecentQueuesRef ||
        userScopeKey != lastWrittenQueueUserKey
    if (!queuesPotentiallyChanged) return

    if (immediate || playerOverride != null) {
        queuePersistDebounceJob?.cancel()
        enqueueQueueFilesPersist(snapshot, userScopeKey)
    } else {
        queuePersistDebounceJob?.cancel()
        queuePersistDebounceJob = viewModelScope.launch(Dispatchers.Default) {
            kotlinx.coroutines.delay(500L)
            enqueueQueueFilesPersist(mutableState.value, currentUser ?: "guest")
        }
    }
}

internal fun MusicPlayerViewModel.persistPositionOnlyAsync() {
    val snapshot = mutableState.value
    val userScopeKey = currentUser ?: "guest"
    val latestPos = mutablePositionFlow.value.positionMs.takeIf { it > 0L } ?: snapshot.currentPositionMs
    PlaybackCoordinator.persistAsync(prefs) {
        putInt("saved_current_index_$userScopeKey", snapshot.currentIndex)
        putLong("saved_position_ms_$userScopeKey", latestPos)
        putInt("saved_current_index", snapshot.currentIndex)
        putLong("saved_position_ms", latestPos)
    }
}

