package com.concept.music.ui.home

import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import com.concept.music.data.kugou.AuthState
import com.concept.music.data.kugou.extractIsoDateFromText
import com.concept.music.data.kugou.formatChineseHistoryDisplayTitle
import com.concept.music.data.model.DailyHistoryEntry
import com.concept.music.data.model.FmChannel
import com.concept.music.data.model.RankItem
import com.concept.music.data.model.Song
import androidx.compose.ui.graphics.FilterQuality
import com.concept.music.ui.components.BadgeTag
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.viewmodel.PersonalFmDislikeUndoToken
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
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 每日推荐独立详情页（开放式无框大视野头部，严格刷新边界）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyRecommendScreen(
    viewModel: HomeViewModel,
    onBack: () -> Unit,
    onSongClick: (Song, List<Song>) -> Unit,
    currentSong: Song? = null,
    onSongMoreClick: (Song) -> Unit = {}
) {
    val todayDailySongs by viewModel.dailyRecommendSongs.collectAsState()
    val dailyHistoryEntries by viewModel.dailyHistoryEntries.collectAsState()
    val selectedDailyHistory by viewModel.selectedDailyHistory.collectAsState()
    val dailyHistorySongs by viewModel.dailyHistorySongs.collectAsState()
    val dailyHistoryLoading by viewModel.dailyHistoryLoading.collectAsState()
    val dailyRefreshing by viewModel.dailyRefreshing.collectAsState()
    val loading by viewModel.loading.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.loadDailyHistoryList()
    }
    DisposableEffect(Unit) {
        onDispose {
            if (viewModel.selectedDailyHistory.value != null) {
                viewModel.selectDailyHistory(null)
            }
        }
    }

    val dailySongs = if (selectedDailyHistory != null) dailyHistorySongs else todayDailySongs
    val isBusy = if (selectedDailyHistory != null) dailyHistoryLoading else (dailyRefreshing || loading)
    val today = remember { runCatching { LocalDate.now(DISCOVER_CHINA_ZONE) }.getOrElse { LocalDate.now() } }
    val activeDateParts = remember(selectedDailyHistory, today) {
        val histDate = selectedDailyHistory?.dateLabel.orEmpty()
        val parts = histDate.split("-", "/", ".")
        if (parts.size >= 3) {
            parts[1].padStart(2, '0') to parts[2].padStart(2, '0')
        } else {
            String.format("%02d", today.monthValue) to String.format("%02d", today.dayOfMonth)
        }
    }
    val monthStr = activeDateParts.first
    val dayStr = activeDateParts.second
    val activeDateDisplayLabel = remember(selectedDailyHistory, today) {
        parseDailyHistoryOptionLabels(selectedDailyHistory, today).third
    }

    ConceptStageBackground(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = if (selectedDailyHistory != null) "历史日推" else "每日推荐",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = MaterialTheme.colorScheme.onSurface)
                        }
                    },
                    actions = {
                        if (dailyHistoryEntries.isNotEmpty()) {
                            DailyHistoryDateSelectorButton(
                                today = today,
                                dailyHistoryEntries = dailyHistoryEntries,
                                selectedDailyHistory = selectedDailyHistory,
                                onSelectDailyHistory = { entry -> viewModel.selectDailyHistory(entry) }
                            )
                        }

                        var dailyRefreshSpin by remember { mutableIntStateOf(0) }
                        IconButton(
                            onClick = {
                                dailyRefreshSpin += 1
                                val curHist = selectedDailyHistory
                                if (curHist != null) {
                                    viewModel.selectDailyHistory(curHist)
                                } else {
                                    viewModel.refreshDailyRecommend()
                                }
                            },
                            enabled = !isBusy
                        ) {
                            ConceptFluidRefreshIcon(
                                tint = ConceptCoralAccent,
                                isRefreshing = isBusy,
                                spinTrigger = dailyRefreshSpin,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
            },
            containerColor = Color.Transparent
        ) { padding ->
            val dailyListState = rememberLazyListState()
            val dailyScope = rememberCoroutineScope()
            val displayedDailySongs by rememberProgressiveSongList(
                sourceSongs = dailySongs,
                listState = dailyListState,
                resetKey = selectedDailyHistory?.historyName ?: "daily_recommend",
                initialBatchSize = 40,
                microBatchSize = 15
            )
            val latestDailySongs by rememberUpdatedState(dailySongs)
            val curDailyPlayingId = currentSong?.id
            val curDailyPlayingHash = currentSong?.hash.orEmpty()
            val playingDailySongIndex = remember(dailySongs, curDailyPlayingId, curDailyPlayingHash) {
                if (curDailyPlayingId == null && curDailyPlayingHash.isEmpty()) -1
                else dailySongs.indexOfFirst { s ->
                    (curDailyPlayingId != null && s.id == curDailyPlayingId) ||
                        (curDailyPlayingHash.isNotEmpty() && s.hash.equals(curDailyPlayingHash, ignoreCase = true))
                }
            }
            val showDailyScrollTop by remember(dailySongs.size) {
                derivedStateOf {
                    dailyListState.firstVisibleItemIndex > 2 ||
                        (dailyListState.firstVisibleItemIndex == 2 && dailyListState.firstVisibleItemScrollOffset > 100)
                }
            }
            val dailyAdaptive = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.TopCenter
            ) {
            if (dailyAdaptive.useTwoPaneDetailLayout) {
                // 平板横屏双栏布局：左栏固定日推三叠封面与日期信息卡 + 右栏独立滚动双列推荐歌曲
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(28.dp),
                        color = conceptFloatingCardColor(),
                        modifier = Modifier
                            .width(300.dp)
                            .fillMaxHeight()
                            .padding(bottom = 96.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            StaggeredThreeCovers(
                                songs = dailySongs.take(3),
                                primarySize = 118.dp,
                                secondarySize = 100.dp,
                                tertiarySize = 86.dp
                            )
                            Spacer(modifier = Modifier.height(20.dp))
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = dayStr,
                                    color = ConceptCoralAccent,
                                    fontSize = 42.sp,
                                    fontWeight = FontWeight.Black
                                )
                                Text(
                                    text = " / $monthStr",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(bottom = 6.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = if (selectedDailyHistory != null) {
                                    "历史日推 · $activeDateDisplayLabel"
                                } else {
                                    "循着你的听歌轨迹 · 每日 0:00 更新"
                                },
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                            Spacer(modifier = Modifier.height(20.dp))
                            Button(
                                onClick = {
                                    if (dailySongs.isNotEmpty()) onSongClick(dailySongs.first(), dailySongs)
                                },
                                enabled = dailySongs.isNotEmpty(),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = ConceptCoralAccent, contentColor = Color.White),
                                modifier = Modifier.fillMaxWidth().height(46.dp)
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(19.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("播放全部", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                            }
                        }
                    }

                    LazyColumn(
                        state = dailyListState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentPadding = PaddingValues(bottom = 100.dp)
                    ) {
                        if (isBusy && dailySongs.isEmpty()) {
                            item {
                                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 72.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = ConceptCoralAccent, strokeWidth = 2.5.dp)
                                }
                            }
                        } else if (dailySongs.isEmpty() && !isBusy) {
                            item {
                                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 64.dp), contentAlignment = Alignment.Center) {
                                    Text("暂未获取到推荐歌曲，请点击右上角刷新", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        } else {
                            val dailyPairs = displayedDailySongs.mapIndexed { idx, s -> idx to s }.chunked(2)
                            itemsIndexed(
                                items = dailyPairs,
                                key = { pIdx, pair -> "daily_tp_pair_${pair.first().second.id}_$pIdx" },
                                contentType = { _, _ -> "song_pair_row" }
                            ) { _, pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    pair.forEach { (index, song) ->
                                        Box(modifier = Modifier.weight(1f)) {
                                            SongItemRow(
                                                song = song,
                                                orderIndex = index + 1,
                                                isPlaying = curDailyPlayingId != null && (curDailyPlayingId == song.id || (curDailyPlayingHash.isNotEmpty() && curDailyPlayingHash.equals(song.hash, ignoreCase = true))),
                                                onClick = { onSongClick(song, latestDailySongs) },
                                                onMoreClick = { onSongMoreClick(song) }
                                            )
                                        }
                                    }
                                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            } else {
            LazyColumn(
                state = dailyListState,
                modifier = Modifier
                    .widthIn(max = 960.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(bottom = 100.dp)
            ) {
                // 开放式日推头部（去除外层圆角卡片盒）
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StaggeredThreeCovers(
                            songs = dailySongs.take(3),
                            primarySize = 86.dp,
                            secondarySize = 74.dp,
                            tertiarySize = 64.dp
                        )

                        Spacer(modifier = Modifier.width(18.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = dayStr,
                                    color = ConceptCoralAccent,
                                    fontSize = 36.sp,
                                    fontWeight = FontWeight.Black
                                )
                                Text(
                                    text = " / $monthStr",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(bottom = 5.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (selectedDailyHistory != null) {
                                    "历史日推 · $activeDateDisplayLabel"
                                } else {
                                    "循着你的听歌轨迹 · 每日 0:00 更新"
                                },
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .softClickable(enabled = dailySongs.isNotEmpty()) {
                                        if (dailySongs.isNotEmpty()) onSongClick(dailySongs.first(), dailySongs)
                                    }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(ConceptCoralAccent),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "播放全部",
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (isBusy) {
                                    Spacer(modifier = Modifier.width(10.dp))
                                    CircularProgressIndicator(
                                        color = ConceptCoralAccent,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
                    )
                }

                if (dailySongs.isEmpty() && !isBusy) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 64.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("暂未获取到推荐歌曲，请点击右上角刷新", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else if (dailyAdaptive.useTwoColumnSongOrCardGrid) {
                    val dailyPairs = displayedDailySongs.mapIndexed { idx, s -> idx to s }.chunked(2)
                    itemsIndexed(
                        items = dailyPairs,
                        key = { pIdx, pair -> "daily_pair_${pair.first().second.id}_$pIdx" },
                        contentType = { _, _ -> "song_pair_row" }
                    ) { _, pair ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            pair.forEach { (index, song) ->
                                Box(modifier = Modifier.weight(1f)) {
                                    SongItemRow(
                                        song = song,
                                        orderIndex = index + 1,
                                        isPlaying = curDailyPlayingId != null && (curDailyPlayingId == song.id || (curDailyPlayingHash.isNotEmpty() && curDailyPlayingHash.equals(song.hash, ignoreCase = true))),
                                        onClick = { onSongClick(song, latestDailySongs) },
                                        onMoreClick = { onSongMoreClick(song) }
                                    )
                                }
                            }
                            if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                } else {
                    itemsIndexed(
                        items = displayedDailySongs,
                        key = { index, song -> "daily_page_${song.id}_$index" },
                        contentType = { _, _ -> "song_row" }
                    ) { index, song ->
                        Box(modifier = Modifier.padding(horizontal = 12.dp)) {
                            SongItemRow(
                                song = song,
                                orderIndex = index + 1,
                                isPlaying = curDailyPlayingId != null && (curDailyPlayingId == song.id || (curDailyPlayingHash.isNotEmpty() && curDailyPlayingHash.equals(song.hash, ignoreCase = true))),
                                onClick = { onSongClick(song, latestDailySongs) },
                                onMoreClick = { onSongMoreClick(song) }
                            )
                        }
                    }
                }
            }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 18.dp, bottom = 104.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FloatingScrollToTopButton(
                    visible = showDailyScrollTop,
                    accentColor = ConceptCoralAccent,
                    onClick = {
                        dailyScope.launch {
                            dailyListState.smoothFastScrollToItem(0)
                        }
                    }
                )

                AnimatedVisibility(
                    visible = playingDailySongIndex >= 0,
                    enter = fadeIn() + scaleIn(initialScale = 0.85f),
                    exit = fadeOut() + scaleOut(targetScale = 0.85f)
                ) {
                    FilledIconButton(
                        onClick = {
                            if (playingDailySongIndex >= 0) {
                                dailyScope.launch {
                                    val targetLazyIndex = when {
                                        dailyAdaptive.useTwoPaneDetailLayout ->
                                            (1 + playingDailySongIndex / 2 - 1).coerceAtLeast(0)
                                        dailyAdaptive.useTwoColumnSongOrCardGrid ->
                                            (2 + playingDailySongIndex / 2 - 1).coerceAtLeast(0)
                                        else ->
                                            (2 + playingDailySongIndex - 2).coerceAtLeast(0)
                                    }
                                    dailyListState.smoothFastScrollToItem(targetLazyIndex)
                                }
                            }
                        },
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = ConceptCoralAccent,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .size(42.dp)
                            .shadow(8.dp, CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MyLocation,
                            contentDescription = "定位当前播放歌曲",
                            tint = Color.White,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
            }
        }
    }
}

private data class DailyDatePickerOption(
    val entry: DailyHistoryEntry?,
    val dateText: String,
    val tagText: String,
    val buttonLabel: String
)

/**
 * 统一规范化每日推荐日期选项文案：
 * - 返回 `(dateText, tagText, buttonLabel)`，例如 `("11-28", "今天", "11-28 今天")`、`("11-27", "昨天", "11-27 昨天")`、`("11-25", "周三", "11-25 周三")`；
 * - 全部 7 天（含今日 + 过去 6 天）保持完全一致的视觉宽度与两列对齐结构，杜绝切换日期时按钮与弹窗晃动。
 */
internal fun parseDailyHistoryOptionLabels(
    entry: DailyHistoryEntry?,
    today: LocalDate
): Triple<String, String, String> {
    if (entry == null) {
        val mmDd = String.format(java.util.Locale.US, "%02d-%02d", today.monthValue, today.dayOfMonth)
        return Triple(mmDd, "今天", "$mmDd 今天")
    }
    val parsedDate = extractIsoDateFromText(entry.dateLabel, today.year, today)
        ?: extractIsoDateFromText(entry.compactDate, today.year, today)
        ?: extractIsoDateFromText(entry.historyName, today.year, today)
    if (parsedDate != null) {
        val formatted = formatChineseHistoryDisplayTitle(parsedDate, today)
        val parts = formatted.split(" ", limit = 2)
        val datePart = parts.getOrNull(0).orEmpty()
        val tagPart = parts.getOrNull(1).orEmpty()
        return Triple(datePart, tagPart, formatted)
    }
    val cleaned = entry.displayTitle.replace("·", " ").replace(Regex("\\s+"), " ").trim()
    val parts = cleaned.split(" ", limit = 2)
    return if (parts.size == 2) {
        Triple(parts[0], parts[1], cleaned)
    } else {
        Triple(cleaned.ifBlank { entry.dateLabel }, "", cleaned.ifBlank { entry.dateLabel })
    }
}

/**
 * 每日推荐右上角「固定锚点」历史日期切换胶囊与弹性悬浮菜单：
 * - 按钮采用固定宽度 (`120.dp`) 与 `Alignment.CenterEnd` 右对齐容器，切换任意日期时按钮与弹窗均 0px 位移；
 * - 弹窗采用 `Popup(alignment = Alignment.TopEnd)` 严格锁死右上角锚点与固定宽度 (`164.dp`)，
 *   配合弹性展开动效与珊瑚色滑动选中胶囊，支持查看含今日在内完整 7 天日推。
 */
@Composable
private fun DailyHistoryDateSelectorButton(
    today: LocalDate,
    dailyHistoryEntries: List<DailyHistoryEntry>,
    selectedDailyHistory: DailyHistoryEntry?,
    onSelectDailyHistory: (DailyHistoryEntry?) -> Unit
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    val options = remember(today, dailyHistoryEntries) {
        val todayTriple = parseDailyHistoryOptionLabels(null, today)
        val todayOpt = DailyDatePickerOption(
            entry = null,
            dateText = todayTriple.first,
            tagText = todayTriple.second,
            buttonLabel = todayTriple.third
        )
        val pastOpts = dailyHistoryEntries.take(6).map { entry ->
            val triple = parseDailyHistoryOptionLabels(entry, today)
            DailyDatePickerOption(
                entry = entry,
                dateText = triple.first,
                tagText = triple.second,
                buttonLabel = triple.third
            )
        }
        listOf(todayOpt) + pastOpts
    }

    val activeKey = selectedDailyHistory?.historyName
    val activeOption = remember(options, activeKey) {
        options.firstOrNull { it.entry?.historyName == activeKey } ?: options.first()
    }

    var showPopup by remember { mutableStateOf(false) }
    var isClosing by remember { mutableStateOf(false) }
    var isSelectingTransition by remember { mutableStateOf(false) }
    var displaySelectedKey by remember { mutableStateOf(activeKey) }
    val popupProgress = remember { Animatable(0f) }

    LaunchedEffect(activeKey, showPopup) {
        if (!showPopup) {
            displaySelectedKey = activeKey
        }
    }

    val closePopupAnimated: () -> Unit = remember(scope) {
        {
            if (showPopup && !isClosing) {
                isClosing = true
                scope.launch {
                    popupProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = 175,
                            easing = ConceptMotion.GentleSpatialExitEasing
                        )
                    )
                    showPopup = false
                    isClosing = false
                    isSelectingTransition = false
                }
            }
        }
    }

    LaunchedEffect(showPopup) {
        if (showPopup) {
            isClosing = false
            isSelectingTransition = false
            displaySelectedKey = activeKey
            popupProgress.snapTo(0f)
            popupProgress.animateTo(
                targetValue = 1f,
                animationSpec = ConceptMotion.floatingPopupSpring()
            )
        }
    }

    val isExpanded = showPopup && !isClosing
    val arrowRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = ConceptMotion.expressiveSpring(),
        label = "dailyHistoryArrowRotate"
    )
    val buttonBgColor by animateColorAsState(
        targetValue = ConceptCoralAccent.copy(alpha = if (isExpanded || selectedDailyHistory != null) 0.17f else 0.12f),
        animationSpec = tween(200),
        label = "dailyHistoryBtnBg"
    )

    Box(contentAlignment = Alignment.CenterEnd) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = buttonBgColor,
            shadowElevation = 0.dp,
            modifier = Modifier
                .padding(end = 4.dp)
                .width(120.dp)
                .height(34.dp)
                .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                    if (showPopup) {
                        closePopupAnimated()
                    } else {
                        showPopup = true
                    }
                }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = "切换日推日期",
                    tint = ConceptCoralAccent,
                    modifier = Modifier.size(14.5.dp)
                )
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedContent(
                        targetState = activeOption.buttonLabel,
                        transitionSpec = {
                            (fadeIn(tween(180)) + slideInVertically(tween(200)) { it / 3 }) togetherWith
                                (fadeOut(tween(130)) + slideOutVertically(tween(160)) { -it / 3 })
                        },
                        label = "dailyHistoryBtnLabel"
                    ) { label ->
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = ConceptCoralAccent,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = ConceptCoralAccent,
                    modifier = Modifier
                        .size(16.dp)
                        .graphicsLayer { rotationZ = arrowRotation }
                )
            }
        }

        if (showPopup) {
            val popupOffsetYPx = with(density) { 40.dp.roundToPx() }
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, popupOffsetYPx),
                onDismissRequest = { closePopupAnimated() },
                properties = PopupProperties(focusable = true)
            ) {
                val rowHeight = 38.dp
                val selectedIdx = options.indexOfFirst { it.entry?.historyName == displaySelectedKey }.coerceAtLeast(0)
                val highlightOffsetY by animateDpAsState(
                    targetValue = rowHeight * selectedIdx,
                    animationSpec = ConceptMotion.expressiveSpring(),
                    label = "dailyHistoryHighlightSlide"
                )

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = conceptSheetContainerColor().copy(alpha = 0.98f),
                    shadowElevation = 18.dp,
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .width(164.dp)
                        .graphicsLayer {
                            val rawP = popupProgress.value
                            val clampedP = rawP.coerceIn(0f, 1f)
                            val s = (0.84f + 0.16f * rawP).coerceIn(0.76f, 1.04f)
                            scaleX = s
                            scaleY = s
                            translationY = (1f - rawP) * -10.dp.toPx()
                            alpha = (clampedP * 1.12f).coerceIn(0f, 1f)
                            transformOrigin = TransformOrigin(0.92f, 0f)
                        }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Box(
                                modifier = Modifier
                                    .offset(y = highlightOffsetY)
                                    .fillMaxWidth()
                                    .height(rowHeight)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(ConceptCoralAccent.copy(alpha = 0.14f))
                            )

                            Column(modifier = Modifier.fillMaxWidth()) {
                                options.forEach { option ->
                                    val optKey = option.entry?.historyName
                                    val isSelected = optKey == displaySelectedKey
                                    val primaryColor by animateColorAsState(
                                        targetValue = if (isSelected) ConceptCoralAccent else MaterialTheme.colorScheme.onSurface,
                                        animationSpec = tween(180),
                                        label = "dailyHistDateColor_${optKey ?: "today"}"
                                    )
                                    val tagColor by animateColorAsState(
                                        targetValue = if (isSelected) ConceptCoralAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                                        animationSpec = tween(180),
                                        label = "dailyHistTagColor_${optKey ?: "today"}"
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(rowHeight)
                                            .clip(RoundedCornerShape(12.dp))
                                            .softClickable(
                                                enabled = !isClosing && !isSelectingTransition,
                                                pressScale = 0.97f
                                            ) {
                                                if (isSelectingTransition || isClosing) return@softClickable
                                                isSelectingTransition = true
                                                val changed = optKey != displaySelectedKey
                                                if (changed) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    displaySelectedKey = optKey
                                                    onSelectDailyHistory(option.entry)
                                                }
                                                scope.launch {
                                                    delay(if (changed) 195L else 80L)
                                                    closePopupAnimated()
                                                }
                                            }
                                            .padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = option.dateText,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontSize = 13.sp,
                                                fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium,
                                                fontFeatureSettings = "tnum"
                                            ),
                                            color = primaryColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (option.tagText.isNotEmpty()) {
                                            Text(
                                                text = option.tagText,
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    fontSize = 12.sp,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                                ),
                                                color = tagColor,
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
        }
    }
}
