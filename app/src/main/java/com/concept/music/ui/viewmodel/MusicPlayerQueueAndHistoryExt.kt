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

internal fun MusicPlayerViewModel.accumulateActiveSlice(nowElapsed: Long = safeElapsedRealtime()) {
    if (lastAccumulateTickMs > 0L && nowElapsed > lastAccumulateTickMs) {
        accumulatedPlayedMs += (nowElapsed - lastAccumulateTickMs)
        lastAccumulateTickMs = nowElapsed
    }
}

internal fun MusicPlayerViewModel.flushGradePlaybackSeconds(nowElapsed: Long = safeElapsedRealtime(), songOverride: Song? = null) {
    val targetSong = songOverride ?: activePlayingSong ?: mutableState.value.currentSong ?: return
    val effectiveMs = currentEffectivePlayedMs(nowElapsed)
    if (effectiveMs < 10_000L) return
    val totalEligibleSec = effectiveMs / 1000L
    val deltaSec = totalEligibleSec - currentSegmentRecordedGradeSec
    if (deltaSec >= 1L) {
        currentSegmentRecordedGradeSec = totalEligibleSec
        lastRecordTimestamp = nowElapsed
        ListeningGradeManager.recordPlaybackSeconds(deltaSec, targetSong)
    }
}

internal fun MusicPlayerViewModel.currentEffectivePlayedMsImpl(nowElapsed: Long = safeElapsedRealtime()): Long {
    val activeDelta = if (lastAccumulateTickMs > 0L && nowElapsed > lastAccumulateTickMs) {
        nowElapsed - lastAccumulateTickMs
    } else 0L
    return (accumulatedPlayedMs + activeDelta).coerceAtLeast(0L)
}

internal fun MusicPlayerViewModel.startNewPlaybackSegment(song: Song, mediaIdValue: String?, recordHistory: Boolean) {
    val nowElapsed = safeElapsedRealtime()
    activePlayingSong = song
    recordedMediaId = mediaIdValue
    songPlaybackStartTimestamp = nowElapsed
    accumulatedPlayedMs = 0L
    currentSegmentRecordedGradeSec = 0L
    lastAccumulateTickMs = nowElapsed
    lastRecordTimestamp = nowElapsed
    csccSegmentOpen = true

    if (recordHistory) {
        VipManager.history.add(currentUser, song)
    }
    if (!song.isLocalSong) {
        KugouCsccReporter.onSongStart(song)
    }
    // 仅在实际开始新曲播放（非每 60s CSCC 检查点、且非云盘/本地音频文件）时按 15s 节流上报云端播放历史
    if (recordHistory && !song.isCloudSong && !song.isLocalSong) {
        val nowMs = System.currentTimeMillis()
        if (song.id != lastCloudHandoffSongId || nowMs - lastCloudHandoffAtMs > 15_000L) {
            lastCloudHandoffSongId = song.id
            lastCloudHandoffAtMs = nowMs
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { VipManager.music.uploadPlayHistory(song) }
            }
        }
    }
    if (recordHistory && playerOverride == null) {
        // 起播稳态后错峰调度全维度缓存统计（自带防抖合并），避免冷启动/切歌瞬间扫盘争抢 SimpleCache I/O
        AudioCacheManager.scheduleDeferredCacheSizeRefresh(getApplication(), delayMs = 3_000L)
    }
}

internal const val MAX_PERSONAL_FM_QUEUE_SIZE = 160
private const val MIN_PERSONAL_FM_HISTORY_BEFORE_CURRENT = 40

internal fun MusicPlayerViewModel.appendPersonalFmQueueSongsImpl(moreSongs: List<Song>) {
    syncOrAppendSourceQueueImpl(sourceKey = "personal_fm", songs = moreSongs)
}

/**
 * 全站通用队列源追踪与原子去重追加引擎：
 * 当 `sourceKey` 非空且匹配当前活跃队列来源（如 `playlist:<id>` / `rank:<id>` / `radio:<id>` / `artist:<id>` / `personal_fm`）时，
 * 通过 `mutableState.update` 原子去重追加新曲目，同步注册 `songsByMediaId`、`ListenStatsCoordinator`、
 * `recentQueues`、`PlaybackCoordinator.syncQueueSnapshot` 与持久化，彻底根除并发覆盖与列表/计数不同步。
 */
internal fun MusicPlayerViewModel.syncOrAppendSourceQueueImpl(sourceKey: String, songs: List<Song>) {
    val normalizedKey = sourceKey.trim()
    if (normalizedKey.isEmpty() || songs.isEmpty()) return

    var appendedSongs: List<Song> = emptyList()
    var mergedSnapshot: List<Song> = emptyList()
    var updatedCurrentIdx = 0
    var updatedPlayMode = PlayMode.REPEAT_ALL
    var prevQueueSize = 0
    var didTrimHead = false

    mutableState.update { cur ->
        val matchesActiveSource = cur.activeQueueSourceKey == normalizedKey ||
            (normalizedKey == "personal_fm" && cur.isPersonalFmQueue)
        if (!matchesActiveSource || cur.playlistQueue.isEmpty()) {
            return@update cur
        }
        val existingIds = HashSet<String>(cur.playlistQueue.size * 2)
        val existingHashes = HashSet<String>(cur.playlistQueue.size * 2)
        for (existing in cur.playlistQueue) {
            if (existing.id.isNotBlank()) existingIds.add(existing.id)
            val h = existing.hash.trim().lowercase()
            if (h.isNotEmpty()) existingHashes.add(h)
        }
        val fresh = ArrayList<Song>(songs.size)
        for (cand in songs) {
            val id = cand.id
            val h = cand.hash.trim().lowercase()
            val dupById = id.isNotBlank() && id in existingIds
            val dupByHash = h.isNotEmpty() && h in existingHashes
            if (!dupById && !dupByHash) {
                if (id.isNotBlank()) existingIds.add(id)
                if (h.isNotEmpty()) existingHashes.add(h)
                fresh.add(cand)
            }
        }
        if (fresh.isEmpty()) {
            return@update cur
        }
        prevQueueSize = cur.playlistQueue.size
        val rawMergedQueue = cur.playlistQueue + fresh
        val rawSafeIdx = cur.currentSong?.id?.let { cid ->
            rawMergedQueue.indexOfFirst { it.id == cid }.takeIf { it >= 0 }
        } ?: cur.currentIndex.coerceIn(0, (rawMergedQueue.size - 1).coerceAtLeast(0))
        val effectiveSource = cur.activeQueueSourceKey.ifBlank { normalizedKey }
        val isPersonalFmTarget = effectiveSource == "personal_fm" || cur.isPersonalFmQueue
        val trimCount = if (isPersonalFmTarget &&
            rawMergedQueue.size > MAX_PERSONAL_FM_QUEUE_SIZE &&
            rawSafeIdx > MIN_PERSONAL_FM_HISTORY_BEFORE_CURRENT
        ) {
            minOf(
                rawMergedQueue.size - MAX_PERSONAL_FM_QUEUE_SIZE,
                rawSafeIdx - MIN_PERSONAL_FM_HISTORY_BEFORE_CURRENT
            )
        } else {
            0
        }
        val mergedQueue = if (trimCount > 0) rawMergedQueue.drop(trimCount) else rawMergedQueue
        val safeIdx = (rawSafeIdx - trimCount).coerceIn(0, (mergedQueue.size - 1).coerceAtLeast(0))
        val (updatedRecent, activeId) = syncActiveQueueInRecent(
            queue = mergedQueue,
            currentIndex = safeIdx,
            currentActiveId = cur.activeQueueId,
            existingRecent = cur.recentQueues,
            isPersonalFm = cur.isPersonalFmQueue,
            sourceKey = effectiveSource
        )
        appendedSongs = fresh
        mergedSnapshot = mergedQueue
        updatedCurrentIdx = safeIdx
        updatedPlayMode = cur.playMode
        didTrimHead = trimCount > 0
        cur.copy(
            playlistQueue = mergedQueue,
            currentIndex = safeIdx,
            recentQueues = updatedRecent,
            activeQueueId = activeId,
            activeQueueSourceKey = effectiveSource
        )
    }

    if (appendedSongs.isEmpty() || mergedSnapshot.isEmpty()) return

    appendedSongs.forEach { s -> songsByMediaId[mediaId(s)] = s }
    ListenStatsCoordinator.registerSongs(appendedSongs)
    PlaybackCoordinator.syncQueueSnapshot(mergedSnapshot, updatedCurrentIdx, updatedPlayMode.name)
    persistPlaybackStateAsync()

    if (didTrimHead) {
        nextShuffleIndex = -1
        clearPrefetchedPlayerItems()
    }
    val needsNextPrefetch = didTrimHead ||
        prevQueueSize <= 1 ||
        updatedCurrentIdx >= prevQueueSize - 1 ||
        prefetchedNextQueueIndex !in mergedSnapshot.indices ||
        prefetchedNextQueueIndex == 0
    if (needsNextPrefetch) {
        prefetchNextSong(mergedSnapshot, updatedCurrentIdx)
    }
}

internal fun MusicPlayerViewModel.maybeTriggerPersonalFmInfiniteRefill(
    queue: List<Song>,
    currentIndex: Int,
    isPersonalFm: Boolean,
    forceAtTail: Boolean = false
) {
    val st = mutableState.value
    if (!isPersonalFm || !st.personalFmAutoAppendEnabled || queue.isEmpty()) return
    if (st.playMode == PlayMode.REPEAT_ONE) return
    val remaining = (queue.size - 1 - currentIndex).coerceAtLeast(0)
    val isShuffle = st.playMode == PlayMode.SHUFFLE
    val unplayedInShuffle = if (isShuffle) {
        queue.count { it.id !in playedFmSongIdsInSession }
    } else {
        Int.MAX_VALUE
    }
    val shouldRefill = forceAtTail || remaining <= 3 || (isShuffle && unplayedInShuffle <= 3)
    val throttleMs = if (forceAtTail) 1_500L else 5_000L
    val now = System.currentTimeMillis()
    if (shouldRefill && now - lastPersonalFmRefillRequestAtMs >= throttleMs) {
        lastPersonalFmRefillRequestAtMs = now
        onPersonalFmQueueNeedsRefill?.invoke(queue)
    }
}

internal fun MusicPlayerViewModel.settleCurrentPlaybackSegmentImpl(
    state: String = "完整播放",
    clearActiveSong: Boolean = true,
    notifySongCompleted: Boolean = false,
    isRepeat: Boolean = false
): Long {
    val nowElapsed = safeElapsedRealtime()
    accumulateActiveSlice(nowElapsed)
    val targetSong = activePlayingSong ?: mutableState.value.currentSong
    val isFromPersonalFm = mutableState.value.isPersonalFmQueue
    if (targetSong != null) {
        flushGradePlaybackSeconds(nowElapsed, targetSong)
    }
    val playedMs = accumulatedPlayedMs.coerceAtLeast(0L)
    if (targetSong != null && playedMs >= 1_000L && (clearActiveSong || notifySongCompleted || isRepeat)) {
        val isManualSkip = (state == "切换下一首" || state == "切换上一首" || state == "手动切歌") &&
            !notifySongCompleted &&
            !isRepeat
        runCatching {
            com.concept.music.data.recommendation.PersonalFmFeedbackBridge.onTrackSettled(
                song = targetSong,
                playedMs = playedMs,
                durationMs = targetSong.durationMs.takeIf { it > 0L } ?: mutableState.value.durationMs,
                isFromPersonalFm = isFromPersonalFm,
                isNaturalComplete = notifySongCompleted,
                isRepeat = isRepeat,
                isManualSkip = isManualSkip
            )
        }
    }
    if (targetSong != null && !targetSong.isLocalSong && csccSegmentOpen && playedMs >= 10_000L) {
        KugouCsccReporter.onSongEnd(targetSong, playedMs, state = state)
        accumulatedPlayedMs = 0L
        currentSegmentRecordedGradeSec = 0L
        songPlaybackStartTimestamp = 0L
        csccSegmentOpen = false
    } else if (clearActiveSong) {
        accumulatedPlayedMs = 0L
        currentSegmentRecordedGradeSec = 0L
        songPlaybackStartTimestamp = 0L
        csccSegmentOpen = false
    }
    lastAccumulateTickMs = 0L
    lastRecordTimestamp = 0L
    if (notifySongCompleted && targetSong != null) {
        val alreadyUploadedAtStart = targetSong.id.isNotBlank() &&
            targetSong.id == lastCloudHandoffSongId &&
            lastCloudHandoffAtMs > 0L
        ListeningGradeManager.onSongCompleted(targetSong, skipHistoryUpload = alreadyUploadedAtStart)
    }
    if (clearActiveSong) {
        activePlayingSong = null
        recordedMediaId = null
    }
    return playedMs
}

internal fun MusicPlayerViewModel.handleSongTransitionImpl(
    transitionedMediaId: String,
    reason: Int = Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
    transitionedExtras: android.os.Bundle? = null
) {
    val currentSong = mutableState.value.currentSong
    val isFastSwitchPendingFinalize = pendingFastSwitchFinalizeMediaId == transitionedMediaId
    if (isFastSwitchPendingFinalize) {
        pendingFastSwitchFinalizeMediaId = null
    }
    if (currentSong != null && currentSong.id == transitionedMediaId && !isFastSwitchPendingFinalize) {
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
            settleCurrentPlaybackSegment(
                state = "完整播放",
                clearActiveSong = false,
                notifySongCompleted = true,
                isRepeat = true
            )
            // 单曲循环下也严格响应「定时结束播完当前歌曲即停」（包含 Service 先行消费的防竞态确认）
            val shouldStopForSleep = (mutableState.value.sleepPendingStopAtTrackEnd && mutableState.value.sleepTimerRemainingSec <= 0L) ||
                PlaybackService.consumeViewModelTrackEndStopAck()
            if (shouldStopForSleep) {
                val vmExitPref = mutableState.value.sleepExitAppOnFinish
                activePlayer?.pause()
                activePlayer?.volume = 1f
                val (consumedInVm, svcExitFlag) = PlaybackService.consumePendingTrackEndStopWithExitFlag()
                mutableState.update {
                    it.copy(
                        isPlaying = false,
                        sleepPendingStopAtTrackEnd = false
                    )
                }
                updatePositionSnapshot(positionMs = mutablePositionFlow.value.positionMs, isPlaying = false)
                if (playerOverride == null) {
                    if (consumedInVm && (svcExitFlag || vmExitPref)) {
                        PlaybackService.requestSleepTimerExitApp()
                    }
                } else if (vmExitPref) {
                    com.concept.music.service.ServiceSleepTimerController.onExitAppActionOverride?.invoke()
                }
                return
            }
            if (activePlayer?.isPlaying == true || mutableState.value.isPlaying) {
                startNewPlaybackSegment(currentSong, transitionedMediaId, recordHistory = false)
            }
            lastClimaxSkipSongId = ""
            pendingSeekPositionMs = -1L
            mutableState.update { it.copy(climaxUnlockedForCurrentSong = false) }
            if (mutableState.value.climaxModeEnabled) {
                val startPos = currentSong.effectiveClimaxStartMs
                activePlayer?.seekTo(startPos)
                triggerClimaxSmoothFadeIn()
            }
        }
        return
    }

    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
        settleCurrentPlaybackSegment(
            state = "完整播放",
            clearActiveSong = true,
            notifySongCompleted = true
        )
        val shouldStopForSleep = (mutableState.value.sleepPendingStopAtTrackEnd && mutableState.value.sleepTimerRemainingSec <= 0L) ||
            PlaybackService.consumeViewModelTrackEndStopAck()
        if (shouldStopForSleep) {
            val vmExitPref = mutableState.value.sleepExitAppOnFinish
            activePlayer?.pause()
            activePlayer?.volume = 1f
            val (consumedInVm, svcExitFlag) = PlaybackService.consumePendingTrackEndStopWithExitFlag()
            mutableState.update {
                it.copy(
                    isPlaying = false,
                    sleepPendingStopAtTrackEnd = false
                )
            }
            updatePositionSnapshot(positionMs = mutablePositionFlow.value.positionMs, isPlaying = false)
            if (playerOverride == null) {
                if (consumedInVm && (svcExitFlag || vmExitPref)) {
                    PlaybackService.requestSleepTimerExitApp()
                }
            } else if (vmExitPref) {
                com.concept.music.service.ServiceSleepTimerController.onExitAppActionOverride?.invoke()
            }
            return
        }
    }

    val transitionedSong = songsByMediaId[transitionedMediaId]
        ?: mutableState.value.playlistQueue.find { it.id == transitionedMediaId }
        ?: return

    // 跨曲自然切轨/预载快切收口时，立即将异常自动跳过方向复位为正向 (+1)，
    // 彻底杜绝「先按上一首(-1) -> 播完自动连播遇到无版权曲」触发 1 -> 2 -> 1 -> 2 永久倒跳死循环。
    lastManualSkipDirection = 1

    resolveJob?.cancel()
    accompanyProbeRequestSeq++
    accompanyProbeJob?.cancel()
    accompanyProbeJob = null
    isSwitchingAccompanyStream = false
    prefetchJob?.cancel()

    nextShuffleIndex = -1
    lastClimaxSkipSongId = ""
    pendingSeekPositionMs = -1L

    val playQuality = transitionedSong.actualPlayQuality ?: transitionedSong.highestQuality
    val resolvedSong = transitionedSong.copy(
        actualPlayQuality = playQuality,
        availableQualities = transitionedSong.effectiveQualities
    )
    val transQualityLabel = when (playQuality) {
        AudioQuality.HI_RES -> "Hi-Res" + (if (transitionedSong.bitrateKbps > 0) " ${transitionedSong.bitrateKbps}k" else "")
        AudioQuality.LOSSLESS -> "SQ 无损" + (if (transitionedSong.bitrateKbps > 0) " ${transitionedSong.bitrateKbps}k" else "")
        AudioQuality.HIGH -> "高品 320K"
        AudioQuality.STANDARD -> "标准 128K"
    }

    val startPos = if (mutableState.value.climaxModeEnabled) resolvedSong.effectiveClimaxStartMs else 0L
    if (mutableState.value.climaxModeEnabled) {
        activePlayer?.seekTo(startPos)
        triggerClimaxSmoothFadeIn()
    } else {
        activePlayer?.volume = 1f
    }

    commentsJob?.cancel()
    commentCountJob?.cancel()
    commentCountConfirmedSongId = null
    commentCountNeedsRetry = false
    val preCachedCommentCount = if (resolvedSong.isLocalSong) {
        0
    } else {
        runCatching { VipManager.music.getSongCommentCount(resolvedSong) }.getOrDefault(0)
    }
    updatePositionSnapshot(
        positionMs = startPos,
        durationMs = resolvedSong.durationMs,
        bufferedPositionMs = 0L,
        isPlaying = mutableState.value.isPlaying
    )
    val currentExtras = transitionedExtras ?: activePlayer?.currentMediaItem?.mediaMetadata?.extras
    val prefetchedFallbackAccSource = prefetchedAccompanySourceByMediaId.remove(transitionedMediaId)
    val transitionedAccSourceType = currentExtras
        ?.getString(PlaybackCoordinator.EXTRA_ACCOMPANY_SOURCE_TYPE)
        ?.let { raw -> runCatching { com.concept.music.data.kugou.AccompanySourceType.valueOf(raw) }.getOrNull() }
        ?: prefetchedFallbackAccSource
        ?: com.concept.music.data.kugou.AccompanySourceType.NONE
    var finalQueue = emptyList<Song>()
    var finalIdx = 0
    var finalIsPersonalFm = false
    mutableState.update { cur ->
        val newIdx = cur.playlistQueue.indexOfFirst { it.id == resolvedSong.id }.takeIf { it >= 0 } ?: cur.currentIndex
        val updatedQueue = cur.playlistQueue.map { if (it.id == resolvedSong.id) resolvedSong else it }
        val updatedRecent = syncActiveQueueInRecent(
            queue = updatedQueue,
            currentIndex = newIdx,
            currentActiveId = cur.activeQueueId,
            existingRecent = cur.recentQueues,
            isPersonalFm = cur.isPersonalFmQueue,
            sourceKey = cur.activeQueueSourceKey
        )
        finalQueue = updatedQueue
        finalIdx = newIdx
        finalIsPersonalFm = cur.isPersonalFmQueue
        val hadAccompany = cur.accompanyModeEnabled
        val nextHasAccompany = hadAccompany && transitionedAccSourceType != com.concept.music.data.kugou.AccompanySourceType.NONE
        val droppedAccompanyNotice = if (hadAccompany && !nextHasAccompany) {
            PlaybackCoordinator.accompanyModeEnabledSnapshot = false
            if (resolvedSong.isLocalSong || resolvedSong.isCloudSong) {
                "《${resolvedSong.title}》为本地/云盘歌曲，暂无云端伴奏，已播放原唱"
            } else {
                "《${resolvedSong.title}》暂无云端伴奏，已切换回原唱"
            }
        } else null
        cur.copy(
            loading = false,
            error = droppedAccompanyNotice ?: cur.error,
            errorEventId = if (droppedAccompanyNotice != null) nextErrorEventId(cur.errorEventId) else cur.errorEventId,
            accompanyModeEnabled = nextHasAccompany,
            accompanyProbing = false,
            accompanySourceType = if (nextHasAccompany) transitionedAccSourceType else com.concept.music.data.kugou.AccompanySourceType.NONE,
            currentSong = resolvedSong,
            playlistQueue = updatedQueue,
            currentQualityLabel = transQualityLabel,
            currentIndex = newIdx,
            recentQueues = updatedRecent.first,
            activeQueueId = updatedRecent.second,
            currentPositionMs = startPos,
            durationMs = resolvedSong.durationMs,
            climaxUnlockedForCurrentSong = false,
            songDetail = VipManager.music.songDetail(resolvedSong),
            commentTargetSong = null,
            comments = emptyList(),
            commentsLoading = false,
            commentCount = preCachedCommentCount,
            commentsPage = 1,
            commentsHasMore = true
        )
    }

    if (finalIsPersonalFm) {
        playedFmSongIdsInSession.add(resolvedSong.id)
    }
    persistPlaybackStateAsync()
    loadLyric(resolvedSong)
    refreshCurrentSongCommentCountImpl(
        song = resolvedSong,
        delayMs = if (preCachedCommentCount > 0) 200L else 0L
    )
    prefetchNextSong(finalQueue, finalIdx)
    maybeTriggerPersonalFmInfiniteRefill(
        queue = finalQueue,
        currentIndex = finalIdx,
        isPersonalFm = finalIsPersonalFm,
        forceAtTail = finalIdx >= finalQueue.lastIndex
    )
}

internal fun MusicPlayerViewModel.buildQueueTitle(songs: List<Song>): String {
    if (songs.isEmpty()) return "空队列"
    val first = songs.first().title.take(10)
    return if (songs.size == 1) {
        "单曲 · $first"
    } else {
        "$first 等 ${songs.size} 首"
    }
}

internal fun MusicPlayerViewModel.isSameQueueLineage(a: List<Song>, b: List<Song>): Boolean {
    if (a.isEmpty() || b.isEmpty()) return false
    if (a.size == b.size && a.first().id == b.first().id && a.last().id == b.last().id) return true
    val setA = a.take(30).map { it.id }.toSet()
    val setB = b.take(30).map { it.id }.toSet()
    val overlap = setA.intersect(setB).size
    val minSize = minOf(setA.size, setB.size)
    return minSize >= 3 && overlap * 10 >= minSize * 7
}

internal fun MusicPlayerViewModel.syncActiveQueueInRecent(
    queue: List<Song>,
    currentIndex: Int,
    currentActiveId: String,
    existingRecent: List<SavedPlayQueue>,
    isPersonalFm: Boolean = false,
    sourceKey: String = ""
): Pair<List<SavedPlayQueue>, String> {
    if (queue.isEmpty()) return existingRecent to currentActiveId
    val clampedIdx = currentIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
    val firstExisting = existingRecent.firstOrNull()
    val hasNoPlayUrlsToStrip = queue.none { !it.isLocalSong && it.playUrl.isNotEmpty() }
    val cleanSongs = if (hasNoPlayUrlsToStrip) {
        queue
    } else {
        queue.map { s -> if (s.isLocalSong || s.playUrl.isEmpty()) s else s.copy(playUrl = "") }
    }
    val isPersonalFmSource = isPersonalFm || sourceKey.trim() == "personal_fm"
    val matchedExisting = existingRecent.find {
        it.id == currentActiveId && (
            isSameQueueLineage(it.songs, cleanSongs) ||
                (isPersonalFmSource && (it.isPersonalFm || it.sourceKey == "personal_fm"))
            )
    } ?: existingRecent.find {
        isSameQueueLineage(it.songs, cleanSongs) ||
            (isPersonalFmSource && (it.isPersonalFm || it.sourceKey == "personal_fm"))
    }

    val now = System.currentTimeMillis()
    val targetId = matchedExisting?.id ?: "q_$now"
    val resolvedSourceKey = sourceKey.trim().ifBlank {
        if (isPersonalFm) {
            "personal_fm"
        } else {
            val prevKey = matchedExisting?.sourceKey.orEmpty()
            if (matchedExisting != null && !matchedExisting.isPersonalFm) prevKey else ""
        }
    }
    val effectiveIsFm = isPersonalFm || resolvedSourceKey == "personal_fm"
    // 若队列本身已在最近列表首位且成员未变化，仅保留原有时间戳（避免每次切歌因 updatedAtMs 抖动触发全量 5 组历史队列重写磁盘）
    val sameHeadStructure = firstExisting != null &&
        firstExisting.id == targetId &&
        firstExisting.isPersonalFm == effectiveIsFm &&
        firstExisting.sourceKey == resolvedSourceKey &&
        firstExisting.songs.size == cleanSongs.size &&
        firstExisting.songs.firstOrNull()?.id == cleanSongs.firstOrNull()?.id &&
        firstExisting.songs.lastOrNull()?.id == cleanSongs.lastOrNull()?.id
    if (sameHeadStructure && firstExisting!!.currentIndex == clampedIdx) {
        return existingRecent to targetId
    }
    val stableTimestamp = if (sameHeadStructure) firstExisting!!.updatedAtMs else now
    val updatedEntry = SavedPlayQueue(
        id = targetId,
        title = buildQueueTitle(cleanSongs),
        songs = if (sameHeadStructure) firstExisting!!.songs else cleanSongs,
        currentIndex = clampedIdx,
        updatedAtMs = stableTimestamp,
        isPersonalFm = effectiveIsFm,
        sourceKey = resolvedSourceKey
    )
    val newList = buildList {
        add(updatedEntry)
        existingRecent.forEach { item ->
            if (item.id != targetId && !isSameQueueLineage(item.songs, cleanSongs)) {
                add(item)
            }
        }
    }.take(5)
    return newList to targetId
}

internal fun MusicPlayerViewModel.switchToRecentQueueImpl(queueId: String) {
    val state = mutableState.value
    val target = state.recentQueues.find { it.id == queueId } ?: return
    if (target.songs.isEmpty()) return
    val safeIdx = target.currentIndex.coerceIn(0, target.songs.lastIndex)
    val song = target.songs[safeIdx]
    val restoredSourceKey = (target.sourceKey as String?).orEmpty().ifBlank {
        if (target.isPersonalFm) "personal_fm" else ""
    }
    val restoredIsFm = target.isPersonalFm || restoredSourceKey == "personal_fm"
    mutableState.update { it.copy(activeQueueId = target.id) }
    playSong(
        song = song,
        queue = target.songs,
        isPersonalFm = restoredIsFm,
        queueSourceKey = restoredSourceKey
    )
}

internal fun MusicPlayerViewModel.deleteRecentQueueImpl(queueId: String) {
    val state = mutableState.value
    val remaining = state.recentQueues.filterNot { it.id == queueId }
    if (queueId == state.activeQueueId) {
        val nextQueue = remaining.firstOrNull()
        if (nextQueue != null && nextQueue.songs.isNotEmpty()) {
            val idx = nextQueue.currentIndex.coerceIn(0, nextQueue.songs.lastIndex)
            val nextSourceKey = (nextQueue.sourceKey as String?).orEmpty().ifBlank {
                if (nextQueue.isPersonalFm) "personal_fm" else ""
            }
            val nextIsFm = nextQueue.isPersonalFm || nextSourceKey == "personal_fm"
            mutableState.update {
                it.copy(
                    recentQueues = remaining,
                    activeQueueId = nextQueue.id
                )
            }
            playSong(
                song = nextQueue.songs[idx],
                queue = nextQueue.songs,
                isPersonalFm = nextIsFm,
                queueSourceKey = nextSourceKey
            )
        } else {
            mutableState.update {
                it.copy(
                    recentQueues = emptyList(),
                    activeQueueId = ""
                )
            }
            clearQueue()
        }
    } else {
        mutableState.update { it.copy(recentQueues = remaining) }
        persistPlaybackStateAsync()
    }
}

/**
 * 在保留当前播放队列的前提下立即播放指定歌曲（若不在队列中则插入到当前歌曲之后并立即播放，不清空原有队列）
 */
internal fun MusicPlayerViewModel.playSongInCurrentQueueImpl(song: Song) {
    val state = mutableState.value
    val currentQueue = state.playlistQueue
    if (currentQueue.isEmpty()) {
        playSong(
            song = song,
            queue = listOf(song),
            isPersonalFm = state.isPersonalFmQueue,
            queueSourceKey = state.activeQueueSourceKey
        )
        return
    }
    val existingIdx = currentQueue.indexOfFirst { it.id == song.id }
    if (existingIdx != -1) {
        playSong(
            song = song,
            queue = currentQueue,
            isPersonalFm = state.isPersonalFmQueue,
            queueSourceKey = state.activeQueueSourceKey
        )
    } else {
        val mutableQueue = currentQueue.toMutableList()
        val insertIdx = (state.currentIndex + 1).coerceIn(0, mutableQueue.size)
        mutableQueue.add(insertIdx, song)
        playSong(
            song = song,
            queue = mutableQueue,
            isPersonalFm = state.isPersonalFmQueue,
            queueSourceKey = state.activeQueueSourceKey
        )
    }
}

internal fun MusicPlayerViewModel.playNextImpl(song: Song) {
    val snapshot = mutableState.value
    if (snapshot.currentSong == null || snapshot.playlistQueue.isEmpty()) {
        playSong(song, listOf(song))
        return
    }
    var skippedCurrentSong = false
    var updatedQueue = emptyList<Song>()
    var updatedIdx = 0
    var targetShuffleNextIdx = -1
    mutableState.update { cur ->
        val queue = cur.playlistQueue.toMutableList()
        val existingIndex = queue.indexOfFirst { it.id == song.id }
        // 若目标歌曲就是当前正播歌曲，直接安全返回，绝不移除当前正播项导致 currentIndex 错位
        if (existingIndex == cur.currentIndex || cur.currentSong?.id == song.id) {
            skippedCurrentSong = true
            return@update cur
        }
        if (existingIndex != -1) {
            queue.removeAt(existingIndex)
        }
        val newCurrentIndex = if (existingIndex != -1 && existingIndex < cur.currentIndex) {
            (cur.currentIndex - 1).coerceAtLeast(0)
        } else {
            cur.currentIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
        }
        val insertIndex = (newCurrentIndex + 1).coerceAtMost(queue.size)
        queue.add(insertIndex, song)
        val (updatedRecent, activeId) = syncActiveQueueInRecent(
            queue = queue,
            currentIndex = newCurrentIndex,
            currentActiveId = cur.activeQueueId,
            existingRecent = cur.recentQueues,
            isPersonalFm = cur.isPersonalFmQueue,
            sourceKey = cur.activeQueueSourceKey
        )
        updatedQueue = queue
        updatedIdx = newCurrentIndex
        targetShuffleNextIdx = if (cur.playMode == PlayMode.SHUFFLE) insertIndex else -1
        cur.copy(
            playlistQueue = queue,
            currentIndex = newCurrentIndex,
            recentQueues = updatedRecent,
            activeQueueId = activeId
        )
    }
    if (skippedCurrentSong) return
    nextShuffleIndex = targetShuffleNextIdx
    songsByMediaId[mediaId(song)] = song
    persistPlaybackStateAsync()
    clearPrefetchedPlayerItems()
    prefetchNextSong(updatedQueue, updatedIdx)
}

/**
 * 一键随机播放指定歌单/专辑/榜单曲目：自动切换为随机播放模式并随机挑选一首起播。
 */
internal fun MusicPlayerViewModel.playSongsShuffledImpl(
    songs: List<Song>,
    queueSourceKey: String = ""
) {
    val distinct = songs.distinctBy { it.id }
    if (distinct.isEmpty()) return
    if (mutableState.value.playMode != PlayMode.SHUFFLE) {
        activePlayer?.repeatMode = Player.REPEAT_MODE_OFF
        mutableState.update { it.copy(playMode = PlayMode.SHUFFLE) }
        persistPlaybackStateAsync()
    }
    nextShuffleIndex = -1
    val startSong = distinct[kotlin.random.Random.nextInt(distinct.size)]
    playSong(
        song = startSong,
        queue = distinct,
        queueSourceKey = queueSourceKey
    )
}

internal fun MusicPlayerViewModel.removeFromQueueImpl(song: Song) {
    val state = mutableState.value
    val queue = state.playlistQueue.toMutableList()
    val index = queue.indexOfFirst { it.id == song.id }
    if (index == -1) return
    nextShuffleIndex = -1
    queue.removeAt(index)

    if (queue.isEmpty()) {
        clearQueue()
        return
    }

    if (index == state.currentIndex) {
        val newIndex = index.coerceAtMost(queue.size - 1)
        val nextSong = queue[newIndex]
        val wasActivelyPlaying = state.isPlaying ||
            activePlayer?.isPlaying == true ||
            resolveJob?.isActive == true ||
            isPendingStartupAutoPlay
        if (wasActivelyPlaying) {
            playSong(
                song = nextSong,
                queue = queue,
                isPersonalFm = state.isPersonalFmQueue,
                queueSourceKey = state.activeQueueSourceKey
            )
        } else {
            // 暂停态删除当前曲目：安静切换队列指针与封面/歌词至下一首，绝不强行恢复播放
            resolveJob?.cancel()
            accompanyProbeRequestSeq++
            accompanyProbeJob?.cancel()
            accompanyProbeJob = null
            isSwitchingAccompanyStream = false
            prefetchJob?.cancel()
            carPrecacheJob?.cancel()
            prefetchedAccompanySourceByMediaId.clear()
            lyricJob?.cancel()
            commentsJob?.cancel()
            queueReorderCommitJob?.cancel()
            personalFmTailRefillJob?.cancel()
            personalFmTailRefillJob = null
            playPauseFadeJob?.cancel()
            isPausingWithFade = false
            lastClimaxSkipSongId = ""
            pendingSeekPositionMs = -1L
            settleCurrentPlaybackSegment(
                state = "手动停止",
                clearActiveSong = true,
                notifySongCompleted = false
            )
            activePlayer?.pause()
            activePlayer?.clearMediaItems()
            queue.forEach { queued -> songsByMediaId[mediaId(queued)] = queued }
            val qualityLabel = if (nextSong.isLocalSong) {
                formatLocalQualityCapsule(nextSong)
            } else {
                val effQ = nextSong.actualPlayQuality?.takeIf { it in nextSong.effectiveQualities }
                    ?: if (state.preferredQuality in nextSong.effectiveQualities) state.preferredQuality else nextSong.highestQuality
                effQ.label
            }
            updatePositionSnapshot(
                positionMs = 0L,
                durationMs = nextSong.durationMs,
                bufferedPositionMs = 0L,
                isPlaying = false
            )
            val preCachedNextCount = if (nextSong.isLocalSong) {
                0
            } else {
                runCatching { VipManager.music.getSongCommentCount(nextSong) }.getOrDefault(0)
            }
            commentCountJob?.cancel()
            commentCountConfirmedSongId = null
            commentCountNeedsRetry = false
            mutableState.update { cur ->
                val (updatedRecent, activeId) = syncActiveQueueInRecent(
                    queue = queue,
                    currentIndex = newIndex,
                    currentActiveId = cur.activeQueueId,
                    existingRecent = cur.recentQueues,
                    isPersonalFm = cur.isPersonalFmQueue,
                    sourceKey = cur.activeQueueSourceKey
                )
                val keepAccompanyForNext = cur.accompanyModeEnabled && !nextSong.isLocalSong && !nextSong.isCloudSong
                if (!keepAccompanyForNext) {
                    PlaybackCoordinator.accompanyModeEnabledSnapshot = false
                }
                cur.copy(
                    loading = false,
                    isPlaying = false,
                    accompanyModeEnabled = keepAccompanyForNext,
                    accompanyProbing = false,
                    accompanySourceType = com.concept.music.data.kugou.AccompanySourceType.NONE,
                    playlistQueue = queue,
                    currentIndex = newIndex,
                    currentSong = nextSong,
                    currentPositionMs = 0L,
                    durationMs = nextSong.durationMs,
                    bufferedPositionMs = 0L,
                    currentQualityLabel = qualityLabel,
                    recentQueues = updatedRecent,
                    activeQueueId = activeId,
                    climaxUnlockedForCurrentSong = false,
                    songDetail = VipManager.music.songDetail(nextSong),
                    commentTargetSong = null,
                    comments = emptyList(),
                    commentsLoading = false,
                    commentsPage = 1,
                    commentsHasMore = true,
                    commentCount = preCachedNextCount
                )
            }
            loadLyric(nextSong)
            refreshCurrentSongCommentCountImpl(nextSong, delayMs = if (preCachedNextCount > 0) 200L else 0L)
            pushWidgetSongSnapshot(
                song = nextSong,
                queue = queue,
                currentIndex = newIndex,
                isPlaying = false,
                positionMs = 0L,
                durationMs = nextSong.durationMs,
                clearLyrics = true
            )
            persistPlaybackStateAsync()
        }
    } else {
        var finalQueue = emptyList<Song>()
        var finalIdx = 0
        var becameEmpty = false
        mutableState.update { cur ->
            val q = cur.playlistQueue.toMutableList()
            val curRemoveIdx = q.indexOfFirst { it.id == song.id }
            if (curRemoveIdx == -1) return@update cur
            q.removeAt(curRemoveIdx)
            if (q.isEmpty()) {
                becameEmpty = true
                return@update cur
            }
            val newCurrentIndex = if (curRemoveIdx < cur.currentIndex) {
                (cur.currentIndex - 1).coerceAtLeast(0)
            } else {
                cur.currentIndex.coerceIn(0, (q.size - 1).coerceAtLeast(0))
            }
            val (updatedRecent, activeId) = syncActiveQueueInRecent(
                queue = q,
                currentIndex = newCurrentIndex,
                currentActiveId = cur.activeQueueId,
                existingRecent = cur.recentQueues,
                isPersonalFm = cur.isPersonalFmQueue,
                sourceKey = cur.activeQueueSourceKey
            )
            finalQueue = q
            finalIdx = newCurrentIndex
            cur.copy(
                playlistQueue = q,
                currentIndex = newCurrentIndex,
                recentQueues = updatedRecent,
                activeQueueId = activeId
            )
        }
        if (becameEmpty) {
            clearQueue()
            return
        }
        persistPlaybackStateAsync()
        clearPrefetchedPlayerItems()
        if (finalQueue.isNotEmpty()) {
            prefetchNextSong(finalQueue, finalIdx)
        }
    }
}

internal fun MusicPlayerViewModel.clearQueueImpl() {
    resolveJob?.cancel()
    accompanyProbeRequestSeq++
    accompanyProbeJob?.cancel()
    accompanyProbeJob = null
    isSwitchingAccompanyStream = false
    PlaybackCoordinator.accompanyModeEnabledSnapshot = false
    prefetchedAccompanySourceByMediaId.clear()
    prefetchJob?.cancel()
    carPrecacheJob?.cancel()
    lyricJob?.cancel()
    commentsJob?.cancel()
    queueReorderCommitJob?.cancel()
    startupAutoPlayJob?.cancel()
    startupDeferredTasksJob?.cancel()
    sleepTimerJob?.cancel()
    climaxFadeInJob?.cancel()
    playPauseFadeJob?.cancel()
    personalFmTailRefillJob?.cancel()
    personalFmTailRefillJob = null
    isPendingStartupAutoPlay = false
    isPausingWithFade = false
    nextShuffleIndex = -1
    prefetchedNextQueueIndex = -1
    prefetchedNextSongKey = ""
    lastClimaxSkipSongId = ""
    pendingSeekPositionMs = -1L
    markDispatchedMediaId(null)
    lastManualSkipDirection = 1
    resetAutoSkipChain()
    playedFmSongIdsInSession.clear()
    settleCurrentPlaybackSegment(
        state = "手动停止",
        clearActiveSong = true,
        notifySongCompleted = false
    )
    activePlayer?.stop()
    activePlayer?.clearMediaItems()
    songsByMediaId.clear()
    if (playerOverride == null) {
        PlaybackService.cancelServiceSleepTimer()
    } else {
        com.concept.music.service.ServiceSleepTimerController.updateSelectedPresetMinutes(0)
    }
    val st = mutableState.value
    val remainingRecent = st.recentQueues.filterNot { it.id == st.activeQueueId }
    mutablePositionFlow.value = PlaybackPositionSnapshot(playbackSpeed = st.playbackSpeed)
    mutableState.value = PlayerUiState(
        coverStyle = st.coverStyle,
        landscapeCoverStyle = st.landscapeCoverStyle,
        playerBackgroundStyle = st.playerBackgroundStyle,
        landscapeImmersiveBackgroundStyle = st.landscapeImmersiveBackgroundStyle,
        dynamicCoverAccentEnabled = st.dynamicCoverAccentEnabled,
        lyricTranslationScale = st.lyricTranslationScale,
        smoothPlayPauseFade = st.smoothPlayPauseFade,
        playbackSpeed = st.playbackSpeed,
        playbackPitch = st.playbackPitch,
        linkPitchToSpeed = st.linkPitchToSpeed,
        playMode = st.playMode,
        preferredQuality = st.preferredQuality,
        currentQualityLabel = st.preferredQuality.label,
        showTranslation = st.showTranslation,
        showPhonetic = st.showPhonetic,
        lyricFontSize = st.lyricFontSize,
        motionOrientationPermissionEnabled = st.motionOrientationPermissionEnabled,
        audioHardwarePermissionEnabled = st.audioHardwarePermissionEnabled,
        lyricAlignment = st.lyricAlignment,
        lyricWordByWord = st.lyricWordByWord,
        lyricBlurEnabled = st.lyricBlurEnabled,
        lyricBlurIntensity = st.lyricBlurIntensity,
        lyricLineSpacing = st.lyricLineSpacing,
        lyricOffsetMs = st.lyricOffsetMs,
        lyricHighlightTheme = st.lyricHighlightTheme,
        lyricBackgroundDim = st.lyricBackgroundDim,
        lyricKeepScreenOn = st.lyricKeepScreenOn,
        sleepStopAfterCurrentSong = st.sleepStopAfterCurrentSong,
        climaxModeEnabled = st.climaxModeEnabled,
        crossfadeSeconds = st.crossfadeSeconds,
        manualSkipCrossfadeEnabled = st.manualSkipCrossfadeEnabled,
        volumeNormalization = st.volumeNormalization,
        wifiOnlyLossless = st.wifiOnlyLossless,
        pauseOnHeadsetDisconnect = st.pauseOnHeadsetDisconnect,
        allowPlayWithOtherApps = st.allowPlayWithOtherApps,
        audioFocusMode = st.audioFocusMode,
        wiredHeadsetControlEnabled = st.wiredHeadsetControlEnabled,
        swapHeadsetDoubleTripleClick = st.swapHeadsetDoubleTripleClick,
        headsetClickSensitivity = st.headsetClickSensitivity,
        autoPlayOnHeadsetConnect = st.autoPlayOnHeadsetConnect,
        autoPlayOnWiredConnect = st.autoPlayOnWiredConnect,
        autoPlayOnBluetoothConnect = st.autoPlayOnBluetoothConnect,
        bluetoothLyricOffsetEnabled = st.bluetoothLyricOffsetEnabled,
        bluetoothLyricOffsetMs = st.bluetoothLyricOffsetMs,
        isBluetoothAudioConnected = st.isBluetoothAudioConnected,
        isCarModeActive = st.isCarModeActive,
        carLyricOffsetMs = st.carLyricOffsetMs,
        autoPlayOnStartup = st.autoPlayOnStartup,
        personalFmAutoAppendEnabled = st.personalFmAutoAppendEnabled,
        recentQueues = remainingRecent,
        activeQueueId = "",
        activeQueueSourceKey = "",
        isPersonalFmQueue = false,
        errorEventId = st.errorEventId
    )
    lastWidgetSongId = ""
    SystemLyricBridge.updatePlaybackSnapshot(
        song = null,
        lyricData = com.concept.music.data.model.LyricData(),
        currentLyricIndex = -1,
        currentPositionMs = 0L,
        isPlaying = false,
        playMode = st.playMode
    )
    ConceptMusicWidgetUpdater.updateFromSong(
        context = getApplication(),
        song = null,
        isPlaying = false,
        clearLyrics = true
    )
    persistPlaybackStateAsync()
}

internal fun MusicPlayerViewModel.reorderQueueByMoodImpl(mode: String): String {
    val state = mutableState.value
    val currentQueue = state.playlistQueue
    if (currentQueue.size <= 2) return "队列曲目较少，无需重排"

    fun songEnergyScore(song: Song): Float {
        val durSec = (song.durationMs / 1000f).coerceAtLeast(60f)
        val climaxSpan = (song.effectiveClimaxEndMs - song.effectiveClimaxStartMs).coerceAtLeast(15_000L) / 1000f
        val density = (climaxSpan / durSec).coerceIn(0.08f, 0.45f)
        val fastBonus = if (durSec < 210f) 0.18f else if (durSec > 270f) -0.12f else 0f
        val hashVariance = ((song.hash.hashCode() and 0xFF) / 255f) * 0.15f
        return (density + fastBonus + hashVariance).coerceIn(0f, 1f)
    }

    var finalQueue = emptyList<Song>()
    mutableState.update { cur ->
        val currentSong = cur.currentSong
        val remaining = cur.playlistQueue.filter { it.id != currentSong?.id }
        val reorderedRemaining = when (mode) {
            "sleep" -> remaining.sortedByDescending { songEnergyScore(it) }
            "commute" -> remaining.sortedBy { songEnergyScore(it) }
            else -> {
                remaining.sortedWith(
                    compareBy<Song> { (songEnergyScore(it) * 10).toInt() }
                        .thenBy { it.artist }
                )
            }
        }
        val newQueue = if (currentSong != null) {
            listOf(currentSong) + reorderedRemaining
        } else {
            reorderedRemaining
        }
        val (updatedRecent, activeId) = syncActiveQueueInRecent(
            queue = newQueue,
            currentIndex = 0,
            currentActiveId = cur.activeQueueId,
            existingRecent = cur.recentQueues,
            isPersonalFm = cur.isPersonalFmQueue,
            sourceKey = cur.activeQueueSourceKey
        )
        finalQueue = newQueue
        cur.copy(
            playlistQueue = newQueue,
            currentIndex = 0,
            recentQueues = updatedRecent,
            activeQueueId = activeId
        )
    }
    nextShuffleIndex = -1
    persistPlaybackStateAsync()
    clearPrefetchedPlayerItems()
    prefetchNextSong(finalQueue, 0)

    return when (mode) {
        "sleep" -> "已开启「睡前渐缓」重排"
        "commute" -> "已开启「通勤渐燃」重排"
        else -> "已开启「声学漫游」重排"
    }
}

internal fun MusicPlayerViewModel.moveQueueItemImpl(fromIndex: Int, toIndex: Int) {
    if (fromIndex == toIndex) return
    var moved = false
    mutableState.update { cur ->
        val queue = cur.playlistQueue.toMutableList()
        if (fromIndex !in queue.indices || toIndex !in queue.indices) return@update cur
        val currentSongId = cur.currentSong?.id
        val item = queue.removeAt(fromIndex)
        queue.add(toIndex, item)
        val newCurrentIndex = if (currentSongId != null) {
            queue.indexOfFirst { it.id == currentSongId }.coerceAtLeast(0)
        } else cur.currentIndex
        moved = true
        cur.copy(
            playlistQueue = queue,
            currentIndex = newCurrentIndex
        )
    }
    if (!moved) return
    nextShuffleIndex = -1
    clearPrefetchedPlayerItems()
    queueReorderCommitJob?.cancel()
    queueReorderCommitJob = viewModelScope.launch {
        delay(220L)
        mutableState.update { cur ->
            val (updatedRecent, activeId) = syncActiveQueueInRecent(
                queue = cur.playlistQueue,
                currentIndex = cur.currentIndex,
                currentActiveId = cur.activeQueueId,
                existingRecent = cur.recentQueues,
                isPersonalFm = cur.isPersonalFmQueue,
                sourceKey = cur.activeQueueSourceKey
            )
            cur.copy(
                recentQueues = updatedRecent,
                activeQueueId = activeId
            )
        }
        val latest = mutableState.value
        persistPlaybackStateAsync()
        clearPrefetchedPlayerItems()
        prefetchNextSong(latest.playlistQueue, latest.currentIndex)
    }
}

internal fun MusicPlayerViewModel.clearPrefetchedPlayerItemsImpl() {
    prefetchedNextQueueIndex = -1
    prefetchedNextSongKey = ""
    prefetchedAccompanySourceByMediaId.clear()
    activePlayer?.let { player ->
        while (player.mediaItemCount > player.currentMediaItemIndex + 1) {
            player.removeMediaItem(player.mediaItemCount - 1)
        }
    }
}

internal fun MusicPlayerViewModel.prefetchNextSong(queue: List<Song>, currentIndex: Int) {
    prefetchJob?.cancel()
    carPrecacheJob?.cancel()
    if (queue.isEmpty()) return
    val st = mutableState.value
    if (st.sleepPendingStopAtTrackEnd && st.sleepTimerRemainingSec <= 0L) return
    val isPersonalFmTailAwaitingAppend = st.isPersonalFmQueue &&
        st.personalFmAutoAppendEnabled &&
        st.playMode == PlayMode.REPEAT_ALL &&
        currentIndex >= queue.lastIndex
    if (isPersonalFmTailAwaitingAppend) {
        clearPrefetchedPlayerItems()
        return
    }
    val nextIndex = getNextIndex(queue, currentIndex)
    if (nextIndex in queue.indices && nextIndex != currentIndex) {
        val nextSong = queue[nextIndex]
        val expectedCurrentSongId = queue.getOrNull(currentIndex)?.id
        val expectedAccompanyEnabled = st.accompanyModeEnabled
        prefetchJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val prefQuality = resolveNetworkAwarePreferredQuality(mutableState.value.preferredQuality)
                val useAccompany = expectedAccompanyEnabled && !nextSong.isLocalSong && !nextSong.isCloudSong
                val nextQuality = if (prefQuality in nextSong.effectiveQualities) {
                    prefQuality
                } else nextSong.highestQuality
                // 并发预解析下一首音源 URL、KRC 歌词与评论总数角标，自动切歌零延迟无空白闪烁
                val nextResult = coroutineScope {
                    val lyricDef = async {
                        try {
                            VipManager.lyric.getLyric(nextSong)
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            null
                        }
                    }
                    val commentCountDef = if (!nextSong.isLocalSong && VipManager.music.getFreshSongCommentCount(nextSong) == null) {
                        async {
                            try {
                                VipManager.music.fetchSongCommentCountResult(nextSong)
                            } catch (ce: kotlinx.coroutines.CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                                null
                            }
                        }
                    } else null
                    val playRes = if (useAccompany) {
                        try {
                            VipManager.music.resolvePlayback(nextSong, nextQuality, useAccompaniment = true)
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            VipManager.music.resolvePlayback(nextSong, nextQuality, useAccompaniment = false)
                        }
                    } else {
                        VipManager.music.resolvePlayback(nextSong, nextQuality, useAccompaniment = false)
                    }
                    lyricDef.await()
                    commentCountDef?.await()
                    playRes
                }

                withContext(Dispatchers.Main) {
                    val player = activePlayer ?: return@withContext
                    val stNow = mutableState.value
                    // 严格校验切回主线程时当前曲目、伴奏开关与队列项尚未变动，且播放器非空（防止暂停态清槽后误将下一首写入 index 0 错播）
                    if (player.mediaItemCount == 0 ||
                        (expectedCurrentSongId != null && stNow.currentSong?.id != expectedCurrentSongId) ||
                        stNow.accompanyModeEnabled != expectedAccompanyEnabled
                    ) {
                        return@withContext
                    }
                    if (nextResult.url.isNotBlank() &&
                        stNow.playMode != PlayMode.REPEAT_ONE &&
                        !(stNow.sleepPendingStopAtTrackEnd && stNow.sleepTimerRemainingSec <= 0L)
                    ) {
                        val nextMediaId = mediaId(nextSong)
                        val resolvedQuality = nextResult.actualQuality
                        val isTrulyHiRes = resolvedQuality == AudioQuality.HI_RES ||
                            (nextSong.isLocalSong && nextSong.isHiRes) ||
                            (nextSong.isCloudSong && nextSong.isHiRes) ||
                            (nextSong.isHiRes && nextSong.hashHiRes.isNotBlank() && !nextSong.hashHiRes.equals(nextSong.hash320, ignoreCase = true))
                        val resolvedNextSong = nextSong.copy(
                            playUrl = nextResult.url,
                            actualPlayQuality = resolvedQuality,
                            isLossless = nextSong.isLossless || resolvedQuality >= AudioQuality.LOSSLESS,
                            isHiRes = isTrulyHiRes,
                            bitrateKbps = nextResult.bitrateKbps,
                            fileSizeByte = nextResult.fileSizeByte,
                            climaxStartMs = nextResult.climaxStartMs.takeIf { it > 0L } ?: nextSong.climaxStartMs,
                            climaxEndMs = nextResult.climaxEndMs.takeIf { it > 0L } ?: nextSong.climaxEndMs
                        )
                        songsByMediaId[nextMediaId] = resolvedNextSong
                        val nextIsAccStream = nextResult.accompanySourceType != com.concept.music.data.kugou.AccompanySourceType.NONE
                        prefetchedAccompanySourceByMediaId.clear()
                        prefetchedAccompanySourceByMediaId[nextMediaId] = if (nextIsAccStream) {
                            nextResult.accompanySourceType
                        } else {
                            com.concept.music.data.kugou.AccompanySourceType.NONE
                        }
                        val nextCacheKey = AudioCacheManager.buildCacheKey(
                            hash = nextResult.resolvedHash.ifBlank { resolvedNextSong.hash },
                            qualityApiValue = resolvedQuality.apiValue,
                            isFreePart = nextResult.isFreePart,
                            isAccompaniment = nextIsAccStream
                        )
                        val nextExtras = android.os.Bundle().apply {
                            if (nextResult.isMultiTrackMkv) {
                                putBoolean(PlaybackCoordinator.EXTRA_IS_MULTITRACK_ACCOMPANY, true)
                            }
                            if (nextIsAccStream) {
                                putString(PlaybackCoordinator.EXTRA_ACCOMPANY_SOURCE_TYPE, nextResult.accompanySourceType.name)
                            }
                        }
                        val nextItem = MediaItem.Builder()
                            .setMediaId(nextMediaId)
                            .setUri(nextResult.url)
                            .setCustomCacheKey(nextCacheKey)
                            .setMediaMetadata(
                                MediaMetadata.Builder()
                                    .setTitle(nextSong.title)
                                    .setArtist(nextSong.artist)
                                    .setAlbumTitle(nextSong.album)
                                    .setArtworkUri(nextSong.coverUrl.takeIf { it.isNotBlank() }?.let(android.net.Uri::parse))
                                    .setUserRating(androidx.media3.common.HeartRating(nextSong.isFavorite))
                                    .setExtras(nextExtras)
                                    .build()
                            ).build()

                        while (player.currentMediaItemIndex > 6) {
                            player.removeMediaItem(0)
                        }
                        while (player.mediaItemCount > player.currentMediaItemIndex + 1) {
                            player.removeMediaItem(player.mediaItemCount - 1)
                        }
                        prefetchedNextQueueIndex = nextIndex
                        prefetchedNextSongKey = "${nextSong.id}_${nextSong.hash}"
                        if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                            ListenStatsCoordinator.registerSong(resolvedNextSong)
                        }
                        player.addMediaItem(nextItem)
                        if (playerOverride == null && !resolvedNextSong.isLocalSong) {
                            // 全端下一首音频流头预缓存入 SimpleCache：
                            // - 车机端保持 2~8MB 防隧道/地库断流预缓存；
                            // - 手机/平板端在 Wi-Fi/以太网下 4 秒后静默预缓存 512KB~1MB 实现 <30ms 秒切；
                            // - 手机/平板端处于蜂窝移动网络时自动跳过投机性流头预拉，避免频繁切歌或听完单曲停播浪费流量。
                            val precacheUrl = nextResult.url
                            val precacheKey = nextCacheKey
                            val isCar = com.concept.music.BuildConfig.IS_CAR_FLAVOR
                            val skipCellularSpeculativePrecache = !isCar &&
                                PlaybackCoordinator.isOnMeteredCellular(getApplication())
                            carPrecacheJob?.cancel()
                            if (!skipCellularSpeculativePrecache) {
                                val precacheDelayMs = if (isCar) 12_000L else 4_000L
                                val precacheLimit = when {
                                    isCar -> if (stNow.wifiOnlyLossless) 2L * 1024L * 1024L else 8L * 1024L * 1024L
                                    resolvedQuality >= AudioQuality.LOSSLESS -> 1024L * 1024L
                                    else -> 512L * 1024L
                                }
                                carPrecacheJob = viewModelScope.launch(Dispatchers.IO) {
                                    delay(precacheDelayMs)
                                    if (mutableState.value.isPlaying &&
                                        (isCar || !PlaybackCoordinator.isOnMeteredCellular(getApplication()))
                                    ) {
                                        AudioCacheManager.precacheAudioStream(
                                            context = getApplication(),
                                            url = precacheUrl,
                                            cacheKey = precacheKey,
                                            maxBytes = precacheLimit
                                        )
                                    }
                                }
                            }
                        }
                        if (playerOverride == null && !useAccompany) {
                            viewModelScope.launch(Dispatchers.IO) {
                                val warmCandidates = buildList {
                                    // IO 线程严禁调用会修改共享 nextShuffleIndex 的 getNextIndex，使用无副作用纯函数 peekNextIndex
                                    val secondIdx = peekNextIndex(queue, nextIndex)
                                    if (secondIdx in queue.indices && secondIdx != currentIndex && secondIdx != nextIndex) {
                                        add(queue[secondIdx])
                                    }
                                    val prevIdx = if (currentIndex - 1 < 0) queue.size - 1 else currentIndex - 1
                                    if (prevIdx in queue.indices && prevIdx != currentIndex && prevIdx != nextIndex) {
                                        add(queue[prevIdx])
                                    }
                                }
                                if (warmCandidates.isNotEmpty()) {
                                    runCatching { VipManager.music.prewarmSongsPlayback(warmCandidates, prefQuality, maxCount = 2) }
                                }
                            }
                        }
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // 静默忽略后台预载瞬态失败，切歌时走主链路兜底
            }
        }
    }
}

internal fun MusicPlayerViewModel.pushWidgetSongSnapshot(
    song: Song,
    queue: List<Song>,
    currentIndex: Int,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    clearLyrics: Boolean
) {
    if (playerOverride != null) return
    val next1 = if (queue.size > 1 && currentIndex in queue.indices) {
        queue[(currentIndex + 1) % queue.size].takeIf { it.id != song.id }
    } else null
    val next2 = if (queue.size > 2 && currentIndex in queue.indices) {
        queue[(currentIndex + 2) % queue.size].takeIf { it.id != song.id && it.id != next1?.id }
    } else null
    val playModeSnapshot = mutableState.value.playMode
    val appCtx = getApplication<Application>()
    // 下沉至 IO 线程查询喜欢歌单缓存并推送小组件快照，避免在主线程触发大歌单文件读取或线性扫描
    viewModelScope.launch(Dispatchers.IO) {
        val uid = runCatching { VipManager.accounts.state.value.currentId }.getOrNull()
        val cachedLiked = runCatching { VipManager.discoverCache.getLikedSongs(uid) }.getOrDefault(emptyList())
        val isLikedNow = if (cachedLiked.isNotEmpty()) {
            cachedLiked.any { com.concept.music.data.repository.isSameMusicTrack(it, song) }
        } else {
            song.isFavorite
        }
        ConceptMusicWidgetUpdater.updateFromSong(
            context = appCtx,
            song = song,
            nextSong1 = next1,
            nextSong2 = next2,
            isPlaying = isPlaying,
            isFavorite = isLikedNow,
            playMode = playModeSnapshot,
            positionMs = positionMs,
            durationMs = durationMs,
            clearLyrics = clearLyrics
        )
    }
}
