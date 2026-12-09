package com.concept.music.ui.home

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import com.concept.music.data.model.DiscoverCurationTab
import com.concept.music.data.model.FmChannel
import com.concept.music.data.model.Song
import com.concept.music.data.model.ThemePlaylistItem
import com.concept.music.ui.viewmodel.PersonalFmDislikeUndoToken
import com.concept.music.ui.components.FloatingScrollToTopButton
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.rememberProgressiveSongList
import com.concept.music.ui.components.smoothFastScrollToItem
import com.concept.music.ui.components.SongItemRow
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptPrimaryDark
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.categoryL2SwipeHost
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.conceptCategoryContentTransition
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.rememberCategoryL2SwipeController
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.launch
import java.time.ZoneId

internal val DISCOVER_CHINA_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

internal data class NewSongPeriodTab(
    val key: String,
    val label: String,
    val badge: String
)

// 对齐 MakcRe/KuGouMusicApi module/top_song.js: 21608华语 / 21609欧美 / 21610日韩 / 21611粤语（移除“全部”Tag，保留四大精准语种分类）
internal val NEW_SONG_PERIOD_TABS = listOf(
    NewSongPeriodTab("CHINESE", "华语", "华语"),
    NewSongPeriodTab("WESTERN", "欧美", "欧美"),
    NewSongPeriodTab("JPKR", "日韩", "日韩"),
    NewSongPeriodTab("CANTON", "粤语", "粤语")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onSongClick: (Song, List<Song>) -> Unit,
    onSongClickWithSource: ((Song, List<Song>, String) -> Unit)? = null,
    onPlayPersonalFm: (Song, List<Song>) -> Unit = onSongClick,
    onSyncActiveQueue: ((sourceKey: String, songs: List<Song>) -> Unit)? = null,
    onSearchClick: () -> Unit = {},
    onRecognizeClick: () -> Unit = {},
    onOpenDailyRecommend: () -> Unit = {},
    onOpenNewSongExpress: () -> Unit = {},
    onOpenRank: (Int) -> Unit = {},
    onOpenRadio: (String) -> Unit = {},
    onOpenPlaylist: (String) -> Unit = {},
    onSearchKeyword: (String) -> Unit = {},
    currentSong: Song? = null,
    isPlaying: Boolean = false,
    onTogglePlayPause: () -> Unit = {},
    onSongMoreClick: (Song) -> Unit = {},
    isOverlayOpen: Boolean = false,
    onSubSheetOpenChanged: (Boolean) -> Unit = {},
    personalFmAutoAppendEnabled: Boolean = true,
    onSetPersonalFmAutoAppendEnabled: (Boolean) -> Unit = {},
    onOpenRecommendationPreference: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val dailySongs by viewModel.dailyRecommendSongs.collectAsState()
    val personalFmSongs by viewModel.personalFmSongs.collectAsState()
    val personalFmReasons by viewModel.personalFmReasons.collectAsState()
    val personalFmIndex by viewModel.personalFmIndex.collectAsState()
    val personalFmRefreshing by viewModel.personalFmRefreshing.collectAsState()
    val fmSongPoolId by viewModel.fmSongPoolId.collectAsState()
    val selectedNewSongPeriod by viewModel.selectedNewSongPeriod.collectAsState()
    val currentNewSongs by viewModel.currentNewSongs.collectAsState()
    val newSongsLoading by viewModel.newSongsLoading.collectAsState()
    val fmChannels by viewModel.fmChannels.collectAsState()
    val ranks by viewModel.ranks.collectAsState()
    val loading by viewModel.loading.collectAsState()

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val isDark = LocalIsDarkTheme.current

    val curationState = rememberDiscoverCurationState(viewModel = viewModel)

    val pullRefreshState = rememberPullToRefreshState()
    LaunchedEffect(pullRefreshState.isRefreshing) {
        if (pullRefreshState.isRefreshing) {
            curationState.triggerExternalRefreshIfLoaded()
            viewModel.refresh(
                isBackgroundRevalidate = false,
                onFinished = { pullRefreshState.endRefresh() }
            )
        }
    }
    LaunchedEffect(loading) {
        if (!loading && pullRefreshState.isRefreshing) {
            pullRefreshState.endRefresh()
        }
    }

    // 私人随心听 FM 漫游候选列表抽屉
    var showPersonalFmSheet by remember { mutableStateOf(false) }

    // 单个场景电台快捷漫游抽屉（与「电台专区」独立区分）
    var quickFmStation by remember { mutableStateOf<FmChannel?>(null) }
    var quickFmSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var quickFmLoading by remember { mutableStateOf(false) }
    var quickFmLoadingMore by remember { mutableStateOf(false) }

    val playFromSource: (Song, List<Song>, String) -> Unit = { song, list, sourceKey ->
        if (onSongClickWithSource != null) {
            onSongClickWithSource(song, list, sourceKey)
        } else {
            onSongClick(song, list)
        }
    }

    LaunchedEffect(quickFmStation?.id, quickFmSongs) {
        val stationId = quickFmStation?.id
        if (!stationId.isNullOrBlank() && quickFmSongs.isNotEmpty()) {
            onSyncActiveQueue?.invoke("radio:$stationId", quickFmSongs)
        }
    }

    // 发现页内直接打开的全量榜单分类宫格选择器
    var showRankGridSheet by remember { mutableStateOf(false) }
    var selectedRankCategory by remember { mutableStateOf("全部") }

    // 发现页「灵感歌单」全部分类宫格抽屉与主题歌单曲目抽屉
    var showCurationTagPicker by remember { mutableStateOf(false) }
    var activeThemePlaylist by remember { mutableStateOf<ThemePlaylistItem?>(null) }
    var activeThemeSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var activeThemeLoading by remember { mutableStateOf(false) }

    // 猜你喜欢专属负反馈防误触撤销快照（4.5 秒后自动消失）
    var recentDislikeUndoToken by remember { mutableStateOf<PersonalFmDislikeUndoToken?>(null) }
    var recentDislikeFeedbackMsg by remember { mutableStateOf("") }
    var recentDislikedWasPlayingFm by remember { mutableStateOf(false) }
    LaunchedEffect(recentDislikeUndoToken) {
        if (recentDislikeUndoToken != null) {
            kotlinx.coroutines.delay(4_500L)
            recentDislikeUndoToken = null
        }
    }

    // 标记抽屉是否已进入退出动画阶段，使悬浮播放条与底栏在抽屉开始收起瞬间即同步丝滑浮现
    var isHomeSubSheetDismissing by remember { mutableStateOf(false) }

    // 当打开歌曲评论页、全屏播放页或二级页面时，立即关闭首页内的子抽屉
    LaunchedEffect(isOverlayOpen) {
        if (isOverlayOpen) {
            showPersonalFmSheet = false
            quickFmStation = null
            showRankGridSheet = false
            showCurationTagPicker = false
            activeThemePlaylist = null
            isHomeSubSheetDismissing = false
        }
    }

    LaunchedEffect(showPersonalFmSheet, quickFmStation, showRankGridSheet, showCurationTagPicker, activeThemePlaylist) {
        if (showPersonalFmSheet || quickFmStation != null || showRankGridSheet || showCurationTagPicker || activeThemePlaylist != null) {
            isHomeSubSheetDismissing = false
        }
    }

    val anyHomeSubSheetOpen = (showPersonalFmSheet || quickFmStation != null || showRankGridSheet || showCurationTagPicker || activeThemePlaylist != null) &&
        !isOverlayOpen &&
        !isHomeSubSheetDismissing
    LaunchedEffect(anyHomeSubSheetOpen) {
        onSubSheetOpenChanged(anyHomeSubSheetOpen)
    }
    DisposableEffect(Unit) {
        onDispose { onSubSheetOpenChanged(false) }
    }

    // 严格隔离随心听与每日推荐数据源，绝不在随心听未加载完成时盗用每日推荐第一首歌曲的封面
    val fmPool = personalFmSongs
    LaunchedEffect(currentSong?.id, currentSong?.hash, fmPool) {
        if (currentSong != null && fmPool.isNotEmpty()) {
            val matchedIdx = fmPool.indexOfFirst { s ->
                (s.id.isNotBlank() && s.id == currentSong.id) ||
                    (s.hash.isNotBlank() && s.hash.equals(currentSong.hash, ignoreCase = true))
            }
            if (matchedIdx >= 0 && matchedIdx != personalFmIndex) {
                viewModel.setPersonalFmIndex(matchedIdx)
            }
        }
    }

    fun openFmStationQuickSheet(channel: FmChannel) {
        quickFmStation = channel
        val cached = viewModel.getCachedFmChannelSongs(channel.id)
        if (cached.isNotEmpty()) {
            quickFmSongs = cached
            quickFmLoading = false
        } else {
            quickFmLoading = true
        }
        coroutineScope.launch {
            val loaded = viewModel.getFmChannelSongs(channel.id, forceNextBatch = false)
            if (loaded.isNotEmpty()) {
                quickFmSongs = loaded
            }
            quickFmLoading = false
        }
    }

    val coverPool = remember(dailySongs, personalFmSongs, currentNewSongs, ranks) {
        (dailySongs.mapNotNull { it.coverUrl.takeIf { u -> u.isNotBlank() } } +
            currentNewSongs.mapNotNull { it.coverUrl.takeIf { u -> u.isNotBlank() } } +
            personalFmSongs.mapNotNull { it.coverUrl.takeIf { u -> u.isNotBlank() } } +
            ranks.mapNotNull { it.coverUrl.takeIf { u -> u.isNotBlank() } }).distinct()
    }

    val rankCategories = remember(ranks) {
        val officialOrder = listOf("官方热榜", "曲风流派", "特色热榜", "全球权威", "地区语种")
        val present = ranks.map { it.category.ifBlank { "特色热榜" } }.distinct()
        val ordered = officialOrder.filter { it in present } + present.filter { it !in officialOrder }
        listOf("全部") + ordered
    }
    ConceptStageBackground(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(pullRefreshState.nestedScrollConnection)
    ) {
        val homeAdaptive = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
        val homeReducedMotion = LocalReducedMotionEnabled.current
        val screenWidthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
        // 直接复用全局自适应信息替代手机端昂贵的 BoxWithConstraints (SubcomposeLayout)，消除发现页冷启动额外子组合测量开销
        val isWideDiscoverPane = homeAdaptive.isLargeScreenDevice &&
            homeAdaptive.navigationMode != com.concept.music.ui.theme.ConceptNavigationMode.DUAL_PANE_HOME &&
            screenWidthDp >= 680
        val homeListState = rememberLazyListState()
        val curationTabs = remember { DiscoverCurationTab.entries }
        val curationL2SwipeController = rememberCategoryL2SwipeController()
        val curationSwitchMod = rememberDiscoverCurationSwitchModifier(
            switchSeq = curationState.contentSwitchSeq,
            direction = curationState.contentSwitchDirection
        )
        val curationL2RowMod = curationL2SwipeController
            .l2ContentVisualModifier(homeReducedMotion)
            .then(curationSwitchMod)

        // 仅当「灵感歌单」模块进入屏幕可视区时启用 L2 横滑，且在滑过模块头进入歌单网格后自动归零上界
        val isCurationOnScreen by remember(homeListState) {
            derivedStateOf {
                homeListState.layoutInfo.visibleItemsInfo.any {
                    val k = it.key.toString()
                    k.startsWith("discover_curation_") || k.startsWith("curation_")
                }
            }
        }
        val isCurationHeaderScrolledPastTop by remember(homeListState) {
            derivedStateOf {
                val visible = homeListState.layoutInfo.visibleItemsInfo
                visible.none { it.key == "discover_curation_header" } &&
                    visible.any { it.key.toString().startsWith("curation_") }
            }
        }
        LaunchedEffect(isCurationHeaderScrolledPastTop) {
            if (isCurationHeaderScrolledPastTop) {
                curationL2SwipeController.boundaryBottomInRootPx = 0f
            }
        }
        val showDiscoverScrollToTop by remember(homeListState) {
            derivedStateOf { homeListState.firstVisibleItemIndex >= 7 }
        }

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
        val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        LazyColumn(
            state = homeListState,
            modifier = Modifier
                .widthIn(max = 920.dp)
                .fillMaxSize()
                .statusBarsPadding()
                .categoryL2SwipeHost(
                    controller = curationL2SwipeController,
                    currentIndex = curationState.activeTab.ordinal,
                    itemCount = curationTabs.size,
                    enabled = isCurationOnScreen,
                    onSelectIndex = { nextIdx ->
                        curationTabs.getOrNull(nextIdx)?.let { nextTab ->
                            curationState.selectTab(nextTab)
                        }
                    }
                ),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 10.dp,
                bottom = navBarBottomPadding + if (homeAdaptive.isLargeScreenDevice) 124.dp else 148.dp
            ),
            verticalArrangement = Arrangement.Top
        ) {
            if (loading && dailySongs.isEmpty()) {
                item {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 16.dp)
                            .height(3.dp)
                            .clip(CircleShape),
                        color = ConceptPrimary,
                        trackColor = Color.Transparent
                    )
                }
            }

            // 1. 顶部标题与右上角听歌识曲纯图标圆钮 + 搜索胶囊 + 全时段精细化问候文案
            item(key = "discover_header", contentType = "discover_header") {
                Box(modifier = Modifier.padding(bottom = 24.dp)) {
                    DiscoverTopHeader(
                        onSearchClick = onSearchClick,
                        onRecognizeClick = onRecognizeClick
                    )
                }
            }

            if (isWideDiscoverPane) {
                // 平板竖屏/分屏或超宽发现页：每日推荐与私人随心听 FM 并排展示
                item(key = "discover_wide_hero_row", contentType = "discover_wide_hero_row") {
                    val safeIdx = if (fmPool.isEmpty()) 0 else personalFmIndex.coerceIn(0, fmPool.lastIndex)
                    val activeFmSong = fmPool.getOrNull(safeIdx)
                    val isCurrentInFm = currentSong != null && activeFmSong != null && (
                        (currentSong.id.isNotBlank() && currentSong.id == activeFmSong.id) ||
                            (currentSong.hash.isNotBlank() && currentSong.hash.equals(activeFmSong.hash, ignoreCase = true))
                        )
                    val isFmPlayingNow = isCurrentInFm && isPlaying

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(0.46f)) {
                            DailyRecommendBanner(
                                songs = dailySongs,
                                onCardClick = onOpenDailyRecommend,
                                onPlayAll = {
                                    if (dailySongs.isNotEmpty()) {
                                        playFromSource(dailySongs.first(), dailySongs, "daily_recommend")
                                    } else {
                                        Toast.makeText(context, "每日推荐正在加载中", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                        }
                        Box(modifier = Modifier.weight(0.54f)) {
                            val activeFmReason = activeFmSong?.let { s ->
                                personalFmReasons[com.concept.music.data.recommendation.PersonalTasteProfileRepository.normalizeSongKey(s)].orEmpty()
                            }.orEmpty()
                            PersonalFmPlayerCard(
                                activeSong = activeFmSong,
                                isPlaying = isFmPlayingNow,
                                isRefreshing = personalFmRefreshing,
                                fmSongPoolId = fmSongPoolId,
                                reasonLabel = activeFmReason,
                                onOpenList = { showPersonalFmSheet = true },
                                onTogglePlayPause = {
                                    if (isCurrentInFm) {
                                        onTogglePlayPause()
                                    } else if (activeFmSong != null) {
                                        onPlayPersonalFm(activeFmSong, fmPool)
                                    } else {
                                        viewModel.refreshPersonalFm { loaded ->
                                            if (loaded.isNotEmpty()) {
                                                onPlayPersonalFm(loaded.first(), loaded)
                                            }
                                        }
                                    }
                                },
                                onSkipNext = {
                                    viewModel.skipToNextPersonalFm(autoAppendEnabled = personalFmAutoAppendEnabled) { nextSong, list ->
                                        onPlayPersonalFm(nextSong, list)
                                    }
                                },
                                onDislikeSong = {
                                    if (activeFmSong != null) {
                                        val shouldSwitchPlayer = isCurrentInFm
                                        recentDislikedWasPlayingFm = shouldSwitchPlayer
                                        recentDislikeUndoToken = viewModel.dislikeCurrentPersonalFmSong(
                                            song = activeFmSong,
                                            onNextPlay = { nextSong, list ->
                                                if (shouldSwitchPlayer) onPlayPersonalFm(nextSong, list)
                                            },
                                            onFeedbackMessage = { msg -> recentDislikeFeedbackMsg = msg }
                                        )
                                    }
                                },
                                onDislikeArtist = {
                                    if (activeFmSong != null) {
                                        val shouldSwitchPlayer = isCurrentInFm
                                        recentDislikedWasPlayingFm = shouldSwitchPlayer
                                        recentDislikeUndoToken = viewModel.dislikeCurrentPersonalFmArtist(
                                            song = activeFmSong,
                                            onNextPlay = { nextSong, list ->
                                                if (shouldSwitchPlayer) onPlayPersonalFm(nextSong, list)
                                            },
                                            onFeedbackMessage = { msg -> recentDislikeFeedbackMsg = msg }
                                        )
                                    }
                                },
                                onSelectPool = { targetPool ->
                                    val poolName = when (targetPool) {
                                        1 -> "熟悉 · 重温久违与偏爱风格"
                                        2 -> "尝鲜 · 偏好语种内跨流派探索"
                                        else -> "平衡 · 智能口味漫游"
                                    }
                                    viewModel.switchPersonalFmPool(targetPool) { loaded ->
                                        Toast.makeText(context, "已切换至「$poolName」", Toast.LENGTH_SHORT).show()
                                        if (loaded.isNotEmpty() && isFmPlayingNow) {
                                            onPlayPersonalFm(loaded.first(), loaded)
                                        }
                                    }
                                },
                                onRefreshNewBatch = {
                                    viewModel.refreshPersonalFm { loaded ->
                                        if (loaded.isNotEmpty()) {
                                            onPlayPersonalFm(loaded.first(), loaded)
                                            Toast.makeText(context, "已按当前偏好焕新 ${loaded.size} 首推荐", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            } else {
                // 2. 每日推荐大横幅
                item(key = "discover_daily_banner", contentType = "discover_daily_banner") {
                    Box(modifier = Modifier.padding(bottom = 24.dp)) {
                        DailyRecommendBanner(
                            songs = dailySongs,
                            onCardClick = onOpenDailyRecommend,
                            onPlayAll = {
                                if (dailySongs.isNotEmpty()) {
                                    playFromSource(dailySongs.first(), dailySongs, "daily_recommend")
                                } else {
                                    Toast.makeText(context, "每日推荐正在加载中", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }
                }

                // 3. 私人随心听 FM（精简瘦身黑胶封套画境卡片）
                item(key = "discover_personal_fm", contentType = "discover_personal_fm") {
                    val safeIdx = if (fmPool.isEmpty()) 0 else personalFmIndex.coerceIn(0, fmPool.lastIndex)
                    val activeFmSong = fmPool.getOrNull(safeIdx)
                    val isCurrentInFm = currentSong != null && activeFmSong != null && (
                        (currentSong.id.isNotBlank() && currentSong.id == activeFmSong.id) ||
                            (currentSong.hash.isNotBlank() && currentSong.hash.equals(activeFmSong.hash, ignoreCase = true))
                        )
                    val isFmPlayingNow = isCurrentInFm && isPlaying
                    val activeFmReason = activeFmSong?.let { s ->
                        personalFmReasons[com.concept.music.data.recommendation.PersonalTasteProfileRepository.normalizeSongKey(s)].orEmpty()
                    }.orEmpty()

                    Box(modifier = Modifier.padding(bottom = 24.dp)) {
                    PersonalFmPlayerCard(
                        activeSong = activeFmSong,
                        isPlaying = isFmPlayingNow,
                        isRefreshing = personalFmRefreshing,
                        fmSongPoolId = fmSongPoolId,
                        reasonLabel = activeFmReason,
                        onOpenList = { showPersonalFmSheet = true },
                        onTogglePlayPause = {
                            if (isCurrentInFm) {
                                onTogglePlayPause()
                            } else if (activeFmSong != null) {
                                onPlayPersonalFm(activeFmSong, fmPool)
                            } else {
                                viewModel.refreshPersonalFm { loaded ->
                                    if (loaded.isNotEmpty()) {
                                        onPlayPersonalFm(loaded.first(), loaded)
                                    }
                                }
                            }
                        },
                        onSkipNext = {
                            viewModel.skipToNextPersonalFm(autoAppendEnabled = personalFmAutoAppendEnabled) { nextSong, list ->
                                onPlayPersonalFm(nextSong, list)
                            }
                        },
                        onDislikeSong = {
                            if (activeFmSong != null) {
                                val shouldSwitchPlayer = isCurrentInFm
                                recentDislikedWasPlayingFm = shouldSwitchPlayer
                                recentDislikeUndoToken = viewModel.dislikeCurrentPersonalFmSong(
                                    song = activeFmSong,
                                    onNextPlay = { nextSong, list ->
                                        if (shouldSwitchPlayer) onPlayPersonalFm(nextSong, list)
                                    },
                                    onFeedbackMessage = { msg -> recentDislikeFeedbackMsg = msg }
                                )
                            }
                        },
                        onDislikeArtist = {
                            if (activeFmSong != null) {
                                val shouldSwitchPlayer = isCurrentInFm
                                recentDislikedWasPlayingFm = shouldSwitchPlayer
                                recentDislikeUndoToken = viewModel.dislikeCurrentPersonalFmArtist(
                                    song = activeFmSong,
                                    onNextPlay = { nextSong, list ->
                                        if (shouldSwitchPlayer) onPlayPersonalFm(nextSong, list)
                                    },
                                    onFeedbackMessage = { msg -> recentDislikeFeedbackMsg = msg }
                                )
                            }
                        },
                        onSelectPool = { targetPool ->
                            val poolName = when (targetPool) {
                                1 -> "熟悉 · 重温久违与偏爱风格"
                                2 -> "尝鲜 · 偏好语种内跨流派探索"
                                else -> "平衡 · 智能口味漫游"
                            }
                            viewModel.switchPersonalFmPool(targetPool) { loaded ->
                                Toast.makeText(context, "已切换至「$poolName」", Toast.LENGTH_SHORT).show()
                                if (loaded.isNotEmpty() && isFmPlayingNow) {
                                    onPlayPersonalFm(loaded.first(), loaded)
                                }
                            }
                        },
                        onRefreshNewBatch = {
                            viewModel.refreshPersonalFm { loaded ->
                                if (loaded.isNotEmpty()) {
                                    onPlayPersonalFm(loaded.first(), loaded)
                                    Toast.makeText(context, "已按当前偏好焕新 ${loaded.size} 首推荐", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    )
                    }
                }
            }

            // 4. 新歌速递（对接 module/top_song.js: /musicadservice/container/v1/newsong_publish，采用横向三行分栏流卡片设计）
            item(key = "discover_new_songs", contentType = "discover_new_songs") {
                Box(modifier = Modifier.padding(bottom = 24.dp)) {
                    NewSongExpressSectionCard(
                        selectedPeriod = selectedNewSongPeriod,
                        songs = currentNewSongs,
                        loading = newSongsLoading,
                        currentSong = currentSong,
                        onSelectPeriod = { periodKey ->
                            viewModel.selectNewSongPeriod(periodKey, forceRefresh = false)
                        },
                        onRefreshPeriod = {
                            viewModel.selectNewSongPeriod(selectedNewSongPeriod, forceRefresh = true)
                            Toast.makeText(context, "正在实时同步官方最新发行单曲...", Toast.LENGTH_SHORT).show()
                        },
                        onOpenFullScreen = onOpenNewSongExpress,
                        onPlayAll = {
                            if (currentNewSongs.isNotEmpty()) {
                                playFromSource(currentNewSongs.first(), currentNewSongs, "new_songs:$selectedNewSongPeriod")
                            }
                        },
                        onPlaySong = { song ->
                            playFromSource(song, currentNewSongs, "new_songs:$selectedNewSongPeriod")
                        },
                        onSongMoreClick = onSongMoreClick
                    )
                }
            }

            // 5. 巅峰排行榜（开放式排版：无胶囊按钮堆叠，采用底部多彩指示条与单层微渐变榜单卡）
            if (ranks.isNotEmpty()) {
                item(key = "discover_ranks", contentType = "discover_ranks") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 24.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "巅峰排行榜",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 18.sp
                                )
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .softClickable { showRankGridSheet = true }
                                    .padding(horizontal = 4.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "全部榜单",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = "全部榜单",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        if (rankCategories.size > 2) {
                            val rankTabItems = remember(rankCategories) {
                                rankCategories.map { cat ->
                                    val catAccent = when (cat) {
                                        "官方热榜" -> ConceptCoralAccent
                                        "曲风流派" -> ConceptVioletAccent
                                        "特色热榜", "特色曲风" -> com.concept.music.ui.theme.ConceptAmberAccent
                                        "全球权威" -> ConceptCyanAccent
                                        "地区语种" -> com.concept.music.ui.theme.ConceptMintAccent
                                        else -> ConceptPrimary
                                    }
                                    ConceptCategoryTabItem(
                                        key = cat,
                                        label = cat,
                                        accentColor = catAccent
                                    )
                                }
                            }
                            ConceptSlidingCategoryTabs(
                                tabs = rankTabItems,
                                selectedKey = selectedRankCategory,
                                onSelectTab = { selectedRankCategory = it },
                                itemSpacing = 20.dp,
                                fontSize = 13.5.sp,
                                indicatorWidth = 18.dp,
                                scrollable = true,
                                modifier = Modifier.padding(bottom = 2.dp)
                            )
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                                modifier = Modifier.padding(bottom = 15.dp)
                            )
                        }

                        AnimatedContent(
                            targetState = selectedRankCategory,
                            transitionSpec = {
                                val initialIdx = rankCategories.indexOf(initialState).coerceAtLeast(0)
                                val targetIdx = rankCategories.indexOf(targetState).coerceAtLeast(0)
                                val direction = if (targetIdx >= initialIdx) 1 else -1
                                conceptCategoryContentTransition(direction)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clipToBounds(),
                            label = "rankCategoryTransition"
                        ) { catKey ->
                            val currentRanksForCat = remember(ranks, catKey) {
                                if (catKey == "全部") ranks else ranks.filter { it.category == catKey }
                            }
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                itemsIndexed(currentRanksForCat, key = { idx, r -> "rank_card_${r.rankId}_$idx" }, contentType = { _, _ -> "rank_card" }) { _, rank ->
                                    RankCardView(
                                        rank = rank,
                                        onCardClick = { onOpenRank(rank.rankId) },
                                        onPlayRank = {
                                            val cached = viewModel.getCachedRankSongs(rank.rankId)
                                            if (cached.isNotEmpty()) {
                                                playFromSource(cached.first(), cached, "rank:${rank.rankId}")
                                            } else {
                                                coroutineScope.launch {
                                                    val firstPage = viewModel.getRankSongs(rank.rankId)
                                                    if (firstPage.isNotEmpty()) {
                                                        playFromSource(firstPage.first(), firstPage, "rank:${rank.rankId}")
                                                    } else {
                                                        Toast.makeText(context, "榜单歌曲加载失败", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 6. 精选场景电台（画廊式无外框封面卡片 + 极简文字链入口）
            if (fmChannels.isNotEmpty()) {
                item(key = "discover_fm_channels", contentType = "discover_fm_channels") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 24.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "精选场景电台",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 18.sp
                                )
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .softClickable { onOpenRadio("all") }
                                    .padding(horizontal = 4.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "电台广场",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = "电台专区",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        if (homeAdaptive.isLargeScreenDevice) {
                            // 平板端专属优化：电台预览改为两行横向网格滚动显示，并增大封面尺寸
                            val fmColumns = remember(fmChannels) { fmChannels.chunked(2) }
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(20.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                itemsIndexed(
                                    items = fmColumns,
                                    key = { colIdx, col -> "fm_col_${col.first().id}_$colIdx" },
                                    contentType = { _, _ -> "fm_channel_col" }
                                ) { colIdx, colItems ->
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(18.dp)
                                    ) {
                                        colItems.forEachIndexed { rowIdx, channel ->
                                            val flatIdx = colIdx * 2 + rowIdx
                                            val fallbackCover = coverPool.getOrNull((flatIdx + 2) % coverPool.size.coerceAtLeast(1)).orEmpty()
                                            FmChannelCardView(
                                                channel = channel,
                                                fallbackCoverUrl = fallbackCover,
                                                index = flatIdx,
                                                onCardClick = { openFmStationQuickSheet(channel) },
                                                onPlayFmChannel = {
                                                    coroutineScope.launch {
                                                        Toast.makeText(context, "正在调频至【${channel.name}】精选 20 首曲目...", Toast.LENGTH_SHORT).show()
                                                        val prev = viewModel.getCachedFmChannelSongs(channel.id)
                                                        val songs = viewModel.getFmChannelSongs(channel.id, forceNextBatch = true, excludeSongs = prev)
                                                        if (songs.isNotEmpty()) {
                                                            playFromSource(songs.first(), songs, "radio:${channel.id}")
                                                        }
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(18.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                itemsIndexed(fmChannels, key = { idx, it -> "fm_ch_${it.id}_$idx" }, contentType = { _, _ -> "fm_channel_card" }) { idx, channel ->
                                    val fallbackCover = coverPool.getOrNull((idx + 2) % coverPool.size.coerceAtLeast(1)).orEmpty()
                                    FmChannelCardView(
                                        channel = channel,
                                        fallbackCoverUrl = fallbackCover,
                                        index = idx,
                                        onCardClick = { openFmStationQuickSheet(channel) },
                                        onPlayFmChannel = {
                                            coroutineScope.launch {
                                                Toast.makeText(context, "正在调频至【${channel.name}】精选 20 首曲目...", Toast.LENGTH_SHORT).show()
                                                val prev = viewModel.getCachedFmChannelSongs(channel.id)
                                                val songs = viewModel.getFmChannelSongs(channel.id, forceNextBatch = true, excludeSongs = prev)
                                                if (songs.isNotEmpty()) {
                                                    playFromSource(songs.first(), songs, "radio:${channel.id}")
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 7. 灵感歌单（位于电台下方，完整聚合「精选歌单」与「场景热榜」，真惰性虚拟化 + 丝滑 L2 方向切换）
            discoverCurationSectionItems(
                state = curationState,
                isLargeScreen = homeAdaptive.isLargeScreenDevice,
                l2SwipeController = curationL2SwipeController,
                l2RowModifier = curationL2RowMod,
                onOpenPlaylist = onOpenPlaylist,
                onOpenTheme = { theme ->
                    activeThemePlaylist = theme
                    val cachedSongs = viewModel.peekCachedThemePlaylistSongs(theme.id)
                    if (cachedSongs.isNotEmpty()) {
                        activeThemeSongs = cachedSongs
                        activeThemeLoading = false
                    } else {
                        activeThemeSongs = emptyList()
                        activeThemeLoading = true
                    }
                    coroutineScope.launch {
                        val loaded = viewModel.loadThemePlaylistSongs(theme.id)
                        if (activeThemePlaylist?.id == theme.id) {
                            if (loaded.isNotEmpty() || cachedSongs.isEmpty()) {
                                activeThemeSongs = loaded
                            }
                            activeThemeLoading = false
                        }
                    }
                },
                onOpenTagPicker = { showCurationTagPicker = true }
            )
        }

        FloatingScrollToTopButton(
            visible = showDiscoverScrollToTop && !isOverlayOpen && !anyHomeSubSheetOpen,
            accentColor = discoverCurationTabAccent(curationState.activeTab),
            onClick = {
                coroutineScope.launch {
                    homeListState.smoothFastScrollToItem(0)
                }
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    end = 18.dp,
                    bottom = navBarBottomPadding + if (homeAdaptive.isLargeScreenDevice) 118.dp else 154.dp
                )
        )

        val showHomePullRefresh by remember(pullRefreshState) {
            derivedStateOf { pullRefreshState.progress > 0.05f || pullRefreshState.isRefreshing }
        }
        if (showHomePullRefresh) {
            PullToRefreshContainer(
                state = pullRefreshState,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding(),
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = ConceptPrimary
            )
        }

        // 猜你喜欢专属负反馈防误触「撤销」轻提示浮条
        val undoToken = recentDislikeUndoToken
        if (undoToken != null && !isOverlayOpen) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (isDark) Color(0xFF1D293D) else Color(0xFF1B2433),
                shadowElevation = 10.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 20.dp, vertical = 128.dp)
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = recentDislikeFeedbackMsg.ifBlank {
                            if (undoToken.isArtistDislike) "已减少推荐歌手「${undoToken.targetArtistName}」"
                            else "已减少推荐《${undoToken.dislikedSong.title}》"
                        },
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            val tokenToRestore = undoToken
                            val resumeFm = recentDislikedWasPlayingFm
                            recentDislikeUndoToken = null
                            viewModel.undoPersonalFmDislike(tokenToRestore) { restored, list ->
                                if (resumeFm) onPlayPersonalFm(restored, list)
                            }
                            Toast.makeText(context, "已撤销偏好反馈并恢复推荐", Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Text("撤销", color = ConceptCyanAccent, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }
        }
        }
    }

    if (showRankGridSheet && !isOverlayOpen) {
        RankGridPickerSheet(
            ranks = ranks,
            selectedRankId = null,
            onSelectRank = { chosenId ->
                isHomeSubSheetDismissing = true
                showRankGridSheet = false
                onOpenRank(chosenId)
            },
            onDismissStart = { isHomeSubSheetDismissing = true },
            onDismiss = { showRankGridSheet = false }
        )
    }

    if (showCurationTagPicker && !isOverlayOpen) {
        DiscoverPlaylistTagPickerSheet(
            tags = curationState.playlistTags,
            selectedTagId = curationState.selectedTagId,
            onSelectTag = { chosen ->
                curationState.selectPlaylistTag(chosen.id, curationState.playlistTags.map { it.id })
            },
            onDismissStart = { isHomeSubSheetDismissing = true },
            onDismiss = { showCurationTagPicker = false }
        )
    }

    val currentThemeSheet = activeThemePlaylist
    if (currentThemeSheet != null && !isOverlayOpen) {
        DiscoverThemePlaylistSongsSheet(
            theme = currentThemeSheet,
            songs = activeThemeSongs,
            loading = activeThemeLoading,
            currentSong = currentSong,
            onPlaySong = { song, list ->
                playFromSource(song, list, "theme:${currentThemeSheet.id}")
            },
            onSongMoreClick = onSongMoreClick,
            onSearchKeyword = onSearchKeyword,
            onDismissStart = { isHomeSubSheetDismissing = true },
            onDismiss = { activeThemePlaylist = null }
        )
    }

    if (showPersonalFmSheet && !isOverlayOpen) {
        val pfmAdaptive = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
        val useCenteredFmPanel = pfmAdaptive.isLargeScreenDevice && pfmAdaptive.isLandscapeWindow
        val fmPalette = rememberPersonalFmModePalette(fmSongPoolId, isDark)
        val mintAccent = fmPalette.accent
        val sheetBgColor = fmPalette.sheetBg
        val headerBannerBrush = Brush.linearGradient(listOf(fmPalette.gradStart, fmPalette.gradMid, fmPalette.sheetBg))
        val reducedMotion = LocalReducedMotionEnabled.current
        var pfmSheetSpin by remember { mutableIntStateOf(0) }
        val pfmShape = if (useCenteredFmPanel) RoundedCornerShape(26.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

        // 采用应用主窗口内 ConceptAnimatedOverlaySheet (zIndex = 80f)，彻底解决 ModalBottomSheet 独立系统 DialogWindow 遮挡上层 SongActionBottomSheet (zIndex = 88f) 的层级问题
        ConceptAnimatedOverlaySheet(
            onDismiss = { showPersonalFmSheet = false },
            onDismissStart = { isHomeSubSheetDismissing = true },
            isLandscape = useCenteredFmPanel,
            zIndex = 80f
        ) {
            Surface(
                shape = pfmShape,
                color = sheetBgColor,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 24.dp,
                modifier = (if (useCenteredFmPanel) {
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
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
            ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .navigationBarsPadding()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetVerticalDragGesture()
                        .padding(top = 8.dp, bottom = 10.dp),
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

                // 顶部流光模式头卡（三层呼吸感布局 + 全宽下滑拖拽关闭热区）
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color.Transparent,
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetVerticalDragGesture()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(headerBannerBrush)
                            .padding(horizontal = 15.dp, vertical = 14.dp)
                    ) {
                        // 第 1 层：左 48dp 封面 + 中标题/计数与巧思自动续播微开关 + 右无边框「偏好」直达胶囊
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val coverUrl = fmPool.getOrNull(personalFmIndex)?.coverUrl ?: fmPool.firstOrNull()?.coverUrl.orEmpty()
                            val fmHeaderModel = rememberOptimizedAsyncImageModel(rawUrl = coverUrl, sizePx = 144, targetCdnSize = "150")
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(Brush.linearGradient(listOf(mintAccent, ConceptPrimaryDark))),
                                contentAlignment = Alignment.Center
                            ) {
                                if (fmHeaderModel != null) {
                                    AsyncImage(
                                        model = fmHeaderModel,
                                        contentDescription = "猜你喜欢·随心听",
                                        contentScale = ContentScale.Crop,
                                        filterQuality = FilterQuality.Low,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.GraphicEq,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(11.dp))

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "猜你喜欢",
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontWeight = FontWeight.ExtraBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontSize = 17.5.sp
                                        ),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (fmPool.isNotEmpty()) {
                                        Spacer(modifier = Modifier.width(7.dp))
                                        Text(
                                            text = "${fmPool.size} 首",
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 12.sp,
                                                fontFeatureSettings = "tnum"
                                            ),
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }

                                PersonalFmAutoAppendMiniToggle(
                                    enabled = personalFmAutoAppendEnabled,
                                    accentColor = mintAccent,
                                    isDark = isDark,
                                    onToggle = {
                                        val next = !personalFmAutoAppendEnabled
                                        onSetPersonalFmAutoAppendEnabled(next)
                                        Toast.makeText(
                                            context,
                                            if (next) "已开启猜你喜欢播完自动续播" else "已关闭自动续播，仅在当前曲目内循环",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                )
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = mintAccent.copy(alpha = if (isDark) 0.16f else 0.11f),
                                shadowElevation = 0.dp,
                                modifier = Modifier
                                    .heightIn(min = 36.dp)
                                    .softClickable(
                                        pressScale = 0.93f,
                                        onClick = {
                                            isHomeSubSheetDismissing = true
                                            showPersonalFmSheet = false
                                            onOpenRecommendationPreference()
                                        }
                                    )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Tune,
                                        contentDescription = "打开推荐偏好设置",
                                        tint = mintAccent,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "偏好",
                                        color = mintAccent,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(13.dp))

                        // 第 2 层：全宽内联弹性三模式滑块（切换模式仅刷新抽屉曲目列表，绝不打断当前播放）
                        PersonalFmInlineModeSelector(
                            selectedPoolId = fmSongPoolId,
                            isDark = isDark,
                            onSelectPool = { targetPool ->
                                if (targetPool != fmSongPoolId) {
                                    val optionLabel = PERSONAL_FM_MODE_OPTIONS
                                        .firstOrNull { it.poolId == targetPool }
                                        ?.label
                                        ?: "平衡"
                                    viewModel.switchPersonalFmPool(targetPool) { _ ->
                                        Toast.makeText(context, "已切换至「${optionLabel}」模式", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        )

                        Spacer(modifier = Modifier.height(9.dp))

                        // 第 3 层：全宽动态模式说明文案条
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(5.5.dp)
                                    .clip(CircleShape)
                                    .background(mintAccent)
                            )
                            Spacer(modifier = Modifier.width(7.dp))
                            AnimatedContent(
                                targetState = fmPalette.hintText,
                                transitionSpec = {
                                    if (reducedMotion) {
                                        fadeIn(tween(90)) togetherWith fadeOut(tween(90))
                                    } else {
                                        (fadeIn(tween(200)) + slideInVertically(tween(200)) { it / 3 })
                                            .togetherWith(fadeOut(tween(140)) + slideOutVertically(tween(140)) { -it / 3 })
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                label = "fmSheetModeHintTransition"
                            ) { hint ->
                                Text(
                                    text = hint,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp,
                                        lineHeight = 16.5.sp
                                    ),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // 独立双按钮操作条：主播放全部 + 同色系柔和「换一批」（仅焕新列表，不打断当前播放）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            if (fmPool.isNotEmpty()) {
                                onPlayPersonalFm(fmPool.first(), fmPool)
                                requestDismiss()
                            }
                        },
                        enabled = fmPool.isNotEmpty(),
                        shape = RoundedCornerShape(18.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = mintAccent,
                            contentColor = fmPalette.onAccent
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("全部播放", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }

                    FilledTonalButton(
                        onClick = {
                            pfmSheetSpin += 1
                            viewModel.refreshPersonalFm { loaded ->
                                Toast.makeText(context, "已焕新 ${loaded.size} 首随心听曲目", Toast.LENGTH_SHORT).show()
                            }
                        },
                        enabled = !personalFmRefreshing,
                        shape = RoundedCornerShape(18.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = mintAccent.copy(alpha = if (isDark) 0.16f else 0.11f),
                            contentColor = mintAccent
                        ),
                        modifier = Modifier.height(42.dp)
                    ) {
                        ConceptFluidRefreshIcon(
                            tint = mintAccent,
                            isRefreshing = personalFmRefreshing,
                            spinTrigger = pfmSheetSpin,
                            modifier = Modifier.size(15.5.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("换一批", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (personalFmRefreshing) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        color = mintAccent,
                        trackColor = mintAccent.copy(alpha = 0.16f)
                    )
                }

                if (fmPool.isEmpty() && !personalFmRefreshing) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 240.dp)
                            .padding(vertical = 36.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("暂无曲目数据，请点击「换一批」刷新", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    val pfmListState = rememberLazyListState()
                    val displayedPfmSongs by rememberProgressiveSongList(
                        sourceSongs = fmPool,
                        listState = pfmListState,
                        resetKey = "pfm_sheet",
                        initialBatchSize = 12,
                        microBatchSize = 8
                    )
                    val latestFmPool by rememberUpdatedState(fmPool)
                    val curId = currentSong?.id
                    val curHash = currentSong?.hash.orEmpty()
                    LazyColumn(
                        state = pfmListState,
                        modifier = Modifier.heightIn(min = 260.dp, max = 420.dp)
                    ) {
                        itemsIndexed(
                            items = displayedPfmSongs,
                            key = { idx, s -> "pfm_${s.id}_${s.hash}_$idx" },
                            contentType = { _, _ -> "song_row" }
                        ) { index, song ->
                            val rowReason = personalFmReasons[
                                com.concept.music.data.recommendation.PersonalTasteProfileRepository.normalizeSongKey(song)
                            ].orEmpty()
                            SongItemRow(
                                song = song,
                                orderIndex = index + 1,
                                isPlaying = curId != null && (curId == song.id || (curHash.isNotEmpty() && curHash.equals(song.hash, ignoreCase = true))),
                                trailingActionContent = if (rowReason.isNotBlank()) {
                                    {
                                        Surface(
                                            shape = CircleShape,
                                            color = mintAccent.copy(alpha = if (isDark) 0.14f else 0.10f),
                                            modifier = Modifier.widthIn(max = 88.dp)
                                        ) {
                                            Text(
                                                text = rowReason,
                                                color = mintAccent.copy(alpha = if (isDark) 0.92f else 0.88f),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                                            )
                                        }
                                    }
                                } else null,
                                onClick = {
                                    viewModel.setPersonalFmIndex(index)
                                    onPlayPersonalFm(song, latestFmPool)
                                    requestDismiss()
                                },
                                onMoreClick = { onSongMoreClick(song) }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
            }
        }
    }

    if (quickFmStation != null && !isOverlayOpen) {
        val station = quickFmStation!!
        val qfmAdaptive = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
        val useCenteredQfmPanel = qfmAdaptive.isLargeScreenDevice && qfmAdaptive.isLandscapeWindow
        val qfmShape = if (useCenteredQfmPanel) RoundedCornerShape(26.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ConceptAnimatedOverlaySheet(
            onDismiss = { quickFmStation = null },
            onDismissStart = { isHomeSubSheetDismissing = true },
            isLandscape = useCenteredQfmPanel,
            zIndex = 80f
        ) {
            Surface(
                shape = qfmShape,
                color = conceptSheetContainerColor(),
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 24.dp,
                modifier = (if (useCenteredQfmPanel) {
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
                        .padding(top = 6.dp, bottom = 10.dp),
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
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val coverUrl = station.coverUrl.ifBlank { quickFmSongs.firstOrNull()?.coverUrl.orEmpty() }
                    val quickFmCoverModel = rememberOptimizedAsyncImageModel(rawUrl = coverUrl, sizePx = 160, targetCdnSize = "240")
                    Box(
                        modifier = Modifier
                            .size(62.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Brush.linearGradient(listOf(ConceptPrimaryDark, Color(0xFF162844)))),
                        contentAlignment = Alignment.Center
                    ) {
                        if (quickFmCoverModel != null) {
                            AsyncImage(
                                model = quickFmCoverModel,
                                contentDescription = station.name,
                                contentScale = ContentScale.Crop,
                                filterQuality = FilterQuality.Low,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Radio,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = ConceptPrimary.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "FM · ${station.category.ifBlank { "精选电台" }}",
                                    color = ConceptPrimary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }

                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = station.name,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = station.description,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(
                        onClick = {
                            val targetId = station.id
                            isHomeSubSheetDismissing = true
                            quickFmStation = null
                            onOpenRadio(targetId)
                        }
                    ) {
                        Text("进入调频台 >", color = ConceptPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (quickFmSongs.isNotEmpty()) {
                                playFromSource(quickFmSongs.first(), quickFmSongs, "radio:${station.id}")
                                requestDismiss()
                            }
                        },
                        enabled = quickFmSongs.isNotEmpty() && !quickFmLoading,
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ConceptPrimary, contentColor = Color.White),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("播放全部", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    }

                    var qfmRefreshSpin by remember { mutableIntStateOf(0) }
                    FilledTonalButton(
                        onClick = {
                            qfmRefreshSpin += 1
                            quickFmLoading = true
                            val previousBatch = quickFmSongs
                            coroutineScope.launch {
                                val nextBatch = viewModel.getFmChannelSongs(
                                    channelId = station.id,
                                    forceNextBatch = true,
                                    excludeSongs = previousBatch
                                )
                                if (nextBatch.isNotEmpty()) {
                                    quickFmSongs = nextBatch
                                    Toast.makeText(context, "已为【${station.name}】换一批 ${nextBatch.size} 首新歌", Toast.LENGTH_SHORT).show()
                                }
                                quickFmLoading = false
                            }
                        },
                        enabled = !quickFmLoading,
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        ConceptFluidRefreshIcon(
                            tint = ConceptPrimary,
                            isRefreshing = quickFmLoading,
                            spinTrigger = qfmRefreshSpin,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("换一批", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }

                    FilledTonalButton(
                        onClick = {
                            if (!quickFmLoadingMore) {
                                quickFmLoadingMore = true
                                val existingSnapshot = quickFmSongs
                                coroutineScope.launch {
                                    val more = viewModel.getFmChannelSongs(
                                        channelId = station.id,
                                        forceNextBatch = true,
                                        excludeSongs = existingSnapshot
                                    )
                                    val existingIndex = com.concept.music.data.repository.SongIdentityIndex.fromSongs(quickFmSongs)
                                    val newUnique = more.filterNot { existingIndex.contains(it) }
                                    val merged = com.concept.music.data.repository.SongIdentityIndex.deduplicateAndMergeFast(
                                        quickFmSongs + newUnique
                                    )
                                    val addedCount = (merged.size - quickFmSongs.size).coerceAtLeast(0)
                                    quickFmSongs = merged
                                    quickFmLoadingMore = false
                                    Toast.makeText(context, "已继续加载 $addedCount 首符合「${station.name}」的歌曲", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        enabled = !quickFmLoadingMore && !quickFmLoading,
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text(if (quickFmLoadingMore) "加载中" else "+20首", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (quickFmLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = ConceptPrimary,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                } else {
                    val qfmListState = rememberLazyListState()
                    val displayedQfmSongs by rememberProgressiveSongList(
                        sourceSongs = quickFmSongs,
                        listState = qfmListState,
                        resetKey = station.id,
                        initialBatchSize = 12,
                        microBatchSize = 8
                    )
                    val latestQuickFmSongs by rememberUpdatedState(quickFmSongs)
                    val curId = currentSong?.id
                    val curHash = currentSong?.hash.orEmpty()
                    LazyColumn(
                        state = qfmListState,
                        modifier = Modifier.heightIn(min = 280.dp, max = 420.dp)
                    ) {
                        itemsIndexed(
                            items = displayedQfmSongs,
                            key = { idx, s -> "qfm_${s.id}_${s.hash}_$idx" },
                            contentType = { _, _ -> "song_row" }
                        ) { index, song ->
                            SongItemRow(
                                song = song,
                                orderIndex = index + 1,
                                isPlaying = curId != null && (curId == song.id || (curHash.isNotEmpty() && curHash.equals(song.hash, ignoreCase = true))),
                                onClick = {
                                    playFromSource(song, latestQuickFmSongs, "radio:${station.id}")
                                    requestDismiss()
                                },
                                onMoreClick = { onSongMoreClick(song) }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
            }
            }
        }
    }
}
