package com.concept.music.ui.comment

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import com.concept.music.ui.components.CoverExtractedPalette
import com.concept.music.ui.components.extractCoverMeshColors
import com.concept.music.ui.components.resolveCachedCoverPaletteSync
import com.concept.music.ui.theme.AbyssalBlueGlowPrimary
import com.concept.music.ui.theme.AbyssalBlueGlowSecondary
import com.concept.music.ui.theme.ConceptBackgroundDark
import com.concept.music.ui.theme.ConceptBackgroundLight
import com.concept.music.ui.theme.ConceptCardDark
import com.concept.music.ui.theme.ConceptElevatedCardDark
import com.concept.music.ui.theme.ConceptElevatedCardLight
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptPrimaryContainer
import com.concept.music.ui.theme.ConceptPrimaryLight
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.WatercolorBlueWash
import com.concept.music.ui.theme.WatercolorCyanWash
import com.concept.music.ui.theme.WatercolorLavenderAccent
import com.concept.music.ui.theme.composeColorToHsv
import com.concept.music.ui.theme.toCoverColorRoles
import com.concept.music.util.BoundedLruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 评论全三层（主评论 / 楼中楼 / 多级对话）+ 资源评论页专属动态配色系统：
 * 严格遵循 Dynamic Chrome, Low-Chroma Neutral Reading Well 原则，
 * 在深浅双模式下兼顾封面情感呼应与长阅读 WCAG 高对比度防疲劳体验。
 */
@Immutable
internal data class CommentThemePalette(
    val isDark: Boolean,
    val isDynamicActive: Boolean,
    // 1. 舞台画布氛围（供预烘焙 64x128 Hardware Bitmap 使用）
    val stageBaseBg: Color,
    val stageGlowPrimary: Color,
    val stageGlowPrimaryAlpha: Float,
    val stageGlowSecondary: Color,
    val stageGlowSecondaryAlpha: Float,
    val stageGlowTertiary: Color,
    val stageGlowTertiaryAlpha: Float,
    // 2. 容器与表面层（极克制色温呼应，高对比正文井）
    val topBarScrolledBg: Color,
    val cardBg: Color,
    val ownerCardBorder: Color,
    val elevatedSlotBg: Color,
    val composerBarBg: Color,
    val inputFieldBg: Color,
    val dividerColor: Color,
    val imageBorderColor: Color,
    // 3. 高对比交互强调色（WCAG AA+，Dark=Tone80 / Light=Tone40，关闭动态取色回落品牌概念蓝）
    val accent: Color,
    val accentOnDark: Color,
    val chipSelectedBg: Color,
    val chipSelectedContent: Color,
    val tagContainerBg: Color,
    val tagContentColor: Color,
    val replyBannerBg: Color,
    val replyBannerContent: Color,
    val primaryButtonBg: Color,
    val primaryButtonContent: Color,
    // 4. 多级树形分支色板（Level 1 绑定动态 accent，Level 2~7 深浅自适应高对比且自动防与 L1 撞色）
    val branchLevelColors: List<Color>,
    val deepDialogueBadgeAccent: Color
)

internal val LocalCommentThemePalette = compositionLocalOf {
    resolveDefaultCommentThemePalette(isDark = true)
}

private val COMMENT_DARK_SHEET_BASE = Color(0xFF111826)
private val COMMENT_LIGHT_SHEET_BASE = Color(0xFFF8FBFF)
private val COMMENT_LIGHT_CARD_BG = Color(0xF8FFFFFF)
private val COMMENT_LIGHT_DEFAULT_CARD_BG = Color(0xF7FFFFFF)
private val COMMENT_LIGHT_ELEVATED_BASE = Color(0xFFF3F7FD)

private val DARK_BRANCH_SUB_CANDIDATES: List<Color> = listOf(
    Color(0xFF38BDF8), // 2级：天青蓝
    Color(0xFFA78BFA), // 3级：星云紫
    Color(0xFFFBBF24), // 4级：流光金
    Color(0xFF34D399), // 5级：极光翡翠
    Color(0xFFF472B6), // 6级：珊瑚粉霞
    Color(0xFFFB923C), // 7级：琥珀暖橙
    // 撞色顺延备选池（当 L1 色相与上述任意候选项相差 < 28° 时自动递补）
    Color(0xFF2DD4BF), // 备选：极光碧青
    Color(0xFFE879F9), // 备选：霓虹兰紫
    Color(0xFF818CF8)  // 备选：靛青蓝
)

private val LIGHT_BRANCH_SUB_CANDIDATES: List<Color> = listOf(
    Color(0xFF0284C7), // 2级：深天青
    Color(0xFF7C3AED), // 3级：深星云紫
    Color(0xFFB45309), // 4级：深琥珀金
    Color(0xFF059669), // 5级：深翡翠绿
    Color(0xFFDB2777), // 6级：深珊瑚玫
    Color(0xFFEA580C), // 7级：深暖橙
    // 撞色顺延备选池（浅底高对比深邃版）
    Color(0xFF0F766E), // 备选：深黛青
    Color(0xFFA21CAF), // 备选：深绛紫
    Color(0xFF4338CA)  // 备选：深靛蓝
)

private val DARK_DEEP_DIALOGUE_ACCENT = Color(0xFFFBBF24)
private val LIGHT_DEEP_DIALOGUE_ACCENT = Color(0xFFB45309)

private const val BRANCH_HUE_COLLISION_THRESHOLD_DEG = 28f

private fun hueDistanceDeg(h1: Float, h2: Float): Float {
    return abs(((h1 - h2) % 360f + 540f) % 360f - 180f)
}

private fun buildDynamicBranchLevelColors(
    accent: Color,
    isDark: Boolean
): List<Color> {
    val candidates = if (isDark) DARK_BRANCH_SUB_CANDIDATES else LIGHT_BRANCH_SUB_CANDIDATES
    val l1Hsv = composeColorToHsv(accent)
    val l1Hue = l1Hsv[0]
    val l1IsChromatic = l1Hsv[1] >= 0.08f
    val selected = ArrayList<Color>(7)
    selected.add(accent)

    if (!l1IsChromatic) {
        for (i in 0 until 6) {
            selected.add(candidates[i])
        }
        return selected
    }

    for (candidate in candidates) {
        if (selected.size >= 7) break
        val candHue = composeColorToHsv(candidate)[0]
        if (hueDistanceDeg(l1Hue, candHue) >= BRANCH_HUE_COLLISION_THRESHOLD_DEG) {
            selected.add(candidate)
        }
    }
    if (selected.size < 7) {
        for (candidate in candidates) {
            if (selected.size >= 7) break
            if (candidate !in selected) {
                selected.add(candidate)
            }
        }
    }
    return selected
}

/**
 * 关闭动态取色或无封面取色时的品牌默认评论色板（100% 忠实还原原概念蓝与原舞台背景，
 * 同时在浅色模式下修复多级分支与「查看对话」胶囊对比度）。
 */
internal fun resolveDefaultCommentThemePalette(isDark: Boolean): CommentThemePalette {
    return if (isDark) {
        CommentThemePalette(
            isDark = true,
            isDynamicActive = false,
            stageBaseBg = ConceptBackgroundDark,
            stageGlowPrimary = AbyssalBlueGlowPrimary,
            stageGlowPrimaryAlpha = 0.50f,
            stageGlowSecondary = AbyssalBlueGlowSecondary,
            stageGlowSecondaryAlpha = 0.42f,
            stageGlowTertiary = Color.Transparent,
            stageGlowTertiaryAlpha = 0f,
            topBarScrolledBg = ConceptBackgroundDark,
            cardBg = ConceptCardDark,
            ownerCardBorder = ConceptPrimary.copy(alpha = 0.16f),
            elevatedSlotBg = ConceptElevatedCardDark,
            composerBarBg = COMMENT_DARK_SHEET_BASE,
            inputFieldBg = ConceptElevatedCardDark,
            dividerColor = Color.White.copy(alpha = 0.08f),
            imageBorderColor = Color.White.copy(alpha = 0.15f),
            accent = ConceptPrimary,
            accentOnDark = ConceptPrimary,
            chipSelectedBg = ConceptPrimary.copy(alpha = 0.18f),
            chipSelectedContent = Color(0xFF5CA8FF),
            tagContainerBg = ConceptPrimary.copy(alpha = 0.14f),
            tagContentColor = ConceptPrimary,
            replyBannerBg = ConceptPrimary.copy(alpha = 0.14f),
            replyBannerContent = ConceptPrimary,
            primaryButtonBg = ConceptPrimary,
            primaryButtonContent = Color.White,
            branchLevelColors = listOf(ConceptPrimary) + DARK_BRANCH_SUB_CANDIDATES.take(6),
            deepDialogueBadgeAccent = DARK_DEEP_DIALOGUE_ACCENT
        )
    } else {
        CommentThemePalette(
            isDark = false,
            isDynamicActive = false,
            stageBaseBg = ConceptBackgroundLight,
            stageGlowPrimary = WatercolorBlueWash,
            stageGlowPrimaryAlpha = 0.18f,
            stageGlowSecondary = WatercolorLavenderAccent,
            stageGlowSecondaryAlpha = 0.14f,
            stageGlowTertiary = WatercolorCyanWash,
            stageGlowTertiaryAlpha = 0.12f,
            topBarScrolledBg = ConceptBackgroundLight,
            cardBg = COMMENT_LIGHT_DEFAULT_CARD_BG,
            ownerCardBorder = ConceptPrimaryLight.copy(alpha = 0.16f),
            elevatedSlotBg = ConceptElevatedCardLight,
            composerBarBg = COMMENT_LIGHT_SHEET_BASE,
            inputFieldBg = ConceptElevatedCardLight,
            dividerColor = ConceptPrimary.copy(alpha = 0.10f),
            imageBorderColor = ConceptPrimary.copy(alpha = 0.12f),
            accent = ConceptPrimaryLight,
            accentOnDark = ConceptPrimary,
            chipSelectedBg = ConceptPrimaryContainer,
            chipSelectedContent = ConceptPrimaryLight,
            tagContainerBg = ConceptPrimaryLight.copy(alpha = 0.14f),
            tagContentColor = ConceptPrimaryLight,
            replyBannerBg = ConceptPrimaryLight.copy(alpha = 0.14f),
            replyBannerContent = ConceptPrimaryLight,
            primaryButtonBg = ConceptPrimaryLight,
            primaryButtonContent = Color.White,
            branchLevelColors = listOf(ConceptPrimaryLight) + LIGHT_BRANCH_SUB_CANDIDATES.take(6),
            deepDialogueBadgeAccent = LIGHT_DEEP_DIALOGUE_ACCENT
        )
    }
}

/**
 * 纯 JVM 可测的评论页动态色板解析函数：
 * - 当 [dynamicCoverAccentEnabled] 为 false 或 [extractedPalette] 为 null 时回落品牌默认色板；
 * - 否则按深浅主题从 [CoverExtractedPalette.dominantAccent] / [CoverExtractedPalette.secondaryAccent]
 *   构建 WCAG AA+ 自适应色阶角色，确保正文阅读区深色 > 13.5:1、浅色 > 11.5:1，
 *   实心主按钮自动绑定 `primaryRoles.onPrimary`（Dark=Tone 20 / Light=Tone 100），杜绝亮底白字看不清。
 */
internal fun resolveCommentThemePalette(
    extractedPalette: CoverExtractedPalette?,
    isDark: Boolean,
    dynamicCoverAccentEnabled: Boolean
): CommentThemePalette {
    if (!dynamicCoverAccentEnabled || extractedPalette == null) {
        return resolveDefaultCommentThemePalette(isDark = isDark)
    }

    val baseSheetBg = if (isDark) COMMENT_DARK_SHEET_BASE else COMMENT_LIGHT_SHEET_BASE
    val primarySeed = extractedPalette.dominantAccent
    val secondarySeed = extractedPalette.secondaryAccent
    val primaryRoles = primarySeed.toCoverColorRoles(isDark, baseSheetBg)
    val secondaryRoles = secondarySeed.toCoverColorRoles(isDark, baseSheetBg)
    val primaryTonal = primaryRoles.palette
    val secondaryTonal = secondaryRoles.palette

    return if (isDark) {
        val composerBarBg = primaryRoles.secondaryContainer
            .copy(alpha = 0.22f)
            .compositeOver(COMMENT_DARK_SHEET_BASE)
        val elevatedSlotBg = primaryRoles.secondaryContainer
            .copy(alpha = 0.20f)
            .compositeOver(ConceptElevatedCardDark)
        val accent = primaryRoles.primary // Tone 80
        CommentThemePalette(
            isDark = true,
            isDynamicActive = true,
            stageBaseBg = lerp(ConceptBackgroundDark, primaryTonal.tone(8), 0.14f),
            stageGlowPrimary = primaryTonal.tone(24),
            stageGlowPrimaryAlpha = 0.44f,
            stageGlowSecondary = secondaryTonal.tone(18),
            stageGlowSecondaryAlpha = 0.28f,
            stageGlowTertiary = Color.Transparent,
            stageGlowTertiaryAlpha = 0f,
            topBarScrolledBg = primaryRoles.secondaryContainer
                .copy(alpha = 0.22f)
                .compositeOver(ConceptBackgroundDark),
            cardBg = primaryRoles.secondaryContainer
                .copy(alpha = 0.14f)
                .compositeOver(ConceptCardDark),
            ownerCardBorder = accent.copy(alpha = 0.20f),
            elevatedSlotBg = elevatedSlotBg,
            composerBarBg = composerBarBg,
            inputFieldBg = elevatedSlotBg,
            dividerColor = accent.copy(alpha = 0.14f),
            imageBorderColor = accent.copy(alpha = 0.16f),
            accent = accent,
            accentOnDark = primaryTonal.tone80,
            chipSelectedBg = primaryRoles.primaryContainer,
            chipSelectedContent = primaryRoles.onPrimaryContainer,
            tagContainerBg = accent.copy(alpha = 0.18f),
            tagContentColor = accent,
            replyBannerBg = primaryRoles.primaryContainer
                .copy(alpha = 0.80f)
                .compositeOver(composerBarBg),
            replyBannerContent = primaryRoles.onPrimaryContainer,
            primaryButtonBg = primaryRoles.primary,
            primaryButtonContent = primaryRoles.onPrimary,
            branchLevelColors = buildDynamicBranchLevelColors(accent = accent, isDark = true),
            deepDialogueBadgeAccent = DARK_DEEP_DIALOGUE_ACCENT
        )
    } else {
        val composerBarBg = primaryRoles.primaryContainer
            .copy(alpha = 0.24f)
            .compositeOver(COMMENT_LIGHT_SHEET_BASE)
        val elevatedSlotBg = primaryRoles.primaryContainer
            .copy(alpha = 0.40f)
            .compositeOver(COMMENT_LIGHT_ELEVATED_BASE)
        val accent = primaryRoles.primary // Tone 40
        CommentThemePalette(
            isDark = false,
            isDynamicActive = true,
            stageBaseBg = lerp(ConceptBackgroundLight, primaryTonal.tone(97), 0.24f),
            stageGlowPrimary = primaryTonal.tone80,
            stageGlowPrimaryAlpha = 0.22f,
            stageGlowSecondary = secondaryTonal.tone(82),
            stageGlowSecondaryAlpha = 0.14f,
            stageGlowTertiary = primaryTonal.tone(88),
            stageGlowTertiaryAlpha = 0.12f,
            topBarScrolledBg = primaryRoles.primaryContainer
                .copy(alpha = 0.22f)
                .compositeOver(ConceptBackgroundLight),
            cardBg = COMMENT_LIGHT_CARD_BG,
            ownerCardBorder = accent.copy(alpha = 0.16f),
            elevatedSlotBg = elevatedSlotBg,
            composerBarBg = composerBarBg,
            inputFieldBg = elevatedSlotBg,
            dividerColor = accent.copy(alpha = 0.11f),
            imageBorderColor = accent.copy(alpha = 0.14f),
            accent = accent,
            accentOnDark = primaryTonal.tone80,
            chipSelectedBg = primaryRoles.primaryContainer,
            chipSelectedContent = primaryRoles.onPrimaryContainer,
            tagContainerBg = accent.copy(alpha = 0.13f),
            tagContentColor = accent,
            replyBannerBg = primaryRoles.primaryContainer
                .copy(alpha = 0.90f)
                .compositeOver(composerBarBg),
            replyBannerContent = primaryRoles.onPrimaryContainer,
            primaryButtonBg = primaryRoles.primary,
            primaryButtonContent = primaryRoles.onPrimary,
            branchLevelColors = buildDynamicBranchLevelColors(accent = accent, isDark = false),
            deepDialogueBadgeAccent = LIGHT_DEEP_DIALOGUE_ACCENT
        )
    }
}

/**
 * 评论页动态色板记忆钩子（零 `animateColorAsState` 重组风暴）：
 * 1. 首帧同步检查 [resolveCachedCoverPaletteSync]（播放页 / 更多菜单预热入口 0ms 零闪烁命中）；
 * 2. 仅当偶发缓存未命中且启用动态取色时，在 IO 线程提取 48×48 封面并执行唯一一次原子状态更新。
 */
@Composable
internal fun rememberCommentThemePalette(
    coverUrl: String?,
    dynamicCoverAccentEnabled: Boolean
): CommentThemePalette {
    val isDark = LocalIsDarkTheme.current
    val context = LocalContext.current
    val normalizedCoverUrl = coverUrl?.trim().orEmpty()

    val syncCachedPalette = remember(normalizedCoverUrl, dynamicCoverAccentEnabled) {
        if (dynamicCoverAccentEnabled && normalizedCoverUrl.isNotBlank()) {
            resolveCachedCoverPaletteSync(normalizedCoverUrl)
        } else {
            null
        }
    }

    var asyncExtractedPalette by remember(normalizedCoverUrl, dynamicCoverAccentEnabled) {
        mutableStateOf<CoverExtractedPalette?>(null)
    }

    LaunchedEffect(normalizedCoverUrl, dynamicCoverAccentEnabled, syncCachedPalette) {
        if (!dynamicCoverAccentEnabled || normalizedCoverUrl.isBlank() || syncCachedPalette != null) {
            asyncExtractedPalette = null
            return@LaunchedEffect
        }
        val extracted = withContext(Dispatchers.IO) {
            extractCoverMeshColors(context, normalizedCoverUrl)
        }
        asyncExtractedPalette = extracted
    }

    val effectiveExtracted = syncCachedPalette ?: asyncExtractedPalette
    return remember(effectiveExtracted, isDark, dynamicCoverAccentEnabled) {
        resolveCommentThemePalette(
            extractedPalette = effectiveExtracted,
            isDark = isDark,
            dynamicCoverAccentEnabled = dynamicCoverAccentEnabled
        )
    }
}

private data class CommentStageBgCacheKey(
    val isDark: Boolean,
    val isLandscape: Boolean,
    val baseArgb: Int,
    val glowPrimaryArgb: Int,
    val glowPrimaryAlphaBits: Int,
    val glowSecondaryArgb: Int,
    val glowSecondaryAlphaBits: Int,
    val glowTertiaryArgb: Int,
    val glowTertiaryAlphaBits: Int
)

// 12 项有界 LRU 缓存（每张 64×128 ARGB/Hardware Bitmap 仅 ~32KB，总上限 ~384KB）
private val commentStageBgCache = BoundedLruCache<CommentStageBgCacheKey, ImageBitmap>(12)

private fun getOrBakeCommentStageBg(
    palette: CommentThemePalette,
    isLandscape: Boolean
): ImageBitmap {
    val baseArgb = palette.stageBaseBg.toArgb()
    val glowPrimaryArgb = palette.stageGlowPrimary.toArgb()
    val glowSecondaryArgb = palette.stageGlowSecondary.toArgb()
    val glowTertiaryArgb = palette.stageGlowTertiary.toArgb()
    val key = CommentStageBgCacheKey(
        isDark = palette.isDark,
        isLandscape = isLandscape,
        baseArgb = baseArgb,
        glowPrimaryArgb = glowPrimaryArgb,
        glowPrimaryAlphaBits = palette.stageGlowPrimaryAlpha.toBits(),
        glowSecondaryArgb = glowSecondaryArgb,
        glowSecondaryAlphaBits = palette.stageGlowSecondaryAlpha.toBits(),
        glowTertiaryArgb = glowTertiaryArgb,
        glowTertiaryAlphaBits = palette.stageGlowTertiaryAlpha.toBits()
    )
    return commentStageBgCache.getOrPut(key) {
        val bmpW = if (isLandscape) 128 else 64
        val bmpH = if (isLandscape) 64 else 128
        val w = bmpW.toFloat()
        val h = bmpH.toFloat()
        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(baseArgb)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

        if (palette.isDark) {
            if (palette.stageGlowPrimaryAlpha > 0.001f) {
                paint.shader = RadialGradient(
                    w * 0.20f,
                    h * 0.08f,
                    (w * 0.88f).coerceAtLeast(1f),
                    intArrayOf(
                        palette.stageGlowPrimary.copy(alpha = palette.stageGlowPrimaryAlpha).toArgb(),
                        0x00000000
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, paint)
            }
            if (palette.stageGlowSecondaryAlpha > 0.001f) {
                paint.shader = RadialGradient(
                    w * 0.84f,
                    h * 0.82f,
                    (w * 0.95f).coerceAtLeast(1f),
                    intArrayOf(
                        palette.stageGlowSecondary.copy(alpha = palette.stageGlowSecondaryAlpha).toArgb(),
                        0x00000000
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, paint)
            }
        } else {
            if (palette.stageGlowPrimaryAlpha > 0.001f) {
                paint.shader = RadialGradient(
                    w * 0.18f,
                    h * 0.08f,
                    (w * 0.86f).coerceAtLeast(1f),
                    intArrayOf(
                        palette.stageGlowPrimary.copy(alpha = palette.stageGlowPrimaryAlpha).toArgb(),
                        0x00000000
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, paint)
            }
            if (palette.stageGlowSecondaryAlpha > 0.001f) {
                paint.shader = RadialGradient(
                    w * 0.86f,
                    h * 0.36f,
                    (w * 0.78f).coerceAtLeast(1f),
                    intArrayOf(
                        palette.stageGlowSecondary.copy(alpha = palette.stageGlowSecondaryAlpha).toArgb(),
                        0x00000000
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, paint)
            }
            if (palette.stageGlowTertiaryAlpha > 0.001f) {
                paint.shader = RadialGradient(
                    w * 0.30f,
                    h * 0.78f,
                    (w * 0.94f).coerceAtLeast(1f),
                    intArrayOf(
                        palette.stageGlowTertiary.copy(alpha = palette.stageGlowTertiaryAlpha).toArgb(),
                        0x00000000
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, paint)
            }
        }

        val finalBitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { bitmap.copy(Bitmap.Config.HARDWARE, false) }
                .getOrNull()
                ?.also { bitmap.recycle() }
                ?: bitmap
        } else {
            bitmap
        }
        finalBitmap.asImageBitmap()
    }
}

private class CommentStageBgTransitionState(
    initialBitmap: ImageBitmap?,
    initialLandscape: Boolean
) {
    var currentBitmap by mutableStateOf(initialBitmap)
    var previousBitmap by mutableStateOf<ImageBitmap?>(null)
    var isFadingFromDefault by mutableStateOf(false)
    var lastIsLandscape: Boolean = initialLandscape
}

/**
 * 评论页三层共享动态舞台背景容器：
 * - 关闭动态取色或尚未提取到封面色时，无缝委托 [ConceptStageBackground]；
 * - 启用动态取色后，使用预烘焙 64×128 GPU Hardware Bitmap（12 项 LRU ~384KB）在三层评论间共享；
 * - 同步 0ms 缓存命中首帧直出零动效开销；仅在偶发异步回填时于 Draw-Phase 执行 220ms 轻叠化，
 *   始终保持单一容器结构，绝不销毁重建 Scaffold / LazyColumn 且零列表重组。
 */
@Composable
internal fun CommentStageBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val palette = LocalCommentThemePalette.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.screenWidthDp > configuration.screenHeightDp

    val targetDynamicBitmap = remember(palette, isLandscape) {
        if (palette.isDynamicActive) {
            getOrBakeCommentStageBg(palette = palette, isLandscape = isLandscape)
        } else {
            null
        }
    }

    val transitionState = remember {
        CommentStageBgTransitionState(
            initialBitmap = targetDynamicBitmap,
            initialLandscape = isLandscape
        )
    }
    val crossfadeAnim = remember { Animatable(1f) }

    LaunchedEffect(targetDynamicBitmap, isLandscape, reducedMotion) {
        val orientationChanged = transitionState.lastIsLandscape != isLandscape
        transitionState.lastIsLandscape = isLandscape

        if (targetDynamicBitmap == null) {
            transitionState.previousBitmap = null
            transitionState.currentBitmap = null
            transitionState.isFadingFromDefault = false
            crossfadeAnim.snapTo(1f)
            return@LaunchedEffect
        }

        val prev = transitionState.currentBitmap
        if (prev === targetDynamicBitmap) {
            transitionState.previousBitmap = null
            transitionState.isFadingFromDefault = false
            if (crossfadeAnim.value < 1f) {
                crossfadeAnim.snapTo(1f)
            }
            return@LaunchedEffect
        }

        if (reducedMotion || orientationChanged) {
            transitionState.previousBitmap = null
            transitionState.currentBitmap = targetDynamicBitmap
            transitionState.isFadingFromDefault = false
            crossfadeAnim.snapTo(1f)
            return@LaunchedEffect
        }

        if (prev == null) {
            transitionState.isFadingFromDefault = true
            transitionState.previousBitmap = null
            crossfadeAnim.snapTo(0f)
            transitionState.currentBitmap = targetDynamicBitmap
            crossfadeAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 220,
                    easing = ConceptMotion.EmphasizedDecelerate
                )
            )
            transitionState.isFadingFromDefault = false
        } else {
            transitionState.previousBitmap = prev
            crossfadeAnim.snapTo(0f)
            transitionState.currentBitmap = targetDynamicBitmap
            crossfadeAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 220,
                    easing = ConceptMotion.EmphasizedDecelerate
                )
            )
            transitionState.previousBitmap = null
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        val showBaseUnderlay = !palette.isDynamicActive ||
            transitionState.isFadingFromDefault ||
            transitionState.currentBitmap == null
        if (showBaseUnderlay) {
            ConceptStageBackground(modifier = Modifier.matchParentSize()) {}
        }
        if (palette.isDynamicActive) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawBehind {
                        val active = transitionState.currentBitmap ?: return@drawBehind
                        val previous = transitionState.previousBitmap
                        val progress = crossfadeAnim.value.coerceIn(0f, 1f)
                        val dstSize = IntSize(
                            width = size.width.roundToInt().coerceAtLeast(1),
                            height = size.height.roundToInt().coerceAtLeast(1)
                        )
                        if (previous != null && progress < 0.999f) {
                            drawImage(
                                image = previous,
                                dstSize = dstSize,
                                filterQuality = FilterQuality.Medium
                            )
                        }
                        if (progress > 0.001f) {
                            drawImage(
                                image = active,
                                dstSize = dstSize,
                                alpha = progress,
                                filterQuality = FilterQuality.Medium
                            )
                        }
                    }
            )
        }
        content()
    }
}
