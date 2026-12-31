package com.concept.music.ui.viewmodel

import android.app.Application
import android.content.ComponentName
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongComment
import com.concept.music.data.vip.ListeningGradeManager
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AmbientSoundManager
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.service.AudioCacheManager
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.ConceptMusicWidgetUpdater
import com.concept.music.service.ListenStatsCoordinator
import com.concept.music.service.PlaybackCoordinator
import com.concept.music.service.AudioFocusMode
import com.concept.music.service.HeadsetClickSensitivity
import com.concept.music.service.PlaybackService
import com.concept.music.service.SystemLyricBridge
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.random.Random


internal fun MusicPlayerViewModel.playSongImpl(
    song: Song,
    queue: List<Song> = emptyList(),
    seekToPositionMs: Long = 0L,
    preserveListenSession: Boolean = false,
    isPersonalFm: Boolean = false,
    isStartupAutoResume: Boolean = false,
    queueSourceKey: String = "",
    qualityOverride: AudioQuality? = null,
    transientNotice: String? = null
) {
    accompanyProbeRequestSeq++
    accompanyProbeJob?.cancel()
    accompanyProbeJob = null
    prefetchedAccompanySourceByMediaId.clear()
    val isAutoSkipCall = pendingAutoSkipChain
    val autoSkipNotice = pendingAutoSkipNotice
    val effectiveNotice = transientNotice ?: autoSkipNotice
    val requestedSkipDir = pendingManualSkipDirection
    pendingAutoSkipChain = false
    pendingAutoSkipNotice = null
    pendingManualSkipDirection = 0
    if (!isAutoSkipCall) {
        lastManualSkipDirection = if (requestedSkipDir < 0) -1 else 1
        resetAutoSkipChain()
    }
    if (!isStartupAutoResume) {
        startupAutoPlayJob?.cancel()
        isPendingStartupAutoPlay = false
    }
    startupDeferredTasksJob?.cancel()
    val player = if (playerOverride != null) {
        playerOverride
    } else {
        val curCtrl = controller
        if (curCtrl == null || !curCtrl.isConnected) {
            if (curCtrl != null && !curCtrl.isConnected) {
                runCatching { curCtrl.removeListener(listener) }
                controller = null
            }
            connectMediaController(resetAttempts = true)
            null
        } else {
            curCtrl
        }
    } ?: run {
        isPendingStartupAutoPlay = false
        postError("播放器正在连接，请稍后重试")
        return
    }

    val list = (queue.ifEmpty { listOf(song) }).distinctBy { it.id }
    val index = list.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
    val userId = VipManager.accounts.state.value.currentId
    val effectiveSourceKey = queueSourceKey.trim().ifBlank {
        if (isPersonalFm) "personal_fm" else ""
    }
    val effectiveIsPersonalFm = isPersonalFm || effectiveSourceKey == "personal_fm"
    if (effectiveIsPersonalFm) {
        playedFmSongIdsInSession.add(song.id)
    } else {
        playedFmSongIdsInSession.clear()
    }

    if (activePlayingSong != null) {
        settleCurrentPlaybackSegment(
            state = "切换下一首",
            clearActiveSong = activePlayingSong?.id != song.id,
            notifySongCompleted = false
        )
    }

    resolveJob?.cancel()
    prefetchJob?.cancel()
    carPrecacheJob?.cancel()
    commentsJob?.cancel()
    commentCountJob?.cancel()
    commentCountConfirmedSongId = null
    commentCountNeedsRetry = false
    val preCachedPlayCommentCount = if (song.isLocalSong) {
        0
    } else {
        runCatching { VipManager.music.getSongCommentCount(song) }.getOrDefault(0)
    }
    queueReorderCommitJob?.cancel()
    personalFmTailRefillJob?.cancel()
    personalFmTailRefillJob = null
    playPauseFadeJob?.cancel()
    isPausingWithFade = false
    nextShuffleIndex = -1
    lastClimaxSkipSongId = ""
    pendingSeekPositionMs = -1L

    val initialPrefQuality = qualityOverride ?: mutableState.value.preferredQuality
    val initialPlayQuality = if (qualityOverride != null) {
        qualityOverride
    } else if (initialPrefQuality in song.effectiveQualities) {
        initialPrefQuality
    } else {
        song.highestQuality
    }
    val initialQualityLabel = if (song.isLocalSong) {
        formatLocalQualityCapsule(song)
    } else {
        when (initialPlayQuality) {
            AudioQuality.HI_RES -> "Hi-Res"
            AudioQuality.LOSSLESS -> "SQ 无损"
            AudioQuality.HIGH -> "高品 320K"
            AudioQuality.STANDARD -> "标准 128K"
        }
    }

    list.forEach { queued -> songsByMediaId[mediaId(queued)] = queued }
    if (songsByMediaId.size > maxOf(list.size * 2, 1024)) {
        val activeIds = HashSet<String>(list.size + 2)
        list.forEach { activeIds.add(mediaId(it)) }
        mutableState.value.currentSong?.let { activeIds.add(mediaId(it)) }
        val iter = songsByMediaId.keys.iterator()
        while (iter.hasNext()) {
            if (iter.next() !in activeIds) iter.remove()
        }
    }

    updatePositionSnapshot(
        positionMs = seekToPositionMs,
        durationMs = song.durationMs,
        bufferedPositionMs = 0L,
        isPlaying = true
    )
    mutableState.update { cur ->
        val (updatedRecentQueues, newActiveQueueId) = if (isStartupAutoResume) {
            // 冷启动自动续播跳过主线程最近队列血缘集合扫描，交由后台队列恢复协程延后在 IO 线程归并
            cur.recentQueues to cur.activeQueueId
        } else {
            syncActiveQueueInRecent(
                queue = list,
                currentIndex = index,
                currentActiveId = cur.activeQueueId,
                existingRecent = cur.recentQueues,
                isPersonalFm = effectiveIsPersonalFm,
                sourceKey = effectiveSourceKey
            )
        }
        val localOrCloudDropsAccompany = cur.accompanyModeEnabled && (song.isLocalSong || song.isCloudSong)
        if (localOrCloudDropsAccompany) {
            PlaybackCoordinator.accompanyModeEnabledSnapshot = false
        }
        val finalPlayNotice = effectiveNotice ?: if (localOrCloudDropsAccompany) {
            "《${song.title}》为本地/云盘歌曲，暂无云端伴奏，已播放原唱"
        } else null
        cur.copy(
            loading = true,
            error = finalPlayNotice,
            errorEventId = if (finalPlayNotice != null) nextErrorEventId(cur.errorEventId) else cur.errorEventId,
            accompanyModeEnabled = if (localOrCloudDropsAccompany) false else cur.accompanyModeEnabled,
            accompanyProbing = false,
            accompanySourceType = if (localOrCloudDropsAccompany) com.concept.music.data.kugou.AccompanySourceType.NONE else cur.accompanySourceType,
            playlistQueue = list,
            currentIndex = index,
            recentQueues = updatedRecentQueues,
            activeQueueId = newActiveQueueId,
            activeQueueSourceKey = effectiveSourceKey,
            isPersonalFmQueue = effectiveIsPersonalFm,
            currentSong = song,
            currentPositionMs = seekToPositionMs,
            durationMs = song.durationMs,
            currentQualityLabel = initialQualityLabel,
            isPlaying = true,
            climaxUnlockedForCurrentSong = false,
            songDetail = VipManager.music.songDetail(song),
            commentTargetSong = null,
            comments = emptyList(),
            commentsLoading = false,
            commentsPage = 1,
            commentsHasMore = true,
            commentCount = preCachedPlayCommentCount
        )
    }
    startProgressUpdates()
    if (effectiveIsPersonalFm) {
        maybeTriggerPersonalFmInfiniteRefill(
            queue = list,
            currentIndex = index,
            isPersonalFm = true,
            forceAtTail = index >= list.lastIndex
        )
    }
    if (!isStartupAutoResume) {
        loadLyric(song)
        refreshCurrentSongCommentCountImpl(song, delayMs = if (preCachedPlayCommentCount > 0) 200L else 0L)
        persistPlaybackStateAsync()
        lastWidgetSongId = song.id
        val curAfter = mutableState.value
        pushWidgetSongSnapshot(
            song = song,
            queue = curAfter.playlistQueue,
            currentIndex = curAfter.currentIndex,
            isPlaying = true,
            positionMs = seekToPositionMs,
            durationMs = song.durationMs,
            clearLyrics = true
        )
    } else {
        // 冷启动续播优先抢占全部主线程与 IO 带宽给音频起播，歌词与小组件快照紧随 player.play() 后下发
        PlaybackCoordinator.syncQueueSnapshot(list, index, mutableState.value.playMode.name)
    }
    PlaybackService.clearViewModelTrackEndStopAck()

    resolveJob = viewModelScope.launch {
        try {
            val prefQuality = qualityOverride ?: resolveNetworkAwarePreferredQuality(mutableState.value.preferredQuality)
            var useAccompany = mutableState.value.accompanyModeEnabled && !song.isLocalSong && !song.isCloudSong
            val playQuality = if (qualityOverride != null) {
                qualityOverride
            } else if (prefQuality in song.effectiveQualities) {
                prefQuality
            } else {
                song.highestQuality
            }
            val cachedStartupResult = if (isStartupAutoResume && !useAccompany && qualityOverride == null && playerOverride == null) {
                withContext(Dispatchers.IO) {
                    tryBuildFullyCachedStartupResult(
                        song = song,
                        preferredQuality = playQuality,
                        seekPositionMs = seekToPositionMs
                    )
                }
            } else null
            val playbackResult = if (useAccompany) {
                val accResult = withContext(Dispatchers.IO) {
                    try {
                        VipManager.music.resolvePlayback(song, playQuality, useAccompaniment = true)
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        null
                    }
                }
                if (accResult != null && accResult.url.isNotBlank() &&
                    accResult.accompanySourceType != com.concept.music.data.kugou.AccompanySourceType.NONE
                ) {
                    accResult
                } else {
                    // 云端三层均无高质伴奏：保持曲目播放不中断、自动退回本首原唱并给出明确无伴奏提示
                    useAccompany = false
                    PlaybackCoordinator.accompanyModeEnabledSnapshot = false
                    mutableState.update { cur ->
                        cur.copy(
                            accompanyModeEnabled = false,
                            accompanyProbing = false,
                            accompanySourceType = com.concept.music.data.kugou.AccompanySourceType.NONE,
                            error = "《${song.title}》暂无云端伴奏，已切换回原唱",
                            errorEventId = nextErrorEventId(cur.errorEventId)
                        )
                    }
                    VipManager.music.resolvePlayback(song, playQuality, useAccompaniment = false)
                }
            } else {
                cachedStartupResult
                    ?: VipManager.music.resolvePlayback(song, playQuality, useAccompaniment = false)
            }
            val url = playbackResult.url.takeIf { it.startsWith("http") }
                ?: song.playUrl.takeIf { it.startsWith("http") }
                ?: playbackResult.url
            if (url.isBlank()) {
                throw IllegalStateException("该歌曲暂未获取到播放链接")
            }
            if (lastErrorRetrySongId != song.id) {
                lastErrorRetrySongId = ""
                errorRecoveryAttemptsForSong = 0
                lastErrorRecoveryQuality = null
            }

            if (VipManager.accounts.state.value.currentId != userId) {
                isPendingStartupAutoPlay = false
                return@launch
            }

            val buildPreparedPayload = {
                val rQuality = playbackResult.actualQuality
                val fullQualities = (song.effectiveQualities + rQuality).let { qList ->
                    val full = qList.toMutableList()
                    if (rQuality >= AudioQuality.HIGH && AudioQuality.HIGH !in full) full.add(AudioQuality.HIGH)
                    if (rQuality >= AudioQuality.LOSSLESS && AudioQuality.LOSSLESS !in full) full.add(AudioQuality.LOSSLESS)
                    if (rQuality == AudioQuality.HI_RES && AudioQuality.HI_RES !in full) full.add(AudioQuality.HI_RES)
                    if (AudioQuality.STANDARD !in full) full.add(AudioQuality.STANDARD)
                    full.distinct().sortedBy { it.ordinal }
                }
                val isTrulyHiRes = rQuality == AudioQuality.HI_RES ||
                    (song.isLocalSong && song.isHiRes) ||
                    (song.isCloudSong && song.isHiRes) ||
                    (song.isHiRes && song.hashHiRes.isNotBlank() && !song.hashHiRes.equals(song.hash320, ignoreCase = true))
                val sanitizedQualities = if (song.isLocalSong) {
                    listOf(rQuality)
                } else if (!isTrulyHiRes) {
                    fullQualities.filter { it != AudioQuality.HI_RES }.ifEmpty { listOf(AudioQuality.STANDARD) }
                } else fullQualities

                val rSong = song.copy(
                    playUrl = url,
                    actualPlayQuality = rQuality,
                    availableQualities = sanitizedQualities,
                    isLossless = song.isLossless || rQuality >= AudioQuality.LOSSLESS,
                    isHiRes = isTrulyHiRes,
                    bitrateKbps = playbackResult.bitrateKbps,
                    fileSizeByte = playbackResult.fileSizeByte,
                    climaxStartMs = playbackResult.climaxStartMs.takeIf { it > 0L } ?: song.climaxStartMs,
                    climaxEndMs = playbackResult.climaxEndMs.takeIf { it > 0L } ?: song.climaxEndMs
                )
                val mId = mediaId(rSong)
                val isAccStream = playbackResult.accompanySourceType != com.concept.music.data.kugou.AccompanySourceType.NONE
                val sCacheKey = AudioCacheManager.buildCacheKey(
                    hash = playbackResult.resolvedHash.ifBlank { rSong.hash },
                    qualityApiValue = rQuality.apiValue,
                    isFreePart = playbackResult.isFreePart,
                    isAccompaniment = isAccStream
                )
                val metaExtras = android.os.Bundle().apply {
                    if (playbackResult.isMultiTrackMkv) {
                        putBoolean(PlaybackCoordinator.EXTRA_IS_MULTITRACK_ACCOMPANY, true)
                    }
                    if (isAccStream) {
                        putString(PlaybackCoordinator.EXTRA_ACCOMPANY_SOURCE_TYPE, playbackResult.accompanySourceType.name)
                    }
                }
                val mItem = MediaItem.Builder()
                    .setMediaId(mId)
                    .setUri(url)
                    .setCustomCacheKey(sCacheKey)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(rSong.title)
                            .setArtist(rSong.artist)
                            .setAlbumTitle(rSong.album)
                            .setArtworkUri(rSong.coverUrl.takeIf { it.isNotBlank() }?.let(android.net.Uri::parse))
                            .setUserRating(
                                androidx.media3.common.HeartRating(
                                    rSong.isFavorite || (
                                        com.concept.music.service.SystemLyricBridge.currentSongSnapshot?.id == rSong.id &&
                                            PlaybackCoordinator.currentSongFavoriteSnapshot
                                        )
                                )
                            )
                            .setExtras(metaExtras)
                            .build()
                    ).build()
                ListenStatsCoordinator.registerSongs(list)
                ListenStatsCoordinator.prepareMediaItemLoad(rSong, preserveSession = preserveListenSession)
                Triple(rSong, mItem, sCacheKey)
            }

            val (resolvedSong, item, streamCacheKey) = buildPreparedPayload()
            lastPlayingStreamCacheKey = streamCacheKey
            val resolvedQuality = resolvedSong.actualPlayQuality ?: playQuality
            val mediaId = item.mediaId
            list.forEach { queued -> songsByMediaId[mediaId(queued)] = queued }
    if (songsByMediaId.size > maxOf(list.size * 2, 1024)) {
        val activeIds = HashSet<String>(list.size + 2)
        list.forEach { activeIds.add(mediaId(it)) }
        mutableState.value.currentSong?.let { activeIds.add(mediaId(it)) }
        val iter = songsByMediaId.keys.iterator()
        while (iter.hasNext()) {
            if (iter.next() !in activeIds) iter.remove()
        }
    }
            songsByMediaId[mediaId] = resolvedSong

            val targetSeekMs = if (seekToPositionMs > 0L) {
                seekToPositionMs
            } else if (mutableState.value.climaxModeEnabled) {
                resolvedSong.effectiveClimaxStartMs
            } else 0L

            val willUseManualCrossfade = playerOverride == null &&
                com.concept.music.service.CrossfadePolicy.shouldTriggerManualSkipCrossfade(
                    manualSkipEnabled = mutableState.value.manualSkipCrossfadeEnabled,
                    isPrimaryActivelyPlaying = player.isPlaying,
                    currentMediaId = player.currentMediaItem?.mediaId,
                    targetMediaId = item.mediaId,
                    startPositionMs = targetSeekMs,
                    climaxModeEnabled = mutableState.value.climaxModeEnabled
                )
            markDispatchedMediaId(item.mediaId)
            if (targetSeekMs > 0L) {
                player.setMediaItem(item, targetSeekMs)
            } else {
                player.setMediaItem(item)
            }
            player.repeatMode = if (mutableState.value.playMode == PlayMode.REPEAT_ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            AmbientSoundManager.prepareForAppMusicPlayback()
            // 通过 DSP 底层样本级平滑淡入（40–120ms Raised-Cosine）替代跨进程 5 步 MediaController.setVolume 轮询，彻底消除冷启动/断点起播爆音；
            // 若手动切歌交叉已激活并切换不同曲目，则由 DualDeckCrossfadePlayer 执行 1.0s 等功率淡入，跳过重复 antiPop
            val shouldUseDspAntiPopFade = playerOverride == null &&
                mutableState.value.smoothPlayPauseFade &&
                !willUseManualCrossfade &&
                !(mutableState.value.climaxModeEnabled && seekToPositionMs == 0L)
            if (shouldUseDspAntiPopFade) {
                AudioEffectManager.requestAntiPopFadeIn(durationMs = if (isStartupAutoResume) 96 else 64)
            }
            isSwitchingAccompanyStream = false
            player.prepare()
            if (mutableState.value.climaxModeEnabled && seekToPositionMs == 0L) {
                triggerClimaxSmoothFadeIn()
            } else {
                player.volume = 1f
            }
            isPendingStartupAutoPlay = false
            player.play()
            if (player.playbackState == Player.STATE_READY && (player.isPlaying || player.playWhenReady)) {
                resetAutoSkipChain()
            }
            if (!resolvedSong.isLocalSong && url.startsWith("http", ignoreCase = true) && !useAccompany && playerOverride == null) {
                persistLastResolvedStartupTrack(
                    songId = resolvedSong.id,
                    url = url,
                    resolvedHash = playbackResult.resolvedHash.ifBlank { resolvedSong.hash },
                    quality = resolvedQuality,
                    cacheKey = streamCacheKey,
                    isFreePart = playbackResult.isFreePart,
                    bitrateKbps = playbackResult.bitrateKbps,
                    fileSizeByte = playbackResult.fileSizeByte,
                    climaxStartMs = resolvedSong.climaxStartMs,
                    climaxEndMs = resolvedSong.climaxEndMs
                )
            }

            val qualityLabel = if (resolvedSong.isLocalSong) {
                formatLocalQualityCapsule(resolvedSong)
            } else {
                when (resolvedQuality) {
                    AudioQuality.HI_RES -> "Hi-Res" + (if (playbackResult.bitrateKbps > 0) " ${playbackResult.bitrateKbps}k" else "")
                    AudioQuality.LOSSLESS -> "SQ 无损" + (if (playbackResult.bitrateKbps > 0) " ${playbackResult.bitrateKbps}k" else "")
                    AudioQuality.HIGH -> "高品 320K"
                    AudioQuality.STANDARD -> "标准 128K"
                }
            }

            val stillBuffering = playerOverride == null &&
                player.playbackState != Player.STATE_READY &&
                player.playbackState != Player.STATE_ENDED
            val nextIsPlaying = resolveEffectiveIsPlaying(player, isResolving = false) || mutableState.value.isPlaying
            updatePositionSnapshot(
                positionMs = targetSeekMs,
                durationMs = resolvedSong.durationMs,
                bufferedPositionMs = 0L,
                isPlaying = nextIsPlaying
            )
            // 原子基于最新 cur.playlistQueue 替换 resolvedSong，彻底杜绝 resolveJob 覆写并发追加进来的 FM/分页新歌
            mutableState.update { cur ->
                val mergedQueue = cur.playlistQueue.map { if (it.id == resolvedSong.id) resolvedSong else it }
                val safeIdx = mergedQueue.indexOfFirst { it.id == resolvedSong.id }.takeIf { it >= 0 } ?: cur.currentIndex
                cur.copy(
                    loading = stillBuffering,
                    currentSong = resolvedSong,
                    playlistQueue = mergedQueue,
                    currentIndex = safeIdx,
                    currentPositionMs = targetSeekMs,
                    currentQualityLabel = qualityLabel,
                    isPlaying = nextIsPlaying,
                    accompanySourceType = if (useAccompany) playbackResult.accompanySourceType else com.concept.music.data.kugou.AccompanySourceType.NONE,
                    songDetail = VipManager.music.songDetail(resolvedSong)
                )
            }

            val latestAfterResolve = mutableState.value
            if (isStartupAutoResume && playerOverride == null) {
                // 音频起播指令已送入 ExoPlayer 后再异步拉取歌词与更新小组件；评论、下一首预取与缓存统计延后至起播稳态 2.5~3 秒后错峰执行
                loadLyric(resolvedSong)
                lastWidgetSongId = resolvedSong.id
                pushWidgetSongSnapshot(
                    song = resolvedSong,
                    queue = latestAfterResolve.playlistQueue,
                    currentIndex = latestAfterResolve.currentIndex,
                    isPlaying = true,
                    positionMs = targetSeekMs,
                    durationMs = resolvedSong.durationMs,
                    clearLyrics = true
                )
                AudioCacheManager.scheduleDeferredCacheSizeRefresh(getApplication(), delayMs = 3_000L)
                val targetSongId = resolvedSong.id
                startupDeferredTasksJob?.cancel()
                startupDeferredTasksJob = viewModelScope.launch {
                    delay(600L)
                    if (mutableState.value.currentSong?.id == targetSongId &&
                        !resolvedSong.isLocalSong &&
                        mutableState.value.commentCount <= 0
                    ) {
                        refreshCurrentSongCommentCountImpl(resolvedSong, delayMs = 0L)
                    }
                    delay(1_900L)
                    if (mutableState.value.currentSong?.id == targetSongId) {
                        val stNow = mutableState.value
                        prefetchNextSong(stNow.playlistQueue, stNow.currentIndex)
                    }
                }
            } else {
                if (isStartupAutoResume) {
                    loadLyric(resolvedSong)
                    if (!resolvedSong.isLocalSong && mutableState.value.commentCount <= 0) {
                        refreshCurrentSongCommentCountImpl(resolvedSong, delayMs = 0L)
                    }
                }
                prefetchNextSong(latestAfterResolve.playlistQueue, latestAfterResolve.currentIndex)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            isPendingStartupAutoPlay = false
            if (tryAutoSkipUnavailableSong(song, e, e.message)) {
                return@launch
            }
            postError(
                message = e.message ?: "无法获取歌曲播放地址",
                loading = false,
                isPlaying = false
            )
            updatePositionSnapshot(positionMs = mutablePositionFlow.value.positionMs, isPlaying = false)
        }
    }
}

internal fun MusicPlayerViewModel.formatLocalQualityCapsule(song: Song): String {
    val track = runCatching { VipManager.localMusic.findTrackBySongId(song.id) }.getOrNull()
    if (track != null) return track.playerQualityCapsuleLabel
    val fmt = song.localFormat.uppercase(java.util.Locale.ROOT).ifBlank { "LOCAL" }
    val sr = if (song.sampleRateHz > 0) {
        com.concept.music.data.model.LocalMusicQueryEngine.formatSampleRateShort(song.sampleRateHz)
    } else ""
    return when {
        song.isHiRes -> when {
            sr.isNotBlank() && song.bitDepth > 0 -> "Hi-Res $sr/${song.bitDepth}bit"
            sr.isNotBlank() -> "Hi-Res $sr"
            else -> "Hi-Res $fmt"
        }
        song.isLossless -> when {
            song.bitrateKbps > 0 -> "$fmt ${song.bitrateKbps}k"
            sr.isNotBlank() -> "$fmt $sr"
            else -> "$fmt 无损"
        }
        song.bitrateKbps > 0 -> "$fmt ${song.bitrateKbps}k"
        else -> fmt
    }
}

/**
 * 为当前正在播放的歌曲强制重新加载歌词（例如刚为本地歌曲手动绑定独立 .lrc/.krc 文件或导入独立歌词目录后）。
 */
internal fun MusicPlayerViewModel.reloadCurrentSongLyricImpl(targetSongId: String? = null) {
    val active = mutableState.value.currentSong ?: return
    if (targetSongId != null && active.id != targetSongId && active.id.removePrefix("local_") != targetSongId.removePrefix("local_")) {
        return
    }
    VipManager.lyric.invalidateSongCache(active.id)
    loadLyric(active)
}

internal fun MusicPlayerViewModel.loadLyric(song: Song) {
    lyricJob?.cancel()
    lyricJob = viewModelScope.launch {
        mutableState.update { cur ->
            cur.copy(
                lyricLoading = true,
                currentLyric = LyricData(),
                currentLyricIndex = -1
            )
        }
        try {
            val data = VipManager.lyric.getLyric(song)
            if (mutableState.value.currentSong?.id == song.id) {
                mutableState.update { cur ->
                    if (cur.currentSong?.id != song.id) cur
                    else cur.copy(
                        lyricLoading = false,
                        currentLyric = data
                    )
                }
                val curPos = currentSmoothPositionMs()
                updateLyricIndex(curPos)
                val latest = mutableState.value
                val adjustedPos = (curPos + latest.effectiveLyricOffsetMs).coerceAtLeast(0L)
                SystemLyricBridge.updatePlaybackSnapshot(
                    song = song,
                    lyricData = data,
                    currentLyricIndex = latest.currentLyricIndex,
                    currentPositionMs = adjustedPos,
                    isPlaying = latest.isPlaying,
                    playMode = latest.playMode
                )
                PlaybackService.notifyCarAvrcpLyricDataUpdated()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            mutableState.update { cur ->
                if (cur.currentSong?.id != song.id) cur
                else cur.copy(
                    lyricLoading = false,
                    currentLyric = LyricData()
                )
            }
        }
    }
}


internal fun MusicPlayerViewModel.syncPlayerImpl() {
    val player = activePlayer ?: return
    val mediaId = player.currentMediaItem?.mediaId
    var song = mutableState.value.currentSong
    val isResolving = resolveJob?.isActive == true
    val hasMedia = player.mediaItemCount > 0

    // 若刚向服务端派发 setMediaItem / seekTo(nextMediaIndex, 0L)，在 650ms 确认宽限窗内忽略在途旧 mediaId 的回弹对齐
    val pendingTargetId = pendingDispatchedMediaId
    if (pendingTargetId != null) {
        val ageMs = safeElapsedRealtime() - pendingDispatchedAtElapsedMs
        if (mediaId == pendingTargetId || ageMs < 0L || ageMs > 650L) {
            pendingDispatchedMediaId = null
            pendingDispatchedAtElapsedMs = 0L
        }
    }
    val awaitingDispatchedTarget = pendingDispatchedMediaId != null &&
        pendingDispatchedMediaId == song?.id &&
        mediaId != pendingDispatchedMediaId

    // 当后台存活服务已装载/播放与当前 UI 不同的曲目（例如 Activity 重建复用后台 PlaybackService），
    // 优先按 mediaId 对齐 currentSong 与 currentIndex，并取消过时的冷启动乐观续播覆盖。
    if (!isResolving && !awaitingDispatchedTarget && hasMedia && !mediaId.isNullOrBlank() && song?.id != mediaId) {
        val alignedSong = songsByMediaId[mediaId]
            ?: mutableState.value.playlistQueue.firstOrNull { it.id == mediaId }
        if (alignedSong != null) {
            startupAutoPlayJob?.cancel()
            isPendingStartupAutoPlay = false
            hasTriggeredStartupAutoPlay = true
            commentsJob?.cancel()
            commentCountJob?.cancel()
            commentCountConfirmedSongId = null
            commentCountNeedsRetry = false
            val preCachedAlignedCount = if (alignedSong.isLocalSong) {
                0
            } else {
                runCatching { VipManager.music.getSongCommentCount(alignedSong) }.getOrDefault(0)
            }
            val alignedAccSource = player.currentMediaItem?.mediaMetadata?.extras
                ?.getString(PlaybackCoordinator.EXTRA_ACCOMPANY_SOURCE_TYPE)
                ?.let { raw -> runCatching { com.concept.music.data.kugou.AccompanySourceType.valueOf(raw) }.getOrNull() }
                ?: com.concept.music.data.kugou.AccompanySourceType.NONE
            val alignedHasAccompany = alignedAccSource != com.concept.music.data.kugou.AccompanySourceType.NONE
            PlaybackCoordinator.accompanyModeEnabledSnapshot = alignedHasAccompany
            var alignedQueueSnapshot = emptyList<Song>()
            var alignedIdxSnapshot = 0
            mutableState.update { cur ->
                val existingIdx = cur.playlistQueue.indexOfFirst { it.id == alignedSong.id }
                val alignedQueue = if (existingIdx >= 0) cur.playlistQueue else listOf(alignedSong) + cur.playlistQueue
                val alignedIdx = if (existingIdx >= 0) existingIdx else 0
                alignedQueueSnapshot = alignedQueue
                alignedIdxSnapshot = alignedIdx
                cur.copy(
                    currentSong = alignedSong,
                    playlistQueue = alignedQueue,
                    currentIndex = alignedIdx,
                    durationMs = alignedSong.durationMs,
                    accompanyModeEnabled = alignedHasAccompany,
                    accompanyProbing = false,
                    accompanySourceType = alignedAccSource,
                    songDetail = VipManager.music.songDetail(alignedSong),
                    commentTargetSong = null,
                    comments = emptyList(),
                    commentsLoading = false,
                    commentsPage = 1,
                    commentsHasMore = true,
                    commentCount = preCachedAlignedCount
                )
            }
            song = alignedSong
            pendingFastSwitchFinalizeMediaId = null
            prefetchedNextQueueIndex = -1
            prefetchedNextSongKey = ""
            prefetchedAccompanySourceByMediaId.clear()
            loadLyric(alignedSong)
            refreshCurrentSongCommentCountImpl(alignedSong, delayMs = if (preCachedAlignedCount > 0) 200L else 0L)
            if ((playerOverride == null || allowPrefetchedFastSwitchForTest) &&
                player.mediaItemCount <= player.currentMediaItemIndex + 1 &&
                alignedQueueSnapshot.size > 1
            ) {
                prefetchNextSong(alignedQueueSnapshot, alignedIdxSnapshot)
            }
        } else if (player.isPlaying || player.playWhenReady) {
            startupAutoPlayJob?.cancel()
            isPendingStartupAutoPlay = false
            hasTriggeredStartupAutoPlay = true
        }
    }

    val isBufferingWithPlayIntent = !isPausingWithFade && hasMedia && player.playbackState == Player.STATE_BUFFERING && player.playWhenReady
    val isAudiblyPlaying = !isResolving && !isPausingWithFade && hasMedia && player.isPlaying

    if (song != null && isAudiblyPlaying) {
        if (recordedMediaId != mediaId || activePlayingSong?.id != song.id) {
            if (activePlayingSong != null && activePlayingSong?.id != song.id) {
                settleCurrentPlaybackSegment(
                    state = "切换下一首",
                    clearActiveSong = true,
                    notifySongCompleted = false
                )
            }
            startNewPlaybackSegment(song, mediaId, recordHistory = true)
        } else if (!csccSegmentOpen) {
            startNewPlaybackSegment(song, mediaId, recordHistory = false)
        } else {
            val nowElapsed = safeElapsedRealtime()
            if (lastAccumulateTickMs == 0L) {
                lastAccumulateTickMs = nowElapsed
            } else {
                accumulateActiveSlice(nowElapsed)
            }
            if (lastRecordTimestamp == 0L) {
                lastRecordTimestamp = nowElapsed
            } else {
                flushGradePlaybackSeconds(nowElapsed, song)
            }
        }
    } else if (activePlayingSong != null) {
        val nowElapsed = safeElapsedRealtime()
        accumulateActiveSlice(nowElapsed)
        flushGradePlaybackSeconds(nowElapsed, activePlayingSong)
        lastAccumulateTickMs = 0L
        lastRecordTimestamp = 0L
        if (!isResolving && !isBufferingWithPlayIntent && (!player.isPlaying || isPausingWithFade)) {
            settleCurrentPlaybackSegment(
                state = "手动停止",
                clearActiveSong = false,
                notifySongCompleted = false
            )
        }
    }

    val isWaitingStartup = isPendingStartupAutoPlay
    val rawPlayerPos = if (isResolving || isWaitingStartup || !hasMedia) {
        mutablePositionFlow.value.positionMs.takeIf { it > 0L } ?: mutableState.value.currentPositionMs
    } else {
        player.currentPosition.coerceAtLeast(0)
    }
    val nowElapsed = safeElapsedRealtime()
    val pendingSeekAgeMs = nowElapsed - pendingSeekElapsedMs
    val maxPendingSeekHoldMs = if (player.playbackState == Player.STATE_BUFFERING) 2_000L else 650L
    val pos = if (!isResolving && !isWaitingStartup && pendingSeekPositionMs >= 0L && pendingSeekAgeMs in 0L..maxPendingSeekHoldMs) {
        if (kotlin.math.abs(rawPlayerPos - pendingSeekPositionMs) <= 600L && player.playbackState == Player.STATE_READY) {
            val settled = rawPlayerPos
            pendingSeekPositionMs = -1L
            settled
        } else {
            pendingSeekPositionMs
        }
    } else {
        if (pendingSeekPositionMs >= 0L && pendingSeekAgeMs > maxPendingSeekHoldMs) pendingSeekPositionMs = -1L
        rawPlayerPos
    }
    val dur = if (isResolving || isWaitingStartup || !hasMedia) (song?.durationMs ?: 0L) else (player.duration.takeIf { it > 0 } ?: song?.durationMs ?: 0L)
    val buf = if (isResolving || isWaitingStartup || !hasMedia) 0L else player.bufferedPosition.coerceAtLeast(0)
    val isPlayingNow = resolveEffectiveIsPlaying(player, isResolving)

    if (song != null && isAudiblyPlaying && csccSegmentOpen) {
        val remainTrackForCheckpoint = if (dur > 0L) (dur - pos) else Long.MAX_VALUE
        // 官方 CSCC 10048 以 start/end 携带真实 duration 毫秒数计账（且单段上限 <= 300s）：
        // 将曲中检查点从 60s 放宽至 180s（常规 3~3.5 分钟歌曲合并为起播+播完单次上报，长曲/串烧每 3 分钟防丢结算），
        // 暂停/切歌/循环/退出仍即时结算，大幅降低蜂窝射频 RRC 尾态驻留功耗。
        if (currentEffectivePlayedMs() >= 180_000L && remainTrackForCheckpoint >= 30_000L) {
            settleCurrentPlaybackSegment(
                state = "完整播放",
                clearActiveSong = false,
                notifySongCompleted = false
            )
            startNewPlaybackSegment(song, mediaId, recordHistory = false)
        }
    }

    val st = mutableState.value
    updatePositionSnapshot(
        positionMs = pos,
        durationMs = dur,
        bufferedPositionMs = buf,
        isPlaying = isPlayingNow,
        playbackSpeed = st.playbackSpeed
    )

    val songChangedForWidget = song != null && song.id != lastWidgetSongId
    if (st.isPlaying != isPlayingNow) {
        AmbientSoundManager.onMusicPlayStateChanged(isPlayingNow)
    }
    if (song != null && (st.isPlaying != isPlayingNow || songChangedForWidget)) {
        lastWidgetSongId = song.id
        pushWidgetSongSnapshot(
            song = song,
            queue = st.playlistQueue,
            currentIndex = st.currentIndex,
            isPlaying = isPlayingNow,
            positionMs = pos,
            durationMs = dur,
            clearLyrics = songChangedForWidget
        )
    } else if (song != null && isPlayingNow && dur > 0L) {
        ConceptMusicWidgetUpdater.updateProgressThrottled(
            context = getApplication(),
            positionMs = pos,
            durationMs = dur,
            isPlaying = true
        )
    }

    if (st.climaxModeEnabled && !st.climaxUnlockedForCurrentSong && song != null && isPlayingNow) {
        val climaxEnd = song.effectiveClimaxEndMs
        val remainClimaxMs = climaxEnd - pos
        if (remainClimaxMs in 1L..2_500L && climaxFadeInJob?.isActive != true) {
            player.volume = (remainClimaxMs / 2_500f).coerceIn(0.15f, 1.0f)
        } else if (pos >= climaxEnd && lastClimaxSkipSongId != song.id) {
            if (st.playMode == PlayMode.REPEAT_ONE) {
                lastClimaxSkipSongId = ""
    pendingSeekPositionMs = -1L
                val climaxStart = song.effectiveClimaxStartMs
                seekTo(climaxStart)
                triggerClimaxSmoothFadeIn()
            } else {
                lastClimaxSkipSongId = song.id
                player.volume = 1f
                skipToNext()
            }
            return
        }
    }

    val inSleepFinalFade = !st.sleepStopAfterCurrentSong && st.sleepTimerRemainingSec in 1L..5L
    if (inSleepFinalFade) {
        // 保持定时关闭最后 5 秒平滑淡出，不被音量复位覆盖
    } else if (st.sleepPendingStopAtTrackEnd && st.sleepTimerRemainingSec <= 0L && dur > 5_000L && isPlayingNow) {
        val remainTrackMs = dur - pos
        if (remainTrackMs in 1L..5_000L) {
            player.volume = (remainTrackMs / 5_000f).coerceIn(0.08f, 1f)
        }
    } else if (playPauseFadeJob?.isActive != true && climaxFadeInJob?.isActive != true && !st.climaxModeEnabled && player.volume < 0.99f) {
        // 真·交叉淡入淡出已完全下沉至 PlaybackService 双轨 48kHz DSP 样本级引擎（零主线程轮询），
        // 此处仅维持外部主音量在非定时/非高潮态归位 1.0f，与交叉包络正交乘法合成互不干扰。
        player.volume = 1f
    }

    val newLoading = isResolving || isWaitingStartup || (hasMedia && player.playbackState == Player.STATE_BUFFERING)
    val updatedSongWithDur = if (song != null && song.durationMs <= 0L && dur > 0L) {
        song.copy(durationMs = dur)
    } else song
    val updatedDetail = if (updatedSongWithDur !== song && updatedSongWithDur != null) {
        VipManager.music.songDetail(updatedSongWithDur)
    } else st.songDetail

    // 核心性能优化：仅当低频结构性状态（播放启停、总时长、缓冲加载态、当前曲目）变更时才广播 uiState，
    // 毫秒级进度更新由 playbackPositionFlow 与 currentSmoothPositionMs() 独立承载，彻底消除每 120ms 全树重组！
    if (st.isPlaying != isPlayingNow ||
        st.durationMs != dur ||
        st.loading != newLoading ||
        updatedSongWithDur !== song
    ) {
        mutableState.update { cur ->
            cur.copy(
                currentSong = if (cur.currentSong?.id == updatedSongWithDur?.id) updatedSongWithDur else cur.currentSong,
                songDetail = if (cur.currentSong?.id == updatedSongWithDur?.id) updatedDetail else cur.songDetail,
                isPlaying = isPlayingNow,
                currentPositionMs = pos,
                durationMs = dur,
                bufferedPositionMs = buf,
                loading = newLoading
            )
        }
    }
    if (!isResolving && !isWaitingStartup) {
        updateLyricIndex(pos)
    } else {
        val latestState = mutableState.value
        val adjustedPos = (pos + latestState.effectiveLyricOffsetMs).coerceAtLeast(0L)
        SystemLyricBridge.updatePlaybackSnapshot(
            song = latestState.currentSong,
            lyricData = latestState.currentLyric,
            currentLyricIndex = latestState.currentLyricIndex,
            currentPositionMs = adjustedPos,
            isPlaying = latestState.isPlaying,
            playMode = latestState.playMode
        )
    }
}

internal fun MusicPlayerViewModel.updateLyricIndex(pos: Long) {
    val st = mutableState.value
    val lyric = st.currentLyric
    val adjustedPos = (pos + st.effectiveLyricOffsetMs).coerceAtLeast(0L)
    if (lyric.lines.isNotEmpty()) {
        val index = lyric.getLineIndexAt(adjustedPos)
        if (index != st.currentLyricIndex) {
            mutableState.update { cur ->
                cur.copy(
                    currentLyricIndex = index,
                    currentPositionMs = pos
                )
            }
            val line = lyric.lines.getOrNull(index)
            SystemLyricBridge.onLyricLineUpdated(
                context = getApplication(),
                song = st.currentSong,
                lineIndex = index,
                line = line,
                isPlaying = st.isPlaying
            )
        }
        SystemLyricBridge.updatePlaybackSnapshot(
            song = st.currentSong,
            lyricData = lyric,
            currentLyricIndex = index,
            currentPositionMs = adjustedPos,
            isPlaying = st.isPlaying,
            playMode = st.playMode
        )
    } else if (st.currentLyricIndex != -1) {
        mutableState.update { cur ->
            cur.copy(
                currentLyricIndex = -1,
                currentPositionMs = pos
            )
        }
        SystemLyricBridge.updatePlaybackSnapshot(
            song = st.currentSong,
            lyricData = lyric,
            currentLyricIndex = -1,
            currentPositionMs = adjustedPos,
            isPlaying = st.isPlaying,
            playMode = st.playMode
        )
    }
}

internal fun MusicPlayerViewModel.mediaId(song: Song): String = song.id

internal fun MusicPlayerViewModel.computeOptimalProgressPollIntervalMs(
    isPlaying: Boolean,
    inForeground: Boolean = isAppInForeground,
    desktopLyricEnabled: Boolean = SystemLyricBridge.state.value.floatingCapsuleEnabled,
    needFineVolumeEnvelope: Boolean = false,
    playerSheetExpanded: Boolean = isPlayerSheetExpanded,
    isScreenInteractive: Boolean = true,
    nextScreenOffEventDelayMs: Long = Long.MAX_VALUE
): Long {
    if (!isPlaying) return -1L
    if (!isScreenInteractive) {
        // 熄屏期间 UI 与桌面歌词均不可见：仅在活跃淡入淡出/高潮尾段保持 400ms 平滑音量包络，
        // 其余时段精确休眠至下一业务节点（最长 30s），亮屏瞬间通过 onScreenInteractiveChangedCallback 立即唤醒
        return if (needFineVolumeEnvelope) {
            400L
        } else {
            nextScreenOffEventDelayMs.coerceIn(1_000L, 30_000L)
        }
    }
    return when {
        inForeground && (playerSheetExpanded || desktopLyricEnabled) -> 120L
        inForeground && needFineVolumeEnvelope -> 240L
        inForeground -> 480L
        desktopLyricEnabled -> 200L
        needFineVolumeEnvelope -> 400L
        else -> 1000L
    }
}

internal fun MusicPlayerViewModel.computeNextAudioEnvelopeDelayMs(
    state: PlayerUiState,
    positionMs: Long,
    durationMs: Long,
    playbackSpeed: Float
): Pair<Boolean, Long> {
    val safeSpeed = playbackSpeed.coerceIn(0.5f, 2.0f)
    val song = state.currentSong
    var inFineWindow = false
    var minRemainWallMs = Long.MAX_VALUE

    if (state.climaxModeEnabled && !state.climaxUnlockedForCurrentSong && song != null) {
        val remainClimax = song.effectiveClimaxEndMs - positionMs
        if (remainClimax <= 4_000L) {
            inFineWindow = true
        } else {
            minRemainWallMs = minOf(minRemainWallMs, ((remainClimax - 3_500L) / safeSpeed).toLong())
        }
    }

    if (state.sleepPendingStopAtTrackEnd && state.sleepTimerRemainingSec <= 0L && durationMs > 5_000L) {
        val remainTrack = durationMs - positionMs
        if (remainTrack <= 6_500L) {
            inFineWindow = true
        } else {
            minRemainWallMs = minOf(minRemainWallMs, ((remainTrack - 6_000L) / safeSpeed).toLong())
        }
    }

    return inFineWindow to minRemainWallMs.coerceAtLeast(250L)
}

internal fun MusicPlayerViewModel.startProgressUpdates() {
    if (controller == null || progressJob?.isActive == true) return
    progressJob = viewModelScope.launch {
        while (isActive) {
            syncPlayer()
            val st = mutableState.value
            val activelyPlayingOrResolving = st.isPlaying ||
                isPendingStartupAutoPlay ||
                resolveJob?.isActive == true ||
                activePlayer?.isPlaying == true ||
                activePlayer?.playWhenReady == true
            if (!activelyPlayingOrResolving) {
                // 暂停且无待解析切歌任务时：彻底退出主线程轮询循环（0 次/秒唤醒，零待机功耗），待下次播放或切歌时自动唤醒
                break
            }

            val now = safeElapsedRealtime()
            if (st.isPlaying) {
                // 定期进度落盘从 18s 放宽至 60s（暂停/切歌/退后台/Seek/onCleared 均即时保存，续播精度无损）
                if (now - lastPersistPosTimestamp >= 60_000L) {
                    lastPersistPosTimestamp = now
                    persistPositionOnlyAsync()
                }
            }

            val posSnap = mutablePositionFlow.value
            val (needFineVolumeEnvelope, nextEnvelopeMs) = computeNextAudioEnvelopeDelayMs(
                state = st,
                positionMs = posSnap.positionMs,
                durationMs = posSnap.durationMs.takeIf { it > 0L } ?: st.durationMs,
                playbackSpeed = st.playbackSpeed
            )
            val screenInteractive = SystemLyricBridge.isScreenInteractive(getApplication())
            val nextScreenOffEventDelayMs = if (screenInteractive) {
                Long.MAX_VALUE
            } else {
                val effectivePlayed = currentEffectivePlayedMs(now)
                val remainCsccMs = if (csccSegmentOpen && st.currentSong?.isLocalSong == false) {
                    (180_000L - effectivePlayed).coerceAtLeast(1_000L)
                } else {
                    Long.MAX_VALUE
                }
                val remainPersistMs = (60_000L - (now - lastPersistPosTimestamp)).coerceAtLeast(1_000L)
                minOf(nextEnvelopeMs, remainCsccMs, remainPersistMs)
            }
            val delayMs = computeOptimalProgressPollIntervalMs(
                isPlaying = true,
                inForeground = isAppInForeground,
                desktopLyricEnabled = SystemLyricBridge.state.value.floatingCapsuleEnabled,
                needFineVolumeEnvelope = needFineVolumeEnvelope,
                playerSheetExpanded = isPlayerSheetExpanded,
                isScreenInteractive = screenInteractive,
                nextScreenOffEventDelayMs = nextScreenOffEventDelayMs
            ).coerceAtLeast(120L)

            delay(delayMs)
        }
    }
}

