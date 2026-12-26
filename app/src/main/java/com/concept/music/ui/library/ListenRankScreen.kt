package com.concept.music.ui.library

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.data.kugou.aggregateArtistListenRank
import com.concept.music.data.kugou.sortListenRankItems
import com.concept.music.data.model.ArtistListenRankItem
import com.concept.music.data.model.ListenRankItem
import com.concept.music.data.model.Song
import com.concept.music.ui.components.LibraryShortcutGlyph
import com.concept.music.ui.components.RefinedShortcutBadge
import com.concept.music.ui.components.detailAmbientHeaderWash
import com.concept.music.ui.components.rememberDetailAmbientAccentColor
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptGoldAccentColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.LibraryViewModel
import kotlinx.coroutines.launch
import java.util.Locale

internal enum class ListenRankScope(val key: String, val apiType: Int, val label: String, val periodDesc: String) {
    WEEK("week", 0, "近一周", "近 7 天"),
    MONTH("month", 2, "近一月", "近 30 天"),
    ALL("all", 1, "总排行", "全部累计")
}

internal val DEFAULT_LISTEN_RANK_SCOPE: ListenRankScope = ListenRankScope.WEEK

internal enum class ListenRankDimension(val label: String) {
    SONGS("常听歌曲"),
    ARTISTS("最常听歌手")
}

@Immutable
internal data class ListenRankScopeSnapshot(
    val scope: ListenRankScope,
    val rawItems: List<ListenRankItem>,
    val totalPlayedMs: Long,
    val sortedSongs: List<ListenRankItem>,
    val sortedArtists: List<ArtistListenRankItem>,
    val songQueue: List<Song>,
    val totalPlayCount: Int,
    val maxSongPlays: Int,
    val maxArtistPlays: Int
)

internal fun buildListenRankScopeSnapshot(
    scope: ListenRankScope,
    rawItems: List<ListenRankItem>,
    totalPlayedMs: Long,
    ascending: Boolean,
    artistMetaCache: Map<String, Pair<String, String>>
): ListenRankScopeSnapshot {
    val sortedSongs = sortListenRankItems(rawItems, ascending = ascending)
    val sortedArtists = aggregateArtistListenRank(rawItems, ascending = ascending).map { item ->
        val norm = item.artistName.trim().lowercase(Locale.ROOT).replace(Regex("[.\\s·]+"), "")
        val meta = artistMetaCache[norm]
        if (meta != null) {
            item.copy(
                artistId = item.artistId.ifBlank { meta.first },
                avatarUrl = meta.second.ifBlank { item.avatarUrl }
            )
        } else {
            item
        }
    }
    return ListenRankScopeSnapshot(
        scope = scope,
        rawItems = rawItems,
        totalPlayedMs = totalPlayedMs,
        sortedSongs = sortedSongs,
        sortedArtists = sortedArtists,
        songQueue = sortedSongs.map { it.song },
        totalPlayCount = rawItems.sumOf { it.playCount },
        maxSongPlays = rawItems.maxOfOrNull { it.playCount }?.coerceAtLeast(1) ?: 1,
        maxArtistPlays = sortedArtists.maxOfOrNull { it.totalPlayCount }?.coerceAtLeast(1) ?: 1
    )
}

private fun formatListenDurationLabel(totalMs: Long): String {
    if (totalMs <= 0L) return "0 分钟"
    val totalMinutes = (totalMs / 60_000L).coerceAtLeast(1L)
    val hours = totalMinutes / 60L
    val mins = totalMinutes % 60L
    return when {
        hours >= 1L && mins > 0L -> "${hours}小时${mins}分"
        hours >= 1L -> "${hours}小时"
        else -> "${mins}分钟"
    }
}

/**
 * 微风本机「听歌排行」全新无边框音乐数据画报页：
 * - 数据完全源于微风本机真实播放记录（单曲有效收听满 50% 或 4 分钟自动记次，短曲播满 80% 或完播记次），未登录亦可直接浏览；
 * - 顶部沉浸式成就画报头 + 精致 Top 3 错落领奖台 + No.4 及以后通透开放式排行列表，深浅双主题与手机/平板全面适配。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ListenRankScreen(
    viewModel: LibraryViewModel,
    currentPlayingSongId: String? = null,
    isPlaying: Boolean = false,
    onBack: () -> Unit,
    onPlaySong: (Song, List<Song>) -> Unit,
    onOpenArtist: (artistId: String, artistName: String, fallbackSongs: List<Song>) -> Unit,
    onOpenSongMore: (Song) -> Unit
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val adaptive = LocalConceptAdaptiveInfo.current
    val goldAccent = conceptGoldAccentColor()
    val elevatedBg = conceptElevatedSurfaceColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    val pagerScope = rememberCoroutineScope()

    val weekList by viewModel.listenRankWeek.collectAsStateWithLifecycle()
    val monthList by viewModel.listenRankMonth.collectAsStateWithLifecycle()
    val allList by viewModel.listenRankAll.collectAsStateWithLifecycle()
    val weekPlayedMs by viewModel.listenRankWeekPlayedMs.collectAsStateWithLifecycle()
    val monthPlayedMs by viewModel.listenRankMonthPlayedMs.collectAsStateWithLifecycle()
    val allPlayedMs by viewModel.listenRankAllPlayedMs.collectAsStateWithLifecycle()
    val artistMetaCache by viewModel.rankArtistMetaCache.collectAsStateWithLifecycle()

    val scopes = ListenRankScope.entries
    val pagerState = rememberPagerState(
        initialPage = DEFAULT_LISTEN_RANK_SCOPE.ordinal,
        pageCount = { scopes.size }
    )
    val selectedScope by remember(pagerState) {
        derivedStateOf { scopes.getOrElse(pagerState.targetPage) { DEFAULT_LISTEN_RANK_SCOPE } }
    }
    var dimension by remember { mutableStateOf(ListenRankDimension.SONGS) }
    var ascending by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.loadListenRank(type = DEFAULT_LISTEN_RANK_SCOPE.apiType, force = true)
    }

    val weekSnapshot = remember(weekList, weekPlayedMs, ascending, artistMetaCache) {
        buildListenRankScopeSnapshot(ListenRankScope.WEEK, weekList, weekPlayedMs, ascending, artistMetaCache)
    }
    val monthSnapshot = remember(monthList, monthPlayedMs, ascending, artistMetaCache) {
        buildListenRankScopeSnapshot(ListenRankScope.MONTH, monthList, monthPlayedMs, ascending, artistMetaCache)
    }
    val allSnapshot = remember(allList, allPlayedMs, ascending, artistMetaCache) {
        buildListenRankScopeSnapshot(ListenRankScope.ALL, allList, allPlayedMs, ascending, artistMetaCache)
    }
    val snapshotForScope: (ListenRankScope) -> ListenRankScopeSnapshot = { scope ->
        when (scope) {
            ListenRankScope.WEEK -> weekSnapshot
            ListenRankScope.MONTH -> monthSnapshot
            ListenRankScope.ALL -> allSnapshot
        }
    }
    val activeSnapshot = snapshotForScope(selectedScope)
    val rawScopeItems = activeSnapshot.rawItems
    val activePlayedMs = activeSnapshot.totalPlayedMs
    val sortedSongs = activeSnapshot.sortedSongs
    val sortedArtists = activeSnapshot.sortedArtists
    val totalPlayCount = activeSnapshot.totalPlayCount
    val songQueue = activeSnapshot.songQueue

    val jumpToScope: (ListenRankScope) -> Unit = { target ->
        val idx = target.ordinal.coerceIn(0, scopes.lastIndex)
        pagerScope.launch {
            if (reducedMotion) {
                pagerState.scrollToPage(idx)
            } else {
                pagerState.animateScrollToPage(
                    page = idx,
                    animationSpec = ConceptMotion.categoryContentSpring()
                )
            }
        }
    }
    val pagerProgressProvider: () -> Float = remember(pagerState, scopes.size) {
        {
            (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                .coerceIn(0f, (scopes.size - 1).coerceAtLeast(0).toFloat())
        }
    }

    val scopeTabs = remember(goldAccent) {
        scopes.map { scope ->
            ConceptCategoryTabItem(
                key = scope.key,
                label = scope.label,
                accentColor = goldAccent
            )
        }
    }

    var isListenRankTopBarScrolled by remember { mutableStateOf(false) }
    val listenRankAmbientState = rememberDetailAmbientAccentColor(
        coverUrl = sortedSongs.firstOrNull()?.song?.coverUrl,
        fallbackColor = goldAccent
    )

    ConceptStageBackground(
        modifier = Modifier
            .fillMaxSize()
            .detailAmbientHeaderWash(
                accentColorState = listenRankAmbientState,
                isDark = isDark,
                maxHeightDp = 290.dp
            )
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer(
                    isScrolled = isListenRankTopBarScrolled
                ) {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "听歌排行",
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 19.sp
                                )
                            )
                            Text(
                                text = "微风本机听歌记录",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = subText,
                                    fontSize = 11.sp
                                )
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        if (rawScopeItems.isNotEmpty()) {
                            IconButton(onClick = { ascending = !ascending }) {
                                Icon(
                                    imageVector = if (ascending) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward,
                                    contentDescription = if (ascending) "当前升序，点击切换降序" else "当前降序，点击切换升序",
                                    tint = goldAccent
                                )
                            }
                        }
                        Box {
                            IconButton(onClick = { showOverflowMenu = true }) {
                                Icon(
                                    imageVector = Icons.Rounded.MoreVert,
                                    contentDescription = "更多选项",
                                    tint = primaryText
                                )
                            }
                            com.concept.music.ui.components.ConceptAnchoredPopup(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false },
                                width = 186.dp,
                                alignment = Alignment.TopEnd,
                                anchorOffsetY = 44.dp,
                                cornerRadius = 18.dp
                            ) { requestAnimatedDismiss ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    com.concept.music.ui.components.ConceptPopupMenuItemRow(
                                        text = if (ascending) "切换为次数降序" else "切换为次数升序",
                                        icon = if (ascending) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                                        iconTint = goldAccent,
                                        onClick = {
                                            requestAnimatedDismiss { ascending = !ascending }
                                        }
                                    )
                                    com.concept.music.ui.components.ConceptPopupMenuItemRow(
                                        text = "清空本机听歌统计",
                                        icon = Icons.Rounded.DeleteOutline,
                                        tint = MaterialTheme.colorScheme.error,
                                        iconTint = MaterialTheme.colorScheme.error,
                                        onClick = {
                                            requestAnimatedDismiss { showClearConfirm = true }
                                        }
                                    )
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
                }
            }
        ) { innerPadding ->
            val horizontalPad = if (adaptive.isLargeScreenDevice) adaptive.horizontalContentPadding else 16.dp

            if (adaptive.useTwoPaneDetailLayout) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(horizontal = horizontalPad, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    // 平板左栏：周期切换 + 沉浸数据画报头
                    Column(
                        modifier = Modifier
                            .width(330.dp)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 112.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        ConceptSlidingCategoryTabs(
                            tabs = scopeTabs,
                            selectedKey = selectedScope.key,
                            onSelectTab = { key ->
                                scopes.find { it.key == key }?.let(jumpToScope)
                            },
                            itemSpacing = 20.dp,
                            fontSize = 15.sp,
                            indicatorWidth = 22.dp,
                            fillWidth = false,
                            pagerProgressProvider = pagerProgressProvider
                        )
                        ListenRankHeroCard(
                            scope = selectedScope,
                            dimension = dimension,
                            onDimensionChange = { dimension = it },
                            totalPlayCount = totalPlayCount,
                            trackCount = rawScopeItems.size,
                            artistCount = sortedArtists.size,
                            totalPlayedMs = activePlayedMs,
                            goldAccent = goldAccent,
                            isDark = isDark,
                            canPlay = songQueue.isNotEmpty(),
                            onPlayAll = {
                                if (songQueue.isNotEmpty()) onPlaySong(songQueue.first(), songQueue)
                            }
                        )
                    }

                    // 平板右栏：领奖台与开放式列表（原生 HorizontalPager 1:1 跟手滑切）
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        ListenRankContentStage(
                            pagerState = pagerState,
                            snapshotForScope = snapshotForScope,
                            dimension = dimension,
                            ascending = ascending,
                            currentPlayingSongId = currentPlayingSongId,
                            isPlaying = isPlaying,
                            goldAccent = goldAccent,
                            elevatedBg = elevatedBg,
                            isDark = isDark,
                            showHeroInsideList = false,
                            heroContent = {},
                            onPlaySong = onPlaySong,
                            onOpenArtist = onOpenArtist,
                            onOpenSongMore = onOpenSongMore,
                            onTopScrolledChanged = { isListenRankTopBarScrolled = it }
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .widthIn(max = 880.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // 单层清爽周期切换导航（与下方 HorizontalPager 1:1 实时跟手同步）
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = horizontalPad, vertical = 2.dp)
                    ) {
                        ConceptSlidingCategoryTabs(
                            tabs = scopeTabs,
                            selectedKey = selectedScope.key,
                            onSelectTab = { key ->
                                scopes.find { it.key == key }?.let(jumpToScope)
                            },
                            itemSpacing = 24.dp,
                            fontSize = 15.sp,
                            indicatorWidth = 22.dp,
                            fillWidth = false,
                            pagerProgressProvider = pagerProgressProvider
                        )
                    }

                    ListenRankContentStage(
                        pagerState = pagerState,
                        snapshotForScope = snapshotForScope,
                        dimension = dimension,
                        ascending = ascending,
                        currentPlayingSongId = currentPlayingSongId,
                        isPlaying = isPlaying,
                        goldAccent = goldAccent,
                        elevatedBg = elevatedBg,
                        isDark = isDark,
                        showHeroInsideList = true,
                        heroContent = { pageSnapshot ->
                            ListenRankHeroCard(
                                scope = pageSnapshot.scope,
                                dimension = dimension,
                                onDimensionChange = { dimension = it },
                                totalPlayCount = pageSnapshot.totalPlayCount,
                                trackCount = pageSnapshot.rawItems.size,
                                artistCount = pageSnapshot.sortedArtists.size,
                                totalPlayedMs = pageSnapshot.totalPlayedMs,
                                goldAccent = goldAccent,
                                isDark = isDark,
                                canPlay = pageSnapshot.songQueue.isNotEmpty(),
                                onPlayAll = {
                                    if (pageSnapshot.songQueue.isNotEmpty()) {
                                        onPlaySong(pageSnapshot.songQueue.first(), pageSnapshot.songQueue)
                                    }
                                },
                                modifier = Modifier.padding(horizontal = horizontalPad, vertical = 8.dp)
                            )
                        },
                        horizontalPadding = horizontalPad,
                        onPlaySong = onPlaySong,
                        onOpenArtist = onOpenArtist,
                        onOpenSongMore = onOpenSongMore,
                        onTopScrolledChanged = { isListenRankTopBarScrolled = it }
                    )
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("清空微风本机听歌排行？", fontWeight = FontWeight.ExtraBold) },
            text = { Text("将清除当前账号在微风本机累计的周榜、月榜与总榜收听频次统计，清除后不可恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        viewModel.clearLocalListenStats {
                            Toast.makeText(context, "已清空本机听歌排行记录", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("确认清空", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun ListenRankHeroCard(
    scope: ListenRankScope,
    dimension: ListenRankDimension,
    onDimensionChange: (ListenRankDimension) -> Unit,
    totalPlayCount: Int,
    trackCount: Int,
    artistCount: Int,
    totalPlayedMs: Long,
    goldAccent: Color,
    isDark: Boolean,
    canPlay: Boolean,
    onPlayAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val heroBrush = if (isDark) {
        Brush.linearGradient(
            colors = listOf(Color(0xFF2B2114), Color(0xFF1D1B28), Color(0xFF141826))
        )
    } else {
        Brush.linearGradient(
            colors = listOf(Color(0xFFFFF3DD), Color(0xFFFFF8ED), Color(0xFFF6F7FF))
        )
    }
    val onAccent = if (isDark) Color(0xFF241604) else Color.White

    Surface(
        shape = RoundedCornerShape(26.dp),
        color = Color.Transparent,
        shadowElevation = 0.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(heroBrush)
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${scope.periodDesc}微风收听统计",
                        color = goldAccent,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "$totalPlayCount",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Black,
                            lineHeight = 34.sp
                        )
                        Text(
                            text = "次播放",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }
                    Text(
                        text = if (trackCount > 0) {
                            "上榜 $trackCount 首歌 · $artistCount 位歌手 · 累计 ${formatListenDurationLabel(totalPlayedMs)}"
                        } else {
                            "单曲有效听满 50% 或 4 分钟将自动累计本机排行"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.width(12.dp))

                RefinedShortcutBadge(
                    glyph = LibraryShortcutGlyph.LISTEN_RANK,
                    accentColor = goldAccent,
                    size = 46.dp
                )
            }

            // 维度切换 + 播放榜单整合为单排清爽控件
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.10f else 0.06f)
                ) {
                    Row(
                        modifier = Modifier.padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        ListenRankDimension.entries.forEach { dim ->
                            val selected = dimension == dim
                            Surface(
                                shape = CircleShape,
                                color = if (selected) goldAccent else Color.Transparent,
                                modifier = Modifier.softClickable(pressScale = 0.95f) {
                                    onDimensionChange(dim)
                                }
                            ) {
                                Text(
                                    text = dim.label,
                                    color = if (selected) onAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                if (canPlay) {
                    Surface(
                        shape = CircleShape,
                        color = goldAccent.copy(alpha = if (isDark) 0.20f else 0.16f),
                        modifier = Modifier.softCardClickable(shape = CircleShape, onClick = onPlayAll)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "播放榜单",
                                tint = goldAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "播放全部",
                                color = goldAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
            }
        }
    }
}
