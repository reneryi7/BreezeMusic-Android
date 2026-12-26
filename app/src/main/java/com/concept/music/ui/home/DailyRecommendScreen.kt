package com.concept.music.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.concept.music.data.kugou.extractIsoDateFromText
import com.concept.music.data.kugou.formatChineseHistoryDisplayTitle
import com.concept.music.data.model.DailyHistoryEntry
import com.concept.music.data.model.Song
import com.concept.music.ui.components.ConceptAnchoredPopup
import com.concept.music.ui.components.DetailPrimaryPlayAllPill
import com.concept.music.ui.components.DetailShuffleIconButton
import com.concept.music.ui.components.FloatingLocateCurrentSongButton
import com.concept.music.ui.components.FloatingScrollToTopButton
import com.concept.music.ui.components.SongItemRow
import com.concept.music.ui.components.conceptSoftPopupShadow
import com.concept.music.ui.components.detailAmbientHeaderWash
import com.concept.music.ui.components.formatSongsTotalDurationLabel
import com.concept.music.ui.components.rememberDetailAmbientAccentColor
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.rememberProgressiveSongList
import com.concept.music.ui.components.resolveContrastInkOnAccent
import com.concept.music.ui.components.smoothFastScrollToItem
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimaryDark
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.conceptBackdropSource
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.rememberConceptBackdropState
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.Locale

private val ENGLISH_MONTH_ABBR = arrayOf(
    "JAN", "FEB", "MAR", "APR", "MAY", "JUN",
    "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"
)

/**
 * 为浅色/深色表面推导高可读性的动态强调文字色，避免过亮粉/浅黄在浅底发白或过暗蓝在深底发沉
 */
private fun resolveDailyReadableAccent(accent: Color, isDark: Boolean): Color {
    val lum = accent.luminance()
    return when {
        !isDark && lum > 0.44f -> Color(
            red = (accent.red * 0.72f).coerceIn(0f, 1f),
            green = (accent.green * 0.72f).coerceIn(0f, 1f),
            blue = (accent.blue * 0.72f).coerceIn(0f, 1f),
            alpha = 1f
        )
        isDark && lum < 0.22f -> Color(
            red = (accent.red + (1f - accent.red) * 0.42f).coerceIn(0f, 1f),
            green = (accent.green + (1f - accent.green) * 0.42f).coerceIn(0f, 1f),
            blue = (accent.blue + (1f - accent.blue) * 0.42f).coerceIn(0f, 1f),
            alpha = 1f
        )
        else -> accent
    }
}

/**
 * 每日推荐独立详情页（居中沉浸专辑舞台风：对称轻翼大主封面 + 玻璃日期邮票 + 对称居中播放/随机 + 零冗余顶栏）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyRecommendScreen(
    viewModel: HomeViewModel,
    onBack: () -> Unit,
    onSongClick: (Song, List<Song>) -> Unit,
    onShufflePlay: ((List<Song>) -> Unit)? = null,
    currentSong: Song? = null,
    onSongMoreClick: (Song) -> Unit = {}
) {
    val todayDailySongs by viewModel.dailyRecommendSongs.collectAsStateWithLifecycle()
    val dailyHistoryEntries by viewModel.dailyHistoryEntries.collectAsStateWithLifecycle()
    val selectedDailyHistory by viewModel.selectedDailyHistory.collectAsStateWithLifecycle()
    val dailyHistorySongs by viewModel.dailyHistorySongs.collectAsStateWithLifecycle()
    val dailyHistoryLoading by viewModel.dailyHistoryLoading.collectAsStateWithLifecycle()
    val dailyRefreshing by viewModel.dailyRefreshing.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()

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
        val parsed = extractIsoDateFromText(histDate, today.year, today)
            ?: selectedDailyHistory?.compactDate?.let { extractIsoDateFromText(it, today.year, today) }
            ?: selectedDailyHistory?.historyName?.let { extractIsoDateFromText(it, today.year, today) }
            ?: today
        val m = String.format(Locale.US, "%02d", parsed.monthValue)
        val d = String.format(Locale.US, "%02d", parsed.dayOfMonth)
        val mAbbr = ENGLISH_MONTH_ABBR.getOrElse(parsed.monthValue - 1) { "MIX" }
        Triple(m, d, mAbbr)
    }
    val monthStr = activeDateParts.first
    val dayStr = activeDateParts.second
    val monthAbbr = activeDateParts.third
    val activeDateDisplayLabel = remember(selectedDailyHistory, today) {
        parseDailyHistoryOptionLabels(selectedDailyHistory, today).third
    }
    val totalDurationLabel = remember(dailySongs) { formatSongsTotalDurationLabel(dailySongs) }

    val dailyListState = rememberLazyListState()
    val dailyScope = rememberCoroutineScope()
    val dailyAdaptive = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
    val isDarkDaily = LocalIsDarkTheme.current
    val reducedMotion = LocalReducedMotionEnabled.current

    val isDailyTopBarScrolled by remember { derivedStateOf { dailyListState.canScrollBackward } }
    val showCollapsedDailyHero by remember(dailyAdaptive.useTwoPaneDetailLayout) {
        derivedStateOf {
            !dailyAdaptive.useTwoPaneDetailLayout &&
                (dailyListState.firstVisibleItemIndex > 0 || dailyListState.firstVisibleItemScrollOffset > 380)
        }
    }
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
    val dailyAmbientState = rememberDetailAmbientAccentColor(
        coverUrl = dailySongs.firstOrNull()?.coverUrl,
        fallbackColor = ConceptCoralAccent
    )
    val dailyBackdropState = rememberConceptBackdropState()
    var minVisibleDailySongs by remember(selectedDailyHistory?.historyName) { mutableIntStateOf(0) }
    val displayedDailySongs by rememberProgressiveSongList(
        sourceSongs = dailySongs,
        listState = dailyListState,
        resetKey = selectedDailyHistory?.historyName ?: "daily_recommend",
        initialBatchSize = 40,
        microBatchSize = 15,
        minVisibleCount = minVisibleDailySongs
    )
    val triggerDailyShuffle: () -> Unit = {
        if (dailySongs.isNotEmpty()) {
            if (onShufflePlay != null) onShufflePlay(dailySongs)
            else onSongClick(dailySongs.random(), dailySongs)
        }
    }

    val eyebrowText = remember(dailySongs.size, totalDurationLabel) {
        buildList {
            add("DAILY MIX")
            if (dailySongs.isNotEmpty()) add("${dailySongs.size} 首")
            if (totalDurationLabel.isNotEmpty()) add(totalDurationLabel)
        }.joinToString(" · ")
    }
    val heroTitle = if (selectedDailyHistory != null) "历史日推 · $activeDateDisplayLabel" else "今日推荐"
    val heroSubtitle = if (selectedDailyHistory != null) {
        "回溯 ${monthStr.toIntOrNull() ?: monthStr} 月 ${dayStr.toIntOrNull() ?: dayStr} 日的专属推荐"
    } else {
        "循着你的听歌轨迹 · 每日 0:00 焕新"
    }

    Box(modifier = Modifier.fillMaxSize()) {
        ConceptStageBackground(
            modifier = Modifier
                .fillMaxSize()
                .detailAmbientHeaderWash(
                    accentColorState = dailyAmbientState,
                    isDark = isDarkDaily,
                    maxHeightDp = 420.dp
                )
                .conceptBackdropSource(
                    state = dailyBackdropState,
                    enabled = showDailyScrollTop || playingDailySongIndex >= 0
                )
        ) {
            Scaffold(
                topBar = {
                    com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer(
                        isScrolled = isDailyTopBarScrolled
                    ) {
                        TopAppBar(
                            title = {
                                AnimatedVisibility(
                                    visible = showCollapsedDailyHero || dailyAdaptive.useTwoPaneDetailLayout,
                                    enter = fadeIn(tween(if (reducedMotion) 90 else 180)),
                                    exit = fadeOut(tween(if (reducedMotion) 80 else 140))
                                ) {
                                    Text(
                                        text = if (selectedDailyHistory != null) "历史日推" else "今日推荐",
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 18.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            },
                            navigationIcon = {
                                IconButton(onClick = onBack) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = "返回",
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            },
                            actions = {
                                val topBarAccent = dailyAmbientState.value
                                val topBarReadableAccent = resolveDailyReadableAccent(topBarAccent, isDarkDaily)
                                AnimatedVisibility(
                                    visible = showCollapsedDailyHero && dailySongs.isNotEmpty(),
                                    enter = fadeIn(tween(if (reducedMotion) 90 else 180)),
                                    exit = fadeOut(tween(if (reducedMotion) 80 else 140))
                                ) {
                                    val miniInk = resolveContrastInkOnAccent(topBarAccent)
                                    Surface(
                                        shape = CircleShape,
                                        color = topBarAccent,
                                        modifier = Modifier
                                            .padding(end = 6.dp)
                                            .softCardClickable(shape = CircleShape) {
                                                if (dailySongs.isNotEmpty()) {
                                                    onSongClick(dailySongs.first(), dailySongs)
                                                }
                                            }
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.5.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.PlayArrow,
                                                contentDescription = "播放全部",
                                                tint = miniInk,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Spacer(modifier = Modifier.width(2.dp))
                                            Text(
                                                text = "播放",
                                                color = miniInk,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                        }
                                    }
                                }

                                if (dailyHistoryEntries.isNotEmpty()) {
                                    DailyHistoryDateSelectorButton(
                                        today = today,
                                        dailyHistoryEntries = dailyHistoryEntries,
                                        selectedDailyHistory = selectedDailyHistory,
                                        accentColor = topBarReadableAccent,
                                        onSelectDailyHistory = { entry -> viewModel.selectDailyHistory(entry) }
                                    )
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                        )
                    }
                },
                containerColor = Color.Transparent
            ) { padding ->
                val latestDailySongs by rememberUpdatedState(dailySongs)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.TopCenter
                ) {
                    if (dailyAdaptive.useTwoPaneDetailLayout) {
                        // 平板横屏双栏布局：左栏固定居中沉浸专辑舞台卡 + 右栏独立滚动双列曲目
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
                                    .width(316.dp)
                                    .fillMaxHeight()
                                    .padding(bottom = 96.dp)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(horizontal = 20.dp, vertical = 24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    val heroAccent = dailyAmbientState.value
                                    val readableAccent = resolveDailyReadableAccent(heroAccent, isDarkDaily)
                                    DailyCenteredAlbumStageArtwork(
                                        songs = dailySongs.take(3),
                                        monthAbbr = monthAbbr,
                                        dayStr = dayStr,
                                        accentColor = heroAccent,
                                        isDark = isDarkDaily,
                                        primarySize = 156.dp,
                                        wingSize = 116.dp,
                                        wingOffsetX = 48.dp
                                    )
                                    Spacer(modifier = Modifier.height(18.dp))
                                    Text(
                                        text = eyebrowText,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = readableAccent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 1.3.sp,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        textAlign = TextAlign.Center,
                                        maxLines = 1
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = heroTitle,
                                        style = MaterialTheme.typography.headlineSmall.copy(
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 22.sp,
                                            color = MaterialTheme.colorScheme.onSurface
                                        ),
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(5.dp))
                                    Text(
                                        text = heroSubtitle,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.84f),
                                            fontSize = 12.sp
                                        ),
                                        textAlign = TextAlign.Center,
                                        maxLines = 2
                                    )
                                    Spacer(modifier = Modifier.height(20.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        DetailPrimaryPlayAllPill(
                                            label = "播放全部",
                                            accentColor = heroAccent,
                                            enabled = dailySongs.isNotEmpty(),
                                            height = 44.dp,
                                            onClick = {
                                                if (dailySongs.isNotEmpty()) onSongClick(dailySongs.first(), dailySongs)
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                        DetailShuffleIconButton(
                                            enabled = dailySongs.isNotEmpty(),
                                            size = 44.dp,
                                            onClick = triggerDailyShuffle
                                        )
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
                                        Box(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 72.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CircularProgressIndicator(
                                                color = resolveDailyReadableAccent(dailyAmbientState.value, isDarkDaily),
                                                strokeWidth = 2.5.dp
                                            )
                                        }
                                    }
                                } else if (dailySongs.isEmpty() && !isBusy) {
                                    item {
                                        DailyEmptyStateBox(
                                            accentColor = resolveDailyReadableAccent(dailyAmbientState.value, isDarkDaily),
                                            onRetry = {
                                                val curHist = selectedDailyHistory
                                                if (curHist != null) viewModel.selectDailyHistory(curHist)
                                                else viewModel.refreshDailyRecommend()
                                            }
                                        )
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
                                                        isPlaying = curDailyPlayingId != null && (
                                                            curDailyPlayingId == song.id ||
                                                                (curDailyPlayingHash.isNotEmpty() && curDailyPlayingHash.equals(song.hash, ignoreCase = true))
                                                            ),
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
                            contentPadding = PaddingValues(bottom = 104.dp)
                        ) {
                            // 居中沉浸专辑舞台头部（外层只缩放/位移不设 alpha 防止切柔影；补 else 终态兜底）
                            item(key = "daily_centered_stage_hero", contentType = "daily_hero") {
                                val heroAccent = dailyAmbientState.value
                                val readableAccent = resolveDailyReadableAccent(heroAccent, isDarkDaily)
                                val scrollProgressProvider: () -> Float = {
                                    if (reducedMotion) 0f
                                    else if (dailyListState.firstVisibleItemIndex == 0) {
                                        (dailyListState.firstVisibleItemScrollOffset / 520f).coerceIn(0f, 1f)
                                    } else {
                                        1f
                                    }
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 24.dp)
                                        .padding(top = 6.dp, bottom = 14.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .graphicsLayer {
                                                if (!reducedMotion) {
                                                    val p = scrollProgressProvider()
                                                    val s = 1f - 0.06f * p
                                                    scaleX = s
                                                    scaleY = s
                                                    translationY = p * 22f
                                                }
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        DailyCenteredAlbumStageArtwork(
                                            songs = dailySongs.take(3),
                                            monthAbbr = monthAbbr,
                                            dayStr = dayStr,
                                            accentColor = heroAccent,
                                            isDark = isDarkDaily,
                                            primarySize = 166.dp,
                                            wingSize = 122.dp,
                                            wingOffsetX = 56.dp,
                                            scrollProgressProvider = scrollProgressProvider
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(18.dp))

                                    Text(
                                        text = eyebrowText,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = readableAccent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 1.4.sp,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        textAlign = TextAlign.Center,
                                        maxLines = 1
                                    )

                                    Spacer(modifier = Modifier.height(6.dp))

                                    Text(
                                        text = heroTitle,
                                        style = MaterialTheme.typography.headlineSmall.copy(
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 24.sp,
                                            letterSpacing = 0.3.sp,
                                            color = MaterialTheme.colorScheme.onSurface
                                        ),
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )

                                    Spacer(modifier = Modifier.height(5.dp))

                                    Text(
                                        text = heroSubtitle,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.84f),
                                            fontSize = 12.5.sp
                                        ),
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )

                                    Spacer(modifier = Modifier.height(18.dp))

                                    // 对称居中主播放胶囊 + 纯 UI 图标随机按钮
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        DetailPrimaryPlayAllPill(
                                            label = "播放全部",
                                            accentColor = heroAccent,
                                            enabled = dailySongs.isNotEmpty(),
                                            height = 44.dp,
                                            onClick = {
                                                if (dailySongs.isNotEmpty()) {
                                                    onSongClick(dailySongs.first(), dailySongs)
                                                }
                                            },
                                            modifier = Modifier.widthIn(min = 158.dp)
                                        )
                                        DetailShuffleIconButton(
                                            enabled = dailySongs.isNotEmpty(),
                                            size = 44.dp,
                                            onClick = triggerDailyShuffle
                                        )
                                    }

                                    if (isBusy && dailySongs.isNotEmpty()) {
                                        Spacer(modifier = Modifier.height(10.dp))
                                        CircularProgressIndicator(
                                            color = readableAccent,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }

                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
                                )
                            }

                            if (isBusy && dailySongs.isEmpty()) {
                                item {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 56.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(
                                            color = resolveDailyReadableAccent(dailyAmbientState.value, isDarkDaily),
                                            strokeWidth = 2.5.dp
                                        )
                                    }
                                }
                            } else if (dailySongs.isEmpty() && !isBusy) {
                                item {
                                    DailyEmptyStateBox(
                                        accentColor = resolveDailyReadableAccent(dailyAmbientState.value, isDarkDaily),
                                        onRetry = {
                                            val curHist = selectedDailyHistory
                                            if (curHist != null) viewModel.selectDailyHistory(curHist)
                                            else viewModel.refreshDailyRecommend()
                                        }
                                    )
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
                                                    isPlaying = curDailyPlayingId != null && (
                                                        curDailyPlayingId == song.id ||
                                                            (curDailyPlayingHash.isNotEmpty() && curDailyPlayingHash.equals(song.hash, ignoreCase = true))
                                                        ),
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
                                            isPlaying = curDailyPlayingId != null && (
                                                curDailyPlayingId == song.id ||
                                                    (curDailyPlayingHash.isNotEmpty() && curDailyPlayingHash.equals(song.hash, ignoreCase = true))
                                                ),
                                            onClick = { onSongClick(song, latestDailySongs) },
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

        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 18.dp, bottom = 104.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val fabReadableAccent = resolveDailyReadableAccent(dailyAmbientState.value, isDarkDaily)
            FloatingScrollToTopButton(
                visible = showDailyScrollTop,
                accentColor = fabReadableAccent,
                backdropState = dailyBackdropState,
                onClick = {
                    dailyScope.launch {
                        dailyListState.smoothFastScrollToItem(0)
                    }
                }
            )

            FloatingLocateCurrentSongButton(
                visible = playingDailySongIndex >= 0,
                accentColor = fabReadableAccent,
                backdropState = dailyBackdropState,
                onClick = {
                    if (playingDailySongIndex >= 0) {
                        dailyScope.launch {
                            if (playingDailySongIndex >= displayedDailySongs.size) {
                                minVisibleDailySongs = maxOf(minVisibleDailySongs, playingDailySongIndex + 24)
                                withFrameNanos { }
                            }
                            val targetLazyIndex = when {
                                dailyAdaptive.useTwoPaneDetailLayout ->
                                    (playingDailySongIndex / 2 - 1).coerceAtLeast(0)
                                dailyAdaptive.useTwoColumnSongOrCardGrid ->
                                    (1 + playingDailySongIndex / 2 - 1).coerceAtLeast(0)
                                else ->
                                    (1 + playingDailySongIndex - 1).coerceAtLeast(0)
                            }
                            dailyListState.smoothFastScrollToItem(targetLazyIndex)
                        }
                    }
                }
            )
        }
    }
}

/**
 * 居中沉浸专辑舞台主视觉组件：
 * - 中央大尺寸高质感圆角主封面 + 柔和多层空气投影与色晕光环；
 * - 左右对称轻展第 2 / 第 3 曲虚化退景侧翼（-7° / +7°），营造实体限定黑胶封套景深；
 * - 主封面右下角内嵌半透明玻璃质感日期邮票角标（如 `DEC` / `26`），无边框线、零截断。
 */
@Composable
private fun DailyCenteredAlbumStageArtwork(
    songs: List<Song>,
    monthAbbr: String,
    dayStr: String,
    accentColor: Color,
    isDark: Boolean,
    primarySize: Dp = 166.dp,
    wingSize: Dp = 122.dp,
    wingOffsetX: Dp = 56.dp,
    scrollProgressProvider: () -> Float = { 0f }
) {
    val primarySong = songs.getOrNull(0)
    val leftWingSong = songs.getOrNull(1)
    val rightWingSong = songs.getOrNull(2)
    val wingVeilColor = if (isDark) Color(0xFF0A0F18).copy(alpha = 0.34f) else Color.White.copy(alpha = 0.24f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(primarySize + 24.dp)
            .drawBehind {
                val fadeAlpha = (1f - 0.35f * scrollProgressProvider()).coerceIn(0f, 1f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            accentColor.copy(alpha = (if (isDark) 0.30f else 0.20f) * fadeAlpha),
                            accentColor.copy(alpha = (if (isDark) 0.09f else 0.05f) * fadeAlpha),
                            Color.Transparent
                        ),
                        center = Offset(size.width / 2f, size.height * 0.54f),
                        radius = size.height * 0.78f
                    ),
                    radius = size.height * 0.78f,
                    center = Offset(size.width / 2f, size.height * 0.54f)
                )
            },
        contentAlignment = Alignment.Center
    ) {
        // 左侧对称轻翼封面（第 2 首）
        if (leftWingSong != null) {
            DailyStageWingCover(
                coverUrl = leftWingSong.coverUrl,
                fallbackColors = listOf(accentColor.copy(alpha = 0.55f), ConceptPrimaryDark),
                veilColor = wingVeilColor,
                size = wingSize,
                modifier = Modifier.graphicsLayer {
                    translationX = -wingOffsetX.toPx()
                    translationY = 7.dp.toPx()
                    rotationZ = -7.5f
                    alpha = (0.82f * (1f - 0.35f * scrollProgressProvider())).coerceIn(0f, 1f)
                }
            )
        }

        // 右侧对称轻翼封面（第 3 首）
        if (rightWingSong != null) {
            DailyStageWingCover(
                coverUrl = rightWingSong.coverUrl,
                fallbackColors = listOf(ConceptPrimaryDark, accentColor.copy(alpha = 0.45f)),
                veilColor = wingVeilColor,
                size = wingSize,
                modifier = Modifier.graphicsLayer {
                    translationX = wingOffsetX.toPx()
                    translationY = 7.dp.toPx()
                    rotationZ = 7.5f
                    alpha = (0.82f * (1f - 0.35f * scrollProgressProvider())).coerceIn(0f, 1f)
                }
            )
        }

        // 中央主封面（外层仅画同帧渐淡柔影，内层施加前景 alpha 渐隐，避免离屏裁切柔影）
        Box(
            modifier = Modifier
                .size(primarySize)
                .conceptSoftPopupShadow(
                    cornerRadius = 24.dp,
                    isDark = isDark,
                    ambientAlphaMultiplier = 1.15f,
                    progressProvider = { (1f - 0.35f * scrollProgressProvider()).coerceIn(0f, 1f) }
                )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = (1f - 0.35f * scrollProgressProvider()).coerceIn(0f, 1f)
                    }
                    .clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(accentColor, ConceptPrimaryDark))),
                contentAlignment = Alignment.Center
            ) {
                val primaryModel = rememberOptimizedAsyncImageModel(
                    rawUrl = primarySong?.coverUrl,
                    sizePx = 420,
                    targetCdnSize = "400"
                )
                if (primaryModel != null) {
                    AsyncImage(
                        model = primaryModel,
                        contentDescription = primarySong?.title ?: "每日推荐封面",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.92f),
                        modifier = Modifier.size(56.dp)
                    )
                }

                // 封面底部极轻保护暗晕，保障任意亮色封面下右下角日期玻璃邮票清晰通透
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(primarySize * 0.42f)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.36f))
                            )
                        )
                )

                // 玻璃质感日历邮票角标
                DailyCoverGlassDateStamp(
                    monthAbbr = monthAbbr,
                    dayStr = dayStr,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                )
            }
        }
    }
}

@Composable
private fun DailyStageWingCover(
    coverUrl: String,
    fallbackColors: List<Color>,
    veilColor: Color,
    size: Dp,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(fallbackColors))
    ) {
        val model = rememberOptimizedAsyncImageModel(
            rawUrl = coverUrl,
            sizePx = 240,
            targetCdnSize = "240"
        )
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Low,
                modifier = Modifier.fillMaxSize()
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(veilColor)
        )
    }
}

@Composable
private fun DailyCoverGlassDateStamp(
    monthAbbr: String,
    dayStr: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(13.dp))
            .drawBehind {
                val r = CornerRadius(13.dp.toPx(), 13.dp.toPx())
                // 半透明深色玻璃基底层
                drawRoundRect(
                    color = Color(0xFF0E131D).copy(alpha = 0.56f),
                    cornerRadius = r
                )
                // 顶部柔和镜面高光层（无硬边框线）
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.22f),
                            Color.White.copy(alpha = 0.04f),
                            Color.Transparent
                        )
                    ),
                    cornerRadius = r
                )
            }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            Text(
                text = monthAbbr,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp,
                    lineHeight = 10.sp
                ),
                maxLines = 1,
                softWrap = false
            )
            Text(
                text = dayStr,
                style = MaterialTheme.typography.titleMedium.copy(
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Black,
                    lineHeight = 20.sp,
                    fontFeatureSettings = "tnum"
                ),
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun DailyEmptyStateBox(
    accentColor: Color,
    onRetry: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 56.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "暂未获取到推荐歌曲",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.5.sp
        )
        Surface(
            shape = CircleShape,
            color = accentColor.copy(alpha = 0.14f),
            modifier = Modifier.softCardClickable(shape = CircleShape, onClick = onRetry)
        ) {
            Text(
                text = "重新加载",
                color = accentColor,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
            )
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
        val mmDd = String.format(Locale.US, "%02d-%02d", today.monthValue, today.dayOfMonth)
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
 *   配合弹性展开动效与动态色滑动选中胶囊，支持查看含今日在内完整 7 天日推。
 */
@Composable
private fun DailyHistoryDateSelectorButton(
    today: LocalDate,
    dailyHistoryEntries: List<DailyHistoryEntry>,
    selectedDailyHistory: DailyHistoryEntry?,
    accentColor: Color = ConceptCoralAccent,
    onSelectDailyHistory: (DailyHistoryEntry?) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val reducedMotion = LocalReducedMotionEnabled.current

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
    var displaySelectedKey by remember { mutableStateOf(activeKey) }

    LaunchedEffect(activeKey, showPopup) {
        if (!showPopup) {
            displaySelectedKey = activeKey
        }
    }

    val isExpanded = showPopup && !isClosing
    val arrowRotationState = animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = if (reducedMotion) {
            tween(durationMillis = 90)
        } else {
            ConceptMotion.expressiveSpring(
                visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
            )
        },
        label = "dailyHistoryArrowRotate"
    )
    val buttonBgColor by animateColorAsState(
        targetValue = accentColor.copy(alpha = if (isExpanded || selectedDailyHistory != null) 0.17f else 0.12f),
        animationSpec = tween(if (reducedMotion) 80 else 200),
        label = "dailyHistoryBtnBg"
    )

    Box(contentAlignment = Alignment.CenterEnd) {
        Surface(
            shape = CircleShape,
            color = buttonBgColor,
            shadowElevation = 0.dp,
            modifier = Modifier
                .padding(end = 10.dp)
                .width(120.dp)
                .height(34.dp)
                .softCardClickable(shape = CircleShape) {
                    showPopup = !showPopup
                }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = "切换日推日期",
                    tint = accentColor,
                    modifier = Modifier.size(14.5.dp)
                )
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedContent(
                        targetState = activeOption.buttonLabel,
                        transitionSpec = {
                            if (reducedMotion) {
                                fadeIn(tween(80)) togetherWith fadeOut(tween(70))
                            } else {
                                (fadeIn(tween(180)) + slideInVertically(tween(200)) { it / 3 }) togetherWith
                                    (fadeOut(tween(130)) + slideOutVertically(tween(160)) { -it / 3 })
                            }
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
                            color = accentColor,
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
                    tint = accentColor,
                    modifier = Modifier
                        .size(16.dp)
                        .graphicsLayer { rotationZ = arrowRotationState.value }
                )
            }
        }

        ConceptAnchoredPopup(
            expanded = showPopup,
            onDismissRequest = {
                showPopup = false
            },
            width = 164.dp,
            alignment = Alignment.TopEnd,
            anchorOffsetX = (-10).dp,
            anchorOffsetY = 40.dp,
            transformOrigin = TransformOrigin(0.92f, 0.04f),
            cornerRadius = 18.dp,
            onClosingStateChanged = { isClosing = it }
        ) { requestAnimatedDismiss ->
            val rowHeight = 38.dp
            val selectedIdx = options.indexOfFirst { it.entry?.historyName == displaySelectedKey }.coerceAtLeast(0)
            val highlightOffsetYState = animateDpAsState(
                targetValue = rowHeight * selectedIdx,
                animationSpec = if (reducedMotion) {
                    tween(durationMillis = 80)
                } else {
                    ConceptMotion.expressiveSpring(visibilityThreshold = 0.5.dp)
                },
                label = "dailyHistoryHighlightSlide"
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(0, highlightOffsetYState.value.roundToPx()) }
                            .fillMaxWidth()
                            .height(rowHeight)
                            .clip(RoundedCornerShape(12.dp))
                            .background(accentColor.copy(alpha = 0.14f))
                    )

                    Column(modifier = Modifier.fillMaxWidth()) {
                        options.forEach { option ->
                            val optKey = option.entry?.historyName
                            val isSelected = optKey == displaySelectedKey
                            val primaryColor by animateColorAsState(
                                targetValue = if (isSelected) accentColor else MaterialTheme.colorScheme.onSurface,
                                animationSpec = tween(if (reducedMotion) 80 else 180),
                                label = "dailyHistDateColor_${optKey ?: "today"}"
                            )
                            val tagColor by animateColorAsState(
                                targetValue = if (isSelected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                animationSpec = tween(if (reducedMotion) 80 else 180),
                                label = "dailyHistTagColor_${optKey ?: "today"}"
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(rowHeight)
                                    .clip(RoundedCornerShape(12.dp))
                                    .softClickable(
                                        enabled = !isClosing,
                                        pressScale = 0.97f
                                    ) {
                                        if (isClosing) return@softClickable
                                        val changed = optKey != displaySelectedKey
                                        if (changed) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            displaySelectedKey = optKey
                                            onSelectDailyHistory(option.entry)
                                        }
                                        requestAnimatedDismiss(null)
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
