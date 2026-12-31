package com.concept.music.service

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import com.concept.music.data.model.LyricLine
import com.concept.music.data.model.LyricWord
import com.concept.music.ui.components.CoverExtractedPalette
import com.concept.music.ui.theme.argbToOklab
import com.concept.music.ui.theme.composeColorToOklch
import com.concept.music.ui.theme.maxSrgbChromaAtOklabL
import com.concept.music.ui.theme.oklchToComposeColor
import com.concept.music.ui.theme.smoothstepFloat
import com.concept.music.ui.theme.toCoverColorRoles
import com.concept.music.ui.viewmodel.LyricHighlightTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 桌面悬浮歌词 OKLCH 高可读动态配色解析结果：
 * - 歌词本体色校准至高饱和中亮悬浮甜点区（L ∈ [0.66, 0.77]，彻底脱离 Tone 80 惨白漂白）；
 * - 同步联动 CoverColorRolesEngine 13 级色阶系统衍生毛玻璃 HUD 控制栏底韵；
 * - 针对黑白/极低彩封面自动切换清透铂白 → 冷银灰高对比档位。
 */
internal data class DesktopLyricDynamicColors(
    val playedStartHex: Long,
    val playedEndHex: Long,
    val unplayedHex: Long,
    val unplayedAlpha: Float,
    val strokeHex: Long = 0xFF060A12L,
    val hudTopHex: Long = 0xFF121B2EL,
    val hudBottomHex: Long = 0xFF090E1AL,
    val isMonochrome: Boolean = false
)

internal fun resolveDesktopLyricOklabColors(
    palette: CoverExtractedPalette?,
    dynamicCoverAccentEnabled: Boolean = true
): DesktopLyricDynamicColors {
    if (!dynamicCoverAccentEnabled || palette == null) {
        return DesktopLyricDynamicColors(
            playedStartHex = DesktopLyricColorScheme.ICE_BLUE.playedStartHex,
            playedEndHex = DesktopLyricColorScheme.ICE_BLUE.playedEndHex,
            unplayedHex = 0xFFE8EEF5L,
            unplayedAlpha = 0.84f,
            strokeHex = 0xFF060A12L,
            hudTopHex = 0xFF121B2EL,
            hudBottomHex = 0xFF090E1AL,
            isMonochrome = false
        )
    }

    val pOklch = composeColorToOklch(palette.dominantAccent)
    val sOklch = composeColorToOklch(palette.secondaryAccent)
    val l0 = pOklch[0]
    val c0 = pOklch[1]
    val h0 = pOklch[2]

    val hudBase = Color(0xFF090E1A)
    val primaryRoles = palette.dominantAccent.toCoverColorRoles(isDark = true, baseSurface = hudBase)
    val hudTopColor = primaryRoles.primaryContainer.copy(alpha = 0.36f).compositeOver(Color(0xFF101828))
    val hudBotColor = primaryRoles.secondaryContainer.copy(alpha = 0.18f).compositeOver(hudBase)
    val hudTopHex = (hudTopColor.toArgb().toLong() and 0x00FFFFFFL) or 0xFF000000L
    val hudBotHex = (hudBotColor.toArgb().toLong() and 0x00FFFFFFL) or 0xFF000000L

    // 黑白 / 极低彩封面（OKLCH C <= 0.018）：输出清透铂白 -> 冷银灰，并依赖深墨微描边确保白底/黑底双向 > 12:1 对比度
    if (c0 <= 0.018f) {
        return DesktopLyricDynamicColors(
            playedStartHex = 0xFFF4F7FCL,
            playedEndHex = 0xFFC2CEDEL,
            unplayedHex = 0xFFE4ECF5L,
            unplayedAlpha = 0.78f,
            strokeHex = 0xFF060A12L,
            hudTopHex = 0xFF161B24L,
            hudBottomHex = 0xFF0B0E14L,
            isMonochrome = true
        )
    }

    // 彩色封面：校准至桌面悬浮高饱和中亮甜点区（L ∈ [0.66, 0.77]），彻底避免 Tone 80 (Y=0.567) 惨白漂白
    val rad0 = h0.toDouble() * (PI / 180.0)
    val cosH0 = cos(rad0).toFloat()
    val sinH0 = sin(rad0).toFloat()

    // 冷蓝紫 (220°..295°) 天然视觉明度偏暗，适度微抬底限 +0.025；明黄 (80°..120°) 略压顶限防白底刺眼
    val hueLightnessBias = when {
        h0 in 220f..295f -> 0.025f
        h0 in 80f..120f -> -0.02f
        else -> 0f
    }
    val startL = (l0 + hueLightnessBias).coerceIn(0.66f, 0.77f)
    val cMax0 = maxSrgbChromaAtOklabL(startL, cosH0, sinH0)
    val vividWeight = smoothstepFloat(0.018f, 0.085f, c0)
    val targetChroma0 = maxOf(c0, 0.145f * vividWeight).coerceIn(0.03f, 0.215f)
    val startC = minOf(targetChroma0, cMax0 * 0.94f).coerceAtLeast(0f)
    val startColor = oklchToComposeColor(startL, startC, h0)

    // 计算主副色在 OKLab 中的欧氏色差，决定保留副色或构造高饱和谐和双色渐变（严禁单色漂白到 Tone 91）
    val lab0 = FloatArray(3)
    val lab1 = FloatArray(3)
    argbToOklab(palette.dominantAccent.toArgb(), lab0, 0)
    argbToOklab(palette.secondaryAccent.toArgb(), lab1, 0)
    val deltaE = hypot(hypot(lab0[0] - lab1[0], lab0[1] - lab1[1]), lab0[2] - lab1[2])

    val l1 = sOklch[0]
    val c1 = sOklch[1]
    val h1 = sOklch[2]

    val endColor = if (deltaE >= 0.045f && c1 > 0.025f) {
        val rad1 = h1.toDouble() * (PI / 180.0)
        val endL = l1.coerceIn(0.71f, 0.82f)
        val cMax1 = maxSrgbChromaAtOklabL(endL, cos(rad1).toFloat(), sin(rad1).toFloat())
        val vividWeight1 = smoothstepFloat(0.022f, 0.090f, c1)
        val targetChroma1 = maxOf(c1, 0.135f * vividWeight1).coerceIn(0.04f, 0.205f)
        val endC = minOf(targetChroma1, cMax1 * 0.92f).coerceAtLeast(0f)
        oklchToComposeColor(endL, endC, h1)
    } else {
        // 单色/近同相封面：保持高饱和色度 >= startC * 0.82，温润明度差 +0.065（封顶 0.83）与谐和微偏角（明黄向暖金偏转防发绿）
        val hueShiftDeg = if (h0 in 75f..125f) -10f else 10f
        val endH = ((h0 + hueShiftDeg) % 360f + 360f) % 360f
        val radE = endH.toDouble() * (PI / 180.0)
        val endL = (startL + 0.065f).coerceAtMost(0.83f)
        val cMaxE = maxSrgbChromaAtOklabL(endL, cos(radE).toFloat(), sin(radE).toFloat())
        val desiredEndC = maxOf(startC * 0.82f, 0.11f * vividWeight)
        val endC = minOf(desiredEndC, cMaxE * 0.92f).coerceAtLeast(0f)
        oklchToComposeColor(endL, endC, endH)
    }

    val playedStartHex = (startColor.toArgb().toLong() and 0x00FFFFFFL) or 0xFF000000L
    val playedEndHex = (endColor.toArgb().toLong() and 0x00FFFFFFL) or 0xFF000000L

    return DesktopLyricDynamicColors(
        playedStartHex = playedStartHex,
        playedEndHex = playedEndHex,
        unplayedHex = 0xFFE8EEF5L,
        unplayedAlpha = 0.84f,
        strokeHex = 0xFF060A12L,
        hudTopHex = hudTopHex,
        hudBottomHex = hudBotHex,
        isMonochrome = false
    )
}

enum class DesktopLyricColorScheme(
    val label: String,
    val playedStartHex: Long,
    val playedEndHex: Long,
    val unplayedHex: Long,
    val strokeHex: Long = 0xFF060A12
) {
    DYNAMIC_COVER("封面随动", 0xFF3898FF, 0xFF00E5FF, 0xFFF1F5F9),
    ICE_BLUE("概念冰蓝", 0xFF3898FF, 0xFF00E5FF, 0xFFF1F5F9),
    PURE_SNOW("流光皓白", 0xFFFFFFFF, 0xFFB8DCFF, 0xFFCBD5E1),
    VIP_GOLD("鎏金岁华", 0xFFFFC857, 0xFFFF9F1C, 0xFFFFF8E7),
    SAKURA_NEON("霓虹樱粉", 0xFFFF6B9D, 0xFFFF8E53, 0xFFFFF0F5),
    AURORA_MINT("极光薄荷", 0xFF2CE5B5, 0xFF3898FF, 0xFFECFEFF);

    fun toHighlightTheme(): LyricHighlightTheme = when (this) {
        DYNAMIC_COVER -> LyricHighlightTheme.DYNAMIC_COVER
        ICE_BLUE -> LyricHighlightTheme.ICE_BLUE
        PURE_SNOW -> LyricHighlightTheme.PURE_WHITE
        VIP_GOLD -> LyricHighlightTheme.VIP_GOLD
        SAKURA_NEON -> LyricHighlightTheme.SAKURA_PINK
        AURORA_MINT -> LyricHighlightTheme.AURORA_MINT
    }

    companion object {
        val SAKURA_PINK: DesktopLyricColorScheme get() = SAKURA_NEON
        val PURE_WHITE: DesktopLyricColorScheme get() = PURE_SNOW
        val CYBER_VIOLET: DesktopLyricColorScheme get() = DYNAMIC_COVER
        val EMERALD_GREEN: DesktopLyricColorScheme get() = AURORA_MINT

        fun fromHighlightTheme(theme: LyricHighlightTheme): DesktopLyricColorScheme = when (theme) {
            LyricHighlightTheme.DYNAMIC_COVER -> DYNAMIC_COVER
            LyricHighlightTheme.ICE_BLUE -> ICE_BLUE
            LyricHighlightTheme.PURE_WHITE -> PURE_SNOW
            LyricHighlightTheme.VIP_GOLD -> VIP_GOLD
            LyricHighlightTheme.SAKURA_PINK -> SAKURA_NEON
            LyricHighlightTheme.AURORA_MINT -> AURORA_MINT
        }

        fun fromPersistedName(name: String?): DesktopLyricColorScheme {
            // 新用户无历史持久化键时默认「封面随动」；老用户任何既有保存值（如 ICE_BLUE）严格原样保留绝不强迁
            if (name.isNullOrBlank()) return DYNAMIC_COVER
            return when (name) {
                "CYBER_VIOLET", "DYNAMIC_COVER" -> DYNAMIC_COVER
                "SAKURA_PINK", "SAKURA_NEON" -> SAKURA_NEON
                "PURE_WHITE", "PURE_SNOW" -> PURE_SNOW
                "EMERALD_GREEN", "AURORA_MINT" -> AURORA_MINT
                else -> runCatching { valueOf(name) }.getOrDefault(DYNAMIC_COVER)
            }
        }
    }
}

enum class DesktopLyricLineMode(val label: String) {
    DUAL_BILINGUAL("双行双语"),
    DUAL_ALTERNATING("KTV双行交替"),
    SINGLE_COMPACT("单行极简")
}

data class SystemLyricState(
    val floatingCapsuleEnabled: Boolean = false, // 桌面歌词总开关
    val floatingCapsuleLocked: Boolean = false,  // 桌面歌词防误触锁定（支持穿透）
    val systemOverlayActive: Boolean = false,    // 是否已挂载系统级跨应用桌面歌词悬浮窗
    val desktopColorScheme: DesktopLyricColorScheme = DesktopLyricColorScheme.DYNAMIC_COVER,
    val desktopLineMode: DesktopLyricLineMode = DesktopLyricLineMode.DUAL_BILINGUAL,
    val desktopFontSize: Float = 20f,
    val desktopWidthFraction: Float = 1.0f,      // 横向自适应占满全屏宽度
    val desktopBgAlpha: Float = 0.68f,
    val desktopAlignment: Int = 0,               // 0: 居中, 1: 居左
    val desktopShowTranslation: Boolean = true,
    val savedOffsetX: Float = 0f,
    val savedOffsetY: Float = 140f,
    val dynamicCoverPrimaryHex: Long = 0xFF3898FF,
    val dynamicCoverSecondaryHex: Long = 0xFF00E5FF,
    val dynamicCoverUnplayedHex: Long = 0xFFE8EEF5,
    val dynamicCoverUnplayedAlpha: Float = 0.84f,
    val dynamicCoverHudTopHex: Long = 0xFF121B2E,
    val dynamicCoverHudBottomHex: Long = 0xFF090E1A,
    val dynamicCoverIsMonochrome: Boolean = false
) {
    /**
     * 当前生效的歌词主高亮渐变起点色：
     * 当选中「封面随动 (`DYNAMIC_COVER`)」时返回与 App 内封面取色管线同源的 OKLCH 高饱和中亮色。
     */
    val effectivePlayedStartHex: Long
        get() = if (desktopColorScheme == DesktopLyricColorScheme.DYNAMIC_COVER) {
            dynamicCoverPrimaryHex
        } else {
            desktopColorScheme.playedStartHex
        }

    /**
     * 当前生效的歌词主高亮渐变终点色：
     * 当选中「封面随动 (`DYNAMIC_COVER`)」时返回与 App 内封面取色管线同源的 OKLCH 次级色。
     */
    val effectivePlayedEndHex: Long
        get() = if (desktopColorScheme == DesktopLyricColorScheme.DYNAMIC_COVER) {
            dynamicCoverSecondaryHex
        } else {
            desktopColorScheme.playedEndHex
        }

    val effectiveUnplayedHex: Long
        get() = if (desktopColorScheme == DesktopLyricColorScheme.DYNAMIC_COVER) {
            dynamicCoverUnplayedHex
        } else {
            desktopColorScheme.unplayedHex
        }

    val effectiveUnplayedAlpha: Float
        get() = if (desktopColorScheme == DesktopLyricColorScheme.DYNAMIC_COVER) {
            dynamicCoverUnplayedAlpha
        } else {
            com.concept.music.ui.lyric.LyricMotionEngine.DESKTOP_UNPLAYED_ALPHA
        }

    val effectiveHudTopHex: Long
        get() = if (desktopColorScheme == DesktopLyricColorScheme.DYNAMIC_COVER) {
            dynamicCoverHudTopHex
        } else {
            0xFF121B2EL
        }

    val effectiveHudBottomHex: Long
        get() = if (desktopColorScheme == DesktopLyricColorScheme.DYNAMIC_COVER) {
            dynamicCoverHudBottomHex
        } else {
            0xFF090E1AL
        }

    fun swatchStartHex(scheme: DesktopLyricColorScheme): Long =
        if (scheme == DesktopLyricColorScheme.DYNAMIC_COVER) dynamicCoverPrimaryHex else scheme.playedStartHex

    fun swatchEndHex(scheme: DesktopLyricColorScheme): Long =
        if (scheme == DesktopLyricColorScheme.DYNAMIC_COVER) dynamicCoverSecondaryHex else scheme.playedEndHex
}

/**
 * 桌面歌词单行渲染描述：
 * - `verticalCenterFraction`: 该行中心在固定三行高度容器 `[0f, 1f]` 中的垂直归一化坐标：
 *   - 当两行足够显示时（短歌词）：采用「插空居中」排布（`0.28f` 与 `0.72f`），两行之间留出呼吸空间且整体严格居中；
 *   - 当遇到长歌词折为三行时：自然分布于 `0.18f`、`0.50f`、`0.82f`，容器总高度保持三行空间恒定不变。
 */
internal data class DesktopLyricRenderRow(
    val text: String,
    val words: List<LyricWord> = emptyList(),
    val lineStartTimeMs: Long = 0L,
    val lineDurationMs: Long = 0L,
    val isActiveKaraoke: Boolean = false,
    val isSecondaryRow: Boolean = false,
    val verticalCenterFraction: Float = 0.50f,
    val isTranslation: Boolean = false
) {
    val isPrimary: Boolean
        get() = !isSecondaryRow

    // 渲染期按行独立缓存逐词测量宽度、字形有效宽、左偏移与短语段，彻底消除 3 行折行时单槽缓存互相覆盖导致的每帧重建
    @Transient internal var cachedMeasuredFontSizePx: Float = -1f
    @Transient internal var cachedTotalWordsWidthPx: Float = 0f
    @Transient internal var cachedVisualWordsWidthPx: Float = 0f
    @Transient internal var cachedWordWidthsPx: FloatArray? = null
    @Transient internal var cachedGlyphFontSizePx: Float = -1f
    @Transient internal var cachedGlyphWidthsPx: FloatArray? = null
    @Transient internal var cachedWordLeftsPx: FloatArray? = null
    @Transient internal var cachedPhraseRuns: List<com.concept.music.ui.lyric.LyricPhraseRun> = emptyList()
    @Transient internal var cachedEllipsizedFontPx: Float = -1f
    @Transient internal var cachedEllipsizedMaxW: Float = -1f
    @Transient internal var cachedEllipsizedText: String = ""
    @Transient internal var cachedEllipsizedTextW: Float = 0f

    val joinedWordsText: String by lazy(LazyThreadSafetyMode.NONE) {
        if (words.isNotEmpty()) {
            words.joinToString("") { it.text }
        } else {
            text
        }
    }
}

internal data class DesktopLyricLayoutPlan(
    val rows: List<DesktopLyricRenderRow>,
    val isThreeLineLayout: Boolean,
    val fixedThreeLineHeightPx: Float
)

/**
 * 估算文本视觉字符宽度（中文字符计 1.0，英文/数字/空格计 0.56），用于判定单行是否装得下
 */
internal fun estimateVisualCharUnits(text: String): Float {
    if (text.isEmpty()) return 0f
    var units = 0f
    for (ch in text) {
        units += if (ch.code <= 0x7F) 0.56f else 1.0f
    }
    return units
}

/**
 * 修正切分位置，确保绝不落在 UTF-16 代理对（如 emoji）的高低代理之间导致截断乱码。
 */
private fun adjustSurrogateSafeBreakPos(text: String, rawPos: Int): Int {
    if (text.length <= 1) return text.length
    var pos = rawPos.coerceIn(1, text.length - 1)
    if (Character.isLowSurrogate(text[pos]) && Character.isHighSurrogate(text[pos - 1])) {
        pos = if (pos + 1 < text.length) {
            pos + 1
        } else {
            pos - 1
        }
    }
    return pos
}

/**
 * 将超长主歌词（连同逐字时间戳 `words`）在自然语义边界处拆分为上下两行，
 * 保证长歌词折为两行后仍然具备完整的逐字卡拉 OK 流光与弹性跃动动效。
 */
internal fun splitLongLyricLineIntoTwoRows(
    line: LyricLine,
    maxVisualUnitsPerLine: Float
): Pair<LyricLine, LyricLine> {
    val fullText = line.text.trim()
    if (fullText.length <= 1 || fullText.codePointCount(0, fullText.length) <= 1) {
        val safeDur = line.durationMs.coerceAtLeast(1L)
        return line.copy(
            durationMs = safeDur,
            text = fullText
        ) to LyricLine(
            startTimeMs = line.startTimeMs + safeDur,
            durationMs = 1L,
            text = ""
        )
    }

    if (line.words.size >= 2) {
        val totalUnits = line.words.sumOf { estimateVisualCharUnits(it.text).toDouble() }.toFloat().coerceAtLeast(1f)
        val targetFirstRowUnits = (totalUnits * 0.52f).coerceAtMost(maxVisualUnitsPerLine)
        val prefix = FloatArray(line.words.size + 1)
        for (i in line.words.indices) {
            prefix[i + 1] = prefix[i] + estimateVisualCharUnits(line.words[i].text)
        }
        // 优先在非英文音节内部、非中文避头尾标点处寻找最接近 targetFirstRowUnits 的自然断点
        var bestNaturalIdx = -1
        var bestNaturalScore = Float.MAX_VALUE
        for (k in 1 until line.words.size) {
            val prevText = line.words[k - 1].text
            val nextText = line.words[k].text
            if (com.concept.music.ui.lyric.LyricMotionEngine.shouldKeepTogether(prevText, nextText)) {
                continue
            }
            val diff = kotlin.math.abs(prefix[k] - targetFirstRowUnits)
            val overflowPenalty = if (prefix[k] > maxVisualUnitsPerLine * 1.04f) (prefix[k] - maxVisualUnitsPerLine) * 1.8f else 0f
            val prevLast = prevText.lastOrNull()
            val punctBonus = if (prevLast != null && prevLast in charArrayOf(',', '，', '、', ';', '；', '！', '!', '？', '?', '—')) -1.2f else 0f
            val score = diff + overflowPenalty + punctBonus
            if (score < bestNaturalScore) {
                bestNaturalScore = score
                bestNaturalIdx = k
            }
        }
        var splitIdx = if (bestNaturalIdx in 1 until line.words.size) {
            bestNaturalIdx
        } else {
            var acc = 0f
            var fallback = 1
            for (i in line.words.indices) {
                acc += estimateVisualCharUnits(line.words[i].text)
                if (acc >= targetFirstRowUnits && i < line.words.lastIndex) {
                    fallback = i + 1
                    break
                }
            }
            fallback
        }
        splitIdx = splitIdx.coerceIn(1, line.words.lastIndex)
        val firstWords = line.words.subList(0, splitIdx)
        val secondWords = line.words.subList(splitIdx, line.words.size)
        val firstText = firstWords.joinToString("") { it.text }.trim()
        val secondText = secondWords.joinToString("") { it.text }.trim()
        val firstStart = firstWords.firstOrNull()?.startTimeMs ?: line.startTimeMs
        val firstEnd = firstWords.lastOrNull()?.let { it.startTimeMs + it.durationMs } ?: (line.startTimeMs + line.durationMs / 2)
        val secondStart = secondWords.firstOrNull()?.startTimeMs ?: firstEnd
        val secondEnd = secondWords.lastOrNull()?.let { it.startTimeMs + it.durationMs } ?: (line.startTimeMs + line.durationMs)
        return LyricLine(
            startTimeMs = firstStart,
            durationMs = (firstEnd - firstStart).coerceAtLeast(1L),
            text = firstText,
            words = firstWords
        ) to LyricLine(
            startTimeMs = secondStart,
            durationMs = (secondEnd - secondStart).coerceAtLeast(1L),
            text = secondText,
            words = secondWords
        )
    }

    // 无逐字时间戳时按空格或标点或中点拆分（严格边界防护 + 避开 UTF-16 代理对中间）
    val mid = (fullText.length / 2).coerceIn(1, fullText.length - 1)
    var breakPos = -1
    val punctuation = charArrayOf(' ', ',', '，', '。', '！', '？', '；', '、', '~', '-')
    for (offset in 0..8) {
        val right = mid + offset
        if (right in 0 until fullText.lastIndex && fullText[right] in punctuation) {
            breakPos = right + 1
            break
        }
        val left = mid - offset
        if (left in 0 until fullText.lastIndex && fullText[left] in punctuation) {
            breakPos = left + 1
            break
        }
    }
    if (breakPos <= 0 || breakPos >= fullText.length) {
        breakPos = mid
    }
    val safeBreakPos = adjustSurrogateSafeBreakPos(fullText, breakPos)
    if (safeBreakPos <= 0 || safeBreakPos >= fullText.length) {
        val safeDur = line.durationMs.coerceAtLeast(1L)
        return line.copy(
            durationMs = safeDur,
            text = fullText
        ) to LyricLine(
            startTimeMs = line.startTimeMs + safeDur,
            durationMs = 1L,
            text = ""
        )
    }
    val part1 = fullText.substring(0, safeBreakPos).trim()
    val part2 = fullText.substring(safeBreakPos).trim()
    val halfDur = (line.durationMs / 2L).coerceAtLeast(1L)
    return LyricLine(
        startTimeMs = line.startTimeMs,
        durationMs = halfDur,
        text = part1
    ) to LyricLine(
        startTimeMs = line.startTimeMs + halfDur,
        durationMs = (line.durationMs - halfDur).coerceAtLeast(1L),
        text = part2
    )
}

/**
 * 核心桌面歌词三行恒定空间与「两行插空居中 / 长句自然三行」布局规划器：
 * 1. 容器高度 `fixedThreeLineHeightPx` 始终保持 3 行高度不变；
 * 2. 当主歌词较短（单行可容纳）时，仅渲染 2 行（主歌词 + 译文/下一句），垂直中心坐标设为 `0.28f` 与 `0.72f`，
 *    实现「插空显示、整体居中」（均值 `(0.28 + 0.72)/2 = 0.50`）；
 * 3. 当主歌词较长超出单行容量时，主歌词自然折为第 1、2 行，译文/下一句置于第 3 行，垂直中心坐标设为 `0.18f`、`0.50f`、`0.82f`。
 */
internal fun resolveDesktopLyricLayoutPlan(
    currentLine: LyricLine?,
    nextLine: LyricLine?,
    fallbackTitle: String = "微风音乐",
    showTranslation: Boolean = true,
    maxVisualUnitsPerLine: Float = 16f,
    singleRowSlotHeightPx: Float = 36f,
    song: Any? = null,
    fontSizeSp: Float = 19f,
    lineMode: DesktopLyricLineMode = DesktopLyricLineMode.DUAL_BILINGUAL,
    maxCharsPerSingleRow: Float = maxVisualUnitsPerLine
): DesktopLyricLayoutPlan {
    val fixedThreeLineHeight = (singleRowSlotHeightPx * 3f).coerceAtLeast(1f)
    val primaryText = currentLine?.text?.trim()?.takeIf { it.isNotBlank() } ?: fallbackTitle
    val hasTranslation = showTranslation && !currentLine?.translation.isNullOrBlank()
    val secondaryText = when {
        hasTranslation -> currentLine?.translation?.trim().orEmpty()
        !nextLine?.text.isNullOrBlank() -> nextLine?.text?.trim().orEmpty()
        else -> "♪  •  •  •"
    }

    val safeMaxUnits = maxVisualUnitsPerLine.coerceAtLeast(10f)
    val primaryUnits = estimateVisualCharUnits(primaryText)
    val isPrimaryLong = currentLine != null && primaryUnits > safeMaxUnits

    return if (isPrimaryLong && currentLine != null) {
        val (row1Line, row2Line) = splitLongLyricLineIntoTwoRows(currentLine, safeMaxUnits)
        DesktopLyricLayoutPlan(
            rows = listOf(
                DesktopLyricRenderRow(
                    text = row1Line.text,
                    words = row1Line.words,
                    lineStartTimeMs = row1Line.startTimeMs,
                    lineDurationMs = row1Line.durationMs,
                    isActiveKaraoke = true,
                    isSecondaryRow = false,
                    verticalCenterFraction = 0.18f
                ),
                DesktopLyricRenderRow(
                    text = row2Line.text,
                    words = row2Line.words,
                    lineStartTimeMs = row2Line.startTimeMs,
                    lineDurationMs = row2Line.durationMs,
                    isActiveKaraoke = true,
                    isSecondaryRow = false,
                    verticalCenterFraction = 0.50f
                ),
                DesktopLyricRenderRow(
                    text = secondaryText,
                    words = emptyList(),
                    isActiveKaraoke = false,
                    isSecondaryRow = true,
                    verticalCenterFraction = 0.82f,
                    isTranslation = hasTranslation
                )
            ),
            isThreeLineLayout = true,
            fixedThreeLineHeightPx = fixedThreeLineHeight
        )
    } else {
        // 短歌词两行插空显示，整体垂直居中 (0.28f & 0.72f，中心点 0.50f)
        DesktopLyricLayoutPlan(
            rows = listOf(
                DesktopLyricRenderRow(
                    text = primaryText,
                    words = currentLine?.words.orEmpty(),
                    lineStartTimeMs = currentLine?.startTimeMs ?: 0L,
                    lineDurationMs = currentLine?.durationMs ?: 0L,
                    isActiveKaraoke = currentLine != null,
                    isSecondaryRow = false,
                    verticalCenterFraction = 0.28f
                ),
                DesktopLyricRenderRow(
                    text = secondaryText,
                    words = emptyList(),
                    isActiveKaraoke = false,
                    isSecondaryRow = true,
                    verticalCenterFraction = 0.72f,
                    isTranslation = hasTranslation
                )
            ),
            isThreeLineLayout = false,
            fixedThreeLineHeightPx = fixedThreeLineHeight
        )
    }
}
