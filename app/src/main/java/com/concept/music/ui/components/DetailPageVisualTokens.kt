package com.concept.music.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.data.model.Song
import com.concept.music.ui.theme.*
import java.util.Locale

/**
 * 全站独立详情页统一圆角与布局规范 Token
 */
internal val DETAIL_HERO_COVER_CORNER: Dp = 20.dp
internal val DETAIL_ACTION_PILL_CORNER: Dp = 14.dp
internal val DETAIL_ACTION_PILL_HEIGHT: Dp = 38.dp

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
): Modifier = this.drawBehind {
    val accent = accentColorState.value
    val washHeight = minOf(size.height, maxHeightDp.toPx()).coerceAtLeast(1f)
    val topAlpha = if (isDark) 0.24f else 0.14f
    val midAlpha = if (isDark) 0.09f else 0.05f
    drawRect(
        brush = Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to accent.copy(alpha = topAlpha),
                0.52f to accent.copy(alpha = midAlpha),
                1.0f to Color.Transparent
            ),
            startY = 0f,
            endY = washHeight
        ),
        size = androidx.compose.ui.geometry.Size(size.width, washHeight)
    )
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(
                accent.copy(alpha = if (isDark) 0.14f else 0.08f),
                Color.Transparent
            ),
            center = Offset(size.width * 0.26f, washHeight * 0.24f),
            radius = maxOf(size.width * 0.68f, washHeight * 0.85f)
        ),
        size = androidx.compose.ui.geometry.Size(size.width, washHeight)
    )
}

/**
 * 根据强调色亮度自动计算高对比度前景文字/图标色（亮色/浅米白封面强调色切换为深炭色，保证 WCAG 高对比可读性）
 */
internal fun resolveContrastInkOnAccent(accentColor: Color): Color =
    if (accentColor.luminance() > 0.46f) Color(0xFF0E141B) else Color.White

/**
 * 统一规范的主「播放全部」胶囊按钮
 */
@Composable
internal fun DetailPrimaryPlayAllPill(
    label: String = "播放全部",
    accentColor: Color = ConceptPrimary,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = if (enabled) accentColor else accentColor.copy(alpha = 0.35f)
    val contentInk = resolveContrastInkOnAccent(accentColor)
    Surface(
        shape = RoundedCornerShape(DETAIL_ACTION_PILL_CORNER),
        color = containerColor,
        contentColor = contentInk,
        modifier = modifier
            .height(DETAIL_ACTION_PILL_HEIGHT)
            .softCardClickable(
                shape = RoundedCornerShape(DETAIL_ACTION_PILL_CORNER),
                enabled = enabled,
                onClick = onClick
            )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = contentInk,
                modifier = Modifier.size(19.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                color = contentInk,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                softWrap = false,
                maxLines = 1
            )
        }
    }
}

/**
 * 统一规范的次级轻量胶囊按钮（用于随机播放 / 下一首插队 / 收藏 / 评论计数 / 分享）
 */
@Composable
internal fun DetailSecondaryActionPill(
    icon: ImageVector,
    label: String? = null,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    containerColor: Color = conceptElevatedSurfaceColor(),
    enabled: Boolean = true,
    contentDescription: String = label.orEmpty(),
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val effectiveTint = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    Surface(
        shape = RoundedCornerShape(DETAIL_ACTION_PILL_CORNER),
        color = containerColor,
        modifier = modifier
            .height(DETAIL_ACTION_PILL_HEIGHT)
            .softCardClickable(
                shape = RoundedCornerShape(DETAIL_ACTION_PILL_CORNER),
                enabled = enabled,
                onClick = onClick
            )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (label.isNullOrBlank()) 10.dp else 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = effectiveTint,
                modifier = Modifier.size(17.dp)
            )
            if (!label.isNullOrBlank()) {
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = label,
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
 * 按需展开的轻搜索条：默认收起释放首屏 ~60dp 曲目展示空间，点击搜索图标丝滑展开
 */
@Composable
internal fun DetailExpandableInlineSearchBar(
    visible: Boolean,
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(tween(180)) + fadeIn(tween(150)),
        exit = shrinkVertically(tween(150)) + fadeOut(tween(120)),
        modifier = modifier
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
