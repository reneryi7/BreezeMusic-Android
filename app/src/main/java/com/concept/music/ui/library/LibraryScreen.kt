package com.concept.music.ui.library

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.kugou.AuthState
import com.concept.music.data.model.*
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.DownloadShortcutBadgeState
import com.concept.music.service.FocusPodManager
import com.concept.music.service.MusicDownloadManager
import com.concept.music.ui.components.BadgeTag
import com.concept.music.ui.components.LibraryShortcutGlyph
import com.concept.music.ui.components.RefinedShortcutBadge
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.CreatePlaylistDialog
import com.concept.music.ui.components.FocusPodBottomSheet
import com.concept.music.ui.components.PlaylistGridItem
import com.concept.music.ui.components.PlaylistListItem
import com.concept.music.ui.components.VipBannerCard
import com.concept.music.ui.components.VipCenterBottomSheet
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalConceptStageBackgroundMetrics
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.categoryL2SwipeHost
import com.concept.music.ui.theme.conceptCyanAccentColor
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptGoldAccentColor
import com.concept.music.ui.theme.drawSeamlessConceptStageTopSlice
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.rememberCategoryL2SwipeController
import com.concept.music.ui.theme.rememberCategorySwitchGraphicModifier
import com.concept.music.ui.theme.rememberIsLifecycleStarted
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.theme.softRowClickable
import com.concept.music.ui.viewmodel.LibraryViewModel
import kotlinx.coroutines.launch

@Composable
private fun IsolatedLibraryDownloadShortcut(
    isVisible: Boolean,
    onOpenDownloadQueue: () -> Unit
) {
    val downloadBadgeState by MusicDownloadManager.shortcutBadgeState.collectAsStateWithLifecycle()
    val permissionState by AppPermissionManager.state.collectAsStateWithLifecycle()
    LaunchedEffect(downloadBadgeState.activeCount, downloadBadgeState.hasUnseenSessionCompletion) {
        if (downloadBadgeState.activeCount == 0 && downloadBadgeState.hasUnseenSessionCompletion) {
            kotlinx.coroutines.delay(8_000L)
            MusicDownloadManager.markDownloadQueueViewed()
        }
    }
    val showDownloadShortcut = permissionState.musicDownloadEnabled &&
        (downloadBadgeState.activeCount > 0 || downloadBadgeState.hasUnseenSessionCompletion)
    AnimatedVisibility(
        visible = showDownloadShortcut,
        enter = fadeIn(tween(220)) +
            expandHorizontally(
                expandFrom = Alignment.End,
                animationSpec = ConceptMotion.spatialSheetSpring()
            ) +
            scaleIn(initialScale = 0.86f, animationSpec = ConceptMotion.spatialSheetSpring()),
        exit = fadeOut(tween(180)) +
            shrinkHorizontally(
                shrinkTowards = Alignment.End,
                animationSpec = ConceptMotion.spatialSheetExitSpring()
            ) +
            scaleOut(targetScale = 0.86f, animationSpec = ConceptMotion.spatialSheetExitSpring())
    ) {
        DynamicDownloadQueueShortcutButton(
            state = downloadBadgeState,
            isVisible = isVisible,
            onClick = {
                MusicDownloadManager.markDownloadQueueViewed()
                onOpenDownloadQueue()
            }
        )
    }
}

/**
 * 酷狗概念版第三方 - 我的页
 * - 将用户头像账号信息与「听歌等级与累计时长」深度融合为一张立体饱满的一体式数字身份名片卡
 * - 集成「概念胶囊工作台 · Focus Pod」（心流番茄钟 × 4路白噪音混音 × 心流场景伴音）
 * - 移除收藏歌单列表项多余的「已收藏」按钮（收藏/取消收藏统一在歌单独立详情页内操作）
 * - 将「自建 / 收藏 / 关注 / 已购」标题切换时下方内容的动画统一为与搜索结果页、新歌速递独立页面一致的 `conceptCategoryContentTransition` + `horizontalCategorySwipe` 效果，并保留左右横滑切换功能
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onLogin: () -> Unit,
    onAccounts: () -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onOpenSearch: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenDownloadQueue: () -> Unit = {},
    onOpenVipCenter: (() -> Unit)? = null,
    onOpenArtist: (String) -> Unit = {},
    onOpenAlbum: (String) -> Unit = {},
    onPlaySong: (Song, List<Song>) -> Unit = { _, _ -> },
    onOpenCloudDisk: () -> Unit = {},
    onOpenListenRank: () -> Unit = {},
    onOpenPlaylistSortSheet: ((Boolean) -> Unit)? = null,
    isOverlayOpen: Boolean = false,
    onSubSheetOpenChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    LaunchedEffect(viewModel) {
        viewModel.ensureLibraryHydrated()
    }
    val coroutineScope = rememberCoroutineScope()
    val isDark = LocalIsDarkTheme.current
    val adaptiveInfo = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
    val isTabletStandalonePortrait = adaptiveInfo.isLargeScreenDevice &&
        adaptiveInfo.navigationMode != com.concept.music.ui.theme.ConceptNavigationMode.DUAL_PANE_HOME
    val account by viewModel.accountState.collectAsStateWithLifecycle()
    val vip by viewModel.vipState.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val customCoverOverrides by viewModel.customCoverOverrides.collectAsStateWithLifecycle()
    val userGrade by viewModel.userGrade.collectAsStateWithLifecycle()
    val isGradeSyncing by viewModel.isGradeSyncing.collectAsStateWithLifecycle()
    val libraryLoading by viewModel.libraryLoading.collectAsStateWithLifecycle()
    val followedArtists by viewModel.followedArtists.collectAsStateWithLifecycle()
    val followedArtistsLoading by viewModel.followedArtistsLoading.collectAsStateWithLifecycle()
    val purchasedSongs by viewModel.purchasedSongs.collectAsStateWithLifecycle()
    val purchasedAlbums by viewModel.purchasedAlbums.collectAsStateWithLifecycle()
    val purchasedAssetsLoading by viewModel.purchasedAssetsLoading.collectAsStateWithLifecycle()
    val cloudDiskSummary by viewModel.cloudDiskSummary.collectAsStateWithLifecycle()
    val localSummary by viewModel.localSummary.collectAsStateWithLifecycle()
    val localListenTotalCount by viewModel.totalListenPlayCount.collectAsStateWithLifecycle()

    val selectedTab by viewModel.selectedAssetTab.collectAsStateWithLifecycle()
    val isGridView by viewModel.isGridView.collectAsStateWithLifecycle()

    val myPlaylists = remember(playlists, customCoverOverrides) {
        playlists.filter { it.isCreatedByMe && !it.isLiked && !it.isDefaultCollect }.map { pl ->
            val effectiveCover = viewModel.resolveEffectivePlaylistCover(
                playlist = pl,
                fallbackSongCover = "",
                overrides = customCoverOverrides
            )
            if (effectiveCover.isNotBlank() && effectiveCover != pl.coverUrl) {
                pl.copy(coverUrl = effectiveCover)
            } else {
                pl
            }
        }
    }
    val favoritePlaylists = remember(playlists) { playlists.filter { it.isFavorite && !it.isDefaultCollect } }
    val likedPlaylist = remember(playlists) { playlists.firstOrNull { it.isLiked } }
    val recentHistorySongs by viewModel.recentHistorySongs.collectAsStateWithLifecycle()
    val historyCount = recentHistorySongs.size

    var showCreateDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var isImporting by remember { mutableStateOf(false) }
    var importPlaylistName by remember { mutableStateOf("") }
    var importRawText by remember { mutableStateOf("") }
    var showVipCenterSheet by remember { mutableStateOf(false) }
    var showFocusPodSheet by remember { mutableStateOf(false) }
    var playlistSortTargetTab by remember { mutableStateOf<Int?>(null) }
    var showAssetToolsMenu by remember { mutableStateOf(false) }
    var isLibrarySubSheetDismissing by remember { mutableStateOf(false) }

    LaunchedEffect(isOverlayOpen) {
        if (isOverlayOpen) {
            showFocusPodSheet = false
            showVipCenterSheet = false
            playlistSortTargetTab = null
            isLibrarySubSheetDismissing = false
        }
    }

    LaunchedEffect(showFocusPodSheet, showVipCenterSheet, playlistSortTargetTab) {
        if (showFocusPodSheet || showVipCenterSheet || playlistSortTargetTab != null) {
            isLibrarySubSheetDismissing = false
        }
    }

    val anyLibrarySubSheetOpen = (showFocusPodSheet || showVipCenterSheet || playlistSortTargetTab != null) && !isOverlayOpen && !isLibrarySubSheetDismissing
    LaunchedEffect(anyLibrarySubSheetOpen) {
        onSubSheetOpenChanged(anyLibrarySubSheetOpen)
    }
    DisposableEffect(Unit) {
        onDispose { onSubSheetOpenChanged(false) }
    }

    val listState = rememberLazyListState()
    val pullRefreshState = rememberPullToRefreshState()

    LaunchedEffect(pullRefreshState.isRefreshing) {
        if (pullRefreshState.isRefreshing) {
            viewModel.refreshMusicLibrary()
            viewModel.refreshFollowedArtists(force = true)
            viewModel.refreshPurchasedAssets(force = true)
            viewModel.refreshAccount()
            viewModel.refreshGradeInfo()
            kotlinx.coroutines.delay(600L)
            if (!libraryLoading) {
                pullRefreshState.endRefresh()
            }
        }
    }
    LaunchedEffect(libraryLoading) {
        if (!libraryLoading && pullRefreshState.isRefreshing) {
            pullRefreshState.endRefresh()
        }
    }

    // 关键 120fps 性能优化：不在 LibraryScreen 根组合作用域直接解包读取 scrollFraction，
    // 而是将 scrollFractionState 传入顶栏的 drawBehind 与 graphicsLayer 闭包中仅在绘制期读取，
    // 使「我的」页上下滑动全程触发 0 次整屏重组与 0 次 Layout 重排！
    val scrollFractionState = remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) {
                1f
            } else {
                val offset = listState.firstVisibleItemScrollOffset.toFloat()
                (offset / 140f).coerceIn(0f, 1f)
            }
        }
    }

    val profile = account.profile
    val isLoggedIn = account.auth == AuthState.READY
    val elevatedColor = conceptElevatedSurfaceColor()

    LaunchedEffect(isLoggedIn, account.currentId) {
        if (isLoggedIn) {
            if (followedArtists.isEmpty() && !followedArtistsLoading) {
                viewModel.refreshFollowedArtists()
            }
            if (purchasedSongs.isEmpty() && purchasedAlbums.isEmpty() && !purchasedAssetsLoading) {
                viewModel.refreshPurchasedAssets()
            }
        }
    }

    LaunchedEffect(isLoggedIn, account.currentId, isOverlayOpen) {
        if (isLoggedIn && !isOverlayOpen) {
            com.concept.music.data.vip.ListeningGradeManager.syncIfStale(minIntervalMs = 120_000L)
        }
    }

    val switchAssetTab: (Int) -> Unit = { idx ->
        val clamped = idx.coerceIn(0, 3)
        viewModel.setSelectedAssetTab(clamped)
        if (clamped == 2 && isLoggedIn && followedArtists.isEmpty() && !followedArtistsLoading) {
            viewModel.refreshFollowedArtists()
        } else if (clamped == 3 && isLoggedIn && purchasedSongs.isEmpty() && purchasedAlbums.isEmpty() && !purchasedAssetsLoading) {
            viewModel.refreshPurchasedAssets()
        }
    }

    ConceptStageBackground(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(pullRefreshState.nestedScrollConnection)
    ) {
        val horizontalPad = if (isTabletStandalonePortrait) adaptiveInfo.horizontalContentPadding else 16.dp
        val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val libraryReducedMotion = LocalReducedMotionEnabled.current
        val libraryL2SwipeController = rememberCategoryL2SwipeController()
        val libraryTabAnimMod = rememberCategorySwitchGraphicModifier(selectedIndex = selectedTab)
        val libraryAssetItemMod = libraryL2SwipeController
            .l2ContentVisualModifier(libraryReducedMotion)
            .then(libraryTabAnimMod)
        val currentDisplayPlaylists = if (selectedTab == 0) myPlaylists else favoritePlaylists
        val chunkedDisplayPlaylists = remember(currentDisplayPlaylists) { currentDisplayPlaylists.chunked(2) }
        val allPurchasedSongs = remember(purchasedSongs) { purchasedSongs.mapNotNull { it.song } }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .widthIn(max = if (isTabletStandalonePortrait) 920.dp else 860.dp)
                .align(Alignment.TopCenter)
                .fillMaxSize()
                .clipToBounds()
                .categoryL2SwipeHost(
                    controller = libraryL2SwipeController,
                    currentIndex = selectedTab,
                    itemCount = 4,
                    onSelectIndex = { nextIdx -> switchAssetTab(nextIdx) }
                ),
            contentPadding = PaddingValues(
                start = horizontalPad,
                end = horizontalPad,
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 60.dp,
                // 手机端悬浮播放条顶边位于 navBarBottom + 128dp (底栏 60dp 避让 + 10dp 间隙 + 58dp 播放条高)，预留 20dp 呼吸空间彻底避免遮挡歌手/歌单末项；
                // 平板端悬浮播放条位于 navBarBottom + 68dp，预留充裕留白与发现页视觉统一。
                bottom = navBarBottomPadding + if (adaptiveInfo.isLargeScreenDevice) 124.dp else 148.dp
            )
        ) {
            // 1. 头像账号与听歌等级时长一体式数字名片（去嵌套盒子化，视觉通透开阔）
            item(key = "lib_profile_card", contentType = "lib_profile_card") {
                UnifiedProfileAndGradeCard(
                    profile = profile,
                    isLoggedIn = isLoggedIn,
                    isVip = vip.snapshot.isVip,
                    userGrade = userGrade,
                    isGradeSyncing = isGradeSyncing,
                    onAccountAction = { if (isLoggedIn) onAccounts() else onLogin() },
                    onSyncGrade = {
                        viewModel.refreshGradeInfo { _, msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                )
                Spacer(modifier = Modifier.height(14.dp))
            }

            // 2. VIP 概念版领取入口
            item(key = "lib_vip_banner", contentType = "lib_vip_banner") {
                VipBannerCard(
                    state = vip,
                    loggedIn = isLoggedIn,
                    onClick = { if (onOpenVipCenter != null) onOpenVipCenter() else showVipCenterSheet = true },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(14.dp))
            }

            // 3. 紧凑 2×2 核心快捷入口网格（我喜欢的音乐 / 最近播放 / 音乐云盘 / 听歌排行），释放首屏给歌单资产
            item(key = "lib_shortcuts", contentType = "lib_shortcuts") {
                val isEn = com.concept.music.util.LocalIsEnglishUi.current
                val cyanAccent = conceptCyanAccentColor()
                val goldAccent = conceptGoldAccentColor()
                val likeGradient = if (isDark) {
                    listOf(Color(0xFF2B1822), Color(0xFF191724))
                } else {
                    listOf(Color(0xFFFFE8EE), Color(0xFFFFF4F7))
                }
                val historyGradient = if (isDark) {
                    listOf(Color(0xFF132638), Color(0xFF151926))
                } else {
                    listOf(Color(0xFFE3F2FF), Color(0xFFF1F8FF))
                }
                val cloudGradient = if (isDark) {
                    listOf(Color(0xFF11292C), Color(0xFF141B29))
                } else {
                    listOf(Color(0xFFE0F7F4), Color(0xFFF0FBFA))
                }
                val rankGradient = if (isDark) {
                    listOf(Color(0xFF292114), Color(0xFF171A27))
                } else {
                    listOf(Color(0xFFFFF3DF), Color(0xFFFFFAF0))
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        MediaShortcutCard(
                            title = if (isEn) "Liked" else "我喜欢",
                            subtitle = if (isEn) "${likedPlaylist?.trackCount ?: 0} tracks" else "${likedPlaylist?.trackCount ?: 0} 首歌曲",
                            glyph = LibraryShortcutGlyph.FAVORITE,
                            iconTint = ConceptCoralAccent,
                            gradientColors = likeGradient,
                            onClick = { onOpenPlaylist("like") },
                            modifier = Modifier.weight(1f)
                        )
                        MediaShortcutCard(
                            title = if (isEn) "Recent" else "最近播放",
                            subtitle = if (isEn) "$historyCount played" else "$historyCount 首记录",
                            glyph = LibraryShortcutGlyph.HISTORY,
                            iconTint = ConceptPrimary,
                            gradientColors = historyGradient,
                            onClick = { onOpenPlaylist("history") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val localAndCloudSubtitle = if (isEn) {
                            when {
                                localSummary.totalCount > 0 && cloudDiskSummary.totalCount > 0 ->
                                    "${localSummary.totalCount} local · ${cloudDiskSummary.totalCount} cloud"
                                localSummary.totalCount > 0 -> "${localSummary.totalCount} local"
                                cloudDiskSummary.totalCount > 0 -> "${cloudDiskSummary.totalCount} cloud"
                                else -> "Local & Cloud"
                            }
                        } else {
                            when {
                                localSummary.totalCount > 0 && cloudDiskSummary.totalCount > 0 ->
                                    "本地 ${localSummary.totalCount} 首 · 云盘 ${cloudDiskSummary.totalCount} 首"
                                localSummary.totalCount > 0 ->
                                    "本地 ${localSummary.totalCount} 首 · 离线畅听"
                                cloudDiskSummary.totalCount > 0 ->
                                    "云盘 ${cloudDiskSummary.totalCount} 首 · 本地导入"
                                else -> "本地导入 · 音乐云盘"
                            }
                        }
                        MediaShortcutCard(
                            title = if (isEn) "Cloud" else "本地/云盘",
                            subtitle = localAndCloudSubtitle,
                            glyph = LibraryShortcutGlyph.CLOUD_DISK,
                            iconTint = cyanAccent,
                            gradientColors = cloudGradient,
                            onClick = { onOpenCloudDisk() },
                            modifier = Modifier.weight(1f)
                        )
                        MediaShortcutCard(
                            title = if (isEn) "Charts" else "听歌排行",
                            subtitle = if (isEn) {
                                if (localListenTotalCount > 0) "$localListenTotalCount plays" else ""
                            } else {
                                if (localListenTotalCount > 0) "累计播放 $localListenTotalCount 次" else "微风本机听歌统计"
                            },
                            glyph = LibraryShortcutGlyph.LISTEN_RANK,
                            iconTint = goldAccent,
                            gradientColors = rankGradient,
                            onClick = onOpenListenRank,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // 4. 概念胶囊工作台 · Focus Pod（独立订阅 FocusPodManager.state，避免 1Hz 专注倒计时重组整个我的页）
            item(key = "lib_focus_pod", contentType = "lib_focus_pod") {
                val focusPodState by FocusPodManager.state.collectAsStateWithLifecycle()
                val podActive = focusPodState.isRunning || focusPodState.activeTracks.isNotEmpty()
                val podAccent = if (isDark) Color(0xFF9688FF) else ConceptVioletAccent
                val podBrush = if (isDark) {
                    Brush.linearGradient(listOf(Color(0xFF1A1E36), Color(0xFF121829)))
                } else {
                    Brush.linearGradient(listOf(Color(0xFFEEEBFF), Color(0xFFEAF4FF)))
                }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.Transparent,
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .softCardClickable(shape = RoundedCornerShape(20.dp)) { showFocusPodSheet = true }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(podBrush)
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RefinedShortcutBadge(
                            glyph = LibraryShortcutGlyph.FOCUS_POD,
                            accentColor = podAccent,
                            size = 40.dp
                        )

                        Spacer(modifier = Modifier.width(12.dp))

                        val isEn = com.concept.music.util.LocalIsEnglishUi.current
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = if (isEn) "Focus Pod" else "概念胶囊 · Focus Pod",
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (focusPodState.isRunning) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (isEn) focusPodState.formattedRemaining else "专注 ${focusPodState.formattedRemaining}",
                                        color = podAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                                    )
                                }
                            }
                            if (!isEn || focusPodState.activeTracks.isNotEmpty()) {
                                Text(
                                    text = if (focusPodState.activeTracks.isNotEmpty()) {
                                        if (isEn) "${focusPodState.activeTracks.size} ambient active" else "正在混音 ${focusPodState.activeTracks.size} 路环境音"
                                    } else {
                                        "专注定时与环境伴音舱"
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.sp
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(6.dp))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (isEn) {
                                    if (podActive) "Open" else "Start"
                                } else {
                                    if (podActive) "控制台" else "开启心流"
                                },
                                color = podAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = podAccent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

            // 5. 开放式极简音乐资产导航栏（右侧收敛为「+」与「更多」，保障 38dp+ 热区且不挤压 Tab）
            item(key = "lib_asset_tabs", contentType = "lib_asset_tabs") {
                val isEn = com.concept.music.util.LocalIsEnglishUi.current
                val assetTabs = listOf(
                    ConceptCategoryTabItem("0", if (isEn) "Created" else "自建", myPlaylists.size.toString(), ConceptPrimary),
                    ConceptCategoryTabItem("1", if (isEn) "Saved" else "收藏", favoritePlaylists.size.toString(), ConceptCoralAccent),
                    ConceptCategoryTabItem("2", if (isEn) "Artists" else "关注", followedArtists.size.toString(), ConceptMintAccent),
                    ConceptCategoryTabItem("3", if (isEn) "Purchased" else "已购", (purchasedSongs.size + purchasedAlbums.size).toString(), conceptGoldAccentColor())
                )

                Column(modifier = Modifier.fillMaxWidth()) {
                    ConceptSlidingCategoryTabs(
                        tabs = assetTabs,
                        selectedKey = selectedTab.toString(),
                        onSelectTab = { keyStr ->
                            val idx = keyStr.toIntOrNull() ?: 0
                            switchAssetTab(idx)
                        },
                        itemSpacing = 18.dp,
                        fontSize = 15.sp,
                        indicatorWidth = 20.dp,
                        scrollable = true,
                        swipePreviewOffsetProvider = { libraryL2SwipeController.swipePreviewDelta() },
                        trailingContent = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.padding(bottom = 1.dp)
                            ) {
                                if (selectedTab == 0) {
                                    IconButton(
                                        onClick = {
                                            if (account.currentId == null) {
                                                Toast.makeText(context, "请先登录酷狗账号", Toast.LENGTH_SHORT).show()
                                                onLogin()
                                            } else {
                                                showCreateDialog = true
                                            }
                                        },
                                        modifier = Modifier.size(44.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Add,
                                            contentDescription = "新建歌单",
                                            tint = ConceptPrimary,
                                            modifier = Modifier.size(21.dp)
                                        )
                                    }
                                }
                                if (selectedTab == 0 || selectedTab == 1) {
                                    val sortableCount = if (selectedTab == 0) myPlaylists.count { !it.isPureLocalPlaylist } else favoritePlaylists.size
                                    Box {
                                        IconButton(
                                            onClick = { showAssetToolsMenu = true },
                                            modifier = Modifier.size(44.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.MoreVert,
                                                contentDescription = "歌单管理选项",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                        com.concept.music.ui.components.ConceptAnchoredPopup(
                                            expanded = showAssetToolsMenu,
                                            onDismissRequest = { showAssetToolsMenu = false },
                                            width = if (isEn) 224.dp else 186.dp,
                                            alignment = Alignment.TopEnd,
                                            anchorOffsetY = 40.dp,
                                            cornerRadius = 18.dp
                                        ) { requestAnimatedDismiss ->
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                                verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                if (selectedTab == 0) {
                                                    com.concept.music.ui.components.ConceptPopupMenuItemRow(
                                                        text = if (isEn) "Import Playlist" else "导入外部歌单",
                                                        icon = Icons.Rounded.FileUpload,
                                                        onClick = {
                                                            requestAnimatedDismiss { showImportDialog = true }
                                                        }
                                                    )
                                                }
                                                if (sortableCount >= 2 && isLoggedIn) {
                                                    com.concept.music.ui.components.ConceptPopupMenuItemRow(
                                                        text = if (isEn) "Sort Playlists" else "调整歌单云端排序",
                                                        icon = Icons.Rounded.SwapVert,
                                                        onClick = {
                                                            val isCreated = selectedTab == 0
                                                            val tabSnapshot = selectedTab
                                                            requestAnimatedDismiss {
                                                                if (onOpenPlaylistSortSheet != null) {
                                                                    onOpenPlaylistSortSheet(isCreated)
                                                                } else {
                                                                    playlistSortTargetTab = tabSnapshot
                                                                }
                                                            }
                                                        }
                                                    )
                                                }
                                                @Suppress("DEPRECATION")
                                                com.concept.music.ui.components.ConceptPopupMenuItemRow(
                                                    text = if (isEn) {
                                                        if (isGridView) "List View" else "Grid View"
                                                    } else {
                                                        if (isGridView) "切换为列表视图" else "切换为网格视图"
                                                    },
                                                    icon = if (isGridView) Icons.Rounded.ViewList else Icons.Rounded.GridView,
                                                    onClick = {
                                                        requestAnimatedDismiss { viewModel.toggleGridView() }
                                                    }
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    var assetRefreshSpin by remember { mutableIntStateOf(0) }
                                    IconButton(
                                        onClick = {
                                            assetRefreshSpin += 1
                                            if (selectedTab == 2) {
                                                viewModel.refreshFollowedArtists(force = true)
                                            } else if (selectedTab == 3) {
                                                viewModel.refreshPurchasedAssets(force = true)
                                            }
                                        },
                                        modifier = Modifier.size(44.dp)
                                    ) {
                                        ConceptFluidRefreshIcon(
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            isRefreshing = when (selectedTab) {
                                                2 -> followedArtistsLoading
                                                3 -> purchasedAssetsLoading
                                                else -> libraryLoading
                                            },
                                            spinTrigger = assetRefreshSpin,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                            }
                        }
                    )

                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                        modifier = libraryL2SwipeController.markL1BoundaryBottom()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }

            // 6. 开放式无框音乐资产真懒加载内容流 (自建歌单 / 收藏歌单 / 关注歌手 / 已购资产)
            // 全部拆回 LazyColumn 顶级 itemsIndexed 懒加载，仅组合可见区条目，配合 L2 categoryL2SwipeHost + rememberCategorySwitchGraphicModifier 根治「发现→我的」切页卡顿
            when (selectedTab) {
                0, 1 -> {
                    if (currentDisplayPlaylists.isEmpty()) {
                        item(key = "lib_empty_pl_$selectedTab", contentType = "lib_empty_state") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(libraryAssetItemMod)
                                    .padding(vertical = 40.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = if (selectedTab == 0) {
                                        com.concept.music.util.breezeText("暂未创建自定义歌单", "No playlists yet")
                                    } else {
                                        com.concept.music.util.breezeText("暂无收藏的歌单", "No saved playlists")
                                    },
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                )
                                if (selectedTab == 0) {
                                    Spacer(modifier = Modifier.height(14.dp))
                                    TextButton(onClick = {
                                        if (account.currentId == null) {
                                            Toast.makeText(context, com.concept.music.util.AppLanguageManager.text("请先登录酷狗账号", "Please sign in first"), Toast.LENGTH_SHORT).show()
                                            onLogin()
                                        } else {
                                            showCreateDialog = true
                                        }
                                    }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Add,
                                            contentDescription = null,
                                            tint = ConceptPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            com.concept.music.util.breezeText("新建歌单", "New Playlist"),
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = ConceptPrimary
                                        )
                                    }
                                }
                            }
                        }
                    } else if (!isGridView) {
                        itemsIndexed(
                            items = currentDisplayPlaylists,
                            key = { idx, pl -> "lib_pl_${selectedTab}_${pl.id}_${pl.globalCollectionId}_$idx" },
                            contentType = { _, _ -> "lib_playlist_row" }
                        ) { idx, pl ->
                            val targetNavId = pl.id.ifBlank { pl.globalCollectionId.ifBlank { pl.listCreateGid } }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(libraryAssetItemMod)
                            ) {
                                PlaylistListItem(
                                    playlist = pl,
                                    showBottomDivider = idx < currentDisplayPlaylists.lastIndex,
                                    onClick = { if (targetNavId.isNotBlank()) onOpenPlaylist(targetNavId) }
                                )
                            }
                        }
                    } else {
                        itemsIndexed(
                            items = chunkedDisplayPlaylists,
                            key = { idx, rowItems -> "lib_pl_grid_${selectedTab}_${rowItems.first().id}_$idx" },
                            contentType = { _, _ -> "lib_playlist_grid_row" }
                        ) { _, rowItems ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(libraryAssetItemMod)
                                    .padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                rowItems.forEach { pl ->
                                    val targetNavId = pl.id.ifBlank { pl.globalCollectionId.ifBlank { pl.listCreateGid } }
                                    PlaylistGridItem(
                                        playlist = pl,
                                        onClick = { if (targetNavId.isNotBlank()) onOpenPlaylist(targetNavId) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (rowItems.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
                2 -> {
                    if (followedArtists.isEmpty()) {
                        item(key = "lib_empty_artists", contentType = "lib_empty_state") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(libraryAssetItemMod)
                                    .padding(vertical = 40.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (isLoggedIn && followedArtistsLoading) {
                                    CircularProgressIndicator(
                                        color = ConceptMintAccent,
                                        strokeWidth = 2.4.dp,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        text = "正在同步关注的歌手...",
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    )
                                } else {
                                    Text(
                                        text = if (isLoggedIn) {
                                            com.concept.music.util.breezeText("暂未获取到已关注的歌手", "No followed artists")
                                        } else {
                                            com.concept.music.util.breezeText("请先登录同步关注的歌手", "Sign in to sync artists")
                                        },
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    )
                                    if (isLoggedIn) {
                                        Spacer(modifier = Modifier.height(10.dp))
                                        var followSyncSpin by remember { mutableIntStateOf(0) }
                                        TextButton(onClick = {
                                            followSyncSpin += 1
                                            viewModel.refreshFollowedArtists(force = true)
                                        }) {
                                            ConceptFluidRefreshIcon(
                                                tint = ConceptMintAccent,
                                                isRefreshing = followedArtistsLoading || libraryLoading,
                                                spinTrigger = followSyncSpin,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(com.concept.music.util.breezeText("重新同步", "Sync"), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ConceptMintAccent)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        itemsIndexed(
                            items = followedArtists,
                            key = { idx, artist -> "lib_artist_${artist.id}_$idx" },
                            contentType = { _, _ -> "lib_artist_row" }
                        ) { idx, artist ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(libraryAssetItemMod)
                                    .softRowClickable {
                                        if (artist.id.isNotBlank()) onOpenArtist(artist.id)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 10.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val artistAvatarModel = rememberOptimizedAsyncImageModel(rawUrl = artist.avatarUrl, sizePx = 156, targetCdnSize = "150")
                                    if (artistAvatarModel != null) {
                                        AsyncImage(
                                            model = artistAvatarModel,
                                            contentDescription = artist.name,
                                            contentScale = ContentScale.Crop,
                                            filterQuality = FilterQuality.Low,
                                            modifier = Modifier
                                                .size(54.dp)
                                                .clip(CircleShape)
                                                .background(elevatedColor)
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .size(54.dp)
                                                .clip(CircleShape)
                                                .background(ConceptMintAccent.copy(alpha = 0.16f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Person,
                                                contentDescription = null,
                                                tint = ConceptMintAccent,
                                                modifier = Modifier.size(26.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(14.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = artist.name,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val subText = buildList {
                                            if (artist.songCount > 0) add("单曲 ${artist.songCount} 首")
                                            if (artist.fansCount > 0) add("粉丝 ${artist.fansCount}")
                                        }.joinToString(" · ").ifBlank { "已关注歌手" }
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                modifier = Modifier
                                                    .size(5.dp)
                                                    .clip(CircleShape)
                                                    .background(ConceptMintAccent)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = subText,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 12.sp
                                            )
                                        }
                                    }
                                    Icon(
                                        imageVector = Icons.Rounded.ChevronRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                if (idx < followedArtists.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 72.dp, end = 4.dp),
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
                                    )
                                }
                            }
                        }
                    }
                }
                3 -> {
                    // 已购专辑与单曲真懒加载列表（无外框开放式行排版 + 琥珀金点缀）
                    if (purchasedAlbums.isEmpty() && purchasedSongs.isEmpty()) {
                        item(key = "lib_empty_purchased", contentType = "lib_empty_state") {
                            val goldAccent = conceptGoldAccentColor()
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(libraryAssetItemMod)
                                    .padding(vertical = 40.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (isLoggedIn && purchasedAssetsLoading) {
                                    CircularProgressIndicator(
                                        color = goldAccent,
                                        strokeWidth = 2.4.dp,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        text = com.concept.music.util.breezeText("正在同步已购音乐资产...", "Syncing purchased items..."),
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    )
                                } else {
                                    Text(
                                        text = if (isLoggedIn) {
                                            com.concept.music.util.breezeText("暂无已购数字专辑或单曲", "No purchased items")
                                        } else {
                                            com.concept.music.util.breezeText("请先登录同步已购音乐资产", "Sign in to view purchases")
                                        },
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    )
                                    if (isLoggedIn) {
                                        Spacer(modifier = Modifier.height(10.dp))
                                        var purchasedSyncSpin by remember { mutableIntStateOf(0) }
                                        TextButton(onClick = {
                                            purchasedSyncSpin += 1
                                            viewModel.refreshPurchasedAssets(force = true)
                                        }) {
                                            ConceptFluidRefreshIcon(
                                                tint = goldAccent,
                                                isRefreshing = purchasedAssetsLoading,
                                                spinTrigger = purchasedSyncSpin,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                com.concept.music.util.breezeText("重新同步", "Sync"),
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = goldAccent
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        if (purchasedAlbums.isNotEmpty()) {
                            item(key = "lib_purchased_albums_header", contentType = "lib_section_header") {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(libraryAssetItemMod)
                                        .padding(top = 8.dp, bottom = 4.dp, start = 4.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(3.dp)
                                            .height(13.dp)
                                            .clip(CircleShape)
                                            .background(VipGold)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "数字专辑 · ${purchasedAlbums.size}",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            itemsIndexed(
                                items = purchasedAlbums,
                                key = { idx, album -> "lib_purchased_album_${album.albumId}_$idx" },
                                contentType = { _, _ -> "lib_purchased_album_row" }
                            ) { idx, album ->
                                val albumThumbModel = rememberOptimizedAsyncImageModel(rawUrl = album.coverUrl, sizePx = 156, targetCdnSize = "150")
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(libraryAssetItemMod)
                                        .softRowClickable {
                                            if (album.albumId.isNotBlank()) onOpenAlbum(album.albumId)
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 10.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        AsyncImage(
                                            model = albumThumbModel ?: album.coverUrl,
                                            contentDescription = album.albumName,
                                            contentScale = ContentScale.Crop,
                                            filterQuality = FilterQuality.Low,
                                            modifier = Modifier
                                                .size(56.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(elevatedColor)
                                        )
                                        Spacer(modifier = Modifier.width(14.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = album.albumName,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 15.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(3.dp))
                                            val countSuffix = if (album.songCount > 0) " · ${album.songCount} 首" else ""
                                            Text(
                                                text = "${album.singerName}$countSuffix",
                                                color = if (isDark) VipGold else Color(0xFFB87900),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.Rounded.ChevronRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    if (idx < purchasedAlbums.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(start = 74.dp, end = 4.dp),
                                            thickness = 0.5.dp,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
                                        )
                                    }
                                }
                            }
                        }

                        if (purchasedSongs.isNotEmpty()) {
                            item(key = "lib_purchased_songs_header", contentType = "lib_section_header") {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(libraryAssetItemMod)
                                        .padding(top = 12.dp, bottom = 4.dp, start = 4.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(3.dp)
                                            .height(13.dp)
                                            .clip(CircleShape)
                                            .background(ConceptPrimary)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "已购单曲 · ${purchasedSongs.size}",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            itemsIndexed(
                                items = purchasedSongs,
                                key = { idx, item -> "lib_purchased_song_${item.song?.id ?: item.songName}_$idx" },
                                contentType = { _, _ -> "lib_purchased_song_row" }
                            ) { idx, item ->
                                val s = item.song
                                val songThumbModel = rememberOptimizedAsyncImageModel(rawUrl = s?.coverUrl, sizePx = 144, targetCdnSize = "150")
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(libraryAssetItemMod)
                                        .softRowClickable {
                                            s?.let { songObj ->
                                                onPlaySong(songObj, allPurchasedSongs.ifEmpty { listOf(songObj) })
                                            }
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 10.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (songThumbModel != null) {
                                            AsyncImage(
                                                model = songThumbModel,
                                                contentDescription = item.songName,
                                                contentScale = ContentScale.Crop,
                                                filterQuality = FilterQuality.Low,
                                                modifier = Modifier
                                                    .size(50.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(elevatedColor)
                                            )
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .size(50.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(ConceptPrimary.copy(alpha = 0.14f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.MusicNote,
                                                    contentDescription = null,
                                                    tint = ConceptPrimary,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(14.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = item.songName,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 14.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(3.dp))
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                if (s?.isHiRes == true) {
                                                    BadgeTag(text = "Hi-Res", color = conceptGoldAccentColor())
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                } else if (s?.isLossless == true) {
                                                    BadgeTag(text = "SQ", color = ConceptPrimary)
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                } else if (s?.quality == "320") {
                                                    BadgeTag(text = "HQ", color = ConceptPrimary.copy(alpha = 0.85f))
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                }
                                                Text(
                                                    text = item.singerName,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    fontSize = 12.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                    if (idx < purchasedSongs.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(start = 68.dp, end = 4.dp),
                                            thickness = 0.5.dp,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val showLibraryPullRefresh by remember(pullRefreshState) {
            derivedStateOf { pullRefreshState.progress > 0.05f || pullRefreshState.isRefreshing }
        }
        if (showLibraryPullRefresh) {
            PullToRefreshContainer(
                state = pullRefreshState,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding(),
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = ConceptPrimary
            )
        }

        // 7. 固定沉浸式顶栏（100% Draw/Layer 阶段读取 scrollFractionState，上下滑动 0 重组、0 重排；
        //    滑动离顶后裁切叠加同源 ConceptStageBackground 顶部切片遮挡滚过卡片，绝不对顶栏底色做额外加深）
        val stageMetrics = LocalConceptStageBackgroundMetrics.current
        val stageBaseBgArgb = MaterialTheme.colorScheme.background.toArgb()
        val topBarDividerColor = if (isDark) Color.White.copy(alpha = 0.08f) else ConceptPrimary.copy(alpha = 0.08f)
        val topAvatarModel = rememberOptimizedAsyncImageModel(rawUrl = profile?.avatarUrl, sizePx = 120, targetCdnSize = "150")

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .drawBehind {
                    val sf = scrollFractionState.value.coerceIn(0f, 1f)
                    if (sf > 0.005f) {
                        drawSeamlessConceptStageTopSlice(
                            stageMetrics = stageMetrics,
                            isDark = isDark,
                            baseBgArgb = stageBaseBgArgb,
                            alpha = 1f
                        )
                        val dividerH = 0.6.dp.toPx()
                        drawRect(
                            color = topBarDividerColor.copy(alpha = topBarDividerColor.alpha * sf),
                            topLeft = Offset(0f, size.height - dividerH),
                            size = Size(size.width, dividerH)
                        )
                    }
                }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(max = if (isTabletStandalonePortrait) 920.dp else 860.dp)
                        .align(Alignment.CenterHorizontally)
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(horizontal = if (isTabletStandalonePortrait) adaptiveInfo.horizontalContentPadding else 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text(
                            text = com.concept.music.util.breezeText("我的", "Library"),
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontWeight = FontWeight.Black,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 24.sp
                            ),
                            modifier = Modifier.graphicsLayer {
                                val sf = scrollFractionState.value
                                alpha = (1f - sf * 1.5f).coerceIn(0f, 1f)
                                translationY = -10.dp.toPx() * sf
                            }
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.graphicsLayer {
                                val sf = scrollFractionState.value
                                alpha = ((sf - 0.4f) * 1.67f).coerceIn(0f, 1f)
                                translationY = 10.dp.toPx() * (1f - sf)
                            }
                        ) {
                            if (topAvatarModel == null) {
                                Surface(
                                    modifier = Modifier.size(34.dp),
                                    shape = CircleShape,
                                    color = elevatedColor
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.Person,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            } else {
                                AsyncImage(
                                    model = topAvatarModel,
                                    contentDescription = null,
                                    filterQuality = FilterQuality.Low,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape),
                                    contentScale = ContentScale.Crop
                                )
                            }

                            Text(
                                text = profile?.nickname ?: "我的",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 17.sp
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IsolatedLibraryDownloadShortcut(
                            isVisible = !isOverlayOpen,
                            onOpenDownloadQueue = onOpenDownloadQueue
                        )

                        // 平板横屏双栏平铺模式（DUAL_PANE_HOME）下，左侧发现页已常驻搜索入口，右侧我的页不再重复显示搜索按钮；
                        // 平板竖屏或手机端独立展示「我的」页时保留搜索与设置按钮
                        if (adaptiveInfo.navigationMode != com.concept.music.ui.theme.ConceptNavigationMode.DUAL_PANE_HOME) {
                            IconButton(
                                onClick = onOpenSearch,
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = "搜索",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = "设置",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                }
            }
        }

        // 心流舱置于「我的」页容器内部展示（平板横屏双栏平铺下严格限定在右侧「我的」页区域内显示，避免跨全屏铺满）
        if (showFocusPodSheet && !isOverlayOpen) {
            FocusPodBottomSheet(
                onDismiss = { showFocusPodSheet = false },
                onDismissStart = { isLibrarySubSheetDismissing = true },
                onPlaySceneMusic = { sceneId ->
                    coroutineScope.launch {
                        val songs = runCatching { VipManager.music.sceneRecommendSongs(sceneId, size = 20) }.getOrDefault(emptyList())
                        if (songs.isNotEmpty()) {
                            onPlaySong(songs.first(), songs)
                        }
                    }
                }
            )
        }

        if (showVipCenterSheet && !isOverlayOpen) {
            VipCenterBottomSheet(
                state = vip,
                loggedIn = isLoggedIn,
                autoClaim = account.current?.autoClaim ?: false,
                onDismiss = { showVipCenterSheet = false },
                onDismissStart = { isLibrarySubSheetDismissing = true },
                onClaim = { viewModel.claimVip() },
                onAutoChange = { viewModel.setAuto(it) },
                onRefresh = { viewModel.refreshAccount() },
                onLogin = {
                    isLibrarySubSheetDismissing = true
                    showVipCenterSheet = false
                    onLogin()
                }
            )
        }

        val sortTab = playlistSortTargetTab
        if (sortTab != null && !isOverlayOpen) {
            val isCreatedByMe = sortTab == 0
            val sourcePlaylists = if (isCreatedByMe) myPlaylists.filterNot { it.isPureLocalPlaylist } else favoritePlaylists
            PlaylistOrderSortSheet(
                title = if (isCreatedByMe) "调整自建歌单顺序" else "调整收藏歌单顺序",
                playlists = sourcePlaylists,
                onSaveOrder = { ordered, onDone ->
                    viewModel.reorderUserPlaylists(isCreatedByMe, ordered) { ok, msg ->
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        onDone(ok)
                    }
                },
                onDismiss = { playlistSortTargetTab = null },
                onDismissStart = { isLibrarySubSheetDismissing = true }
            )
        }
    }

    if (showCreateDialog) {
        CreatePlaylistDialog(
            onDismiss = { showCreateDialog = false },
            onConfirmWithCallback = { name, onComplete ->
                viewModel.createPlaylist(name) { success, msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    onComplete(success)
                    if (success) {
                        viewModel.setSelectedAssetTab(0)
                    }
                }
            }
        )
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text("导入外部歌单", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = importPlaylistName,
                        onValueChange = { importPlaylistName = it },
                        singleLine = true,
                        label = { Text("新歌单名称") },
                        placeholder = { Text("例如：我的精选导入") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = importRawText,
                        onValueChange = { importRawText = it },
                        minLines = 4,
                        maxLines = 8,
                        label = { Text("酷狗分享链接 或 曲目列表（歌名 - 歌手）") },
                        placeholder = { Text("支持直接粘贴酷狗音乐/概念版歌单分享口令链接，或每行一首：晴天 - 周杰伦") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(
                        onClick = {
                            val clip = com.concept.music.service.AppPermissionManager.readTextFromClipboard(
                                context = context,
                                notifyIfDisabled = true
                            )
                            if (!clip.isNullOrBlank()) {
                                importRawText = clip
                            } else if (com.concept.music.service.AppPermissionManager.isPermissionEnabled(
                                    com.concept.music.service.AppPermissionType.CLIPBOARD_ACCESS
                                )
                            ) {
                                Toast.makeText(context, "当前剪贴板为空", Toast.LENGTH_SHORT).show()
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentPaste,
                            contentDescription = null,
                            tint = ConceptPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("从剪贴板粘贴分享口令 / 文本", color = ConceptPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isImporting,
                    onClick = {
                        isImporting = true
                        viewModel.importExternalPlaylist(importPlaylistName, importRawText) { ok, msg ->
                            isImporting = false
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            if (ok) {
                                showImportDialog = false
                                importPlaylistName = ""
                                importRawText = ""
                                viewModel.setSelectedAssetTab(0)
                            }
                        }
                    }
                ) {
                    Text(if (isImporting) "正在导入..." else "开始匹配导入", color = ConceptPrimary, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(enabled = !isImporting, onClick = { showImportDialog = false }) {
                    Text("取消")
                }
            }
        )
    }
}

/**
 * 我的页右上角动态下载队列快捷入口（无边框设计）：
 * - 批量/单曲下载进行中时，在搜索图标左侧平滑滑入展示实时环形进度与剩余任务数；
 * - 全部下载完毕后短暂呈现完成/异常反馈，自动柔和收起；点击一键直达下载队列页面。
 */
@Composable
private fun DynamicDownloadQueueShortcutButton(
    state: DownloadShortcutBadgeState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isVisible: Boolean = true
) {
    val isDark = LocalIsDarkTheme.current
    val isLifecycleStarted = rememberIsLifecycleStarted()
    val reducedMotion = LocalReducedMotionEnabled.current
    val isActive = state.activeCount > 0
    val isAllFailed = !isActive && state.failedInSessionCount > 0 && state.completedInSessionCount == 0

    val accentColor = when {
        isActive -> ConceptPrimary
        isAllFailed -> ConceptCoralAccent
        else -> ConceptMintAccent
    }
    val containerColor = accentColor.copy(alpha = if (isDark) 0.18f else 0.12f)

    val animatedProgressState = animateFloatAsState(
        targetValue = state.overallProgress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "downloadShortcutProgress"
    )

    val arrowPulseYState: androidx.compose.runtime.State<Float>? = if (isActive && isVisible && isLifecycleStarted && !reducedMotion) {
        val infiniteTransition = rememberInfiniteTransition(label = "downloadShortcutArrowPulse")
        infiniteTransition.animateFloat(
            initialValue = -1.6f,
            targetValue = 1.6f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 780, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "downloadShortcutArrowOffsetY"
        )
    } else {
        null
    }

    Surface(
        shape = CircleShape,
        color = containerColor,
        contentColor = accentColor,
        shadowElevation = 0.dp,
        modifier = modifier
            .height(34.dp)
            .clip(CircleShape)
            .softClickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (isActive) {
                Box(
                    modifier = Modifier.size(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokePx = 2.1.dp.toPx()
                        val inset = strokePx / 2f
                        val arcSize = Size(size.width - strokePx, size.height - strokePx)
                        drawArc(
                            color = accentColor.copy(alpha = 0.22f),
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                        val sweep = (animatedProgressState.value.coerceIn(0.08f, 1f)) * 360f
                        drawArc(
                            color = accentColor,
                            startAngle = -90f,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ArrowDownward,
                        contentDescription = "查看下载队列",
                        tint = accentColor,
                        modifier = Modifier
                            .size(11.5.dp)
                            .graphicsLayer {
                                translationY = (arrowPulseYState?.value ?: 0f).dp.toPx()
                            }
                    )
                }
                Text(
                    text = state.activeCount.toString(),
                    color = accentColor,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1
                )
            } else {
                Icon(
                    imageVector = if (isAllFailed) Icons.Rounded.ErrorOutline else Icons.Rounded.DownloadDone,
                    contentDescription = "查看下载队列",
                    tint = accentColor,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = if (isAllFailed) "失败" else "已下完",
                    color = accentColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
    }
}
