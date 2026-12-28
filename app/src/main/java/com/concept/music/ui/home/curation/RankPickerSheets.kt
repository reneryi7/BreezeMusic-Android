package com.concept.music.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.concept.music.data.model.RankItem
import com.concept.music.data.model.Song
import com.concept.music.ui.components.ConceptAnchoredPopup
import com.concept.music.ui.components.DetailCircularPlayButton
import com.concept.music.ui.components.DetailShuffleIconButton
import com.concept.music.ui.components.FloatingLocateCurrentSongButton
import com.concept.music.ui.components.FloatingScrollToTopButton
import com.concept.music.ui.components.conceptSoftPopupShadow
import com.concept.music.ui.components.detailAmbientHeaderWash
import com.concept.music.ui.components.rememberDetailAmbientAccentColor
import com.concept.music.ui.components.rememberProgressiveSongList
import com.concept.music.ui.components.resolveContrastInkOnAccent
import com.concept.music.ui.components.smoothFastScrollToItem
import com.concept.music.ui.components.SongItemRow
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptAmberAccent
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptPrimaryDark
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptPagerMotionStyle
import com.concept.music.ui.theme.conceptPagerPageMotion
import com.concept.music.ui.theme.rememberCategorySwitchGraphicModifier
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.conceptBackdropSource
import com.concept.music.ui.theme.rememberConceptBackdropState
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


@Composable
internal fun RankIntroAnchoredPopup(
    expanded: Boolean,
    rank: RankItem,
    accentColor: Color,
    anchorOffsetY: androidx.compose.ui.unit.Dp,
    popupWidth: androidx.compose.ui.unit.Dp,
    onDismiss: () -> Unit
) {
    ConceptAnchoredPopup(
        expanded = expanded,
        onDismissRequest = onDismiss,
        width = popupWidth,
        alignment = Alignment.TopCenter,
        anchorOffsetY = anchorOffsetY,
        transformOrigin = TransformOrigin(0.5f, 0.04f),
        cornerRadius = 20.dp
    ) { requestAnimatedDismiss ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = rank.rankName,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 14.5.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = { requestAnimatedDismiss(null) },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭简介",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            val metaLine = buildList {
                add(rank.category.ifBlank { "官方热榜" })
                add(rank.updateFrequency.ifBlank { "每日更新" })
                if (rank.publishDate.isNotBlank()) add(rank.publishDate)
            }.joinToString(" · ")
            Text(
                text = metaLine,
                color = accentColor,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
            )
            Spacer(modifier = Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = rank.intro.trim(),
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                        fontSize = 13.sp,
                        lineHeight = 21.sp
                    )
                )
            }
        }
    }
}

@Composable
internal fun RankVolumePickerSheet(
    rankName: String,
    accentColor: Color,
    groups: List<com.concept.music.data.model.RankVolumeYearGroup>,
    loading: Boolean,
    selectedVolId: Int?,
    onSelectVolume: (com.concept.music.data.model.RankVolumeItem?) -> Unit,
    onDismissStart: () -> Unit = {},
    onDismiss: () -> Unit
) {
    var selectedYear by remember(groups) { mutableStateOf(groups.firstOrNull()?.year.orEmpty()) }
    var hasPendingVolumeSelection by remember { mutableStateOf(false) }
    var pendingVolumeChoice by remember { mutableStateOf<com.concept.music.data.model.RankVolumeItem?>(null) }
    ConceptAnimatedOverlaySheet(
        onDismiss = {
            if (hasPendingVolumeSelection) {
                val chosen = pendingVolumeChoice
                hasPendingVolumeSelection = false
                pendingVolumeChoice = null
                onSelectVolume(chosen)
            }
            onDismiss()
        },
        onDismissStart = onDismissStart,
        isLandscape = false,
        scrimAlpha = 0.50f,
        zIndex = 88f
    ) {
        val selectVolumeAndDismiss: (com.concept.music.data.model.RankVolumeItem?) -> Unit = { chosen ->
            if (!hasPendingVolumeSelection) {
                hasPendingVolumeSelection = true
                pendingVolumeChoice = chosen
                requestDismiss()
            }
        }
        Surface(
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = conceptSheetContainerColor(),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .navigationBarsPadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "往期榜单 · $rankName",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (selectedVolId == null) "当前查看：最新一期" else "已选历史期数，可随时切回最新",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (selectedVolId != null) {
                        TextButton(onClick = { selectVolumeAndDismiss(null) }) {
                            Text("最新期", color = accentColor, fontWeight = FontWeight.Bold)
                        }
                    }
                    IconButton(onClick = requestDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭")
                    }
                }
                when {
                    loading -> {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(200.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = accentColor, strokeWidth = 2.5.dp)
                        }
                    }
                    groups.isEmpty() -> {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(160.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("暂无可用往期记录", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    else -> {
                        val yearTabs = remember(groups, accentColor) {
                            groups.map { g -> ConceptCategoryTabItem(key = g.year, label = "${g.year}年", accentColor = accentColor) }
                        }
                        if (yearTabs.size > 1) {
                            ConceptSlidingCategoryTabs(
                                tabs = yearTabs,
                                selectedKey = selectedYear.ifBlank { groups.first().year },
                                onSelectTab = { selectedYear = it },
                                itemSpacing = 18.dp,
                                fontSize = 13.5.sp,
                                indicatorWidth = 18.dp,
                                scrollable = true
                            )
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                                modifier = Modifier.padding(bottom = 10.dp)
                            )
                        }
                        val activeVolumes = remember(groups, selectedYear) {
                            groups.firstOrNull { it.year == selectedYear }?.volumes ?: groups.first().volumes
                        }
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().height(320.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 12.dp)
                        ) {
                            itemsIndexed(activeVolumes.chunked(2), key = { i, r -> "vol_r_${selectedYear}_${i}_${r.first().volId}" }) { _, pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    pair.forEach { vol ->
                                        val active = vol.volId == selectedVolId
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = if (active) accentColor.copy(alpha = 0.18f) else conceptElevatedSurfaceColor(),
                                            modifier = Modifier
                                                .weight(1f)
                                                .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                                    selectVolumeAndDismiss(vol)
                                                }
                                        ) {
                                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                                Text(
                                                    text = vol.volName,
                                                    fontSize = 13.sp,
                                                    fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold,
                                                    color = if (active) accentColor else MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (vol.dateText.isNotBlank()) {
                                                    Text(
                                                        text = vol.dateText,
                                                        fontSize = 11.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 全量榜单分类宫格快选抽屉
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun RankGridPickerSheet(
    ranks: List<RankItem>,
    selectedRankId: Int?,
    onSelectRank: (Int) -> Unit,
    onDismissStart: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val reducedMotion = LocalReducedMotionEnabled.current
    var selectedCategory by remember { mutableStateOf("全部") }
    var sheetSearchQuery by remember { mutableStateOf("") }
    var pendingSelectedRankId by remember { mutableStateOf<Int?>(null) }
    val categories = remember(ranks) {
        val officialOrder = listOf("官方热榜", "曲风流派", "特色热榜", "全球权威", "地区语种")
        val present = ranks.map { it.category.ifBlank { "特色热榜" } }.distinct()
        val ordered = officialOrder.filter { it in present } + present.filter { it !in officialOrder }
        listOf("全部") + ordered
    }
    val rankAdaptive = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
    val useCenteredRankPanel = rankAdaptive.isLargeScreenDevice && rankAdaptive.isLandscapeWindow
    val panelCornerRadius = if (useCenteredRankPanel) 26.dp else 28.dp
    val rankSheetShape = if (useCenteredRankPanel) {
        RoundedCornerShape(panelCornerRadius)
    } else {
        RoundedCornerShape(topStart = panelCornerRadius, topEnd = panelCornerRadius)
    }

    ConceptAnimatedOverlaySheet(
        onDismiss = {
            val chosen = pendingSelectedRankId
            pendingSelectedRankId = null
            if (chosen != null) {
                onSelectRank(chosen)
            }
            onDismiss()
        },
        onDismissStart = onDismissStart,
        isLandscape = useCenteredRankPanel,
        zIndex = 80f
    ) {
        val dismissSheet = requestDismiss
        Box(
            modifier = (if (useCenteredRankPanel) {
                Modifier
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .wrapContentHeight()
            } else {
                Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxWidth()
                    .wrapContentHeight()
            }).conceptSoftPopupShadow(
                cornerRadius = panelCornerRadius,
                isDark = isDark
            )
        ) {
        Surface(
            shape = rankSheetShape,
            color = conceptSheetContainerColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight()
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .navigationBarsPadding()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .sheetVerticalDragGesture()
                    .padding(top = 6.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier
                        .width(40.dp)
                        .height(4.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
                ) {}
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .sheetVerticalDragGesture(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "全部榜单 · ${ranks.size}",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                )
                IconButton(onClick = dismissSheet) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭")
                }
            }

            OutlinedTextField(
                value = sheetSearchQuery,
                onValueChange = { sheetSearchQuery = it },
                singleLine = true,
                placeholder = { Text("搜索榜单名称...", fontSize = 12.5.sp) },
                leadingIcon = {
                    Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                },
                trailingIcon = {
                    if (sheetSearchQuery.isNotBlank()) {
                        IconButton(onClick = { sheetSearchQuery = "" }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "清空", modifier = Modifier.size(14.dp))
                        }
                    }
                },
                shape = CircleShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ConceptPrimary,
                    unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = conceptElevatedSurfaceColor(),
                    unfocusedContainerColor = conceptElevatedSurfaceColor()
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 6.dp)
            )

            val sheetTabItems = remember(categories) {
                categories.map { cat ->
                    ConceptCategoryTabItem(key = cat, label = cat, accentColor = rankCategoryAccentColor(cat))
                }
            }
            val sheetPagerScope = rememberCoroutineScope()
            val sheetPagerState = rememberPagerState(
                initialPage = categories.indexOf(selectedCategory).coerceAtLeast(0),
                pageCount = { categories.size.coerceAtLeast(1) }
            )
            LaunchedEffect(selectedCategory, categories) {
                val target = categories.indexOf(selectedCategory).coerceAtLeast(0)
                if (sheetPagerState.currentPage != target && !sheetPagerState.isScrollInProgress) {
                    if (reducedMotion) {
                        sheetPagerState.scrollToPage(target)
                    } else {
                        sheetPagerState.animateScrollToPage(
                            page = target,
                            animationSpec = ConceptMotion.categoryContentSpring()
                        )
                    }
                }
            }
            LaunchedEffect(sheetPagerState, categories) {
                snapshotFlow { sheetPagerState.settledPage }
                    .distinctUntilChanged()
                    .collect { settled ->
                        categories.getOrNull(settled)?.let { cat ->
                            if (cat != selectedCategory) selectedCategory = cat
                        }
                    }
            }

            ConceptSlidingCategoryTabs(
                tabs = sheetTabItems,
                selectedKey = categories.getOrElse(sheetPagerState.targetPage) { selectedCategory },
                onSelectTab = { cat ->
                    selectedCategory = cat
                    val targetIdx = categories.indexOf(cat)
                    if (targetIdx >= 0) {
                        sheetPagerScope.launch {
                            if (reducedMotion) {
                                sheetPagerState.scrollToPage(targetIdx)
                            } else {
                                sheetPagerState.animateScrollToPage(
                                    page = targetIdx,
                                    animationSpec = ConceptMotion.categoryContentSpring()
                                )
                            }
                        }
                    }
                },
                itemSpacing = 18.dp,
                fontSize = 13.5.sp,
                indicatorWidth = 18.dp,
                scrollable = true,
                pagerProgressProvider = {
                    (sheetPagerState.currentPage + sheetPagerState.currentPageOffsetFraction)
                        .coerceIn(0f, (categories.size - 1).coerceAtLeast(0).toFloat())
                }
            )

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                modifier = Modifier.padding(bottom = 12.dp)
            )

            // 固定 460.dp L2 内容视口 + HorizontalPager 1:1 实时跟手切分类
            HorizontalPager(
                state = sheetPagerState,
                beyondBoundsPageCount = 1,
                pageSpacing = 10.dp,
                key = { idx -> categories.getOrElse(idx) { "全部" } },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(460.dp)
                    .clipToBounds()
            ) { pageIdx ->
                val activeCat = categories.getOrElse(pageIdx) { "全部" }
                val catRanks = remember(ranks, activeCat, sheetSearchQuery) {
                    val q = sheetSearchQuery.trim()
                    val byCat = if (activeCat == "全部" || q.isNotBlank()) ranks
                    else ranks.filter { (it.category.ifBlank { "特色热榜" }) == activeCat }
                    val filtered = if (q.isBlank()) byCat
                    else byCat.filter { it.rankName.contains(q, ignoreCase = true) || it.category.contains(q, ignoreCase = true) }
                    filtered.distinctBy { it.rankId }
                }
                val rows = remember(catRanks) { catRanks.chunked(2) }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .conceptPagerPageMotion(
                            pagerState = sheetPagerState,
                            page = pageIdx,
                            style = ConceptPagerMotionStyle.BREEZE_DEPTH,
                            reducedMotion = reducedMotion
                        ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 16.dp)
                ) {
                    itemsIndexed(
                        items = rows,
                        key = { rowIdx, pair -> "rank_row_${rowIdx}_${pair.joinToString("_") { it.rankId.toString() }}" },
                        contentType = { _, _ -> "rank_sheet_pair_row" }
                    ) { _, pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEach { item ->
                                val isSelected = item.rankId == selectedRankId
                                val itemAccent = rankAccentColor(item)
                                val selectedScaleState = animateFloatAsState(
                                    targetValue = if (isSelected && !reducedMotion) 1.02f else 1f,
                                    animationSpec = if (reducedMotion) {
                                        tween(durationMillis = 80)
                                    } else {
                                        ConceptMotion.categoryContentSpring(
                                            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                                        )
                                    },
                                    label = "rankItemSelectScale_${item.rankId}"
                                )
                                val baseCardBg = conceptElevatedSurfaceColor()
                                val selectedBrush = remember(itemAccent, isDark) {
                                    Brush.linearGradient(
                                        colors = listOf(
                                            itemAccent.copy(alpha = if (isDark) 0.28f else 0.18f),
                                            itemAccent.copy(alpha = if (isDark) 0.12f else 0.06f)
                                        )
                                    )
                                }
                                val coverFallbackBrush = remember(itemAccent) {
                                    Brush.linearGradient(listOf(itemAccent, ConceptPrimaryDark))
                                }
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = baseCardBg,
                                    shadowElevation = 0.dp,
                                    modifier = Modifier
                                        .weight(1f)
                                        .graphicsLayer {
                                            val s = selectedScaleState.value
                                            scaleX = s
                                            scaleY = s
                                        }
                                        .softCardClickable(shape = RoundedCornerShape(18.dp)) {
                                            if (pendingSelectedRankId == null) {
                                                pendingSelectedRankId = item.rankId
                                                dismissSheet()
                                            }
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .then(
                                                if (isSelected) Modifier.background(selectedBrush)
                                                else Modifier
                                            )
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(coverFallbackBrush),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            val itemCoverModel = com.concept.music.ui.components.rememberOptimizedAsyncImageModel(
                                                rawUrl = item.coverUrl,
                                                sizePx = 144,
                                                targetCdnSize = "150"
                                            )
                                            if (itemCoverModel != null) {
                                                AsyncImage(
                                                    model = itemCoverModel,
                                                    contentDescription = item.rankName,
                                                    contentScale = ContentScale.Crop,
                                                    filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Rounded.Leaderboard,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = item.rankName,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Bold,
                                                    color = if (isSelected) itemAccent else MaterialTheme.colorScheme.onSurface
                                                ),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = if (isSelected) "当前播放榜单" else item.updateFrequency.ifBlank { item.category },
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    color = if (isSelected) itemAccent.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                                ),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (isSelected) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Surface(
                                                shape = CircleShape,
                                                color = itemAccent.copy(alpha = if (isDark) 0.24f else 0.16f),
                                                modifier = Modifier.size(24.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.GraphicEq,
                                                        contentDescription = "当前选中",
                                                        tint = itemAccent,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (pair.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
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
