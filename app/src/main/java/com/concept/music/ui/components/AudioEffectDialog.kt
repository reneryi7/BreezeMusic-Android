package com.concept.music.ui.components

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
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
import coil.compose.AsyncImage
import com.concept.music.BuildConfig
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

private enum class SoundCenterFlatTab(
    val key: String,
    val labelZh: String,
    val labelEn: String,
    val accent: Color
) {
    RECOMMENDED("recommended", "推荐音效", "Effects", ConceptPrimary),
    EARPHONES("earphones", "耳机适配", "Earphones", ConceptCyanAccent),
    TUNING("tuning", "声场与均衡", "Sound & EQ", ConceptMintAccent)
}

private enum class RecommendedSubFilter(
    val key: String,
    val labelZh: String,
    val labelEn: String
) {
    FEATURED("featured", "精选", "Featured"),
    COMMUNITY("community", "社区热门", "Community"),
    STYLES("styles", "风格特调", "Styles"),
    MINE("mine", "我的", "Mine")
}

private val COMMUNITY_TAG_FILTERS = listOf("全部", "重低音", "环绕", "人声", "设备模拟", "趣味", "其他")

/**
 * 扁平轻中心「音效中心」(`ViperSoundEffectScreen` E1 重构版)：
 * - 取消强迫二级跳转的割裂调音台，所有高频操作收敛为「推荐音效 / 耳机适配 / 声场与均衡」扁平三栏；
 * - 顶部精简状态控制卡直接提供「一键 A/B 原声试听对比 + 总开关 + USB 独占旁路提示横幅」；
 * - 修复“再次点击已选卡片误跳二级页”的反直觉行为；
 * - 严格按需懒加载在线社区/耳机库并隔离局部状态订阅，拖动声场/均衡滑块零外层重组。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViperSoundEffectScreen(
    onBack: () -> Unit,
    isBackHandlerEnabled: Boolean = true
) {
    val isEn = LocalIsEnglishUi.current
    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current

    var selectedTabKey by rememberSaveable { mutableStateOf(SoundCenterFlatTab.RECOMMENDED.key) }
    val selectedTab = remember(selectedTabKey) {
        SoundCenterFlatTab.entries.firstOrNull { it.key == selectedTabKey }
            ?: SoundCenterFlatTab.RECOMMENDED
    }
    var selectedRecSubKey by rememberSaveable { mutableStateOf(RecommendedSubFilter.FEATURED.key) }
    val selectedRecSub = remember(selectedRecSubKey) {
        RecommendedSubFilter.entries.firstOrNull { it.key == selectedRecSubKey }
            ?: RecommendedSubFilter.FEATURED
    }
    // Tab 3 内部清晰二段：0 = 声场微调（叠加当前音效），1 = 10 段参量均衡（独立自制音效）
    var tuningSubMode by rememberSaveable { mutableIntStateOf(0) }

    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCommunityTag by rememberSaveable { mutableStateOf("全部") }
    var selectedStyleFilterKey by rememberSaveable { mutableStateOf(ViperEffectCategory.ALL.key) }
    var selectedEarphoneBrandId by rememberSaveable { mutableIntStateOf(0) }

    // 退出音效中心时自动复位临时 A/B 原声对比旁路，避免用户忘记关回原声试听
    DisposableEffect(Unit) {
        onDispose {
            if (AudioEffectManager.state.value.isAbBypassActive) {
                AudioEffectManager.setAbBypassActive(false)
            }
        }
    }

    BackHandler(enabled = isBackHandlerEnabled && !isCoveredByGlobalOverlay) {
        if (searchExpanded) {
            searchQuery = ""
            searchExpanded = false
        } else {
            onBack()
        }
    }

    // 严格按需懒加载：仅切到对应分类或展开搜索时才发起网络拉取，避免打开即发 3 路请求
    LaunchedEffect(selectedTab, selectedRecSub, searchExpanded) {
        val st = AudioEffectManager.state.value
        val needCommunity = searchExpanded ||
            (selectedTab == SoundCenterFlatTab.RECOMMENDED &&
                (selectedRecSub == RecommendedSubFilter.FEATURED || selectedRecSub == RecommendedSubFilter.COMMUNITY))
        if (needCommunity && st.communityEffects.isEmpty() && !st.loadingCommunityEffects) {
            AudioEffectManager.loadCommunityEffects(sort = st.communitySort, reset = false)
        }
        val needEarphone = searchExpanded || selectedTab == SoundCenterFlatTab.EARPHONES
        if (needEarphone && st.hotEarphoneBrands.isEmpty() && !st.loadingEarphoneCatalog) {
            AudioEffectManager.loadEarphoneCatalog(force = false)
        }
    }

    val primaryText = MaterialTheme.colorScheme.onSurface
    val adaptive = LocalConceptAdaptiveInfo.current
    val gridColumns = if (adaptive.isLargeScreenDevice) 3 else 2

    val mainTabs = remember(isEn) {
        SoundCenterFlatTab.entries.map { tab ->
            ConceptCategoryTabItem(
                key = tab.key,
                label = if (isEn) tab.labelEn else tab.labelZh,
                accentColor = tab.accent
            )
        }
    }

    val jumpToTuningTab: (Int) -> Unit = { subMode ->
        tuningSubMode = subMode.coerceIn(0, 1)
        searchQuery = ""
        searchExpanded = false
        selectedTabKey = SoundCenterFlatTab.TUNING.key
    }

    ConceptStageBackground(modifier = Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalContentColor provides primaryText) {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    SoundCenterTopBarAndStatus(
                        isEn = isEn,
                        isLargeScreen = adaptive.isLargeScreenDevice,
                        selectedTab = selectedTab,
                        mainTabs = mainTabs,
                        searchExpanded = searchExpanded,
                        searchQuery = searchQuery,
                        onBack = onBack,
                        onToggleSearch = {
                            if (searchExpanded) {
                                searchQuery = ""
                                searchExpanded = false
                            } else {
                                searchExpanded = true
                            }
                        },
                        onSearchQueryChange = { searchQuery = it },
                        onSelectTab = { selectedTabKey = it },
                        onOpenTuningTab = { jumpToTuningTab(0) }
                    )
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
                    if (searchExpanded && trimmedQuery.isNotEmpty()) {
                        SoundCenterSearchHost(
                            query = trimmedQuery,
                            columns = gridColumns,
                            onOpenTuningTab = jumpToTuningTab,
                            modifier = Modifier
                                .then(if (adaptive.isLargeScreenDevice) Modifier.widthIn(max = 960.dp) else Modifier)
                                .fillMaxSize()
                        )
                    } else {
                        val currentIdx = selectedTab.ordinal
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clipToBounds()
                                .horizontalCategorySwipe(
                                    currentIndex = currentIdx,
                                    itemCount = SoundCenterFlatTab.entries.size,
                                    onSelectIndex = { idx ->
                                        selectedTabKey = SoundCenterFlatTab.entries[idx].key
                                    },
                                    onSwipeRightAtStart = onBack
                                ),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            AnimatedContent(
                                targetState = selectedTab,
                                modifier = Modifier
                                    .then(
                                        if (adaptive.isLargeScreenDevice) Modifier.widthIn(max = 960.dp) else Modifier
                                    )
                                    .fillMaxSize(),
                                transitionSpec = {
                                    conceptCategoryContentTransition(if (targetState.ordinal >= initialState.ordinal) 1 else -1)
                                },
                                label = "soundCenterFlatTabL2"
                            ) { tab ->
                                when (tab) {
                                    SoundCenterFlatTab.RECOMMENDED -> RecommendedEffectsHost(
                                        columns = gridColumns,
                                        selectedSub = selectedRecSub,
                                        onSelectSub = { selectedRecSubKey = it.key },
                                        selectedCommunityTag = selectedCommunityTag,
                                        onSelectCommunityTag = { selectedCommunityTag = it },
                                        selectedStyleFilterKey = selectedStyleFilterKey,
                                        onSelectStyleFilter = { selectedStyleFilterKey = it },
                                        onOpenEarphonesTab = { selectedTabKey = SoundCenterFlatTab.EARPHONES.key },
                                        onCreateCustomEffect = { jumpToTuningTab(1) },
                                        onOpenTuningTab = jumpToTuningTab
                                    )
                                    SoundCenterFlatTab.EARPHONES -> EarphoneEffectsHost(
                                        columns = gridColumns,
                                        selectedBrandId = selectedEarphoneBrandId,
                                        onSelectBrandId = { selectedEarphoneBrandId = it },
                                        onOpenTuningTab = jumpToTuningTab
                                    )
                                    SoundCenterFlatTab.TUNING -> InlineSoundAndEqTuningHost(
                                        tuningSubMode = tuningSubMode,
                                        onSelectSubMode = { tuningSubMode = it }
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

/**
 * 独立顶栏与状态控制区（仅订阅顶部所需状态，避免调音滑块引起外层页面整体重组）
 */
@Composable
private fun SoundCenterTopBarAndStatus(
    isEn: Boolean,
    isLargeScreen: Boolean,
    selectedTab: SoundCenterFlatTab,
    mainTabs: List<ConceptCategoryTabItem>,
    searchExpanded: Boolean,
    searchQuery: String,
    onBack: () -> Unit,
    onToggleSearch: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSelectTab: (String) -> Unit,
    onOpenTuningTab: () -> Unit
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    val elevatedBg = conceptElevatedSurfaceColor()

    val state by AudioEffectManager.state.collectAsState()
    val usbState by UsbExclusiveAudioManager.state.collectAsState()

    // 官方音效资产下载失败提示
    LaunchedEffect(state.officialAssetError) {
        val err = state.officialAssetError ?: return@LaunchedEffect
        Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
        AudioEffectManager.clearOfficialAssetError()
    }

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .then(if (isLargeScreen) Modifier.widthIn(max = 960.dp) else Modifier)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 6.dp)
        ) {
            // L0 顶栏：返回 + 音效中心 + 按需搜索图标 + 总开关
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
                    Text(
                        text = if (isEn) "Sound Center" else "音效中心",
                        color = primaryText,
                        fontSize = 18.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (searchExpanded) ConceptPrimary.copy(alpha = 0.16f) else elevatedBg,
                        modifier = Modifier
                            .size(38.dp)
                            .softClickable(onClick = onToggleSearch)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (searchExpanded) Icons.Rounded.Close else Icons.Rounded.Search,
                                contentDescription = if (searchExpanded) "收起搜索" else "搜索音效",
                                tint = if (searchExpanded) ConceptPrimary else subText,
                                modifier = Modifier.size(19.dp)
                            )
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

            // 按需展开的轻搜索栏
            AnimatedVisibility(
                visible = searchExpanded,
                enter = expandVertically(tween(180)) + fadeIn(tween(150)),
                exit = shrinkVertically(tween(150)) + fadeOut(tween(120))
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = elevatedBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 4.dp)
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
                                    text = if (isEn) "Search effects, earphones, or custom EQ..." else "搜索内置预设、社区音效、耳机型号或自制均衡",
                                    color = subText.copy(alpha = 0.72f),
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = onSearchQueryChange,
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
                                onClick = { onSearchQueryChange("") },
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
            }

            // 顶部紧凑状态控制条：当前音效 + 一键 A/B 原声对比 + 快捷微调入口
            if (!searchExpanded) {
                Spacer(modifier = Modifier.height(6.dp))
                val isEffectRunning = state.isEnabled && !state.isAbBypassActive
                val statusAccent = when {
                    usbState.isExclusiveActive -> ConceptCyanAccent
                    state.isAbBypassActive -> ConceptAmberAccent
                    state.isEnabled -> ConceptPrimary
                    else -> subText
                }
                val sourceHint = when {
                    usbState.isExclusiveActive -> if (isEn) "USB Exclusive Bypass" else "USB 独占已自动旁路"
                    state.loadingOfficialAssetId != null -> if (isEn) "Loading official asset..." else "正在加载官方音效..."
                    state.isAbBypassActive -> if (isEn) "A/B Original Preview" else "A/B 原声对比中（松开还原）"
                    !state.isEnabled -> if (isEn) "Original Sound · Bypass" else "原声直通 · 未开启音效"
                    state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE ->
                        if (state.isSoundFieldModified) "官方音效 · 已叠加声场微调" else "官方音效"
                    state.activeSourceType == SoundEffectSourceType.CUSTOM_EQ ->
                        if (state.isSoundFieldModified) "10 段自制均衡 · 已叠加声场" else "10 段自制均衡"
                    else ->
                        if (state.isSoundFieldModified) "内置精调 · 已叠加声场微调" else "内置精调"
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = conceptFloatingCardColor(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = if (state.isEnabled) state.activeDisplayName else if (isEn) "Original Audio" else "原声直通",
                                color = primaryText,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = sourceHint,
                                color = statusAccent,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            // 一键 A/B 原声对比（非破坏性，主界面直达）
                            if (state.isEnabled && !usbState.isExclusiveActive) {
                                val abActive = state.isAbBypassActive
                                Surface(
                                    shape = RoundedCornerShape(11.dp),
                                    color = if (abActive) {
                                        ConceptAmberAccent.copy(alpha = if (isDark) 0.24f else 0.18f)
                                    } else {
                                        elevatedBg
                                    },
                                    modifier = Modifier.softCardClickable(shape = RoundedCornerShape(11.dp)) {
                                        val nextBypass = !abActive
                                        AudioEffectManager.setAbBypassActive(nextBypass)
                                        Toast.makeText(
                                            context,
                                            if (nextBypass) "A/B 对比：当前为原声直通" else "A/B 对比：已恢复「${state.activeDisplayName}」",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CompareArrows,
                                            contentDescription = "A/B 对比",
                                            tint = if (abActive) ConceptAmberAccent else primaryText.copy(alpha = 0.85f),
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (abActive) "还原音效" else "A/B 对比",
                                            color = if (abActive) ConceptAmberAccent else primaryText,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            softWrap = false,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }

                            // 处于前两栏时提供一步直达「声场与均衡」微调按钮
                            if (selectedTab != SoundCenterFlatTab.TUNING && isEffectRunning && !usbState.isExclusiveActive) {
                                Surface(
                                    shape = RoundedCornerShape(11.dp),
                                    color = ConceptPrimary.copy(alpha = if (isDark) 0.22f else 0.13f),
                                    modifier = Modifier.softCardClickable(shape = RoundedCornerShape(11.dp), onClick = onOpenTuningTab)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Tune,
                                            contentDescription = "声场微调",
                                            tint = ConceptPrimary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (isEn) "Tune" else "微调",
                                            color = ConceptPrimary,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            softWrap = false,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // USB 独占硬件旁路明确告知横幅（避免用户点击预设却听不出声音变化）
                AnimatedVisibility(
                    visible = !BuildConfig.IS_CAR_FLAVOR && usbState.isExclusiveActive,
                    enter = expandVertically(tween(180)) + fadeIn(tween(150)),
                    exit = shrinkVertically(tween(150)) + fadeOut(tween(120))
                ) {
                    val usbTint = if (usbState.activeMode == UsbExclusiveActiveMode.BIT_PERFECT_API34) {
                        ConceptMintAccent
                    } else {
                        ConceptCyanAccent
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = usbTint.copy(alpha = if (isDark) 0.18f else 0.12f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Usb,
                                    contentDescription = null,
                                    tint = usbTint,
                                    modifier = Modifier.size(17.dp)
                                )
                                Text(
                                    text = if (isEn) {
                                        "USB DAC exclusive active · software effects auto-bypassed"
                                    } else {
                                        "USB 独占输出生效中，软件音效已自动旁路（关闭后立即恢复生效）"
                                    },
                                    color = primaryText.copy(alpha = 0.90f),
                                    fontSize = 11.5.sp,
                                    lineHeight = 15.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(9.dp),
                                color = usbTint.copy(alpha = 0.22f),
                                modifier = Modifier.softCardClickable(shape = RoundedCornerShape(9.dp)) {
                                    UsbExclusiveAudioManager.setPreferenceEnabled(context, false)
                                    Toast.makeText(context, "已暂停 USB 独占并恢复软件音效", Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Text(
                                    text = if (isEn) "Disable" else "暂停独占",
                                    color = usbTint,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    softWrap = false,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 扁平 3 栏主导航（无搜索词时展示）
            if (!searchExpanded || searchQuery.isBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                ConceptSlidingCategoryTabs(
                    tabs = mainTabs,
                    selectedKey = selectedTab.key,
                    onSelectTab = onSelectTab,
                    itemSpacing = 22.dp,
                    fontSize = 14.sp,
                    indicatorWidth = 24.dp,
                    fillWidth = true,
                    scrollable = false,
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

@Composable
private fun RecommendedEffectsHost(
    columns: Int,
    selectedSub: RecommendedSubFilter,
    onSelectSub: (RecommendedSubFilter) -> Unit,
    selectedCommunityTag: String,
    onSelectCommunityTag: (String) -> Unit,
    selectedStyleFilterKey: String,
    onSelectStyleFilter: (String) -> Unit,
    onOpenEarphonesTab: () -> Unit,
    onCreateCustomEffect: () -> Unit,
    onOpenTuningTab: (Int) -> Unit
) {
    val isEn = LocalIsEnglishUi.current
    val elevatedBg = conceptElevatedSurfaceColor()
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    val state by AudioEffectManager.state.collectAsState()

    Column(modifier = Modifier.fillMaxSize()) {
        // 轻量子分区胶囊条：精选 / 社区热门 / 风格特调 / 我的
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(RecommendedSubFilter.entries, key = { it.key }) { sub ->
                val sel = selectedSub == sub
                Surface(
                    shape = RoundedCornerShape(11.dp),
                    color = if (sel) ConceptPrimary else elevatedBg,
                    modifier = Modifier.softCardClickable(shape = RoundedCornerShape(11.dp)) {
                        onSelectSub(sub)
                    }
                ) {
                    Text(
                        text = if (isEn) sub.labelEn else sub.labelZh,
                        color = if (sel) Color.White else subText,
                        fontSize = 12.sp,
                        fontWeight = if (sel) FontWeight.ExtraBold else FontWeight.SemiBold,
                        softWrap = false,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.5.dp)
                    )
                }
            }
        }

        when (selectedSub) {
            RecommendedSubFilter.FEATURED -> FeaturedEffectsTab(
                state = state,
                columns = columns,
                onSeeAllCommunity = { onSelectSub(RecommendedSubFilter.COMMUNITY) },
                onSeeAllEarphones = onOpenEarphonesTab
            )
            RecommendedSubFilter.COMMUNITY -> CommunityEffectsTab(
                state = state,
                columns = columns,
                selectedTag = selectedCommunityTag,
                onSelectTag = onSelectCommunityTag
            )
            RecommendedSubFilter.STYLES -> BuiltinStylesTab(
                state = state,
                columns = columns,
                selectedFilterKey = selectedStyleFilterKey,
                onSelectFilter = onSelectStyleFilter
            )
            RecommendedSubFilter.MINE -> MyEffectsTab(
                state = state,
                columns = columns,
                onCreateCustomEffect = onCreateCustomEffect,
                onEditCustomEffect = { onOpenTuningTab(1) }
            )
        }
    }
}

@Composable
private fun EarphoneEffectsHost(
    columns: Int,
    selectedBrandId: Int,
    onSelectBrandId: (Int) -> Unit,
    onOpenTuningTab: (Int) -> Unit
) {
    val state by AudioEffectManager.state.collectAsState()
    LaunchedEffect(state.hotEarphoneBrands) {
        if (selectedBrandId == 0 && state.hotEarphoneBrands.isNotEmpty()) {
            val first = state.hotEarphoneBrands.first()
            onSelectBrandId(first.brandId)
            AudioEffectManager.loadEarphoneBrandModels(first)
        }
    }
    EarphoneEffectsTab(
        state = state,
        columns = columns,
        selectedBrandId = selectedBrandId,
        onSelectBrand = { brand ->
            onSelectBrandId(brand.brandId)
            AudioEffectManager.loadEarphoneBrandModels(brand)
        }
    )
}

/**
 * Tab 3「声场与均衡」：零跳转直接调节，顶部明确区分「声场微调（叠加）」与「10 段参量均衡（独立自制）」
 */
@Composable
private fun InlineSoundAndEqTuningHost(
    tuningSubMode: Int,
    onSelectSubMode: (Int) -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val isEn = LocalIsEnglishUi.current
    val state by AudioEffectManager.state.collectAsState()
    val elevatedBg = conceptElevatedSurfaceColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier = Modifier.fillMaxSize()) {
        // 职责边界清晰的双段切换卡
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val fieldSelected = tuningSubMode == 0
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (fieldSelected) {
                    ConceptPrimary.copy(alpha = if (isDark) 0.22f else 0.14f)
                } else {
                    elevatedBg
                },
                modifier = Modifier
                    .weight(1f)
                    .softCardClickable(shape = RoundedCornerShape(14.dp)) { onSelectSubMode(0) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SurroundSound,
                        contentDescription = null,
                        tint = if (fieldSelected) ConceptPrimary else subText,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isEn) "Soundstage" else "声场微调",
                            color = if (fieldSelected) ConceptPrimary else primaryText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1
                        )
                        Text(
                            text = if (isEn) "Overlays active effect" else "叠加当前音效 · 不改名",
                            color = subText,
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            val peqSelected = tuningSubMode == 1
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (peqSelected) {
                    ConceptMintAccent.copy(alpha = if (isDark) 0.22f else 0.14f)
                } else {
                    elevatedBg
                },
                modifier = Modifier
                    .weight(1f)
                    .softCardClickable(shape = RoundedCornerShape(14.dp)) { onSelectSubMode(1) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Equalizer,
                        contentDescription = null,
                        tint = if (peqSelected) ConceptMintAccent else subText,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isEn) "10-Band EQ" else "10 段参量均衡",
                            color = if (peqSelected) ConceptMintAccent else primaryText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1
                        )
                        Text(
                            text = if (isEn) "Standalone custom EQ" else "独立自制 · 替代预设",
                            color = subText,
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        AnimatedContent(
            targetState = tuningSubMode,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            transitionSpec = {
                conceptCategoryContentTransition(if (targetState >= initialState) 1 else -1)
            },
            label = "soundCenterTuningSubMode"
        ) { mode ->
            if (mode == 0) {
                AcousticFieldTuningTab(state = state)
            } else {
                ProfessionalEqualizerPage(state = state)
            }
        }
    }
}

@Composable
private fun SoundCenterSearchHost(
    query: String,
    columns: Int,
    onOpenTuningTab: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by AudioEffectManager.state.collectAsState()
    SoundCenterSearchResultList(
        query = query,
        state = state,
        columns = columns,
        onEditCustomEffect = { onOpenTuningTab(1) },
        modifier = modifier
    )
}

@Composable
private fun FeaturedEffectsTab(
    state: AudioEffectState,
    columns: Int,
    onSeeAllCommunity: () -> Unit,
    onSeeAllEarphones: () -> Unit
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
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. 离线旗舰王牌前置：打开即可 0ms 零延迟一键试听
        item(key = "featured_flagship_header") {
            SectionMiniHeader(
                title = "旗舰精选 · 离线即享",
                actionLabel = "去耳机适配",
                onAction = onSeeAllEarphones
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
                                Toast.makeText(context, "正在使用「${preset.label}」，可切至「声场与均衡」微调", Toast.LENGTH_SHORT).show()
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
                                    if (isSelected) {
                                        Toast.makeText(context, "正在使用「${item.name}」，可切至「声场与均衡」调节浓度", Toast.LENGTH_SHORT).show()
                                    } else {
                                        AudioEffectManager.selectOfficialEffect(context, item)
                                    }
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
private fun CommunityEffectsTab(
    state: AudioEffectState,
    columns: Int,
    selectedTag: String,
    onSelectTag: (String) -> Unit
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
                .padding(horizontal = 16.dp, vertical = 4.dp),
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
                        color = if (sel) VipGold.copy(alpha = 0.22f) else elevatedBg,
                        modifier = Modifier.softCardClickable(shape = RoundedCornerShape(10.dp)) {
                            onSelectTag(tag)
                        }
                    ) {
                        Text(
                            text = tag,
                            color = if (sel) VipGold else subText,
                            fontSize = 11.5.sp,
                            fontWeight = if (sel) FontWeight.ExtraBold else FontWeight.SemiBold,
                            softWrap = false,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.5.dp)
                        )
                    }
                }
            }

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
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.5.dp)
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
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 96.dp),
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
                                    if (isSelected) {
                                        Toast.makeText(context, "正在使用「${item.name}」，可切至「声场与均衡」调节浓度", Toast.LENGTH_SHORT).show()
                                    } else {
                                        AudioEffectManager.selectOfficialEffect(context, item)
                                    }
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
    onSelectBrand: (OfficialEarphoneBrand) -> Unit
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
                            if (isSelected) {
                                Toast.makeText(context, "正在使用「${common.name}」", Toast.LENGTH_SHORT).show()
                            } else {
                                AudioEffectManager.selectOfficialEffect(context, common)
                            }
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
                                        if (isSelected) {
                                            Toast.makeText(context, "正在使用「${item.name}」", Toast.LENGTH_SHORT).show()
                                        } else {
                                            AudioEffectManager.selectOfficialEffect(context, item)
                                        }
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
                                if (isSelected) {
                                    Toast.makeText(context, "正在使用「${preset.label}」", Toast.LENGTH_SHORT).show()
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
}

@Composable
private fun BuiltinStylesTab(
    state: AudioEffectState,
    columns: Int,
    selectedFilterKey: String,
    onSelectFilter: (String) -> Unit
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
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(styleSubFilters) { (cat, label) ->
                val sel = selectedFilterKey == cat.key
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (sel) ConceptVioletAccent.copy(alpha = 0.22f) else elevatedBg,
                    modifier = Modifier.softCardClickable(shape = RoundedCornerShape(10.dp)) {
                        onSelectFilter(cat.key)
                    }
                ) {
                    Text(
                        text = label,
                        color = if (sel) ConceptVioletAccent else subText,
                        fontSize = 11.5.sp,
                        fontWeight = if (sel) FontWeight.ExtraBold else FontWeight.SemiBold,
                        softWrap = false,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.5.dp)
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 96.dp),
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
                                if (isSelected) {
                                    Toast.makeText(context, "正在使用「${preset.label}」，可切至「声场与均衡」微调", Toast.LENGTH_SHORT).show()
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
}

@Composable
private fun MyEffectsTab(
    state: AudioEffectState,
    columns: Int,
    onCreateCustomEffect: () -> Unit,
    onEditCustomEffect: () -> Unit
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val cardBg = conceptFloatingCardColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "mine_custom_header") {
            SectionMiniHeader(
                title = "我的自制均衡",
                actionLabel = "+ 去均衡器新建",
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
                                text = "调一套属于自己的专属均衡",
                                color = primaryText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "切至「声场与均衡 → 10 段参量均衡」拖动曲线并命名保存，即可在这里一键启用",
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
                                    if (!isSelected) {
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
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        if (isSelected) {
                                            Surface(
                                                shape = RoundedCornerShape(7.dp),
                                                color = ConceptMintAccent,
                                                modifier = Modifier.softCardClickable(shape = RoundedCornerShape(7.dp), onClick = onEditCustomEffect)
                                            ) {
                                                Text(
                                                    text = "去编辑",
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
                                    text = if (isSelected) "使用中 · 10 段自制曲线" else "10 段自制参量均衡曲线",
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
                        text = "在「社区热门」或「耳机适配」点击卡片右上角红心，即可将喜欢的官方音效收藏到这里",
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
                                if (isSelected) {
                                    Toast.makeText(context, "正在使用「${item.name}」", Toast.LENGTH_SHORT).show()
                                } else {
                                    AudioEffectManager.selectOfficialEffect(context, item)
                                }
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
    onEditCustomEffect: () -> Unit,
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
                        text = "未找到与「$query」匹配的音效，可切换至「耳机适配」或「社区热门」加载更多分类后再试",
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
                SectionMiniHeader(title = "我的自制均衡 (${matchedCustom.size})", actionLabel = null, onAction = null)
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
                            if (isSelected) {
                                onEditCustomEffect()
                            } else {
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
                        Text(if (isSelected) "使用中 · 点此编辑" else "自制均衡", color = ConceptMintAccent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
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
                                if (!isSelected) {
                                    AudioEffectManager.selectOfficialEffect(context, item)
                                }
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
                                if (!isSelected) {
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
