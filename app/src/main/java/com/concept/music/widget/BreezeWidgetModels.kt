package com.concept.music.widget

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import com.concept.music.data.model.Song
import com.concept.music.ui.theme.AbyssalBlueGlowPrimary
import com.concept.music.ui.theme.AbyssalBlueGlowSecondary
import com.concept.music.ui.theme.ConceptCardDark
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptElevatedCardDark
import com.concept.music.ui.theme.ConceptElevatedCardLight
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptPrimaryLight
import com.concept.music.ui.theme.ConceptRoseAccent
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.ConceptVioletDark
import com.concept.music.ui.theme.TextPrimaryDark
import com.concept.music.ui.theme.TextPrimaryLight
import com.concept.music.ui.theme.TextSecondaryDark
import com.concept.music.ui.theme.TextSecondaryLight
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.WatercolorBlueWash
import com.concept.music.ui.theme.WatercolorCyanWash
import com.concept.music.ui.theme.WatercolorLavenderAccent
import com.concept.music.ui.theme.WatercolorPeachAccent
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.toCoverColorRoles
import com.concept.music.ui.theme.toTonalPalette
import com.concept.music.ui.viewmodel.PlayMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 微风音乐桌面小组件三大标志性视觉风格（100% 源自 App 核心界面设计 DNA）
 */
enum class BreezeWidgetStyle(
    val label: String,
    val shortLabel: String,
    val subtitle: String
) {
    VINYL_SLEEVE(
        label = "黑胶封套",
        shortLabel = "黑胶封套",
        subtitle = "猜你喜欢同源 · 方形大圆角封套与半露黑胶唱盘"
    ),
    AURORA_COVER(
        label = "流光封面",
        shortLabel = "流光封面",
        subtitle = "全屏播放页同源 · 三色柔光底与旋转菱形光晕框"
    ),
    WATERCOLOR_STACK(
        label = "水彩叠层",
        shortLabel = "水彩叠层",
        subtitle = "每日推荐同源 · 队列错位叠卡与柔光水彩洗色"
    );

    companion object {
        fun fromPersistedName(raw: String?): BreezeWidgetStyle {
            if (raw.isNullOrBlank()) return VINYL_SLEEVE
            return runCatching { valueOf(raw.trim()) }.getOrDefault(VINYL_SLEEVE)
        }
    }
}

/**
 * 桌面小组件明暗主题策略
 */
enum class BreezeWidgetThemeMode(
    val label: String,
    val subtitle: String
) {
    FOLLOW_APP("跟随应用", "随微风主题在幽邃微蓝与水彩浸润间自动切换"),
    FOLLOW_SYSTEM("跟随系统", "自动随手机系统深浅色切换，无缝融入系统桌面卡片"),
    DARK_ABYSS("幽邃微蓝", "深海暗夜基底，透出克制微蓝光感"),
    LIGHT_WATERCOLOR("水彩浸润", "纯白圆润悬浮块配淡彩水彩柔晕");

    companion object {
        fun fromPersistedName(raw: String?): BreezeWidgetThemeMode {
            if (raw.isNullOrBlank()) return FOLLOW_APP
            return runCatching { valueOf(raw.trim()) }.getOrDefault(FOLLOW_APP)
        }
    }
}

/**
 * 四大桌面小组件尺寸形态
 */
enum class BreezeWidgetSizeClass(
    val label: String,
    val gridSpec: String,
    val subtitle: String,
    val previewAspectRatio: Float
) {
    CARD_4X2(
        label = "经典黑胶卡",
        gridSpec = "4×2",
        subtitle = "饱满大圆角舞台 · 实时歌词 · 无框纯图标播控",
        previewAspectRatio = 2.08f
    ),
    CAPSULE_4X1(
        label = "灵动胶囊条",
        gridSpec = "4×1",
        subtitle = "饱满胶囊浮岛 · 轻盈纯粹无边框控台",
        previewAspectRatio = 4.35f
    ),
    SQUARE_2X2(
        label = "精致方卡",
        gridSpec = "2×2",
        subtitle = "高占比艺术封面 · 纯红心与圆润播放核心",
        previewAspectRatio = 1.0f
    ),
    STAGE_4X4(
        label = "沉浸唱片台",
        gridSpec = "4×4",
        subtitle = "海报级饱满唱片舞台 · 流畅滚词 · 纯净五键控台",
        previewAspectRatio = 0.98f
    )
}

/**
 * 离屏背景渲染画布尺寸与圆角规格（按桌面网格实际宽高比动态适配，避免 fitXY 拉伸导致圆角变形）
 */
@Immutable
data class BreezeWidgetCanvasSpec(
    val widthPx: Int,
    val heightPx: Int,
    val cornerRadiusPx: Float,
    val cornerRadiusDp: Float
)

/**
 * 统一解析四规格小组件的圆润饱满大圆角与等比离屏像素尺寸：
 * - 4×1：28dp（全饱满胶囊浮岛，与 App 迷你播放条同源）
 * - 2×2 / 4×2：26dp（圆润饱满现代卡片黄金圆角，与发现页核心卡片一脉相承）
 * - 4×4：28dp（海报级舒展大圆角，视觉柔和丰盈）
 */
fun resolveWidgetBackgroundSpec(
    sizeClass: BreezeWidgetSizeClass,
    hostWidthDp: Int = 0,
    hostHeightDp: Int = 0
): BreezeWidgetCanvasSpec {
    val (defaultW, defaultH, targetCornerDp, maxEdgePx, minAspect, maxAspect) = when (sizeClass) {
        BreezeWidgetSizeClass.CAPSULE_4X1 -> CanvasPreset(320f, 68f, 28f, 460, 2.6f, 6.2f)
        BreezeWidgetSizeClass.SQUARE_2X2 -> CanvasPreset(164f, 164f, 26f, 320, 0.72f, 1.45f)
        BreezeWidgetSizeClass.CARD_4X2 -> CanvasPreset(320f, 156f, 26f, 460, 1.45f, 3.1f)
        BreezeWidgetSizeClass.STAGE_4X4 -> CanvasPreset(320f, 326f, 28f, 460, 0.72f, 1.45f)
    }

    val useHostSize = hostWidthDp >= 72 && hostHeightDp >= 40
    val effectiveW = if (useHostSize) hostWidthDp.toFloat().coerceIn(80f, 640f) else defaultW
    val rawH = if (useHostSize) hostHeightDp.toFloat().coerceIn(44f, 640f) else defaultH
    val clampedAspect = (effectiveW / rawH).coerceIn(minAspect, maxAspect)
    val effectiveH = (effectiveW / clampedAspect).coerceAtLeast(44f)

    val scale = maxEdgePx.toFloat() / kotlin.math.max(effectiveW, effectiveH)
    val widthPx = (effectiveW * scale).toInt().coerceIn(80, 520)
    val heightPx = (effectiveH * scale).toInt().coerceIn(56, 520)

    val maxCornerRatio = when (sizeClass) {
        BreezeWidgetSizeClass.CAPSULE_4X1 -> 0.48f
        BreezeWidgetSizeClass.SQUARE_2X2 -> 0.22f
        BreezeWidgetSizeClass.CARD_4X2 -> 0.24f
        BreezeWidgetSizeClass.STAGE_4X4 -> 0.16f
    }
    val maxCornerPx = kotlin.math.min(widthPx, heightPx) * maxCornerRatio
    val cornerPx = (targetCornerDp * scale).coerceIn(14f, maxCornerPx)

    return BreezeWidgetCanvasSpec(
        widthPx = widthPx,
        heightPx = heightPx,
        cornerRadiusPx = cornerPx,
        cornerRadiusDp = targetCornerDp
    )
}

private data class CanvasPreset(
    val defaultWidthDp: Float,
    val defaultHeightDp: Float,
    val cornerDp: Float,
    val maxEdgePx: Int,
    val minAspect: Float,
    val maxAspect: Float
)

/**
 * 格式化小组件播放进度时间戳（mm:ss）
 */
fun formatWidgetDuration(durationMs: Long): String {
    val totalSeconds = (durationMs.coerceAtLeast(0L) / 1000L).toInt()
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%02d:%02d".format(minutes, seconds)
}

/**
 * 桌面小组件全局外观与显示配置
 */
@Immutable
data class BreezeWidgetConfig(
    val style: BreezeWidgetStyle = BreezeWidgetStyle.VINYL_SLEEVE,
    val themeMode: BreezeWidgetThemeMode = BreezeWidgetThemeMode.FOLLOW_APP,
    val dynamicCoverColor: Boolean = true,
    val backgroundAlpha: Float = 0.94f,
    val showLyric: Boolean = true,
    val showQualityBadge: Boolean = true,
    val showProgressBar: Boolean = false
) {
    val sanitizedBackgroundAlpha: Float
        get() = backgroundAlpha.coerceIn(MIN_BG_ALPHA, MAX_BG_ALPHA)

    companion object {
        const val MIN_BG_ALPHA = 0.35f
        const val MAX_BG_ALPHA = 1.0f
    }
}

/**
 * 桌面小组件渲染所需的实时播放快照
 */
@Immutable
data class BreezeWidgetPlaybackSnapshot(
    val songId: String = "",
    val title: String = DEFAULT_IDLE_TITLE,
    val artist: String = DEFAULT_IDLE_SUBTITLE,
    val album: String = "",
    val coverUrl: String = "",
    val nextCoverUrl1: String = "",
    val nextCoverUrl2: String = "",
    val qualityBadge: String = "",
    val isPlaying: Boolean = false,
    val isFavorite: Boolean = false,
    val playMode: PlayMode = PlayMode.REPEAT_ALL,
    val prevLyric: String = "",
    val currentLyric: String = "",
    val nextLyric: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isLocalSong: Boolean = false,
    val localUri: String = ""
) {
    val hasActiveSong: Boolean
        get() = songId.isNotBlank() ||
            (title.isNotBlank() && title != DEFAULT_IDLE_TITLE)

    val progressFraction: Float
        get() = if (durationMs > 0L) {
            (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

    companion object {
        const val DEFAULT_IDLE_TITLE = "微风音乐"
        const val DEFAULT_IDLE_SUBTITLE = "耳畔微风起 · 轻点开启无损听歌"
        const val DEFAULT_IDLE_LYRIC = "轻触封面进入全屏沉浸播放"

        fun fromSong(
            song: Song?,
            nextSong1: Song? = null,
            nextSong2: Song? = null,
            isPlaying: Boolean = false,
            isFavorite: Boolean = false,
            playMode: PlayMode = PlayMode.REPEAT_ALL,
            prevLyric: String = "",
            currentLyric: String = "",
            nextLyric: String = "",
            positionMs: Long = 0L,
            durationMs: Long = song?.durationMs ?: 0L
        ): BreezeWidgetPlaybackSnapshot {
            if (song == null) {
                return BreezeWidgetPlaybackSnapshot(
                    isPlaying = false,
                    playMode = playMode
                )
            }
            val badge = resolveSongQualityBadge(song)
            return BreezeWidgetPlaybackSnapshot(
                songId = song.id,
                title = song.title.ifBlank { DEFAULT_IDLE_TITLE },
                artist = song.artist.ifBlank { "未知歌手" },
                album = song.album,
                coverUrl = song.coverUrl,
                nextCoverUrl1 = nextSong1?.coverUrl.orEmpty(),
                nextCoverUrl2 = nextSong2?.coverUrl.orEmpty(),
                qualityBadge = badge,
                isPlaying = isPlaying,
                isFavorite = isFavorite,
                playMode = playMode,
                prevLyric = prevLyric,
                currentLyric = currentLyric,
                nextLyric = nextLyric,
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = durationMs.coerceAtLeast(0L),
                isLocalSong = song.isLocalSong,
                localUri = song.localUri
            )
        }

        fun resolveSongQualityBadge(song: Song): String = when {
            song.isLocalSong -> song.localQualityBadgeLabel
            song.isHiRes || song.actualPlayQuality?.shortBadge == "Hi-Res" -> "Hi-Res"
            song.isLossless || song.actualPlayQuality?.shortBadge == "SQ" -> "SQ"
            song.quality == "320" || song.actualPlayQuality?.shortBadge == "320K" -> "HQ"
            else -> ""
        }
    }
}

/**
 * 经 WCAG 对比度与 CIE L* 色阶对齐后的桌面小组件完整渲染色盘
 */
@Immutable
data class BreezeWidgetPalette(
    val isDarkSurface: Boolean,
    val cardBase: Color,
    val cardGradientEnd: Color,
    val glowPrimary: Color,
    val glowSecondary: Color,
    val glowTertiary: Color,
    val hairlineHighlight: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val lyricActiveText: Color,
    val lyricDimText: Color,
    val accentPrimary: Color,
    val accentSecondary: Color,
    val playButtonStart: Color,
    val playButtonEnd: Color,
    val playButtonIcon: Color,
    val controlIconTint: Color,
    val controlSecondaryTint: Color,
    val controlButtonBg: Color,
    val badgeBg: Color,
    val badgeText: Color,
    val favoriteActive: Color,
    val progressTrack: Color,
    val progressActiveStart: Color,
    val progressActiveEnd: Color
) {
    val cardBaseArgb: Int get() = cardBase.toArgb()
    val primaryTextArgb: Int get() = primaryText.toArgb()
    val secondaryTextArgb: Int get() = secondaryText.toArgb()
    val lyricActiveTextArgb: Int get() = lyricActiveText.toArgb()
    val lyricDimTextArgb: Int get() = lyricDimText.toArgb()
    val badgeTextArgb: Int get() = badgeText.toArgb()
}

/**
 * 结合当前主题、风格与 24-bin 封面取色生成全套 WCAG AA 可读色盘。
 * 纯函数实现，零 Android UI 依赖，可供渲染引擎、设置预览与 JVM 单元测试共用。
 */
fun resolveBreezeWidgetPalette(
    config: BreezeWidgetConfig,
    isAppDark: Boolean,
    coverSeedColor: Color? = null,
    coverSecondaryColor: Color? = null,
    coverTertiaryColor: Color? = null,
    isSystemDark: Boolean = isAppDark
): BreezeWidgetPalette {
    val resolvedThemeDark = when (config.themeMode) {
        BreezeWidgetThemeMode.FOLLOW_APP -> isAppDark
        BreezeWidgetThemeMode.FOLLOW_SYSTEM -> isSystemDark
        BreezeWidgetThemeMode.DARK_ABYSS -> true
        BreezeWidgetThemeMode.LIGHT_WATERCOLOR -> false
    }
    // 「流光封面」风格在深邃封面柔光舞台下恒保证深色前景高对比（同时允许浅色主题下采用清透高明度柔雾底）
    val isDarkSurface = when (config.style) {
        BreezeWidgetStyle.AURORA_COVER -> resolvedThemeDark || config.themeMode != BreezeWidgetThemeMode.LIGHT_WATERCOLOR
        else -> resolvedThemeDark
    }

    val useCoverSeed = config.dynamicCoverColor && coverSeedColor != null
    val effectiveSeed = if (useCoverSeed) {
        coverSeedColor!!
    } else if (config.style == BreezeWidgetStyle.WATERCOLOR_STACK) {
        ConceptCoralAccent
    } else {
        ConceptPrimary
    }
    val effectiveSecondary = if (useCoverSeed && coverSecondaryColor != null) {
        coverSecondaryColor
    } else if (config.style == BreezeWidgetStyle.WATERCOLOR_STACK) {
        ConceptVioletAccent
    } else {
        ConceptVioletAccent
    }
    val effectiveTertiary = if (useCoverSeed && coverTertiaryColor != null) {
        coverTertiaryColor
    } else {
        ConceptCyanAccent
    }

    val baseSurface = if (isDarkSurface) Color(0xFF121724) else Color(0xFFFAFBFD)
    val roles = effectiveSeed.toCoverColorRoles(isDark = isDarkSurface, baseSurface = baseSurface)
    val secondaryPalette = effectiveSecondary.toTonalPalette()

    return if (isDarkSurface) {
        val cardBase = when (config.style) {
            BreezeWidgetStyle.AURORA_COVER -> Color(0xFF0E1320)
            BreezeWidgetStyle.WATERCOLOR_STACK -> lerp(Color(0xFF151929), roles.palette.tone(18), if (useCoverSeed) 0.34f else 0.18f)
            BreezeWidgetStyle.VINYL_SLEEVE -> lerp(Color(0xFF131826), roles.palette.tone(16), if (useCoverSeed) 0.24f else 0.08f)
        }
        val cardEnd = when (config.style) {
            BreezeWidgetStyle.AURORA_COVER -> Color(0xFF151D2F)
            BreezeWidgetStyle.WATERCOLOR_STACK -> lerp(Color(0xFF1B2136), secondaryPalette.tone(16), if (useCoverSeed) 0.28f else 0.14f)
            BreezeWidgetStyle.VINYL_SLEEVE -> lerp(Color(0xFF1A2234), secondaryPalette.tone(14), if (useCoverSeed) 0.20f else 0.10f)
        }
        // 深色丝绒柔光主播放钮：动态封面取柔亮丝绸色配同色相深墨图标（Material 3 Expressive 质感）；
        // 默认态采用微风标志性柔靛蓝/暖珊瑚丝绒渐变配纯白图标
        val playStart = when {
            useCoverSeed -> roles.palette.tone(76)
            config.style == BreezeWidgetStyle.WATERCOLOR_STACK -> Color(0xFFFF7B6B)
            else -> Color(0xFF5A8BFF)
        }
        val playEnd = when {
            useCoverSeed -> lerp(roles.palette.tone(66), secondaryPalette.tone(72), 0.34f)
            config.style == BreezeWidgetStyle.WATERCOLOR_STACK -> Color(0xFFEB5750)
            else -> Color(0xFF3E6BE8)
        }
        val playIcon = if (useCoverSeed) roles.palette.tone(14) else Color.White
        val lyricHighlight = when {
            useCoverSeed -> roles.stageLyricPrimary
            config.style == BreezeWidgetStyle.WATERCOLOR_STACK -> Color(0xFFFFB4A8)
            else -> Color(0xFF9AC5FF)
        }
        val accentMain = when {
            useCoverSeed -> roles.primary
            config.style == BreezeWidgetStyle.WATERCOLOR_STACK -> Color(0xFFFF9688)
            else -> Color(0xFF7FB3FF)
        }
        val accentAlt = when {
            useCoverSeed -> secondaryPalette.tone(78)
            config.style == BreezeWidgetStyle.WATERCOLOR_STACK -> Color(0xFFC4B5FD)
            else -> Color(0xFF8BE2D9)
        }
        val badgeTextColor = if (useCoverSeed) roles.palette.tone90 else Color(0xFFB5D6FF)

        BreezeWidgetPalette(
            isDarkSurface = true,
            cardBase = cardBase,
            cardGradientEnd = cardEnd,
            glowPrimary = if (useCoverSeed) roles.palette.tone50 else if (config.style == BreezeWidgetStyle.WATERCOLOR_STACK) Color(0xFF7B3E4B) else Color(0xFF2B4D8C),
            glowSecondary = if (useCoverSeed) secondaryPalette.tone40 else Color(0xFF342E6E),
            glowTertiary = if (useCoverSeed) effectiveTertiary else Color(0xFF164A62),
            hairlineHighlight = Color.White.copy(alpha = 0.09f),
            primaryText = Color(0xFFF5F8FF),
            secondaryText = Color(0xFFB6C3D8),
            lyricActiveText = lyricHighlight,
            lyricDimText = Color(0xFF98A7BF).copy(alpha = 0.72f),
            accentPrimary = accentMain,
            accentSecondary = accentAlt,
            playButtonStart = playStart,
            playButtonEnd = playEnd,
            playButtonIcon = playIcon,
            controlIconTint = Color(0xFFF4F7FE),
            controlSecondaryTint = Color(0xFFD2DDF0),
            controlButtonBg = Color.White.copy(alpha = 0.12f),
            badgeBg = (if (useCoverSeed) roles.palette.tone30 else Color(0xFF21375E)).copy(alpha = 0.62f),
            badgeText = badgeTextColor,
            favoriteActive = Color(0xFFFF5E84),
            progressTrack = Color.White.copy(alpha = 0.14f),
            progressActiveStart = accentMain,
            progressActiveEnd = accentAlt
        )
    } else {
        val cardBase = when (config.style) {
            BreezeWidgetStyle.WATERCOLOR_STACK -> lerp(Color(0xFFFFFFFF), roles.palette.tone95, if (useCoverSeed) 0.52f else 0.44f)
            BreezeWidgetStyle.AURORA_COVER -> lerp(Color(0xFFF8FBFF), roles.palette.tone95, 0.45f)
            BreezeWidgetStyle.VINYL_SLEEVE -> lerp(Color(0xFFFCFDFF), roles.palette.tone95, if (useCoverSeed) 0.30f else 0.12f)
        }
        val cardEnd = when (config.style) {
            BreezeWidgetStyle.WATERCOLOR_STACK -> lerp(Color(0xFFF7F9FF), secondaryPalette.tone95, if (useCoverSeed) 0.42f else 0.30f)
            BreezeWidgetStyle.AURORA_COVER -> lerp(Color(0xFFF0F6FF), secondaryPalette.tone95, 0.36f)
            BreezeWidgetStyle.VINYL_SLEEVE -> lerp(Color(0xFFF2F6FE), secondaryPalette.tone95, if (useCoverSeed) 0.24f else 0.14f)
        }
        val playStart = when {
            useCoverSeed -> roles.palette.tone(46)
            config.style == BreezeWidgetStyle.WATERCOLOR_STACK -> Color(0xFFFF725E)
            else -> Color(0xFF3E7BFF)
        }
        val playEnd = when {
            useCoverSeed -> lerp(roles.palette.tone(40), secondaryPalette.tone(46), 0.32f)
            config.style == BreezeWidgetStyle.WATERCOLOR_STACK -> Color(0xFFEB5447)
            else -> Color(0xFF5D6BFF)
        }
        val accentMain = when {
            useCoverSeed -> roles.primary
            config.style == BreezeWidgetStyle.WATERCOLOR_STACK -> Color(0xFFD94A3D)
            else -> ConceptPrimaryLight
        }
        val accentAlt = when {
            useCoverSeed -> secondaryPalette.tone40
            config.style == BreezeWidgetStyle.WATERCOLOR_STACK -> ConceptVioletDark
            else -> Color(0xFF4F5EE8)
        }
        val badgeBgColor = roles.primaryContainer.copy(alpha = 0.86f).compositeOver(cardBase)

        BreezeWidgetPalette(
            isDarkSurface = false,
            cardBase = cardBase,
            cardGradientEnd = cardEnd,
            glowPrimary = if (useCoverSeed) roles.palette.tone80 else if (config.style == BreezeWidgetStyle.WATERCOLOR_STACK) WatercolorPeachAccent else WatercolorBlueWash,
            glowSecondary = if (useCoverSeed) secondaryPalette.tone80 else WatercolorLavenderAccent,
            glowTertiary = if (config.style == BreezeWidgetStyle.WATERCOLOR_STACK) Color(0xFFFFD8C8) else WatercolorCyanWash,
            hairlineHighlight = Color.White.copy(alpha = 0.90f),
            primaryText = TextPrimaryLight,
            secondaryText = Color(0xFF576A86),
            lyricActiveText = accentMain,
            lyricDimText = Color(0xFF667A96).copy(alpha = 0.68f),
            accentPrimary = accentMain,
            accentSecondary = accentAlt,
            playButtonStart = playStart,
            playButtonEnd = playEnd,
            playButtonIcon = Color.White,
            controlIconTint = Color(0xFF17263D),
            controlSecondaryTint = Color(0xFF4F6482),
            controlButtonBg = if (useCoverSeed) roles.palette.tone90.copy(alpha = 0.85f) else Color(0xFFFFFFFF),
            badgeBg = badgeBgColor,
            badgeText = if (useCoverSeed) roles.onPrimaryContainer else Color(0xFF12468A),
            favoriteActive = Color(0xFFFF4B75),
            progressTrack = Color(0xFF1A365D).copy(alpha = 0.11f),
            progressActiveStart = playStart,
            progressActiveEnd = playEnd
        )
    }
}

/**
 * 音质徽标强调色解析（Hi-Res 鎏金、SQ/FLAC 主题蓝）
 */
fun resolveQualityBadgeColorPair(
    badgeText: String,
    palette: BreezeWidgetPalette
): Pair<Color, Color> {
    val upper = badgeText.uppercase()
    return if (upper.contains("HI-RES") || upper.contains("DSD")) {
        if (palette.isDarkSurface) {
            Color(0x38E5A93B) to VipGold
        } else {
            Color(0xFFFFF3D6) to Color(0xFF9E6E17)
        }
    } else {
        palette.badgeBg to palette.badgeText
    }
}

/**
 * 桌面小组件全局配置持久化仓储
 */
object BreezeWidgetPrefs {
    private const val PREFS_NAME = "breeze_widget_config_v2"
    private const val KEY_STYLE = "widget_style"
    private const val KEY_THEME_MODE = "widget_theme_mode"
    private const val KEY_DYNAMIC_COVER = "widget_dynamic_cover"
    private const val KEY_BG_ALPHA = "widget_bg_alpha"
    private const val KEY_SHOW_LYRIC = "widget_show_lyric"
    private const val KEY_SHOW_QUALITY = "widget_show_quality"
    private const val KEY_SHOW_PROGRESS = "widget_show_progress"

    @Volatile
    private var prefs: SharedPreferences? = null

    private val _config = MutableStateFlow(BreezeWidgetConfig())
    val config: StateFlow<BreezeWidgetConfig> = _config.asStateFlow()

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            _config.value = BreezeWidgetConfig(
                style = BreezeWidgetStyle.fromPersistedName(sp.getString(KEY_STYLE, null)),
                themeMode = BreezeWidgetThemeMode.fromPersistedName(sp.getString(KEY_THEME_MODE, null)),
                dynamicCoverColor = sp.getBoolean(KEY_DYNAMIC_COVER, true),
                backgroundAlpha = sp.getFloat(KEY_BG_ALPHA, 0.94f)
                    .coerceIn(BreezeWidgetConfig.MIN_BG_ALPHA, BreezeWidgetConfig.MAX_BG_ALPHA),
                showLyric = sp.getBoolean(KEY_SHOW_LYRIC, true),
                showQualityBadge = sp.getBoolean(KEY_SHOW_QUALITY, true),
                showProgressBar = false
            )
        }
    }

    fun update(context: Context, transform: (BreezeWidgetConfig) -> BreezeWidgetConfig): BreezeWidgetConfig {
        init(context)
        val rawNext = transform(_config.value)
        val sanitized = rawNext.copy(
            backgroundAlpha = rawNext.backgroundAlpha.coerceIn(
                BreezeWidgetConfig.MIN_BG_ALPHA,
                BreezeWidgetConfig.MAX_BG_ALPHA
            )
        )
        _config.value = sanitized
        runCatching {
            prefs?.edit()
                ?.putString(KEY_STYLE, sanitized.style.name)
                ?.putString(KEY_THEME_MODE, sanitized.themeMode.name)
                ?.putBoolean(KEY_DYNAMIC_COVER, sanitized.dynamicCoverColor)
                ?.putFloat(KEY_BG_ALPHA, sanitized.backgroundAlpha)
                ?.putBoolean(KEY_SHOW_LYRIC, sanitized.showLyric)
                ?.putBoolean(KEY_SHOW_QUALITY, sanitized.showQualityBadge)
                ?.putBoolean(KEY_SHOW_PROGRESS, sanitized.showProgressBar)
                ?.apply()
        }
        return sanitized
    }
}
