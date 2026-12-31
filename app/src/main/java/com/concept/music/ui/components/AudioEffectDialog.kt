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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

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

internal enum class SoundEffectMainTab(
    val index: Int,
    val key: String,
    val labelZh: String,
    val labelEn: String,
    val icon: ImageVector
) {
    EFFECT_LIBRARY(0, "library", "音效库", "Effects", Icons.Rounded.GraphicEq),
    ACOUSTIC_TUNING(1, "acoustic", "声场调音", "Spatial", Icons.Rounded.SurroundSound),
    PARAMETRIC_EQ(2, "eq", "参量均衡", "EQ", Icons.Rounded.Equalizer)
}

internal enum class EffectLibrarySubTab(
    val key: String,
    val labelZh: String,
    val labelEn: String,
    val accent: Color
) {
    FEATURED("featured", "精选", "Featured", VipGold),
    STYLES("styles", "内置风格", "Styles", ConceptCyanAccent),
    COMMUNITY("community", "社区广场", "Community", ConceptVioletAccent),
    EARPHONES("earphones", "耳机适配", "Earphones", ConceptMintAccent),
    MINE("mine", "我的", "Mine", ConceptCoralAccent)
}

internal val COMMUNITY_TAG_FILTERS = listOf("全部", "重低音", "环绕", "人声", "设备模拟", "趣味", "其他")

/**
 * 蝰蛇音效与调音台 (`ViperSoundEffectScreen`)：
 * - 回退并精修最初版（`d4c1feb`）高质感控制台骨架：简洁状态顶栏 + 精薄版四维声学实时指标条 +
 *   心流舱同源三栏弹性滑动胶囊（音效库 / 声场调音 / 参量均衡），声场与均衡回归一级直达；
 * - 完整保留全部新增生态能力：精选 / 内置风格 / 官方社区 `.irs/.vpf` / 耳机品牌型号适配 / 我的收藏与自制均衡 /
 *   全局按需搜索 / 一键原声对比 / USB 独占自动旁路提示，采用统一流派色块图标卡语言呈现。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ViperSoundEffectScreen(
    onBack: () -> Unit,
    isBackHandlerEnabled: Boolean = true
) {
    val isEn = LocalIsEnglishUi.current
    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val density = LocalDensity.current
    val tabSwitchScope = rememberCoroutineScope()

    var selectedMainTab by rememberSaveable { mutableIntStateOf(0) }
    val pagerState = rememberPagerState(
        initialPage = selectedMainTab.coerceIn(0, SoundEffectMainTab.entries.lastIndex),
        pageCount = { SoundEffectMainTab.entries.size }
    )
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { page ->
                if (selectedMainTab != page) {
                    selectedMainTab = page
                }
            }
    }
    var selectedLibrarySubKey by rememberSaveable { mutableStateOf(EffectLibrarySubTab.FEATURED.key) }
    val selectedLibrarySub = remember(selectedLibrarySubKey) {
        EffectLibrarySubTab.entries.firstOrNull { it.key == selectedLibrarySubKey }
            ?: EffectLibrarySubTab.FEATURED
    }

    var selectedCommunityTag by rememberSaveable { mutableStateOf("全部") }
    // -1 表示首位「热门耳机」官方综合热榜，>0 表示具体品牌 brandId
    var selectedEarphoneBrandId by rememberSaveable { mutableIntStateOf(-1) }

    // 退出时自动还原临时原声对比，避免忘记关闭旁路
    DisposableEffect(Unit) {
        onDispose {
            if (AudioEffectManager.state.value.isAbBypassActive) {
                AudioEffectManager.setAbBypassActive(false)
            }
        }
    }

    BackHandler(enabled = isBackHandlerEnabled && !isCoveredByGlobalOverlay, onBack = onBack)

    LaunchedEffect(Unit) {
        AudioEffectManager.refreshOnlineViperEffects()
    }

    // 严格按需懒加载在线社区与官方热门耳机目录
    LaunchedEffect(selectedMainTab, selectedLibrarySub) {
        val st = AudioEffectManager.state.value
        val needCommunity = selectedMainTab == SoundEffectMainTab.EFFECT_LIBRARY.index &&
            (selectedLibrarySub == EffectLibrarySubTab.FEATURED || selectedLibrarySub == EffectLibrarySubTab.COMMUNITY)
        if (needCommunity && st.communityEffects.isEmpty() && !st.loadingCommunityEffects) {
            AudioEffectManager.loadCommunityEffects(sort = st.communitySort, reset = false)
        }
        val needEarphone = selectedMainTab == SoundEffectMainTab.EFFECT_LIBRARY.index &&
            selectedLibrarySub == EffectLibrarySubTab.EARPHONES
        if (needEarphone && (st.hotEarphoneEffects.isEmpty() || st.hotEarphoneBrands.isEmpty()) && !st.loadingEarphoneCatalog) {
            AudioEffectManager.loadEarphoneCatalog(force = false)
        }
    }

    val state by AudioEffectManager.state.collectAsStateWithLifecycle()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val adaptive = LocalConceptAdaptiveInfo.current
    val gridColumns = if (adaptive.isLargeScreenDevice) 3 else 2

    val jumpToTab: (Int) -> Unit = { idx ->
        val target = idx.coerceIn(0, SoundEffectMainTab.entries.lastIndex)
        selectedMainTab = target
        tabSwitchScope.launch {
            if (reducedMotion) {
                pagerState.scrollToPage(target)
            } else {
                pagerState.animateScrollToPage(
                    page = target,
                    animationSpec = ConceptMotion.categoryContentSpring()
                )
            }
        }
    }

    // 首栏边缘右滑返回守卫：零离屏 FBO、零模糊 RenderEffect，仅承接 HorizontalPager 首栏未消费的右滑超距
    val latestOnBack by rememberUpdatedState(onBack)
    val edgeBackThresholdPx = remember(density) { with(density) { 72.dp.toPx() } }
    val edgeBackConnection = remember(pagerState, edgeBackThresholdPx) {
        object : NestedScrollConnection {
            private var rightOverscrollPx = 0f
            private var backTriggered = false

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source == NestedScrollSource.Drag &&
                    pagerState.currentPage == 0 &&
                    pagerState.currentPageOffsetFraction <= 0.001f
                ) {
                    if (available.x > 0f && !backTriggered) {
                        rightOverscrollPx += available.x
                        if (rightOverscrollPx >= edgeBackThresholdPx) {
                            backTriggered = true
                            rightOverscrollPx = 0f
                            latestOnBack()
                        }
                    } else if (available.x < 0f) {
                        rightOverscrollPx = 0f
                    }
                } else {
                    rightOverscrollPx = 0f
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                rightOverscrollPx = 0f
                backTriggered = false
                return Velocity.Zero
            }
        }
    }

    ConceptStageBackground(modifier = Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalContentColor provides primaryText) {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    SoundCenterConsoleTopBar(
                        state = state,
                        isEn = isEn,
                        isLargeScreen = adaptive.isLargeScreenDevice,
                        selectedMainTabProvider = { pagerState.targetPage },
                        pagerFractionProvider = {
                            (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                                .coerceIn(0f, SoundEffectMainTab.entries.lastIndex.toFloat())
                        },
                        onBack = onBack,
                        onSelectMainTab = jumpToTab
                    )
                }
            ) { innerPadding ->
                // 主三栏改用原生 HorizontalPager（纯水平矩阵滑移 + 12.dp 呼吸间距 + 胶囊 1:1 实时跟手）：
                // 彻底消除原 horizontalCategorySwipe 动态全屏模糊与 AnimatedContent 整页 fadeIn/fadeOut
                // 产生的 118 MB Skia 离屏 RenderTarget，同时获得零重影、零叠透、保留滚位的旗舰级跟手体验。
                HorizontalPager(
                    state = pagerState,
                    beyondBoundsPageCount = 0,
                    pageSpacing = 12.dp,
                    key = { it },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .clipToBounds()
                        .nestedScroll(edgeBackConnection)
                ) { page ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .conceptPagerPageMotion(
                                pagerState = pagerState,
                                page = page,
                                style = ConceptPagerMotionStyle.CONSOLE_PRECISION,
                                reducedMotion = reducedMotion
                            ),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Box(
                            modifier = Modifier
                                .then(
                                    if (adaptive.isLargeScreenDevice) Modifier.widthIn(max = 960.dp) else Modifier
                                )
                                .fillMaxSize()
                        ) {
                            when (page) {
                                SoundEffectMainTab.EFFECT_LIBRARY.index -> EffectLibraryHost(
                                    state = state,
                                    columns = gridColumns,
                                    selectedSub = selectedLibrarySub,
                                    onSelectSub = { selectedLibrarySubKey = it.key },
                                    selectedCommunityTag = selectedCommunityTag,
                                    onSelectCommunityTag = { selectedCommunityTag = it },
                                    selectedEarphoneBrandId = selectedEarphoneBrandId,
                                    onSelectEarphoneBrandId = { selectedEarphoneBrandId = it },
                                    onJumpToAcoustic = { jumpToTab(SoundEffectMainTab.ACOUSTIC_TUNING.index) },
                                    onJumpToEq = { jumpToTab(SoundEffectMainTab.PARAMETRIC_EQ.index) }
                                )
                                SoundEffectMainTab.ACOUSTIC_TUNING.index -> AcousticFieldTuningTab(
                                    state = state
                                )
                                else -> ProfessionalEqualizerPage(
                                    state = state
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 原版调音台顶栏精修版（已移除冗余搜索，极致清爽）：
 * 1. 顶部标题 + 实时当前音效副标 + 轻量 A/B 原声对比 + 总开关；
 * 2. 精薄版四维声学实时指标条（低频 / 声场 / 人声 / 谐波，常驻联动反馈当前听感分布）；
 * 3. 心流舱同源三栏弹性滑动胶囊（音效库 / 声场调音 / 参量均衡）。
 */
@Composable
internal fun SoundCenterConsoleTopBar(
    state: AudioEffectState,
    isEn: Boolean,
    isLargeScreen: Boolean,
    selectedMainTabProvider: () -> Int,
    pagerFractionProvider: (() -> Float)? = null,
    onBack: () -> Unit,
    onSelectMainTab: (Int) -> Unit
) {
    val selectedMainTab by remember(selectedMainTabProvider) {
        derivedStateOf { selectedMainTabProvider() }
    }
    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    val elevatedBg = conceptElevatedSurfaceColor()

    val usbExclusiveActive by remember {
        UsbExclusiveAudioManager.state
            .map { it.isExclusiveActive }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = UsbExclusiveAudioManager.state.value.isExclusiveActive)

    LaunchedEffect(state.officialAssetError) {
        val err = state.officialAssetError ?: return@LaunchedEffect
        Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
        AudioEffectManager.clearOfficialAssetError()
    }

    val statusText = when {
        !BuildConfig.IS_CAR_FLAVOR && usbExclusiveActive ->
            if (isEn) "USB exclusive active · bypassed" else "USB 独占输出中 · 已自动旁路"
        state.loadingOfficialAssetId != null ->
            if (isEn) "Loading effect…" else "正在加载官方音效…"
        state.isAbBypassActive ->
            if (isEn) "A/B original preview" else "原声对比中 · 临时旁路"
        !state.isEnabled ->
            if (isEn) "Bypass · Original sound" else "直通模式 · 未开启音效"
        else -> buildString {
            append(if (isEn) "Active: " else "当前音效：")
            append(state.activeDisplayName)
            if (state.isSoundFieldModified) append(if (isEn) " · Tuned" else " · 已微调")
        }
    }
    val statusColor = when {
        !BuildConfig.IS_CAR_FLAVOR && usbExclusiveActive -> ConceptCyanAccent
        state.isAbBypassActive -> ConceptAmberAccent
        state.isEnabled -> ConceptPrimary
        else -> subText
    }

    val isLiveEffectActive = state.isEnabled &&
        !state.isAbBypassActive &&
        (BuildConfig.IS_CAR_FLAVOR || !usbExclusiveActive) &&
        (state.activeSourceType != SoundEffectSourceType.BUILTIN_PRESET || state.currentPreset != EffectPreset.OFF)

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .then(if (isLargeScreen) Modifier.widthIn(max = 960.dp) else Modifier)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            // 1. 顶部标题栏 + A/B 对比 + 搜索 + DSP 总开关
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(42.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = primaryText
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 2.dp, end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    Text(
                        text = if (isEn) "EQ & Effects" else "蝰蛇音效与调音台",
                        color = primaryText,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = statusText,
                        color = statusColor,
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
                    if (state.isEnabled && (BuildConfig.IS_CAR_FLAVOR || !usbExclusiveActive)) {
                        val abActive = state.isAbBypassActive
                        Surface(
                            shape = CircleShape,
                            color = if (abActive) {
                                ConceptAmberAccent.copy(alpha = if (isDark) 0.24f else 0.18f)
                            } else {
                                elevatedBg
                            },
                            modifier = Modifier
                                .height(32.dp)
                                .softCardClickable(shape = CircleShape) {
                                    AudioEffectManager.setAbBypassActive(!abActive)
                                }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.CompareArrows,
                                    contentDescription = "原声对比",
                                    tint = if (abActive) ConceptAmberAccent else primaryText.copy(alpha = 0.8f),
                                    modifier = Modifier.size(14.5.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = if (abActive) {
                                        if (isEn) "Restore" else "还原"
                                    } else {
                                        if (isEn) "A/B" else "原声"
                                    },
                                    color = if (abActive) ConceptAmberAccent else primaryText,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    softWrap = false,
                                    maxLines = 1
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

            // 仅在 USB DAC 独占真实生效时展示单行旁路提示与快捷暂停（120Hz 零抖动展开/收起）
            ConceptSmoothCollapsible(
                expanded = !BuildConfig.IS_CAR_FLAVOR && usbExclusiveActive,
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = ConceptCyanAccent.copy(alpha = if (isDark) 0.16f else 0.11f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Usb,
                                contentDescription = null,
                                tint = ConceptCyanAccent,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (isEn) "USB exclusive active · effects paused" else "USB 独占输出中，软件音效已自动暂停",
                                color = primaryText.copy(alpha = 0.88f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = ConceptCyanAccent.copy(alpha = 0.22f),
                            modifier = Modifier.softCardClickable(shape = CircleShape) {
                                UsbExclusiveAudioManager.setPreferenceEnabled(context, false)
                                Toast.makeText(context, "已暂停 USB 独占并恢复音效", Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Text(
                                text = if (isEn) "Pause" else "暂停独占",
                                color = ConceptCyanAccent,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 2. 精薄版四维声学实时指标条（常驻于顶栏与胶囊之间，约 40dp 轻量高度）
            CompactAcousticSummaryStrip(
                state = state,
                isLiveActive = isLiveEffectActive
            )

            Spacer(modifier = Modifier.height(8.dp))

            // 3. 心流舱同源三栏弹性滑动胶囊导航栏（优先 1:1 实时跟手 HorizontalPager，无 Pager 时回退弹簧动画）
            val fallbackPillFractionState = if (pagerFractionProvider == null) {
                animateFloatAsState(
                    targetValue = selectedMainTab.toFloat(),
                    animationSpec = if (reducedMotion) {
                        tween(durationMillis = 100)
                    } else {
                        ConceptMotion.expressiveSpring(
                            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                        )
                    },
                    label = "viperTabSlidingPill"
                )
            } else {
                null
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = elevatedBg,
                contentColor = primaryText,
                modifier = Modifier.fillMaxWidth()
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp)
                ) {
                    val tabCount = SoundEffectMainTab.entries.size.coerceAtLeast(1)
                    val tabGap = 6.dp
                    val singleTabWidth = (maxWidth - tabGap * (tabCount - 1)) / tabCount

                    Box(
                        modifier = Modifier
                            .width(singleTabWidth)
                            .height(36.dp)
                            .graphicsLayer {
                                val frac = (pagerFractionProvider?.invoke()
                                    ?: fallbackPillFractionState?.value
                                    ?: selectedMainTab.toFloat())
                                    .coerceIn(0f, (tabCount - 1).toFloat())
                                val fractionalPart = abs(frac - frac.roundToInt().toFloat())
                                translationX = frac * (singleTabWidth.toPx() + tabGap.toPx())
                                scaleX = if (reducedMotion) {
                                    1f
                                } else {
                                    1f + 0.08f * kotlin.math.sin(fractionalPart * Math.PI.toFloat())
                                }
                            }
                            .clip(RoundedCornerShape(12.dp))
                            .background(ConceptPrimary)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(tabGap)
                    ) {
                        SoundEffectMainTab.entries.forEach { tab ->
                            val selected = selectedMainTab == tab.index
                            val tabTextColor by animateColorAsState(
                                targetValue = if (selected) Color.White else subText,
                                animationSpec = tween(200),
                                label = "soundMainTabTxt_${tab.index}"
                            )
                            val tabScaleState = animateFloatAsState(
                                targetValue = if (selected && !reducedMotion) 1.03f else 1f,
                                animationSpec = if (reducedMotion) {
                                    tween(durationMillis = 90)
                                } else {
                                    ConceptMotion.expressiveSpring(
                                        visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                                    )
                                },
                                label = "soundMainTabScale_${tab.index}"
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .softClickable { onSelectMainTab(tab.index) }
                                    .graphicsLayer {
                                        val s = tabScaleState.value
                                        scaleX = s
                                        scaleY = s
                                    }
                                    .padding(horizontal = 6.dp)
                            ) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = null,
                                    tint = tabTextColor,
                                    modifier = Modifier.size(15.5.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = if (isEn) tab.labelEn else tab.labelZh,
                                    color = tabTextColor,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
        }
    }
}

/**
 * 精薄版四维声学实时指标条（低频 · 声场 · 人声 · 谐波）：
 * 在紧凑的 ~40dp 卡片高度内呈现四色实时声学反馈，官方 IRS 生效时同样支持实时联动显示。
 */
@Composable
internal fun CompactAcousticSummaryStrip(
    state: AudioEffectState,
    isLiveActive: Boolean
) {
    val bassPct = if (isLiveActive) (state.bassBoostStrength / 10).coerceIn(0, 100) else 0
    val spacePct = if (isLiveActive) {
        val v = (state.virtualizerStrength / 10).coerceIn(0, 100)
        if (v == 0 && state.isOfficialIrsActive) (state.irsWetMix / 10).coerceIn(0, 100) else v
    } else 0
    val vocalPct = if (isLiveActive) (state.vocalClarityStrength / 10).coerceIn(0, 100) else 0
    val warmthPct = if (isLiveActive) (state.analogWarmthStrength / 10).coerceIn(0, 100) else 0
    val spaceLabel = if (state.isOfficialIrsActive && state.virtualizerStrength == 0) "浓度" else "声场"

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = conceptFloatingCardColor(),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AcousticMetricMiniBar(
                label = "低频",
                percent = bassPct,
                color = ConceptCoralAccent,
                modifier = Modifier.weight(1f)
            )
            AcousticMetricMiniBar(
                label = spaceLabel,
                percent = spacePct,
                color = ConceptCyanAccent,
                modifier = Modifier.weight(1f)
            )
            AcousticMetricMiniBar(
                label = "人声",
                percent = vocalPct,
                color = ConceptPrimary,
                modifier = Modifier.weight(1f)
            )
            AcousticMetricMiniBar(
                label = "谐波",
                percent = warmthPct,
                color = VipGold,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

