package com.concept.music.ui.library

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.*
import com.concept.music.ui.components.AddToPlaylistDialog
import com.concept.music.ui.components.BadgeTag
import com.concept.music.ui.components.ConceptSoftFloatingVisibility
import com.concept.music.ui.components.CreatePlaylistDialog
import com.concept.music.ui.components.FloatingLocateCurrentSongButton
import com.concept.music.ui.components.FloatingScrollToTopButton
import com.concept.music.ui.components.PlayingAudioWaveIndicator
import com.concept.music.ui.components.conceptDragRangeSelectHost
import com.concept.music.ui.components.conceptSoftPopupShadow
import com.concept.music.ui.components.rememberConceptDragRangeSelectState
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.smoothFastScrollToItem
import com.concept.music.ui.theme.*
import kotlinx.coroutines.launch
import java.util.Locale

internal sealed class LocalDrillDownTarget {
    abstract val stableKey: String

    data class Folder(val folderId: String, val folderName: String) : LocalDrillDownTarget() {
        override val stableKey: String get() = "folder_$folderId"
    }

    data class Artist(val normalizedKey: String, val artistName: String) : LocalDrillDownTarget() {
        override val stableKey: String get() = "artist_$normalizedKey"
    }

    data class Album(val normalizedKey: String, val albumName: String) : LocalDrillDownTarget() {
        override val stableKey: String get() = "album_$normalizedKey"
    }
}

private enum class ActiveSecondaryPopup {
    NONE,
    QUALITY,
    SORT
}

/**
 * 本地音乐核心展示页面：
 * - 空态：简洁优雅的无框文件夹导入引导舞台，明确支持格式与离线隐私承诺；
 * - 已导入态：无框 Hero 统计概览 + 一级四维流体滑动 Tab（全部歌曲 / 文件夹 / 歌手 / 专辑，虚化滑移动效仅作用于下方列表）
 *   + 二级钻取平滑推入/弹出过渡 + 无框沉浸式歌曲列表 + 仅歌曲列表可见的多选管理与零云同步加歌单/建单 + 紧凑无框音质/排序浮窗。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LocalMusicTabContent(
    tracks: List<LocalAudioTrack>,
    precomputedDisplayedTracks: List<LocalAudioTrack>? = null,
    folders: List<LocalMusicFolder>,
    lyricFolders: List<LocalLyricFolder>,
    playlists: List<Playlist>,
    summary: LocalLibrarySummary,
    scanProgress: LocalScanProgress,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit = {},
    primaryTab: LocalPrimaryTab,
    onSelectPrimaryTab: (LocalPrimaryTab) -> Unit,
    qualityFilter: LocalQualityFilter,
    onSelectQualityFilter: (LocalQualityFilter) -> Unit,
    sortOption: LocalSortOption,
    onSelectSortOption: (LocalSortOption) -> Unit,
    drillDown: LocalDrillDownTarget?,
    onChangeDrillDown: (LocalDrillDownTarget?) -> Unit,
    selectionMode: Boolean,
    selectedTrackIds: Set<String>,
    onSelectionModeChange: (Boolean) -> Unit,
    onSelectedTrackIdsChange: (Set<String>) -> Unit,
    currentPlayingSongId: String? = null,
    isPlaying: Boolean = false,
    onPickMusicFolder: () -> Unit,
    onPickLyricFolder: () -> Unit,
    onRescanFolder: (LocalMusicFolder) -> Unit,
    onRemoveFolder: (LocalMusicFolder) -> Unit,
    onRemoveLyricFolder: (LocalLyricFolder) -> Unit,
    onRemoveTracksBatch: (Collection<String>) -> Unit,
    onAddSongsToPlaylist: (Playlist, List<Song>) -> Unit,
    onCreateLocalPlaylistWithSongs: (String, List<Song>, (Boolean) -> Unit) -> Unit,
    onPlaySong: (Song, List<Song>) -> Unit,
    onAddNextPlay: (Song) -> Unit,
    onOpenSongActions: ((Song) -> Unit)? = null,
    onTopScrolledChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val isDark = LocalIsDarkTheme.current
    val isEn = com.concept.music.util.LocalIsEnglishUi.current
    val adaptive = LocalConceptAdaptiveInfo.current
    val cyanAccent = conceptCyanAccentColor()
    val goldAccent = conceptGoldAccentColor()
    val cardBg = conceptFloatingCardColor()
    val elevatedBg = conceptElevatedSurfaceColor()
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    var pendingRemoveFolder by remember { mutableStateOf<LocalMusicFolder?>(null) }
    var activePopup by remember { mutableStateOf(ActiveSecondaryPopup.NONE) }
    var showBatchAddToPlaylistDialog by remember { mutableStateOf(false) }
    var showCreateLocalPlaylistDialog by remember { mutableStateOf(false) }
    var showBatchRemoveTracksDialog by remember { mutableStateOf(false) }

    // 若已导入的文件夹被移除且正好处于该文件夹钻取态，自动回退至顶层
    LaunchedEffect(folders, drillDown) {
        if (drillDown is LocalDrillDownTarget.Folder && folders.none { it.id == drillDown.folderId }) {
            onChangeDrillDown(null)
        }
    }

    // 切换钻取页或进入多选时收起浮窗
    LaunchedEffect(drillDown, selectionMode) {
        activePopup = ActiveSecondaryPopup.NONE
    }

    // 退出多选时通过副作用安全收起全部批量弹窗，严禁在组合阶段写状态
    LaunchedEffect(selectionMode) {
        if (!selectionMode) {
            showBatchAddToPlaylistDialog = false
            showCreateLocalPlaylistDialog = false
            showBatchRemoveTracksDialog = false
        }
    }

    // 当尚未导入任何文件夹且无歌曲（也未处于扫描态）时，展示极简无框引导舞台
    if (tracks.isEmpty() && folders.isEmpty() && !scanProgress.isScanning) {
        LocalMusicEmptyStage(
            isDark = isDark,
            cyanAccent = cyanAccent,
            goldAccent = goldAccent,
            lyricFolderCount = lyricFolders.size,
            onPickMusicFolder = onPickMusicFolder,
            onPickLyricFolder = onPickLyricFolder
        )
        return
    }

    val allArtistGroupsBase = remember(tracks) {
        LocalMusicQueryEngine.groupByArtists(tracks)
    }
    val allAlbumGroupsBase = remember(tracks) {
        LocalMusicQueryEngine.groupByAlbums(tracks)
    }

    // 按当前选中一级 Tab 惰性计算分组，并针对默认态直接复用基线缓存，消除非当前 Tab 的冗余全量扫描与排序
    val displayedArtists = remember(primaryTab, tracks, allArtistGroupsBase, qualityFilter, sortOption, searchQuery) {
        if (primaryTab != LocalPrimaryTab.ARTISTS) {
            emptyList()
        } else if (qualityFilter == LocalQualityFilter.ALL && sortOption == LocalSortOption.DEFAULT && searchQuery.isBlank()) {
            allArtistGroupsBase
        } else {
            LocalMusicQueryEngine.groupByArtists(
                tracks = tracks,
                qualityFilter = qualityFilter,
                sortOption = sortOption,
                searchQuery = searchQuery
            )
        }
    }

    val displayedAlbums = remember(primaryTab, tracks, allAlbumGroupsBase, qualityFilter, sortOption, searchQuery) {
        if (primaryTab != LocalPrimaryTab.ALBUMS) {
            emptyList()
        } else if (qualityFilter == LocalQualityFilter.ALL && sortOption == LocalSortOption.DEFAULT && searchQuery.isBlank()) {
            allAlbumGroupsBase
        } else {
            LocalMusicQueryEngine.groupByAlbums(
                tracks = tracks,
                qualityFilter = qualityFilter,
                sortOption = sortOption,
                searchQuery = searchQuery
            )
        }
    }

    val displayedFolders = remember(primaryTab, folders, tracks, qualityFilter, sortOption, searchQuery) {
        if (primaryTab != LocalPrimaryTab.FOLDERS) {
            emptyList()
        } else {
            val kw = searchQuery.trim().lowercase(Locale.ROOT)
            val tracksByFolder = HashMap<String, MutableList<LocalAudioTrack>>(folders.size * 2)
            for (i in tracks.indices) {
                val t = tracks[i]
                if (LocalMusicQueryEngine.matchesQualityFilter(t, qualityFilter)) {
                    tracksByFolder.getOrPut(t.folderId) { ArrayList() }.add(t)
                }
            }
            data class FolderEntry(
                val folder: LocalMusicFolder,
                val matching: List<LocalAudioTrack>,
                val totalBytes: Long,
                val totalDurationMs: Long
            )
            val entries = ArrayList<FolderEntry>(folders.size)
            for (f in folders) {
                val matching = tracksByFolder[f.id] ?: emptyList()
                val matchKeyword = kw.isBlank() ||
                    f.displayName.lowercase(Locale.ROOT).contains(kw) ||
                    f.relativePathLabel.lowercase(Locale.ROOT).contains(kw) ||
                    matching.any { it.title.lowercase(Locale.ROOT).contains(kw) || it.artist.lowercase(Locale.ROOT).contains(kw) }
                if (matchKeyword && (qualityFilter == LocalQualityFilter.ALL || matching.isNotEmpty())) {
                    var bytes = 0L
                    var dur = 0L
                    for (m in matching) {
                        bytes += m.fileSizeBytes
                        dur += m.durationMs
                    }
                    entries.add(FolderEntry(f, matching, bytes, dur))
                }
            }
            entries.sortWith { a, b ->
                when (sortOption) {
                    LocalSortOption.TITLE, LocalSortOption.ARTIST -> a.folder.displayName.compareTo(b.folder.displayName, ignoreCase = true)
                    LocalSortOption.FILE_SIZE -> b.totalBytes.compareTo(a.totalBytes)
                    LocalSortOption.DURATION -> b.totalDurationMs.compareTo(a.totalDurationMs)
                    LocalSortOption.DEFAULT -> a.folder.addedAtMs.compareTo(b.folder.addedAtMs)
                }
            }
            entries.map { it.folder to it.matching }
        }
    }

    // 优先复用父容器已异步下沉计算的筛选排序结果，避免重复主线程遍历排序
    val activeContextBaseTracks = remember(tracks, drillDown) {
        resolveTracksForDrillDown(tracks, drillDown)
    }
    val activeDisplayedTracks = precomputedDisplayedTracks ?: remember(activeContextBaseTracks, qualityFilter, sortOption, searchQuery) {
        LocalMusicQueryEngine.filterAndSortTracks(
            tracks = activeContextBaseTracks,
            folderId = null,
            qualityFilter = qualityFilter,
            sortOption = sortOption,
            searchQuery = searchQuery
        )
    }

    LaunchedEffect(selectionMode, selectedTrackIds, showBatchAddToPlaylistDialog, activeDisplayedTracks) {
        if (showBatchAddToPlaylistDialog && (!selectionMode || activeDisplayedTracks.none { it.id in selectedTrackIds })) {
            showBatchAddToPlaylistDialog = false
        }
    }

    val rootListState = rememberLazyListState()
    var activePageListState by remember { mutableStateOf(rootListState) }
    val scrollScope = rememberCoroutineScope()
    val horizontalPad = if (adaptive.isLargeScreenDevice) adaptive.horizontalContentPadding else 16.dp

    // 主动切换音质筛选或排序方式后平滑回到顶部，避免用户停留在列表深处误以为筛选/排序未生效
    var lastCommittedFilterSort by remember { mutableStateOf(qualityFilter to sortOption) }
    LaunchedEffect(qualityFilter, sortOption) {
        val curPair = qualityFilter to sortOption
        if (curPair != lastCommittedFilterSort) {
            lastCommittedFilterSort = curPair
            if (activePageListState.firstVisibleItemIndex > 0) {
                activePageListState.smoothFastScrollToItem(0)
            }
        }
    }

    val activeShowTrackList = drillDown != null || primaryTab == LocalPrimaryTab.ALL_SONGS
    val activePlayingTrackIndex = remember(activeShowTrackList, activeDisplayedTracks, currentPlayingSongId) {
        if (!activeShowTrackList || currentPlayingSongId.isNullOrBlank()) {
            -1
        } else {
            activeDisplayedTracks.indexOfFirst { track ->
                currentPlayingSongId == track.id ||
                    (!track.id.startsWith("local_") && currentPlayingSongId == "local_${track.id}")
            }
        }
    }
    val showLocalScrollToTop by remember(activePageListState, selectionMode) {
        derivedStateOf {
            !selectionMode && (
                activePageListState.firstVisibleItemIndex > 2 ||
                    (activePageListState.firstVisibleItemIndex == 2 && activePageListState.firstVisibleItemScrollOffset > 100)
                )
        }
    }
    val showLocalLocateButton = !selectionMode && activeShowTrackList && activePlayingTrackIndex >= 0

    // 严格 L2 隔离：轻柔相位包络微虚化横移 + 仅在 Tag 栏下方内容区响应左右轻滑，绝不波及顶部 Hero 卡与一级 Tag 栏
    val tabSwitchAnimMod = rememberCategorySwitchGraphicModifier(
        selectedIndex = primaryTab.ordinal
    )
    val localL2SwipeController = rememberCategoryL2SwipeController()
    val localReducedMotion = LocalReducedMotionEnabled.current

    val localBackdropState = rememberConceptBackdropState()
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        // 顶层与二级钻取页面统一采用 M3 Expressive 轻盈融合推入（中短距位移 + 0.955→1.0 柔和缩放 + 丝滑交叠淡变），并完整保留顶层列表滚动位置
        AnimatedContent(
            targetState = drillDown,
            contentKey = { target -> target?.stableKey ?: "local_root_page" },
            transitionSpec = {
                val enteringDrillDown = initialState == null && targetState != null
                val exitingDrillDown = initialState != null && targetState == null
                when {
                    localReducedMotion -> ContentTransform(
                        targetContentEnter = fadeIn(animationSpec = tween(90)),
                        initialContentExit = fadeOut(animationSpec = tween(80)),
                        sizeTransform = SizeTransform(clip = false) { _, _ -> snap() }
                    )
                    enteringDrillDown -> ContentTransform(
                        targetContentEnter = slideInHorizontally(
                            animationSpec = ConceptMotion.spatialPageOffsetSpring()
                        ) { fullWidth -> fullWidth },
                        initialContentExit = slideOutHorizontally(
                            animationSpec = ConceptMotion.spatialPageOffsetSpring()
                        ) { fullWidth -> -(fullWidth * 0.24f).toInt() },
                        targetContentZIndex = 1f,
                        sizeTransform = SizeTransform(clip = false) { _, _ -> snap() }
                    )
                    exitingDrillDown -> ContentTransform(
                        targetContentEnter = slideInHorizontally(
                            animationSpec = ConceptMotion.spatialPageExitOffsetSpring()
                        ) { fullWidth -> -(fullWidth * 0.24f).toInt() },
                        initialContentExit = slideOutHorizontally(
                            animationSpec = ConceptMotion.spatialPageExitOffsetSpring()
                        ) { fullWidth -> fullWidth },
                        targetContentZIndex = 0f,
                        sizeTransform = SizeTransform(clip = false) { _, _ -> snap() }
                    )
                    else -> ContentTransform(
                        targetContentEnter = fadeIn(animationSpec = tween(220)),
                        initialContentExit = fadeOut(animationSpec = tween(140)),
                        sizeTransform = SizeTransform(clip = false) { _, _ -> snap() }
                    )
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .conceptBackdropSource(
                    state = localBackdropState,
                    enabled = selectionMode || showLocalScrollToTop || showLocalLocateButton
                ),
            label = "localDrillDownPageTransition"
        ) { activeDrillDown ->
            val pageBaseTracks = if (activeDrillDown == drillDown) {
                activeContextBaseTracks
            } else {
                remember(tracks, activeDrillDown) {
                    resolveTracksForDrillDown(tracks, activeDrillDown)
                }
            }
            val pageDisplayedTracks = if (activeDrillDown == drillDown) {
                activeDisplayedTracks
            } else {
                remember(pageBaseTracks, qualityFilter, sortOption, searchQuery) {
                    LocalMusicQueryEngine.filterAndSortTracks(
                        tracks = pageBaseTracks,
                        folderId = null,
                        qualityFilter = qualityFilter,
                        sortOption = sortOption,
                        searchQuery = searchQuery
                    )
                }
            }
            val pageDisplayedSongs = remember(pageDisplayedTracks) {
                pageDisplayedTracks.map { it.toSong() }
            }
            val pageQualityCounts = remember(pageBaseTracks) {
                var hiRes = 0
                var flacWav = 0
                var mp3Aac = 0
                for (i in pageBaseTracks.indices) {
                    val t = pageBaseTracks[i]
                    if (LocalMusicQueryEngine.matchesQualityFilter(t, LocalQualityFilter.HI_RES)) hiRes++
                    if (LocalMusicQueryEngine.matchesQualityFilter(t, LocalQualityFilter.FLAC_WAV)) flacWav++
                    if (LocalMusicQueryEngine.matchesQualityFilter(t, LocalQualityFilter.MP3_AAC)) mp3Aac++
                }
                mapOf(
                    LocalQualityFilter.ALL to pageBaseTracks.size,
                    LocalQualityFilter.HI_RES to hiRes,
                    LocalQualityFilter.FLAC_WAV to flacWav,
                    LocalQualityFilter.MP3_AAC to mp3Aac
                )
            }

            val showTrackList = activeDrillDown != null || primaryTab == LocalPrimaryTab.ALL_SONGS
            val canShowMultiSelectBtn = showTrackList && pageDisplayedTracks.isNotEmpty() && !selectionMode
            val listState = if (activeDrillDown == null) rootListState else rememberLazyListState()
            val localDragSelectState = rememberConceptDragRangeSelectState()
            val displayedLocalTrackKeys = remember(pageDisplayedTracks) {
                pageDisplayedTracks.map { it.id }
            }
            LaunchedEffect(listState, activeDrillDown, drillDown) {
                if (activeDrillDown == drillDown) {
                    activePageListState = listState
                }
            }
            LaunchedEffect(listState, activeDrillDown) {
                snapshotFlow { listState.canScrollBackward }
                    .collect { onTopScrolledChanged(it) }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (activeDrillDown != null) {
                            Modifier.background(MaterialTheme.colorScheme.background)
                        } else {
                            Modifier
                        }
                    ),
                contentAlignment = Alignment.TopCenter
            ) {
                LazyColumn(
                    state = listState,
                    userScrollEnabled = !localDragSelectState.isDragSelecting,
                    modifier = Modifier
                        .widthIn(max = 880.dp)
                        .fillMaxSize()
                        .categoryL2SwipeHost(
                            controller = localL2SwipeController,
                            currentIndex = primaryTab.ordinal,
                            itemCount = LocalPrimaryTab.entries.size,
                            enabled = activeDrillDown == null && !selectionMode && !localDragSelectState.isDragSelecting,
                            onSelectIndex = { nextIdx ->
                                LocalPrimaryTab.entries.getOrNull(nextIdx)?.let { target ->
                                    activePopup = ActiveSecondaryPopup.NONE
                                    onSelectPrimaryTab(target)
                                }
                            }
                        )
                        .conceptDragRangeSelectHost(
                            state = localDragSelectState,
                            listState = listState,
                            enabled = showTrackList && displayedLocalTrackKeys.isNotEmpty(),
                            isMultiSelectMode = selectionMode,
                            orderedKeys = displayedLocalTrackKeys,
                            selectedKeys = selectedTrackIds,
                            onSelectionChange = onSelectedTrackIdsChange,
                            itemInfoToDataIndex = { info ->
                                if (info.contentType == "local_track_row") {
                                    (info.key as? String)?.substringAfterLast('_')?.toIntOrNull() ?: -1
                                } else -1
                            },
                            onEnterMultiSelect = { key ->
                                activePopup = ActiveSecondaryPopup.NONE
                                onSelectionModeChange(true)
                                onSelectedTrackIdsChange(setOf(key))
                            }
                        ),
                    contentPadding = PaddingValues(
                        start = horizontalPad,
                        end = horizontalPad,
                        top = 6.dp,
                        bottom = if (selectionMode) 176.dp else 132.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(if (showTrackList) 2.dp else 10.dp)
                ) {
                    // 1. 顶部概览卡（顶层为 Hero 统计卡 + 一级 Tab 栏；二级页为清爽钻取头部）
                    if (activeDrillDown == null) {
                        item(key = "local_hero_card") {
                            Column {
                                LocalLibraryHeroCard(
                                    summary = summary,
                                    sampleCovers = remember(tracks) {
                                        tracks.mapNotNull { it.coverModelUrl.takeIf { u -> u.isNotBlank() } }.distinct().take(4)
                                    },
                                    scanProgress = scanProgress,
                                    isDark = isDark,
                                    cyanAccent = cyanAccent,
                                    goldAccent = goldAccent,
                                    onPlayAll = {
                                        if (pageDisplayedSongs.isNotEmpty()) {
                                            onPlaySong(pageDisplayedSongs.first(), pageDisplayedSongs)
                                        } else if (tracks.isNotEmpty()) {
                                            val all = tracks.map { it.toSong() }
                                            onPlaySong(all.first(), all)
                                        }
                                    },
                                    onShufflePlay = {
                                        val pool = if (pageDisplayedSongs.isNotEmpty()) pageDisplayedSongs else tracks.map { it.toSong() }
                                        if (pool.isNotEmpty()) {
                                            val shuffled = pool.shuffled()
                                            onPlaySong(shuffled.first(), shuffled)
                                        }
                                    },
                                    onPickMusicFolder = onPickMusicFolder
                                )
                                if (showTrackList) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                }
                            }
                        }

                        // 2. 一级筛选：流体滑动 Tab 栏（全部歌曲 / 文件夹 / 歌手 / 专辑）
                        item(key = "local_primary_tabs") {
                            val primaryTabs = listOf(
                                ConceptCategoryTabItem(LocalPrimaryTab.ALL_SONGS.key, if (isEn) "All" else "全部歌曲", summary.totalCount.toString(), ConceptPrimary),
                                ConceptCategoryTabItem(LocalPrimaryTab.FOLDERS.key, if (isEn) "Folders" else "文件夹", folders.size.toString(), cyanAccent),
                                ConceptCategoryTabItem(LocalPrimaryTab.ARTISTS.key, if (isEn) "Artists" else "歌手", allArtistGroupsBase.size.toString(), ConceptCoralAccent),
                                ConceptCategoryTabItem(LocalPrimaryTab.ALBUMS.key, if (isEn) "Albums" else "专辑", allAlbumGroupsBase.size.toString(), goldAccent)
                            )
                            Column(modifier = Modifier.fillMaxWidth()) {
                                ConceptSlidingCategoryTabs(
                                    tabs = primaryTabs,
                                    selectedKey = primaryTab.key,
                                    onSelectTab = { key ->
                                        val target = LocalPrimaryTab.entries.firstOrNull { it.key == key } ?: LocalPrimaryTab.ALL_SONGS
                                        activePopup = ActiveSecondaryPopup.NONE
                                        onSelectPrimaryTab(target)
                                    },
                                    itemSpacing = 20.dp,
                                    fontSize = 15.sp,
                                    indicatorWidth = 22.dp,
                                    scrollable = true,
                                    swipePreviewOffsetProvider = { localL2SwipeController.swipePreviewDelta() }
                                )
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                                    modifier = localL2SwipeController.markL1BoundaryBottom()
                                )
                                if (showTrackList) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                }
                            }
                        }
                    } else {
                        item(key = "local_drilldown_header") {
                            val (categoryLabel, titleLabel, badgeColor) = when (activeDrillDown) {
                                is LocalDrillDownTarget.Folder -> Triple(if (isEn) "Folder" else "文件夹", activeDrillDown.folderName, cyanAccent)
                                is LocalDrillDownTarget.Artist -> Triple(if (isEn) "Artist" else "歌手", activeDrillDown.artistName, ConceptCoralAccent)
                                is LocalDrillDownTarget.Album -> Triple(if (isEn) "Album" else "专辑", activeDrillDown.albumName, goldAccent)
                            }
                            Column {
                                LocalDrillDownHeaderCard(
                                    categoryLabel = categoryLabel,
                                    title = titleLabel,
                                    trackCount = pageDisplayedTracks.size,
                                    hiResCount = pageDisplayedTracks.count { it.isHiRes },
                                    losslessCount = pageDisplayedTracks.count { !it.isHiRes && it.isLossless },
                                    accentColor = badgeColor,
                                    cardBg = cardBg,
                                    onBack = {
                                        activePopup = ActiveSecondaryPopup.NONE
                                        onChangeDrillDown(null)
                                    },
                                    onPlayAll = {
                                        if (pageDisplayedSongs.isNotEmpty()) {
                                            onPlaySong(pageDisplayedSongs.first(), pageDisplayedSongs)
                                        }
                                    }
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                        }
                    }

                    // 3. 二级筛选工具条：左侧结果摘要 + 右侧多选（仅歌曲列表非空时显示）/ 音质 / 默认排序
                    item(key = "local_secondary_filter_bar") {
                        val summaryLeftText = if (isEn) {
                            when {
                                activeDrillDown != null -> "${pageDisplayedTracks.size} tracks"
                                primaryTab == LocalPrimaryTab.ALL_SONGS -> "${pageDisplayedTracks.size} tracks"
                                primaryTab == LocalPrimaryTab.FOLDERS -> "${displayedFolders.size} folders"
                                primaryTab == LocalPrimaryTab.ARTISTS -> "${displayedArtists.size} artists"
                                else -> "${displayedAlbums.size} albums"
                            }
                        } else {
                            when {
                                activeDrillDown != null -> "共 ${pageDisplayedTracks.size} 首曲目"
                                primaryTab == LocalPrimaryTab.ALL_SONGS -> "${pageDisplayedTracks.size} 首歌曲"
                                primaryTab == LocalPrimaryTab.FOLDERS -> "${displayedFolders.size} 个音乐目录"
                                primaryTab == LocalPrimaryTab.ARTISTS -> "${displayedArtists.size} 位歌手"
                                else -> "${displayedAlbums.size} 张专辑"
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = summaryLeftText,
                                color = subText,
                                fontSize = 12.5.sp,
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
                                // 仅当歌曲列表有歌曲展示时呈现「多选」无框色阶按钮
                                if (canShowMultiSelectBtn) {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = elevatedBg,
                                        modifier = Modifier.softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                            activePopup = ActiveSecondaryPopup.NONE
                                            onSelectionModeChange(true)
                                            onSelectedTrackIdsChange(emptySet())
                                        }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Checklist,
                                                contentDescription = "多选歌曲",
                                                tint = cyanAccent,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Text(
                                                text = com.concept.music.util.breezeText("多选", "Select"),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }

                                // 独立「音质」无框按钮 + 紧凑双层柔和软影锚点小浮窗（外部关闭亦完整播放收起动画，箭头实时同步）
                                var isQualityPopupClosing by remember { mutableStateOf(false) }
                                val qualityLabelForUi: (LocalQualityFilter) -> String = { qf ->
                                    if (!isEn) qf.label else when (qf) {
                                        LocalQualityFilter.ALL -> "All Formats"
                                        LocalQualityFilter.HI_RES -> "Hi-Res"
                                        LocalQualityFilter.FLAC_WAV -> "FLAC/WAV"
                                        LocalQualityFilter.MP3_AAC -> "MP3/AAC"
                                    }
                                }
                                Box {
                                    LocalFilterAnchorButton(
                                        icon = Icons.Rounded.GraphicEq,
                                        label = if (qualityFilter == LocalQualityFilter.ALL) {
                                            com.concept.music.util.breezeText("音质", "Quality")
                                        } else qualityLabelForUi(qualityFilter),
                                        active = qualityFilter != LocalQualityFilter.ALL,
                                        expanded = activePopup == ActiveSecondaryPopup.QUALITY && !isQualityPopupClosing,
                                        accentColor = if (qualityFilter == LocalQualityFilter.HI_RES) goldAccent else cyanAccent,
                                        containerBg = elevatedBg,
                                        onClick = {
                                            activePopup = if (activePopup == ActiveSecondaryPopup.QUALITY) {
                                                ActiveSecondaryPopup.NONE
                                            } else {
                                                ActiveSecondaryPopup.QUALITY
                                            }
                                        }
                                    )
                                    LocalFilterFloatingPopup(
                                        expanded = activePopup == ActiveSecondaryPopup.QUALITY,
                                        title = com.concept.music.util.breezeText("音质筛选", "Filter Quality"),
                                        popupWidth = 174.dp,
                                        onDismiss = {
                                            if (activePopup == ActiveSecondaryPopup.QUALITY) {
                                                activePopup = ActiveSecondaryPopup.NONE
                                            }
                                        },
                                        onClosingStateChanged = { isQualityPopupClosing = it },
                                        items = LocalQualityFilter.entries.map { qf ->
                                            FilterPopupOption(
                                                key = qf.key,
                                                label = qualityLabelForUi(qf),
                                                subtitle = qf.shortHint,
                                                count = pageQualityCounts[qf] ?: 0,
                                                selected = qf == qualityFilter,
                                                accentColor = when (qf) {
                                                    LocalQualityFilter.HI_RES -> goldAccent
                                                    LocalQualityFilter.FLAC_WAV -> cyanAccent
                                                    LocalQualityFilter.MP3_AAC -> ConceptPrimary
                                                    LocalQualityFilter.ALL -> ConceptPrimary
                                                }
                                            )
                                        },
                                        onSelect = { key ->
                                            val picked = LocalQualityFilter.entries.firstOrNull { it.key == key }
                                                ?: LocalQualityFilter.ALL
                                            onSelectQualityFilter(picked)
                                            activePopup = ActiveSecondaryPopup.NONE
                                        }
                                    )
                                }

                                // 独立「排序」无框按钮（默认态直接展示「默认」）+ 超紧凑双层柔和软影锚点小浮窗
                                var isSortPopupClosing by remember { mutableStateOf(false) }
                                val sortLabelForUi: (LocalSortOption) -> String = { so ->
                                    if (!isEn) so.label else when (so) {
                                        LocalSortOption.DEFAULT -> "Default"
                                        LocalSortOption.TITLE -> "Title"
                                        LocalSortOption.ARTIST -> "Artist"
                                        LocalSortOption.FILE_SIZE -> "Size"
                                        LocalSortOption.DURATION -> "Duration"
                                    }
                                }
                                Box {
                                    LocalFilterAnchorButton(
                                        icon = Icons.Rounded.SwapVert,
                                        label = sortLabelForUi(sortOption),
                                        active = sortOption != LocalSortOption.DEFAULT,
                                        expanded = activePopup == ActiveSecondaryPopup.SORT && !isSortPopupClosing,
                                        accentColor = ConceptPrimary,
                                        containerBg = elevatedBg,
                                        onClick = {
                                            activePopup = if (activePopup == ActiveSecondaryPopup.SORT) {
                                                ActiveSecondaryPopup.NONE
                                            } else {
                                                ActiveSecondaryPopup.SORT
                                            }
                                        }
                                    )
                                    LocalFilterFloatingPopup(
                                        expanded = activePopup == ActiveSecondaryPopup.SORT,
                                        title = com.concept.music.util.breezeText("排序方式", "Sort By"),
                                        popupWidth = if (isEn) 136.dp else 118.dp,
                                        onDismiss = {
                                            if (activePopup == ActiveSecondaryPopup.SORT) {
                                                activePopup = ActiveSecondaryPopup.NONE
                                            }
                                        },
                                        onClosingStateChanged = { isSortPopupClosing = it },
                                        items = LocalSortOption.entries.map { so ->
                                            FilterPopupOption(
                                                key = so.key,
                                                label = sortLabelForUi(so),
                                                subtitle = so.shortHint,
                                                count = null,
                                                selected = so == sortOption,
                                                accentColor = ConceptPrimary
                                            )
                                        },
                                        onSelect = { key ->
                                            val picked = LocalSortOption.entries.firstOrNull { it.key == key }
                                                ?: LocalSortOption.DEFAULT
                                            onSelectSortOption(picked)
                                            activePopup = ActiveSecondaryPopup.NONE
                                        }
                                    )
                                }
                            }
                        }
                        if (showTrackList) {
                            Spacer(modifier = Modifier.height(4.dp))
                        }
                    }

                    // 4. 列表主体（顶层切换一级 Tab 时，零模糊轻盈滑移与跟手微反馈仅挂载在 Tag 栏下方 L2 内容条目上）
                    val itemAnimModifier = if (activeDrillDown == null) {
                        localL2SwipeController
                            .l2ContentVisualModifier(localReducedMotion)
                            .then(tabSwitchAnimMod)
                    } else {
                        Modifier
                    }
                    if (showTrackList) {
                        if (pageDisplayedTracks.isEmpty()) {
                            item(key = "local_tracks_empty_filter") {
                                Box(modifier = itemAnimModifier) {
                                    LocalFilterEmptyCard(
                                        hasAnyFilter = qualityFilter != LocalQualityFilter.ALL || searchQuery.isNotBlank(),
                                        cardBg = cardBg,
                                        onResetFilter = {
                                            onSelectQualityFilter(LocalQualityFilter.ALL)
                                            onSearchQueryChange("")
                                        },
                                        onPickMusicFolder = onPickMusicFolder
                                    )
                                }
                            }
                        } else {
                            itemsIndexed(
                                items = pageDisplayedTracks,
                                key = { idx, track -> "local_track_${track.id}_$idx" },
                                contentType = { _, _ -> "local_track_row" }
                            ) { index, track ->
                                val songModel = pageDisplayedSongs.getOrElse(index) { track.toSong() }
                                val isCurrent = currentPlayingSongId != null &&
                                    (currentPlayingSongId == songModel.id || currentPlayingSongId == track.id)
                                val isSelected = track.id in selectedTrackIds
                                val toggleTrackSelection = {
                                    val next = if (isSelected) selectedTrackIds - track.id else selectedTrackIds + track.id
                                    onSelectedTrackIdsChange(next)
                                }
                                LocalTrackRowCard(
                                    index = index + 1,
                                    track = track,
                                    sortOption = sortOption,
                                    isCurrent = isCurrent,
                                    isPlaying = isCurrent && isPlaying,
                                    selectionMode = selectionMode,
                                    isSelected = isSelected,
                                    cyanAccent = cyanAccent,
                                    goldAccent = goldAccent,
                                    onClick = {
                                        if (selectionMode) {
                                            toggleTrackSelection()
                                        } else {
                                            onPlaySong(songModel, pageDisplayedSongs)
                                        }
                                    },
                                    onLongClick = if (!selectionMode) {
                                        {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onSelectionModeChange(true)
                                            onSelectedTrackIdsChange(setOf(track.id))
                                        }
                                    } else null,
                                    onMoreActions = if (!selectionMode) {
                                        onOpenSongActions?.let { handler -> { handler(songModel) } }
                                    } else null,
                                    modifier = itemAnimModifier
                                )
                            }
                        }
                    } else {
                        when (primaryTab) {
                            LocalPrimaryTab.FOLDERS -> {
                                if (displayedFolders.isEmpty()) {
                                    item(key = "local_folders_empty") {
                                        Box(modifier = itemAnimModifier) {
                                            LocalFilterEmptyCard(
                                                hasAnyFilter = qualityFilter != LocalQualityFilter.ALL || searchQuery.isNotBlank(),
                                                cardBg = cardBg,
                                                onResetFilter = {
                                                    onSelectQualityFilter(LocalQualityFilter.ALL)
                                                    onSearchQueryChange("")
                                                },
                                                onPickMusicFolder = onPickMusicFolder
                                            )
                                        }
                                    }
                                } else {
                                    itemsIndexed(
                                        items = displayedFolders,
                                        key = { idx, item -> "folder_card_${item.first.id}_$idx" }
                                    ) { _, (folder, matchingTracks) ->
                                        Box(modifier = itemAnimModifier) {
                                            LocalFolderGroupCard(
                                                folder = folder,
                                                matchedCount = matchingTracks.size,
                                                isFiltered = qualityFilter != LocalQualityFilter.ALL,
                                                cyanAccent = cyanAccent,
                                                goldAccent = goldAccent,
                                                cardBg = cardBg,
                                                onClick = {
                                                    onChangeDrillDown(LocalDrillDownTarget.Folder(folder.id, folder.displayName))
                                                },
                                                onRescan = { onRescanFolder(folder) },
                                                onRemove = { pendingRemoveFolder = folder }
                                            )
                                        }
                                    }
                                }

                                // 独立歌词文件夹管理卡片区（放在「文件夹」Tab 下，清晰实用且不打扰歌单浏览）
                                item(key = "local_lyric_folders_card") {
                                    Box(modifier = itemAnimModifier) {
                                        LocalLyricFoldersManagementCard(
                                            lyricFolders = lyricFolders,
                                            cardBg = cardBg,
                                            elevatedBg = elevatedBg,
                                            cyanAccent = cyanAccent,
                                            onAddLyricFolder = onPickLyricFolder,
                                            onRemoveLyricFolder = onRemoveLyricFolder
                                        )
                                    }
                                }
                            }

                            LocalPrimaryTab.ARTISTS -> {
                                if (displayedArtists.isEmpty()) {
                                    item(key = "local_artists_empty") {
                                        Box(modifier = itemAnimModifier) {
                                            LocalFilterEmptyCard(
                                                hasAnyFilter = qualityFilter != LocalQualityFilter.ALL || searchQuery.isNotBlank(),
                                                cardBg = cardBg,
                                                onResetFilter = {
                                                    onSelectQualityFilter(LocalQualityFilter.ALL)
                                                    onSearchQueryChange("")
                                                },
                                                onPickMusicFolder = onPickMusicFolder
                                            )
                                        }
                                    }
                                } else {
                                    itemsIndexed(
                                        items = displayedArtists,
                                        key = { idx, group -> "artist_group_${group.normalizedKey}_$idx" }
                                    ) { _, group ->
                                        Box(modifier = itemAnimModifier) {
                                            LocalArtistGroupCard(
                                                group = group,
                                                cyanAccent = cyanAccent,
                                                goldAccent = goldAccent,
                                                cardBg = cardBg,
                                                onClick = {
                                                    onChangeDrillDown(LocalDrillDownTarget.Artist(group.normalizedKey, group.name))
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            LocalPrimaryTab.ALBUMS -> {
                                if (displayedAlbums.isEmpty()) {
                                    item(key = "local_albums_empty") {
                                        Box(modifier = itemAnimModifier) {
                                            LocalFilterEmptyCard(
                                                hasAnyFilter = qualityFilter != LocalQualityFilter.ALL || searchQuery.isNotBlank(),
                                                cardBg = cardBg,
                                                onResetFilter = {
                                                    onSelectQualityFilter(LocalQualityFilter.ALL)
                                                    onSearchQueryChange("")
                                                },
                                                onPickMusicFolder = onPickMusicFolder
                                            )
                                        }
                                    }
                                } else {
                                    itemsIndexed(
                                        items = displayedAlbums,
                                        key = { idx, group -> "album_group_${group.normalizedKey}_$idx" }
                                    ) { _, group ->
                                        Box(modifier = itemAnimModifier) {
                                            LocalAlbumGroupCard(
                                                group = group,
                                                cyanAccent = cyanAccent,
                                                goldAccent = goldAccent,
                                                cardBg = cardBg,
                                                onClick = {
                                                    onChangeDrillDown(LocalDrillDownTarget.Album(group.normalizedKey, group.name))
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            LocalPrimaryTab.ALL_SONGS -> Unit
                        }
                    }
                }
            }
        }

        // 右下角悬浮按钮组（多选态自动让位隐藏，接入同源实时磨砂玻璃材质）
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 18.dp, bottom = 104.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FloatingScrollToTopButton(
                visible = showLocalScrollToTop,
                accentColor = ConceptPrimary,
                backdropState = localBackdropState,
                onClick = {
                    scrollScope.launch {
                        activePageListState.smoothFastScrollToItem(0)
                    }
                }
            )

            FloatingLocateCurrentSongButton(
                visible = showLocalLocateButton,
                accentColor = ConceptPrimary,
                backdropState = localBackdropState,
                onClick = {
                    if (activePlayingTrackIndex >= 0) {
                        scrollScope.launch {
                            val headerOffset = if (drillDown == null) 3 else 2
                            val targetLazyIndex = (headerOffset + activePlayingTrackIndex - 2).coerceAtLeast(0)
                            activePageListState.smoothFastScrollToItem(targetLazyIndex)
                        }
                    }
                }
            )
        }

        // 底部无框悬浮多选操作条（自动避让底部迷你播放栏）
        ConceptSoftFloatingVisibility(
            visible = selectionMode,
            slideOffsetYDp = 24.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 90.dp)
        ) { progressProvider ->
            val chosenTracks = remember(activeDisplayedTracks, selectedTrackIds) {
                activeDisplayedTracks.filter { it.id in selectedTrackIds }
            }
            val chosenSongs = remember(chosenTracks) {
                chosenTracks.map { it.toSong() }
            }
            val hasSelection = chosenSongs.isNotEmpty()
            val dockDark = LocalIsDarkTheme.current
            Box(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .conceptSoftPopupShadow(
                        cornerRadius = 24.dp,
                        isDark = dockDark,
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
                            backdropState = localBackdropState,
                            shape = RoundedCornerShape(24.dp),
                            isDark = dockDark,
                            variant = FrostedGlassVariant.FLOATING_CAPSULE
                        )
                ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LocalMultiSelectDockAction(
                        icon = Icons.Rounded.PlayArrow,
                        label = com.concept.music.util.breezeText("播放", "Play"),
                        tint = ConceptPrimary,
                        enabled = hasSelection,
                        onClick = {
                            if (chosenSongs.isNotEmpty()) {
                                onPlaySong(chosenSongs.first(), chosenSongs)
                                onSelectionModeChange(false)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    LocalMultiSelectDockAction(
                        icon = Icons.Rounded.QueuePlayNext,
                        label = com.concept.music.util.breezeText("下一首", "Next"),
                        tint = ConceptMintAccent,
                        enabled = hasSelection,
                        onClick = {
                            if (chosenSongs.isNotEmpty()) {
                                chosenSongs.asReversed().forEach { onAddNextPlay(it) }
                                Toast.makeText(context, "已将 ${chosenSongs.size} 首本地歌曲加入下一首播放", Toast.LENGTH_SHORT).show()
                                onSelectionModeChange(false)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    LocalMultiSelectDockAction(
                        icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        label = com.concept.music.util.breezeText("加歌单", "Playlist"),
                        tint = cyanAccent,
                        enabled = hasSelection,
                        onClick = { showBatchAddToPlaylistDialog = true },
                        modifier = Modifier.weight(1f)
                    )
                    LocalMultiSelectDockAction(
                        icon = Icons.Rounded.DeleteOutline,
                        label = com.concept.music.util.breezeText("移出曲库", "Remove"),
                        tint = MaterialTheme.colorScheme.error,
                        enabled = hasSelection,
                        onClick = { showBatchRemoveTracksDialog = true },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            }
        }
    }

    // 批量添加到现有自建歌单或新建纯本地歌单
    if (showBatchAddToPlaylistDialog) {
        val chosenSongs = remember(activeDisplayedTracks, selectedTrackIds) {
            activeDisplayedTracks.filter { it.id in selectedTrackIds }.map { it.toSong() }
        }
        val lead = chosenSongs.firstOrNull()
        if (lead != null) {
            AddToPlaylistDialog(
                song = lead,
                playlists = playlists,
                batchCount = chosenSongs.size,
                headerSubtitleOverride = "本地歌曲仅本机保存，不会同步至云端",
                createPlaylistHint = "创建纯本地歌单（不同步歌单名至云端）",
                onSelectPlaylist = { targetPl ->
                    showBatchAddToPlaylistDialog = false
                    onAddSongsToPlaylist(targetPl, chosenSongs)
                    onSelectionModeChange(false)
                },
                onCreateNewPlaylist = {
                    showBatchAddToPlaylistDialog = false
                    showCreateLocalPlaylistDialog = true
                },
                onDismiss = { showBatchAddToPlaylistDialog = false }
            )
        }
    }

    if (showCreateLocalPlaylistDialog) {
        val pendingSongs = remember(activeDisplayedTracks, selectedTrackIds) {
            activeDisplayedTracks.filter { it.id in selectedTrackIds }.map { it.toSong() }
        }
        CreatePlaylistDialog(
            title = "新建本地歌单",
            subtitle = "纯本地音乐歌单仅保存在本机，不会将歌单名或曲目同步至云端",
            onDismiss = { showCreateLocalPlaylistDialog = false },
            onConfirmWithCallback = { name, onComplete ->
                onCreateLocalPlaylistWithSongs(name, pendingSongs) { ok ->
                    onComplete(ok)
                    if (ok) {
                        showCreateLocalPlaylistDialog = false
                        onSelectionModeChange(false)
                    }
                }
            }
        )
    }

    if (showBatchRemoveTracksDialog) {
        val idsToRemove = selectedTrackIds.toList()
        AlertDialog(
            onDismissRequest = { showBatchRemoveTracksDialog = false },
            title = { Text("移出本地曲库列表？", fontWeight = FontWeight.ExtraBold) },
            text = {
                Text("将选中的 ${idsToRemove.size} 首歌曲从微风本地曲库列表中移除。此操作不会删除您手机中的原始音频文件。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showBatchRemoveTracksDialog = false
                        onRemoveTracksBatch(idsToRemove)
                        onSelectionModeChange(false)
                    }
                ) {
                    Text("确认移除", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchRemoveTracksDialog = false }) {
                    Text("取消")
                }
            }
        )
    }

    pendingRemoveFolder?.let { folder ->
        AlertDialog(
            onDismissRequest = { pendingRemoveFolder = null },
            title = { Text("移除本地音乐目录？", fontWeight = FontWeight.ExtraBold) },
            text = {
                Text("将「${folder.displayName}」及其下的 ${folder.trackCount} 首歌曲从微风本地曲库中移除。此操作不会删除您手机中的原始音频文件。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = folder
                        pendingRemoveFolder = null
                        onRemoveFolder(target)
                    }
                ) {
                    Text("确认移除", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoveFolder = null }) {
                    Text("取消")
                }
            }
        )
    }
}

private fun resolveTracksForDrillDown(
    tracks: List<LocalAudioTrack>,
    drillDown: LocalDrillDownTarget?
): List<LocalAudioTrack> = when (drillDown) {
    is LocalDrillDownTarget.Folder -> tracks.filter { it.folderId == drillDown.folderId }
    is LocalDrillDownTarget.Artist -> tracks.filter { t ->
        val list = t.artists.ifEmpty { LocalMusicQueryEngine.splitArtistNames(t.artist) }
        list.any { LocalMusicQueryEngine.normalizeArtistKey(it) == drillDown.normalizedKey }
    }
    is LocalDrillDownTarget.Album -> tracks.filter { t ->
        LocalMusicQueryEngine.normalizeAlbumKey(t.album) == drillDown.normalizedKey
    }
    null -> tracks
}

// =============================================================================
// 5. 无框沉浸式本地曲目行 & 一级分组卡片（文件夹 / 歌词目录 / 歌手 / 专辑）
// =============================================================================

@Composable
private fun LocalTrackRowCard(
    index: Int,
    track: LocalAudioTrack,
    sortOption: LocalSortOption,
    isCurrent: Boolean,
    isPlaying: Boolean,
    selectionMode: Boolean,
    isSelected: Boolean,
    cyanAccent: Color,
    goldAccent: Color,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    onMoreActions: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    val activeHighlight = if (track.isHiRes) goldAccent else ConceptPrimary

    // 统一项目内无框沉浸式设计：常规态透明直通舞台背景，仅在多选选中或当前播放时给予轻柔圆角色阶高亮
    val highlightBg = when {
        selectionMode && isSelected -> cyanAccent.copy(alpha = if (isDark) 0.16f else 0.11f)
        isCurrent -> activeHighlight.copy(alpha = if (isDark) 0.14f else 0.10f)
        else -> Color.Transparent
    }

    val qualityBadgeText = when {
        track.isHiRes -> "Hi-Res"
        track.format.isNotBlank() -> track.format.uppercase(Locale.ROOT)
        track.isLossless -> "SQ"
        else -> "MP3"
    }
    val qualityBadgeColor = when (track.qualityTier) {
        LocalAudioQualityTier.HI_RES -> goldAccent
        LocalAudioQualityTier.LOSSLESS -> cyanAccent
        LocalAudioQualityTier.LOSSY -> ConceptPrimary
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
                onLongClick = onLongClick,
                onClick = onClick
            )
            .padding(start = 6.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 左侧：多选态展示无框勾选图标，常规态展示精致编号 / 播放态指示
        Box(
            modifier = Modifier.width(30.dp),
            contentAlignment = Alignment.Center
        ) {
            when {
                selectionMode -> {
                    Icon(
                        imageVector = if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = if (isSelected) "已选中" else "未选中",
                        tint = if (isSelected) cyanAccent else subText.copy(alpha = 0.55f),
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
                        color = if (index in 1..3) ConceptPrimary else subText.copy(alpha = 0.82f),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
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
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)),
            contentAlignment = Alignment.Center
        ) {
            if (track.coverModelUrl.isNotBlank()) {
                AsyncImage(
                    model = rememberOptimizedAsyncImageModel(track.coverModelUrl, sizePx = 144),
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Medium,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = qualityBadgeColor.copy(alpha = 0.75f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.5.dp)
        ) {
            Text(
                text = track.title,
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
                // 单行徽章硬上限 ≤ 2，保持曲目副标题清晰克制
                BadgeTag(text = qualityBadgeText, color = qualityBadgeColor)
                if (track.hasLocalLyric) {
                    BadgeTag(text = "词", color = ConceptMintAccent)
                } else if (track.isHiRes && track.format.isNotBlank() && track.format != "HI-RES") {
                    BadgeTag(text = track.format.uppercase(Locale.ROOT), color = cyanAccent)
                }

                val tailSpec = when (sortOption) {
                    LocalSortOption.FILE_SIZE -> LocalMusicQueryEngine.formatBytes(track.fileSizeBytes)
                    LocalSortOption.DURATION -> formatTrackDuration(track.durationMs)
                    else -> track.technicalSpecLabel
                }
                val subtitleText = buildString {
                    append(track.artist.ifBlank { "未知歌手" })
                    if (track.album.isNotBlank()) append(" · ${track.album}")
                    if (tailSpec.isNotBlank()) append(" · $tailSpec")
                }
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.8.sp),
                    color = subText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (onMoreActions != null) {
            IconButton(
                onClick = onMoreActions,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "更多操作",
                    tint = subText,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

private fun formatTrackDuration(durationMs: Long): String {
    if (durationMs <= 0L) return "--:--"
    val totalSec = durationMs / 1000L
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}
