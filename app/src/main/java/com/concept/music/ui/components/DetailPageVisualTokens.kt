package com.concept.music.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.isActive
import com.concept.music.data.model.Song
import com.concept.music.ui.theme.*
import java.util.Locale

/**
 * 全站独立详情页统一圆角与布局规范 Token
 */
internal val DETAIL_HERO_COVER_CORNER: Dp = 20.dp
internal val DETAIL_ACTION_PILL_HEIGHT: Dp = 40.dp

/**
 * 复用 `CoverPaletteExtractor` 已有 0ms OKLab 内存缓存色，为歌单/专辑/歌手/榜单等独立详情页提取柔和氛围主色：
 * - 命中 LRU 缓存时首帧同步即得，零闪烁；
 * - 未命中时后台异步抽取 64x64 缩略图，避免阻塞主线程与列表首帧绘制；
 * - 返回 `State<Color>` 供 `Modifier.drawBehind` 延迟在绘制阶段读取，零重组开销。
 */
@Composable
internal fun rememberDetailAmbientAccentColor(
    coverUrl: String?,
    fallbackColor: Color = ConceptPrimary
): State<Color> {
    val context = LocalContext.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val normalizedKey = coverUrl?.trim().orEmpty()

    var targetAccent by remember(normalizedKey, fallbackColor) {
        val syncPalette = if (normalizedKey.isNotEmpty()) {
            resolveCachedCoverPaletteSync(normalizedKey)
        } else null
        mutableStateOf(syncPalette?.dominantAccent ?: fallbackColor)
    }

    LaunchedEffect(normalizedKey, fallbackColor) {
        if (normalizedKey.isEmpty()) {
            targetAccent = fallbackColor
            return@LaunchedEffect
        }
        val syncPalette = resolveCachedCoverPaletteSync(normalizedKey)
        if (syncPalette != null) {
            targetAccent = syncPalette.dominantAccent
            return@LaunchedEffect
        }
        val extracted = extractCoverMeshColors(context, normalizedKey)
        targetAccent = extracted?.dominantAccent ?: fallbackColor
    }

    return animateColorAsState(
        targetValue = targetAccent,
        animationSpec = tween(durationMillis = if (reducedMotion) 80 else 280),
        label = "detailAmbientAccentColor"
    )
}

/**
 * 独立详情页零开销顶部封面氛围晕染（纯 `drawBehind` 垂直+径向渐变，禁用模糊与空转帧，满血 120Hz）：
 * - 在绘制阶段延迟读取 `accentColorState.value`，切色动画全程零布局重组；
 * - 顶部柔和渲染后自然消融进页面原生背景色。
 */
internal fun Modifier.detailAmbientHeaderWash(
    accentColorState: State<Color>,
    isDark: Boolean,
    maxHeightDp: Dp = 320.dp
): Modifier = this.drawWithCache {
    val accent = accentColorState.value
    val washHeight = minOf(size.height, maxHeightDp.toPx()).coerceAtLeast(1f)
    val washSize = androidx.compose.ui.geometry.Size(size.width, washHeight)
    val topAlpha = if (isDark) 0.24f else 0.14f
    val midAlpha = if (isDark) 0.09f else 0.05f
    val verticalBrush = Brush.verticalGradient(
        colorStops = arrayOf(
            0.0f to accent.copy(alpha = topAlpha),
            0.52f to accent.copy(alpha = midAlpha),
            1.0f to Color.Transparent
        ),
        startY = 0f,
        endY = washHeight
    )
    val radialBrush = Brush.radialGradient(
        colors = listOf(
            accent.copy(alpha = if (isDark) 0.14f else 0.08f),
            Color.Transparent
        ),
        center = Offset(size.width * 0.26f, washHeight * 0.24f),
        radius = maxOf(size.width * 0.68f, washHeight * 0.85f)
    )
    onDrawBehind {
        drawRect(brush = verticalBrush, size = washSize)
        drawRect(brush = radialBrush, size = washSize)
    }
}

/**
 * 根据强调色亮度自动计算高对比度前景文字/图标色（亮色/浅米白封面强调色切换为深炭色，保证 WCAG 高对比可读性）
 */
internal fun resolveContrastInkOnAccent(accentColor: Color): Color =
    if (accentColor.luminance() > 0.46f) Color(0xFF0E141B) else Color.White

/**
 * 统一规范的主「播放全部」全圆角胶囊按钮
 */
@Composable
internal fun DetailPrimaryPlayAllPill(
    label: String = "播放全部",
    accentColor: Color = ConceptPrimary,
    enabled: Boolean = true,
    height: Dp = DETAIL_ACTION_PILL_HEIGHT,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = if (enabled) accentColor else accentColor.copy(alpha = 0.35f)
    val contentInk = resolveContrastInkOnAccent(accentColor)
    Surface(
        shape = CircleShape,
        color = containerColor,
        contentColor = contentInk,
        modifier = modifier
            .height(height)
            .softCardClickable(
                shape = CircleShape,
                enabled = enabled,
                onClick = onClick
            )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = contentInk,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                color = contentInk,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.ExtraBold,
                softWrap = false,
                maxLines = 1
            )
        }
    }
}

/**
 * 统一规范的纯 UI 图标圆形「随机播放」按钮（无文字标签）
 */
@Composable
internal fun DetailShuffleIconButton(
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    containerColor: Color = conceptElevatedSurfaceColor(),
    size: Dp = DETAIL_ACTION_PILL_HEIGHT,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val effectiveTint = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
    Surface(
        shape = CircleShape,
        color = containerColor,
        modifier = modifier
            .size(size)
            .softCardClickable(
                shape = CircleShape,
                enabled = enabled,
                onClick = onClick
            )
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Rounded.Shuffle,
                contentDescription = "随机播放",
                tint = effectiveTint,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

/**
 * 统一规范的纯 UI 图标圆形主播放按钮（用于榜单头部右上等开放布局）
 */
@Composable
internal fun DetailCircularPlayButton(
    accentColor: Color = ConceptPrimary,
    enabled: Boolean = true,
    size: Dp = 42.dp,
    contentDescription: String = "播放全部",
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = if (enabled) accentColor else accentColor.copy(alpha = 0.35f)
    val contentInk = resolveContrastInkOnAccent(accentColor)
    Surface(
        shape = CircleShape,
        color = containerColor,
        contentColor = contentInk,
        modifier = modifier
            .size(size)
            .softCardClickable(
                shape = CircleShape,
                enabled = enabled,
                onClick = onClick
            )
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = contentDescription,
                tint = contentInk,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

/**
 * 统一规范的次级圆形/胶囊动作按钮（用于收藏 / 评论计数 / 分享 / 编辑，支持纯图标或图标+短数字）
 */
@Composable
internal fun DetailSecondaryActionPill(
    icon: ImageVector,
    label: String? = null,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    containerColor: Color = conceptElevatedSurfaceColor(),
    enabled: Boolean = true,
    height: Dp = DETAIL_ACTION_PILL_HEIGHT,
    contentDescription: String = label.orEmpty(),
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val effectiveTint = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    val iconOnly = label.isNullOrBlank()
    Surface(
        shape = CircleShape,
        color = containerColor,
        modifier = modifier
            .then(if (iconOnly) Modifier.size(height) else Modifier.height(height))
            .softCardClickable(
                shape = CircleShape,
                enabled = enabled,
                onClick = onClick
            )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (iconOnly) 0.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = effectiveTint,
                modifier = Modifier.size(18.dp)
            )
            if (!iconOnly) {
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = label!!,
                    color = effectiveTint,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    softWrap = false,
                    maxLines = 1,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
                )
            }
        }
    }
}

/**
 * 按需展开的轻搜索条：默认收起释放首屏 ~60dp 曲目展示空间，点击搜索图标双向丝滑展开/收起
 * （采用单次测量 GPU 裁剪 `ConceptSmoothCollapsible`，将 [topSpacing] 纳入折叠内部同步缩放，
 * 并在收起瞬间释放输入焦点，彻底消除收起抖动、软键盘抢帧与末帧间距跳变）
 */
@Composable
internal fun DetailExpandableInlineSearchBar(
    visible: Boolean,
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    topSpacing: Dp = 8.dp
) {
    val focusManager = LocalFocusManager.current
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    LaunchedEffect(visible) {
        if (!visible) {
            focusManager.clearFocus(force = false)
        }
    }

    com.concept.music.ui.theme.ConceptSmoothCollapsible(
        expanded = visible,
        modifier = modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = topSpacing)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = conceptElevatedSurfaceColor(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = subText,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text(
                                text = placeholder,
                                color = subText.copy(alpha = 0.72f),
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = onQueryChange,
                            singleLine = true,
                            textStyle = TextStyle(
                                color = primaryText,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            cursorBrush = SolidColor(ConceptPrimary),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    IconButton(
                        onClick = {
                            if (query.isNotEmpty()) {
                                onQueryChange("")
                            } else {
                                onCollapse()
                            }
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = if (query.isNotEmpty()) "清除搜索" else "收起搜索",
                            tint = subText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * 格式化曲目列表总时长文案（例如 `42 分钟` / `1 小时 15 分`），无有效时长时返回空串
 */
internal fun formatSongsTotalDurationLabel(songs: List<Song>): String {
    val totalMs = songs.sumOf { it.durationMs.coerceAtLeast(0L) }
    val totalMin = (totalMs / 60_000L).toInt()
    if (totalMin <= 0) return ""
    val hours = totalMin / 60
    val mins = totalMin % 60
    return when {
        hours > 0 && mins > 0 -> "${hours}小时${mins}分"
        hours > 0 -> "${hours}小时"
        else -> "${mins}分钟"
    }
}

/**
 * 格式化单曲时长（`mm:ss`）
 */
internal fun formatTrackDurationShort(durationMs: Long): String {
    if (durationMs <= 0L) return ""
    val totalSec = (durationMs / 1000L).toInt()
    val min = totalSec / 60
    val sec = totalSec % 60
    return String.format(Locale.US, "%02d:%02d", min, sec)
}

/**
 * 紧凑格式化评论总数标签（供歌单/专辑 Hero 评论按钮角标展示）
 */
internal fun formatCompactBadgeCount(count: Int): String = when {
    count <= 0 -> ""
    count >= 100_000 -> "${count / 10_000}w+"
    count >= 10_000 -> String.format(Locale.US, "%.1fw", count / 10_000f)
    count >= 1_000 -> String.format(Locale.US, "%.1fk", count / 1_000f)
    else -> count.toString()
}

/**
 * 详情页多色封面色板状态（供沉浸式歌单头、专辑炫彩唱片及标题区渐变在绘制阶段零重组读取）
 */
@Stable
internal class DetailCoverPaletteState(
    val dominant: State<Color>,
    val secondary: State<Color>,
    val tertiary: State<Color>,
    val immersiveTop: State<Color>,
    val immersiveBottom: State<Color>
)

@Composable
internal fun rememberDetailCoverPalette(
    coverUrl: String?,
    fallbackDominant: Color = ConceptPrimary,
    fallbackSecondary: Color = ConceptCyanAccent,
    fallbackTertiary: Color = ConceptVioletAccent
): DetailCoverPaletteState {
    val context = LocalContext.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val normalizedKey = coverUrl?.trim().orEmpty()

    var targetPalette by remember(normalizedKey, fallbackDominant, fallbackSecondary, fallbackTertiary) {
        val sync = if (normalizedKey.isNotEmpty()) resolveCachedCoverPaletteSync(normalizedKey) else null
        mutableStateOf(sync)
    }

    LaunchedEffect(normalizedKey, fallbackDominant, fallbackSecondary, fallbackTertiary) {
        if (normalizedKey.isEmpty()) {
            targetPalette = null
            return@LaunchedEffect
        }
        val sync = resolveCachedCoverPaletteSync(normalizedKey)
        if (sync != null) {
            targetPalette = sync
            return@LaunchedEffect
        }
        targetPalette = extractCoverMeshColors(context, normalizedKey)
    }

    val animMs = if (reducedMotion) 80 else 280
    val dominant = animateColorAsState(
        targetValue = targetPalette?.dominantAccent ?: fallbackDominant,
        animationSpec = tween(animMs),
        label = "detailPaletteDominant"
    )
    val secondary = animateColorAsState(
        targetValue = targetPalette?.secondaryAccent ?: fallbackSecondary,
        animationSpec = tween(animMs),
        label = "detailPaletteSecondary"
    )
    val tertiary = animateColorAsState(
        targetValue = targetPalette?.tertiaryAccent ?: fallbackTertiary,
        animationSpec = tween(animMs),
        label = "detailPaletteTertiary"
    )
    val immersiveTop = animateColorAsState(
        targetValue = targetPalette?.immersiveTopColor ?: fallbackDominant,
        animationSpec = tween(animMs),
        label = "detailPaletteImmersiveTop"
    )
    val immersiveBottom = animateColorAsState(
        targetValue = targetPalette?.immersiveBottomColor ?: fallbackDominant,
        animationSpec = tween(animMs),
        label = "detailPaletteImmersiveBottom"
    )

    return remember(dominant, secondary, tertiary, immersiveTop, immersiveBottom) {
        DetailCoverPaletteState(
            dominant = dominant,
            secondary = secondary,
            tertiary = tertiary,
            immersiveTop = immersiveTop,
            immersiveBottom = immersiveBottom
        )
    }
}

/**
 * 左上角滚动渐显 + 宽度解耦连续丝滑跑马灯标题（歌单/专辑/每日推荐共用）：
 * - 封面尚在视野内时完全隐身（`visible = false`）；下滑后以零重组 `graphicsLayer` 柔顺上浮淡显；
 * - 通过 `rememberTextMeasurer` 单次测量单行文本自然宽度，并以帧驱动偏移在 `drawWithContent` 绘制期平移，
 *   彻底解耦容器可用宽度变化：当右侧 `[▶ 播放]` 胶囊平滑展开或收拢挤占标题宽度时，跑马灯滚动相位 100% 连续不跳回原点；
 * - 仅在可见且发生真实溢出或处于滚动回正期间启用微面积 `Offscreen` + `DstIn` 边缘羽化，后台/遮挡/减弱动效严格 0 FPS。
 */
@Composable
internal fun DetailScrollRevealedMarqueeTitle(
    title: String,
    visible: Boolean,
    color: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current
    val isScreenActive = rememberIsScreenActiveAndVisible()
    val density = LocalDensity.current
    val revealProgressState = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (reducedMotion) 90 else 220,
            easing = ConceptMotion.EmphasizedDecelerate
        ),
        label = "detailTopBarMarqueeReveal"
    )

    val measureStyle = MaterialTheme.typography.titleMedium.copy(
        fontWeight = FontWeight.ExtraBold,
        fontSize = 17.sp,
        textMotion = TextMotion.Animated
    )
    val textMeasurer = rememberTextMeasurer()
    val textLayoutResult = remember(title, measureStyle.fontSize, measureStyle.fontWeight, density) {
        textMeasurer.measure(
            text = title,
            style = measureStyle,
            maxLines = 1,
            softWrap = false
        )
    }
    val textWidthPx = textLayoutResult.size.width
    val textHeightDp = with(density) { textLayoutResult.size.height.coerceAtLeast(1).toDp() }
    val gapPx = with(density) { 36.dp.toPx() }
    val velocityPxPerSec = with(density) { 30.dp.toPx() }

    var viewportWidthPx by remember { mutableIntStateOf(0) }
    var scrollOffsetPx by remember(title) { mutableFloatStateOf(0f) }

    val isOverflowing by remember(textWidthPx) {
        derivedStateOf { viewportWidthPx > 0 && textWidthPx > viewportWidthPx + 1 }
    }
    val shouldScroll = visible && isOverflowing && isScreenActive && !isCoveredByGlobalOverlay && !reducedMotion

    LaunchedEffect(title, shouldScroll) {
        val cycle = textWidthPx + gapPx
        if (!shouldScroll) {
            if (scrollOffsetPx > 0.5f) {
                if (visible && !reducedMotion && cycle > 0f) {
                    val target = if (scrollOffsetPx > cycle * 0.65f) cycle else 0f
                    val settleAnim = Animatable(scrollOffsetPx)
                    settleAnim.animateTo(
                        targetValue = target,
                        animationSpec = tween(
                            durationMillis = 240,
                            easing = ConceptMotion.EmphasizedDecelerate
                        )
                    ) {
                        scrollOffsetPx = if (value >= cycle) 0f else value
                    }
                }
                scrollOffsetPx = 0f
            }
            return@LaunchedEffect
        }
        if (cycle <= 0f) return@LaunchedEffect
        // 仅当从原点静止起步时停顿 850ms；右侧播放按钮展开缩窄容器时不停顿、不归零
        if (scrollOffsetPx < 0.5f) {
            kotlinx.coroutines.delay(850L)
        }
        while (isActive) {
            var lastFrameNanos = 0L
            while (isActive && scrollOffsetPx < cycle) {
                withFrameNanos { frameNanos ->
                    if (lastFrameNanos != 0L) {
                        val dtSec = ((frameNanos - lastFrameNanos).coerceIn(0L, 64_000_000L)) / 1_000_000_000f
                        scrollOffsetPx += velocityPxPerSec * dtSec
                    }
                    lastFrameNanos = frameNanos
                }
            }
            scrollOffsetPx = 0f
            kotlinx.coroutines.delay(1500L)
        }
    }

    LaunchedEffect(visible) {
        if (!visible) {
            kotlinx.coroutines.delay(240L)
            if (revealProgressState.value < 0.01f) {
                scrollOffsetPx = 0f
            }
        }
    }

    Box(
        modifier = modifier
            .heightIn(min = textHeightDp)
            .onSizeChanged { sz ->
                if (sz.width != viewportWidthPx) {
                    viewportWidthPx = sz.width
                }
            }
            .semantics { text = AnnotatedString(title) }
            .graphicsLayer {
                val p = revealProgressState.value.coerceIn(0f, 1f)
                alpha = p
                translationY = if (reducedMotion) 0f else (1f - p) * 10.dp.toPx()
                val needsEdgeMask = p > 0.01f && (textWidthPx > size.width + 1f || scrollOffsetPx > 0.5f)
                compositingStrategy = if (needsEdgeMask) {
                    CompositingStrategy.Offscreen
                } else {
                    CompositingStrategy.Auto
                }
            }
            .drawWithContent {
                val width = size.width
                val height = size.height
                if (width <= 1f || height <= 1f || title.isEmpty()) return@drawWithContent
                val offset = scrollOffsetPx
                val cycle = textWidthPx + gapPx
                val y = ((height - textLayoutResult.size.height) / 2f).coerceAtLeast(0f)

                clipRect(left = 0f, top = 0f, right = width, bottom = height) {
                    drawText(
                        textLayoutResult = textLayoutResult,
                        color = color,
                        topLeft = Offset(-offset, y)
                    )
                    if (offset > 0.5f && (-offset + cycle) < width) {
                        drawText(
                            textLayoutResult = textLayoutResult,
                            color = color,
                            topLeft = Offset(-offset + cycle, y)
                        )
                    }
                }

                val maxLeftFadePx = minOf(12.dp.toPx(), width * 0.14f)
                val leftFadeFraction = (offset / maxLeftFadePx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                val leftFadePx = maxLeftFadePx * leftFadeFraction
                if (leftFadePx > 0.5f) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, Color.Black),
                            startX = 0f,
                            endX = leftFadePx
                        ),
                        topLeft = Offset.Zero,
                        size = androidx.compose.ui.geometry.Size(leftFadePx, height),
                        blendMode = BlendMode.DstIn
                    )
                }

                val overflowPx = (textWidthPx - width).coerceAtLeast(0f)
                val maxRightFadePx = minOf(18.dp.toPx(), width * 0.22f)
                val rightFadeFraction = if (offset > 0.5f) {
                    1f
                } else {
                    (overflowPx / maxRightFadePx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                }
                val rightFadePx = maxRightFadePx * rightFadeFraction
                if (rightFadePx > 0.5f) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Black, Color.Transparent),
                            startX = width - rightFadePx,
                            endX = width
                        ),
                        topLeft = Offset(width - rightFadePx, 0f),
                        size = androidx.compose.ui.geometry.Size(rightFadePx, height),
                        blendMode = BlendMode.DstIn
                    )
                }
            }
    )
}

/**
 * 详情页顶栏折叠播放胶囊（歌单/专辑/每日推荐共享）：
 * - 以右侧为锚点执行临界阻尼平滑横向展开/收拢 + 轻柔缩放淡入，配合宽幅解耦的 `DetailScrollRevealedMarqueeTitle`
 *   实现「标题顺滑让位、跑马灯连续不跳回原点」的自然联动。
 */
@Composable
internal fun DetailTopBarCollapsedPlayPill(
    visible: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "播放全部",
    label: String = "播放"
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val enterMs = if (reducedMotion) 90 else 240
    val exitMs = if (reducedMotion) 80 else 190
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = expandHorizontally(
            animationSpec = tween(durationMillis = enterMs, easing = ConceptMotion.EmphasizedDecelerate),
            expandFrom = Alignment.End
        ) + fadeIn(
            animationSpec = tween(
                durationMillis = if (reducedMotion) 80 else 180,
                delayMillis = if (reducedMotion) 0 else 35,
                easing = ConceptMotion.EmphasizedDecelerate
            )
        ) + scaleIn(
            initialScale = if (reducedMotion) 1f else 0.88f,
            transformOrigin = TransformOrigin(1f, 0.5f),
            animationSpec = tween(durationMillis = enterMs, easing = ConceptMotion.EmphasizedDecelerate)
        ),
        exit = shrinkHorizontally(
            animationSpec = tween(durationMillis = exitMs, easing = ConceptMotion.EmphasizedAccelerate),
            shrinkTowards = Alignment.End
        ) + fadeOut(
            animationSpec = tween(durationMillis = if (reducedMotion) 70 else 130, easing = ConceptMotion.EmphasizedAccelerate)
        ) + scaleOut(
            targetScale = if (reducedMotion) 1f else 0.88f,
            transformOrigin = TransformOrigin(1f, 0.5f),
            animationSpec = tween(durationMillis = exitMs, easing = ConceptMotion.EmphasizedAccelerate)
        )
    ) {
        val miniInk = resolveContrastInkOnAccent(accentColor)
        Surface(
            shape = CircleShape,
            color = accentColor,
            modifier = Modifier
                .padding(end = 4.dp)
                .softCardClickable(shape = CircleShape, onClick = onClick)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.5.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = contentDescription,
                    tint = miniInk,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(3.dp))
                Text(
                    text = label,
                    color = miniInk,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

/**
 * 详情页定宽向下延申简介浮窗（歌单 / 专辑共用）：
 * - 基于无框双层柔影 `ConceptAnchoredPopup`，宽度固定不变，正文区随文字长度自然向下延申并在超长时平滑滚动；
 * - 绝不触发布局重排或顶动上方封面。
 */
@Composable
internal fun DetailIntroAnchoredPopup(
    expanded: Boolean,
    title: String,
    metaLine: String,
    introText: String,
    accentColor: Color,
    anchorOffsetY: Dp,
    popupWidth: Dp,
    onDismiss: () -> Unit
) {
    ConceptAnchoredPopup(
        expanded = expanded,
        onDismissRequest = onDismiss,
        width = popupWidth,
        alignment = Alignment.TopCenter,
        anchorOffsetY = anchorOffsetY,
        transformOrigin = TransformOrigin(0.5f, 0.04f),
        cornerRadius = 20.dp
    ) { requestAnimatedDismiss ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 14.5.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = { requestAnimatedDismiss(null) },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭简介",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            if (metaLine.isNotBlank()) {
                Text(
                    text = metaLine,
                    color = accentColor,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
            )
            Spacer(modifier = Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = introText.trim(),
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                        fontSize = 13.sp,
                        lineHeight = 21.sp
                    )
                )
            }
        }
    }
}

/**
 * 方案 A 居中主角圆形播放键（54~56dp 主题色微柔光大圆键）：
 * 用于歌单页左·中·右对称排布的视觉重心，内置柔和双层投影、渐变质感光泽与对比度自适应前景。
 */
@Composable
internal fun DetailCenterPlayOrbButton(
    accentColor: Color,
    secondaryAccentColor: Color = accentColor,
    enabled: Boolean = true,
    size: Dp = 54.dp,
    contentDescription: String = "播放全部",
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val haptic = LocalHapticFeedback.current
    val contentInk = resolveContrastInkOnAccent(accentColor)
    val gradientEnd = remember(accentColor, secondaryAccentColor) {
        lerp(accentColor, secondaryAccentColor, 0.34f)
    }
    val playBrush = remember(accentColor, gradientEnd, enabled) {
        val alpha = if (enabled) 1f else 0.38f
        Brush.linearGradient(
            colors = listOf(accentColor.copy(alpha = alpha), gradientEnd.copy(alpha = alpha))
        )
    }
    val haloAlpha = if (enabled) (if (isDark) 0.40f else 0.28f) else 0f

    Box(
        modifier = modifier
            .size(size)
            .softCardClickable(
                shape = CircleShape,
                enabled = enabled,
                clip = false
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .drawWithCache {
                if (haloAlpha <= 0f) {
                    onDrawBehind {}
                } else {
                    val haloCenter = Offset(this.size.width * 0.5f, this.size.height * 0.56f)
                    val haloRadius = (this.size.maxDimension * 0.90f).coerceAtLeast(1f)
                    val haloBrush = Brush.radialGradient(
                        colors = listOf(accentColor.copy(alpha = haloAlpha), Color.Transparent),
                        center = haloCenter,
                        radius = haloRadius
                    )
                    onDrawBehind {
                        drawCircle(
                            brush = haloBrush,
                            radius = haloRadius,
                            center = haloCenter
                        )
                    }
                }
            }
            .conceptSoftPopupShadow(
                cornerRadius = size / 2,
                isDark = isDark,
                ambientAlphaMultiplier = if (enabled) 0.92f else 0.25f
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(playBrush),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = contentDescription,
                tint = contentInk,
                modifier = Modifier.size(size * 0.52f)
            )
        }
    }
}

/**
 * 方案 A 左右侧翼柔和轻胶囊按钮（无框浅雾底托 + 图标与精炼短字横向居中排布）：
 * 用于歌单页左右对称的「收藏 / 编辑歌单」与「评论」，以及专辑页右侧「评论」。
 */
@Composable
internal fun DetailSoftFlankPillButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    containerColor: Color,
    enabled: Boolean = true,
    height: Dp = 42.dp,
    iconSize: Dp = 17.5.dp,
    fontSize: androidx.compose.ui.unit.TextUnit = 13.sp,
    horizontalPadding: Dp = 14.dp,
    iconSpacing: Dp = 6.dp,
    contentDescription: String = label,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val effectiveTint = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
    val effectiveBg = if (enabled) containerColor else containerColor.copy(alpha = 0.5f)
    Surface(
        shape = CircleShape,
        color = effectiveBg,
        shadowElevation = 0.dp,
        modifier = modifier
            .height(height)
            .softCardClickable(
                shape = CircleShape,
                enabled = enabled,
                onClick = onClick
            )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = horizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = effectiveTint,
                modifier = Modifier.size(iconSize)
            )
            Spacer(modifier = Modifier.width(iconSpacing))
            Text(
                text = label,
                color = effectiveTint,
                fontSize = fontSize,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")
            )
        }
    }
}

/**
 * 方案 A 舒展主题色渐变主播放大胶囊（用于专辑页 1.35:1 双键布局及无云端评论的纯本地自建歌单）
 */
@Composable
internal fun DetailWidePrimaryPlayButton(
    label: String = "播放全部",
    accentColor: Color,
    secondaryAccentColor: Color = accentColor,
    enabled: Boolean = true,
    height: Dp = 46.dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val haptic = LocalHapticFeedback.current
    val contentInk = resolveContrastInkOnAccent(accentColor)
    val gradientEnd = remember(accentColor, secondaryAccentColor) {
        lerp(accentColor, secondaryAccentColor, 0.32f)
    }
    val playBrush = remember(accentColor, gradientEnd, enabled) {
        val alpha = if (enabled) 1f else 0.38f
        Brush.linearGradient(
            colors = listOf(accentColor.copy(alpha = alpha), gradientEnd.copy(alpha = alpha))
        )
    }

    Box(
        modifier = modifier
            .height(height)
            .softCardClickable(
                shape = CircleShape,
                enabled = enabled,
                clip = false
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .conceptSoftPopupShadow(
                cornerRadius = height / 2,
                isDark = isDark,
                ambientAlphaMultiplier = if (enabled) 0.85f else 0.25f
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(playBrush),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = contentInk,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = label,
                    color = contentInk,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}
