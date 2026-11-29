package com.concept.music.ui.navigation

import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.concept.music.MainActivity
import com.concept.music.data.kugou.AuthState
import com.concept.music.data.model.CommentTargetType
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.Song
import com.concept.music.data.share.ResolvedSharedMusicTarget
import com.concept.music.data.vip.VipManager
import com.concept.music.service.SystemLyricBridge
import com.concept.music.ui.account.AccountsScreen
import com.concept.music.ui.account.LoginScreen
import com.concept.music.ui.account.VerificationDialog
import com.concept.music.ui.comment.CommentsScreen
import com.concept.music.ui.comment.ResourceCommentsScreen
import com.concept.music.ui.components.AddToPlaylistDialog
import com.concept.music.ui.components.CreatePlaylistDialog
import com.concept.music.ui.components.FloatingLyricOverlay
import com.concept.music.ui.components.MiniPlayerBar
import com.concept.music.ui.components.NowPlayingSheet
import com.concept.music.ui.components.QueueBottomSheet
import com.concept.music.ui.components.SongActionBottomSheet
import com.concept.music.ui.components.SongDetailSheet
import com.concept.music.ui.components.VipCenterScreen
import com.concept.music.ui.components.ViperSoundEffectScreen
import com.concept.music.ui.components.parseSongArtistNames
import com.concept.music.ui.home.DailyRecommendScreen
import com.concept.music.ui.home.HomeScreen
import com.concept.music.ui.home.NewSongExpressScreen
import com.concept.music.ui.home.RadioScreen
import com.concept.music.ui.home.RankDetailScreen
import com.concept.music.ui.library.AlbumDetailScreen
import com.concept.music.ui.library.ArtistDetailScreen
import com.concept.music.ui.library.LibraryScreen
import com.concept.music.ui.library.ListenRankScreen
import com.concept.music.ui.library.LocalAndCloudMusicScreen
import com.concept.music.ui.library.PlaylistDetailScreen
import com.concept.music.ui.library.PlaylistOrderSortSheet
import com.concept.music.ui.search.SearchScreen
import com.concept.music.ui.settings.SettingsScreen
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.applyDirectionalMotionBlur
import com.concept.music.ui.viewmodel.HomeViewModel
import com.concept.music.ui.viewmodel.LibraryViewModel
import com.concept.music.ui.viewmodel.MusicPlayerViewModel
import com.concept.music.ui.viewmodel.SearchViewModel

internal fun mainTabIndex(route: String): Int = when (route) {
    Screen.Discover.route -> 0
    Screen.Library.route -> 1
    else -> -1
}

internal data class ResourceCommentOverlayTarget(
    val targetType: CommentTargetType,
    val resourceId: String,
    val title: String,
    val subtitle: String,
    val coverUrl: String
)

@Stable
internal class MainOverlayStateHolder {
    val showNowPlayingState = mutableStateOf(false)
    val nowPlayingInnerBackInterceptorState = mutableStateOf<(() -> Boolean)?>(null)
    val showGlobalQueueSheetState = mutableStateOf(false)
    val showCommentsScreenState = mutableStateOf(false)
    val activeResourceCommentTargetState = mutableStateOf<ResourceCommentOverlayTarget?>(null)
    val showViperEffectOverlayState = mutableStateOf(false)
    val reopenNowPlayingAtBackStackIdState = mutableStateOf<String?>(null)
    val reopenNowPlayingOnSameRouteBackState = mutableStateOf(false)
    val actionSheetSongState = mutableStateOf<Song?>(null)
    val actionSheetRemoveCallbackState = mutableStateOf<(() -> Unit)?>(null)
    val songToAddToPlaylistState = mutableStateOf<Song?>(null)
    val showCreatePlaylistFromGlobalState = mutableStateOf(false)
    val detailSheetSongState = mutableStateOf<Song?>(null)
    val songToDownloadState = mutableStateOf<Song?>(null)
    val songToShareState = mutableStateOf<Song?>(null)
    val songPendingManualLyricBindState = mutableStateOf<Song?>(null)
    val playlistToShareState = mutableStateOf<Playlist?>(null)
    val detectedSharedTargetState = mutableStateOf<ResolvedSharedMusicTarget?>(null)
    val multiArtistPickerSongState = mutableStateOf<Song?>(null)
    val isHomeSubSheetOpenState = mutableStateOf(false)
    val isLibrarySubSheetOpenState = mutableStateOf(false)
    val globalPlaylistSortIsCreatedByMeState = mutableStateOf<Boolean?>(null)
    val isGlobalSheetDismissingState = mutableStateOf(false)
}

@Composable
internal fun MainAppScaffold(
    musicPlayerViewModel: MusicPlayerViewModel = viewModel(),
    homeViewModel: HomeViewModel = viewModel(),
    libraryViewModel: LibraryViewModel = viewModel(),
    searchViewModel: SearchViewModel = viewModel()
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: Screen.Discover.route

    LaunchedEffect(currentRoute) {
        libraryViewModel.onLoginRoute(currentRoute == "login")
    }

    // 绑定猜你喜欢无限续播回调：当私人 FM 播放队列剩余 <= 3 首时静默追加下一批 20 首
    DisposableEffect(musicPlayerViewModel, homeViewModel) {
        musicPlayerViewModel.onPersonalFmQueueNeedsRefill = { currentQueue ->
            homeViewModel.refillMorePersonalFmSongs(currentQueue) { moreSongs ->
                musicPlayerViewModel.appendPersonalFmQueueSongs(moreSongs)
            }
        }
        onDispose {
            musicPlayerViewModel.onPersonalFmQueueNeedsRefill = null
        }
    }

    // 独立叶子组件静默预热首页首屏封面图到 Coil 缓存，避免在根组件 MainContent 订阅高频列表引发整树重组
    CoverPrewarmEffect(homeViewModel = homeViewModel)

    // 关键性能优化：在根组件 MainContent 层仅订阅低频状态（当前曲目、播放状态、错误提示），
    // 高频播放进度由 playbackPositionFlow 与 currentSmoothPositionMs() 按需在叶节点绘制期读取
    val playerStateHolder = musicPlayerViewModel.uiState.collectAsState()
    val currentSong by remember(playerStateHolder) {
        derivedStateOf { playerStateHolder.value.currentSong }
    }
    val isPlaying by remember(playerStateHolder) {
        derivedStateOf { playerStateHolder.value.isPlaying }
    }
    val playerError by remember(playerStateHolder) {
        derivedStateOf { playerStateHolder.value.error }
    }

    // 将 likedSongs / playlists / followedArtists 下沉至实际消费的叶子作用域订阅，避免冷启动曲库水合触发 MainContent 根级重组

    val overlayState = remember { MainOverlayStateHolder() }
    var showNowPlaying by overlayState.showNowPlayingState
    var showGlobalQueueSheet by overlayState.showGlobalQueueSheetState
    var showCommentsScreen by overlayState.showCommentsScreenState
    var activeResourceCommentTarget by overlayState.activeResourceCommentTargetState
    var showViperEffectOverlay by overlayState.showViperEffectOverlayState
    var reopenNowPlayingAtBackStackId by overlayState.reopenNowPlayingAtBackStackIdState
    var reopenNowPlayingOnSameRouteBack by overlayState.reopenNowPlayingOnSameRouteBackState
    var actionSheetSong by overlayState.actionSheetSongState
    var actionSheetRemoveCallback by overlayState.actionSheetRemoveCallbackState
    var detailSheetSong by overlayState.detailSheetSongState
    var songToShare by overlayState.songToShareState
    var songPendingManualLyricBind by overlayState.songPendingManualLyricBindState
    var playlistToShare by overlayState.playlistToShareState
    var detectedSharedTarget by overlayState.detectedSharedTargetState
    var multiArtistPickerSong by overlayState.multiArtistPickerSongState
    var isHomeSubSheetOpen by overlayState.isHomeSubSheetOpenState
    var isLibrarySubSheetOpen by overlayState.isLibrarySubSheetOpenState
    var globalPlaylistSortIsCreatedByMe by overlayState.globalPlaylistSortIsCreatedByMeState
    var isGlobalSheetDismissing by overlayState.isGlobalSheetDismissingState
    val manualLyricFilePicker = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        val target = songPendingManualLyricBind
        songPendingManualLyricBind = null
        if (uri != null && target != null) {
            libraryViewModel.bindLocalLyricToSong(target.id, uri) { ok, msg ->
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                if (ok) {
                    musicPlayerViewModel.reloadCurrentSongLyric(target.id)
                }
            }
        }
    }

    val hasGlobalExtendedSheet = globalPlaylistSortIsCreatedByMe != null
    LaunchedEffect(hasGlobalExtendedSheet) {
        if (!hasGlobalExtendedSheet) isGlobalSheetDismissing = false
    }
    val isMainSubSheetOpen = isHomeSubSheetOpen || isLibrarySubSheetOpen ||
        (hasGlobalExtendedSheet && !isGlobalSheetDismissing) ||
        actionSheetSong != null ||
        songToShare != null ||
        playlistToShare != null ||
        activeResourceCommentTarget != null

    val mainScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val incomingIntentShareText by MainActivity.incomingSharedTextFlow.collectAsState()
    val openNowPlayingRequestToken by MainActivity.openNowPlayingRequestFlow.collectAsState()
    val openWidgetStudioRequest by MainActivity.openWidgetStudioRequestFlow.collectAsState()

    // 0b. 响应桌面长按小组件「编辑/设置」：直达设置 → 桌面小组件
    LaunchedEffect(openWidgetStudioRequest) {
        if (openWidgetStudioRequest == null) return@LaunchedEffect
        showNowPlaying = false
        showCommentsScreen = false
        showViperEffectOverlay = false
        activeResourceCommentTarget = null
        showGlobalQueueSheet = false
        actionSheetSong = null
        detailSheetSong = null
        navController.navigate("settings") { launchSingleTop = true }
    }

    // 0. 响应桌面小组件点击：直达全屏沉浸播放页（清理残留浮层与陈旧返回标记，支持冷启动等待队列水合后自动滑出）
    LaunchedEffect(openNowPlayingRequestToken, currentSong) {
        if (openNowPlayingRequestToken == 0L) return@LaunchedEffect
        if (currentSong != null) {
            showCommentsScreen = false
            showViperEffectOverlay = false
            activeResourceCommentTarget = null
            showGlobalQueueSheet = false
            actionSheetSong = null
            detailSheetSong = null
            multiArtistPickerSong = null
            reopenNowPlayingAtBackStackId = null
            reopenNowPlayingOnSameRouteBack = false
            showNowPlaying = true
            MainActivity.openNowPlayingRequestFlow.value = 0L
        } else {
            kotlinx.coroutines.delay(2200L)
            if (MainActivity.openNowPlayingRequestFlow.value == openNowPlayingRequestToken) {
                MainActivity.openNowPlayingRequestFlow.value = 0L
            }
        }
    }

    // 绑定桌面小组件红心喜欢回调，确保前台与「我喜欢」歌单双向实时同步
    DisposableEffect(musicPlayerViewModel, libraryViewModel, context) {
        com.concept.music.service.ConceptMusicWidgetUpdater.onToggleFavorite = {
            val target = musicPlayerViewModel.uiState.value.currentSong
            if (target != null) {
                mainScope.launch {
                    libraryViewModel.toggleFavorite(target) { _, isLikedNow, msg ->
                        com.concept.music.service.ConceptMusicWidgetUpdater.updateState(
                            context = context.applicationContext,
                            isFavorite = isLikedNow
                        )
                        if (msg.isNotBlank()) {
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
        onDispose {
            com.concept.music.service.ConceptMusicWidgetUpdater.onToggleFavorite = null
        }
    }

    // 1. 响应系统分享菜单 (ACTION_SEND) 传入的酷狗分享链接
    LaunchedEffect(incomingIntentShareText) {
        val raw = incomingIntentShareText ?: return@LaunchedEffect
        MainActivity.incomingSharedTextFlow.value = null
        com.concept.music.service.AppPermissionManager.markClipboardTextHandled(raw)
        val resolved = withContext(Dispatchers.IO) {
            runCatching { VipManager.music.resolveSharedMusicText(raw) }.getOrNull()
        }
        if (resolved != null) {
            detectedSharedTarget = resolved
        } else {
            Toast.makeText(context, "未能解析该分享链接", Toast.LENGTH_SHORT).show()
        }
    }

    // 2. 响应应用切回前台时剪贴板中的酷狗/概念版分享口令（严格受设置-权限管理中「剪贴板读取与写入」开关管控）
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                mainScope.launch {
                    kotlinx.coroutines.delay(400L)
                    if (!com.concept.music.service.AppPermissionManager.isPermissionEnabled(
                            com.concept.music.service.AppPermissionType.CLIPBOARD_ACCESS
                        )
                    ) {
                        return@launch
                    }
                    val clipText = com.concept.music.service.AppPermissionManager.readTextFromClipboard(
                        context = context,
                        notifyIfDisabled = false
                    ) ?: return@launch
                    if (com.concept.music.service.AppPermissionManager.isClipboardTextAlreadyHandled(clipText)) {
                        return@launch
                    }
                    if (!com.concept.music.data.share.KugouShareLinkParser.containsKugouShareSignal(clipText)) {
                        return@launch
                    }
                    com.concept.music.service.AppPermissionManager.markClipboardTextHandled(clipText)
                    val resolved = withContext(Dispatchers.IO) {
                        runCatching { VipManager.music.resolveSharedMusicText(clipText) }.getOrNull()
                    }
                    if (resolved != null) {
                        detectedSharedTarget = resolved
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val openSubRouteFromContext: (String) -> Unit = { targetRoute ->
        val wasInPlayer = showNowPlaying
        val currentEntry = navController.currentBackStackEntry
        val curRoutePattern = currentEntry?.destination?.route.orEmpty()
        val isSameArtist = targetRoute.startsWith("artist_detail/") &&
            curRoutePattern == "artist_detail/{artistId}" &&
            currentEntry?.arguments?.getString("artistId") == targetRoute.substringAfter("artist_detail/")
        val isSameAlbum = targetRoute.startsWith("album_detail/") &&
            curRoutePattern == "album_detail/{albumId}" &&
            currentEntry?.arguments?.getString("albumId") == targetRoute.substringAfter("album_detail/")

        showCommentsScreen = false
        showViperEffectOverlay = false
        if (isSameArtist || isSameAlbum) {
            if (wasInPlayer) {
                reopenNowPlayingOnSameRouteBack = true
                showNowPlaying = false
            }
        } else {
            if (wasInPlayer) {
                reopenNowPlayingAtBackStackId = currentEntry?.id
                reopenNowPlayingOnSameRouteBack = false
                showNowPlaying = false
            }
            navController.navigate(targetRoute) { launchSingleTop = true }
        }
    }

    val handleSubPageBack: () -> Unit = {
        if (reopenNowPlayingOnSameRouteBack) {
            reopenNowPlayingOnSameRouteBack = false
            showNowPlaying = true
        } else {
            val prevId = navController.previousBackStackEntry?.id
            val shouldReopenPlayer = reopenNowPlayingAtBackStackId != null && prevId == reopenNowPlayingAtBackStackId
            navController.popBackStack()
            if (shouldReopenPlayer) {
                reopenNowPlayingAtBackStackId = null
                showNowPlaying = true
            }
        }
    }

    // 监听系统侧滑返回：当回退栈退回到从播放页出发前的 Entry 时，自动恢复打开播放页
    LaunchedEffect(navBackStackEntry?.id) {
        val currentId = navBackStackEntry?.id
        if (reopenNowPlayingAtBackStackId != null && currentId == reopenNowPlayingAtBackStackId) {
            reopenNowPlayingAtBackStackId = null
            showNowPlaying = true
        }
    }

    androidx.activity.compose.BackHandler(enabled = reopenNowPlayingOnSameRouteBack && !showNowPlaying) {
        reopenNowPlayingOnSameRouteBack = false
        showNowPlaying = true
    }

    val navigateToSingleArtist: (String, String?) -> Unit = { artistName, preResolvedId ->
        val cleanId = preResolvedId?.trim().orEmpty()
        if (cleanId.isNotBlank() && cleanId != "0") {
            openSubRouteFromContext("artist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(cleanId)}")
        } else {
            val cleanArtist = artistName.trim()
            if (cleanArtist.isBlank()) {
                Toast.makeText(context, "未获取到歌手信息", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "正在进入「$cleanArtist」主页...", Toast.LENGTH_SHORT).show()
                mainScope.launch {
                    val resolvedId = withContext(Dispatchers.IO) {
                        runCatching {
                            VipManager.music.searchArtists(cleanArtist, page = 1, pageSize = 5)
                                .firstOrNull { it.id.isNotBlank() && it.id != "0" }
                                ?.id
                        }.getOrNull()
                    }
                    if (!resolvedId.isNullOrBlank()) {
                        openSubRouteFromContext("artist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(resolvedId)}")
                    } else {
                        Toast.makeText(context, "未找到「$cleanArtist」的歌手主页", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    val navigateToSongArtist: (Song) -> Unit = { targetSong ->
        val artistNames = com.concept.music.ui.components.parseSongArtistNames(targetSong.artist)
        if (artistNames.size >= 2) {
            multiArtistPickerSong = targetSong
        } else {
            val singleName = artistNames.firstOrNull() ?: targetSong.artist.trim()
            navigateToSingleArtist(singleName, targetSong.artistId)
        }
    }

    val navigateToSongAlbum: (Song) -> Unit = { targetSong ->
        val directAlbumId = targetSong.albumId.trim()
        if (directAlbumId.isNotBlank() && directAlbumId != "0") {
            openSubRouteFromContext("album_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(directAlbumId)}")
        } else {
            Toast.makeText(context, "正在定位所属专辑...", Toast.LENGTH_SHORT).show()
            mainScope.launch {
                val resolvedAlbumId = withContext(Dispatchers.IO) {
                    runCatching {
                        val (_, metaAlbumId) = VipManager.music.resolveSongAlbumMeta(targetSong)
                        if (metaAlbumId.isNotBlank() && metaAlbumId != "0") {
                            metaAlbumId
                        } else {
                            val kw = "${targetSong.album.ifBlank { targetSong.title }} ${targetSong.artist}".trim()
                            val fromSearch = VipManager.music.searchSongs(
                                "${targetSong.title} ${targetSong.artist}".trim(),
                                page = 1,
                                pageSize = 6
                            ).songs.firstOrNull { it.albumId.isNotBlank() && it.albumId != "0" }?.albumId
                            if (!fromSearch.isNullOrBlank()) {
                                fromSearch
                            } else {
                                VipManager.music.searchAlbums(kw, page = 1, pageSize = 5)
                                    .firstOrNull { it.id.isNotBlank() && it.id != "0" }
                                    ?.id
                            }
                        }
                    }.getOrNull()
                }
                if (!resolvedAlbumId.isNullOrBlank()) {
                    openSubRouteFromContext("album_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(resolvedAlbumId)}")
                } else {
                    Toast.makeText(context, "该曲目暂无关联专辑详情", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> musicPlayerViewModel.onAppForegroundChanged(true)
                Lifecycle.Event.ON_RESUME -> {
                    musicPlayerViewModel.onAppForegroundChanged(true)
                    libraryViewModel.onForeground(true)
                }
                Lifecycle.Event.ON_PAUSE -> libraryViewModel.onForeground(false)
                Lifecycle.Event.ON_STOP -> musicPlayerViewModel.onAppForegroundChanged(false)
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        val isStartedNow = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        musicPlayerViewModel.onAppForegroundChanged(isStartedNow)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) libraryViewModel.onForeground(true)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val verification by libraryViewModel.pendingVerification.collectAsState()
    verification?.let { request ->
        VerificationDialog(request) { libraryViewModel.verificationAnswer(request.id, it) }
    }

    val openLogin: () -> Unit = {
        libraryViewModel.openLogin()
        navController.navigate("login") { launchSingleTop = true }
    }

    val adaptiveInfo = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
    val navMode = adaptiveInfo.navigationMode

    // 当平板旋转至横屏双栏平铺模式（发现+我的同屏展示）且当前停留在独立 library 路由时，自动归并至主路由
    LaunchedEffect(navMode, currentRoute) {
        if (navMode == com.concept.music.ui.theme.ConceptNavigationMode.DUAL_PANE_HOME && currentRoute == Screen.Library.route) {
            navController.navigate(Screen.Discover.route) {
                popUpTo(navController.graph.startDestinationId) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    val isSubDetail = currentRoute.startsWith("playlist_detail") ||
        currentRoute.startsWith("album_detail") ||
        currentRoute.startsWith("artist_detail") ||
        currentRoute == "cloud_disk" ||
        currentRoute == "listen_rank" ||
        currentRoute == "daily_recommend" ||
        currentRoute == "new_song_express" ||
        currentRoute.startsWith("rank_detail") ||
        currentRoute.startsWith("radio_station") ||
        currentRoute == "search" ||
        currentRoute == "settings" ||
        currentRoute == "download_queue" ||
        currentRoute == "vip_center" ||
        currentRoute == "viper_effect"

    val showFloatingMiniBar = currentRoute != "login" &&
        currentRoute != "accounts" &&
        currentRoute != "settings" &&
        currentRoute != "vip_center" &&
        currentRoute != "viper_effect"
    val showBottomNavBar = navMode == com.concept.music.ui.theme.ConceptNavigationMode.BOTTOM_BAR &&
        showFloatingMiniBar && !isSubDetail && !showNowPlaying && !showViperEffectOverlay

    // 监测底部「发现 ↔ 我的」同平面主页面切换，驱动 120Hz 绘制期水平方向动态虚化 (RenderEffect Motion Blur)
    val activeMainTab = mainTabIndex(currentRoute)
    var lastObservedMainTab by remember { mutableIntStateOf(activeMainTab.coerceAtLeast(0)) }
    val mainTabBlurPulse = remember { Animatable(0f) }
    LaunchedEffect(activeMainTab) {
        if (activeMainTab >= 0 && activeMainTab != lastObservedMainTab) {
            lastObservedMainTab = activeMainTab
            mainTabBlurPulse.snapTo(1f)
            mainTabBlurPulse.animateTo(
                targetValue = 0f,
                animationSpec = ConceptMotion.coplanarTabSpring()
            )
        }
    }

    // 根容器铺设主题背景色，且主界面保持 100% 满幅尺寸不内缩，彻底杜绝全屏浮层进出时四周露出窗口白边
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { innerPadding ->
            androidx.compose.foundation.layout.Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                NavHost(
                    navController = navController,
                    startDestination = Screen.Discover.route,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                    .graphicsLayer {
                        val pulse = mainTabBlurPulse.value.coerceIn(0f, 1f)
                        val blurX = pulse * 16f * this.density
                        applyDirectionalMotionBlur(blurX = blurX, blurY = blurX * 0.08f)
                    },
                enterTransition = {
                    val initial = initialState.destination.route.orEmpty()
                    val target = targetState.destination.route.orEmpty()
                    val initTab = mainTabIndex(initial)
                    val tgtTab = mainTabIndex(target)
                    if (initTab >= 0 && tgtTab >= 0) {
                        // 一级底部 Tab 切换（发现 ↔ 我的）：与底栏胶囊同向的 100% 同平面左右弹性滑动 + 方向虚化
                        val dir = if (tgtTab >= initTab) 1 else -1
                        slideInHorizontally(
                            initialOffsetX = { fullWidth -> dir * fullWidth },
                            animationSpec = ConceptMotion.coplanarTabSpring()
                        ) + scaleIn(
                            initialScale = 0.965f,
                            animationSpec = ConceptMotion.coplanarTabSpring()
                        ) + fadeIn(
                            animationSpec = tween(durationMillis = 240, easing = ConceptMotion.EmphasizedDecelerate)
                        )
                    } else {
                        // 独立二级页面卡片推入：采用带适度弹性的 spatialPageSpring 平滑推入 + 微妙景深缩放
                        slideInHorizontally(
                            initialOffsetX = { fullWidth -> (fullWidth * 0.36f).toInt() },
                            animationSpec = ConceptMotion.spatialPageSpring()
                        ) + scaleIn(
                            initialScale = 0.968f,
                            transformOrigin = TransformOrigin(0.85f, 0.5f),
                            animationSpec = ConceptMotion.spatialPageSpring()
                        ) + fadeIn(
                            animationSpec = tween(durationMillis = 250, easing = ConceptMotion.EmphasizedDecelerate)
                        )
                    }
                },
                exitTransition = {
                    val initial = initialState.destination.route.orEmpty()
                    val target = targetState.destination.route.orEmpty()
                    val initTab = mainTabIndex(initial)
                    val tgtTab = mainTabIndex(target)
                    if (initTab >= 0 && tgtTab >= 0) {
                        // 一级底部 Tab 切换：旧主页面在同一水平面同步向反方向滑出
                        val dir = if (tgtTab >= initTab) 1 else -1
                        slideOutHorizontally(
                            targetOffsetX = { fullWidth -> -dir * fullWidth },
                            animationSpec = ConceptMotion.coplanarTabSpring()
                        ) + scaleOut(
                            targetScale = 0.965f,
                            animationSpec = ConceptMotion.coplanarTabSpring()
                        ) + fadeOut(
                            animationSpec = tween(durationMillis = 220, easing = ConceptMotion.EmphasizedAccelerate)
                        )
                    } else {
                        // 独立二级页面推入时：底层旧页面同步执行弹性视差左移 (-12% 屏宽) 与微缩景深
                        slideOutHorizontally(
                            targetOffsetX = { fullWidth -> -(fullWidth * 0.12f).toInt() },
                            animationSpec = ConceptMotion.spatialPageSpring()
                        ) + scaleOut(
                            targetScale = 0.975f,
                            animationSpec = ConceptMotion.spatialPageSpring()
                        ) + fadeOut(
                            animationSpec = tween(durationMillis = 260, easing = ConceptMotion.EmphasizedAccelerate)
                        )
                    }
                },
                popEnterTransition = {
                    val initial = initialState.destination.route.orEmpty()
                    val target = targetState.destination.route.orEmpty()
                    val initTab = mainTabIndex(initial)
                    val tgtTab = mainTabIndex(target)
                    if (initTab >= 0 && tgtTab >= 0) {
                        val dir = if (tgtTab >= initTab) 1 else -1
                        slideInHorizontally(
                            initialOffsetX = { fullWidth -> dir * fullWidth },
                            animationSpec = ConceptMotion.coplanarTabSpring()
                        ) + scaleIn(
                            initialScale = 0.965f,
                            animationSpec = ConceptMotion.coplanarTabSpring()
                        ) + fadeIn(
                            animationSpec = tween(durationMillis = 240, easing = ConceptMotion.EmphasizedDecelerate)
                        )
                    } else {
                        // 独立二级页面返回时：底层页面从 -12% 视差位置以弹性弹簧丝滑复原
                        slideInHorizontally(
                            initialOffsetX = { fullWidth -> -(fullWidth * 0.12f).toInt() },
                            animationSpec = ConceptMotion.spatialPageSpring()
                        ) + scaleIn(
                            initialScale = 0.975f,
                            animationSpec = ConceptMotion.spatialPageSpring()
                        ) + fadeIn(
                            animationSpec = tween(durationMillis = 250, easing = ConceptMotion.EmphasizedDecelerate)
                        )
                    }
                },
                popExitTransition = {
                    val initial = initialState.destination.route.orEmpty()
                    val target = targetState.destination.route.orEmpty()
                    val initTab = mainTabIndex(initial)
                    val tgtTab = mainTabIndex(target)
                    if (initTab >= 0 && tgtTab >= 0) {
                        val dir = if (tgtTab >= initTab) 1 else -1
                        slideOutHorizontally(
                            targetOffsetX = { fullWidth -> -dir * fullWidth },
                            animationSpec = ConceptMotion.coplanarTabSpring()
                        ) + scaleOut(
                            targetScale = 0.965f,
                            animationSpec = ConceptMotion.coplanarTabSpring()
                        ) + fadeOut(
                            animationSpec = tween(durationMillis = 220, easing = ConceptMotion.EmphasizedAccelerate)
                        )
                    } else {
                        // 独立二级页面返回退出：弹性柔顺滑出右侧并渐隐
                        slideOutHorizontally(
                            targetOffsetX = { fullWidth -> (fullWidth * 0.36f).toInt() },
                            animationSpec = ConceptMotion.spatialPageSpring()
                        ) + scaleOut(
                            targetScale = 0.968f,
                            transformOrigin = TransformOrigin(0.85f, 0.5f),
                            animationSpec = ConceptMotion.spatialPageSpring()
                        ) + fadeOut(
                            animationSpec = tween(durationMillis = 240, easing = ConceptMotion.EmphasizedAccelerate)
                        )
                    }
                }
            ) {
                // 发现页（在平板横屏 DUAL_PANE_HOME 模式下：左栏发现页 + 右栏我的页一左一右平铺显示，底栏不显示）
                composable(Screen.Discover.route) {
                    if (navMode == com.concept.music.ui.theme.ConceptNavigationMode.DUAL_PANE_HOME) {
                        androidx.compose.foundation.layout.Row(
                            modifier = Modifier.fillMaxSize()
                        ) {
                            HomeScreen(
                                viewModel = homeViewModel,
                                onSongClick = { song, list ->
                                    musicPlayerViewModel.playSong(song, list)
                                },
                                onPlayPersonalFm = { song, list ->
                                    musicPlayerViewModel.playSong(song, list, isPersonalFm = true)
                                },
                                onSearchClick = {
                                    searchViewModel.resetTabToDefault()
                                    navController.navigate("search") { launchSingleTop = true }
                                },
                                onOpenDailyRecommend = {
                                    navController.navigate("daily_recommend") { launchSingleTop = true }
                                },
                                onOpenNewSongExpress = {
                                    navController.navigate("new_song_express") { launchSingleTop = true }
                                },
                                onOpenRank = { rankId ->
                                    navController.navigate("rank_detail/$rankId") { launchSingleTop = true }
                                },
                                onOpenRadio = { channelId ->
                                    val target = com.concept.music.util.SecurityGuards.encodeSafeNavSegment(channelId.ifBlank { "all" }, "all")
                                    navController.navigate("radio_station/$target") { launchSingleTop = true }
                                },
                                currentSong = currentSong,
                                isPlaying = isPlaying,
                                onTogglePlayPause = { musicPlayerViewModel.togglePlayPause() },
                                onSongMoreClick = { song ->
                                    actionSheetSong = song
                                    actionSheetRemoveCallback = null
                                },
                                isOverlayOpen = showCommentsScreen || showNowPlaying || showViperEffectOverlay || isSubDetail || activeResourceCommentTarget != null,
                                onSubSheetOpenChanged = { isHomeSubSheetOpen = it },
                                modifier = Modifier
                                    .weight(0.53f)
                                    .fillMaxSize()
                            )

                            Box(
                                modifier = Modifier
                                    .width(0.8.dp)
                                    .fillMaxHeight()
                                    .padding(vertical = 18.dp)
                                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f))
                            )

                            LibraryScreen(
                                viewModel = libraryViewModel,
                                onLogin = openLogin,
                                onAccounts = { navController.navigate("accounts") { launchSingleTop = true } },
                                onOpenPlaylist = { playlistId ->
                                    navController.navigate("playlist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(playlistId, "like")}") { launchSingleTop = true }
                                },
                                onOpenSearch = {
                                    searchViewModel.resetTabToDefault()
                                    navController.navigate("search") { launchSingleTop = true }
                                },
                                onOpenSettings = {
                                    navController.navigate("settings") { launchSingleTop = true }
                                },
                                onOpenDownloadQueue = {
                                    navController.navigate("download_queue") { launchSingleTop = true }
                                },
                                onOpenVipCenter = {
                                    navController.navigate("vip_center") { launchSingleTop = true }
                                },
                                onOpenArtist = { artistId ->
                                    navController.navigate("artist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(artistId)}") { launchSingleTop = true }
                                },
                                onOpenAlbum = { albumId ->
                                    navController.navigate("album_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(albumId)}") { launchSingleTop = true }
                                },
                                onPlaySong = { song, list ->
                                    musicPlayerViewModel.playSong(song, list)
                                },
                                onOpenCloudDisk = {
                                    navController.navigate("cloud_disk") { launchSingleTop = true }
                                },
                                onOpenListenRank = {
                                    navController.navigate("listen_rank") { launchSingleTop = true }
                                },
                                onOpenPlaylistSortSheet = { isCreated ->
                                    isGlobalSheetDismissing = false
                                    globalPlaylistSortIsCreatedByMe = isCreated
                                },
                                isOverlayOpen = showCommentsScreen || showNowPlaying || showViperEffectOverlay || isSubDetail || activeResourceCommentTarget != null,
                                onSubSheetOpenChanged = { isLibrarySubSheetOpen = it },
                                modifier = Modifier
                                    .weight(0.47f)
                                    .fillMaxSize()
                            )
                        }
                    } else {
                        HomeScreen(
                            viewModel = homeViewModel,
                            onSongClick = { song, list ->
                                musicPlayerViewModel.playSong(song, list)
                            },
                            onPlayPersonalFm = { song, list ->
                                musicPlayerViewModel.playSong(song, list, isPersonalFm = true)
                            },
                            onSearchClick = {
                                searchViewModel.resetTabToDefault()
                                navController.navigate("search") { launchSingleTop = true }
                            },
                            onOpenDailyRecommend = {
                                navController.navigate("daily_recommend") { launchSingleTop = true }
                            },
                            onOpenNewSongExpress = {
                                navController.navigate("new_song_express") { launchSingleTop = true }
                            },
                            onOpenRank = { rankId ->
                                navController.navigate("rank_detail/$rankId") { launchSingleTop = true }
                            },
                            onOpenRadio = { channelId ->
                                val target = com.concept.music.util.SecurityGuards.encodeSafeNavSegment(channelId.ifBlank { "all" }, "all")
                                navController.navigate("radio_station/$target") { launchSingleTop = true }
                            },
                            currentSong = currentSong,
                            isPlaying = isPlaying,
                            onTogglePlayPause = { musicPlayerViewModel.togglePlayPause() },
                            onSongMoreClick = { song ->
                                actionSheetSong = song
                                actionSheetRemoveCallback = null
                            },
                            isOverlayOpen = showCommentsScreen || showNowPlaying || showViperEffectOverlay || isSubDetail || activeResourceCommentTarget != null,
                            onSubSheetOpenChanged = { isHomeSubSheetOpen = it }
                        )
                    }
                }

                // 每日推荐独立页
                composable("daily_recommend") {
                    DailyRecommendScreen(
                        viewModel = homeViewModel,
                        onBack = { navController.popBackStack() },
                        onSongClick = { song, list ->
                            musicPlayerViewModel.playSong(song, list)
                        },
                        currentSong = currentSong,
                        onSongMoreClick = { song ->
                            actionSheetSong = song
                            actionSheetRemoveCallback = null
                        }
                    )
                }

                // 概念新歌速递独立页
                composable("new_song_express") {
                    NewSongExpressScreen(
                        viewModel = homeViewModel,
                        onBack = { navController.popBackStack() },
                        onSongClick = { song, list ->
                            musicPlayerViewModel.playSong(song, list)
                        },
                        currentSong = currentSong,
                        onSongMoreClick = { song ->
                            actionSheetSong = song
                            actionSheetRemoveCallback = null
                        }
                    )
                }

                // 巅峰排行榜独立页
                composable("rank_detail/{rankId}") { backStackEntry ->
                    val rankId = backStackEntry.arguments?.getString("rankId")?.toIntOrNull() ?: 6666
                    RankDetailScreen(
                        viewModel = homeViewModel,
                        initialRankId = rankId,
                        onBack = { navController.popBackStack() },
                        onSongClick = { song, list ->
                            musicPlayerViewModel.playSong(song, list)
                        },
                        currentSong = currentSong,
                        onSongMoreClick = { song ->
                            actionSheetSong = song
                            actionSheetRemoveCallback = null
                        },
                        onSubSheetOpenChanged = { isHomeSubSheetOpen = it }
                    )
                }

                // 精选场景电台专区独立页
                composable("radio_station/{channelId}") { backStackEntry ->
                    val channelId = backStackEntry.arguments?.getString("channelId") ?: "all"
                    RadioScreen(
                        viewModel = homeViewModel,
                        initialChannelId = channelId,
                        onBack = { navController.popBackStack() },
                        onSongClick = { song, list ->
                            musicPlayerViewModel.playSong(song, list)
                        },
                        currentSong = currentSong,
                        isPlaying = isPlaying,
                        onSongMoreClick = { song ->
                            actionSheetSong = song
                            actionSheetRemoveCallback = null
                        }
                    )
                }

                // 我的页
                composable(Screen.Library.route) {
                    LibraryScreen(
                        viewModel = libraryViewModel,
                        onLogin = openLogin,
                        onAccounts = { navController.navigate("accounts") { launchSingleTop = true } },
                        onOpenPlaylist = { playlistId ->
                            navController.navigate("playlist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(playlistId, "like")}") { launchSingleTop = true }
                        },
                        onOpenSearch = {
                            searchViewModel.resetTabToDefault()
                            navController.navigate("search") { launchSingleTop = true }
                        },
                        onOpenSettings = {
                            navController.navigate("settings") { launchSingleTop = true }
                        },
                        onOpenDownloadQueue = {
                            navController.navigate("download_queue") { launchSingleTop = true }
                        },
                        onOpenVipCenter = {
                            navController.navigate("vip_center") { launchSingleTop = true }
                        },
                        onOpenArtist = { artistId ->
                            navController.navigate("artist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(artistId)}") { launchSingleTop = true }
                        },
                        onOpenAlbum = { albumId ->
                            navController.navigate("album_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(albumId)}") { launchSingleTop = true }
                        },
                        onPlaySong = { song, list ->
                            musicPlayerViewModel.playSong(song, list)
                        },
                        onOpenCloudDisk = {
                            navController.navigate("cloud_disk") { launchSingleTop = true }
                        },
                        onOpenListenRank = {
                            navController.navigate("listen_rank") { launchSingleTop = true }
                        },
                        onOpenPlaylistSortSheet = { isCreated ->
                            isGlobalSheetDismissing = false
                            globalPlaylistSortIsCreatedByMe = isCreated
                        },
                        isOverlayOpen = showCommentsScreen || showNowPlaying || showViperEffectOverlay || isSubDetail || activeResourceCommentTarget != null,
                        onSubSheetOpenChanged = { isLibrarySubSheetOpen = it }
                    )
                }

                // 本地/云盘双页中心独立页面（兼容保留 "cloud_disk" 路由名）
                composable("cloud_disk") {
                    LocalAndCloudMusicScreen(
                        viewModel = libraryViewModel,
                        currentPlayingSongId = currentSong?.id,
                        isPlaying = isPlaying,
                        onBack = { navController.popBackStack() },
                        onLogin = openLogin,
                        onPlaySong = { song, list ->
                            musicPlayerViewModel.playSong(song, list)
                        },
                        onAddNextPlay = { song ->
                            musicPlayerViewModel.playNext(song)
                            Toast.makeText(context, "已加入下一首播放：${song.title}", Toast.LENGTH_SHORT).show()
                        },
                        onOpenSongActions = { song ->
                            actionSheetSong = song
                            actionSheetRemoveCallback = null
                        },
                        onLocalLyricsUpdated = {
                            musicPlayerViewModel.reloadCurrentSongLyric()
                        }
                    )
                }

                // 云端听歌排行独立页面
                composable("listen_rank") {
                    ListenRankScreen(
                        viewModel = libraryViewModel,
                        currentPlayingSongId = currentSong?.id,
                        isPlaying = isPlaying,
                        onBack = { navController.popBackStack() },
                        onPlaySong = { song, list ->
                            musicPlayerViewModel.playSong(song, list)
                        },
                        onOpenArtist = { artistId, artistName, fallbackSongs ->
                            val probeSong = fallbackSongs.firstOrNull()?.copy(
                                artist = artistName.ifBlank { fallbackSongs.first().artist },
                                artistId = artistId.ifBlank { fallbackSongs.first().artistId }
                            ) ?: Song(id = "rank_artist", title = "", artist = artistName, artistId = artistId)
                            navigateToSongArtist(probeSong)
                        },
                        onOpenSongMore = { song ->
                            actionSheetSong = song
                            actionSheetRemoveCallback = null
                        }
                    )
                }

                // VIP 权益中心独立页面
                composable("vip_center") {
                    val account by libraryViewModel.accountState.collectAsState()
                    val vip by libraryViewModel.vipState.collectAsState()
                    val isLoggedIn = account.auth == AuthState.READY
                    VipCenterScreen(
                        state = vip,
                        loggedIn = isLoggedIn,
                        autoClaim = account.current?.autoClaim ?: false,
                        onBack = { navController.popBackStack() },
                        onClaim = { libraryViewModel.claimVip() },
                        onAutoChange = { libraryViewModel.setAuto(it) },
                        onRefresh = { libraryViewModel.refreshAccount() },
                        onLogin = openLogin
                    )
                }

                // 设置与播放偏好中心
                composable("settings") {
                    SettingsScreen(
                        viewModel = musicPlayerViewModel,
                        onBackClick = { navController.popBackStack() },
                        onOpenViperEffect = {
                            navController.navigate("viper_effect") { launchSingleTop = true }
                        }
                    )
                }

                // 蝰蛇音效与专业均衡器独立页面路由
                composable("viper_effect") {
                    ViperSoundEffectScreen(
                        onBack = { navController.popBackStack() }
                    )
                }

                // 下载队列独立页面路由（我的页右上角动态下载图标一键直达）
                composable("download_queue") {
                    com.concept.music.ui.settings.DownloadQueueScreen(
                        onBack = { navController.popBackStack() }
                    )
                }

                // 歌单详情页
                composable("playlist_detail/{playlistId}") { backStackEntry ->
                    val playlistId = backStackEntry.arguments?.getString("playlistId") ?: "like"
                    PlaylistDetailScreen(
                        viewModel = libraryViewModel,
                        playlistId = playlistId,
                        onBack = { navController.popBackStack() },
                        onSongClick = { song, list ->
                            musicPlayerViewModel.playSong(song, list)
                        },
                        onAddNextPlay = { song ->
                            musicPlayerViewModel.playNext(song)
                        },
                        currentSong = currentSong,
                        onSongMoreClick = { song, removeCallback ->
                            actionSheetSong = song
                            actionSheetRemoveCallback = removeCallback
                        },
                        onSharePlaylist = { targetPlaylist ->
                            playlistToShare = targetPlaylist
                        },
                        onOpenPlaylistComments = { targetPlaylist ->
                            val targetId = targetPlaylist.globalCollectionId
                                .ifBlank { targetPlaylist.listCreateGid }
                                .ifBlank { targetPlaylist.id }
                            if (targetId.isNotBlank()) {
                                activeResourceCommentTarget = ResourceCommentOverlayTarget(
                                    targetType = CommentTargetType.PLAYLIST,
                                    resourceId = targetId,
                                    title = targetPlaylist.title,
                                    subtitle = targetPlaylist.creatorName.ifBlank { "${targetPlaylist.trackCount} 首歌曲" },
                                    coverUrl = targetPlaylist.coverUrl
                                )
                            } else {
                                Toast.makeText(context, "该歌单暂不支持查看云端评论", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onOpenDownloadSettings = {
                            navController.navigate("settings") { launchSingleTop = true }
                        },
                        onSubSheetOpenChanged = { isLibrarySubSheetOpen = it }
                    )
                }

                // 专辑详情页
                composable("album_detail/{albumId}") { backStackEntry ->
                    val albumId = backStackEntry.arguments?.getString("albumId") ?: ""
                    AlbumDetailScreen(
                        albumId = albumId,
                        onBack = handleSubPageBack,
                        onSongClick = { song, list ->
                            musicPlayerViewModel.playSong(song, list)
                        },
                        currentSong = currentSong,
                        onSongMoreClick = { song ->
                            actionSheetSong = song
                            actionSheetRemoveCallback = null
                        },
                        onOpenAlbumComments = { targetAlbumId, title, subtitle, coverUrl ->
                            activeResourceCommentTarget = ResourceCommentOverlayTarget(
                                targetType = CommentTargetType.ALBUM,
                                resourceId = targetAlbumId,
                                title = title,
                                subtitle = subtitle,
                                coverUrl = coverUrl
                            )
                        }
                    )
                }

                // 歌手详情页
                composable("artist_detail/{artistId}") { backStackEntry ->
                    val artistId = backStackEntry.arguments?.getString("artistId") ?: ""
                    val followedArtists by libraryViewModel.followedArtists.collectAsState()
                    val isArtistFollowed = libraryViewModel.isArtistFollowed(artistId, followedArtists)
                    ArtistDetailScreen(
                        artistId = artistId,
                        onBack = handleSubPageBack,
                        onSongClick = { song, list ->
                            musicPlayerViewModel.playSong(song, list)
                        },
                        onAlbumClick = { albumId ->
                            navController.navigate("album_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(albumId)}") { launchSingleTop = true }
                        },
                        currentSong = currentSong,
                        onSongMoreClick = { song ->
                            actionSheetSong = song
                            actionSheetRemoveCallback = null
                        },
                        isFollowed = isArtistFollowed,
                        onToggleFollow = { artistItem ->
                            libraryViewModel.toggleFollowArtist(artistItem) { _, _, msg ->
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }

                // 搜索页
                composable("search") {
                    SearchScreen(
                        viewModel = searchViewModel,
                        onBack = { navController.popBackStack() },
                        onSongClick = { song, list ->
                            musicPlayerViewModel.playSong(song, list)
                            showNowPlaying = true
                        },
                        onAlbumClick = { albumId ->
                            navController.navigate("album_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(albumId)}") { launchSingleTop = true }
                        },
                        onPlaylistClick = { playlistId ->
                            navController.navigate("playlist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(playlistId, "like")}") { launchSingleTop = true }
                        },
                        onArtistClick = { artistId ->
                            navController.navigate("artist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(artistId)}") { launchSingleTop = true }
                        },
                        currentSong = currentSong,
                        onSongMoreClick = { song ->
                            actionSheetSong = song
                            actionSheetRemoveCallback = null
                        }
                    )
                }

                // 登录与账号管理
                composable("login") {
                    LoginScreen(libraryViewModel, onBack = { navController.popBackStack() })
                }
                composable("accounts") {
                    AccountsScreen(libraryViewModel, onBack = { navController.popBackStack() }, onLogin = openLogin)
                }


                }
            }
        }

        // 「发现 / 我的」主导航栏：平板竖屏/分屏悬浮于左侧垂直居中 (Alignment.CenterStart)，手机端贴底展示 (Alignment.BottomCenter)
        // 当发现页三大抽屉（猜你喜欢、全部榜单、电台）或我的页心流舱打开时，导航栏与悬浮播放条同步丝滑退场；退出抽屉瞬间同步丝滑浮现
        AnimatedVisibility(
            visible = showBottomNavBar && !isMainSubSheetOpen,
            modifier = Modifier.align(if (adaptiveInfo.isLargeScreenDevice) Alignment.CenterStart else Alignment.BottomCenter),
            enter = if (adaptiveInfo.isLargeScreenDevice) {
                slideInHorizontally(
                    initialOffsetX = { -it },
                    animationSpec = ConceptMotion.spatialSheetSpring()
                ) + fadeIn(animationSpec = tween(durationMillis = 280, easing = ConceptMotion.GentleSpatialEnterEasing))
            } else {
                slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = ConceptMotion.spatialSheetSpring()
                ) + fadeIn(animationSpec = tween(durationMillis = 280, easing = ConceptMotion.GentleSpatialEnterEasing))
            },
            exit = if (adaptiveInfo.isLargeScreenDevice) {
                slideOutHorizontally(
                    targetOffsetX = { -it },
                    animationSpec = tween(durationMillis = 260, easing = ConceptMotion.GentleSpatialExitEasing)
                ) + fadeOut(animationSpec = tween(durationMillis = 210, easing = ConceptMotion.GentleSpatialExitEasing))
            } else {
                slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = tween(durationMillis = 260, easing = ConceptMotion.GentleSpatialExitEasing)
                ) + fadeOut(animationSpec = tween(durationMillis = 210, easing = ConceptMotion.GentleSpatialExitEasing))
            }
        ) {
            BottomNavBar(
                currentRoute = currentRoute,
                onNavigate = { route ->
                    if (route != currentRoute) {
                        navController.navigate(route) {
                            popUpTo(navController.graph.startDestinationId) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                }
            )
        }

        // 固定底部锚点 10.dp：平板端由于悬浮导航栏已移至左侧垂直居中，底部悬浮播放条无需再向上避让底栏，直接贴底居中展示
        val navBarAvoidOffsetPx = with(density) { (-56.dp).toPx() }
        val shouldAvoidBottomNav = !adaptiveInfo.isLargeScreenDevice &&
            !isSubDetail &&
            navMode == com.concept.music.ui.theme.ConceptNavigationMode.BOTTOM_BAR
        val miniBarOffsetYState = animateFloatAsState(
            targetValue = if (shouldAvoidBottomNav) navBarAvoidOffsetPx else 0f,
            animationSpec = ConceptMotion.spatialSheetSpring(),
            label = "miniBarOffsetY"
        )

        if (showFloatingMiniBar) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 10.dp)
                    .graphicsLayer {
                        translationY = miniBarOffsetYState.value
                    }
            ) {
                playerError?.let { error ->
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 4.dp)
                    )
                }

                // 控制条进出播放页及抽屉弹窗：统一纳入 !isMainSubSheetOpen，采用 spatialSheetSpring 丝滑升降渐隐，彻底杜绝退出抽屉时的生硬跳变
                val isMiniBarVisibleOnScreen = currentSong != null &&
                    !showNowPlaying &&
                    !showCommentsScreen &&
                    !showViperEffectOverlay &&
                    !isMainSubSheetOpen
                AnimatedVisibility(
                    visible = currentSong != null && !showNowPlaying && !showViperEffectOverlay && !isMainSubSheetOpen,
                    enter = slideInVertically(
                        initialOffsetY = { (it * 0.85f).toInt() },
                        animationSpec = ConceptMotion.spatialSheetSpring()
                    ) + fadeIn(tween(durationMillis = 280, easing = ConceptMotion.GentleSpatialEnterEasing)),
                    exit = slideOutVertically(
                        targetOffsetY = { (it * 0.85f).toInt() },
                        animationSpec = tween(durationMillis = 250, easing = ConceptMotion.GentleSpatialExitEasing)
                    ) + fadeOut(tween(durationMillis = 200, easing = ConceptMotion.GentleSpatialExitEasing))
                ) {
                    IsolatedMiniPlayerBarHost(
                        viewModel = musicPlayerViewModel,
                        isVisibleOnScreen = isMiniBarVisibleOnScreen,
                        onBarClick = { showNowPlaying = true },
                        onQueueClick = { showGlobalQueueSheet = true }
                    )
                }
            }
        }

        MainGlobalOverlaysHost(
            overlayState = overlayState,
            navController = navController,
            musicPlayerViewModel = musicPlayerViewModel,
            libraryViewModel = libraryViewModel,
            currentSong = currentSong,
            navigateToSingleArtist = navigateToSingleArtist,
            navigateToSongArtist = navigateToSongArtist,
            navigateToSongAlbum = navigateToSongAlbum,
            onLaunchManualLyricPicker = { targetSong ->
                songPendingManualLyricBind = targetSong
                runCatching {
                    manualLyricFilePicker.launch(arrayOf("*/*"))
                }.onFailure {
                    songPendingManualLyricBind = null
                    Toast.makeText(context, "无法打开系统文件选择器", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}
