package com.concept.music

import android.os.Bundle
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.concept.music.data.kugou.AuthState
import com.concept.music.data.model.CommentTargetType
import com.concept.music.data.model.Song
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
import com.concept.music.ui.library.CloudDiskScreen
import com.concept.music.ui.library.LibraryScreen
import com.concept.music.ui.library.ListenRankScreen
import com.concept.music.ui.library.LocalAndCloudMusicScreen
import com.concept.music.ui.library.PlaylistDetailScreen
import com.concept.music.ui.library.PlaylistOrderSortSheet
import com.concept.music.ui.navigation.BottomNavBar
import com.concept.music.ui.navigation.Screen
import com.concept.music.ui.search.SearchScreen
import com.concept.music.ui.settings.SettingsScreen
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.applyDirectionalMotionBlur
import com.concept.music.ui.theme.ConceptMusicTheme
import com.concept.music.ui.viewmodel.HomeViewModel
import com.concept.music.ui.viewmodel.LibraryViewModel
import com.concept.music.ui.viewmodel.MusicPlayerViewModel
import com.concept.music.ui.viewmodel.SearchViewModel

private fun mainTabIndex(route: String): Int = when (route) {
    Screen.Discover.route -> 0
    Screen.Library.route -> 1
    else -> -1
}

private data class ResourceCommentOverlayTarget(
    val targetType: CommentTargetType,
    val resourceId: String,
    val title: String,
    val subtitle: String,
    val coverUrl: String
)

class MainActivity : ComponentActivity() {

    companion object {
        internal val incomingSharedTextFlow = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
        internal val openNowPlayingRequestFlow = kotlinx.coroutines.flow.MutableStateFlow(0L)
        internal val openWidgetStudioRequestFlow = kotlinx.coroutines.flow.MutableStateFlow<Pair<Long, String?>?>(null)
        internal val incomingVoiceSearchFlow = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, Bundle?>?>(null)
    }

    private fun handleIncomingVoiceSearchIntent(intent: android.content.Intent?) {
        if (intent == null) return
        if (intent.action != android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return
        val rawQuery = intent.getStringExtra(android.app.SearchManager.QUERY).orEmpty().trim()
        val extrasCopy = intent.extras?.let { Bundle(it) }
        incomingVoiceSearchFlow.value = rawQuery to extrasCopy
    }

    private fun handleIncomingWidgetIntent(intent: android.content.Intent?) {
        if (intent == null) return
        val wantsNowPlaying = runCatching {
            intent.getBooleanExtra(com.concept.music.service.ConceptMusicWidgetUpdater.EXTRA_OPEN_NOW_PLAYING, false)
        }.getOrDefault(false)
        if (wantsNowPlaying && com.concept.music.util.SecurityGuards.verifyInternalIntent(this, intent)) {
            openNowPlayingRequestFlow.value = System.nanoTime()
            runCatching {
                intent.removeExtra(com.concept.music.service.ConceptMusicWidgetUpdater.EXTRA_OPEN_NOW_PLAYING)
            }
        }
        val wantsWidgetStudio = runCatching {
            intent.getBooleanExtra(com.concept.music.widget.BreezeWidgetActions.EXTRA_OPEN_WIDGET_STUDIO, false)
        }.getOrDefault(false)
        if (wantsWidgetStudio && !BuildConfig.IS_CAR_FLAVOR &&
            com.concept.music.util.SecurityGuards.verifyInternalIntent(this, intent)
        ) {
            val sizeName = runCatching {
                intent.getStringExtra(com.concept.music.widget.BreezeWidgetActions.EXTRA_WIDGET_STUDIO_SIZE_CLASS)
            }.getOrNull()
            openWidgetStudioRequestFlow.value = System.nanoTime() to sizeName
            runCatching {
                intent.removeExtra(com.concept.music.widget.BreezeWidgetActions.EXTRA_OPEN_WIDGET_STUDIO)
                intent.removeExtra(com.concept.music.widget.BreezeWidgetActions.EXTRA_WIDGET_STUDIO_SIZE_CLASS)
            }
        }
    }

    private fun handleIncomingShareIntent(intent: android.content.Intent?) {
        if (intent == null) return
        val textCandidate = runCatching {
            when (intent.action) {
                android.content.Intent.ACTION_SEND -> intent.getStringExtra(android.content.Intent.EXTRA_TEXT)
                android.content.Intent.ACTION_VIEW -> intent.dataString
                else -> null
            }
        }.getOrNull()
            ?.trim()
            ?.take(com.concept.music.util.SecurityGuards.MAX_CLIPBOARD_TEXT_CHARS)
        if (!textCandidate.isNullOrBlank() &&
            com.concept.music.data.share.KugouShareLinkParser.containsKugouShareSignal(textCandidate)
        ) {
            incomingSharedTextFlow.value = textCandidate
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingWidgetIntent(intent)
        handleIncomingVoiceSearchIntent(intent)
        if (!BuildConfig.IS_CAR_FLAVOR) {
            handleIncomingShareIntent(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 读取 App 内部独立主题设置（车机包默认跟随车灯日夜，手机/平板默认幽邃微蓝）
        val isAppDark = com.concept.music.ui.theme.ThemeManager.isDarkTheme(this)
        val activeThemeMode = com.concept.music.ui.theme.ThemeManager.themeMode.value
        setTheme(if (isAppDark) R.style.Theme_ConceptMusic_Dark else R.style.Theme_ConceptMusic_Light)

        // 针对 ColorOS / HyperOS / OriginOS / OneUI 及原生 Android 12+：
        // 通过 SplashScreen.setSplashScreenTheme + UiModeManager.setApplicationNightMode 双重持久化启动页主题，
        // 确保幽邃微蓝(深色)与水彩浸润(浅色)两套启动页颜色与 App 主题 100% 统一，不受手机系统暗色模式影响
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            runCatching {
                splashScreen.setSplashScreenTheme(
                    com.concept.music.ui.theme.ThemeManager.resolveSplashThemeResId(activeThemeMode)
                )
                val targetSplashBgColor = getColor(
                    if (isAppDark) R.color.concept_window_bg_dark else R.color.concept_window_bg_light
                )
                splashScreen.setOnExitAnimationListener { splashScreenView ->
                    runCatching { splashScreenView.setBackgroundColor(targetSplashBgColor) }
                    runCatching { splashScreenView.iconView?.alpha = 0f }
                    runCatching { splashScreenView.remove() }
                }
            }
        }
        com.concept.music.ui.theme.ThemeManager.syncSystemSplashAndNightMode(this, activeThemeMode)
        super.onCreate(savedInstanceState)
        handleIncomingWidgetIntent(intent)
        handleIncomingVoiceSearchIntent(intent)
        if (!BuildConfig.IS_CAR_FLAVOR) {
            handleIncomingShareIntent(intent)
        }
        // 严格区分手机版 (phone)、平板版 (tablet) 与车机独立版 (car)：
        // - 平板版与车机独立版：放开全方向自由旋转与分屏多窗口自适应（兼容比亚迪 DiLink 旋转屏与高德/百度 1/3 分屏）
        // - 手机版：主界面及常规页面严格锁定竖屏，仅在播放页进入横屏时切换
        if (!BuildConfig.IS_TABLET_FLAVOR && !BuildConfig.IS_CAR_FLAVOR) {
            runCatching { requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        } else {
            runCatching { requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        }
        val windowBgRes = if (isAppDark) R.drawable.bg_splash_window_dark else R.drawable.bg_splash_window_light
        runCatching { window.setBackgroundDrawableResource(windowBgRes) }
        requestHighRefreshRateDisplayMode()
        if (isAppDark) {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            )
        } else {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
            )
        }

        setContent {
            ConceptMusicTheme {
                // 通过 Gradle Flavor SourceSet 路由：phone/tablet 挂载 MainContent()，car 挂载 CarCockpitRoot()
                AppRootEntry()
            }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        com.concept.music.widget.BreezeWidgetManager.onAppThemeChanged(this)
        if (BuildConfig.IS_CAR_FLAVOR) {
            val isDarkNow = com.concept.music.ui.theme.ThemeManager.isDarkTheme(this)
            if (isDarkNow) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                    navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                )
            } else {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
                    navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        requestHighRefreshRateDisplayMode()
        if (BuildConfig.IS_CAR_FLAVOR) {
            com.concept.music.ui.theme.CarPerformanceManager.refreshHardwareAndThermal(this)
        } else {
            SystemLyricBridge.onHostResumed(this)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            requestHighRefreshRateDisplayMode()
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (com.concept.music.service.PlaybackService.handleHeadsetKeyEvent(applicationContext, event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * 主动申请屏幕支持的最高物理刷新率档位（120Hz / 144Hz），
     * 并在 Android 15+ (API 35+) 显式声明高刷新率投票，防止系统 ARR / OEM LTPO 误将应用降档至 60Hz。
     */
    private fun requestHighRefreshRateDisplayMode() {
        runCatching {
            val currentDisplay = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            } ?: return
            val modes = currentDisplay.supportedModes
            val currentMode = currentDisplay.mode
            val bestMode = modes
                .filter { it.physicalWidth == currentMode.physicalWidth && it.physicalHeight == currentMode.physicalHeight }
                .maxByOrNull { it.refreshRate }
                ?: modes.maxByOrNull { it.refreshRate }
            if (bestMode != null && bestMode.refreshRate >= 90f) {
                val params = window.attributes
                if (params.preferredDisplayModeId != bestMode.modeId || params.preferredRefreshRate != bestMode.refreshRate) {
                    params.preferredDisplayModeId = bestMode.modeId
                    params.preferredRefreshRate = bestMode.refreshRate
                    window.attributes = params
                }
                applyHighFrameRateVoteIfSupported(bestMode.refreshRate)
            }
        }
    }

    private fun applyHighFrameRateVoteIfSupported(targetRefreshRate: Float) {
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            runCatching {
                val method = android.view.View::class.java.getMethod(
                    "setRequestedFrameRate",
                    Float::class.javaPrimitiveType
                )
                method.invoke(window.decorView, targetRefreshRate)
            }
        }
    }
}

@Composable
fun MainContent(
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

    var showNowPlaying by remember { mutableStateOf(false) }
    var nowPlayingInnerBackInterceptor by remember { mutableStateOf<(() -> Boolean)?>(null) }
    var showGlobalQueueSheet by remember { mutableStateOf(false) }
    var showCommentsScreen by remember { mutableStateOf(false) }
    var activeResourceCommentTarget by remember { mutableStateOf<ResourceCommentOverlayTarget?>(null) }
    var showViperEffectOverlay by remember { mutableStateOf(false) }

    // 记录从全屏播放页跳转到子页面（如歌手主页/专辑详情）前的底层回退栈 Entry ID，
    // 当用户在子页面点击左上角返回或触发系统手势返回到该 Entry 时，自动恢复打开全屏播放页
    var reopenNowPlayingAtBackStackId by remember { mutableStateOf<String?>(null) }
    var reopenNowPlayingOnSameRouteBack by remember { mutableStateOf(false) }

    var actionSheetSong by remember { mutableStateOf<Song?>(null) }
    var actionSheetRemoveCallback by remember { mutableStateOf<(() -> Unit)?>(null) }
    var songToAddToPlaylist by remember { mutableStateOf<Song?>(null) }
    var showCreatePlaylistFromGlobal by remember { mutableStateOf(false) }
    var detailSheetSong by remember { mutableStateOf<Song?>(null) }
    var songToDownload by remember { mutableStateOf<Song?>(null) }
    var songToShare by remember { mutableStateOf<Song?>(null) }
    var songPendingManualLyricBind by remember { mutableStateOf<Song?>(null) }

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
    var playlistToShare by remember { mutableStateOf<com.concept.music.data.model.Playlist?>(null) }
    var detectedSharedTarget by remember { mutableStateOf<com.concept.music.data.share.ResolvedSharedMusicTarget?>(null) }
    var multiArtistPickerSong by remember { mutableStateOf<Song?>(null) }
    var isHomeSubSheetOpen by remember { mutableStateOf(false) }
    var isLibrarySubSheetOpen by remember { mutableStateOf(false) }
    var globalPlaylistSortIsCreatedByMe by remember { mutableStateOf<Boolean?>(null) }
    var isGlobalSheetDismissing by remember { mutableStateOf(false) }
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
                        onBarClick = { showNowPlaying = true },
                        onQueueClick = { showGlobalQueueSheet = true }
                    )
                }
            }
        }

        // 从底部悬浮控制条点击队列按钮直接弹出的播放队列抽屉
        if (showGlobalQueueSheet && !showNowPlaying) {
            val playerUiState by musicPlayerViewModel.uiState.collectAsState()
            QueueBottomSheet(
                queue = playerUiState.playlistQueue,
                currentIndex = playerUiState.currentIndex,
                recentQueues = playerUiState.recentQueues,
                activeQueueId = playerUiState.activeQueueId,
                playMode = playerUiState.playMode,
                climaxModeEnabled = playerUiState.climaxModeEnabled,
                onToggleClimaxMode = { musicPlayerViewModel.toggleClimaxMode() },
                onCyclePlayMode = { musicPlayerViewModel.cyclePlayMode() },
                onSwitchRecentQueue = { musicPlayerViewModel.switchToRecentQueue(it) },
                onDeleteRecentQueue = { musicPlayerViewModel.deleteRecentQueue(it) },
                onDismiss = { showGlobalQueueSheet = false },
                onSongClick = { song ->
                    musicPlayerViewModel.playSong(song, playerUiState.playlistQueue)
                    showGlobalQueueSheet = false
                },
                onRemoveSong = { musicPlayerViewModel.removeFromQueue(it) },
                onClear = { musicPlayerViewModel.clearQueue() },
                onReorderQueueByMood = { mode -> musicPlayerViewModel.reorderQueueByMood(mode) },
                onMoveQueueItem = { fromIdx, toIdx -> musicPlayerViewModel.moveQueueItem(fromIdx, toIdx) }
            )
        }

        // 常驻根层级播放页返回拦截器（脱离 AnimatedVisibility 生命周期）：
        // 彻底修复后台点击小组件经 onNewIntent 打开播放页后，ColorOS / Android 14+ 预测性返回漏截直接退回桌面的问题，
        // 确保按返回键先逐级收起内部面板，再平滑收起播放页停留在微风音乐主界面内。
        androidx.activity.compose.BackHandler(
            enabled = showNowPlaying &&
                currentSong != null &&
                !showCommentsScreen &&
                !showViperEffectOverlay &&
                activeResourceCommentTarget == null &&
                actionSheetSong == null &&
                songToAddToPlaylist == null &&
                !showCreatePlaylistFromGlobal &&
                detailSheetSong == null &&
                songToDownload == null &&
                songToShare == null &&
                playlistToShare == null &&
                detectedSharedTarget == null &&
                multiArtistPickerSong == null
        ) {
            val consumedByInner = nowPlayingInnerBackInterceptor?.invoke() == true
            if (!consumedByInner) {
                showNowPlaying = false
                reopenNowPlayingAtBackStackId = null
                reopenNowPlayingOnSameRouteBack = false
            }
        }

        // 精准计算全屏播放页当前是否真正在屏幕前台无遮挡可见：
        // 只要不在播放页（含退场动画期间）或被评论页/蝰蛇音效页/资源评论/下载/详情弹窗覆盖，立即向播放页下发 false 彻底挂起全部后台渲染。
        val isNowPlayingVisibleOnScreen = showNowPlaying &&
            currentSong != null &&
            !showCommentsScreen &&
            !showViperEffectOverlay &&
            activeResourceCommentTarget == null &&
            songToDownload == null &&
            detailSheetSong == null

        // 沉浸式全屏 Edge-to-Edge 播放器（100% 满屏宽度零缩放 + 450ms/390ms 无过冲柔顺曲线，彻底杜绝进出抖动与四周白边）
        AnimatedVisibility(
            visible = showNowPlaying && currentSong != null,
            enter = slideInVertically(
                initialOffsetY = { it },
                animationSpec = tween(durationMillis = 450, easing = ConceptMotion.GentleSpatialEnterEasing)
            ) + fadeIn(tween(durationMillis = 360, easing = ConceptMotion.GentleSpatialEnterEasing)),
            exit = slideOutVertically(
                targetOffsetY = { it },
                animationSpec = tween(durationMillis = 390, easing = ConceptMotion.GentleSpatialExitEasing)
            ) + fadeOut(tween(durationMillis = 320, easing = ConceptMotion.GentleSpatialExitEasing))
        ) {
            IsolatedNowPlayingHost(
                musicPlayerViewModel = musicPlayerViewModel,
                libraryViewModel = libraryViewModel,
                isVisibleOnScreen = isNowPlayingVisibleOnScreen,
                onDismiss = {
                    showNowPlaying = false
                    reopenNowPlayingAtBackStackId = null
                    reopenNowPlayingOnSameRouteBack = false
                },
                onAddToPlaylist = { songToAddToPlaylist = it },
                onOpenComments = {
                    musicPlayerViewModel.openCommentsForSong(currentSong)
                    showCommentsScreen = true
                },
                onOpenViperEffectPage = {
                    showViperEffectOverlay = true
                },
                onOpenArtist = navigateToSongArtist,
                onOpenSingleArtist = navigateToSingleArtist,
                onOpenAlbum = navigateToSongAlbum,
                onRegisterInnerBackHandler = { interceptor ->
                    nowPlayingInnerBackInterceptor = interceptor
                }
            )
        }

        // 从播放页进入的独立全屏「蝰蛇音效与专业均衡器」页面（440ms/380ms 满屏柔顺侧滑，无缩放露白）
        AnimatedVisibility(
            visible = showViperEffectOverlay,
            enter = slideInHorizontally(
                initialOffsetX = { it },
                animationSpec = tween(durationMillis = 440, easing = ConceptMotion.GentleSpatialEnterEasing)
            ) + fadeIn(tween(durationMillis = 360, easing = ConceptMotion.GentleSpatialEnterEasing)),
            exit = slideOutHorizontally(
                targetOffsetX = { it },
                animationSpec = tween(durationMillis = 380, easing = ConceptMotion.GentleSpatialExitEasing)
            ) + fadeOut(tween(durationMillis = 300, easing = ConceptMotion.GentleSpatialExitEasing))
        ) {
            ViperSoundEffectScreen(
                onBack = { showViperEffectOverlay = false }
            )
        }

        // 独立全屏评论浮层（440ms/380ms 满屏柔顺滑入滑出，无缩放露白）
        AnimatedVisibility(
            visible = showCommentsScreen,
            enter = slideInVertically(
                initialOffsetY = { it },
                animationSpec = tween(durationMillis = 440, easing = ConceptMotion.GentleSpatialEnterEasing)
            ) + fadeIn(tween(durationMillis = 360, easing = ConceptMotion.GentleSpatialEnterEasing)),
            exit = slideOutVertically(
                targetOffsetY = { it },
                animationSpec = tween(durationMillis = 380, easing = ConceptMotion.GentleSpatialExitEasing)
            ) + fadeOut(tween(durationMillis = 300, easing = ConceptMotion.GentleSpatialExitEasing))
        ) {
            val playerUiState by musicPlayerViewModel.uiState.collectAsState()
            val accountSnapshot by VipManager.accounts.state.collectAsState()
            val userAvatar = accountSnapshot.profile?.avatarUrl ?: ""
            CommentsScreen(
                song = playerUiState.commentTargetSong ?: playerUiState.currentSong,
                comments = playerUiState.comments,
                totalCount = playerUiState.commentCount,
                loading = playerUiState.commentsLoading,
                currentType = playerUiState.commentType,
                hasMore = playerUiState.commentsHasMore,
                currentUserAvatar = userAvatar,
                currentUserId = accountSnapshot.currentId.orEmpty(),
                onBack = {
                    showCommentsScreen = false
                    musicPlayerViewModel.closeCommentsForTargetSong()
                },
                onTabSelected = { musicPlayerViewModel.setCommentType(it) },
                onLoadMore = { musicPlayerViewModel.loadComments(isRefresh = false) },
                onRefresh = { musicPlayerViewModel.loadComments(isRefresh = true) },
                onLoadReplies = { musicPlayerViewModel.loadCommentReplies(it) },
                onSyncReplyCount = { cid, cnt, replies ->
                    musicPlayerViewModel.syncCommentReplyCount(cid, cnt, replies)
                },
                onPostComment = { content, replyId, replyUser, onResult ->
                    musicPlayerViewModel.postComment(content, replyId, replyUser, onResult)
                },
                onLikeComment = { musicPlayerViewModel.likeComment(it) },
                onDeleteComment = { commentId, tid, onResult ->
                    musicPlayerViewModel.deleteSongComment(commentId, tid, onResult)
                }
            )
        }

        // 独立歌单 / 专辑评论浮层
        AnimatedVisibility(
            visible = activeResourceCommentTarget != null,
            enter = slideInVertically(
                initialOffsetY = { it },
                animationSpec = tween(durationMillis = 440, easing = ConceptMotion.GentleSpatialEnterEasing)
            ) + fadeIn(tween(durationMillis = 360, easing = ConceptMotion.GentleSpatialEnterEasing)),
            exit = slideOutVertically(
                targetOffsetY = { it },
                animationSpec = tween(durationMillis = 380, easing = ConceptMotion.GentleSpatialExitEasing)
            ) + fadeOut(tween(durationMillis = 300, easing = ConceptMotion.GentleSpatialExitEasing))
        ) {
            val target = activeResourceCommentTarget
            if (target != null) {
                ResourceCommentsScreen(
                    targetType = target.targetType,
                    resourceId = target.resourceId,
                    resourceTitle = target.title,
                    resourceSubtitle = target.subtitle,
                    resourceCoverUrl = target.coverUrl,
                    onBack = { activeResourceCommentTarget = null }
                )
            }
        }

        if (actionSheetSong != null) {
            val targetSong = actionSheetSong!!
            val likedSongs by libraryViewModel.likedSongs.collectAsState()
            val isTargetLiked = libraryViewModel.isSongLiked(targetSong, likedSongs)
            SongActionBottomSheet(
                song = targetSong,
                isFavorite = isTargetLiked,
                onDismiss = {
                    actionSheetSong = null
                    actionSheetRemoveCallback = null
                },
                onPlayNow = {
                    musicPlayerViewModel.playSongInCurrentQueue(targetSong)
                },
                onPlayNext = {
                    musicPlayerViewModel.playNext(targetSong)
                    Toast.makeText(context, "已加入下一首播放：${targetSong.title}", Toast.LENGTH_SHORT).show()
                },
                onToggleFavorite = {
                    libraryViewModel.toggleFavorite(targetSong) { _, _, msg ->
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                },
                onAddToPlaylist = {
                    songToAddToPlaylist = targetSong
                },
                onShareSong = {
                    songToShare = targetSong
                },
                onDownloadSong = {
                    songToDownload = targetSong
                },
                onOpenComments = {
                    musicPlayerViewModel.openCommentsForSong(targetSong)
                    showCommentsScreen = true
                },
                onOpenArtist = if (targetSong.artist.isNotBlank()) {
                    { navigateToSongArtist(targetSong) }
                } else null,
                onOpenAlbum = { navigateToSongAlbum(targetSong) },
                onOpenSongDetail = {
                    detailSheetSong = targetSong
                },
                onRemoveFromCurrentPlaylist = actionSheetRemoveCallback,
                onBindLocalLyric = if (targetSong.isLocalSong) {
                    {
                        songPendingManualLyricBind = targetSong
                        runCatching {
                            manualLyricFilePicker.launch(arrayOf("*/*"))
                        }.onFailure {
                            songPendingManualLyricBind = null
                            Toast.makeText(context, "无法打开系统文件选择器", Toast.LENGTH_SHORT).show()
                        }
                    }
                } else null,
                onRemoveLocalSong = if (targetSong.isLocalSong) {
                    {
                        libraryViewModel.removeLocalTrack(targetSong.id) { msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                } else null
            )
        }

        val sortIsCreated = globalPlaylistSortIsCreatedByMe
        if (sortIsCreated != null) {
            val playlists by libraryViewModel.playlists.collectAsState()
            val sortableList = remember(playlists, sortIsCreated) {
                if (sortIsCreated) playlists.filter { it.isCreatedByMe && !it.isLiked && !it.isPureLocalPlaylist }
                else playlists.filter { !it.isCreatedByMe && !it.isLiked }
            }
            if (sortableList.size >= 2) {
                PlaylistOrderSortSheet(
                    title = if (sortIsCreated) "调整自建歌单云端顺序" else "调整收藏歌单云端顺序",
                    playlists = sortableList,
                    onSaveOrder = { ordered, onDone ->
                        libraryViewModel.reorderUserPlaylists(sortIsCreated, ordered) { ok, msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            onDone(ok)
                        }
                    },
                    onDismissStart = { isGlobalSheetDismissing = true },
                    onDismiss = {
                        globalPlaylistSortIsCreatedByMe = null
                        isGlobalSheetDismissing = false
                    }
                )
            } else {
                LaunchedEffect(sortIsCreated) {
                    globalPlaylistSortIsCreatedByMe = null
                    isGlobalSheetDismissing = false
                }
            }
        }

        if (songToAddToPlaylist != null) {
            val targetSong = songToAddToPlaylist!!
            val playlists by libraryViewModel.playlists.collectAsState()
            AddToPlaylistDialog(
                song = targetSong,
                playlists = playlists,
                headerSubtitleOverride = if (targetSong.isLocalSong) {
                    "本地歌曲仅保存在本机，不会同步到云端"
                } else null,
                createPlaylistHint = if (targetSong.isLocalSong) {
                    "将创建纯本地歌单，不同步云端"
                } else null,
                onSelectPlaylist = { targetPl ->
                    songToAddToPlaylist = null
                    libraryViewModel.addSongToPlaylist(targetPl, targetSong) { _, msg ->
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                },
                onCreateNewPlaylist = {
                    showCreatePlaylistFromGlobal = true
                },
                onDismiss = { songToAddToPlaylist = null }
            )
        }

        if (showCreatePlaylistFromGlobal) {
            val pendingSong = songToAddToPlaylist
            val createLocalOnly = pendingSong?.isLocalSong == true
            CreatePlaylistDialog(
                title = if (createLocalOnly) "新建本地歌单" else "新建歌单",
                subtitle = if (createLocalOnly) {
                    "纯本地歌单仅保存在本机，不会同步云端，并会立即加入当前本地歌曲"
                } else {
                    "输入歌单名称，创建专属音乐集"
                },
                onDismiss = { showCreatePlaylistFromGlobal = false },
                onConfirmWithCallback = { name, onComplete ->
                    if (createLocalOnly) {
                        libraryViewModel.createLocalOnlyPlaylist(
                            name = name,
                            initialSongs = listOfNotNull(pendingSong),
                            onCreatedPlaylist = { createdPl ->
                                if (createdPl != null) {
                                    songToAddToPlaylist = null
                                }
                            },
                            onResult = { success, msg ->
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                onComplete(success)
                            }
                        )
                    } else {
                        libraryViewModel.createPlaylist(
                            name = name,
                            onCreatedPlaylist = { createdPl ->
                                if (createdPl != null && pendingSong != null) {
                                    songToAddToPlaylist = null
                                    libraryViewModel.addSongToPlaylist(createdPl, pendingSong) { _, addMsg ->
                                        Toast.makeText(context, addMsg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            onResult = { success, msg ->
                                if (!success || pendingSong == null) {
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                                onComplete(success)
                            }
                        )
                    }
                }
            )
        }

        if (detailSheetSong != null) {
            val detail = remember(detailSheetSong) {
                VipManager.music.songDetail(detailSheetSong!!)
            }
            SongDetailSheet(
                detail = detail,
                onDismiss = { detailSheetSong = null }
            )
        }

        if (songToDownload != null) {
            com.concept.music.ui.components.SongDownloadDialog(
                song = songToDownload!!,
                onDismiss = { songToDownload = null },
                onOpenDownloadSettings = {
                    songToDownload = null
                    showNowPlaying = false
                    navController.navigate("settings") { launchSingleTop = true }
                }
            )
        }

        if (songToShare != null) {
            val shareTarget = songToShare!!
            com.concept.music.ui.components.ShareMusicBottomSheet(
                song = shareTarget,
                onDismiss = { songToShare = null }
            )
        }

        if (playlistToShare != null) {
            val sharePlaylistTarget = playlistToShare!!
            com.concept.music.ui.components.ShareMusicBottomSheet(
                playlist = sharePlaylistTarget,
                onDismiss = { playlistToShare = null }
            )
        }

        if (detectedSharedTarget != null) {
            val target = detectedSharedTarget!!
            com.concept.music.ui.components.DetectedShareLinkDialog(
                target = target,
                onDismiss = { detectedSharedTarget = null },
                onPlaySongNow = { sharedSong ->
                    musicPlayerViewModel.playSongInCurrentQueue(sharedSong)
                    showNowPlaying = true
                },
                onPlaySongNext = { sharedSong ->
                    musicPlayerViewModel.playNext(sharedSong)
                    Toast.makeText(context, "已加入下一首播放：${sharedSong.title}", Toast.LENGTH_SHORT).show()
                },
                onOpenPlaylist = { playlistId, _, fallbackSongs ->
                    if (playlistId.isNotBlank() && !playlistId.startsWith("shared_playlist_")) {
                        showNowPlaying = false
                        navController.navigate("playlist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(playlistId, "like")}") { launchSingleTop = true }
                    } else if (fallbackSongs.isNotEmpty()) {
                        musicPlayerViewModel.playSong(fallbackSongs.first(), fallbackSongs)
                        showNowPlaying = true
                    }
                }
            )
        }

        if (multiArtistPickerSong != null) {
            val pickerSong = multiArtistPickerSong!!
            val artistNames = remember(pickerSong.artist) {
                com.concept.music.ui.components.parseSongArtistNames(pickerSong.artist)
            }
            com.concept.music.ui.components.ArtistSelectionFloatingDialog(
                song = pickerSong,
                artistNames = artistNames,
                isPlayerStyle = false,
                onSelectArtist = { chosenName, resolvedId ->
                    multiArtistPickerSong = null
                    navigateToSingleArtist(chosenName, resolvedId)
                },
                onDismiss = { multiArtistPickerSong = null }
            )
        }

        // 独立隔离状态订阅的「桌面歌词」宿主
        IsolatedDesktopLyricHost(
            viewModel = musicPlayerViewModel,
            visible = !showViperEffectOverlay,
            onOpenPlayer = { showNowPlaying = true }
        )

        // 独立隔离状态订阅的手机端「首次车载蓝牙连接询问卡」宿主（平板版自动静默旁路）
        com.concept.music.ui.components.IsolatedCarBluetoothPromptHost(
            visible = !showViperEffectOverlay,
            onDecisionApplied = { musicPlayerViewModel.notifyCarLyricOffsetChanged() }
        )

        // 独立隔离状态订阅的桌面小组件红心状态同步叶子组件（避免在 MainContent 根层订阅 likedSongs）
        IsolatedWidgetFavoriteSyncHost(
            musicPlayerViewModel = musicPlayerViewModel,
            libraryViewModel = libraryViewModel
        )
    }
}

@Composable
private fun IsolatedWidgetFavoriteSyncHost(
    musicPlayerViewModel: MusicPlayerViewModel,
    libraryViewModel: LibraryViewModel
) {
    val context = LocalContext.current
    val playerState by musicPlayerViewModel.uiState.collectAsState()
    val likedSongs by libraryViewModel.likedSongs.collectAsState()
    val currentSong = playerState.currentSong
    val isLiked = remember(currentSong?.id, likedSongs) {
        libraryViewModel.isSongLiked(currentSong, likedSongs)
    }
    LaunchedEffect(currentSong?.id, isLiked) {
        if (currentSong != null) {
            com.concept.music.service.ConceptMusicWidgetUpdater.updateState(
                context = context.applicationContext,
                isFavorite = isLiked
            )
        }
    }
}

@Composable
private fun IsolatedMiniPlayerBarHost(
    viewModel: MusicPlayerViewModel,
    onBarClick: () -> Unit,
    onQueueClick: () -> Unit
) {
    val playerUiState by viewModel.uiState.collectAsState()
    val positionProvider = remember(viewModel) { { viewModel.currentSmoothPositionMs() } }
    MiniPlayerBar(
        currentSong = playerUiState.currentSong,
        isPlaying = playerUiState.isPlaying,
        currentPositionMs = playerUiState.currentPositionMs,
        durationMs = playerUiState.durationMs,
        positionProvider = positionProvider,
        onTogglePlay = { viewModel.togglePlayPause() },
        onNextClick = { viewModel.skipToNext() },
        onPreviousClick = { viewModel.skipToPrevious() },
        onBarClick = onBarClick,
        onQueueClick = onQueueClick
    )
}

@Composable
private fun CoverPrewarmEffect(homeViewModel: HomeViewModel) {
    val context = LocalContext.current
    val dailySongsForPrewarm by homeViewModel.dailyRecommendSongs.collectAsState()
    val fmSongsForPrewarm by homeViewModel.personalFmSongs.collectAsState()
    val newSongsForPrewarm by homeViewModel.currentNewSongs.collectAsState()
    LaunchedEffect(dailySongsForPrewarm.firstOrNull()?.coverUrl, fmSongsForPrewarm.firstOrNull()?.coverUrl, newSongsForPrewarm.size) {
        withContext(Dispatchers.IO) {
            val urlsToPrewarm = buildList {
                dailySongsForPrewarm.take(3).forEach { if (it.coverUrl.isNotBlank()) add(it.coverUrl) }
                fmSongsForPrewarm.take(3).forEach { if (it.coverUrl.isNotBlank()) add(it.coverUrl) }
                newSongsForPrewarm.take(6).forEach { if (it.coverUrl.isNotBlank()) add(it.coverUrl) }
            }.distinct()
            if (urlsToPrewarm.isEmpty()) return@withContext
            val imageLoader = coil.Coil.imageLoader(context)
            urlsToPrewarm.forEach { url ->
                val thumb150 = com.concept.music.ui.components.normalizeKugouThumbUrl(url, "150")
                if (thumb150.isNotEmpty()) {
                    runCatching {
                        imageLoader.enqueue(
                            coil.request.ImageRequest.Builder(context)
                                .data(thumb150)
                                .size(144, 144)
                                .precision(coil.size.Precision.INEXACT)
                                .memoryCacheKey("${thumb150}_s144")
                                .diskCacheKey(thumb150)
                                .allowHardware(false)
                                .crossfade(false)
                                .build()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IsolatedNowPlayingHost(
    musicPlayerViewModel: MusicPlayerViewModel,
    libraryViewModel: LibraryViewModel,
    isVisibleOnScreen: Boolean = true,
    onDismiss: () -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onOpenComments: () -> Unit,
    onOpenViperEffectPage: () -> Unit,
    onOpenArtist: (Song) -> Unit = {},
    onOpenSingleArtist: ((artistName: String, resolvedArtistId: String?) -> Unit)? = null,
    onOpenAlbum: (Song) -> Unit = {},
    onRegisterInnerBackHandler: (((() -> Boolean))?) -> Unit = {}
) {
    val context = LocalContext.current
    val playerUiState by musicPlayerViewModel.uiState.collectAsState()
    val currentSong = playerUiState.currentSong ?: return
    val likedSongs by libraryViewModel.likedSongs.collectAsState()
    val isCurrentSongLiked = libraryViewModel.isSongLiked(currentSong, likedSongs)
    val positionProvider = remember(musicPlayerViewModel) { { musicPlayerViewModel.currentSmoothPositionMs() } }

    NowPlayingSheet(
        song = currentSong,
        isPlaying = playerUiState.isPlaying,
        isVisibleOnScreen = isVisibleOnScreen,
        currentPositionMs = playerUiState.currentPositionMs,
        durationMs = playerUiState.durationMs,
        positionProvider = positionProvider,
        playMode = playerUiState.playMode,
        currentQualityLabel = playerUiState.currentQualityLabel,
        lyricData = playerUiState.currentLyric,
        currentLyricIndex = playerUiState.currentLyricIndex,
        queue = playerUiState.playlistQueue,
        currentIndex = playerUiState.currentIndex,
        recentQueues = playerUiState.recentQueues,
        activeQueueId = playerUiState.activeQueueId,
        onSwitchRecentQueue = { musicPlayerViewModel.switchToRecentQueue(it) },
        onDeleteRecentQueue = { musicPlayerViewModel.deleteRecentQueue(it) },
        coverStyle = playerUiState.coverStyle,
        playerBackgroundStyle = playerUiState.playerBackgroundStyle,
        dynamicCoverAccentEnabled = playerUiState.dynamicCoverAccentEnabled,
        onSelectCoverStyle = { musicPlayerViewModel.setCoverStyle(it) },
        onSelectPlayerBackgroundStyle = { musicPlayerViewModel.setPlayerBackgroundStyle(it) },
        onSetDynamicCoverAccentEnabled = { musicPlayerViewModel.setDynamicCoverAccentEnabled(it) },
        showTranslation = playerUiState.showTranslation,
        showPhonetic = playerUiState.showPhonetic,
        onToggleTranslation = { musicPlayerViewModel.toggleTranslation() },
        onTogglePhonetic = { musicPlayerViewModel.togglePhonetic() },
        lyricFontSize = playerUiState.lyricFontSize,
        lyricTranslationScale = playerUiState.lyricTranslationScale,
        lyricAlignment = playerUiState.lyricAlignment,
        lyricWordByWord = playerUiState.lyricWordByWord,
        lyricBlurEnabled = playerUiState.lyricBlurEnabled,
        lyricBlurIntensity = playerUiState.lyricBlurIntensity,
        lyricLineSpacing = playerUiState.lyricLineSpacing,
        lyricOffsetMs = playerUiState.effectiveLyricOffsetMs,
        manualLyricOffsetMs = playerUiState.lyricOffsetMs,
        bluetoothLyricOffsetMs = playerUiState.effectiveLyricOffsetMs - playerUiState.lyricOffsetMs,
        isCarLyricCompensationActive = playerUiState.isCarModeActive,
        lyricHighlightTheme = playerUiState.lyricHighlightTheme,
        lyricBackgroundDim = playerUiState.lyricBackgroundDim,
        lyricKeepScreenOn = playerUiState.lyricKeepScreenOn,
        commentCount = playerUiState.commentCount,
        playbackSpeed = playerUiState.playbackSpeed,
        playbackPitch = playerUiState.playbackPitch,
        linkPitchToSpeed = playerUiState.linkPitchToSpeed,
        sleepTimerRemainingSec = playerUiState.sleepTimerRemainingSec,
        sleepStopAfterCurrentSong = playerUiState.sleepStopAfterCurrentSong,
        sleepPendingStopAtTrackEnd = playerUiState.sleepPendingStopAtTrackEnd,
        climaxModeEnabled = playerUiState.climaxModeEnabled,
        climaxUnlockedForCurrentSong = playerUiState.climaxUnlockedForCurrentSong,
        accompanyModeEnabled = playerUiState.accompanyModeEnabled,
        isFavorite = isCurrentSongLiked,
        onToggleFavorite = {
            libraryViewModel.toggleFavorite(currentSong) { _, _, msg ->
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        },
        onAddToPlaylist = {
            onAddToPlaylist(currentSong)
        },
        onSetLyricFontSize = { musicPlayerViewModel.setLyricFontSize(it) },
        onSetLyricTranslationScale = { musicPlayerViewModel.setLyricTranslationScale(it) },
        onSetLyricAlignment = { musicPlayerViewModel.setLyricAlignment(it) },
        onSetLyricWordByWord = { musicPlayerViewModel.setLyricWordByWord(it) },
        onSetLyricBlurEnabled = { musicPlayerViewModel.setLyricBlurEnabled(it) },
        onSetLyricBlurIntensity = { musicPlayerViewModel.setLyricBlurIntensity(it) },
        onSetLyricLineSpacing = { musicPlayerViewModel.setLyricLineSpacing(it) },
        onSetLyricOffsetMs = { musicPlayerViewModel.setLyricOffsetMs(it) },
        onSetLyricHighlightTheme = { musicPlayerViewModel.setLyricHighlightTheme(it) },
        onSetLyricBackgroundDim = { musicPlayerViewModel.setLyricBackgroundDim(it) },
        onSetLyricKeepScreenOn = { musicPlayerViewModel.setLyricKeepScreenOn(it) },
        onOpenComments = onOpenComments,
        onOpenViperEffectPage = onOpenViperEffectPage,
        onSetPlaybackSpeed = { musicPlayerViewModel.setPlaybackSpeed(it) },
        onSetPlaybackPitch = { musicPlayerViewModel.setPlaybackPitch(it) },
        onSetLinkPitchToSpeed = { musicPlayerViewModel.setLinkPitchToSpeed(it) },
        onResetSpeedAndPitch = { musicPlayerViewModel.resetSpeedAndPitch() },
        onSetSleepTimer = { mins, stopAfter -> musicPlayerViewModel.setSleepTimer(mins, stopAfter) },
        onSetSleepStopAfterCurrentSongPref = { musicPlayerViewModel.setSleepStopAfterCurrentSongPreference(it) },
        onCancelSleepTimer = { musicPlayerViewModel.cancelSleepTimer() },
        onToggleClimaxMode = { musicPlayerViewModel.toggleClimaxMode() },
        onUnlockFullTrack = { musicPlayerViewModel.unlockFullTrackForCurrentSong() },
        onToggleAccompanyMode = { musicPlayerViewModel.toggleAccompanyMode() },
        onReorderQueueByMood = { mode -> musicPlayerViewModel.reorderQueueByMood(mode) },
        onMoveQueueItem = { fromIdx, toIdx -> musicPlayerViewModel.moveQueueItem(fromIdx, toIdx) },
        songDetail = playerUiState.songDetail,
        onDismiss = onDismiss,
        onTogglePlay = { musicPlayerViewModel.togglePlayPause() },
        onPrevious = { musicPlayerViewModel.skipToPrevious() },
        onNext = { musicPlayerViewModel.skipToNext() },
        onSeekTo = { musicPlayerViewModel.seekTo(it) },
        onSeekToLyricLine = { musicPlayerViewModel.seekToLyricLine(it) },
        onCyclePlayMode = { musicPlayerViewModel.cyclePlayMode() },
        onSelectQuality = { musicPlayerViewModel.setPreferredQuality(it) },
        onPlayQueueSong = { musicPlayerViewModel.playSong(it, playerUiState.playlistQueue) },
        onRemoveFromQueue = { musicPlayerViewModel.removeFromQueue(it) },
        onClearQueue = { musicPlayerViewModel.clearQueue() },
        onOpenArtist = { selectedSong -> onOpenArtist(selectedSong) },
        onOpenSingleArtist = onOpenSingleArtist,
        onOpenAlbum = { selectedSong -> onOpenAlbum(selectedSong) },
        onSyncCarLyricOffset = { musicPlayerViewModel.notifyCarLyricOffsetChanged() },
        useHoistedBackHandler = true,
        onRegisterInnerBackHandler = onRegisterInnerBackHandler,
        motionOrientationPermissionEnabled = playerUiState.motionOrientationPermissionEnabled
    )
}

@Composable
private fun IsolatedDesktopLyricHost(
    viewModel: MusicPlayerViewModel,
    visible: Boolean,
    onOpenPlayer: () -> Unit
) {
    if (!visible) return
    val bridgeState by SystemLyricBridge.state.collectAsState()
    // 当桌面歌词总开关关闭或已由系统级跨应用悬浮窗接管时，跳过应用内悬浮歌词树与高频状态订阅
    if (!bridgeState.floatingCapsuleEnabled || bridgeState.systemOverlayActive) return
    val playerUiState by viewModel.uiState.collectAsState()
    val lyricOffsetMs = playerUiState.effectiveLyricOffsetMs
    val positionProvider = remember(viewModel, lyricOffsetMs) {
        { (viewModel.currentSmoothPositionMs() + lyricOffsetMs).coerceAtLeast(0L) }
    }
    val adjustedPos = (playerUiState.currentPositionMs + lyricOffsetMs).coerceAtLeast(0L)
    FloatingLyricOverlay(
        song = playerUiState.currentSong,
        lyricData = playerUiState.currentLyric,
        currentLyricIndex = playerUiState.currentLyricIndex,
        currentPositionMs = adjustedPos,
        positionProvider = positionProvider,
        isPlaying = playerUiState.isPlaying,
        playMode = playerUiState.playMode,
        onTogglePlay = { viewModel.togglePlayPause() },
        onPrevious = { viewModel.skipToPrevious() },
        onNext = { viewModel.skipToNext() },
        onCyclePlayMode = { viewModel.cyclePlayMode() },
        onClickCapsule = onOpenPlayer
    )
}
