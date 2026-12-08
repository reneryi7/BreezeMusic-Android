package com.concept.music.ui.car

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.RankItem
import com.concept.music.data.model.Song
import com.concept.music.ui.components.normalizeKugouThumbUrl
import com.concept.music.ui.theme.*
import com.concept.music.ui.viewmodel.HomeViewModel
import com.concept.music.ui.viewmodel.PlayMode
import com.concept.music.ui.viewmodel.SearchViewModel
import kotlinx.coroutines.CancellationException

@Composable
internal fun CarChartsDrawerContent(
    homeViewModel: HomeViewModel,
    currentSongId: String?,
    thumbSizePx: Int,
    accentSecondary: Color,
    onPlay: (Song, List<Song>) -> Unit,
    onPlayNext: (Song) -> Unit
) {
    val ranks by homeViewModel.ranks.collectAsState()
    var selectedRank by remember { mutableStateOf<RankItem?>(null) }
    var rankSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var loadingRank by remember { mutableStateOf(false) }

    val selectedRankId = selectedRank?.rankId
    LaunchedEffect(selectedRankId) {
        val rankId = selectedRankId ?: run {
            rankSongs = emptyList()
            loadingRank = false
            return@LaunchedEffect
        }
        val cached = homeViewModel.getCachedRankSongs(rankId)
        rankSongs = cached
        loadingRank = true
        try {
            val loaded = runCatching { homeViewModel.getRankSongs(rankId) }.getOrElse { e ->
                if (e is CancellationException) throw e
                cached
            }
            if (loaded.isNotEmpty()) {
                rankSongs = loaded
            }
        } finally {
            loadingRank = false
        }
    }

    val isCoveredByHigherOverlay = LocalGlobalOverlayCoversNavContent.current
    BackHandler(enabled = selectedRank != null && !isCoveredByHigherOverlay) {
        selectedRank = null
    }

    val activeRank = selectedRank
    if (activeRank != null) {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color.White.copy(alpha = 0.10f),
                    modifier = Modifier.softCardClickable(
                        shape = RoundedCornerShape(14.dp),
                        onClick = { selectedRank = null }
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(activeRank.rankName, fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                    }
                }
                if (rankSongs.isNotEmpty()) {
                    CarChoicePill(
                        label = "播放榜单",
                        selected = true,
                        accent = accentSecondary,
                        onClick = { rankSongs.firstOrNull()?.let { onPlay(it, rankSongs) } }
                    )
                }
            }

            if (loadingRank && rankSongs.isEmpty()) {
                CarDrawerLoadingState("正在拉取「${activeRank.rankName}」...")
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 18.dp)
                ) {
                    itemsIndexed(rankSongs, key = { idx, s -> "rank_${activeRank.rankId}_${idx}_${s.id}" }) { idx, song ->
                        CarGlassSongRow(
                            index = idx + 1,
                            song = song,
                            isPlaying = song.id == currentSongId,
                            thumbSizePx = thumbSizePx,
                            accentColor = accentSecondary,
                            onClick = { onPlay(song, rankSongs) },
                            onPlayNext = { onPlayNext(song) }
                        )
                    }
                }
            }
        }
    } else if (ranks.isEmpty()) {
        CarDrawerEmptyState("正在加载巅峰排行榜...", "刷新") { homeViewModel.refresh() }
    } else {
        val categoryOrder = listOf("全部", "官方热榜", "曲风流派", "特色热榜", "全球权威", "地区语种")
        val categories = remember(ranks) {
            val present = ranks.map { it.category.ifBlank { "特色热榜" } }.toSet()
            categoryOrder.filter { it == "全部" || it in present }
        }
        var selectedCategory by remember { mutableStateOf("全部") }
        val displayRanks = remember(ranks, selectedCategory) {
            if (selectedCategory == "全部") ranks
            else ranks.filter { it.category.ifBlank { "特色热榜" } == selectedCategory }
        }
        Column(modifier = Modifier.fillMaxSize()) {
            if (categories.size > 2) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    categories.forEach { cat ->
                        val active = cat == selectedCategory
                        val shortLabel = when (cat) {
                            "官方热榜" -> "官方"
                            "曲风流派" -> "曲风"
                            "特色热榜" -> "特色"
                            "全球权威" -> "全球"
                            "地区语种" -> "地区"
                            else -> cat
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (active) accentSecondary.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.06f),
                            modifier = Modifier
                                .border(
                                    1.dp,
                                    if (active) accentSecondary.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.10f),
                                    RoundedCornerShape(14.dp)
                                )
                                .softCardClickable(shape = RoundedCornerShape(14.dp)) { selectedCategory = cat }
                        ) {
                            Text(
                                text = shortLabel,
                                color = if (active) Color.White else Color.White.copy(alpha = 0.72f),
                                fontSize = 13.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 180.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 18.dp)
            ) {
                itemsIndexed(displayRanks, key = { idx, rank -> "chart_${rank.rankId}_$idx" }) { _, rank ->
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.White.copy(alpha = 0.075f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(104.dp)
                        .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(20.dp))
                        .softCardClickable(
                            shape = RoundedCornerShape(20.dp),
                            onClick = { selectedRank = rank }
                        )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CarDownsampledCoverThumb(
                            url = rank.coverUrl,
                            sizePx = thumbSizePx,
                            modifier = Modifier
                                .size(74.dp)
                                .clip(RoundedCornerShape(16.dp))
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = rank.rankName,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = rank.updateFrequency.ifBlank { rank.category },
                                fontSize = 12.sp,
                                color = Color.White.copy(alpha = 0.62f),
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CarVoiceSearchDrawerContent(
    searchViewModel: SearchViewModel,
    currentSongId: String?,
    thumbSizePx: Int,
    accentSecondary: Color,
    onPlay: (Song, List<Song>) -> Unit,
    onPlayNext: (Song) -> Unit
) {
    val context = LocalContext.current
    val query by searchViewModel.query.collectAsState()
    val hasSearched by searchViewModel.hasSearched.collectAsState()
    val loading by searchViewModel.loading.collectAsState()
    val complexResult by searchViewModel.complexResult.collectAsState()
    val songResults by searchViewModel.songResults.collectAsState()
    val hotKeywords by searchViewModel.hotKeywords.collectAsState()
    val history by searchViewModel.searchHistory.collectAsState()

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isNotBlank()) {
                searchViewModel.search(spoken)
            }
        }
    }

    val flatResults = remember(complexResult.songs, songResults) {
        if (complexResult.songs.isNotEmpty()) complexResult.songs else songResults
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 大字搜索框 + 语音麦快捷按钮
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { searchViewModel.onQueryChange(it) },
                placeholder = { Text("说歌名、歌手或点击右侧语音点歌", fontSize = 14.5.sp, color = Color.White.copy(alpha = 0.48f)) },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(fontSize = 16.sp, color = Color.White, fontWeight = FontWeight.SemiBold),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { searchViewModel.search(query) }),
                trailingIcon = {
                    if (query.isNotBlank()) {
                        IconButton(onClick = { searchViewModel.onQueryChange("") }) {
                            Icon(Icons.Rounded.Clear, contentDescription = "清空", tint = Color.White.copy(alpha = 0.72f))
                        }
                    }
                },
                shape = RoundedCornerShape(18.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accentSecondary,
                    unfocusedBorderColor = Color.White.copy(alpha = 0.18f),
                    focusedContainerColor = Color.White.copy(alpha = 0.06f),
                    unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
                    cursorColor = accentSecondary
                ),
                modifier = Modifier.weight(1f)
            )

            // 语音点歌大麦按钮
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = accentSecondary.copy(alpha = 0.24f),
                modifier = Modifier
                    .size(56.dp)
                    .border(1.dp, accentSecondary.copy(alpha = 0.60f), RoundedCornerShape(18.dp))
                    .softCardClickable(
                        shape = RoundedCornerShape(18.dp),
                        onClick = {
                            val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                putExtra(RecognizerIntent.EXTRA_PROMPT, "请说出想听的歌名或歌手")
                            }
                            runCatching { voiceLauncher.launch(speechIntent) }.onFailure {
                                Toast.makeText(context, "当前车机未安装系统语音识别组件，可直接输入或呼唤车机语音助手", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Mic, contentDescription = "语音搜索", tint = accentSecondary, modifier = Modifier.size(26.dp))
                }
            }
        }

        if (!hasSearched || query.isBlank()) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (history.isNotEmpty()) {
                    item {
                        Text("最近搜过", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.64f))
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            history.take(10).forEach { kw ->
                                CarChoicePill(label = kw, selected = false, accent = accentSecondary) {
                                    searchViewModel.search(kw)
                                }
                            }
                        }
                    }
                }
                if (hotKeywords.isNotEmpty()) {
                    item {
                        Text("车载热搜", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.64f))
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            hotKeywords.take(14).forEach { kw ->
                                CarChoicePill(label = kw, selected = false, accent = ConceptMintAccent) {
                                    searchViewModel.search(kw)
                                }
                            }
                        }
                    }
                }
            }
        } else if (loading && flatResults.isEmpty()) {
            CarDrawerLoadingState("正在搜索「$query」...")
        } else if (flatResults.isEmpty()) {
            CarDrawerEmptyState("未找到与「$query」匹配的歌曲", "重新搜索") { searchViewModel.search(query) }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 18.dp)
            ) {
                itemsIndexed(flatResults, key = { idx, s -> "search_${idx}_${s.id}" }) { idx, song ->
                    CarGlassSongRow(
                        index = idx + 1,
                        song = song,
                        isPlaying = song.id == currentSongId,
                        thumbSizePx = thumbSizePx,
                        accentColor = accentSecondary,
                        onClick = { onPlay(song, flatResults) },
                        onPlayNext = { onPlayNext(song) }
                    )
                }
            }
        }
    }
}

@Composable
internal fun CarPlayQueueDrawerContent(
    queue: List<Song>,
    currentIndex: Int,
    playMode: PlayMode,
    thumbSizePx: Int,
    accentSecondary: Color,
    onCyclePlayMode: () -> Unit,
    onSelectSong: (Song) -> Unit
) {
    val modeLabel = when (playMode) {
        PlayMode.REPEAT_ALL -> "列表循环"
        PlayMode.SHUFFLE -> "随机播放"
        PlayMode.REPEAT_ONE -> "单曲循环"
    }
    val modeIcon = when (playMode) {
        PlayMode.REPEAT_ALL -> Icons.Rounded.Repeat
        PlayMode.SHUFFLE -> Icons.Rounded.Shuffle
        PlayMode.REPEAT_ONE -> Icons.Rounded.RepeatOne
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "当前待播 · 共 ${queue.size} 首",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White.copy(alpha = 0.72f)
            )
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = accentSecondary.copy(alpha = 0.20f),
                modifier = Modifier.softCardClickable(shape = RoundedCornerShape(14.dp), onClick = onCyclePlayMode)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(modeIcon, contentDescription = null, tint = accentSecondary, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(modeLabel, fontSize = 13.5.sp, fontWeight = FontWeight.ExtraBold, color = accentSecondary)
                }
            }
        }

        if (queue.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("当前待播队列为空", fontSize = 16.sp, color = Color.White.copy(alpha = 0.56f))
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 18.dp)
            ) {
                itemsIndexed(queue, key = { idx, s -> "q_${idx}_${s.id}" }) { idx, song ->
                    CarGlassSongRow(
                        index = idx + 1,
                        song = song,
                        isPlaying = idx == currentIndex,
                        thumbSizePx = thumbSizePx,
                        accentColor = accentSecondary,
                        onClick = { onSelectSong(song) },
                        onPlayNext = null
                    )
                }
            }
        }
    }
}

/**
 * 车机大行高毛玻璃单曲条目（>= 70dp 易于行车点选）：
 * 严格遵循 C2 裁剪规范：点击即播，右侧仅可选展示一枚轻触「下一首播放」图标，无复杂更多菜单。
 */
@Composable
internal fun CarGlassSongRow(
    index: Int,
    song: Song,
    isPlaying: Boolean,
    thumbSizePx: Int,
    accentColor: Color,
    onClick: () -> Unit,
    onPlayNext: (() -> Unit)?
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isPlaying) accentColor.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.055f),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .border(
                width = if (isPlaying) 1.2.dp else 0.8.dp,
                color = if (isPlaying) accentColor.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.07f),
                shape = RoundedCornerShape(18.dp)
            )
            .softCardClickable(shape = RoundedCornerShape(18.dp), onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = index.toString().padStart(2, '0'),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = if (isPlaying) accentColor else Color.White.copy(alpha = 0.45f),
                modifier = Modifier.width(28.dp)
            )

            CarDownsampledCoverThumb(
                url = song.coverUrl,
                sizePx = thumbSizePx,
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(12.dp))
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = song.title.ifBlank { "未知歌曲" },
                        fontSize = 15.5.sp,
                        fontWeight = if (isPlaying) FontWeight.ExtraBold else FontWeight.Bold,
                        color = if (isPlaying) accentColor else Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (song.isHiRes || song.isLossless) {
                        Spacer(modifier = Modifier.width(6.dp))
                        val badgeColor = if (song.isHiRes) VipGold else ConceptMintAccent
                        Surface(
                            shape = RoundedCornerShape(5.dp),
                            color = badgeColor.copy(alpha = 0.20f)
                        ) {
                            Text(
                                text = if (song.isHiRes) "Hi-Res" else "SQ",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = badgeColor,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = song.artist.ifBlank { "未知歌手" },
                    fontSize = 12.5.sp,
                    color = Color.White.copy(alpha = 0.64f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // C2：仅保留单枚轻触「下一首播放」图标
            if (onPlayNext != null) {
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.08f),
                    modifier = Modifier
                        .size(44.dp)
                        .softCardClickable(shape = CircleShape, onClick = onPlayNext)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.PlaylistPlay,
                            contentDescription = "下一首播放",
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun CarGlassPlaylistRow(
    playlist: Playlist,
    thumbSizePx: Int,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color.White.copy(alpha = 0.06f),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 74.dp)
            .softCardClickable(shape = RoundedCornerShape(18.dp), onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CarDownsampledCoverThumb(
                url = playlist.coverUrl,
                sizePx = thumbSizePx,
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(14.dp))
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = playlist.title.ifBlank { "未命名歌单" },
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = if (playlist.trackCount > 0) "${playlist.trackCount} 首" else if (playlist.isCreatedByMe) "自建歌单" else "收藏歌单",
                    fontSize = 12.5.sp,
                    color = Color.White.copy(alpha = 0.62f)
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.45f)
            )
        }
    }
}

@Composable
internal fun CarLibraryQuickTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = accent.copy(alpha = 0.14f),
        modifier = modifier
            .height(78.dp)
            .border(1.dp, accent.copy(alpha = 0.32f), RoundedCornerShape(18.dp))
            .softCardClickable(shape = RoundedCornerShape(18.dp), onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(accent.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            }
            Spacer(modifier = Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 1)
                Text(subtitle, fontSize = 11.5.sp, color = Color.White.copy(alpha = 0.66f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun CarDownsampledCoverThumb(
    url: String,
    sizePx: Int,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Box(
        modifier = modifier.background(Color(0xFF152033)),
        contentAlignment = Alignment.Center
    ) {
        if (url.isNotBlank()) {
            val normalizedUrl = remember(url, sizePx) {
                normalizeKugouThumbUrl(url, if (sizePx <= 180) "150" else "240")
            }
            val req = remember(normalizedUrl, sizePx) {
                val cacheKey = "${normalizedUrl}#sq_${sizePx}"
                ImageRequest.Builder(context)
                    .data(normalizedUrl)
                    .size(sizePx, sizePx)
                    .precision(Precision.INEXACT)
                    .memoryCacheKey(cacheKey)
                    .diskCacheKey(normalizedUrl)
                    .allowHardware(Build.VERSION.SDK_INT < 34)
                    .build()
            }
            AsyncImage(
                model = req,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = ConceptCyanAccent.copy(alpha = 0.65f))
        }
    }
}

@Composable
internal fun CarDrawerLoadingState(message: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(color = ConceptCyanAccent, strokeWidth = 3.dp)
            Text(message, fontSize = 14.5.sp, color = Color.White.copy(alpha = 0.72f))
        }
    }
}

@Composable
internal fun CarDrawerEmptyState(
    text: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Text(text, fontSize = 15.sp, color = Color.White.copy(alpha = 0.70f))
            CarChoicePill(label = actionLabel, selected = true, accent = ConceptCyanAccent, onClick = onAction)
        }
    }
}
