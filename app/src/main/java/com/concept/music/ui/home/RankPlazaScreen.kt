package com.concept.music.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.AlbumItem
import com.concept.music.data.model.AlbumShopSection
import com.concept.music.data.model.ArtistItem
import com.concept.music.data.model.IpZoneItem
import com.concept.music.data.model.LongAudioRankSection
import com.concept.music.data.model.PlaylistItem
import com.concept.music.data.model.PlaylistTagItem
import com.concept.music.data.model.RankItem
import com.concept.music.data.model.RankPlazaTab
import com.concept.music.data.model.SceneCategoryItem
import com.concept.music.data.model.SheetRankItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.ThemePlaylistItem
import com.concept.music.ui.components.SongItemRow
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptAmberAccent
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.launch
import java.util.Locale

private fun formatPlazaPlayCount(count: Long): String {
    if (count <= 0L) return ""
    return when {
        count >= 100_000_000L -> String.format(Locale.US, "%.1f亿", count / 100_000_000.0)
        count >= 10_000L -> String.format(Locale.US, "%.1f万", count / 10_000.0)
        else -> count.toString()
    }
}

private fun rankPlazaTabAccent(tab: RankPlazaTab): Color = when (tab) {
    RankPlazaTab.SINGLE_RANKS -> ConceptCoralAccent
    RankPlazaTab.SINGERS -> ConceptVioletAccent
    RankPlazaTab.NEW_ALBUMS -> ConceptAmberAccent
    RankPlazaTab.PLAYLISTS -> ConceptCyanAccent
    RankPlazaTab.SCENES -> ConceptMintAccent
    RankPlazaTab.IP_ZONES -> ConceptPrimary
    RankPlazaTab.LONG_AUDIO -> ConceptAmberAccent
    RankPlazaTab.SHEET_MUSIC -> ConceptVioletAccent
}

/**
 * 酷狗官方「榜单广场」独立页面（Wave 4）：
 * - 核心热门优先：单曲榜（61 可播官方榜）→ 歌手榜 → 新碟·专辑 → 精选歌单（类目/主题/音效）；
 * - 特色衍生后置：场景热榜 → IP 专区 → 听书榜 → 曲谱榜（放在后方不优先展示，按需懒加载，零冷启动开销）；
 * - 点击歌手 / 专辑 / 歌单直接复用现有详情页，听书/曲谱支持一键转搜索试听原曲。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RankPlazaScreen(
    viewModel: HomeViewModel,
    initialTab: RankPlazaTab = RankPlazaTab.SINGLE_RANKS,
    onBack: () -> Unit,
    onOpenRank: (Int) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onSearchKeyword: (String) -> Unit,
    onPlaySong: (Song, List<Song>) -> Unit,
    currentSong: Song? = null,
    onSongMoreClick: (Song) -> Unit = {}
) {
    val ranks by viewModel.ranks.collectAsState()
    val coroutineScope = rememberCoroutineScope()
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var refreshSpin by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    val isScrolled by remember { derivedStateOf { listState.canScrollBackward } }

    // 主题歌单临时曲目抽屉
    var activeThemePlaylist by remember { mutableStateOf<ThemePlaylistItem?>(null) }
    var activeThemeSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var activeThemeLoading by remember { mutableStateOf(false) }

    val tabItems = remember {
        RankPlazaTab.entries.map { tab ->
            ConceptCategoryTabItem(
                key = tab.name,
                label = tab.label,
                accentColor = rankPlazaTabAccent(tab)
            )
        }
    }

    LaunchedEffect(activeTab) {
        listState.scrollToItem(0)
    }

    ConceptStageBackground(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    ConceptScrollAwareTopBarContainer(isScrolled = isScrolled) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = onBack) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = "返回"
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "榜单广场",
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 18.sp
                                        ),
                                        maxLines = 1
                                    )
                                    Text(
                                        text = if (activeTab.isSecondary) {
                                            "更多专区 · ${activeTab.subtitle}"
                                        } else {
                                            activeTab.subtitle
                                        },
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        refreshSpin += 1
                                        refreshTick += 1
                                    }
                                ) {
                                    ConceptFluidRefreshIcon(
                                        tint = rankPlazaTabAccent(activeTab),
                                        isRefreshing = false,
                                        spinTrigger = refreshSpin,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                            ConceptSlidingCategoryTabs(
                                tabs = tabItems,
                                selectedKey = activeTab.name,
                                onSelectTab = { key ->
                                    activeTab = RankPlazaTab.fromKey(key)
                                },
                                scrollable = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    when (activeTab) {
                        RankPlazaTab.SINGLE_RANKS -> SingleRanksPlazaPane(
                            ranks = ranks,
                            listState = listState,
                            onOpenRank = onOpenRank,
                            onJumpNewAlbums = { activeTab = RankPlazaTab.NEW_ALBUMS }
                        )
                        RankPlazaTab.SINGERS -> SingerRankPlazaPane(
                            viewModel = viewModel,
                            refreshTick = refreshTick,
                            listState = listState,
                            onOpenArtist = onOpenArtist
                        )
                        RankPlazaTab.NEW_ALBUMS -> AlbumRankPlazaPane(
                            viewModel = viewModel,
                            refreshTick = refreshTick,
                            listState = listState,
                            onOpenAlbum = onOpenAlbum
                        )
                        RankPlazaTab.PLAYLISTS -> PlaylistRankPlazaPane(
                            viewModel = viewModel,
                            refreshTick = refreshTick,
                            listState = listState,
                            onOpenPlaylist = onOpenPlaylist,
                            onOpenTheme = { theme ->
                                activeThemePlaylist = theme
                                activeThemeSongs = emptyList()
                                activeThemeLoading = true
                                coroutineScope.launch {
                                    activeThemeSongs = viewModel.loadThemePlaylistSongs(theme.id)
                                    activeThemeLoading = false
                                }
                            }
                        )
                        RankPlazaTab.SCENES -> SceneRankPlazaPane(
                            viewModel = viewModel,
                            refreshTick = refreshTick,
                            listState = listState,
                            onOpenPlaylist = onOpenPlaylist
                        )
                        RankPlazaTab.IP_ZONES -> IpZonePlazaPane(
                            viewModel = viewModel,
                            refreshTick = refreshTick,
                            listState = listState,
                            onOpenPlaylist = onOpenPlaylist,
                            onSearchKeyword = onSearchKeyword
                        )
                        RankPlazaTab.LONG_AUDIO -> LongAudioRankPlazaPane(
                            viewModel = viewModel,
                            refreshTick = refreshTick,
                            listState = listState,
                            onSearchKeyword = onSearchKeyword
                        )
                        RankPlazaTab.SHEET_MUSIC -> SheetMusicRankPlazaPane(
                            viewModel = viewModel,
                            refreshTick = refreshTick,
                            listState = listState,
                            onSearchKeyword = onSearchKeyword
                        )
                    }
                }
            }

            // 主题歌单曲目弹出抽屉
            activeThemePlaylist?.let { theme ->
                ConceptAnimatedOverlaySheet(
                    onDismiss = { activeThemePlaylist = null },
                    isLandscape = false,
                    zIndex = 80f
                ) {
                    Surface(
                        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                        color = conceptSheetContainerColor(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 580.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 18.dp, vertical = 14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = theme.title,
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (theme.subtitle.isNotBlank()) {
                                        Text(
                                            text = theme.subtitle,
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (activeThemeSongs.isNotEmpty()) {
                                    FilledTonalButton(
                                        onClick = { onPlaySong(activeThemeSongs.first(), activeThemeSongs) },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        modifier = Modifier.height(34.dp)
                                    ) {
                                        Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(2.dp))
                                        Text("全部播放", fontSize = 12.sp)
                                    }
                                }
                                IconButton(onClick = { activeThemePlaylist = null }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "关闭")
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            when {
                                activeThemeLoading -> PlazaLoadingBox("正在拉取主题歌单曲目...")
                                activeThemeSongs.isEmpty() -> PlazaEmptyBox("暂未解析到该主题的直出曲目，可点下方搜索试听") {
                                    activeThemePlaylist = null
                                    onSearchKeyword(theme.title)
                                }
                                else -> LazyColumn(
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    itemsIndexed(activeThemeSongs, key = { i, s -> "${s.id}_$i" }) { _, song ->
                                        SongItemRow(
                                            song = song,
                                            isPlaying = currentSong?.id == song.id,
                                            onClick = { onPlaySong(song, activeThemeSongs) },
                                            onMoreClick = { onSongMoreClick(song) }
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

@Composable
private fun PlazaFilterChipRow(
    options: List<Pair<String, String>>,
    selectedKey: String,
    accent: Color,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (key, label) ->
            val selected = key == selectedKey
            val shape = RoundedCornerShape(14.dp)
            Surface(
                shape = shape,
                color = if (selected) accent.copy(alpha = 0.16f) else conceptElevatedSurfaceColor(),
                modifier = Modifier.softCardClickable(shape = shape) { onSelect(key) }
            ) {
                Text(
                    text = label,
                    fontSize = 12.5.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun PlazaLoadingBox(hint: String = "正在加载酷狗官方榜单...") {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 84.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(strokeWidth = 2.6.dp, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(10.dp))
            Text(hint, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PlazaEmptyBox(message: String, onAction: (() -> Unit)? = null) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 72.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Rounded.LibraryMusic,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.size(38.dp)
            )
            Spacer(Modifier.height(8.dp))
            Text(message, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (onAction != null) {
                Spacer(Modifier.height(12.dp))
                FilledTonalButton(onClick = onAction) {
                    Text("去搜索看看", fontSize = 12.5.sp)
                }
            }
        }
    }
}

@Composable
private fun RankOrdinalBadge(index: Int) {
    val rankNum = index + 1
    val badgeColor = when (rankNum) {
        1 -> Color(0xFFE5A93B)
        2 -> Color(0xFF8FA3BA)
        3 -> Color(0xFFC97B4B)
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
    }
    Box(
        modifier = Modifier.width(28.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = rankNum.toString(),
            fontSize = if (rankNum <= 3) 16.sp else 13.5.sp,
            fontWeight = if (rankNum <= 3) FontWeight.ExtraBold else FontWeight.SemiBold,
            color = badgeColor
        )
    }
}

@Composable
private fun SingleRanksPlazaPane(
    ranks: List<RankItem>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onOpenRank: (Int) -> Unit,
    onJumpNewAlbums: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val categoryOrder = remember { listOf("官方热榜", "曲风流派", "特色热榜", "全球权威", "地区语种") }
    val grouped = remember(ranks, query) {
        val q = query.trim()
        val filtered = if (q.isBlank()) ranks else ranks.filter {
            it.rankName.contains(q, ignoreCase = true) ||
                it.category.contains(q, ignoreCase = true) ||
                it.intro.contains(q, ignoreCase = true)
        }
        val map = filtered.groupBy { it.category.ifBlank { "官方热榜" } }
        val orderedKeys = (categoryOrder.filter { map.containsKey(it) } + map.keys.filterNot { it in categoryOrder })
        orderedKeys.map { it to map[it].orEmpty() }
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 128.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "single_search") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("搜索 61 个官方单曲榜（如 飙升 / ACG / Billboard）", fontSize = 12.5.sp) },
                leadingIcon = { Icon(Icons.Rounded.Search, null, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Clear, "清空", modifier = Modifier.size(18.dp))
                        }
                    }
                },
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = conceptElevatedSurfaceColor(),
                    unfocusedContainerColor = conceptElevatedSurfaceColor(),
                    focusedBorderColor = ConceptCoralAccent.copy(alpha = 0.5f),
                    unfocusedBorderColor = Color.Transparent
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }
        item(key = "digital_album_hint") {
            val shape = RoundedCornerShape(14.dp)
            Surface(
                shape = shape,
                color = ConceptAmberAccent.copy(alpha = 0.10f),
                modifier = Modifier
                    .fillMaxWidth()
                    .softCardClickable(shape = shape, onClick = onJumpNewAlbums)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Album, null, tint = ConceptAmberAccent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "寻找数字专辑畅销榜？前往「新碟·专辑」唱片店查看",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(Icons.Rounded.ChevronRight, null, tint = ConceptAmberAccent, modifier = Modifier.size(16.dp))
                }
            }
        }
        grouped.forEach { (cat, list) ->
            item(key = "cat_header_$cat") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .height(15.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(rankCategoryAccentColor(cat))
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = cat,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${list.size} 榜",
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(list.chunked(2), key = { row -> "r_${row.joinToString("_") { it.rankId.toString() }}" }) { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    pair.forEach { item ->
                        val shape = RoundedCornerShape(16.dp)
                        Surface(
                            shape = shape,
                            color = conceptFloatingCardColor(),
                            modifier = Modifier
                                .weight(1f)
                                .softCardClickable(shape = shape) { onOpenRank(item.rankId) }
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AsyncImage(
                                    model = item.coverUrl,
                                    contentDescription = item.rankName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(conceptElevatedSurfaceColor())
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.rankName,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = buildString {
                                            append(item.updateFrequency.ifBlank { "每日更新" })
                                            if (item.isCityRank) append(" · 本地")
                                        },
                                        fontSize = 10.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SingerRankPlazaPane(
    viewModel: HomeViewModel,
    refreshTick: Int,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onOpenArtist: (String) -> Unit
) {
    // 酷狗 singer/list 官方枚举：type 0=全部 1=华语 2=欧美 3=日韩 4=日本 5=韩国；sextype 0=全部 1=男 2=女 3=组合
    var regionType by remember { mutableIntStateOf(0) }
    var sexType by remember { mutableIntStateOf(0) }
    var artists by remember { mutableStateOf<List<ArtistItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(regionType, sexType, refreshTick) {
        loading = true
        artists = viewModel.loadSingerRank(type = regionType, sexType = sexType, forceRefresh = refreshTick > 0)
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        PlazaFilterChipRow(
            options = listOf("0" to "全部地区", "1" to "华语", "2" to "欧美", "3" to "日韩", "6" to "其他"),
            selectedKey = regionType.toString(),
            accent = ConceptVioletAccent,
            onSelect = { regionType = it.toIntOrNull() ?: 0 }
        )
        PlazaFilterChipRow(
            options = listOf("0" to "全部", "1" to "男歌手", "2" to "女歌手", "3" to "乐队/组合"),
            selectedKey = sexType.toString(),
            accent = ConceptVioletAccent,
            onSelect = { sexType = it.toIntOrNull() ?: 0 }
        )
        when {
            loading -> PlazaLoadingBox("正在加载热门歌手榜...")
            artists.isEmpty() -> PlazaEmptyBox("暂无该筛选条件下的歌手榜数据")
            else -> LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 128.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(artists, key = { i, a -> "${a.id}_$i" }) { index, artist ->
                    val shape = RoundedCornerShape(16.dp)
                    Surface(
                        shape = shape,
                        color = conceptFloatingCardColor(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .softCardClickable(shape = shape) { onOpenArtist(artist.id) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RankOrdinalBadge(index)
                            Spacer(Modifier.width(8.dp))
                            AsyncImage(
                                model = artist.avatarUrl,
                                contentDescription = artist.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(conceptElevatedSurfaceColor())
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = artist.name,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val meta = buildList {
                                    if (artist.songCount > 0) add("${artist.songCount} 首歌")
                                    if (artist.albumCount > 0) add("${artist.albumCount} 张专辑")
                                    if (isEmpty() && artist.intro.isNotBlank()) add(artist.intro)
                                }.joinToString(" · ")
                                if (meta.isNotBlank()) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = meta,
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Icon(
                                Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumRankPlazaPane(
    viewModel: HomeViewModel,
    refreshTick: Int,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onOpenAlbum: (String) -> Unit
) {
    var mode by remember { mutableStateOf("new") } // new | shop
    var newAlbums by remember { mutableStateOf<List<AlbumItem>>(emptyList()) }
    var shopSections by remember { mutableStateOf<List<AlbumShopSection>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(mode, refreshTick) {
        loading = true
        if (mode == "new") {
            newAlbums = viewModel.loadNewAlbums(forceRefresh = refreshTick > 0)
        } else {
            shopSections = viewModel.loadAlbumShopSections(forceRefresh = refreshTick > 0)
        }
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        PlazaFilterChipRow(
            options = listOf("new" to "新碟上架", "shop" to "官方唱片店"),
            selectedKey = mode,
            accent = ConceptAmberAccent,
            onSelect = { mode = it }
        )
        when {
            loading -> PlazaLoadingBox("正在加载官方专辑榜...")
            mode == "new" && newAlbums.isEmpty() -> PlazaEmptyBox("暂无新碟上架数据")
            mode == "shop" && shopSections.isEmpty() -> PlazaEmptyBox("暂无唱片店专辑数据")
            mode == "new" -> LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 128.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(newAlbums, key = { i, a -> "${a.id}_$i" }) { idx, album ->
                    AlbumRankRowCard(index = idx, album = album, onClick = { onOpenAlbum(album.id) })
                }
            }
            else -> LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 128.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                shopSections.forEach { sec ->
                    item(key = "shop_sec_${sec.title}") {
                        Text(
                            text = sec.title,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                        )
                    }
                    itemsIndexed(sec.albums, key = { i, a -> "${sec.title}_${a.id}_$i" }) { idx, album ->
                        AlbumRankRowCard(index = idx, album = album, onClick = { onOpenAlbum(album.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumRankRowCard(index: Int, album: AlbumItem, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Surface(
        shape = shape,
        color = conceptFloatingCardColor(),
        modifier = Modifier
            .fillMaxWidth()
            .softCardClickable(shape = shape, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RankOrdinalBadge(index)
            Spacer(Modifier.width(8.dp))
            AsyncImage(
                model = album.coverUrl,
                contentDescription = album.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(conceptElevatedSurfaceColor())
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = album.name,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = listOfNotNull(
                        album.artist.takeIf { it.isNotBlank() },
                        album.publishDate.takeIf { it.isNotBlank() }
                    ).joinToString(" · ").ifBlank { "酷狗官方专辑" },
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (album.intro.isNotBlank()) {
                    Text(
                        text = album.intro,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun PlaylistRankPlazaPane(
    viewModel: HomeViewModel,
    refreshTick: Int,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onOpenPlaylist: (String) -> Unit,
    onOpenTheme: (ThemePlaylistItem) -> Unit
) {
    var mode by remember { mutableStateOf("special") } // special | theme | effect
    var tags by remember { mutableStateOf<List<PlaylistTagItem>>(emptyList()) }
    var selectedTagId by remember { mutableIntStateOf(0) }
    var playlists by remember { mutableStateOf<List<PlaylistItem>>(emptyList()) }
    var themes by remember { mutableStateOf<List<ThemePlaylistItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        tags = viewModel.loadPlaylistTags()
    }

    LaunchedEffect(mode, selectedTagId, refreshTick) {
        loading = true
        when (mode) {
            "special" -> playlists = viewModel.loadTopSpecialPlaylists(categoryId = selectedTagId, sort = 1, forceRefresh = refreshTick > 0)
            "theme" -> themes = viewModel.loadThemePlaylists(forceRefresh = refreshTick > 0)
            "effect" -> playlists = viewModel.loadSoundEffectPlaylists(forceRefresh = refreshTick > 0)
        }
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        PlazaFilterChipRow(
            options = listOf("special" to "类目精选", "theme" to "主题歌单", "effect" to "音效歌单"),
            selectedKey = mode,
            accent = ConceptCyanAccent,
            onSelect = { mode = it }
        )
        if (mode == "special" && tags.isNotEmpty()) {
            PlazaFilterChipRow(
                options = tags.take(24).map { it.id.toString() to it.name },
                selectedKey = selectedTagId.toString(),
                accent = ConceptCyanAccent,
                onSelect = { selectedTagId = it.toIntOrNull() ?: 0 }
            )
        }
        when {
            loading -> PlazaLoadingBox("正在加载精选歌单...")
            mode == "theme" && themes.isEmpty() -> PlazaEmptyBox("暂无主题歌单数据")
            mode != "theme" && playlists.isEmpty() -> PlazaEmptyBox("暂无该分类歌单")
            mode == "theme" -> LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 128.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(themes, key = { i, t -> "${t.id}_$i" }) { _, theme ->
                    val shape = RoundedCornerShape(16.dp)
                    Surface(
                        shape = shape,
                        color = conceptFloatingCardColor(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .softCardClickable(shape = shape) { onOpenTheme(theme) }
                    ) {
                        Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(
                                model = theme.coverUrl,
                                contentDescription = theme.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(58.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(conceptElevatedSurfaceColor())
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(theme.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val sub = listOfNotNull(
                                    theme.tag.takeIf { it.isNotBlank() },
                                    theme.subtitle.takeIf { it.isNotBlank() },
                                    formatPlazaPlayCount(theme.playCount).takeIf { it.isNotBlank() }?.let { "${it}播放" }
                                ).joinToString(" · ")
                                if (sub.isNotBlank()) {
                                    Spacer(Modifier.height(3.dp))
                                    Text(sub, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Icon(Icons.Rounded.PlayCircleOutline, null, tint = ConceptCyanAccent, modifier = Modifier.size(22.dp))
                        }
                    }
                }
            }
            else -> PlaylistGridLazyList(playlists = playlists, listState = listState, onOpenPlaylist = onOpenPlaylist)
        }
    }
}

@Composable
private fun PlaylistGridLazyList(
    playlists: List<PlaylistItem>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onOpenPlaylist: (String) -> Unit
) {
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 128.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(playlists.chunked(2), key = { row -> row.joinToString("_") { it.id } }) { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { pl ->
                    val shape = RoundedCornerShape(16.dp)
                    Surface(
                        shape = shape,
                        color = conceptFloatingCardColor(),
                        modifier = Modifier
                            .weight(1f)
                            .softCardClickable(shape = shape) { onOpenPlaylist(pl.id) }
                    ) {
                        Column {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                                    .background(conceptElevatedSurfaceColor())
                            ) {
                                AsyncImage(
                                    model = pl.coverUrl,
                                    contentDescription = pl.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                val countStr = formatPlazaPlayCount(pl.playCount)
                                if (countStr.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color.Black.copy(alpha = 0.52f),
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(6.dp)
                                    ) {
                                        Text(
                                            text = "▶ $countStr",
                                            fontSize = 10.sp,
                                            color = Color.White,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                Text(
                                    text = pl.name,
                                    fontSize = 12.8.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    minLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    lineHeight = 16.5.sp
                                )
                                val meta = listOfNotNull(
                                    pl.creatorName.takeIf { it.isNotBlank() },
                                    pl.trackCount.takeIf { it > 0 }?.let { "${it}首" }
                                ).joinToString(" · ")
                                if (meta.isNotBlank()) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(meta, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SceneRankPlazaPane(
    viewModel: HomeViewModel,
    refreshTick: Int,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onOpenPlaylist: (String) -> Unit
) {
    var categories by remember { mutableStateOf<List<SceneCategoryItem>>(emptyList()) }
    var selectedSceneId by remember { mutableStateOf("") }
    var sortKey by remember { mutableStateOf("hot") }
    var playlists by remember { mutableStateOf<List<PlaylistItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(refreshTick) {
        loading = true
        val cats = viewModel.loadSceneCategories(forceRefresh = refreshTick > 0)
        categories = cats
        if (selectedSceneId.isBlank() && cats.isNotEmpty()) {
            selectedSceneId = cats.first().id
        }
        if (selectedSceneId.isNotBlank()) {
            playlists = viewModel.loadScenePlaylists(selectedSceneId, sort = sortKey, forceRefresh = refreshTick > 0)
        }
        loading = false
    }

    LaunchedEffect(selectedSceneId, sortKey) {
        if (selectedSceneId.isBlank()) return@LaunchedEffect
        loading = true
        playlists = viewModel.loadScenePlaylists(selectedSceneId, sort = sortKey)
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (categories.isNotEmpty()) {
            PlazaFilterChipRow(
                options = categories.take(24).map { it.id to it.name },
                selectedKey = selectedSceneId,
                accent = ConceptMintAccent,
                onSelect = { selectedSceneId = it }
            )
            PlazaFilterChipRow(
                options = listOf("hot" to "最热", "rec" to "推荐", "new" to "最新"),
                selectedKey = sortKey,
                accent = ConceptMintAccent,
                onSelect = { sortKey = it }
            )
        }
        when {
            loading -> PlazaLoadingBox("正在加载场景热榜...")
            playlists.isEmpty() -> PlazaEmptyBox("暂无该场景的官方热榜歌单")
            else -> PlaylistGridLazyList(playlists = playlists, listState = listState, onOpenPlaylist = onOpenPlaylist)
        }
    }
}

@Composable
private fun IpZonePlazaPane(
    viewModel: HomeViewModel,
    refreshTick: Int,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onOpenPlaylist: (String) -> Unit,
    onSearchKeyword: (String) -> Unit
) {
    var zones by remember { mutableStateOf<List<IpZoneItem>>(emptyList()) }
    var selectedZone by remember { mutableStateOf<IpZoneItem?>(null) }
    var playlists by remember { mutableStateOf<List<PlaylistItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(refreshTick) {
        loading = true
        val loaded = viewModel.loadIpZones(forceRefresh = refreshTick > 0)
        zones = loaded
        if (selectedZone == null) {
            selectedZone = loaded.firstOrNull { it.ipId > 0 } ?: loaded.firstOrNull()
        }
        selectedZone?.takeIf { it.ipId > 0 }?.let {
            playlists = viewModel.loadIpZonePlaylists(it.ipId, forceRefresh = refreshTick > 0)
        }
        loading = false
    }

    LaunchedEffect(selectedZone?.id) {
        val z = selectedZone ?: return@LaunchedEffect
        if (z.ipId <= 0) {
            playlists = emptyList()
            return@LaunchedEffect
        }
        loading = true
        playlists = viewModel.loadIpZonePlaylists(z.ipId)
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (zones.isNotEmpty()) {
            PlazaFilterChipRow(
                options = zones.take(28).map { it.id to it.name },
                selectedKey = selectedZone?.id.orEmpty(),
                accent = ConceptPrimary,
                onSelect = { id -> selectedZone = zones.firstOrNull { it.id == id } }
            )
        }
        when {
            loading -> PlazaLoadingBox("正在加载 IP 专区...")
            zones.isEmpty() -> PlazaEmptyBox("暂无 IP 专区数据")
            playlists.isEmpty() -> PlazaEmptyBox("「${selectedZone?.name.orEmpty()}」暂无关联歌单") {
                selectedZone?.name?.takeIf { it.isNotBlank() }?.let(onSearchKeyword)
            }
            else -> PlaylistGridLazyList(playlists = playlists, listState = listState, onOpenPlaylist = onOpenPlaylist)
        }
    }
}

@Composable
private fun LongAudioRankPlazaPane(
    viewModel: HomeViewModel,
    refreshTick: Int,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onSearchKeyword: (String) -> Unit
) {
    var sections by remember { mutableStateOf<List<LongAudioRankSection>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(refreshTick) {
        loading = true
        sections = viewModel.loadLongAudioRankSections(forceRefresh = refreshTick > 0)
        loading = false
    }

    when {
        loading -> PlazaLoadingBox("正在加载官方听书榜...")
        sections.isEmpty() -> PlazaEmptyBox("暂无听书榜数据")
        else -> LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 128.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            sections.forEach { sec ->
                item(key = "la_sec_${sec.title}") {
                    Column(modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)) {
                        Text(sec.title, fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold)
                        if (sec.subtitle.isNotBlank()) {
                            Text(sec.subtitle, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                itemsIndexed(sec.items, key = { i, e -> "${sec.title}_${e.id}_$i" }) { idx, entry ->
                    val shape = RoundedCornerShape(16.dp)
                    Surface(
                        shape = shape,
                        color = conceptFloatingCardColor(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .softCardClickable(shape = shape) { onSearchKeyword(entry.title) }
                    ) {
                        Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            RankOrdinalBadge(idx)
                            Spacer(Modifier.width(8.dp))
                            AsyncImage(
                                model = entry.coverUrl,
                                contentDescription = entry.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(conceptElevatedSurfaceColor())
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entry.title, fontSize = 13.8.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val sub = listOfNotNull(
                                    entry.author.takeIf { it.isNotBlank() },
                                    entry.playCountText.takeIf { it.isNotBlank() }
                                ).joinToString(" · ")
                                if (sub.isNotBlank()) {
                                    Text(sub, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (entry.intro.isNotBlank()) {
                                    Text(entry.intro, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Icon(Icons.Rounded.Search, contentDescription = "搜索试听", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetMusicRankPlazaPane(
    viewModel: HomeViewModel,
    refreshTick: Int,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onSearchKeyword: (String) -> Unit
) {
    // 对齐 sheet_rank.js：1=吉他(2基础/0中级/1进阶), 3=钢琴(0基础/1进阶), 2=尤克里里(0基础/1进阶), 4=简谱(0基础)
    var instrument by remember { mutableIntStateOf(1) }
    var level by remember { mutableIntStateOf(0) }
    var itemsList by remember { mutableStateOf<List<SheetRankItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    val levelOptions = remember(instrument) {
        when (instrument) {
            1 -> listOf("2" to "基础", "0" to "中级", "1" to "进阶")
            4 -> listOf("0" to "基础")
            else -> listOf("0" to "基础", "1" to "进阶")
        }
    }

    LaunchedEffect(instrument, level, refreshTick) {
        loading = true
        itemsList = viewModel.loadSheetMusicRanks(instrument = instrument, level = level, forceRefresh = refreshTick > 0)
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        PlazaFilterChipRow(
            options = listOf("1" to "吉他", "3" to "钢琴", "2" to "尤克里里", "4" to "简谱"),
            selectedKey = instrument.toString(),
            accent = ConceptVioletAccent,
            onSelect = {
                val next = it.toIntOrNull() ?: 1
                instrument = next
                level = if (next == 1) 0 else 0
            }
        )
        if (levelOptions.size > 1) {
            PlazaFilterChipRow(
                options = levelOptions,
                selectedKey = level.toString(),
                accent = ConceptVioletAccent,
                onSelect = { level = it.toIntOrNull() ?: 0 }
            )
        }
        when {
            loading -> PlazaLoadingBox("正在加载官方曲谱榜...")
            itemsList.isEmpty() -> PlazaEmptyBox("暂无该乐器分类的曲谱榜数据")
            else -> LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 128.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(itemsList, key = { i, s -> "${s.id}_$i" }) { idx, sheet ->
                    val shape = RoundedCornerShape(16.dp)
                    Surface(
                        shape = shape,
                        color = conceptFloatingCardColor(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .softCardClickable(shape = shape) {
                                val kw = listOf(sheet.title, sheet.artist).filter { it.isNotBlank() }.joinToString(" ")
                                onSearchKeyword(kw)
                            }
                    ) {
                        Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            RankOrdinalBadge(idx)
                            Spacer(Modifier.width(8.dp))
                            AsyncImage(
                                model = sheet.coverUrl,
                                contentDescription = sheet.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(conceptElevatedSurfaceColor())
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(sheet.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val sub = listOfNotNull(
                                    sheet.artist.takeIf { it.isNotBlank() },
                                    "${sheet.instrumentLabel} · ${sheet.levelLabel}",
                                    formatPlazaPlayCount(sheet.playCount).takeIf { it.isNotBlank() }?.let { "${it}热度" }
                                ).joinToString(" · ")
                                Text(sub, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = ConceptVioletAccent.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = "听原曲",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = ConceptVioletAccent,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
