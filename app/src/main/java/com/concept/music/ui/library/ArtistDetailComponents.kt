package com.concept.music.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.AlbumItem
import com.concept.music.data.model.ArtistItem
import com.concept.music.data.model.Song
import com.concept.music.ui.components.DetailExpandableInlineSearchBar
import com.concept.music.ui.components.DetailPrimaryPlayAllPill
import com.concept.music.ui.components.DetailSecondaryActionPill
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.theme.ConceptAmberAccent
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable

@Composable
internal fun ArtistSongsToolbarSection(
    selectedTab: Int,
    songSearchQuery: String,
    onSongSearchQueryChange: (String) -> Unit,
    searchExpanded: Boolean = false,
    onSearchExpandedChange: (Boolean) -> Unit = {},
    filteredSongs: List<Song>,
    sortMethod: String,
    onPlayAll: () -> Unit,
    onShufflePlay: (() -> Unit)? = null,
    onQueueNextAll: (() -> Unit)? = null,
    onSelectSort: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            LazyRow(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item(key = "art_play") {
                    DetailPrimaryPlayAllPill(
                        label = "播放全部",
                        accentColor = ConceptPrimary,
                        enabled = filteredSongs.isNotEmpty(),
                        onClick = onPlayAll
                    )
                }
                if (onShufflePlay != null) {
                    item(key = "art_shuffle") {
                        DetailSecondaryActionPill(
                            icon = Icons.Rounded.Shuffle,
                            label = "随机",
                            enabled = filteredSongs.isNotEmpty(),
                            onClick = onShufflePlay
                        )
                    }
                }
                if (onQueueNextAll != null) {
                    item(key = "art_queue") {
                        DetailSecondaryActionPill(
                            icon = Icons.AutoMirrored.Rounded.QueueMusic,
                            label = "插队",
                            enabled = filteredSongs.isNotEmpty(),
                            onClick = onQueueNextAll
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val searchActive = searchExpanded || songSearchQuery.isNotBlank()
                Surface(
                    shape = RoundedCornerShape(11.dp),
                    color = if (searchActive) ConceptPrimary.copy(alpha = 0.14f) else conceptFloatingCardColor(),
                    modifier = Modifier
                        .size(34.dp)
                        .softCardClickable(shape = RoundedCornerShape(11.dp)) {
                            if (searchExpanded) {
                                onSongSearchQueryChange("")
                                onSearchExpandedChange(false)
                            } else {
                                onSearchExpandedChange(true)
                            }
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "搜索单曲",
                            tint = if (searchActive) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                val artistSortTabs = remember {
                    listOf(
                        ConceptCategoryTabItem("hot", "最热", accentColor = ConceptPrimary),
                        ConceptCategoryTabItem("new", "最新", accentColor = ConceptPrimary)
                    )
                }
                ConceptSlidingCategoryTabs(
                    tabs = artistSortTabs,
                    selectedKey = sortMethod,
                    onSelectTab = onSelectSort,
                    itemSpacing = 12.dp,
                    fontSize = 13.sp,
                    indicatorWidth = 14.dp,
                    fillWidth = false
                )
            }
        }

        DetailExpandableInlineSearchBar(
            visible = searchExpanded,
            query = songSearchQuery,
            placeholder = "搜索单曲或专辑名称...",
            onQueryChange = onSongSearchQueryChange,
            onCollapse = {
                onSongSearchQueryChange("")
                onSearchExpandedChange(false)
            }
        )
    }
}

@Composable
internal fun ArtistEncyclopediaSection(
    selectedTab: Int,
    artist: ArtistItem?,
    songs: List<Song>
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .width(3.5.dp)
                    .height(16.dp)
                    .clip(CircleShape)
                    .background(ConceptVioletAccent)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "艺人档案",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "歌手姓名：${artist?.name ?: "未知"}",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
            )

            if (songs.isNotEmpty()) {
                val topWorks = songs.take(3).joinToString(" / ") { "《${it.title}》" }
                Text(
                    text = "代表作品：$topWorks",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = ConceptPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }
        }

        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
        )

        val fullIntro = artist?.intro?.trim().orEmpty()
        if (fullIntro.isBlank()) {
            Text(
                text = "暂无该歌手的详细百科介绍。",
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
        } else {
            val paragraphs = fullIntro.split("\n", "\r\n")
                .map { it.trim() }
                .filter { it.isNotBlank() }
            paragraphs.forEach { para ->
                Text(
                    text = para,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                        lineHeight = 24.sp,
                        fontSize = 14.5.sp
                    )
                )
            }
        }
    }
}

/**
 * 歌手专辑列表行
 */
@Composable
internal fun ArtistAlbumRow(
    album: AlbumItem,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .softClickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(60.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                val albumCoverModel = rememberOptimizedAsyncImageModel(rawUrl = album.coverUrl, sizePx = 156, targetCdnSize = "150")
                if (albumCoverModel != null) {
                    AsyncImage(
                        model = albumCoverModel,
                        contentDescription = album.name,
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.Low,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Album,
                        contentDescription = null,
                        tint = ConceptAmberAccent,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = album.name,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                val metaParts = buildList {
                    if (album.publishDate.isNotBlank()) add(album.publishDate)
                    if (album.songCount > 1) add("${album.songCount} 首")
                    if (album.company.isNotBlank()) add(album.company)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(ConceptAmberAccent)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (metaParts.isNotEmpty()) metaParts.joinToString(" · ") else album.artist,
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = "查看专辑",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(start = 76.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
        )
    }
}
