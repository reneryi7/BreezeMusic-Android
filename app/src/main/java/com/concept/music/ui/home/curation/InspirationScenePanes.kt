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


/**
 * 独立页「场景」单栏主体（手机 / 平板竖屏）：
 * - 顶部带缩略封面的横向场景条 + 右侧对称「专区」封面全览抽屉入口；
 * - 随二级分类即时联动的上下文小字 + 一键回「全部」 + 锚点排序菜单（0ms 本地瞬时重排）；
 * - 清洗后的细分标签行（超过 4 个时右侧固定分组抽屉展开按钮）+ 3–4 列通透歌单画廊 + 自动触底分页。
 */
@Composable
internal fun InspirationScenesSinglePaneBody(
    state: DiscoverCurationState,
    listState: LazyListState,
    columns: Int,
    accent: Color,
    isDark: Boolean,
    contentModifier: Modifier,
    onControlsBottomChanged: (Float) -> Unit,
    onControlsDisposed: () -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onOpenScenePicker: () -> Unit,
    onOpenSubTagPicker: () -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val activeScene = remember(state.sceneCategories, state.selectedSceneId) {
        state.sceneCategories.firstOrNull { it.id == state.selectedSceneId }
            ?: state.sceneCategories.firstOrNull()
    }
    val activeSubTag = remember(state.sceneSubTags, state.selectedSceneSubTagId) {
        if (state.selectedSceneSubTagId > 0) {
            state.sceneSubTags.firstOrNull { it.tagId == state.selectedSceneSubTagId }
        } else {
            null
        }
    }
    val orderedSceneIds = remember(state.sceneCategories) { state.sceneCategories.map { it.id } }
    val orderedSubTagIds = remember(state.sceneSubTags) { listOf(0) + state.sceneSubTags.map { it.tagId } }
    val playlists = state.scenePlaylists

    AutoLoadMoreEffect(
        listState = listState,
        enabled = state.sceneHasMore &&
            !state.scenesLoading &&
            !state.scenesLoadingMore &&
            !state.scenesLoadMoreFailed,
        itemCount = playlists.size,
        onLoadMore = { state.requestLoadMoreScenes() }
    )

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
            // 1. 视觉场景横向条 + 专区全览按钮 + 动态联动上下文与排序 + 细分标签行与分组展开按钮
            item(key = "inspiration_scene_controls", contentType = "inspiration_scene_controls") {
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
                    if (state.sceneCategories.isNotEmpty()) {
                        SceneVisualHorizontalStrip(
                            scenes = state.sceneCategories,
                            selectedSceneId = state.selectedSceneId,
                            accent = accent,
                            isDark = isDark,
                            onSelectScene = { sceneId ->
                                state.selectSceneCategory(sceneId, orderedSceneIds)
                                coroutineScope.launch { listState.scrollToItem(0) }
                            },
                            onOpenScenePicker = onOpenScenePicker
                        )
                    }

                    SceneContextAndSortHeader(
                        activeScene = activeScene,
                        activeSubTag = activeSubTag,
                        playlistCount = playlists.size,
                        hasMore = state.sceneHasMore,
                        isLoading = state.scenesLoading,
                        sortKey = state.sceneSortKey,
                        accent = accent,
                        isDark = isDark,
                        onSelectSort = { nextSort ->
                            state.selectSceneSort(nextSort)
                            coroutineScope.launch { listState.scrollToItem(0) }
                        },
                        onResetSubTag = if (activeSubTag != null) {
                            {
                                state.selectSceneSubTag(0, orderedSubTagIds)
                                coroutineScope.launch { listState.scrollToItem(0) }
                            }
                        } else {
                            null
                        }
                    )

                    DiscoverSmoothCollapsibleContainer(
                        expanded = state.sceneCategories.isNotEmpty() && state.sceneSubTags.isNotEmpty()
                    ) {
                        DiscoverCurationChipRow(
                            options = listOf("0" to "全部") + state.sceneSubTags.map { it.tagId.toString() to it.chipLabel },
                            selectedKey = state.selectedSceneSubTagId.toString(),
                            accent = accent,
                            isDark = isDark,
                            onSelect = { rawTagId ->
                                val chosen = rawTagId.toIntOrNull() ?: 0
                                state.selectSceneSubTag(chosen, orderedSubTagIds)
                                coroutineScope.launch { listState.scrollToItem(0) }
                            },
                            trailingContent = if (state.sceneSubTags.size > 4) {
                                {
                                    SceneSubTagExpandButton(
                                        hasActiveFilter = state.selectedSceneSubTagId > 0,
                                        accent = accent,
                                        isDark = isDark,
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onOpenSubTagPicker()
                                        }
                                    )
                                }
                            } else {
                                null
                            }
                        )
                    }
                }
            }

            // 2. 场景歌单画廊
            when {
                state.scenesLoading && playlists.isEmpty() -> {
                    item(key = "standalone_loading_scenes", contentType = "placeholder") {
                        DiscoverCurationLoadingPlaceholder(accent = accent, modifier = contentModifier)
                    }
                }
                playlists.isEmpty() -> {
                    item(key = "standalone_empty_scenes", contentType = "placeholder") {
                        val hasSubFilter = state.selectedSceneSubTagId > 0
                        val msg = when {
                            state.scenesLoadFailed -> "网络繁忙，场景歌单加载失败"
                            hasSubFilter -> "该细分分类下暂无歌单"
                            else -> "当前场景暂无推荐歌单"
                        }
                        DiscoverCurationEmptyPlaceholder(
                            message = msg,
                            accent = accent,
                            actionLabel = if (!state.scenesLoadFailed && hasSubFilter) "查看该场景全部歌单" else "重新加载",
                            onRetry = {
                                if (!state.scenesLoadFailed && hasSubFilter) {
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
                    item(
                        key = "standalone_scene_footer_${state.selectedSceneId}_${state.selectedSceneSubTagId}",
                        contentType = "load_more_footer"
                    ) {
                        DiscoverCurationLoadMoreFooter(
                            loadingMore = state.scenesLoadingMore,
                            hasMore = state.sceneHasMore,
                            failed = state.scenesLoadMoreFailed,
                            loadedCount = playlists.size,
                            accent = accent,
                            onLoadMore = { state.requestLoadMoreScenes() }
                        )
                    }
                }
            }
        }
    }
}

/**
 * 独立页「场景」双栏 Master-Detail 主体（平板横屏大视野）：
 * - 左侧固定 224dp 沉浸场景导航栏（真实官方封面缩略图 + 场景名称 + 氛围简介）；
 * - 右侧独立滚动区（动态联动抬头 + 排序菜单 + 清洗分组细分标签 + 3–4 列歌单画廊 + 自动触底分页）。
 */
@Composable
internal fun InspirationScenesMasterDetailBody(
    state: DiscoverCurationState,
    listState: LazyListState,
    columns: Int,
    accent: Color,
    isDark: Boolean,
    contentModifier: Modifier,
    onOpenPlaylist: (String) -> Unit,
    onOpenSubTagPicker: () -> Unit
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
    val activeSubTag = remember(state.sceneSubTags, state.selectedSceneSubTagId) {
        if (state.selectedSceneSubTagId > 0) {
            state.sceneSubTags.firstOrNull { it.tagId == state.selectedSceneSubTagId }
        } else {
            null
        }
    }
    val playlists = state.scenePlaylists

    AutoLoadMoreEffect(
        listState = listState,
        enabled = state.sceneHasMore &&
            !state.scenesLoading &&
            !state.scenesLoadingMore &&
            !state.scenesLoadMoreFailed,
        itemCount = playlists.size,
        onLoadMore = { state.requestLoadMoreScenes() }
    )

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
                        activeSubTag = activeSubTag,
                        playlistCount = playlists.size,
                        hasMore = state.sceneHasMore,
                        isLoading = state.scenesLoading,
                        sortKey = state.sceneSortKey,
                        accent = accent,
                        isDark = isDark,
                        showSceneTitle = true,
                        onSelectSort = { nextSort ->
                            state.selectSceneSort(nextSort)
                            coroutineScope.launch { listState.scrollToItem(0) }
                        },
                        onResetSubTag = if (activeSubTag != null) {
                            {
                                state.selectSceneSubTag(0, orderedSubTagIds)
                                coroutineScope.launch { listState.scrollToItem(0) }
                            }
                        } else {
                            null
                        }
                    )
                    DiscoverSmoothCollapsibleContainer(
                        expanded = state.sceneSubTags.isNotEmpty()
                    ) {
                        DiscoverCurationChipRow(
                            options = listOf("0" to "全部") + state.sceneSubTags.map { it.tagId.toString() to it.chipLabel },
                            selectedKey = state.selectedSceneSubTagId.toString(),
                            accent = accent,
                            isDark = isDark,
                            onSelect = { rawTagId ->
                                val chosen = rawTagId.toIntOrNull() ?: 0
                                state.selectSceneSubTag(chosen, orderedSubTagIds)
                                coroutineScope.launch { listState.scrollToItem(0) }
                            },
                            trailingContent = if (state.sceneSubTags.size > 4) {
                                {
                                    SceneSubTagExpandButton(
                                        hasActiveFilter = state.selectedSceneSubTagId > 0,
                                        accent = accent,
                                        isDark = isDark,
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onOpenSubTagPicker()
                                        }
                                    )
                                }
                            } else {
                                null
                            }
                        )
                    }
                }
            }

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
                            message = when {
                                state.scenesLoadFailed -> "网络繁忙，场景歌单加载失败"
                                hasSubFilter -> "该细分分类下暂无歌单"
                                else -> "当前场景暂无推荐歌单"
                            },
                            accent = accent,
                            actionLabel = if (!state.scenesLoadFailed && hasSubFilter) "查看该场景全部歌单" else "重新加载",
                            onRetry = {
                                if (!state.scenesLoadFailed && hasSubFilter) {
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
                    item(
                        key = "md_scene_footer_${state.selectedSceneId}_${state.selectedSceneSubTagId}",
                        contentType = "load_more_footer"
                    ) {
                        DiscoverCurationLoadMoreFooter(
                            loadingMore = state.scenesLoadingMore,
                            hasMore = state.sceneHasMore,
                            failed = state.scenesLoadMoreFailed,
                            loadedCount = playlists.size,
                            accent = accent,
                            onLoadMore = { state.requestLoadMoreScenes() }
                        )
                    }
                }
            }
        }
    }
}

/**
 * 二级细分场景展开按钮（样式与精选栏「分类」对称，超过 4 个子标签时显示）
 */
@Composable
internal fun SceneSubTagExpandButton(
    hasActiveFilter: Boolean,
    accent: Color,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(13.dp)
    Surface(
        shape = shape,
        color = conceptElevatedSurfaceColor(),
        shadowElevation = 0.dp,
        modifier = Modifier
            .heightIn(min = 36.dp)
            .softCardClickable(shape = shape, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Tune,
                contentDescription = "展开细分分类",
                tint = if (hasActiveFilter) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = "细分",
                fontSize = 12.sp,
                fontWeight = if (hasActiveFilter) FontWeight.Bold else FontWeight.SemiBold,
                color = if (hasActiveFilter) accent else MaterialTheme.colorScheme.onSurfaceVariant.copy(
                    alpha = if (isDark) 0.92f else 0.88f
                ),
                maxLines = 1,
                softWrap = false
            )
            if (hasActiveFilter) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
            }
        }
    }
}

/**
 * 手机端带真实官方缩略封面的横向场景选择器 + 右侧固定「专区」全览抽屉按钮
 */
@Composable
internal fun SceneVisualHorizontalStrip(
    scenes: List<SceneCategoryItem>,
    selectedSceneId: String,
    accent: Color,
    isDark: Boolean,
    onSelectScene: (String) -> Unit,
    onOpenScenePicker: () -> Unit
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val haptic = LocalHapticFeedback.current
    val rowState = rememberLazyListState()
    val selectedIdx = remember(scenes, selectedSceneId) {
        scenes.indexOfFirst { it.id == selectedSceneId }
    }
    val canScrollRight by remember(rowState) {
        derivedStateOf { rowState.canScrollForward }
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

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LazyRow(
            state = rowState,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            contentPadding = PaddingValues(end = if (canScrollRight) 12.dp else 0.dp),
            modifier = Modifier
                .weight(1f)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    if (canScrollRight && size.width > 0f) {
                        val fadeWidth = minOf(22.dp.toPx(), size.width * 0.25f)
                        val startX = size.width - fadeWidth
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = SCENE_STRIP_RIGHT_FADE_COLORS,
                                startX = startX,
                                endX = size.width
                            ),
                            topLeft = Offset(startX, 0f),
                            size = Size(fadeWidth, size.height),
                            blendMode = BlendMode.DstIn
                        )
                    }
                }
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
                val shape = RoundedCornerShape(20.dp)

                Surface(
                    shape = shape,
                    color = bgColor,
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .softCardClickable(shape = shape) {
                            if (!selected) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectScene(scene.id)
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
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
                                    modifier = Modifier.size(14.dp)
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
        Spacer(modifier = Modifier.width(8.dp))
        val pickerShape = RoundedCornerShape(14.dp)
        Surface(
            shape = pickerShape,
            color = accent.copy(alpha = if (isDark) 0.18f else 0.12f),
            shadowElevation = 0.dp,
            modifier = Modifier
                .heightIn(min = 40.dp)
                .softCardClickable(shape = pickerShape) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onOpenScenePicker()
                }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.GridView,
                    contentDescription = "全部场景专区",
                    tint = accent,
                    modifier = Modifier.size(14.5.dp)
                )
                Text(
                    text = "专区",
                    fontSize = 12.2.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
internal fun SceneContextAndSortHeader(
    activeScene: SceneCategoryItem?,
    activeSubTag: SceneSubTagItem?,
    playlistCount: Int,
    hasMore: Boolean,
    isLoading: Boolean,
    sortKey: String,
    accent: Color,
    isDark: Boolean,
    showSceneTitle: Boolean = false,
    onSelectSort: (String) -> Unit,
    onResetSubTag: (() -> Unit)? = null
) {
    val haptic = LocalHapticFeedback.current
    val desc = remember(activeScene, activeSubTag, playlistCount, hasMore, isLoading) {
        formatSceneContextLine(
            activeScene = activeScene,
            activeSubTag = activeSubTag,
            playlistCount = playlistCount,
            hasMore = hasMore,
            isLoading = isLoading
        )
    }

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
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (onResetSubTag != null) {
                Text(
                    text = "全部",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    modifier = Modifier
                        .softClickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onResetSubTag()
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
            CurationSortAnchorButton(
                options = CURATION_SCENE_SORTS,
                selectedKey = sortKey,
                accent = accent,
                isDark = isDark,
                onSelect = onSelectSort
            )
        }
    }
}

@Composable
internal fun CurationSortAnchorButton(
    options: List<Pair<String, String>>,
    selectedKey: String,
    accent: Color,
    isDark: Boolean,
    onSelect: (String) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var showSortPopup by remember { mutableStateOf(false) }
    val activeSortLabel = remember(options, selectedKey) {
        options.firstOrNull { it.first == selectedKey }?.second ?: options.firstOrNull()?.second.orEmpty()
    }
    val sortChevronRotation by animateFloatAsState(
        targetValue = if (showSortPopup) 180f else 0f,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "curationSortChevron"
    )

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
                options.forEach { (key, label) ->
                    val isCur = key == selectedKey
                    ConceptPopupMenuItemRow(
                        text = label,
                        icon = if (isCur) Icons.Rounded.Check else null,
                        tint = if (isCur) accent else MaterialTheme.colorScheme.onSurface,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(key)
                            requestAnimatedDismiss(null)
                        }
                    )
                }
            }
        }
    }
}
