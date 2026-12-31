package com.concept.music.service

import android.os.Handler
import android.os.Looper
import android.os.MessageQueue
import android.os.SystemClock
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.BasePlayer
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.FlagSet
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 真·双轨交叉淡入淡出（True Equal-Power Crossfade）核心策略与纯函数引擎。
 * 所有策略判定均保持无 Android 强依赖纯函数形态，便于单元测试全覆盖验证。
 */
internal object CrossfadePolicy {
    const val MIN_CROSSFADE_SECONDS = 0
    const val MAX_CROSSFADE_SECONDS = 12
    const val DEFAULT_CROSSFADE_SECONDS = 0

    /** 手动切歌（下一首/上一首/点歌）短时平滑交叉时长（毫秒） */
    const val MANUAL_SKIP_CROSSFADE_MS = 1_000

    /** 自动长交叉旧轨 DSP 淡出提前量（对齐 AudioTrack 250–600ms 硬件 PCM 缓冲延迟，确保扬声器听感交汇点精准对齐） */
    const val AUDIO_TRACK_LATENCY_LEAD_MS = 260L

    /** 淡出归零后的静音排空时间（确保旧轨 AudioTrack 缓冲 100% 播放完静音帧再 stop()，根除咔哒爆音） */
    const val SILENCE_DRAIN_TAIL_MS = 420L

    /** 自动交叉预加载提前量（距交叉起点前 5s 装填副 Deck prepare()，既零卡顿又不长期占内存） */
    const val SECONDARY_PRELOAD_LEAD_MS = 5_000L

    /** 纯后台无 ViewModel 挂载时，提前向 PlaybackCoordinator 请求预解析下一曲的提前量 */
    const val SECONDARY_BG_RESOLVE_LEAD_MS = 7_000L

    /** 暂停或空闲持续超过 45 秒时自动销毁副 Deck，彻底归零额外内存占用 */
    const val SECONDARY_IDLE_RECLAIM_MS = 45_000L

    /** 副 Deck 预加载与交叉窗内的内存缓冲硬上限（6MB，较主 Deck 32MB 削减 81%） */
    const val SECONDARY_MAX_BUFFER_BYTES = 6 * 1024 * 1024

    /** 参与自动跨曲交叉的最短曲目时长阈值 */
    const val MIN_TRACK_DURATION_FOR_AUTO_XFADE_MS = 10_000L

    /** 自动短曲保护最低有效交叉时长（低于此值直接退化为无缝衔接） */
    const val MIN_EFFECTIVE_AUTO_XFADE_MS = 800L

    /** 快速连切或拖动 Seek 打断旧淡出轨时的急速压零收尾时长 */
    const val INTERRUPT_QUICK_FADE_MS = 150

    /**
     * 计算当前切歌周期的有效自动交叉时长（毫秒）。返回 `0L` 表示本次跳过自动交叉并优雅退化为标准无缝切歌。
     */
    fun computeEffectiveAutoCrossfadeMs(
        configuredSeconds: Int,
        currentDurationMs: Long,
        nextDurationMs: Long,
        repeatMode: Int,
        climaxModeEnabled: Boolean,
        sleepPendingStopAtTrackEnd: Boolean
    ): Long {
        val clampedSec = configuredSeconds.coerceIn(MIN_CROSSFADE_SECONDS, MAX_CROSSFADE_SECONDS)
        if (climaxModeEnabled || sleepPendingStopAtTrackEnd) return 0L
        if (clampedSec <= 0 || repeatMode == Player.REPEAT_MODE_ONE) return 0L
        if (currentDurationMs < MIN_TRACK_DURATION_FOR_AUTO_XFADE_MS) return 0L
        if (nextDurationMs in 1L until MIN_TRACK_DURATION_FOR_AUTO_XFADE_MS) return 0L

        val desiredMs = clampedSec * 1_000L
        val shortestKnownMs = if (nextDurationMs > 0L) {
            minOf(currentDurationMs, nextDurationMs)
        } else {
            currentDurationMs
        }
        val safeGuardThresholdMs = maxOf(15_000L, (desiredMs * 5L) / 2L)
        if (shortestKnownMs < safeGuardThresholdMs) {
            val shrunk = minOf(desiredMs, shortestKnownMs / 4L)
            return if (shrunk >= MIN_EFFECTIVE_AUTO_XFADE_MS) shrunk else 0L
        }
        return desiredMs
    }

    /**
     * 判定本次手动切换曲目是否应执行短时平滑交叉：
     * 严格排除同一首曲目切音质/重试、断点续播（startPositionMs > 0）、未在播放态以及副歌速刷模式，
     * 彻底避免同曲叠加相位抵消或非播放态无谓换槽。
     */
    fun shouldTriggerManualSkipCrossfade(
        manualSkipEnabled: Boolean,
        isPrimaryActivelyPlaying: Boolean,
        currentMediaId: String?,
        targetMediaId: String?,
        startPositionMs: Long,
        climaxModeEnabled: Boolean
    ): Boolean {
        if (!manualSkipEnabled || !isPrimaryActivelyPlaying || climaxModeEnabled) return false
        if (startPositionMs > 0L && startPositionMs != C.TIME_UNSET) return false
        if (currentMediaId.isNullOrBlank() || targetMediaId.isNullOrBlank()) return false
        return currentMediaId != targetMediaId
    }

    /**
     * 等功率交叉淡入淡出正余弦曲线：`out^2 + in^2 = 1`，保证重叠中段响度平滑恒定无塌陷。
     */
    fun computeEqualPowerGains(progress: Float): Pair<Float, Float> {
        val t = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
        val theta = t.toDouble() * (PI * 0.5)
        val outGain = cos(theta).coerceIn(0.0, 1.0).toFloat()
        val inGain = sin(theta).coerceIn(0.0, 1.0).toFloat()
        return outGain to inGain
    }

    /**
     * 将曲目内剩余时长换算为考虑倍速后的真实墙钟单次闹钟延迟（毫秒）。
     */
    fun computeWallDelayMs(
        remainingTrackMs: Long,
        leadMs: Long,
        playbackSpeed: Float
    ): Long {
        val safeSpeed = if (playbackSpeed.isFinite()) playbackSpeed.coerceIn(0.5f, 2.0f) else 1.0f
        val deltaTrackMs = (remainingTrackMs - leadMs).coerceAtLeast(0L)
        return (deltaTrackMs.toDouble() / safeSpeed.toDouble()).toLong().coerceAtLeast(0L)
    }
}

/**
 * 自适应主/副 Deck 缓冲限容控制器：
 * - 处于副 Deck 预加载/交叉角色时：强制限制缓冲不超过 `crossfadeMs + 5s` 且内存封顶 6MB，峰值增量削减 81%；
 * - 晋升为主 Deck 的瞬间：零停顿切回完整 30s–120s / 32MB（车机 45s–180s / 48MB）单次射频突发省电缓冲。
 */
@OptIn(UnstableApi::class)
internal class AdaptiveDeckLoadControl(
    private val fullDelegate: DefaultLoadControl,
    initialPrimaryRole: Boolean,
    private val secondaryMaxBufferBytes: Int = CrossfadePolicy.SECONDARY_MAX_BUFFER_BYTES
) : LoadControl {

    @Volatile
    var isPrimaryRole: Boolean = initialPrimaryRole

    @Volatile
    var secondaryMaxBufferDurationMs: Long = 17_000L

    override fun onPrepared() = fullDelegate.onPrepared()

    override fun onTracksSelected(
        timeline: Timeline,
        mediaPeriodId: MediaSource.MediaPeriodId,
        renderers: Array<Renderer>,
        trackGroups: TrackGroupArray,
        trackSelections: Array<ExoTrackSelection>
    ) = fullDelegate.onTracksSelected(timeline, mediaPeriodId, renderers, trackGroups, trackSelections)

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onTracksSelected(
        renderers: Array<Renderer>,
        trackGroups: TrackGroupArray,
        trackSelections: Array<ExoTrackSelection>
    ) = fullDelegate.onTracksSelected(renderers, trackGroups, trackSelections)

    override fun onStopped() = fullDelegate.onStopped()

    override fun onReleased() = fullDelegate.onReleased()

    override fun getAllocator(): Allocator = fullDelegate.allocator

    override fun getBackBufferDurationUs(): Long = fullDelegate.backBufferDurationUs

    override fun retainBackBufferFromKeyframe(): Boolean = fullDelegate.retainBackBufferFromKeyframe()

    override fun shouldContinueLoading(
        playbackPositionUs: Long,
        bufferedDurationUs: Long,
        playbackSpeed: Float
    ): Boolean {
        if (!isPrimaryRole) {
            val maxUs = secondaryMaxBufferDurationMs.coerceIn(6_000L, 20_000L) * 1_000L
            if (bufferedDurationUs >= maxUs) return false
            if (fullDelegate.allocator.totalBytesAllocated >= secondaryMaxBufferBytes) return false
        }
        return fullDelegate.shouldContinueLoading(playbackPositionUs, bufferedDurationUs, playbackSpeed)
    }

    override fun shouldStartPlayback(
        timeline: Timeline,
        mediaPeriodId: MediaSource.MediaPeriodId,
        bufferedDurationUs: Long,
        playbackSpeed: Float,
        rebuffering: Boolean,
        targetLiveOffsetUs: Long
    ): Boolean = fullDelegate.shouldStartPlayback(
        timeline,
        mediaPeriodId,
        bufferedDurationUs,
        playbackSpeed,
        rebuffering,
        targetLiveOffsetUs
    )

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun shouldStartPlayback(
        bufferedDurationUs: Long,
        playbackSpeed: Float,
        rebuffering: Boolean,
        targetLiveOffsetUs: Long
    ): Boolean = fullDelegate.shouldStartPlayback(
        bufferedDurationUs,
        playbackSpeed,
        rebuffering,
        targetLiveOffsetUs
    )
}

/**
 * 内部单路 Deck 载体：每路持有独立 ExoPlayer、独立 64-bit 母带处理器与独立动态限容 LoadControl。
 */
@OptIn(UnstableApi::class)
internal class CrossfadeDeckSlot(
    val slotId: Int,
    val exoPlayer: ExoPlayer,
    val masteringProcessor: ConceptMasteringAudioProcessor,
    val loadControl: AdaptiveDeckLoadControl,
    val isPrimaryDeckFlag: java.util.concurrent.atomic.AtomicBoolean = java.util.concurrent.atomic.AtomicBoolean(true)
)

/**
 * 服务级零负担真·交叉淡入淡出透明播放器门面 (`DualDeckCrossfadePlayer`)：
 * 1. **关闭态物理零负担**：默认 `crossfadeSeconds == 0 && !manualSkipCrossfadeEnabled` 时永不创建副 Deck，
 *    所有操作 100% 直通单一 `primaryDeck`，零额外内存/线程/CPU，熄屏 `AudioOffload` 完好保留；
 * 2. **开启态按需错峰建池 + 空闲/低内存自动回收**：借 `Looper.IdleHandler` 错峰建副 Deck 避开 120Hz 动画，
 *    闲置维持 `IDLE` 零解码器占用，连续暂停 45s 或收到 `onTrimMemory` 自动销毁释放；
 * 3. **音频线程 48kHz 样本级等功率包络**：自动跨曲交叉（1–12s）100% 下沉至 `ConceptMasteringAudioProcessor` 执行，
 *    配合 260ms AudioTrack 缓冲提前量与 420ms 静音排空尾窗，主线程零高频轮询、零 `onVolumeChanged` IPC、零爆音；
 * 4. **事件驱动零轮询调度**：整首曲目仅发单次精确延迟闹钟触发预载与交叉，曲中唤醒次数 = 0；
 * 5. **回调屏障严格隔离**：退居后台淡出或预载中的副 Deck 所有事件均内部消化，绝不向 `MediaSession`/UI 泄漏脏状态。
 */
@OptIn(UnstableApi::class)
internal class DualDeckCrossfadePlayer(
    private val deckFactory: (slotId: Int, initialPrimary: Boolean) -> CrossfadeDeckSlot,
    private val onRequestBackgroundPreloadNext: ((currentMediaId: String?) -> Unit)? = null,
    private val onPrimaryAudioSessionIdChanged: ((audioSessionId: Int) -> Unit)? = null,
    private val onCrossfadeStateChanged: ((isCrossfading: Boolean) -> Unit)? = null
) : BasePlayer() {

    private var primaryDeck: CrossfadeDeckSlot = deckFactory(0, true)
    private var secondaryDeck: CrossfadeDeckSlot? = null
    private var nextDeckSlotId: Int = 1

    private val externalListeners = CopyOnWriteArraySet<Player.Listener>()
    private val mainHandler = Handler(primaryDeck.exoPlayer.applicationLooper)

    // 配置快照（全部在主线程读写，部分字段加 @Volatile 便于辅助线程安全读取）
    @Volatile
    private var configuredCrossfadeSeconds: Int = CrossfadePolicy.DEFAULT_CROSSFADE_SECONDS
    @Volatile
    private var configuredManualSkipCrossfade: Boolean = false
    @Volatile
    private var configuredClimaxMode: Boolean = false
    @Volatile
    private var configuredSleepStopAtTrackEnd: Boolean = false
    @Volatile
    private var usbExclusiveActive: Boolean = false

    // 跨 Deck 同步维护的播放属性与外部主音量（与交叉包络正交乘法合成）
    private var externalMasterVolume: Float = 1f
    private var cachedWakeMode: Int = C.WAKE_MODE_NONE
    private var cachedHandleBecomingNoisy: Boolean = false
    private var cachedAuxEffectInfo: AuxEffectInfo? = null
    private var cachedPreferredAudioDevice: android.media.AudioDeviceInfo? = null
    private var cachedRepeatMode: Int = Player.REPEAT_MODE_OFF
    private var cachedShuffleMode: Boolean = false
    private var cachedPlaybackParameters: PlaybackParameters = PlaybackParameters.DEFAULT

    // 预载与淡出状态机
    private var isSwappingDecks: Boolean = false
    private var preloadedNextMediaId: String? = null
    private var preloadedNextMediaItem: MediaItem? = null
    private var preloadedNextDurationMs: Long = C.TIME_UNSET
    private var bgResolveRequestedForMediaId: String? = null
    private var pendingAutoCrossfadeTriggerWhenReady: Boolean = false
    private var pendingAutoCrossfadeDurationMs: Long = 0L

    private var outgoingFadeDeck: CrossfadeDeckSlot? = null
    private var outgoingIsManualFade: Boolean = false
    private var outgoingManualFadeScale: Float = 1f
    private var outgoingRemainingDrainMs: Long = 0L
    private var outgoingDrainDeadlineElapsedMs: Long = 0L
    private var outgoingPausedDuringAutoFade: Boolean = false

    // 事件驱动单次闹钟句柄（全曲零轮询）
    private var scheduledBgResolveRunnable: Runnable? = null
    private var scheduledPreloadRunnable: Runnable? = null
    private var scheduledAutoFadeStartRunnable: Runnable? = null
    private var scheduledAutoSwapRunnable: Runnable? = null
    private var outgoingCleanupRunnable: Runnable? = null
    private var outgoingManualFadeRunnable: Runnable? = null
    private var secondaryIdleReclaimRunnable: Runnable? = null
    private var pendingIdleSecondaryInitHandler: MessageQueue.IdleHandler? = null
    private var released: Boolean = false

    init {
        attachDeckListener(primaryDeck)
        primaryDeck.isPrimaryDeckFlag.set(true)
        primaryDeck.masteringProcessor.isTelemetryPrimary = true
        primaryDeck.loadControl.isPrimaryRole = true
        primaryDeck.exoPlayer.volume = externalMasterVolume
    }

    internal val activeExoPlayer: ExoPlayer
        get() = primaryDeck.exoPlayer

    internal fun isActiveCrossfading(): Boolean =
        outgoingFadeDeck != null || scheduledAutoSwapRunnable != null

    internal fun hasSecondaryDeckAllocated(): Boolean = secondaryDeck != null

    internal fun getCurrentAudioSessionId(): Int = primaryDeck.exoPlayer.audioSessionId

    private fun isAnyCrossfadeFeatureEnabled(): Boolean =
        !usbExclusiveActive && (configuredCrossfadeSeconds > 0 || configuredManualSkipCrossfade)

    fun setUsbExclusiveActive(active: Boolean) {
        if (released || usbExclusiveActive == active) return
        usbExclusiveActive = active
        if (active) {
            cancelScheduledAutoCrossfade()
            clearPreloadedSecondaryState()
            // 若交叉淡入淡出正在进行中插入 USB DAC，立即收尾释放旧轨，避免双流竞争单路 Bit-Perfect 通道
            if (outgoingFadeDeck != null) {
                finishOutgoingDeckImmediately(quickDspFadeFirst = false)
            } else {
                releaseSecondaryDeckIfIdle()
            }
        } else if (isAnyCrossfadeFeatureEnabled()) {
            scheduleLazySecondaryInitOnIdle()
            rescheduleAutoCrossfadeAlarm()
        }
    }

    /**
     * 播放中途热切换用户态 USB 硬件独占或 Android 14+ `AudioMixerAttributes` 后，
     * 对主 Deck 执行一次受 `isSwappingDecks` 屏障保护的轻量原位重载（保留队列与毫秒位置无感续播，
     * 不向 UI 误发切歌闪跳事件；切歌换采样率走 `UsbRoutingAudioSink.configure()` 内部无缝切钟，不再调用本方法）。
     */
    fun rebindPrimarySinkForUsbModeSwitch() {
        if (released) return
        val p = primaryDeck.exoPlayer
        val itemCount = p.mediaItemCount
        if (itemCount <= 0) return
        val state = p.playbackState
        if (state != Player.STATE_READY && state != Player.STATE_BUFFERING) return

        val curIdx = p.currentMediaItemIndex.coerceIn(0, itemCount - 1)
        val curPosMs = p.currentPosition.coerceAtLeast(0L)
        val wasPlayWhenReady = p.playWhenReady
        val items = ArrayList<MediaItem>(itemCount)
        for (i in 0 until itemCount) {
            items.add(p.getMediaItemAt(i))
        }
        if (wasPlayWhenReady && !AudioEffectManager.usbExclusiveHardwareBypass) {
            AudioEffectManager.requestAntiPopFadeIn(durationMs = 48)
        }
        isSwappingDecks = true
        try {
            p.stop()
            p.setMediaItems(items, curIdx, curPosMs)
            p.prepare()
            p.playWhenReady = wasPlayWhenReady
        } catch (_: Throwable) {
            // 兜底防异常中断播放
        } finally {
            isSwappingDecks = false
        }
    }

    fun rebindPrimaryAudioTrackForUsbExclusive() {
        rebindPrimarySinkForUsbModeSwitch()
    }

    fun setPreferredAudioDevice(deviceInfo: android.media.AudioDeviceInfo?) {
        cachedPreferredAudioDevice = deviceInfo
        runCatching { primaryDeck.exoPlayer.setPreferredAudioDevice(deviceInfo) }
        secondaryDeck?.let { sec ->
            if (sec !== primaryDeck) {
                runCatching { sec.exoPlayer.setPreferredAudioDevice(deviceInfo) }
            }
        }
    }

    /**
     * 更新交叉淡入淡出配置与互斥状态标志（由 PlaybackService 在主线程调用）。
     */
    fun updateCrossfadeConfig(
        crossfadeSeconds: Int = configuredCrossfadeSeconds,
        manualSkipCrossfadeEnabled: Boolean = configuredManualSkipCrossfade,
        climaxModeEnabled: Boolean = configuredClimaxMode,
        sleepPendingStopAtTrackEnd: Boolean = configuredSleepStopAtTrackEnd
    ) {
        if (released) return
        val newSec = crossfadeSeconds.coerceIn(
            CrossfadePolicy.MIN_CROSSFADE_SECONDS,
            CrossfadePolicy.MAX_CROSSFADE_SECONDS
        )
        val changed = newSec != configuredCrossfadeSeconds ||
            manualSkipCrossfadeEnabled != configuredManualSkipCrossfade ||
            climaxModeEnabled != configuredClimaxMode ||
            sleepPendingStopAtTrackEnd != configuredSleepStopAtTrackEnd

        configuredCrossfadeSeconds = newSec
        configuredManualSkipCrossfade = manualSkipCrossfadeEnabled
        configuredClimaxMode = climaxModeEnabled
        configuredSleepStopAtTrackEnd = sleepPendingStopAtTrackEnd

        if (!changed) return

        // 更新动态限容副 Deck 时长上限
        val secBufMs = (newSec * 1_000L + CrossfadePolicy.SECONDARY_PRELOAD_LEAD_MS).coerceIn(8_000L, 19_000L)
        primaryDeck.loadControl.secondaryMaxBufferDurationMs = secBufMs
        secondaryDeck?.loadControl?.secondaryMaxBufferDurationMs = secBufMs

        if (!isAnyCrossfadeFeatureEnabled()) {
            cancelScheduledAutoCrossfade()
            clearPreloadedSecondaryState()
            if (outgoingFadeDeck == null) {
                releaseSecondaryDeckIfIdle()
            }
            return
        }

        // 若开启了任意交叉能力，借主线程空闲帧错峰建池（零 120Hz 掉帧）
        scheduleLazySecondaryInitOnIdle()
        rescheduleAutoCrossfadeAlarm()
    }

    /**
     * 响应系统 onTrimMemory / onLowMemory：仅当副 Deck 未处于活跃淡出时立即销毁释放全部内存与线程。
     */
    fun onTrimMemory(releaseSecondaryIfIdle: Boolean) {
        if (released || !releaseSecondaryIfIdle) return
        if (outgoingFadeDeck == null && scheduledAutoSwapRunnable == null) {
            clearPreloadedSecondaryState()
            releaseSecondaryDeckIfIdle()
        }
    }

    fun setWakeMode(wakeMode: Int) {
        cachedWakeMode = wakeMode
        runCatching { primaryDeck.exoPlayer.setWakeMode(wakeMode) }
        secondaryDeck?.let { sec ->
            if (sec !== primaryDeck) {
                runCatching { sec.exoPlayer.setWakeMode(C.WAKE_MODE_NONE) }
            }
        }
    }

    fun setHandleAudioBecomingNoisy(handleAudioBecomingNoisy: Boolean) {
        cachedHandleBecomingNoisy = handleAudioBecomingNoisy
        runCatching { primaryDeck.exoPlayer.setHandleAudioBecomingNoisy(handleAudioBecomingNoisy) }
        secondaryDeck?.let { sec ->
            if (sec !== primaryDeck) {
                runCatching { sec.exoPlayer.setHandleAudioBecomingNoisy(false) }
            }
        }
    }

    fun setAuxEffectInfo(auxEffectInfo: AuxEffectInfo) {
        cachedAuxEffectInfo = auxEffectInfo
        runCatching { primaryDeck.exoPlayer.setAuxEffectInfo(auxEffectInfo) }
        secondaryDeck?.let { sec ->
            runCatching { sec.exoPlayer.setAuxEffectInfo(auxEffectInfo) }
        }
    }

    fun applyAudioOffloadPreferences(offloadPrefs: TrackSelectionParameters.AudioOffloadPreferences) {
        runCatching {
            val p = primaryDeck.exoPlayer
            p.trackSelectionParameters = p.trackSelectionParameters
                .buildUpon()
                .setAudioOffloadPreferences(offloadPrefs)
                .build()
        }
    }

    private fun scheduleLazySecondaryInitOnIdle() {
        if (released || secondaryDeck != null || !isAnyCrossfadeFeatureEnabled()) return
        if (pendingIdleSecondaryInitHandler != null) return
        val handler = MessageQueue.IdleHandler {
            pendingIdleSecondaryInitHandler = null
            if (!released && secondaryDeck == null && isAnyCrossfadeFeatureEnabled()) {
                ensureSecondaryDeckCreated()
            }
            false
        }
        pendingIdleSecondaryInitHandler = handler
        runCatching {
            primaryDeck.exoPlayer.applicationLooper.queue.addIdleHandler(handler)
        }.onFailure {
            pendingIdleSecondaryInitHandler = null
        }
    }

    private fun cancelPendingIdleSecondaryInit() {
        val h = pendingIdleSecondaryInitHandler ?: return
        pendingIdleSecondaryInitHandler = null
        runCatching {
            primaryDeck.exoPlayer.applicationLooper.queue.removeIdleHandler(h)
        }
    }

    private fun ensureSecondaryDeckCreated(): CrossfadeDeckSlot? {
        if (released) return null
        secondaryDeck?.let { return it }
        cancelPendingIdleSecondaryInit()
        return runCatching {
            val created = deckFactory(nextDeckSlotId++, false)
            created.masteringProcessor.isTelemetryPrimary = false
            created.loadControl.isPrimaryRole = false
            created.loadControl.secondaryMaxBufferDurationMs =
                (configuredCrossfadeSeconds * 1_000L + CrossfadePolicy.SECONDARY_PRELOAD_LEAD_MS).coerceIn(8_000L, 19_000L)
            created.exoPlayer.setWakeMode(C.WAKE_MODE_NONE)
            created.exoPlayer.setHandleAudioBecomingNoisy(false)
            created.exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
            created.exoPlayer.playbackParameters = cachedPlaybackParameters
            cachedAuxEffectInfo?.let { info -> runCatching { created.exoPlayer.setAuxEffectInfo(info) } }
            cachedPreferredAudioDevice?.let { dev -> runCatching { created.exoPlayer.setPreferredAudioDevice(dev) } }
            attachDeckListener(created)
            secondaryDeck = created
            created
        }.getOrNull()
    }

    private fun releaseSecondaryDeckIfIdle() {
        cancelPendingIdleSecondaryInit()
        cancelSecondaryIdleReclaimTimer()
        val sec = secondaryDeck ?: return
        if (sec === primaryDeck || sec === outgoingFadeDeck) return
        secondaryDeck = null
        clearPreloadedSecondaryState()
        runCatching {
            sec.masteringProcessor.clearCrossfadeEnvelope()
            sec.exoPlayer.stop()
            sec.exoPlayer.clearMediaItems()
            sec.exoPlayer.release()
        }
    }

    private fun scheduleSecondaryIdleReclaimTimer() {
        cancelSecondaryIdleReclaimTimer()
        if (secondaryDeck == null || outgoingFadeDeck != null) return
        val r = Runnable {
            secondaryIdleReclaimRunnable = null
            if (!released &&
                !primaryDeck.exoPlayer.isPlaying &&
                !primaryDeck.exoPlayer.playWhenReady &&
                outgoingFadeDeck == null &&
                scheduledAutoSwapRunnable == null
            ) {
                releaseSecondaryDeckIfIdle()
            }
        }
        secondaryIdleReclaimRunnable = r
        mainHandler.postDelayed(r, CrossfadePolicy.SECONDARY_IDLE_RECLAIM_MS)
    }

    private fun cancelSecondaryIdleReclaimTimer() {
        secondaryIdleReclaimRunnable?.let { mainHandler.removeCallbacks(it) }
        secondaryIdleReclaimRunnable = null
    }

    private fun clearPreloadedSecondaryState() {
        preloadedNextMediaId = null
        preloadedNextMediaItem = null
        preloadedNextDurationMs = C.TIME_UNSET
        pendingAutoCrossfadeTriggerWhenReady = false
        pendingAutoCrossfadeDurationMs = 0L
        val sec = secondaryDeck ?: return
        if (sec !== outgoingFadeDeck) {
            runCatching {
                sec.masteringProcessor.clearCrossfadeEnvelope()
                sec.exoPlayer.playWhenReady = false
                sec.exoPlayer.stop()
                sec.exoPlayer.clearMediaItems()
            }
        }
    }

    private fun cancelScheduledAutoCrossfade() {
        scheduledBgResolveRunnable?.let { mainHandler.removeCallbacks(it) }
        scheduledBgResolveRunnable = null
        scheduledPreloadRunnable?.let { mainHandler.removeCallbacks(it) }
        scheduledPreloadRunnable = null
        scheduledAutoFadeStartRunnable?.let { mainHandler.removeCallbacks(it) }
        scheduledAutoFadeStartRunnable = null
        scheduledAutoSwapRunnable?.let { mainHandler.removeCallbacks(it) }
        scheduledAutoSwapRunnable = null
        pendingAutoCrossfadeTriggerWhenReady = false
        pendingAutoCrossfadeDurationMs = 0L
    }

    private fun cancelOutgoingManualFadeTicker() {
        outgoingManualFadeRunnable?.let { mainHandler.removeCallbacks(it) }
        outgoingManualFadeRunnable = null
    }

    private fun cancelOutgoingCleanupTimer() {
        outgoingCleanupRunnable?.let { mainHandler.removeCallbacks(it) }
        outgoingCleanupRunnable = null
    }

    /**
     * 立即或急速终止正在后台淡出的旧轨（如拖动 Seek、连续切歌复用槽位、暂停取消手动交叉）。
     */
    private fun finishOutgoingDeckImmediately(quickDspFadeFirst: Boolean = false) {
        cancelOutgoingManualFadeTicker()
        cancelOutgoingCleanupTimer()
        outgoingPausedDuringAutoFade = false
        outgoingRemainingDrainMs = 0L
        outgoingDrainDeadlineElapsedMs = 0L
        val out = outgoingFadeDeck ?: return
        if (quickDspFadeFirst && out.exoPlayer.isPlaying && !outgoingIsManualFade) {
            // 先执行 150ms 样本级快速淡出再停止，彻底避免 Seek/打断时的瞬断咔哒声
            out.masteringProcessor.armCrossfadeOut(CrossfadePolicy.INTERRUPT_QUICK_FADE_MS)
            val cleanupDelay = CrossfadePolicy.INTERRUPT_QUICK_FADE_MS.toLong() + 180L
            val r = Runnable {
                outgoingCleanupRunnable = null
                stopAndParkOutgoingDeck(out)
            }
            outgoingCleanupRunnable = r
            mainHandler.postDelayed(r, cleanupDelay)
            return
        }
        stopAndParkOutgoingDeck(out)
    }

    private fun stopAndParkOutgoingDeck(out: CrossfadeDeckSlot) {
        if (outgoingFadeDeck === out) {
            outgoingFadeDeck = null
        }
        outgoingIsManualFade = false
        outgoingManualFadeScale = 1f
        outgoingPausedDuringAutoFade = false
        outgoingRemainingDrainMs = 0L
        outgoingDrainDeadlineElapsedMs = 0L
        if (out !== primaryDeck) {
            runCatching {
                out.masteringProcessor.isTelemetryPrimary = false
                out.masteringProcessor.clearCrossfadeEnvelope()
                out.exoPlayer.playWhenReady = false
                out.exoPlayer.stop()
                out.exoPlayer.clearMediaItems()
                out.exoPlayer.volume = externalMasterVolume
            }
            secondaryDeck = out
            if (!isAnyCrossfadeFeatureEnabled()) {
                releaseSecondaryDeckIfIdle()
            } else if (!primaryDeck.exoPlayer.isPlaying && !primaryDeck.exoPlayer.playWhenReady) {
                scheduleSecondaryIdleReclaimTimer()
            }
        }
        onCrossfadeStateChanged?.invoke(isActiveCrossfading())
    }

    /**
     * 事件驱动单次闹钟调度：仅在起播 / Seek / 变速 / 添加下一首 / 状态变更时算一次精确延迟，
     * 曲目常规播放期间主线程 0 次轮询唤醒！
     */
    private fun rescheduleAutoCrossfadeAlarm() {
        cancelScheduledAutoCrossfade()
        if (released) return
        if (usbExclusiveActive || configuredCrossfadeSeconds <= 0) return
        if (configuredClimaxMode || configuredSleepStopAtTrackEnd) return
        if (cachedRepeatMode == Player.REPEAT_MODE_ONE) return

        val p = primaryDeck.exoPlayer
        if (!p.isPlaying || p.playbackState != Player.STATE_READY) return
        val durMs = p.duration
        if (durMs < CrossfadePolicy.MIN_TRACK_DURATION_FOR_AUTO_XFADE_MS) return

        val posMs = p.currentPosition.coerceAtLeast(0L)
        val remainMs = (durMs - posMs).coerceAtLeast(0L)
        if (remainMs <= 300L) return

        val speed = p.playbackParameters.speed
        val nextIdx = p.currentMediaItemIndex + 1
        val hasNextInQueue = nextIdx in 0 until p.mediaItemCount

        // 1. 若队列尚未挂载下一首（典型场景：熄屏/退后台 Activity 已被系统回收），提前 7s 通知后台协调器解析下一曲
        if (!hasNextInQueue) {
            val curId = p.currentMediaItem?.mediaId
            if (onRequestBackgroundPreloadNext != null && curId != bgResolveRequestedForMediaId) {
                val leadMs = configuredCrossfadeSeconds * 1_000L + CrossfadePolicy.SECONDARY_BG_RESOLVE_LEAD_MS
                val delayMs = CrossfadePolicy.computeWallDelayMs(remainMs, leadMs, speed)
                val bgTask = Runnable {
                    scheduledBgResolveRunnable = null
                    if (released || !primaryDeck.exoPlayer.isPlaying) return@Runnable
                    val nowId = primaryDeck.exoPlayer.currentMediaItem?.mediaId
                    if (nowId == curId && primaryDeck.exoPlayer.currentMediaItemIndex + 1 >= primaryDeck.exoPlayer.mediaItemCount) {
                        bgResolveRequestedForMediaId = nowId
                        onRequestBackgroundPreloadNext.invoke(nowId)
                    }
                }
                scheduledBgResolveRunnable = bgTask
                mainHandler.postDelayed(bgTask, delayMs)
            }
            return
        }

        val nextItem = runCatching { p.getMediaItemAt(nextIdx) }.getOrNull() ?: return
        val effectiveXfadeMs = CrossfadePolicy.computeEffectiveAutoCrossfadeMs(
            configuredSeconds = configuredCrossfadeSeconds,
            currentDurationMs = durMs,
            nextDurationMs = if (preloadedNextMediaId == nextItem.mediaId) preloadedNextDurationMs else C.TIME_UNSET,
            repeatMode = cachedRepeatMode,
            climaxModeEnabled = configuredClimaxMode,
            sleepPendingStopAtTrackEnd = configuredSleepStopAtTrackEnd
        )
        if (effectiveXfadeMs <= 0L) return

        // 2. 尚未预装到副 Deck：发单次闹钟于 T - (D + 5s) 装填副 Deck prepare()
        if (preloadedNextMediaId != nextItem.mediaId || secondaryDeck == null) {
            val preloadLeadMs = effectiveXfadeMs + CrossfadePolicy.SECONDARY_PRELOAD_LEAD_MS
            val preloadDelayMs = CrossfadePolicy.computeWallDelayMs(remainMs, preloadLeadMs, speed)
            val preloadTask = Runnable {
                scheduledPreloadRunnable = null
                preloadNextItemIntoSecondary(nextItem)
                rescheduleAutoCrossfadeAlarm()
            }
            scheduledPreloadRunnable = preloadTask
            mainHandler.postDelayed(preloadTask, preloadDelayMs)
            return
        }

        // 3. 副 Deck 已装填同一首下一曲：计算精确的 AudioTrack 提前量淡出触发点
        val fadeOutLeadMs = effectiveXfadeMs + CrossfadePolicy.AUDIO_TRACK_LATENCY_LEAD_MS
        val delayToFadeStartMs = CrossfadePolicy.computeWallDelayMs(remainMs, fadeOutLeadMs, speed)
        val fadeStartTask = Runnable {
            scheduledAutoFadeStartRunnable = null
            triggerAutoCrossfadeIfReady(nextItem, effectiveXfadeMs)
        }
        scheduledAutoFadeStartRunnable = fadeStartTask
        mainHandler.postDelayed(fadeStartTask, delayToFadeStartMs)
    }

    private fun preloadNextItemIntoSecondary(nextItem: MediaItem) {
        if (released) return
        if (outgoingFadeDeck != null) {
            // 极短连续切歌下旧淡出槽尚未完全退出时先安静清理
            stopAndParkOutgoingDeck(outgoingFadeDeck!!)
        }
        val sec = ensureSecondaryDeckCreated() ?: return
        if (preloadedNextMediaId == nextItem.mediaId && sec.exoPlayer.currentMediaItem?.mediaId == nextItem.mediaId) {
            return
        }
        preloadedNextMediaId = nextItem.mediaId
        preloadedNextMediaItem = nextItem
        preloadedNextDurationMs = C.TIME_UNSET
        sec.loadControl.isPrimaryRole = false
        sec.loadControl.secondaryMaxBufferDurationMs =
            (configuredCrossfadeSeconds * 1_000L + CrossfadePolicy.SECONDARY_PRELOAD_LEAD_MS).coerceIn(8_000L, 19_000L)
        sec.masteringProcessor.isTelemetryPrimary = false
        sec.masteringProcessor.clearCrossfadeEnvelope()
        sec.exoPlayer.playWhenReady = false
        sec.exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
        sec.exoPlayer.playbackParameters = cachedPlaybackParameters
        sec.exoPlayer.volume = externalMasterVolume
        // 装载非多轨曲目前提前清除副 Deck 残留的多轨伴奏音轨覆写，避免解码后二次触发重选轨
        val isNextMultiTrack = nextItem.mediaMetadata.extras
            ?.getBoolean(PlaybackCoordinator.EXTRA_IS_MULTITRACK_ACCOMPANY, false) == true
        if (!isNextMultiTrack &&
            sec.exoPlayer.trackSelectionParameters.overrides.values.any { it.type == C.TRACK_TYPE_AUDIO }
        ) {
            sec.exoPlayer.trackSelectionParameters = sec.exoPlayer.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .build()
        }
        sec.exoPlayer.setMediaItem(nextItem, 0L)
        sec.exoPlayer.prepare()
    }

    private fun triggerAutoCrossfadeIfReady(expectedNextItem: MediaItem, requestedXfadeMs: Long) {
        if (released) return
        val p = primaryDeck.exoPlayer
        if (!p.isPlaying || p.playbackState != Player.STATE_READY) return
        if (cachedRepeatMode == Player.REPEAT_MODE_ONE || configuredClimaxMode || configuredSleepStopAtTrackEnd) return

        val sec = secondaryDeck ?: return
        if (sec === primaryDeck || preloadedNextMediaId != expectedNextItem.mediaId) return

        // 多声道等特殊格式绕过 DSP 时安全退化为原版无缝衔接，绝不叠音爆响
        if (!primaryDeck.masteringProcessor.isActive()) return

        if (sec.exoPlayer.playbackState != Player.STATE_READY) {
            // 弱网下副 Deck 仍在缓冲：登记就绪回调门控，若在主轨结束前及时就绪则缩短剩余时长优雅接入，否则交由主轨自然切轨
            pendingAutoCrossfadeTriggerWhenReady = true
            pendingAutoCrossfadeDurationMs = requestedXfadeMs
            return
        }

        pendingAutoCrossfadeTriggerWhenReady = false
        val actualNextDur = sec.exoPlayer.duration.takeIf { it > 0L } ?: C.TIME_UNSET
        val curDur = p.duration.takeIf { it > 0L } ?: return
        val remainMs = (curDur - p.currentPosition.coerceAtLeast(0L)).coerceAtLeast(0L)

        val effectiveXfadeMs = CrossfadePolicy.computeEffectiveAutoCrossfadeMs(
            configuredSeconds = configuredCrossfadeSeconds,
            currentDurationMs = curDur,
            nextDurationMs = actualNextDur,
            repeatMode = cachedRepeatMode,
            climaxModeEnabled = configuredClimaxMode,
            sleepPendingStopAtTrackEnd = configuredSleepStopAtTrackEnd
        ).coerceAtMost(remainMs)

        if (effectiveXfadeMs < CrossfadePolicy.MIN_EFFECTIVE_AUTO_XFADE_MS) return

        // 移除主轨队列中已被副轨接管的下一项，防止旧轨在后台淡出尾段自动跳进重复曲目引发双轨同曲回声！
        val oldPrimary = primaryDeck
        val nextQueueIdx = oldPrimary.exoPlayer.currentMediaItemIndex + 1
        if (nextQueueIdx in 0 until oldPrimary.exoPlayer.mediaItemCount &&
            oldPrimary.exoPlayer.getMediaItemAt(nextQueueIdx).mediaId == expectedNextItem.mediaId
        ) {
            // 暂挂事件屏障避免向外部误报 Timeline 移除抖动
            isSwappingDecks = true
            runCatching { oldPrimary.exoPlayer.removeMediaItem(nextQueueIdx) }
            isSwappingDecks = false
        }

        // 步骤 1：旧轨先于新轨 260ms 武装 48kHz 样本级等功率余弦淡出，抵消 AudioTrack 底层 PCM 缓冲延迟
        oldPrimary.masteringProcessor.armCrossfadeOut(effectiveXfadeMs.toInt())
        val leadDelayMs = CrossfadePolicy.AUDIO_TRACK_LATENCY_LEAD_MS
            .coerceAtMost((effectiveXfadeMs / 4L).coerceAtLeast(0L))

        val swapTask = Runnable {
            scheduledAutoSwapRunnable = null
            if (released || primaryDeck !== oldPrimary || !oldPrimary.exoPlayer.isPlaying) {
                oldPrimary.masteringProcessor.clearCrossfadeEnvelope()
                return@Runnable
            }
            executeDeckSwapAndStartIncoming(
                oldPrimary = oldPrimary,
                incoming = sec,
                fadeDurationMs = effectiveXfadeMs.toInt(),
                isManualFade = false,
                transitionReason = Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
                discontinuityReason = Player.DISCONTINUITY_REASON_AUTO_TRANSITION
            )
        }
        scheduledAutoSwapRunnable = swapTask
        if (leadDelayMs > 0L) {
            mainHandler.postDelayed(swapTask, leadDelayMs)
        } else {
            swapTask.run()
        }
    }

    /**
     * 执行手动切歌平滑交叉（~1.0s）：
     * - 旧轨立即启动 DSP 样本级淡出 + 轻量本地 50ms 音量衰减（无任何 Binder IPC / onVolumeChanged），0ms 压低旧歌；
     * - 新轨武装 1.0s DSP 样本级正弦淡入，立即晋升为主 Deck 并响应后续 prepare/play。
     */
    private fun executeManualCrossfadeSwapForItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
        autoStartIncoming: Boolean,
        reusePreloadedIfMatching: Boolean = false
    ): Boolean {
        val targetItem = mediaItems.getOrNull(startIndex) ?: return false
        val oldPrimary = primaryDeck
        val oldPlaying = oldPrimary.exoPlayer.isPlaying

        // 狂点连切优化：若已有旧轨正在淡出且当前主轨尚未真正出声，直接覆写当前主轨即可，绝不中断旧轨优雅收尾！
        if (outgoingFadeDeck != null && !oldPlaying) {
            oldPrimary.masteringProcessor.armCrossfadeIn(CrossfadePolicy.MANUAL_SKIP_CROSSFADE_MS)
            if (startPositionMs != C.TIME_UNSET && startPositionMs > 0L) {
                oldPrimary.exoPlayer.setMediaItems(mediaItems, startIndex, startPositionMs)
            } else {
                oldPrimary.exoPlayer.setMediaItems(mediaItems, startIndex, 0L)
            }
            if (autoStartIncoming) {
                oldPrimary.exoPlayer.prepare()
                oldPrimary.exoPlayer.playWhenReady = true
            }
            return true
        }

        // 若此前还有未清理完的淡出槽，立即停掉腾出槽位
        if (outgoingFadeDeck != null) {
            stopAndParkOutgoingDeck(outgoingFadeDeck!!)
        }

        val incoming = ensureSecondaryDeckCreated() ?: return false
        val matchedPreloaded = reusePreloadedIfMatching &&
            preloadedNextMediaId == targetItem.mediaId &&
            incoming.exoPlayer.currentMediaItem?.mediaId == targetItem.mediaId

        cancelScheduledAutoCrossfade()

        // 同步清除旧轨挂起的后续预载项，防淡出尾段自动续播
        isSwappingDecks = true
        while (oldPrimary.exoPlayer.mediaItemCount > oldPrimary.exoPlayer.currentMediaItemIndex + 1) {
            runCatching { oldPrimary.exoPlayer.removeMediaItem(oldPrimary.exoPlayer.mediaItemCount - 1) }
        }
        isSwappingDecks = false

        val manualFadeMs = CrossfadePolicy.MANUAL_SKIP_CROSSFADE_MS
        if (!matchedPreloaded) {
            incoming.masteringProcessor.clearCrossfadeEnvelope()
            incoming.exoPlayer.playWhenReady = false
            incoming.exoPlayer.stop()
            incoming.exoPlayer.clearMediaItems()
            incoming.exoPlayer.setMediaItems(mediaItems, startIndex, if (startPositionMs > 0L) startPositionMs else 0L)
        }
        incoming.masteringProcessor.armCrossfadeIn(manualFadeMs)
        incoming.exoPlayer.playbackParameters = cachedPlaybackParameters
        incoming.exoPlayer.repeatMode = cachedRepeatMode
        incoming.exoPlayer.shuffleModeEnabled = cachedShuffleMode
        incoming.exoPlayer.volume = externalMasterVolume
        if (autoStartIncoming) {
            if (!matchedPreloaded) {
                incoming.exoPlayer.prepare()
            }
            incoming.exoPlayer.playWhenReady = true
        }

        // 旧轨 0ms 启动样本级淡出 + 本地轻量衰减覆盖 AudioTrack 已缓冲的 260ms PCM
        oldPrimary.masteringProcessor.armCrossfadeOut(manualFadeMs)

        executeDeckSwapAndStartIncoming(
            oldPrimary = oldPrimary,
            incoming = incoming,
            fadeDurationMs = manualFadeMs,
            isManualFade = true,
            transitionReason = Player.MEDIA_ITEM_TRANSITION_REASON_SEEK,
            discontinuityReason = Player.DISCONTINUITY_REASON_SEEK,
            alreadyConfiguredIncoming = true,
            deferPlaybackStateBroadcast = !autoStartIncoming
        )
        return true
    }

    /**
     * 原子完成主/副 Deck 乒乓互换，切换遥测主权与动态限容角色，并向外部监听器派发完整 Media3 同步事件包。
     */
    private fun executeDeckSwapAndStartIncoming(
        oldPrimary: CrossfadeDeckSlot,
        incoming: CrossfadeDeckSlot,
        fadeDurationMs: Int,
        isManualFade: Boolean,
        transitionReason: Int,
        discontinuityReason: Int,
        alreadyConfiguredIncoming: Boolean = false,
        deferPlaybackStateBroadcast: Boolean = false
    ) {
        val oldPosInfo = buildCurrentPositionInfo(oldPrimary.exoPlayer)
        val oldState = oldPrimary.exoPlayer.playbackState
        val oldIsPlaying = oldPrimary.exoPlayer.isPlaying

        isSwappingDecks = true
        try {
            // 1. 切换角色主权（USB 路由槽主权 + DSP 遥测主权 + LoadControl 32MB 省电缓冲 + WakeLock / Noisy 仅归新主轨）
            oldPrimary.isPrimaryDeckFlag.set(false)
            oldPrimary.masteringProcessor.isTelemetryPrimary = false
            oldPrimary.loadControl.isPrimaryRole = false
            runCatching { oldPrimary.exoPlayer.setWakeMode(C.WAKE_MODE_NONE) }
            runCatching { oldPrimary.exoPlayer.setHandleAudioBecomingNoisy(false) }

            incoming.isPrimaryDeckFlag.set(true)
            incoming.masteringProcessor.isTelemetryPrimary = true
            incoming.masteringProcessor.notifyCurrentInputFormatIfKnown()
            incoming.loadControl.isPrimaryRole = true
            runCatching { incoming.exoPlayer.setWakeMode(cachedWakeMode) }
            runCatching { incoming.exoPlayer.setHandleAudioBecomingNoisy(cachedHandleBecomingNoisy) }

            if (!alreadyConfiguredIncoming) {
                incoming.masteringProcessor.armCrossfadeIn(fadeDurationMs)
                incoming.exoPlayer.playbackParameters = cachedPlaybackParameters
                incoming.exoPlayer.repeatMode = cachedRepeatMode
                incoming.exoPlayer.shuffleModeEnabled = cachedShuffleMode
                incoming.exoPlayer.volume = externalMasterVolume
                incoming.exoPlayer.playWhenReady = true
            }

            primaryDeck = incoming
            secondaryDeck = oldPrimary
            outgoingFadeDeck = oldPrimary
            outgoingIsManualFade = isManualFade
            outgoingManualFadeScale = 1f
            outgoingPausedDuringAutoFade = false
            preloadedNextMediaId = null
            preloadedNextMediaItem = null
            preloadedNextDurationMs = C.TIME_UNSET
            bgResolveRequestedForMediaId = null
        } finally {
            isSwappingDecks = false
        }

        // 2. 启动旧轨淡出排空定时清理（确保 AudioTrack 残余 PCM 完全排空再 stop()，零咔哒音）
        cancelOutgoingManualFadeTicker()
        cancelOutgoingCleanupTimer()
        if (isManualFade) {
            startOutgoingManualFadeTicker(oldPrimary, fadeDurationMs)
        }
        val totalDrainMs = fadeDurationMs.toLong() + CrossfadePolicy.SILENCE_DRAIN_TAIL_MS
        outgoingRemainingDrainMs = totalDrainMs
        outgoingDrainDeadlineElapsedMs = SystemClock.elapsedRealtime() + totalDrainMs
        val cleanup = Runnable {
            outgoingCleanupRunnable = null
            stopAndParkOutgoingDeck(oldPrimary)
        }
        outgoingCleanupRunnable = cleanup
        mainHandler.postDelayed(cleanup, totalDrainMs)

        // 3. 通知外部 AudioSessionId 与交叉活跃态
        val newSessionId = incoming.exoPlayer.audioSessionId
        if (newSessionId != C.AUDIO_SESSION_ID_UNSET && newSessionId > 0) {
            onPrimaryAudioSessionIdChanged?.invoke(newSessionId)
        }
        onCrossfadeStateChanged?.invoke(true)

        // 4. 向所有外部监听器（含 CarLyricForwardingPlayer -> MediaLibrarySession -> MediaController）派发完整原子切换事件
        val newPosInfo = buildCurrentPositionInfo(incoming.exoPlayer)
        val newItem = incoming.exoPlayer.currentMediaItem
        val newTimeline = incoming.exoPlayer.currentTimeline
        val newMetadata = incoming.exoPlayer.mediaMetadata
        val newTracks = incoming.exoPlayer.currentTracks
        val newCommands = incoming.exoPlayer.availableCommands
        val newState = incoming.exoPlayer.playbackState
        val newIsPlaying = incoming.exoPlayer.isPlaying

        val flagBuilder = FlagSet.Builder()
            .add(Player.EVENT_TIMELINE_CHANGED)
            .add(Player.EVENT_MEDIA_ITEM_TRANSITION)
            .add(Player.EVENT_MEDIA_METADATA_CHANGED)
            .add(Player.EVENT_POSITION_DISCONTINUITY)
            .add(Player.EVENT_TRACKS_CHANGED)
            .add(Player.EVENT_AVAILABLE_COMMANDS_CHANGED)
        val emitStateChange = !deferPlaybackStateBroadcast && newState != oldState
        val emitPlayingChange = !deferPlaybackStateBroadcast && newIsPlaying != oldIsPlaying
        if (emitStateChange) flagBuilder.add(Player.EVENT_PLAYBACK_STATE_CHANGED)
        if (emitPlayingChange) flagBuilder.add(Player.EVENT_IS_PLAYING_CHANGED)
        val events = Player.Events(flagBuilder.build())

        for (l in externalListeners) {
            runCatching { l.onTimelineChanged(newTimeline, Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) }
            runCatching { l.onPositionDiscontinuity(oldPosInfo, newPosInfo, discontinuityReason) }
            runCatching { l.onMediaItemTransition(newItem, transitionReason) }
            runCatching { l.onMediaMetadataChanged(newMetadata) }
            runCatching { l.onTracksChanged(newTracks) }
            runCatching { l.onAvailableCommandsChanged(newCommands) }
            if (emitStateChange) {
                runCatching { l.onPlaybackStateChanged(newState) }
            }
            if (emitPlayingChange) {
                runCatching { l.onIsPlayingChanged(newIsPlaying) }
            }
            runCatching { l.onEvents(this, events) }
        }

        // 5. 为新主轨安排下一周期单次闹钟
        rescheduleAutoCrossfadeAlarm()
    }

    /**
     * 仅用于手动 1s 短交叉的旧轨本地轻量音量收口（每 50ms 一步，共 ~18 步，零 Binder IPC、零 UI 重组），
     * 抵消旧轨 AudioTrack 缓冲队列内已写入的 260ms 满音量 PCM，使手动点击切歌 0ms 瞬时平滑。
     */
    private fun startOutgoingManualFadeTicker(out: CrossfadeDeckSlot, durationMs: Int) {
        val startElapsed = SystemClock.elapsedRealtime()
        val effectiveMs = (durationMs * 0.90f).toLong().coerceAtLeast(200L)
        val stepRunnable = object : Runnable {
            override fun run() {
                if (released || outgoingFadeDeck !== out) {
                    outgoingManualFadeRunnable = null
                    return
                }
                val elapsed = (SystemClock.elapsedRealtime() - startElapsed).coerceAtLeast(0L)
                val progress = (elapsed.toFloat() / effectiveMs.toFloat()).coerceIn(0f, 1f)
                val (outGain, _) = CrossfadePolicy.computeEqualPowerGains(progress)
                outgoingManualFadeScale = outGain
                runCatching { out.exoPlayer.volume = (externalMasterVolume * outGain).coerceIn(0f, 1f) }
                if (progress < 1f) {
                    mainHandler.postDelayed(this, 50L)
                } else {
                    outgoingManualFadeRunnable = null
                }
            }
        }
        outgoingManualFadeRunnable = stepRunnable
        mainHandler.postDelayed(stepRunnable, 35L)
    }

    private fun buildCurrentPositionInfo(exo: ExoPlayer): Player.PositionInfo {
        val item = exo.currentMediaItem
        val timeline = exo.currentTimeline
        val windowIdx = exo.currentMediaItemIndex.coerceAtLeast(0)
        val windowUid = if (!timeline.isEmpty && windowIdx in 0 until timeline.windowCount) {
            timeline.getWindow(windowIdx, Timeline.Window()).uid
        } else null
        val periodIdx = exo.currentPeriodIndex.coerceAtLeast(0)
        val periodUid = if (!timeline.isEmpty && periodIdx in 0 until timeline.periodCount) {
            timeline.getUidOfPeriod(periodIdx)
        } else null
        val pos = exo.currentPosition.coerceAtLeast(0L)
        return Player.PositionInfo(
            windowUid,
            windowIdx,
            item,
            periodUid,
            periodIdx,
            pos,
            exo.contentPosition.coerceAtLeast(0L),
            exo.currentAdGroupIndex,
            exo.currentAdIndexInAdGroup
        )
    }

    private fun attachDeckListener(slot: CrossfadeDeckSlot) {
        slot.exoPlayer.addListener(object : Player.Listener {
            private inline fun ifPrimary(block: () -> Unit) {
                if (!released && !isSwappingDecks && primaryDeck === slot) {
                    block()
                }
            }

            override fun onEvents(player: Player, events: Player.Events) = ifPrimary {
                for (l in externalListeners) l.onEvents(this@DualDeckCrossfadePlayer, events)
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) = ifPrimary {
                for (l in externalListeners) l.onTimelineChanged(timeline, reason)
                rescheduleAutoCrossfadeAlarm()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = ifPrimary {
                bgResolveRequestedForMediaId = null
                for (l in externalListeners) l.onMediaItemTransition(mediaItem, reason)
                rescheduleAutoCrossfadeAlarm()
            }

            override fun onTracksChanged(tracks: Tracks) {
                // 主/副 Deck 均在解码准备第一时间锁定多轨 .mkv 伴奏 Track 0（或清除非多轨残留音轨覆写），
                // 防止双轨交叉淡入淡出切入 magic_acappella 伴奏流时前几百毫秒泄露人声
                PlaybackService.applyMultiTrackAccompanySelectionIfNeeded(slot.exoPlayer, tracks)
                ifPrimary {
                    for (l in externalListeners) l.onTracksChanged(tracks)
                }
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) = ifPrimary {
                for (l in externalListeners) l.onMediaMetadataChanged(mediaMetadata)
            }

            override fun onPlaylistMetadataChanged(mediaMetadata: MediaMetadata) = ifPrimary {
                for (l in externalListeners) l.onPlaylistMetadataChanged(mediaMetadata)
            }

            override fun onIsLoadingChanged(isLoading: Boolean) = ifPrimary {
                for (l in externalListeners) l.onIsLoadingChanged(isLoading)
            }

            @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
            override fun onLoadingChanged(isLoading: Boolean) = ifPrimary {
                for (l in externalListeners) l.onLoadingChanged(isLoading)
            }

            override fun onAvailableCommandsChanged(availableCommands: Player.Commands) = ifPrimary {
                for (l in externalListeners) l.onAvailableCommandsChanged(availableCommands)
            }

            @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
            override fun onPlayerStateChanged(playWhenReady: Boolean, playbackState: Int) = ifPrimary {
                for (l in externalListeners) l.onPlayerStateChanged(playWhenReady, playbackState)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (released) return
                if (slot !== primaryDeck) {
                    // 副 Deck 内部事件消化：绝不泄漏至外部 MediaSession / ViewModel
                    if (slot === secondaryDeck && slot !== outgoingFadeDeck && playbackState == Player.STATE_READY) {
                        val dur = slot.exoPlayer.duration
                        if (dur > 0L) {
                            preloadedNextDurationMs = dur
                        }
                        if (pendingAutoCrossfadeTriggerWhenReady) {
                            val expected = preloadedNextMediaItem
                            val reqMs = pendingAutoCrossfadeDurationMs
                            pendingAutoCrossfadeTriggerWhenReady = false
                            if (expected != null && reqMs > 0L) {
                                triggerAutoCrossfadeIfReady(expected, reqMs)
                            }
                        }
                    } else if (slot === outgoingFadeDeck && playbackState == Player.STATE_ENDED) {
                        stopAndParkOutgoingDeck(slot)
                    }
                    return
                }
                if (!isSwappingDecks) {
                    for (l in externalListeners) l.onPlaybackStateChanged(playbackState)
                    if (playbackState == Player.STATE_READY) {
                        rescheduleAutoCrossfadeAlarm()
                    } else if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
                        cancelScheduledAutoCrossfade()
                    }
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = ifPrimary {
                for (l in externalListeners) l.onPlayWhenReadyChanged(playWhenReady, reason)
                if (playWhenReady) {
                    cancelSecondaryIdleReclaimTimer()
                    rescheduleAutoCrossfadeAlarm()
                } else {
                    cancelScheduledAutoCrossfade()
                    scheduleSecondaryIdleReclaimTimer()
                }
            }

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) = ifPrimary {
                for (l in externalListeners) l.onPlaybackSuppressionReasonChanged(playbackSuppressionReason)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) = ifPrimary {
                for (l in externalListeners) l.onIsPlayingChanged(isPlaying)
                if (isPlaying) {
                    cancelSecondaryIdleReclaimTimer()
                    rescheduleAutoCrossfadeAlarm()
                } else {
                    cancelScheduledAutoCrossfade()
                    if (!primaryDeck.exoPlayer.playWhenReady) {
                        scheduleSecondaryIdleReclaimTimer()
                    }
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) = ifPrimary {
                cachedRepeatMode = repeatMode
                for (l in externalListeners) l.onRepeatModeChanged(repeatMode)
                rescheduleAutoCrossfadeAlarm()
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = ifPrimary {
                cachedShuffleMode = shuffleModeEnabled
                for (l in externalListeners) l.onShuffleModeEnabledChanged(shuffleModeEnabled)
            }

            override fun onPlayerError(error: PlaybackException) {
                if (released) return
                if (slot !== primaryDeck) {
                    // 副 Deck 预加载异常静默清理并退化为由主轨常规切歌处理（完整保留多级降级自愈链路）
                    if (slot === outgoingFadeDeck) {
                        stopAndParkOutgoingDeck(slot)
                    } else {
                        clearPreloadedSecondaryState()
                    }
                    return
                }
                if (!isSwappingDecks) {
                    cancelScheduledAutoCrossfade()
                    for (l in externalListeners) l.onPlayerError(error)
                }
            }

            override fun onPlayerErrorChanged(error: PlaybackException?) = ifPrimary {
                for (l in externalListeners) l.onPlayerErrorChanged(error)
            }

            @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
            override fun onPositionDiscontinuity(reason: Int) = ifPrimary {
                for (l in externalListeners) l.onPositionDiscontinuity(reason)
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) = ifPrimary {
                for (l in externalListeners) l.onPositionDiscontinuity(oldPosition, newPosition, reason)
                rescheduleAutoCrossfadeAlarm()
            }

            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) = ifPrimary {
                cachedPlaybackParameters = playbackParameters
                for (l in externalListeners) l.onPlaybackParametersChanged(playbackParameters)
                rescheduleAutoCrossfadeAlarm()
            }

            override fun onSeekBackIncrementChanged(seekBackIncrementMs: Long) = ifPrimary {
                for (l in externalListeners) l.onSeekBackIncrementChanged(seekBackIncrementMs)
            }

            override fun onSeekForwardIncrementChanged(seekForwardIncrementMs: Long) = ifPrimary {
                for (l in externalListeners) l.onSeekForwardIncrementChanged(seekForwardIncrementMs)
            }

            override fun onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs: Long) = ifPrimary {
                for (l in externalListeners) l.onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs)
            }

            override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) = ifPrimary {
                for (l in externalListeners) l.onTrackSelectionParametersChanged(parameters)
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) = ifPrimary {
                onPrimaryAudioSessionIdChanged?.invoke(audioSessionId)
                for (l in externalListeners) l.onAudioSessionIdChanged(audioSessionId)
            }

            override fun onAudioAttributesChanged(audioAttributes: AudioAttributes) = ifPrimary {
                for (l in externalListeners) l.onAudioAttributesChanged(audioAttributes)
            }

            override fun onVolumeChanged(volume: Float) = ifPrimary {
                for (l in externalListeners) l.onVolumeChanged(externalMasterVolume)
            }

            override fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) = ifPrimary {
                for (l in externalListeners) l.onSkipSilenceEnabledChanged(skipSilenceEnabled)
            }

            override fun onDeviceInfoChanged(deviceInfo: DeviceInfo) = ifPrimary {
                for (l in externalListeners) l.onDeviceInfoChanged(deviceInfo)
            }

            override fun onDeviceVolumeChanged(volume: Int, muted: Boolean) = ifPrimary {
                for (l in externalListeners) l.onDeviceVolumeChanged(volume, muted)
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) = ifPrimary {
                for (l in externalListeners) l.onVideoSizeChanged(videoSize)
            }

            override fun onSurfaceSizeChanged(width: Int, height: Int) = ifPrimary {
                for (l in externalListeners) l.onSurfaceSizeChanged(width, height)
            }

            override fun onRenderedFirstFrame() = ifPrimary {
                for (l in externalListeners) l.onRenderedFirstFrame()
            }

            @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
            override fun onCues(cues: MutableList<Cue>) = ifPrimary {
                for (l in externalListeners) l.onCues(cues)
            }

            override fun onCues(cueGroup: CueGroup) = ifPrimary {
                for (l in externalListeners) l.onCues(cueGroup)
            }

            override fun onMetadata(metadata: Metadata) = ifPrimary {
                for (l in externalListeners) l.onMetadata(metadata)
            }
        })
    }

    // ==================== BasePlayer / Player 接口实现 ====================

    override fun getApplicationLooper(): Looper = primaryDeck.exoPlayer.applicationLooper

    override fun addListener(listener: Player.Listener) {
        externalListeners.add(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        externalListeners.remove(listener)
    }

    override fun setMediaItems(mediaItems: MutableList<MediaItem>, resetPosition: Boolean) {
        val targetStartPos = if (resetPosition) 0L else C.TIME_UNSET
        val targetItem = mediaItems.firstOrNull()
        val currentId = primaryDeck.exoPlayer.currentMediaItem?.mediaId
        if (CrossfadePolicy.shouldTriggerManualSkipCrossfade(
                manualSkipEnabled = configuredManualSkipCrossfade && !usbExclusiveActive,
                isPrimaryActivelyPlaying = primaryDeck.exoPlayer.isPlaying,
                currentMediaId = currentId,
                targetMediaId = targetItem?.mediaId,
                startPositionMs = targetStartPos,
                climaxModeEnabled = configuredClimaxMode
            )
        ) {
            if (executeManualCrossfadeSwapForItems(mediaItems, 0, 0L, autoStartIncoming = false)) {
                return
            }
        }
        cancelScheduledAutoCrossfade()
        clearPreloadedSecondaryState()
        if (outgoingFadeDeck != null) {
            finishOutgoingDeckImmediately(quickDspFadeFirst = true)
        }
        bgResolveRequestedForMediaId = null
        primaryDeck.masteringProcessor.clearCrossfadeEnvelope()
        primaryDeck.exoPlayer.setMediaItems(mediaItems, resetPosition)
        rescheduleAutoCrossfadeAlarm()
    }

    override fun setMediaItems(
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long
    ) {
        val safeIdx = startIndex.coerceIn(0, (mediaItems.size - 1).coerceAtLeast(0))
        val targetItem = mediaItems.getOrNull(safeIdx)
        val currentId = primaryDeck.exoPlayer.currentMediaItem?.mediaId
        if (CrossfadePolicy.shouldTriggerManualSkipCrossfade(
                manualSkipEnabled = configuredManualSkipCrossfade && !usbExclusiveActive,
                isPrimaryActivelyPlaying = primaryDeck.exoPlayer.isPlaying,
                currentMediaId = currentId,
                targetMediaId = targetItem?.mediaId,
                startPositionMs = startPositionMs,
                climaxModeEnabled = configuredClimaxMode
            )
        ) {
            if (executeManualCrossfadeSwapForItems(mediaItems, safeIdx, 0L, autoStartIncoming = false)) {
                return
            }
        }
        cancelScheduledAutoCrossfade()
        clearPreloadedSecondaryState()
        if (outgoingFadeDeck != null) {
            finishOutgoingDeckImmediately(quickDspFadeFirst = true)
        }
        bgResolveRequestedForMediaId = null
        primaryDeck.masteringProcessor.clearCrossfadeEnvelope()
        primaryDeck.exoPlayer.setMediaItems(mediaItems, startIndex, startPositionMs)
        rescheduleAutoCrossfadeAlarm()
    }

    override fun addMediaItems(index: Int, mediaItems: MutableList<MediaItem>) {
        primaryDeck.exoPlayer.addMediaItems(index, mediaItems)
        validatePreloadedNextStillMatches()
        rescheduleAutoCrossfadeAlarm()
    }

    override fun moveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int) {
        primaryDeck.exoPlayer.moveMediaItems(fromIndex, toIndex, newIndex)
        validatePreloadedNextStillMatches()
        rescheduleAutoCrossfadeAlarm()
    }

    override fun replaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: MutableList<MediaItem>) {
        primaryDeck.exoPlayer.replaceMediaItems(fromIndex, toIndex, mediaItems)
        validatePreloadedNextStillMatches()
        rescheduleAutoCrossfadeAlarm()
    }

    override fun removeMediaItems(fromIndex: Int, toIndex: Int) {
        primaryDeck.exoPlayer.removeMediaItems(fromIndex, toIndex)
        validatePreloadedNextStillMatches()
        rescheduleAutoCrossfadeAlarm()
    }

    private fun validatePreloadedNextStillMatches() {
        val preId = preloadedNextMediaId ?: return
        val nextIdx = primaryDeck.exoPlayer.currentMediaItemIndex + 1
        val nextId = if (nextIdx in 0 until primaryDeck.exoPlayer.mediaItemCount) {
            primaryDeck.exoPlayer.getMediaItemAt(nextIdx).mediaId
        } else null
        if (nextId != preId) {
            clearPreloadedSecondaryState()
        }
    }

    override fun getAvailableCommands(): Player.Commands = primaryDeck.exoPlayer.availableCommands

    override fun prepare() {
        primaryDeck.exoPlayer.prepare()
    }

    override fun getPlaybackState(): Int = primaryDeck.exoPlayer.playbackState

    override fun getPlaybackSuppressionReason(): Int = primaryDeck.exoPlayer.playbackSuppressionReason

    override fun getPlayerError(): PlaybackException? = primaryDeck.exoPlayer.playerError

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (!playWhenReady) {
            cancelScheduledAutoCrossfade()
            val out = outgoingFadeDeck
            if (out != null) {
                if (outgoingIsManualFade) {
                    // 手动 1s 切歌交叉中途用户主动暂停：立刻安静收尾旧轨，避免恢复时突兀冒出上首歌残尾
                    finishOutgoingDeckImmediately(quickDspFadeFirst = false)
                } else if (!outgoingPausedDuringAutoFade) {
                    // 自动长交叉中途暂停：两路同步停顿并冻结剩余排空时长，恢复时无缝同帧续接
                    outgoingPausedDuringAutoFade = true
                    outgoingRemainingDrainMs = (outgoingDrainDeadlineElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(300L)
                    cancelOutgoingCleanupTimer()
                    runCatching { out.exoPlayer.playWhenReady = false }
                }
            }
            primaryDeck.exoPlayer.playWhenReady = false
            scheduleSecondaryIdleReclaimTimer()
        } else {
            cancelSecondaryIdleReclaimTimer()
            val out = outgoingFadeDeck
            if (out != null && outgoingPausedDuringAutoFade) {
                outgoingPausedDuringAutoFade = false
                runCatching { out.exoPlayer.playWhenReady = true }
                val remMs = outgoingRemainingDrainMs.coerceAtLeast(300L)
                outgoingDrainDeadlineElapsedMs = SystemClock.elapsedRealtime() + remMs
                val cleanup = Runnable {
                    outgoingCleanupRunnable = null
                    stopAndParkOutgoingDeck(out)
                }
                outgoingCleanupRunnable = cleanup
                mainHandler.postDelayed(cleanup, remMs)
            }
            primaryDeck.exoPlayer.playWhenReady = true
            rescheduleAutoCrossfadeAlarm()
        }
    }

    override fun getPlayWhenReady(): Boolean = primaryDeck.exoPlayer.playWhenReady

    override fun setRepeatMode(repeatMode: Int) {
        cachedRepeatMode = repeatMode
        primaryDeck.exoPlayer.repeatMode = repeatMode
        rescheduleAutoCrossfadeAlarm()
    }

    override fun getRepeatMode(): Int = primaryDeck.exoPlayer.repeatMode

    override fun setShuffleModeEnabled(shuffleModeEnabled: Boolean) {
        cachedShuffleMode = shuffleModeEnabled
        primaryDeck.exoPlayer.shuffleModeEnabled = shuffleModeEnabled
    }

    override fun getShuffleModeEnabled(): Boolean = primaryDeck.exoPlayer.shuffleModeEnabled

    override fun isLoading(): Boolean = primaryDeck.exoPlayer.isLoading

    override fun seekTo(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int,
        isRepeatingCurrentItem: Boolean
    ) {
        val p = primaryDeck.exoPlayer
        val isNextItemJump = !isRepeatingCurrentItem &&
            mediaItemIndex != p.currentMediaItemIndex &&
            mediaItemIndex in 0 until p.mediaItemCount &&
            (positionMs == C.TIME_UNSET || positionMs <= 0L)

        if (isNextItemJump) {
            val targetItem = p.getMediaItemAt(mediaItemIndex)
            val currentId = p.currentMediaItem?.mediaId
            if (CrossfadePolicy.shouldTriggerManualSkipCrossfade(
                    manualSkipEnabled = configuredManualSkipCrossfade && !usbExclusiveActive,
                    isPrimaryActivelyPlaying = p.isPlaying,
                    currentMediaId = currentId,
                    targetMediaId = targetItem.mediaId,
                    startPositionMs = 0L,
                    climaxModeEnabled = configuredClimaxMode
                )
            ) {
                val tailItems = ArrayList<MediaItem>((p.mediaItemCount - mediaItemIndex).coerceAtLeast(1))
                for (i in mediaItemIndex until p.mediaItemCount) {
                    tailItems.add(p.getMediaItemAt(i))
                }
                if (executeManualCrossfadeSwapForItems(
                        mediaItems = tailItems,
                        startIndex = 0,
                        startPositionMs = 0L,
                        autoStartIncoming = true,
                        reusePreloadedIfMatching = tailItems.size == 1
                    )
                ) {
                    return
                }
            }
        }

        // 常规拖动进度或非交叉切轨：若正在交叉淡出旧轨，急速 150ms 淡出并清除，防残尾干扰
        if (outgoingFadeDeck != null) {
            finishOutgoingDeckImmediately(quickDspFadeFirst = true)
        }
        cancelScheduledAutoCrossfade()
        if (positionMs == C.TIME_UNSET) {
            p.seekToDefaultPosition(mediaItemIndex)
        } else {
            p.seekTo(mediaItemIndex, positionMs)
        }
        rescheduleAutoCrossfadeAlarm()
    }

    override fun getSeekBackIncrement(): Long = primaryDeck.exoPlayer.seekBackIncrement

    override fun getSeekForwardIncrement(): Long = primaryDeck.exoPlayer.seekForwardIncrement

    override fun getMaxSeekToPreviousPosition(): Long = primaryDeck.exoPlayer.maxSeekToPreviousPosition

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        cachedPlaybackParameters = playbackParameters
        primaryDeck.exoPlayer.playbackParameters = playbackParameters
        secondaryDeck?.let { sec ->
            if (sec !== primaryDeck) {
                runCatching { sec.exoPlayer.playbackParameters = playbackParameters }
            }
        }
        rescheduleAutoCrossfadeAlarm()
    }

    override fun getPlaybackParameters(): PlaybackParameters = primaryDeck.exoPlayer.playbackParameters

    override fun stop() {
        cancelScheduledAutoCrossfade()
        finishOutgoingDeckImmediately(quickDspFadeFirst = false)
        clearPreloadedSecondaryState()
        primaryDeck.masteringProcessor.clearCrossfadeEnvelope()
        primaryDeck.exoPlayer.stop()
        scheduleSecondaryIdleReclaimTimer()
    }

    override fun release() {
        if (released) return
        released = true
        cancelScheduledAutoCrossfade()
        cancelPendingIdleSecondaryInit()
        cancelSecondaryIdleReclaimTimer()
        cancelOutgoingManualFadeTicker()
        cancelOutgoingCleanupTimer()
        outgoingFadeDeck = null
        externalListeners.clear()
        val sec = secondaryDeck
        secondaryDeck = null
        if (sec != null && sec !== primaryDeck) {
            runCatching {
                sec.masteringProcessor.clearCrossfadeEnvelope()
                sec.exoPlayer.release()
            }
        }
        runCatching {
            primaryDeck.masteringProcessor.clearCrossfadeEnvelope()
            primaryDeck.exoPlayer.release()
        }
    }

    override fun getCurrentTracks(): Tracks = primaryDeck.exoPlayer.currentTracks

    override fun getTrackSelectionParameters(): TrackSelectionParameters = primaryDeck.exoPlayer.trackSelectionParameters

    override fun setTrackSelectionParameters(parameters: TrackSelectionParameters) {
        primaryDeck.exoPlayer.trackSelectionParameters = parameters
    }

    override fun getMediaMetadata(): MediaMetadata = primaryDeck.exoPlayer.mediaMetadata

    override fun getPlaylistMetadata(): MediaMetadata = primaryDeck.exoPlayer.playlistMetadata

    override fun setPlaylistMetadata(mediaMetadata: MediaMetadata) {
        primaryDeck.exoPlayer.playlistMetadata = mediaMetadata
    }

    override fun getCurrentTimeline(): Timeline = primaryDeck.exoPlayer.currentTimeline

    override fun getCurrentPeriodIndex(): Int = primaryDeck.exoPlayer.currentPeriodIndex

    override fun getCurrentMediaItemIndex(): Int = primaryDeck.exoPlayer.currentMediaItemIndex

    override fun getDuration(): Long = primaryDeck.exoPlayer.duration

    override fun getCurrentPosition(): Long = primaryDeck.exoPlayer.currentPosition

    override fun getBufferedPosition(): Long = primaryDeck.exoPlayer.bufferedPosition

    override fun getTotalBufferedDuration(): Long = primaryDeck.exoPlayer.totalBufferedDuration

    override fun isPlayingAd(): Boolean = primaryDeck.exoPlayer.isPlayingAd

    override fun getCurrentAdGroupIndex(): Int = primaryDeck.exoPlayer.currentAdGroupIndex

    override fun getCurrentAdIndexInAdGroup(): Int = primaryDeck.exoPlayer.currentAdIndexInAdGroup

    override fun getContentPosition(): Long = primaryDeck.exoPlayer.contentPosition

    override fun getContentBufferedPosition(): Long = primaryDeck.exoPlayer.contentBufferedPosition

    override fun getAudioAttributes(): AudioAttributes = primaryDeck.exoPlayer.audioAttributes

    /**
     * 音频焦点由 PlaybackService 统一管理：两路内部 ExoPlayer 始终强制 handleAudioFocus = false，
     * 彻底杜绝双轨并发混音时内部互抢焦点。
     */
    override fun setAudioAttributes(audioAttributes: AudioAttributes, handleAudioFocus: Boolean) {
        primaryDeck.exoPlayer.setAudioAttributes(audioAttributes, false)
        secondaryDeck?.let { sec ->
            if (sec !== primaryDeck) {
                runCatching { sec.exoPlayer.setAudioAttributes(audioAttributes, false) }
            }
        }
    }

    /**
     * 外部音量（睡眠定时末尾 5s 淡出、播放/暂停微淡入淡出、副歌起播包络）与双轨交叉包络正交乘法合成，
     * 互不覆盖、互不冲突。
     */
    override fun setVolume(audioVolume: Float) {
        val clamped = if (audioVolume.isFinite()) audioVolume.coerceIn(0f, 1f) else 1f
        externalMasterVolume = clamped
        primaryDeck.exoPlayer.volume = clamped
        outgoingFadeDeck?.let { out ->
            if (out !== primaryDeck) {
                val outVol = if (outgoingIsManualFade) {
                    (clamped * outgoingManualFadeScale).coerceIn(0f, 1f)
                } else {
                    clamped
                }
                runCatching { out.exoPlayer.volume = outVol }
            }
        }
    }

    override fun getVolume(): Float = externalMasterVolume

    override fun clearVideoSurface() = primaryDeck.exoPlayer.clearVideoSurface()
    override fun clearVideoSurface(surface: Surface?) = primaryDeck.exoPlayer.clearVideoSurface(surface)
    override fun setVideoSurface(surface: Surface?) = primaryDeck.exoPlayer.setVideoSurface(surface)
    override fun setVideoSurfaceHolder(surfaceHolder: SurfaceHolder?) = primaryDeck.exoPlayer.setVideoSurfaceHolder(surfaceHolder)
    override fun clearVideoSurfaceHolder(surfaceHolder: SurfaceHolder?) = primaryDeck.exoPlayer.clearVideoSurfaceHolder(surfaceHolder)
    override fun setVideoSurfaceView(surfaceView: SurfaceView?) = primaryDeck.exoPlayer.setVideoSurfaceView(surfaceView)
    override fun clearVideoSurfaceView(surfaceView: SurfaceView?) = primaryDeck.exoPlayer.clearVideoSurfaceView(surfaceView)
    override fun setVideoTextureView(textureView: TextureView?) = primaryDeck.exoPlayer.setVideoTextureView(textureView)
    override fun clearVideoTextureView(textureView: TextureView?) = primaryDeck.exoPlayer.clearVideoTextureView(textureView)
    override fun getVideoSize(): VideoSize = primaryDeck.exoPlayer.videoSize
    override fun getSurfaceSize(): Size = primaryDeck.exoPlayer.surfaceSize
    override fun getCurrentCues(): CueGroup = primaryDeck.exoPlayer.currentCues
    override fun getDeviceInfo(): DeviceInfo = primaryDeck.exoPlayer.deviceInfo
    override fun getDeviceVolume(): Int = primaryDeck.exoPlayer.deviceVolume
    override fun isDeviceMuted(): Boolean = primaryDeck.exoPlayer.isDeviceMuted
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun setDeviceVolume(volume: Int) = primaryDeck.exoPlayer.setDeviceVolume(volume)
    override fun setDeviceVolume(volume: Int, flags: Int) = primaryDeck.exoPlayer.setDeviceVolume(volume, flags)
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun increaseDeviceVolume() = primaryDeck.exoPlayer.increaseDeviceVolume()
    override fun increaseDeviceVolume(flags: Int) = primaryDeck.exoPlayer.increaseDeviceVolume(flags)
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun decreaseDeviceVolume() = primaryDeck.exoPlayer.decreaseDeviceVolume()
    override fun decreaseDeviceVolume(flags: Int) = primaryDeck.exoPlayer.decreaseDeviceVolume(flags)
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun setDeviceMuted(muted: Boolean) = primaryDeck.exoPlayer.setDeviceMuted(muted)
    override fun setDeviceMuted(muted: Boolean, flags: Int) = primaryDeck.exoPlayer.setDeviceMuted(muted, flags)
}
