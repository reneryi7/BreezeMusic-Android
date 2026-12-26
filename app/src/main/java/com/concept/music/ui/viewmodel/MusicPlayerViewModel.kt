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
    private val maxControllerReconnectAttempts: Int = 5
    internal var playerOverride: Player? = null
    internal val activePlayer: Player? get() = playerOverride ?: controller

    internal var resolveJob: Job? = null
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

    private val errorEventSeq = AtomicLong(0L)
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
    private var pendingManualSkipDirection: Int = 0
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
                handleSongTransition(mediaItem.mediaId, reason)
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
            if (failedSong != null && st.accompanyModeEnabled && !failedSong.isLocalSong) {
                val retryPos = currentSmoothPositionMs().takeIf { it > 0L } ?: st.currentPositionMs
                mutableState.update { cur ->
                    cur.copy(
                        accompanyModeEnabled = false,
                        error = "《${failedSong.title}》伴奏播放异常，已切换回原唱",
                        errorEventId = nextErrorEventId(cur.errorEventId)
                    )
                }
                playSong(
                    song = failedSong.copy(playUrl = ""),
                    queue = st.playlistQueue,
                    seekToPositionMs = retryPos,
                    preserveListenSession = true,
                    isPersonalFm = st.isPersonalFmQueue,
                    queueSourceKey = st.activeQueueSourceKey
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
                        if (cur.sleepTimerRemainingSec == svcSleep.remainingSec &&
                            cur.sleepTimerSelectedPresetMinutes == activePresetMinutes &&
                            cur.sleepPendingStopAtTrackEnd == svcSleep.pendingStopAtTrackEnd &&
                            cur.sleepStopAfterCurrentSong == nextStopPref
                        ) cur else cur.copy(
                            sleepTimerRemainingSec = svcSleep.remainingSec,
                            sleepTimerSelectedPresetMinutes = activePresetMinutes,
                            sleepPendingStopAtTrackEnd = svcSleep.pendingStopAtTrackEnd,
                            sleepStopAfterCurrentSong = nextStopPref
                        )
                    }
                }
            }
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
    ) {
        val isAutoSkipCall = pendingAutoSkipChain
        val autoSkipNotice = pendingAutoSkipNotice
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
            cur.copy(
                loading = true,
                error = autoSkipNotice,
                errorEventId = if (autoSkipNotice != null) nextErrorEventId(cur.errorEventId) else cur.errorEventId,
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
                var useAccompany = mutableState.value.accompanyModeEnabled && !song.isLocalSong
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
                    val accResult = try {
                        VipManager.music.resolvePlayback(song, playQuality, useAccompaniment = true)
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        null
                    }
                    if (accResult != null && accResult.url.isNotBlank()) {
                        accResult
                    } else {
                        // 伴奏解析失败：自动关闭伴奏并回退原唱播放，绝不触发 tryAutoSkipUnavailableSong 误标无版权连环跳歌
                        useAccompany = false
                        mutableState.update { cur ->
                            cur.copy(
                                accompanyModeEnabled = false,
                                error = "《${song.title}》暂无伴奏版本，已切换回原唱",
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
                    val sCacheKey = AudioCacheManager.buildCacheKey(
                        hash = playbackResult.resolvedHash.ifBlank { rSong.hash },
                        qualityApiValue = rQuality.apiValue,
                        isFreePart = playbackResult.isFreePart
                    )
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

    internal fun formatLocalQualityCapsule(song: Song): String {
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
    fun reloadCurrentSongLyric(targetSongId: String? = null) {
        val active = mutableState.value.currentSong ?: return
        if (targetSongId != null && active.id != targetSongId && active.id.removePrefix("local_") != targetSongId.removePrefix("local_")) {
            return
        }
        VipManager.lyric.invalidateSongCache(active.id)
        loadLyric(active)
    }

    internal fun loadLyric(song: Song) {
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
            playPauseFadeJob?.cancel()
            isPausingWithFade = false
            player?.pause()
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
            playPauseFadeJob?.cancel()
            isPausingWithFade = false
            activePlayer?.pause()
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

    private fun skipToNextInternal(allowPrefetchedFastSwitch: Boolean) {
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

    internal fun syncPlayer() {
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

    internal fun updateLyricIndex(pos: Long) {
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

    internal fun mediaId(song: Song): String = song.id

    internal fun computeOptimalProgressPollIntervalMs(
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

    internal fun computeNextAudioEnvelopeDelayMs(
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

    internal fun startProgressUpdates() {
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
        reason: Int = Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
    ) = handleSongTransitionImpl(transitionedMediaId, reason)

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
    fun setSleepTimer(minutes: Int, stopAfterCurrentSong: Boolean = mutableState.value.sleepStopAfterCurrentSong) =
        setSleepTimerImpl(minutes, stopAfterCurrentSong)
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
