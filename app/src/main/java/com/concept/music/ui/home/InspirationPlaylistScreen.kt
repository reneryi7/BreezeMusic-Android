package com.concept.music.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.DiscoverCurationTab
import com.concept.music.data.model.PlaylistTagItem
import com.concept.music.data.model.SceneCategoryItem
import com.concept.music.data.model.SceneSubTagItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.ThemePlaylistItem
import com.concept.music.ui.components.ConceptAnchoredPopup
import com.concept.music.ui.components.ConceptPopupMenuItemRow
import com.concept.music.ui.components.FloatingScrollToTopButton
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.smoothFastScrollToItem
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPagerMotionStyle
import com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.conceptBackdropSource
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptPagerPageMotion
import com.concept.music.ui.theme.rememberConceptBackdropState
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

internal data class InspirationQuickChannel(
    val key: String,
    val label: String,
    val mode: String,
    val tagId: Int = 0
)

internal val PREFERRED_QUICK_PLAYLIST_TAGS = listOf(
    "国语", "粤语", "英语", "流行", "怀旧", "伤感", "轻音乐", "古风", "民谣", "摇滚"
)

internal val SCENE_STRIP_RIGHT_FADE_COLORS = listOf(Color.Black, Color.Transparent)

/**
 * 精选频道快捷标签跨大类筛选：优先覆盖高频语种/风格/心情标签，不足 8 个时按大类轮询补足，
 * 避免旧版直接 `.take(8)` 导致快捷条全部被首个「场景」大类占据。
 */
internal fun selectBalancedQuickPlaylistTags(
    allTags: List<PlaylistTagItem>,
    limit: Int = 8
): List<PlaylistTagItem> {
    val candidates = allTags.filter { it.id != 0 && it.id != 11292 }
    if (candidates.size <= limit) return candidates
    val chosen = ArrayList<PlaylistTagItem>(limit)
    val usedIds = HashSet<Int>(limit * 2)
    for (name in PREFERRED_QUICK_PLAYLIST_TAGS) {
        if (chosen.size >= limit) break
        val hit = candidates.firstOrNull { it.name == name && it.id !in usedIds }
        if (hit != null) {
            chosen.add(hit)
            usedIds.add(hit.id)
        }
    }
    if (chosen.size < limit) {
        val queues = candidates
            .filter { it.id !in usedIds }
            .groupBy { it.category.ifBlank { "全部" } }
            .values
            .map { ArrayDeque(it) }
        var progressed = true
        while (chosen.size < limit && progressed) {
            progressed = false
            for (q in queues) {
                if (chosen.size >= limit) break
                val next = q.removeFirstOrNull()
                if (next != null && usedIds.add(next.id)) {
                    chosen.add(next)
                    progressed = true
                }
            }
        }
    }
    return chosen
}

internal fun formatSceneContextLine(
    activeScene: SceneCategoryItem?,
    activeSubTag: SceneSubTagItem?,
    playlistCount: Int,
    hasMore: Boolean,
    isLoading: Boolean
): String {
    val prefix = if (activeSubTag != null) {
        when {
            activeSubTag.subtitle.isNotBlank() -> "${activeSubTag.name} · ${activeSubTag.subtitle}"
            activeSubTag.groupName.isNotBlank() -> "${activeSubTag.groupName} / ${activeSubTag.name}"
            !activeScene?.name.isNullOrBlank() -> "${activeScene!!.name} / ${activeSubTag.name}"
            else -> activeSubTag.name
        }
    } else {
        activeScene?.subtitle?.takeIf { it.isNotBlank() }
            ?: activeScene?.name?.takeIf { it.isNotBlank() }
            ?: "按当前氛围挑选歌单"
    }
    val countSuffix = when {
        isLoading && playlistCount == 0 -> "正在加载..."
        playlistCount > 0 && hasMore -> "已加载 ${playlistCount}+ 张"
        playlistCount > 0 -> "共 $playlistCount 张歌单"
        else -> null
    }
    return listOfNotNull(prefix.takeIf { it.isNotBlank() }, countSuffix).joinToString(" · ")
}

@Composable
internal fun AutoLoadMoreEffect(
    listState: LazyListState,
    enabled: Boolean,
    itemCount: Int,
    onLoadMore: () -> Unit
) {
    LaunchedEffect(listState, enabled, itemCount) {
        if (!enabled || itemCount <= 0) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            total > 0 && lastVisible >= (total - 3).coerceAtLeast(0)
        }
            .distinctUntilChanged()
            .collect { nearEnd ->
                if (nearEnd) onLoadMore()
            }
    }
}

/**
 * 独立「灵感歌单」完整浏览页：
 * 1. 「精选」跨大类扁平频道条 + 右侧固定「分类」抽屉 + 上下文计数与锚点排序（最热/推荐/最新）+ 触底无上限分页；
 * 2. 「场景」顶部视觉氛围条 + 右侧固定「专区」封面全览抽屉 + 动态联动副标题 + 清洗分组后的二级分类条/抽屉 + 全覆盖分页与 0ms 本地排序；
 * 3. L1/L2 横滑边界动态覆盖筛选控制条底缘，横向拖动频道/专区/子标签绝不误触切 Tab；
 * 4. 严格零描边无边框美学，局部挂载 `rememberConceptBackdropState()` 驱动实时磨砂回顶按钮。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun InspirationPlaylistScreen(
    viewModel: HomeViewModel,
    initialTabKey: String = DiscoverCurationTab.PLAYLISTS.name,
    initialSceneId: String = "",
    onBack: () -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onSongClick: (Song, List<Song>) -> Unit,
    onSongClickWithSource: ((Song, List<Song>, String) -> Unit)? = null,
    currentSong: Song? = null,
    onSongMoreClick: (Song) -> Unit = {},
    onSearchKeyword: (String) -> Unit = {},
    onSubSheetOpenChanged: (Boolean) -> Unit = {}
) {
    val isDark = LocalIsDarkTheme.current
    val haptic = LocalHapticFeedback.current
    val adaptive = LocalConceptAdaptiveInfo.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val coroutineScope = rememberCoroutineScope()

    val resolvedInitialTab = remember(initialTabKey) { DiscoverCurationTab.fromKey(initialTabKey) }
    val state = rememberDiscoverCurationState(
        viewModel = viewModel,
        initialTab = resolvedInitialTab,
        initialSceneId = initialSceneId,
        isPreviewMode = false
    )

    val playlistAccent = discoverCurationTabAccent(DiscoverCurationTab.PLAYLISTS)
    val sceneAccent = discoverCurationTabAccent(DiscoverCurationTab.SCENES)
    val activeAccent = discoverCurationTabAccent(state.activeTab)

    val activePlaylistTagName = remember(state.playlistTags, state.selectedTagId) {
        state.playlistTags.firstOrNull { it.id == state.selectedTagId }?.name.orEmpty()
    }
    val activeScene = remember(state.sceneCategories, state.selectedSceneId) {
        state.sceneCategories.firstOrNull { it.id == state.selectedSceneId }
            ?: state.sceneCategories.firstOrNull()
    }
    val activeSceneSubTag = remember(state.sceneSubTags, state.selectedSceneSubTagId) {
        if (state.selectedSceneSubTagId > 0) {
            state.sceneSubTags.firstOrNull { it.tagId == state.selectedSceneSubTagId }
        } else {
            null
        }
    }
    val dynamicTopSubtitle = remember(
        state.activeTab,
        state.playlistMode,
        state.selectedTagId,
        activePlaylistTagName,
        activeScene,
        activeSceneSubTag
    ) {
        when (state.activeTab) {
            DiscoverCurationTab.PLAYLISTS -> when (state.playlistMode) {
                "theme" -> "主题策划"
                "effect" -> "高品音效"
                else -> when {
                    state.selectedTagId == 0 -> DiscoverCurationTab.PLAYLISTS.subtitle
                    state.selectedTagId == 11292 -> "Hi-Res"
                    activePlaylistTagName.isNotBlank() -> activePlaylistTagName
                    else -> DiscoverCurationTab.PLAYLISTS.subtitle
                }
            }
            DiscoverCurationTab.SCENES -> when {
                activeScene != null && activeSceneSubTag != null -> {
                    val shortScene = activeScene.name.removeSuffix("专区").ifBlank { activeScene.name }
                    "$shortScene · ${activeSceneSubTag.name}"
                }
                activeScene != null -> activeScene.name
                else -> DiscoverCurationTab.SCENES.subtitle
            }
        }
    }

    val topTabs = remember(playlistAccent, sceneAccent) {
        listOf(
            ConceptCategoryTabItem(
                key = DiscoverCurationTab.PLAYLISTS.name,
                label = DiscoverCurationTab.PLAYLISTS.label,
                accentColor = playlistAccent
            ),
            ConceptCategoryTabItem(
                key = DiscoverCurationTab.SCENES.name,
                label = DiscoverCurationTab.SCENES.label,
                accentColor = sceneAccent
            )
        )
    }

    val playlistListState = rememberLazyListState()
    val sceneListState = rememberLazyListState()
    val activeListState = if (state.activeTab == DiscoverCurationTab.PLAYLISTS) playlistListState else sceneListState

    val isTopBarScrolled by remember(activeListState) {
        derivedStateOf { activeListState.canScrollBackward }
    }
    val showScrollToTop by remember(activeListState) {
        derivedStateOf {
            activeListState.firstVisibleItemIndex > 1 ||
                (activeListState.firstVisibleItemIndex == 1 && activeListState.firstVisibleItemScrollOffset > 140)
        }
    }

    var showTagPicker by remember { mutableStateOf(false) }
    var showScenePicker by remember { mutableStateOf(false) }
    var showSceneSubTagPicker by remember { mutableStateOf(false) }
    var activeThemePlaylist by remember { mutableStateOf<ThemePlaylistItem?>(null) }
    var activeThemeSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var activeThemeLoading by remember { mutableStateOf(false) }
    var isSubSheetDismissing by remember { mutableStateOf(false) }

    LaunchedEffect(showTagPicker, showScenePicker, showSceneSubTagPicker, activeThemePlaylist) {
        if (showTagPicker || showScenePicker || showSceneSubTagPicker || activeThemePlaylist != null) {
            isSubSheetDismissing = false
        }
    }

    val anySubSheetOpen = (showTagPicker || showScenePicker || showSceneSubTagPicker || activeThemePlaylist != null) && !isSubSheetDismissing
    LaunchedEffect(anySubSheetOpen) {
        onSubSheetOpenChanged(anySubSheetOpen)
    }
    DisposableEffect(Unit) {
        onDispose { onSubSheetOpenChanged(false) }
    }

    val playFromSource: (Song, List<Song>, String) -> Unit = { song, list, sourceKey ->
        if (onSongClickWithSource != null) {
            onSongClickWithSource(song, list, sourceKey)
        } else {
            onSongClick(song, list)
        }
    }

    val openThemeSheet: (ThemePlaylistItem) -> Unit = { theme ->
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
    }

    val useTwoPaneScenes = adaptive.isLargeScreenDevice && adaptive.isLandscapeWindow && screenWidthDp >= 720
    val playlistColumns = when {
        screenWidthDp >= 860 -> 5
        adaptive.isLargeScreenDevice || screenWidthDp >= 600 -> 4
        else -> 3
    }
    val sceneGridColumns = when {
        useTwoPaneScenes && screenWidthDp >= 980 -> 4
        useTwoPaneScenes -> 3
        adaptive.isLargeScreenDevice || screenWidthDp >= 600 -> 4
        else -> 3
    }
    val themeColumns = if (adaptive.isLargeScreenDevice || screenWidthDp >= 620) 2 else 1

    val tabsOrder = remember { DiscoverCurationTab.entries }
    val inspirationPagerState = rememberPagerState(
        initialPage = state.activeTab.ordinal,
        pageCount = { tabsOrder.size }
    )
    LaunchedEffect(state.activeTab) {
        val target = state.activeTab.ordinal
        if (inspirationPagerState.currentPage != target && !inspirationPagerState.isScrollInProgress) {
            if (reducedMotion) {
                inspirationPagerState.scrollToPage(target)
            } else {
                inspirationPagerState.animateScrollToPage(
                    page = target,
                    animationSpec = ConceptMotion.categoryContentSpring()
                )
            }
        }
    }
    LaunchedEffect(inspirationPagerState) {
        snapshotFlow { inspirationPagerState.settledPage }
            .distinctUntilChanged()
            .collect { settled ->
                tabsOrder.getOrNull(settled)?.let { tab ->
                    if (tab != state.activeTab) {
                        state.selectTab(tab)
                    }
                }
            }
    }

    val switchAnimMod = rememberDiscoverCurationSwitchModifier(
        switchSeq = state.contentSwitchSeq,
        direction = state.contentSwitchDirection
    )
    val noopControlsBottom: (Float) -> Unit = remember { {} }
    val noopControlsReset: () -> Unit = remember { {} }

    val inspirationBackdropState = rememberConceptBackdropState()
    val orderedSceneIds = remember(state.sceneCategories) { state.sceneCategories.map { it.id } }
    val orderedSubTagIds = remember(state.sceneSubTags) { listOf(0) + state.sceneSubTags.map { it.tagId } }

    Box(modifier = Modifier.fillMaxSize()) {
        ConceptStageBackground(
            modifier = Modifier
                .fillMaxSize()
                .conceptBackdropSource(
                    state = inspirationBackdropState,
                    enabled = showScrollToTop && !anySubSheetOpen
                )
        ) {
            Scaffold(
                containerColor = Color.Transparent,
                topBar = {
                    ConceptScrollAwareTopBarContainer(
                        isScrolled = isTopBarScrolled,
                        showScrolledDivider = false
                    ) {
                        TopAppBar(
                            title = {
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(
                                        text = "灵感歌单",
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 18.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    AnimatedContent(
                                        targetState = dynamicTopSubtitle,
                                        transitionSpec = {
                                            fadeIn(tween(if (reducedMotion) 80 else 160)) togetherWith
                                                fadeOut(tween(if (reducedMotion) 60 else 110))
                                        },
                                        label = "inspirationTopSubtitle"
                                    ) { subtitle ->
                                        Text(
                                            text = "/ $subtitle",
                                            color = activeAccent,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(bottom = 2.dp)
                                        )
                                    }
                                }
                            },
                            navigationIcon = {
                                IconButton(onClick = onBack) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = "返回",
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            },
                            actions = {
                                IconButton(
                                    onClick = { state.triggerManualRefresh() },
                                    enabled = !state.isCurrentTabLoading
                                ) {
                                    ConceptFluidRefreshIcon(
                                        tint = activeAccent,
                                        isRefreshing = state.isCurrentTabLoading,
                                        spinTrigger = state.refreshSpin,
                                        modifier = Modifier.size(19.dp)
                                    )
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
                    // L1 顶部双栏切换（精选 ↔ 场景 · 第一梯队 HorizontalPager 1:1 实时跟手）
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        ConceptSlidingCategoryTabs(
                            tabs = topTabs,
                            selectedKey = tabsOrder.getOrElse(inspirationPagerState.targetPage) { state.activeTab }.name,
                            onSelectTab = { key ->
                                val next = DiscoverCurationTab.fromKey(key)
                                if (next != state.activeTab || inspirationPagerState.currentPage != next.ordinal) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    state.selectTab(next)
                                    coroutineScope.launch {
                                        if (reducedMotion) {
                                            inspirationPagerState.scrollToPage(next.ordinal)
                                        } else {
                                            inspirationPagerState.animateScrollToPage(
                                                page = next.ordinal,
                                                animationSpec = ConceptMotion.categoryContentSpring()
                                            )
                                        }
                                    }
                                }
                            },
                            itemSpacing = 26.dp,
                            fontSize = 14.5.sp,
                            indicatorWidth = 22.dp,
                            scrollable = false,
                            pagerProgressProvider = {
                                (inspirationPagerState.currentPage + inspirationPagerState.currentPageOffsetFraction)
                                    .coerceIn(0f, tabsOrder.lastIndex.toFloat())
                            },
                            modifier = Modifier.padding(bottom = 2.dp)
                        )
                    }
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
                    )

                    val showInlineProgress = when (state.activeTab) {
                        DiscoverCurationTab.PLAYLISTS -> {
                            val hasData = when (state.playlistMode) {
                                "theme" -> state.themePlaylists.isNotEmpty()
                                "effect" -> state.effectPlaylists.isNotEmpty()
                                else -> state.specialPlaylists.isNotEmpty()
                            }
                            state.playlistsLoading && hasData
                        }
                        DiscoverCurationTab.SCENES -> state.scenesLoading && state.scenePlaylists.isNotEmpty()
                    }
                    DiscoverSmoothCollapsibleContainer(expanded = showInlineProgress) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.5.dp),
                            color = activeAccent,
                            trackColor = activeAccent.copy(alpha = 0.14f)
                        )
                    }

                    // L2 内容承载区（HorizontalPager 1:1 实时跟手 + BREEZE_DEPTH 零 FBO 微景深呼吸，内部 LazyRow 自动优先消费横向滚动）
                    HorizontalPager(
                        state = inspirationPagerState,
                        beyondBoundsPageCount = 1,
                        pageSpacing = 12.dp,
                        userScrollEnabled = !useTwoPaneScenes || state.activeTab == DiscoverCurationTab.PLAYLISTS,
                        key = { idx -> tabsOrder.getOrElse(idx) { DiscoverCurationTab.PLAYLISTS }.name },
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                    ) { pageIdx ->
                        val tab = tabsOrder.getOrElse(pageIdx) { DiscoverCurationTab.PLAYLISTS }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .conceptPagerPageMotion(
                                    pagerState = inspirationPagerState,
                                    page = pageIdx,
                                    style = ConceptPagerMotionStyle.BREEZE_DEPTH,
                                    reducedMotion = reducedMotion
                                )
                        ) {
                        when (tab) {
                            DiscoverCurationTab.PLAYLISTS -> {
                                InspirationPlaylistsTabBody(
                                    state = state,
                                    listState = playlistListState,
                                    playlistColumns = playlistColumns,
                                    themeColumns = themeColumns,
                                    accent = playlistAccent,
                                    isDark = isDark,
                                    contentModifier = switchAnimMod,
                                    onControlsBottomChanged = noopControlsBottom,
                                    onControlsDisposed = noopControlsReset,
                                    onOpenPlaylist = onOpenPlaylist,
                                    onOpenTheme = openThemeSheet,
                                    onOpenTagPicker = { showTagPicker = true }
                                )
                            }
                            DiscoverCurationTab.SCENES -> {
                                if (useTwoPaneScenes) {
                                    InspirationScenesMasterDetailBody(
                                        state = state,
                                        listState = sceneListState,
                                        columns = sceneGridColumns,
                                        accent = sceneAccent,
                                        isDark = isDark,
                                        contentModifier = switchAnimMod,
                                        onOpenPlaylist = onOpenPlaylist,
                                        onOpenSubTagPicker = { showSceneSubTagPicker = true }
                                    )
                                } else {
                                    InspirationScenesSinglePaneBody(
                                        state = state,
                                        listState = sceneListState,
                                        columns = sceneGridColumns,
                                        accent = sceneAccent,
                                        isDark = isDark,
                                        contentModifier = switchAnimMod,
                                        onControlsBottomChanged = noopControlsBottom,
                                        onControlsDisposed = noopControlsReset,
                                        onOpenPlaylist = onOpenPlaylist,
                                        onOpenScenePicker = { showScenePicker = true },
                                        onOpenSubTagPicker = { showSceneSubTagPicker = true }
                                    )
                                }
                            }
                        }
                        }
                    }
                }
            }
        }

        FloatingScrollToTopButton(
            visible = showScrollToTop && !anySubSheetOpen,
            accentColor = activeAccent,
            backdropState = inspirationBackdropState,
            onClick = {
                coroutineScope.launch {
                    activeListState.smoothFastScrollToItem(0)
                }
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 18.dp, bottom = 104.dp)
        )
    }

    if (showTagPicker) {
        DiscoverPlaylistTagPickerSheet(
            tags = state.playlistTags,
            selectedTagId = if (state.playlistMode == "special") state.selectedTagId else -1,
            recentTagIds = state.recentTagIds,
            onSelectTag = { chosen ->
                state.selectPlaylistTag(
                    tagId = chosen.id,
                    orderedTagIds = state.playlistTags.map { it.id },
                    recordRecent = chosen.id != 0 && chosen.id != 11292
                )
                coroutineScope.launch { playlistListState.scrollToItem(0) }
            },
            onDismissStart = { isSubSheetDismissing = true },
            onDismiss = { showTagPicker = false }
        )
    }

    if (showScenePicker && state.sceneCategories.isNotEmpty()) {
        DiscoverSceneCategoryPickerSheet(
            scenes = state.sceneCategories,
            selectedSceneId = state.selectedSceneId,
            accent = sceneAccent,
            onSelectScene = { chosen ->
                state.selectSceneCategory(chosen.id, orderedSceneIds)
                coroutineScope.launch { sceneListState.scrollToItem(0) }
            },
            onDismissStart = { isSubSheetDismissing = true },
            onDismiss = { showScenePicker = false }
        )
    }

    if (showSceneSubTagPicker && state.sceneSubTags.isNotEmpty()) {
        DiscoverSceneSubTagPickerSheet(
            sceneName = activeScene?.name.orEmpty(),
            subTags = state.sceneSubTags,
            selectedSubTagId = state.selectedSceneSubTagId,
            hasOfficialAllPool = state.sceneHasOfficialAllPool,
            accent = sceneAccent,
            onSelectSubTag = { chosenId ->
                state.selectSceneSubTag(chosenId, orderedSubTagIds)
                coroutineScope.launch { sceneListState.scrollToItem(0) }
            },
            onDismissStart = { isSubSheetDismissing = true },
            onDismiss = { showSceneSubTagPicker = false }
        )
    }

    val currentThemeSheet = activeThemePlaylist
    if (currentThemeSheet != null) {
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
            onDismissStart = { isSubSheetDismissing = true },
            onDismiss = { activeThemePlaylist = null }
        )
    }
}

/**
 * 独立页「精选」栏主体：
 * - 跨大类均衡频道条（推荐 · 主题 · 音效 · Hi-Res · 热门跨大类标签 + 右侧固定「分类」抽屉按钮，不与左侧胶囊重复同名文案）；
 * - 上下文计数行（支持 `已加载 N / total 张`）+ 一键返回推荐 + 锚点排序菜单（最热 / 推荐 / 最新）；
 * - 3/4/5 列通透歌单画廊 + 自动触底分页追加 / 时段窗优先主题策划卡。
 */
@Composable
internal fun InspirationPlaylistsTabBody(
    state: DiscoverCurationState,
    listState: LazyListState,
    playlistColumns: Int,
    themeColumns: Int,
    accent: Color,
    isDark: Boolean,
    contentModifier: Modifier,
    onControlsBottomChanged: (Float) -> Unit,
    onControlsDisposed: () -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onOpenTheme: (ThemePlaylistItem) -> Unit,
    onOpenTagPicker: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    val quickChannels = remember(state.playlistTags, state.selectedTagId, state.playlistMode) {
        val list = ArrayList<InspirationQuickChannel>(14)
        list.add(InspirationQuickChannel(key = "special:0", label = "推荐", mode = "special", tagId = 0))
        list.add(InspirationQuickChannel(key = "theme", label = "主题", mode = "theme"))
        list.add(InspirationQuickChannel(key = "effect", label = "音效", mode = "effect"))
        list.add(InspirationQuickChannel(key = "special:11292", label = "Hi-Res", mode = "special", tagId = 11292))

        val balancedExtras = selectBalancedQuickPlaylistTags(state.playlistTags, limit = 8)
        val activeDeepTag = if (state.playlistMode == "special" && state.selectedTagId != 0 && state.selectedTagId != 11292) {
            state.playlistTags.firstOrNull { it.id == state.selectedTagId }
        } else {
            null
        }
        if (activeDeepTag != null && balancedExtras.none { it.id == activeDeepTag.id }) {
            list.add(
                InspirationQuickChannel(
                    key = "special:${activeDeepTag.id}",
                    label = activeDeepTag.name,
                    mode = "special",
                    tagId = activeDeepTag.id
                )
            )
        }
        balancedExtras.forEach { tag ->
            list.add(
                InspirationQuickChannel(
                    key = "special:${tag.id}",
                    label = tag.name,
                    mode = "special",
                    tagId = tag.id
                )
            )
        }
        list
    }

    val activeChannelKey = when (state.playlistMode) {
        "theme" -> "theme"
        "effect" -> "effect"
        else -> "special:${state.selectedTagId}"
    }
    val orderedChannelKeys = remember(quickChannels) { quickChannels.map { it.key } }
    val selectedTagName = remember(state.playlistTags, state.selectedTagId) {
        state.playlistTags.firstOrNull { it.id == state.selectedTagId }?.name.orEmpty()
    }
    val isDeepTagSelected = state.playlistMode == "special" &&
        state.selectedTagId != 0 &&
        state.selectedTagId != 11292 &&
        selectedTagName.isNotBlank()

    val orderedThemes = remember(state.themePlaylists) {
        sortThemePlaylistsForTimeOfDay(state.themePlaylists)
    }

    val activePlaylists = if (state.playlistMode == "effect") state.effectPlaylists else state.specialPlaylists
    val activeHasMore = if (state.playlistMode == "effect") state.effectHasMore else state.specialHasMore
    val activeTotalCount = if (state.playlistMode == "effect") state.effectTotalCount else state.specialTotalCount

    fun formatPlaylistCountSuffix(loaded: Int, total: Int, hasMore: Boolean, loading: Boolean): String? = when {
        loading && loaded == 0 -> "正在加载..."
        loaded > 0 && total > loaded -> "已加载 $loaded / $total 张"
        loaded > 0 && hasMore -> "已加载 ${loaded}+ 张"
        loaded > 0 -> "共 $loaded 张歌单"
        else -> null
    }

    val contextLabel = when (state.playlistMode) {
        "theme" -> if (orderedThemes.isNotEmpty()) "主题策划 · 优先当前时段 · 共 ${orderedThemes.size} 个" else "主题策划 · 适配此刻氛围"
        "effect" -> listOfNotNull(
            "高品音效",
            formatPlaylistCountSuffix(state.effectPlaylists.size, state.effectTotalCount, state.effectHasMore, state.playlistsLoading)
        ).joinToString(" · ")
        else -> {
            val base = when {
                state.selectedTagId == 0 -> "官方精选推荐"
                state.selectedTagId == 11292 -> "Hi-Res 高解析"
                selectedTagName.isNotBlank() -> "分类「$selectedTagName」"
                else -> "精选歌单"
            }
            listOfNotNull(
                base,
                formatPlaylistCountSuffix(state.specialPlaylists.size, state.specialTotalCount, state.specialHasMore, state.playlistsLoading)
            ).joinToString(" · ")
        }
    }

    val showResetToRec = state.playlistMode != "special" || state.selectedTagId != 0
    val showSortMenu = state.playlistMode == "special"

    AutoLoadMoreEffect(
        listState = listState,
        enabled = state.playlistMode != "theme" &&
            activeHasMore &&
            !state.playlistsLoading &&
            !state.playlistsLoadingMore &&
            !state.playlistsLoadMoreFailed,
        itemCount = activePlaylists.size,
        onLoadMore = { state.requestLoadMorePlaylists() }
    )

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .widthIn(max = 1080.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 12.dp,
                bottom = 124.dp
            )
        ) {
            // 1. 扁平化单层频道条 + 右侧固定全部分类按钮（底缘同步写入 L1/L2 横滑边界，避免边缘滑切一级 Tab）
            item(key = "inspiration_channel_strip", contentType = "inspiration_channel_strip") {
                DisposableEffect(Unit) {
                    onDispose { onControlsDisposed() }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onPlaced { coords ->
                            onControlsBottomChanged(coords.positionInRoot().y + coords.size.height)
                        }
                        .padding(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    DiscoverCurationChipRow(
                        options = quickChannels.map { it.key to it.label },
                        selectedKey = activeChannelKey,
                        accent = accent,
                        isDark = isDark,
                        onSelect = { nextKey ->
                            val target = quickChannels.firstOrNull { it.key == nextKey } ?: return@DiscoverCurationChipRow
                            val prevIdx = orderedChannelKeys.indexOf(activeChannelKey).coerceAtLeast(0)
                            val nextIdx = orderedChannelKeys.indexOf(nextKey).coerceAtLeast(0)
                            val dir = if (nextIdx >= prevIdx) 1 else -1
                            when (target.mode) {
                                "theme", "effect" -> state.selectPlaylistMode(target.mode, dir)
                                else -> state.selectPlaylistTag(
                                    tagId = target.tagId,
                                    orderedTagIds = quickChannels.filter { it.mode == "special" }.map { it.tagId },
                                    recordRecent = target.tagId != 0 && target.tagId != 11292
                                )
                            }
                            coroutineScope.launch { listState.scrollToItem(0) }
                        },
                        trailingContent = {
                            val shape = RoundedCornerShape(13.dp)
                            Surface(
                                shape = shape,
                                color = accent.copy(alpha = if (isDark) 0.18f else 0.12f),
                                shadowElevation = 0.dp,
                                modifier = Modifier
                                    .heightIn(min = 36.dp)
                                    .softCardClickable(shape = shape) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onOpenTagPicker()
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.GridView,
                                        contentDescription = "全部分类",
                                        tint = accent,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "分类",
                                        fontSize = 12.2.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = accent,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    if (isDeepTagSelected) {
                                        Box(
                                            modifier = Modifier
                                                .size(5.5.dp)
                                                .clip(CircleShape)
                                                .background(accent)
                                        )
                                    }
                                }
                            }
                        }
                    )

                    // 上下文计数行 + 返回推荐 + 精选排序菜单（最热 / 推荐 / 最新）
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = contextLabel,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                fontFeatureSettings = "tnum"
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (showResetToRec) {
                                Text(
                                    text = "返回推荐",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accent,
                                    modifier = Modifier
                                        .softClickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            state.selectPlaylistTag(0, listOf(0), recordRecent = false)
                                            coroutineScope.launch { listState.scrollToItem(0) }
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                )
                            }
                            if (showSortMenu) {
                                CurationSortAnchorButton(
                                    options = CURATION_PLAYLIST_SORTS.map { it.first.toString() to it.second },
                                    selectedKey = state.playlistSort.toString(),
                                    accent = accent,
                                    isDark = isDark,
                                    onSelect = { rawSort ->
                                        val nextSort = rawSort.toIntOrNull() ?: 1
                                        state.selectPlaylistSort(nextSort)
                                        coroutineScope.launch { listState.scrollToItem(0) }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // 2. 内容网格区
            when (state.playlistMode) {
                "theme" -> {
                    when {
                        state.playlistsLoading && orderedThemes.isEmpty() -> {
                            item(key = "standalone_loading_theme", contentType = "placeholder") {
                                DiscoverCurationLoadingPlaceholder(accent = accent, modifier = contentModifier)
                            }
                        }
                        orderedThemes.isEmpty() -> {
                            item(key = "standalone_empty_theme", contentType = "placeholder") {
                                DiscoverCurationEmptyPlaceholder(
                                    message = "暂未获取到主题歌单",
                                    accent = accent,
                                    onRetry = { state.triggerManualRefresh() },
                                    modifier = contentModifier
                                )
                            }
                        }
                        else -> {
                            val themeRows = orderedThemes.chunked(themeColumns)
                            itemsIndexed(
                                items = themeRows,
                                key = { rowIdx, row -> "standalone_theme_${rowIdx}_${row.firstOrNull()?.id.orEmpty()}" },
                                contentType = { _, _ -> "theme_row" }
                            ) { _, rowItems ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(contentModifier)
                                        .padding(bottom = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    rowItems.forEach { theme ->
                                        DiscoverThemePlaylistCard(
                                            theme = theme,
                                            onClick = { onOpenTheme(theme) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(themeColumns - rowItems.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
                else -> {
                    val modeKey = state.playlistMode
                    when {
                        state.playlistsLoading && activePlaylists.isEmpty() -> {
                            item(key = "standalone_loading_$modeKey", contentType = "placeholder") {
                                DiscoverCurationLoadingPlaceholder(accent = accent, modifier = contentModifier)
                            }
                        }
                        activePlaylists.isEmpty() -> {
                            item(key = "standalone_empty_$modeKey", contentType = "placeholder") {
                                val emptyMsg = when {
                                    state.playlistsLoadFailed -> "网络繁忙，歌单加载失败"
                                    modeKey == "effect" -> "暂未获取到音效歌单"
                                    else -> "当前分类暂无歌单"
                                }
                                DiscoverCurationEmptyPlaceholder(
                                    message = emptyMsg,
                                    accent = accent,
                                    actionLabel = if (state.playlistsLoadFailed || !showResetToRec) "重新加载" else "查看推荐歌单",
                                    onRetry = {
                                        if (state.playlistsLoadFailed || !showResetToRec) {
                                            state.triggerManualRefresh()
                                        } else {
                                            state.selectPlaylistTag(0, listOf(0), recordRecent = false)
                                        }
                                    },
                                    modifier = contentModifier
                                )
                            }
                        }
                        else -> {
                            val rows = activePlaylists.chunked(playlistColumns)
                            itemsIndexed(
                                items = rows,
                                key = { rowIdx, row ->
                                    "standalone_pl_${modeKey}_${state.selectedTagId}_${state.playlistSort}_${rowIdx}_${row.firstOrNull()?.id.orEmpty()}"
                                },
                                contentType = { _, _ -> "playlist_row" }
                            ) { _, rowItems ->
                                DiscoverCurationPlaylistGridRow(
                                    rowItems = rowItems,
                                    columns = playlistColumns,
                                    onOpenPlaylist = onOpenPlaylist,
                                    modifier = contentModifier
                                )
                            }
                            item(
                                key = "standalone_pl_footer_${modeKey}_${state.selectedTagId}_${state.playlistSort}",
                                contentType = "load_more_footer"
                            ) {
                                DiscoverCurationLoadMoreFooter(
                                    loadingMore = state.playlistsLoadingMore,
                                    hasMore = activeHasMore,
                                    failed = state.playlistsLoadMoreFailed,
                                    loadedCount = activePlaylists.size,
                                    totalCount = activeTotalCount,
                                    accent = accent,
                                    onLoadMore = { state.requestLoadMorePlaylists() }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

