package com.concept.music.ui.components

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.concept.music.BuildConfig
import com.concept.music.service.*
import com.concept.music.ui.theme.*
import com.concept.music.util.LocalIsEnglishUi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt


/**
 * 专区一：音效库（L1 灵动滑动子分类条：精选 / 内置风格 / 社区广场 / 耳机适配 / 我的 + L2 嵌套 HorizontalPager 内容区）
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun EffectLibraryHost(
    state: AudioEffectState,
    columns: Int,
    selectedSub: EffectLibrarySubTab,
    onSelectSub: (EffectLibrarySubTab) -> Unit,
    selectedCommunityTag: String,
    onSelectCommunityTag: (String) -> Unit,
    selectedEarphoneBrandId: Int,
    onSelectEarphoneBrandId: (Int) -> Unit,
    onJumpToAcoustic: () -> Unit,
    onJumpToEq: () -> Unit
) {
    val isEn = LocalIsEnglishUi.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val subScope = rememberCoroutineScope()
    val subEntries = EffectLibrarySubTab.entries
    val subPagerState = rememberPagerState(
        initialPage = selectedSub.ordinal,
        pageCount = { subEntries.size }
    )
    LaunchedEffect(selectedSub) {
        val target = selectedSub.ordinal
        if (subPagerState.currentPage != target && !subPagerState.isScrollInProgress) {
            if (reducedMotion) {
                subPagerState.scrollToPage(target)
            } else {
                subPagerState.animateScrollToPage(
                    page = target,
                    animationSpec = ConceptMotion.categoryContentSpring()
                )
            }
        }
    }
    LaunchedEffect(subPagerState) {
        snapshotFlow { subPagerState.settledPage }
            .distinctUntilChanged()
            .collect { settled ->
                subEntries.getOrNull(settled)?.let { tab ->
                    if (tab != selectedSub) {
                        onSelectSub(tab)
                    }
                }
            }
    }

    val subTabs = remember(isEn) {
        subEntries.map { tab ->
            ConceptCategoryTabItem(
                key = tab.key,
                label = if (isEn) tab.labelEn else tab.labelZh,
                accentColor = tab.accent
            )
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // L1 固定子分类滑动条（1:1 实时跟手指示条 + 边缘淡出与流派点缀色）
        ConceptSlidingCategoryTabs(
            tabs = subTabs,
            selectedKey = subEntries.getOrElse(subPagerState.targetPage) { selectedSub }.key,
            onSelectTab = { key ->
                val target = subEntries.firstOrNull { it.key == key } ?: return@ConceptSlidingCategoryTabs
                onSelectSub(target)
                subScope.launch {
                    if (reducedMotion) {
                        subPagerState.scrollToPage(target.ordinal)
                    } else {
                        subPagerState.animateScrollToPage(
                            page = target.ordinal,
                            animationSpec = ConceptMotion.categoryContentSpring()
                        )
                    }
                }
            },
            itemSpacing = 18.dp,
            fontSize = 13.sp,
            indicatorWidth = 18.dp,
            fillWidth = true,
            scrollable = true,
            pagerProgressProvider = {
                (subPagerState.currentPage + subPagerState.currentPageOffsetFraction)
                    .coerceIn(0f, subEntries.lastIndex.toFloat())
            },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
            modifier = Modifier.padding(horizontal = 16.dp)
        )

        // L2 子分类内容区（嵌套 HorizontalPager：二级 5 栏 1:1 跟手 + CONSOLE_PRECISION 精密阻尼微收束，首末栏超滑无缝移交外层三栏）
        HorizontalPager(
            state = subPagerState,
            beyondBoundsPageCount = 0,
            pageSpacing = 10.dp,
            key = { idx -> subEntries.getOrElse(idx) { EffectLibrarySubTab.FEATURED }.key },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
        ) { pageIdx ->
            val activeSub = subEntries.getOrElse(pageIdx) { EffectLibrarySubTab.FEATURED }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .conceptPagerPageMotion(
                        pagerState = subPagerState,
                        page = pageIdx,
                        style = ConceptPagerMotionStyle.CONSOLE_PRECISION,
                        reducedMotion = reducedMotion
                    )
            ) {
                when (activeSub) {
                    EffectLibrarySubTab.FEATURED -> FeaturedEffectsList(
                        state = state,
                        columns = columns,
                        onJumpToAcoustic = onJumpToAcoustic,
                        onSeeAllCommunity = {
                            onSelectSub(EffectLibrarySubTab.COMMUNITY)
                            subScope.launch {
                                subPagerState.animateScrollToPage(
                                    page = EffectLibrarySubTab.COMMUNITY.ordinal,
                                    animationSpec = ConceptMotion.categoryContentSpring()
                                )
                            }
                        }
                    )
                    EffectLibrarySubTab.STYLES -> BuiltinStylesList(
                        state = state,
                        columns = columns,
                        onJumpToAcoustic = onJumpToAcoustic
                    )
                    EffectLibrarySubTab.COMMUNITY -> CommunityEffectsList(
                        state = state,
                        columns = columns,
                        selectedTag = selectedCommunityTag,
                        onSelectTag = onSelectCommunityTag,
                        onJumpToAcoustic = onJumpToAcoustic
                    )
                    EffectLibrarySubTab.EARPHONES -> EarphoneEffectsHost(
                        state = state,
                        columns = columns,
                        selectedBrandId = selectedEarphoneBrandId,
                        onSelectBrandId = onSelectEarphoneBrandId,
                        onJumpToAcoustic = onJumpToAcoustic
                    )
                    EffectLibrarySubTab.MINE -> MyEffectsList(
                        state = state,
                        columns = columns,
                        onCreateCustomEffect = onJumpToEq,
                        onEditCustomEffect = onJumpToEq,
                        onJumpToAcoustic = onJumpToAcoustic
                    )
                }
            }
        }
    }
}

@Composable
internal fun FeaturedEffectsList(
    state: AudioEffectState,
    columns: Int,
    onJumpToAcoustic: () -> Unit,
    onSeeAllCommunity: () -> Unit
) {
    val context = LocalContext.current
    val flagshipPresets = remember {
        EffectPreset.entries.filter {
            it != EffectPreset.OFF && !it.isEqPreset && it.category == ViperEffectCategory.FLAGSHIP
        }
    }
    val topCommunity = remember(state.communityEffects) { state.communityEffects.take(6) }
    val presetRows = remember(flagshipPresets, columns) { flagshipPresets.chunked(columns) }
    val topCommunityRows = remember(topCommunity, columns) { topCommunity.chunked(columns) }
    val favIds = remember(state.favoriteOfficialEffects) {
        state.favoriteOfficialEffects.mapTo(HashSet()) { it.effectId }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (state.savedCustomEffects.isNotEmpty() || state.favoriteOfficialEffects.isNotEmpty()) {
            item(key = "feat_quick_saved") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ConsoleSectionHeader(title = "我的常用", accentColor = ConceptCoralAccent)
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(state.savedCustomEffects, key = { "qc_${it.id}" }) { custom ->
                            val active = state.isEnabled &&
                                state.activeSourceType == SoundEffectSourceType.CUSTOM_EQ &&
                                state.activeCustomEffectId == custom.id
                            QuickEffectChip(
                                label = custom.name,
                                icon = Icons.Rounded.Equalizer,
                                accentColor = ConceptCyanAccent,
                                selected = active,
                                onClick = {
                                    if (!active) AudioEffectManager.loadSavedCustomEffect(custom.id)
                                }
                            )
                        }
                        items(state.favoriteOfficialEffects.take(6), key = { "qf_${it.effectId}" }) { fav ->
                            val active = state.isEnabled &&
                                state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE &&
                                state.activeOfficialEffect?.effectId == fav.effectId
                            QuickEffectChip(
                                label = fav.name,
                                icon = Icons.Rounded.Favorite,
                                accentColor = ConceptCoralAccent,
                                selected = active,
                                onClick = {
                                    if (!active) AudioEffectManager.selectOfficialEffect(context, fav)
                                }
                            )
                        }
                    }
                }
            }
        }

        item(key = "feat_flagship_hdr", contentType = "section_header") {
            ConsoleSectionHeader(title = "旗舰精选", accentColor = VipGold)
        }
        items(
            items = presetRows,
            key = { row -> "feat_pre_" + row.joinToString("_") { it.name } },
            contentType = { "preset_row" }
        ) { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                row.forEach { preset ->
                    val isSelected = state.isEnabled &&
                        state.activeSourceType == SoundEffectSourceType.BUILTIN_PRESET &&
                        state.currentPreset == preset
                    ViperEffectPresetCard(
                        preset = preset,
                        onlineDesc = state.onlineEffectMeta[preset.modeId]?.description,
                        isSelected = isSelected,
                        onClick = {
                            if (isSelected) {
                                onJumpToAcoustic()
                            } else {
                                AudioEffectManager.setPreset(preset)
                                Toast.makeText(context, "已启用：${preset.label}", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(columns - row.size) { Spacer(modifier = Modifier.weight(1f)) }
            }
        }

        if (topCommunity.isNotEmpty() || state.loadingCommunityEffects) {
            item(key = "feat_comm_hdr") {
                Spacer(modifier = Modifier.height(4.dp))
                ConsoleSectionHeader(
                    title = "社区热门",
                    accentColor = ConceptVioletAccent,
                    actionLabel = "全部",
                    onAction = onSeeAllCommunity
                )
            }
            if (topCommunity.isEmpty() && state.loadingCommunityEffects) {
                item(key = "feat_comm_loading") {
                    LoadingInlineCard(text = "正在加载社区音效…")
                }
            } else {
                items(
                    items = topCommunityRows,
                    key = { row -> "feat_comm_" + row.joinToString("_") { it.effectId } },
                    contentType = { "official_row" }
                ) { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        row.forEach { item ->
                            val isSelected = state.isEnabled &&
                                state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE &&
                                state.activeOfficialEffect?.effectId == item.effectId
                            OfficialViperEffectCard(
                                item = item,
                                isSelected = isSelected,
                                isLoading = state.loadingOfficialAssetId == item.effectId,
                                isFavorite = favIds.contains(item.effectId),
                                onClick = {
                                    if (isSelected) onJumpToAcoustic()
                                    else AudioEffectManager.selectOfficialEffect(context, item)
                                },
                                onToggleFavorite = { AudioEffectManager.toggleFavoriteOfficialEffect(item) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(columns - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BuiltinStylesList(
    state: AudioEffectState,
    columns: Int,
    onJumpToAcoustic: () -> Unit
) {
    val context = LocalContext.current
    val groupedSections = remember {
        val groups = listOf(
            Triple(ViperEffectCategory.SPATIAL_3D, "3D 全息空间", ConceptCyanAccent),
            Triple(ViperEffectCategory.GENRE_VOCAL, "曲风与人声", ConceptVioletAccent),
            Triple(ViperEffectCategory.RETRO_ANALOG, "复古模拟介质", ConceptAmberAccent),
            Triple(ViperEffectCategory.DEVICE_CAR, "设备与车载声学", ConceptMintAccent),
            Triple(ViperEffectCategory.FLAGSHIP, "旗舰母带", VipGold)
        )
        groups.mapNotNull { (cat, title, accent) ->
            val list = EffectPreset.entries.filter {
                it != EffectPreset.OFF && it != EffectPreset.CUSTOM && it != EffectPreset.FLAT && it.category == cat
            }
            if (list.isEmpty()) null else Triple(title, accent, list)
        }
    }

    val groupedSectionRows = remember(groupedSections, columns) {
        groupedSections.map { (title, accent, presets) ->
            Triple(title, accent, presets.chunked(columns))
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        groupedSectionRows.forEach { (sectionTitle, sectionAccent, rows) ->
            item(key = "style_hdr_$sectionTitle", contentType = "section_header") {
                ConsoleSectionHeader(title = sectionTitle, accentColor = sectionAccent)
            }
            items(
                items = rows,
                key = { row -> "sty_${sectionTitle}_" + row.joinToString("_") { it.name } },
                contentType = { "preset_row" }
            ) { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    row.forEach { preset ->
                        val isSelected = state.isEnabled &&
                            state.activeSourceType == SoundEffectSourceType.BUILTIN_PRESET &&
                            state.currentPreset == preset
                        ViperEffectPresetCard(
                            preset = preset,
                            onlineDesc = state.onlineEffectMeta[preset.modeId]?.description,
                            isSelected = isSelected,
                            onClick = {
                                if (isSelected) {
                                    onJumpToAcoustic()
                                } else {
                                    AudioEffectManager.setPreset(preset)
                                    Toast.makeText(context, "已启用：${preset.label}", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    repeat(columns - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
            item(key = "style_sp_$sectionTitle") {
                Spacer(modifier = Modifier.height(2.dp))
            }
        }
    }
}

@Composable
internal fun CommunityEffectsList(
    state: AudioEffectState,
    columns: Int,
    selectedTag: String,
    onSelectTag: (String) -> Unit,
    onJumpToAcoustic: () -> Unit
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val elevatedBg = conceptElevatedSurfaceColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    val favIds = remember(state.favoriteOfficialEffects) {
        state.favoriteOfficialEffects.mapTo(HashSet()) { it.effectId }
    }
    val filtered = remember(state.communityEffects, selectedTag) {
        if (selectedTag == "全部") state.communityEffects
        else state.communityEffects.filter { it.tagName == selectedTag || it.labels.any { l -> l.contains(selectedTag) } }
    }
    val rows = remember(filtered, columns) { filtered.chunked(columns) }

    val shouldLoadMore by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 3
        }
    }
    LaunchedEffect(shouldLoadMore, state.communityHasMore, state.loadingCommunityEffects) {
        if (shouldLoadMore && state.communityHasMore && !state.loadingCommunityEffects) {
            AudioEffectManager.loadCommunityEffects(sort = state.communitySort, reset = false)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LazyRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(COMMUNITY_TAG_FILTERS) { tag ->
                    val sel = selectedTag == tag
                    val tagAccent = communityTagAccentColor(tag)
                    Surface(
                        shape = CircleShape,
                        color = if (sel) tagAccent.copy(alpha = 0.18f) else elevatedBg,
                        modifier = Modifier.softCardClickable(shape = CircleShape) {
                            onSelectTag(tag)
                        }
                    ) {
                        Text(
                            text = tag,
                            color = if (sel) tagAccent else subText,
                            fontSize = 12.sp,
                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                            softWrap = false,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.5.dp)
                        )
                    }
                }
            }

            Surface(
                shape = CircleShape,
                color = elevatedBg,
                modifier = Modifier.softCardClickable(shape = CircleShape) {
                    val nextSort = if (state.communitySort == 3) 4 else 3
                    AudioEffectManager.loadCommunityEffects(sort = nextSort, reset = true)
                }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapVert,
                        contentDescription = null,
                        tint = ConceptVioletAccent,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = if (state.communitySort == 3) "最热" else "最新",
                        color = primaryText,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        softWrap = false,
                        maxLines = 1
                    )
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (rows.isEmpty() && state.loadingCommunityEffects) {
                item(key = "comm_loading_init") {
                    LoadingInlineCard(text = "正在加载社区音效…")
                }
            } else if (rows.isEmpty()) {
                item(key = "comm_empty") {
                    EmptyRetryCard(
                        title = if (selectedTag == "全部") "暂未获取到社区音效" else "当前暂无「$selectedTag」分类音效",
                        actionText = if (state.communityHasMore) "加载更多" else "重试",
                        onAction = {
                            AudioEffectManager.loadCommunityEffects(
                                sort = state.communitySort,
                                reset = !state.communityHasMore
                            )
                        }
                    )
                }
            } else {
                items(
                    items = rows,
                    key = { row -> "comm_" + row.joinToString("_") { it.effectId } },
                    contentType = { "official_row" }
                ) { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        row.forEach { item ->
                            val isSelected = state.isEnabled &&
                                state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE &&
                                state.activeOfficialEffect?.effectId == item.effectId
                            OfficialViperEffectCard(
                                item = item,
                                isSelected = isSelected,
                                isLoading = state.loadingOfficialAssetId == item.effectId,
                                isFavorite = favIds.contains(item.effectId),
                                onClick = {
                                    if (isSelected) onJumpToAcoustic()
                                    else AudioEffectManager.selectOfficialEffect(context, item)
                                },
                                onToggleFavorite = { AudioEffectManager.toggleFavoriteOfficialEffect(item) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(columns - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                    }
                }
                if (state.loadingCommunityEffects) {
                    item(key = "comm_loading_more") {
                        LoadingInlineCard(text = "正在加载更多…")
                    }
                } else if (state.communityHasMore) {
                    item(key = "comm_load_more_btn") {
                        Surface(
                            shape = CircleShape,
                            color = elevatedBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .softCardClickable(shape = CircleShape) {
                                    AudioEffectManager.loadCommunityEffects(sort = state.communitySort, reset = false)
                                }
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 11.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "加载更多",
                                    color = ConceptPrimary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun EarphoneEffectsHost(
    state: AudioEffectState,
    columns: Int,
    selectedBrandId: Int,
    onSelectBrandId: (Int) -> Unit,
    onJumpToAcoustic: () -> Unit
) {
    val context = LocalContext.current
    val elevatedBg = conceptElevatedSurfaceColor()
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    val isHotSelected = selectedBrandId <= 0
    val favIds = remember(state.favoriteOfficialEffects) {
        state.favoriteOfficialEffects.mapTo(HashSet()) { it.effectId }
    }
    val selectedBrand = remember(state.hotEarphoneBrands, selectedBrandId) {
        if (selectedBrandId <= 0) null
        else state.hotEarphoneBrands.firstOrNull { it.brandId == selectedBrandId }
    }
    val brandModels = remember(state.earphoneModelsByBrand, selectedBrand) {
        selectedBrand?.let { state.earphoneModelsByBrand[it.brandId] }.orEmpty()
    }
    val hotRows = remember(state.hotEarphoneEffects, columns) { state.hotEarphoneEffects.chunked(columns) }
    val brandModelRows = remember(brandModels, columns) { brandModels.chunked(columns) }
    val localEarphonePresets = remember {
        listOf(EffectPreset.VIPER_IEM, EffectPreset.VIPER_HEADPHONE, EffectPreset.VIPER_TWS)
    }
    val localRows = remember(localEarphonePresets, columns) { localEarphonePresets.chunked(columns) }

    // 进程重建后恢复已选品牌时，若该品牌型号列表尚未拉取则自动补拉
    LaunchedEffect(selectedBrand?.brandId, state.hotEarphoneBrands.size) {
        val brand = selectedBrand ?: return@LaunchedEffect
        val existing = state.earphoneModelsByBrand[brand.brandId]
        if (existing.isNullOrEmpty() && state.loadingEarphoneBrandId != brand.brandId) {
            AudioEffectManager.loadEarphoneBrandModels(brand)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            // 首位：官方热门耳机（AirPods / AirPods Pro / FreeBuds / Xiaomi Buds / vivo TWS / OPPO Enco 等）
            item(key = "ear_brand_hot") {
                Surface(
                    shape = CircleShape,
                    color = if (isHotSelected) ConceptMintAccent else elevatedBg,
                    modifier = Modifier.softCardClickable(shape = CircleShape) {
                        onSelectBrandId(-1)
                    }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocalFireDepartment,
                            contentDescription = null,
                            tint = if (isHotSelected) Color(0xFF0A1216) else ConceptCoralAccent,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = "热门耳机",
                            color = if (isHotSelected) Color(0xFF0A1216) else subText,
                            fontSize = 12.sp,
                            fontWeight = if (isHotSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                            softWrap = false,
                            maxLines = 1
                        )
                    }
                }
            }

            items(state.hotEarphoneBrands, key = { it.brandId }) { brand ->
                val sel = selectedBrand?.brandId == brand.brandId
                Surface(
                    shape = CircleShape,
                    color = if (sel) ConceptMintAccent else elevatedBg,
                    modifier = Modifier.softCardClickable(shape = CircleShape) {
                        onSelectBrandId(brand.brandId)
                        AudioEffectManager.loadEarphoneBrandModels(brand)
                    }
                ) {
                    Text(
                        text = brand.brandName,
                        color = if (sel) Color(0xFF0A1216) else subText,
                        fontSize = 12.sp,
                        fontWeight = if (sel) FontWeight.ExtraBold else FontWeight.Medium,
                        softWrap = false,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp)
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (isHotSelected) {
                item(key = "earphone_hot_hdr") {
                    ConsoleSectionHeader(title = "官方热门耳机", accentColor = ConceptMintAccent)
                }
                if (state.hotEarphoneEffects.isEmpty() && state.loadingEarphoneCatalog) {
                    item(key = "earphone_hot_loading") {
                        LoadingInlineCard(text = "正在加载官方热门耳机音效…")
                    }
                } else if (state.hotEarphoneEffects.isEmpty()) {
                    item(key = "earphone_hot_empty") {
                        EmptyRetryCard(
                            title = "暂未获取到官方热门耳机列表",
                            actionText = "重试",
                            onAction = { AudioEffectManager.loadEarphoneCatalog(force = true) }
                        )
                    }
                } else {
                    items(
                        items = hotRows,
                        key = { row -> "hot_ear_" + row.joinToString("_") { it.effectId } },
                        contentType = { "official_row" }
                    ) { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            row.forEach { item ->
                                val isSelected = state.isEnabled &&
                                    state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE &&
                                    state.activeOfficialEffect?.effectId == item.effectId
                                OfficialViperEffectCard(
                                    item = item,
                                    isSelected = isSelected,
                                    isLoading = state.loadingOfficialAssetId == item.effectId,
                                    isFavorite = favIds.contains(item.effectId),
                                    onClick = {
                                        if (isSelected) onJumpToAcoustic()
                                        else AudioEffectManager.selectOfficialEffect(context, item)
                                    },
                                    onToggleFavorite = { AudioEffectManager.toggleFavoriteOfficialEffect(item) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            repeat(columns - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                        }
                    }
                }

                state.commonEarphoneEffect?.let { common ->
                    item(key = "earphone_common_hdr") {
                        Spacer(modifier = Modifier.height(4.dp))
                        ConsoleSectionHeader(title = "官方通用校准", accentColor = ConceptCyanAccent)
                    }
                    item(key = "earphone_common_card") {
                        val isSelected = state.isEnabled &&
                            state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE &&
                            state.activeOfficialEffect?.effectId == common.effectId
                        OfficialViperEffectCard(
                            item = common,
                            isSelected = isSelected,
                            isLoading = state.loadingOfficialAssetId == common.effectId,
                            isFavorite = favIds.contains(common.effectId),
                            onClick = {
                                if (isSelected) onJumpToAcoustic()
                                else AudioEffectManager.selectOfficialEffect(context, common)
                            },
                            onToggleFavorite = { AudioEffectManager.toggleFavoriteOfficialEffect(common) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            } else if (selectedBrand != null) {
                item(key = "earphone_brand_hdr_${selectedBrand.brandId}") {
                    ConsoleSectionHeader(title = "${selectedBrand.brandName} 型号适配", accentColor = ConceptMintAccent)
                }
                if (brandModels.isEmpty() && (state.loadingEarphoneBrandId == selectedBrand.brandId || state.loadingEarphoneCatalog)) {
                    item(key = "earphone_models_loading") {
                        LoadingInlineCard(text = "正在加载 ${selectedBrand.brandName} 耳机型号…")
                    }
                } else if (brandModels.isEmpty()) {
                    item(key = "earphone_models_empty") {
                        EmptyRetryCard(
                            title = "暂未获取到 ${selectedBrand.brandName} 型号列表",
                            actionText = "重试",
                            onAction = { AudioEffectManager.loadEarphoneBrandModels(selectedBrand, force = true) }
                        )
                    }
                } else {
                    items(
                        items = brandModelRows,
                        key = { row -> "ear_" + row.joinToString("_") { it.effectId } },
                        contentType = { "official_row" }
                    ) { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            row.forEach { item ->
                                val isSelected = state.isEnabled &&
                                    state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE &&
                                    state.activeOfficialEffect?.effectId == item.effectId
                                OfficialViperEffectCard(
                                    item = item,
                                    isSelected = isSelected,
                                    isLoading = state.loadingOfficialAssetId == item.effectId,
                                    isFavorite = favIds.contains(item.effectId),
                                    onClick = {
                                        if (isSelected) onJumpToAcoustic()
                                        else AudioEffectManager.selectOfficialEffect(context, item)
                                    },
                                    onToggleFavorite = { AudioEffectManager.toggleFavoriteOfficialEffect(item) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            repeat(columns - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                        }
                    }
                }
            }

            item(key = "earphone_local_hdr") {
                Spacer(modifier = Modifier.height(4.dp))
                ConsoleSectionHeader(title = "离线通用耳机", accentColor = ConceptMintAccent)
            }
            items(
                items = localRows,
                key = { row -> "ear_loc_" + row.joinToString("_") { it.name } },
                contentType = { "preset_row" }
            ) { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    row.forEach { preset ->
                        val isSelected = state.isEnabled &&
                            state.activeSourceType == SoundEffectSourceType.BUILTIN_PRESET &&
                            state.currentPreset == preset
                        ViperEffectPresetCard(
                            preset = preset,
                            onlineDesc = null,
                            isSelected = isSelected,
                            onClick = {
                                if (isSelected) onJumpToAcoustic()
                                else AudioEffectManager.setPreset(preset)
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    repeat(columns - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
internal fun MyEffectsList(
    state: AudioEffectState,
    columns: Int,
    onCreateCustomEffect: () -> Unit,
    onEditCustomEffect: () -> Unit,
    onJumpToAcoustic: () -> Unit
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val cardBg = conceptFloatingCardColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    val customRows = remember(state.savedCustomEffects, columns) { state.savedCustomEffects.chunked(columns) }
    val favRows = remember(state.favoriteOfficialEffects, columns) { state.favoriteOfficialEffects.chunked(columns) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "mine_custom_hdr") {
            ConsoleSectionHeader(
                title = "自制均衡方案",
                accentColor = ConceptCyanAccent,
                actionLabel = "+ 新建",
                onAction = onCreateCustomEffect
            )
        }

        if (state.savedCustomEffects.isEmpty()) {
            item(key = "mine_custom_empty") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = cardBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .softCardClickable(shape = RoundedCornerShape(18.dp), onClick = onCreateCustomEffect)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(ConceptCyanAccent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Equalizer,
                                contentDescription = null,
                                tint = ConceptCyanAccent,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "创建我的专属均衡",
                                color = primaryText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "前往「参量均衡」精调并保存，一键随心切换",
                                color = subText,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = subText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        } else {
            items(
                items = customRows,
                key = { row -> "my_cust_" + row.joinToString("_") { it.id } },
                contentType = { "custom_row" }
            ) { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    row.forEach { custom ->
                        val isSelected = state.isEnabled &&
                            state.activeSourceType == SoundEffectSourceType.CUSTOM_EQ &&
                            state.activeCustomEffectId == custom.id
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (isSelected) ConceptCyanAccent.copy(alpha = if (isDark) 0.22f else 0.14f) else cardBg,
                            contentColor = primaryText,
                            modifier = Modifier
                                .weight(1f)
                                .softCardClickable(shape = RoundedCornerShape(18.dp)) {
                                    if (isSelected) {
                                        onEditCustomEffect()
                                    } else {
                                        AudioEffectManager.loadSavedCustomEffect(custom.id)
                                    }
                                }
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(13.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(ConceptCyanAccent.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Equalizer,
                                            contentDescription = null,
                                            tint = ConceptCyanAccent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (isSelected) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = ConceptCyanAccent
                                            ) {
                                                Text(
                                                    text = "使用中",
                                                    color = Color(0xFF0A1018),
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    softWrap = false,
                                                    maxLines = 1,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(4.dp))
                                        }
                                        Box(
                                            modifier = Modifier.size(26.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .requiredSize(42.dp)
                                                    .clip(CircleShape)
                                                    .softClickable {
                                                        AudioEffectManager.deleteSavedCustomEffect(custom.id)
                                                        Toast.makeText(context, "已删除「${custom.name}」", Toast.LENGTH_SHORT).show()
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.DeleteOutline,
                                                    contentDescription = "删除 ${custom.name}",
                                                    tint = subText.copy(alpha = 0.72f),
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                Text(
                                    text = custom.name,
                                    color = if (isSelected) ConceptCyanAccent else primaryText,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (isSelected) "已生效 · 再次点击编辑曲线" else "10 段参量均衡自定义存档",
                                    color = subText,
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    maxLines = 2,
                                    minLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    repeat(columns - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
        }

        item(key = "mine_fav_hdr") {
            Spacer(modifier = Modifier.height(4.dp))
            ConsoleSectionHeader(
                title = "收藏的官方音效",
                accentColor = ConceptCoralAccent,
                actionLabel = if (state.favoriteOfficialEffects.isNotEmpty()) "${state.favoriteOfficialEffects.size} 项" else null
            )
        }
        if (state.favoriteOfficialEffects.isEmpty()) {
            item(key = "mine_fav_empty") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = cardBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "点击社区广场或耳机适配卡片右上角红心，即可收藏到此处",
                        color = subText,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                    )
                }
            }
        } else {
            items(
                items = favRows,
                key = { row -> "my_fav_" + row.joinToString("_") { it.effectId } },
                contentType = { "official_row" }
            ) { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    row.forEach { item ->
                        val isSelected = state.isEnabled &&
                            state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE &&
                            state.activeOfficialEffect?.effectId == item.effectId
                        OfficialViperEffectCard(
                            item = item,
                            isSelected = isSelected,
                            isLoading = state.loadingOfficialAssetId == item.effectId,
                            isFavorite = true,
                            onClick = {
                                if (isSelected) onJumpToAcoustic()
                                else AudioEffectManager.selectOfficialEffect(context, item)
                            },
                            onToggleFavorite = { AudioEffectManager.toggleFavoriteOfficialEffect(item) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    repeat(columns - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
        }
    }
}

