package com.concept.music.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.AlbumItem
import com.concept.music.data.model.ArtistItem
import com.concept.music.data.model.Song
import com.concept.music.data.vip.VipManager
import com.concept.music.ui.components.ArtworkDownloadCategory
import com.concept.music.ui.components.FloatingLocateCurrentSongButton
import com.concept.music.ui.components.FloatingScrollToTopButton
import com.concept.music.ui.components.detailAmbientHeaderWash
import com.concept.music.ui.components.rememberDetailAmbientAccentColor
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.HdArtworkPreviewDialog
import com.concept.music.ui.components.SongItemRow
import com.concept.music.ui.components.rememberProgressiveSongList
import com.concept.music.ui.components.smoothFastScrollToItem
import com.concept.music.ui.theme.ConceptAmberAccent
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPagerMotionStyle
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptPrimaryDark
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalGlobalOverlayCoversNavContent
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.categoryL2SwipeHost
import com.concept.music.ui.theme.conceptBackdropSource
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptPagerPageMotion
import com.concept.music.ui.theme.rememberCategoryL2SwipeController
import com.concept.music.ui.theme.rememberCategorySwitchGraphicModifier
import com.concept.music.ui.theme.rememberConceptBackdropState
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val MAX_ARTIST_SONG_PAGES = 200
internal const val MAX_ARTIST_ALBUM_PAGES = 100

/**
 * 歌手页分页续拉判据：
 * 1. 若本页返回量达到大页阈值（单曲 >= 50 / 专辑 >= 25），即便详情接口 songCount/albumCount 低报也继续允许翻页；
 * 2. 若详情接口明确上报总数且已加载数 < 总数，即便本页因版权过滤略少于阈值也继续翻页，绝不误杀；
 * 3. 当且仅当本页为空、去重后无新增或达到安全页护栏时终止。
 */
internal fun computeArtistHasMore(
    fetchedCount: Int,
    totalLoadedCount: Int,
    reportedTotalCount: Int,
    fullBatchThreshold: Int,
    minBatchWhenTotalUnknown: Int
): Boolean {
    if (fetchedCount <= 0) return false
    if (fetchedCount >= fullBatchThreshold) return true
    return if (reportedTotalCount > 0) {
        totalLoadedCount < reportedTotalCount
    } else {
        fetchedCount >= minBatchWhenTotalUnknown
    }
}

/**
 * 歌手主页会话内存缓存：
 * 确保用户在歌手主页切换至「专辑」Tab 点击进入某张专辑再返回时：
 * 1. 保持停留在「专辑」Tab，绝不重置回「单曲」页；
 * 2. 直接恢复已加载好的歌手详情、单曲与专辑列表，绝不重复触发网络请求。
 */
private data class ArtistPageSessionSnapshot(
    val artist: ArtistItem?,
    val songs: List<Song>,
    val albums: List<AlbumItem>,
    val selectedTab: Int,
    val sortMethod: String,
    val songPage: Int,
    val hasMoreSongs: Boolean,
    val albumPage: Int,
    val hasMoreAlbums: Boolean
)

private val artistPageSessionCache = com.concept.music.util.BoundedLruCache<String, ArtistPageSessionSnapshot>(20)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ArtistDetailScreen(
    artistId: String,
    onBack: () -> Unit,
    onSongClick: (Song, List<Song>) -> Unit,
    onSongClickWithSource: ((Song, List<Song>, String) -> Unit)? = null,
    onSyncActiveQueue: ((sourceKey: String, songs: List<Song>) -> Unit)? = null,
    onShufflePlay: ((List<Song>, String) -> Unit)? = null,
    onAlbumClick: (String) -> Unit = {},
    currentSong: Song? = null,
    onSongMoreClick: (Song) -> Unit = {},
    isFollowed: Boolean = false,
    onToggleFollow: ((ArtistItem) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()
    val adaptiveInfo = LocalConceptAdaptiveInfo.current
    val listState = rememberLazyListState()

    val cachedSnapshot = remember(artistId) { artistPageSessionCache[artistId] }

    var artist by remember(artistId) { mutableStateOf(cachedSnapshot?.artist) }
    var songs by remember(artistId) { mutableStateOf(cachedSnapshot?.songs ?: emptyList()) }
    var albums by remember(artistId) { mutableStateOf(cachedSnapshot?.albums ?: emptyList()) }
    var selectedTab by rememberSaveable(artistId) { mutableIntStateOf(cachedSnapshot?.selectedTab ?: 0) } // 0: 单曲, 1: 专辑, 2: 歌手百科
    var sortMethod by rememberSaveable(artistId) { mutableStateOf(cachedSnapshot?.sortMethod ?: "hot") } // hot | new
    var songSearchQuery by rememberSaveable(artistId) { mutableStateOf("") }
    var showArtistAvatarPreview by remember { mutableStateOf(false) }

    var loading by remember(artistId) { mutableStateOf(cachedSnapshot == null) }
    var songsLoading by remember(artistId) { mutableStateOf(false) }
    var error by remember(artistId) { mutableStateOf<String?>(null) }

    var songPage by remember(artistId) { mutableIntStateOf(cachedSnapshot?.songPage ?: 1) }
    var hasMoreSongs by remember(artistId) { mutableStateOf(cachedSnapshot?.hasMoreSongs ?: true) }
    var loadingMoreSongs by remember(artistId) { mutableStateOf(false) }

    var albumPage by remember(artistId) { mutableIntStateOf(cachedSnapshot?.albumPage ?: 1) }
    var hasMoreAlbums by remember(artistId) { mutableStateOf(cachedSnapshot?.hasMoreAlbums ?: true) }
    var loadingMoreAlbums by remember(artistId) { mutableStateOf(false) }

    val songPaginationJobRef = remember(artistId) { arrayOfNulls<Job>(1) }
    val albumPaginationJobRef = remember(artistId) { arrayOfNulls<Job>(1) }
    val songLoadGenerationRef = remember(artistId) { intArrayOf(0) }
    val albumLoadGenerationRef = remember(artistId) { intArrayOf(0) }

    DisposableEffect(artistId) {
        onDispose {
            songPaginationJobRef[0]?.cancel()
            songPaginationJobRef[0] = null
            albumPaginationJobRef[0]?.cancel()
            albumPaginationJobRef[0] = null
        }
    }

    LaunchedEffect(artistId, artist, songs, albums, selectedTab, sortMethod, songPage, hasMoreSongs, albumPage, hasMoreAlbums) {
        if (artist != null || songs.isNotEmpty() || albums.isNotEmpty()) {
            artistPageSessionCache[artistId] = ArtistPageSessionSnapshot(
                artist = artist,
                songs = songs,
                albums = albums,
                selectedTab = selectedTab,
                sortMethod = sortMethod,
                songPage = songPage,
                hasMoreSongs = hasMoreSongs,
                albumPage = albumPage,
                hasMoreAlbums = hasMoreAlbums
            )
        }
    }

    fun loadAllData() {
        songPaginationJobRef[0]?.cancel()
        songPaginationJobRef[0] = null
        albumPaginationJobRef[0]?.cancel()
        albumPaginationJobRef[0] = null
        loadingMoreSongs = false
        loadingMoreAlbums = false
        val songGen = ++songLoadGenerationRef[0]
        val albumGen = ++albumLoadGenerationRef[0]
        val targetSort = sortMethod
        coroutineScope.launch {
            loading = true
            error = null
            songPage = 1
            albumPage = 1
            try {
                val (detail, songList, albumList) = coroutineScope {
                    val detailDef = async { runCatching { VipManager.music.artistDetail(artistId) }.getOrNull() }
                    val songsDef = async { runCatching { VipManager.music.artistSongs(artistId, sort = targetSort, page = 1, pageSize = 100) }.getOrDefault(emptyList()) }
                    val albumsDef = async { runCatching { VipManager.music.artistAlbums(artistId, page = 1, pageSize = 50) }.getOrDefault(emptyList()) }
                    Triple(detailDef.await(), songsDef.await(), albumsDef.await())
                }
                if (songGen != songLoadGenerationRef[0] || albumGen != albumLoadGenerationRef[0]) return@launch
                val fallbackName = songList.firstOrNull()?.artist?.split("、", "/", "&", ",")?.firstOrNull()?.trim()
                    ?: albumList.firstOrNull()?.artist?.takeIf { it != "未知歌手" && it != "群星" }
                    ?: "歌手"
                val fallbackAvatar = songList.firstOrNull()?.coverUrl
                    ?.ifBlank { albumList.firstOrNull()?.coverUrl.orEmpty() }.orEmpty()

                val resolvedArtist = if (detail != null) {
                    detail.copy(
                        name = detail.name.takeIf { it.isNotBlank() && it != "歌手" } ?: fallbackName,
                        avatarUrl = detail.avatarUrl.ifBlank { fallbackAvatar },
                        songCount = maxOf(detail.songCount, songList.size),
                        albumCount = maxOf(detail.albumCount, albumList.size)
                    )
                } else {
                    ArtistItem(
                        id = artistId,
                        name = fallbackName,
                        avatarUrl = fallbackAvatar,
                        songCount = songList.size,
                        albumCount = albumList.size
                    )
                }
                artist = resolvedArtist
                songs = songList
                albums = albumList.map { alb ->
                    if (alb.artist.isBlank() || alb.artist == "未知歌手" || alb.artist == "群星") {
                        alb.copy(artist = resolvedArtist.name)
                    } else alb
                }
                hasMoreSongs = computeArtistHasMore(
                    fetchedCount = songList.size,
                    totalLoadedCount = songList.size,
                    reportedTotalCount = resolvedArtist.songCount,
                    fullBatchThreshold = 50,
                    minBatchWhenTotalUnknown = 15
                )
                hasMoreAlbums = computeArtistHasMore(
                    fetchedCount = albumList.size,
                    totalLoadedCount = albumList.size,
                    reportedTotalCount = resolvedArtist.albumCount,
                    fullBatchThreshold = 25,
                    minBatchWhenTotalUnknown = 10
                )
                loading = false
            } catch (e: Exception) {
                error = e.message ?: "加载歌手信息失败"
                loading = false
            }
        }
    }

    fun reloadSongsBySort(newSort: String) {
        if (sortMethod == newSort && songs.isNotEmpty()) return
        songPaginationJobRef[0]?.cancel()
        songPaginationJobRef[0] = null
        loadingMoreSongs = false
        val songGen = ++songLoadGenerationRef[0]
        sortMethod = newSort
        songPage = 1
        coroutineScope.launch {
            songsLoading = true
            val list = runCatching {
                VipManager.music.artistSongs(artistId, sort = newSort, page = 1, pageSize = 100)
            }.getOrDefault(emptyList())
            if (songGen != songLoadGenerationRef[0]) return@launch
            if (list.isNotEmpty()) {
                songs = list
                val targetTotal = artist?.songCount ?: 0
                hasMoreSongs = computeArtistHasMore(
                    fetchedCount = list.size,
                    totalLoadedCount = list.size,
                    reportedTotalCount = targetTotal,
                    fullBatchThreshold = 50,
                    minBatchWhenTotalUnknown = 15
                )
            } else {
                hasMoreSongs = false
            }
            songsLoading = false
        }
    }

    fun triggerLoadMoreSongs(): Job? {
        if (loading || songsLoading || loadingMoreSongs || !hasMoreSongs || songPage >= MAX_ARTIST_SONG_PAGES) {
            return null
        }
        val activeGen = songLoadGenerationRef[0]
        val activeSort = sortMethod
        val nextPage = songPage + 1
        val snapshotSongs = songs
        loadingMoreSongs = true
        val job = coroutineScope.launch {
            try {
                val (nextBatch, uniqueNew) = withContext(Dispatchers.IO) {
                    val existingKeys = snapshotSongs.map { it.hash.ifBlank { it.id }.lowercase() }.toHashSet()
                    val fetched = runCatching {
                        VipManager.music.artistSongs(artistId, sort = activeSort, page = nextPage, pageSize = 100)
                    }.getOrDefault(emptyList())
                    fetched to fetched.filter { existingKeys.add(it.hash.ifBlank { it.id }.lowercase()) }
                }
                if (activeGen != songLoadGenerationRef[0] || activeSort != sortMethod) return@launch
                if (uniqueNew.isEmpty()) {
                    hasMoreSongs = false
                } else {
                    val merged = songs + uniqueNew
                    songs = merged
                    songPage = nextPage
                    val targetTotal = artist?.songCount ?: 0
                    hasMoreSongs = nextPage < MAX_ARTIST_SONG_PAGES && computeArtistHasMore(
                        fetchedCount = nextBatch.size,
                        totalLoadedCount = merged.size,
                        reportedTotalCount = targetTotal,
                        fullBatchThreshold = 50,
                        minBatchWhenTotalUnknown = 15
                    )
                }
            } finally {
                if (activeGen == songLoadGenerationRef[0]) {
                    loadingMoreSongs = false
                }
            }
        }
        songPaginationJobRef[0] = job
        return job
    }

    fun triggerLoadMoreAlbums(): Job? {
        if (loading || loadingMoreAlbums || !hasMoreAlbums || albumPage >= MAX_ARTIST_ALBUM_PAGES) {
            return null
        }
        val activeGen = albumLoadGenerationRef[0]
        val nextPage = albumPage + 1
        val snapshotAlbums = albums
        val artistName = artist?.name.orEmpty()
        loadingMoreAlbums = true
        val job = coroutineScope.launch {
            try {
                val (nextBatch, uniqueNew) = withContext(Dispatchers.IO) {
                    val currentIds = snapshotAlbums.map { it.id }.toHashSet()
                    val fetched = runCatching {
                        VipManager.music.artistAlbums(artistId, page = nextPage, pageSize = 50)
                    }.getOrDefault(emptyList())
                    val deduped = fetched.filter { currentIds.add(it.id) }.map { alb ->
                        if (alb.artist.isBlank() || alb.artist == "未知歌手" || alb.artist == "群星") {
                            alb.copy(artist = artistName.ifBlank { alb.artist })
                        } else alb
                    }
                    fetched to deduped
                }
                if (activeGen != albumLoadGenerationRef[0]) return@launch
                if (uniqueNew.isEmpty()) {
                    hasMoreAlbums = false
                } else {
                    val merged = albums + uniqueNew
                    albums = merged
                    albumPage = nextPage
                    val targetTotal = artist?.albumCount ?: 0
                    hasMoreAlbums = nextPage < MAX_ARTIST_ALBUM_PAGES && computeArtistHasMore(
                        fetchedCount = nextBatch.size,
                        totalLoadedCount = merged.size,
                        reportedTotalCount = targetTotal,
                        fullBatchThreshold = 25,
                        minBatchWhenTotalUnknown = 10
                    )
                }
            } finally {
                if (activeGen == albumLoadGenerationRef[0]) {
                    loadingMoreAlbums = false
                }
            }
        }
        albumPaginationJobRef[0] = job
        return job
    }

    LaunchedEffect(artistId) {
        val existing = artistPageSessionCache[artistId]
        if (existing == null || (existing.songs.isEmpty() && existing.albums.isEmpty())) {
            loadAllData()
        } else {
            loading = false
        }
    }

    // 滚动触底状态与异步分页协程完全解耦（严禁将 loadingMore* 耦合进触发 key 引发 LaunchedEffect 协程自取消）：
    // 单曲提前 16 首、专辑提前 8 项丝滑按需续拉，彻底消除卡死在首页 100 首 / 50 张专辑问题。
    val isNearSongsBottom by remember(selectedTab) {
        derivedStateOf {
            if (selectedTab != 0) return@derivedStateOf false
            val layoutInfo = listState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            if (totalItems <= 0) return@derivedStateOf false
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible >= (totalItems - 16).coerceAtLeast(0)
        }
    }
    LaunchedEffect(artistId, sortMethod, selectedTab, isNearSongsBottom, hasMoreSongs, loading, songsLoading, loadingMoreSongs, songs.size) {
        if (isNearSongsBottom && hasMoreSongs && !loading && !songsLoading && !loadingMoreSongs) {
            triggerLoadMoreSongs()
        }
    }

    // 页内搜索时按节流自动续拉剩余曲目，避免歌手 100 名之后的曲目无法被页内搜索命中
    LaunchedEffect(artistId, sortMethod, selectedTab, songSearchQuery) {
        if (selectedTab != 0 || songSearchQuery.isBlank()) return@LaunchedEffect
        delay(220L)
        while (selectedTab == 0 && songSearchQuery.isNotBlank() && hasMoreSongs && songPage < MAX_ARTIST_SONG_PAGES) {
            if (loading || songsLoading) {
                delay(120L)
                continue
            }
            val job = triggerLoadMoreSongs() ?: songPaginationJobRef[0]
            if (job != null) {
                job.join()
            } else {
                break
            }
            if (!hasMoreSongs) break
            delay(120L)
        }
    }

    val isNearAlbumsBottom by remember(selectedTab) {
        derivedStateOf {
            if (selectedTab != 1) return@derivedStateOf false
            val layoutInfo = listState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            if (totalItems <= 0) return@derivedStateOf false
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible >= (totalItems - 8).coerceAtLeast(0)
        }
    }
    LaunchedEffect(artistId, selectedTab, isNearAlbumsBottom, hasMoreAlbums, loading, loadingMoreAlbums, albums.size) {
        if (isNearAlbumsBottom && hasMoreAlbums && !loading && !loadingMoreAlbums) {
            triggerLoadMoreAlbums()
        }
    }

    val filteredSongs = remember(songs, songSearchQuery) {
        val q = songSearchQuery.trim()
        if (q.isBlank()) songs
        else songs.filter {
            it.title.contains(q, ignoreCase = true) ||
                it.album.contains(q, ignoreCase = true)
        }
    }

    val artistSourceKey = remember(artistId, sortMethod, songSearchQuery) {
        val q = songSearchQuery.trim()
        if (q.isBlank() && sortMethod == "hot") {
            "artist:$artistId"
        } else {
            "artist:$artistId:$sortMethod:$q"
        }
    }
    val playFromArtist: (Song, List<Song>) -> Unit = { song, list ->
        if (onSongClickWithSource != null) {
            onSongClickWithSource(song, list, artistSourceKey)
        } else {
            onSongClick(song, list)
        }
    }
    LaunchedEffect(artistSourceKey, filteredSongs) {
        if (filteredSongs.isNotEmpty()) {
            onSyncActiveQueue?.invoke(artistSourceKey, filteredSongs)
        }
    }

    val totalSongCountDisplay = maxOf(artist?.songCount ?: 0, songs.size)
    val totalAlbumCountDisplay = maxOf(artist?.albumCount ?: 0, albums.size)
    val effectiveAvatarUrl = remember(artist?.avatarUrl, songs, albums) {
        artist?.avatarUrl?.takeIf { it.isNotBlank() }
            ?: songs.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl
            ?: albums.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl.orEmpty()
    }

    val isArtistTopBarScrolled by remember { derivedStateOf { listState.canScrollBackward } }
    var artistSearchExpanded by remember(artistId) { mutableStateOf(false) }
    var minVisibleArtistSongs by remember(artistId, sortMethod, songSearchQuery) { mutableIntStateOf(0) }
    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current
    BackHandler(enabled = artistSearchExpanded && !isCoveredByGlobalOverlay) {
        songSearchQuery = ""
        artistSearchExpanded = false
    }
    val isDarkArtist = com.concept.music.ui.theme.LocalIsDarkTheme.current
    val artistAmbientAccentState = rememberDetailAmbientAccentColor(
        coverUrl = effectiveAvatarUrl,
        fallbackColor = ConceptPrimary
    )
    val playingArtistSongIndex = remember(filteredSongs, currentSong?.id, currentSong?.hash) {
        if (currentSong == null) -1
        else filteredSongs.indexOfFirst { s ->
            s.id == currentSong.id || (currentSong.hash.isNotBlank() && currentSong.hash.equals(s.hash, ignoreCase = true))
        }
    }
    val showLocateArtistSong = selectedTab == 0 && playingArtistSongIndex >= 0
    val showScrollToTop by remember(selectedTab, filteredSongs.size) {
        derivedStateOf {
            selectedTab == 0 && (
                listState.firstVisibleItemIndex > 2 ||
                    (listState.firstVisibleItemIndex == 2 && listState.firstVisibleItemScrollOffset > 100)
                )
        }
    }
    val artistBackdropState = rememberConceptBackdropState()

    val displayedArtistSongs by rememberProgressiveSongList(
        sourceSongs = filteredSongs,
        listState = listState,
        resetKey = "${artistId}_${sortMethod}_$songSearchQuery",
        initialBatchSize = 20,
        microBatchSize = 15,
        minVisibleCount = minVisibleArtistSongs
    )
    val chunkedAlbums = remember(albums) { albums.chunked(2) }
    Box(modifier = modifier.fillMaxSize()) {
        ConceptStageBackground(
            modifier = Modifier
                .fillMaxSize()
                .detailAmbientHeaderWash(
                    accentColorState = artistAmbientAccentState,
                    isDark = isDarkArtist,
                    maxHeightDp = 310.dp
                )
                .conceptBackdropSource(
                    state = artistBackdropState,
                    enabled = showScrollToTop || showLocateArtistSong
                )
        ) {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer(
                        isScrolled = isArtistTopBarScrolled
                    ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "返回"
                            )
                        }
                        Text(
                            text = artist?.name ?: "歌手主页",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        var artistRefreshSpin by remember { mutableIntStateOf(0) }
                        IconButton(onClick = {
                            artistRefreshSpin += 1
                            loadAllData()
                        }) {
                            ConceptFluidRefreshIcon(
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                isRefreshing = loading || songsLoading,
                                spinTrigger = artistRefreshSpin,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    }
                }
            ) { innerPadding ->
                val latestFilteredArtistSongs by rememberUpdatedState(filteredSongs)
                val curArtistPlayingId = currentSong?.id
                val curArtistPlayingHash = currentSong?.hash.orEmpty()
                val artistTabContentAnimMod = rememberCategorySwitchGraphicModifier(
                    selectedIndex = selectedTab
                )
                val artistSortAnimMod = rememberCategorySwitchGraphicModifier(
                    selectedIndex = if (sortMethod == "new") 1 else 0
                )
                val artistL2SwipeController = rememberCategoryL2SwipeController()
                val artistReducedMotion = LocalReducedMotionEnabled.current
                val singlePaneL2ItemMod = artistL2SwipeController
                    .l2ContentVisualModifier(artistReducedMotion)
                    .then(artistTabContentAnimMod)
                val artistTabItems = remember(totalSongCountDisplay, totalAlbumCountDisplay) {
                    listOf(
                        ConceptCategoryTabItem("0", "单曲", totalSongCountDisplay.toString(), ConceptPrimary),
                        ConceptCategoryTabItem("1", "专辑", totalAlbumCountDisplay.toString(), ConceptAmberAccent),
                        ConceptCategoryTabItem("2", "歌手百科", "", ConceptVioletAccent)
                    )
                }

                if (adaptiveInfo.useTwoPaneDetailLayout) {
                    // 平板横屏 / 大屏双栏布局：左栏固定歌手名片 + 右栏顶部栏目导航与内容列表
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
                                .width(310.dp)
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
                                        .size(148.dp)
                                        .shadow(14.dp, CircleShape)
                                        .clip(CircleShape)
                                        .background(Brush.linearGradient(listOf(ConceptPrimary, ConceptPrimaryDark)))
                                        .softCardClickable(
                                            shape = CircleShape,
                                            enabled = effectiveAvatarUrl.isNotBlank(),
                                            onClick = { showArtistAvatarPreview = true }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val avatarModel = com.concept.music.ui.components.rememberOptimizedAsyncImageModel(
                                        rawUrl = effectiveAvatarUrl,
                                        sizePx = 360,
                                        targetCdnSize = "400"
                                    )
                                    if (avatarModel != null) {
                                        AsyncImage(
                                            model = avatarModel,
                                            contentDescription = artist?.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Person,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(60.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(16.dp))

                                Text(
                                    text = artist?.name ?: "歌手",
                                    style = MaterialTheme.typography.headlineSmall.copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 22.sp
                                    ),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )

                                Spacer(modifier = Modifier.height(8.dp))

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        text = "单曲 $totalSongCountDisplay",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = ConceptPrimary,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp
                                        )
                                    )
                                    Text(
                                        text = "  ·  ",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        text = "专辑 $totalAlbumCountDisplay",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = ConceptAmberAccent,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp
                                        )
                                    )
                                }

                                Spacer(modifier = Modifier.height(14.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = ConceptPrimary,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                            .softCardClickable(
                                                shape = RoundedCornerShape(20.dp),
                                                enabled = filteredSongs.isNotEmpty()
                                            ) {
                                                if (filteredSongs.isNotEmpty()) {
                                                    playFromArtist(filteredSongs.first(), filteredSongs)
                                                }
                                            }
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center,
                                            modifier = Modifier.fillMaxSize()
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.PlayArrow,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "播放热门",
                                                color = Color.White,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                        }
                                    }

                                    if (onToggleFollow != null && artist != null) {
                                        Surface(
                                            shape = RoundedCornerShape(20.dp),
                                            color = if (isFollowed) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f) else ConceptCoralAccent,
                                            modifier = Modifier
                                                .height(40.dp)
                                                .softCardClickable(
                                                    shape = RoundedCornerShape(20.dp)
                                                ) { artist?.let { onToggleFollow(it) } }
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier.padding(horizontal = 16.dp)
                                            ) {
                                                Text(
                                                    text = if (isFollowed) "已关注" else "+ 关注",
                                                    color = if (isFollowed) MaterialTheme.colorScheme.onSurfaceVariant else Color.White,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }

                                if (!artist?.intro.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(16.dp))
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        text = artist!!.intro.replace("\n", " "),
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                            lineHeight = 19.sp
                                        ),
                                        maxLines = 6,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.softClickable { selectedTab = 2 }
                                    )
                                }
                            }
                        }

                        val twoPanePagerScope = rememberCoroutineScope()
                        val twoPanePagerState = rememberPagerState(
                            initialPage = selectedTab.coerceIn(0, 2),
                            pageCount = { 3 }
                        )
                        LaunchedEffect(selectedTab) {
                            val target = selectedTab.coerceIn(0, 2)
                            if (twoPanePagerState.currentPage != target && !twoPanePagerState.isScrollInProgress) {
                                if (artistReducedMotion) {
                                    twoPanePagerState.scrollToPage(target)
                                } else {
                                    twoPanePagerState.animateScrollToPage(
                                        page = target,
                                        animationSpec = ConceptMotion.categoryContentSpring()
                                    )
                                }
                            }
                        }
                        LaunchedEffect(twoPanePagerState) {
                            snapshotFlow { twoPanePagerState.settledPage }
                                .distinctUntilChanged()
                                .collect { settled ->
                                    if (settled != selectedTab) {
                                        selectedTab = settled
                                    }
                                }
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        ) {
                            ConceptSlidingCategoryTabs(
                                tabs = artistTabItems,
                                selectedKey = twoPanePagerState.targetPage.toString(),
                                onSelectTab = { keyStr ->
                                    val target = (keyStr.toIntOrNull() ?: 0).coerceIn(0, 2)
                                    selectedTab = target
                                    twoPanePagerScope.launch {
                                        if (artistReducedMotion) {
                                            twoPanePagerState.scrollToPage(target)
                                        } else {
                                            twoPanePagerState.animateScrollToPage(
                                                page = target,
                                                animationSpec = ConceptMotion.categoryContentSpring()
                                            )
                                        }
                                    }
                                },
                                itemSpacing = 28.dp,
                                fontSize = 15.sp,
                                indicatorWidth = 22.dp,
                                pagerProgressProvider = {
                                    (twoPanePagerState.currentPage + twoPanePagerState.currentPageOffsetFraction)
                                        .coerceIn(0f, 2f)
                                },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                            )
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                            )

                            HorizontalPager(
                                state = twoPanePagerState,
                                beyondBoundsPageCount = 1,
                                pageSpacing = 12.dp,
                                key = { it },
                                modifier = Modifier
                                    .weight(1f)
                                    .clipToBounds()
                            ) { pageIdx ->
                                val pageListState = if (pageIdx == 0) listState else rememberLazyListState()
                                LazyColumn(
                                    state = pageListState,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .conceptPagerPageMotion(
                                            pagerState = twoPanePagerState,
                                            page = pageIdx,
                                            style = ConceptPagerMotionStyle.BREEZE_DEPTH,
                                            reducedMotion = artistReducedMotion
                                        ),
                                    contentPadding = PaddingValues(bottom = 112.dp)
                                ) {
                                    if (loading && songs.isEmpty() && albums.isEmpty()) {
                                        item {
                                            LinearProgressIndicator(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                                color = ConceptPrimary
                                            )
                                        }
                                    }

                                    when (pageIdx) {
                                        0 -> {
                                            item(key = "artist_songs_toolbar", contentType = "artist_songs_toolbar") {
                                                ArtistSongsToolbarSection(
                                                    selectedTab = selectedTab,
                                                    songSearchQuery = songSearchQuery,
                                                    onSongSearchQueryChange = { songSearchQuery = it },
                                                    searchExpanded = artistSearchExpanded,
                                                    onSearchExpandedChange = { artistSearchExpanded = it },
                                                    filteredSongs = filteredSongs,
                                                    sortMethod = sortMethod,
                                                    onPlayAll = {
                                                        if (filteredSongs.isNotEmpty()) {
                                                            playFromArtist(filteredSongs.first(), filteredSongs)
                                                        }
                                                    },
                                                    onShufflePlay = if (filteredSongs.isNotEmpty()) {
                                                        {
                                                            if (onShufflePlay != null) {
                                                                onShufflePlay(filteredSongs, artistSourceKey)
                                                            } else {
                                                                playFromArtist(filteredSongs.random(), filteredSongs)
                                                            }
                                                        }
                                                    } else null,
                                                    onSelectSort = { reloadSongsBySort(it) }
                                                )
                                            }
                                            if (songsLoading) {
                                                item {
                                                    LinearProgressIndicator(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 16.dp, vertical = 4.dp),
                                                        color = ConceptPrimary
                                                    )
                                                }
                                            }
                                            itemsIndexed(
                                                items = displayedArtistSongs,
                                                key = { idx, s -> "${s.id}_${s.hash}_$idx" },
                                                contentType = { _, _ -> "song_row" }
                                            ) { index, song ->
                                                Box(modifier = artistSortAnimMod) {
                                                    SongItemRow(
                                                        song = song,
                                                        orderIndex = index + 1,
                                                        isPlaying = curArtistPlayingId != null && (curArtistPlayingId == song.id || (curArtistPlayingHash.isNotEmpty() && curArtistPlayingHash.equals(song.hash, ignoreCase = true))),
                                                        onClick = { playFromArtist(song, latestFilteredArtistSongs) },
                                                        onMoreClick = { onSongMoreClick(song) }
                                                    )
                                                }
                                            }
                                            if (loadingMoreSongs || (!loading && !songsLoading && !hasMoreSongs && filteredSongs.isNotEmpty())) {
                                                item(key = "artist_songs_footer_2pane", contentType = "artist_list_footer") {
                                                    ArtistPaginationFooter(
                                                        loadingMore = loadingMoreSongs,
                                                        loadingLabel = if (songSearchQuery.isNotBlank()) "正在搜索更多曲目（已加载 ${songs.size} 首）..." else "正在加载更多单曲...",
                                                        finishedLabel = if (songSearchQuery.isNotBlank()) "已筛选全部 ${songs.size} 首单曲，命中 ${filteredSongs.size} 首" else "已显示全部 ${filteredSongs.size} 首单曲"
                                                    )
                                                }
                                            }
                                        }
                                        1 -> {
                                            itemsIndexed(
                                                items = chunkedAlbums,
                                                key = { idx, pair -> "art_alb_pair_${pair.first().id}_$idx" },
                                                contentType = { _, _ -> "album_pair_row" }
                                            ) { _, pair ->
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 8.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                ) {
                                                    pair.forEach { albumItem ->
                                                        Box(modifier = Modifier.weight(1f)) {
                                                            ArtistAlbumRow(
                                                                album = albumItem,
                                                                onClick = { onAlbumClick(albumItem.id) }
                                                            )
                                                        }
                                                    }
                                                    if (pair.size == 1) {
                                                        Spacer(modifier = Modifier.weight(1f))
                                                    }
                                                }
                                            }
                                            if (loadingMoreAlbums || (!loading && !hasMoreAlbums && albums.isNotEmpty())) {
                                                item(key = "artist_albums_footer_2pane", contentType = "artist_list_footer") {
                                                    ArtistPaginationFooter(
                                                        loadingMore = loadingMoreAlbums,
                                                        loadingLabel = "正在加载更多专辑...",
                                                        finishedLabel = "已显示全部 ${albums.size} 张专辑"
                                                    )
                                                }
                                            }
                                        }
                                        2 -> {
                                            item {
                                                ArtistEncyclopediaSection(
                                                    selectedTab = selectedTab,
                                                    artist = artist,
                                                    songs = songs
                                                )
                                            }
                                        }
                                    }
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
                                    if (adaptiveInfo.singleColumnMaxWidth != Dp.Unspecified) {
                                        Modifier.widthIn(max = adaptiveInfo.singleColumnMaxWidth)
                                    } else Modifier
                                )
                                .fillMaxSize()
                                .categoryL2SwipeHost(
                                    controller = artistL2SwipeController,
                                    currentIndex = selectedTab,
                                    itemCount = 3,
                                    onSelectIndex = { selectedTab = it }
                                ),
                            contentPadding = PaddingValues(bottom = 112.dp)
                        ) {
                            // 1. 开放式无框歌手头部（点击头像弹出高清头像预览与保存）
                            item(key = "artist_header", contentType = "artist_header") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(88.dp)
                                                .shadow(8.dp, CircleShape)
                                                .clip(CircleShape)
                                                .background(Brush.linearGradient(listOf(ConceptPrimary, ConceptPrimaryDark)))
                                                .softCardClickable(
                                                    shape = CircleShape,
                                                    enabled = effectiveAvatarUrl.isNotBlank(),
                                                    onClick = { showArtistAvatarPreview = true }
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (effectiveAvatarUrl.isNotBlank()) {
                                                val phoneAvatarModel = rememberOptimizedAsyncImageModel(
                                                    rawUrl = effectiveAvatarUrl,
                                                    sizePx = 280,
                                                    targetCdnSize = "240"
                                                )
                                                AsyncImage(
                                                    model = phoneAvatarModel,
                                                    contentDescription = artist?.name,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Rounded.Person,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(44.dp)
                                                )
                                            }
                                        }

                                        Spacer(modifier = Modifier.width(18.dp))

                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = artist?.name ?: "歌手",
                                                    style = MaterialTheme.typography.headlineSmall.copy(
                                                        fontWeight = FontWeight.ExtraBold,
                                                        fontSize = 22.sp
                                                    ),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                if (onToggleFollow != null && artist != null) {
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Surface(
                                                        shape = CircleShape,
                                                        color = if (isFollowed) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f) else ConceptCoralAccent,
                                                        modifier = Modifier
                                                            .softCardClickable { artist?.let { onToggleFollow(it) } }
                                                    ) {
                                                        Text(
                                                            text = if (isFollowed) "已关注" else "+ 关注",
                                                            color = if (isFollowed) MaterialTheme.colorScheme.onSurfaceVariant else Color.White,
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = "单曲 $totalSongCountDisplay",
                                                    style = MaterialTheme.typography.bodySmall.copy(
                                                        color = ConceptPrimary,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 12.5.sp
                                                    )
                                                )
                                                Text(
                                                    text = "  ·  ",
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                                    fontSize = 12.sp
                                                )
                                                Text(
                                                    text = "专辑 $totalAlbumCountDisplay",
                                                    style = MaterialTheme.typography.bodySmall.copy(
                                                        color = ConceptAmberAccent,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 12.5.sp
                                                    )
                                                )
                                            }
                                            if (!artist?.intro.isNullOrBlank()) {
                                                Spacer(modifier = Modifier.height(6.dp))
                                                Text(
                                                    text = artist!!.intro.replace("\n", " "),
                                                    style = MaterialTheme.typography.bodySmall.copy(
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                                                        lineHeight = 17.sp
                                                    ),
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.softClickable { selectedTab = 2 }
                                                )
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(18.dp))

                                    ConceptSlidingCategoryTabs(
                                        tabs = artistTabItems,
                                        selectedKey = selectedTab.toString(),
                                        onSelectTab = { keyStr -> selectedTab = keyStr.toIntOrNull() ?: 0 },
                                        itemSpacing = 28.dp,
                                        fontSize = 15.sp,
                                        indicatorWidth = 22.dp,
                                        swipePreviewOffsetProvider = { artistL2SwipeController.swipePreviewDelta() }
                                    )
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                                        modifier = artistL2SwipeController.markL1BoundaryBottom()
                                    )
                                }
                            }

                            if (loading && songs.isEmpty() && albums.isEmpty()) {
                                item {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 8.dp),
                                        color = ConceptPrimary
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

                            when (selectedTab) {
                                0 -> {
                                    item(key = "artist_songs_toolbar", contentType = "artist_songs_toolbar") {
                                        Box(modifier = singlePaneL2ItemMod) {
                                            ArtistSongsToolbarSection(
                                                selectedTab = selectedTab,
                                                songSearchQuery = songSearchQuery,
                                                onSongSearchQueryChange = { songSearchQuery = it },
                                                searchExpanded = artistSearchExpanded,
                                                onSearchExpandedChange = { artistSearchExpanded = it },
                                                filteredSongs = filteredSongs,
                                                sortMethod = sortMethod,
                                                onPlayAll = {
                                                    if (filteredSongs.isNotEmpty()) {
                                                        playFromArtist(filteredSongs.first(), filteredSongs)
                                                    }
                                                },
                                                onShufflePlay = if (filteredSongs.isNotEmpty()) {
                                                    {
                                                        if (onShufflePlay != null) {
                                                            onShufflePlay(filteredSongs, artistSourceKey)
                                                        } else {
                                                            playFromArtist(filteredSongs.random(), filteredSongs)
                                                        }
                                                    }
                                                } else null,
                                                onSelectSort = { reloadSongsBySort(it) }
                                            )
                                        }
                                    }

                                    if (songsLoading) {
                                        item {
                                            LinearProgressIndicator(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                                                color = ConceptPrimary
                                            )
                                        }
                                    }

                                    if (!loading && !songsLoading && !loadingMoreSongs && filteredSongs.isEmpty()) {
                                        item {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .then(singlePaneL2ItemMod)
                                                    .padding(vertical = 48.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = if (songSearchQuery.isNotBlank()) "未找到匹配「$songSearchQuery」的单曲" else "暂无该歌手的单曲列表",
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    } else {
                                        itemsIndexed(
                                            items = displayedArtistSongs,
                                            key = { idx, s -> "${s.id}_${s.hash}_$idx" },
                                            contentType = { _, _ -> "song_row" }
                                        ) { index, song ->
                                            Box(modifier = singlePaneL2ItemMod.then(artistSortAnimMod)) {
                                                SongItemRow(
                                                    song = song,
                                                    orderIndex = index + 1,
                                                    isPlaying = curArtistPlayingId != null && (curArtistPlayingId == song.id || (curArtistPlayingHash.isNotEmpty() && curArtistPlayingHash.equals(song.hash, ignoreCase = true))),
                                                    onClick = { playFromArtist(song, latestFilteredArtistSongs) },
                                                    onMoreClick = { onSongMoreClick(song) }
                                                )
                                            }
                                        }
                                        if (loadingMoreSongs || (!loading && !songsLoading && !hasMoreSongs && filteredSongs.isNotEmpty())) {
                                            item(key = "artist_songs_footer_single", contentType = "artist_list_footer") {
                                                Box(modifier = singlePaneL2ItemMod) {
                                                    ArtistPaginationFooter(
                                                        loadingMore = loadingMoreSongs,
                                                        loadingLabel = if (songSearchQuery.isNotBlank()) "正在搜索更多曲目（已加载 ${songs.size} 首）..." else "正在加载更多单曲...",
                                                        finishedLabel = if (songSearchQuery.isNotBlank()) "已筛选全部 ${songs.size} 首单曲，命中 ${filteredSongs.size} 首" else "已显示全部 ${filteredSongs.size} 首单曲"
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                1 -> {
                                    if (!loading && albums.isEmpty()) {
                                        item {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .then(singlePaneL2ItemMod)
                                                    .padding(vertical = 48.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = "暂无该歌手的专辑信息",
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    } else if (adaptiveInfo.useTwoColumnSongOrCardGrid) {
                                        itemsIndexed(
                                            items = chunkedAlbums,
                                            key = { idx, pair -> "art_alb_pair_${pair.first().id}_$idx" },
                                            contentType = { _, _ -> "album_pair_row" }
                                        ) { _, pair ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .then(singlePaneL2ItemMod)
                                                    .padding(horizontal = 8.dp),
                                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                pair.forEach { albumItem ->
                                                    Box(modifier = Modifier.weight(1f)) {
                                                        ArtistAlbumRow(
                                                            album = albumItem,
                                                            onClick = { onAlbumClick(albumItem.id) }
                                                        )
                                                    }
                                                }
                                                if (pair.size == 1) {
                                                    Spacer(modifier = Modifier.weight(1f))
                                                }
                                            }
                                        }
                                        if (loadingMoreAlbums || (!loading && !hasMoreAlbums && albums.isNotEmpty())) {
                                            item(key = "artist_albums_footer_grid", contentType = "artist_list_footer") {
                                                Box(modifier = singlePaneL2ItemMod) {
                                                    ArtistPaginationFooter(
                                                        loadingMore = loadingMoreAlbums,
                                                        loadingLabel = "正在加载更多专辑...",
                                                        finishedLabel = "已显示全部 ${albums.size} 张专辑"
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        itemsIndexed(
                                            items = albums,
                                            key = { idx, alb -> "art_alb_${alb.id}_$idx" },
                                            contentType = { _, _ -> "album_row" }
                                        ) { _, albumItem ->
                                            Box(modifier = singlePaneL2ItemMod) {
                                                ArtistAlbumRow(
                                                    album = albumItem,
                                                    onClick = { onAlbumClick(albumItem.id) }
                                                )
                                            }
                                        }
                                        if (loadingMoreAlbums || (!loading && !hasMoreAlbums && albums.isNotEmpty())) {
                                            item(key = "artist_albums_footer_single", contentType = "artist_list_footer") {
                                                Box(modifier = singlePaneL2ItemMod) {
                                                    ArtistPaginationFooter(
                                                        loadingMore = loadingMoreAlbums,
                                                        loadingLabel = "正在加载更多专辑...",
                                                        finishedLabel = "已显示全部 ${albums.size} 张专辑"
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                2 -> {
                                    item {
                                        Box(modifier = singlePaneL2ItemMod) {
                                            ArtistEncyclopediaSection(
                                                selectedTab = selectedTab,
                                                artist = artist,
                                                songs = songs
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
                backdropState = artistBackdropState,
                onClick = {
                    coroutineScope.launch {
                        listState.smoothFastScrollToItem(0)
                    }
                }
            )
            FloatingLocateCurrentSongButton(
                visible = showLocateArtistSong,
                accentColor = ConceptPrimary,
                backdropState = artistBackdropState,
                onClick = {
                    if (playingArtistSongIndex >= 0) {
                        coroutineScope.launch {
                            if (playingArtistSongIndex >= displayedArtistSongs.size) {
                                minVisibleArtistSongs = maxOf(minVisibleArtistSongs, playingArtistSongIndex + 24)
                                withFrameNanos { }
                            }
                            val headerOffset = if (adaptiveInfo.useTwoPaneDetailLayout) 1 else 2
                            val targetIdx = (headerOffset + playingArtistSongIndex - 2).coerceAtLeast(0)
                            listState.smoothFastScrollToItem(targetIdx)
                        }
                    }
                }
            )
        }

        if (showArtistAvatarPreview && effectiveAvatarUrl.isNotBlank()) {
                HdArtworkPreviewDialog(
                    artworkUrl = effectiveAvatarUrl,
                    title = artist?.name ?: "歌手",
                    subtitle = "单曲 $totalSongCountDisplay · 专辑 $totalAlbumCountDisplay",
                    category = ArtworkDownloadCategory.ARTIST_AVATAR,
                    iconOnlySaveButton = false,
                    accentColor = ConceptPrimary,
                    onDismiss = { showArtistAvatarPreview = false }
                )
            }
        }
}

@Composable
private fun ArtistPaginationFooter(
    loadingMore: Boolean,
    loadingLabel: String,
    finishedLabel: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 18.dp, horizontal = 16.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (loadingMore) {
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                color = ConceptPrimary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = loadingLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Text(
                text = finishedLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
            )
        }
    }
}
