package com.concept.music.service

import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.DeviceInfo
import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.HeartRating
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
import androidx.media3.common.util.UnstableApi
import java.util.concurrent.CopyOnWriteArraySet

// 64-bit 纯线性双二阶母带级音频处理器已独立拆分至 ConceptMasteringAudioProcessor.kt (支持 10段 PEQ 与 hasActiveEqBands 零开销短路)

internal fun mergeCarNavigationCommands(base: Player.Commands): Player.Commands {
    return base.buildUpon()
        .add(Player.COMMAND_SEEK_TO_PREVIOUS)
        .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        .add(Player.COMMAND_SEEK_TO_NEXT)
        .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        .build()
}

/**
 * 显式全量转发的 Media3 `Player.Listener` 包装器：
 * - 严禁使用 Kotlin 接口委托（`Player.Listener by delegate`），因为 `Player.Listener` 是全部回调均为 Java `default` 方法的 Java 接口，
 *   Kotlin 类委托不会为 Java `default` 方法生成转发存根，会导致 `onIsPlayingChanged` / `onPlaybackStateChanged` / `onTimelineChanged` 等
 *   全部播放状态与进度事件被吞噬，令 `MediaController` 永久停留在暂停/空闲态。
 * - 显式逐一覆写并转发全部 37 个回调，同时在车载蓝牙呼吸歌词激活时拦截 `onMediaMetadataChanged`，并在 `onAvailableCommandsChanged` 中保持上下曲可用。
 */
@OptIn(UnstableApi::class)
internal class CarLyricForwardingListener(
    private val forwardingPlayer: Player,
    private val delegate: Player.Listener,
    private val isCarBluetoothLyricActive: () -> Boolean,
    private val resolveEffectiveMetadata: () -> MediaMetadata,
    private val enrichRawMetadata: (MediaMetadata) -> MediaMetadata = { it },
    private val resolveMediaItem: (MediaItem?) -> MediaItem? = { it },
    private val transformAvailableCommands: (Player.Commands) -> Player.Commands = ::mergeCarNavigationCommands
) : Player.Listener {

    override fun onEvents(player: Player, events: Player.Events) {
        delegate.onEvents(forwardingPlayer, events)
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        delegate.onTimelineChanged(timeline, reason)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        delegate.onMediaItemTransition(resolveMediaItem(mediaItem), reason)
    }

    override fun onTracksChanged(tracks: Tracks) {
        delegate.onTracksChanged(tracks)
    }

    override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
        val next = if (isCarBluetoothLyricActive()) {
            resolveEffectiveMetadata()
        } else {
            enrichRawMetadata(mediaMetadata)
        }
        delegate.onMediaMetadataChanged(next)
    }

    override fun onPlaylistMetadataChanged(mediaMetadata: MediaMetadata) {
        delegate.onPlaylistMetadataChanged(mediaMetadata)
    }

    override fun onIsLoadingChanged(isLoading: Boolean) {
        delegate.onIsLoadingChanged(isLoading)
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onLoadingChanged(isLoading: Boolean) {
        delegate.onLoadingChanged(isLoading)
    }

    override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
        delegate.onAvailableCommandsChanged(transformAvailableCommands(availableCommands))
    }

    override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) {
        delegate.onTrackSelectionParametersChanged(parameters)
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onPlayerStateChanged(playWhenReady: Boolean, playbackState: Int) {
        delegate.onPlayerStateChanged(playWhenReady, playbackState)
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        delegate.onPlaybackStateChanged(playbackState)
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        delegate.onPlayWhenReadyChanged(playWhenReady, reason)
    }

    override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
        delegate.onPlaybackSuppressionReasonChanged(playbackSuppressionReason)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        delegate.onIsPlayingChanged(isPlaying)
    }

    override fun onRepeatModeChanged(repeatMode: Int) {
        delegate.onRepeatModeChanged(repeatMode)
    }

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        delegate.onShuffleModeEnabledChanged(shuffleModeEnabled)
    }

    override fun onPlayerError(error: PlaybackException) {
        delegate.onPlayerError(error)
    }

    override fun onPlayerErrorChanged(error: PlaybackException?) {
        delegate.onPlayerErrorChanged(error)
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onPositionDiscontinuity(reason: Int) {
        delegate.onPositionDiscontinuity(reason)
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int
    ) {
        delegate.onPositionDiscontinuity(oldPosition, newPosition, reason)
    }

    override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
        delegate.onPlaybackParametersChanged(playbackParameters)
    }

    override fun onSeekBackIncrementChanged(seekBackIncrementMs: Long) {
        delegate.onSeekBackIncrementChanged(seekBackIncrementMs)
    }

    override fun onSeekForwardIncrementChanged(seekForwardIncrementMs: Long) {
        delegate.onSeekForwardIncrementChanged(seekForwardIncrementMs)
    }

    override fun onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs: Long) {
        delegate.onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs)
    }

    override fun onAudioSessionIdChanged(audioSessionId: Int) {
        delegate.onAudioSessionIdChanged(audioSessionId)
    }

    override fun onAudioAttributesChanged(audioAttributes: AudioAttributes) {
        delegate.onAudioAttributesChanged(audioAttributes)
    }

    override fun onVolumeChanged(volume: Float) {
        delegate.onVolumeChanged(volume)
    }

    override fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) {
        delegate.onSkipSilenceEnabledChanged(skipSilenceEnabled)
    }

    override fun onDeviceInfoChanged(deviceInfo: DeviceInfo) {
        delegate.onDeviceInfoChanged(deviceInfo)
    }

    override fun onDeviceVolumeChanged(volume: Int, muted: Boolean) {
        delegate.onDeviceVolumeChanged(volume, muted)
    }

    override fun onVideoSizeChanged(videoSize: VideoSize) {
        delegate.onVideoSizeChanged(videoSize)
    }

    override fun onSurfaceSizeChanged(width: Int, height: Int) {
        delegate.onSurfaceSizeChanged(width, height)
    }

    override fun onRenderedFirstFrame() {
        delegate.onRenderedFirstFrame()
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onCues(cues: MutableList<Cue>) {
        delegate.onCues(cues)
    }

    override fun onCues(cueGroup: CueGroup) {
        delegate.onCues(cueGroup)
    }

    override fun onMetadata(metadata: Metadata) {
        delegate.onMetadata(metadata)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CarLyricForwardingListener) return false
        return forwardingPlayer === other.forwardingPlayer && delegate == other.delegate
    }

    override fun hashCode(): Int {
        var result = System.identityHashCode(forwardingPlayer)
        result = 31 * result + delegate.hashCode()
        return result
    }
}

@OptIn(UnstableApi::class)
internal class CarLyricForwardingPlayer(
    private val exoPlayer: Player,
    private val isCarBluetoothLyricActiveProvider: () -> Boolean,
    private val buildAvrcpSnapshotProvider: (MediaMetadata) -> CarAvrcpMetadataSnapshot,
    private val onEmptyPlayFallback: () -> Boolean,
    private val onSkipPrevious: () -> Boolean,
    private val onSkipNext: () -> Boolean,
    private val nowElapsedRealtimeProvider: () -> Long,
    private val isFavoriteProvider: () -> Boolean = { false }
) : ForwardingPlayer(exoPlayer) {

    private val sessionListeners = CopyOnWriteArraySet<Player.Listener>()
    private var lastPushedAvrTitle: String = ""
    private var lastPushedAvrArtist: String = ""
    private var lastPushedDisplayTitle: String = ""
    private var lastPushedSubtitle: String = ""
    private var lastPushElapsedMs: Long = 0L
    private var wasCarBluetoothLyricActive: Boolean = false

    private fun enrichMediaItemWithHeartRating(item: MediaItem?): MediaItem? {
        if (item == null) return null
        val rating = HeartRating(isFavoriteProvider())
        if (item.mediaMetadata.userRating == rating) return item
        return item.buildUpon()
            .setMediaMetadata(
                item.mediaMetadata.buildUpon()
                    .setUserRating(rating)
                    .build()
            )
            .build()
    }

    private fun enrichMetadataWithHeartRating(meta: MediaMetadata): MediaMetadata {
        val rating = HeartRating(isFavoriteProvider())
        return if (meta.userRating == rating) meta else meta.buildUpon().setUserRating(rating).build()
    }

    private fun wrapListener(listener: Player.Listener): Player.Listener {
        return CarLyricForwardingListener(
            forwardingPlayer = this,
            delegate = listener,
            isCarBluetoothLyricActive = isCarBluetoothLyricActiveProvider,
            resolveEffectiveMetadata = { getMediaMetadata() },
            enrichRawMetadata = ::enrichMetadataWithHeartRating,
            resolveMediaItem = ::enrichMediaItemWithHeartRating,
            transformAvailableCommands = ::mergeCarNavigationCommands
        )
    }

    override fun addListener(listener: Player.Listener) {
        sessionListeners.add(listener)
        super.addListener(wrapListener(listener))
    }

    override fun removeListener(listener: Player.Listener) {
        sessionListeners.remove(listener)
        super.removeListener(wrapListener(listener))
    }

    override fun getAvailableCommands(): Player.Commands {
        return mergeCarNavigationCommands(super.getAvailableCommands())
    }

    override fun isCommandAvailable(command: Int): Boolean {
        return when (command) {
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> true
            else -> super.isCommandAvailable(command)
        }
    }

    override fun hasPreviousMediaItem(): Boolean =
        runCatching { !currentTimeline.isEmpty }.getOrDefault(false)

    override fun hasNextMediaItem(): Boolean =
        runCatching { !currentTimeline.isEmpty }.getOrDefault(false)

    override fun play() {
        if (exoPlayer.mediaItemCount == 0) {
            if (!onEmptyPlayFallback()) {
                super.play()
            }
        } else {
            super.play()
        }
    }

    override fun seekToPrevious() {
        if (!onSkipPrevious()) {
            super.seekToPrevious()
        }
    }

    override fun seekToPreviousMediaItem() {
        if (!onSkipPrevious()) {
            super.seekToPreviousMediaItem()
        }
    }

    override fun seekToNext() {
        if (!onSkipNext()) {
            super.seekToNext()
        }
    }

    override fun seekToNextMediaItem() {
        if (!onSkipNext()) {
            super.seekToNextMediaItem()
        }
    }

    override fun getCurrentMediaItem(): MediaItem? {
        return enrichMediaItemWithHeartRating(super.getCurrentMediaItem())
    }

    override fun getMediaItemAt(index: Int): MediaItem {
        val raw = super.getMediaItemAt(index)
        return if (index == currentMediaItemIndex) {
            enrichMediaItemWithHeartRating(raw) ?: raw
        } else {
            if (raw.mediaMetadata.userRating != null) raw
            else raw.buildUpon()
                .setMediaMetadata(raw.mediaMetadata.buildUpon().setUserRating(HeartRating(false)).build())
                .build()
        }
    }

    override fun getMediaMetadata(): MediaMetadata {
        val base = super.getMediaMetadata()
        val rating = HeartRating(isFavoriteProvider())
        if (!isCarBluetoothLyricActiveProvider()) {
            return if (base.userRating == rating && base.overallRating == rating) {
                base
            } else {
                base.buildUpon().setUserRating(rating).setOverallRating(rating).build()
            }
        }
        val snap = buildAvrcpSnapshotProvider(base)
        return base.buildUpon()
            .setTitle(snap.avrTitle)
            .setArtist(snap.avrArtist)
            .setDisplayTitle(snap.notificationTitle)
            .setSubtitle(snap.notificationArtist)
            .setUserRating(rating)
            .setOverallRating(rating)
            .build()
    }

    /**
     * 收藏状态变更时向已连接系统媒体控制器/流体云/车机推送最新 `HeartRating` 元数据。
     */
    fun pushFavoriteMetadataUpdate() {
        val updatedMeta = mediaMetadata
        val events = Player.Events(
            FlagSet.Builder().add(Player.EVENT_MEDIA_METADATA_CHANGED).build()
        )
        for (listener in sessionListeners) {
            runCatching {
                listener.onMediaMetadataChanged(updatedMeta)
                listener.onEvents(this, events)
            }
        }
    }

    @Volatile
    internal var lastLyricOnlyPushElapsedMs: Long = 0L
        private set

    fun pushAvrcpMetadataIfChanged(force: Boolean = false): Long {
        val liveLyricActive = isCarBluetoothLyricActiveProvider()
        if (!liveLyricActive) {
            if (!wasCarBluetoothLyricActive) {
                return 0L
            }
            wasCarBluetoothLyricActive = false
            lastPushedAvrTitle = ""
            lastPushedAvrArtist = ""
            lastPushedDisplayTitle = ""
            lastPushedSubtitle = ""
            lastPushElapsedMs = 0L
            val restoredMeta = getMediaMetadata()
            val events = Player.Events(
                FlagSet.Builder().add(Player.EVENT_MEDIA_METADATA_CHANGED).build()
            )
            for (listener in sessionListeners) {
                runCatching {
                    listener.onMediaMetadataChanged(restoredMeta)
                    listener.onEvents(this, events)
                }
            }
            return 0L
        }
        wasCarBluetoothLyricActive = true
        // 先计算文本快照并执行内容 diff / 节流判定，未变化时跳过 HeartRating 与 MediaMetadata.Builder.build() 堆分配
        val baseMeta = super.getMediaMetadata()
        val snap = buildAvrcpSnapshotProvider(baseMeta)
        val nextTitle = snap.avrTitle
        val nextArtist = snap.avrArtist
        val nextDisplayTitle = snap.notificationTitle
        val nextSubtitle = snap.notificationArtist
        val contentChanged = nextTitle != lastPushedAvrTitle ||
            nextArtist != lastPushedAvrArtist ||
            nextDisplayTitle != lastPushedDisplayTitle ||
            nextSubtitle != lastPushedSubtitle
        val nowElapsed = nowElapsedRealtimeProvider()
        val elapsedSinceLast = if (lastPushElapsedMs > 0L) (nowElapsed - lastPushElapsedMs).coerceAtLeast(0L) else -1L
        val throttleAction = CarAvrcpLyricFormatter.computeAvrcpThrottleActionMs(
            force = force,
            contentChanged = contentChanged,
            elapsedSinceLastPushMs = elapsedSinceLast
        )
        if (throttleAction < 0L) {
            return 0L
        }
        if (throttleAction > 0L) {
            return throttleAction
        }
        lastPushedAvrTitle = nextTitle
        lastPushedAvrArtist = nextArtist
        lastPushedDisplayTitle = nextDisplayTitle
        lastPushedSubtitle = nextSubtitle
        lastPushElapsedMs = nowElapsed
        if (!force) {
            lastLyricOnlyPushElapsedMs = nowElapsed
        }

        val liveRating = HeartRating(isFavoriteProvider())
        val updatedMeta = baseMeta.buildUpon()
            .setTitle(nextTitle)
            .setArtist(nextArtist)
            .setDisplayTitle(nextDisplayTitle)
            .setSubtitle(nextSubtitle)
            .setUserRating(liveRating)
            .setOverallRating(liveRating)
            .build()

        val events = Player.Events(
            FlagSet.Builder().add(Player.EVENT_MEDIA_METADATA_CHANGED).build()
        )
        for (listener in sessionListeners) {
            runCatching {
                listener.onMediaMetadataChanged(updatedMeta)
                listener.onEvents(this, events)
            }
        }
        return 0L
    }
}
