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

internal fun MusicPlayerViewModel.handleSongTransitionImpl(transitionedMediaId: String, reason: Int = Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
    val currentSong = mutableState.value.currentSong
    if (currentSong != null && currentSong.id == transitionedMediaId) {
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
                activePlayer?.pause()
                activePlayer?.volume = 1f
                PlaybackService.consumePendingTrackEndStop()
                mutableState.update {
                    it.copy(
                        isPlaying = false,
                        sleepPendingStopAtTrackEnd = false
                    )
                }
                updatePositionSnapshot(positionMs = mutablePositionFlow.value.positionMs, isPlaying = false)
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
            activePlayer?.pause()
            activePlayer?.volume = 1f
            PlaybackService.consumePendingTrackEndStop()
            mutableState.update {
                it.copy(
                    isPlaying = false,
                    sleepPendingStopAtTrackEnd = false
                )
            }
            updatePositionSnapshot(positionMs = mutablePositionFlow.value.positionMs, isPlaying = false)
            return
        }
    }

    val transitionedSong = songsByMediaId[transitionedMediaId]
        ?: mutableState.value.playlistQueue.find { it.id == transitionedMediaId }
        ?: return

    resolveJob?.cancel()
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
        cur.copy(
            loading = false,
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

internal fun MusicPlayerViewModel.restorePersistedPlaybackState() {
    val savedCover = runCatching {
        val raw = prefs.getString("cover_style", CoverStyle.VINYL.name) ?: CoverStyle.VINYL.name
        CoverStyle.valueOf(raw)
    }.getOrDefault(CoverStyle.VINYL)
    val savedBgStyle = runCatching {
        val rawBg = prefs.getString("player_bg_style", PlayerBackgroundStyle.COVER_BLUR.name)
            ?: PlayerBackgroundStyle.COVER_BLUR.name
        PlayerBackgroundStyle.valueOf(rawBg)
    }.getOrDefault(PlayerBackgroundStyle.COVER_BLUR)
    val savedDynamicAccent = prefs.getBoolean("dynamic_cover_accent_enabled", true)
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
    val savedHighlightTheme = runCatching {
        LyricHighlightTheme.valueOf(
            prefs.getString("lyric_highlight_theme", LyricHighlightTheme.ICE_BLUE.name)
                ?: LyricHighlightTheme.ICE_BLUE.name
        )
    }.getOrDefault(LyricHighlightTheme.ICE_BLUE)
    val savedBgDim = prefs.getFloat("lyric_bg_dim", 0.72f).takeIf { it.isFinite() }?.coerceIn(0.35f, 0.92f) ?: 0.72f
    val savedKeepScreenOn = prefs.getBoolean("lyric_keep_screen_on", true)

    val savedSleepStopAfterSong = prefs.getBoolean("sleep_stop_after_song_pref", false)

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
            playerBackgroundStyle = savedBgStyle,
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

private fun computeSettingsSignature(
    snapshot: PlayerUiState,
    persistedFocusMode: AudioFocusMode
): Int {
    val persistedAllowMix = persistedFocusMode != AudioFocusMode.EXCLUSIVE
    var h = snapshot.coverStyle.ordinal
    h = 31 * h + snapshot.playerBackgroundStyle.ordinal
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
                putString("player_bg_style", snap.playerBackgroundStyle.name)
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
 * 批量将一组歌曲加入「下一首播放」队列（按原顺序紧随当前正播歌曲之后插入，不打断当前正在播放的曲目）：
 * - 若目标批次包含队列中已存在的非当前正播曲目，会将其前移去重避免重复；
 * - 若当前播放队列为空，直接以该批次起播首曲。
 * 返回实际插入/排队的曲目数。
 */
internal fun MusicPlayerViewModel.playNextBatchImpl(songs: List<Song>): Int {
    val distinctBatch = songs.distinctBy { it.id }
    if (distinctBatch.isEmpty()) return 0
    val snapshot = mutableState.value
    if (snapshot.currentSong == null || snapshot.playlistQueue.isEmpty()) {
        playSong(distinctBatch.first(), distinctBatch)
        return distinctBatch.size
    }

    var insertedCount = 0
    var updatedQueue = emptyList<Song>()
    var updatedIdx = 0
    var targetShuffleNextIdx = -1
    var insertedListSnapshot: List<Song> = emptyList()

    mutableState.update { cur ->
        val currentId = cur.currentSong?.id
        val toInsert = distinctBatch.filter { it.id != currentId }
        if (toInsert.isEmpty()) return@update cur
        val insertIdSet = toInsert.mapTo(HashSet(toInsert.size)) { it.id }
        val queue = cur.playlistQueue.toMutableList()

        // 统计移除旧位置时对 currentIndex 的位移补偿
        var removedBeforeCurrent = 0
        val iter = queue.listIterator()
        var origIdx = 0
        while (iter.hasNext()) {
            val item = iter.next()
            if (item.id in insertIdSet && origIdx != cur.currentIndex) {
                iter.remove()
                if (origIdx < cur.currentIndex) removedBeforeCurrent++
            }
            origIdx++
        }

        val newCurrentIndex = (cur.currentIndex - removedBeforeCurrent)
            .coerceIn(0, (queue.size - 1).coerceAtLeast(0))
        val insertIndex = (newCurrentIndex + 1).coerceAtMost(queue.size)
        queue.addAll(insertIndex, toInsert)

        val (updatedRecent, activeId) = syncActiveQueueInRecent(
            queue = queue,
            currentIndex = newCurrentIndex,
            currentActiveId = cur.activeQueueId,
            existingRecent = cur.recentQueues,
            isPersonalFm = cur.isPersonalFmQueue,
            sourceKey = cur.activeQueueSourceKey
        )
        insertedCount = toInsert.size
        insertedListSnapshot = toInsert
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

    if (insertedCount <= 0) return 0
    nextShuffleIndex = targetShuffleNextIdx
    insertedListSnapshot.forEach { s -> songsByMediaId[mediaId(s)] = s }
    persistPlaybackStateAsync()
    clearPrefetchedPlayerItems()
    prefetchNextSong(updatedQueue, updatedIdx)
    return insertedCount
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
            prefetchJob?.cancel()
            carPrecacheJob?.cancel()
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
                cur.copy(
                    loading = false,
                    isPlaying = false,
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
        playerBackgroundStyle = st.playerBackgroundStyle,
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
        prefetchJob = viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val prefQuality = resolveNetworkAwarePreferredQuality(mutableState.value.preferredQuality)
                val useAccompany = mutableState.value.accompanyModeEnabled && !nextSong.isLocalSong
                val nextQuality = if (prefQuality in nextSong.effectiveQualities) {
                    prefQuality
                } else nextSong.highestQuality
                // 并发预解析下一首音源 URL、KRC 歌词与评论总数角标，自动切歌零延迟无空白闪烁
                val nextResult = coroutineScope {
                    val lyricDef = async {
                        runCatching { VipManager.lyric.getLyric(nextSong) }
                    }
                    val commentCountDef = if (!nextSong.isLocalSong && VipManager.music.getFreshSongCommentCount(nextSong) == null) {
                        async {
                            runCatching { VipManager.music.fetchSongCommentCountResult(nextSong) }
                        }
                    } else null
                    val playRes = VipManager.music.resolvePlayback(
                        nextSong,
                        nextQuality,
                        useAccompaniment = useAccompany
                    )
                    lyricDef.await()
                    commentCountDef?.await()
                    playRes
                }

                withContext(Dispatchers.Main) {
                    val player = activePlayer ?: return@withContext
                    val stNow = mutableState.value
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
                        val nextCacheKey = AudioCacheManager.buildCacheKey(
                            hash = nextResult.resolvedHash.ifBlank { resolvedNextSong.hash },
                            qualityApiValue = resolvedQuality.apiValue,
                            isFreePart = nextResult.isFreePart
                        )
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
