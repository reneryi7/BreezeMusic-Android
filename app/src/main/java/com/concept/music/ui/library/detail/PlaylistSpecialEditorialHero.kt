package com.concept.music.ui.library

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Comment
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import com.concept.music.ui.components.DETAIL_HERO_COVER_CORNER
import com.concept.music.ui.components.DetailCenterPlayOrbButton
import com.concept.music.ui.components.DetailCoverPaletteState
import com.concept.music.ui.components.DetailExpandableInlineSearchBar
import com.concept.music.ui.components.DetailIntroAnchoredPopup
import com.concept.music.ui.components.DetailShuffleIconButton
import com.concept.music.ui.components.DetailSoftFlankPillButton
import com.concept.music.ui.components.DetailWidePrimaryPlayButton
import com.concept.music.ui.components.conceptSoftPopupShadow
import com.concept.music.ui.components.formatCompactBadgeCount
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.Playlist
import com.concept.music.data.repository.PlaylistCoverOverrideRepository
import com.concept.music.ui.components.ConceptAnchoredPopup
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptPrimaryDark
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.conceptCyanAccentColor
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable


/**
 * 从歌单曲目中提取与主封面不重复的最多 `maxCount` 张配角叠影封面，
 * 自动归一化酷狗 CDN 尺寸段与协议头，确保叠卡绝不与主封面重复撞图。
 */
internal fun collectDistinctSpecialPeekCovers(
    songs: List<com.concept.music.data.model.Song>,
    primaryCoverUrl: String,
    maxCount: Int = 2
): List<String> {
    fun dedupKey(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed
            .substringBefore('?')
            .replaceFirst(SPECIAL_COVER_SCHEME_REGEX, "")
            .replace(SPECIAL_COVER_SIZE_SEGMENT_REGEX, "/")
            .lowercase()
    }

    val seen = LinkedHashSet<String>()
    val primaryKey = dedupKey(primaryCoverUrl)
    if (primaryKey.isNotEmpty()) seen.add(primaryKey)

    val result = ArrayList<String>(maxCount)
    for (song in songs) {
        val raw = song.coverUrl.trim()
        if (raw.isEmpty()) continue
        val key = dedupKey(raw)
        if (key.isNotEmpty() && seen.add(key)) {
            result.add(raw)
            if (result.size >= maxCount) break
        }
    }
    return result
}

/**
 * 构建高精度对称贝塞尔心形路径（居中于 `center`，宽高由 `heartSize` 决定）
 */
internal fun buildSculptedHeartPath(center: Offset, heartSize: Float): Path {
    val w = heartSize
    val h = heartSize * 0.92f
    val cx = center.x
    val topY = center.y - h * 0.44f
    val bottomY = center.y + h * 0.50f
    return Path().apply {
        moveTo(cx, topY + h * 0.26f)
        cubicTo(
            cx - w * 0.04f, topY - h * 0.06f,
            cx - w * 0.52f, topY - h * 0.06f,
            cx - w * 0.50f, topY + h * 0.34f
        )
        cubicTo(
            cx - w * 0.48f, topY + h * 0.66f,
            cx - w * 0.14f, bottomY - h * 0.14f,
            cx, bottomY
        )
        cubicTo(
            cx + w * 0.14f, bottomY - h * 0.14f,
            cx + w * 0.48f, topY + h * 0.66f,
            cx + w * 0.50f, topY + h * 0.34f
        )
        cubicTo(
            cx + w * 0.52f, topY - h * 0.06f,
            cx + w * 0.04f, topY - h * 0.06f,
            cx, topY + h * 0.26f
        )
        close()
    }
}

@Composable
internal fun SpecialEditorialPeekPlate(
    coverUrl: String?,
    accentColor: Color,
    secondaryAccentColor: Color,
    cornerRadius: Dp,
    dimAlpha: Float,
    fallbackAlpha: Float,
    isDark: Boolean,
    contentAlphaProvider: () -> Float = { 1f },
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(cornerRadius)
    val peekModel = if (!coverUrl.isNullOrBlank()) {
        com.concept.music.ui.components.rememberOptimizedAsyncImageModel(
            rawUrl = coverUrl,
            sizePx = 280,
            targetCdnSize = "240"
        )
    } else null

    // 外层仅负责空间位置与同帧衰减柔影，绝不施加 alpha < 1f 避免触发离屏 FBO 裁切柔影
    Box(
        modifier = modifier
            .conceptSoftPopupShadow(
                cornerRadius = cornerRadius,
                isDark = isDark,
                ambientAlphaMultiplier = 0.72f,
                progressProvider = contentAlphaProvider
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = contentAlphaProvider().coerceIn(0f, 1f)
                }
                .clip(shape)
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            accentColor.copy(alpha = fallbackAlpha),
                            secondaryAccentColor.copy(alpha = fallbackAlpha * 0.68f)
                        )
                    )
                )
        ) {
            if (peekModel != null) {
                AsyncImage(
                    model = peekModel,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Low,
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                color = if (isDark) {
                                    Color(0xFF0C1018).copy(alpha = dimAlpha)
                                } else {
                                    Color.White.copy(alpha = dimAlpha * 0.72f)
                                }
                            )
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = if (isDark) 0.20f else 0.34f),
                                        Color.Transparent
                                    ),
                                    startY = 0f,
                                    endY = 2.dp.toPx()
                                ),
                                size = Size(size.width, 2.dp.toPx())
                            )
                        }
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = if (isDark) 0.22f else 0.36f),
                                        Color.Transparent
                                    ),
                                    startY = 0f,
                                    endY = 2.5.dp.toPx()
                                ),
                                size = Size(size.width, 2.5.dp.toPx())
                            )
                        }
                )
            }
        }
    }
}

/**
 * 「我喜欢」与「最近播放」典藏叠影封面舞台：
 * - 始终优先真实呈现 `effectiveCoverUrl` 高清封面（与点击预览 100% 一致，画面纯净无角标遮挡）；
 * - 「我喜欢」采用纵向向上退缩的 3 层典藏画廊叠卡（自定义封面时后景切为柔光琉璃板防撞色）；
 * - 「最近播放」采用水平无倾角对称时光回声叠影舞台（主封居中 + 左右各露出一枚近期曲目封面）；
 * - 空歌单或加载瞬态平滑回退至与主按钮同源配色的珊瑚绯红 / 薄荷晴青流体画布与居中雕塑徽章。
 */
@Composable
internal fun SpecialPlaylistEditorialArtwork(
    isLikedPlaylist: Boolean,
    effectiveCoverUrl: String,
    peekCoverUrls: List<String> = emptyList(),
    hasCustomCover: Boolean = false,
    dominantGlowColor: Color = Color.Unspecified,
    contentDescription: String?,
    accentColor: Color,
    secondaryAccentColor: Color,
    coverSize: Dp = 180.dp,
    canClick: Boolean = true,
    scrollOffsetProvider: () -> Int = { 0 },
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val reducedMotion = LocalReducedMotionEnabled.current

    val mainCoverModel = if (effectiveCoverUrl.isNotBlank()) {
        com.concept.music.ui.components.rememberOptimizedAsyncImageModel(
            rawUrl = effectiveCoverUrl,
            sizePx = 512,
            targetCdnSize = "400"
        )
    } else null

    val glowPrimary = if (dominantGlowColor != Color.Unspecified) dominantGlowColor else accentColor
    val effectivePeeks = if (isLikedPlaylist && hasCustomCover) emptyList() else peekCoverUrls

    val stageWidth = if (isLikedPlaylist) coverSize + 12.dp else coverSize * 1.38f
    val stageHeight = if (isLikedPlaylist) coverSize + 20.dp else coverSize + 8.dp

    Box(
        modifier = modifier
            .size(width = stageWidth, height = stageHeight)
            .drawBehind {
                // 封面主色 × 主题色柔和氛围光晕
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            glowPrimary.copy(alpha = if (isDark) 0.34f else 0.22f),
                            accentColor.copy(alpha = if (isDark) 0.16f else 0.10f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.5f, size.height * 0.56f),
                        radius = size.maxDimension * 0.72f
                    ),
                    radius = size.maxDimension * 0.72f,
                    center = Offset(size.width * 0.5f, size.height * 0.56f)
                )
            },
        contentAlignment = if (isLikedPlaylist) Alignment.BottomCenter else Alignment.Center
    ) {
        if (isLikedPlaylist) {
            // 「我喜欢」后景第 2 层典藏叠卡（顶部远景）
            val backSize = coverSize * 0.74f
            SpecialEditorialPeekPlate(
                coverUrl = effectivePeeks.getOrNull(1),
                accentColor = accentColor,
                secondaryAccentColor = secondaryAccentColor,
                cornerRadius = 21.dp,
                dimAlpha = 0.44f,
                fallbackAlpha = if (isDark) 0.26f else 0.20f,
                isDark = isDark,
                contentAlphaProvider = {
                    if (reducedMotion) 1f
                    else 1f - 0.28f * (scrollOffsetProvider().coerceIn(0, 420) / 420f).coerceIn(0f, 1f)
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .size(backSize)
                    .graphicsLayer {
                        if (!reducedMotion) {
                            val t = (scrollOffsetProvider().coerceIn(0, 420) / 420f).coerceIn(0f, 1f)
                            translationY = 7.dp.toPx() * t
                            val s = 1f - 0.05f * t
                            scaleX = s
                            scaleY = s
                        }
                    }
            )

            // 「我喜欢」后景第 1 层典藏叠卡（顶部中景）
            val midSize = coverSize * 0.87f
            SpecialEditorialPeekPlate(
                coverUrl = effectivePeeks.getOrNull(0),
                accentColor = accentColor,
                secondaryAccentColor = secondaryAccentColor,
                cornerRadius = 24.dp,
                dimAlpha = 0.24f,
                fallbackAlpha = if (isDark) 0.40f else 0.30f,
                isDark = isDark,
                contentAlphaProvider = {
                    if (reducedMotion) 1f
                    else 1f - 0.20f * (scrollOffsetProvider().coerceIn(0, 420) / 420f).coerceIn(0f, 1f)
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = 10.dp)
                    .size(midSize)
                    .graphicsLayer {
                        if (!reducedMotion) {
                            val t = (scrollOffsetProvider().coerceIn(0, 420) / 420f).coerceIn(0f, 1f)
                            translationY = 3.5.dp.toPx() * t
                            val s = 1f - 0.05f * t
                            scaleX = s
                            scaleY = s
                        }
                    }
            )
        } else {
            // 「最近播放」左右对称无倾角时光回声叠影卡（展现第 2 / 3 首近期播放封面）
            val sideSize = coverSize * 0.78f
            val sideOffset = coverSize * 0.30f

            SpecialEditorialPeekPlate(
                coverUrl = effectivePeeks.getOrNull(0),
                accentColor = accentColor,
                secondaryAccentColor = secondaryAccentColor,
                cornerRadius = 23.dp,
                dimAlpha = 0.34f,
                fallbackAlpha = if (isDark) 0.32f else 0.24f,
                isDark = isDark,
                contentAlphaProvider = {
                    if (reducedMotion) 1f
                    else 1f - 0.26f * (scrollOffsetProvider().coerceIn(0, 420) / 420f).coerceIn(0f, 1f)
                },
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(sideSize)
                    .graphicsLayer {
                        val t = if (reducedMotion) 0f else (scrollOffsetProvider().coerceIn(0, 420) / 420f).coerceIn(0f, 1f)
                        translationX = -sideOffset.toPx() + 14.dp.toPx() * t
                        val s = 1f - 0.06f * t
                        scaleX = s
                        scaleY = s
                    }
            )

            SpecialEditorialPeekPlate(
                coverUrl = effectivePeeks.getOrNull(1),
                accentColor = secondaryAccentColor,
                secondaryAccentColor = accentColor,
                cornerRadius = 23.dp,
                dimAlpha = 0.34f,
                fallbackAlpha = if (isDark) 0.28f else 0.20f,
                isDark = isDark,
                contentAlphaProvider = {
                    if (reducedMotion) 1f
                    else 1f - 0.26f * (scrollOffsetProvider().coerceIn(0, 420) / 420f).coerceIn(0f, 1f)
                },
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(sideSize)
                    .graphicsLayer {
                        val t = if (reducedMotion) 0f else (scrollOffsetProvider().coerceIn(0, 420) / 420f).coerceIn(0f, 1f)
                        translationX = sideOffset.toPx() - 14.dp.toPx() * t
                        val s = 1f - 0.06f * t
                        scaleX = s
                        scaleY = s
                    }
            )
        }

        // 前景核心主封面（外层仅缩放 + 同帧柔影，内容内层施加 alpha 渐隐，彻底根治滚动 1px 柔影硬切）
        Box(
            modifier = Modifier
                .align(if (isLikedPlaylist) Alignment.BottomCenter else Alignment.Center)
                .size(coverSize)
                .graphicsLayer {
                    if (!reducedMotion) {
                        val scrollPx = scrollOffsetProvider().coerceIn(0, 420).toFloat()
                        val t = (scrollPx / 420f).coerceIn(0f, 1f)
                        val s = 1f - 0.06f * t
                        scaleX = s
                        scaleY = s
                    }
                }
                .conceptSoftPopupShadow(
                    cornerRadius = SPECIAL_EDITORIAL_CORNER,
                    isDark = isDark,
                    ambientAlphaMultiplier = 1.28f,
                    progressProvider = {
                        if (reducedMotion) 1f
                        else 1f - 0.14f * (scrollOffsetProvider().coerceIn(0, 420) / 420f).coerceIn(0f, 1f)
                    }
                )
                .softCardClickable(
                    shape = SPECIAL_EDITORIAL_SHAPE,
                    enabled = canClick,
                    clip = false,
                    onClick = onClick
                ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (!reducedMotion) {
                            val t = (scrollOffsetProvider().coerceIn(0, 420) / 420f).coerceIn(0f, 1f)
                            alpha = 1f - 0.14f * t
                        }
                    }
                    .clip(SPECIAL_EDITORIAL_SHAPE),
                contentAlignment = Alignment.Center
            ) {
            // 基底流体渐变画布（加载瞬态过渡 & 空歌单时的精美默认封面，配色与「播放全部」按钮 100% 同源）
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val center = Offset(w * 0.5f, h * 0.5f)

                if (isLikedPlaylist) {
                    drawRect(
                        brush = Brush.linearGradient(
                            colorStops = arrayOf(
                                0.00f to accentColor,
                                0.52f to secondaryAccentColor,
                                1.00f to Color(0xFF881337)
                            ),
                            start = Offset(0f, 0f),
                            end = Offset(w, h)
                        )
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFFFFD6CE).copy(alpha = 0.56f),
                                Color.Transparent
                            ),
                            center = Offset(w * 0.20f, h * 0.18f),
                            radius = w * 0.62f
                        ),
                        radius = w * 0.62f,
                        center = Offset(w * 0.20f, h * 0.18f)
                    )
                    if (mainCoverModel == null) {
                        val heartCenter = Offset(center.x, center.y + h * 0.02f)
                        val outerHeart = buildSculptedHeartPath(heartCenter, w * 0.48f)
                        val innerHeart = buildSculptedHeartPath(heartCenter, w * 0.39f)
                        translate(left = 0f, top = 5.dp.toPx()) {
                            drawPath(path = innerHeart, color = Color(0xFF5A0B24).copy(alpha = 0.30f))
                        }
                        drawPath(path = outerHeart, color = Color.White.copy(alpha = 0.24f))
                        drawPath(
                            path = innerHeart,
                            brush = Brush.linearGradient(
                                colors = listOf(Color.White.copy(alpha = 0.98f), Color(0xFFFFE4E6).copy(alpha = 0.90f)),
                                start = Offset(center.x - w * 0.2f, center.y - h * 0.2f),
                                end = Offset(center.x + w * 0.2f, center.y + h * 0.2f)
                            )
                        )
                    }
                } else {
                    drawRect(
                        brush = Brush.linearGradient(
                            colorStops = arrayOf(
                                0.00f to accentColor,
                                0.52f to secondaryAccentColor,
                                1.00f to Color(0xFF0F3B6C)
                            ),
                            start = Offset(0f, 0f),
                            end = Offset(w, h)
                        )
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFFCCFBF1).copy(alpha = 0.52f),
                                Color.Transparent
                            ),
                            center = Offset(w * 0.20f, h * 0.18f),
                            radius = w * 0.62f
                        ),
                        radius = w * 0.62f,
                        center = Offset(w * 0.20f, h * 0.18f)
                    )
                    if (mainCoverModel == null) {
                        val dialR = w * 0.22f
                        drawCircle(
                            color = Color.White.copy(alpha = 0.22f),
                            radius = dialR * 1.24f,
                            center = center
                        )
                        drawArc(
                            color = Color.White.copy(alpha = 0.92f),
                            startAngle = -120f,
                            sweepAngle = 290f,
                            useCenter = false,
                            topLeft = Offset(center.x - dialR, center.y - dialR),
                            size = Size(dialR * 2f, dialR * 2f),
                            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                        )
                        drawLine(
                            color = Color.White,
                            start = center,
                            end = Offset(center.x, center.y - dialR * 0.52f),
                            strokeWidth = 3.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        drawLine(
                            color = Color(0xFFE0F2FE),
                            start = center,
                            end = Offset(center.x + dialR * 0.42f, center.y + dialR * 0.24f),
                            strokeWidth = 2.6.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }
            }

            // 真实封面图片层（只要 effectiveCoverUrl 非空即完整纯净呈现，无角标遮挡）
            if (mainCoverModel != null) {
                AsyncImage(
                    model = mainCoverModel,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithContent {
                            drawContent()
                            // 斜向柔光晶体光泽
                            drawRect(
                                brush = Brush.linearGradient(
                                    colorStops = arrayOf(
                                        0.00f to Color.White.copy(alpha = 0.14f),
                                        0.28f to Color.White.copy(alpha = 0.02f),
                                        0.64f to Color.Transparent,
                                        1.00f to Color.Black.copy(alpha = 0.10f)
                                    ),
                                    start = Offset.Zero,
                                    end = Offset(size.width, size.height)
                                )
                            )
                            // 顶部极轻晶体高光边线（无硬边框）
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(Color.White.copy(alpha = 0.28f), Color.Transparent),
                                    startY = 0f,
                                    endY = 2.8.dp.toPx()
                                ),
                                size = Size(size.width, 2.8.dp.toPx())
                            )
                        }
                )
            }
            }
        }
    }
}

/**
 * 「我喜欢」与「最近播放」专属精修双键操作栏（删除分享，保留播放全部 + 纯图标随机播放）
 */
@Composable
internal fun SpecialPlaylistActionBar(
    accentColor: Color,
    secondaryAccentColor: Color,
    songCount: Int,
    isInlineReorderMode: Boolean = false,
    onPlayAll: () -> Unit,
    onShufflePlay: (() -> Unit)? = null,
    buttonHeight: Dp = 48.dp,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    Row(
        modifier = modifier
            .widthIn(max = 316.dp)
            .fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DetailWidePrimaryPlayButton(
            label = com.concept.music.util.breezeText("播放全部", "Play All"),
            accentColor = accentColor,
            secondaryAccentColor = secondaryAccentColor,
            enabled = songCount > 0 && !isInlineReorderMode,
            height = buttonHeight,
            onClick = onPlayAll,
            modifier = Modifier.weight(1f)
        )
        if (onShufflePlay != null) {
            DetailShuffleIconButton(
                enabled = songCount > 0 && !isInlineReorderMode,
                tint = accentColor,
                containerColor = accentColor.copy(alpha = if (isDark) 0.20f else 0.13f),
                size = buttonHeight,
                onClick = onShufflePlay
            )
        }
    }
}

/**
 * 「我喜欢」与「最近播放」典藏叠影页头：
 * - 居中 `180.dp` 真实高清主封 + 叠影景深卡组（「我喜欢」纵向典藏叠卡 / 「最近播放」水平对称回声叠影），画面纯净无角标遮挡；
 * - 仅保留左上角顶栏标识，页面主体零重复大标题、零重复曲目数；
 * - 下方直接衔接精修「播放全部 + 纯图标随机」双键栏（已删除分享按钮）。
 */
@Composable
internal fun PlaylistSpecialEditorialHeaderCard(
    playlist: Playlist?,
    effectiveCoverUrl: String = playlist?.coverUrl.orEmpty(),
    peekCoverUrls: List<String> = emptyList(),
    hasCustomCover: Boolean = false,
    palette: DetailCoverPaletteState? = null,
    songCount: Int,
    canEditCover: Boolean = false,
    isInlineReorderMode: Boolean = false,
    scrollOffsetProvider: () -> Int = { 0 },
    onPlayAll: () -> Unit,
    onShufflePlay: (() -> Unit)? = null,
    onCoverClick: () -> Unit = {}
) {
    val isLikedPlaylist = playlist?.id == "like" || playlist?.isLiked == true
    val accentColor = if (isLikedPlaylist) ConceptCoralAccent else ConceptMintAccent
    val secondaryAccentColor = if (isLikedPlaylist) Color(0xFFE11D48) else Color(0xFF0EA5E9)
    val dominantGlowColor = palette?.dominant?.value ?: accentColor

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp)
            .padding(top = 6.dp, bottom = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SpecialPlaylistEditorialArtwork(
            isLikedPlaylist = isLikedPlaylist,
            effectiveCoverUrl = effectiveCoverUrl,
            peekCoverUrls = peekCoverUrls,
            hasCustomCover = hasCustomCover,
            dominantGlowColor = dominantGlowColor,
            contentDescription = playlist?.title,
            accentColor = accentColor,
            secondaryAccentColor = secondaryAccentColor,
            coverSize = 180.dp,
            canClick = effectiveCoverUrl.isNotBlank() || canEditCover,
            scrollOffsetProvider = scrollOffsetProvider,
            onClick = onCoverClick
        )

        Spacer(modifier = Modifier.height(22.dp))

        SpecialPlaylistActionBar(
            accentColor = accentColor,
            secondaryAccentColor = secondaryAccentColor,
            songCount = songCount,
            isInlineReorderMode = isInlineReorderMode,
            onPlayAll = onPlayAll,
            onShufflePlay = onShufflePlay,
            buttonHeight = 48.dp
        )

        Spacer(modifier = Modifier.height(16.dp))
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
        )
    }
}

@Composable
internal fun PlaylistSideHeroPane(
    playlist: Playlist?,
    effectiveCoverUrl: String,
    peekCoverUrls: List<String> = emptyList(),
    hasCustomCover: Boolean = false,
    songCount: Int,
    totalDurationLabel: String = "",
    commentCount: Int = 0,
    isExternal: Boolean,
    isCustomCreated: Boolean = false,
    canEditCover: Boolean = false,
    isInlineReorderMode: Boolean = false,
    palette: DetailCoverPaletteState? = null,
    onPlayAll: () -> Unit,
    onShufflePlay: (() -> Unit)? = null,
    onCommentsClick: (() -> Unit)? = null,
    onCollectClick: () -> Unit,
    onEditMetaClick: () -> Unit = {},
    onCoverClick: () -> Unit
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val adaptiveInfo = LocalConceptAdaptiveInfo.current
    var showIntroPopup by remember(playlist?.id) { mutableStateOf(false) }
    val sideIntroPopupWidth = minOf(272.dp, (adaptiveInfo.widthDp.dp - 64.dp).coerceAtLeast(220.dp))
    val isLikedPlaylist = playlist?.id == "like" || playlist?.isLiked == true
    val isHistoryPlaylist = playlist?.id == "history"
    val isOrdinaryPlaylist = !isLikedPlaylist && !isHistoryPlaylist
    val accentColor = when {
        isLikedPlaylist -> ConceptCoralAccent
        isHistoryPlaylist -> ConceptMintAccent
        else -> palette?.dominant?.value ?: ConceptPrimary
    }
    val secondaryAccentColor = when {
        isLikedPlaylist -> Color(0xFFE11D48)
        isHistoryPlaylist -> Color(0xFF0EA5E9)
        else -> palette?.secondary?.value ?: accentColor
    }
    val gradientColors = listOf(accentColor, ConceptPrimaryDark)
    val localCoverFile = remember(effectiveCoverUrl) {
        PlaylistCoverOverrideRepository.resolveVerifiedManagedCoverFile(context, effectiveCoverUrl)
    }
    val localCoverRequest = remember(context, localCoverFile) {
        localCoverFile?.let { file ->
            coil.request.ImageRequest.Builder(context)
                .data(file)
                .memoryCacheKey("playlist_local_cover_${file.absolutePath}_${file.lastModified()}_280")
                .size(280, 280)
                .precision(coil.size.Precision.INEXACT)
                .allowHardware(android.os.Build.VERSION.SDK_INT < 34)
                .crossfade(false)
                .build()
        }
    }
    val heroBgBrush = remember(gradientColors) { Brush.linearGradient(colors = gradientColors) }

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = conceptFloatingCardColor(),
        modifier = Modifier
            .width(320.dp)
            .fillMaxHeight()
            .padding(bottom = 96.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (!isOrdinaryPlaylist) {
                // 平板双栏：「我喜欢」/「最近播放」统一采用真实主封叠影舞台 + 精修双键
                Spacer(modifier = Modifier.height(6.dp))
                SpecialPlaylistEditorialArtwork(
                    isLikedPlaylist = isLikedPlaylist,
                    effectiveCoverUrl = effectiveCoverUrl,
                    peekCoverUrls = peekCoverUrls,
                    hasCustomCover = hasCustomCover,
                    dominantGlowColor = palette?.dominant?.value ?: accentColor,
                    contentDescription = playlist?.title,
                    accentColor = accentColor,
                    secondaryAccentColor = secondaryAccentColor,
                    coverSize = 172.dp,
                    canClick = effectiveCoverUrl.isNotBlank() || canEditCover,
                    onClick = onCoverClick
                )
                if (songCount > 0) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = if (totalDurationLabel.isNotEmpty()) "共 $songCount 首 · $totalDurationLabel" else "共 $songCount 首曲目",
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = accentColor,
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        )
                    )
                }
                Spacer(modifier = Modifier.height(18.dp))
                SpecialPlaylistActionBar(
                    accentColor = accentColor,
                    secondaryAccentColor = secondaryAccentColor,
                    songCount = songCount,
                    isInlineReorderMode = isInlineReorderMode,
                    onPlayAll = onPlayAll,
                    onShufflePlay = onShufflePlay,
                    buttonHeight = 46.dp
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(172.dp)
                        .conceptSoftPopupShadow(
                            cornerRadius = DETAIL_HERO_COVER_CORNER,
                            isDark = isDark,
                            ambientAlphaMultiplier = 1.05f
                        )
                        .clip(RoundedCornerShape(DETAIL_HERO_COVER_CORNER))
                        .background(heroBgBrush)
                        .softCardClickable(
                            shape = RoundedCornerShape(DETAIL_HERO_COVER_CORNER),
                            enabled = effectiveCoverUrl.isNotBlank() || canEditCover,
                            onClick = onCoverClick
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    val heroCoverModel = localCoverRequest ?: com.concept.music.ui.components.rememberOptimizedAsyncImageModel(
                        rawUrl = effectiveCoverUrl,
                        sizePx = 280,
                        targetCdnSize = "240"
                    )
                    if (heroCoverModel != null) {
                        AsyncImage(
                            model = heroCoverModel,
                            contentDescription = playlist?.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(64.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = playlist?.title ?: "精选歌单",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 20.sp
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
                if (!playlist?.creatorName.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = playlist!!.creatorName,
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
                if (songCount > 0) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (totalDurationLabel.isNotEmpty()) "共 $songCount 首 · $totalDurationLabel" else "共 $songCount 首曲目",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = accentColor,
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        )
                    )
                }

                if (!playlist?.description.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .softClickable { showIntroPopup = !showIntroPopup }
                                .padding(horizontal = 6.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = playlist!!.description.trim().replace("\n", " "),
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = "查看歌单简介",
                                tint = accentColor.copy(alpha = 0.85f),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        DetailIntroAnchoredPopup(
                            expanded = showIntroPopup,
                            title = playlist!!.title,
                            metaLine = playlist.creatorName,
                            introText = playlist.description,
                            accentColor = accentColor,
                            anchorOffsetY = 30.dp,
                            popupWidth = sideIntroPopupWidth,
                            onDismiss = { showIntroPopup = false }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                PlaylistHeroActionDock(
                    playlist = playlist,
                    accentColor = accentColor,
                    secondaryAccentColor = secondaryAccentColor,
                    songCount = songCount,
                    commentCount = commentCount,
                    isExternal = isExternal,
                    isCustomCreated = isCustomCreated,
                    isInlineReorderMode = isInlineReorderMode,
                    onPlayAll = onPlayAll,
                    onCommentsClick = onCommentsClick,
                    onCollectClick = onCollectClick,
                    onEditMetaClick = onEditMetaClick
                )
            }
        }
    }
}
