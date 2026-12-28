package com.concept.music.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowOutward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.BuildConfig
import com.concept.music.data.kugou.normalizeSpecialPlaylistSort
import com.concept.music.data.kugou.sortScenePlaylistEntries
import com.concept.music.data.model.DiscoverCurationTab
import com.concept.music.data.model.PlaylistItem
import com.concept.music.data.model.PlaylistTagItem
import com.concept.music.data.model.SceneCategoryItem
import com.concept.music.data.model.ScenePlaylistEntry
import com.concept.music.data.model.SceneSubTagItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.ThemePlaylistItem
import com.concept.music.ui.components.SongItemRow
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.rememberProgressiveSongList
import com.concept.music.ui.theme.CategoryL2SwipeController
import com.concept.music.ui.theme.ConceptAmberAccent
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.applyDirectionalMotionBlur
import com.concept.music.ui.theme.computeSoftCategoryBlurPx
import com.concept.music.ui.theme.conceptCyanAccentColor
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt


/**
 * 精选歌单全部分类宫格抽屉（支持「最近使用」快捷回切 + 复用 ConceptAnimatedOverlaySheet 零 DialogWindow 规范）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DiscoverPlaylistTagPickerSheet(
    tags: List<PlaylistTagItem>,
    selectedTagId: Int,
    recentTagIds: List<Int> = emptyList(),
    onSelectTag: (PlaylistTagItem) -> Unit,
    onDismissStart: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val haptic = LocalHapticFeedback.current
    val adaptive = LocalConceptAdaptiveInfo.current
    val useCentered = adaptive.isLargeScreenDevice && adaptive.isLandscapeWindow
    val accent = discoverCurationTabAccent(DiscoverCurationTab.PLAYLISTS)
    val sheetShape = if (useCentered) RoundedCornerShape(26.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val recentTags = remember(tags, recentTagIds) {
        if (recentTagIds.isEmpty()) emptyList()
        else recentTagIds.mapNotNull { id -> tags.firstOrNull { it.id == id } }
    }
    val groupedTags = remember(tags) {
        tags.groupBy { it.category.ifBlank { "热门" } }
    }

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        onDismissStart = onDismissStart,
        isLandscape = useCentered,
        zIndex = 80f
    ) {
        Surface(
            shape = sheetShape,
            color = conceptSheetContainerColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 0.dp,
            modifier = (if (useCentered) {
                Modifier
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .heightIn(max = 540.dp)
            } else {
                Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .heightIn(max = 540.dp)
            }).clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetVerticalDragGesture()
                        .padding(top = 8.dp, bottom = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.size(width = 40.dp, height = 4.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
                    ) {}
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetVerticalDragGesture()
                        .padding(bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "全部分类",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold)
                    )
                    IconButton(onClick = { requestDismiss() }) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭")
                    }
                }
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(bottom = 20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (recentTags.isNotEmpty()) {
                        item(key = "discover_tag_group_recent") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "最近使用",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accent
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    recentTags.forEach { tag ->
                                        val selected = tag.id == selectedTagId
                                        val chipShape = RoundedCornerShape(12.dp)
                                        Surface(
                                            shape = chipShape,
                                            color = if (selected) accent.copy(alpha = if (isDark) 0.22f else 0.15f) else conceptElevatedSurfaceColor(),
                                            shadowElevation = 0.dp,
                                            modifier = Modifier.softCardClickable(shape = chipShape) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSelectTag(tag)
                                                requestDismiss()
                                            }
                                        ) {
                                            Text(
                                                text = tag.name,
                                                fontSize = 12.5.sp,
                                                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                                                color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    groupedTags.forEach { (cat, list) ->
                        item(key = "discover_tag_group_$cat") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = cat,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "${list.size}",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 11.sp,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
                                    )
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    list.forEach { tag ->
                                        val selected = tag.id == selectedTagId
                                        val chipShape = RoundedCornerShape(12.dp)
                                        Surface(
                                            shape = chipShape,
                                            color = if (selected) accent.copy(alpha = if (isDark) 0.20f else 0.14f) else conceptElevatedSurfaceColor(),
                                            shadowElevation = 0.dp,
                                            modifier = Modifier.softCardClickable(shape = chipShape) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSelectTag(tag)
                                                requestDismiss()
                                            }
                                        ) {
                                            Text(
                                                text = tag.name,
                                                fontSize = 12.5.sp,
                                                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                                                color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}


/**
 * 官方主题歌单曲目抽屉（缓存退场前数据防闪灭 + 渐进式曲目列表 + 队列源追踪）
 */
@Composable
internal fun DiscoverThemePlaylistSongsSheet(
    theme: ThemePlaylistItem,
    songs: List<Song>,
    loading: Boolean,
    currentSong: Song?,
    onPlaySong: (Song, List<Song>) -> Unit,
    onSongMoreClick: (Song) -> Unit,
    onSearchKeyword: (String) -> Unit,
    onDismissStart: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val adaptive = LocalConceptAdaptiveInfo.current
    val useCentered = adaptive.isLargeScreenDevice && adaptive.isLandscapeWindow
    val accent = discoverCurationTabAccent(DiscoverCurationTab.PLAYLISTS)
    val sheetShape = if (useCentered) RoundedCornerShape(26.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        onDismissStart = onDismissStart,
        isLandscape = useCentered,
        zIndex = 80f
    ) {
        Surface(
            shape = sheetShape,
            color = conceptSheetContainerColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 0.dp,
            modifier = (if (useCentered) {
                Modifier
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .wrapContentHeight()
            } else {
                Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .wrapContentHeight()
            }).clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetVerticalDragGesture()
                        .padding(top = 8.dp, bottom = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.size(width = 40.dp, height = 4.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
                    ) {}
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetVerticalDragGesture(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = theme.title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subtitleLine = listOfNotNull(
                            theme.tag.takeIf { it.isNotBlank() },
                            songs.size.takeIf { it > 0 }?.let { "${it} 首" }
                        ).joinToString(" · ")
                        if (subtitleLine.isNotBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = subtitleLine,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 11.5.sp,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (songs.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                onPlaySong(songs.first(), songs)
                                requestDismiss()
                            },
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accent,
                                contentColor = Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 13.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("播放全部", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    IconButton(onClick = { requestDismiss() }) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭")
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                when {
                    loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(260.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                color = accent,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    songs.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(240.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("暂无可播曲目", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(modifier = Modifier.height(12.dp))
                                FilledTonalButton(
                                    onClick = {
                                        requestDismiss()
                                        onSearchKeyword(theme.title)
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = accent.copy(alpha = if (isDark) 0.18f else 0.12f),
                                        contentColor = accent
                                    )
                                ) {
                                    Text("搜索试听", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    else -> {
                        val themeListState = rememberLazyListState()
                        val displayedSongs by rememberProgressiveSongList(
                            sourceSongs = songs,
                            listState = themeListState,
                            resetKey = theme.id,
                            initialBatchSize = 12,
                            microBatchSize = 8
                        )
                        val latestSongs by rememberUpdatedState(songs)
                        val curId = currentSong?.id
                        val curHash = currentSong?.hash.orEmpty()
                        LazyColumn(
                            state = themeListState,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            contentPadding = PaddingValues(bottom = 16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 240.dp, max = 440.dp)
                        ) {
                            itemsIndexed(
                                items = displayedSongs,
                                key = { idx, s -> "theme_song_${s.id}_${s.hash}_$idx" },
                                contentType = { _, _ -> "song_row" }
                            ) { idx, song ->
                                SongItemRow(
                                    song = song,
                                    orderIndex = idx + 1,
                                    isPlaying = curId != null && (
                                        curId == song.id ||
                                            (curHash.isNotEmpty() && curHash.equals(song.hash, ignoreCase = true))
                                        ),
                                    onClick = {
                                        onPlaySong(song, latestSongs)
                                        requestDismiss()
                                    },
                                    onMoreClick = { onSongMoreClick(song) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 灵感歌单底部分页状态栏（无边框轻量排版，加载中显示微进度圈，失败支持点击重试）
 */
@Composable
internal fun DiscoverCurationLoadMoreFooter(
    loadingMore: Boolean,
    hasMore: Boolean,
    failed: Boolean,
    loadedCount: Int,
    totalCount: Int = 0,
    accent: Color,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        when {
            loadingMore -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(vertical = 8.dp)
                ) {
                    CircularProgressIndicator(
                        color = accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (totalCount > loadedCount) {
                            "正在加载更多歌单（$loadedCount/$totalCount）..."
                        } else {
                            "正在加载更多歌单..."
                        },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            fontFeatureSettings = "tnum"
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            failed && hasMore -> {
                FilledTonalButton(
                    onClick = onLoadMore,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = accent.copy(alpha = if (isDark) 0.18f else 0.12f),
                        contentColor = accent
                    )
                ) {
                    Text("加载更多失败，点击重试", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            hasMore -> {
                val shape = RoundedCornerShape(14.dp)
                Surface(
                    shape = shape,
                    color = conceptElevatedSurfaceColor(),
                    shadowElevation = 0.dp,
                    modifier = Modifier.softCardClickable(shape = shape, onClick = onLoadMore)
                ) {
                    Text(
                        text = if (totalCount > loadedCount) {
                            "加载更多（已加载 $loadedCount / $totalCount）"
                        } else {
                            "加载更多歌单"
                        },
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
            }
            loadedCount > 0 -> {
                Text(
                    text = "已展示全部 $loadedCount 张歌单",
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 11.5.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
        }
    }
}

/**
 * 「全部场景专区」视觉封面网格抽屉（零 DialogWindow、无边框、`shadowElevation = 0.dp`）
 */
@Composable
internal fun DiscoverSceneCategoryPickerSheet(
    scenes: List<SceneCategoryItem>,
    selectedSceneId: String,
    accent: Color,
    onSelectScene: (SceneCategoryItem) -> Unit,
    onDismissStart: () -> Unit,
    onDismiss: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val adaptive = LocalConceptAdaptiveInfo.current
    val useCentered = adaptive.isLargeScreenDevice && adaptive.isLandscapeWindow
    val columns = if (adaptive.isLargeScreenDevice) 3 else 2
    val rows = remember(scenes, columns) { scenes.chunked(columns) }
    val sheetShape = if (useCentered) RoundedCornerShape(26.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        onDismissStart = onDismissStart,
        isLandscape = useCentered,
        zIndex = 80f
    ) {
        Surface(
            shape = sheetShape,
            color = conceptSheetContainerColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 0.dp,
            modifier = (if (useCentered) {
                Modifier
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
            } else {
                Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .heightIn(max = 580.dp)
            }).clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetVerticalDragGesture()
                        .padding(top = 8.dp, bottom = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.size(width = 40.dp, height = 4.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
                    ) {}
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetVerticalDragGesture()
                        .padding(bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "全部场景专区",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold)
                        )
                        if (scenes.isNotEmpty()) {
                            Text(
                                text = "${scenes.size} 个",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 1.dp)
                            )
                        }
                    }
                    IconButton(onClick = { requestDismiss() }) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭")
                    }
                }
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    itemsIndexed(
                        items = rows,
                        key = { idx, row -> "scene_picker_row_${idx}_${row.firstOrNull()?.id.orEmpty()}" },
                        contentType = { _, _ -> "scene_picker_row" }
                    ) { _, rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowItems.forEach { scene ->
                                val selected = scene.id == selectedSceneId
                                val shape = RoundedCornerShape(18.dp)
                                val fallbackBrush = remember(scene.name) {
                                    Brush.linearGradient(sceneAtmosphereGradientColors(scene.name))
                                }
                                val coverModel = rememberOptimizedAsyncImageModel(
                                    rawUrl = scene.coverUrl,
                                    sizePx = 360,
                                    targetCdnSize = "400"
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(1.48f)
                                        .clip(shape)
                                        .background(fallbackBrush)
                                        .softCardClickable(shape = shape) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onSelectScene(scene)
                                            requestDismiss()
                                        }
                                ) {
                                    if (coverModel != null) {
                                        AsyncImage(
                                            model = coverModel,
                                            contentDescription = scene.name,
                                            contentScale = ContentScale.Crop,
                                            filterQuality = FilterQuality.Low,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Headphones,
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = 0.28f),
                                            modifier = Modifier
                                                .align(Alignment.Center)
                                                .size(32.dp)
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(PREVIEW_GALLERY_SCRIM_BRUSH)
                                    )
                                    if (selected) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(8.dp)
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(accent),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "已选中",
                                                tint = Color.White,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    } else if (scene.viewCountText.isNotBlank()) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(8.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(Color.Black.copy(alpha = 0.36f))
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = scene.viewCountText,
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontSize = 9.5.sp,
                                                    fontFeatureSettings = "tnum"
                                                ),
                                                color = Color.White.copy(alpha = 0.92f),
                                                maxLines = 1
                                            )
                                        }
                                    }
                                    Column(
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .fillMaxWidth()
                                            .padding(horizontal = 11.dp, vertical = 9.dp)
                                    ) {
                                        Text(
                                            text = scene.name,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (scene.subtitle.isNotBlank()) {
                                            Text(
                                                text = scene.subtitle,
                                                fontSize = 10.8.sp,
                                                color = Color.White.copy(alpha = 0.84f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                            repeat(columns - rowItems.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 「选择细分场景」结构化分组抽屉（按官方 `groupName` 归组展示清洗后的二级分类，短列表自适应高度）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DiscoverSceneSubTagPickerSheet(
    sceneName: String,
    subTags: List<SceneSubTagItem>,
    selectedSubTagId: Int,
    hasOfficialAllPool: Boolean,
    accent: Color,
    onSelectSubTag: (Int) -> Unit,
    onDismissStart: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val haptic = LocalHapticFeedback.current
    val adaptive = LocalConceptAdaptiveInfo.current
    val useCentered = adaptive.isLargeScreenDevice && adaptive.isLandscapeWindow
    val sheetShape = if (useCentered) RoundedCornerShape(26.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val grouped = remember(subTags) {
        val hasAnyNamedGroup = subTags.any { it.groupName.isNotBlank() }
        if (!hasAnyNamedGroup) {
            listOf("" to subTags)
        } else {
            val map = LinkedHashMap<String, MutableList<SceneSubTagItem>>()
            subTags.forEach { tag ->
                val group = tag.groupName.ifBlank { "精选细分" }
                map.getOrPut(group) { ArrayList() }.add(tag)
            }
            map.entries.map { it.key to it.value.toList() }
        }
    }

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        onDismissStart = onDismissStart,
        isLandscape = useCentered,
        zIndex = 80f
    ) {
        Surface(
            shape = sheetShape,
            color = conceptSheetContainerColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 0.dp,
            modifier = (if (useCentered) {
                Modifier
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .widthIn(max = 540.dp)
                    .fillMaxWidth()
                    .wrapContentHeight()
                    .heightIn(max = 520.dp)
            } else {
                Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .wrapContentHeight()
                    .heightIn(max = 520.dp)
            }).clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetVerticalDragGesture()
                        .padding(top = 8.dp, bottom = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.size(width = 40.dp, height = 4.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
                    ) {}
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetVerticalDragGesture()
                        .padding(bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (sceneName.isNotBlank()) "$sceneName · 细分分类" else "选择细分分类",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { requestDismiss() }) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭")
                    }
                }
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(bottom = 20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    item(key = "scene_sub_picker_all") {
                        val isAll = selectedSubTagId == 0
                        val allShape = RoundedCornerShape(14.dp)
                        Surface(
                            shape = allShape,
                            color = if (isAll) accent.copy(alpha = if (isDark) 0.22f else 0.14f) else conceptElevatedSurfaceColor(),
                            shadowElevation = 0.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .softCardClickable(shape = allShape) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelectSubTag(0)
                                    requestDismiss()
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "全部歌单",
                                        fontSize = 13.5.sp,
                                        fontWeight = if (isAll) FontWeight.ExtraBold else FontWeight.SemiBold,
                                        color = if (isAll) accent else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (hasOfficialAllPool) "优先汇聚官方精选总池与全部分类" else "轮询汇聚本专区全部 ${subTags.size} 个细分分类",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontSize = 11.sp,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (isAll) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "已选中",
                                        tint = accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    grouped.forEach { (groupTitle, list) ->
                        item(key = "scene_sub_group_${groupTitle.ifBlank { "flat" }}") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (groupTitle.isNotBlank()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = groupTitle,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = "${list.size}",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 11.sp,
                                                fontFeatureSettings = "tnum"
                                            ),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
                                        )
                                    }
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    list.forEach { tag ->
                                        val selected = tag.tagId == selectedSubTagId
                                        val chipShape = RoundedCornerShape(12.dp)
                                        Surface(
                                            shape = chipShape,
                                            color = if (selected) accent.copy(alpha = if (isDark) 0.22f else 0.14f) else conceptElevatedSurfaceColor(),
                                            shadowElevation = 0.dp,
                                            modifier = Modifier.softCardClickable(shape = chipShape) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSelectSubTag(tag.tagId)
                                                requestDismiss()
                                            }
                                        ) {
                                            Text(
                                                text = tag.name,
                                                fontSize = 12.6.sp,
                                                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                                                color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.5.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
