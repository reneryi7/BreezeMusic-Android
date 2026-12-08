package com.concept.music.widget

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import com.concept.music.data.model.Song
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptPrimaryLight
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.ConceptVioletDark
import com.concept.music.ui.theme.TextPrimaryLight
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.WatercolorBlueWash
import com.concept.music.ui.theme.WatercolorCyanWash
import com.concept.music.ui.theme.WatercolorLavenderAccent
import com.concept.music.ui.theme.WatercolorPeachAccent
import com.concept.music.ui.theme.toCoverColorRoles
import com.concept.music.ui.theme.toTonalPalette
import com.concept.music.ui.viewmodel.PlayMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 微风音乐桌面小组件两大差异化重做视觉风格（Wave 5）：
 * - [LIQUID_EDITORIAL]（方向 A · 默认）：全出血海报 + 流体柔雾玻璃 + 4×4 纯音乐自动居中大封面；
 * - [WATERCOLOR_GALLERY]（方向 C）：宣纸水彩云团 + 真实倾角明信片叠卡 + 4×4 大字引号诗意歌词。
 *
 * 旧版本持久化枚举向后兼容映射：
 * - `VINYL_SLEEVE` / `AURORA_COVER` → [LIQUID_EDITORIAL]
 * - `WATERCOLOR_STACK` → [WATERCOLOR_GALLERY]
 */
enum class BreezeWidgetStyle(
    val label: String,
    val shortLabel: String,
    val subtitle: String
) {
    LIQUID_EDITORIAL(
        label = "液态杂志",
        shortLabel = "液态杂志",
        subtitle = "全出血海报 · 流体柔雾玻璃 · 4×4 纯音乐自动居中大封面"
    ),
    WATERCOLOR_GALLERY(
        label = "轻盈水彩画廊",
        shortLabel = "水彩画廊",
        subtitle = "宣纸水彩云团 · 倾角明信片叠卡 · 4×4 诗意大字引号歌词"
    );

    companion object {
        fun fromPersistedName(raw: String?): BreezeWidgetStyle {
            return when (raw?.trim()?.uppercase()) {
                "WATERCOLOR_GALLERY", "WATERCOLOR_STACK" -> WATERCOLOR_GALLERY
                "LIQUID_EDITORIAL", "AURORA_COVER", "VINYL_SLEEVE" -> LIQUID_EDITORIAL
                else -> LIQUID_EDITORIAL
            }
        }
    }
}

/**
 * 小组件工坊一键精选预设
 */
@Immutable
data class BreezeWidgetPreset(
    val id: String,
    val label: String,
    val tagline: String,
    val config: BreezeWidgetConfig
)

val BREEZE_WIDGET_PRESETS: List<BreezeWidgetPreset> = listOf(
    BreezeWidgetPreset(
        id = "frost_editorial",
        label = "冰雾杂志",
        tagline = "跟随系统 · 动态取色",
        config = BreezeWidgetConfig(
            style = BreezeWidgetStyle.LIQUID_EDITORIAL,
            themeMode = BreezeWidgetThemeMode.FOLLOW_SYSTEM,
            dynamicCoverColor = true,
            backgroundAlpha = 0.94f,
            showLyric = true,
            showQualityBadge = true
        )
    ),
    BreezeWidgetPreset(
        id = "midnight_poster",
        label = "暗夜海报",
        tagline = "深邃丝绒 · 高对比",
        config = BreezeWidgetConfig(
            style = BreezeWidgetStyle.LIQUID_EDITORIAL,
            themeMode = BreezeWidgetThemeMode.DARK_ABYSS,
            dynamicCoverColor = true,
            backgroundAlpha = 0.96f,
            showLyric = true,
            showQualityBadge = true
        )
    ),
    BreezeWidgetPreset(
        id = "paper_gallery",
        label = "宣纸水彩",
        tagline = "浅色桌搭 · 明信片",
        config = BreezeWidgetConfig(
            style = BreezeWidgetStyle.WATERCOLOR_GALLERY,
            themeMode = BreezeWidgetThemeMode.LIGHT_WATERCOLOR,
            dynamicCoverColor = true,
            backgroundAlpha = 0.96f,
            showLyric = true,
            showQualityBadge = true
        )
    ),
    BreezeWidgetPreset(
        id = "mist_translucent",
        label = "清透浮雾",
        tagline = "轻盈透壁纸 · 极简",
        config = BreezeWidgetConfig(
            style = BreezeWidgetStyle.LIQUID_EDITORIAL,
            themeMode = BreezeWidgetThemeMode.FOLLOW_APP,
            dynamicCoverColor = true,
            backgroundAlpha = 0.72f,
            showLyric = true,
            showQualityBadge = false
        )
    ),
    BreezeWidgetPreset(
        id = "sunset_postcard",
        label = "晚霞诗笺",
        tagline = "暖调水彩 · 暗夜墨韵",
        config = BreezeWidgetConfig(
            style = BreezeWidgetStyle.WATERCOLOR_GALLERY,
            themeMode = BreezeWidgetThemeMode.DARK_ABYSS,
            dynamicCoverColor = false,
            backgroundAlpha = 0.92f,
            showLyric = true,
            showQualityBadge = false
        )
    )
)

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
    LIGHT_WATERCOLOR("清透浅雾", "洁净宣纸/冰雾悬浮卡配柔和水彩微晕");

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
        label = "杂志宽卡",
        gridSpec = "4×2",
        subtitle = "大方封 / 倾角叠卡 · 实时歌词 · 矢量控台",
        previewAspectRatio = 2.08f
    ),
    CAPSULE_4X1(
        label = "轻盈胶囊",
        gridSpec = "4×1",
        subtitle = "窄屏自适应护标题 · 轻盈无框控台",
        previewAspectRatio = 4.35f
    ),
    SQUARE_2X2(
        label = "海报方卡",
        gridSpec = "2×2",
        subtitle = "液态杂志全出血海报 / 水彩明信片方卡",
        previewAspectRatio = 1.0f
    ),
    STAGE_4X4(
        label = "全景歌词台",
        gridSpec = "4×4",
        subtitle = "双语滚词 / 诗意引号 · 纯音乐自动居中大封面",
        previewAspectRatio = 0.98f
    )
}

/**
 * 离屏背景渲染画布尺寸与圆角规格（按桌面网格实际宽高比动态适配）
 */
@Immutable
data class BreezeWidgetCanvasSpec(
    val widthPx: Int,
    val heightPx: Int,
    val cornerRadiusPx: Float,
    val cornerRadiusDp: Float
)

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

fun formatWidgetDuration(durationMs: Long): String {
    val totalSeconds = (durationMs.coerceAtLeast(0L) / 1000L).toInt()
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%02d:%02d".format(minutes, seconds)
}

/**
 * 桌面小组件外观与显示配置（支持全局默认 + per-widgetId 独立配置）
 */
@Immutable
data class BreezeWidgetConfig(
    val style: BreezeWidgetStyle = BreezeWidgetStyle.LIQUID_EDITORIAL,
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
 * 桌面小组件渲染所需的实时播放快照（Wave 5 新增独立 `lyricTranslation` 字段，彻底修复译文仅末句显示问题）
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
    val lyricTranslation: String = "",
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
            lyricTranslation: String = "",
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
                lyricTranslation = lyricTranslation,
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
 * 经 WCAG AA 对比度与 CIE L* 色阶对齐后的桌面小组件完整渲染色盘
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
    val primaryTextArgb: Int get() = primaryText.toArgb()
    val secondaryTextArgb: Int get() = secondaryText.toArgb()
    val lyricActiveTextArgb: Int get() = lyricActiveText.toArgb()
    val lyricDimTextArgb: Int get() = lyricDimText.toArgb()
}

/**
 * 结合当前主题、风格与 24-bin 封面取色生成全套 WCAG AA 可读色盘。
 * 已修复旧版 `AURORA_COVER` 浅色模式下被强锁 `isDarkSurface = true` 的存量 Bug，以及重复 `else if` 死分支。
 */
fun resolveBreezeWidgetPalette(
    config: BreezeWidgetConfig,
    isAppDark: Boolean,
    coverSeedColor: Color? = null,
    coverSecondaryColor: Color? = null,
    coverTertiaryColor: Color? = null,
    isSystemDark: Boolean = isAppDark
): BreezeWidgetPalette {
    val isDarkSurface = when (config.themeMode) {
        BreezeWidgetThemeMode.FOLLOW_APP -> isAppDark
        BreezeWidgetThemeMode.FOLLOW_SYSTEM -> isSystemDark
        BreezeWidgetThemeMode.DARK_ABYSS -> true
        BreezeWidgetThemeMode.LIGHT_WATERCOLOR -> false
    }

    val isWatercolor = config.style == BreezeWidgetStyle.WATERCOLOR_GALLERY
    val useCoverSeed = config.dynamicCoverColor && coverSeedColor != null
    val effectiveSeed = when {
        useCoverSeed -> coverSeedColor!!
        isWatercolor -> ConceptCoralAccent
        else -> ConceptPrimary
    }
    val effectiveSecondary = when {
        useCoverSeed && coverSecondaryColor != null -> coverSecondaryColor
        isWatercolor -> WatercolorPeachAccent
        else -> ConceptVioletAccent
    }
    val effectiveTertiary = when {
        useCoverSeed && coverTertiaryColor != null -> coverTertiaryColor
        isWatercolor -> ConceptVioletAccent
        else -> ConceptCyanAccent
    }

    val baseSurface = if (isDarkSurface) Color(0xFF101624) else Color(0xFFFAFBFD)
    val roles = effectiveSeed.toCoverColorRoles(isDark = isDarkSurface, baseSurface = baseSurface)
    val secondaryPalette = effectiveSecondary.toTonalPalette()

    return if (isDarkSurface) {
        val cardBase = if (isWatercolor) {
            lerp(Color(0xFF141827), roles.palette.tone(18), if (useCoverSeed) 0.36f else 0.18f)
        } else {
            lerp(Color(0xFF0E1422), roles.palette.tone(18), if (useCoverSeed) 0.32f else 0.12f)
        }
        val cardEnd = if (isWatercolor) {
            lerp(Color(0xFF1B2034), secondaryPalette.tone(16), if (useCoverSeed) 0.30f else 0.14f)
        } else {
            lerp(Color(0xFF161F33), secondaryPalette.tone(16), if (useCoverSeed) 0.26f else 0.12f)
        }
        val playStart = when {
            useCoverSeed -> roles.palette.tone(80)
            isWatercolor -> Color(0xFFFF8676)
            else -> Color(0xFFF3F7FF)
        }
        val playEnd = when {
            useCoverSeed -> lerp(roles.palette.tone(72), secondaryPalette.tone(76), 0.30f)
            isWatercolor -> Color(0xFFEC5C52)
            else -> Color(0xFFDAE6FA)
        }
        val playIcon = when {
            useCoverSeed -> roles.palette.tone(12)
            isWatercolor -> Color.White
            else -> Color(0xFF101829)
        }
        val lyricHighlight = when {
            useCoverSeed -> roles.stageLyricPrimary
            isWatercolor -> Color(0xFFFFC1B6)
            else -> Color(0xFFEAF2FF)
        }
        val accentMain = when {
            useCoverSeed -> roles.primary
            isWatercolor -> Color(0xFFFF9688)
            else -> Color(0xFF8AB9FF)
        }
        val accentAlt = when {
            useCoverSeed -> secondaryPalette.tone(78)
            isWatercolor -> Color(0xFFCBBBFD)
            else -> Color(0xFF8BE2D9)
        }
        val badgeTextColor = if (useCoverSeed) roles.palette.tone90 else Color(0xFFC8E0FF)

        BreezeWidgetPalette(
            isDarkSurface = true,
            cardBase = cardBase,
            cardGradientEnd = cardEnd,
            glowPrimary = if (useCoverSeed) roles.palette.tone50 else if (isWatercolor) Color(0xFF7B3E4B) else Color(0xFF2F559A),
            glowSecondary = if (useCoverSeed) secondaryPalette.tone40 else Color(0xFF3A3278),
            glowTertiary = if (useCoverSeed) effectiveTertiary else Color(0xFF1A546E),
            hairlineHighlight = Color.White.copy(alpha = 0.14f),
            primaryText = Color(0xFFF7FAFF),
            secondaryText = Color(0xFFC0CCE0),
            lyricActiveText = lyricHighlight,
            lyricDimText = Color(0xFFA0AEC6).copy(alpha = 0.78f),
            accentPrimary = accentMain,
            accentSecondary = accentAlt,
            playButtonStart = playStart,
            playButtonEnd = playEnd,
            playButtonIcon = playIcon,
            controlIconTint = Color(0xFFF5F8FF),
            controlSecondaryTint = Color(0xFFD5E0F2),
            controlButtonBg = Color.White.copy(alpha = 0.14f),
            badgeBg = (if (useCoverSeed) roles.palette.tone30 else Color(0xFF21375E)).copy(alpha = 0.56f),
            badgeText = badgeTextColor,
            favoriteActive = Color(0xFFFF5E84),
            progressTrack = Color.White.copy(alpha = 0.14f),
            progressActiveStart = accentMain,
            progressActiveEnd = accentAlt
        )
    } else {
        // 浅色模式：LIQUID_EDITORIAL 清透冰雾；WATERCOLOR_GALLERY 温润宣纸柔雾
        val cardBase = if (isWatercolor) {
            lerp(Color(0xFFFFFDFA), roles.palette.tone95, if (useCoverSeed) 0.46f else 0.36f)
        } else {
            lerp(Color(0xFFF8FBFF), roles.palette.tone95, if (useCoverSeed) 0.40f else 0.18f)
        }
        val cardEnd = if (isWatercolor) {
            lerp(Color(0xFFF9F6F2), secondaryPalette.tone95, if (useCoverSeed) 0.38f else 0.28f)
        } else {
            lerp(Color(0xFFEEF4FC), secondaryPalette.tone95, if (useCoverSeed) 0.34f else 0.20f)
        }
        val playStart = when {
            useCoverSeed -> roles.palette.tone(42)
            isWatercolor -> Color(0xFFE86352)
            else -> Color(0xFF1C2B45)
        }
        val playEnd = when {
            useCoverSeed -> lerp(roles.palette.tone(36), secondaryPalette.tone(42), 0.30f)
            isWatercolor -> Color(0xFFD64B3E)
            else -> Color(0xFF2B4168)
        }
        val accentMain = when {
            useCoverSeed -> roles.primary
            isWatercolor -> Color(0xFFC94135)
            else -> ConceptPrimaryLight
        }
        val accentAlt = when {
            useCoverSeed -> secondaryPalette.tone40
            isWatercolor -> ConceptVioletDark
            else -> Color(0xFF4F5EE8)
        }
        val badgeBgColor = roles.primaryContainer.copy(alpha = 0.86f).compositeOver(cardBase)

        BreezeWidgetPalette(
            isDarkSurface = false,
            cardBase = cardBase,
            cardGradientEnd = cardEnd,
            glowPrimary = if (useCoverSeed) roles.palette.tone80 else if (isWatercolor) WatercolorPeachAccent else WatercolorBlueWash,
            glowSecondary = if (useCoverSeed) secondaryPalette.tone80 else WatercolorLavenderAccent,
            glowTertiary = if (isWatercolor) Color(0xFFFFE1D2) else WatercolorCyanWash,
            hairlineHighlight = Color.White.copy(alpha = 0.94f),
            primaryText = TextPrimaryLight,
            secondaryText = Color(0xFF4E607A),
            lyricActiveText = accentMain,
            lyricDimText = Color(0xFF5D708C).copy(alpha = 0.72f),
            accentPrimary = accentMain,
            accentSecondary = accentAlt,
            playButtonStart = playStart,
            playButtonEnd = playEnd,
            playButtonIcon = Color.White,
            controlIconTint = Color(0xFF17263D),
            controlSecondaryTint = Color(0xFF4B607D),
            controlButtonBg = if (useCoverSeed) roles.palette.tone90.copy(alpha = 0.88f) else Color(0xFFFFFFFF),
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
 * 音质徽标强调色解析（修复深色下浑浊土褐底，改清透鎏金质感）
 */
fun resolveQualityBadgeColorPair(
    badgeText: String,
    palette: BreezeWidgetPalette
): Pair<Color, Color> {
    val upper = badgeText.uppercase()
    return if (upper.contains("HI-RES") || upper.contains("DSD")) {
        if (palette.isDarkSurface) {
            Color(0x28F6C867) to Color(0xFFF6CE72)
        } else {
            Color(0xFFFFF4DA) to Color(0xFF946511)
        }
    } else {
        palette.badgeBg to palette.badgeText
    }
}

/**
 * 桌面小组件全局 + 单卡 (`per-widgetId`) 配置持久化仓储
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
    private const val PREFIX_WIDGET = "widget_config_by_id_"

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
            _config.value = readConfig(sp, prefix = "")
        }
    }

    private fun readConfig(sp: SharedPreferences, prefix: String, fallback: BreezeWidgetConfig = BreezeWidgetConfig()): BreezeWidgetConfig {
        return BreezeWidgetConfig(
            style = BreezeWidgetStyle.fromPersistedName(sp.getString("$prefix$KEY_STYLE", fallback.style.name)),
            themeMode = BreezeWidgetThemeMode.fromPersistedName(sp.getString("$prefix$KEY_THEME_MODE", fallback.themeMode.name)),
            dynamicCoverColor = sp.getBoolean("$prefix$KEY_DYNAMIC_COVER", fallback.dynamicCoverColor),
            backgroundAlpha = sp.getFloat("$prefix$KEY_BG_ALPHA", fallback.sanitizedBackgroundAlpha)
                .coerceIn(BreezeWidgetConfig.MIN_BG_ALPHA, BreezeWidgetConfig.MAX_BG_ALPHA),
            showLyric = sp.getBoolean("$prefix$KEY_SHOW_LYRIC", fallback.showLyric),
            showQualityBadge = sp.getBoolean("$prefix$KEY_SHOW_QUALITY", fallback.showQualityBadge),
            showProgressBar = false
        )
    }

    private fun writeConfig(editor: SharedPreferences.Editor, prefix: String, cfg: BreezeWidgetConfig) {
        editor
            .putString("$prefix$KEY_STYLE", cfg.style.name)
            .putString("$prefix$KEY_THEME_MODE", cfg.themeMode.name)
            .putBoolean("$prefix$KEY_DYNAMIC_COVER", cfg.dynamicCoverColor)
            .putFloat("$prefix$KEY_BG_ALPHA", cfg.sanitizedBackgroundAlpha)
            .putBoolean("$prefix$KEY_SHOW_LYRIC", cfg.showLyric)
            .putBoolean("$prefix$KEY_SHOW_QUALITY", cfg.showQualityBadge)
            .putBoolean("$prefix$KEY_SHOW_PROGRESS", false)
    }

    fun hasCustomConfig(context: Context, appWidgetId: Int): Boolean {
        if (appWidgetId <= 0) return false
        init(context)
        return prefs?.contains("${PREFIX_WIDGET}${appWidgetId}_$KEY_STYLE") == true
    }

    /** 读取指定 appWidgetId 的独立配置；若未单独定制则返回全局默认配置 */
    fun configForWidget(context: Context, appWidgetId: Int): BreezeWidgetConfig {
        init(context)
        val global = _config.value
        if (appWidgetId <= 0) return global
        val sp = prefs ?: return global
        val prefix = "${PREFIX_WIDGET}${appWidgetId}_"
        if (!sp.contains("$prefix$KEY_STYLE")) return global
        return readConfig(sp, prefix = prefix, fallback = global)
    }

    /** 更新全局默认配置（保持 `(context, transform)` 位置调用 100% 兼容） */
    fun update(
        context: Context,
        transform: (BreezeWidgetConfig) -> BreezeWidgetConfig
    ): BreezeWidgetConfig = updateGlobal(context, clearPerWidgetOverrides = false, transform = transform)

    /** 更新全局默认配置（可选同时清除各单卡覆盖以统一生效） */
    fun updateGlobal(
        context: Context,
        clearPerWidgetOverrides: Boolean = false,
        transform: (BreezeWidgetConfig) -> BreezeWidgetConfig
    ): BreezeWidgetConfig {
        init(context)
        val rawNext = transform(_config.value)
        val sanitized = rawNext.copy(
            backgroundAlpha = rawNext.backgroundAlpha.coerceIn(
                BreezeWidgetConfig.MIN_BG_ALPHA,
                BreezeWidgetConfig.MAX_BG_ALPHA
            ),
            showProgressBar = false
        )
        _config.value = sanitized
        runCatching {
            val sp = prefs ?: return@runCatching
            val editor = sp.edit()
            writeConfig(editor, "", sanitized)
            if (clearPerWidgetOverrides) {
                sp.all.keys.filter { it.startsWith(PREFIX_WIDGET) }.forEach { editor.remove(it) }
            }
            editor.apply()
        }
        return sanitized
    }

    /** 仅为单个桌面小组件实例写入独立外观配置 */
    fun updateForWidget(
        context: Context,
        appWidgetId: Int,
        transform: (BreezeWidgetConfig) -> BreezeWidgetConfig
    ): BreezeWidgetConfig {
        if (appWidgetId <= 0) return update(context, transform = transform)
        init(context)
        val current = configForWidget(context, appWidgetId)
        val rawNext = transform(current)
        val sanitized = rawNext.copy(
            backgroundAlpha = rawNext.backgroundAlpha.coerceIn(
                BreezeWidgetConfig.MIN_BG_ALPHA,
                BreezeWidgetConfig.MAX_BG_ALPHA
            ),
            showProgressBar = false
        )
        runCatching {
            prefs?.edit()?.also { writeConfig(it, "${PREFIX_WIDGET}${appWidgetId}_", sanitized) }?.apply()
        }
        return sanitized
    }

    fun clearWidgetConfigs(context: Context, appWidgetIds: IntArray) {
        if (appWidgetIds.isEmpty()) return
        init(context)
        runCatching {
            val sp = prefs ?: return@runCatching
            val editor = sp.edit()
            var changed = false
            for (id in appWidgetIds) {
                val prefix = "${PREFIX_WIDGET}${id}_"
                sp.all.keys.filter { it.startsWith(prefix) }.forEach { k ->
                    editor.remove(k)
                    changed = true
                }
            }
            if (changed) editor.apply()
        }
    }
}
