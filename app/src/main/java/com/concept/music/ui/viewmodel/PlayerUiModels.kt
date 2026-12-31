package com.concept.music.ui.viewmodel

import androidx.compose.runtime.Immutable
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongComment
import com.concept.music.data.model.SongDetailInfo
import com.concept.music.service.AudioFocusMode
import com.concept.music.service.HeadsetClickSensitivity

enum class PlayMode {
    REPEAT_ALL,  // 列表循环
    REPEAT_ONE,  // 单曲循环
    SHUFFLE      // 随机播放
}

/**
 * 封面播放页三款高定样式：
 * 1. VINYL：高质感仿真黑胶唱片 + 精密S型金属唱臂（旋转）
 * 2. SQUARE：高定圆角方形专辑封面（静态不旋转）
 * 3. IMMERSIVE：全屏无界沉浸渐变封面（上下柔雾融色 + 深浅自适应前景，接管背景层）
 */
enum class CoverStyle(val label: String) {
    VINYL("黑胶封面"),
    SQUARE("圆角方形"),
    IMMERSIVE("沉浸渐变")
}

/**
 * 归一化横屏封面样式：横屏舞台仅展示「拟真黑胶」或「圆角方形」，与竖屏 `coverStyle`（尤其是 `IMMERSIVE`）彻底隔离。
 */
internal fun normalizeLandscapeCoverStyle(style: CoverStyle): CoverStyle =
    if (style == CoverStyle.VINYL) CoverStyle.VINYL else CoverStyle.SQUARE

/**
 * 统一解析播放页当前生效的背景宿主与样式：
 * - 竖屏态：选「沉浸渐变」由全屏沉浸引擎接管，其余走 `playerBackgroundStyle`；
 * - 横屏态：当竖屏为「沉浸渐变」时，默认使用沉浸微澜背景（`landscapeImmersiveBackgroundStyle == null`），
 *   用户亦可在横屏右上角独立切换 4 款动效背景，且全程不改变竖屏的「沉浸渐变」设置。
 */
internal data class ResolvedNowPlayingBackground(
    val useImmersiveHost: Boolean,
    val ambientStyle: PlayerBackgroundStyle
)

internal fun resolveNowPlayingActiveBackground(
    portraitCoverStyle: CoverStyle,
    playerBackgroundStyle: PlayerBackgroundStyle,
    landscapeImmersiveBackgroundStyle: PlayerBackgroundStyle?,
    effectiveLandscape: Boolean
): ResolvedNowPlayingBackground {
    if (portraitCoverStyle != CoverStyle.IMMERSIVE) {
        return ResolvedNowPlayingBackground(
            useImmersiveHost = false,
            ambientStyle = playerBackgroundStyle
        )
    }
    if (!effectiveLandscape) {
        return ResolvedNowPlayingBackground(
            useImmersiveHost = true,
            ambientStyle = playerBackgroundStyle
        )
    }
    return if (landscapeImmersiveBackgroundStyle == null) {
        ResolvedNowPlayingBackground(
            useImmersiveHost = true,
            ambientStyle = playerBackgroundStyle
        )
    } else {
        ResolvedNowPlayingBackground(
            useImmersiveHost = false,
            ambientStyle = landscapeImmersiveBackgroundStyle
        )
    }
}

/**
 * 封面播放页四款高定背景视觉模式
 */
enum class PlayerBackgroundStyle(val label: String, val subtitle: String) {
    COVER_BLUR("封面虚化", "柔和色彩弥散"),
    FLUID_AURORA("流体极光", "动态多核流光"),
    RHYTHM_HALO("律动光晕", "光环声浪律动"),
    STARLIGHT_NEBULA("暗夜星尘", "深邃微光星云")
}

enum class LyricAlignment(val label: String) {
    LEFT("居左"),
    CENTER("居中"),
    RIGHT("居右")
}

enum class LyricHighlightTheme(val label: String, val primaryHex: Long, val secondaryHex: Long) {
    DYNAMIC_COVER("封面随动", 0xFF3898FF, 0xFF00E5FF),
    ICE_BLUE("概念冰蓝", 0xFF3898FF, 0xFF00E5FF),
    PURE_WHITE("流光皓白", 0xFFFFFFFF, 0xFFB8DCFF),
    VIP_GOLD("鎏金岁华", 0xFFFFC857, 0xFFFF9F1C),
    SAKURA_PINK("霓虹樱粉", 0xFFFF6B9D, 0xFFFF8E53),
    AURORA_MINT("极光薄荷", 0xFF2CE5B5, 0xFF3898FF);

    companion object {
        @JvmField
        val EMERALD_GREEN = AURORA_MINT
    }
}

@Immutable
data class SavedPlayQueue(
    val id: String,
    val title: String,
    val songs: List<Song>,
    val currentIndex: Int = 0,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val isPersonalFm: Boolean = false,
    val sourceKey: String = ""
)

/**
 * 独立高频播放进度快照：
 * 将每 120ms 变化的播放进度与结构化 `PlayerUiState` 彻底解耦，并结合 `sampleElapsedRealtimeMs`
 * 支持 UI 渲染帧（60/120fps）无锁线性插值采样，斩断播放器全树重组风暴。
 */
@Immutable
data class PlaybackPositionSnapshot(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val sampleElapsedRealtimeMs: Long = 0L,
    val isPlaying: Boolean = false,
    val playbackSpeed: Float = 1.0f
)

const val MANUAL_LYRIC_OFFSET_MIN_MS = -10_000L
const val MANUAL_LYRIC_OFFSET_MAX_MS = 10_000L
const val BLUETOOTH_LYRIC_OFFSET_MIN_MS = -5_000L
const val BLUETOOTH_LYRIC_OFFSET_MAX_MS = 5_000L
const val EFFECTIVE_LYRIC_OFFSET_MIN_MS = -10_000L
const val EFFECTIVE_LYRIC_OFFSET_MAX_MS = 10_000L

@Immutable
data class PlayerUiState(
    val currentSong: Song? = null,
    val isPlaying: Boolean = false,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val playlistQueue: List<Song> = emptyList(),
    val currentIndex: Int = 0,
    val recentQueues: List<SavedPlayQueue> = emptyList(),
    val activeQueueId: String = "",
    val activeQueueSourceKey: String = "",
    val isPersonalFmQueue: Boolean = false,
    val playMode: PlayMode = PlayMode.REPEAT_ALL,
    val preferredQuality: AudioQuality = AudioQuality.HIGH,
    val currentQualityLabel: String = "高品 320K",
    val currentLyric: LyricData = LyricData(),
    val currentLyricIndex: Int = -1,
    val coverStyle: CoverStyle = CoverStyle.VINYL,
    val landscapeCoverStyle: CoverStyle = CoverStyle.SQUARE,
    val playerBackgroundStyle: PlayerBackgroundStyle = PlayerBackgroundStyle.COVER_BLUR,
    val landscapeImmersiveBackgroundStyle: PlayerBackgroundStyle? = null,
    val dynamicCoverAccentEnabled: Boolean = true,
    val showTranslation: Boolean = false,
    val showPhonetic: Boolean = false,
    val lyricFontSize: Float = 24f,
    val lyricTranslationScale: Float = 0.84f,
    val motionOrientationPermissionEnabled: Boolean = true,
    val audioHardwarePermissionEnabled: Boolean = true,
    val lyricAlignment: LyricAlignment = LyricAlignment.LEFT,
    val lyricWordByWord: Boolean = true,
    val lyricBlurEnabled: Boolean = true,
    val lyricBlurIntensity: Float = 1.0f,
    val lyricLineSpacing: Float = 14f,
    val lyricOffsetMs: Long = 0L,
    val lyricHighlightTheme: LyricHighlightTheme = LyricHighlightTheme.DYNAMIC_COVER,
    val lyricBackgroundDim: Float = 0.72f,
    val lyricKeepScreenOn: Boolean = true,
    val smoothPlayPauseFade: Boolean = true,
    val playbackSpeed: Float = 1.0f,
    val playbackPitch: Float = 1.0f,
    val linkPitchToSpeed: Boolean = false,
    val sleepTimerRemainingSec: Long = 0L,
    val sleepTimerSelectedPresetMinutes: Int = 0,
    val sleepStopAfterCurrentSong: Boolean = false,
    val sleepPendingStopAtTrackEnd: Boolean = false,
    val sleepExitAppOnFinish: Boolean = false,
    val climaxModeEnabled: Boolean = false,
    val climaxUnlockedForCurrentSong: Boolean = false,
    val accompanyModeEnabled: Boolean = false,
    val accompanySourceType: com.concept.music.data.kugou.AccompanySourceType = com.concept.music.data.kugou.AccompanySourceType.NONE,
    val realtimeVocalSuppressionEnabled: Boolean = false,
    val realtimeVocalRetentionRatio: Float = 0.0f,
    val crossfadeSeconds: Int = 0,
    val manualSkipCrossfadeEnabled: Boolean = false,
    val volumeNormalization: Boolean = true,
    val wifiOnlyLossless: Boolean = false,
    val pauseOnHeadsetDisconnect: Boolean = true,
    val allowPlayWithOtherApps: Boolean = false,
    val audioFocusMode: AudioFocusMode = AudioFocusMode.EXCLUSIVE,
    val wiredHeadsetControlEnabled: Boolean = true,
    val swapHeadsetDoubleTripleClick: Boolean = false,
    val headsetClickSensitivity: HeadsetClickSensitivity = HeadsetClickSensitivity.STANDARD,
    val autoPlayOnHeadsetConnect: Boolean = false,
    val autoPlayOnWiredConnect: Boolean = true,
    val autoPlayOnBluetoothConnect: Boolean = true,
    val bluetoothLyricOffsetEnabled: Boolean = false,
    val bluetoothLyricOffsetMs: Long = -200L,
    val isBluetoothAudioConnected: Boolean = false,
    val isCarModeActive: Boolean = false,
    val carLyricOffsetMs: Long = -250L,
    val autoPlayOnStartup: Boolean = false,
    val personalFmAutoAppendEnabled: Boolean = true,
    val commentTargetSong: Song? = null,
    val comments: List<SongComment> = emptyList(),
    val commentsLoading: Boolean = false,
    val commentsPage: Int = 1,
    val commentsHasMore: Boolean = true,
    val commentType: String = "hot",
    val commentCount: Int = 0,
    val songDetail: SongDetailInfo? = null,
    val loading: Boolean = false,
    val lyricLoading: Boolean = false,
    val error: String? = null,
    val errorEventId: Long = 0L
) {
    val effectiveLyricOffsetMs: Long
        get() {
            val hwAllowed = audioHardwarePermissionEnabled &&
                com.concept.music.service.AppPermissionManager.isPermissionEnabled(
                    com.concept.music.service.AppPermissionType.AUDIO_HARDWARE
                )
            val deviceOffset = when {
                !hwAllowed -> 0L
                isCarModeActive -> carLyricOffsetMs
                bluetoothLyricOffsetEnabled && isBluetoothAudioConnected -> bluetoothLyricOffsetMs
                else -> 0L
            }
            return (lyricOffsetMs + deviceOffset).coerceIn(
                EFFECTIVE_LYRIC_OFFSET_MIN_MS,
                EFFECTIVE_LYRIC_OFFSET_MAX_MS
            )
        }
}
