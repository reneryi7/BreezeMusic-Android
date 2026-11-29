package com.concept.music.service

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 后台媒体服务级睡眠定时倒计时、末尾 5 秒平滑淡出与播完当前曲目即停协调器。
 */
internal object ServiceSleepTimerController {
    private val serviceSleepScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var serviceSleepJob: Job? = null
    private val _sleepTimerState = MutableStateFlow(PlaybackService.ServiceSleepTimerState())
    val sleepTimerState: StateFlow<PlaybackService.ServiceSleepTimerState> = _sleepTimerState.asStateFlow()

    @Volatile
    private var pendingViewModelTrackEndStopAckUntilMs: Long = 0L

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
        activePlayerProvider: () -> ExoPlayer?
    ) {
        serviceSleepJob?.cancel()
        serviceSleepJob = null
        pendingViewModelTrackEndStopAckUntilMs = 0L
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull()
        fun onPlayerMain(action: (ExoPlayer) -> Unit) {
            val p = activePlayerProvider() ?: return
            if (mainLooper == null || Looper.myLooper() == mainLooper) {
                runCatching { action(p) }
            } else {
                Handler(mainLooper).post { runCatching { action(p) } }
            }
        }
        if (minutes <= 0) {
            onPlayerMain { p ->
                p.volume = 1f
                if (stopAfterCurrentSong) {
                    while (p.mediaItemCount > p.currentMediaItemIndex + 1) {
                        p.removeMediaItem(p.mediaItemCount - 1)
                    }
                }
            }
            _sleepTimerState.value = PlaybackService.ServiceSleepTimerState(
                remainingSec = 0L,
                stopAfterCurrentSong = stopAfterCurrentSong,
                pendingStopAtTrackEnd = stopAfterCurrentSong
            )
            return
        }
        val totalSec = minutes.toLong() * 60L
        _sleepTimerState.value = PlaybackService.ServiceSleepTimerState(
            remainingSec = totalSec,
            stopAfterCurrentSong = stopAfterCurrentSong,
            pendingStopAtTrackEnd = stopAfterCurrentSong
        )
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
                    onPlayerMain { it.volume = fadeVol }
                }
                delay(1000L)
            }
            var shouldWaitTrackEnd = false
            _sleepTimerState.update { latest ->
                shouldWaitTrackEnd = latest.stopAfterCurrentSong
                latest.copy(
                    remainingSec = 0L,
                    pendingStopAtTrackEnd = latest.stopAfterCurrentSong
                )
            }
            if (shouldWaitTrackEnd) {
                onPlayerMain { playerInst ->
                    playerInst.volume = 1f
                    while (playerInst.mediaItemCount > playerInst.currentMediaItemIndex + 1) {
                        playerInst.removeMediaItem(playerInst.mediaItemCount - 1)
                    }
                }
            } else {
                onPlayerMain { playerInst ->
                    playerInst.pause()
                    playerInst.volume = 1f
                }
            }
        }
    }

    fun updateSleepStopAfterCurrentSongPref(stopAfter: Boolean) {
        _sleepTimerState.update { cur ->
            val nextPending = if (cur.remainingSec > 0L) stopAfter else cur.pendingStopAtTrackEnd && stopAfter
            cur.copy(
                stopAfterCurrentSong = stopAfter,
                pendingStopAtTrackEnd = nextPending
            )
        }
    }

    fun cancelServiceSleepTimer(activePlayerProvider: () -> ExoPlayer?) {
        serviceSleepJob?.cancel()
        serviceSleepJob = null
        pendingViewModelTrackEndStopAckUntilMs = 0L
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull()
        activePlayerProvider()?.let { p ->
            if (mainLooper == null || Looper.myLooper() == mainLooper) {
                runCatching { p.volume = 1f }
            } else {
                Handler(mainLooper).post { runCatching { p.volume = 1f } }
            }
        }
        _sleepTimerState.update {
            it.copy(
                remainingSec = 0L,
                pendingStopAtTrackEnd = false
            )
        }
    }

    fun consumePendingTrackEndStop(markViewModelAck: Boolean = false): Boolean {
        var consumed = false
        _sleepTimerState.update { cur ->
            if (!cur.pendingStopAtTrackEnd || cur.remainingSec > 0L) {
                cur
            } else {
                consumed = true
                cur.copy(pendingStopAtTrackEnd = false)
            }
        }
        if (consumed && markViewModelAck) {
            pendingViewModelTrackEndStopAckUntilMs = safeServiceElapsedRealtime() + 4_000L
        }
        return consumed
    }
}
