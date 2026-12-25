package com.concept.music.ui.library

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Comment
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.kugou.fetchResourceComments
import com.concept.music.data.model.AlbumItem
import com.concept.music.data.model.CommentTargetType
import com.concept.music.data.model.Song
import com.concept.music.data.vip.VipManager
import com.concept.music.ui.components.*
import com.concept.music.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val albumSessionCache = com.concept.music.util.BoundedLruCache<String, Pair<AlbumItem?, List<Song>>>(30)
private val albumCommentCountSessionCache = com.concept.music.util.BoundedLruCache<String, Int>(48)

private enum class AlbumSortMode(val label: String) {
    TRACK_ORDER("默认曲序"),
    TITLE_AZ("歌名 A-Z"),
    DURATION_DESC("时长最长")
}

private fun Song.albumSelectionKey(): String = "${id}_${hash}"

@Composable
fun AlbumDetailScreen(
    albumId: String,
    onBack: () -> Unit,
    onSongClick: (Song, List<Song>) -> Unit,
    onShufflePlay: ((List<Song>) -> Unit)? = null,
    onPlayNextBatch: ((List<Song>) -> Unit)? = null,
    onAddNextPlay: ((Song) -> Unit)? = null,
    onArtistClick: ((Song) -> Unit)? = null,
    currentSong: Song? = null,
    onSongMoreClick: (Song) -> Unit = {},
    onOpenAlbumComments: ((albumId: String, title: String, subtitle: String, coverUrl: String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val isDark = LocalIsDarkTheme.current
    val coroutineScope = rememberCoroutineScope()
    val adaptiveInfo = LocalConceptAdaptiveInfo.current
    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current

    val cachedPair = remember(albumId) { albumSessionCache[albumId] }
    var album by remember(albumId) { mutableStateOf<AlbumItem?>(cachedPair?.first) }
    var songs by remember(albumId) { mutableStateOf<List<Song>>(cachedPair?.second ?: emptyList()) }
    var loading by remember(albumId) { mutableStateOf(cachedPair == null) }
    var error by remember { mutableStateOf<String?>(null) }
    var albumCommentCount by remember(albumId) {
        mutableIntStateOf(albumCommentCountSessionCache[albumId] ?: 0)
    }

    var isIntroExpanded by remember { mutableStateOf(false) }
    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var sortMode by remember { mutableStateOf(AlbumSortMode.TRACK_ORDER) }
    var isMultiSelectMode by remember { mutableStateOf(false) }
    var selectedSongKeys by remember { mutableStateOf(setOf<String>()) }
    var showAlbumCoverPreview by remember { mutableStateOf(false) }

    BackHandler(enabled = (isMultiSelectMode || searchExpanded) && !isCoveredByGlobalOverlay) {
        when {
            isMultiSelectMode -> {
                isMultiSelectMode = false
                selectedSongKeys = emptySet()
            }
            searchExpanded -> {
                searchQuery = ""
                searchExpanded = false
            }
        }
    }

    fun loadData() {
        coroutineScope.launch {
            loading = true
            error = null
            try {
                val (resolvedAlbum, enrichedSongs) = withContext(Dispatchers.IO) {
                    val (detail, rawSongs) = coroutineScope {
                        val detailDef = async { runCatching { VipManager.music.albumDetail(albumId) }.getOrNull() }
                        val songsDef = async { runCatching { VipManager.music.albumSongs(albumId) }.getOrDefault(emptyList()) }
                        detailDef.await() to songsDef.await()
                    }
                    val firstSong = rawSongs.firstOrNull()
                    val resolved = when {
                        detail != null -> detail.copy(
                            name = detail.name.takeIf { it.isNotBlank() && it != "精选专辑" }
                                ?: firstSong?.album?.takeIf { it.isNotBlank() && it != "单曲" }
                                ?: detail.name.ifBlank { "精选专辑" },
                            artist = detail.artist.takeIf { it.isNotBlank() && it != "群星" && it != "未知歌手" }
                                ?: firstSong?.artist?.takeIf { it.isNotBlank() && it != "未知歌手" }
                                ?: detail.artist.ifBlank { "未知歌手" },
                            coverUrl = detail.coverUrl.ifBlank { firstSong?.coverUrl.orEmpty() },
                            songCount = if (rawSongs.isNotEmpty()) rawSongs.size else detail.songCount
                        )
                        firstSong != null -> AlbumItem(
                            id = albumId,
                            name = firstSong.album.takeIf { it.isNotBlank() && it != "单曲" } ?: "精选专辑",
                            artist = firstSong.artist.ifBlank { "未知歌手" },
                            coverUrl = firstSong.coverUrl,
                            songCount = rawSongs.size
                        )
                        else -> null
                    }
                    val enriched = rawSongs.map { s ->
                        s.copy(
                            album = s.album.takeIf { it.isNotBlank() && it != "单曲" } ?: resolved?.name.orEmpty(),
                            albumId = s.albumId.ifBlank { albumId },
                            coverUrl = s.coverUrl.ifBlank { resolved?.coverUrl.orEmpty() },
                            artist = s.artist.takeIf { it.isNotBlank() && it != "未知歌手" && it != "群星" } ?: resolved?.artist.orEmpty()
                        )
                    }
                    if (resolved != null || enriched.isNotEmpty()) {
                        albumSessionCache[albumId] = resolved to enriched
                    }
                    resolved to enriched
                }
                album = resolvedAlbum
                songs = enrichedSongs
                loading = false
            } catch (e: Exception) {
                error = e.message ?: "加载专辑信息失败"
                loading = false
            }
        }
    }

    LaunchedEffect(albumId) {
        loadData()
        if (albumId.isNotBlank() && albumCommentCountSessionCache[albumId] == null) {
            val fetchedTotal = withContext(Dispatchers.IO) {
                runCatching {
                    VipManager.music.fetchResourceComments(
                        targetType = CommentTargetType.ALBUM,
                        resourceId = albumId,
                        type = "hot",
                        page = 1,
                        pageSize = 1,
                        prefetchFloorPreviews = false
                    ).first
                }.getOrDefault(0)
            }
            if (fetchedTotal > 0) {
                albumCommentCountSessionCache[albumId] = fetchedTotal
                albumCommentCount = fetchedTotal
            }
        }
    }

    val filteredAndSortedSongs = remember(songs, searchQuery, sortMode) {
        val q = searchQuery.trim()
        val base = if (q.isBlank()) {
            songs
        } else {
            songs.filter {
                it.title.contains(q, ignoreCase = true) ||
                    it.artist.contains(q, ignoreCase = true)
            }
        }
        when (sortMode) {
            AlbumSortMode.TRACK_ORDER -> base
            AlbumSortMode.TITLE_AZ -> base.sortedBy { it.title.lowercase() }
            AlbumSortMode.DURATION_DESC -> base.sortedByDescending { it.durationMs }
        }
    }

    val effectiveCoverUrl = remember(album?.coverUrl, songs) {
        album?.coverUrl?.takeIf { it.isNotBlank() } ?: songs.firstOrNull()?.coverUrl.orEmpty()
    }
    val totalDurationLabel = remember(songs) { formatSongsTotalDurationLabel(songs) }
    val ambientAccentState = rememberDetailAmbientAccentColor(
        coverUrl = effectiveCoverUrl,
        fallbackColor = ConceptAmberAccent
    )
    val accentColor = ambientAccentState.value

    val artistAnchorSong = remember(album, songs) {
        val artistName = album?.artist?.takeIf { it.isNotBlank() && it != "未知歌手" && it != "群星" }
            ?: songs.firstOrNull()?.artist.orEmpty()
        if (artistName.isBlank()) null
        else (songs.firstOrNull()?.copy(artist = artistName) ?: Song(
            id = "album_artist_$albumId",
            title = album?.name.orEmpty(),
            artist = artistName,
            album = album?.name.orEmpty(),
            albumId = albumId,
            coverUrl = effectiveCoverUrl
        ))
    }

    val listState = rememberLazyListState()
    val isAlbumTopBarScrolled by remember { derivedStateOf { listState.canScrollBackward } }
    val showCollapsedPlayInTopBar by remember(adaptiveInfo.useTwoPaneDetailLayout) {
        derivedStateOf {
            !adaptiveInfo.useTwoPaneDetailLayout &&
                (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 220)
        }
    }
    val curAlbumPlayingId = currentSong?.id
    val curAlbumPlayingHash = currentSong?.hash.orEmpty()
    val playingSongIndex = remember(filteredAndSortedSongs, curAlbumPlayingId, curAlbumPlayingHash) {
        if (curAlbumPlayingId == null && curAlbumPlayingHash.isBlank()) -1
        else filteredAndSortedSongs.indexOfFirst { s ->
            (curAlbumPlayingId != null && s.id == curAlbumPlayingId) ||
                (curAlbumPlayingHash.isNotEmpty() && curAlbumPlayingHash.equals(s.hash, ignoreCase = true))
        }
    }
    val showScrollToTop by remember(filteredAndSortedSongs.size, isMultiSelectMode) {
        derivedStateOf {
            !isMultiSelectMode && (
                listState.firstVisibleItemIndex > 2 ||
                    (listState.firstVisibleItemIndex == 2 && listState.firstVisibleItemScrollOffset > 100)
                )
        }
    }
    val showLocateButton = !isMultiSelectMode && playingSongIndex >= 0
    val albumBackdropState = rememberConceptBackdropState()

    val openCommentsAction: (() -> Unit)? = if (onOpenAlbumComments != null && albumId.isNotBlank()) {
        {
            onOpenAlbumComments(
                albumId,
                album?.name ?: "专辑详情",
                album?.artist.orEmpty(),
                effectiveCoverUrl
            )
        }
    } else null

    val commentBadgeText = remember(albumCommentCount) {
        val compact = formatCompactBadgeCount(albumCommentCount)
        if (compact.isNotEmpty()) "评论 $compact" else "评论"
    }

    val triggerShufflePlay: () -> Unit = {
        if (filteredAndSortedSongs.isNotEmpty()) {
            if (onShufflePlay != null) {
                onShufflePlay(filteredAndSortedSongs)
            } else {
                val pick = filteredAndSortedSongs.random()
                onSongClick(pick, filteredAndSortedSongs)
            }
        }
    }

    val triggerQueueNextAll: () -> Unit = {
        if (filteredAndSortedSongs.isNotEmpty()) {
            if (onPlayNextBatch != null) {
                onPlayNextBatch(filteredAndSortedSongs)
            } else if (onAddNextPlay != null) {
                filteredAndSortedSongs.asReversed().forEach { onAddNextPlay(it) }
                Toast.makeText(context, "已将 ${filteredAndSortedSongs.size} 首加入下一首播放", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val cycleSortMode: () -> Unit = {
        val entries = AlbumSortMode.entries
        sortMode = entries[(sortMode.ordinal + 1) % entries.size]
    }

    Box(modifier = modifier.fillMaxSize()) {
        ConceptStageBackground(
            modifier = Modifier
                .fillMaxSize()
                .detailAmbientHeaderWash(
                    accentColorState = ambientAccentState,
                    isDark = isDark,
                    maxHeightDp = 330.dp
                )
                .conceptBackdropSource(
                    state = albumBackdropState,
                    enabled = showScrollToTop || showLocateButton || isMultiSelectMode
                )
        ) {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    ConceptScrollAwareTopBarContainer(
                        isScrolled = isAlbumTopBarScrolled
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    if (isMultiSelectMode) {
                                        isMultiSelectMode = false
                                        selectedSongKeys = emptySet()
                                    } else {
                                        onBack()
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = if (isMultiSelectMode) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = if (isMultiSelectMode) "退出多选" else "返回"
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        isMultiSelectMode -> "已选 ${selectedSongKeys.size} 首"
                                        showCollapsedPlayInTopBar || adaptiveInfo.useTwoPaneDetailLayout -> album?.name ?: "专辑详情"
                                        else -> "专辑"
                                    },
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (isMultiSelectMode) {
                                    Text(
                                        text = "共 ${filteredAndSortedSongs.size} 首 · 点击曲目勾选",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                            }

                            if (isMultiSelectMode) {
                                val allSelected = filteredAndSortedSongs.isNotEmpty() && selectedSongKeys.size == filteredAndSortedSongs.size
                                IconButton(
                                    onClick = {
                                        selectedSongKeys = if (allSelected) {
                                            emptySet()
                                        } else {
                                            filteredAndSortedSongs.map { it.albumSelectionKey() }.toSet()
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (allSelected) Icons.Rounded.RemoveDone else Icons.Rounded.DoneAll,
                                        contentDescription = if (allSelected) "取消全选" else "全选",
                                        tint = accentColor
                                    )
                                }
                            } else {
                                AnimatedVisibility(
                                    visible = showCollapsedPlayInTopBar && filteredAndSortedSongs.isNotEmpty(),
                                    enter = fadeIn(tween(180)),
                                    exit = fadeOut(tween(140))
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = accentColor,
                                        modifier = Modifier
                                            .padding(end = 4.dp)
                                            .softCardClickable(shape = RoundedCornerShape(12.dp)) {
                                                if (filteredAndSortedSongs.isNotEmpty()) {
                                                    onSongClick(filteredAndSortedSongs.first(), filteredAndSortedSongs)
                                                }
                                            }
                                    ) {
                                        val miniPlayInk = resolveContrastInkOnAccent(accentColor)
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.5.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.PlayArrow,
                                                contentDescription = "播放全部",
                                                tint = miniPlayInk,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Spacer(modifier = Modifier.width(3.dp))
                                            Text(
                                                text = "播放",
                                                color = miniPlayInk,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                        }
                                    }
                                }

                                if (songs.isNotEmpty()) {
                                    IconButton(
                                        onClick = {
                                            isMultiSelectMode = true
                                            selectedSongKeys = emptySet()
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Checklist,
                                            contentDescription = "批量多选",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                var albumRefreshSpin by remember { mutableIntStateOf(0) }
                                IconButton(onClick = {
                                    albumRefreshSpin += 1
                                    loadData()
                                }) {
                                    ConceptFluidRefreshIcon(
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        isRefreshing = loading,
                                        spinTrigger = albumRefreshSpin,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                val displayedAlbumSongs by rememberProgressiveSongList(
                    sourceSongs = filteredAndSortedSongs,
                    listState = listState,
                    resetKey = "${albumId}_${searchQuery}_${sortMode.name}",
                    initialBatchSize = 20,
                    microBatchSize = 15
                )
                val latestFilteredAlbumSongs by rememberUpdatedState(filteredAndSortedSongs)

                @Composable
                fun AlbumTrackToolbar() {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val summaryText = buildList {
                                if (searchQuery.isNotBlank()) {
                                    add("找到 ${filteredAndSortedSongs.size} / ${songs.size} 首")
                                } else if (songs.isNotEmpty()) {
                                    add("共 ${songs.size} 首")
                                }
                                if (totalDurationLabel.isNotEmpty() && searchQuery.isBlank()) {
                                    add(totalDurationLabel)
                                }
                            }.joinToString(" · ")
                            Text(
                                text = summaryText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (songs.size > 3) {
                                    Surface(
                                        shape = RoundedCornerShape(11.dp),
                                        color = if (searchExpanded || searchQuery.isNotBlank()) {
                                            accentColor.copy(alpha = 0.16f)
                                        } else {
                                            conceptFloatingCardColor()
                                        },
                                        modifier = Modifier
                                            .height(31.dp)
                                            .softCardClickable(shape = RoundedCornerShape(11.dp)) {
                                                if (searchExpanded) {
                                                    searchQuery = ""
                                                    searchExpanded = false
                                                } else {
                                                    searchExpanded = true
                                                }
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Search,
                                                contentDescription = "搜索专辑曲目",
                                                tint = if (searchExpanded || searchQuery.isNotBlank()) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(14.5.dp)
                                            )
                                            Text(
                                                text = "搜索",
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (searchExpanded || searchQuery.isNotBlank()) accentColor else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }

                                if (songs.size > 1) {
                                    Surface(
                                        shape = RoundedCornerShape(11.dp),
                                        color = if (sortMode != AlbumSortMode.TRACK_ORDER) {
                                            accentColor.copy(alpha = 0.16f)
                                        } else {
                                            conceptFloatingCardColor()
                                        },
                                        modifier = Modifier
                                            .height(31.dp)
                                            .softCardClickable(shape = RoundedCornerShape(11.dp), onClick = cycleSortMode)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.Sort,
                                                contentDescription = "切换排序",
                                                tint = if (sortMode != AlbumSortMode.TRACK_ORDER) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(14.5.dp)
                                            )
                                            Text(
                                                text = sortMode.label,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (sortMode != AlbumSortMode.TRACK_ORDER) accentColor else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        DetailExpandableInlineSearchBar(
                            visible = searchExpanded,
                            query = searchQuery,
                            placeholder = "搜索专辑内歌曲或合作歌手...",
                            onQueryChange = { searchQuery = it },
                            onCollapse = {
                                searchQuery = ""
                                searchExpanded = false
                            }
                        )
                    }
                }

                @Composable
                fun AlbumTrackRowItem(index: Int, song: Song) {
                    val isCurrentTrack = curAlbumPlayingId != null && (
                        curAlbumPlayingId == song.id ||
                            (curAlbumPlayingHash.isNotEmpty() && curAlbumPlayingHash.equals(song.hash, ignoreCase = true))
                        )
                    val songKey = song.albumSelectionKey()
                    if (isMultiSelectMode) {
                        val isSelected = selectedSongKeys.contains(songKey)
                        val toggle = {
                            selectedSongKeys = if (isSelected) selectedSongKeys - songKey else selectedSongKeys + songKey
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (isSelected) accentColor.copy(alpha = 0.12f) else Color.Transparent),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = toggle, modifier = Modifier.size(40.dp)) {
                                Icon(
                                    imageVector = if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                    contentDescription = if (isSelected) "取消选中" else "选中",
                                    tint = if (isSelected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                SongItemRow(
                                    song = song,
                                    orderIndex = null,
                                    showAlbumInSubtitle = false,
                                    showDurationInSubtitle = true,
                                    isPlaying = isCurrentTrack,
                                    onClick = toggle,
                                    onMoreClick = null
                                )
                            }
                        }
                    } else {
                        SongItemRow(
                            song = song,
                            orderIndex = index + 1,
                            showAlbumInSubtitle = false,
                            showDurationInSubtitle = true,
                            isPlaying = isCurrentTrack,
                            onClick = { onSongClick(song, latestFilteredAlbumSongs) },
                            onLongClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                isMultiSelectMode = true
                                selectedSongKeys = setOf(songKey)
                            },
                            onMoreClick = { onSongMoreClick(song) }
                        )
                    }
                }

                if (adaptiveInfo.useTwoPaneDetailLayout) {
                    // 平板横屏 / 大屏双栏模式
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .padding(horizontal = 24.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(24.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(28.dp),
                            color = conceptFloatingCardColor(),
                            modifier = Modifier
                                .width(326.dp)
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
                                Box(
                                    modifier = Modifier
                                        .size(176.dp)
                                        .shadow(12.dp, RoundedCornerShape(DETAIL_HERO_COVER_CORNER))
                                        .clip(RoundedCornerShape(DETAIL_HERO_COVER_CORNER))
                                        .background(Brush.linearGradient(listOf(accentColor, ConceptPrimaryDark)))
                                        .softCardClickable(
                                            shape = RoundedCornerShape(DETAIL_HERO_COVER_CORNER),
                                            enabled = effectiveCoverUrl.isNotBlank(),
                                            onClick = { showAlbumCoverPreview = true }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val albumCoverModel = rememberOptimizedAsyncImageModel(
                                        rawUrl = effectiveCoverUrl,
                                        sizePx = 360,
                                        targetCdnSize = "400"
                                    )
                                    if (albumCoverModel != null) {
                                        AsyncImage(
                                            model = albumCoverModel,
                                            contentDescription = album?.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Album,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(64.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(16.dp))

                                Text(
                                    text = album?.name ?: "精选专辑",
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 20.sp
                                    ),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(6.dp))

                                // 可点击歌手直达芯片
                                val canClickArtist = onArtistClick != null && artistAnchorSong != null
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (canClickArtist) accentColor.copy(alpha = 0.13f) else Color.Transparent,
                                    modifier = Modifier.softCardClickable(
                                        shape = RoundedCornerShape(10.dp),
                                        enabled = canClickArtist
                                    ) {
                                        artistAnchorSong?.let { onArtistClick?.invoke(it) }
                                    }
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = album?.artist ?: "未知歌手",
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                color = accentColor,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (canClickArtist) {
                                            Spacer(modifier = Modifier.width(2.dp))
                                            Icon(
                                                imageVector = Icons.Rounded.ChevronRight,
                                                contentDescription = "查看歌手详情",
                                                tint = accentColor,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }

                                val metaLine = buildList {
                                    if (!album?.publishDate.isNullOrBlank()) add(album!!.publishDate)
                                    if (!album?.company.isNullOrBlank()) add(album!!.company)
                                    if (songs.isNotEmpty()) add("共 ${songs.size} 首")
                                    if (totalDurationLabel.isNotEmpty()) add(totalDurationLabel)
                                }.joinToString(" · ")
                                if (metaLine.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = metaLine,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        ),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center
                                    )
                                }

                                Spacer(modifier = Modifier.height(16.dp))

                                DetailPrimaryPlayAllPill(
                                    label = "播放全部",
                                    accentColor = accentColor,
                                    enabled = filteredAndSortedSongs.isNotEmpty(),
                                    onClick = {
                                        if (filteredAndSortedSongs.isNotEmpty()) {
                                            onSongClick(filteredAndSortedSongs.first(), filteredAndSortedSongs)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Spacer(modifier = Modifier.height(8.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    DetailSecondaryActionPill(
                                        icon = Icons.Rounded.Shuffle,
                                        label = "随机",
                                        enabled = filteredAndSortedSongs.isNotEmpty(),
                                        onClick = triggerShufflePlay,
                                        modifier = Modifier.weight(1f)
                                    )
                                    DetailSecondaryActionPill(
                                        icon = Icons.AutoMirrored.Rounded.QueueMusic,
                                        label = "插队",
                                        enabled = filteredAndSortedSongs.isNotEmpty() && (onPlayNextBatch != null || onAddNextPlay != null),
                                        onClick = triggerQueueNextAll,
                                        modifier = Modifier.weight(1f)
                                    )
                                }

                                if (openCommentsAction != null) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    DetailSecondaryActionPill(
                                        icon = Icons.AutoMirrored.Rounded.Comment,
                                        label = commentBadgeText,
                                        tint = accentColor,
                                        containerColor = accentColor.copy(alpha = 0.14f),
                                        onClick = openCommentsAction,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }

                                if (!album?.intro.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(16.dp))
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                                    )
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Text(
                                        text = album!!.intro.trim(),
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.88f),
                                            lineHeight = 20.sp
                                        )
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        ) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(bottom = if (isMultiSelectMode) 172.dp else 116.dp)
                            ) {
                                item(key = "album_toolbar", contentType = "album_toolbar") {
                                    AlbumTrackToolbar()
                                }

                                if (loading && songs.isEmpty()) {
                                    item {
                                        LinearProgressIndicator(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 8.dp),
                                            color = accentColor
                                        )
                                    }
                                }

                                if (error != null) {
                                    item {
                                        Text(
                                            text = error ?: "加载失败",
                                            color = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                        )
                                    }
                                }

                                if (!loading && error == null && filteredAndSortedSongs.isEmpty()) {
                                    item {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 48.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = if (searchQuery.isNotBlank()) "未找到匹配「$searchQuery」的曲目" else "专辑暂无曲目信息",
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }

                                itemsIndexed(
                                    items = displayedAlbumSongs,
                                    key = { idx, s -> "${s.id}_${s.hash}_$idx" },
                                    contentType = { _, _ -> "song_row" }
                                ) { index, song ->
                                    AlbumTrackRowItem(index, song)
                                }
                            }
                        }
                    }
                } else {
                    // 手机竖屏或平板竖屏/分屏单栏模式
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .then(
                                    if (adaptiveInfo.singleColumnMaxWidth != androidx.compose.ui.unit.Dp.Unspecified) {
                                        Modifier.widthIn(max = adaptiveInfo.singleColumnMaxWidth)
                                    } else Modifier
                                )
                                .fillMaxSize(),
                            contentPadding = PaddingValues(bottom = if (isMultiSelectMode) 172.dp else 116.dp)
                        ) {
                            // 1. 精致沉浸氛围专辑头部
                            item(key = "album_header", contentType = "album_header") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 18.dp, vertical = 10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(104.dp)
                                                .shadow(8.dp, RoundedCornerShape(DETAIL_HERO_COVER_CORNER))
                                                .clip(RoundedCornerShape(DETAIL_HERO_COVER_CORNER))
                                                .background(Brush.linearGradient(listOf(accentColor, ConceptPrimaryDark)))
                                                .softCardClickable(
                                                    shape = RoundedCornerShape(DETAIL_HERO_COVER_CORNER),
                                                    enabled = effectiveCoverUrl.isNotBlank(),
                                                    onClick = { showAlbumCoverPreview = true }
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            val phoneAlbumCoverModel = rememberOptimizedAsyncImageModel(
                                                rawUrl = effectiveCoverUrl,
                                                sizePx = 300,
                                                targetCdnSize = "240"
                                            )
                                            if (phoneAlbumCoverModel != null) {
                                                AsyncImage(
                                                    model = phoneAlbumCoverModel,
                                                    contentDescription = album?.name,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Rounded.Album,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(46.dp)
                                                )
                                            }
                                        }

                                        Spacer(modifier = Modifier.width(16.dp))

                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = album?.name ?: "精选专辑",
                                                style = MaterialTheme.typography.titleLarge.copy(
                                                    fontWeight = FontWeight.ExtraBold,
                                                    fontSize = 19.5.sp
                                                ),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))

                                            // 可点击歌手芯片（支持单歌手直达与多歌手选择浮层）
                                            val canClickArtist = onArtistClick != null && artistAnchorSong != null
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .softClickable(enabled = canClickArtist) {
                                                        artistAnchorSong?.let { onArtistClick?.invoke(it) }
                                                    }
                                                    .padding(vertical = 2.dp)
                                            ) {
                                                Text(
                                                    text = album?.artist ?: "未知歌手",
                                                    style = MaterialTheme.typography.bodyMedium.copy(
                                                        color = accentColor,
                                                        fontWeight = FontWeight.Bold
                                                    ),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (canClickArtist) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.ChevronRight,
                                                        contentDescription = "查看歌手详情",
                                                        tint = accentColor,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }

                                            val metaLine = buildList {
                                                if (!album?.publishDate.isNullOrBlank()) add(album!!.publishDate)
                                                if (!album?.company.isNullOrBlank()) add(album!!.company)
                                            }.joinToString(" · ")
                                            if (metaLine.isNotBlank()) {
                                                Spacer(modifier = Modifier.height(3.dp))
                                                Text(
                                                    text = metaLine,
                                                    style = MaterialTheme.typography.bodySmall.copy(
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    ),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }

                                    if (!album?.intro.isNullOrBlank()) {
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .softClickable { isIntroExpanded = !isIntroExpanded }
                                        ) {
                                            Text(
                                                text = album!!.intro.trim(),
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.88f),
                                                    lineHeight = 19.sp
                                                ),
                                                maxLines = if (isIntroExpanded) Int.MAX_VALUE else 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (album!!.intro.length > 42) {
                                                Spacer(modifier = Modifier.height(2.dp))
                                                Text(
                                                    text = if (isIntroExpanded) "收起简介 ▲" else "展开完整专辑介绍 ▼",
                                                    color = accentColor,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(12.dp))

                                    // 统一规范操作坞：播放全部 + 随机 + 插队 + 评论（带实时总数）
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        item(key = "act_play") {
                                            DetailPrimaryPlayAllPill(
                                                label = "播放全部",
                                                accentColor = accentColor,
                                                enabled = filteredAndSortedSongs.isNotEmpty(),
                                                onClick = {
                                                    if (filteredAndSortedSongs.isNotEmpty()) {
                                                        onSongClick(filteredAndSortedSongs.first(), filteredAndSortedSongs)
                                                    }
                                                }
                                            )
                                        }
                                        item(key = "act_shuffle") {
                                            DetailSecondaryActionPill(
                                                icon = Icons.Rounded.Shuffle,
                                                label = "随机",
                                                enabled = filteredAndSortedSongs.isNotEmpty(),
                                                onClick = triggerShufflePlay
                                            )
                                        }
                                        if (onPlayNextBatch != null || onAddNextPlay != null) {
                                            item(key = "act_queue") {
                                                DetailSecondaryActionPill(
                                                    icon = Icons.AutoMirrored.Rounded.QueueMusic,
                                                    label = "插队",
                                                    enabled = filteredAndSortedSongs.isNotEmpty(),
                                                    onClick = triggerQueueNextAll
                                                )
                                            }
                                        }
                                        if (openCommentsAction != null) {
                                            item(key = "act_comment") {
                                                DetailSecondaryActionPill(
                                                    icon = Icons.AutoMirrored.Rounded.Comment,
                                                    label = commentBadgeText,
                                                    tint = accentColor,
                                                    containerColor = accentColor.copy(alpha = 0.14f),
                                                    onClick = openCommentsAction
                                                )
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                                    )
                                }
                            }

                            // 2. 紧凑工具条 + 按需展开搜索
                            item(key = "album_toolbar", contentType = "album_toolbar") {
                                AlbumTrackToolbar()
                            }

                            // 3. 状态提示
                            if (loading && songs.isEmpty()) {
                                item {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 8.dp),
                                        color = accentColor
                                    )
                                }
                            }

                            if (error != null) {
                                item {
                                    Text(
                                        text = error ?: "加载失败",
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                    )
                                }
                            }

                            if (!loading && error == null && filteredAndSortedSongs.isEmpty()) {
                                item {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 40.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (searchQuery.isNotBlank()) "未找到匹配「$searchQuery」的曲目" else "专辑暂无曲目信息",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            // 4. 歌曲列表（隐藏重复专辑名，展示 歌手 · 时长）
                            itemsIndexed(
                                items = displayedAlbumSongs,
                                key = { idx, s -> "${s.id}_${s.hash}_$idx" },
                                contentType = { _, _ -> "song_row" }
                            ) { index, song ->
                                AlbumTrackRowItem(index, song)
                            }
                        }
                    }
                }
            }
        }

        // 右下角悬浮按钮组：回到顶部 + 定位当前播放
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 18.dp, bottom = 104.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FloatingScrollToTopButton(
                visible = showScrollToTop,
                accentColor = accentColor,
                backdropState = albumBackdropState,
                onClick = {
                    coroutineScope.launch {
                        listState.smoothFastScrollToItem(0)
                    }
                }
            )
            FloatingLocateCurrentSongButton(
                visible = showLocateButton,
                accentColor = accentColor,
                backdropState = albumBackdropState,
                onClick = {
                    if (playingSongIndex >= 0) {
                        coroutineScope.launch {
                            val headerOffset = if (adaptiveInfo.useTwoPaneDetailLayout) 1 else 2
                            val targetIdx = (headerOffset + playingSongIndex - 2).coerceAtLeast(0)
                            listState.smoothFastScrollToItem(targetIdx)
                        }
                    }
                }
            )
        }

        // 批量多选悬浮操作坞
        ConceptSoftFloatingVisibility(
            visible = isMultiSelectMode,
            slideOffsetYDp = 24.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 90.dp)
        ) {
            val chosenSongs = filteredAndSortedSongs.filter { selectedSongKeys.contains(it.albumSelectionKey()) }
            val hasSelection = chosenSongs.isNotEmpty()
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = conceptFloatingCardColor(),
                shadowElevation = 8.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MultiSelectDockAction(
                        icon = Icons.Rounded.PlayArrow,
                        label = "播放 (${chosenSongs.size})",
                        tint = accentColor,
                        enabled = hasSelection,
                        onClick = {
                            if (chosenSongs.isNotEmpty()) {
                                onSongClick(chosenSongs.first(), chosenSongs)
                                isMultiSelectMode = false
                                selectedSongKeys = emptySet()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    if (onPlayNextBatch != null || onAddNextPlay != null) {
                        MultiSelectDockAction(
                            icon = Icons.AutoMirrored.Rounded.QueueMusic,
                            label = "下一首",
                            tint = ConceptPrimary,
                            enabled = hasSelection,
                            onClick = {
                                if (chosenSongs.isNotEmpty()) {
                                    if (onPlayNextBatch != null) {
                                        onPlayNextBatch(chosenSongs)
                                    } else {
                                        chosenSongs.asReversed().forEach { onAddNextPlay?.invoke(it) }
                                        Toast.makeText(context, "已将 ${chosenSongs.size} 首加入下一首播放", Toast.LENGTH_SHORT).show()
                                    }
                                    isMultiSelectMode = false
                                    selectedSongKeys = emptySet()
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    MultiSelectDockAction(
                        icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        label = "单曲操作",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        enabled = chosenSongs.size == 1,
                        onClick = {
                            chosenSongs.firstOrNull()?.let { s ->
                                isMultiSelectMode = false
                                selectedSongKeys = emptySet()
                                onSongMoreClick(s)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        if (showAlbumCoverPreview && effectiveCoverUrl.isNotBlank()) {
            HdArtworkPreviewDialog(
                artworkUrl = effectiveCoverUrl,
                title = album?.name ?: "精选专辑",
                subtitle = album?.artist.orEmpty(),
                category = ArtworkDownloadCategory.ALBUM_COVER,
                iconOnlySaveButton = false,
                accentColor = accentColor,
                onDismiss = { showAlbumCoverPreview = false }
            )
        }
    }
}
