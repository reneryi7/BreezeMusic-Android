package com.concept.music.service

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 后台媒体服务级睡眠定时倒计时、末尾 5 秒平滑淡出与播完当前曲目即停协调器。
 */
internal object ServiceSleepTimerController {
    private val serviceSleepScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile
    private var serviceSleepJob: Job? = null
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)
    @Volatile
    internal var isAppForegroundForUi: Boolean = true
    private val _sleepTimerState = MutableStateFlow(PlaybackService.ServiceSleepTimerState())
    val sleepTimerState: StateFlow<PlaybackService.ServiceSleepTimerState> = _sleepTimerState.asStateFlow()

    fun wakeUpForVisibleSync() {
        if (serviceSleepJob?.isActive == true) {
            wakeSignal.trySend(Unit)
        }
    }

    @Volatile
    var selectedPresetMinutes: Int = 0

    @Volatile
    internal var onExitAppActionOverride: (() -> Unit)? = null

    @Volatile
    private var pendingViewModelTrackEndStopAckUntilMs: Long = 0L

    private val mainHandler: Handler? by lazy {
        runCatching { Looper.getMainLooper()?.let { Handler(it) } }.getOrNull()
    }

    private inline fun onPlayerMain(
        crossinline activePlayerProvider: () -> Player?,
        crossinline action: (Player) -> Unit
    ) {
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull()
        if (mainLooper == null || Looper.myLooper() == mainLooper) {
            activePlayerProvider()?.let { p -> runCatching { action(p) } }
        } else {
            (mainHandler ?: Handler(mainLooper)).post {
                activePlayerProvider()?.let { p -> runCatching { action(p) } }
            }
        }
    }

    fun updateSelectedPresetMinutes(minutes: Int) {
        selectedPresetMinutes = minutes.coerceAtLeast(0)
    }

    fun safeServiceElapsedRealtime(): Long =
        runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L).takeIf { it > 0L }
            ?: System.currentTimeMillis()

    fun clearViewModelTrackEndStopAck() {
        pendingViewModelTrackEndStopAckUntilMs = 0L
    }

    fun consumeViewModelTrackEndStopAck(): Boolean {
        val deadline = pendingViewModelTrackEndStopAckUntilMs
        if (deadline <= 0L) return false
        pendingViewModelTrackEndStopAckUntilMs = 0L
        return safeServiceElapsedRealtime() <= deadline
    }

    fun startServiceSleepTimer(
        minutes: Int,
        stopAfterCurrentSong: Boolean,
        exitAppOnFinish: Boolean = _sleepTimerState.value.exitAppOnFinish,
        activePlayerProvider: () -> Player?
    ) {
        serviceSleepJob?.cancel()
        serviceSleepJob = null
        pendingViewModelTrackEndStopAckUntilMs = 0L
        if (minutes <= 0) {
            selectedPresetMinutes = 0
            onPlayerMain(activePlayerProvider) { p ->
                p.volume = 1f
            }
            _sleepTimerState.value = PlaybackService.ServiceSleepTimerState(
                remainingSec = 0L,
                stopAfterCurrentSong = stopAfterCurrentSong,
                pendingStopAtTrackEnd = stopAfterCurrentSong,
                exitAppOnFinish = exitAppOnFinish
            )
            PlaybackService.syncSleepStopAtTrackEndHint()
            return
        }
        val totalSec = minutes.toLong() * 60L
        _sleepTimerState.value = PlaybackService.ServiceSleepTimerState(
            remainingSec = totalSec,
            stopAfterCurrentSong = stopAfterCurrentSong,
            pendingStopAtTrackEnd = stopAfterCurrentSong,
            exitAppOnFinish = exitAppOnFinish
        )
        PlaybackService.syncSleepStopAtTrackEndHint()
        serviceSleepJob = serviceSleepScope.launch {
            val endElapsedMs = safeServiceElapsedRealtime() + totalSec * 1000L
            while (true) {
                val remMs = (endElapsedMs - safeServiceElapsedRealtime()).coerceAtLeast(0L)
                val remSec = (remMs + 999L) / 1000L
                var stopPrefSnapshot = false
                _sleepTimerState.update { cur ->
                    stopPrefSnapshot = cur.stopAfterCurrentSong
                    cur.copy(remainingSec = remSec)
                }
                if (remSec <= 0L) break
                if (remSec in 1L..5L && !stopPrefSnapshot) {
                    val fadeVol = (remSec / 5f).coerceIn(0.10f, 1f)
                    onPlayerMain(activePlayerProvider) { it.volume = fadeVol }
                }
                val uiVisible = isAppForegroundForUi && SystemLyricBridge.isScreenInteractiveCached
                val sleepMs = if (remSec <= 6L || uiVisible) {
                    1_000L
                } else {
                    // 熄屏或退后台且尚未进入末尾 5s 淡出期：精确长休眠，亮屏/回前台瞬间由 wakeSignal 打断补刷
                    (remMs - 5_500L).coerceIn(1_000L, 60_000L)
                }
                if (sleepMs <= 1_000L) {
                    delay(sleepMs)
                } else {
                    withTimeoutOrNull(sleepMs) { wakeSignal.receive() }
                }
            }
            selectedPresetMinutes = 0
            var shouldWaitTrackEnd = false
            var shouldExitApp = false
            _sleepTimerState.update { latest ->
                shouldWaitTrackEnd = latest.stopAfterCurrentSong
                shouldExitApp = latest.exitAppOnFinish
                latest.copy(
                    remainingSec = 0L,
                    pendingStopAtTrackEnd = latest.stopAfterCurrentSong
                )
            }
            if (shouldWaitTrackEnd) {
                // 不再破坏性 removeMediaItem 破坏预载队列，仅恢复满音量并交由播完当前曲目拦截停播
                PlaybackService.syncSleepStopAtTrackEndHint()
                onPlayerMain(activePlayerProvider) { playerInst ->
                    playerInst.volume = 1f
                }
            } else {
                PlaybackService.syncSleepStopAtTrackEndHint()
                onPlayerMain(activePlayerProvider) { playerInst ->
                    playerInst.pause()
                    playerInst.volume = 1f
                }
                if (shouldExitApp) {
                    PlaybackService.requestSleepTimerExitApp()
                }
            }
        }
    }

    fun updateSleepExitAppOnFinishPref(exitApp: Boolean) {
        _sleepTimerState.update { cur ->
            if (cur.exitAppOnFinish == exitApp) cur else cur.copy(exitAppOnFinish = exitApp)
        }
    }

    fun updateSleepStopAfterCurrentSongPref(
        stopAfter: Boolean,
        activePlayerProvider: (() -> Player?)? = null
    ) {
        _sleepTimerState.update { cur ->
            val nextPending = if (cur.remainingSec > 0L) stopAfter else cur.pendingStopAtTrackEnd && stopAfter
            cur.copy(
                stopAfterCurrentSong = stopAfter,
                pendingStopAtTrackEnd = nextPending
            )
        }
        PlaybackService.syncSleepStopAtTrackEndHint()
        if (stopAfter && activePlayerProvider != null) {
            onPlayerMain(activePlayerProvider) { p -> p.volume = 1f }
        }
    }

    fun clearPendingTrackEndStop(activePlayerProvider: (() -> Player?)? = null) {
        var cleared = false
        _sleepTimerState.update { cur ->
            if (cur.pendingStopAtTrackEnd && cur.remainingSec == 0L) {
                cleared = true
                cur.copy(pendingStopAtTrackEnd = false)
            } else {
                cur
            }
        }
        if (cleared) {
            pendingViewModelTrackEndStopAckUntilMs = 0L
            PlaybackService.syncSleepStopAtTrackEndHint()
            if (activePlayerProvider != null) {
                onPlayerMain(activePlayerProvider) { p -> p.volume = 1f }
            }
        }
    }

    fun cancelServiceSleepTimer(activePlayerProvider: () -> Player?) {
        serviceSleepJob?.cancel()
        serviceSleepJob = null
        selectedPresetMinutes = 0
        pendingViewModelTrackEndStopAckUntilMs = 0L
        onPlayerMain(activePlayerProvider) { p ->
            p.volume = 1f
        }
        _sleepTimerState.update {
            it.copy(
                remainingSec = 0L,
                pendingStopAtTrackEnd = false
            )
        }
        PlaybackService.syncSleepStopAtTrackEndHint()
    }

    fun consumePendingTrackEndStopWithExitFlag(markViewModelAck: Boolean = false): Pair<Boolean, Boolean> {
        var consumed = false
        var exitApp = false
        _sleepTimerState.update { cur ->
            if (!cur.pendingStopAtTrackEnd || cur.remainingSec > 0L) {
                cur
            } else {
                consumed = true
                exitApp = cur.exitAppOnFinish
                cur.copy(pendingStopAtTrackEnd = false)
            }
        }
        if (consumed) {
            if (markViewModelAck) {
                pendingViewModelTrackEndStopAckUntilMs = safeServiceElapsedRealtime() + 4_000L
            }
            PlaybackService.syncSleepStopAtTrackEndHint()
        }
        return consumed to exitApp
    }

    fun consumePendingTrackEndStop(markViewModelAck: Boolean = false): Boolean =
        consumePendingTrackEndStopWithExitFlag(markViewModelAck).first
}
