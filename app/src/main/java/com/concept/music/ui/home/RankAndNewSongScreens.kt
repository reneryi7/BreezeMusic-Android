package com.concept.music.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.concept.music.data.model.RankItem
import com.concept.music.data.model.Song
import com.concept.music.ui.components.ConceptAnchoredPopup
import com.concept.music.ui.components.DetailCircularPlayButton
import com.concept.music.ui.components.DetailShuffleIconButton
import com.concept.music.ui.components.FloatingLocateCurrentSongButton
import com.concept.music.ui.components.FloatingScrollToTopButton
import com.concept.music.ui.components.conceptSoftPopupShadow
import com.concept.music.ui.components.detailAmbientHeaderWash
import com.concept.music.ui.components.rememberDetailAmbientAccentColor
import com.concept.music.ui.components.rememberProgressiveSongList
import com.concept.music.ui.components.resolveContrastInkOnAccent
import com.concept.music.ui.components.smoothFastScrollToItem
import com.concept.music.ui.components.SongItemRow
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptAmberAccent
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptPrimaryDark
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptPagerMotionStyle
import com.concept.music.ui.theme.conceptPagerPageMotion
import com.concept.music.ui.theme.rememberCategorySwitchGraphicModifier
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.conceptBackdropSource
import com.concept.music.ui.theme.rememberConceptBackdropState
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun rankCategoryAccentColor(category: String): Color {
    return when (category) {
        "官方热榜" -> ConceptCoralAccent
        "曲风流派" -> ConceptVioletAccent
        "特色热榜", "特色曲风" -> ConceptAmberAccent
        "全球权威" -> ConceptCyanAccent
        "地区语种" -> com.concept.music.ui.theme.ConceptMintAccent
        else -> ConceptPrimary
    }
}

internal fun rankAccentColor(rank: RankItem): Color {
    return when {
        rank.rankName.contains("飙升") || rank.rankId == 6666 -> ConceptCoralAccent
        rank.rankName.contains("TOP") || rank.rankId == 8888 -> ConceptAmberAccent
        rank.rankName.contains("在听热度") || rank.rankId == 119413 -> ConceptCoralAccent
        rank.rankName.contains("星曜") || rank.rankId == 90379 -> ConceptVioletAccent
        rank.category.isNotBlank() -> rankCategoryAccentColor(rank.category)
        else -> ConceptPrimary
    }
}

private data class RankQueryState(
    val rankId: Int,
    val volume: com.concept.music.data.model.RankVolumeItem? = null
)

/**
 * 巅峰排行榜独立全屏页面（开放式大视野头部 + 底部指示条快选栏，消除卡片堆叠）
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun RankDetailScreen(
    viewModel: HomeViewModel,
    initialRankId: Int,
    onBack: () -> Unit,
    onSongClick: (Song, List<Song>) -> Unit,
    onSongClickWithSource: ((Song, List<Song>, String) -> Unit)? = null,
    onSyncActiveQueue: ((sourceKey: String, songs: List<Song>) -> Unit)? = null,
    onShufflePlay: ((List<Song>, String) -> Unit)? = null,
    currentSong: Song? = null,
    onSongMoreClick: (Song) -> Unit = {},
    onSubSheetOpenChanged: (Boolean) -> Unit = {}
) {
    val ranks by viewModel.ranks.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()
    // 单一原子查询态，避免切榜首帧带着上一张榜的 selectedVolume 触发错误请求
    var rankQuery by remember(initialRankId) { mutableStateOf(RankQueryState(rankId = initialRankId)) }
    val selectedRankId = rankQuery.rankId
    val selectedVolume = rankQuery.volume
    val latestRankQuery by rememberUpdatedState(rankQuery)
    var volumeGroups by remember { mutableStateOf<List<com.concept.music.data.model.RankVolumeYearGroup>>(emptyList()) }
    var volumesLoading by remember { mutableStateOf(false) }
    var showVolumePickerSheet by remember { mutableStateOf(false) }
    var isVolumeSheetDismissing by remember { mutableStateOf(false) }
    var showIntroPopup by remember { mutableStateOf(false) }
    var rankSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var rankTrends by remember { mutableStateOf<Map<String, com.concept.music.data.model.RankSongTrend>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var showRankGridSheet by remember { mutableStateOf(false) }
    var isRankSubSheetDismissing by remember { mutableStateOf(false) }
    var minVisibleRankSongs by remember(rankQuery) { mutableIntStateOf(0) }

    val refreshJobRef = remember { arrayOfNulls<Job>(1) }
    val volumesJobRef = remember { arrayOfNulls<Job>(1) }
    val rankRequestGenRef = remember { intArrayOf(0) }

    val selectRankById: (Int) -> Unit = { nextRankId ->
        if (nextRankId != latestRankQuery.rankId) {
            rankQuery = RankQueryState(rankId = nextRankId, volume = null)
        }
    }

    LaunchedEffect(selectedRankId) {
        refreshJobRef[0]?.cancel()
        refreshJobRef[0] = null
        volumesJobRef[0]?.cancel()
        volumesJobRef[0] = null
        volumeGroups = emptyList()
        volumesLoading = false
        showIntroPopup = false
    }
    LaunchedEffect(showRankGridSheet) {
        if (showRankGridSheet) isRankSubSheetDismissing = false
    }
    LaunchedEffect(showVolumePickerSheet) {
        if (showVolumePickerSheet) isVolumeSheetDismissing = false
    }
    val rankSheetActive = (showRankGridSheet && !isRankSubSheetDismissing) || (showVolumePickerSheet && !isVolumeSheetDismissing)
    LaunchedEffect(rankSheetActive) {
        onSubSheetOpenChanged(rankSheetActive)
    }
    DisposableEffect(Unit) {
        onDispose {
            refreshJobRef[0]?.cancel()
            refreshJobRef[0] = null
            volumesJobRef[0]?.cancel()
            volumesJobRef[0] = null
            onSubSheetOpenChanged(false)
        }
    }

    val currentRank = remember(ranks, selectedRankId) {
        ranks.firstOrNull { it.rankId == selectedRankId }
            ?: ranks.firstOrNull()
            ?: RankItem(selectedRankId, "官方热门榜", "", "每日更新")
    }

    val accentColor = remember(currentRank) { rankAccentColor(currentRank) }

    val openVolumePicker: () -> Unit = {
        showVolumePickerSheet = true
        if (volumeGroups.isEmpty() && !volumesLoading) {
            volumesJobRef[0]?.cancel()
            val targetRankId = currentRank.rankId
            val targetApiRankType = currentRank.apiRankType
            volumesLoading = true
            volumesJobRef[0] = coroutineScope.launch {
                try {
                    val fetched = viewModel.getRankVolumes(targetRankId, targetApiRankType)
                    if (latestRankQuery.rankId == targetRankId) {
                        volumeGroups = fetched
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } finally {
                    if (latestRankQuery.rankId == targetRankId) {
                        volumesLoading = false
                    }
                }
            }
        }
    }

    LaunchedEffect(rankQuery) {
        refreshJobRef[0]?.cancel()
        refreshJobRef[0] = null
        val reqGen = ++rankRequestGenRef[0]
        val queryRankId = rankQuery.rankId
        val activeVolId = rankQuery.volume?.volId
        if (activeVolId == null) {
            val cached = viewModel.getCachedRankSongs(queryRankId)
            rankTrends = viewModel.getCachedRankTrends(queryRankId, 0)
            if (cached.isNotEmpty()) {
                rankSongs = cached
                loading = false
                // 避开页面进入转场动画前 280ms 窗口，保证路由切换满帧丝滑
                kotlinx.coroutines.delay(280L)
            } else {
                // 切榜未命中缓存时立即清空旧榜单曲目，彻底杜绝串榜残留上一张榜的歌曲
                rankSongs = emptyList()
                loading = true
            }
        } else {
            rankSongs = emptyList()
            loading = true
            rankTrends = emptyMap()
        }
        val fullBatch = viewModel.getRankSongsAll(
            rankId = queryRankId,
            maxSongs = 500,
            volId = activeVolId,
            apiRankType = currentRank.apiRankType,
            onProgress = { partial ->
                if (partial.isNotEmpty()) {
                    coroutineScope.launch(Dispatchers.Main.immediate) {
                        if (reqGen == rankRequestGenRef[0] &&
                            latestRankQuery.rankId == queryRankId &&
                            latestRankQuery.volume?.volId == activeVolId
                        ) {
                            rankSongs = partial
                            rankTrends = viewModel.getCachedRankTrends(queryRankId, activeVolId ?: 0)
                            loading = false
                        }
                    }
                }
            }
        )
        if (reqGen != rankRequestGenRef[0] ||
            latestRankQuery.rankId != queryRankId ||
            latestRankQuery.volume?.volId != activeVolId
        ) {
            return@LaunchedEffect
        }
        if (fullBatch.isNotEmpty()) {
            rankSongs = fullBatch
            rankTrends = viewModel.getCachedRankTrends(queryRankId, activeVolId ?: 0)
        } else if (activeVolId != null || viewModel.getCachedRankSongs(queryRankId).isEmpty()) {
            rankSongs = emptyList()
        }
        loading = false
    }

    val rankSourceKey = remember(selectedRankId, selectedVolume?.volId) {
        val vol = selectedVolume?.volId
        if (vol != null && vol > 0) "rank:$selectedRankId:vol:$vol" else "rank:$selectedRankId"
    }
    val playFromRank: (Song, List<Song>) -> Unit = { song, list ->
        if (onSongClickWithSource != null) {
            onSongClickWithSource(song, list, rankSourceKey)
        } else {
            onSongClick(song, list)
        }
    }
    LaunchedEffect(rankSourceKey, rankSongs) {
        if (rankSongs.isNotEmpty()) {
            onSyncActiveQueue?.invoke(rankSourceKey, rankSongs)
        }
    }

    // 解除旧版 ranks.take(10) 硬截断：展示当前所属官方分类下的全部榜单，便于直达 61 个可播榜
    val quickSwitchRanks = remember(ranks, currentRank) {
        val activeCategory = currentRank.category.ifBlank { "官方热榜" }
        val sameCategory = ranks.filter { it.category.ifBlank { "官方热榜" } == activeCategory }.toMutableList()
        if (sameCategory.isEmpty()) {
            ranks.toMutableList()
        } else {
            if (sameCategory.none { it.rankId == currentRank.rankId }) {
                sameCategory.add(0, currentRank)
            }
            sameCategory
        }
    }

    val rankListState = rememberLazyListState()
    val isRankTopBarScrolled by remember { derivedStateOf { rankListState.canScrollBackward } }
    val showCollapsedRankTitle by remember {
        derivedStateOf {
            rankListState.firstVisibleItemIndex > 0 || rankListState.firstVisibleItemScrollOffset > 200
        }
    }
    val showRankScrollTop by remember(rankSongs.size) {
        derivedStateOf {
            rankListState.firstVisibleItemIndex > 2 ||
                (rankListState.firstVisibleItemIndex == 2 && rankListState.firstVisibleItemScrollOffset > 100)
        }
    }
    val playingRankSongIndex = remember(rankSongs, currentSong?.id, currentSong?.hash) {
        if (currentSong == null) -1
        else rankSongs.indexOfFirst {
            it.id == currentSong.id || (currentSong.hash.isNotBlank() && currentSong.hash.equals(it.hash, ignoreCase = true))
        }
    }
    val rankAdaptive = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
    val isDarkRank = com.concept.music.ui.theme.LocalIsDarkTheme.current
    val rankIntroPopupWidth = minOf(304.dp, (rankAdaptive.widthDp.dp - 64.dp).coerceAtLeast(220.dp))
    val rankSideIntroPopupWidth = minOf(272.dp, (rankAdaptive.widthDp.dp - 64.dp).coerceAtLeast(220.dp))
    val displayedRankSongs by rememberProgressiveSongList(
        sourceSongs = rankSongs,
        listState = rankListState,
        resetKey = "${selectedRankId}_${selectedVolume?.volId ?: 0}",
        initialBatchSize = 15,
        microBatchSize = 10,
        minVisibleCount = minVisibleRankSongs
    )
    val rankCoverForAmbient = remember(currentRank.coverUrl, rankSongs) {
        currentRank.coverUrl.ifBlank { rankSongs.firstOrNull()?.coverUrl.orEmpty() }
    }
    val rankAmbientAccentState = rememberDetailAmbientAccentColor(
        coverUrl = rankCoverForAmbient,
        fallbackColor = accentColor
    )
    val rankBackdropState = rememberConceptBackdropState()

    val triggerRankShuffle: () -> Unit = {
        if (rankSongs.isNotEmpty()) {
            if (onShufflePlay != null) {
                onShufflePlay(rankSongs, rankSourceKey)
            } else {
                playFromRank(rankSongs.random(), rankSongs)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    ConceptStageBackground(
        modifier = Modifier
            .fillMaxSize()
            .detailAmbientHeaderWash(
                accentColorState = rankAmbientAccentState,
                isDark = isDarkRank,
                maxHeightDp = 320.dp
            )
            .conceptBackdropSource(
                state = rankBackdropState,
                enabled = showRankScrollTop || playingRankSongIndex >= 0
            )
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer(
                    isScrolled = isRankTopBarScrolled
                ) {
                TopAppBar(
                    title = {
                        Text(
                            text = if (showCollapsedRankTitle && !rankAdaptive.useTwoPaneDetailLayout) {
                                currentRank.rankName
                            } else {
                                "巅峰榜单"
                            },
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 18.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        if (showCollapsedRankTitle && !rankAdaptive.useTwoPaneDetailLayout && rankSongs.isNotEmpty()) {
                            val miniPlayInk = resolveContrastInkOnAccent(accentColor)
                            Surface(
                                shape = CircleShape,
                                color = accentColor,
                                modifier = Modifier
                                    .padding(end = 4.dp)
                                    .softCardClickable(shape = CircleShape) {
                                        playFromRank(rankSongs.first(), rankSongs)
                                    }
                            ) {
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
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Text("播放", color = miniPlayInk, fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                        }
                        var rankRefreshSpin by remember { mutableIntStateOf(0) }
                        IconButton(
                            onClick = {
                                rankRefreshSpin += 1
                                refreshJobRef[0]?.cancel()
                                val reqGen = ++rankRequestGenRef[0]
                                val querySnapshot = latestRankQuery
                                val targetApiRankType = currentRank.apiRankType
                                refreshJobRef[0] = coroutineScope.launch {
                                    loading = true
                                    try {
                                        val volId = querySnapshot.volume?.volId
                                        val refreshed = viewModel.getRankSongsAll(
                                            rankId = querySnapshot.rankId,
                                            maxSongs = 500,
                                            volId = volId,
                                            apiRankType = targetApiRankType,
                                            forceRefresh = true
                                        )
                                        if (reqGen == rankRequestGenRef[0] && latestRankQuery == querySnapshot) {
                                            rankSongs = refreshed
                                            rankTrends = viewModel.getCachedRankTrends(querySnapshot.rankId, volId ?: 0)
                                        }
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } finally {
                                        if (reqGen == rankRequestGenRef[0] && latestRankQuery == querySnapshot) {
                                            loading = false
                                        }
                                    }
                                }
                            },
                            enabled = !loading
                        ) {
                            ConceptFluidRefreshIcon(
                                tint = accentColor,
                                isRefreshing = loading,
                                spinTrigger = rankRefreshSpin,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        TextButton(
                            onClick = { showRankGridSheet = true },
                            modifier = Modifier.padding(end = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GridView,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "全部榜单",
                                color = accentColor,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
                }
            }
        ) { innerPadding ->
            val currentQuickIndex = remember(quickSwitchRanks, currentRank) {
                quickSwitchRanks.indexOfFirst { it.rankId == currentRank.rankId }.coerceAtLeast(0)
            }
            val latestRankSongs by rememberUpdatedState(rankSongs)
            val curRankPlayingId = currentSong?.id
            val curRankPlayingHash = currentSong?.hash.orEmpty()
            val rankReducedMotion = LocalReducedMotionEnabled.current
            val rankSwitchAnimMod = rememberCategorySwitchGraphicModifier(
                selectedIndex = currentQuickIndex
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter
            ) {
            if (rankAdaptive.useTwoPaneDetailLayout) {
                // 平板横屏双栏布局：左栏固定榜单封面信息与快捷切榜看板 + 右栏独立滚动曲目双列网格
                Row(
                    modifier = Modifier
                        .fillMaxSize()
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
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(148.dp)
                                    .conceptSoftPopupShadow(
                                        cornerRadius = 22.dp,
                                        isDark = isDarkRank,
                                        ambientAlphaMultiplier = 1.05f
                                    )
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(22.dp))
                                        .background(Brush.linearGradient(listOf(accentColor, ConceptPrimaryDark))),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val cover = currentRank.coverUrl.ifBlank { rankSongs.firstOrNull()?.coverUrl.orEmpty() }
                                    val coverModel = com.concept.music.ui.components.rememberOptimizedAsyncImageModel(
                                        rawUrl = cover,
                                        sizePx = 300,
                                        targetCdnSize = "240"
                                    )
                                    if (coverModel != null) {
                                        AsyncImage(
                                            model = coverModel,
                                            contentDescription = currentRank.rankName,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Leaderboard,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(48.dp)
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = "${currentRank.category.ifBlank { "官方热榜" }} · ${currentRank.updateFrequency.ifBlank { "每日更新" }}",
                                color = accentColor,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = currentRank.rankName,
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontWeight = FontWeight.Black,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontSize = 22.sp
                                    ),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (currentRank.isCityRank) {
                                    Surface(
                                        shape = CircleShape,
                                        color = accentColor.copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            text = "本地",
                                            color = accentColor,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            if (currentRank.intro.isNotBlank()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .softClickable { showIntroPopup = !showIntroPopup }
                                            .padding(horizontal = 6.dp, vertical = 3.dp)
                                    ) {
                                        Text(
                                            text = currentRank.intro.replace("\n", " "),
                                            fontSize = 11.5.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Icon(
                                            imageVector = Icons.Rounded.Info,
                                            contentDescription = "查看榜单介绍",
                                            tint = accentColor.copy(alpha = 0.85f),
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                    RankIntroAnchoredPopup(
                                        expanded = showIntroPopup,
                                        rank = currentRank,
                                        accentColor = accentColor,
                                        anchorOffsetY = 30.dp,
                                        popupWidth = rankSideIntroPopupWidth,
                                        onDismiss = { showIntroPopup = false }
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                DetailCircularPlayButton(
                                    accentColor = accentColor,
                                    enabled = rankSongs.isNotEmpty(),
                                    size = 46.dp,
                                    onClick = {
                                        if (rankSongs.isNotEmpty()) {
                                            playFromRank(rankSongs.first(), rankSongs)
                                        }
                                    }
                                )
                                DetailShuffleIconButton(
                                    enabled = rankSongs.isNotEmpty(),
                                    size = 38.dp,
                                    onClick = triggerRankShuffle
                                )
                                if (currentRank.isVol) {
                                    Surface(
                                        shape = CircleShape,
                                        color = accentColor.copy(alpha = 0.14f),
                                        modifier = Modifier
                                            .height(38.dp)
                                            .softCardClickable(shape = CircleShape, onClick = openVolumePicker)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 12.dp)
                                        ) {
                                            Text(
                                                text = selectedVolume?.volName
                                                    ?: (currentRank.publishDate.takeIf { it.isNotBlank() } ?: "往期"),
                                                color = accentColor,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.width(2.dp))
                                            Icon(
                                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                                contentDescription = "切换往期",
                                                tint = accentColor,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            if (quickSwitchRanks.size > 1) {
                                Spacer(modifier = Modifier.height(16.dp))
                                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = "快捷切换榜单",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.align(Alignment.Start)
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                quickSwitchRanks.forEach { item ->
                                    val selected = item.rankId == currentRank.rankId
                                    val itemAccent = rankAccentColor(item)
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (selected) itemAccent.copy(alpha = 0.16f) else Color.Transparent,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 2.dp)
                                            .softCardClickable { selectRankById(item.rankId) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(if (selected) itemAccent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f))
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text = item.rankName,
                                                fontSize = 13.sp,
                                                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                                                color = if (selected) itemAccent else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clipToBounds()
                    ) {
                    LazyColumn(
                        state = rankListState,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(rankSwitchAnimMod),
                        contentPadding = PaddingValues(bottom = 112.dp)
                    ) {
                        if (loading) {
                            item {
                                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = accentColor)
                                }
                            }
                        } else if (rankSongs.isEmpty()) {
                            item {
                                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                                    Text("暂无榜单歌曲", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        } else {
                            val rankPairs = displayedRankSongs.mapIndexed { idx, s -> idx to s }.chunked(2)
                            itemsIndexed(
                                items = rankPairs,
                                key = { pIdx, pair -> "rank_tp_pair_${pair.first().second.id}_$pIdx" },
                                contentType = { _, _ -> "song_pair_row" }
                            ) { _, pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    pair.forEach { (index, song) ->
                                        val trend = rankTrends[song.hash.lowercase()] ?: rankTrends[song.id]
                                        Box(modifier = Modifier.weight(1f)) {
                                            SongItemRow(
                                                song = song,
                                                orderIndex = index + 1,
                                                isPlaying = curRankPlayingId != null && (curRankPlayingId == song.id || (curRankPlayingHash.isNotEmpty() && curRankPlayingHash.equals(song.hash, ignoreCase = true))),
                                                onClick = { playFromRank(song, latestRankSongs) },
                                                onMoreClick = { onSongMoreClick(song) }
                                            )
                                            if (trend != null && (trend.isNew || trend.delta != 0)) {
                                                val (trendText, trendColor) = when {
                                                    trend.isNew -> "NEW" to ConceptAmberAccent
                                                    trend.delta > 0 -> "↑${trend.delta}" to ConceptCoralAccent
                                                    else -> "↓${-trend.delta}" to MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                                                }
                                                Text(
                                                    text = trendText,
                                                    color = trendColor,
                                                    fontSize = 8.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    modifier = Modifier
                                                        .align(Alignment.BottomStart)
                                                        .padding(start = 18.dp, bottom = 5.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    }
                }
            } else {
            val rankPagerState = rememberPagerState(
                initialPage = currentQuickIndex.coerceIn(0, (quickSwitchRanks.size - 1).coerceAtLeast(0)),
                pageCount = { quickSwitchRanks.size.coerceAtLeast(1) }
            )
            LaunchedEffect(currentQuickIndex, quickSwitchRanks.size) {
                val target = currentQuickIndex.coerceIn(0, (quickSwitchRanks.size - 1).coerceAtLeast(0))
                if (rankPagerState.currentPage != target && !rankPagerState.isScrollInProgress) {
                    if (rankReducedMotion) {
                        rankPagerState.scrollToPage(target)
                    } else {
                        rankPagerState.animateScrollToPage(
                            page = target,
                            animationSpec = ConceptMotion.categoryContentSpring()
                        )
                    }
                }
            }
            LaunchedEffect(rankPagerState, quickSwitchRanks) {
                snapshotFlow { rankPagerState.settledPage }
                    .distinctUntilChanged()
                    .collect { settled ->
                        quickSwitchRanks.getOrNull(settled)?.let { settledRank ->
                            if (settledRank.rankId != selectedRankId) {
                                selectRankById(settledRank.rankId)
                            }
                        }
                    }
            }
            Column(
                modifier = Modifier
                    .widthIn(max = 960.dp)
                    .fillMaxSize()
            ) {
                // L1 固定横向榜单快选条（1:1 跟随 HorizontalPager 进度 + 居中滚屏）
                if (quickSwitchRanks.size > 1) {
                    val quickRankTabs = remember(quickSwitchRanks) {
                        quickSwitchRanks.map { item ->
                            ConceptCategoryTabItem(
                                key = item.rankId.toString(),
                                label = item.rankName,
                                accentColor = rankAccentColor(item)
                            )
                        }
                    }
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ConceptSlidingCategoryTabs(
                            tabs = quickRankTabs,
                            selectedKey = quickSwitchRanks.getOrElse(rankPagerState.targetPage) { currentRank }.rankId.toString(),
                            onSelectTab = { key ->
                                val id = key.toIntOrNull() ?: return@ConceptSlidingCategoryTabs
                                val targetIdx = quickSwitchRanks.indexOfFirst { it.rankId == id }
                                selectRankById(id)
                                if (targetIdx >= 0) {
                                    coroutineScope.launch {
                                        if (rankReducedMotion) {
                                            rankPagerState.scrollToPage(targetIdx)
                                        } else {
                                            rankPagerState.animateScrollToPage(
                                                page = targetIdx,
                                                animationSpec = ConceptMotion.categoryContentSpring()
                                            )
                                        }
                                    }
                                }
                            },
                            itemSpacing = 20.dp,
                            fontSize = 13.5.sp,
                            indicatorWidth = 20.dp,
                            fillWidth = true,
                            scrollable = true,
                            pagerProgressProvider = {
                                (rankPagerState.currentPage + rankPagerState.currentPageOffsetFraction)
                                    .coerceIn(0f, (quickSwitchRanks.size - 1).coerceAtLeast(0).toFloat())
                            },
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                        )
                    }
                }

                // L2 第一梯队 HorizontalPager（1:1 实时跟手 + BREEZE_DEPTH 零 FBO 微景深呼吸，仅预取邻页缓存零多余请求）
                HorizontalPager(
                    state = rankPagerState,
                    beyondBoundsPageCount = 0,
                    pageSpacing = 12.dp,
                    key = { idx -> quickSwitchRanks.getOrNull(idx)?.rankId ?: idx },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                ) { pageIdx ->
                    val pageRank = quickSwitchRanks.getOrNull(pageIdx) ?: currentRank
                    val isSelectedRankPage = pageRank.rankId == currentRank.rankId
                    val pageAccent = rankAccentColor(pageRank)
                    val pageSongs = if (isSelectedRankPage) {
                        displayedRankSongs
                    } else {
                        remember(pageRank.rankId) { viewModel.getCachedRankSongs(pageRank.rankId) }
                    }
                    val pageFullSongs = if (isSelectedRankPage) latestRankSongs else pageSongs
                    val pageListState = if (isSelectedRankPage) rankListState else rememberLazyListState()

                    LazyColumn(
                        state = pageListState,
                        modifier = Modifier
                            .fillMaxSize()
                            .conceptPagerPageMotion(
                                pagerState = rankPagerState,
                                page = pageIdx,
                                style = ConceptPagerMotionStyle.BREEZE_DEPTH,
                                reducedMotion = rankReducedMotion
                            ),
                        contentPadding = PaddingValues(bottom = 112.dp)
                    ) {
                        // 1. 大气宽幅榜单版头：左 112dp 大封面 + 中间高气势标题/定宽弹窗简介 + 右侧垂直居中 48dp 圆形播放键 + 底部全宽舒展操作行
                        item(key = "rank_grand_header_${pageRank.rankId}", contentType = "rank_header") {
                            val activeRank = pageRank
                            val activeAccent = pageAccent
                            Box(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 18.dp)
                                        .padding(top = 18.dp, bottom = 6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(112.dp)
                                                .conceptSoftPopupShadow(
                                                    cornerRadius = 22.dp,
                                                    isDark = isDarkRank,
                                                    ambientAlphaMultiplier = 1.05f
                                                )
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clip(RoundedCornerShape(22.dp))
                                                    .background(Brush.linearGradient(listOf(activeAccent, ConceptPrimaryDark))),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                val cover = activeRank.coverUrl.ifBlank { pageFullSongs.firstOrNull()?.coverUrl.orEmpty() }
                                                val coverModel = com.concept.music.ui.components.rememberOptimizedAsyncImageModel(
                                                    rawUrl = cover,
                                                    sizePx = 280,
                                                    targetCdnSize = "240"
                                                )
                                                if (coverModel != null) {
                                                    AsyncImage(
                                                        model = coverModel,
                                                        contentDescription = activeRank.rankName,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                } else {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Leaderboard,
                                                        contentDescription = null,
                                                        tint = Color.White,
                                                        modifier = Modifier.size(44.dp)
                                                    )
                                                }
                                            }
                                        }

                                        Spacer(modifier = Modifier.width(16.dp))

                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 10.dp),
                                            verticalArrangement = Arrangement.Center
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(6.dp)
                                                        .clip(CircleShape)
                                                        .background(activeAccent)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = "${activeRank.category.ifBlank { "官方热榜" }} · ${activeRank.updateFrequency.ifBlank { "每日更新" }}",
                                                    color = activeAccent,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = activeRank.rankName,
                                                    style = MaterialTheme.typography.headlineSmall.copy(
                                                        fontWeight = FontWeight.Black,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontSize = 24.sp,
                                                        lineHeight = 28.sp
                                                    ),
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (activeRank.isCityRank) {
                                                    Surface(
                                                        shape = CircleShape,
                                                        color = activeAccent.copy(alpha = 0.14f)
                                                    ) {
                                                        Text(
                                                            text = "本地",
                                                            color = activeAccent,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            if (activeRank.intro.isNotBlank()) {
                                                Spacer(modifier = Modifier.height(6.dp))
                                                Box(contentAlignment = Alignment.TopStart) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .softClickable { showIntroPopup = !showIntroPopup }
                                                            .padding(vertical = 2.dp)
                                                    ) {
                                                        Text(
                                                            text = activeRank.intro.replace("\n", " "),
                                                            fontSize = 12.sp,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.weight(1f, fill = false)
                                                        )
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Icon(
                                                            imageVector = Icons.Rounded.Info,
                                                            contentDescription = "查看榜单简介",
                                                            tint = activeAccent.copy(alpha = 0.85f),
                                                            modifier = Modifier.size(14.dp)
                                                        )
                                                    }
                                                    // 挂载于简介行相对容器内，彻底消除硬编码 124.dp 压字问题
                                                    RankIntroAnchoredPopup(
                                                        expanded = showIntroPopup && activeRank.intro.isNotBlank(),
                                                        rank = activeRank,
                                                        accentColor = activeAccent,
                                                        anchorOffsetY = 28.dp,
                                                        popupWidth = rankIntroPopupWidth,
                                                        onDismiss = { showIntroPopup = false }
                                                    )
                                                }
                                            }
                                        }

                                        // 右侧垂直居中的 48dp 大气实心圆形播放键（与左侧封面及标题块完美视觉平衡）
                                        DetailCircularPlayButton(
                                            accentColor = activeAccent,
                                            enabled = rankSongs.isNotEmpty(),
                                            size = 48.dp,
                                            onClick = {
                                                if (rankSongs.isNotEmpty()) {
                                                    playFromRank(rankSongs.first(), rankSongs)
                                                }
                                            }
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(14.dp))

                                    // 底部全宽舒展操作行：左「纯图标随机 + 往期榜单」，右「曲目总数」
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            DetailShuffleIconButton(
                                                enabled = rankSongs.isNotEmpty(),
                                                size = 38.dp,
                                                onClick = triggerRankShuffle
                                            )
                                            if (activeRank.isVol) {
                                                Surface(
                                                    shape = CircleShape,
                                                    color = activeAccent.copy(alpha = 0.13f),
                                                    modifier = Modifier
                                                        .height(38.dp)
                                                        .softCardClickable(shape = CircleShape, onClick = openVolumePicker)
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier.padding(horizontal = 13.dp)
                                                    ) {
                                                        Text(
                                                            text = selectedVolume?.let { "${it.year} · ${it.volName}" }
                                                                ?: (activeRank.publishDate.takeIf { it.isNotBlank() }?.let { "最新 · $it" } ?: "往期榜单"),
                                                            color = activeAccent,
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Spacer(modifier = Modifier.width(2.dp))
                                                        Icon(
                                                            imageVector = Icons.Rounded.KeyboardArrowDown,
                                                            contentDescription = "切换往期",
                                                            tint = activeAccent,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        Spacer(modifier = Modifier.weight(1f))

                                        val displayCount = if (pageFullSongs.isNotEmpty()) pageFullSongs.size else activeRank.totalSongs
                                        if (displayCount > 0) {
                                            Text(
                                                text = "共 $displayCount 首",
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontFeatureSettings = "tnum"
                                                ),
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(12.dp))
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                                    )
                                }
                            }
                        }

                if (isSelectedRankPage && loading && pageSongs.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = pageAccent)
                        }
                    }
                } else if (pageSongs.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(if (isSelectedRankPage) "暂无榜单歌曲" else "正在准备榜单曲目...", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else if (rankAdaptive.useTwoColumnSongOrCardGrid) {
                    val rankPairs = pageSongs.mapIndexed { idx, s -> idx to s }.chunked(2)
                    itemsIndexed(
                        items = rankPairs,
                        key = { pIdx, pair -> "rank_pair_${pageRank.rankId}_${pair.first().second.id}_$pIdx" },
                        contentType = { _, _ -> "song_pair_row" }
                    ) { _, pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            pair.forEach { (index, song) ->
                                val trend = if (isSelectedRankPage) (rankTrends[song.hash.lowercase()] ?: rankTrends[song.id]) else null
                                Box(modifier = Modifier.weight(1f)) {
                                    SongItemRow(
                                        song = song,
                                        orderIndex = index + 1,
                                        isPlaying = curRankPlayingId != null && (curRankPlayingId == song.id || (curRankPlayingHash.isNotEmpty() && curRankPlayingHash.equals(song.hash, ignoreCase = true))),
                                        onClick = { playFromRank(song, pageFullSongs) },
                                        onMoreClick = { onSongMoreClick(song) }
                                    )
                                    if (trend != null && (trend.isNew || trend.delta != 0)) {
                                        val (trendText, trendColor) = when {
                                            trend.isNew -> "NEW" to ConceptAmberAccent
                                            trend.delta > 0 -> "↑${trend.delta}" to ConceptCoralAccent
                                            else -> "↓${-trend.delta}" to MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                                        }
                                        Text(
                                            text = trendText,
                                            color = trendColor,
                                            fontSize = 8.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .padding(start = 18.dp, bottom = 5.dp)
                                        )
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                } else {
                    itemsIndexed(
                        items = pageSongs,
                        key = { idx, s -> "rank_${pageRank.rankId}_${s.id}_$idx" },
                        contentType = { _, _ -> "song_row" }
                    ) { index, song ->
                        val trend = if (isSelectedRankPage) (rankTrends[song.hash.lowercase()] ?: rankTrends[song.id]) else null
                        Box(modifier = Modifier.fillMaxWidth()) {
                            SongItemRow(
                                song = song,
                                orderIndex = index + 1,
                                isPlaying = curRankPlayingId != null && (curRankPlayingId == song.id || (curRankPlayingHash.isNotEmpty() && curRankPlayingHash.equals(song.hash, ignoreCase = true))),
                                onClick = { playFromRank(song, pageFullSongs) },
                                onMoreClick = { onSongMoreClick(song) }
                            )
                            if (trend != null && (trend.isNew || trend.delta != 0)) {
                                val (trendText, trendColor) = when {
                                    trend.isNew -> "NEW" to ConceptAmberAccent
                                    trend.delta > 0 -> "↑${trend.delta}" to ConceptCoralAccent
                                    else -> "↓${-trend.delta}" to MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                                }
                                Text(
                                    text = trendText,
                                    color = trendColor,
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(start = 18.dp, bottom = 5.dp)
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

    Column(
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .navigationBarsPadding()
            .padding(end = 18.dp, bottom = 104.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        FloatingScrollToTopButton(
            visible = showRankScrollTop,
            accentColor = accentColor,
            backdropState = rankBackdropState,
            onClick = {
                coroutineScope.launch {
                    rankListState.smoothFastScrollToItem(0)
                }
            }
        )

        val headerCount = if (rankAdaptive.useTwoPaneDetailLayout) 0 else 1
        val isTwoColumnGrid = rankAdaptive.useTwoPaneDetailLayout || rankAdaptive.useTwoColumnSongOrCardGrid
        FloatingLocateCurrentSongButton(
            visible = playingRankSongIndex >= 0,
            accentColor = accentColor,
            backdropState = rankBackdropState,
            onClick = {
                if (playingRankSongIndex >= 0) {
                    coroutineScope.launch {
                        if (playingRankSongIndex >= displayedRankSongs.size) {
                            minVisibleRankSongs = maxOf(minVisibleRankSongs, playingRankSongIndex + 24)
                            withFrameNanos { }
                        }
                        val targetRowIndex = if (isTwoColumnGrid) {
                            playingRankSongIndex / 2
                        } else {
                            playingRankSongIndex
                        }
                        val maxLazyIndex = (rankListState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                        val targetLazyIndex = (headerCount + targetRowIndex - 1)
                            .coerceAtLeast(0)
                            .let { idx -> if (maxLazyIndex > 0) idx.coerceAtMost(maxLazyIndex) else idx }
                        rankListState.smoothFastScrollToItem(targetLazyIndex)
                    }
                }
            }
        )
    }
    }

    if (showRankGridSheet) {
        RankGridPickerSheet(
            ranks = ranks,
            selectedRankId = currentRank.rankId,
            onSelectRank = { chosenId ->
                selectRankById(chosenId)
            },
            onDismissStart = { isRankSubSheetDismissing = true },
            onDismiss = { showRankGridSheet = false }
        )
    }

    if (showVolumePickerSheet) {
        RankVolumePickerSheet(
            rankName = currentRank.rankName,
            accentColor = accentColor,
            groups = volumeGroups,
            loading = volumesLoading,
            selectedVolId = selectedVolume?.volId,
            onSelectVolume = { chosen ->
                rankQuery = rankQuery.copy(volume = chosen)
            },
            onDismissStart = { isVolumeSheetDismissing = true },
            onDismiss = { showVolumePickerSheet = false }
        )
    }
}

@Composable
private fun RankIntroAnchoredPopup(
    expanded: Boolean,
    rank: RankItem,
    accentColor: Color,
    anchorOffsetY: androidx.compose.ui.unit.Dp,
    popupWidth: androidx.compose.ui.unit.Dp,
    onDismiss: () -> Unit
) {
    ConceptAnchoredPopup(
        expanded = expanded,
        onDismissRequest = onDismiss,
        width = popupWidth,
        alignment = Alignment.TopCenter,
        anchorOffsetY = anchorOffsetY,
        transformOrigin = TransformOrigin(0.5f, 0.04f),
        cornerRadius = 20.dp
    ) { requestAnimatedDismiss ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = rank.rankName,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 14.5.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = { requestAnimatedDismiss(null) },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭简介",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            val metaLine = buildList {
                add(rank.category.ifBlank { "官方热榜" })
                add(rank.updateFrequency.ifBlank { "每日更新" })
                if (rank.publishDate.isNotBlank()) add(rank.publishDate)
            }.joinToString(" · ")
            Text(
                text = metaLine,
                color = accentColor,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
            )
            Spacer(modifier = Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = rank.intro.trim(),
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                        fontSize = 13.sp,
                        lineHeight = 21.sp
                    )
                )
            }
        }
    }
}

@Composable
private fun RankVolumePickerSheet(
    rankName: String,
    accentColor: Color,
    groups: List<com.concept.music.data.model.RankVolumeYearGroup>,
    loading: Boolean,
    selectedVolId: Int?,
    onSelectVolume: (com.concept.music.data.model.RankVolumeItem?) -> Unit,
    onDismissStart: () -> Unit = {},
    onDismiss: () -> Unit
) {
    var selectedYear by remember(groups) { mutableStateOf(groups.firstOrNull()?.year.orEmpty()) }
    var hasPendingVolumeSelection by remember { mutableStateOf(false) }
    var pendingVolumeChoice by remember { mutableStateOf<com.concept.music.data.model.RankVolumeItem?>(null) }
    ConceptAnimatedOverlaySheet(
        onDismiss = {
            if (hasPendingVolumeSelection) {
                val chosen = pendingVolumeChoice
                hasPendingVolumeSelection = false
                pendingVolumeChoice = null
                onSelectVolume(chosen)
            }
            onDismiss()
        },
        onDismissStart = onDismissStart,
        isLandscape = false,
        scrimAlpha = 0.50f,
        zIndex = 88f
    ) {
        val selectVolumeAndDismiss: (com.concept.music.data.model.RankVolumeItem?) -> Unit = { chosen ->
            if (!hasPendingVolumeSelection) {
                hasPendingVolumeSelection = true
                pendingVolumeChoice = chosen
                requestDismiss()
            }
        }
        Surface(
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = conceptSheetContainerColor(),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .navigationBarsPadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "往期榜单 · $rankName",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (selectedVolId == null) "当前查看：最新一期" else "已选历史期数，可随时切回最新",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (selectedVolId != null) {
                        TextButton(onClick = { selectVolumeAndDismiss(null) }) {
                            Text("最新期", color = accentColor, fontWeight = FontWeight.Bold)
                        }
                    }
                    IconButton(onClick = requestDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭")
                    }
                }
                when {
                    loading -> {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(200.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = accentColor, strokeWidth = 2.5.dp)
                        }
                    }
                    groups.isEmpty() -> {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(160.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("暂无可用往期记录", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    else -> {
                        val yearTabs = remember(groups, accentColor) {
                            groups.map { g -> ConceptCategoryTabItem(key = g.year, label = "${g.year}年", accentColor = accentColor) }
                        }
                        if (yearTabs.size > 1) {
                            ConceptSlidingCategoryTabs(
                                tabs = yearTabs,
                                selectedKey = selectedYear.ifBlank { groups.first().year },
                                onSelectTab = { selectedYear = it },
                                itemSpacing = 18.dp,
                                fontSize = 13.5.sp,
                                indicatorWidth = 18.dp,
                                scrollable = true
                            )
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                                modifier = Modifier.padding(bottom = 10.dp)
                            )
                        }
                        val activeVolumes = remember(groups, selectedYear) {
                            groups.firstOrNull { it.year == selectedYear }?.volumes ?: groups.first().volumes
                        }
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().height(320.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 12.dp)
                        ) {
                            itemsIndexed(activeVolumes.chunked(2), key = { i, r -> "vol_r_${selectedYear}_${i}_${r.first().volId}" }) { _, pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    pair.forEach { vol ->
                                        val active = vol.volId == selectedVolId
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = if (active) accentColor.copy(alpha = 0.18f) else conceptElevatedSurfaceColor(),
                                            modifier = Modifier
                                                .weight(1f)
                                                .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                                    selectVolumeAndDismiss(vol)
                                                }
                                        ) {
                                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                                Text(
                                                    text = vol.volName,
                                                    fontSize = 13.sp,
                                                    fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold,
                                                    color = if (active) accentColor else MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (vol.dateText.isNotBlank()) {
                                                    Text(
                                                        text = vol.dateText,
                                                        fontSize = 11.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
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
 * 全量榜单分类宫格快选抽屉
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun RankGridPickerSheet(
    ranks: List<RankItem>,
    selectedRankId: Int?,
    onSelectRank: (Int) -> Unit,
    onDismissStart: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val reducedMotion = LocalReducedMotionEnabled.current
    var selectedCategory by remember { mutableStateOf("全部") }
    var sheetSearchQuery by remember { mutableStateOf("") }
    var pendingSelectedRankId by remember { mutableStateOf<Int?>(null) }
    val categories = remember(ranks) {
        val officialOrder = listOf("官方热榜", "曲风流派", "特色热榜", "全球权威", "地区语种")
        val present = ranks.map { it.category.ifBlank { "特色热榜" } }.distinct()
        val ordered = officialOrder.filter { it in present } + present.filter { it !in officialOrder }
        listOf("全部") + ordered
    }
    val rankAdaptive = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
    val useCenteredRankPanel = rankAdaptive.isLargeScreenDevice && rankAdaptive.isLandscapeWindow
    val panelCornerRadius = if (useCenteredRankPanel) 26.dp else 28.dp
    val rankSheetShape = if (useCenteredRankPanel) {
        RoundedCornerShape(panelCornerRadius)
    } else {
        RoundedCornerShape(topStart = panelCornerRadius, topEnd = panelCornerRadius)
    }

    ConceptAnimatedOverlaySheet(
        onDismiss = {
            val chosen = pendingSelectedRankId
            pendingSelectedRankId = null
            if (chosen != null) {
                onSelectRank(chosen)
            }
            onDismiss()
        },
        onDismissStart = onDismissStart,
        isLandscape = useCenteredRankPanel,
        zIndex = 80f
    ) {
        val dismissSheet = requestDismiss
        Box(
            modifier = (if (useCenteredRankPanel) {
                Modifier
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .wrapContentHeight()
            } else {
                Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxWidth()
                    .wrapContentHeight()
            }).conceptSoftPopupShadow(
                cornerRadius = panelCornerRadius,
                isDark = isDark
            )
        ) {
        Surface(
            shape = rankSheetShape,
            color = conceptSheetContainerColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight()
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .navigationBarsPadding()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .sheetVerticalDragGesture()
                    .padding(top = 6.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier
                        .width(40.dp)
                        .height(4.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
                ) {}
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .sheetVerticalDragGesture(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "全部榜单 · ${ranks.size}",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                )
                IconButton(onClick = dismissSheet) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭")
                }
            }

            OutlinedTextField(
                value = sheetSearchQuery,
                onValueChange = { sheetSearchQuery = it },
                singleLine = true,
                placeholder = { Text("搜索榜单名称...", fontSize = 12.5.sp) },
                leadingIcon = {
                    Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                },
                trailingIcon = {
                    if (sheetSearchQuery.isNotBlank()) {
                        IconButton(onClick = { sheetSearchQuery = "" }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "清空", modifier = Modifier.size(14.dp))
                        }
                    }
                },
                shape = CircleShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ConceptPrimary,
                    unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = conceptElevatedSurfaceColor(),
                    unfocusedContainerColor = conceptElevatedSurfaceColor()
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 6.dp)
            )

            val sheetTabItems = remember(categories) {
                categories.map { cat ->
                    ConceptCategoryTabItem(key = cat, label = cat, accentColor = rankCategoryAccentColor(cat))
                }
            }
            val sheetPagerScope = rememberCoroutineScope()
            val sheetPagerState = rememberPagerState(
                initialPage = categories.indexOf(selectedCategory).coerceAtLeast(0),
                pageCount = { categories.size.coerceAtLeast(1) }
            )
            LaunchedEffect(selectedCategory, categories) {
                val target = categories.indexOf(selectedCategory).coerceAtLeast(0)
                if (sheetPagerState.currentPage != target && !sheetPagerState.isScrollInProgress) {
                    if (reducedMotion) {
                        sheetPagerState.scrollToPage(target)
                    } else {
                        sheetPagerState.animateScrollToPage(
                            page = target,
                            animationSpec = ConceptMotion.categoryContentSpring()
                        )
                    }
                }
            }
            LaunchedEffect(sheetPagerState, categories) {
                snapshotFlow { sheetPagerState.settledPage }
                    .distinctUntilChanged()
                    .collect { settled ->
                        categories.getOrNull(settled)?.let { cat ->
                            if (cat != selectedCategory) selectedCategory = cat
                        }
                    }
            }

            ConceptSlidingCategoryTabs(
                tabs = sheetTabItems,
                selectedKey = categories.getOrElse(sheetPagerState.targetPage) { selectedCategory },
                onSelectTab = { cat ->
                    selectedCategory = cat
                    val targetIdx = categories.indexOf(cat)
                    if (targetIdx >= 0) {
                        sheetPagerScope.launch {
                            if (reducedMotion) {
                                sheetPagerState.scrollToPage(targetIdx)
                            } else {
                                sheetPagerState.animateScrollToPage(
                                    page = targetIdx,
                                    animationSpec = ConceptMotion.categoryContentSpring()
                                )
                            }
                        }
                    }
                },
                itemSpacing = 18.dp,
                fontSize = 13.5.sp,
                indicatorWidth = 18.dp,
                scrollable = true,
                pagerProgressProvider = {
                    (sheetPagerState.currentPage + sheetPagerState.currentPageOffsetFraction)
                        .coerceIn(0f, (categories.size - 1).coerceAtLeast(0).toFloat())
                }
            )

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                modifier = Modifier.padding(bottom = 12.dp)
            )

            // 固定 460.dp L2 内容视口 + HorizontalPager 1:1 实时跟手切分类
            HorizontalPager(
                state = sheetPagerState,
                beyondBoundsPageCount = 1,
                pageSpacing = 10.dp,
                key = { idx -> categories.getOrElse(idx) { "全部" } },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(460.dp)
                    .clipToBounds()
            ) { pageIdx ->
                val activeCat = categories.getOrElse(pageIdx) { "全部" }
                val catRanks = remember(ranks, activeCat, sheetSearchQuery) {
                    val q = sheetSearchQuery.trim()
                    val byCat = if (activeCat == "全部" || q.isNotBlank()) ranks
                    else ranks.filter { (it.category.ifBlank { "特色热榜" }) == activeCat }
                    val filtered = if (q.isBlank()) byCat
                    else byCat.filter { it.rankName.contains(q, ignoreCase = true) || it.category.contains(q, ignoreCase = true) }
                    filtered.distinctBy { it.rankId }
                }
                val rows = remember(catRanks) { catRanks.chunked(2) }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .conceptPagerPageMotion(
                            pagerState = sheetPagerState,
                            page = pageIdx,
                            style = ConceptPagerMotionStyle.BREEZE_DEPTH,
                            reducedMotion = reducedMotion
                        ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 16.dp)
                ) {
                    itemsIndexed(
                        items = rows,
                        key = { rowIdx, pair -> "rank_row_${rowIdx}_${pair.joinToString("_") { it.rankId.toString() }}" },
                        contentType = { _, _ -> "rank_sheet_pair_row" }
                    ) { _, pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEach { item ->
                                val isSelected = item.rankId == selectedRankId
                                val itemAccent = rankAccentColor(item)
                                val selectedScaleState = animateFloatAsState(
                                    targetValue = if (isSelected && !reducedMotion) 1.02f else 1f,
                                    animationSpec = if (reducedMotion) {
                                        tween(durationMillis = 80)
                                    } else {
                                        ConceptMotion.categoryContentSpring(
                                            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                                        )
                                    },
                                    label = "rankItemSelectScale_${item.rankId}"
                                )
                                val baseCardBg = conceptElevatedSurfaceColor()
                                val selectedBrush = remember(itemAccent, isDark) {
                                    Brush.linearGradient(
                                        colors = listOf(
                                            itemAccent.copy(alpha = if (isDark) 0.28f else 0.18f),
                                            itemAccent.copy(alpha = if (isDark) 0.12f else 0.06f)
                                        )
                                    )
                                }
                                val coverFallbackBrush = remember(itemAccent) {
                                    Brush.linearGradient(listOf(itemAccent, ConceptPrimaryDark))
                                }
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = baseCardBg,
                                    shadowElevation = 0.dp,
                                    modifier = Modifier
                                        .weight(1f)
                                        .graphicsLayer {
                                            val s = selectedScaleState.value
                                            scaleX = s
                                            scaleY = s
                                        }
                                        .softCardClickable(shape = RoundedCornerShape(18.dp)) {
                                            if (pendingSelectedRankId == null) {
                                                pendingSelectedRankId = item.rankId
                                                dismissSheet()
                                            }
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .then(
                                                if (isSelected) Modifier.background(selectedBrush)
                                                else Modifier
                                            )
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(coverFallbackBrush),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            val itemCoverModel = com.concept.music.ui.components.rememberOptimizedAsyncImageModel(
                                                rawUrl = item.coverUrl,
                                                sizePx = 144,
                                                targetCdnSize = "150"
                                            )
                                            if (itemCoverModel != null) {
                                                AsyncImage(
                                                    model = itemCoverModel,
                                                    contentDescription = item.rankName,
                                                    contentScale = ContentScale.Crop,
                                                    filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Rounded.Leaderboard,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = item.rankName,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Bold,
                                                    color = if (isSelected) itemAccent else MaterialTheme.colorScheme.onSurface
                                                ),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = if (isSelected) "当前播放榜单" else item.updateFrequency.ifBlank { item.category },
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    color = if (isSelected) itemAccent.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                                ),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (isSelected) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Surface(
                                                shape = CircleShape,
                                                color = itemAccent.copy(alpha = if (isDark) 0.24f else 0.16f),
                                                modifier = Modifier.size(24.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.GraphicEq,
                                                        contentDescription = "当前选中",
                                                        tint = itemAccent,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (pair.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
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
