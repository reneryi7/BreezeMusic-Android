package com.concept.music.ui.components

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.concept.music.service.*
import com.concept.music.ui.theme.*
import com.concept.music.util.LocalIsEnglishUi

@Composable
fun AudioEffectDialog(
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        ViperSoundEffectScreen(onBack = onDismiss)
    }
}

private enum class SoundCenterMainCategory(
    val key: String,
    val labelZh: String,
    val labelEn: String,
    val accent: Color
) {
    FEATURED("featured", "全部精选", "Featured", ConceptPrimary),
    COMMUNITY("community", "社区热门", "Community", VipGold),
    EARPHONE("earphone", "热门耳机", "Earphones", ConceptCyanAccent),
    STYLES("styles", "风格特调", "Styles", ConceptVioletAccent),
    MINE("mine", "我的", "Mine", ConceptMintAccent)
}

private val COMMUNITY_TAG_FILTERS = listOf("全部", "重低音", "环绕", "人声", "设备模拟", "趣味", "其他")

/**
 * 全新一级「音效中心」(`ViperSoundEffectScreen` v2.0)：
 * - 专注清爽选音效（移除旧四维指标横幅与三段滑块），顶栏直达独立二级「调音台」；
 * - 聚合酷狗真实官方社区 `.irs`、通用耳机、热门耳机品牌型号（`.irs`/`.vpf` 双引擎）、本地精调风格预设与「我的」自制/收藏音效；
 * - 严格遵守 L0/L1/L2 手势与动效隔离、120Hz 绘制期延迟读取、`LocalGlobalOverlayCoversNavContent` 返回键守卫与 `LocalReducedMotionEnabled` 退化。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViperSoundEffectScreen(
    onBack: () -> Unit,
    isBackHandlerEnabled: Boolean = true
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val isEn = LocalIsEnglishUi.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current

    var showTuningConsole by rememberSaveable { mutableStateOf(false) }
    var tuningInitialTab by rememberSaveable { mutableIntStateOf(0) }

    BackHandler(enabled = isBackHandlerEnabled && !isCoveredByGlobalOverlay) {
        if (showTuningConsole) {
            showTuningConsole = false
        } else {
            onBack()
        }
    }

    val state by AudioEffectManager.state.collectAsState()
    var selectedMainCategoryKey by rememberSaveable { mutableStateOf(SoundCenterMainCategory.FEATURED.key) }
    val selectedMainCategory = remember(selectedMainCategoryKey) {
        SoundCenterMainCategory.entries.firstOrNull { it.key == selectedMainCategoryKey }
            ?: SoundCenterMainCategory.FEATURED
    }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCommunityTag by rememberSaveable { mutableStateOf("全部") }
    var selectedStyleFilterKey by rememberSaveable { mutableStateOf(ViperEffectCategory.ALL.key) }
    var selectedEarphoneBrandId by rememberSaveable { mutableIntStateOf(0) }

    // 首次进入预加载社区热门与热门耳机目录
    LaunchedEffect(Unit) {
        AudioEffectManager.loadCommunityEffects(sort = state.communitySort, reset = false)
        AudioEffectManager.loadEarphoneCatalog(force = false)
    }

    // 热门耳机默认选中首个热门品牌
    LaunchedEffect(state.hotEarphoneBrands) {
        if (selectedEarphoneBrandId == 0 && state.hotEarphoneBrands.isNotEmpty()) {
            val first = state.hotEarphoneBrands.first()
            selectedEarphoneBrandId = first.brandId
            AudioEffectManager.loadEarphoneBrandModels(first)
        }
    }

    // 官方音效资产下载失败提示
    LaunchedEffect(state.officialAssetError) {
        val err = state.officialAssetError ?: return@LaunchedEffect
        Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
        AudioEffectManager.clearOfficialAssetError()
    }

    val underlayScrimTarget = if (showTuningConsole) {
        if (isDark) 0.18f else 0.08f
    } else 0f
    val underlayScrimAlphaState = animateFloatAsState(
        targetValue = underlayScrimTarget,
        animationSpec = if (reducedMotion) {
            tween(90)
        } else {
            tween(
                durationMillis = if (showTuningConsole) ConceptMotion.SUBPAGE_ENTER_DURATION_MS else ConceptMotion.SUBPAGE_EXIT_DURATION_MS,
                easing = ConceptMotion.ExpressivePageEasing
            )
        },
        label = "soundCenterUnderlayScrim"
    )
    val underlayShiftProgress = animateFloatAsState(
        targetValue = if (showTuningConsole && !reducedMotion) 1f else 0f,
        animationSpec = if (reducedMotion) tween(90) else ConceptMotion.spatialPageSpring(ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD),
        label = "soundCenterUnderlayShift"
    )

    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    val adaptive = LocalConceptAdaptiveInfo.current
    val gridColumns = if (adaptive.isLargeScreenDevice) 3 else 2

    val mainTabs = remember(isEn) {
        SoundCenterMainCategory.entries.map { cat ->
            ConceptCategoryTabItem(
                key = cat.key,
                label = if (isEn) cat.labelEn else cat.labelZh,
                accentColor = cat.accent
            )
        }
    }

    val openTuningStudio: (Int) -> Unit = { tabIdx ->
        tuningInitialTab = tabIdx.coerceIn(0, 1)
        showTuningConsole = true
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 第一层：清爽专注选音效的「音效中心」
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = underlayShiftProgress.value
                    if (p > 0.0005f) {
                        translationX = -size.width * 0.12f * p
                    }
                }
                .drawWithContent {
                    drawContent()
                    val scrim = underlayScrimAlphaState.value
                    if (scrim > 0.005f) {
                        drawRect(color = Color.Black.copy(alpha = scrim))
                    }
                }
        ) {
            ConceptStageBackground(modifier = Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalContentColor provides primaryText) {
                    Scaffold(
                        containerColor = Color.Transparent,
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        topBar = {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                Column(
                                    modifier = Modifier
                                        .then(
                                            if (adaptive.isLargeScreenDevice) Modifier.widthIn(max = 960.dp) else Modifier
                                        )
                                        .fillMaxWidth()
                                        .statusBarsPadding()
                                        .padding(horizontal = 16.dp, vertical = 6.dp)
                                ) {
                                    // L0 顶栏：返回 + 音效中心 + 调音台入口按钮 + 总开关 Switch
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 8.dp)
                                        ) {
                                            IconButton(
                                                onClick = onBack,
                                                modifier = Modifier.size(44.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                                    contentDescription = "返回",
                                                    tint = primaryText
                                                )
                                            }
                                            Column {
                                                Text(
                                                    text = if (isEn) "Sound Center" else "音效中心",
                                                    color = primaryText,
                                                    fontSize = 18.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    maxLines = 1
                                                )
                                                val statusLine = when {
                                                    state.loadingOfficialAssetId != null ->
                                                        if (isEn) "Loading official acoustic asset..." else "正在加载官方音效..."
                                                    state.isEnabled ->
                                                        if (isEn) "Active: ${state.activeDisplayName}" else "使用中 · ${state.activeDisplayName}"
                                                    else ->
                                                        if (isEn) "Bypass · Pure original audio" else "直通原声 · 未开启音效"
                                                }
                                                Text(
                                                    text = statusLine,
                                                    color = if (state.isEnabled || state.loadingOfficialAssetId != null) ConceptPrimary else subText,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }

                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            // 「调音台」独立二级页入口胶囊
                                            val hasTuningBadge = state.isEnabled &&
                                                (state.isSoundFieldModified || state.activeSourceType == SoundEffectSourceType.CUSTOM_EQ)
                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = ConceptPrimary.copy(alpha = if (isDark) 0.22f else 0.14f),
                                                modifier = Modifier
                                                    .heightIn(min = 38.dp)
                                                    .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                                        val defaultTab = if (state.activeSourceType == SoundEffectSourceType.CUSTOM_EQ) 1 else 0
                                                        openTuningStudio(defaultTab)
                                                    }
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Tune,
                                                        contentDescription = null,
                                                        tint = ConceptPrimary,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(5.dp))
                                                    Text(
                                                        text = if (isEn) "Studio" else "调音台",
                                                        color = ConceptPrimary,
                                                        fontSize = 12.5.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        softWrap = false,
                                                        maxLines = 1
                                                    )
                                                    if (hasTuningBadge) {
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Box(
                                                            modifier = Modifier
                                                                .size(6.dp)
                                                                .clip(CircleShape)
                                                                .background(ConceptCyanAccent)
                                                        )
                                                    }
                                                }
                                            }

                                            Switch(
                                                checked = state.isEnabled,
                                                onCheckedChange = { AudioEffectManager.setEnabled(it) },
                                                colors = SwitchDefaults.colors(
                                                    checkedThumbColor = Color.White,
                                                    checkedTrackColor = ConceptPrimary
                                                )
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))

                                    // L0 极简无边框关键词快搜框
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = conceptElevatedSurfaceColor(),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Search,
                                                contentDescription = null,
                                                tint = subText,
                                                modifier = Modifier.size(17.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Box(modifier = Modifier.weight(1f)) {
                                                if (searchQuery.isEmpty()) {
                                                    Text(
                                                        text = if (isEn) "Search official, earphones, or custom effects..." else "搜索官方社区音效、耳机型号或我的自制音效",
                                                        color = subText.copy(alpha = 0.72f),
                                                        fontSize = 12.5.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                BasicTextField(
                                                    value = searchQuery,
                                                    onValueChange = { searchQuery = it },
                                                    singleLine = true,
                                                    textStyle = TextStyle(
                                                        color = primaryText,
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.Medium
                                                    ),
                                                    cursorBrush = SolidColor(ConceptPrimary),
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }
                                            if (searchQuery.isNotEmpty()) {
                                                IconButton(
                                                    onClick = { searchQuery = "" },
                                                    modifier = Modifier.size(26.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Close,
                                                        contentDescription = "清除搜索",
                                                        tint = subText,
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // 无搜索词时展示 L1 固定 5 项轻分类导航（严格 L0/L1/L2 隔离）
                                    if (searchQuery.isBlank()) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        ConceptSlidingCategoryTabs(
                                            tabs = mainTabs,
                                            selectedKey = selectedMainCategory.key,
                                            onSelectTab = { selectedMainCategoryKey = it },
                                            itemSpacing = 18.dp,
                                            fontSize = 13.5.sp,
                                            indicatorWidth = 20.dp,
                                            fillWidth = true,
                                            scrollable = true,
                                            modifier = Modifier.padding(vertical = 2.dp)
                                        )
                                        HorizontalDivider(
                                            thickness = 0.5.dp,
                                            color = primaryText.copy(alpha = 0.08f)
                                        )
                                    }
                                }
                            }
                        }
                    ) { innerPadding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                                .clipToBounds(),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            val trimmedQuery = searchQuery.trim()
                            if (trimmedQuery.isNotEmpty()) {
                                SoundCenterSearchResultList(
                                    query = trimmedQuery,
                                    state = state,
                                    columns = gridColumns,
                                    onJumpToTuning = openTuningStudio,
                                    modifier = Modifier
                                        .then(if (adaptive.isLargeScreenDevice) Modifier.widthIn(max = 960.dp) else Modifier)
                                        .fillMaxSize()
                                )
                            } else {
                                val currentIdx = selectedMainCategory.ordinal
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clipToBounds()
                                        .horizontalCategorySwipe(
                                            currentIndex = currentIdx,
                                            itemCount = SoundCenterMainCategory.entries.size,
                                            onSelectIndex = { idx ->
                                                selectedMainCategoryKey = SoundCenterMainCategory.entries[idx].key
                                            },
                                            onSwipeRightAtStart = onBack
                                        ),
                                    contentAlignment = Alignment.TopCenter
                                ) {
                                    AnimatedContent(
                                        targetState = selectedMainCategory,
                                        modifier = Modifier
                                            .then(
                                                if (adaptive.isLargeScreenDevice) Modifier.widthIn(max = 960.dp) else Modifier
                                            )
                                            .fillMaxSize(),
                                        transitionSpec = {
                                            conceptCategoryContentTransition(if (targetState.ordinal >= initialState.ordinal) 1 else -1)
                                        },
                                        label = "soundCenterCategoryL2"
                                    ) { category ->
                                        when (category) {
                                            SoundCenterMainCategory.FEATURED -> FeaturedEffectsTab(
                                                state = state,
                                                columns = gridColumns,
                                                onSeeAllCommunity = { selectedMainCategoryKey = SoundCenterMainCategory.COMMUNITY.key },
                                                onSeeAllEarphones = { selectedMainCategoryKey = SoundCenterMainCategory.EARPHONE.key },
                                                onJumpToTuning = openTuningStudio
                                            )
                                            SoundCenterMainCategory.COMMUNITY -> CommunityEffectsTab(
                                                state = state,
                                                columns = gridColumns,
                                                selectedTag = selectedCommunityTag,
                                                onSelectTag = { selectedCommunityTag = it },
                                                onJumpToTuning = openTuningStudio
                                            )
                                            SoundCenterMainCategory.EARPHONE -> EarphoneEffectsTab(
                                                state = state,
                                                columns = gridColumns,
                                                selectedBrandId = selectedEarphoneBrandId,
                                                onSelectBrand = { brand ->
                                                    selectedEarphoneBrandId = brand.brandId
                                                    AudioEffectManager.loadEarphoneBrandModels(brand)
                                                },
                                                onJumpToTuning = openTuningStudio
                                            )
                                            SoundCenterMainCategory.STYLES -> BuiltinStylesTab(
                                                state = state,
                                                columns = gridColumns,
                                                selectedFilterKey = selectedStyleFilterKey,
                                                onSelectFilter = { selectedStyleFilterKey = it },
                                                onJumpToTuning = openTuningStudio
                                            )
                                            SoundCenterMainCategory.MINE -> MyEffectsTab(
                                                state = state,
                                                columns = gridColumns,
                                                onCreateCustomEffect = { openTuningStudio(1) },
                                                onJumpToTuning = openTuningStudio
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

        // 第二层：独立二级「调音台」页内空间下钻（全幅零离屏 FBO 临界阻尼弹簧滑入/滑出）
        AnimatedVisibility(
            visible = showTuningConsole,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(10f),
            enter = if (reducedMotion) {
                fadeIn(tween(90))
            } else {
                slideInHorizontally(
                    initialOffsetX = { fullWidth -> fullWidth },
                    animationSpec = ConceptMotion.spatialPageOffsetSpring()
                )
            },
            exit = if (reducedMotion) {
                fadeOut(tween(80))
            } else {
                slideOutHorizontally(
                    targetOffsetX = { fullWidth -> fullWidth },
                    animationSpec = ConceptMotion.spatialPageExitOffsetSpring()
                )
            }
        ) {
            SoundEffectTuningScreen(
                state = state,
                initialTab = tuningInitialTab,
                onBack = { showTuningConsole = false },
                isBackHandlerEnabled = isBackHandlerEnabled && showTuningConsole
            )
        }
    }
}

@Composable
private fun FeaturedEffectsTab(
    state: AudioEffectState,
    columns: Int,
    onSeeAllCommunity: () -> Unit,
    onSeeAllEarphones: () -> Unit,
    onJumpToTuning: (Int) -> Unit
) {
    val context = LocalContext.current
    val flagshipPresets = remember {
        EffectPreset.entries.filter {
            it != EffectPreset.OFF && !it.isEqPreset && it.category == ViperEffectCategory.FLAGSHIP
        }
    }
    val topCommunity = remember(state.communityEffects) { state.communityEffects.take(6) }
    val favIds = remember(state.favoriteOfficialEffects) {
        state.favoriteOfficialEffects.mapTo(HashSet()) { it.effectId }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. 通用耳机官方推荐（加载成功即置顶展示）
        state.commonEarphoneEffect?.let { common ->
            item(key = "featured_common_earphone") {
                SectionMiniHeader(
                    title = "通用耳机校准",
                    actionLabel = "更多耳机型号",
                    onAction = onSeeAllEarphones
                )
                Spacer(modifier = Modifier.height(8.dp))
                OfficialEffectCard(
                    item = common,
                    isSelected = state.isEnabled &&
                        state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE &&
                        state.activeOfficialEffect?.effectId == common.effectId,
                    isLoading = state.loadingOfficialAssetId == common.effectId,
                    isFavorite = favIds.contains(common.effectId),
                    onClick = {
                        val active = state.isEnabled &&
                            state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE &&
                            state.activeOfficialEffect?.effectId == common.effectId
                        if (active) {
                            onJumpToTuning(0)
                        } else {
                            AudioEffectManager.selectOfficialEffect(context, common)
                        }
                    },
                    onToggleFavorite = { AudioEffectManager.toggleFavoriteOfficialEffect(common) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // 2. 官方社区热门精选
        if (topCommunity.isNotEmpty() || state.loadingCommunityEffects) {
            item(key = "featured_community_header") {
                SectionMiniHeader(
                    title = "酷狗社区热门",
                    actionLabel = "全部 ${if (state.communityTotalCount > 0) "${state.communityTotalCount}+" else ""}",
                    onAction = onSeeAllCommunity
                )
            }
            if (topCommunity.isEmpty() && state.loadingCommunityEffects) {
                item(key = "featured_community_loading") {
                    LoadingInlineCard(text = "正在拉取酷狗官方社区音效...")
                }
            } else {
                val rows = topCommunity.chunked(columns)
                items(rows, key = { row -> "feat_comm_" + row.joinToString("_") { it.effectId } }) { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        row.forEach { item ->
                            val isSelected = state.isEnabled &&
                                state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE &&
                                state.activeOfficialEffect?.effectId == item.effectId
                            OfficialEffectCard(
                                item = item,
                                isSelected = isSelected,
                                isLoading = state.loadingOfficialAssetId == item.effectId,
                                isFavorite = favIds.contains(item.effectId),
                                onClick = {
                                    if (isSelected) onJumpToTuning(0)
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

        // 3. 本地官方旗舰王牌（离线零延迟底座）
        item(key = "featured_flagship_header") {
            SectionMiniHeader(
                title = "旗舰王牌 · 离线即享",
                actionLabel = null,
                onAction = null
            )
        }
        val presetRows = flagshipPresets.chunked(columns)
        items(presetRows, key = { row -> "feat_pre_" + row.joinToString("_") { it.name } }) { row ->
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
                                onJumpToTuning(0)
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
    }
}

@Composable
private fun CommunityEffectsTab(
    state: AudioEffectState,
    columns: Int,
    selectedTag: String,
    onSelectTag: (String) -> Unit,
    onJumpToTuning: (Int) -> Unit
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

    // 触底自动分页加载更多社区音效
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
        // 紧凑二级筛选胶囊：标签 + 最热/最新切换
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LazyRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(COMMUNITY_TAG_FILTERS) { tag ->
                    val sel = selectedTag == tag
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (sel) ConceptPrimary else elevatedBg,
                        modifier = Modifier.softCardClickable(shape = RoundedCornerShape(10.dp)) {
                            onSelectTag(tag)
                        }
                    ) {
                        Text(
                            text = tag,
                            color = if (sel) Color.White else subText,
                            fontSize = 11.5.sp,
                            fontWeight = if (sel) FontWeight.ExtraBold else FontWeight.SemiBold,
                            softWrap = false,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // 最热 / 最新快速切换胶囊
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = elevatedBg,
                modifier = Modifier.softCardClickable(shape = RoundedCornerShape(10.dp)) {
                    val nextSort = if (state.communitySort == 3) 4 else 3
                    AudioEffectManager.loadCommunityEffects(sort = nextSort, reset = true)
                }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapVert,
                        contentDescription = null,
                        tint = ConceptPrimary,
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
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (rows.isEmpty() && state.loadingCommunityEffects) {
                item(key = "comm_loading_init") {
                    LoadingInlineCard(text = "正在加载酷狗社区热门音效...")
                }
            } else if (rows.isEmpty()) {
                item(key = "comm_empty") {
                    EmptyRetryCard(
                        title = if (selectedTag == "全部") "暂未获取到社区音效" else "当前已加载列表中暂无「$selectedTag」分类",
                        actionText = if (state.communityHasMore) "加载更多" else "重新加载",
                        onAction = {
                            AudioEffectManager.loadCommunityEffects(
                                sort = state.communitySort,
                                reset = !state.communityHasMore
                            )
                        }
                    )
                }
            } else {
                items(rows, key = { row -> "comm_" + row.joinToString("_") { it.effectId } }) { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        row.forEach { item ->
                            val isSelected = state.isEnabled &&
                                state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE &&
                                state.activeOfficialEffect?.effectId == item.effectId
                            OfficialEffectCard(
                                item = item,
                                isSelected = isSelected,
                                isLoading = state.loadingOfficialAssetId == item.effectId,
                                isFavorite = favIds.contains(item.effectId),
                                onClick = {
                                    if (isSelected) onJumpToTuning(0)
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
                        LoadingInlineCard(text = "正在加载更多官方社区音效...")
                    }
                } else if (state.communityHasMore) {
                    item(key = "comm_load_more_btn") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = elevatedBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                    AudioEffectManager.loadCommunityEffects(sort = state.communitySort, reset = false)
                                }
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 11.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "加载更多社区音效",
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
private fun EarphoneEffectsTab(
    state: AudioEffectState,
    columns: Int,
    selectedBrandId: Int,
    onSelectBrand: (OfficialEarphoneBrand) -> Unit,
    onJumpToTuning: (Int) -> Unit
) {
    val context = LocalContext.current
    val elevatedBg = conceptElevatedSurfaceColor()
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    val favIds = remember(state.favoriteOfficialEffects) {
        state.favoriteOfficialEffects.mapTo(HashSet()) { it.effectId }
    }
    val selectedBrand = remember(state.hotEarphoneBrands, selectedBrandId) {
        state.hotEarphoneBrands.firstOrNull { it.brandId == selectedBrandId }
            ?: state.hotEarphoneBrands.firstOrNull()
    }
    val brandModels = remember(state.earphoneModelsByBrand, selectedBrand) {
        selectedBrand?.let { state.earphoneModelsByBrand[it.brandId] }.orEmpty()
    }
    val localEarphonePresets = remember {
        listOf(EffectPreset.VIPER_IEM, EffectPreset.VIPER_HEADPHONE, EffectPreset.VIPER_TWS)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 热门耳机品牌快选胶囊条
        if (state.hotEarphoneBrands.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(state.hotEarphoneBrands, key = { it.brandId }) { brand ->
                    val sel = selectedBrand?.brandId == brand.brandId
                    Surface(
                        shape = RoundedCornerShape(11.dp),
                        color = if (sel) ConceptCyanAccent else elevatedBg,
                        modifier = Modifier.softCardClickable(shape = RoundedCornerShape(11.dp)) {
                            onSelectBrand(brand)
                        }
                    ) {
                        Text(
                            text = brand.brandName,
                            color = if (sel) Color(0xFF06131C) else subText,
                            fontSize = 12.sp,
                            fontWeight = if (sel) FontWeight.ExtraBold else FontWeight.SemiBold,
                            softWrap = false,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.5.dp)
                        )
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            state.commonEarphoneEffect?.let { common ->
                item(key = "earphone_common_card") {
                    val isSelected = state.isEnabled &&
                        state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE &&
                        state.activeOfficialEffect?.effectId == common.effectId
                    OfficialEffectCard(
                        item = common,
                        isSelected = isSelected,
                        isLoading = state.loadingOfficialAssetId == common.effectId,
                        isFavorite = favIds.contains(common.effectId),
                        onClick = {
                            if (isSelected) onJumpToTuning(0)
                            else AudioEffectManager.selectOfficialEffect(context, common)
                        },
                        onToggleFavorite = { AudioEffectManager.toggleFavoriteOfficialEffect(common) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            if (selectedBrand != null) {
                item(key = "earphone_brand_title_${selectedBrand.brandId}") {
                    SectionMiniHeader(
                        title = "${selectedBrand.brandName} 官方型号校准",
                        actionLabel = null,
                        onAction = null
                    )
                }
                if (brandModels.isEmpty() && (state.loadingEarphoneBrandId == selectedBrand.brandId || state.loadingEarphoneCatalog)) {
                    item(key = "earphone_models_loading") {
                        LoadingInlineCard(text = "正在获取 ${selectedBrand.brandName} 型号专属调音...")
                    }
                } else if (brandModels.isEmpty()) {
                    item(key = "earphone_models_empty") {
                        EmptyRetryCard(
                            title = "未获取到 ${selectedBrand.brandName} 型号列表",
                            actionText = "重试",
                            onAction = { AudioEffectManager.loadEarphoneBrandModels(selectedBrand, force = true) }
                        )
                    }
                } else {
                    val rows = brandModels.chunked(columns)
                    items(rows, key = { row -> "ear_" + row.joinToString("_") { it.effectId } }) { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            row.forEach { item ->
                                val isSelected = state.isEnabled &&
                                    state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE &&
                                    state.activeOfficialEffect?.effectId == item.effectId
                                OfficialEffectCard(
                                    item = item,
                                    isSelected = isSelected,
                                    isLoading = state.loadingOfficialAssetId == item.effectId,
                                    isFavorite = favIds.contains(item.effectId),
                                    onClick = {
                                        if (isSelected) onJumpToTuning(0)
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
            } else if (state.loadingEarphoneCatalog) {
                item(key = "earphone_catalog_loading") {
                    LoadingInlineCard(text = "正在加载热门耳机品牌目录...")
                }
            }

            // 离线耳机通用预设兜底
            item(key = "earphone_local_header") {
                SectionMiniHeader(title = "通用耳机类型特调 · 离线可用", actionLabel = null, onAction = null)
            }
            val localRows = localEarphonePresets.chunked(columns)
            items(localRows, key = { row -> "ear_loc_" + row.joinToString("_") { it.name } }) { row ->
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
                                if (isSelected) onJumpToTuning(0)
                                else {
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
        }
    }
}

@Composable
private fun BuiltinStylesTab(
    state: AudioEffectState,
    columns: Int,
    selectedFilterKey: String,
    onSelectFilter: (String) -> Unit,
    onJumpToTuning: (Int) -> Unit
) {
    val context = LocalContext.current
    val elevatedBg = conceptElevatedSurfaceColor()
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    val styleSubFilters = remember {
        listOf(
            ViperEffectCategory.ALL to "全部风格",
            ViperEffectCategory.SPATIAL_3D to "3D 空间",
            ViperEffectCategory.RETRO_ANALOG to "复古介质",
            ViperEffectCategory.GENRE_VOCAL to "曲风人声",
            ViperEffectCategory.DEVICE_CAR to "车载声学"
        )
    }
    val allStyles = remember {
        EffectPreset.entries.filter {
            it != EffectPreset.OFF && it != EffectPreset.CUSTOM && it != EffectPreset.FLAT
        }
    }
    val activePresets = remember(selectedFilterKey, allStyles) {
        if (selectedFilterKey == ViperEffectCategory.ALL.key) allStyles
        else allStyles.filter { it.category.key == selectedFilterKey }
    }
    val rows = remember(activePresets, columns) { activePresets.chunked(columns) }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(styleSubFilters) { (cat, label) ->
                val sel = selectedFilterKey == cat.key
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (sel) ConceptVioletAccent else elevatedBg,
                    modifier = Modifier.softCardClickable(shape = RoundedCornerShape(10.dp)) {
                        onSelectFilter(cat.key)
                    }
                ) {
                    Text(
                        text = label,
                        color = if (sel) Color.White else subText,
                        fontSize = 11.5.sp,
                        fontWeight = if (sel) FontWeight.ExtraBold else FontWeight.SemiBold,
                        softWrap = false,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(rows, key = { row -> "sty_" + row.joinToString("_") { it.name } }) { row ->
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
                                if (isSelected) onJumpToTuning(0)
                                else {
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
        }
    }
}

@Composable
private fun MyEffectsTab(
    state: AudioEffectState,
    columns: Int,
    onCreateCustomEffect: () -> Unit,
    onJumpToTuning: (Int) -> Unit
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val cardBg = conceptFloatingCardColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. 我的自制音效区（含直达参数均衡的新建入口）
        item(key = "mine_custom_header") {
            SectionMiniHeader(
                title = "我的自制音效",
                actionLabel = "+ 去参数均衡新建",
                onAction = onCreateCustomEffect
            )
        }

        if (state.savedCustomEffects.isEmpty()) {
            item(key = "mine_custom_empty") {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cardBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .softCardClickable(shape = RoundedCornerShape(20.dp), onClick = onCreateCustomEffect)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(ConceptMintAccent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = ConceptMintAccent,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "调一套属于自己的专属音效",
                                color = primaryText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "前往「调音台 → 参数均衡」拖动曲线并命名保存，将展示在这里一键启用",
                                color = subText,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = subText
                        )
                    }
                }
            }
        } else {
            val customRows = state.savedCustomEffects.chunked(columns)
            items(customRows, key = { row -> "my_cust_" + row.joinToString("_") { it.id } }) { row ->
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
                            color = if (isSelected) ConceptMintAccent.copy(alpha = if (isDark) 0.22f else 0.15f) else cardBg,
                            contentColor = primaryText,
                            modifier = Modifier
                                .weight(1f)
                                .softCardClickable(shape = RoundedCornerShape(18.dp)) {
                                    if (isSelected) {
                                        onJumpToTuning(1)
                                    } else {
                                        AudioEffectManager.loadSavedCustomEffect(custom.id)
                                        Toast.makeText(context, "已启用：${custom.name}", Toast.LENGTH_SHORT).show()
                                    }
                                }
                        ) {
                            Column(
                                modifier = Modifier.padding(13.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(ConceptMintAccent.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Equalizer,
                                            contentDescription = null,
                                            tint = ConceptMintAccent,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        if (isSelected) {
                                            Surface(
                                                shape = RoundedCornerShape(7.dp),
                                                color = ConceptMintAccent
                                            ) {
                                                Text(
                                                    text = "使用中",
                                                    color = Color(0xFF061510),
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = {
                                                AudioEffectManager.deleteSavedCustomEffect(custom.id)
                                                Toast.makeText(context, "已删除「${custom.name}」", Toast.LENGTH_SHORT).show()
                                            },
                                            modifier = Modifier.size(26.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.DeleteOutline,
                                                contentDescription = "删除 ${custom.name}",
                                                tint = subText,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = custom.name,
                                    color = if (isSelected) ConceptMintAccent else primaryText,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (isSelected) "点击进入参数均衡继续精调" else "10 段自制参量均衡曲线",
                                    color = subText,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    repeat(columns - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
        }

        // 2. 收藏的官方音效
        item(key = "mine_fav_header") {
            SectionMiniHeader(
                title = "收藏的官方音效",
                actionLabel = if (state.favoriteOfficialEffects.isNotEmpty()) "${state.favoriteOfficialEffects.size} 个" else null,
                onAction = null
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
                        text = "在「社区热门」或「热门耳机」点击卡片右上角红心，即可将喜欢的官方音效收藏到这里",
                        color = subText,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            val favRows = state.favoriteOfficialEffects.chunked(columns)
            items(favRows, key = { row -> "my_fav_" + row.joinToString("_") { it.effectId } }) { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    row.forEach { item ->
                        val isSelected = state.isEnabled &&
                            state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE &&
                            state.activeOfficialEffect?.effectId == item.effectId
                        OfficialEffectCard(
                            item = item,
                            isSelected = isSelected,
                            isLoading = state.loadingOfficialAssetId == item.effectId,
                            isFavorite = true,
                            onClick = {
                                if (isSelected) onJumpToTuning(0)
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

@Composable
private fun SoundCenterSearchResultList(
    query: String,
    state: AudioEffectState,
    columns: Int,
    onJumpToTuning: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val favIds = remember(state.favoriteOfficialEffects) {
        state.favoriteOfficialEffects.mapTo(HashSet()) { it.effectId }
    }
    val allOfficialPool = remember(
        state.communityEffects,
        state.commonEarphoneEffect,
        state.earphoneModelsByBrand,
        state.favoriteOfficialEffects
    ) {
        val map = LinkedHashMap<String, OfficialSoundEffectItem>()
        state.commonEarphoneEffect?.let { map[it.effectId] = it }
        state.communityEffects.forEach { map[it.effectId] = it }
        state.earphoneModelsByBrand.values.flatten().forEach { map[it.effectId] = it }
        state.favoriteOfficialEffects.forEach { map[it.effectId] = it }
        map.values.toList()
    }
    val matchedOfficial = remember(query, allOfficialPool) {
        allOfficialPool.filter {
            it.name.contains(query, ignoreCase = true) ||
                it.description.contains(query, ignoreCase = true) ||
                it.tagName.contains(query, ignoreCase = true) ||
                it.brandName.contains(query, ignoreCase = true) ||
                it.authorName.contains(query, ignoreCase = true)
        }
    }
    val matchedPresets = remember(query) {
        EffectPreset.entries.filter {
            it != EffectPreset.OFF && it != EffectPreset.CUSTOM && (
                it.label.contains(query, ignoreCase = true) ||
                    it.desc.contains(query, ignoreCase = true) ||
                    it.acousticTags.any { t -> t.contains(query, ignoreCase = true) }
                )
        }
    }
    val matchedCustom = remember(query, state.savedCustomEffects) {
        state.savedCustomEffects.filter { it.name.contains(query, ignoreCase = true) }
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (matchedOfficial.isEmpty() && matchedPresets.isEmpty() && matchedCustom.isEmpty()) {
            item(key = "search_empty") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = conceptFloatingCardColor(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "未找到与「$query」匹配的音效，可切换至「热门耳机」或「社区热门」加载更多分类后再试",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }
        if (matchedCustom.isNotEmpty()) {
            item(key = "search_custom_hdr") {
                SectionMiniHeader(title = "我的自制音效 (${matchedCustom.size})", actionLabel = null, onAction = null)
            }
            items(matchedCustom, key = { "sc_${it.id}" }) { custom ->
                val isSelected = state.isEnabled &&
                    state.activeSourceType == SoundEffectSourceType.CUSTOM_EQ &&
                    state.activeCustomEffectId == custom.id
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (isSelected) ConceptMintAccent.copy(alpha = 0.16f) else conceptFloatingCardColor(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .softRowClickable {
                            if (isSelected) onJumpToTuning(1)
                            else {
                                AudioEffectManager.loadSavedCustomEffect(custom.id)
                                Toast.makeText(context, "已启用：${custom.name}", Toast.LENGTH_SHORT).show()
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(custom.name, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(if (isSelected) "使用中" else "自制音效", color = ConceptMintAccent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (matchedOfficial.isNotEmpty()) {
            item(key = "search_off_hdr") {
                SectionMiniHeader(title = "官方社区与耳机 (${matchedOfficial.size})", actionLabel = null, onAction = null)
            }
            val rows = matchedOfficial.chunked(columns)
            items(rows, key = { row -> "so_" + row.joinToString("_") { it.effectId } }) { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { item ->
                        val isSelected = state.isEnabled &&
                            state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE &&
                            state.activeOfficialEffect?.effectId == item.effectId
                        OfficialEffectCard(
                            item = item,
                            isSelected = isSelected,
                            isLoading = state.loadingOfficialAssetId == item.effectId,
                            isFavorite = favIds.contains(item.effectId),
                            onClick = {
                                if (isSelected) onJumpToTuning(0)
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
        if (matchedPresets.isNotEmpty()) {
            item(key = "search_pre_hdr") {
                SectionMiniHeader(title = "离线精调预设 (${matchedPresets.size})", actionLabel = null, onAction = null)
            }
            val rows = matchedPresets.chunked(columns)
            items(rows, key = { row -> "sp_" + row.joinToString("_") { it.name } }) { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { preset ->
                        val isSelected = state.isEnabled &&
                            state.activeSourceType == SoundEffectSourceType.BUILTIN_PRESET &&
                            state.currentPreset == preset
                        ViperEffectPresetCard(
                            preset = preset,
                            onlineDesc = null,
                            isSelected = isSelected,
                            onClick = {
                                if (isSelected) onJumpToTuning(0)
                                else {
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
        }
    }
}

@Composable
private fun SectionMiniHeader(
    title: String,
    actionLabel: String?,
    onAction: (() -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 14.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )
        if (!actionLabel.isNullOrBlank()) {
            Text(
                text = actionLabel,
                color = if (onAction != null) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                softWrap = false,
                maxLines = 1,
                modifier = if (onAction != null) {
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .softClickable(onClick = onAction)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                } else Modifier
            )
        }
    }
}

@Composable
private fun LoadingInlineCard(text: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = conceptFloatingCardColor(),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = ConceptPrimary
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = text,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.5.sp
            )
        }
    }
}

@Composable
private fun EmptyRetryCard(
    title: String,
    actionText: String,
    onAction: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = conceptFloatingCardColor(),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.5.sp
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = ConceptPrimary.copy(alpha = 0.14f),
                modifier = Modifier.softCardClickable(shape = RoundedCornerShape(10.dp), onClick = onAction)
            ) {
                Text(
                    text = actionText,
                    color = ConceptPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }
    }
}

@Composable
private fun OfficialEffectCard(
    item: OfficialSoundEffectItem,
    isSelected: Boolean,
    isLoading: Boolean,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val cardBg = conceptFloatingCardColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    val accent = when (item.sourceCategory) {
        OfficialEffectSourceCategory.EARPHONE_COMMON,
        OfficialEffectSourceCategory.EARPHONE_BRAND -> ConceptCyanAccent
        OfficialEffectSourceCategory.COMMUNITY -> when (item.tagName) {
            "重低音" -> ConceptCoralAccent
            "环绕" -> ConceptCyanAccent
            "人声" -> ConceptVioletAccent
            "设备模拟" -> VipGold
            else -> ConceptPrimary
        }
    }
    val fallbackIcon = when (item.sourceCategory) {
        OfficialEffectSourceCategory.EARPHONE_COMMON,
        OfficialEffectSourceCategory.EARPHONE_BRAND -> Icons.Rounded.Headphones
        OfficialEffectSourceCategory.COMMUNITY -> when (item.tagName) {
            "重低音" -> Icons.Rounded.Speaker
            "环绕" -> Icons.Rounded.SurroundSound
            "人声" -> Icons.Rounded.RecordVoiceOver
            "设备模拟" -> Icons.Rounded.Album
            else -> Icons.Rounded.GraphicEq
        }
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isSelected) accent.copy(alpha = if (isDark) 0.22f else 0.14f) else cardBg,
        contentColor = primaryText,
        modifier = modifier.softCardClickable(shape = RoundedCornerShape(18.dp), onClick = onClick)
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
                        .background(accent.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = accent
                        )
                    } else if (item.iconUrl.isNotBlank()) {
                        AsyncImage(
                            model = rememberOptimizedAsyncImageModel(rawUrl = item.iconUrl, sizePx = 112),
                            contentDescription = item.name,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.Low,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = fallbackIcon,
                            contentDescription = item.name,
                            tint = accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (isSelected) {
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = accent
                        ) {
                            Text(
                                text = "使用中",
                                color = Color(0xFF07111A),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                softWrap = false,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 6.5.dp, vertical = 2.dp)
                            )
                        }
                    } else {
                        val badgeLabel = if (item.supportsIrsConvolution) "官方卷积" else "专属调音"
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = accent.copy(alpha = 0.12f)
                        ) {
                            Text(
                                text = badgeLabel,
                                color = accent,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.SemiBold,
                                softWrap = false,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 5.5.dp, vertical = 2.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier.size(26.dp)
                    ) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = if (isFavorite) "取消收藏" else "收藏音效",
                            tint = if (isFavorite) ConceptCoralAccent else subText.copy(alpha = 0.7f),
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }

            Text(
                text = item.name,
                color = if (isSelected) accent else primaryText,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 13.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = item.description,
                color = subText,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                maxLines = 2,
                minLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.usageText,
                    color = subText.copy(alpha = 0.85f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.tagName.isNotBlank()) {
                    Text(
                        text = item.tagName,
                        color = accent.copy(alpha = 0.85f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun ViperEffectPresetCard(
    preset: EffectPreset,
    onlineDesc: String?,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val cardBg = conceptFloatingCardColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    val catAccent = when (preset.category) {
        ViperEffectCategory.FLAGSHIP -> VipGold
        ViperEffectCategory.SPATIAL_3D -> ConceptCyanAccent
        ViperEffectCategory.RETRO_ANALOG -> ConceptAmberAccent
        ViperEffectCategory.GENRE_VOCAL -> ConceptVioletAccent
        ViperEffectCategory.DEVICE_CAR -> ConceptMintAccent
        else -> ConceptPrimary
    }

    val icon: ImageVector = when (preset) {
        EffectPreset.VIPER_3D, EffectPreset.VIPER_3D_ROTATE -> Icons.Rounded.SurroundSound
        EffectPreset.VIPER_BASS, EffectPreset.VIPER_CAR_SUBWOOFER -> Icons.Rounded.Speaker
        EffectPreset.VIPER_VOCAL, EffectPreset.VIPER_GUFENG, EffectPreset.VIPER_ACG -> Icons.Rounded.RecordVoiceOver
        EffectPreset.VIPER_HIFI, EffectPreset.VIPER_CONCERT, EffectPreset.VIPER_LIVEHOUSE -> Icons.Rounded.Stadium
        EffectPreset.VIPER_VINYL, EffectPreset.VIPER_BLACK_DIAMOND, EffectPreset.VIPER_GRAMOPHONE -> Icons.Rounded.Album
        EffectPreset.VIPER_TAPE -> Icons.Rounded.Radio
        EffectPreset.VIPER_TUBE -> Icons.Rounded.Bolt
        EffectPreset.VIPER_IEM, EffectPreset.VIPER_HEADPHONE, EffectPreset.VIPER_TWS -> Icons.Rounded.Headphones
        EffectPreset.VIPER_CAR_LUXURY -> Icons.Rounded.DirectionsCar
        else -> Icons.Rounded.GraphicEq
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isSelected) catAccent.copy(alpha = if (isDark) 0.22f else 0.15f) else cardBg,
        contentColor = primaryText,
        modifier = modifier.softCardClickable(shape = RoundedCornerShape(18.dp), onClick = onClick)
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
                        .background(catAccent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = preset.label,
                        tint = catAccent,
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (isSelected) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = catAccent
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
                } else {
                    preset.acousticTags.firstOrNull()?.let { tag ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = catAccent.copy(alpha = 0.12f)
                        ) {
                            Text(
                                text = tag,
                                color = catAccent,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                softWrap = false,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            Text(
                text = preset.label,
                color = if (isSelected) catAccent else primaryText,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = onlineDesc?.takeIf { it.isNotBlank() } ?: preset.desc,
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
