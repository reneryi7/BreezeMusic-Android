package com.concept.music.ui.library

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import com.concept.music.data.kugou.AuthState
import com.concept.music.data.model.CloudDiskQueryEngine
import com.concept.music.data.model.LocalCloudDefaultTab
import com.concept.music.data.model.LocalMusicQueryEngine
import com.concept.music.data.model.LocalPrimaryTab
import com.concept.music.data.model.LocalQualityFilter
import com.concept.music.data.model.LocalSortOption
import com.concept.music.data.model.Song
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.ui.theme.*
import com.concept.music.ui.viewmodel.LibraryViewModel

/**
 * 独立「本地/云盘」双页中心：
 * - 顶栏无框分段胶囊在「本地音乐」与「音乐云盘」间丝滑切换；
 * - 默认优先展示用户所选的默认页面（初始默认为「本地音乐」），并在右上角更多菜单与设置页两处同步可调；
 * - 未登录酷狗账号也可直接进入本地音乐离线扫描、筛选、多选建单与播放；
 * - 集成 SAF 音乐文件夹选择、独立歌词目录导入、重新扫描与系统音频权限引导。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun LocalAndCloudMusicScreen(
    viewModel: LibraryViewModel,
    currentPlayingSongId: String? = null,
    isPlaying: Boolean = false,
    onBack: () -> Unit,
    onLogin: () -> Unit = {},
    onPlaySong: (Song, List<Song>) -> Unit,
    onAddNextPlay: (Song) -> Unit = {},
    onOpenSongActions: ((Song) -> Unit)? = null,
    onOpenDownloadSettings: (() -> Unit)? = null,
    onLocalLyricsUpdated: () -> Unit = {}
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val cyanAccent = conceptCyanAccentColor()
    val cardBg = conceptFloatingCardColor()

    val account by viewModel.accountState.collectAsStateWithLifecycle()
    val isLoggedIn = account.auth == AuthState.READY
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()

    val defaultTab by viewModel.localCloudDefaultTab.collectAsStateWithLifecycle()
    val onlineLyricFallback by viewModel.localOnlineLyricFallback.collectAsStateWithLifecycle()
    val localTracks by viewModel.localTracks.collectAsStateWithLifecycle()
    val localFolders by viewModel.localFolders.collectAsStateWithLifecycle()
    val localLyricFolders by viewModel.localLyricFolders.collectAsStateWithLifecycle()
    val localSummary by viewModel.localSummary.collectAsStateWithLifecycle()
    val localScanProgress by viewModel.localScanProgress.collectAsStateWithLifecycle()
    val cloudSummary by viewModel.cloudDiskSummary.collectAsStateWithLifecycle()
    val cloudLoading by viewModel.cloudDiskLoading.collectAsStateWithLifecycle()

    // 进入页面时严格按用户自选的默认页打开（初始默认为 LOCAL 本地音乐）
    var activeTabName by rememberSaveable { mutableStateOf(defaultTab.name) }
    val activeTab = remember(activeTabName) {
        runCatching { LocalCloudDefaultTab.valueOf(activeTabName) }.getOrDefault(LocalCloudDefaultTab.LOCAL)
    }

    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showMoreMenu by remember { mutableStateOf(false) }
    var cloudSelectionMode by remember { mutableStateOf(false) }
    var cloudSelectedKvIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    // 本地音乐筛选、钻取与多选状态
    var localPrimaryTab by remember { mutableStateOf(LocalPrimaryTab.ALL_SONGS) }
    var localQualityFilter by remember { mutableStateOf(LocalQualityFilter.ALL) }
    var localSortOption by remember { mutableStateOf(LocalSortOption.DEFAULT) }
    var localDrillDown by remember { mutableStateOf<LocalDrillDownTarget?>(null) }
    var localSelectionMode by remember { mutableStateOf(false) }
    var localSelectedTrackIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var hasPromptedRuntimeAudioPerm by remember { mutableStateOf(false) }
    var pendingTreeActionAfterPerm by remember { mutableStateOf<String?>(null) } // "music" or "lyric"

    // 单次计算当前视图上下文筛选/排序结果（本地大曲库异步下沉 Dispatchers.Default），供顶栏全选与子页列表共享，彻底消除 2~3 倍重复主线程排序
    val sharedDisplayedLocalTracks by produceState(
        initialValue = emptyList<com.concept.music.data.model.LocalAudioTrack>(),
        localTracks,
        localDrillDown,
        localPrimaryTab,
        localQualityFilter,
        localSortOption,
        searchQuery
    ) {
        val showSongList = localDrillDown != null || localPrimaryTab == LocalPrimaryTab.ALL_SONGS
        if (!showSongList || localTracks.isEmpty()) {
            value = emptyList()
        } else {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val basePool = when (val d = localDrillDown) {
                    is LocalDrillDownTarget.Folder -> localTracks.filter { it.folderId == d.folderId }
                    is LocalDrillDownTarget.Artist -> localTracks.filter { t ->
                        val list = t.artists.ifEmpty { LocalMusicQueryEngine.splitArtistNames(t.artist) }
                        list.any { LocalMusicQueryEngine.normalizeArtistKey(it) == d.normalizedKey }
                    }
                    is LocalDrillDownTarget.Album -> localTracks.filter { t ->
                        LocalMusicQueryEngine.normalizeAlbumKey(t.album) == d.normalizedKey
                    }
                    null -> localTracks
                }
                LocalMusicQueryEngine.filterAndSortTracks(
                    tracks = basePool,
                    folderId = null,
                    qualityFilter = localQualityFilter,
                    sortOption = localSortOption,
                    searchQuery = searchQuery
                )
            }
        }
    }
    val visibleLocalTrackIds = remember(sharedDisplayedLocalTracks) {
        if (sharedDisplayedLocalTracks.isEmpty()) emptySet()
        else sharedDisplayedLocalTracks.mapTo(HashSet(sharedDisplayedLocalTracks.size)) { it.id }
    }

    LaunchedEffect(visibleLocalTrackIds, localSelectionMode) {
        if (localSelectionMode) {
            if (visibleLocalTrackIds.isEmpty()) {
                localSelectionMode = false
                localSelectedTrackIds = emptySet()
            } else {
                val pruned = localSelectedTrackIds.intersect(visibleLocalTrackIds)
                if (pruned.size != localSelectedTrackIds.size) {
                    localSelectedTrackIds = pruned
                }
            }
        }
    }

    // 计算当前搜索条件下可见的云盘曲目 ID 与已选体积（供顶栏全选/反选与体积统计严格同步）
    val visibleCloudItems = remember(cloudSummary.songs, searchQuery) {
        CloudDiskQueryEngine.filterAndSort(cloudSummary.songs, searchQuery)
    }
    val visibleCloudKvIds = remember(visibleCloudItems) {
        visibleCloudItems.mapNotNull { it.kvId.takeIf { id -> id > 0L } }.toSet()
    }
    val selectedCloudBytes = remember(visibleCloudItems, cloudSelectedKvIds) {
        visibleCloudItems.filter { it.kvId in cloudSelectedKvIds }.sumOf { it.fileSize.coerceAtLeast(0L) }
    }

    LaunchedEffect(visibleCloudKvIds, cloudSelectionMode) {
        if (cloudSelectionMode) {
            if (visibleCloudKvIds.isEmpty()) {
                cloudSelectionMode = false
                cloudSelectedKvIds = emptySet()
            } else {
                val pruned = cloudSelectedKvIds.intersect(visibleCloudKvIds)
                if (pruned.size != cloudSelectedKvIds.size) {
                    cloudSelectedKvIds = pruned
                }
            }
        }
    }

    val musicFolderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            activeTabName = LocalCloudDefaultTab.LOCAL.name
            viewModel.importLocalMusicFolder(treeUri) { ok, msg ->
                Toast.makeText(context, msg, if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
            }
        }
    }

    val lyricFolderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.importLocalLyricFolder(treeUri) { ok, msg ->
                Toast.makeText(context, msg, if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
                if (ok) onLocalLyricsUpdated()
            }
        }
    }

    val audioPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // 无论系统媒体权限是否授予，均继续打开 SAF 文件夹选择器（SAF 具备系统级精确目录读写授权）
        when (pendingTreeActionAfterPerm) {
            "music" -> runCatching { musicFolderPickerLauncher.launch(null) }
            "lyric" -> runCatching { lyricFolderPickerLauncher.launch(null) }
        }
        pendingTreeActionAfterPerm = null
    }

    val launchFolderPickerWithPermissionCheck: (String) -> Unit = { kind ->
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.LOCAL_AUDIO_IMPORT)) {
            Toast.makeText(
                context,
                "已在「设置 - 权限管理」中关闭本地音乐目录读取权限，请先开启",
                Toast.LENGTH_LONG
            ).show()
        } else if (!hasPromptedRuntimeAudioPerm && !AppPermissionManager.hasLocalAudioReadPermission(context)) {
            hasPromptedRuntimeAudioPerm = true
            pendingTreeActionAfterPerm = kind
            audioPermLauncher.launch(AppPermissionManager.requiredLocalAudioRuntimePermissions())
        } else {
            runCatching {
                if (kind == "music") musicFolderPickerLauncher.launch(null)
                else lyricFolderPickerLauncher.launch(null)
            }.onFailure {
                Toast.makeText(context, "当前设备未找到系统文件夹选择器", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current
    BackHandler(enabled = !isCoveredByGlobalOverlay) {
        when {
            activeTab == LocalCloudDefaultTab.LOCAL && localSelectionMode -> {
                localSelectionMode = false
                localSelectedTrackIds = emptySet()
            }
            activeTab == LocalCloudDefaultTab.CLOUD && cloudSelectionMode -> {
                cloudSelectionMode = false
                cloudSelectedKvIds = emptySet()
            }
            activeTab == LocalCloudDefaultTab.LOCAL && localDrillDown != null -> {
                localDrillDown = null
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

    val isLocalSelecting = activeTab == LocalCloudDefaultTab.LOCAL && localSelectionMode
    val isCloudSelecting = activeTab == LocalCloudDefaultTab.CLOUD && cloudSelectionMode
    val isAnySelecting = isLocalSelecting || isCloudSelecting
    var localTopBarScrolled by remember { mutableStateOf(false) }
    var cloudTopBarScrolled by remember { mutableStateOf(false) }
    val reducedMotion = LocalReducedMotionEnabled.current
    val dualTabScope = rememberCoroutineScope()
    val dualTabs = LocalCloudDefaultTab.entries
    val dualPagerState = rememberPagerState(
        initialPage = activeTab.ordinal,
        pageCount = { dualTabs.size }
    )
    val isLocalCloudTopBarScrolled = if (dualPagerState.currentPage == LocalCloudDefaultTab.LOCAL.ordinal) {
        localTopBarScrolled
    } else {
        cloudTopBarScrolled
    }
    LaunchedEffect(activeTab) {
        val target = activeTab.ordinal
        if (dualPagerState.currentPage != target && !dualPagerState.isScrollInProgress) {
            if (reducedMotion) {
                dualPagerState.scrollToPage(target)
            } else {
                dualPagerState.animateScrollToPage(
                    page = target,
                    animationSpec = ConceptMotion.categoryContentSpring()
                )
            }
        }
    }
    LaunchedEffect(dualPagerState) {
        snapshotFlow { dualPagerState.settledPage }
            .distinctUntilChanged()
            .collect { settled ->
                dualTabs.getOrNull(settled)?.let { tab ->
                    if (tab != activeTab) {
                        localSelectionMode = false
                        localSelectedTrackIds = emptySet()
                        cloudSelectionMode = false
                        cloudSelectedKvIds = emptySet()
                        activeTabName = tab.name
                    }
                }
            }
    }

    ConceptStageBackground(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                ConceptScrollAwareTopBarContainer(
                    isScrolled = isLocalCloudTopBarScrolled
                ) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                when {
                                    isLocalSelecting -> {
                                        localSelectionMode = false
                                        localSelectedTrackIds = emptySet()
                                    }
                                    isCloudSelecting -> {
                                        cloudSelectionMode = false
                                        cloudSelectedKvIds = emptySet()
                                    }
                                    activeTab == LocalCloudDefaultTab.LOCAL && localDrillDown != null -> {
                                        localDrillDown = null
                                    }
                                    else -> onBack()
                                }
                            }
                        ) {
                            Icon(
                                imageVector = if (isAnySelecting) {
                                    Icons.Rounded.Close
                                } else {
                                    Icons.AutoMirrored.Rounded.ArrowBack
                                },
                                contentDescription = if (isAnySelecting) "退出多选" else "返回"
                            )
                        }
                    },
                    title = {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            when {
                                isLocalSelecting -> {
                                    Text(
                                        text = com.concept.music.util.breezeText("已选 ${localSelectedTrackIds.size} 首本地歌曲", "${localSelectedTrackIds.size} selected"),
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                isCloudSelecting -> {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            text = com.concept.music.util.breezeText("已选 ${cloudSelectedKvIds.size} 首", "${cloudSelectedKvIds.size} selected"),
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (cloudSelectedKvIds.isNotEmpty() && selectedCloudBytes > 0L) {
                                                com.concept.music.util.breezeText(
                                                    "共 ${CloudDiskQueryEngine.formatBytes(selectedCloudBytes)}",
                                                    CloudDiskQueryEngine.formatBytes(selectedCloudBytes)
                                                )
                                            } else {
                                                com.concept.music.util.breezeText("点击曲目可批量管理", "Tap tracks to manage")
                                            },
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                }
                                else -> {
                                    LocalCloudSegmentedPillSwitcher(
                                        activeTab = dualTabs.getOrElse(dualPagerState.targetPage) { activeTab },
                                        isDark = isDark,
                                        accentColor = cyanAccent,
                                        pagerFractionProvider = {
                                            (dualPagerState.currentPage + dualPagerState.currentPageOffsetFraction)
                                                .coerceIn(0f, dualTabs.lastIndex.toFloat())
                                        },
                                        onSelect = { next ->
                                            if (next != activeTab || dualPagerState.currentPage != next.ordinal) {
                                                localSelectionMode = false
                                                localSelectedTrackIds = emptySet()
                                                cloudSelectionMode = false
                                                cloudSelectedKvIds = emptySet()
                                                activeTabName = next.name
                                                dualTabScope.launch {
                                                    if (reducedMotion) {
                                                        dualPagerState.scrollToPage(next.ordinal)
                                                    } else {
                                                        dualPagerState.animateScrollToPage(
                                                            page = next.ordinal,
                                                            animationSpec = ConceptMotion.categoryContentSpring()
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        if (isLocalSelecting) {
                            val allSelected = visibleLocalTrackIds.isNotEmpty() &&
                                localSelectedTrackIds.size == visibleLocalTrackIds.size
                            IconButton(
                                onClick = {
                                    localSelectedTrackIds = if (allSelected) emptySet() else visibleLocalTrackIds
                                }
                            ) {
                                Icon(
                                    imageVector = if (allSelected) Icons.Rounded.RemoveDone else Icons.Rounded.DoneAll,
                                    contentDescription = if (allSelected) "取消全选" else "全选",
                                    tint = cyanAccent
                                )
                            }
                        } else if (isCloudSelecting) {
                            val allSelected = visibleCloudKvIds.isNotEmpty() &&
                                cloudSelectedKvIds.size == visibleCloudKvIds.size
                            if (visibleCloudKvIds.isNotEmpty()) {
                                TextButton(
                                    onClick = {
                                        cloudSelectedKvIds = visibleCloudKvIds - cloudSelectedKvIds
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp)
                                ) {
                                    Text(
                                        text = com.concept.music.util.breezeText("反选", "Invert"),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = cyanAccent
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    cloudSelectedKvIds = if (allSelected) emptySet() else visibleCloudKvIds
                                }
                            ) {
                                Icon(
                                    imageVector = if (allSelected) Icons.Rounded.RemoveDone else Icons.Rounded.DoneAll,
                                    contentDescription = if (allSelected) "取消全选" else "全选",
                                    tint = cyanAccent
                                )
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    searchExpanded = !searchExpanded
                                    if (!searchExpanded) searchQuery = ""
                                }
                            ) {
                                Icon(
                                    imageVector = if (searchExpanded) Icons.Rounded.SearchOff else Icons.Rounded.Search,
                                    contentDescription = "搜索",
                                    tint = if (searchExpanded) cyanAccent else MaterialTheme.colorScheme.onSurface
                                )
                            }

                            Box {
                                IconButton(onClick = { showMoreMenu = true }) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "更多选项",
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                com.concept.music.ui.components.ConceptAnchoredPopup(
                                    expanded = showMoreMenu,
                                    onDismissRequest = { showMoreMenu = false },
                                    width = 248.dp,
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
                                        com.concept.music.ui.components.ConceptPopupMenuItemRow(
                                            text = com.concept.music.util.breezeText("选择音乐文件夹导入", "Import Music Folder"),
                                            icon = Icons.Rounded.CreateNewFolder,
                                            iconTint = cyanAccent,
                                            onClick = {
                                                requestAnimatedDismiss { launchFolderPickerWithPermissionCheck("music") }
                                            }
                                        )
                                        com.concept.music.ui.components.ConceptPopupMenuItemRow(
                                            text = com.concept.music.util.breezeText("导入独立歌词目录 (.lrc/.krc)", "Import Lyric Folder"),
                                            icon = Icons.Rounded.Lyrics,
                                            iconTint = ConceptPrimary,
                                            onClick = {
                                                requestAnimatedDismiss { launchFolderPickerWithPermissionCheck("lyric") }
                                            }
                                        )
                                        if (localFolders.isNotEmpty()) {
                                            com.concept.music.ui.components.ConceptPopupMenuItemRow(
                                                text = com.concept.music.util.breezeText("重新扫描全部本地目录", "Rescan All Folders"),
                                                icon = Icons.Rounded.Refresh,
                                                onClick = {
                                                    requestAnimatedDismiss {
                                                        viewModel.rescanAllLocalMusic { _, msg ->
                                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                }
                                            )
                                        }

                                        if (activeTab == LocalCloudDefaultTab.CLOUD && isLoggedIn) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                thickness = 0.5.dp,
                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                                            )
                                            com.concept.music.ui.components.ConceptPopupMenuItemRow(
                                                text = if (cloudLoading) {
                                                    com.concept.music.util.breezeText("云盘同步中...", "Syncing Cloud...")
                                                } else {
                                                    com.concept.music.util.breezeText("刷新音乐云盘", "Refresh Cloud Disk")
                                                },
                                                icon = Icons.Rounded.CloudSync,
                                                iconTint = cyanAccent,
                                                enabled = !cloudLoading,
                                                onClick = {
                                                    requestAnimatedDismiss { viewModel.loadCloudDisk(force = true) }
                                                }
                                            )
                                        }

                                        HorizontalDivider(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            thickness = 0.5.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                                        )

                                        val nextDefaultTab = if (defaultTab == LocalCloudDefaultTab.LOCAL) {
                                            LocalCloudDefaultTab.CLOUD
                                        } else {
                                            LocalCloudDefaultTab.LOCAL
                                        }
                                        val isEnMenu = com.concept.music.util.LocalIsEnglishUi.current
                                        val curDefaultLabel = if (isEnMenu) {
                                            if (defaultTab == LocalCloudDefaultTab.LOCAL) "Local" else "Cloud"
                                        } else defaultTab.label
                                        val nextDefaultLabel = if (isEnMenu) {
                                            if (nextDefaultTab == LocalCloudDefaultTab.LOCAL) "Local" else "Cloud"
                                        } else nextDefaultTab.label
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .softClickable(pressScale = 0.97f, pressAlpha = 0.85f) {
                                                    requestAnimatedDismiss {
                                                        viewModel.setLocalCloudDefaultTab(nextDefaultTab)
                                                        Toast.makeText(context, "已将默认显示页设为「${nextDefaultTab.label}」", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Rounded.PushPin, contentDescription = null, tint = ConceptCoralAccent, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    if (isEnMenu) "Default Tab: $curDefaultLabel" else "默认显示页：$curDefaultLabel",
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    text = if (isEnMenu) "Tap to switch default to $nextDefaultLabel" else "点击切换为默认打开「$nextDefaultLabel」",
                                                    fontSize = 11.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }

                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .softClickable(pressScale = 0.97f, pressAlpha = 0.85f) {
                                                    val next = !onlineLyricFallback
                                                    requestAnimatedDismiss {
                                                        viewModel.setLocalOnlineLyricFallback(next)
                                                        Toast.makeText(
                                                            context,
                                                            if (next) "已开启本地缺歌词联网兜底匹配" else "已关闭联网歌词兜底，仅读本地歌词",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                }
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = if (onlineLyricFallback) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                                contentDescription = null,
                                                tint = if (onlineLyricFallback) ConceptMintAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    com.concept.music.util.breezeText("缺歌词时自动联网匹配", "Online Lyric Fallback"),
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                                Text(
                                                    text = if (onlineLyricFallback) {
                                                        com.concept.music.util.breezeText("已开启（优先本地/内嵌歌词）", "On (local lyrics preferred)")
                                                    } else {
                                                        com.concept.music.util.breezeText("已关闭（仅使用本地歌词）", "Off (local lyrics only)")
                                                    },
                                                    fontSize = 11.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                // 内联无框搜索栏（本地/云盘共用，120Hz 零抖动单次测量展开/收起）
                val inlineSearchVisible = searchExpanded && !isAnySelecting
                val localCloudFocusManager = androidx.compose.ui.platform.LocalFocusManager.current
                LaunchedEffect(inlineSearchVisible) {
                    if (!inlineSearchVisible) {
                        localCloudFocusManager.clearFocus(force = false)
                    }
                }
                com.concept.music.ui.theme.ConceptSmoothCollapsible(
                    expanded = inlineSearchVisible,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            placeholder = {
                                Text(
                                    text = if (activeTab == LocalCloudDefaultTab.LOCAL) {
                                        com.concept.music.util.breezeText(
                                            "搜索本地歌名、歌手、专辑、文件名或目录...",
                                            "Search local tracks, artists, albums, folders..."
                                        )
                                    } else {
                                        com.concept.music.util.breezeText(
                                            "搜索云盘歌名、歌手、专辑或格式...",
                                            "Search cloud tracks, artists, albums, formats..."
                                        )
                                    },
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
                                .widthIn(max = 848.dp)
                                .fillMaxWidth()
                        )
                    }
                }

                // 主内容双页升级为 HorizontalPager（第二梯队 CONSOLE_PRECISION 精密阻尼 + 顶栏分段胶囊 1:1 跟手，多选/钻取态自动锁定）
                HorizontalPager(
                    state = dualPagerState,
                    beyondBoundsPageCount = 1,
                    pageSpacing = 12.dp,
                    userScrollEnabled = !isAnySelecting && localDrillDown == null,
                    key = { idx -> dualTabs.getOrElse(idx) { LocalCloudDefaultTab.LOCAL }.name },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                ) { pageIdx ->
                    val tab = dualTabs.getOrElse(pageIdx) { LocalCloudDefaultTab.LOCAL }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .conceptPagerPageMotion(
                                pagerState = dualPagerState,
                                page = pageIdx,
                                style = ConceptPagerMotionStyle.CONSOLE_PRECISION,
                                reducedMotion = reducedMotion
                            )
                    ) {
                    when (tab) {
                        LocalCloudDefaultTab.LOCAL -> {
                            LocalMusicTabContent(
                                tracks = localTracks,
                                precomputedDisplayedTracks = sharedDisplayedLocalTracks,
                                folders = localFolders,
                                lyricFolders = localLyricFolders,
                                playlists = playlists,
                                summary = localSummary,
                                scanProgress = localScanProgress,
                                searchQuery = searchQuery,
                                onSearchQueryChange = { searchQuery = it },
                                primaryTab = localPrimaryTab,
                                onSelectPrimaryTab = { next ->
                                    localPrimaryTab = next
                                    localDrillDown = null
                                    localSelectionMode = false
                                    localSelectedTrackIds = emptySet()
                                },
                                qualityFilter = localQualityFilter,
                                onSelectQualityFilter = { localQualityFilter = it },
                                sortOption = localSortOption,
                                onSelectSortOption = { localSortOption = it },
                                drillDown = localDrillDown,
                                onChangeDrillDown = { next ->
                                    localDrillDown = next
                                    localSelectionMode = false
                                    localSelectedTrackIds = emptySet()
                                },
                                selectionMode = localSelectionMode,
                                selectedTrackIds = localSelectedTrackIds,
                                onSelectionModeChange = { enabled ->
                                    localSelectionMode = enabled
                                    if (!enabled) localSelectedTrackIds = emptySet()
                                },
                                onSelectedTrackIdsChange = { localSelectedTrackIds = it },
                                currentPlayingSongId = currentPlayingSongId,
                                isPlaying = isPlaying,
                                onPickMusicFolder = { launchFolderPickerWithPermissionCheck("music") },
                                onPickLyricFolder = { launchFolderPickerWithPermissionCheck("lyric") },
                                onRescanFolder = { folder ->
                                    viewModel.rescanLocalMusicFolder(folder.id) { _, msg ->
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onRemoveFolder = { folder ->
                                    viewModel.removeLocalMusicFolder(folder.id) { msg ->
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onRemoveLyricFolder = { lf ->
                                    viewModel.removeLocalLyricFolder(lf.id) { msg ->
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        onLocalLyricsUpdated()
                                    }
                                },
                                onRemoveTracksBatch = { ids ->
                                    viewModel.removeLocalTracksBatch(ids) { msg ->
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onAddSongsToPlaylist = { targetPl, songsToAdd ->
                                    viewModel.addSongsToPlaylistBatch(targetPl, songsToAdd) { _, msg ->
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onCreateLocalPlaylistWithSongs = { name, songsToAdd, onDone ->
                                    viewModel.createLocalOnlyPlaylist(
                                        name = name,
                                        initialSongs = songsToAdd,
                                        onResult = { ok, msg ->
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            onDone(ok)
                                        }
                                    )
                                },
                                onPlaySong = onPlaySong,
                                onAddNextPlay = onAddNextPlay,
                                onOpenSongActions = onOpenSongActions,
                                onTopScrolledChanged = { scrolled ->
                                    localTopBarScrolled = scrolled
                                }
                            )
                        }

                        LocalCloudDefaultTab.CLOUD -> {
                            CloudDiskTabContent(
                                viewModel = viewModel,
                                isLoggedIn = isLoggedIn,
                                searchQuery = searchQuery,
                                selectionMode = cloudSelectionMode,
                                selectedKvIds = cloudSelectedKvIds,
                                onSelectionModeChange = { cloudSelectionMode = it },
                                onSelectedKvIdsChange = { cloudSelectedKvIds = it },
                                currentPlayingSongId = currentPlayingSongId,
                                isPlaying = isPlaying,
                                onLogin = onLogin,
                                onPlaySong = onPlaySong,
                                onAddNextPlay = onAddNextPlay,
                                onOpenSongActions = onOpenSongActions,
                                onOpenDownloadSettings = onOpenDownloadSettings,
                                onTopScrolledChanged = { scrolled ->
                                    cloudTopBarScrolled = scrolled
                                }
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
 * 顶栏无框分段胶囊切换器 `[ 本地音乐 | 音乐云盘 ]`：
 * 内置 1:1 跟手弹性滑块（Draw-Phase `graphicsLayer` 平移与柔韧微拉伸），纯色阶对比反馈，零描边无闪烁。
 */
@Composable
private fun LocalCloudSegmentedPillSwitcher(
    activeTab: LocalCloudDefaultTab,
    isDark: Boolean,
    accentColor: Color,
    pagerFractionProvider: (() -> Float)? = null,
    onSelect: (LocalCloudDefaultTab) -> Unit
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val pillWidth = 196.dp
    val pillHeight = 36.dp
    val segmentWidth = 94.dp
    val fallbackOffsetDpState = if (pagerFractionProvider == null) {
        animateDpAsState(
            targetValue = if (activeTab == LocalCloudDefaultTab.LOCAL) 4.dp else 98.dp,
            animationSpec = ConceptMotion.expressiveSpring(),
            label = "localCloudSwitcherOffset"
        )
    } else null
    val trackBg = if (isDark) Color(0xFF141E30).copy(alpha = 0.88f) else Color(0xFFE7EFFA).copy(alpha = 0.92f)
    val thumbBg = if (isDark) accentColor.copy(alpha = 0.24f) else Color.White

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = trackBg,
        modifier = Modifier
            .width(pillWidth)
            .height(pillHeight)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // 滑动高亮胶囊底托（1:1 跟随 HorizontalPager 滑动进度，纯不透明色阶分层零硬件阴影）
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = thumbBg,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(segmentWidth)
                    .height(28.dp)
                    .graphicsLayer {
                        val baseStartPx = 4.dp.toPx()
                        val travelPx = 94.dp.toPx()
                        val frac = pagerFractionProvider?.invoke()?.coerceIn(0f, 1f)
                        if (frac != null) {
                            translationX = baseStartPx + frac * travelPx
                            val midProgress = abs(frac - frac.roundToInt().toFloat())
                            scaleX = if (reducedMotion) 1f else 1f + 0.06f * sin(midProgress * PI.toFloat())
                        } else {
                            translationX = fallbackOffsetDpState?.value?.toPx() ?: baseStartPx
                            scaleX = 1f
                        }
                    }
            ) {}

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LocalCloudDefaultTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onSelect(tab) }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        val isEnTab = com.concept.music.util.LocalIsEnglishUi.current
                        val tabDisplay = if (isEnTab) {
                            when (tab) {
                                LocalCloudDefaultTab.LOCAL -> "Local"
                                LocalCloudDefaultTab.CLOUD -> "Cloud"
                            }
                        } else tab.label
                        Text(
                            text = tabDisplay,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                            color = if (selected) {
                                if (isDark) accentColor else ConceptPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
