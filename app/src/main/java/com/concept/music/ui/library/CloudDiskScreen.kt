package com.concept.music.ui.library

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.data.model.CloudDiskQueryEngine
import com.concept.music.data.model.CloudDiskSortOption
import com.concept.music.data.model.CloudSongItem
import com.concept.music.data.model.Song
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.ui.components.AddToPlaylistDialog
import com.concept.music.ui.components.BatchSongDownloadDialog
import com.concept.music.ui.components.CreatePlaylistDialog
import com.concept.music.ui.components.FloatingLocateCurrentSongButton
import com.concept.music.ui.components.FloatingScrollToTopButton
import com.concept.music.ui.components.SongDownloadDialog
import com.concept.music.ui.components.conceptDragRangeSelectHost
import com.concept.music.ui.components.rememberConceptDragRangeSelectState
import com.concept.music.ui.components.smoothFastScrollToItem
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalGlobalOverlayCoversNavContent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.conceptBackdropSource
import com.concept.music.ui.theme.conceptCyanAccentColor
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptGoldAccentColor
import com.concept.music.ui.theme.rememberConceptBackdropState
import com.concept.music.ui.viewmodel.LibraryViewModel
import kotlinx.coroutines.launch

private val STANDALONE_CLOUD_UPLOAD_MIME_TYPES = arrayOf(
    "audio/*",
    "application/ogg",
    "application/octet-stream"
)

/**
 * 独立「音乐云盘」全屏页面：
 * - 无框沉浸式歌曲列表、流体容量仪表卡、双源本地上传与实时队列进度；
 * - 页内「多选」与「排序」工具条 + 顶栏全选/反选 + 底部悬浮多选 Dock；
 * - 真实酷狗云端同步删除与受权限开关门控的云盘原文件单曲/批量下载。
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
    onOpenSongActions: ((Song) -> Unit)? = null,
    onOpenDownloadSettings: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }
    val isDark = LocalIsDarkTheme.current
    val adaptive = LocalConceptAdaptiveInfo.current
    val summary by viewModel.cloudDiskSummary.collectAsStateWithLifecycle()
    val loading by viewModel.cloudDiskLoading.collectAsStateWithLifecycle()
    val loadingMore by viewModel.cloudDiskLoadingMore.collectAsStateWithLifecycle()
    val deleting by viewModel.cloudDiskDeleting.collectAsStateWithLifecycle()
    val errorMessage by viewModel.cloudDiskError.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val uploadTasks by viewModel.cloudUploadTasks.collectAsStateWithLifecycle()
    val localTracks by viewModel.localTracks.collectAsStateWithLifecycle()
    val permissionState by AppPermissionManager.state.collectAsStateWithLifecycle()
    val downloadEnabled = permissionState.musicDownloadEnabled

    val cyanAccent = conceptCyanAccentColor()
    val goldAccent = conceptGoldAccentColor()
    val cardBg = conceptFloatingCardColor()
    val elevatedBg = conceptElevatedSurfaceColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var sortOption by remember { mutableStateOf(CloudDiskSortOption.LATEST) }
    var showSortPopup by remember { mutableStateOf(false) }
    var isSortPopupClosing by remember { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedKvIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var pendingDeleteItems by remember { mutableStateOf<List<CloudSongItem>?>(null) }
    var batchAddToPlaylistSongs by remember { mutableStateOf<List<Song>?>(null) }
    var showCreatePlaylistForBatch by remember { mutableStateOf(false) }
    var singleDownloadSong by remember { mutableStateOf<Song?>(null) }
    var batchDownloadSongs by remember { mutableStateOf<List<Song>?>(null) }
    var showLocalLibraryUploadPicker by remember { mutableStateOf(false) }
    var refreshSpin by remember { mutableIntStateOf(0) }

    val uploadFilePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.enqueueCloudUploadFromUris(appContext, uris) { msg ->
                Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val launchDeviceAudioPicker: () -> Unit = {
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.LOCAL_AUDIO_IMPORT)) {
            Toast.makeText(
                appContext,
                "已在权限管理中关闭「本地音乐与目录扫描」权限，请先在「设置 -> 权限管理」中开启后再上传本地音频",
                Toast.LENGTH_LONG
            ).show()
        } else {
            runCatching {
                uploadFilePickerLauncher.launch(STANDALONE_CLOUD_UPLOAD_MIME_TYPES)
            }.onFailure {
                Toast.makeText(appContext, "当前设备未找到系统音频文件选择器", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val openLocalLibraryPicker: () -> Unit = {
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.LOCAL_AUDIO_IMPORT)) {
            Toast.makeText(
                appContext,
                "已在权限管理中关闭「本地音乐与目录扫描」权限，请先在「设置 -> 权限管理」中开启后再上传本地音频",
                Toast.LENGTH_LONG
            ).show()
        } else if (localTracks.isEmpty()) {
            Toast.makeText(appContext, "本地曲库暂无已扫描曲目，请先在「本地音乐」导入目录或直接选择手机文件", Toast.LENGTH_LONG).show()
        } else {
            showLocalLibraryUploadPicker = true
        }
    }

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
        CloudDiskQueryEngine.filterAndSort(summary.songs, searchQuery, sortOption)
    }

    val visibleKvIds = remember(displayedItems) {
        displayedItems.mapNotNull { it.kvId.takeIf { id -> id > 0L } }.toSet()
    }

    LaunchedEffect(visibleKvIds, selectionMode) {
        if (selectionMode) {
            if (visibleKvIds.isEmpty()) {
                selectionMode = false
                selectedKvIds = emptySet()
            } else {
                val pruned = selectedKvIds.intersect(visibleKvIds)
                if (pruned.size != selectedKvIds.size) {
                    selectedKvIds = pruned
                }
            }
        }
    }

    val displayedSongs = remember(displayedItems) {
        displayedItems.map { it.toSong() }
    }
    val selectedItems = remember(displayedItems, selectedKvIds) {
        displayedItems.filter { it.kvId in selectedKvIds }
    }
    val selectedBytes = remember(selectedItems) {
        selectedItems.sumOf { it.fileSize.coerceAtLeast(0L) }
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
                ConceptScrollAwareTopBarContainer(
                    isScrolled = isCloudTopBarScrolled
                ) {
                    TopAppBar(
                        title = {
                            Column {
                                Text(
                                    text = if (selectionMode) "已选 ${selectedKvIds.size} 首" else "音乐云盘",
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 19.sp
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (selectionMode) {
                                    Text(
                                        text = if (selectedBytes > 0L) "共 ${CloudDiskQueryEngine.formatBytes(selectedBytes)}" else "点击曲目可批量管理",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = subText,
                                            fontSize = 11.sp
                                        )
                                    )
                                } else if (summary.songs.isNotEmpty()) {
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
                                    contentDescription = if (selectionMode) "退出多选" else "返回"
                                )
                            }
                        },
                        actions = {
                            if (selectionMode) {
                                val allSelected = visibleKvIds.isNotEmpty() && selectedKvIds.size == visibleKvIds.size
                                if (visibleKvIds.isNotEmpty()) {
                                    TextButton(
                                        onClick = { selectedKvIds = visibleKvIds - selectedKvIds },
                                        contentPadding = PaddingValues(horizontal = 8.dp)
                                    ) {
                                        Text(
                                            text = "反选",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = cyanAccent
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        selectedKvIds = if (allSelected) emptySet() else visibleKvIds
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
            }
        ) { innerPadding ->
            val cloudPageBackdropState = rememberConceptBackdropState()
            val cloudDragSelectState = rememberConceptDragRangeSelectState()
            val cloudPageScrollScope = rememberCoroutineScope()
            val displayedCloudKvIds = remember(displayedItems) {
                displayedItems.map { it.kvId }
            }
            val playingCloudIndex = remember(displayedSongs, currentPlayingSongId) {
                if (currentPlayingSongId.isNullOrBlank()) {
                    -1
                } else {
                    displayedSongs.indexOfFirst { songModel ->
                        songModel.id == currentPlayingSongId ||
                            (songModel.hash.isNotBlank() && currentPlayingSongId.contains(songModel.hash.take(8), ignoreCase = true))
                    }
                }
            }
            val showCloudScrollToTop by remember(listState, selectionMode) {
                derivedStateOf {
                    !selectionMode && (
                        listState.firstVisibleItemIndex > 2 ||
                            (listState.firstVisibleItemIndex == 2 && listState.firstVisibleItemScrollOffset > 100)
                        )
                }
            }
            val showCloudLocateButton = !selectionMode && playingCloudIndex >= 0
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter
            ) {
                val horizontalPad = if (adaptive.isLargeScreenDevice) adaptive.horizontalContentPadding else 16.dp
                LazyColumn(
                    state = listState,
                    userScrollEnabled = !cloudDragSelectState.isDragSelecting,
                    modifier = Modifier
                        .widthIn(max = 880.dp)
                        .fillMaxSize()
                        .conceptBackdropSource(
                            state = cloudPageBackdropState,
                            enabled = selectionMode || showCloudScrollToTop || showCloudLocateButton
                        )
                        .conceptDragRangeSelectHost(
                            state = cloudDragSelectState,
                            listState = listState,
                            enabled = displayedCloudKvIds.isNotEmpty(),
                            isMultiSelectMode = selectionMode,
                            orderedKeys = displayedCloudKvIds,
                            selectedKeys = selectedKvIds,
                            onSelectionChange = { selectedKvIds = it },
                            itemInfoToDataIndex = { info ->
                                if (info.contentType == "cloud_song_row") {
                                    (info.key as? String)?.substringAfterLast('_')?.toIntOrNull() ?: -1
                                } else -1
                            },
                            onEnterMultiSelect = { key ->
                                selectionMode = true
                                selectedKvIds = setOf(key)
                            },
                            isKeySelectable = { it > 0L }
                        ),
                    contentPadding = PaddingValues(
                        start = horizontalPad,
                        end = horizontalPad,
                        top = 6.dp,
                        bottom = if (selectionMode) 176.dp else 132.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    // 1. 搜索框平滑展开区（120Hz 单次测量零抖动展开/收起）
                    item(key = "cloud_search_bar") {
                        val cloudSearchVisible = searchExpanded && !selectionMode
                        val cloudFocusManager = androidx.compose.ui.platform.LocalFocusManager.current
                        LaunchedEffect(cloudSearchVisible) {
                            if (!cloudSearchVisible) {
                                cloudFocusManager.clearFocus(force = false)
                            }
                        }
                        com.concept.music.ui.theme.ConceptSmoothCollapsible(
                            expanded = cloudSearchVisible,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                placeholder = {
                                    Text(
                                        com.concept.music.util.breezeText(
                                            "搜索云盘歌名、歌手、专辑或格式 (如 flac)...",
                                            "Search cloud tracks, artists, albums, formats..."
                                        ),
                                        fontSize = 13.sp
                                    )
                                },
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
                                    focusedBorderColor = Color.Transparent,
                                    unfocusedBorderColor = Color.Transparent
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 8.dp)
                            )
                        }
                    }

                    // 2. 顶部雅致云端容量仪表与操作概览卡
                    item(key = "cloud_hero_overview") {
                        Column {
                            CloudStorageOverviewHeroCard(
                                summary = summary,
                                displayedCount = displayedItems.size,
                                localLibraryCount = localTracks.size,
                                cyanAccent = cyanAccent,
                                goldAccent = goldAccent,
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
                                },
                                onUploadFromDeviceFiles = launchDeviceAudioPicker,
                                onUploadFromLocalLibrary = openLocalLibraryPicker
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                        }
                    }

                    // 3. 实时上传进度队列面板
                    if (uploadTasks.isNotEmpty()) {
                        item(key = "cloud_upload_queue") {
                            Column {
                                CloudUploadQueueCard(
                                    tasks = uploadTasks,
                                    cyanAccent = cyanAccent,
                                    isDark = isDark,
                                    onRetryTask = { taskId ->
                                        viewModel.retryCloudUploadTask(appContext, taskId) { msg ->
                                            if (msg.isNotBlank()) Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onCancelTask = { viewModel.cancelCloudUploadTask(it) },
                                    onCancelAll = { viewModel.cancelAllCloudUploads() },
                                    onClearFinished = { viewModel.clearFinishedCloudUploadTasks() }
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                            }
                        }
                    }

                    // 4. 页内工具条：状态计数 + 页内「多选」+「排序」锚点浮窗 + 同步刷新
                    if (summary.songs.isNotEmpty()) {
                        item(key = "cloud_sort_bar", contentType = "cloud_sort_bar") {
                            CloudDiskActionToolbar(
                                summaryText = when {
                                    searchQuery.isNotBlank() -> "匹配到 ${displayedItems.size} 首曲目"
                                    loadingMore || summary.hasMore -> "同步中 · 已加载 ${summary.songs.size} 首"
                                    else -> "云盘曲目"
                                },
                                canShowMultiSelect = displayedItems.isNotEmpty() && !selectionMode,
                                sortOption = sortOption,
                                showSortPopup = showSortPopup,
                                isSortPopupClosing = isSortPopupClosing,
                                loading = loading,
                                refreshSpin = refreshSpin,
                                cyanAccent = cyanAccent,
                                elevatedBg = elevatedBg,
                                subText = subText,
                                onEnterMultiSelect = {
                                    showSortPopup = false
                                    selectionMode = true
                                    selectedKvIds = emptySet()
                                },
                                onToggleSortPopup = { showSortPopup = !showSortPopup },
                                onDismissSortPopup = { showSortPopup = false },
                                onSortClosingChanged = { isSortPopupClosing = it },
                                onSelectSort = { next ->
                                    val changed = next != sortOption
                                    sortOption = next
                                    showSortPopup = false
                                    if (changed && listState.firstVisibleItemIndex > 0) {
                                        cloudPageScrollScope.launch {
                                            listState.smoothFastScrollToItem(0)
                                        }
                                    }
                                },
                                onRefresh = {
                                    refreshSpin += 1
                                    viewModel.loadCloudDisk(force = true)
                                }
                            )
                        }
                    }

                    // 5. 无框沉浸式歌曲列表态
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
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp)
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
                                        Text(
                                            text = errorMessage ?: "云盘加载失败",
                                            color = subText,
                                            fontSize = 13.5.sp,
                                            textAlign = TextAlign.Center
                                        )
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
                                CloudDiskEmptyPlaceholder(
                                    isFilteredEmpty = summary.songs.isNotEmpty(),
                                    localLibraryCount = localTracks.size,
                                    cyanAccent = cyanAccent,
                                    cardBg = cardBg,
                                    onUploadFromDeviceFiles = launchDeviceAudioPicker,
                                    onUploadFromLocalLibrary = openLocalLibraryPicker
                                )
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

                                CloudSongRow(
                                    index = index + 1,
                                    item = item,
                                    isCurrent = isCurrentPlaying,
                                    isPlaying = isCurrentPlaying && isPlaying,
                                    selectionMode = selectionMode,
                                    selected = isSelected,
                                    downloadEnabled = downloadEnabled,
                                    cyanAccent = cyanAccent,
                                    goldAccent = goldAccent,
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
                                    onDownload = {
                                        singleDownloadSong = songModel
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

                val showCloudPagePullRefresh by remember(pullRefreshState) {
                    derivedStateOf { pullRefreshState.progress > 0.05f || pullRefreshState.isRefreshing }
                }
                if (showCloudPagePullRefresh) {
                    PullToRefreshContainer(
                        state = pullRefreshState,
                        modifier = Modifier.align(Alignment.TopCenter),
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = cyanAccent
                    )
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(end = 18.dp, bottom = 104.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FloatingScrollToTopButton(
                        visible = showCloudScrollToTop,
                        accentColor = ConceptPrimary,
                        backdropState = cloudPageBackdropState,
                        onClick = {
                            cloudPageScrollScope.launch {
                                listState.smoothFastScrollToItem(0)
                            }
                        }
                    )

                    FloatingLocateCurrentSongButton(
                        visible = showCloudLocateButton,
                        accentColor = ConceptPrimary,
                        backdropState = cloudPageBackdropState,
                        onClick = {
                            if (playingCloudIndex >= 0) {
                                cloudPageScrollScope.launch {
                                    val headerOffset = 2 +
                                        (if (uploadTasks.isNotEmpty()) 1 else 0) +
                                        (if (summary.songs.isNotEmpty()) 1 else 0)
                                    val targetLazyIndex = (headerOffset + playingCloudIndex - 2).coerceAtLeast(0)
                                    listState.smoothFastScrollToItem(targetLazyIndex)
                                }
                            }
                        }
                    )
                }

                CloudMultiSelectFloatingDock(
                    visible = selectionMode,
                    selectedItems = selectedItems,
                    deleting = deleting,
                    downloadEnabled = downloadEnabled,
                    cyanAccent = cyanAccent,
                    backdropState = cloudPageBackdropState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 90.dp),
                    onPlaySelected = { chosenSongs ->
                        onPlaySong(chosenSongs.first(), chosenSongs)
                        selectionMode = false
                        selectedKvIds = emptySet()
                    },
                    onPlayNextSelected = { chosenSongs ->
                        chosenSongs.asReversed().forEach { onAddNextPlay(it) }
                        Toast.makeText(context, "已将 ${chosenSongs.size} 首云盘歌曲加入下一首播放", Toast.LENGTH_SHORT).show()
                        selectionMode = false
                        selectedKvIds = emptySet()
                    },
                    onAddToPlaylistSelected = { chosenSongs ->
                        batchAddToPlaylistSongs = chosenSongs
                    },
                    onDownloadSelected = { chosenSongs ->
                        batchDownloadSongs = chosenSongs
                    },
                    onDeleteSelected = { chosenItems ->
                        pendingDeleteItems = chosenItems
                    }
                )
            }
        }
    }

    pendingDeleteItems?.let { targets ->
        CloudDeleteConfirmDialog(
            targets = targets,
            deleting = deleting,
            onDismiss = { if (!deleting) pendingDeleteItems = null },
            onConfirm = {
                val toDelete = targets
                pendingDeleteItems = null
                viewModel.deleteCloudSongsBatch(toDelete) { ok, msg ->
                    Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                    if (ok && selectionMode) {
                        selectionMode = false
                        selectedKvIds = emptySet()
                    }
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
                batchCount = songsToAdd.size,
                onDismiss = { batchAddToPlaylistSongs = null },
                onSelectPlaylist = { pl ->
                    batchAddToPlaylistSongs = null
                    viewModel.addSongsToPlaylistBatch(pl, songsToAdd) { _, msg ->
                        Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                    }
                    if (selectionMode) {
                        selectionMode = false
                        selectedKvIds = emptySet()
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
                    Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                    onDone(ok)
                    if (ok) showCreatePlaylistForBatch = false
                }
            }
        )
    }

    singleDownloadSong?.let { targetSong ->
        SongDownloadDialog(
            song = targetSong,
            onDismiss = { singleDownloadSong = null },
            onOpenDownloadSettings = onOpenDownloadSettings
        )
    }

    batchDownloadSongs?.let { targets ->
        if (targets.isNotEmpty()) {
            BatchSongDownloadDialog(
                songs = targets,
                sourceTitle = "音乐云盘",
                onDismiss = { batchDownloadSongs = null },
                onOpenDownloadSettings = onOpenDownloadSettings,
                onEnqueued = { enqueuedCount ->
                    if (enqueuedCount > 0 && selectionMode) {
                        selectionMode = false
                        selectedKvIds = emptySet()
                    }
                }
            )
        }
    }

    if (showLocalLibraryUploadPicker) {
        LocalTracksCloudUploadPickerSheet(
            localTracks = localTracks,
            onDismiss = { showLocalLibraryUploadPicker = false },
            onConfirmUpload = { chosenTracks ->
                showLocalLibraryUploadPicker = false
                viewModel.enqueueCloudUploadFromLocalTracks(appContext, chosenTracks) { msg ->
                    Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}
