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

class MusicPlayerViewModel(application: Application) : AndroidViewModel(application) {
    internal val mutableState = MutableStateFlow(PlayerUiState())
    val uiState = mutableState.asStateFlow()

    internal val mutablePositionFlow = MutableStateFlow(PlaybackPositionSnapshot())
    val playbackPositionFlow = mutablePositionFlow.asStateFlow()

    internal var elapsedRealtimeProviderForTest: (() -> Long)? = null

    internal fun safeElapsedRealtime(): Long =
        elapsedRealtimeProviderForTest?.invoke()
            ?: runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L).takeIf { it > 0L }
            ?: System.currentTimeMillis()

    internal fun updatePositionSnapshot(
        positionMs: Long,
        durationMs: Long = mutableState.value.durationMs,
        bufferedPositionMs: Long = mutablePositionFlow.value.bufferedPositionMs,
        isPlaying: Boolean = mutableState.value.isPlaying,
        playbackSpeed: Float = mutableState.value.playbackSpeed
    ) {
        mutablePositionFlow.value = PlaybackPositionSnapshot(
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
            bufferedPositionMs = bufferedPositionMs.coerceAtLeast(0L),
            sampleElapsedRealtimeMs = safeElapsedRealtime(),
            isPlaying = isPlaying,
            playbackSpeed = playbackSpeed
        )
    }

    /**
     * 供进度条 `Canvas` 与激活歌词行在 60/120fps 绘制帧中直接按需无锁采样的平滑进度计算器：
     * - 结合最近一次 ExoPlayer 采样位置与实时单调时钟插值，彻底消除 120ms 阶梯跳动感与全树重组；
     * - 当处于 URL 解析或底层 `STATE_BUFFERING` 等待出声阶段时严格锚定 `basePos` 冻结外推，
     *   杜绝「未出声进度先空走 600ms 定格、就绪后又倒退回跳」的假卡顿错觉。
     */
    fun currentSmoothPositionMs(): Long {
        val snap = mutablePositionFlow.value
        val basePos = snap.positionMs.coerceAtLeast(0L)
        if (!snap.isPlaying || snap.sampleElapsedRealtimeMs <= 0L) {
            return basePos
        }
        val player = activePlayer
        val now = safeElapsedRealtime()
        val isPendingSeekSettling = pendingSeekPositionMs >= 0L &&
            (now - pendingSeekElapsedMs) in 0L..1_800L
        val isWaitingForAudio = mutableState.value.loading ||
            isPendingStartupAutoPlay ||
            resolveJob?.isActive == true ||
            isPendingSeekSettling ||
            (player != null && player.mediaItemCount > 0 && player.playbackState == Player.STATE_BUFFERING)
        if (isWaitingForAudio) {
            return basePos
        }
        if (now <= snap.sampleElapsedRealtimeMs) return basePos
        val elapsed = (now - snap.sampleElapsedRealtimeMs).coerceIn(0L, 600L)
        val interpolated = basePos + (elapsed * snap.playbackSpeed).toLong()
        return if (snap.durationMs > 0L) {
            interpolated.coerceIn(0L, snap.durationMs)
        } else {
            interpolated.coerceAtLeast(0L)
        }
    }

    internal val gson get() = com.concept.music.data.kugou.KugouSigner.gson
    internal val recentQueuesWakeSignal = kotlinx.coroutines.CompletableDeferred<Unit>()

    fun ensureRecentQueuesLoaded() {
        if (!recentQueuesWakeSignal.isCompleted) {
            recentQueuesWakeSignal.complete(Unit)
        }
    }
    internal val prefs by lazy {
        application.applicationContext.getSharedPreferences("concept_player_prefs", android.content.Context.MODE_PRIVATE)
    }

    internal var controller: MediaController? = null
    internal var controllerFuture: ListenableFuture<MediaController>? = null
    internal var controllerReconnectJob: Job? = null
    internal var controllerReconnectAttempts: Int = 0
    internal var isConnectingController: Boolean = false
    internal val maxControllerReconnectAttempts: Int = 5
    internal var playerOverride: Player? = null
    internal val activePlayer: Player? get() = playerOverride ?: controller

    internal var resolveJob: Job? = null
    internal var accompanyProbeJob: Job? = null
    internal var accompanyProbeRequestSeq: Long = 0L
    internal var isSwitchingAccompanyStream: Boolean = false
    internal var lyricJob: Job? = null
    internal var commentsJob: Job? = null
    internal var commentCountJob: Job? = null
    @Volatile
    internal var commentCountConfirmedSongId: String? = null
    @Volatile
    internal var commentCountNeedsRetry: Boolean = false
    @Volatile
    internal var pendingFastSwitchFinalizeMediaId: String? = null
    internal var progressJob: Job? = null
    internal var prefetchJob: Job? = null
    internal var carPrecacheJob: Job? = null
    internal var sleepTimerJob: Job? = null
    internal var climaxFadeInJob: Job? = null
    internal var playPauseFadeJob: Job? = null
    internal var startupAutoPlayJob: Job? = null
    internal var startupDeferredTasksJob: Job? = null
    internal var lastClimaxSkipSongId: String = ""
    internal var lastErrorRetrySongId: String = ""
    internal var errorRecoveryAttemptsForSong: Int = 0
    internal var lastErrorRecoveryQuality: AudioQuality? = null
    internal var lastPlayingStreamCacheKey: String = ""
    @Volatile
    internal var hasTriggeredStartupAutoPlay: Boolean = false
    @Volatile
    internal var isPendingStartupAutoPlay: Boolean = false
    // 零人为固定延迟：AudioEffectManager 已在 Application.onCreate 并发预热并在下方精准等待就绪（通常 <15ms），配合 DSP 样本级淡入零爆音秒出声
    internal var startupAutoPlayDelayMs: Long = 0L

    internal val errorEventSeq = AtomicLong(0L)
    internal var consecutiveAutoSkipCount: Int = 0
    internal val autoSkippedSongIdsInChain = LinkedHashSet<String>()
    internal var pendingAutoSkipChain: Boolean = false
    internal var pendingAutoSkipNotice: String? = null
    internal val playedFmSongIdsInSession = LinkedHashSet<String>()

    internal fun nextErrorEventId(currentId: Long): Long =
        maxOf(currentId + 1L, errorEventSeq.incrementAndGet())

    internal fun resetAutoSkipChain() {
        consecutiveAutoSkipCount = 0
        autoSkippedSongIdsInChain.clear()
        pendingAutoSkipChain = false
        pendingAutoSkipNotice = null
    }

    internal fun postError(
        message: String,
        loading: Boolean? = null,
        isPlaying: Boolean? = null
    ) {
        mutableState.update { cur ->
            cur.copy(
                error = message,
                errorEventId = nextErrorEventId(cur.errorEventId),
                loading = loading ?: cur.loading,
                isPlaying = isPlaying ?: cur.isPlaying
            )
        }
    }

    fun clearError() {
        mutableState.update { cur ->
            if (cur.error == null) cur else cur.copy(error = null)
        }
    }

    /**
     * 无版权/下架/无可用播放链接曲目自动跳播与整队列防死循环保护：
     * - 连续跳过上限 `min(queue.size, 10)`；
     * - 命中无版权曲目时更新队内 `copyrightUnavailable = true`，弹出带递增 `errorEventId` 的轻提示并自动切下一首；
     * - 整队列全员不可播或达到跳过上限时安全停播并提示“当前队列暂无可播放曲目”。
     */
    internal fun tryAutoSkipUnavailableSong(
        failedSong: Song?,
        throwable: Throwable? = null,
        errorMessage: String? = throwable?.message
    ): Boolean {
        if (failedSong == null) return false
        if (!PlaybackCoordinator.isCopyrightOrUnavailablePlaybackError(failedSong, throwable, errorMessage)) {
            return false
        }

        // 将无版权状态原子回写到活跃队列中，供播放列表/队列抽屉即时视觉弱化与微标签展示
        mutableState.update { cur ->
            val updatedQueue = if (cur.playlistQueue.any { it.id == failedSong.id && !it.copyrightUnavailable }) {
                cur.playlistQueue.map { if (it.id == failedSong.id) it.copy(copyrightUnavailable = true) else it }
            } else {
                cur.playlistQueue
            }
            val updatedCurSong = if (cur.currentSong?.id == failedSong.id && !cur.currentSong.copyrightUnavailable) {
                cur.currentSong.copy(copyrightUnavailable = true)
            } else {
                cur.currentSong
            }
            cur.copy(playlistQueue = updatedQueue, currentSong = updatedCurSong)
        }

        autoSkippedSongIdsInChain.add(failedSong.id)
        consecutiveAutoSkipCount += 1

        val st = mutableState.value
        val queue = st.playlistQueue
        if (queue.size <= 1) {
            isPendingStartupAutoPlay = false
            resetAutoSkipChain()
            postError("《${failedSong.title}》暂无版权或已下架", loading = false, isPlaying = false)
            updatePositionSnapshot(positionMs = mutablePositionFlow.value.positionMs, isPlaying = false)
            return true
        }

        val maxSkips = minOf(queue.size, PlaybackCoordinator.MAX_CONSECUTIVE_UNAVAILABLE_SKIPS)
        if (consecutiveAutoSkipCount >= maxSkips) {
            isPendingStartupAutoPlay = false
            activePlayer?.pause()
            resetAutoSkipChain()
            postError("当前队列暂无可播放曲目", loading = false, isPlaying = false)
            updatePositionSnapshot(positionMs = mutablePositionFlow.value.positionMs, isPlaying = false)
            return true
        }

        // 优先查找下一首未在本轮跳过链中失败的曲目（沿最近一次手动切歌方向顺延，单曲循环或随机模式也绝不原地死循环）
        val startIdx = st.currentIndex.coerceIn(0, queue.lastIndex)
        val skipDir = if (lastManualSkipDirection < 0) -1 else 1
        var nextCandidateIdx = -1
        for (step in 1 until queue.size) {
            val idx = ((startIdx + step * skipDir) % queue.size + queue.size) % queue.size
            if (queue[idx].id !in autoSkippedSongIdsInChain) {
                nextCandidateIdx = idx
                break
            }
        }
        if (nextCandidateIdx < 0) {
            isPendingStartupAutoPlay = false
            activePlayer?.pause()
            resetAutoSkipChain()
            postError("当前队列暂无可播放曲目", loading = false, isPlaying = false)
            updatePositionSnapshot(positionMs = mutablePositionFlow.value.positionMs, isPlaying = false)
            return true
        }

        val nextSong = queue[nextCandidateIdx]
        pendingAutoSkipChain = true
        pendingAutoSkipNotice = "《${failedSong.title}》暂无版权，已自动跳过"
        playSong(
            song = nextSong,
            queue = queue,
            isPersonalFm = st.isPersonalFmQueue,
            queueSourceKey = st.activeQueueSourceKey
        )
        return true
    }

    internal var currentUser: String? = VipManager.accounts.state.value.currentId
    internal val songsByMediaId = ConcurrentHashMap<String, Song>()
    internal val prefetchedAccompanySourceByMediaId = ConcurrentHashMap<String, com.concept.music.data.kugou.AccompanySourceType>()
    internal var recordedMediaId: String? = null
    internal var lastRecordTimestamp: Long = 0L
    internal var lastPersistPosTimestamp: Long = 0L
    internal var activePlayingSong: Song? = null
    internal var songPlaybackStartTimestamp: Long = 0L
    internal var accumulatedPlayedMs: Long = 0L
    internal var currentSegmentRecordedGradeSec: Long = 0L
    internal var lastAccumulateTickMs: Long = 0L
    internal var csccSegmentOpen: Boolean = false
    internal var isPausingWithFade: Boolean = false
    @Volatile
    internal var nextShuffleIndex: Int = -1
    internal var prefetchedNextQueueIndex: Int = -1
    internal var prefetchedNextSongKey: String = ""
    internal var pendingSeekPositionMs: Long = -1L
    internal var pendingSeekElapsedMs: Long = 0L
    internal var pendingDispatchedMediaId: String? = null
    internal var pendingDispatchedAtElapsedMs: Long = 0L
    internal var lastManualSkipDirection: Int = 1
    internal var pendingManualSkipDirection: Int = 0
    internal var allowPrefetchedFastSwitchForTest: Boolean = false

    internal fun markDispatchedMediaId(targetMediaId: String?) {
        pendingDispatchedMediaId = targetMediaId
        pendingDispatchedAtElapsedMs = if (targetMediaId != null) safeElapsedRealtime() else 0L
    }
    @Volatile
    internal var lastSerializedQueueRef: List<Song>? = null
    @Volatile
    internal var lastWrittenQueueFingerprint: String? = null
    @Volatile
    internal var lastSerializedRecentQueuesRef: List<SavedPlayQueue>? = null
    @Volatile
    internal var lastWrittenRecentFingerprint: String? = null
    @Volatile
    internal var lastWrittenQueueUserKey: String? = null
    @Volatile
    internal var lastPersistedSettingsSignature: Int = Int.MIN_VALUE
    @Volatile
    internal var lastPersistedCurrentSongKey: String? = null
    @Volatile
    internal var persistedAudioFocusMode: AudioFocusMode = AudioFocusMode.EXCLUSIVE
    internal var queuePersistDebounceJob: Job? = null
    internal var settingsPersistDebounceJob: Job? = null
    @Volatile
    internal var isAppInForeground: Boolean = true
    internal var lastWidgetSongId: String = ""
    internal var lastCloudHandoffSongId: String = ""
    internal var lastCloudHandoffAtMs: Long = 0L

    internal fun syncEffectiveLyricOffsetToBridge() {
        val st = mutableState.value
        SystemLyricBridge.manualLyricOffsetMsSnapshot = st.lyricOffsetMs
        SystemLyricBridge.lyricOffsetMsSnapshot = st.effectiveLyricOffsetMs
    }

    fun notifyCarLyricOffsetChanged() {
        val car = com.concept.music.service.CarSessionManager.state.value
        val active = com.concept.music.service.CarSessionManager.isPhoneCarFeatureSupported() && car.isCarModeActive
        mutableState.update {
            it.copy(
                isCarModeActive = active,
                carLyricOffsetMs = car.carLyricOffsetMs
            )
        }
        syncEffectiveLyricOffsetToBridge()
        val curPos = currentSmoothPositionMs()
        updateLyricIndex(curPos)
        SystemLyricBridge.onEffectiveLyricOffsetUpdated(curPos)
        PlaybackService.notifyCarAvrcpLyricDataUpdated()
    }

    fun onAppForegroundChanged(inForeground: Boolean) {
        val changed = isAppInForeground != inForeground
        isAppInForeground = inForeground
        com.concept.music.service.ServiceSleepTimerController.isAppForegroundForUi = inForeground
        if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
            com.concept.music.service.FocusPodManager.isAppForegroundForUi = inForeground
        }
        if (!inForeground && changed) {
            if (mutableState.value.isPlaying) {
                lastPersistPosTimestamp = safeElapsedRealtime()
                persistPositionOnlyAsync()
            }
            runCatching { VipManager.history.flushPendingPersist() }
            runCatching { VipManager.listenStats.flushPendingPersist() }
            return
        }
        if (inForeground && changed) {
            com.concept.music.service.ServiceSleepTimerController.wakeUpForVisibleSync()
            if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                com.concept.music.service.FocusPodManager.wakeUpForVisibleSync()
            }
            if (playerOverride == null && (controller == null || controller?.isConnected != true)) {
                connectMediaController(resetAttempts = true)
            }
            val btConnectedNow = PlaybackService.refreshBluetoothConnectionSnapshot(getApplication())
            if (mutableState.value.isBluetoothAudioConnected != btConnectedNow) {
                mutableState.update { it.copy(isBluetoothAudioConnected = btConnectedNow) }
                syncEffectiveLyricOffsetToBridge()
                val curPos = currentSmoothPositionMs()
                updateLyricIndex(curPos)
                SystemLyricBridge.onEffectiveLyricOffsetUpdated(curPos)
            }
            ListeningGradeManager.onAppForegroundResumed()
            syncPlayer()
            ensureCurrentSongCommentCountSyncedImpl()
            if (mutableState.value.isPlaying || resolveJob?.isActive == true) {
                // 切回前台时立即重启进度循环，打破可能正在进行的熄屏/后台长休眠
                progressJob?.cancel()
                progressJob = null
                startProgressUpdates()
            }
        }
    }

    internal fun resolveEffectiveIsPlaying(player: Player, isResolving: Boolean): Boolean {
        if (isPausingWithFade) return false
        if (isResolving || isPendingStartupAutoPlay) return mutableState.value.isPlaying
        if (player.mediaItemCount == 0) return false
        if (player.isPlaying) return true
        return player.playbackState == Player.STATE_BUFFERING && player.playWhenReady
    }

    internal val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            syncPlayer()
            if (isPlaying) {
                startProgressUpdates()
            } else {
                persistPlaybackStateAsync()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (mediaItem != null) {
                handleSongTransition(mediaItem.mediaId, reason, mediaItem.mediaMetadata.extras)
            }
            syncPlayer()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK ||
                reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
            ) {
                val oldMediaId = oldPosition.mediaItem?.mediaId
                val newMediaId = newPosition.mediaItem?.mediaId
                val isCrossMediaItemSeek = oldPosition.mediaItemIndex != newPosition.mediaItemIndex ||
                    (oldMediaId != null && newMediaId != null && oldMediaId != newMediaId)
                // 跨曲目 seek 时，Media3/DualDeckCrossfadePlayer 紧接着在同一批次派发 onMediaItemTransition；
                // 此处跳过 syncPlayer() 避免提前改写 currentSong 导致 handleSongTransition 提前返回并漏掉下一首预载。
                if (!isCrossMediaItemSeek) {
                    syncPlayer()
                }
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                lastErrorRetrySongId = ""
                errorRecoveryAttemptsForSong = 0
                lastErrorRecoveryQuality = null
                if (activePlayer?.isPlaying == true || activePlayer?.playWhenReady == true) {
                    resetAutoSkipChain()
                }
                val st = mutableState.value
                val inSleepFade = !st.sleepStopAfterCurrentSong && st.sleepTimerRemainingSec in 1L..5L
                if (climaxFadeInJob?.isActive != true && playPauseFadeJob?.isActive != true && !inSleepFade) {
                    activePlayer?.volume = 1f
                }
            }
            syncPlayer()
            if (playbackState == Player.STATE_ENDED) {
                onTrackEnded()
            }
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            isPendingStartupAutoPlay = false
            val st = mutableState.value
            val failedSong = st.currentSong
            val isDirectUnavailable = PlaybackCoordinator.isCopyrightOrUnavailablePlaybackError(
                song = failedSong,
                throwable = error,
                errorMessage = error.message
            )

            // 任何播放报错都优先清除该曲目可能损坏的磁盘音频分片与过期 URL 缓存，防止坏缓存死锁重试
            if (failedSong != null) {
                val appCtx = runCatching { getApplication<Application>().applicationContext }.getOrNull()
                if (appCtx != null && lastPlayingStreamCacheKey.isNotBlank()) {
                    AudioCacheManager.evictCacheKeyAsync(appCtx, lastPlayingStreamCacheKey)
                }
                VipManager.music.clearSongPlaybackCache(failedSong)
            }

            // 若当前处于伴奏模式且播放异常，优先自动关闭伴奏并回退原唱播放，绝不误判为无版权连环跳歌
            if (failedSong != null && st.accompanyModeEnabled && !failedSong.isLocalSong && !failedSong.isCloudSong) {
                val retryPos = currentSmoothPositionMs().takeIf { it > 0L } ?: st.currentPositionMs
                accompanyProbeRequestSeq++
                accompanyProbeJob?.cancel()
                accompanyProbeJob = null
                PlaybackCoordinator.accompanyModeEnabledSnapshot = false
                mutableState.update { cur ->
                    cur.copy(
                        accompanyModeEnabled = false,
                        accompanyProbing = false,
                        accompanySourceType = com.concept.music.data.kugou.AccompanySourceType.NONE
                    )
                }
                isSwitchingAccompanyStream = true
                playSongImpl(
                    song = failedSong.copy(playUrl = ""),
                    queue = st.playlistQueue,
                    seekToPositionMs = retryPos,
                    preserveListenSession = true,
                    isPersonalFm = st.isPersonalFmQueue,
                    queueSourceKey = st.activeQueueSourceKey,
                    transientNotice = "《${failedSong.title}》云端伴奏播放异常，已切回原唱"
                )
                return
            }

            if (failedSong != null && !isDirectUnavailable) {
                if (lastErrorRetrySongId != failedSong.id) {
                    lastErrorRetrySongId = failedSong.id
                    errorRecoveryAttemptsForSong = 0
                    lastErrorRecoveryQuality = failedSong.actualPlayQuality ?: st.preferredQuality
                }

                val isDecoderOrFormatError = error.errorCode in setOf(
                    androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
                    androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED,
                    androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
                    androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                    androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                    androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                    androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
                    androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
                ) || (error.message?.let { m ->
                    m.contains("MediaCodec", ignoreCase = true) ||
                        m.contains("Decoder", ignoreCase = true) ||
                        m.contains("CodecException", ignoreCase = true) ||
                        m.contains("AudioSink", ignoreCase = true) ||
                        m.contains("audio/flac", ignoreCase = true)
                } == true)

                val retryPos = currentSmoothPositionMs().takeIf { it > 0L } ?: st.currentPositionMs
                val currentAttempt = errorRecoveryAttemptsForSong
                val currentAttemptQuality = lastErrorRecoveryQuality ?: failedSong.actualPlayQuality ?: st.preferredQuality

                // 多级静默自愈矩阵（绝不修改用户全局音质偏好）：
                // 1) 解码/容器异常：立即逐级安全降级音质（Hi-Res -> 无损 -> 320K -> 128K），最多 3 次；
                // 2) 网络/CDN 失效/超时：第 1 次清缓存并刷新同音质直链重连，第 2 次降一级低码率流畅重连。
                val nextOverrideQuality: AudioQuality? = when {
                    isDecoderOrFormatError && !failedSong.isLocalSong && currentAttempt < 3 -> {
                        stepDownRecoveryQuality(currentAttemptQuality)
                    }
                    !isDecoderOrFormatError && currentAttempt == 0 -> currentAttemptQuality
                    !isDecoderOrFormatError && !failedSong.isLocalSong && currentAttempt == 1 -> {
                        stepDownRecoveryQuality(currentAttemptQuality)
                    }
                    else -> null
                }

                if (nextOverrideQuality != null) {
                    errorRecoveryAttemptsForSong = currentAttempt + 1
                    lastErrorRecoveryQuality = nextOverrideQuality
                    playSong(
                        song = failedSong.copy(playUrl = ""),
                        queue = st.playlistQueue,
                        seekToPositionMs = retryPos,
                        preserveListenSession = true,
                        isPersonalFm = st.isPersonalFmQueue,
                        queueSourceKey = st.activeQueueSourceKey,
                        qualityOverride = nextOverrideQuality
                    )
                    return
                }
            }
            if (tryAutoSkipUnavailableSong(failedSong, error, error.message)) {
                return
            }
            postError(
                message = formatFriendlyPlaybackError(error),
                loading = false,
                isPlaying = false
            )
            updatePositionSnapshot(
                positionMs = mutablePositionFlow.value.positionMs,
                isPlaying = false
            )
        }
    }

    @Volatile
    internal var isPlayerSheetExpanded: Boolean = com.concept.music.BuildConfig.IS_CAR_FLAVOR
    internal var onPersonalFmQueueNeedsRefill: ((currentQueue: List<Song>) -> Unit)? = null
    internal var onPersonalFmTailExhaustedRefill: ((currentQueue: List<Song>, onResult: (List<Song>) -> Unit) -> Unit)? = null
    internal var personalFmTailRefillJob: Job? = null
    internal var lastPersonalFmRefillRequestAtMs: Long = 0L
    internal var queueReorderCommitJob: Job? = null

    fun setPlayerSheetExpanded(expanded: Boolean) {
        val prev = isPlayerSheetExpanded
        isPlayerSheetExpanded = expanded
        if (expanded && !prev && isAppInForeground) {
            ensureCurrentSongCommentCountSyncedImpl()
            if (mutableState.value.isPlaying) {
                progressJob?.cancel()
                progressJob = null
                startProgressUpdates()
            }
        }
    }

    init {
        val context = application.applicationContext
        com.concept.music.service.AppPermissionManager.init(context)
        com.concept.music.service.AppPermissionManager.onMotionPermissionSyncedCallback = { enabled ->
            mutableState.update { cur ->
                if (cur.motionOrientationPermissionEnabled == enabled) cur
                else cur.copy(motionOrientationPermissionEnabled = enabled)
            }
        }
        viewModelScope.launch {
            com.concept.music.service.AppPermissionManager.state.collect { perm ->
                val cur = mutableState.value
                val hwChanged = cur.audioHardwarePermissionEnabled != perm.audioHardwareEnabled
                val motionChanged = cur.motionOrientationPermissionEnabled != perm.motionOrientationEnabled
                if (hwChanged || motionChanged) {
                    mutableState.update { st ->
                        st.copy(
                            audioHardwarePermissionEnabled = perm.audioHardwareEnabled,
                            motionOrientationPermissionEnabled = perm.motionOrientationEnabled
                        )
                    }
                    if (hwChanged) {
                        PlaybackService.updateHandleAudioBecomingNoisy(
                            perm.audioHardwareEnabled && mutableState.value.pauseOnHeadsetDisconnect
                        )
                        syncEffectiveLyricOffsetToBridge()
                        val curPos = currentSmoothPositionMs()
                        updateLyricIndex(curPos)
                        SystemLyricBridge.onEffectiveLyricOffsetUpdated(curPos)
                        PlaybackService.notifyCarAvrcpLyricDataUpdated()
                    }
                }
            }
        }
        restorePersistedPlaybackState()
        ListeningGradeManager.isAppForegroundAndInteractiveProvider = {
            isAppInForeground && SystemLyricBridge.isScreenInteractiveCached
        }
        SystemLyricBridge.onScreenInteractiveChangedCallback = { interactive ->
            if (interactive) {
                viewModelScope.launch(Dispatchers.Main.immediate) {
                    if (isAppInForeground) {
                        ListeningGradeManager.onAppForegroundResumed()
                    }
                    if (mutableState.value.isPlaying || activePlayer?.isPlaying == true) {
                        syncPlayer()
                        // 亮屏瞬间立即打断熄屏长休眠，恢复正常前台/桌面歌词刷新节拍
                        progressJob?.cancel()
                        progressJob = null
                        startProgressUpdates()
                    }
                }
            }
        }
        com.concept.music.service.CarSessionManager.onApplyAudioFocusModeCallback = { mode ->
            viewModelScope.launch(Dispatchers.Main) {
                applyTransientCarAudioFocusMode(mode)
            }
        }
        // 车载会话初始化与蓝牙路由快照检查错峰移出首帧冷启动窗口，消除 Frame 1 期间 BluetoothAdapter.getState() 同步 Binder 争抢
        viewModelScope.launch(Dispatchers.IO) {
            if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                delay(600L)
            }
            runCatching { com.concept.music.service.CarSessionManager.init(context) }
        }
        viewModelScope.launch {
            com.concept.music.service.CarSessionManager.state.collect { car ->
                val active = com.concept.music.service.CarSessionManager.isPhoneCarFeatureSupported() && car.isCarModeActive
                val cur = mutableState.value
                if (cur.isCarModeActive != active || cur.carLyricOffsetMs != car.carLyricOffsetMs) {
                    mutableState.update {
                        it.copy(
                            isCarModeActive = active,
                            carLyricOffsetMs = car.carLyricOffsetMs
                        )
                    }
                    syncEffectiveLyricOffsetToBridge()
                    val curPos = currentSmoothPositionMs()
                    updateLyricIndex(curPos)
                    SystemLyricBridge.onEffectiveLyricOffsetUpdated(curPos)
                    PlaybackService.notifyCarAvrcpLyricDataUpdated()
                }
            }
        }
        PlaybackCoordinator.onExternalCarSongSelectedDelegate = { resolvedSong, queue, idx, isPersonalFm ->
            viewModelScope.launch(Dispatchers.Main) {
                resolveJob?.cancel()
                prefetchJob?.cancel()
                carPrecacheJob?.cancel()
                lyricJob?.cancel()
                commentsJob?.cancel()
                commentCountJob?.cancel()
                queueReorderCommitJob?.cancel()
                startupAutoPlayJob?.cancel()
                startupDeferredTasksJob?.cancel()
                personalFmTailRefillJob?.cancel()
                personalFmTailRefillJob = null
                playPauseFadeJob?.cancel()
                climaxFadeInJob?.cancel()
                isPendingStartupAutoPlay = false
                hasTriggeredStartupAutoPlay = true
                isPausingWithFade = false
                accompanyProbeRequestSeq++
                accompanyProbeJob?.cancel()
                accompanyProbeJob = null
                isSwitchingAccompanyStream = false
                PlaybackCoordinator.accompanyModeEnabledSnapshot = false
                prefetchedAccompanySourceByMediaId.clear()
                nextShuffleIndex = -1
                lastClimaxSkipSongId = ""
                pendingSeekPositionMs = -1L
                markDispatchedMediaId(null)
                lastManualSkipDirection = 1

                val list = queue.ifEmpty { listOf(resolvedSong) }
                val safeIdx = idx.coerceIn(0, list.lastIndex)
                list.forEach { songsByMediaId[it.id] = it }
                songsByMediaId[resolvedSong.id] = resolvedSong
                val playQuality = resolvedSong.actualPlayQuality ?: resolvedSong.highestQuality
                val qualityLabel = when (playQuality) {
                    AudioQuality.HI_RES -> "Hi-Res" + (if (resolvedSong.bitrateKbps > 0) " ${resolvedSong.bitrateKbps}k" else "")
                    AudioQuality.LOSSLESS -> "SQ 无损" + (if (resolvedSong.bitrateKbps > 0) " ${resolvedSong.bitrateKbps}k" else "")
                    AudioQuality.HIGH -> "高品 320K"
                    AudioQuality.STANDARD -> "标准 128K"
                }
                val carSourceKey = if (isPersonalFm) "personal_fm" else ""
                if (isPersonalFm) {
                    playedFmSongIdsInSession.add(resolvedSong.id)
                } else {
                    playedFmSongIdsInSession.clear()
                }
                resetAutoSkipChain()
                val (updatedRecent, activeId) = syncActiveQueueInRecent(
                    queue = list,
                    currentIndex = safeIdx,
                    currentActiveId = mutableState.value.activeQueueId,
                    existingRecent = mutableState.value.recentQueues,
                    isPersonalFm = isPersonalFm,
                    sourceKey = carSourceKey
                )
                val preCachedCarCount = if (resolvedSong.isLocalSong) {
                    0
                } else {
                    runCatching { VipManager.music.getSongCommentCount(resolvedSong) }.getOrDefault(0)
                }
                commentCountConfirmedSongId = null
                commentCountNeedsRetry = false
                updatePositionSnapshot(positionMs = 0L, durationMs = resolvedSong.durationMs, bufferedPositionMs = 0L, isPlaying = true)
                mutableState.update {
                    it.copy(
                        loading = false,
                        error = null,
                        accompanyModeEnabled = false,
                        accompanyProbing = false,
                        accompanySourceType = com.concept.music.data.kugou.AccompanySourceType.NONE,
                        currentSong = resolvedSong,
                        playlistQueue = list,
                        currentIndex = safeIdx,
                        recentQueues = updatedRecent,
                        activeQueueId = activeId,
                        activeQueueSourceKey = carSourceKey,
                        isPersonalFmQueue = isPersonalFm,
                        currentPositionMs = 0L,
                        durationMs = resolvedSong.durationMs,
                        currentQualityLabel = qualityLabel,
                        isPlaying = true,
                        climaxUnlockedForCurrentSong = false,
                        songDetail = VipManager.music.songDetail(resolvedSong),
                        commentTargetSong = null,
                        comments = emptyList(),
                        commentsLoading = false,
                        commentsPage = 1,
                        commentsHasMore = true,
                        commentCount = preCachedCarCount
                    )
                }
                startNewPlaybackSegment(resolvedSong, resolvedSong.id, recordHistory = true)
                startProgressUpdates()
                loadLyric(resolvedSong)
                refreshCurrentSongCommentCountImpl(resolvedSong, delayMs = if (preCachedCarCount > 0) 200L else 0L)
                persistPlaybackStateAsync()
                prefetchNextSong(list, safeIdx)
                if (isPersonalFm) {
                    maybeTriggerPersonalFmInfiniteRefill(
                        queue = list,
                        currentIndex = safeIdx,
                        isPersonalFm = true,
                        forceAtTail = safeIdx >= list.lastIndex
                    )
                }
            }
        }

        ConceptMusicWidgetUpdater.onWidgetCommand = { action ->
            viewModelScope.launch(Dispatchers.Main) {
                when (action) {
                    ConceptMusicWidgetUpdater.ACTION_WIDGET_TOGGLE_PLAY -> togglePlayPause()
                    ConceptMusicWidgetUpdater.ACTION_WIDGET_NEXT -> skipToNext()
                    ConceptMusicWidgetUpdater.ACTION_WIDGET_PREV -> skipToPrevious()
                }
            }
        }
        ConceptMusicWidgetUpdater.onCyclePlayMode = {
            viewModelScope.launch(Dispatchers.Main) { cyclePlayMode() }
        }

        SystemLyricBridge.onTogglePlayCallback = {
            viewModelScope.launch(Dispatchers.Main) { togglePlayPause() }
        }
        SystemLyricBridge.onPreviousCallback = {
            viewModelScope.launch(Dispatchers.Main) { skipToPrevious() }
        }
        SystemLyricBridge.onNextCallback = {
            viewModelScope.launch(Dispatchers.Main) { skipToNext() }
        }
        SystemLyricBridge.onCyclePlayModeCallback = {
            viewModelScope.launch(Dispatchers.Main) { cyclePlayMode() }
        }
        SystemLyricBridge.onDesktopColorChangedCallback = { theme ->
            setLyricHighlightTheme(theme, syncToDesktop = false)
        }
        SystemLyricBridge.onDesktopFontSizeChangedCallback = { size ->
            setLyricFontSize(size, syncToDesktop = false)
        }

        PlaybackService.onSkipToPreviousIntercepted = {
            val hasQueue = mutableState.value.playlistQueue.isNotEmpty()
            if (hasQueue) {
                viewModelScope.launch(Dispatchers.Main) { skipToPrevious() }
            }
            hasQueue
        }
        PlaybackCoordinator.onTogglePlayDelegate = {
            viewModelScope.launch(Dispatchers.Main) { togglePlayPause() }
            true
        }
        PlaybackCoordinator.onExplicitPlayDelegate = {
            viewModelScope.launch(Dispatchers.Main) { ensurePlaying() }
            true
        }
        PlaybackCoordinator.onExplicitPauseDelegate = {
            viewModelScope.launch(Dispatchers.Main) { ensurePaused() }
            true
        }
        PlaybackCoordinator.onResumePlayDelegate = {
            val stNow = mutableState.value
            val canResume = !stNow.isPlaying && (stNow.currentSong != null || stNow.playlistQueue.isNotEmpty())
            if (canResume) {
                viewModelScope.launch(Dispatchers.Main) {
                    if (!mutableState.value.isPlaying) {
                        val curSong = mutableState.value.currentSong ?: mutableState.value.playlistQueue.firstOrNull()
                        if (curSong != null) {
                            togglePlayPause()
                        }
                    }
                }
            }
            canResume
        }
        PlaybackService.onBluetoothConnectionChanged = { btConnected ->
            viewModelScope.launch(Dispatchers.Main) {
                if (mutableState.value.isBluetoothAudioConnected != btConnected) {
                    mutableState.update { it.copy(isBluetoothAudioConnected = btConnected) }
                    syncEffectiveLyricOffsetToBridge()
                    val curPos = currentSmoothPositionMs()
                    updateLyricIndex(curPos)
                    SystemLyricBridge.onEffectiveLyricOffsetUpdated(curPos)
                }
            }
        }
        // 错峰异步回补同步一次蓝牙音频路由状态，彻底避开冷启动首帧与 PlaybackService 初始音频设备枚举的 Binder 并发争抢
        viewModelScope.launch(Dispatchers.IO) {
            if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                delay(600L)
            }
            val initialBtConnected = runCatching {
                PlaybackService.refreshBluetoothConnectionSnapshot(context)
            }.getOrDefault(false)
            if (mutableState.value.isBluetoothAudioConnected != initialBtConnected) {
                mutableState.update { it.copy(isBluetoothAudioConnected = initialBtConnected) }
                withContext(Dispatchers.Main) {
                    syncEffectiveLyricOffsetToBridge()
                }
            }
        }
        viewModelScope.launch {
            PlaybackService.sleepTimerState.collect { svcSleep ->
                if (playerOverride == null) {
                    val activePresetMinutes = if (svcSleep.remainingSec > 0L) {
                        com.concept.music.service.ServiceSleepTimerController.selectedPresetMinutes
                    } else 0
                    mutableState.update { cur ->
                        val hasSvcTimer = svcSleep.remainingSec > 0L || svcSleep.pendingStopAtTrackEnd
                        val nextStopPref = if (hasSvcTimer) svcSleep.stopAfterCurrentSong else cur.sleepStopAfterCurrentSong
                        val nextExitPref = if (hasSvcTimer) svcSleep.exitAppOnFinish else cur.sleepExitAppOnFinish
                        if (cur.sleepTimerRemainingSec == svcSleep.remainingSec &&
                            cur.sleepTimerSelectedPresetMinutes == activePresetMinutes &&
                            cur.sleepPendingStopAtTrackEnd == svcSleep.pendingStopAtTrackEnd &&
                            cur.sleepStopAfterCurrentSong == nextStopPref &&
                            cur.sleepExitAppOnFinish == nextExitPref
                        ) cur else cur.copy(
                            sleepTimerRemainingSec = svcSleep.remainingSec,
                            sleepTimerSelectedPresetMinutes = activePresetMinutes,
                            sleepPendingStopAtTrackEnd = svcSleep.pendingStopAtTrackEnd,
                            sleepStopAfterCurrentSong = nextStopPref,
                            sleepExitAppOnFinish = nextExitPref
                        )
                    }
                }
            }
        }
        PlaybackService.onPrepareForSleepAppExit = {
            settingsPersistDebounceJob?.cancel()
            queuePersistDebounceJob?.cancel()
            persistPlaybackStateAsync(immediate = true)
            settleCurrentPlaybackSegment(
                state = "手动停止",
                clearActiveSong = false,
                notifySongCompleted = false
            )
        }
        PlaybackService.onSkipToNextIntercepted = {
            val hasQueue = mutableState.value.playlistQueue.isNotEmpty()
            if (hasQueue) {
                viewModelScope.launch(Dispatchers.Main) { skipToNext() }
            }
            hasQueue
        }

        // MediaController.Builder().buildAsync() 本身为全异步非阻塞 Binder 建连，立即发车提前 1~2 帧完成服务握手，大幅压缩冷启动自动续播首声延迟
        connectMediaController(resetAttempts = true)

        viewModelScope.launch {
            VipManager.accounts.state.collect { state ->
                if (currentUser != state.currentId) {
                    val previousUser = currentUser
                    val hadPreviousUser = previousUser != null
                    currentUser = state.currentId
                    if (hadPreviousUser) {
                        ListenStatsCoordinator.onAccountChanged(previousUser, state.currentId)
                        settleCurrentPlaybackSegment(
                            state = "手动停止",
                            clearActiveSong = true,
                            notifySongCompleted = false
                        )
                        resolveJob?.cancel()
                        accompanyProbeRequestSeq++
                        accompanyProbeJob?.cancel()
                        accompanyProbeJob = null
                        isSwitchingAccompanyStream = false
                        PlaybackCoordinator.accompanyModeEnabledSnapshot = false
                        prefetchedAccompanySourceByMediaId.clear()
                        lyricJob?.cancel()
                        commentsJob?.cancel()
                        prefetchJob?.cancel()
                        carPrecacheJob?.cancel()
                        queueReorderCommitJob?.cancel()
                        sleepTimerJob?.cancel()
                        climaxFadeInJob?.cancel()
                        playPauseFadeJob?.cancel()
                        personalFmTailRefillJob?.cancel()
                        personalFmTailRefillJob = null
                        startupAutoPlayJob?.cancel()
                        startupDeferredTasksJob?.cancel()
                        isPendingStartupAutoPlay = false
                        isPausingWithFade = false
                        nextShuffleIndex = -1
                        markDispatchedMediaId(null)
                        lastManualSkipDirection = 1
                        resetAutoSkipChain()
                        playedFmSongIdsInSession.clear()
                        activePlayer?.pause()
                        activePlayer?.clearMediaItems()
                        songsByMediaId.clear()
                        lastCloudHandoffSongId = ""
                        lastCloudHandoffAtMs = 0L
                        lastWidgetSongId = ""
                        VipManager.music.onAccountChanged()
                        com.concept.music.service.VipGuardianManager.onAccountStateChanged(context)
                        mutableState.value = PlayerUiState()
                        mutablePositionFlow.value = PlaybackPositionSnapshot()
                        restorePersistedPlaybackState()
                    }
                }
            }
        }
    }

    internal fun connectMediaController(resetAttempts: Boolean = false) {
        if (playerOverride != null || !viewModelScope.isActive) return
        val existingCtrl = controller
        if (existingCtrl != null && existingCtrl.isConnected) return
        if (isConnectingController && controllerFuture?.isDone == false) return
        if (resetAttempts) {
            controllerReconnectAttempts = 0
        }
        controllerReconnectJob?.cancel()
        if (existingCtrl != null) {
            runCatching { existingCtrl.removeListener(listener) }
            controller = null
        }
        controllerFuture?.let { oldFuture ->
            runCatching { MediaController.releaseFuture(oldFuture) }
            controllerFuture = null
        }
        isConnectingController = true
        val context = getApplication<Application>().applicationContext
        runCatching {
            val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            val future = MediaController.Builder(context, token)
                .setListener(object : MediaController.Listener {
                    override fun onDisconnected(disconnectedController: MediaController) {
                        if (!viewModelScope.isActive) return
                        viewModelScope.launch(Dispatchers.Main) {
                            if (controller === disconnectedController) {
                                runCatching { disconnectedController.removeListener(listener) }
                                controller = null
                            }
                            isConnectingController = false
                            scheduleControllerReconnect()
                        }
                    }
                })
                .buildAsync()
            controllerFuture = future
            future.addListener({
                if (!viewModelScope.isActive || controllerFuture !== future) {
                    runCatching { MediaController.releaseFuture(future) }
                    return@addListener
                }
                isConnectingController = false
                runCatching { future.get() }.onSuccess { player ->
                    if (!viewModelScope.isActive) {
                        runCatching { MediaController.releaseFuture(future) }
                        return@onSuccess
                    }
                    controllerReconnectAttempts = 0
                    controllerReconnectJob?.cancel()
                    controller = player
                    player.addListener(listener)
                    val st = mutableState.value
                    player.playbackParameters = PlaybackParameters(st.playbackSpeed, st.playbackPitch)
                    val audioHardwareAllowed = com.concept.music.service.AppPermissionManager.isPermissionEnabled(
                        com.concept.music.service.AppPermissionType.AUDIO_HARDWARE
                    )
                    PlaybackService.updateHandleAudioBecomingNoisy(st.pauseOnHeadsetDisconnect && audioHardwareAllowed)
                    PlaybackService.updateAudioFocusMode(st.audioFocusMode)
                    PlaybackService.updateWiredHeadsetControlEnabled(st.wiredHeadsetControlEnabled)
                    PlaybackService.updateSwapHeadsetDoubleTripleClick(st.swapHeadsetDoubleTripleClick)
                    PlaybackService.updateHeadsetClickSensitivity(st.headsetClickSensitivity)
                    PlaybackService.updateHeadsetAutoPlayConfig(
                        enabled = st.autoPlayOnHeadsetConnect,
                        wiredEnabled = st.autoPlayOnWiredConnect,
                        bluetoothEnabled = st.autoPlayOnBluetoothConnect
                    )
                    viewModelScope.launch(Dispatchers.IO) {
                        val btConnectedOnBind = runCatching {
                            PlaybackService.refreshBluetoothConnectionSnapshot(context)
                        }.getOrDefault(false)
                        if (mutableState.value.isBluetoothAudioConnected != btConnectedOnBind) {
                            mutableState.update { it.copy(isBluetoothAudioConnected = btConnectedOnBind) }
                            withContext(Dispatchers.Main) {
                                syncEffectiveLyricOffsetToBridge()
                            }
                        }
                    }
                    syncPlayer()
                    startProgressUpdates()
                    scheduleStartupAutoPlayIfEligible()
                }.onFailure { error ->
                    isPendingStartupAutoPlay = false
                    controller = null
                    if (controllerReconnectAttempts < maxControllerReconnectAttempts) {
                        scheduleControllerReconnect()
                    } else {
                        postError(error.message ?: "播放器连接失败")
                    }
                }
            }, ContextCompat.getMainExecutor(context))
        }.onFailure {
            isConnectingController = false
        }
    }

    internal fun scheduleControllerReconnect() {
        if (playerOverride != null || !viewModelScope.isActive) return
        if (controller?.isConnected == true) return
        if (controllerReconnectAttempts >= maxControllerReconnectAttempts) return
        val attemptIndex = controllerReconnectAttempts
        controllerReconnectAttempts += 1
        val delayMs = (600L shl attemptIndex.coerceAtMost(4)).coerceAtMost(10_000L)
        controllerReconnectJob?.cancel()
        controllerReconnectJob = viewModelScope.launch(Dispatchers.Main) {
            delay(delayMs)
            if (isActive && playerOverride == null && controller?.isConnected != true) {
                connectMediaController(resetAttempts = false)
            }
        }
    }

    /**
     * 统一冷启动自动续播单入口调度器：
     * - 收敛 `MediaController` 连接回调与 `restorePersistedPlaybackState` 双路径，彻底消除竞态重复起播；
     * - 等待首帧落地（约 200ms 错峰）且 `AudioEffectManager` 磁盘音效配置初始化就绪后再起播，由 DSP 样本级淡入零杂音出声。
     */
    internal fun scheduleStartupAutoPlayIfEligible() {
        if (hasTriggeredStartupAutoPlay) return
        val st = mutableState.value
        val player = activePlayer ?: return
        if (!st.autoPlayOnStartup || st.currentSong == null) {
            isPendingStartupAutoPlay = false
            return
        }
        if (player.isPlaying || player.playWhenReady || player.mediaItemCount > 0 || resolveJob?.isActive == true) {
            isPendingStartupAutoPlay = false
            return
        }

        hasTriggeredStartupAutoPlay = true
        startupAutoPlayJob?.cancel()
        val needsEffectWait = playerOverride == null && !AudioEffectManager.isInitialized.value
        val staggerMs = if (playerOverride == null) startupAutoPlayDelayMs.coerceAtLeast(0L) else 0L
        if (staggerMs <= 0L && !needsEffectWait) {
            isPendingStartupAutoPlay = false
            playSong(
                song = st.currentSong,
                queue = st.playlistQueue,
                seekToPositionMs = st.currentPositionMs,
                isPersonalFm = st.isPersonalFmQueue,
                isStartupAutoResume = true,
                queueSourceKey = st.activeQueueSourceKey
            )
            return
        }
        isPendingStartupAutoPlay = true
        startupAutoPlayJob = viewModelScope.launch(Dispatchers.Main) {
            val startElapsed = safeElapsedRealtime()
            if (!AudioEffectManager.isInitialized.value) {
                val appCtx = runCatching { getApplication<Application>().applicationContext }.getOrNull()
                if (appCtx != null) {
                    AudioEffectManager.initAsync(appCtx)
                }
                withTimeoutOrNull(140L) {
                    AudioEffectManager.isInitialized.first { it }
                }
            }
            val waited = (safeElapsedRealtime() - startElapsed).coerceAtLeast(0L)
            val remainingStagger = (staggerMs - waited).coerceAtLeast(0L)
            if (remainingStagger > 0L) {
                delay(remainingStagger)
            }
            val latest = mutableState.value
            val p = activePlayer
            val song = latest.currentSong
            if (p == null || song == null || !latest.autoPlayOnStartup || p.isPlaying || p.playWhenReady || p.mediaItemCount > 0 || resolveJob?.isActive == true) {
                isPendingStartupAutoPlay = false
                return@launch
            }
            playSong(
                song = song,
                queue = latest.playlistQueue,
                seekToPositionMs = latest.currentPositionMs,
                isPersonalFm = latest.isPersonalFmQueue,
                isStartupAutoResume = true,
                queueSourceKey = latest.activeQueueSourceKey
            )
        }
    }

    internal fun stepDownRecoveryQuality(current: AudioQuality): AudioQuality? =
        resolveNextFallbackAudioQuality(current)

    internal fun formatFriendlyPlaybackError(error: androidx.media3.common.PlaybackException): String =
        sanitizePlaybackErrorMessage(error.errorCode, error.message)

    fun playSong(
        song: Song,
        queue: List<Song> = emptyList(),
        seekToPositionMs: Long = 0L,
        preserveListenSession: Boolean = false,
        isPersonalFm: Boolean = false,
        isStartupAutoResume: Boolean = false,
        queueSourceKey: String = "",
        qualityOverride: AudioQuality? = null
    ) = playSongImpl(
        song = song,
        queue = queue,
        seekToPositionMs = seekToPositionMs,
        preserveListenSession = preserveListenSession,
        isPersonalFm = isPersonalFm,
        isStartupAutoResume = isStartupAutoResume,
        queueSourceKey = queueSourceKey,
        qualityOverride = qualityOverride
    )

    fun reloadCurrentSongLyric(targetSongId: String? = null) =
        reloadCurrentSongLyricImpl(targetSongId)

    internal fun syncPlayer() = syncPlayerImpl()

    fun togglePlayPause() {
        val state = mutableState.value
        val player = activePlayer
        // 若正处于冷启动待续播或异步解析/缓冲等待阶段（尚未真正出声），点击暂停按钮应立即取消起播并干净落回暂停态
        val isPendingOrResolving = state.isPlaying && (
            isPendingStartupAutoPlay ||
                resolveJob?.isActive == true ||
                startupAutoPlayJob?.isActive == true ||
                (state.loading && player?.isPlaying != true)
            )
        if (isPendingOrResolving) {
            hasTriggeredStartupAutoPlay = true
            isPendingStartupAutoPlay = false
            startupAutoPlayJob?.cancel()
            startupDeferredTasksJob?.cancel()
            resolveJob?.cancel()
            accompanyProbeRequestSeq++
            accompanyProbeJob?.cancel()
            accompanyProbeJob = null
            playPauseFadeJob?.cancel()
            isPausingWithFade = false
            player?.pause()
            if (isSwitchingAccompanyStream) {
                // 伴奏/原唱切流解析阶段被暂停打断：清空播放器内旧流避免下次点播音/态撕裂，保留 currentPositionMs 待续播
                isSwitchingAccompanyStream = false
                player?.clearMediaItems()
            }
            player?.volume = 1f
            val holdPos = currentSmoothPositionMs().takeIf { it > 0L } ?: state.currentPositionMs
            updatePositionSnapshot(
                positionMs = holdPos,
                durationMs = state.durationMs,
                bufferedPositionMs = mutablePositionFlow.value.bufferedPositionMs,
                isPlaying = false
            )
            mutableState.update { cur ->
                cur.copy(
                    loading = false,
                    isPlaying = false,
                    accompanyProbing = false,
                    currentPositionMs = holdPos
                )
            }
            persistPlaybackStateAsync()
            return
        }
        val readyPlayer = player ?: return
        if (readyPlayer.mediaItemCount == 0 && state.currentSong != null) {
            val resumePos = currentSmoothPositionMs().takeIf { it > 0L } ?: state.currentPositionMs
            playSong(
                song = state.currentSong,
                queue = state.playlistQueue,
                seekToPositionMs = resumePos,
                isPersonalFm = state.isPersonalFmQueue,
                queueSourceKey = state.activeQueueSourceKey
            )
            return
        }
        playPauseFadeJob?.cancel()
        val useSmoothFade = state.smoothPlayPauseFade && playerOverride == null
        if (readyPlayer.isPlaying && !isPausingWithFade) {
            isPausingWithFade = useSmoothFade
            settleCurrentPlaybackSegment(
                state = "手动停止",
                clearActiveSong = false,
                notifySongCompleted = false
            )
            if (useSmoothFade) {
                syncPlayer()
                playPauseFadeJob = viewModelScope.launch {
                    try {
                        val startVol = readyPlayer.volume.coerceIn(0.15f, 1.0f)
                        val steps = 4
                        for (step in 1..steps) {
                            activePlayer?.volume = (startVol * (1f - step * 0.22f)).coerceIn(0.06f, 1.0f)
                            delay(28L)
                        }
                        activePlayer?.pause()
                        activePlayer?.volume = 1f
                        persistPlaybackStateAsync()
                    } finally {
                        isPausingWithFade = false
                    }
                }
            } else {
                isPausingWithFade = false
                readyPlayer.pause()
                readyPlayer.volume = 1f
                persistPlaybackStateAsync()
            }
        } else {
            isPausingWithFade = false
            PlaybackService.clearViewModelTrackEndStopAck()
            AmbientSoundManager.prepareForAppMusicPlayback()
            if (readyPlayer.playbackState == Player.STATE_ENDED) {
                readyPlayer.seekTo(0)
            }
            if (useSmoothFade && climaxFadeInJob?.isActive != true) {
                AudioEffectManager.requestAntiPopFadeIn(durationMs = 64)
            }
            readyPlayer.volume = 1f
            readyPlayer.play()
            startProgressUpdates()
        }
    }

    /**
     * 显式开始播放（供 Bluetooth/车载 KEYCODE_MEDIA_PLAY 调用，若已在播或正在起播解析则保持幂等不误暂停）
     */
    fun ensurePlaying() {
        if (isPendingStartupAutoPlay || resolveJob?.isActive == true || startupAutoPlayJob?.isActive == true) {
            return
        }
        val state = mutableState.value
        val player = activePlayer
        if (player == null) {
            if (playerOverride == null) {
                connectMediaController(resetAttempts = true)
            }
            return
        }
        if (player.isPlaying && !isPausingWithFade) return
        if (player.mediaItemCount == 0 && state.currentSong != null) {
            val resumePos = currentSmoothPositionMs().takeIf { it > 0L } ?: state.currentPositionMs
            playSong(
                song = state.currentSong,
                queue = state.playlistQueue,
                seekToPositionMs = resumePos,
                isPersonalFm = state.isPersonalFmQueue,
                queueSourceKey = state.activeQueueSourceKey
            )
            return
        }
        togglePlayPause()
    }

    /**
     * 显式暂停播放（供 Bluetooth/车载 KEYCODE_MEDIA_PAUSE 调用，覆盖冷启动待播、解析等待与缓冲态 playWhenReady=true）
     */
    fun ensurePaused() {
        val state = mutableState.value
        val hasPendingStart = isPendingStartupAutoPlay ||
            resolveJob?.isActive == true ||
            startupAutoPlayJob?.isActive == true ||
            (state.isPlaying && state.loading && activePlayer?.isPlaying != true)
        if (hasPendingStart) {
            hasTriggeredStartupAutoPlay = true
            isPendingStartupAutoPlay = false
            startupAutoPlayJob?.cancel()
            startupDeferredTasksJob?.cancel()
            resolveJob?.cancel()
            accompanyProbeRequestSeq++
            accompanyProbeJob?.cancel()
            accompanyProbeJob = null
            playPauseFadeJob?.cancel()
            isPausingWithFade = false
            activePlayer?.pause()
            if (isSwitchingAccompanyStream) {
                isSwitchingAccompanyStream = false
                activePlayer?.clearMediaItems()
            }
            activePlayer?.volume = 1f
            val holdPos = currentSmoothPositionMs().takeIf { it > 0L } ?: state.currentPositionMs
            updatePositionSnapshot(
                positionMs = holdPos,
                durationMs = state.durationMs,
                bufferedPositionMs = mutablePositionFlow.value.bufferedPositionMs,
                isPlaying = false
            )
            mutableState.update { cur ->
                cur.copy(
                    loading = false,
                    isPlaying = false,
                    accompanyProbing = false,
                    currentPositionMs = holdPos
                )
            }
            persistPlaybackStateAsync()
            return
        }
        val player = activePlayer ?: return
        if ((!player.isPlaying && !player.playWhenReady) || isPausingWithFade) return
        togglePlayPause()
    }

    fun seekTo(positionMs: Long) {
        val maxDur = mutableState.value.durationMs
        val clamped = if (maxDur > 0L) positionMs.coerceIn(0L, maxDur) else positionMs.coerceAtLeast(0L)
        val player = activePlayer
        val hasLoadedItem = player != null && player.mediaItemCount > 0
        if (hasLoadedItem) {
            pendingSeekPositionMs = clamped
            pendingSeekElapsedMs = safeElapsedRealtime()
        } else {
            pendingSeekPositionMs = -1L
        }
        val st = mutableState.value
        val inSleepFade = (!st.sleepStopAfterCurrentSong && st.sleepTimerRemainingSec in 1L..5L) ||
            (st.sleepPendingStopAtTrackEnd && st.sleepTimerRemainingSec <= 0L && st.durationMs > 5_000L && (st.durationMs - clamped) in 1L..5_000L)
        if (!inSleepFade && playPauseFadeJob?.isActive != true) {
            player?.volume = 1f
        }
        updatePositionSnapshot(
            positionMs = clamped,
            durationMs = st.durationMs,
            bufferedPositionMs = mutablePositionFlow.value.bufferedPositionMs,
            isPlaying = st.isPlaying
        )
        mutableState.update { it.copy(currentPositionMs = clamped) }
        if (hasLoadedItem && player != null) {
            if (!player.isPlaying || isPausingWithFade) {
                lastAccumulateTickMs = 0L
                lastRecordTimestamp = 0L
            }
            player.seekTo(clamped)
            syncPlayer()
        }
        updateLyricIndex(clamped)
        PlaybackService.notifyCarAvrcpLyricDataUpdated()
        persistPositionOnlyAsync()
    }

    fun seekToLyricLine(index: Int) {
        val lines = mutableState.value.currentLyric.lines
        if (index in lines.indices) {
            val targetMs = (lines[index].startTimeMs - mutableState.value.effectiveLyricOffsetMs).coerceAtLeast(0L)
            seekTo(targetMs)
        }
    }

    fun cyclePlayMode(): PlayMode {
        val nextMode = when (mutableState.value.playMode) {
            PlayMode.REPEAT_ALL -> PlayMode.REPEAT_ONE
            PlayMode.REPEAT_ONE -> PlayMode.SHUFFLE
            PlayMode.SHUFFLE -> PlayMode.REPEAT_ALL
        }
        nextShuffleIndex = -1
        mutableState.update { it.copy(playMode = nextMode) }
        SystemLyricBridge.syncFromAppSettings(playMode = nextMode)
        ConceptMusicWidgetUpdater.updateState(
            context = getApplication(),
            playMode = nextMode
        )
        persistPlaybackStateAsync()
        activePlayer?.repeatMode = if (nextMode == PlayMode.REPEAT_ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        if (nextMode == PlayMode.REPEAT_ONE) {
            clearPrefetchedPlayerItems()
        } else {
            clearPrefetchedPlayerItems()
            prefetchNextSong(mutableState.value.playlistQueue, mutableState.value.currentIndex)
        }
        return nextMode
    }

    /**
     * 无副作用纯函数：仅预估下一曲索引（用于 IO 线程预热下下首等后台只读场景），
     * 严禁改写共享 `nextShuffleIndex` 导致随机队列与主线程切歌失配。
     */
    internal fun peekNextIndex(queue: List<Song>, currentIndex: Int): Int {
        if (queue.isEmpty()) return 0
        return when (mutableState.value.playMode) {
            PlayMode.SHUFFLE -> {
                if (queue.size <= 1) 0 else {
                    var rand = Random.nextInt(queue.size)
                    while (rand == currentIndex && queue.size > 1) {
                        rand = Random.nextInt(queue.size)
                    }
                    rand
                }
            }
            PlayMode.REPEAT_ONE, PlayMode.REPEAT_ALL -> (currentIndex + 1) % queue.size
        }
    }

    internal fun getNextIndex(queue: List<Song>, currentIndex: Int): Int {
        if (queue.isEmpty()) return 0
        return when (mutableState.value.playMode) {
            PlayMode.SHUFFLE -> {
                if (queue.size <= 1) 0 else {
                    if (nextShuffleIndex in queue.indices && nextShuffleIndex != currentIndex) {
                        nextShuffleIndex
                    } else {
                        var rand = Random.nextInt(queue.size)
                        while (rand == currentIndex && queue.size > 1) {
                            rand = Random.nextInt(queue.size)
                        }
                        nextShuffleIndex = rand
                        rand
                    }
                }
            }
            PlayMode.REPEAT_ONE, PlayMode.REPEAT_ALL -> (currentIndex + 1) % queue.size
        }
    }

    internal fun tryHandlePersonalFmTailExhausted(onFallbackLoop: () -> Unit): Boolean {
        val st = mutableState.value
        val refillHandler = onPersonalFmTailExhaustedRefill ?: return false
        val eligible = st.isPersonalFmQueue &&
            st.personalFmAutoAppendEnabled &&
            st.playMode == PlayMode.REPEAT_ALL &&
            st.playlistQueue.isNotEmpty() &&
            st.currentIndex >= st.playlistQueue.lastIndex
        if (!eligible) return false
        if (personalFmTailRefillJob?.isActive == true) return true

        val queueSnapshot = st.playlistQueue
        lastPersonalFmRefillRequestAtMs = System.currentTimeMillis()
        val job = viewModelScope.launch {
            val selfJob = coroutineContext[Job]
            val moreSongs = try {
                withTimeoutOrNull(6_000L) {
                    suspendCancellableCoroutine<List<Song>> { cont ->
                        val resumed = AtomicBoolean(false)
                        val safeComplete: (List<Song>) -> Unit = { songs ->
                            if (resumed.compareAndSet(false, true) && cont.isActive) {
                                cont.resume(songs)
                            }
                        }
                        try {
                            refillHandler.invoke(queueSnapshot, safeComplete)
                        } catch (_: Throwable) {
                            safeComplete(emptyList())
                        }
                    }
                }.orEmpty()
            } catch (e: kotlinx.coroutines.CancellationException) {
                if (personalFmTailRefillJob === selfJob) {
                    personalFmTailRefillJob = null
                }
                throw e
            } catch (_: Throwable) {
                emptyList()
            }
            if (personalFmTailRefillJob === selfJob) {
                personalFmTailRefillJob = null
            }

            val latest = mutableState.value
            if (!latest.isPersonalFmQueue || latest.playlistQueue.isEmpty()) {
                return@launch
            }
            if (moreSongs.isNotEmpty() && latest.personalFmAutoAppendEnabled) {
                appendPersonalFmQueueSongs(moreSongs)
                val updatedState = mutableState.value
                val updatedQueue = updatedState.playlistQueue
                val currentSongId = updatedState.currentSong?.id
                val firstNew = updatedQueue.firstOrNull { it.id == moreSongs.first().id && it.id != currentSongId }
                    ?: moreSongs.firstNotNullOfOrNull { cand ->
                        updatedQueue.firstOrNull { it.id == cand.id && it.id != currentSongId }
                    }
                    ?: updatedQueue.getOrNull(updatedState.currentIndex + 1)
                if (firstNew != null && updatedState.isPersonalFmQueue) {
                    playSong(
                        song = firstNew,
                        queue = updatedQueue,
                        isPersonalFm = true,
                        queueSourceKey = "personal_fm"
                    )
                    return@launch
                }
            }
            onFallbackLoop()
        }
        if (job.isActive) {
            personalFmTailRefillJob = job
        }
        return true
    }

    fun skipToNext() {
        val state = mutableState.value
        val queue = state.playlistQueue
        if (queue.isEmpty()) return

        val atPersonalFmTail = state.isPersonalFmQueue &&
            state.personalFmAutoAppendEnabled &&
            state.playMode == PlayMode.REPEAT_ALL &&
            state.currentIndex >= queue.lastIndex
        if (atPersonalFmTail && tryHandlePersonalFmTailExhausted(onFallbackLoop = { skipToNextInternal(allowPrefetchedFastSwitch = false) })) {
            return
        }
        if (atPersonalFmTail) {
            maybeTriggerPersonalFmInfiniteRefill(
                queue = queue,
                currentIndex = state.currentIndex,
                isPersonalFm = true,
                forceAtTail = true
            )
        }
        skipToNextInternal(allowPrefetchedFastSwitch = !atPersonalFmTail)
    }

    internal fun skipToNextInternal(allowPrefetchedFastSwitch: Boolean) {
        val state = mutableState.value
        val queue = state.playlistQueue
        if (queue.isEmpty()) return

        lastManualSkipDirection = 1
        val nextIndex = getNextIndex(queue, state.currentIndex)
        nextShuffleIndex = -1
        val expectedNextSong = queue.getOrNull(nextIndex) ?: return

        // 零等待无缝快切：若 ExoPlayer 已预挂载匹配的下一首 MediaItem（且已有缓存流头与预载歌词），直接按显式索引 seekTo 秒出声。
        // 严禁调用 player.seekToNextMediaItem()：MediaController 会先同步乐观递增 currentIndex，同时 Binder 抵达
        // CarLyricForwardingPlayer.seekToNextMediaItem() 后再次拦截回调 skipToNext()，导致顺序循环稳定跳曲 (+2)。
        val player = activePlayer
        val nextMediaIndex = if (player != null) player.currentMediaItemIndex + 1 else -1
        val expectedMediaId = mediaId(expectedNextSong)
        if (allowPrefetchedFastSwitch &&
            (playerOverride == null || allowPrefetchedFastSwitchForTest) &&
            player != null &&
            state.playMode != PlayMode.REPEAT_ONE &&
            nextMediaIndex in 0 until player.mediaItemCount &&
            player.getMediaItemAt(nextMediaIndex).mediaId == expectedMediaId &&
            prefetchedNextSongKey == "${expectedNextSong.id}_${expectedNextSong.hash}"
        ) {
            settleCurrentPlaybackSegment(
                state = "切换下一首",
                clearActiveSong = true,
                notifySongCompleted = false
            )
            resetAutoSkipChain()
            prefetchedNextQueueIndex = -1
            prefetchedNextSongKey = ""
            // 同步乐观推进 UI 队列态并标记待收口 mediaId：
            // 1. 防止 30-120ms 内连点下一首再次基于旧 currentIndex 落回慢路径重播同一曲；
            // 2. 使 syncPlayer() 的 650ms 派发宽限窗 (pendingDispatchedMediaId == song?.id) 真正成立。
            pendingFastSwitchFinalizeMediaId = expectedMediaId
            markDispatchedMediaId(expectedMediaId)
            mutableState.update { cur ->
                val targetIdx = cur.playlistQueue.indexOfFirst { it.id == expectedNextSong.id }
                    .takeIf { it >= 0 } ?: nextIndex.coerceIn(0, (cur.playlistQueue.size - 1).coerceAtLeast(0))
                cur.copy(
                    currentSong = expectedNextSong,
                    currentIndex = targetIdx,
                    loading = false
                )
            }
            if (state.smoothPlayPauseFade && !state.climaxModeEnabled && !state.manualSkipCrossfadeEnabled) {
                AudioEffectManager.requestAntiPopFadeIn(durationMs = 48)
            }
            player.seekTo(nextMediaIndex, 0L)
            if (!player.playWhenReady) {
                player.play()
            }
            return
        }

        pendingManualSkipDirection = 1
        playSong(
            song = expectedNextSong,
            queue = queue,
            isPersonalFm = state.isPersonalFmQueue,
            queueSourceKey = state.activeQueueSourceKey
        )
    }

    fun skipToPrevious() {
        val state = mutableState.value
        val queue = state.playlistQueue
        if (queue.isEmpty()) return

        val safeCurrentIndex = state.currentIndex.coerceIn(0, queue.lastIndex)
        val prevIndex = when (state.playMode) {
            PlayMode.SHUFFLE -> {
                if (queue.size <= 1) 0 else {
                    var rand = Random.nextInt(queue.size)
                    while (rand == safeCurrentIndex) {
                        rand = Random.nextInt(queue.size)
                    }
                    rand
                }
            }
            PlayMode.REPEAT_ONE, PlayMode.REPEAT_ALL -> {
                if (safeCurrentIndex - 1 < 0) queue.size - 1 else safeCurrentIndex - 1
            }
        }
        nextShuffleIndex = -1
        val expectedPrevSong = queue.getOrNull(prevIndex) ?: return

        pendingManualSkipDirection = -1
        playSong(
            song = expectedPrevSong,
            queue = queue,
            isPersonalFm = state.isPersonalFmQueue,
            queueSourceKey = state.activeQueueSourceKey
        )
    }

    internal fun onTrackEnded() {
        val current = mutableState.value.currentSong
        val isRepeatOne = mutableState.value.playMode == PlayMode.REPEAT_ONE
        if (current != null) {
            settleCurrentPlaybackSegment(
                state = "完整播放",
                clearActiveSong = !isRepeatOne,
                notifySongCompleted = true
            )
        }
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
        when (mutableState.value.playMode) {
            PlayMode.REPEAT_ONE -> {
                activePlayer?.seekTo(0)
                activePlayer?.play()
                if (current != null && (activePlayer?.isPlaying == true || mutableState.value.isPlaying)) {
                    startNewPlaybackSegment(current, activePlayer?.currentMediaItem?.mediaId ?: mediaId(current), recordHistory = false)
                }
            }
            PlayMode.REPEAT_ALL -> {
                val st = mutableState.value
                val atPersonalFmTail = st.isPersonalFmQueue &&
                    st.personalFmAutoAppendEnabled &&
                    st.playlistQueue.isNotEmpty() &&
                    st.currentIndex >= st.playlistQueue.lastIndex
                if (atPersonalFmTail && tryHandlePersonalFmTailExhausted(onFallbackLoop = { skipToNextInternal(allowPrefetchedFastSwitch = false) })) {
                    return
                }
                skipToNext()
            }
            PlayMode.SHUFFLE -> {
                skipToNext()
            }
        }
    }

    override fun onCleared() {
        settingsPersistDebounceJob?.cancel()
        queuePersistDebounceJob?.cancel()
        persistPlaybackStateAsync(immediate = true)
        runCatching { VipManager.history.flushPendingPersist() }
        runCatching { VipManager.listenStats.flushPendingPersist() }
        settleCurrentPlaybackSegment(
            state = "手动停止",
            clearActiveSong = true,
            notifySongCompleted = false
        )
        resolveJob?.cancel()
        accompanyProbeRequestSeq++
        accompanyProbeJob?.cancel()
        accompanyProbeJob = null
        prefetchedAccompanySourceByMediaId.clear()
        lyricJob?.cancel()
        commentsJob?.cancel()
        commentCountJob?.cancel()
        commentCountConfirmedSongId = null
        commentCountNeedsRetry = false
        progressJob?.cancel()
        prefetchJob?.cancel()
        carPrecacheJob?.cancel()
        queueReorderCommitJob?.cancel()
        controllerReconnectJob?.cancel()
        personalFmTailRefillJob?.cancel()
        personalFmTailRefillJob = null
        sleepTimerJob?.cancel()
        climaxFadeInJob?.cancel()
        playPauseFadeJob?.cancel()
        startupAutoPlayJob?.cancel()
        startupDeferredTasksJob?.cancel()
        AppPermissionManager.onMotionPermissionSyncedCallback = null
        ConceptMusicWidgetUpdater.onWidgetCommand = null
        ConceptMusicWidgetUpdater.onCyclePlayMode = null
        PlaybackCoordinator.onTogglePlayDelegate = null
        PlaybackCoordinator.onExplicitPlayDelegate = null
        PlaybackCoordinator.onExplicitPauseDelegate = null
        PlaybackCoordinator.onResumePlayDelegate = null
        PlaybackCoordinator.onExternalCarSongSelectedDelegate = null
        com.concept.music.service.CarSessionManager.onApplyAudioFocusModeCallback = null
        PlaybackService.onBluetoothConnectionChanged = null
        PlaybackService.onPrepareForSleepAppExit = null
        PlaybackService.onSkipToNextIntercepted = null
        PlaybackService.onSkipToPreviousIntercepted = null
        SystemLyricBridge.onTogglePlayCallback = null
        SystemLyricBridge.onPreviousCallback = null
        SystemLyricBridge.onNextCallback = null
        SystemLyricBridge.onCyclePlayModeCallback = null
        SystemLyricBridge.onDesktopColorChangedCallback = null
        SystemLyricBridge.onDesktopFontSizeChangedCallback = null
        SystemLyricBridge.onScreenInteractiveChangedCallback = null
        ListeningGradeManager.isAppForegroundAndInteractiveProvider = {
            SystemLyricBridge.isScreenInteractiveCached
        }
        // ViewModel 脱离后，若后台仍在播歌且开启了桌面歌词，无缝交棒给 PlaybackService 独立 ticker
        PlaybackService.refreshDesktopLyricTickerIfActive()
        activePlayer?.removeListener(listener)
        controllerFuture?.let { runCatching { MediaController.releaseFuture(it) } }
        controllerFuture = null
        controller = null
        super.onCleared()
    }

    // ==================== 模块化扩展方法门面委托（保持外部调用签名 100% 兼容） ====================
    internal fun currentEffectivePlayedMs(nowElapsed: Long = safeElapsedRealtime()): Long =
        currentEffectivePlayedMsImpl(nowElapsed)

    fun appendPersonalFmQueueSongs(moreSongs: List<Song>) = appendPersonalFmQueueSongsImpl(moreSongs)

    fun syncOrAppendSourceQueue(sourceKey: String, songs: List<Song>) =
        syncOrAppendSourceQueueImpl(sourceKey, songs)

    internal fun settleCurrentPlaybackSegment(
        state: String = "完整播放",
        clearActiveSong: Boolean = true,
        notifySongCompleted: Boolean = false,
        isRepeat: Boolean = false
    ): Long = settleCurrentPlaybackSegmentImpl(state, clearActiveSong, notifySongCompleted, isRepeat)

    internal fun handleSongTransition(
        transitionedMediaId: String,
        reason: Int = Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
        transitionedExtras: android.os.Bundle? = null
    ) = handleSongTransitionImpl(transitionedMediaId, reason, transitionedExtras)

    fun switchToRecentQueue(queueId: String) = switchToRecentQueueImpl(queueId)
    fun deleteRecentQueue(queueId: String) = deleteRecentQueueImpl(queueId)
    fun playSongInCurrentQueue(song: Song) = playSongInCurrentQueueImpl(song)
    fun playNext(song: Song) = playNextImpl(song)
    fun playSongsShuffled(songs: List<Song>, queueSourceKey: String = "") =
        playSongsShuffledImpl(songs, queueSourceKey)
    fun removeFromQueue(song: Song) = removeFromQueueImpl(song)
    fun clearQueue() = clearQueueImpl()
    fun reorderQueueByMood(mode: String): String = reorderQueueByMoodImpl(mode)
    fun moveQueueItem(fromIndex: Int, toIndex: Int) = moveQueueItemImpl(fromIndex, toIndex)
    internal fun clearPrefetchedPlayerItems() = clearPrefetchedPlayerItemsImpl()

    fun setPreferredQuality(quality: AudioQuality) = setPreferredQualityImpl(quality)
    fun toggleTranslation() = toggleTranslationImpl()
    fun togglePhonetic() = togglePhoneticImpl()
    fun setCoverStyle(style: CoverStyle) = setCoverStyleImpl(style)
    fun setLandscapeCoverStyle(style: CoverStyle) = setLandscapeCoverStyleImpl(style)
    fun setPlayerBackgroundStyle(style: PlayerBackgroundStyle) = setPlayerBackgroundStyleImpl(style)
    fun setLandscapeImmersiveBackgroundStyle(style: PlayerBackgroundStyle?) =
        setLandscapeImmersiveBackgroundStyleImpl(style)
    fun setDynamicCoverAccentEnabled(enabled: Boolean) = setDynamicCoverAccentEnabledImpl(enabled)
    fun setLyricTranslationScale(scale: Float) = setLyricTranslationScaleImpl(scale)
    fun setSmoothPlayPauseFade(enabled: Boolean) = setSmoothPlayPauseFadeImpl(enabled)
    fun setLyricFontSize(size: Float, syncToDesktop: Boolean = true) = setLyricFontSizeImpl(size, syncToDesktop)
    fun setMotionOrientationPermissionEnabled(enabled: Boolean) = setMotionOrientationPermissionEnabledImpl(enabled)
    fun restoreDefaultCorePermissions() = restoreDefaultCorePermissionsImpl()
    fun setAppPermissionEnabled(type: com.concept.music.service.AppPermissionType, enabled: Boolean) =
        setAppPermissionEnabledImpl(type, enabled)
    fun setLyricAlignment(alignment: LyricAlignment) = setLyricAlignmentImpl(alignment)
    fun setLyricWordByWord(enabled: Boolean) = setLyricWordByWordImpl(enabled)
    fun setLyricBlurEnabled(enabled: Boolean) = setLyricBlurEnabledImpl(enabled)
    fun setLyricBlurIntensity(intensity: Float) = setLyricBlurIntensityImpl(intensity)
    fun setLyricLineSpacing(spacing: Float) = setLyricLineSpacingImpl(spacing)
    fun setLyricOffsetMs(offsetMs: Long) = setLyricOffsetMsImpl(offsetMs)
    fun setLyricHighlightTheme(theme: LyricHighlightTheme, syncToDesktop: Boolean = true) =
        setLyricHighlightThemeImpl(theme, syncToDesktop)
    fun setLyricBackgroundDim(dim: Float) = setLyricBackgroundDimImpl(dim)
    fun setLyricKeepScreenOn(enabled: Boolean) = setLyricKeepScreenOnImpl(enabled)
    fun setCrossfadeSeconds(seconds: Int) = setCrossfadeSecondsImpl(seconds)
    fun setManualSkipCrossfadeEnabled(enabled: Boolean) = setManualSkipCrossfadeEnabledImpl(enabled)
    fun setVolumeNormalization(enabled: Boolean) = setVolumeNormalizationImpl(enabled)
    fun setWifiOnlyLossless(enabled: Boolean) = setWifiOnlyLosslessImpl(enabled)
    fun setPauseOnHeadsetDisconnect(enabled: Boolean) = setPauseOnHeadsetDisconnectImpl(enabled)
    fun setAudioFocusMode(mode: AudioFocusMode) = setAudioFocusModeImpl(mode)
    fun setAllowPlayWithOtherApps(enabled: Boolean) = setAllowPlayWithOtherAppsImpl(enabled)
    fun setWiredHeadsetControlEnabled(enabled: Boolean) = setWiredHeadsetControlEnabledImpl(enabled)
    fun setSwapHeadsetDoubleTripleClick(swapped: Boolean) = setSwapHeadsetDoubleTripleClickImpl(swapped)
    fun setHeadsetClickSensitivity(sensitivity: HeadsetClickSensitivity) = setHeadsetClickSensitivityImpl(sensitivity)
    fun setAutoPlayOnHeadsetConnect(enabled: Boolean) = setAutoPlayOnHeadsetConnectImpl(enabled)
    fun setAutoPlayOnWiredConnect(enabled: Boolean) = setAutoPlayOnWiredConnectImpl(enabled)
    fun setAutoPlayOnBluetoothConnect(enabled: Boolean) = setAutoPlayOnBluetoothConnectImpl(enabled)
    fun setBluetoothLyricOffsetEnabled(enabled: Boolean) = setBluetoothLyricOffsetEnabledImpl(enabled)
    fun setBluetoothLyricOffsetMs(offsetMs: Long) = setBluetoothLyricOffsetMsImpl(offsetMs)
    fun setAutoPlayOnStartup(enabled: Boolean) = setAutoPlayOnStartupImpl(enabled)
    fun setPersonalFmAutoAppendEnabled(enabled: Boolean) = setPersonalFmAutoAppendEnabledImpl(enabled)
    fun setPlaybackSpeed(speed: Float) = setPlaybackSpeedImpl(speed)
    fun setPlaybackPitch(pitch: Float) = setPlaybackPitchImpl(pitch)
    fun setLinkPitchToSpeed(linked: Boolean) = setLinkPitchToSpeedImpl(linked)
    fun resetSpeedAndPitch() = resetSpeedAndPitchImpl()
    fun setSleepStopAfterCurrentSongPreference(enabled: Boolean) = setSleepStopAfterCurrentSongPreferenceImpl(enabled)
    fun setSleepExitAppOnFinishPreference(enabled: Boolean) = setSleepExitAppOnFinishPreferenceImpl(enabled)
    fun setSleepTimer(
        minutes: Int,
        stopAfterCurrentSong: Boolean = mutableState.value.sleepStopAfterCurrentSong,
        exitAppOnFinish: Boolean = mutableState.value.sleepExitAppOnFinish
    ) = setSleepTimerImpl(minutes, stopAfterCurrentSong, exitAppOnFinish)
    fun cancelSleepTimer() = cancelSleepTimerImpl()
    fun toggleClimaxMode() = toggleClimaxModeImpl()
    fun setClimaxMode(enabled: Boolean) = setClimaxModeImpl(enabled)
    fun unlockFullTrackForCurrentSong() = unlockFullTrackForCurrentSongImpl()
    fun toggleAccompanyMode() = toggleAccompanyModeImpl()
    fun openCommentsForSong(targetSong: Song?) = openCommentsForSongImpl(targetSong)
    fun closeCommentsForTargetSong() = closeCommentsForTargetSongImpl()
    fun setCommentType(type: String) = setCommentTypeImpl(type)
    fun loadComments(isRefresh: Boolean = false) = loadCommentsImpl(isRefresh)
    fun loadCommentReplies(commentId: String) = loadCommentRepliesImpl(commentId)
    fun syncCommentReplyCount(commentId: String, actualCount: Int, latestReplies: List<SongComment>? = null) =
        syncCommentReplyCountImpl(commentId, actualCount, latestReplies)
    fun postComment(
        content: String,
        replyToCommentId: String? = null,
        replyToUserName: String? = null,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) = postCommentImpl(content, replyToCommentId, replyToUserName, onComplete)
    fun deleteSongComment(
        commentId: String,
        tid: String? = null,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) = deleteSongCommentImpl(commentId, tid, onComplete)
    fun likeComment(commentId: String) = likeCommentImpl(commentId)
}

internal fun resolveNextFallbackAudioQuality(current: AudioQuality): AudioQuality? = when (current) {
    AudioQuality.HI_RES -> AudioQuality.LOSSLESS
    AudioQuality.LOSSLESS -> AudioQuality.HIGH
    AudioQuality.HIGH -> AudioQuality.STANDARD
    AudioQuality.STANDARD -> null
}

internal fun sanitizePlaybackErrorMessage(errorCode: Int, rawMessage: String?): String {
    val raw = rawMessage.orEmpty()
    return when {
        errorCode in setOf(
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            androidx.media3.common.PlaybackException.ERROR_CODE_TIMEOUT
        ) -> "网络连接不稳定，请检查网络后重试"
        errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
            "音源链接暂时不可用，请重试或切换其他音质"
        errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
            "本地音频文件不存在或已被移动"
        errorCode in setOf(
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
        ) || raw.contains("MediaCodec", ignoreCase = true) || raw.contains("Format(", ignoreCase = true) ->
            "当前音质解码异常，已尝试自动切换仍无法播放，请切换歌曲或音质重试"
        raw.isBlank() || raw.length > 72 || raw.contains("Exception") || raw.contains("Error code") ->
            "音频加载失败，请稍后重试"
        else -> raw
    }
}
