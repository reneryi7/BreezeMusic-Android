package com.concept.music.ui.library

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.CloudDiskQueryEngine
import com.concept.music.data.model.CloudDiskSortOption
import com.concept.music.data.model.CloudDiskSummary
import com.concept.music.data.model.CloudSongItem
import com.concept.music.data.model.Song
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.ui.components.AddToPlaylistDialog
import com.concept.music.ui.components.BadgeTag
import com.concept.music.ui.components.BatchSongDownloadDialog
import com.concept.music.ui.components.ConceptAnchoredPopup
import com.concept.music.ui.components.ConceptPopupMenuItemRow
import com.concept.music.ui.components.ConceptSoftFloatingVisibility
import com.concept.music.ui.components.CreatePlaylistDialog
import com.concept.music.ui.components.LibraryShortcutGlyph
import com.concept.music.ui.components.PlayingAudioWaveIndicator
import com.concept.music.ui.components.RefinedShortcutBadge
import com.concept.music.ui.components.conceptDragRangeSelectHost
import com.concept.music.ui.components.rememberConceptDragRangeSelectState
import com.concept.music.ui.components.SongDownloadDialog
import com.concept.music.ui.components.conceptSoftPopupShadow
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.theme.ConceptBackdropState
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.FrostedGlassVariant
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.colorOsFrostedGlass
import com.concept.music.ui.theme.conceptBackdropSource
import com.concept.music.ui.theme.conceptCyanAccentColor
import com.concept.music.ui.theme.rememberConceptBackdropState
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptGoldAccentColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.LibraryViewModel
import java.util.Locale

private val CLOUD_UPLOAD_AUDIO_MIME_TYPES = arrayOf(
    "audio/*",
    "application/ogg",
    "application/octet-stream"
)

/**
 * 可嵌入「本地/云盘」双页中心的沉浸式音乐云盘内容组件：
 * - 无框沉浸式歌曲列表（透明直通背景，仅选中/播放态柔润色阶高亮）；
 * - 页内工具栏直接提供「多选」与「排序」入口，搭配底部悬浮圆角批量操作 Dock；
 * - 支持双入口本地上传（系统多选音频文件 + 从本地音乐曲库挑选），实时队列进度可取消/重试；
 * - 删除操作实时同步酷狗云端并回读容量；下载入口遵循 AppPermissionManager 权限开关门控。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun CloudDiskTabContent(
    viewModel: LibraryViewModel,
    isLoggedIn: Boolean,
    searchQuery: String,
    selectionMode: Boolean,
    selectedKvIds: Set<Long>,
    onSelectionModeChange: (Boolean) -> Unit,
    onSelectedKvIdsChange: (Set<Long>) -> Unit,
    currentPlayingSongId: String? = null,
    isPlaying: Boolean = false,
    onLogin: () -> Unit = {},
    onPlaySong: (Song, List<Song>) -> Unit,
    onAddNextPlay: (Song) -> Unit = {},
    onOpenSongActions: ((Song) -> Unit)? = null,
    onOpenDownloadSettings: (() -> Unit)? = null,
    onTopScrolledChanged: (Boolean) -> Unit = {}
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

    var sortOption by remember { mutableStateOf(CloudDiskSortOption.LATEST) }
    var showSortPopup by remember { mutableStateOf(false) }
    var isSortPopupClosing by remember { mutableStateOf(false) }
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
                uploadFilePickerLauncher.launch(CLOUD_UPLOAD_AUDIO_MIME_TYPES)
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
    LaunchedEffect(listState, isLoggedIn) {
        if (!isLoggedIn) {
            onTopScrolledChanged(false)
        } else {
            snapshotFlow { listState.canScrollBackward }
                .collect { onTopScrolledChanged(it) }
        }
    }

    LaunchedEffect(isLoggedIn) {
        if (isLoggedIn) {
            viewModel.loadCloudDisk(force = false)
        }
    }

    LaunchedEffect(pullRefreshState.isRefreshing) {
        if (pullRefreshState.isRefreshing) {
            if (isLoggedIn) {
                viewModel.loadCloudDisk(force = true)
            } else {
                pullRefreshState.endRefresh()
            }
        }
    }
    LaunchedEffect(loading) {
        if (!loading && pullRefreshState.isRefreshing) {
            pullRefreshState.endRefresh()
        }
    }

    if (!isLoggedIn) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = cardBg,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 26.dp, vertical = 38.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    RefinedShortcutBadge(
                        glyph = LibraryShortcutGlyph.CLOUD_DISK,
                        accentColor = cyanAccent,
                        size = 64.dp
                    )
                    Text(
                        text = "登录开启音乐云盘",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 19.sp
                        ),
                        color = primaryText
                    )
                    Text(
                        text = "登录酷狗账号后即可实时同步您在各端上传的私有无损曲库，并支持本地音频极速上传与云端管理",
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                        color = subText,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = onLogin,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = cyanAccent, contentColor = Color(0xFF06161B)),
                        contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("登录酷狗账号", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                    }
                }
            }
        }
        return
    }

    val displayedItems = remember(summary.songs, searchQuery, sortOption) {
        CloudDiskQueryEngine.filterAndSort(summary.songs, searchQuery, sortOption)
    }

    val displayedSongs = remember(displayedItems) {
        displayedItems.map { it.toSong() }
    }

    val selectedItems = remember(displayedItems, selectedKvIds) {
        displayedItems.filter { it.kvId in selectedKvIds }
    }

    val cloudTabBackdropState = rememberConceptBackdropState()
    val cloudTabDragSelectState = rememberConceptDragRangeSelectState()
    val displayedCloudKvIds = remember(displayedItems) {
        displayedItems.map { it.kvId }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(pullRefreshState.nestedScrollConnection),
        contentAlignment = Alignment.TopCenter
    ) {
        val horizontalPad = if (adaptive.isLargeScreenDevice) adaptive.horizontalContentPadding else 16.dp
        LazyColumn(
            state = listState,
            userScrollEnabled = !cloudTabDragSelectState.isDragSelecting,
            modifier = Modifier
                .widthIn(max = 880.dp)
                .fillMaxSize()
                .conceptBackdropSource(
                    state = cloudTabBackdropState,
                    enabled = selectionMode
                )
                .conceptDragRangeSelectHost(
                    state = cloudTabDragSelectState,
                    listState = listState,
                    enabled = displayedCloudKvIds.isNotEmpty(),
                    isMultiSelectMode = selectionMode,
                    orderedKeys = displayedCloudKvIds,
                    selectedKeys = selectedKvIds,
                    onSelectionChange = onSelectedKvIdsChange,
                    itemInfoToDataIndex = { info ->
                        if (info.contentType == "cloud_song_row") {
                            (info.key as? String)?.substringAfterLast('_')?.toIntOrNull() ?: -1
                        } else -1
                    },
                    onEnterMultiSelect = { key ->
                        onSelectionModeChange(true)
                        onSelectedKvIdsChange(setOf(key))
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
            // 1. 顶部云盘容量仪表与核心动作 Hero 卡
            item(key = "cloud_tab_hero") {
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

            // 2. 实时上传进度队列面板（有上传记录时自动展开）
            if (uploadTasks.isNotEmpty()) {
                item(key = "cloud_tab_upload_queue") {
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

            // 3. 页内工具条：左侧结果摘要 + 右侧「多选」「排序」「刷新」
            if (summary.songs.isNotEmpty()) {
                item(key = "cloud_tab_toolbar") {
                    CloudDiskActionToolbar(
                        summaryText = when {
                            searchQuery.isNotBlank() -> "匹配到 ${displayedItems.size} 首云盘曲目"
                            loadingMore || summary.hasMore -> "同步中 · 已加载 ${summary.songs.size} 首"
                            else -> "云盘曲目 · 共 ${maxOf(summary.totalCount, summary.songs.size)} 首"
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
                            onSelectionModeChange(true)
                            onSelectedKvIdsChange(emptySet())
                        },
                        onToggleSortPopup = { showSortPopup = !showSortPopup },
                        onDismissSortPopup = { showSortPopup = false },
                        onSortClosingChanged = { isSortPopupClosing = it },
                        onSelectSort = { next ->
                            sortOption = next
                            showSortPopup = false
                        },
                        onRefresh = {
                            refreshSpin += 1
                            viewModel.loadCloudDisk(force = true)
                        }
                    )
                }
            }

            // 4. 云盘主内容区
            when {
                loading && summary.songs.isEmpty() -> {
                    item(key = "cloud_tab_loading") {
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
                    item(key = "cloud_tab_error") {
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
                    item(key = "cloud_tab_empty") {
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
                        key = { idx, item -> "cloud_tab_row_${item.kvId}_${item.hash}_$idx" },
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
                                        onSelectedKvIdsChange(if (isSelected) selectedKvIds - item.kvId else selectedKvIds + item.kvId)
                                    }
                                } else {
                                    onPlaySong(songModel, displayedSongs)
                                }
                            },
                            onLongPress = {
                                if (!selectionMode && item.kvId > 0L) {
                                    onSelectionModeChange(true)
                                    onSelectedKvIdsChange(setOf(item.kvId))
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
                        item(key = "cloud_tab_loading_more") {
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

        val showCloudTabPullRefresh by remember(pullRefreshState) {
            derivedStateOf { pullRefreshState.progress > 0.05f || pullRefreshState.isRefreshing }
        }
        if (showCloudTabPullRefresh) {
            PullToRefreshContainer(
                state = pullRefreshState,
                modifier = Modifier.align(Alignment.TopCenter),
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = cyanAccent
            )
        }

        // 底部无框圆角悬浮批量多选 Dock（自动避让 MiniPlayerBar，与本地音乐页保持完全一致的交互质感）
        CloudMultiSelectFloatingDock(
            visible = selectionMode,
            selectedItems = selectedItems,
            deleting = deleting,
            downloadEnabled = downloadEnabled,
            cyanAccent = cyanAccent,
            backdropState = cloudTabBackdropState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 90.dp),
            onPlaySelected = { chosenSongs ->
                onPlaySong(chosenSongs.first(), chosenSongs)
                onSelectionModeChange(false)
                onSelectedKvIdsChange(emptySet())
            },
            onPlayNextSelected = { chosenSongs ->
                chosenSongs.asReversed().forEach { onAddNextPlay(it) }
                Toast.makeText(context, "已将 ${chosenSongs.size} 首云盘歌曲加入下一首播放", Toast.LENGTH_SHORT).show()
                onSelectionModeChange(false)
                onSelectedKvIdsChange(emptySet())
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
                        onSelectionModeChange(false)
                        onSelectedKvIdsChange(emptySet())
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
                        onSelectionModeChange(false)
                        onSelectedKvIdsChange(emptySet())
                    }
                },
                onCreateNewPlaylist = { showCreatePlaylistForBatch = true }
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
                        onSelectionModeChange(false)
                        onSelectedKvIdsChange(emptySet())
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

/**
 * 云盘页内工具条：状态计数 + 「多选」无框色阶按钮 + 「排序」锚点浮窗 + 同步刷新图标
 */
@Composable
internal fun CloudDiskActionToolbar(
    summaryText: String,
    canShowMultiSelect: Boolean,
    sortOption: CloudDiskSortOption,
    showSortPopup: Boolean,
    isSortPopupClosing: Boolean,
    loading: Boolean,
    refreshSpin: Int,
    cyanAccent: Color,
    elevatedBg: Color,
    subText: Color,
    onEnterMultiSelect: () -> Unit,
    onToggleSortPopup: () -> Unit,
    onDismissSortPopup: () -> Unit,
    onSortClosingChanged: (Boolean) -> Unit,
    onSelectSort: (CloudDiskSortOption) -> Unit,
    onRefresh: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = summaryText,
            color = subText,
            fontSize = 12.2.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 4.dp, end = 6.dp)
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (canShowMultiSelect) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = elevatedBg,
                    modifier = Modifier.softCardClickable(shape = RoundedCornerShape(14.dp), onClick = onEnterMultiSelect)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Checklist,
                            contentDescription = "多选云盘歌曲",
                            tint = cyanAccent,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "多选",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            Box {
                LocalFilterAnchorButton(
                    icon = Icons.Rounded.SwapVert,
                    label = sortOption.label,
                    active = sortOption != CloudDiskSortOption.LATEST,
                    expanded = showSortPopup && !isSortPopupClosing,
                    accentColor = ConceptPrimary,
                    containerBg = elevatedBg,
                    onClick = onToggleSortPopup
                )
                LocalFilterFloatingPopup(
                    expanded = showSortPopup,
                    title = "云盘排序方式",
                    popupWidth = 178.dp,
                    onDismiss = onDismissSortPopup,
                    onClosingStateChanged = onSortClosingChanged,
                    items = CloudDiskSortOption.entries.map { opt ->
                        FilterPopupOption(
                            key = opt.key,
                            label = opt.label,
                            subtitle = opt.shortHint,
                            count = null,
                            selected = opt == sortOption,
                            accentColor = if (opt == CloudDiskSortOption.FILE_SIZE) cyanAccent else ConceptPrimary
                        )
                    },
                    onSelect = { key ->
                        val next = CloudDiskSortOption.entries.firstOrNull { it.key == key } ?: CloudDiskSortOption.LATEST
                        onSelectSort(next)
                    }
                )
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = elevatedBg,
                modifier = Modifier
                    .size(32.dp)
                    .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                        if (!loading) onRefresh()
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    ConceptFluidRefreshIcon(
                        tint = cyanAccent,
                        isRefreshing = loading,
                        spinTrigger = refreshSpin,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

/**
 * 顶部云端存储容量仪表与核心动作 Hero 卡（与 LocalLibraryHeroCard 视觉高度统一）：
 * 左侧环形存储指示器，右侧曲目总数/无损数/空间占用，底部「播放全部」「随机」「上传音乐」双入口浮窗。
 */
@Composable
internal fun CloudStorageOverviewHeroCard(
    summary: CloudDiskSummary,
    displayedCount: Int,
    localLibraryCount: Int,
    cyanAccent: Color,
    goldAccent: Color,
    isDark: Boolean,
    onPlayAll: () -> Unit,
    onShufflePlay: () -> Unit,
    onUploadFromDeviceFiles: () -> Unit,
    onUploadFromLocalLibrary: () -> Unit
) {
    var showUploadSourcePopup by remember { mutableStateOf(false) }

    val rawProgress = if (summary.maxBytes > 0L) {
        (summary.usedBytes.toFloat() / summary.maxBytes.toFloat()).coerceIn(0f, 1f)
    } else if (summary.songs.isNotEmpty()) {
        0.18f
    } else 0f

    val animatedProgress by animateFloatAsState(
        targetValue = rawProgress,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "cloudStorageProgress"
    )

    val hiResCount = remember(summary.songs) {
        summary.songs.count { it.effectiveQuality == AudioQuality.HI_RES }
    }
    val losslessCount = remember(summary.songs) {
        summary.songs.count { it.effectiveQuality == AudioQuality.LOSSLESS }
    }
    val localSumBytes = remember(summary.songs) { summary.songs.sumOf { it.fileSize } }
    val effectiveUsedBytes = if (summary.usedBytes > 0L) summary.usedBytes else localSumBytes

    val heroBrush = if (isDark) {
        Brush.linearGradient(
            colors = listOf(Color(0xFF112A32), Color(0xFF132034), Color(0xFF141B2B))
        )
    } else {
        Brush.linearGradient(
            colors = listOf(Color(0xFFE0F7F5), Color(0xFFEDF5FF), Color(0xFFF7FAFF))
        )
    }

    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        shape = RoundedCornerShape(26.dp),
        color = Color.Transparent,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(heroBrush)
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // 雅致环形云容量指示器
                Box(modifier = Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokePx = 4.2.dp.toPx()
                        val inset = strokePx / 2f
                        val arcSize = Size(size.width - strokePx, size.height - strokePx)
                        drawArc(
                            color = cyanAccent.copy(alpha = 0.16f),
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                        drawArc(
                            brush = Brush.sweepGradient(
                                colors = listOf(cyanAccent, ConceptPrimary, cyanAccent)
                            ),
                            startAngle = -90f,
                            sweepAngle = 360f * animatedProgress.coerceAtLeast(0.04f),
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                    }
                    RefinedShortcutBadge(
                        glyph = LibraryShortcutGlyph.CLOUD_DISK,
                        accentColor = cyanAccent,
                        size = 36.dp
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = "${maxOf(summary.totalCount, summary.songs.size)}",
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontWeight = FontWeight.Black,
                                fontSize = 24.sp
                            ),
                            color = primaryText
                        )
                        Text(
                            text = "首云端珍藏",
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp
                            ),
                            color = primaryText.copy(alpha = 0.86f),
                            modifier = Modifier.padding(bottom = 2.dp)
                        )
                    }

                    if (hiResCount > 0 || losslessCount > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (hiResCount > 0) {
                                Surface(
                                    shape = RoundedCornerShape(7.dp),
                                    color = goldAccent.copy(alpha = if (isDark) 0.18f else 0.14f)
                                ) {
                                    Text(
                                        text = "$hiResCount 首 Hi-Res",
                                        color = goldAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            if (losslessCount > 0) {
                                Surface(
                                    shape = RoundedCornerShape(7.dp),
                                    color = cyanAccent.copy(alpha = if (isDark) 0.18f else 0.14f)
                                ) {
                                    Text(
                                        text = "$losslessCount 首无损",
                                        color = cyanAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }

                    val spaceDesc = when {
                        summary.maxBytes > 0L ->
                            "存储占用 ${CloudDiskQueryEngine.formatBytes(effectiveUsedBytes)} / ${CloudDiskQueryEngine.formatBytes(summary.maxBytes)}"
                        effectiveUsedBytes > 0L ->
                            "已同步曲目体积 ${CloudDiskQueryEngine.formatBytes(effectiveUsedBytes)}"
                        else ->
                            "酷狗私有云 · 多端实时同步"
                    }
                    Text(
                        text = spaceDesc,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                        color = subText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 底部动作行：播放全部 / 随机 / 上传音乐（锚点双源浮窗）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    enabled = displayedCount > 0,
                    onClick = onPlayAll,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cyanAccent,
                        contentColor = if (isDark) Color(0xFF062024) else Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 15.dp, vertical = 9.dp),
                    modifier = Modifier.height(38.dp)
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("播放全部", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }

                FilledTonalButton(
                    enabled = displayedCount > 0,
                    onClick = onShufflePlay,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                    modifier = Modifier.height(38.dp)
                ) {
                    Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("随机", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }

                Spacer(modifier = Modifier.weight(1f))

                Box {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = cyanAccent.copy(alpha = if (isDark) 0.18f else 0.14f),
                        modifier = Modifier
                            .height(38.dp)
                            .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                showUploadSourcePopup = true
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudUpload,
                                contentDescription = "上传音乐到云盘",
                                tint = cyanAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "上传音乐",
                                color = cyanAccent,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    ConceptAnchoredPopup(
                        expanded = showUploadSourcePopup,
                        onDismissRequest = { showUploadSourcePopup = false },
                        width = 236.dp,
                        alignment = Alignment.TopEnd,
                        anchorOffsetY = 44.dp,
                        cornerRadius = 18.dp
                    ) { requestAnimatedDismiss ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "选择上传方式",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = subText,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                            ConceptPopupMenuItemRow(
                                text = "选择手机音频文件（多选）",
                                icon = Icons.Rounded.AudioFile,
                                iconTint = cyanAccent,
                                onClick = {
                                    requestAnimatedDismiss { onUploadFromDeviceFiles() }
                                }
                            )
                            ConceptPopupMenuItemRow(
                                text = if (localLibraryCount > 0) "从本地曲库挑选 ($localLibraryCount 首)" else "从本地曲库挑选",
                                icon = Icons.Rounded.LibraryMusic,
                                iconTint = ConceptPrimary,
                                onClick = {
                                    requestAnimatedDismiss { onUploadFromLocalLibrary() }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 沉浸式无框云盘曲目行：
 * - 常规态完全透明融入舞台背景，彻底告别套框卡片感；
 * - 选中态 / 当前播放态通过 drawBehind 渲染 16dp 圆角柔润色阶高亮；
 * - 左侧 2 位编号或声波指示器 / 多选勾选框，中间封面 + 歌名 + 单行音质元数据，右侧 Anchored 菜单。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CloudSongRow(
    index: Int,
    item: CloudSongItem,
    isCurrent: Boolean,
    isPlaying: Boolean,
    selectionMode: Boolean,
    selected: Boolean,
    downloadEnabled: Boolean,
    cyanAccent: Color,
    goldAccent: Color,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onDownload: () -> Unit,
    onMoreActions: (() -> Unit)?,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val coverModel = rememberOptimizedAsyncImageModel(item.coverUrl, sizePx = 144, targetCdnSize = "150")
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    var menuExpanded by remember { mutableStateOf(false) }

    val badgeColor = when (item.effectiveQuality) {
        AudioQuality.HI_RES -> goldAccent
        AudioQuality.LOSSLESS -> cyanAccent
        AudioQuality.HIGH -> ConceptPrimary
        AudioQuality.STANDARD -> subText
    }
    val activeHighlight = if (item.effectiveQuality == AudioQuality.HI_RES) goldAccent else ConceptPrimary
    val highlightBg = when {
        selectionMode && selected -> cyanAccent.copy(alpha = if (isDark) 0.16f else 0.11f)
        isCurrent -> activeHighlight.copy(alpha = if (isDark) 0.14f else 0.10f)
        else -> Color.Transparent
    }

    val metaParts = remember(item) {
        buildList {
            if (item.artist.isNotBlank()) add(item.artist)
            if (item.album.isNotBlank() && item.album != "我的音乐云盘") add(item.album)
            val codecBr = item.formattedCodecAndBitrate
            if (codecBr.isNotBlank()) add(codecBr)
            if (item.formattedSize.isNotBlank()) add(item.formattedSize)
        }.joinToString(" · ")
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                if (highlightBg.alpha > 0f) {
                    val r = 16.dp.toPx()
                    drawRoundRect(
                        color = highlightBg,
                        cornerRadius = CornerRadius(r, r)
                    )
                }
            }
            .softClickable(
                pressScale = 0.985f,
                pressAlpha = 0.88f,
                onLongClick = onLongPress,
                onClick = onClick
            )
            .padding(start = 6.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 左侧：多选态展示勾选图标，当前播放态展示动态声波，常规态展示两位精致编号
        Box(
            modifier = Modifier.width(30.dp),
            contentAlignment = Alignment.Center
        ) {
            when {
                selectionMode -> {
                    Icon(
                        imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = if (selected) "已选中" else "未选中",
                        tint = if (selected) cyanAccent else subText.copy(alpha = 0.55f),
                        modifier = Modifier.size(21.dp)
                    )
                }
                isCurrent -> {
                    PlayingAudioWaveIndicator(
                        color = activeHighlight,
                        isPlaying = isPlaying,
                        modifier = Modifier.size(16.dp)
                    )
                }
                else -> {
                    Text(
                        text = String.format(Locale.US, "%02d", index),
                        fontSize = 12.5.sp,
                        fontWeight = if (index in 1..3) FontWeight.Bold else FontWeight.SemiBold,
                        color = if (index in 1..3) ConceptPrimary else subText.copy(alpha = 0.82f)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(4.dp))

        // 封面缩略图
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(cyanAccent.copy(alpha = if (isDark) 0.14f else 0.11f)),
            contentAlignment = Alignment.Center
        ) {
            if (coverModel != null) {
                AsyncImage(
                    model = coverModel,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Medium,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Album,
                    contentDescription = null,
                    tint = cyanAccent.copy(alpha = 0.78f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        // 精简双行内容（标题 + 单行徽章与音频规格）
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.5.dp)
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                    fontSize = 15.sp
                ),
                color = if (isCurrent) activeHighlight else primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                BadgeTag(
                    text = item.qualityBadgeLabel,
                    color = badgeColor
                )
                Text(
                    text = metaParts.ifBlank { "未知歌手" },
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.8.sp),
                    color = subText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (!selectionMode) {
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "云盘歌曲操作",
                        tint = subText,
                        modifier = Modifier.size(19.dp)
                    )
                }
                ConceptAnchoredPopup(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    width = 186.dp,
                    alignment = Alignment.TopEnd,
                    anchorOffsetY = 38.dp,
                    cornerRadius = 18.dp
                ) { requestAnimatedDismiss ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        ConceptPopupMenuItemRow(
                            text = "下一首播放",
                            icon = Icons.Rounded.QueuePlayNext,
                            onClick = {
                                requestAnimatedDismiss { onPlayNext() }
                            }
                        )
                        ConceptPopupMenuItemRow(
                            text = "添加到歌单",
                            icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                            onClick = {
                                requestAnimatedDismiss { onAddToPlaylist() }
                            }
                        )
                        if (downloadEnabled) {
                            ConceptPopupMenuItemRow(
                                text = "下载到本地",
                                icon = Icons.Rounded.Download,
                                iconTint = ConceptPrimary,
                                onClick = {
                                    requestAnimatedDismiss { onDownload() }
                                }
                            )
                        }
                        if (onMoreActions != null) {
                            ConceptPopupMenuItemRow(
                                text = "更多歌曲详情",
                                icon = Icons.Rounded.Info,
                                onClick = {
                                    requestAnimatedDismiss { onMoreActions() }
                                }
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                        )
                        ConceptPopupMenuItemRow(
                            text = "从云盘永久删除",
                            icon = Icons.Rounded.DeleteOutline,
                            tint = ConceptCoralAccent,
                            iconTint = ConceptCoralAccent,
                            onClick = {
                                requestAnimatedDismiss { onDelete() }
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * 底部无框圆角悬浮批量多选 Dock（与本地音乐页共用 LocalMultiSelectDockAction 交互规范，自动避让 MiniPlayerBar）
 */
@Composable
internal fun CloudMultiSelectFloatingDock(
    visible: Boolean,
    selectedItems: List<CloudSongItem>,
    deleting: Boolean,
    downloadEnabled: Boolean,
    cyanAccent: Color,
    backdropState: ConceptBackdropState? = null,
    modifier: Modifier = Modifier,
    onPlaySelected: (List<Song>) -> Unit,
    onPlayNextSelected: (List<Song>) -> Unit,
    onAddToPlaylistSelected: (List<Song>) -> Unit,
    onDownloadSelected: (List<Song>) -> Unit,
    onDeleteSelected: (List<CloudSongItem>) -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val chosenSongs = remember(selectedItems) { selectedItems.map { it.toSong() } }
    val hasSelection = chosenSongs.isNotEmpty()

    ConceptSoftFloatingVisibility(
        visible = visible,
        slideOffsetYDp = 24.dp,
        modifier = modifier
    ) { progressProvider ->
        Box(
            modifier = Modifier
                .widthIn(max = 540.dp)
                .fillMaxWidth()
                .conceptSoftPopupShadow(
                    cornerRadius = 24.dp,
                    isDark = isDark,
                    ambientAlphaMultiplier = 0.92f,
                    progressProvider = progressProvider
                )
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Transparent,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = (progressProvider() * 1.45f).coerceIn(0f, 1f)
                    }
                    .colorOsFrostedGlass(
                        backdropState = backdropState,
                        shape = RoundedCornerShape(24.dp),
                        isDark = isDark,
                        variant = FrostedGlassVariant.FLOATING_CAPSULE
                    )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LocalMultiSelectDockAction(
                        icon = Icons.Rounded.PlayArrow,
                        label = "播放",
                        tint = ConceptPrimary,
                        enabled = hasSelection,
                        onClick = { if (chosenSongs.isNotEmpty()) onPlaySelected(chosenSongs) },
                        modifier = Modifier.weight(1f)
                    )
                    LocalMultiSelectDockAction(
                        icon = Icons.Rounded.QueuePlayNext,
                        label = "下一首",
                        tint = ConceptMintAccent,
                        enabled = hasSelection,
                        onClick = { if (chosenSongs.isNotEmpty()) onPlayNextSelected(chosenSongs) },
                        modifier = Modifier.weight(1f)
                    )
                    LocalMultiSelectDockAction(
                        icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        label = "加歌单",
                        tint = cyanAccent,
                        enabled = hasSelection,
                        onClick = { if (chosenSongs.isNotEmpty()) onAddToPlaylistSelected(chosenSongs) },
                        modifier = Modifier.weight(1f)
                    )
                    if (downloadEnabled) {
                        LocalMultiSelectDockAction(
                            icon = Icons.Rounded.Download,
                            label = "下载",
                            tint = VipGold,
                            enabled = hasSelection,
                            onClick = { if (chosenSongs.isNotEmpty()) onDownloadSelected(chosenSongs) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    LocalMultiSelectDockAction(
                        icon = Icons.Rounded.DeleteOutline,
                        label = if (deleting) "删除中" else "云端删除",
                        tint = MaterialTheme.colorScheme.error,
                        enabled = hasSelection && !deleting,
                        onClick = { if (selectedItems.isNotEmpty()) onDeleteSelected(selectedItems) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
internal fun CloudDiskEmptyPlaceholder(
    isFilteredEmpty: Boolean,
    localLibraryCount: Int,
    cyanAccent: Color,
    cardBg: Color,
    onUploadFromDeviceFiles: () -> Unit,
    onUploadFromLocalLibrary: () -> Unit
) {
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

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
                .padding(vertical = 46.dp, horizontal = 24.dp),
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
                text = if (!isFilteredEmpty) "个人音乐云盘暂无曲目" else "没有符合筛选条件的云盘歌曲",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = primaryText
            )
            Text(
                text = if (!isFilteredEmpty) {
                    "可直接上传手机音频或本地音乐曲库中的珍藏无损，自动实时同步至酷狗云盘"
                } else {
                    "请尝试更换或清空搜索关键词"
                },
                style = MaterialTheme.typography.bodySmall,
                color = subText,
                textAlign = TextAlign.Center
            )
            if (!isFilteredEmpty) {
                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onUploadFromDeviceFiles,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = cyanAccent,
                            contentColor = Color(0xFF06161B)
                        )
                    ) {
                        Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("上传本地文件", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                    }
                    if (localLibraryCount > 0) {
                        FilledTonalButton(
                            onClick = onUploadFromLocalLibrary,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.LibraryMusic, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("本地曲库选歌", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CloudDeleteConfirmDialog(
    targets: List<CloudSongItem>,
    deleting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val totalBytes = remember(targets) { targets.sumOf { it.fileSize.coerceAtLeast(0L) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (targets.size == 1) "从云盘永久删除？" else "批量删除 ${targets.size} 首云盘歌曲？",
                fontWeight = FontWeight.ExtraBold
            )
        },
        text = {
            val sizeNote = if (totalBytes > 0L) "（将释放约 ${CloudDiskQueryEngine.formatBytes(totalBytes)} 云端空间）" else ""
            Text(
                if (targets.size == 1) {
                    "确认将《${targets.first().title}》从酷狗官方云盘中实时永久移除吗？$sizeNote 删除后不可恢复。"
                } else {
                    "确认将所选的 ${targets.size} 首云盘曲目从酷狗官方云盘永久移除吗？$sizeNote 删除操作将实时同步至云端并刷新云盘容量。"
                }
            )
        },
        confirmButton = {
            TextButton(enabled = !deleting, onClick = onConfirm) {
                Text("永久删除", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(enabled = !deleting, onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
