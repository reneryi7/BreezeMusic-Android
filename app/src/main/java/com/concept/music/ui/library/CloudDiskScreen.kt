package com.concept.music.ui.library

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.CloudDiskSummary
import com.concept.music.data.model.CloudSongItem
import com.concept.music.data.model.Song
import com.concept.music.ui.components.AddToPlaylistDialog
import com.concept.music.ui.components.BadgeTag
import com.concept.music.ui.components.ConceptSoftFloatingVisibility
import com.concept.music.ui.components.CreatePlaylistDialog
import com.concept.music.ui.components.conceptSoftPopupShadow
import com.concept.music.ui.components.LibraryShortcutGlyph
import com.concept.music.ui.components.RefinedShortcutBadge
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalGlobalOverlayCoversNavContent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.conceptCyanAccentColor
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.LibraryViewModel
import java.util.Locale

internal enum class CloudSortOption(val label: String) {
    LATEST("最新上传"),
    FILE_SIZE("文件大小")
}

internal fun formatCloudSpaceText(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val gb = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
    return if (gb >= 1.0) String.format(Locale.US, "%.2f GB", gb)
    else String.format(Locale.US, "%.1f MB", bytes.toDouble() / (1024.0 * 1024.0))
}

/**
 * 独立「音乐云盘」全屏页面：
 * - 告别旧版局促抽屉弹窗，提供流体容量仪表卡、云盘内搜索、无损筛选、多维排序、批量多选与真实酷狗云端同步删除。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun CloudDiskScreen(
    viewModel: LibraryViewModel,
    currentPlayingSongId: String? = null,
    isPlaying: Boolean = false,
    onBack: () -> Unit,
    onPlaySong: (Song, List<Song>) -> Unit,
    onAddNextPlay: (Song) -> Unit = {},
    onOpenSongActions: ((Song) -> Unit)? = null
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val adaptive = LocalConceptAdaptiveInfo.current
    val summary by viewModel.cloudDiskSummary.collectAsState()
    val loading by viewModel.cloudDiskLoading.collectAsState()
    val loadingMore by viewModel.cloudDiskLoadingMore.collectAsState()
    val deleting by viewModel.cloudDiskDeleting.collectAsState()
    val errorMessage by viewModel.cloudDiskError.collectAsState()
    val playlists by viewModel.playlists.collectAsState()

    val cyanAccent = conceptCyanAccentColor()
    val cardBg = conceptFloatingCardColor()
    val elevatedBg = conceptElevatedSurfaceColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var sortOption by remember { mutableStateOf(CloudSortOption.LATEST) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedKvIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var pendingDeleteItems by remember { mutableStateOf<List<CloudSongItem>?>(null) }
    var batchAddToPlaylistSongs by remember { mutableStateOf<List<Song>?>(null) }
    var showCreatePlaylistForBatch by remember { mutableStateOf(false) }
    var refreshSpin by remember { mutableIntStateOf(0) }

    val listState = rememberLazyListState()
    val pullRefreshState = rememberPullToRefreshState()

    LaunchedEffect(Unit) {
        viewModel.loadCloudDisk(force = false)
    }

    LaunchedEffect(pullRefreshState.isRefreshing) {
        if (pullRefreshState.isRefreshing) {
            viewModel.loadCloudDisk(force = true)
        }
    }
    LaunchedEffect(loading) {
        if (!loading && pullRefreshState.isRefreshing) {
            pullRefreshState.endRefresh()
        }
    }

    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current
    BackHandler(enabled = !isCoveredByGlobalOverlay) {
        when {
            selectionMode -> {
                selectionMode = false
                selectedKvIds = emptySet()
            }
            searchExpanded && searchQuery.isNotBlank() -> {
                searchQuery = ""
            }
            searchExpanded -> {
                searchExpanded = false
            }
            else -> onBack()
        }
    }

    val displayedItems = remember(summary.songs, searchQuery, sortOption) {
        val kw = searchQuery.trim().lowercase(Locale.ROOT)
        val filtered = if (kw.isEmpty()) {
            summary.songs
        } else {
            summary.songs.filter { item ->
                item.title.lowercase(Locale.ROOT).contains(kw) ||
                    item.artist.lowercase(Locale.ROOT).contains(kw) ||
                    item.album.lowercase(Locale.ROOT).contains(kw) ||
                    item.extName.lowercase(Locale.ROOT).contains(kw)
            }
        }
        when (sortOption) {
            CloudSortOption.LATEST -> filtered
            CloudSortOption.FILE_SIZE -> filtered.sortedByDescending { it.fileSize }
        }
    }

    // 预构建并缓存完整 Song 列表，彻底消除列表滚动/点击时反复映射 toSong() 引发的掉帧
    val displayedSongs = remember(displayedItems) {
        displayedItems.map { it.toSong() }
    }

    val isCloudTopBarScrolled by remember { derivedStateOf { listState.canScrollBackward } }

    ConceptStageBackground(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(pullRefreshState.nestedScrollConnection)
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer(
                    isScrolled = isCloudTopBarScrolled
                ) {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = if (selectionMode) "已选 ${selectedKvIds.size} 首云盘曲目" else "音乐云盘",
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 19.sp
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!selectionMode && summary.songs.isNotEmpty()) {
                                val countDisplay = maxOf(summary.totalCount, summary.songs.size)
                                Text(
                                    text = if (loadingMore || summary.hasMore) {
                                        "正在同步全量云盘 · 已加载 ${summary.songs.size} 首"
                                    } else {
                                        "酷狗官方私有云实时同步 · 共 $countDisplay 首"
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = subText,
                                        fontSize = 11.sp
                                    )
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                if (selectionMode) {
                                    selectionMode = false
                                    selectedKvIds = emptySet()
                                } else {
                                    onBack()
                                }
                            }
                        ) {
                            Icon(
                                imageVector = if (selectionMode) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "返回"
                            )
                        }
                    },
                    actions = {
                        if (selectionMode) {
                            val allIds = displayedItems.mapNotNull { it.kvId.takeIf { id -> id > 0L } }.toSet()
                            val allSelected = allIds.isNotEmpty() && selectedKvIds.size == allIds.size
                            IconButton(
                                onClick = {
                                    selectedKvIds = if (allSelected) emptySet() else allIds
                                }
                            ) {
                                Icon(
                                    imageVector = if (allSelected) Icons.Rounded.RemoveDone else Icons.Rounded.DoneAll,
                                    contentDescription = if (allSelected) "取消全选" else "全选",
                                    tint = cyanAccent
                                )
                            }
                        } else {
                            IconButton(onClick = {
                                searchExpanded = !searchExpanded
                                if (!searchExpanded) searchQuery = ""
                            }) {
                                Icon(
                                    imageVector = if (searchExpanded) Icons.Rounded.SearchOff else Icons.Rounded.Search,
                                    contentDescription = "搜索云盘",
                                    tint = if (searchExpanded) cyanAccent else primaryText
                                )
                            }
                            if (summary.songs.isNotEmpty()) {
                                IconButton(onClick = {
                                    selectionMode = true
                                    selectedKvIds = emptySet()
                                }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Checklist,
                                        contentDescription = "批量管理",
                                        tint = primaryText
                                    )
                                }
                            }
                            IconButton(
                                enabled = !loading,
                                onClick = {
                                    refreshSpin += 1
                                    viewModel.loadCloudDisk(force = true)
                                }
                            ) {
                                ConceptFluidRefreshIcon(
                                    tint = cyanAccent,
                                    isRefreshing = loading,
                                    spinTrigger = refreshSpin,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
                }
            },
            bottomBar = {
                ConceptSoftFloatingVisibility(
                    visible = selectionMode,
                    slideOffsetYDp = 32.dp
                ) { progressProvider ->
                    val selectedItems = remember(summary.songs, selectedKvIds) {
                        summary.songs.filter { it.kvId in selectedKvIds }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .conceptSoftPopupShadow(
                                cornerRadius = 24.dp,
                                isDark = isDark,
                                ambientAlphaMultiplier = 0.85f,
                                progressProvider = progressProvider
                            )
                    ) {
                        Surface(
                            color = if (isDark) Color(0xFF131B2A) else Color.White,
                            shadowElevation = 0.dp,
                            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    alpha = (progressProvider() * 1.45f).coerceIn(0f, 1f)
                                }
                        ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilledTonalButton(
                                enabled = selectedItems.isNotEmpty(),
                                onClick = {
                                    selectedItems.reversed().forEach { onAddNextPlay(it.toSong()) }
                                    Toast.makeText(context, "已将 ${selectedItems.size} 首云盘歌曲加入下一首播放", Toast.LENGTH_SHORT).show()
                                    selectionMode = false
                                    selectedKvIds = emptySet()
                                },
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Rounded.QueueMusic, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("下一首播", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                            }
                            FilledTonalButton(
                                enabled = selectedItems.isNotEmpty(),
                                onClick = {
                                    batchAddToPlaylistSongs = selectedItems.map { it.toSong() }
                                },
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("加入歌单", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                            }
                            Button(
                                enabled = selectedItems.isNotEmpty() && !deleting,
                                onClick = { pendingDeleteItems = selectedItems },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error
                                ),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = if (deleting) "同步删除中..." else "云端删除 (${selectedItems.size})",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter
            ) {
                val horizontalPad = if (adaptive.isLargeScreenDevice) adaptive.horizontalContentPadding else 16.dp
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .widthIn(max = 880.dp)
                        .fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = horizontalPad,
                        end = horizontalPad,
                        top = 6.dp,
                        bottom = if (selectionMode) 110.dp else 124.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 1. 搜索框平滑展开区
                    item(key = "cloud_search_bar") {
                        AnimatedVisibility(
                            visible = searchExpanded,
                            enter = expandVertically(animationSpec = tween(240, easing = FastOutSlowInEasing)) + fadeIn(),
                            exit = shrinkVertically(animationSpec = tween(200)) + fadeOut()
                        ) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                placeholder = { Text("搜索云盘歌名、歌手、专辑或格式 (如 flac)...", fontSize = 13.sp) },
                                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = cyanAccent) },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(onClick = { searchQuery = "" }) {
                                            Icon(Icons.Rounded.Clear, contentDescription = "清空")
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(18.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = cardBg,
                                    unfocusedContainerColor = cardBg,
                                    focusedBorderColor = cyanAccent.copy(alpha = 0.55f),
                                    unfocusedBorderColor = Color.Transparent
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 4.dp)
                            )
                        }
                    }

                    // 2. 顶部雅致云端容量仪表与操作概览卡
                    item(key = "cloud_hero_overview") {
                        CloudStorageOverviewHeroCard(
                            summary = summary,
                            displayedCount = displayedItems.size,
                            cyanAccent = cyanAccent,
                            isDark = isDark,
                            onPlayAll = {
                                if (displayedSongs.isNotEmpty()) {
                                    onPlaySong(displayedSongs.first(), displayedSongs)
                                }
                            },
                            onShufflePlay = {
                                if (displayedSongs.isNotEmpty()) {
                                    val shuffled = displayedSongs.shuffled()
                                    onPlaySong(shuffled.first(), shuffled)
                                }
                            }
                        )
                    }

                    // 3. 精简排序栏（仅保留右侧「最新上传 / 文件大小」一键切换，去除冗余音质分类按钮）
                    if (summary.songs.isNotEmpty()) {
                        item(key = "cloud_sort_bar", contentType = "cloud_sort_bar") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (searchQuery.isNotBlank()) {
                                        "匹配到 ${displayedItems.size} 首曲目"
                                    } else if (loadingMore || summary.hasMore) {
                                        "同步中 · 已加载 ${summary.songs.size} 首"
                                    } else {
                                        "云盘曲目"
                                    },
                                    color = subText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(start = 4.dp)
                                )

                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = elevatedBg,
                                    modifier = Modifier.softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                        sortOption = if (sortOption == CloudSortOption.LATEST) {
                                            CloudSortOption.FILE_SIZE
                                        } else {
                                            CloudSortOption.LATEST
                                        }
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.SwapVert,
                                            contentDescription = "切换排序方式",
                                            tint = ConceptPrimary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = sortOption.label,
                                            color = primaryText,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 4. 内容列表态
                    when {
                        loading && summary.songs.isEmpty() -> {
                            item(key = "cloud_initial_loading") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 72.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(color = cyanAccent, strokeWidth = 2.6.dp)
                                }
                            }
                        }
                        errorMessage != null && summary.songs.isEmpty() -> {
                            item(key = "cloud_error_state") {
                                Surface(
                                    shape = RoundedCornerShape(24.dp),
                                    color = cardBg,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 44.dp, horizontal = 24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CloudOff,
                                            contentDescription = null,
                                            tint = subText.copy(alpha = 0.6f),
                                            modifier = Modifier.size(42.dp)
                                        )
                                        Text(errorMessage ?: "云盘加载失败", color = subText, fontSize = 13.5.sp)
                                        Button(
                                            onClick = { viewModel.loadCloudDisk(force = true) },
                                            shape = RoundedCornerShape(14.dp)
                                        ) {
                                            Text("重新连接云盘", fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                        displayedItems.isEmpty() -> {
                            item(key = "cloud_empty_state") {
                                Surface(
                                    shape = RoundedCornerShape(24.dp),
                                    color = cardBg,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 52.dp, horizontal = 24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        RefinedShortcutBadge(
                                            glyph = LibraryShortcutGlyph.CLOUD_DISK,
                                            accentColor = cyanAccent,
                                            size = 54.dp
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = if (summary.songs.isEmpty()) "个人音乐云盘暂无曲目" else "没有符合筛选条件的云盘歌曲",
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                            color = primaryText
                                        )
                                        Text(
                                            text = if (summary.songs.isEmpty()) {
                                                "您在酷狗各端上传的私有无损与珍藏音频会实时在此同步呈现"
                                            } else {
                                                "请尝试更换或清空搜索关键词"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = subText
                                        )
                                    }
                                }
                            }
                        }
                        else -> {
                            itemsIndexed(
                                items = displayedItems,
                                key = { idx, item -> "cloud_row_${item.kvId}_${item.hash}_$idx" },
                                contentType = { _, _ -> "cloud_song_row" }
                            ) { index, item ->
                                val songModel = displayedSongs.getOrElse(index) { item.toSong() }
                                val isCurrentPlaying = currentPlayingSongId != null &&
                                    (songModel.id == currentPlayingSongId ||
                                        (songModel.hash.isNotBlank() && currentPlayingSongId.contains(songModel.hash.take(8), ignoreCase = true)))
                                val isSelected = item.kvId in selectedKvIds

                                CloudSongRowCard(
                                    index = index + 1,
                                    item = item,
                                    isCurrent = isCurrentPlaying,
                                    isPlaying = isCurrentPlaying && isPlaying,
                                    selectionMode = selectionMode,
                                    selected = isSelected,
                                    cyanAccent = cyanAccent,
                                    cardBg = cardBg,
                                    onClick = {
                                        if (selectionMode) {
                                            if (item.kvId > 0L) {
                                                selectedKvIds = if (isSelected) selectedKvIds - item.kvId else selectedKvIds + item.kvId
                                            }
                                        } else {
                                            onPlaySong(songModel, displayedSongs)
                                        }
                                    },
                                    onLongPress = {
                                        if (!selectionMode && item.kvId > 0L) {
                                            selectionMode = true
                                            selectedKvIds = setOf(item.kvId)
                                        }
                                    },
                                    onPlayNext = {
                                        onAddNextPlay(songModel)
                                        Toast.makeText(context, "已加入下一首播放：《${item.title}》", Toast.LENGTH_SHORT).show()
                                    },
                                    onAddToPlaylist = {
                                        batchAddToPlaylistSongs = listOf(songModel)
                                    },
                                    onMoreActions = onOpenSongActions?.let { handler -> { handler(songModel) } },
                                    onDelete = {
                                        pendingDeleteItems = listOf(item)
                                    }
                                )
                            }

                            if (loadingMore) {
                                item(key = "cloud_page_loading_more") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 16.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(color = cyanAccent, strokeWidth = 2.2.dp, modifier = Modifier.size(24.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                if (pullRefreshState.progress > 0.05f || pullRefreshState.isRefreshing) {
                    PullToRefreshContainer(
                        state = pullRefreshState,
                        modifier = Modifier.align(Alignment.TopCenter),
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = cyanAccent
                    )
                }
            }
        }
    }

    pendingDeleteItems?.let { targets ->
        val titleText = if (targets.size == 1) {
            "从云盘永久删除？"
        } else {
            "批量删除 ${targets.size} 首云盘歌曲？"
        }
        val bodyText = if (targets.size == 1) {
            "确认将《${targets.first().title}》从酷狗官方云盘中实时永久移除吗？删除后不可恢复。"
        } else {
            "确认将所选的 ${targets.size} 首云盘曲目从酷狗官方云盘永久移除吗？删除操作将实时同步至云端。"
        }
        AlertDialog(
            onDismissRequest = { if (!deleting) pendingDeleteItems = null },
            title = { Text(titleText, fontWeight = FontWeight.ExtraBold) },
            text = { Text(bodyText) },
            confirmButton = {
                TextButton(
                    enabled = !deleting,
                    onClick = {
                        val toDelete = targets
                        pendingDeleteItems = null
                        viewModel.deleteCloudSongsBatch(toDelete) { ok, msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            if (ok && selectionMode) {
                                selectionMode = false
                                selectedKvIds = emptySet()
                            }
                        }
                    }
                ) {
                    Text("永久删除", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(enabled = !deleting, onClick = { pendingDeleteItems = null }) {
                    Text("取消")
                }
            }
        )
    }

    batchAddToPlaylistSongs?.let { songsToAdd ->
        val leadSong = songsToAdd.firstOrNull()
        val createdLists = remember(playlists) {
            playlists.filter { it.isCreatedByMe && !it.isLiked && !it.isDefaultCollect }
        }
        if (leadSong != null) {
            AddToPlaylistDialog(
                song = leadSong,
                playlists = createdLists,
                onDismiss = { batchAddToPlaylistSongs = null },
                onSelectPlaylist = { pl ->
                    val targetListId = pl.resolveEffectiveListId()
                    batchAddToPlaylistSongs = null
                    if (targetListId > 0L) {
                        viewModel.addSongsToPlaylistBatch(targetListId, songsToAdd, pl.title) { _, msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                        if (selectionMode) {
                            selectionMode = false
                            selectedKvIds = emptySet()
                        }
                    }
                },
                onCreateNewPlaylist = {
                    showCreatePlaylistForBatch = true
                }
            )
        }
    }

    if (showCreatePlaylistForBatch) {
        CreatePlaylistDialog(
            onDismiss = { showCreatePlaylistForBatch = false },
            onConfirmWithCallback = { name, onDone ->
                viewModel.createPlaylist(name) { ok, msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    onDone(ok)
                    if (ok) showCreatePlaylistForBatch = false
                }
            }
        )
    }
}
