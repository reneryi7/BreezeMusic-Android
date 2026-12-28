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

private enum class SoundEffectMainTab(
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

private enum class EffectLibrarySubTab(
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

private val COMMUNITY_TAG_FILTERS = listOf("全部", "重低音", "环绕", "人声", "设备模拟", "趣味", "其他")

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
private fun SoundCenterConsoleTopBar(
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

    val usbState by UsbExclusiveAudioManager.state.collectAsStateWithLifecycle()

    LaunchedEffect(state.officialAssetError) {
        val err = state.officialAssetError ?: return@LaunchedEffect
        Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
        AudioEffectManager.clearOfficialAssetError()
    }

    val statusText = when {
        !BuildConfig.IS_CAR_FLAVOR && usbState.isExclusiveActive ->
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
        !BuildConfig.IS_CAR_FLAVOR && usbState.isExclusiveActive -> ConceptCyanAccent
        state.isAbBypassActive -> ConceptAmberAccent
        state.isEnabled -> ConceptPrimary
        else -> subText
    }

    val isLiveEffectActive = state.isEnabled &&
        !state.isAbBypassActive &&
        (BuildConfig.IS_CAR_FLAVOR || !usbState.isExclusiveActive) &&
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
                    if (state.isEnabled && (BuildConfig.IS_CAR_FLAVOR || !usbState.isExclusiveActive)) {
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
                expanded = !BuildConfig.IS_CAR_FLAVOR && usbState.isExclusiveActive,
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
private fun CompactAcousticSummaryStrip(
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

/**
 * 专区一：音效库（L1 灵动滑动子分类条：精选 / 内置风格 / 社区广场 / 耳机适配 / 我的 + L2 嵌套 HorizontalPager 内容区）
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EffectLibraryHost(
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
private fun FeaturedEffectsList(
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
private fun BuiltinStylesList(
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
private fun CommunityEffectsList(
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
private fun EarphoneEffectsHost(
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
private fun MyEffectsList(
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

private fun communityTagAccentColor(tag: String): Color = when (tag) {
    "重低音" -> ConceptCoralAccent
    "环绕" -> ConceptCyanAccent
    "人声" -> ConceptVioletAccent
    "设备模拟" -> ConceptAmberAccent
    "趣味" -> VipGold
    else -> ConceptPrimary
}

private fun officialEffectAccentColor(item: OfficialSoundEffectItem): Color = when {
    item.sourceCategory == OfficialEffectSourceCategory.EARPHONE_COMMON ||
        item.sourceCategory == OfficialEffectSourceCategory.EARPHONE_BRAND -> ConceptMintAccent
    item.tagName.contains("低音") -> ConceptCoralAccent
    item.tagName.contains("环绕") -> ConceptCyanAccent
    item.tagName.contains("人声") -> ConceptVioletAccent
    item.tagName.contains("设备") -> ConceptAmberAccent
    item.tagName.contains("趣味") -> VipGold
    else -> ConceptPrimary
}

@Composable
private fun QuickEffectChip(
    label: String,
    icon: ImageVector,
    accentColor: Color,
    selected: Boolean,
    onClick: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    Surface(
        shape = CircleShape,
        color = if (selected) {
            accentColor.copy(alpha = if (isDark) 0.24f else 0.16f)
        } else {
            conceptFloatingCardColor()
        },
        modifier = Modifier.softCardClickable(shape = CircleShape, onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) accentColor else accentColor.copy(alpha = 0.78f),
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                color = if (selected) accentColor else MaterialTheme.colorScheme.onSurface,
                fontSize = 12.5.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun ConsoleSectionHeader(
    title: String,
    accentColor: Color,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(width = 3.dp, height = 13.dp)
                    .clip(CircleShape)
                    .background(accentColor)
            )
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1
            )
        }
        if (!actionLabel.isNullOrBlank()) {
            Text(
                text = actionLabel,
                color = if (onAction != null) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                softWrap = false,
                maxLines = 1,
                modifier = if (onAction != null) {
                    Modifier
                        .clip(CircleShape)
                        .softClickable(onClick = onAction)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                } else Modifier
            )
        }
    }
}

/**
 * 复刻原版（`d4c1feb`）高质感流派色块预设卡片：
 * 34dp 圆角流派色块图标 + 右上「使用中」/ 声学单标签 + 粗黑标题 + 双行精炼描述。
 */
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
                            color = resolveContrastInkOnAccent(catAccent),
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

/**
 * 与原版 `ViperEffectPresetCard` 同源视觉语言的官方社区 / 耳机适配卡片：
 * 34dp 封面/品牌色块图标 + 流派专属色 + 右上「使用中」/ 收藏红心 + 粗黑标题 + 双行简述。
 */
@Composable
private fun OfficialViperEffectCard(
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
    val accent = remember(item.sourceCategory, item.tagName) { officialEffectAccentColor(item) }

    val fallbackIcon = when (item.sourceCategory) {
        OfficialEffectSourceCategory.EARPHONE_COMMON,
        OfficialEffectSourceCategory.EARPHONE_BRAND -> Icons.Rounded.Headphones
        OfficialEffectSourceCategory.COMMUNITY -> Icons.Rounded.GraphicEq
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isSelected) accent.copy(alpha = if (isDark) 0.22f else 0.15f) else cardBg,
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
                        .background(accent.copy(alpha = 0.16f)),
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
                            contentDescription = null,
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
                            shape = RoundedCornerShape(8.dp),
                            color = accent
                        ) {
                            Text(
                                text = "使用中",
                                color = resolveContrastInkOnAccent(accent),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                softWrap = false,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    } else if (item.tagName.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = accent.copy(alpha = 0.12f)
                        ) {
                            Text(
                                text = item.tagName,
                                color = accent,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                softWrap = false,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier.size(26.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .requiredSize(42.dp)
                                .clip(CircleShape)
                                .softClickable(onClick = onToggleFavorite),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = if (isFavorite) "取消收藏" else "收藏音效",
                                tint = if (isFavorite) ConceptCoralAccent else subText.copy(alpha = 0.55f),
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }

            Text(
                text = item.name,
                color = if (isSelected) accent else primaryText,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            val subtitleText = item.description.ifBlank { item.usageText }
            Text(
                text = subtitleText,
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
                shape = CircleShape,
                color = ConceptPrimary.copy(alpha = 0.14f),
                modifier = Modifier.softCardClickable(shape = CircleShape, onClick = onAction)
            ) {
                Text(
                    text = actionText,
                    color = ConceptPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                )
            }
        }
    }
}
