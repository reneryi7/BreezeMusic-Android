package com.concept.music.ui.viewmodel

import android.app.Application
import android.content.ComponentName
import android.os.SystemClock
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
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AmbientSoundManager
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.service.AudioCacheManager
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
        val isWaitingForAudio = mutableState.value.loading ||
            resolveJob?.isActive == true ||
            (player != null && player.mediaItemCount > 0 && player.playbackState == Player.STATE_BUFFERING)
        if (isWaitingForAudio) {
            return basePos
        }
        val now = safeElapsedRealtime()
        if (now <= snap.sampleElapsedRealtimeMs) return basePos
        val elapsed = (now - snap.sampleElapsedRealtimeMs).coerceIn(0L, 600L)
        val interpolated = basePos + (elapsed * snap.playbackSpeed).toLong()
        return if (snap.durationMs > 0L) {
            interpolated.coerceIn(0L, snap.durationMs)
        } else {
            interpolated.coerceAtLeast(0L)
        }
    }

    internal val gson = com.concept.music.data.kugou.KugouSigner.gson
    internal val prefs by lazy {
        application.applicationContext.getSharedPreferences("concept_player_prefs", android.content.Context.MODE_PRIVATE)
    }

    internal var controller: MediaController? = null
    internal var controllerFuture: ListenableFuture<MediaController>? = null
    internal var playerOverride: Player? = null
    internal val activePlayer: Player? get() = playerOverride ?: controller

    internal var resolveJob: Job? = null
    internal var lyricJob: Job? = null
    internal var commentsJob: Job? = null
    internal var progressJob: Job? = null
    internal var prefetchJob: Job? = null
    internal var sleepTimerJob: Job? = null
    internal var climaxFadeInJob: Job? = null
    internal var playPauseFadeJob: Job? = null
    internal var startupAutoPlayJob: Job? = null
    internal var startupDeferredTasksJob: Job? = null
    internal var autoSkipJob: Job? = null
    internal var autoSkipDelayMs: Long = 650L
    internal var consecutiveAutoSkipCount: Int = 0
    internal val autoSkippedSongIds = LinkedHashSet<String>()
    internal val shuffleHistoryStack = ArrayDeque<String>()
    private var toastSequenceCounter: Long = 0L
    internal var lastClimaxSkipSongId: String = ""
    internal var lastErrorRetrySongId: String = ""
    @Volatile
    internal var hasTriggeredStartupAutoPlay: Boolean = false
    internal var isCurrentTrackStartupResume: Boolean = false
    // 预留 80ms（约首屏 5~10 个 VSYNC 帧）让主线程优先完成首帧 Compose 组合绘制，期间与 Application IO 预解析完全并发零耗时损失
    internal var startupAutoPlayDelayMs: Long = 80L
    // 冷启动唤醒瞬间（如息屏 Doze 刚连上 Wi-Fi/5G）遭遇瞬态网络异常时的静默退避重试阶梯
    internal var startupNetworkRetryDelaysMs: List<Long> = listOf(700L, 1_400L)

    internal var currentUser: String? = VipManager.accounts.state.value.currentId
    internal val songsByMediaId = mutableMapOf<String, Song>()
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
    internal var nextShuffleIndex: Int = -1
    internal var prefetchedNextQueueIndex: Int = -1
    internal var prefetchedNextSongKey: String = ""
    internal var pendingSeekPositionMs: Long = -1L
    internal var pendingSeekElapsedMs: Long = 0L
    @Volatile
    internal var lastSerializedQueueRef: List<Song>? = null
    @Volatile
    internal var lastSerializedQueueJson: String = "[]"
    @Volatile
    internal var lastSerializedRecentQueuesRef: List<SavedPlayQueue>? = null
    @Volatile
    internal var lastSerializedRecentQueuesJson: String = "[]"
    @Volatile
    internal var lastWrittenQueueJson: String? = null
    @Volatile
    internal var lastWrittenRecentJson: String? = null
    @Volatile
    internal var lastWrittenQueueUserKey: String? = null
    @Volatile
    internal var isAppInForeground: Boolean = true
    internal var lastWidgetSongId: String = ""
    internal var lastCloudHandoffSongId: String = ""
    internal var lastCloudHandoffAtMs: Long = 0L
    @Volatile
    internal var lastLoadedMediaSongId: String = ""
    @Volatile
    internal var lastLoadedMediaUrlAtMs: Long = 0L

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
        if (!inForeground && changed) {
            // 退入后台/息屏时立即落盘最新播放进度，防止进程被系统回收后下次冷启动丢失最后数秒进度
            persistPositionOnlyAsync()
            return
        }
        if (inForeground && changed) {
            val btConnectedNow = PlaybackService.refreshBluetoothConnectionSnapshot(getApplication())
            if (mutableState.value.isBluetoothAudioConnected != btConnectedNow) {
                mutableState.update { it.copy(isBluetoothAudioConnected = btConnectedNow) }
                syncEffectiveLyricOffsetToBridge()
                val curPos = currentSmoothPositionMs()
                updateLyricIndex(curPos)
                SystemLyricBridge.onEffectiveLyricOffsetUpdated(curPos)
            }
            syncPlayer()
            if (mutableState.value.isPlaying || resolveJob?.isActive == true) {
                startProgressUpdates()
            }
        }
    }

    internal fun resolveEffectiveIsPlaying(player: Player, isResolving: Boolean): Boolean {
        if (isPausingWithFade) return false
        if (isResolving) return mutableState.value.isPlaying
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

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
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
            val failedSong = mutableState.value.currentSong
            if (failedSong != null && lastErrorRetrySongId != failedSong.id) {
                lastErrorRetrySongId = failedSong.id
                val retryPos = currentSmoothPositionMs().takeIf { it > 0L } ?: mutableState.value.currentPositionMs
                VipManager.music.clearSongPlaybackCache(failedSong)
                lastLoadedMediaSongId = ""
                lastLoadedMediaUrlAtMs = 0L
                clearPersistedStartupResolvedUrlTimestamp()
                playSong(
                    song = failedSong.copy(playUrl = ""),
                    queue = mutableState.value.playlistQueue,
                    seekToPositionMs = retryPos,
                    preserveListenSession = true
                )
                return
            }
            if (failedSong != null &&
                !isPureNetworkConnectivityError(error) &&
                tryScheduleAutoSkipUnavailableTrack(failedSong, error, isDecoderFailure = true)
            ) {
                return
            }
            val friendlyMsg = formatFriendlyPlaybackError(error)
            mutableState.value = mutableState.value.copy(
                loading = false,
                isPlaying = false,
                error = friendlyMsg,
                toastMessage = friendlyMsg,
                toastEventId = ++toastSequenceCounter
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
    internal var lastPersonalFmRefillRequestAtMs: Long = 0L
    internal var queueReorderCommitJob: Job? = null

    fun setPlayerSheetExpanded(expanded: Boolean) {
        val prev = isPlayerSheetExpanded
        isPlayerSheetExpanded = expanded
        if (expanded && !prev && isAppInForeground && mutableState.value.isPlaying) {
            progressJob?.cancel()
            progressJob = null
            startProgressUpdates()
        }
    }

    init {
        val context = application.applicationContext
        com.concept.music.service.AppPermissionManager.init(context)
        com.concept.music.service.AppPermissionManager.onMotionPermissionSyncedCallback = { enabled ->
            if (mutableState.value.motionOrientationPermissionEnabled != enabled) {
                mutableState.value = mutableState.value.copy(motionOrientationPermissionEnabled = enabled)
            }
        }
        restorePersistedPlaybackState()
        com.concept.music.service.CarSessionManager.onApplyAudioFocusModeCallback = { mode ->
            viewModelScope.launch(Dispatchers.Main) {
                applyTransientCarAudioFocusMode(mode)
            }
        }
        // 车载会话初始化与蓝牙路由快照检查移出主线程冷启动路径，消除首帧 SharedPreferences/Binder 同步阻塞
        viewModelScope.launch(Dispatchers.IO) {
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
            val (updatedRecent, activeId) = syncActiveQueueInRecent(
                queue = list,
                currentIndex = safeIdx,
                currentActiveId = mutableState.value.activeQueueId,
                existingRecent = mutableState.value.recentQueues
            )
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
                    isPersonalFmQueue = isPersonalFm,
                    currentPositionMs = 0L,
                    durationMs = resolvedSong.durationMs,
                    currentQualityLabel = qualityLabel,
                    isPlaying = true,
                    climaxUnlockedForCurrentSong = false,
                    songDetail = VipManager.music.songDetail(resolvedSong),
                    commentTargetSong = null,
                    comments = emptyList(),
                    commentCount = 0
                )
            }
            startNewPlaybackSegment(resolvedSong, resolvedSong.id, recordHistory = true)
            startProgressUpdates()
            loadLyric(resolvedSong)
            loadComments(isRefresh = true)
            persistPlaybackStateAsync()
            prefetchNextSong(list, safeIdx)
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
        // 异步回补同步一次蓝牙音频路由状态，消除冷启动主线程 AudioManager Binder IPC 阻塞与竞态窗口
        viewModelScope.launch(Dispatchers.IO) {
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
                    mutableState.update { cur ->
                        val hasSvcTimer = svcSleep.remainingSec > 0L || svcSleep.pendingStopAtTrackEnd
                        val nextStopPref = if (hasSvcTimer) svcSleep.stopAfterCurrentSong else cur.sleepStopAfterCurrentSong
                        if (cur.sleepTimerRemainingSec == svcSleep.remainingSec &&
                            cur.sleepPendingStopAtTrackEnd == svcSleep.pendingStopAtTrackEnd &&
                            cur.sleepStopAfterCurrentSong == nextStopPref
                        ) cur else cur.copy(
                            sleepTimerRemainingSec = svcSleep.remainingSec,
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

        val connectControllerAction = {
            runCatching {
                val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
                val mainExecutor = runCatching {
                    androidx.core.content.ContextCompat.getMainExecutor(context)
                }.getOrElse {
                    java.util.concurrent.Executor { runnable -> runnable.run() }
                }
                controllerFuture = MediaController.Builder(context, token).buildAsync().also { future ->
                    future.addListener({
                        runCatching { future.get() }.onSuccess { player ->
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
                            val btConnectedOnBind = PlaybackService.refreshBluetoothConnectionSnapshot(context)
                            if (mutableState.value.isBluetoothAudioConnected != btConnectedOnBind) {
                                mutableState.update { it.copy(isBluetoothAudioConnected = btConnectedOnBind) }
                                syncEffectiveLyricOffsetToBridge()
                            }
                            // 先调度冷启动自动续播再同步播放器，避免 mediaItemCount==0 时先将乐观播放态拍回暂停并提前刷写小组件
                            scheduleStartupAutoPlayIfEligible()
                            syncPlayer()
                            startProgressUpdates()
                        }.onFailure { error ->
                            mutableState.value = mutableState.value.copy(error = error.message ?: "播放器连接失败")
                        }
                    }, mainExecutor)
                }
            }
        }
        // 开启「启动时自动续播」时立即同步发起 MediaController 异步绑定，与界面渲染和音源预解析完全并发；
        // 未开启自动续播时延后至首帧提交后绑定，保持冷启动图标页轻盈。
        val mainLooper = runCatching { android.os.Looper.getMainLooper() }.getOrNull()
        if (mutableState.value.autoPlayOnStartup || mainLooper == null) {
            connectControllerAction()
        } else {
            android.os.Handler(mainLooper).post { connectControllerAction() }
        }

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
                        prefetchJob?.cancel()
                        startupAutoPlayJob?.cancel()
                        startupDeferredTasksJob?.cancel()
                        activePlayer?.pause()
                        activePlayer?.clearMediaItems()
                        songsByMediaId.clear()
                        lastCloudHandoffSongId = ""
                        lastCloudHandoffAtMs = 0L
                        lastWidgetSongId = ""
                        lastLoadedMediaSongId = ""
                        lastLoadedMediaUrlAtMs = 0L
                        VipManager.music.onAccountChanged()
                        mutableState.value = PlayerUiState()
                        mutablePositionFlow.value = PlaybackPositionSnapshot()
                        restorePersistedPlaybackState()
                    }
                }
            }
        }
    }

    /**
     * 统一冷启动与暖重开（Activity 重建但后台 Service 仍存活）自动续播单入口调度器：
     * - 收敛 `MediaController` 连接回调与 `restorePersistedPlaybackState` 双路径，彻底消除竞态重复起播；
     * - 覆盖「彻底杀进程冷启动 (`mediaItemCount == 0`)」与「按返回退出/后台回收 Activity 但 PlaybackService 停在 PAUSED/IDLE (`mediaItemCount > 0`)」全场景；
     * - 当 Service 残留旧 `MediaItem` 且距上次解析已超防盗链有效期（>15 分钟且未完整缓存）时，自动重解析新链接再起播，彻底杜绝 HTTP 403 卡死或无声。
     */
    internal fun scheduleStartupAutoPlayIfEligible() {
        if (hasTriggeredStartupAutoPlay) return
        val st = mutableState.value
        val player = activePlayer ?: return
        if (!st.autoPlayOnStartup || st.currentSong == null) return
        if (player.isPlaying || player.playWhenReady || resolveJob?.isActive == true) {
            hasTriggeredStartupAutoPlay = true
            return
        }

        hasTriggeredStartupAutoPlay = true
        isCurrentTrackStartupResume = true
        if (playerOverride == null) {
            PlaybackCoordinator.beginStartupAudioQuietWindow(6_500L)
        }
        startupAutoPlayJob?.cancel()

        fun executeResume(targetPlayer: Player, latest: PlayerUiState, song: Song) {
            if (!latest.autoPlayOnStartup || targetPlayer.isPlaying || targetPlayer.playWhenReady || resolveJob?.isActive == true) {
                return
            }
            if (targetPlayer.mediaItemCount == 0) {
                playSong(
                    song = song,
                    queue = latest.playlistQueue,
                    seekToPositionMs = latest.currentPositionMs,
                    isStartupAutoResume = true
                )
                return
            }
            // 暖重开场景：PlaybackService 仍存活并持有上次媒体项，检查是否同曲目、已就绪且链接仍有效
            val sameTrack = targetPlayer.currentMediaItem?.mediaId == song.id
            val resumePos = if (sameTrack && targetPlayer.currentPosition > 0L) {
                targetPlayer.currentPosition
            } else {
                latest.currentPositionMs
            }
            val needsReResolve = !sameTrack ||
                targetPlayer.playbackState == Player.STATE_IDLE ||
                targetPlayer.playbackState == Player.STATE_ENDED ||
                isPersistedStartupUrlStaleForResume(song)
            if (needsReResolve) {
                playSong(
                    song = song,
                    queue = latest.playlistQueue,
                    seekToPositionMs = resumePos,
                    isStartupAutoResume = true
                )
            } else {
                isCurrentTrackStartupResume = true
                PlaybackService.clearViewModelTrackEndStopAck()
                AmbientSoundManager.prepareForAppMusicPlayback()
                if (playerOverride == null && latest.smoothPlayPauseFade && climaxFadeInJob?.isActive != true) {
                    triggerStartupAntiPopFadeIn(targetPlayer)
                } else {
                    targetPlayer.volume = 1f
                }
                targetPlayer.play()
                syncPlayer()
                startProgressUpdates()
                if (latest.currentLyric.lines.isEmpty()) {
                    loadLyric(song)
                }
            }
        }

        val staggerMs = if (playerOverride == null) startupAutoPlayDelayMs.coerceAtLeast(0L) else 0L
        if (staggerMs <= 0L) {
            executeResume(player, st, st.currentSong)
            return
        }
        startupAutoPlayJob = viewModelScope.launch(Dispatchers.Main) {
            delay(staggerMs)
            val latest = mutableState.value
            val p = activePlayer ?: return@launch
            val song = latest.currentSong ?: return@launch
            executeResume(p, latest, song)
        }
    }

    /**
     * 冷启动自动续播或断点切入防爆音微淡入（Anti-Pop Ramp）：
     * 等待 `p.isPlaying`（确保底层 AudioTrack 已建立并开始推流）后再以 ~90ms 微斜坡平滑推满音量，
     * 避免在 AudioTrack 建轨前全部 setVolume 积压至 1ms 内突击下发。
     */
    private fun triggerStartupAntiPopFadeIn(player: Player) {
        playPauseFadeJob?.cancel()
        player.volume = 0.18f
        playPauseFadeJob = viewModelScope.launch {
            try {
                var waitedMs = 0L
                while (waitedMs < 4_000L) {
                    val p = activePlayer ?: break
                    if (p !== player) break
                    if (p.isPlaying) break
                    if (!p.playWhenReady && p.playbackState != Player.STATE_BUFFERING) break
                    delay(12L)
                    waitedMs += 12L
                }
                val steps = 5
                for (step in 1..steps) {
                    val p = activePlayer ?: break
                    if (p !== player || !p.playWhenReady) break
                    val t = step.toFloat() / steps.toFloat()
                    val eased = 1f - (1f - t) * (1f - t)
                    p.volume = (0.18f + 0.82f * eased).coerceIn(0.18f, 1.0f)
                    delay(18L)
                }
            } finally {
                val p = activePlayer
                val st = mutableState.value
                val inSleepFade = !st.sleepStopAfterCurrentSong && st.sleepTimerRemainingSec in 1L..5L
                if (p != null && p === player && !isPausingWithFade && !inSleepFade) {
                    p.volume = 1.0f
                }
            }
        }
    }

    fun clearToastAndError() {
        mutableState.update {
            if (it.error == null && it.toastMessage == null) it
            else it.copy(error = null, toastMessage = null)
        }
    }

    internal fun emitPlayerToast(message: String) {
        val clean = message.trim()
        if (clean.isBlank()) return
        mutableState.update {
            it.copy(
                toastMessage = clean,
                toastEventId = ++toastSequenceCounter
            )
        }
    }

    internal fun cancelPendingAutoSkip(resetLoopGuard: Boolean = true) {
        autoSkipJob?.cancel()
        autoSkipJob = null
        if (resetLoopGuard) {
            consecutiveAutoSkipCount = 0
            autoSkippedSongIds.clear()
        }
    }

    internal fun isPureNetworkConnectivityError(error: Throwable?): Boolean {
        if (error == null) return false
        if (error is androidx.media3.common.PlaybackException) {
            when (error.errorCode) {
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> return true
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> return false
            }
        }
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur is java.net.UnknownHostException ||
                cur is java.net.ConnectException ||
                cur is java.net.SocketTimeoutException ||
                cur is java.net.NoRouteToHostException ||
                cur is javax.net.ssl.SSLException
            ) {
                return true
            }
            val lower = cur.message.orEmpty().lowercase(java.util.Locale.ROOT)
            if (lower.contains("403") || lower.contains("404") ||
                lower.contains("暂无版权") || lower.contains("暂无播放版权") || lower.contains("已下架")
            ) {
                return false
            }
            if (lower.contains("unknownhost") ||
                lower.contains("failed to connect") ||
                lower.contains("unable to resolve host") ||
                lower.contains("no address associated") ||
                lower.contains("network is unreachable") ||
                lower.contains("enetunreach") ||
                lower.contains("econnrefused") ||
                lower.contains("connection timed out") ||
                lower.contains("timed out") ||
                lower.contains("sockettimeout") ||
                lower.contains("connection reset")
            ) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    internal fun isCopyrightOrUnavailableFailure(song: Song, error: Throwable?): Boolean {
        if (song.copyrightUnavailable) return true
        if (isPureNetworkConnectivityError(error)) return false
        val msg = error?.message.orEmpty().lowercase(java.util.Locale.ROOT)
        return msg.contains("暂无播放版权") ||
            msg.contains("暂无版权") ||
            msg.contains("无版权") ||
            msg.contains("已下架") ||
            msg.contains("版权受限") ||
            msg.contains("暂未获取到播放链接") ||
            msg.contains("无法获取歌曲播放地址") ||
            msg.contains("403") ||
            msg.contains("404")
    }

    internal fun formatFriendlyPlaybackError(error: Throwable?): String {
        if (isPureNetworkConnectivityError(error)) {
            return "当前网络不稳定，请检查网络后重试"
        }
        val raw = error?.message.orEmpty().trim()
        val lower = raw.lowercase(java.util.Locale.ROOT)
        return when {
            lower.contains("暂无播放版权") || lower.contains("暂无版权") || lower.contains("无版权") || lower.contains("已下架") ->
                "该歌曲暂无播放版权或已下架"
            lower.contains("unknownhost") || lower.contains("failed to connect") ||
                lower.contains("network") || lower.contains("timeout") || lower.contains("timed out") ->
                "当前网络不稳定，请检查网络后重试"
            lower.contains("source error") || lower.contains("403") || lower.contains("404") ||
                lower.contains("response code") || lower.contains("decoder") ->
                "该歌曲音源暂时失效，请切换其他歌曲或稍后重试"
            raw.isBlank() -> "暂时无法播放该歌曲，请稍后重试"
            else -> raw
        }
    }

    private fun tryScheduleAutoSkipUnavailableTrack(
        failedSong: Song,
        error: Throwable?,
        isDecoderFailure: Boolean = false
    ): Boolean {
        val state = mutableState.value
        val queue = state.playlistQueue
        val copyrightFailure = isCopyrightOrUnavailableFailure(failedSong, error)
        if (!copyrightFailure && !isDecoderFailure) return false
        if (queue.size <= 1 || state.playMode == PlayMode.REPEAT_ONE) return false

        autoSkippedSongIds.add(failedSong.id)
        val maxSkips = minOf(queue.size - 1, 10)
        if (consecutiveAutoSkipCount >= maxSkips) {
            consecutiveAutoSkipCount = 0
            autoSkippedSongIds.clear()
            val stopMsg = if (copyrightFailure) "当前列表歌曲均暂无版权，已停止播放" else "连续多首歌曲无法播放，已暂停播放"
            mutableState.value = state.copy(
                loading = false,
                isPlaying = false,
                error = stopMsg,
                toastMessage = stopMsg,
                toastEventId = ++toastSequenceCounter
            )
            updatePositionSnapshot(positionMs = mutablePositionFlow.value.positionMs, isPlaying = false)
            return true
        }

        val currentIdx = queue.indexOfFirst { it.id == failedSong.id }.takeIf { it >= 0 } ?: state.currentIndex
        val nextIndex: Int? = if (state.playMode == PlayMode.SHUFFLE) {
            val candidates = queue.indices.filter { idx -> queue[idx].id !in autoSkippedSongIds && idx != currentIdx }
            if (candidates.isEmpty()) null else candidates[Random.nextInt(candidates.size)]
        } else {
            var found: Int? = null
            for (step in 1 until queue.size) {
                val cand = (currentIdx + step) % queue.size
                if (queue[cand].id !in autoSkippedSongIds) {
                    found = cand
                    break
                }
            }
            found
        }

        if (nextIndex == null) {
            consecutiveAutoSkipCount = 0
            autoSkippedSongIds.clear()
            val stopMsg = "当前列表歌曲均暂无版权，已停止播放"
            mutableState.value = state.copy(
                loading = false,
                isPlaying = false,
                error = stopMsg,
                toastMessage = stopMsg,
                toastEventId = ++toastSequenceCounter
            )
            updatePositionSnapshot(positionMs = mutablePositionFlow.value.positionMs, isPlaying = false)
            return true
        }

        val nextSong = queue[nextIndex]
        consecutiveAutoSkipCount += 1
        val skipToast = if (copyrightFailure) {
            "《${failedSong.title}》暂无版权，已自动跳过"
        } else {
            "《${failedSong.title}》暂时无法播放，已自动跳过"
        }
        mutableState.value = state.copy(
            loading = false,
            isPlaying = false,
            error = null,
            toastMessage = skipToast,
            toastEventId = ++toastSequenceCounter
        )
        updatePositionSnapshot(positionMs = mutablePositionFlow.value.positionMs, isPlaying = false)

        autoSkipJob?.cancel()
        autoSkipJob = viewModelScope.launch {
            val delayMs = autoSkipDelayMs.coerceAtLeast(0L)
            if (delayMs > 0L) {
                delay(delayMs)
            }
            playSong(
                song = nextSong,
                queue = queue,
                isPersonalFm = state.isPersonalFmQueue,
                isAutoSkipContinuation = true
            )
        }
        return true
    }

    fun playSong(
        song: Song,
        queue: List<Song> = emptyList(),
        seekToPositionMs: Long = 0L,
        preserveListenSession: Boolean = false,
        isPersonalFm: Boolean = false,
        isStartupAutoResume: Boolean = false,
        isAutoSkipContinuation: Boolean = false
    ) {
        if (!isStartupAutoResume) {
            startupAutoPlayJob?.cancel()
        }
        isCurrentTrackStartupResume = isStartupAutoResume
        if (!isAutoSkipContinuation) {
            autoSkipJob?.cancel()
            consecutiveAutoSkipCount = 0
            autoSkippedSongIds.clear()
        }
        startupDeferredTasksJob?.cancel()
        val player = activePlayer ?: run {
            mutableState.value = mutableState.value.copy(error = "播放器正在连接，请稍后重试")
            return
        }

        val list = (queue.ifEmpty { listOf(song) }).distinctBy { it.id }
        val index = list.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
        val userId = VipManager.accounts.state.value.currentId

        if (activePlayingSong != null) {
            settleCurrentPlaybackSegment(
                state = "切换下一首",
                clearActiveSong = activePlayingSong?.id != song.id,
                notifySongCompleted = false
            )
        }

        resolveJob?.cancel()
        prefetchJob?.cancel()
        playPauseFadeJob?.cancel()
        isPausingWithFade = false
        lastClimaxSkipSongId = ""
        pendingSeekPositionMs = -1L

        val initialPrefQuality = mutableState.value.preferredQuality
        val initialPlayQuality = if (initialPrefQuality in song.effectiveQualities) initialPrefQuality else song.highestQuality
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

        val (updatedRecentQueues, newActiveQueueId) = if (isStartupAutoResume) {
            // 冷启动自动续播跳过主线程最近队列血缘集合扫描，交由后台队列恢复协程延后在 IO 线程归并
            mutableState.value.recentQueues to mutableState.value.activeQueueId
        } else {
            syncActiveQueueInRecent(
                queue = list,
                currentIndex = index,
                currentActiveId = mutableState.value.activeQueueId,
                existingRecent = mutableState.value.recentQueues
            )
        }

        updatePositionSnapshot(
            positionMs = seekToPositionMs,
            durationMs = song.durationMs,
            bufferedPositionMs = 0L,
            isPlaying = false
        )
        mutableState.value = mutableState.value.copy(
            loading = true,
            error = null,
            playlistQueue = list,
            currentIndex = index,
            recentQueues = updatedRecentQueues,
            activeQueueId = newActiveQueueId,
            isPersonalFmQueue = isPersonalFm,
            currentSong = song,
            currentPositionMs = seekToPositionMs,
            durationMs = song.durationMs,
            currentQualityLabel = initialQualityLabel,
            isPlaying = true,
            climaxUnlockedForCurrentSong = false,
            songDetail = VipManager.music.songDetail(song),
            commentTargetSong = null,
            comments = emptyList(),
            commentCount = 0
        )
        updatePositionSnapshot(
            positionMs = seekToPositionMs,
            durationMs = song.durationMs,
            bufferedPositionMs = 0L,
            isPlaying = true
        )
        startProgressUpdates()
        if (!isStartupAutoResume) {
            loadLyric(song)
            loadComments(isRefresh = true)
            persistPlaybackStateAsync()
            lastWidgetSongId = song.id
            pushWidgetSongSnapshot(
                song = song,
                queue = mutableState.value.playlistQueue,
                currentIndex = mutableState.value.currentIndex,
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
                val prefQuality = resolveNetworkAwarePreferredQuality(mutableState.value.preferredQuality)
                val useAccompany = mutableState.value.accompanyModeEnabled
                val playQuality = if (prefQuality in song.effectiveQualities) prefQuality else song.highestQuality
                val cachedStartupResult = if (isStartupAutoResume && !useAccompany && playerOverride == null) {
                    withContext(Dispatchers.IO) {
                        tryBuildFullyCachedStartupResult(
                            song = song,
                            preferredQuality = playQuality,
                            seekPositionMs = seekToPositionMs
                        )
                    }
                } else null
                // 长时间静置/隔夜重开且未命中完整本地缓存时：等待 ConceptMusicApp t=0ms 发起的账号 Token 恢复落定（上限 1.5s），
                // 防止拿昨天的过期凭证调用 /v6/priv_url 导致 60 秒试听降级或报错
                if (isStartupAutoResume && cachedStartupResult == null && playerOverride == null && !song.isLocalSong) {
                    var restoreWaitedMs = 0L
                    while (restoreWaitedMs < 1_500L &&
                        VipManager.accounts.state.value.auth == com.concept.music.data.kugou.AuthState.RESTORING
                    ) {
                        delay(40L)
                        restoreWaitedMs += 40L
                    }
                }
                suspend fun resolveOnlineWithStartupResilience(): com.concept.music.data.kugou.PlaybackResult {
                    if (!isStartupAutoResume || song.isLocalSong) {
                        return VipManager.music.resolvePlayback(song, playQuality, useAccompaniment = useAccompany)
                    }
                    val retryDelays = startupNetworkRetryDelaysMs
                    var lastIoEx: java.io.IOException? = null
                    for (attempt in 0..retryDelays.size) {
                        try {
                            return VipManager.music.resolvePlayback(song, playQuality, useAccompaniment = useAccompany)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (ioe: java.io.IOException) {
                            lastIoEx = ioe
                            if (attempt < retryDelays.size) {
                                val waitMs = retryDelays[attempt].coerceAtLeast(0L)
                                if (waitMs > 0L) delay(waitMs)
                            }
                        }
                    }
                    throw lastIoEx ?: java.io.IOException("当前网络不稳定，请检查网络后重试")
                }
                var playbackResult = cachedStartupResult ?: resolveOnlineWithStartupResilience()
                // 隔夜重开 VIP 权益自动补领兜底：若已登录且开启每日自动领 VIP，但续播首次解析拿到 60s 试听片段（因昨日免费 VIP 过期尚未领完今日权益），
                // 立刻同步触发一次自动领取并重解析完整正片，彻底解决隔天冷启动只能听 60 秒试听或越界跳歌的顽疾
                if (isStartupAutoResume &&
                    cachedStartupResult == null &&
                    playbackResult.isFreePart &&
                    !song.isLocalSong &&
                    !useAccompany &&
                    playerOverride == null
                ) {
                    val accState = VipManager.accounts.state.value
                    val curAcc = accState.current
                    val accCtx = VipManager.accounts.context()
                    val todayStr = com.concept.music.data.kugou.today()
                    val bgGuardianAllowed = AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)
                    val shouldTryOvernightClaim = accCtx != null &&
                        accState.auth == com.concept.music.data.kugou.AuthState.READY &&
                        bgGuardianAllowed &&
                        curAcc != null &&
                        curAcc.autoClaim &&
                        (curAcc.completedDay != todayStr || !VipManager.vip.state.value.snapshot.active("svip"))
                    if (shouldTryOvernightClaim && accCtx != null) {
                        val claimOutcome = runCatching {
                            kotlinx.coroutines.withTimeoutOrNull(4_500L) {
                                VipManager.vip.claim(accCtx, automatic = true)
                            }
                        }.getOrNull()
                        if (claimOutcome != null &&
                            (claimOutcome.outcome == com.concept.music.data.kugou.ClaimOutcome.SUCCESS ||
                                claimOutcome.outcome == com.concept.music.data.kugou.ClaimOutcome.ALREADY_DONE)
                        ) {
                            runCatching {
                                VipManager.accounts.context()?.let { latestCtx ->
                                    if (latestCtx.session.vipToken.isNullOrBlank()) {
                                        VipManager.accounts.refreshSession(latestCtx)
                                    }
                                }
                            }
                            VipManager.music.clearSongPlaybackCache(song)
                            val upgraded = runCatching {
                                VipManager.music.resolvePlayback(song, playQuality, useAccompaniment = false)
                            }.getOrNull()
                            if (upgraded != null && upgraded.url.isNotBlank() && !upgraded.isFreePart) {
                                playbackResult = upgraded
                            }
                        }
                    }
                }
                val url = playbackResult.url.takeIf { it.startsWith("http") }
                    ?: song.playUrl.takeIf { it.startsWith("http") }
                    ?: playbackResult.url
                if (lastErrorRetrySongId != song.id) {
                    lastErrorRetrySongId = ""
                }

                if (VipManager.accounts.state.value.currentId != userId) return@launch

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
                                .build()
                        ).build()
                    ListenStatsCoordinator.registerSongs(list)
                    ListenStatsCoordinator.prepareMediaItemLoad(rSong, preserveSession = preserveListenSession)
                    Triple(rSong, mItem, sCacheKey)
                }

                val (resolvedSong, item, streamCacheKey) = if (playerOverride == null) {
                    withContext(Dispatchers.Default) { buildPreparedPayload() }
                } else {
                    buildPreparedPayload()
                }
                val resolvedQuality = resolvedSong.actualPlayQuality ?: playQuality
                val mediaId = item.mediaId
                list.forEach { queued -> songsByMediaId[mediaId(queued)] = queued }
                songsByMediaId[mediaId] = resolvedSong

                val rawTargetSeekMs = if (seekToPositionMs > 0L) {
                    seekToPositionMs
                } else if (mutableState.value.climaxModeEnabled) {
                    resolvedSong.effectiveClimaxStartMs
                } else 0L
                // 若最终音源确为 60s 试听片段且断点进度超过试听尾部，自动归零从头播，避免 ExoPlayer seek 越界瞬间触发 STATE_ENDED 误跳歌
                val targetSeekMs = if (playbackResult.isFreePart && rawTargetSeekMs >= 55_000L) {
                    0L
                } else {
                    rawTargetSeekMs
                }

                if (targetSeekMs > 0L) {
                    player.setMediaItem(item, targetSeekMs)
                } else {
                    player.setMediaItem(item)
                }
                lastLoadedMediaSongId = resolvedSong.id
                lastLoadedMediaUrlAtMs = System.currentTimeMillis()
                player.repeatMode = if (mutableState.value.playMode == PlayMode.REPEAT_ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                AmbientSoundManager.prepareForAppMusicPlayback()
                player.prepare()
                val shouldUseAntiPopRamp = playerOverride == null &&
                    mutableState.value.smoothPlayPauseFade &&
                    (isStartupAutoResume || targetSeekMs > 0L)
                if (mutableState.value.climaxModeEnabled && seekToPositionMs == 0L) {
                    triggerClimaxSmoothFadeIn()
                } else if (shouldUseAntiPopRamp) {
                    triggerStartupAntiPopFadeIn(player)
                } else {
                    player.volume = 1f
                }
                player.play()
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

                val curQueueSnapshot = mutableState.value.playlistQueue
                val updatedQueue = if (playerOverride == null && curQueueSnapshot.size > 1) {
                    withContext(Dispatchers.Default) {
                        curQueueSnapshot.map { if (it.id == resolvedSong.id) resolvedSong else it }
                    }
                } else {
                    curQueueSnapshot.map { if (it.id == resolvedSong.id) resolvedSong else it }
                }
                val stillBuffering = playerOverride == null &&
                    player.playbackState != Player.STATE_READY &&
                    player.playbackState != Player.STATE_ENDED
                consecutiveAutoSkipCount = 0
                autoSkippedSongIds.clear()
                updatePositionSnapshot(
                    positionMs = targetSeekMs,
                    durationMs = resolvedSong.durationMs,
                    bufferedPositionMs = 0L,
                    isPlaying = resolveEffectiveIsPlaying(player, isResolving = false) || mutableState.value.isPlaying
                )
                mutableState.value = mutableState.value.copy(
                    loading = stillBuffering,
                    currentSong = resolvedSong,
                    playlistQueue = updatedQueue,
                    currentPositionMs = targetSeekMs,
                    currentQualityLabel = qualityLabel,
                    isPlaying = resolveEffectiveIsPlaying(player, isResolving = false) || mutableState.value.isPlaying,
                    songDetail = VipManager.music.songDetail(resolvedSong)
                )

                if (isStartupAutoResume && playerOverride == null) {
                    // 音频起播指令已送入 ExoPlayer 后再异步拉取歌词；小组件渲染、评论与下一首预热分级错峰延后，
                    // 彻底消除起播瞬间 Binder IPC / 离屏 Canvas 绘制导致的音频与黑胶首秒卡顿
                    loadLyric(resolvedSong)
                    val targetSongId = resolvedSong.id
                    startupDeferredTasksJob?.cancel()
                    startupDeferredTasksJob = viewModelScope.launch {
                        delay(900L)
                        if (mutableState.value.currentSong?.id == targetSongId) {
                            lastWidgetSongId = resolvedSong.id
                            pushWidgetSongSnapshot(
                                song = resolvedSong,
                                queue = updatedQueue,
                                currentIndex = mutableState.value.currentIndex,
                                isPlaying = mutableState.value.isPlaying,
                                positionMs = currentSmoothPositionMs(),
                                durationMs = resolvedSong.durationMs,
                                clearLyrics = true
                            )
                        }
                        delay(1_100L)
                        if (mutableState.value.currentSong?.id == targetSongId &&
                            !resolvedSong.isLocalSong &&
                            mutableState.value.commentCount <= 0
                        ) {
                            loadComments(isRefresh = true)
                        }
                        delay(900L)
                        if (mutableState.value.currentSong?.id == targetSongId) {
                            prefetchNextSong(mutableState.value.playlistQueue, mutableState.value.currentIndex)
                        }
                    }
                } else {
                    if (isStartupAutoResume) {
                        loadLyric(resolvedSong)
                    }
                    prefetchNextSong(updatedQueue, index)
                    if (!resolvedSong.isLocalSong && mutableState.value.commentCount <= 0) {
                        loadComments(isRefresh = true)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (tryScheduleAutoSkipUnavailableTrack(song, e, isDecoderFailure = false)) {
                    return@launch
                }
                val friendlyError = formatFriendlyPlaybackError(e)
                mutableState.value = mutableState.value.copy(
                    loading = false,
                    isPlaying = false,
                    error = friendlyError,
                    toastMessage = friendlyError,
                    toastEventId = ++toastSequenceCounter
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
            mutableState.value = mutableState.value.copy(
                lyricLoading = true,
                currentLyric = LyricData(),
                currentLyricIndex = -1
            )
            try {
                val data = VipManager.lyric.getLyric(song)
                if (mutableState.value.currentSong?.id == song.id) {
                    mutableState.value = mutableState.value.copy(
                        lyricLoading = false,
                        currentLyric = data
                    )
                    val curPos = currentSmoothPositionMs()
                    updateLyricIndex(curPos)
                    val adjustedPos = (curPos + mutableState.value.effectiveLyricOffsetMs).coerceAtLeast(0L)
                    SystemLyricBridge.updatePlaybackSnapshot(
                        song = song,
                        lyricData = data,
                        currentLyricIndex = mutableState.value.currentLyricIndex,
                        currentPositionMs = adjustedPos,
                        isPlaying = mutableState.value.isPlaying,
                        playMode = mutableState.value.playMode
                    )
                    PlaybackService.notifyCarAvrcpLyricDataUpdated()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (mutableState.value.currentSong?.id == song.id) {
                    mutableState.value = mutableState.value.copy(
                        lyricLoading = false,
                        currentLyric = LyricData()
                    )
                }
            }
        }
    }

    fun togglePlayPause() {
        val hadPendingAutoSkip = autoSkipJob?.isActive == true
        if (hadPendingAutoSkip) {
            cancelPendingAutoSkip(resetLoopGuard = true)
            val st = mutableState.value
            mutableState.value = st.copy(loading = false, isPlaying = false)
            updatePositionSnapshot(positionMs = mutablePositionFlow.value.positionMs, isPlaying = false)
            return
        }
        val state = mutableState.value
        val player = activePlayer
        // 若正处于冷启动待续播或异步解析/缓冲等待阶段（尚未真正出声），点击暂停按钮应立即取消起播并干净落回暂停态
        val isPendingOrResolving = state.isPlaying && (
            resolveJob?.isActive == true ||
                startupAutoPlayJob?.isActive == true ||
                (state.loading && player?.isPlaying != true)
            )
        if (isPendingOrResolving) {
            hasTriggeredStartupAutoPlay = true
            cancelPendingAutoSkip(resetLoopGuard = true)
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
            mutableState.value = state.copy(
                loading = false,
                isPlaying = false,
                currentPositionMs = holdPos
            )
            persistPlaybackStateAsync()
            return
        }
        val readyPlayer = player ?: return
        if (readyPlayer.mediaItemCount == 0 && state.currentSong != null) {
            val resumePos = currentSmoothPositionMs().takeIf { it > 0L } ?: state.currentPositionMs
            playSong(state.currentSong, state.playlistQueue, seekToPositionMs = resumePos)
            return
        }
        playPauseFadeJob?.cancel()
        val useSmoothFade = state.smoothPlayPauseFade && playerOverride == null
        if (readyPlayer.isPlaying && !isPausingWithFade) {
            cancelPendingAutoSkip(resetLoopGuard = true)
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
            val curSong = state.currentSong
            val resumePos = readyPlayer.currentPosition.takeIf { it > 0L }
                ?: currentSmoothPositionMs().takeIf { it > 0L }
                ?: state.currentPositionMs
            // 若底层处于 STATE_IDLE（如划掉任务/停止后残留），或长时间暂停后在线防盗链 URL 已超过 15 分钟且未缓冲到底，
            // 直接走 playSong 刷新有效直链并定位原断点，彻底根除「放了一段时间点播放没反应 / 403 卡死」
            val urlExpiredAfterIdle = curSong != null &&
                !curSong.isLocalSong &&
                isPersistedStartupUrlStaleForResume(curSong) &&
                (readyPlayer.duration <= 0L || readyPlayer.bufferedPosition < readyPlayer.duration - 2_000L)
            if (curSong != null && (readyPlayer.playbackState == Player.STATE_IDLE || urlExpiredAfterIdle)) {
                playSong(curSong, state.playlistQueue, seekToPositionMs = resumePos)
                return
            }
            AmbientSoundManager.prepareForAppMusicPlayback()
            if (readyPlayer.playbackState == Player.STATE_ENDED) {
                readyPlayer.seekTo(0)
            }
            if (useSmoothFade && climaxFadeInJob?.isActive != true) {
                readyPlayer.volume = 0.22f
                readyPlayer.play()
                playPauseFadeJob = viewModelScope.launch {
                    val steps = 5
                    for (step in 1..steps) {
                        delay(32L)
                        activePlayer?.volume = (0.22f + 0.78f * (step.toFloat() / steps)).coerceIn(0.22f, 1.0f)
                    }
                    activePlayer?.volume = 1.0f
                }
            } else {
                readyPlayer.volume = 1f
                readyPlayer.play()
            }
            startProgressUpdates()
        }
    }

    /**
     * 显式开始播放（供 Bluetooth/车载 KEYCODE_MEDIA_PLAY 调用，若已在播则保持幂等不误暂停）
     */
    fun ensurePlaying() {
        val player = activePlayer ?: return
        val state = mutableState.value
        if (player.isPlaying && !isPausingWithFade) return
        if (player.mediaItemCount == 0 && state.currentSong != null) {
            val resumePos = currentSmoothPositionMs().takeIf { it > 0L } ?: state.currentPositionMs
            playSong(state.currentSong, state.playlistQueue, seekToPositionMs = resumePos)
            return
        }
        togglePlayPause()
    }

    /**
     * 显式暂停播放（供 Bluetooth/车载 KEYCODE_MEDIA_PAUSE 调用，覆盖缓冲态 playWhenReady=true）
     */
    fun ensurePaused() {
        val player = activePlayer ?: return
        if ((!player.isPlaying && !player.playWhenReady) || isPausingWithFade) return
        togglePlayPause()
    }

    fun seekTo(positionMs: Long) {
        val maxDur = mutableState.value.durationMs
        val clamped = if (maxDur > 0L) positionMs.coerceIn(0L, maxDur) else positionMs.coerceAtLeast(0L)
        pendingSeekPositionMs = clamped
        pendingSeekElapsedMs = safeElapsedRealtime()
        val player = activePlayer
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
        mutableState.value = st.copy(currentPositionMs = clamped)
        if (player != null && player.mediaItemCount > 0) {
            if (!player.isPlaying || isPausingWithFade) {
                lastAccumulateTickMs = 0L
                lastRecordTimestamp = 0L
            }
            player.seekTo(clamped)
            syncPlayer()
        }
        updateLyricIndex(clamped)
        PlaybackService.notifyCarAvrcpLyricDataUpdated()
        persistPlaybackStateAsync()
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
        mutableState.value = mutableState.value.copy(playMode = nextMode)
        SystemLyricBridge.syncFromAppSettings(playMode = nextMode)
        ConceptMusicWidgetUpdater.updateState(
            context = getApplication(),
            playMode = nextMode
        )
        persistPlaybackStateAsync()
        activePlayer?.repeatMode = if (nextMode == PlayMode.REPEAT_ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        if (nextMode == PlayMode.REPEAT_ONE) {
            activePlayer?.let { player ->
                while (player.mediaItemCount > player.currentMediaItemIndex + 1) {
                    player.removeMediaItem(player.mediaItemCount - 1)
                }
            }
        } else {
            prefetchNextSong(mutableState.value.playlistQueue, mutableState.value.currentIndex)
        }
        return nextMode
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

    private fun recordShuffleHistoryIfNeeded(previousSongId: String?) {
        val cleanId = previousSongId?.trim().orEmpty()
        if (cleanId.isBlank()) return
        if (shuffleHistoryStack.lastOrNull() == cleanId) return
        shuffleHistoryStack.addLast(cleanId)
        while (shuffleHistoryStack.size > 50) {
            shuffleHistoryStack.removeFirst()
        }
    }

    fun skipToNext() {
        val state = mutableState.value
        val queue = state.playlistQueue
        if (queue.isEmpty()) return

        if (state.playMode == PlayMode.SHUFFLE) {
            recordShuffleHistoryIfNeeded(state.currentSong?.id)
        }
        val nextIndex = getNextIndex(queue, state.currentIndex)
        nextShuffleIndex = -1
        val expectedNextSong = queue.getOrNull(nextIndex) ?: return

        playSong(expectedNextSong, queue, isPersonalFm = state.isPersonalFmQueue)
        maybeTriggerPersonalFmInfiniteRefill(queue, nextIndex, state.isPersonalFmQueue)
    }

    fun skipToPrevious() {
        val state = mutableState.value
        val queue = state.playlistQueue
        if (queue.isEmpty()) return

        val prevIndex = when (state.playMode) {
            PlayMode.SHUFFLE -> {
                if (queue.size <= 1) {
                    0
                } else {
                    var historyIdx: Int? = null
                    val currentId = state.currentSong?.id
                    while (shuffleHistoryStack.isNotEmpty() && historyIdx == null) {
                        val prevId = shuffleHistoryStack.removeLast()
                        if (prevId != currentId) {
                            val found = queue.indexOfFirst { it.id == prevId }
                            if (found >= 0) historyIdx = found
                        }
                    }
                    historyIdx ?: run {
                        var rand = Random.nextInt(queue.size)
                        while (rand == state.currentIndex && queue.size > 1) {
                            rand = Random.nextInt(queue.size)
                        }
                        rand
                    }
                }
            }
            PlayMode.REPEAT_ONE, PlayMode.REPEAT_ALL -> {
                if (state.currentIndex - 1 < 0) queue.size - 1 else state.currentIndex - 1
            }
        }
        val expectedPrevSong = queue.getOrNull(prevIndex) ?: return

        playSong(expectedPrevSong, queue, isPersonalFm = state.isPersonalFmQueue)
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
            mutableState.value = mutableState.value.copy(
                isPlaying = false,
                sleepPendingStopAtTrackEnd = false
            )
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
            PlayMode.REPEAT_ALL, PlayMode.SHUFFLE -> {
                skipToNext()
            }
        }
    }

    internal fun syncPlayer() {
        val player = activePlayer ?: return
        val mediaId = player.currentMediaItem?.mediaId
        val song = mutableState.value.currentSong
        val isResolving = resolveJob?.isActive == true || startupAutoPlayJob?.isActive == true
        val hasMedia = player.mediaItemCount > 0
        val isBufferingWithPlayIntent = !isPausingWithFade && hasMedia && player.playbackState == Player.STATE_BUFFERING && player.playWhenReady
        val isAudiblyPlaying = !isResolving && !isPausingWithFade && hasMedia && player.isPlaying

        if (song != null && isAudiblyPlaying) {
            if (playerOverride == null && player.playbackState == Player.STATE_READY) {
                PlaybackCoordinator.notifyStartupAudioStablePlaying()
            }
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

        val rawPlayerPos = if (isResolving || !hasMedia) {
            mutablePositionFlow.value.positionMs.takeIf { it > 0L } ?: mutableState.value.currentPositionMs
        } else {
            player.currentPosition.coerceAtLeast(0)
        }
        val nowElapsed = safeElapsedRealtime()
        val pos = if (!isResolving && pendingSeekPositionMs >= 0L && nowElapsed - pendingSeekElapsedMs in 0L..550L) {
            if (kotlin.math.abs(rawPlayerPos - pendingSeekPositionMs) <= 800L && player.playbackState == Player.STATE_READY) {
                val settled = rawPlayerPos
                pendingSeekPositionMs = -1L
                settled
            } else {
                pendingSeekPositionMs
            }
        } else {
            if (nowElapsed - pendingSeekElapsedMs > 550L) pendingSeekPositionMs = -1L
            rawPlayerPos
        }
        val dur = if (isResolving || !hasMedia) (song?.durationMs ?: 0L) else (player.duration.takeIf { it > 0 } ?: song?.durationMs ?: 0L)
        val buf = if (isResolving || !hasMedia) 0L else player.bufferedPosition.coerceAtLeast(0)
        val isPlayingNow = resolveEffectiveIsPlaying(player, isResolving)

        if (song != null && isAudiblyPlaying && csccSegmentOpen) {
            val remainTrackForCheckpoint = if (dur > 0L) (dur - pos) else Long.MAX_VALUE
            if (currentEffectivePlayedMs() >= 60_000L && remainTrackForCheckpoint >= 20_000L) {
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
        val deferStartupWidgetPush = isCurrentTrackStartupResume && (isResolving || !isAudiblyPlaying)
        if (!deferStartupWidgetPush && song != null && (st.isPlaying != isPlayingNow || songChangedForWidget)) {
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
        } else if (!deferStartupWidgetPush && song != null && isPlayingNow && dur > 0L) {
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

        if (isCurrentTrackStartupResume && pos >= 2_000L && isAudiblyPlaying) {
            isCurrentTrackStartupResume = false
        }
        val inSleepFinalFade = !st.sleepStopAfterCurrentSong && st.sleepTimerRemainingSec in 1L..5L
        if (inSleepFinalFade) {
            // 保持定时关闭最后 5 秒平滑淡出，不被交叉淡入淡出或音量复位覆盖
        } else if (st.sleepPendingStopAtTrackEnd && st.sleepTimerRemainingSec <= 0L && dur > 5_000L && isPlayingNow) {
            val remainTrackMs = dur - pos
            if (remainTrackMs in 1L..5_000L) {
                player.volume = (remainTrackMs / 5_000f).coerceIn(0.08f, 1f)
            }
        } else if (st.crossfadeSeconds > 0 && !st.climaxModeEnabled && dur > 12_000L && isPlayingNow && climaxFadeInJob?.isActive != true && playPauseFadeJob?.isActive != true) {
            val fadeWindowMs = st.crossfadeSeconds * 1000L
            val remainTrackMs = dur - pos
            if (remainTrackMs in 1L..fadeWindowMs) {
                player.volume = (remainTrackMs.toFloat() / fadeWindowMs.toFloat()).coerceIn(0.15f, 1f)
            } else if (pos < 1_500L && st.crossfadeSeconds >= 2 && !isCurrentTrackStartupResume) {
                // 仅在切歌衔接新曲开头 1.5s 执行交叉淡入，冷启动续播已由防爆音微淡入接管，杜绝起播 25ms 后音量骤降回弹
                player.volume = (0.35f + 0.65f * (pos.toFloat() / 1_500f)).coerceIn(0.35f, 1f)
            } else if (player.volume < 0.99f) {
                player.volume = 1f
            }
        } else if (playPauseFadeJob?.isActive != true && climaxFadeInJob?.isActive != true && !st.climaxModeEnabled && player.volume < 0.99f) {
            player.volume = 1f
        }

        val newLoading = isResolving || (hasMedia && player.playbackState == Player.STATE_BUFFERING)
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
            mutableState.value = st.copy(
                currentSong = updatedSongWithDur,
                songDetail = updatedDetail,
                isPlaying = isPlayingNow,
                currentPositionMs = pos,
                durationMs = dur,
                bufferedPositionMs = buf,
                loading = newLoading
            )
        }
        if (!isResolving) {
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
                mutableState.value = st.copy(
                    currentLyricIndex = index,
                    currentPositionMs = pos
                )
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
            mutableState.value = st.copy(
                currentLyricIndex = -1,
                currentPositionMs = pos
            )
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
        playerSheetExpanded: Boolean = isPlayerSheetExpanded
    ): Long {
        if (!isPlaying) return -1L
        return when {
            inForeground && (playerSheetExpanded || desktopLyricEnabled) -> 120L
            inForeground && needFineVolumeEnvelope -> 240L
            inForeground -> 480L
            desktopLyricEnabled -> 200L
            needFineVolumeEnvelope -> 400L
            else -> 1000L
        }
    }

    internal fun startProgressUpdates() {
        if (controller == null || progressJob?.isActive == true) return
        progressJob = viewModelScope.launch {
            while (isActive) {
                syncPlayer()
                val st = mutableState.value
                val activelyPlayingOrResolving = st.isPlaying ||
                    resolveJob?.isActive == true ||
                    activePlayer?.isPlaying == true ||
                    activePlayer?.playWhenReady == true
                if (!activelyPlayingOrResolving) {
                    // 暂停且无待解析切歌任务时：彻底退出主线程轮询循环（0 次/秒唤醒，零待机功耗），待下次播放或切歌时自动唤醒
                    break
                }

                if (st.isPlaying) {
                    val now = safeElapsedRealtime()
                    if (now - lastPersistPosTimestamp >= 5_000L) {
                        lastPersistPosTimestamp = now
                        persistPositionOnlyAsync()
                    }
                }

                val needFineVolumeEnvelope = st.climaxModeEnabled ||
                    st.crossfadeSeconds > 0 ||
                    (st.sleepPendingStopAtTrackEnd && st.sleepTimerRemainingSec <= 5L)
                val delayMs = computeOptimalProgressPollIntervalMs(
                    isPlaying = true,
                    inForeground = isAppInForeground,
                    desktopLyricEnabled = SystemLyricBridge.state.value.floatingCapsuleEnabled,
                    needFineVolumeEnvelope = needFineVolumeEnvelope,
                    playerSheetExpanded = isPlayerSheetExpanded
                ).coerceAtLeast(120L)

                delay(delayMs)
            }
        }
    }

    override fun onCleared() {
        persistPlaybackStateAsync()
        settleCurrentPlaybackSegment(
            state = "手动停止",
            clearActiveSong = true,
            notifySongCompleted = false
        )
        resolveJob?.cancel()
        lyricJob?.cancel()
        commentsJob?.cancel()
        progressJob?.cancel()
        prefetchJob?.cancel()
        sleepTimerJob?.cancel()
        climaxFadeInJob?.cancel()
        playPauseFadeJob?.cancel()
        startupAutoPlayJob?.cancel()
        startupDeferredTasksJob?.cancel()
        autoSkipJob?.cancel()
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
        activePlayer?.removeListener(listener)
        controllerFuture?.let(MediaController::releaseFuture)
        super.onCleared()
    }

    // ==================== 模块化扩展方法门面委托（保持外部调用签名 100% 兼容） ====================
    internal fun currentEffectivePlayedMs(nowElapsed: Long = safeElapsedRealtime()): Long =
        currentEffectivePlayedMsImpl(nowElapsed)

    fun appendPersonalFmQueueSongs(moreSongs: List<Song>) = appendPersonalFmQueueSongsImpl(moreSongs)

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
    fun removeFromQueue(song: Song) = removeFromQueueImpl(song)
    fun clearQueue() = clearQueueImpl()
    fun reorderQueueByMood(mode: String): String = reorderQueueByMoodImpl(mode)
    fun moveQueueItem(fromIndex: Int, toIndex: Int) = moveQueueItemImpl(fromIndex, toIndex)
    internal fun clearPrefetchedPlayerItems() = clearPrefetchedPlayerItemsImpl()

    fun setPreferredQuality(quality: AudioQuality) = setPreferredQualityImpl(quality)
    fun toggleTranslation() = toggleTranslationImpl()
    fun togglePhonetic() = togglePhoneticImpl()
    fun setCoverStyle(style: CoverStyle) = setCoverStyleImpl(style)
    fun setPlayerBackgroundStyle(style: PlayerBackgroundStyle) = setPlayerBackgroundStyleImpl(style)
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
