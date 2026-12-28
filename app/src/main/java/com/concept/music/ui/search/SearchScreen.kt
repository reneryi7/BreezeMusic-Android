package com.concept.music.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import com.concept.music.data.kugou.SearchSongVersionGroup
import com.concept.music.data.model.*
import com.concept.music.ui.components.AudioMatchEntryIconButton
import com.concept.music.ui.components.FloatingScrollToTopButton
import com.concept.music.ui.components.smoothFastScrollToItem
import com.concept.music.ui.theme.ConceptAmberAccent
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPagerMotionStyle
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalGlobalOverlayCoversNavContent
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.conceptBackdropSource
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptPagerPageMotion
import com.concept.music.ui.theme.rememberConceptBackdropState
import com.concept.music.ui.theme.softRowClickable
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.SearchViewModel

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun SearchScreen(
    viewModel: SearchViewModel,
    onBack: () -> Unit = {},
    onSongClick: (Song, List<Song>) -> Unit,
    onAlbumClick: (String) -> Unit = {},
    onPlaylistClick: (String) -> Unit = {},
    onArtistClick: (String) -> Unit = {},
    onRecognizeClick: () -> Unit = {},
    currentSong: Song? = null,
    onSongMoreClick: (Song) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val adaptiveInfo = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
    val isEn = com.concept.music.util.LocalIsEnglishUi.current
    val cardColor = conceptFloatingCardColor()

    val query by viewModel.query.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val searchHistory by viewModel.searchHistory.collectAsStateWithLifecycle()
    val hotKeywords by viewModel.hotKeywords.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        viewModel.ensureInitialized()
        if (hotKeywords.isEmpty()) {
            viewModel.loadHotKeywords()
        }
    }
    val suggestions by viewModel.suggestions.collectAsStateWithLifecycle()
    val hasSearched by viewModel.hasSearched.collectAsStateWithLifecycle()
    val lastSearchedKeyword by viewModel.lastSearchedKeyword.collectAsStateWithLifecycle()

    val complexResult by viewModel.complexResult.collectAsStateWithLifecycle()
    val songResults by viewModel.songResults.collectAsStateWithLifecycle()
    val artistResults by viewModel.artistResults.collectAsStateWithLifecycle()
    val albumResults by viewModel.albumResults.collectAsStateWithLifecycle()
    val playlistResults by viewModel.playlistResults.collectAsStateWithLifecycle()
    val complexSongGroups by viewModel.complexSongGroups.collectAsStateWithLifecycle()
    val songTabGroups by viewModel.songTabGroups.collectAsStateWithLifecycle()
    val expandedVersionSongKeys by viewModel.expandedVersionSongKeys.collectAsStateWithLifecycle()

    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val loadingMore by viewModel.loadingMore.collectAsStateWithLifecycle()
    val hasMore by viewModel.hasMore.collectAsStateWithLifecycle()

    val keyboardController = LocalSoftwareKeyboardController.current
    val complexListState = rememberLazyListState()
    val songListState = rememberLazyListState()
    val artistListState = rememberLazyListState()
    val albumListState = rememberLazyListState()
    val playlistListState = rememberLazyListState()
    val guideListState = rememberLazyListState()
    val activeListState = when (selectedTab) {
        SearchTab.SONG -> songListState
        SearchTab.ARTIST -> artistListState
        SearchTab.ALBUM -> albumListState
        SearchTab.PLAYLIST -> playlistListState
        SearchTab.COMPLEX -> complexListState
    }
    val currentOnBack by rememberUpdatedState(onBack)
    val currentSuggestions by rememberUpdatedState(suggestions)
    val currentHasSearched by rememberUpdatedState(hasSearched)
    val currentQuery by rememberUpdatedState(query)

    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current
    BackHandler(enabled = !isCoveredByGlobalOverlay) {
        if (suggestions.isNotEmpty() && !hasSearched) {
            viewModel.dismissSuggestions()
        } else if (hasSearched || query.isNotEmpty()) {
            viewModel.clearQuery()
        } else {
            viewModel.resetTabToDefault()
            onBack()
        }
    }

    var edgeDragStartX by remember { mutableFloatStateOf(-1f) }

    // 高提前量无感分页触发器：单曲栏在距底 16 首（或过半）时即提前消费/拉取下一页，
    // 配合 ViewModel 后台双页预取缓冲池，高速下滑浏览彻底告别“滑到底卡住等转圈”
    val shouldLoadMore by remember(activeListState, selectedTab) {
        derivedStateOf {
            val layoutInfo = activeListState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            if (totalItems <= 0) return@derivedStateOf false
            val prefetchMargin = when (selectedTab) {
                SearchTab.SONG -> 16
                else -> 8
            }
            val triggerIndex = (totalItems - prefetchMargin).coerceAtLeast(totalItems / 2)
            lastVisibleIndex >= triggerIndex
        }
    }

    LaunchedEffect(selectedTab, hasMore, songResults.size) {
        if (selectedTab == SearchTab.SONG && hasMore && songResults.isNotEmpty()) {
            viewModel.ensureNextSongPagePrefetched()
        }
    }

    val activeResultCount = when (selectedTab) {
        SearchTab.SONG -> songResults.size
        SearchTab.ARTIST -> artistResults.size
        SearchTab.ALBUM -> albumResults.size
        SearchTab.PLAYLIST -> playlistResults.size
        SearchTab.COMPLEX -> 0
    }

    LaunchedEffect(shouldLoadMore, hasMore, loadingMore, loading, selectedTab, activeResultCount) {
        if (shouldLoadMore && hasMore && !loadingMore && !loading && selectedTab != SearchTab.COMPLEX) {
            viewModel.loadMore()
        }
    }

    val searchScope = rememberCoroutineScope()
    val showSongSearchScrollTop by remember(hasSearched, selectedTab, songResults.size, songTabGroups.size) {
        derivedStateOf {
            hasSearched && selectedTab == SearchTab.SONG &&
                (songTabGroups.isNotEmpty() || songResults.isNotEmpty()) && (
                songListState.firstVisibleItemIndex > 2 ||
                    (songListState.firstVisibleItemIndex == 2 && songListState.firstVisibleItemScrollOffset > 100)
                )
        }
    }
    val searchBackdropState = rememberConceptBackdropState()

    Box(modifier = modifier.fillMaxSize()) {
    ConceptStageBackground(
        modifier = Modifier
            .fillMaxSize()
            .conceptBackdropSource(
                state = searchBackdropState,
                enabled = showSongSearchScrollTop
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .pointerInput(Unit) {
                    val edgeTriggerMaxPx = 40.dp.toPx()
                    val swipeDistanceThresholdPx = 150f
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            edgeDragStartX = if (offset.x in 0f..edgeTriggerMaxPx) offset.x else -1f
                        },
                        onDragEnd = { edgeDragStartX = -1f },
                        onDragCancel = { edgeDragStartX = -1f },
                        onHorizontalDrag = { change, dragAmount ->
                            if (edgeDragStartX >= 0f && dragAmount > 0f) {
                                if (change.position.x - edgeDragStartX > swipeDistanceThresholdPx) {
                                    // 立即复位为 -1f，杜绝下一帧二次命中导致直接退出整个搜索页
                                    edgeDragStartX = -1f
                                    if (currentSuggestions.isNotEmpty() && !currentHasSearched) {
                                        viewModel.dismissSuggestions()
                                    } else if (currentHasSearched || currentQuery.isNotEmpty()) {
                                        viewModel.clearQuery()
                                    } else {
                                        viewModel.resetTabToDefault()
                                        currentOnBack()
                                    }
                                }
                            }
                        }
                    )
                }
        ) {
            // 顶部无边框搜索输入胶囊（全程与舞台背景一致不做底色加深；搜索结果页由下方分类栏细线自然分隔，避免双线割裂）
            val showSearchTabs = hasSearched && query.isNotEmpty()
            val isSearchTopBarScrolled by remember(showSearchTabs, guideListState) {
                derivedStateOf { !showSearchTabs && guideListState.canScrollBackward }
            }
            com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer(
                isScrolled = isSearchTopBarScrolled,
                showScrolledDivider = !showSearchTabs
            ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = viewModel::onQueryChange,
                    placeholder = {
                        Text(
                            text = if (isEn) "Search songs, artists, albums..." else "搜索歌曲、歌手、专辑、歌词或酷狗链接...",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    singleLine = true,
                    shape = CircleShape,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "搜索",
                            tint = ConceptPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = viewModel::clearQuery) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "清空",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ConceptPrimary,
                        unfocusedBorderColor = Color.Transparent,
                        focusedContainerColor = cardColor,
                        unfocusedContainerColor = cardColor,
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            keyboardController?.hide()
                            viewModel.search()
                        }
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                )

                AudioMatchEntryIconButton(
                    onClick = {
                        keyboardController?.hide()
                        onRecognizeClick()
                    },
                    containerSize = 50.dp,
                    iconSize = 24.dp
                )
            }
            }

            // 开放式极简分类导航栏（综合 / 单曲 / 歌手 / 专辑 / 歌单 · HorizontalPager 1:1 实时跟手）
            val searchReducedMotion = LocalReducedMotionEnabled.current
            val searchDensity = LocalDensity.current
            val searchPagerScope = rememberCoroutineScope()
            val searchTabsOrder = SearchTab.entries
            val searchPagerState = rememberPagerState(
                initialPage = selectedTab.ordinal,
                pageCount = { searchTabsOrder.size }
            )
            LaunchedEffect(selectedTab) {
                val target = selectedTab.ordinal
                if (searchPagerState.currentPage != target && !searchPagerState.isScrollInProgress) {
                    if (searchReducedMotion) {
                        searchPagerState.scrollToPage(target)
                    } else {
                        searchPagerState.animateScrollToPage(
                            page = target,
                            animationSpec = ConceptMotion.categoryContentSpring()
                        )
                    }
                }
            }
            LaunchedEffect(searchPagerState) {
                snapshotFlow { searchPagerState.settledPage }
                    .distinctUntilChanged()
                    .collect { settled ->
                        searchTabsOrder.getOrNull(settled)?.let { tab ->
                            if (tab != selectedTab) {
                                viewModel.selectTab(tab)
                            }
                        }
                    }
            }

            if (hasSearched && query.isNotEmpty()) {
                val searchTabItems = remember(isEn) {
                    searchTabsOrder.map { tab ->
                        val tabAccent = when (tab) {
                            SearchTab.COMPLEX -> ConceptPrimary
                            SearchTab.SONG -> ConceptMintAccent
                            SearchTab.ARTIST -> ConceptPrimary
                            SearchTab.ALBUM -> ConceptAmberAccent
                            SearchTab.PLAYLIST -> ConceptVioletAccent
                        }
                        val tabLabel = if (isEn) {
                            when (tab) {
                                SearchTab.COMPLEX -> "All"
                                SearchTab.SONG -> "Songs"
                                SearchTab.ARTIST -> "Artists"
                                SearchTab.ALBUM -> "Albums"
                                SearchTab.PLAYLIST -> "Playlists"
                            }
                        } else tab.label
                        ConceptCategoryTabItem(
                            key = tab.name,
                            label = tabLabel,
                            accentColor = tabAccent
                        )
                    }
                }
                Column(modifier = Modifier.fillMaxWidth()) {
                    ConceptSlidingCategoryTabs(
                        tabs = searchTabItems,
                        selectedKey = searchTabsOrder.getOrElse(searchPagerState.targetPage) { selectedTab }.name,
                        onSelectTab = { name ->
                            val targetTab = runCatching { SearchTab.valueOf(name) }.getOrNull() ?: return@ConceptSlidingCategoryTabs
                            viewModel.selectTab(targetTab)
                            searchPagerScope.launch {
                                if (searchReducedMotion) {
                                    searchPagerState.scrollToPage(targetTab.ordinal)
                                } else {
                                    searchPagerState.animateScrollToPage(
                                        page = targetTab.ordinal,
                                        animationSpec = ConceptMotion.categoryContentSpring()
                                    )
                                }
                            }
                        },
                        itemSpacing = 18.dp,
                        fontSize = 14.5.sp,
                        indicatorWidth = 20.dp,
                        scrollable = true,
                        pagerProgressProvider = {
                            (searchPagerState.currentPage + searchPagerState.currentPageOffsetFraction)
                                .coerceIn(0f, searchTabsOrder.lastIndex.toFloat())
                        },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                    )
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                    )
                }
            }

            val searchStageState = when {
                suggestions.isNotEmpty() && !hasSearched -> 0
                loading -> 1
                hasSearched && query.isNotEmpty() -> 2
                else -> 3
            }
            Box(modifier = Modifier.fillMaxSize()) {
                androidx.compose.animation.Crossfade(
                    targetState = searchStageState,
                    animationSpec = tween(durationMillis = 200),
                    label = "searchStageStateCrossfade"
                ) { stage ->
                when (stage) {
                    // 1. 输入联想实时浮层
                    0 -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background)
                        ) {
                            itemsIndexed(
                                items = suggestions,
                                key = { idx, text -> "search_sug_${text}_$idx" },
                                contentType = { _, _ -> "search_suggestion" }
                            ) { _, text ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .softRowClickable {
                                            keyboardController?.hide()
                                            viewModel.search(text)
                                        }
                                        .padding(horizontal = 20.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Search,
                                        contentDescription = null,
                                        tint = ConceptPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(14.dp))
                                    Text(
                                        text = text,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    )
                                }
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
                                )
                            }
                        }
                    }

                    // 2. 搜索中状态
                    1 -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(
                                    color = ConceptPrimary,
                                    strokeWidth = 3.dp,
                                    modifier = Modifier.size(34.dp)
                                )
                                Spacer(modifier = Modifier.height(14.dp))
                                Text(
                                    text = if (isEn) "Searching..." else "正在检索曲库...",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                )
                            }
                        }
                    }

                    // 3. 搜索结果展示（第一梯队 HorizontalPager 1:1 实时跟手 + BREEZE_DEPTH 微景深呼吸 + 首栏右滑清空返回）
                    2 -> {
                        val displayKw = lastSearchedKeyword.ifBlank { query }
                        val clearEdgeThresholdPx = remember(searchDensity) { with(searchDensity) { 78.dp.toPx() } }
                        val searchEdgeClearConnection = remember(searchPagerState, clearEdgeThresholdPx) {
                            object : NestedScrollConnection {
                                private var rightOverscrollPx = 0f
                                private var triggered = false

                                override fun onPostScroll(
                                    consumed: Offset,
                                    available: Offset,
                                    source: NestedScrollSource
                                ): Offset {
                                    if (source == NestedScrollSource.Drag &&
                                        searchPagerState.currentPage == 0 &&
                                        searchPagerState.currentPageOffsetFraction <= 0.001f
                                    ) {
                                        if (available.x > 0f && !triggered) {
                                            rightOverscrollPx += available.x
                                            if (rightOverscrollPx >= clearEdgeThresholdPx) {
                                                triggered = true
                                                rightOverscrollPx = 0f
                                                viewModel.clearQuery()
                                            }
                                        } else if (available.x < 0f) {
                                            rightOverscrollPx = 0f
                                        }
                                    } else {
                                        rightOverscrollPx = 0f
                                    }
                                    return Offset.Zero
                                }

                                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                                    rightOverscrollPx = 0f
                                    triggered = false
                                    return Velocity.Zero
                                }
                            }
                        }
                        HorizontalPager(
                            state = searchPagerState,
                            beyondBoundsPageCount = 1,
                            pageSpacing = 12.dp,
                            key = { idx -> searchTabsOrder.getOrElse(idx) { SearchTab.COMPLEX }.name },
                            modifier = Modifier
                                .fillMaxSize()
                                .clipToBounds()
                                .nestedScroll(searchEdgeClearConnection)
                        ) { pageIdx ->
                            val activeTab = searchTabsOrder.getOrElse(pageIdx) { SearchTab.COMPLEX }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .conceptPagerPageMotion(
                                        pagerState = searchPagerState,
                                        page = pageIdx,
                                        style = ConceptPagerMotionStyle.BREEZE_DEPTH,
                                        reducedMotion = searchReducedMotion
                                    )
                            ) {
                            when (activeTab) {
                                SearchTab.COMPLEX -> {
                                    val isComplexEmpty = complexResult.songs.isEmpty() &&
                                        complexResult.artists.isEmpty() &&
                                        complexResult.albums.isEmpty() &&
                                        complexResult.playlists.isEmpty()
                                    if (isComplexEmpty) {
                                        EmptySearchState(message = if (isEn) "No results for \"$displayKw\"" else "未找到“$displayKw”的相关结果")
                                    } else {
                                        ComplexSearchResultView(
                                            result = complexResult,
                                            songGroups = complexSongGroups,
                                            expandedVersionKeys = expandedVersionSongKeys,
                                            onToggleVersionsExpand = viewModel::toggleSongVersionsExpanded,
                                            keyword = displayKw,
                                            currentSong = currentSong,
                                            onSongClick = onSongClick,
                                            onSongMoreClick = onSongMoreClick,
                                            onAlbumClick = onAlbumClick,
                                            onPlaylistClick = onPlaylistClick,
                                            onArtistClick = onArtistClick,
                                            onSelectTab = { viewModel.selectTab(it) },
                                            listState = complexListState
                                        )
                                    }
                                }
                                SearchTab.SONG -> {
                                    val effectiveGroups = remember(songTabGroups, songResults) {
                                        val raw = songTabGroups.ifEmpty {
                                            songResults.map { SearchSongVersionGroup(primary = it, versions = emptyList()) }
                                        }
                                        raw.distinctBy { "${it.primary.id}_${it.primary.hash}" }
                                    }
                                    if (effectiveGroups.isEmpty()) {
                                        EmptySearchState(message = if (isEn) "No songs found for \"$displayKw\"" else "未找到“$displayKw”的相关单曲")
                                    } else {
                                        val latestSongResults by rememberUpdatedState(songResults)
                                        val latestSongResultsProvider = remember { { latestSongResults } }
                                        Box(modifier = Modifier.fillMaxSize()) {
                                            LazyColumn(
                                                state = songListState,
                                                modifier = Modifier.fillMaxSize(),
                                                contentPadding = PaddingValues(bottom = 112.dp)
                                            ) {
                                                if (adaptiveInfo.useTwoColumnSongOrCardGrid) {
                                                    val groupPairs = effectiveGroups.mapIndexed { idx, g -> idx to g }.chunked(2)
                                                    itemsIndexed(
                                                        items = groupPairs,
                                                        key = { pIdx, pair -> "search_song_pair_${pair.first().second.primary.id}_$pIdx" },
                                                        contentType = { _, _ -> "song_pair_row" }
                                                    ) { _, pair ->
                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = 12.dp),
                                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            pair.forEach { (index, group) ->
                                                                val gKey = viewModel.songGroupKey(group.primary)
                                                                Box(modifier = Modifier.weight(1f)) {
                                                                    SearchExpandableSongGroupRow(
                                                                        group = group,
                                                                        orderIndex = index + 1,
                                                                        isExpanded = gKey in expandedVersionSongKeys,
                                                                        onToggleExpand = { viewModel.toggleSongVersionsExpanded(gKey) },
                                                                        currentSong = currentSong,
                                                                        allContextSongsProvider = latestSongResultsProvider,
                                                                        highlightKeyword = displayKw,
                                                                        onSongClick = onSongClick,
                                                                        onSongMoreClick = onSongMoreClick
                                                                    )
                                                                }
                                                            }
                                                            if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                                        }
                                                    }
                                                } else {
                                                    itemsIndexed(
                                                        items = effectiveGroups,
                                                        key = { _, g -> "search_song_${g.primary.id}_${g.primary.hash}" },
                                                        contentType = { _, _ -> "song_group_row" }
                                                    ) { index, group ->
                                                        val gKey = viewModel.songGroupKey(group.primary)
                                                        SearchExpandableSongGroupRow(
                                                            group = group,
                                                            orderIndex = index + 1,
                                                            isExpanded = gKey in expandedVersionSongKeys,
                                                            onToggleExpand = { viewModel.toggleSongVersionsExpanded(gKey) },
                                                            currentSong = currentSong,
                                                            allContextSongsProvider = latestSongResultsProvider,
                                                            highlightKeyword = displayKw,
                                                            onSongClick = onSongClick,
                                                            onSongMoreClick = onSongMoreClick
                                                        )
                                                    }
                                                }
                                                if (loadingMore) {
                                                    item(key = "search_song_loading_footer", contentType = "loading_footer") {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                                                            horizontalArrangement = Arrangement.Center,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            CircularProgressIndicator(
                                                                color = ConceptPrimary,
                                                                strokeWidth = 2.2.dp,
                                                                modifier = Modifier.size(18.dp)
                                                            )
                                                            Spacer(modifier = Modifier.width(8.dp))
                                                            Text(
                                                                text = if (isEn) "Loading more..." else "正在加载更多单曲...",
                                                                style = MaterialTheme.typography.labelMedium,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                SearchTab.ARTIST -> {
                                    if (artistResults.isEmpty()) {
                                        EmptySearchState(message = if (isEn) "No artists found for \"$displayKw\"" else "未找到“$displayKw”的相关歌手")
                                    } else {
                                        LazyColumn(
                                            state = artistListState,
                                            modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                                        ) {
                                            if (adaptiveInfo.useTwoColumnSongOrCardGrid) {
                                                val pairs = artistResults.chunked(2)
                                                itemsIndexed(
                                                    items = pairs,
                                                    key = { idx, pair -> "search_artist_pair_${pair.first().id}_$idx" },
                                                    contentType = { _, _ -> "artist_pair" }
                                                ) { _, pair ->
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                                                    ) {
                                                        pair.forEach { artist ->
                                                            Box(modifier = Modifier.weight(1f)) {
                                                                ArtistSearchCard(artist = artist, onClick = { onArtistClick(artist.id) })
                                                            }
                                                        }
                                                        if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                                    }
                                                }
                                            } else {
                                                itemsIndexed(
                                                    items = artistResults,
                                                    key = { idx, artist -> "search_artist_${artist.id}_$idx" },
                                                    contentType = { _, _ -> "artist_card" }
                                                ) { _, artist ->
                                                    ArtistSearchCard(artist = artist, onClick = { onArtistClick(artist.id) })
                                                }
                                            }
                                            if (loadingMore) {
                                                item {
                                                    Box(
                                                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        CircularProgressIndicator(color = ConceptPrimary, modifier = Modifier.size(24.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                SearchTab.ALBUM -> {
                                    if (albumResults.isEmpty()) {
                                        EmptySearchState(message = if (isEn) "No albums found for \"$displayKw\"" else "未找到“$displayKw”的相关专辑")
                                    } else {
                                        LazyColumn(
                                            state = albumListState,
                                            modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                                        ) {
                                            if (adaptiveInfo.useTwoColumnSongOrCardGrid) {
                                                val pairs = albumResults.chunked(2)
                                                itemsIndexed(
                                                    items = pairs,
                                                    key = { idx, pair -> "search_album_pair_${pair.first().id}_$idx" },
                                                    contentType = { _, _ -> "album_pair" }
                                                ) { _, pair ->
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                                                    ) {
                                                        pair.forEach { album ->
                                                            Box(modifier = Modifier.weight(1f)) {
                                                                AlbumCardItem(album = album, onClick = { onAlbumClick(album.id) })
                                                            }
                                                        }
                                                        if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                                    }
                                                }
                                            } else {
                                                itemsIndexed(
                                                    items = albumResults,
                                                    key = { idx, album -> "search_album_${album.id}_$idx" },
                                                    contentType = { _, _ -> "album_card" }
                                                ) { _, album ->
                                                    AlbumCardItem(album = album, onClick = { onAlbumClick(album.id) })
                                                }
                                            }
                                            if (loadingMore) {
                                                item {
                                                    Box(
                                                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        CircularProgressIndicator(color = ConceptAmberAccent, modifier = Modifier.size(24.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                SearchTab.PLAYLIST -> {
                                    if (playlistResults.isEmpty()) {
                                        EmptySearchState(message = if (isEn) "No playlists found for \"$displayKw\"" else "未找到“$displayKw”的相关歌单")
                                    } else {
                                        LazyColumn(
                                            state = playlistListState,
                                            modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                                        ) {
                                            if (adaptiveInfo.useTwoColumnSongOrCardGrid) {
                                                val pairs = playlistResults.chunked(2)
                                                itemsIndexed(
                                                    items = pairs,
                                                    key = { idx, pair -> "search_pl_pair_${pair.first().id}_$idx" },
                                                    contentType = { _, _ -> "playlist_pair" }
                                                ) { _, pair ->
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                                                    ) {
                                                        pair.forEach { playlist ->
                                                            Box(modifier = Modifier.weight(1f)) {
                                                                PlaylistSearchCard(playlist = playlist, onClick = { onPlaylistClick(playlist.id) })
                                                            }
                                                        }
                                                        if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                                    }
                                                }
                                            } else {
                                                itemsIndexed(
                                                    items = playlistResults,
                                                    key = { idx, playlist -> "search_pl_${playlist.id}_$idx" },
                                                    contentType = { _, _ -> "playlist_card" }
                                                ) { _, playlist ->
                                                    PlaylistSearchCard(playlist = playlist, onClick = { onPlaylistClick(playlist.id) })
                                                }
                                            }
                                            if (loadingMore) {
                                                item {
                                                    Box(
                                                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        CircularProgressIndicator(color = ConceptVioletAccent, modifier = Modifier.size(24.dp))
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

                    // 4. 搜索历史与热搜引导页
                    else -> {
                        LazyColumn(
                            state = guideListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(20.dp)
                        ) {
                            if (searchHistory.isNotEmpty()) {
                                item {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (isEn) "Recent Searches" else "搜索历史",
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        )
                                        IconButton(onClick = viewModel::clearHistory) {
                                            Icon(
                                                imageVector = Icons.Rounded.DeleteOutline,
                                                contentDescription = "清空历史",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }

                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 10.dp)
                                    ) {
                                        searchHistory.forEach { hist ->
                                            Surface(
                                                color = cardColor,
                                                shape = RoundedCornerShape(16.dp),
                                                shadowElevation = 0.dp,
                                                modifier = Modifier.clip(RoundedCornerShape(16.dp))
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
                                                ) {
                                                    Text(
                                                        text = hist,
                                                        style = MaterialTheme.typography.bodySmall.copy(
                                                            color = MaterialTheme.colorScheme.onSurface
                                                        ),
                                                        modifier = Modifier
                                                            .softClickable {
                                                                keyboardController?.hide()
                                                                viewModel.search(hist)
                                                            }
                                                            .padding(vertical = 5.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(2.dp))
                                                    Box(
                                                        modifier = Modifier
                                                            .size(26.dp)
                                                            .softClickable { viewModel.removeHistoryItem(hist) },
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Close,
                                                            contentDescription = "删除",
                                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            modifier = Modifier.size(13.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (hotKeywords.isNotEmpty()) {
                                item {
                                    Text(
                                        text = if (isEn) "Trending" else "热门搜索",
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 10.dp)
                                    ) {
                                        hotKeywords.take(15).forEachIndexed { idx, kw ->
                                            Surface(
                                                color = cardColor,
                                                shape = RoundedCornerShape(16.dp),
                                                shadowElevation = 0.dp,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(16.dp))
                                                    .softClickable {
                                                        keyboardController?.hide()
                                                        viewModel.search(kw)
                                                    }
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                                ) {
                                                    if (idx < 3) {
                                                        Text(
                                                            text = "${idx + 1}",
                                                            style = MaterialTheme.typography.labelSmall.copy(
                                                                color = ConceptPrimary,
                                                                fontWeight = FontWeight.ExtraBold
                                                            ),
                                                            modifier = Modifier.padding(end = 5.dp)
                                                        )
                                                    }
                                                    Text(
                                                        text = kw,
                                                        style = MaterialTheme.typography.bodySmall.copy(
                                                            color = MaterialTheme.colorScheme.onSurface
                                                        )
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
        }
    }

    FloatingScrollToTopButton(
        visible = showSongSearchScrollTop,
        backdropState = searchBackdropState,
        onClick = {
            searchScope.launch {
                songListState.smoothFastScrollToItem(0)
            }
        },
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .navigationBarsPadding()
            .padding(end = 18.dp, bottom = 104.dp)
    )
    }
}
