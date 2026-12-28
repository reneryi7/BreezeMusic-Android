package com.concept.music.ui.home

import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import coil.compose.AsyncImage
import com.concept.music.data.model.FmChannel
import com.concept.music.data.model.Song
import com.concept.music.data.repository.SongIdentityIndex
import com.concept.music.ui.components.PlayingAudioWaveIndicator
import com.concept.music.ui.components.FloatingScrollToTopButton
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.rememberProgressiveSongList
import com.concept.music.ui.components.smoothFastScrollToItem
import com.concept.music.ui.components.SongItemRow
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptPrimaryDark
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.rememberIsLifecycleStarted
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.categoryL2SwipeHost
import com.concept.music.ui.theme.conceptBackdropSource
import com.concept.music.ui.theme.rememberCategoryL2SwipeController
import com.concept.music.ui.theme.rememberCategorySwitchGraphicModifier
import com.concept.music.ui.theme.rememberConceptBackdropState
import com.concept.music.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 精选场景电台独立页面 (重构极简概念版风格)：
 * 1. 做减法：删除顶部栏副标题、删除顶部栏与列表头重复的「换一批」按钮、删除冗长分类说明；
 * 2. 调频舱集中操控：支持「播放全部」「换一批」「+20首」三键一体操控；
 * 3. 电台广场与新歌速递/本地音乐/歌手页对齐，采用满屏宽 L2 真惰性双列行 + `categoryL2SwipeHost` +
 *    `rememberCategorySwitchGraphicModifier`，120fps 流畅横滑零裁切、零双树重绘、零高度突跳；
 * 4. 注入现代多彩点缀美学，不同分类电台呈现差异化点缀色。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun RadioScreen(
    viewModel: HomeViewModel,
    initialChannelId: String = "",
    onBack: () -> Unit,
    onSongClick: (Song, List<Song>) -> Unit,
    onSongClickWithSource: ((Song, List<Song>, String) -> Unit)? = null,
    onSyncActiveQueue: ((sourceKey: String, songs: List<Song>) -> Unit)? = null,
    currentSong: Song? = null,
    isPlaying: Boolean = false,
    onSongMoreClick: (Song) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = LocalIsDarkTheme.current

    val fmChannels by viewModel.fmChannels.collectAsStateWithLifecycle()
    val dailySongs by viewModel.dailyRecommendSongs.collectAsStateWithLifecycle()

    var selectedChannelId by remember(initialChannelId) {
        mutableStateOf(
            initialChannelId.takeIf { it.isNotBlank() && it != "all" }
                ?: fmChannels.firstOrNull()?.id
                ?: "hot"
        )
    }
    LaunchedEffect(fmChannels) {
        if (fmChannels.isNotEmpty() && fmChannels.none { it.id == selectedChannelId }) {
            val isExplicitInitial = initialChannelId.isNotBlank() && initialChannelId != "all" && selectedChannelId == initialChannelId
            if (!isExplicitInitial) {
                selectedChannelId = fmChannels.first().id
            }
        }
    }

    val currentChannel = remember(fmChannels, selectedChannelId) {
        fmChannels.firstOrNull { it.id == selectedChannelId }
            ?: fmChannels.firstOrNull()
            ?: FmChannel(id = selectedChannelId, name = "流行风向标", coverUrl = "", desc = "全天候智能音乐伴听", category = "推荐电台")
    }

    var selectedCategory by remember { mutableStateOf("全部") }
    var showAllInAllTab by remember { mutableStateOf(false) }
    val categories = remember(fmChannels) {
        val rawCats = fmChannels.map { it.category.ifBlank { "热门推荐" } }.distinct()
        val ordered = com.concept.music.data.kugou.FM_CATEGORY_DISPLAY_ORDER.filter { it in rawCats } +
            rawCats.filterNot { it in com.concept.music.data.kugou.FM_CATEGORY_DISPLAY_ORDER }
        listOf("全部") + ordered
    }
    val filteredStations = remember(fmChannels, selectedCategory) {
        if (selectedCategory == "全部") fmChannels
        else fmChannels.filter { (it.category.ifBlank { "热门推荐" }) == selectedCategory }
    }
    val visiblePlazaStations = remember(filteredStations, selectedCategory, showAllInAllTab) {
        if (selectedCategory == "全部" && !showAllInAllTab && filteredStations.size > 16) {
            filteredStations.take(16)
        } else {
            filteredStations
        }
    }
    val hiddenInAllTabCount = (filteredStations.size - visiblePlazaStations.size).coerceAtLeast(0)

    var showAllStationsGrid by remember(initialChannelId) {
        mutableStateOf(initialChannelId == "all")
    }
    var stationSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var appending by remember { mutableStateOf(false) }

    val radioSourceKey = "radio:${currentChannel.id}"
    val playFromRadio: (Song, List<Song>, String) -> Unit = { song, list, sourceKey ->
        if (onSongClickWithSource != null) {
            onSongClickWithSource(song, list, sourceKey)
        } else {
            onSongClick(song, list)
        }
    }

    LaunchedEffect(radioSourceKey, stationSongs) {
        if (stationSongs.isNotEmpty()) {
            onSyncActiveQueue?.invoke(radioSourceKey, stationSongs)
        }
    }

    fun loadStationBatch(channelId: String, append: Boolean = false) {
        scope.launch {
            val currentSnapshot = stationSongs
            if (append) appending = true else loading = true
            val batch = viewModel.getFmChannelSongs(
                channelId = channelId,
                size = 20,
                forceNextBatch = true,
                excludeSongs = currentSnapshot
            )
            if (append) {
                val existingIndex = SongIdentityIndex.fromSongs(stationSongs)
                val newUnique = batch.filterNot { existingIndex.contains(it) }
                stationSongs = SongIdentityIndex.deduplicateAndMergeFast(stationSongs + newUnique)
                Toast.makeText(
                    context,
                    "已追加 ${newUnique.size} 首「${currentChannel.name}」新曲",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                stationSongs = batch
            }
            loading = false
            appending = false
        }
    }

    LaunchedEffect(selectedChannelId) {
        val cached = viewModel.getCachedFmChannelSongs(selectedChannelId)
        if (cached.isNotEmpty()) {
            stationSongs = cached
            loading = false
        } else {
            loading = true
            val firstBatch = viewModel.getFmChannelSongs(
                channelId = selectedChannelId,
                size = 20,
                forceNextBatch = false
            )
            stationSongs = firstBatch
            loading = false
        }
        // 静默补齐漫游队列：在首屏渲染完成后，后台静默补充 2 批电台曲目并以全维度去重平滑注入列表
        for (extraRound in 1..2) {
            kotlinx.coroutines.delay(320L)
            if (!isActive || stationSongs.size >= 60) break
            val moreBatch = runCatching {
                viewModel.getFmChannelSongs(
                    channelId = selectedChannelId,
                    size = 20,
                    forceNextBatch = true,
                    excludeSongs = stationSongs
                )
            }.getOrDefault(emptyList())
            if (moreBatch.isEmpty()) break
            val existingIndex = SongIdentityIndex.fromSongs(stationSongs)
            val newUnique = moreBatch.filterNot { existingIndex.contains(it) }
            if (newUnique.isNotEmpty()) {
                stationSongs = SongIdentityIndex.deduplicateAndMergeFast(stationSongs + newUnique)
            } else {
                break
            }
        }
    }

    val fallbackCovers = remember(dailySongs) {
        dailySongs.mapNotNull { it.coverUrl.takeIf { u -> u.isNotBlank() } }
    }

    fun fmFrequencyLabel(id: String): String {
        val hash = kotlin.math.abs(id.hashCode())
        val major = 88 + (hash % 20)
        val minor = (hash / 20) % 10
        return "FM $major.$minor"
    }

    // 电台黑胶唱盘按需旋转：仅在前台、未被全屏浮层（播放页/评论/音效等）遮挡且播放时驱动旋转，遮挡或暂停时彻底 0 FPS
    val isLifecycleStarted = rememberIsLifecycleStarted()
    val isCoveredByOverlay = com.concept.music.ui.theme.LocalGlobalOverlayCoversNavContent.current
    val isTunerPlaying = isPlaying && currentSong != null && isLifecycleStarted && !isCoveredByOverlay
    val vinylRotationAnim = remember { Animatable(0f) }
    var wasTunerPlaying by remember { mutableStateOf(isTunerPlaying) }
    LaunchedEffect(isTunerPlaying) {
        if (isTunerPlaying) {
            wasTunerPlaying = true
            while (isActive) {
                vinylRotationAnim.animateTo(
                    targetValue = vinylRotationAnim.value + 360f,
                    animationSpec = tween(durationMillis = 18000, easing = LinearEasing)
                )
            }
        } else if (wasTunerPlaying && !isPlaying) {
            wasTunerPlaying = false
            vinylRotationAnim.animateTo(
                targetValue = vinylRotationAnim.value + 15f,
                animationSpec = tween(durationMillis = 450, easing = ConceptMotion.EmphasizedDecelerate)
            )
        }
    }

    val expandArrowRotation by animateFloatAsState(
        targetValue = if (showAllStationsGrid) 180f else 0f,
        animationSpec = ConceptMotion.expressiveSpring(),
        label = "stationGridArrow"
    )

    val currentCategoryAccent = remember(currentChannel.category) {
        radioCategoryAccentColor(currentChannel.category)
    }

    val radioListState = rememberLazyListState()
    val isRadioTopBarScrolled by remember { derivedStateOf { radioListState.canScrollBackward } }
    val showRadioScrollTop by remember(stationSongs.size) {
        derivedStateOf {
            radioListState.firstVisibleItemIndex > 2 ||
                (radioListState.firstVisibleItemIndex == 2 && radioListState.firstVisibleItemScrollOffset > 100)
        }
    }
    val radioBackdropState = rememberConceptBackdropState()

    Box(modifier = Modifier.fillMaxSize()) {
    ConceptStageBackground(
        modifier = Modifier
            .fillMaxSize()
            .conceptBackdropSource(
                state = radioBackdropState,
                enabled = showRadioScrollTop
            )
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer(
                    isScrolled = isRadioTopBarScrolled
                ) {
                TopAppBar(
                    title = {
                        Text(
                            text = "场景电台",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 18.sp
                            )
                        )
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
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = currentCategoryAccent.copy(alpha = 0.14f),
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .softCardClickable { showAllStationsGrid = !showAllStationsGrid }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Radio,
                                    contentDescription = null,
                                    tint = currentCategoryAccent,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = if (showAllStationsGrid) "收起电台" else "切换电台",
                                    color = currentCategoryAccent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.width(2.dp))
                                Icon(
                                    imageVector = Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    tint = currentCategoryAccent,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .rotate(expandArrowRotation)
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
                }
            }
        ) { innerPadding ->
            val currentCatIdx = categories.indexOf(selectedCategory).coerceAtLeast(0)
            val radioAdaptive = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
            val radioReducedMotion = LocalReducedMotionEnabled.current
            val radioL2SwipeController = rememberCategoryL2SwipeController()
            val radioCategorySwitchMod = rememberCategorySwitchGraphicModifier(
                selectedIndex = currentCatIdx
            )
            val stationRowL2Mod = radioL2SwipeController
                .l2ContentVisualModifier(radioReducedMotion)
                .then(radioCategorySwitchMod)
            val stationRows = remember(visiblePlazaStations) { visiblePlazaStations.chunked(2) }
            val displayedRadioSongs by rememberProgressiveSongList(
                sourceSongs = stationSongs,
                listState = radioListState,
                resetKey = selectedChannelId,
                initialBatchSize = 20,
                microBatchSize = 15
            )
            val latestStationSongs by rememberUpdatedState(stationSongs)
            val curRadioPlayingId = currentSong?.id
            val curRadioPlayingHash = currentSong?.hash.orEmpty()
            var prevObservedCategory by remember { mutableStateOf(selectedCategory) }
            LaunchedEffect(selectedCategory) {
                if (selectedCategory != prevObservedCategory) {
                    prevObservedCategory = selectedCategory
                    if (
                        showAllStationsGrid &&
                        (
                            radioListState.firstVisibleItemIndex > 1 ||
                                (radioListState.firstVisibleItemIndex == 1 && radioListState.firstVisibleItemScrollOffset > 0)
                            )
                    ) {
                        radioListState.animateScrollToItem(index = 1)
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter
            ) {
            LazyColumn(
                state = radioListState,
                modifier = Modifier
                    .widthIn(max = 920.dp)
                    .fillMaxSize()
                    .categoryL2SwipeHost(
                        controller = radioL2SwipeController,
                        currentIndex = currentCatIdx,
                        itemCount = categories.size,
                        enabled = showAllStationsGrid && categories.size > 1,
                        onSelectIndex = { nextIdx ->
                            categories.getOrNull(nextIdx)?.let { cat ->
                                selectedCategory = cat
                            }
                        }
                    ),
                contentPadding = PaddingValues(top = 4.dp, bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                // 1. 顶部沉浸式 FM 调频广播舱（唯一操作中心：播放全部 + 换一批 + +20首）
                item(key = "radio_tuner_hero", contentType = "radio_tuner_hero") {
                    val tunerBrush = remember(isDark, currentCategoryAccent) {
                        if (isDark) {
                            Brush.linearGradient(
                                listOf(
                                    currentCategoryAccent.copy(alpha = 0.28f),
                                    Color(0xFF132238),
                                    Color(0xFF121928)
                                )
                            )
                        } else {
                            Brush.linearGradient(
                                listOf(
                                    currentCategoryAccent.copy(alpha = 0.18f),
                                    Color(0xFFEAF4FF),
                                    Color(0xFFF6F3FF)
                                )
                            )
                        }
                    }
                    val vinylDiscBrush = remember {
                        Brush.radialGradient(
                            listOf(Color(0xFF2B3548), Color(0xFF111622), Color(0xFF242D3F))
                        )
                    }
                    val titleColor = if (isDark) Color.White else Color(0xFF0E1B2E)
                    val subColor = if (isDark) Color.White.copy(alpha = 0.72f) else Color(0xFF425875)
                    val cardBaseColor = conceptFloatingCardColor()

                    Surface(
                        shape = RoundedCornerShape(26.dp),
                        color = cardBaseColor,
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(tunerBrush)
                                .padding(18.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // 旋转电台黑胶唱盘（合并为单个外层 graphicsLayer，减少 50% 旋转图层裁剪开销）
                                Box(
                                    modifier = Modifier
                                        .size(82.dp)
                                        .graphicsLayer {
                                            rotationZ = vinylRotationAnim.value % 360f
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(CircleShape)
                                            .background(vinylDiscBrush)
                                    )
                                    val cover = currentChannel.coverUrl.ifBlank { stationSongs.firstOrNull()?.coverUrl.orEmpty() }
                                    val tunerCoverModel = rememberOptimizedAsyncImageModel(rawUrl = cover, sizePx = 200, targetCdnSize = "240")
                                    if (tunerCoverModel != null) {
                                        AsyncImage(
                                            model = tunerCoverModel,
                                            contentDescription = currentChannel.name,
                                            contentScale = ContentScale.Crop,
                                            filterQuality = FilterQuality.Low,
                                            modifier = Modifier
                                                .size(60.dp)
                                                .clip(CircleShape)
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Radio,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(30.dp)
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(if (isDark) Color(0xFF102039) else Color(0xFFE8F3FF))
                                    )
                                }

                                Spacer(modifier = Modifier.width(15.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(7.dp),
                                            color = currentCategoryAccent.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = fmFrequencyLabel(currentChannel.id),
                                                color = currentCategoryAccent,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Black,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                                            )
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(7.dp),
                                            color = ConceptPrimary.copy(alpha = 0.14f)
                                        ) {
                                            Text(
                                                text = currentChannel.category.ifBlank { "推荐电台" },
                                                color = ConceptPrimary,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = currentChannel.name,
                                            style = MaterialTheme.typography.titleLarge.copy(
                                                fontWeight = FontWeight.ExtraBold,
                                                color = titleColor,
                                                fontSize = 20.sp
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        PlayingAudioWaveIndicator(color = currentCategoryAccent, isPlaying = isTunerPlaying)
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = currentChannel.description.ifBlank { "随心漫游同频旋律" },
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = subColor,
                                            fontSize = 12.sp
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Button(
                                    onClick = {
                                        if (stationSongs.isNotEmpty()) {
                                            playFromRadio(stationSongs.first(), stationSongs, radioSourceKey)
                                        }
                                    },
                                    enabled = stationSongs.isNotEmpty(),
                                    shape = RoundedCornerShape(18.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = currentCategoryAccent,
                                        contentColor = Color.White
                                    ),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "播放全部",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        maxLines = 1
                                    )
                                }

                                var radioRefreshSpin by remember { mutableIntStateOf(0) }
                                FilledTonalButton(
                                    onClick = {
                                        radioRefreshSpin += 1
                                        loadStationBatch(currentChannel.id, append = false)
                                        Toast.makeText(context, "已焕新「${currentChannel.name}」曲目", Toast.LENGTH_SHORT).show()
                                    },
                                    enabled = !loading && !appending,
                                    shape = RoundedCornerShape(18.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = if (isDark) Color.White.copy(alpha = 0.12f) else currentCategoryAccent.copy(alpha = 0.14f),
                                        contentColor = if (isDark) Color.White else currentCategoryAccent
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    ConceptFluidRefreshIcon(
                                        tint = if (isDark) Color.White else currentCategoryAccent,
                                        isRefreshing = loading,
                                        spinTrigger = radioRefreshSpin,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = "换一批",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.5.sp
                                    )
                                }

                                FilledTonalButton(
                                    onClick = { loadStationBatch(currentChannel.id, append = true) },
                                    enabled = !loading && !appending,
                                    shape = RoundedCornerShape(18.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = if (isDark) Color.White.copy(alpha = 0.12f) else ConceptPrimary.copy(alpha = 0.14f),
                                        contentColor = if (isDark) Color.White else ConceptPrimary
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Text(
                                        text = if (appending) "漫游中" else "+20首",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.5.sp
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. 分段式电台分类栏（L1 严格分界线，支持可滚窄屏自适应）
                item(key = "radio_category_tabs", contentType = "radio_category_tabs") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                    ) {
                        val radioTabItems = remember(categories) {
                            categories.map { cat ->
                                ConceptCategoryTabItem(
                                    key = cat,
                                    label = cat.removeSuffix("电台"),
                                    accentColor = radioCategoryAccentColor(cat)
                                )
                            }
                        }
                        ConceptSlidingCategoryTabs(
                            tabs = radioTabItems,
                            selectedKey = selectedCategory,
                            onSelectTab = { cat ->
                                selectedCategory = cat
                                showAllStationsGrid = true
                            },
                            itemSpacing = 24.dp,
                            fontSize = 14.sp,
                            indicatorWidth = 18.dp,
                            scrollable = true,
                            swipePreviewOffsetProvider = { radioL2SwipeController.swipePreviewDelta() }
                        )
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                            modifier = radioL2SwipeController.markL1BoundaryBottom()
                        )
                    }
                }

                // 2.5 平滑 GPU 裁剪可折叠电台广场（恢复丝滑柔和卷帘展开/收起，同时保留单树满屏宽 L2 流畅横滑与四边零裁切）
                item(key = "radio_plaza_collapsible", contentType = "radio_plaza_collapsible") {
                    RadioSmoothCollapsibleContainer(
                        expanded = showAllStationsGrid
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clipToBounds()
                                .then(stationRowL2Mod)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = 10.dp,
                                        bottom = 10.dp
                                    ),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                stationRows.forEachIndexed { rowIdx, pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        pair.forEachIndexed { colIdx, ch ->
                                            val globalIdx = rowIdx * 2 + colIdx
                                            val isCurrent = ch.id == currentChannel.id
                                            val fb = fallbackCovers.getOrNull(globalIdx % fallbackCovers.size.coerceAtLeast(1)).orEmpty()
                                            RadioPlazaGridCard(
                                                channel = ch,
                                                frequencyText = fmFrequencyLabel(ch.id),
                                                fallbackCover = fb,
                                                isSelected = isCurrent,
                                                onClick = {
                                                    selectedChannelId = ch.id
                                                    showAllStationsGrid = false
                                                },
                                                onPlayImmediate = {
                                                    selectedChannelId = ch.id
                                                    showAllStationsGrid = false
                                                    scope.launch {
                                                        val songs = viewModel.getFmChannelSongs(
                                                            channelId = ch.id,
                                                            size = 20,
                                                            forceNextBatch = false
                                                        )
                                                        stationSongs = songs
                                                        if (songs.isNotEmpty()) {
                                                            playFromRadio(songs.first(), songs, "radio:${ch.id}")
                                                        }
                                                    }
                                                },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        if (pair.size == 1) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                                if (hiddenInAllTabCount > 0) {
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.08f else 0.05f),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 2.dp)
                                            .softCardClickable(shape = RoundedCornerShape(16.dp)) {
                                                showAllInAllTab = true
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 10.dp),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "展开其余 $hiddenInAllTabCount 个精选电台（共 ${filteredStations.size} 台）",
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Icon(
                                                imageVector = Icons.Rounded.ExpandMore,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. 精简后的电台漫游列表头（随上方折叠容器高度自然顺滑位移，不再使用突兀硬弹动画）
                item(key = "radio_roam_header", contentType = "radio_roam_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "漫游列表",
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 15.sp
                            )
                        )
                    }
                }

                if (loading) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = currentCategoryAccent)
                        }
                    }
                } else if (stationSongs.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("暂未获取到电台曲目，请点击上方「换一批」", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else if (radioAdaptive.useTwoColumnSongOrCardGrid) {
                    val radioPairs = displayedRadioSongs.mapIndexed { idx, s -> idx to s }.chunked(2)
                    itemsIndexed(
                        items = radioPairs,
                        key = { pIdx, pair -> "fm_song_pair_${pair.first().second.id}_$pIdx" },
                        contentType = { _, _ -> "song_pair_row" }
                    ) { _, pair ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            pair.forEach { (index, song) ->
                                Box(modifier = Modifier.weight(1f)) {
                                    SongItemRow(
                                        song = song,
                                        orderIndex = index + 1,
                                        isPlaying = curRadioPlayingId != null && (curRadioPlayingId == song.id || (curRadioPlayingHash.isNotEmpty() && curRadioPlayingHash.equals(song.hash, ignoreCase = true))),
                                        onClick = { playFromRadio(song, latestStationSongs, radioSourceKey) },
                                        onMoreClick = { onSongMoreClick(song) }
                                    )
                                }
                            }
                            if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                } else {
                    itemsIndexed(
                        items = displayedRadioSongs,
                        key = { idx, s -> "fm_song_${s.id}_$idx" },
                        contentType = { _, _ -> "song_row" }
                    ) { index, song ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                        ) {
                            SongItemRow(
                                song = song,
                                orderIndex = index + 1,
                                isPlaying = curRadioPlayingId != null && (curRadioPlayingId == song.id || (curRadioPlayingHash.isNotEmpty() && curRadioPlayingHash.equals(song.hash, ignoreCase = true))),
                                onClick = { playFromRadio(song, latestStationSongs, radioSourceKey) },
                                onMoreClick = { onSongMoreClick(song) }
                            )
                        }
                    }
                }
            }
            }
        }
    }

    FloatingScrollToTopButton(
        visible = showRadioScrollTop,
        accentColor = currentCategoryAccent,
        backdropState = radioBackdropState,
        onClick = {
            scope.launch {
                radioListState.smoothFastScrollToItem(0)
            }
        },
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .navigationBarsPadding()
            .padding(end = 18.dp, bottom = 104.dp)
    )
    }
}

/**
 * 电台广场零跳变单次测量 GPU 裁剪折叠容器：
 * - 展开/收起全程仅按固定子约束测量内部电台矩阵，绝不向子卡片传递动态缩小的 maxHeight 引发逐帧重排；
 * - 380ms 展开 / 340ms 收起搭配 ExpressivePageEasing，配合轻柔纵向位移与提前淡变，
 *   对外高度 `(fullH * progress).roundToInt()` 连续平滑收至 `0px` 后才卸载子树，使下方「漫游列表」自然顺滑跟随。
 */
@Composable
private fun RadioSmoothCollapsibleContainer(
    expanded: Boolean,
    horizontalBleed: Dp = 0.dp,
    content: @Composable () -> Unit
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val progress = remember {
        Animatable(
            initialValue = if (expanded) 1f else 0f,
            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        )
    }
    var keepMounted by remember { mutableStateOf(expanded) }
    if (expanded && !keepMounted) {
        keepMounted = true
    }

    LaunchedEffect(expanded, reducedMotion) {
        if (expanded) {
            keepMounted = true
            progress.animateTo(
                targetValue = 1f,
                animationSpec = if (reducedMotion) {
                    tween(durationMillis = 100, easing = ConceptMotion.EmphasizedDecelerate)
                } else {
                    tween(durationMillis = 380, easing = ConceptMotion.ExpressivePageEasing)
                }
            )
        } else if (keepMounted) {
            progress.animateTo(
                targetValue = 0f,
                animationSpec = if (reducedMotion) {
                    tween(durationMillis = 90, easing = ConceptMotion.EmphasizedAccelerate)
                } else {
                    tween(durationMillis = 340, easing = ConceptMotion.ExpressivePageEasing)
                }
            )
            keepMounted = false
        }
    }

    if (!keepMounted && !expanded) return

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val bleedPx = horizontalBleed.roundToPx().coerceAtLeast(0)
                val childMaxWidth = if (constraints.hasBoundedWidth) {
                    constraints.maxWidth + bleedPx * 2
                } else {
                    constraints.maxWidth
                }
                val childMinWidth = if (constraints.hasBoundedWidth) {
                    childMaxWidth
                } else {
                    (constraints.minWidth + bleedPx * 2).coerceAtLeast(0)
                }
                val placeable = measurable.measure(
                    constraints.copy(
                        minWidth = childMinWidth,
                        maxWidth = childMaxWidth,
                        minHeight = 0
                    )
                )
                val reportedWidth = if (constraints.hasBoundedWidth) {
                    constraints.maxWidth
                } else {
                    (placeable.width - bleedPx * 2).coerceAtLeast(0)
                }
                layout(reportedWidth, placeable.height) {
                    placeable.placeRelative(-bleedPx, 0)
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minHeight = 0))
                    val p = progress.value.coerceIn(0f, 1f)
                    val visibleHeight = (placeable.height * p).roundToInt().coerceIn(0, placeable.height)
                    layout(placeable.width, visibleHeight) {
                        val shiftY = if (reducedMotion) 0 else -((1f - p) * 18.dp.toPx()).roundToInt()
                        placeable.placeRelative(0, shiftY)
                    }
                }
                .graphicsLayer {
                    val p = progress.value.coerceIn(0f, 1f)
                    alpha = if (reducedMotion) p else (p * 1.35f).coerceIn(0f, 1f)
                }
        ) {
            content()
        }
    }
}

private fun radioCategoryAccentColor(category: String): Color {
    return when {
        category.contains("推荐") || category.contains("热门") -> ConceptCyanAccent
        category.contains("语种") -> ConceptCoralAccent
        category.contains("曲风") || category.contains("流派") -> ConceptVioletAccent
        category.contains("国风") || category.contains("二次元") -> Color(0xFFFF6B9D)
        category.contains("电音") || category.contains("律动") -> Color(0xFF38BDF8)
        category.contains("心情") || category.contains("氛围") -> ConceptMintAccent
        category.contains("场景") || category.contains("生活") -> Color(0xFFF59E0B)
        category.contains("年代") || category.contains("器乐") -> ConceptPrimary
        else -> ConceptPrimary
    }
}

/**
 * 电台墙双列宫格卡片：
 * 修复选中态半透明底色叠加硬件阴影导致的方形灰块明暗差异问题 ——
 * 采用 100% 不透明高亮容器色 + 主题色精致描边，选中态视觉纯粹统一。
 */
@Composable
private fun RadioPlazaGridCard(
    channel: FmChannel,
    frequencyText: String,
    fallbackCover: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    onPlayImmediate: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val cover = channel.coverUrl.takeIf { it.isNotBlank() && !it.contains("20210519") } ?: fallbackCover
    val accent = remember(channel.category) { radioCategoryAccentColor(channel.category) }

    val selectedScale by animateFloatAsState(
        targetValue = if (isSelected) 1.02f else 1f,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "radioCardSelectScale_${channel.id}"
    )

    val baseCardColor = conceptFloatingCardColor()
    val selectedGradient = Brush.linearGradient(
        colors = listOf(
            accent.copy(alpha = if (isDark) 0.28f else 0.18f),
            accent.copy(alpha = if (isDark) 0.12f else 0.06f)
        )
    )

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = baseCardColor,
        shadowElevation = 0.dp,
        modifier = modifier
            .graphicsLayer {
                scaleX = selectedScale
                scaleY = selectedScale
            }
            .softCardClickable(shape = RoundedCornerShape(22.dp), onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isSelected) Modifier.background(selectedGradient)
                    else Modifier
                )
                .padding(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(102.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.85f), ConceptPrimaryDark)))
            ) {
                val cardCoverModel = rememberOptimizedAsyncImageModel(rawUrl = cover, sizePx = 240, targetCdnSize = "240")
                if (cardCoverModel != null) {
                    AsyncImage(
                        model = cardCoverModel,
                        contentDescription = channel.name,
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.Low,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.25f), Color.Transparent, Color.Black.copy(alpha = 0.55f))
                            )
                        )
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isSelected) accent else Color.Black.copy(alpha = 0.46f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(7.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.5.dp)
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(11.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                        }
                        Text(
                            text = if (isSelected) "正在调频" else frequencyText,
                            color = Color.White,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Text(
                    text = channel.category.removeSuffix("电台"),
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 8.dp, bottom = 7.dp)
                )

                FilledIconButton(
                    onClick = onPlayImmediate,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = accent),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .size(30.dp)
                ) {
                    Icon(
                        imageVector = if (isSelected) Icons.Rounded.GraphicEq else Icons.Rounded.PlayArrow,
                        contentDescription = "播放电台",
                        tint = Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(7.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                }
                Text(
                    text = channel.name,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.ExtraBold,
                        color = if (isSelected) accent else MaterialTheme.colorScheme.onSurface
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = channel.description,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = if (isSelected) accent.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.5.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
