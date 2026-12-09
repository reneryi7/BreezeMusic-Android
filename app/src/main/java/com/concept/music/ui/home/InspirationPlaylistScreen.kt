package com.concept.music.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.DiscoverCurationTab
import com.concept.music.data.model.SceneCategoryItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.ThemePlaylistItem
import com.concept.music.ui.components.ConceptAnchoredPopup
import com.concept.music.ui.components.ConceptPopupMenuItemRow
import com.concept.music.ui.components.FloatingScrollToTopButton
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.smoothFastScrollToItem
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.categoryL2SwipeHost
import com.concept.music.ui.theme.conceptBackdropSource
import com.concept.music.ui.theme.conceptCategoryContentTransition
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.rememberCategoryL2SwipeController
import com.concept.music.ui.theme.rememberConceptBackdropState
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.launch

private data class InspirationQuickChannel(
    val key: String,
    val label: String,
    val mode: String,
    val tagId: Int = 0
)

/**
 * 独立「灵感歌单」完整浏览页（简单、直觉、人性化）：
 * 1. 「精选」扁平化单层频道条：将「推荐 · 主题 · 音效 · Hi-Res · 热门标签」与右侧固定「分类」抽屉合为一行，
 *    彻底告别三层嵌套筛选，点一次即达目标内容；
 * 2. 「场景」视觉氛围优先：手机端以带缩略封面的横向场景条 + 单行细分标签 + 锚点排序菜单呈现；
 *    平板横屏自动升级为左侧场景导航栏 + 右侧沉浸歌单画廊的双栏 Master-Detail 布局；
 * 3. 全页严格零描边无框编辑态美学，局部挂载 `rememberConceptBackdropState()` 驱动实时磨砂回顶按钮。
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    var activeThemePlaylist by remember { mutableStateOf<ThemePlaylistItem?>(null) }
    var activeThemeSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var activeThemeLoading by remember { mutableStateOf(false) }
    var isSubSheetDismissing by remember { mutableStateOf(false) }

    LaunchedEffect(showTagPicker, activeThemePlaylist) {
        if (showTagPicker || activeThemePlaylist != null) {
            isSubSheetDismissing = false
        }
    }

    val anySubSheetOpen = (showTagPicker || activeThemePlaylist != null) && !isSubSheetDismissing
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
    val l2SwipeController = rememberCategoryL2SwipeController()
    val switchAnimMod = rememberDiscoverCurationSwitchModifier(
        switchSeq = state.contentSwitchSeq,
        direction = state.contentSwitchDirection
    )
    val contentL2Mod = l2SwipeController
        .l2ContentVisualModifier(reducedMotion)
        .then(switchAnimMod)

    val inspirationBackdropState = rememberConceptBackdropState()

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
                    ConceptScrollAwareTopBarContainer(isScrolled = isTopBarScrolled) {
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
                                    Text(
                                        text = "/ ${state.activeTab.subtitle}",
                                        color = activeAccent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(bottom = 2.dp)
                                    )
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
                    // L1 顶部双栏切换（精选 ↔ 场景）
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        ConceptSlidingCategoryTabs(
                            tabs = topTabs,
                            selectedKey = state.activeTab.name,
                            onSelectTab = { key ->
                                val next = DiscoverCurationTab.fromKey(key)
                                if (next != state.activeTab) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    state.selectTab(next)
                                }
                            },
                            itemSpacing = 26.dp,
                            fontSize = 14.5.sp,
                            indicatorWidth = 22.dp,
                            scrollable = false,
                            modifier = Modifier
                                .padding(bottom = 2.dp)
                                .then(l2SwipeController.markL1BoundaryBottom())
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

                    // L2 内容承载区（支持流畅横滑切换「精选 ↔ 场景」）
                    AnimatedContent(
                        targetState = state.activeTab,
                        transitionSpec = {
                            val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                            conceptCategoryContentTransition(dir)
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .categoryL2SwipeHost(
                                controller = l2SwipeController,
                                currentIndex = state.activeTab.ordinal,
                                itemCount = tabsOrder.size,
                                enabled = !useTwoPaneScenes || state.activeTab == DiscoverCurationTab.PLAYLISTS,
                                onSelectIndex = { nextIdx ->
                                    tabsOrder.getOrNull(nextIdx)?.let { nextTab ->
                                        state.selectTab(nextTab)
                                    }
                                }
                            ),
                        label = "inspirationStandaloneTabContent"
                    ) { tab ->
                        when (tab) {
                            DiscoverCurationTab.PLAYLISTS -> {
                                InspirationPlaylistsTabBody(
                                    state = state,
                                    listState = playlistListState,
                                    playlistColumns = playlistColumns,
                                    themeColumns = themeColumns,
                                    accent = playlistAccent,
                                    isDark = isDark,
                                    contentModifier = contentL2Mod,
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
                                        onOpenPlaylist = onOpenPlaylist
                                    )
                                } else {
                                    InspirationScenesSinglePaneBody(
                                        state = state,
                                        listState = sceneListState,
                                        columns = sceneGridColumns,
                                        accent = sceneAccent,
                                        isDark = isDark,
                                        contentModifier = contentL2Mod,
                                        onOpenPlaylist = onOpenPlaylist
                                    )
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
                state.selectPlaylistTag(chosen.id, state.playlistTags.map { it.id })
                coroutineScope.launch { playlistListState.scrollToItem(0) }
            },
            onDismissStart = { isSubSheetDismissing = true },
            onDismiss = { showTagPicker = false }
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
 * - 单层扁平化频道条（推荐 · 主题 · 音效 · Hi-Res · 热门标签 + 右侧固定「分类」入口），一步直达无嵌套；
 * - 极简上下文说明条 + 3/4/5 列通透歌单画廊 / 时段感知主题精选卡。
 */
@Composable
private fun InspirationPlaylistsTabBody(
    state: DiscoverCurationState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    playlistColumns: Int,
    themeColumns: Int,
    accent: Color,
    isDark: Boolean,
    contentModifier: Modifier,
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

        val popularExtras = state.playlistTags
            .filter { it.id != 0 && it.id != 11292 }
            .take(8)
        val activeDeepTag = if (state.playlistMode == "special" && state.selectedTagId != 0 && state.selectedTagId != 11292) {
            state.playlistTags.firstOrNull { it.id == state.selectedTagId }
        } else {
            null
        }
        if (activeDeepTag != null && popularExtras.none { it.id == activeDeepTag.id }) {
            list.add(
                InspirationQuickChannel(
                    key = "special:${activeDeepTag.id}",
                    label = activeDeepTag.name,
                    mode = "special",
                    tagId = activeDeepTag.id
                )
            )
        }
        popularExtras.forEach { tag ->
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

    val contextLabel = when (state.playlistMode) {
        "theme" -> if (orderedThemes.isNotEmpty()) "主题策划 · 按当前时段推荐 · ${orderedThemes.size} 个主题" else "主题策划 · 适配此刻氛围"
        "effect" -> if (state.effectPlaylists.isNotEmpty()) "高品音效 · ${state.effectPlaylists.size} 张歌单" else "高品音效歌单"
        else -> when {
            state.selectedTagId == 0 ->
                if (state.specialPlaylists.isNotEmpty()) "官方精选推荐 · ${state.specialPlaylists.size} 张歌单" else "官方精选推荐"
            state.selectedTagId == 11292 ->
                if (state.specialPlaylists.isNotEmpty()) "Hi-Res 高解析歌单 · ${state.specialPlaylists.size} 张" else "Hi-Res 高解析歌单"
            selectedTagName.isNotBlank() ->
                if (state.specialPlaylists.isNotEmpty()) "分类「$selectedTagName」· ${state.specialPlaylists.size} 张歌单" else "分类「$selectedTagName」"
            else -> "精选歌单"
        }
    }

    val showResetToRec = state.playlistMode != "special" || state.selectedTagId != 0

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
            // 1. 扁平化单层频道条 + 右侧固定全部分类按钮
            item(key = "inspiration_channel_strip", contentType = "inspiration_channel_strip") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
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
                        },
                        trailingContent = {
                            val shape = RoundedCornerShape(13.dp)
                            Surface(
                                shape = shape,
                                color = accent.copy(alpha = if (isDark) 0.18f else 0.12f),
                                shadowElevation = 0.dp,
                                modifier = Modifier.softCardClickable(shape = shape) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onOpenTagPicker()
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.5.dp),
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
                                        text = if (isDeepTagSelected) selectedTagName else "分类",
                                        fontSize = 12.2.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = accent,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    )

                    // 极简上下文提示行（含一键返回推荐）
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
                        if (showResetToRec) {
                            Spacer(modifier = Modifier.width(8.dp))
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
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                            )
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
                    val playlists = if (state.playlistMode == "effect") state.effectPlaylists else state.specialPlaylists
                    val modeKey = state.playlistMode
                    when {
                        state.playlistsLoading && playlists.isEmpty() -> {
                            item(key = "standalone_loading_$modeKey", contentType = "placeholder") {
                                DiscoverCurationLoadingPlaceholder(accent = accent, modifier = contentModifier)
                            }
                        }
                        playlists.isEmpty() -> {
                            item(key = "standalone_empty_$modeKey", contentType = "placeholder") {
                                DiscoverCurationEmptyPlaceholder(
                                    message = if (modeKey == "effect") "暂未获取到音效歌单" else "当前分类暂无歌单",
                                    accent = accent,
                                    actionLabel = if (showResetToRec) "查看推荐歌单" else "重新加载",
                                    onRetry = {
                                        if (showResetToRec) {
                                            state.selectPlaylistTag(0, listOf(0), recordRecent = false)
                                        } else {
                                            state.triggerManualRefresh()
                                        }
                                    },
                                    modifier = contentModifier
                                )
                            }
                        }
                        else -> {
                            val rows = playlists.chunked(playlistColumns)
                            itemsIndexed(
                                items = rows,
                                key = { rowIdx, row ->
                                    "standalone_pl_${modeKey}_${state.selectedTagId}_${rowIdx}_${row.firstOrNull()?.id.orEmpty()}"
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
                        }
                    }
                }
            }
        }
    }
}

/**
 * 独立页「场景」单栏主体（手机 / 平板竖屏）：
 * - 顶部带缩略封面的直观场景胶囊条（自动滚至当前场景）；
 * - 活跃场景简介 + 锚点排序菜单（最热/推荐/最新）+ 平滑折叠细分标签行；
 * - 3–4 列通透歌单画廊，空态提供一键回退至该场景全部歌单。
 */
@Composable
private fun InspirationScenesSinglePaneBody(
    state: DiscoverCurationState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    columns: Int,
    accent: Color,
    isDark: Boolean,
    contentModifier: Modifier,
    onOpenPlaylist: (String) -> Unit
) {
    val activeScene = remember(state.sceneCategories, state.selectedSceneId) {
        state.sceneCategories.firstOrNull { it.id == state.selectedSceneId }
            ?: state.sceneCategories.firstOrNull()
    }
    val orderedSceneIds = remember(state.sceneCategories) { state.sceneCategories.map { it.id } }
    val orderedSubTagIds = remember(state.sceneSubTags) { listOf(0) + state.sceneSubTags.map { it.tagId } }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .widthIn(max = 1000.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 12.dp,
                bottom = 124.dp
            )
        ) {
            // 1. 视觉场景横向条 + 场景上下文与排序 + 细分标签
            item(key = "inspiration_scene_controls", contentType = "inspiration_scene_controls") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (state.sceneCategories.isNotEmpty()) {
                        SceneVisualHorizontalStrip(
                            scenes = state.sceneCategories,
                            selectedSceneId = state.selectedSceneId,
                            accent = accent,
                            isDark = isDark,
                            onSelectScene = { sceneId ->
                                state.selectSceneCategory(sceneId, orderedSceneIds)
                            }
                        )
                    }

                    SceneContextAndSortHeader(
                        activeScene = activeScene,
                        playlistCount = state.scenePlaylists.size,
                        sortKey = state.sceneSortKey,
                        accent = accent,
                        isDark = isDark,
                        onSelectSort = { state.selectSceneSort(it) }
                    )

                    DiscoverSmoothCollapsibleContainer(
                        expanded = state.sceneCategories.isNotEmpty() && state.sceneSubTags.isNotEmpty()
                    ) {
                        DiscoverCurationChipRow(
                            options = listOf("0" to "全部") + state.sceneSubTags.map { it.tagId.toString() to it.name },
                            selectedKey = state.selectedSceneSubTagId.toString(),
                            accent = accent,
                            isDark = isDark,
                            onSelect = { rawTagId ->
                                val chosen = rawTagId.toIntOrNull() ?: 0
                                state.selectSceneSubTag(chosen, orderedSubTagIds)
                            }
                        )
                    }
                }
            }

            // 2. 场景歌单画廊
            val playlists = state.scenePlaylists
            when {
                state.scenesLoading && playlists.isEmpty() -> {
                    item(key = "standalone_loading_scenes", contentType = "placeholder") {
                        DiscoverCurationLoadingPlaceholder(accent = accent, modifier = contentModifier)
                    }
                }
                playlists.isEmpty() -> {
                    item(key = "standalone_empty_scenes", contentType = "placeholder") {
                        val hasSubFilter = state.selectedSceneSubTagId > 0
                        DiscoverCurationEmptyPlaceholder(
                            message = if (hasSubFilter) "该细分标签下暂无歌单" else "当前场景暂无推荐歌单",
                            accent = accent,
                            actionLabel = if (hasSubFilter) "查看该场景全部歌单" else "重新加载",
                            onRetry = {
                                if (hasSubFilter) {
                                    state.selectSceneSubTag(0, orderedSubTagIds)
                                } else {
                                    state.triggerManualRefresh()
                                }
                            },
                            modifier = contentModifier
                        )
                    }
                }
                else -> {
                    val rows = playlists.chunked(columns)
                    itemsIndexed(
                        items = rows,
                        key = { rowIdx, row ->
                            "standalone_scene_${state.selectedSceneId}_${state.selectedSceneSubTagId}_${state.sceneSortKey}_${rowIdx}_${row.firstOrNull()?.id.orEmpty()}"
                        },
                        contentType = { _, _ -> "playlist_row" }
                    ) { _, rowItems ->
                        DiscoverCurationPlaylistGridRow(
                            rowItems = rowItems,
                            columns = columns,
                            onOpenPlaylist = onOpenPlaylist,
                            modifier = contentModifier
                        )
                    }
                }
            }
        }
    }
}

/**
 * 独立页「场景」双栏 Master-Detail 主体（平板横屏大视野）：
 * - 左侧固定 220dp 沉浸场景导航栏（封面缩略图 + 场景名称 + 氛围简介）；
 * - 右侧独立滚动区（当前场景抬头 + 排序菜单 + 细分标签 + 3–4 列歌单画廊）。
 */
@Composable
private fun InspirationScenesMasterDetailBody(
    state: DiscoverCurationState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    columns: Int,
    accent: Color,
    isDark: Boolean,
    contentModifier: Modifier,
    onOpenPlaylist: (String) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val railListState = rememberLazyListState()
    val orderedSceneIds = remember(state.sceneCategories) { state.sceneCategories.map { it.id } }
    val orderedSubTagIds = remember(state.sceneSubTags) { listOf(0) + state.sceneSubTags.map { it.tagId } }
    val activeScene = remember(state.sceneCategories, state.selectedSceneId) {
        state.sceneCategories.firstOrNull { it.id == state.selectedSceneId }
            ?: state.sceneCategories.firstOrNull()
    }

    val selectedRailIdx = remember(state.sceneCategories, state.selectedSceneId) {
        state.sceneCategories.indexOfFirst { it.id == state.selectedSceneId }
    }
    LaunchedEffect(selectedRailIdx) {
        if (selectedRailIdx >= 0) {
            runCatching { railListState.animateScrollToItem((selectedRailIdx - 1).coerceAtLeast(0)) }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // 左侧固定场景导览栏
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = conceptFloatingCardColor(),
            shadowElevation = 0.dp,
            modifier = Modifier
                .width(224.dp)
                .fillMaxHeight()
                .padding(bottom = 96.dp)
        ) {
            LazyColumn(
                state = railListState,
                contentPadding = PaddingValues(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(
                    items = state.sceneCategories,
                    key = { "rail_scene_${it.id}" },
                    contentType = { "rail_scene" }
                ) { scene ->
                    val selected = scene.id == state.selectedSceneId
                    val itemBg by animateColorAsState(
                        targetValue = if (selected) accent.copy(alpha = if (isDark) 0.20f else 0.13f) else Color.Transparent,
                        animationSpec = tween(durationMillis = 180),
                        label = "sceneRailBg_${scene.id}"
                    )
                    val coverModel = rememberOptimizedAsyncImageModel(scene.coverUrl, sizePx = 120, targetCdnSize = "150")
                    val fallbackBrush = remember(scene.name) {
                        Brush.linearGradient(sceneAtmosphereGradientColors(scene.name))
                    }
                    val shape = RoundedCornerShape(16.dp)
                    Surface(
                        shape = shape,
                        color = itemBg,
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .softCardClickable(shape = shape) {
                                if (!selected) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    state.selectSceneCategory(scene.id, orderedSceneIds)
                                    coroutineScope.launch { listState.scrollToItem(0) }
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(fallbackBrush),
                                contentAlignment = Alignment.Center
                            ) {
                                if (coverModel != null) {
                                    AsyncImage(
                                        model = coverModel,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        filterQuality = FilterQuality.Low,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Headphones,
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.8f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = scene.name,
                                    fontSize = 13.5.sp,
                                    fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (scene.subtitle.isNotBlank()) {
                                    Text(
                                        text = scene.subtitle,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 右侧主歌单画廊
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            contentPadding = PaddingValues(bottom = 124.dp)
        ) {
            item(key = "master_detail_scene_header", contentType = "scene_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SceneContextAndSortHeader(
                        activeScene = activeScene,
                        playlistCount = state.scenePlaylists.size,
                        sortKey = state.sceneSortKey,
                        accent = accent,
                        isDark = isDark,
                        showSceneTitle = true,
                        onSelectSort = { state.selectSceneSort(it) }
                    )
                    DiscoverSmoothCollapsibleContainer(
                        expanded = state.sceneSubTags.isNotEmpty()
                    ) {
                        DiscoverCurationChipRow(
                            options = listOf("0" to "全部") + state.sceneSubTags.map { it.tagId.toString() to it.name },
                            selectedKey = state.selectedSceneSubTagId.toString(),
                            accent = accent,
                            isDark = isDark,
                            onSelect = { rawTagId ->
                                val chosen = rawTagId.toIntOrNull() ?: 0
                                state.selectSceneSubTag(chosen, orderedSubTagIds)
                            }
                        )
                    }
                }
            }

            val playlists = state.scenePlaylists
            when {
                state.scenesLoading && playlists.isEmpty() -> {
                    item(key = "md_loading_scenes", contentType = "placeholder") {
                        DiscoverCurationLoadingPlaceholder(accent = accent, modifier = contentModifier)
                    }
                }
                playlists.isEmpty() -> {
                    item(key = "md_empty_scenes", contentType = "placeholder") {
                        val hasSubFilter = state.selectedSceneSubTagId > 0
                        DiscoverCurationEmptyPlaceholder(
                            message = if (hasSubFilter) "该细分标签下暂无歌单" else "当前场景暂无推荐歌单",
                            accent = accent,
                            actionLabel = if (hasSubFilter) "查看该场景全部歌单" else "重新加载",
                            onRetry = {
                                if (hasSubFilter) {
                                    state.selectSceneSubTag(0, orderedSubTagIds)
                                } else {
                                    state.triggerManualRefresh()
                                }
                            },
                            modifier = contentModifier
                        )
                    }
                }
                else -> {
                    val rows = playlists.chunked(columns)
                    itemsIndexed(
                        items = rows,
                        key = { rowIdx, row ->
                            "md_scene_${state.selectedSceneId}_${state.selectedSceneSubTagId}_${state.sceneSortKey}_${rowIdx}_${row.firstOrNull()?.id.orEmpty()}"
                        },
                        contentType = { _, _ -> "playlist_row" }
                    ) { _, rowItems ->
                        DiscoverCurationPlaylistGridRow(
                            rowItems = rowItems,
                            columns = columns,
                            onOpenPlaylist = onOpenPlaylist,
                            modifier = contentModifier
                        )
                    }
                }
            }
        }
    }
}

/**
 * 手机端带迷你缩略封面的横向场景选择器（视觉锚点直观，选中项自动滚入视口）
 */
@Composable
private fun SceneVisualHorizontalStrip(
    scenes: List<SceneCategoryItem>,
    selectedSceneId: String,
    accent: Color,
    isDark: Boolean,
    onSelectScene: (String) -> Unit
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val haptic = LocalHapticFeedback.current
    val rowState = rememberLazyListState()
    val selectedIdx = remember(scenes, selectedSceneId) {
        scenes.indexOfFirst { it.id == selectedSceneId }
    }

    LaunchedEffect(selectedIdx) {
        if (selectedIdx >= 0) {
            val visible = rowState.layoutInfo.visibleItemsInfo
            val isFullyVisible = visible.any {
                it.index == selectedIdx &&
                    it.offset >= 0 &&
                    it.offset + it.size <= rowState.layoutInfo.viewportEndOffset
            }
            if (!isFullyVisible) {
                runCatching { rowState.animateScrollToItem((selectedIdx - 1).coerceAtLeast(0)) }
            }
        }
    }

    LazyRow(
        state = rowState,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        items(
            items = scenes,
            key = { "scene_visual_${it.id}" },
            contentType = { "scene_visual_pill" }
        ) { scene ->
            val selected = scene.id == selectedSceneId
            val bgColor by animateColorAsState(
                targetValue = if (selected) accent.copy(alpha = if (isDark) 0.22f else 0.14f) else conceptElevatedSurfaceColor(),
                animationSpec = tween(durationMillis = if (reducedMotion) 80 else 180),
                label = "scenePillBg_${scene.id}"
            )
            val textColor by animateColorAsState(
                targetValue = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                animationSpec = tween(durationMillis = if (reducedMotion) 80 else 180),
                label = "scenePillText_${scene.id}"
            )
            val coverModel = rememberOptimizedAsyncImageModel(scene.coverUrl, sizePx = 88, targetCdnSize = "150")
            val fallbackBrush = remember(scene.name) {
                Brush.linearGradient(sceneAtmosphereGradientColors(scene.name))
            }
            val shape = RoundedCornerShape(18.dp)

            Surface(
                shape = shape,
                color = bgColor,
                shadowElevation = 0.dp,
                modifier = Modifier.softCardClickable(shape = shape) {
                    if (!selected) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelectScene(scene.id)
                    }
                }
            ) {
                Row(
                    modifier = Modifier.padding(start = 5.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(fallbackBrush),
                        contentAlignment = Alignment.Center
                    ) {
                        if (coverModel != null) {
                            AsyncImage(
                                model = coverModel,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                filterQuality = FilterQuality.Low,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Headphones,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                    Text(
                        text = scene.name,
                        fontSize = 12.6.sp,
                        fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                        color = textColor,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun SceneContextAndSortHeader(
    activeScene: SceneCategoryItem?,
    playlistCount: Int,
    sortKey: String,
    accent: Color,
    isDark: Boolean,
    showSceneTitle: Boolean = false,
    onSelectSort: (String) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var showSortPopup by remember { mutableStateOf(false) }
    val activeSortLabel = remember(sortKey) {
        CURATION_SCENE_SORTS.firstOrNull { it.first == sortKey }?.second ?: "最热"
    }
    val sortChevronRotation by animateFloatAsState(
        targetValue = if (showSortPopup) 180f else 0f,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "standaloneSceneSortChevron"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            if (showSceneTitle && activeScene != null) {
                Text(
                    text = activeScene.name,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 17.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            val desc = listOfNotNull(
                activeScene?.subtitle?.takeIf { it.isNotBlank() },
                playlistCount.takeIf { it > 0 }?.let { "${it} 张歌单" }
            ).joinToString(" · ").ifBlank { "按当前氛围挑选歌单" }
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 12.sp,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Box {
            val shape = RoundedCornerShape(13.dp)
            Surface(
                shape = shape,
                color = accent.copy(alpha = if (isDark) 0.18f else 0.12f),
                shadowElevation = 0.dp,
                modifier = Modifier.softCardClickable(shape = shape) {
                    showSortPopup = !showSortPopup
                }
            ) {
                Row(
                    modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = activeSortLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        maxLines = 1,
                        softWrap = false
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "排序",
                        tint = accent,
                        modifier = Modifier
                            .size(15.dp)
                            .graphicsLayer { rotationZ = sortChevronRotation }
                    )
                }
            }
            ConceptAnchoredPopup(
                expanded = showSortPopup,
                onDismissRequest = { showSortPopup = false },
                width = 124.dp,
                alignment = Alignment.TopEnd,
                anchorOffsetY = 34.dp,
                cornerRadius = 16.dp
            ) { requestAnimatedDismiss ->
                Column(modifier = Modifier.padding(6.dp)) {
                    CURATION_SCENE_SORTS.forEach { (key, label) ->
                        val isCur = key == sortKey
                        ConceptPopupMenuItemRow(
                            text = label,
                            icon = if (isCur) Icons.Rounded.Check else null,
                            tint = if (isCur) accent else MaterialTheme.colorScheme.onSurface,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectSort(key)
                                requestAnimatedDismiss(null)
                            }
                        )
                    }
                }
            }
        }
    }
}
