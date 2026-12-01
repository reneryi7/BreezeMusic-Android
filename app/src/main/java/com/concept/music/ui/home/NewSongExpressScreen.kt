package com.concept.music.ui.home

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.FmChannel
import com.concept.music.data.model.RankItem
import com.concept.music.data.model.Song
import androidx.compose.ui.graphics.FilterQuality
import com.concept.music.ui.components.BadgeTag
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.FloatingScrollToTopButton
import com.concept.music.ui.components.rememberProgressiveSongList
import com.concept.music.ui.components.smoothFastScrollToItem
import com.concept.music.ui.components.SongItemRow
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptAmberAccent
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptPrimaryDark
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.conceptCategoryContentTransition
import com.concept.music.ui.theme.horizontalCategorySwipe
import com.concept.music.ui.theme.rememberCategorySwitchGraphicModifier
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private data class IndexedNewSong(
    val orderIndex: Int,
    val rawSong: Song,
    val displaySong: Song
)

private data class DateSongGroup(
    val date: String,
    val indexedSongs: List<IndexedNewSong>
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
    val selectedPeriod by viewModel.selectedNewSongPeriod.collectAsState()
    val songs by viewModel.currentNewSongs.collectAsState()
    val loading by viewModel.newSongsLoading.collectAsState()
    val isDark = LocalIsDarkTheme.current
    val violetAccent = if (isDark) Color(0xFF9688FF) else ConceptVioletAccent

    val endDay = remember { runCatching { LocalDate.now(DISCOVER_CHINA_ZONE) }.getOrElse { LocalDate.now() } }
    val startDay = remember(endDay) { endDay.minusDays(6) }
    val periodRangeText = remember(startDay, endDay) {
        String.format("%02d.%02d - %02d.%02d", startDay.monthValue, startDay.dayOfMonth, endDay.monthValue, endDay.dayOfMonth)
    }

    val collapsedDates = remember(selectedPeriod) { mutableStateMapOf<String, Boolean>() }

    val newSongListState = rememberLazyListState()
    val isNewSongTopBarScrolled by remember { derivedStateOf { newSongListState.canScrollBackward } }

    ConceptStageBackground(modifier = Modifier.fillMaxSize()) {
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
            val periodKeys = remember { NEW_SONG_PERIOD_TABS.map { it.key } }
            val curPeriodIdx = periodKeys.indexOf(selectedPeriod).coerceAtLeast(0)
            val newSongScope = rememberCoroutineScope()
            val progressiveSongs by rememberProgressiveSongList(
                sourceSongs = songs,
                listState = newSongListState,
                resetKey = selectedPeriod,
                initialBatchSize = 15,
                microBatchSize = 10
            )
            val dateGroups = remember(progressiveSongs, endDay) {
                var orderCounter = 1
                progressiveSongs.groupBy { it.publishDate.ifBlank { endDay.toString() } }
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
                        DateSongGroup(date = date, indexedSongs = indexed)
                    }
            }
            val latestFullSongs by rememberUpdatedState(songs)
            val curPlayingId = currentSong?.id
            val curPlayingHash = currentSong?.hash.orEmpty()
            val showNewSongScrollTop by remember(songs.size) {
                derivedStateOf {
                    newSongListState.firstVisibleItemIndex > 0 ||
                        (newSongListState.firstVisibleItemIndex == 0 && newSongListState.firstVisibleItemScrollOffset > 140)
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
            val nsAdaptive = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
            val periodSwitchAnimMod = rememberCategorySwitchGraphicModifier(
                selectedIndex = curPeriodIdx,
                applyMotionBlur = false
            )
            Column(modifier = Modifier.fillMaxSize()) {
                // L1 固定极简五维语种导航栏（与 L2 内容区严格隔离，绝不随左右切页手势晃动）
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
                        selectedKey = selectedPeriod,
                        onSelectTab = { key -> viewModel.selectNewSongPeriod(key, forceRefresh = false) },
                        itemSpacing = 24.dp,
                        fontSize = 14.5.sp,
                        indicatorWidth = 20.dp
                    )
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                    )
                }

                // L2 严格裁切的内容视口（左右手势与轻盈切换动效仅作用于 Tag 栏下方内容）
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                ) {
                    LazyColumn(
                        state = newSongListState,
                        modifier = Modifier
                            .fillMaxSize()
                            .horizontalCategorySwipe(
                                currentIndex = curPeriodIdx,
                                itemCount = periodKeys.size,
                                onSelectIndex = { nextIdx ->
                                    periodKeys.getOrNull(nextIdx)?.let { key ->
                                        viewModel.selectNewSongPeriod(key, forceRefresh = false)
                                    }
                                }
                            )
                            .then(periodSwitchAnimMod),
                        contentPadding = PaddingValues(bottom = 112.dp)
                    ) {
                        // 1. 开放式操作栏：全部播放 + 折叠/展开全部日期
                        item(key = "ns_action_bar", contentType = "ns_action") {
                            val allCollapsed = dateGroups.isNotEmpty() && dateGroups.all { collapsedDates[it.date] == true }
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
                                .softClickable(enabled = songs.isNotEmpty()) {
                                    if (latestFullSongs.isNotEmpty()) onSongClick(latestFullSongs.first(), latestFullSongs)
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
                            if (loading) {
                                CircularProgressIndicator(
                                    color = violetAccent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            if (dateGroups.size > 1) {
                                Text(
                                    text = if (allCollapsed) "展开全部日期" else "折叠全部日期",
                                    color = violetAccent,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .softClickable {
                                            val targetState = !allCollapsed
                                            dateGroups.forEach { collapsedDates[it.date] = targetState }
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                // 3. 开放式时间轴日期分组（搭载 stickyHeader 滑动吸顶停留：当前日期栏在滑动浏览时暂时固定于顶部，直到滑至下一日期分组时被新日期栏平滑顶替）
                val stickyDateHeaderBg = if (isDark) {
                    Color(0xFF0B101D).copy(alpha = 0.96f)
                } else {
                    Color(0xFFF4F8FF).copy(alpha = 0.97f)
                }
                dateGroups.forEach { group ->
                    val pubDate = group.date
                    val isCollapsed = collapsedDates[pubDate] == true

                    stickyHeader(key = "header_${selectedPeriod}_$pubDate", contentType = "date_header") {
                        val arrowRotation by animateFloatAsState(
                            targetValue = if (isCollapsed) -90f else 0f,
                            animationSpec = ConceptMotion.categoryContentSpring(),
                            label = "dateCollapseArrow_$pubDate"
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(stickyDateHeaderBg)
                                .softClickable { collapsedDates[pubDate] = !isCollapsed }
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
                                            fadeIn(tween(180)) togetherWith fadeOut(tween(140))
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

                    item(key = "ns_group_songs_$pubDate", contentType = "date_song_group") {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = !isCollapsed,
                            enter = expandVertically(
                                animationSpec = ConceptMotion.spatialPageSpring(),
                                expandFrom = Alignment.Top
                            ) + fadeIn(
                                animationSpec = tween(durationMillis = 220, easing = ConceptMotion.EmphasizedDecelerate)
                            ),
                            exit = shrinkVertically(
                                animationSpec = ConceptMotion.spatialPageSpring(),
                                shrinkTowards = Alignment.Top
                            ) + fadeOut(
                                animationSpec = tween(durationMillis = 180, easing = ConceptMotion.EmphasizedAccelerate)
                            )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                            ) {
                                if (nsAdaptive.useTwoColumnSongOrCardGrid) {
                                    val pairs = remember(group.indexedSongs) { group.indexedSongs.chunked(2) }
                                    pairs.forEach { pair ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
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
                                                        onClick = { onSongClick(rawSong, latestFullSongs) },
                                                        onMoreClick = { onSongMoreClick(rawSong) }
                                                    )
                                                }
                                            }
                                            if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                } else {
                                    group.indexedSongs.forEach { item ->
                                        val rawSong = item.rawSong
                                        Box(modifier = Modifier.padding(horizontal = 12.dp)) {
                                            SongItemRow(
                                                song = item.displaySong,
                                                orderIndex = item.orderIndex,
                                                isPlaying = curPlayingId != null && (curPlayingId == rawSong.id || (curPlayingHash.isNotEmpty() && curPlayingHash.equals(rawSong.hash, ignoreCase = true))),
                                                onClick = { onSongClick(rawSong, latestFullSongs) },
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

            FloatingScrollToTopButton(
                visible = showNewSongScrollTop,
                accentColor = violetAccent,
                onClick = {
                    newSongScope.launch {
                        newSongListState.smoothFastScrollToItem(0)
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 18.dp, bottom = 104.dp)
            )
            }
        }
    }
}
