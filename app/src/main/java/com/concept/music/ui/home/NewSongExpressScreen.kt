package com.concept.music.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.data.model.Song
import com.concept.music.ui.components.FloatingScrollToTopButton
import com.concept.music.ui.components.smoothFastScrollToItem
import com.concept.music.ui.components.SongItemRow
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPagerMotionStyle
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.conceptBackdropSource
import com.concept.music.ui.theme.conceptPagerPageMotion
import com.concept.music.ui.theme.rememberConceptBackdropState
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.roundToInt

private const val NEW_SONG_BATCH_COLLAPSE_DURATION_MS = 360
private const val NEW_SONG_BATCH_EXPAND_DURATION_MS = 420
private const val NEW_SONG_SINGLE_COLLAPSE_DURATION_MS = 340
private const val NEW_SONG_SINGLE_EXPAND_DURATION_MS = 380
private const val NEW_SONG_REDUCED_COLLAPSE_DURATION_MS = 90
private const val NEW_SONG_REDUCED_EXPAND_DURATION_MS = 100
private const val NEW_SONG_MAX_ANIMATED_SINGLE_COL_ROWS = 14
private const val NEW_SONG_MAX_ANIMATED_TWO_COL_ROWS = 8

/**
 * 计算新歌速递日期分组在平滑卷帘折叠/展开动画中单行的有效进度（0f..1f）：
 * - 展开阶段施加极克制的自上而下微错峰（相邻行错开 ~2.2%，总相位差 ≤ 17.6%），呈现柔和书页舒展感；
 * - 收起阶段统一按组进度顺滑上收，保证下方各日期头沿着 ExpressivePageEasing 曲线平滑聚合无抖动；
 * - 减弱动画或起止端点严格返回原始进度，保障亚像素收敛零残差。
 */
internal fun computeCollapsibleRowProgress(
    groupProgress: Float,
    rowIndex: Int,
    isExpanding: Boolean,
    reducedMotion: Boolean
): Float {
    val p = groupProgress.coerceIn(0f, 1f)
    if (reducedMotion || p <= 0.0001f || p >= 0.9999f) return p
    if (!isExpanding) return p
    val delayFraction = (rowIndex.coerceIn(0, 8) * 0.022f).coerceAtMost(0.176f)
    return ((p - delayFraction) / (1f - delayFraction)).coerceIn(0f, 1f)
}

/**
 * 新歌速递单行真惰性 GPU 裁剪卷帘修饰符：
 * - 100% 延迟在 layout / graphicsLayer 阶段读取 Animatable 进度，动画全程 SongItemRow 零重组；
 * - 静止完全展开态（>= 0.9995f）零额外高度计算与离屏混合开销；
 * - 固定子约束单次测量，对外上报 `(fullH * rowProgress).roundToInt()` 连续高度并提前柔和淡出，消除硬切与文字裁切突兀感。
 */
private fun Modifier.newSongCollapsibleRow(
    progressProvider: () -> Float,
    rowIndexInGroup: Int,
    isExpanding: Boolean,
    reducedMotion: Boolean
): Modifier = this
    .clipToBounds()
    .layout { measurable, constraints ->
        val placeable = measurable.measure(constraints.copy(minHeight = 0))
        val rawP = progressProvider().coerceIn(0f, 1f)
        if (rawP >= 0.9995f) {
            layout(placeable.width, placeable.height) {
                placeable.placeRelative(0, 0)
            }
        } else {
            val effectiveP = computeCollapsibleRowProgress(
                groupProgress = rawP,
                rowIndex = rowIndexInGroup,
                isExpanding = isExpanding,
                reducedMotion = reducedMotion
            )
            val visibleH = (placeable.height * effectiveP).roundToInt().coerceIn(0, placeable.height)
            layout(placeable.width, visibleH) {
                val shiftY = if (reducedMotion) 0 else -((1f - effectiveP) * 14.dp.toPx()).roundToInt()
                placeable.placeRelative(0, shiftY)
            }
        }
    }
    .graphicsLayer {
        val rawP = progressProvider().coerceIn(0f, 1f)
        if (rawP >= 0.9995f) {
            alpha = 1f
            scaleX = 1f
            scaleY = 1f
            compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Auto
        } else {
            val effectiveP = computeCollapsibleRowProgress(
                groupProgress = rawP,
                rowIndex = rowIndexInGroup,
                isExpanding = isExpanding,
                reducedMotion = reducedMotion
            )
            alpha = if (reducedMotion) effectiveP else ((effectiveP - 0.16f) / 0.84f).coerceIn(0f, 1f)
            scaleX = 1f
            scaleY = 1f
            compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
            transformOrigin = TransformOrigin(0.5f, 0f)
        }
    }

private data class IndexedNewSong(
    val orderIndex: Int,
    val rawSong: Song,
    val displaySong: Song
)

private data class DateSongGroup(
    val date: String,
    val indexedSongs: List<IndexedNewSong>,
    val songPairs: List<List<IndexedNewSong>>
)

/**
 * 新歌速递独立全屏页（开放式时间轴排版）：
 * - 语种切换采用开放式底部指示条，去除外框胶囊
 * - 日期分组采用开放式彩色竖线时间轴头（点击平滑折叠/展开），彻底告别层层灰盒堆叠
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun NewSongExpressScreen(
    viewModel: HomeViewModel,
    onBack: () -> Unit,
    onSongClick: (Song, List<Song>) -> Unit,
    currentSong: Song? = null,
    onSongMoreClick: (Song) -> Unit = {}
) {
    val selectedPeriod by viewModel.selectedNewSongPeriod.collectAsStateWithLifecycle()
    val songs by viewModel.currentNewSongs.collectAsStateWithLifecycle()
    val loading by viewModel.newSongsLoading.collectAsStateWithLifecycle()
    val isDark = LocalIsDarkTheme.current
    val violetAccent = if (isDark) Color(0xFF9688FF) else ConceptVioletAccent

    val endDay = remember { runCatching { LocalDate.now(DISCOVER_CHINA_ZONE) }.getOrElse { LocalDate.now() } }
    val startDay = remember(endDay) { endDay.minusDays(6) }
    val periodRangeText = remember(startDay, endDay) {
        String.format("%02d.%02d - %02d.%02d", startDay.monthValue, startDay.dayOfMonth, endDay.monthValue, endDay.dayOfMonth)
    }

    val reducedMotion = LocalReducedMotionEnabled.current
    val periodKeys = remember { NEW_SONG_PERIOD_TABS.map { it.key } }
    val periodListStates = remember { List(NEW_SONG_PERIOD_TABS.size) { LazyListState() } }
    val newSongScope = rememberCoroutineScope()
    val periodPagerState = rememberPagerState(
        initialPage = periodKeys.indexOf(selectedPeriod).coerceAtLeast(0),
        pageCount = { periodKeys.size }
    )
    LaunchedEffect(selectedPeriod) {
        val target = periodKeys.indexOf(selectedPeriod).coerceAtLeast(0)
        if (periodPagerState.currentPage != target && !periodPagerState.isScrollInProgress) {
            if (reducedMotion) {
                periodPagerState.scrollToPage(target)
            } else {
                periodPagerState.animateScrollToPage(
                    page = target,
                    animationSpec = ConceptMotion.categoryContentSpring()
                )
            }
        }
    }
    LaunchedEffect(periodPagerState) {
        snapshotFlow { periodPagerState.settledPage }
            .distinctUntilChanged()
            .collect { settled ->
                periodKeys.getOrNull(settled)?.let { key ->
                    if (key != selectedPeriod) {
                        viewModel.selectNewSongPeriod(key, forceRefresh = false)
                    }
                }
            }
    }

    val activeNewSongListState = periodListStates.getOrElse(periodPagerState.currentPage) { periodListStates.first() }
    val isNewSongTopBarScrolled by remember(activeNewSongListState) { derivedStateOf { activeNewSongListState.canScrollBackward } }
    val showNewSongScrollTop by remember(activeNewSongListState, songs.size) {
        derivedStateOf {
            activeNewSongListState.firstVisibleItemIndex > 0 ||
                (activeNewSongListState.firstVisibleItemIndex == 0 && activeNewSongListState.firstVisibleItemScrollOffset > 140)
        }
    }
    val newSongBackdropState = rememberConceptBackdropState()

    Box(modifier = Modifier.fillMaxSize()) {
    ConceptStageBackground(
        modifier = Modifier
            .fillMaxSize()
            .conceptBackdropSource(
                state = newSongBackdropState,
                enabled = showNewSongScrollTop
            )
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer(
                    isScrolled = isNewSongTopBarScrolled
                ) {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = "新歌速递",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 18.sp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "/ $periodRangeText",
                                color = violetAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(bottom = 2.dp)
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        var nsScreenSpin by remember { mutableIntStateOf(0) }
                        IconButton(
                            onClick = {
                                nsScreenSpin += 1
                                viewModel.selectNewSongPeriod(selectedPeriod, forceRefresh = true)
                            },
                            enabled = !loading
                        ) {
                            ConceptFluidRefreshIcon(
                                tint = violetAccent,
                                isRefreshing = loading,
                                spinTrigger = nsScreenSpin,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
                }
            }
        ) { innerPadding ->
            val curPlayingId = currentSong?.id
            val curPlayingHash = currentSong?.hash.orEmpty()
            val nsAdaptive = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // L1 固定极简语种导航栏（与 HorizontalPager 1:1 实时跟手联动）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    val fullPeriodTabs = remember(violetAccent) {
                        NEW_SONG_PERIOD_TABS.map { tab ->
                            ConceptCategoryTabItem(
                                key = tab.key,
                                label = tab.label,
                                accentColor = violetAccent
                            )
                        }
                    }
                    ConceptSlidingCategoryTabs(
                        tabs = fullPeriodTabs,
                        selectedKey = periodKeys.getOrElse(periodPagerState.targetPage) { selectedPeriod },
                        onSelectTab = { key ->
                            val targetIdx = periodKeys.indexOf(key).coerceAtLeast(0)
                            viewModel.selectNewSongPeriod(key, forceRefresh = false)
                            newSongScope.launch {
                                if (reducedMotion) {
                                    periodPagerState.scrollToPage(targetIdx)
                                } else {
                                    periodPagerState.animateScrollToPage(
                                        page = targetIdx,
                                        animationSpec = ConceptMotion.categoryContentSpring()
                                    )
                                }
                            }
                        },
                        itemSpacing = 24.dp,
                        fontSize = 14.5.sp,
                        indicatorWidth = 20.dp,
                        pagerProgressProvider = {
                            (periodPagerState.currentPage + periodPagerState.currentPageOffsetFraction)
                                .coerceIn(0f, periodKeys.lastIndex.toFloat())
                        }
                    )
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                    )
                }

                // L2 第一梯队 HorizontalPager（四语种独立滚动位置与卷帘状态 + BREEZE_DEPTH 零 FBO 微景深呼吸）
                HorizontalPager(
                    state = periodPagerState,
                    beyondBoundsPageCount = 1,
                    pageSpacing = 12.dp,
                    key = { idx -> periodKeys.getOrElse(idx) { "CHINESE" } },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                ) { pageIdx ->
                    val pageKey = periodKeys.getOrElse(pageIdx) { "CHINESE" }
                    val pageListState = periodListStates.getOrElse(pageIdx) { periodListStates.first() }
                    val pageSongs = remember(pageKey, selectedPeriod, songs) {
                        if (pageKey == selectedPeriod) songs else viewModel.peekCachedNewSongs(pageKey)
                    }
                    val pageLoading = loading && pageKey == selectedPeriod
                    val dateGroups = remember(pageSongs, endDay) {
                        var orderCounter = 1
                        pageSongs.groupBy { it.publishDate.ifBlank { endDay.toString() } }
                            .map { (date, list) ->
                                val indexed = list.map { song ->
                                    val displaySong = if (song.publishDate.isNotBlank()) {
                                        song.copy(
                                            album = if (song.album.isNotBlank()) "${song.album} · ${song.publishDate}" else song.publishDate
                                        )
                                    } else song
                                    IndexedNewSong(
                                        orderIndex = orderCounter++,
                                        rawSong = song,
                                        displaySong = displaySong
                                    )
                                }
                                DateSongGroup(
                                    date = date,
                                    indexedSongs = indexed,
                                    songPairs = indexed.chunked(2)
                                )
                            }
                    }
                    val latestPageSongs by rememberUpdatedState(pageSongs)
                    val collapsedDates = remember(pageKey) { mutableStateMapOf<String, Boolean>() }
                    val mountedExpandedDates = remember(pageKey) { mutableStateMapOf<String, Boolean>() }
                    val expandingDates = remember(pageKey) { mutableStateMapOf<String, Boolean>() }
                    val animatingRowCaps = remember(pageKey) { mutableStateMapOf<String, Int>() }
                    val groupProgressMap = remember(pageKey) { mutableMapOf<String, Animatable<Float, AnimationVector1D>>() }
                    val groupAnimJobs = remember(pageKey) { mutableMapOf<String, Job>() }
                    val groupAnimTokens = remember(pageKey) { mutableMapOf<String, Long>() }

                    DisposableEffect(pageKey) {
                        onDispose {
                            groupAnimJobs.values.forEach { it.cancel() }
                            groupAnimJobs.clear()
                        }
                    }

                    fun progressForDate(pubDate: String): Animatable<Float, AnimationVector1D> =
                        groupProgressMap.getOrPut(pubDate) {
                            Animatable(
                                initialValue = if (collapsedDates[pubDate] == true && mountedExpandedDates[pubDate] == false) 0f else 1f,
                                visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                            )
                        }

                    fun rowCountOf(group: DateSongGroup): Int =
                        if (nsAdaptive.useTwoColumnSongOrCardGrid) group.songPairs.size else group.indexedSongs.size

                    val maxAnimatedRowsBudget = if (nsAdaptive.useTwoColumnSongOrCardGrid) {
                        NEW_SONG_MAX_ANIMATED_TWO_COL_ROWS
                    } else {
                        NEW_SONG_MAX_ANIMATED_SINGLE_COL_ROWS
                    }

                    fun toggleSingleDateCollapsed(group: DateSongGroup, targetCollapse: Boolean) {
                        val pubDate = group.date
                        val totalRows = rowCountOf(group)
                        groupAnimJobs.remove(pubDate)?.cancel()
                        val token = (groupAnimTokens[pubDate] ?: 0L) + 1L
                        groupAnimTokens[pubDate] = token
                        val anim = progressForDate(pubDate)

                        if (targetCollapse) {
                            collapsedDates[pubDate] = true
                            expandingDates[pubDate] = false
                            if (mountedExpandedDates[pubDate] == false || totalRows == 0) {
                                mountedExpandedDates[pubDate] = false
                                animatingRowCaps.remove(pubDate)
                                groupAnimJobs[pubDate] = newSongScope.launch { anim.snapTo(0f) }
                                return
                            }
                            val visibleDateKeys = pageListState.layoutInfo.visibleItemsInfo
                                .mapNotNull { it.key as? String }
                            val isGroupHeaderVisible = visibleDateKeys.any { it == "header_${pageKey}_$pubDate" }
                            if (isGroupHeaderVisible && totalRows > maxAnimatedRowsBudget) {
                                animatingRowCaps[pubDate] = maxAnimatedRowsBudget
                            }
                            groupAnimJobs[pubDate] = newSongScope.launch {
                                anim.animateTo(
                                    targetValue = 0f,
                                    animationSpec = if (reducedMotion) {
                                        tween(NEW_SONG_REDUCED_COLLAPSE_DURATION_MS, easing = ConceptMotion.EmphasizedAccelerate)
                                    } else {
                                        tween(NEW_SONG_SINGLE_COLLAPSE_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                                    }
                                )
                                if (groupAnimTokens[pubDate] == token && collapsedDates[pubDate] == true) {
                                    mountedExpandedDates[pubDate] = false
                                    animatingRowCaps.remove(pubDate)
                                }
                            }
                        } else {
                            collapsedDates[pubDate] = false
                            expandingDates[pubDate] = true
                            val wasUnmounted = mountedExpandedDates[pubDate] == false
                            if (wasUnmounted && totalRows > maxAnimatedRowsBudget) {
                                animatingRowCaps[pubDate] = maxAnimatedRowsBudget
                            }
                            groupAnimJobs[pubDate] = newSongScope.launch {
                                if (wasUnmounted && anim.value > 0.001f) {
                                    anim.snapTo(0f)
                                }
                                mountedExpandedDates[pubDate] = true
                                anim.animateTo(
                                    targetValue = 1f,
                                    animationSpec = if (reducedMotion) {
                                        tween(NEW_SONG_REDUCED_EXPAND_DURATION_MS, easing = ConceptMotion.EmphasizedDecelerate)
                                    } else {
                                        tween(NEW_SONG_SINGLE_EXPAND_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                                    }
                                )
                                if (groupAnimTokens[pubDate] == token && collapsedDates[pubDate] != true) {
                                    animatingRowCaps.remove(pubDate)
                                }
                            }
                        }
                    }

                    fun toggleAllDatesCollapsed(targetCollapse: Boolean) {
                        groupAnimJobs.values.forEach { it.cancel() }
                        groupAnimJobs.clear()

                        if (targetCollapse) {
                            var remainingBudget = maxAnimatedRowsBudget
                            val animatedDates = mutableListOf<Pair<String, Long>>()
                            val instantDates = mutableListOf<String>()

                            for (group in dateGroups) {
                                val pubDate = group.date
                                val totalRows = rowCountOf(group)
                                val isCurrentlyMounted = mountedExpandedDates[pubDate] != false
                                val anim = progressForDate(pubDate)
                                collapsedDates[pubDate] = true
                                expandingDates[pubDate] = false

                                if (isCurrentlyMounted && totalRows > 0 && anim.value > 0.01f && remainingBudget > 0) {
                                    val cap = minOf(totalRows, remainingBudget)
                                    if (cap < totalRows) {
                                        animatingRowCaps[pubDate] = cap
                                    } else {
                                        animatingRowCaps.remove(pubDate)
                                    }
                                    remainingBudget -= cap
                                    val token = (groupAnimTokens[pubDate] ?: 0L) + 1L
                                    groupAnimTokens[pubDate] = token
                                    animatedDates.add(pubDate to token)
                                } else {
                                    val token = (groupAnimTokens[pubDate] ?: 0L) + 1L
                                    groupAnimTokens[pubDate] = token
                                    mountedExpandedDates[pubDate] = false
                                    animatingRowCaps.remove(pubDate)
                                    instantDates.add(pubDate)
                                }
                            }

                            instantDates.forEach { d ->
                                val a = progressForDate(d)
                                groupAnimJobs[d] = newSongScope.launch { a.snapTo(0f) }
                            }
                            animatedDates.forEach { (d, token) ->
                                val a = progressForDate(d)
                                groupAnimJobs[d] = newSongScope.launch {
                                    a.animateTo(
                                        targetValue = 0f,
                                        animationSpec = if (reducedMotion) {
                                            tween(NEW_SONG_REDUCED_COLLAPSE_DURATION_MS, easing = ConceptMotion.EmphasizedAccelerate)
                                        } else {
                                            tween(NEW_SONG_BATCH_COLLAPSE_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                                        }
                                    )
                                    if (groupAnimTokens[d] == token && collapsedDates[d] == true) {
                                        mountedExpandedDates[d] = false
                                        animatingRowCaps.remove(d)
                                    }
                                }
                            }
                        } else {
                            var remainingBudget = maxAnimatedRowsBudget
                            val animatedDates = mutableListOf<Pair<String, Long>>()
                            val deferredDates = mutableListOf<Pair<String, Long>>()

                            for (group in dateGroups) {
                                val pubDate = group.date
                                val totalRows = rowCountOf(group)
                                collapsedDates[pubDate] = false
                                expandingDates[pubDate] = true
                                val token = (groupAnimTokens[pubDate] ?: 0L) + 1L
                                groupAnimTokens[pubDate] = token

                                if (totalRows > 0 && remainingBudget > 0) {
                                    val cap = minOf(totalRows, remainingBudget)
                                    if (mountedExpandedDates[pubDate] == false && cap < totalRows) {
                                        animatingRowCaps[pubDate] = cap
                                    } else if (cap < totalRows && progressForDate(pubDate).value < 0.05f) {
                                        animatingRowCaps[pubDate] = cap
                                    } else {
                                        animatingRowCaps.remove(pubDate)
                                    }
                                    remainingBudget -= cap
                                    animatedDates.add(pubDate to token)
                                } else {
                                    if (mountedExpandedDates[pubDate] == false) {
                                        animatingRowCaps.remove(pubDate)
                                    }
                                    deferredDates.add(pubDate to token)
                                }
                            }

                            val expandJobs = animatedDates.map { (d, token) ->
                                val a = progressForDate(d)
                                val wasUnmounted = mountedExpandedDates[d] == false
                                val job = newSongScope.launch {
                                    if (wasUnmounted && a.value > 0.001f) {
                                        a.snapTo(0f)
                                    }
                                    mountedExpandedDates[d] = true
                                    a.animateTo(
                                        targetValue = 1f,
                                        animationSpec = if (reducedMotion) {
                                            tween(NEW_SONG_REDUCED_EXPAND_DURATION_MS, easing = ConceptMotion.EmphasizedDecelerate)
                                        } else {
                                            tween(NEW_SONG_BATCH_EXPAND_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                                        }
                                    )
                                    if (groupAnimTokens[d] == token && collapsedDates[d] != true) {
                                        animatingRowCaps.remove(d)
                                    }
                                }
                                groupAnimJobs[d] = job
                                job
                            }

                            if (deferredDates.isNotEmpty()) {
                                val batchFinalizeKey = "__batch_expand_finalize__"
                                groupAnimJobs[batchFinalizeKey] = newSongScope.launch {
                                    expandJobs.joinAll()
                                    deferredDates.forEach { (d, token) ->
                                        if (groupAnimTokens[d] == token && collapsedDates[d] != true) {
                                            progressForDate(d).snapTo(1f)
                                            animatingRowCaps.remove(d)
                                            mountedExpandedDates[d] = true
                                        }
                                    }
                                }
                            }
                        }
                    }

                    LazyColumn(
                        state = pageListState,
                        modifier = Modifier
                            .fillMaxSize()
                            .conceptPagerPageMotion(
                                pagerState = periodPagerState,
                                page = pageIdx,
                                style = ConceptPagerMotionStyle.BREEZE_DEPTH,
                                reducedMotion = reducedMotion
                            ),
                        contentPadding = PaddingValues(bottom = 112.dp)
                    ) {
                        // 1. 开放式操作栏：全部播放 + 折叠/展开全部日期
                        item(key = "ns_action_bar_$pageKey", contentType = "ns_action") {
                            val allCollapsed = dateGroups.isNotEmpty() && dateGroups.all { collapsedDates[it.date] == true }
                            val batchToggleArrowRotation by animateFloatAsState(
                                targetValue = if (allCollapsed) -90f else 0f,
                                animationSpec = if (reducedMotion) {
                                    tween(NEW_SONG_REDUCED_COLLAPSE_DURATION_MS, easing = ConceptMotion.EmphasizedDecelerate)
                                } else {
                                    tween(
                                        durationMillis = if (allCollapsed) NEW_SONG_BATCH_COLLAPSE_DURATION_MS else NEW_SONG_BATCH_EXPAND_DURATION_MS,
                                        easing = ConceptMotion.ExpressivePageEasing
                                    )
                                },
                                label = "batchDateCollapseArrow"
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .softClickable(enabled = pageSongs.isNotEmpty()) {
                                    if (latestPageSongs.isNotEmpty()) onSongClick(latestPageSongs.first(), latestPageSongs)
                                }
                                .padding(vertical = 4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(violetAccent),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "播放全部",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (pageLoading) {
                                CircularProgressIndicator(
                                    color = violetAccent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            if (dateGroups.size > 1) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = violetAccent.copy(alpha = if (isDark) 0.16f else 0.11f),
                                    shadowElevation = 0.dp,
                                    modifier = Modifier.softCardClickable(
                                        shape = RoundedCornerShape(16.dp),
                                        onClick = { toggleAllDatesCollapsed(!allCollapsed) }
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        AnimatedContent(
                                            targetState = allCollapsed,
                                            transitionSpec = {
                                                fadeIn(tween(if (reducedMotion) 80 else 220, easing = ConceptMotion.EmphasizedDecelerate)) togetherWith
                                                    fadeOut(tween(if (reducedMotion) 60 else 150, easing = ConceptMotion.EmphasizedAccelerate))
                                            },
                                            label = "batchCollapseLabel"
                                        ) { collapsedAllState ->
                                            Text(
                                                text = if (collapsedAllState) "展开全部日期" else "折叠全部日期",
                                                color = violetAccent,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(2.dp))
                                        Icon(
                                            imageVector = Icons.Rounded.ExpandMore,
                                            contentDescription = if (allCollapsed) "展开全部日期" else "折叠全部日期",
                                            tint = violetAccent,
                                            modifier = Modifier
                                                .size(16.dp)
                                                .rotate(batchToggleArrowRotation)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. 开放式时间轴日期分组（搭载 stickyHeader 滑动吸顶停留）
                val stickyDateHeaderBg = if (isDark) {
                    Color(0xFF0B101D).copy(alpha = 0.96f)
                } else {
                    Color(0xFFF4F8FF).copy(alpha = 0.97f)
                }
                dateGroups.forEach { group ->
                    val pubDate = group.date
                    val isCollapsed = collapsedDates[pubDate] == true
                    val isMounted = mountedExpandedDates[pubDate] != false
                    val isExpandingDir = expandingDates[pubDate] == true
                    val groupAnim = progressForDate(pubDate)
                    val rowCap = animatingRowCaps[pubDate]

                    stickyHeader(key = "header_${pageKey}_$pubDate", contentType = "date_header") {
                        val arrowRotation by animateFloatAsState(
                            targetValue = if (isCollapsed) -90f else 0f,
                            animationSpec = if (reducedMotion) {
                                tween(NEW_SONG_REDUCED_COLLAPSE_DURATION_MS, easing = ConceptMotion.EmphasizedDecelerate)
                            } else {
                                tween(
                                    durationMillis = if (isCollapsed) NEW_SONG_SINGLE_COLLAPSE_DURATION_MS else NEW_SONG_SINGLE_EXPAND_DURATION_MS,
                                    easing = ConceptMotion.ExpressivePageEasing
                                )
                            },
                            label = "dateCollapseArrow_$pubDate"
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(stickyDateHeaderBg)
                                .softClickable { toggleSingleDateCollapsed(group, !isCollapsed) }
                                .padding(horizontal = 16.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .width(3.5.dp)
                                            .height(15.dp)
                                            .clip(CircleShape)
                                            .background(violetAccent)
                                    )
                                    Spacer(modifier = Modifier.width(9.dp))
                                    Text(
                                        text = pubDate,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }

                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    AnimatedContent(
                                        targetState = isCollapsed,
                                        transitionSpec = {
                                            fadeIn(tween(if (reducedMotion) 80 else 220, easing = ConceptMotion.EmphasizedDecelerate)) togetherWith
                                                fadeOut(tween(if (reducedMotion) 60 else 150, easing = ConceptMotion.EmphasizedAccelerate))
                                        },
                                        label = "collapseLabel_$pubDate"
                                    ) { collapsedState ->
                                        Text(
                                            text = if (collapsedState) "展开 (${group.indexedSongs.size})" else "收起",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                            fontSize = 11.5.sp
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Icon(
                                        imageVector = Icons.Rounded.ExpandMore,
                                        contentDescription = if (isCollapsed) "展开该日新歌" else "折叠该日新歌",
                                        tint = violetAccent,
                                        modifier = Modifier
                                            .size(18.dp)
                                            .rotate(arrowRotation)
                                    )
                                }
                            }
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
                            )
                        }
                    }

                    // 严格保持真惰性 LazyColumn itemsIndexed()，通过单次测量 GPU 裁剪卷帘修饰符在绘制/布局阶段零重组平滑收拢与展开
                    if (isMounted) {
                        if (nsAdaptive.useTwoColumnSongOrCardGrid) {
                            val visiblePairs = if (rowCap != null) group.songPairs.take(rowCap) else group.songPairs
                            itemsIndexed(
                                items = visiblePairs,
                                key = { pairIdx, pair -> "ns_pair_${pageKey}_${pubDate}_${pair.first().rawSong.id}_$pairIdx" },
                                contentType = { _, _ -> "ns_song_pair_row" }
                            ) { pairIdx, pair ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .newSongCollapsibleRow(
                                            progressProvider = { groupAnim.value },
                                            rowIndexInGroup = pairIdx,
                                            isExpanding = isExpandingDir,
                                            reducedMotion = reducedMotion
                                        )
                                        .padding(horizontal = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    pair.forEach { item ->
                                        val rawSong = item.rawSong
                                        Box(modifier = Modifier.weight(1f)) {
                                            SongItemRow(
                                                song = item.displaySong,
                                                orderIndex = item.orderIndex,
                                                isPlaying = curPlayingId != null && (curPlayingId == rawSong.id || (curPlayingHash.isNotEmpty() && curPlayingHash.equals(rawSong.hash, ignoreCase = true))),
                                                onClick = { onSongClick(rawSong, latestPageSongs) },
                                                onMoreClick = { onSongMoreClick(rawSong) }
                                            )
                                        }
                                    }
                                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        } else {
                            val visibleSongs = if (rowCap != null) group.indexedSongs.take(rowCap) else group.indexedSongs
                            itemsIndexed(
                                items = visibleSongs,
                                key = { _, item -> "ns_song_${pageKey}_${pubDate}_${item.rawSong.id}_${item.orderIndex}" },
                                contentType = { _, _ -> "ns_song_row" }
                            ) { rowIdx, item ->
                                val rawSong = item.rawSong
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .newSongCollapsibleRow(
                                            progressProvider = { groupAnim.value },
                                            rowIndexInGroup = rowIdx,
                                            isExpanding = isExpandingDir,
                                            reducedMotion = reducedMotion
                                        )
                                        .padding(horizontal = 12.dp)
                                ) {
                                    SongItemRow(
                                        song = item.displaySong,
                                        orderIndex = item.orderIndex,
                                        isPlaying = curPlayingId != null && (curPlayingId == rawSong.id || (curPlayingHash.isNotEmpty() && curPlayingHash.equals(rawSong.hash, ignoreCase = true))),
                                        onClick = { onSongClick(rawSong, latestPageSongs) },
                                        onMoreClick = { onSongMoreClick(rawSong) }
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

    FloatingScrollToTopButton(
        visible = showNewSongScrollTop,
        accentColor = violetAccent,
        backdropState = newSongBackdropState,
        onClick = {
            newSongScope.launch {
                activeNewSongListState.smoothFastScrollToItem(0)
            }
        },
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .navigationBarsPadding()
            .padding(end = 18.dp, bottom = 104.dp)
    )
    }
}
