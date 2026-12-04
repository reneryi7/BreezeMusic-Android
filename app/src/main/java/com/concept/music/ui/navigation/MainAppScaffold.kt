package com.concept.music.ui.navigation

import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.abs
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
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
import com.concept.music.ui.account.AccountsScreen
import com.concept.music.ui.account.LoginScreen
import com.concept.music.ui.account.VerificationDialog
import com.concept.music.ui.components.ConceptSoftFloatingVisibility
import com.concept.music.ui.components.VipCenterScreen
import com.concept.music.ui.components.ViperSoundEffectScreen
import com.concept.music.ui.components.conceptSoftPopupShadow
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
import com.concept.music.ui.search.AudioRecognizeScreen
import com.concept.music.ui.search.SearchScreen
import com.concept.music.ui.settings.SettingsScreen
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.LocalGlobalOverlayCoversNavContent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.viewmodel.HomeViewModel
import com.concept.music.ui.viewmodel.LibraryViewModel
import com.concept.music.ui.viewmodel.MusicPlayerViewModel
import com.concept.music.ui.viewmodel.SearchViewModel

internal fun mainTabIndex(route: String): Int = when (route) {
    Screen.Discover.route -> 0
    Screen.Library.route -> 1
    else -> -1
}

/**
 * 主页面归一化滑轨进度 (0f..1f) 的亚像素收敛阈值：
 * - `Animatable(0f)` 默认使用 `Spring.DefaultDisplacementThreshold = 0.01f`，
 *   乘以全屏宽（1080~1440px）会导致末端残留 10~14px 的单帧硬跳变；
 * - 收紧至 `0.00025f` 后，1080p 屏幕末端误差 <= 0.27px、2K 屏幕 <= 0.36px，实现零跳动丝滑归位。
 */
internal const val MAIN_TAB_PROGRESS_VISIBILITY_THRESHOLD = 0.00025f

internal data class MainTabLayerTransform(
    val translationX: Float,
    val scale: Float,
    val alpha: Float,
    val zIndex: Float
)

/**
 * 计算「发现 (0) ↔ 我的 (1)」同平面 100% 满屏宽左右滑动的 GPU 图层变换参数：
 * - 两页始终保持 100% 满屏尺寸，仅通过水平位移 (`dir * fullWidth`)、C1 连续平滑微景深缩放与柔和平滑淡入淡出完成切换；
 * - 彻底绕开 navigation-compose 2.7.7 NavHost 兜底分支隐式开启 SizeTransform(clip=true) 导致的居中裁剪窗口扩散缺陷 (b/550924680)。
 */
internal fun computeMainTabLayerTransform(
    tabIndex: Int,
    progress: Float,
    fullWidth: Float,
    selectedTab: Int
): MainTabLayerTransform {
    val dir = tabIndex - progress
    val dist = abs(dir).coerceIn(0f, 1f)
    val distSq = dist * dist
    val scale = 1f - 0.035f * distSq
    val alpha = (1f - distSq).coerceIn(0f, 1f)
    return MainTabLayerTransform(
        translationX = dir * fullWidth,
        scale = scale,
        alpha = alpha,
        zIndex = if (tabIndex == selectedTab) 1f else 0f
    )
}

internal fun shouldRenderMainTab(
    tabIndex: Int,
    selectedTab: Int,
    progress: Float,
    isAnimating: Boolean
): Boolean {
    if (tabIndex == selectedTab) return true
    return isAnimating || abs(progress - selectedTab.toFloat()) > MAIN_TAB_PROGRESS_VISIBILITY_THRESHOLD
}

internal fun resolveEffectiveMainRoute(
    navRoute: String,
    selectedMainTab: Int,
    navMode: com.concept.music.ui.theme.ConceptNavigationMode
): String {
    if (navRoute == Screen.Discover.route &&
        navMode != com.concept.music.ui.theme.ConceptNavigationMode.DUAL_PANE_HOME
    ) {
        return if (selectedMainTab == 1) Screen.Library.route else Screen.Discover.route
    }
    return navRoute
}

internal fun hasBlockingGlobalOverlayForNavContent(
    showNowPlaying: Boolean,
    hasCurrentSong: Boolean,
    showCommentsScreen: Boolean,
    showViperEffectOverlay: Boolean,
    hasActiveResourceComment: Boolean,
    showGlobalQueueSheet: Boolean,
    hasActionSheetSong: Boolean,
    hasSongToAddToPlaylist: Boolean,
    showCreatePlaylistFromGlobal: Boolean,
    hasDetailSheetSong: Boolean,
    hasSongToDownload: Boolean,
    hasSongToShare: Boolean,
    hasPlaylistToShare: Boolean,
    hasDetectedSharedTarget: Boolean,
    hasMultiArtistPickerSong: Boolean,
    hasGlobalPlaylistSortSheet: Boolean
): Boolean = (showNowPlaying && hasCurrentSong) ||
    showCommentsScreen ||
    showViperEffectOverlay ||
    hasActiveResourceComment ||
    showGlobalQueueSheet ||
    hasActionSheetSong ||
    hasSongToAddToPlaylist ||
    showCreatePlaylistFromGlobal ||
    hasDetailSheetSong ||
    hasSongToDownload ||
    hasSongToShare ||
    hasPlaylistToShare ||
    hasDetectedSharedTarget ||
    hasMultiArtistPickerSong ||
    hasGlobalPlaylistSortSheet

internal fun shouldEnableHoistedNowPlayingBack(
    showNowPlaying: Boolean,
    hasCurrentSong: Boolean,
    showCommentsScreen: Boolean,
    showViperEffectOverlay: Boolean,
    hasActiveResourceComment: Boolean,
    hasActionSheetSong: Boolean,
    hasSongToAddToPlaylist: Boolean,
    showCreatePlaylistFromGlobal: Boolean,
    hasDetailSheetSong: Boolean,
    hasSongToDownload: Boolean,
    hasSongToShare: Boolean,
    hasPlaylistToShare: Boolean,
    hasDetectedSharedTarget: Boolean,
    hasMultiArtistPickerSong: Boolean,
    hasGlobalPlaylistSortSheet: Boolean
): Boolean = showNowPlaying &&
    hasCurrentSong &&
    !showCommentsScreen &&
    !showViperEffectOverlay &&
    !hasActiveResourceComment &&
    !hasActionSheetSong &&
    !hasSongToAddToPlaylist &&
    !showCreatePlaylistFromGlobal &&
    !hasDetailSheetSong &&
    !hasSongToDownload &&
    !hasSongToShare &&
    !hasPlaylistToShare &&
    !hasDetectedSharedTarget &&
    !hasMultiArtistPickerSong &&
    !hasGlobalPlaylistSortSheet

internal fun shouldEnableSameRouteReopenBack(
    reopenEntryId: String?,
    currentEntryId: String?,
    hasBlockingGlobalOverlay: Boolean
): Boolean = !reopenEntryId.isNullOrBlank() &&
    reopenEntryId == currentEntryId &&
    !hasBlockingGlobalOverlay

internal data class ResourceCommentOverlayTarget(
    val targetType: CommentTargetType,
    val resourceId: String,
    val title: String,
    val subtitle: String,
    val coverUrl: String
)

/**
 * M3 Expressive 轻盈融合页面级景深框架：
 * - 底页退居次层 (`PostExit`) 时自动叠加极轻柔和暗幕 Scrim（浅色 8% / 深色 18%），返回时同步丝滑淡退；
 * - 轻盈融合模式下默认关闭生硬竖直硬边投影，静止态 (`Visible`) 下完全零绘制开销。
 */
@OptIn(androidx.compose.animation.ExperimentalAnimationApi::class)
@Composable
private fun AnimatedContentScope.ConceptSpatialPageFrame(
    enableEdgeShadow: Boolean = false,
    content: @Composable () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val targetScrim = if (isDark) 0.18f else 0.08f
    val scrimAlphaState = transition.animateFloat(
        transitionSpec = {
            tween(durationMillis = if (reducedMotion) 90 else 340, easing = ConceptMotion.EmphasizedDecelerate)
        },
        label = "spatialPageScrimAlpha"
    ) { state ->
        if (state == EnterExitState.PostExit) targetScrim else 0f
    }
    val edgeShadowAlphaState = transition.animateFloat(
        transitionSpec = {
            tween(durationMillis = if (reducedMotion) 80 else 280, easing = ConceptMotion.EmphasizedDecelerate)
        },
        label = "spatialPageEdgeShadowAlpha"
    ) { state ->
        if (!reducedMotion && enableEdgeShadow && state == EnterExitState.PreEnter) 1f else 0f
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawWithContent {
                val edgeAlpha = edgeShadowAlphaState.value
                if (edgeAlpha > 0.01f) {
                    val shadowW = 12.dp.toPx()
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = (if (isDark) 0.22f else 0.10f) * edgeAlpha)
                            ),
                            startX = -shadowW,
                            endX = 0f
                        ),
                        topLeft = Offset(-shadowW, 0f),
                        size = Size(shadowW, size.height)
                    )
                }
                drawContent()
                val scrim = scrimAlphaState.value
                if (scrim > 0.005f) {
                    drawRect(color = Color.Black.copy(alpha = scrim))
                }
            }
    ) {
        content()
    }
}

private fun NavGraphBuilder.spatialComposable(
    route: String,
    enableEdgeShadow: Boolean = false,
    content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit
) {
    composable(route = route) { backStackEntry ->
        ConceptSpatialPageFrame(enableEdgeShadow = enableEdgeShadow) {
            content(backStackEntry)
        }
    }
}

@Stable
internal class MainOverlayStateHolder {
    val showNowPlayingState = mutableStateOf(false)
    val nowPlayingDismissedByGestureState = mutableStateOf(false)
    val nowPlayingInnerBackInterceptorState = mutableStateOf<(() -> Boolean)?>(null)
    val showGlobalQueueSheetState = mutableStateOf(false)
    val showCommentsScreenState = mutableStateOf(false)
    val activeResourceCommentTargetState = mutableStateOf<ResourceCommentOverlayTarget?>(null)
    val showViperEffectOverlayState = mutableStateOf(false)
    val reopenNowPlayingAtBackStackIdState = mutableStateOf<String?>(null)
    val reopenNowPlayingSameRouteEntryIdState = mutableStateOf<String?>(null)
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

    fun dismissTransientGlobalOverlays(clearReopenMarks: Boolean = true) {
        showCommentsScreenState.value = false
        showViperEffectOverlayState.value = false
        activeResourceCommentTargetState.value = null
        showGlobalQueueSheetState.value = false
        actionSheetSongState.value = null
        actionSheetRemoveCallbackState.value = null
        songToAddToPlaylistState.value = null
        showCreatePlaylistFromGlobalState.value = false
        detailSheetSongState.value = null
        songToDownloadState.value = null
        songToShareState.value = null
        playlistToShareState.value = null
        detectedSharedTargetState.value = null
        multiArtistPickerSongState.value = null
        globalPlaylistSortIsCreatedByMeState.value = null
        isGlobalSheetDismissingState.value = false
        if (clearReopenMarks) {
            reopenNowPlayingAtBackStackIdState.value = null
            reopenNowPlayingSameRouteEntryIdState.value = null
        }
    }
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
    val adaptiveInfo = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
    val navMode = adaptiveInfo.navigationMode
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    var selectedMainTab by rememberSaveable { mutableIntStateOf(0) }
    val tabSaveableStateHolder = rememberSaveableStateHolder()
    val navRoute = navBackStackEntry?.destination?.route ?: Screen.Discover.route
    val currentRoute = resolveEffectiveMainRoute(
        navRoute = navRoute,
        selectedMainTab = selectedMainTab,
        navMode = navMode
    )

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
    val playerToastMessage by remember(playerStateHolder) {
        derivedStateOf { playerStateHolder.value.toastMessage }
    }
    val playerToastEventId by remember(playerStateHolder) {
        derivedStateOf { playerStateHolder.value.toastEventId }
    }

    // Android 13+ (API 33+) 首次真正起播音乐时轻量申请 POST_NOTIFICATIONS 运行时权限，
    // 确保通知栏与锁屏媒体播放控制卡片正常显示。
    val notificationPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            com.concept.music.service.PlaybackService.refreshMediaNotificationCustomLayout()
        }
    }
    LaunchedEffect(isPlaying) {
        if (!isPlaying ||
            com.concept.music.BuildConfig.IS_CAR_FLAVOR ||
            android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU
        ) {
            return@LaunchedEffect
        }
        if (!com.concept.music.service.AppPermissionManager.isPermissionEnabled(
                com.concept.music.service.AppPermissionType.NOTIFICATION_MEDIA
            )
        ) {
            return@LaunchedEffect
        }
        val alreadyGranted = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.POST_NOTIFICATIONS
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (alreadyGranted) {
            return@LaunchedEffect
        }
        val permPrefs = context.applicationContext.getSharedPreferences(
            "concept_permission_prefs",
            android.content.Context.MODE_PRIVATE
        )
        if (!permPrefs.getBoolean("has_prompted_post_notifications_v1", false)) {
            permPrefs.edit().putBoolean("has_prompted_post_notifications_v1", true).apply()
            runCatching {
                notificationPermLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    // 将 likedSongs / playlists / followedArtists 下沉至实际消费的叶子作用域订阅，避免冷启动曲库水合触发 MainContent 根级重组

    val overlayState = remember { MainOverlayStateHolder() }
    var showNowPlaying by overlayState.showNowPlayingState
    var showGlobalQueueSheet by overlayState.showGlobalQueueSheetState
    var showCommentsScreen by overlayState.showCommentsScreenState
    var activeResourceCommentTarget by overlayState.activeResourceCommentTargetState
    var showViperEffectOverlay by overlayState.showViperEffectOverlayState
    var reopenNowPlayingAtBackStackId by overlayState.reopenNowPlayingAtBackStackIdState
    var reopenNowPlayingSameRouteEntryId by overlayState.reopenNowPlayingSameRouteEntryIdState
    var actionSheetSong by overlayState.actionSheetSongState
    var actionSheetRemoveCallback by overlayState.actionSheetRemoveCallbackState
    var songToAddToPlaylist by overlayState.songToAddToPlaylistState
    var showCreatePlaylistFromGlobal by overlayState.showCreatePlaylistFromGlobalState
    var detailSheetSong by overlayState.detailSheetSongState
    var songToDownload by overlayState.songToDownloadState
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

    val isNavContentCoveredByGlobalOverlay = hasBlockingGlobalOverlayForNavContent(
        showNowPlaying = showNowPlaying,
        hasCurrentSong = currentSong != null,
        showCommentsScreen = showCommentsScreen,
        showViperEffectOverlay = showViperEffectOverlay,
        hasActiveResourceComment = activeResourceCommentTarget != null,
        showGlobalQueueSheet = showGlobalQueueSheet && !showNowPlaying,
        hasActionSheetSong = actionSheetSong != null,
        hasSongToAddToPlaylist = songToAddToPlaylist != null,
        showCreatePlaylistFromGlobal = showCreatePlaylistFromGlobal,
        hasDetailSheetSong = detailSheetSong != null,
        hasSongToDownload = songToDownload != null,
        hasSongToShare = songToShare != null,
        hasPlaylistToShare = playlistToShare != null,
        hasDetectedSharedTarget = detectedSharedTarget != null,
        hasMultiArtistPickerSong = multiArtistPickerSong != null,
        hasGlobalPlaylistSortSheet = hasGlobalExtendedSheet
    )

    val mainScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val incomingIntentShareText by MainActivity.incomingSharedTextFlow.collectAsState()
    val openNowPlayingRequestToken by MainActivity.openNowPlayingRequestFlow.collectAsState()
    val openWidgetStudioRequest by MainActivity.openWidgetStudioRequestFlow.collectAsState()
    val openAudioRecognizeRequestToken by MainActivity.openAudioRecognizeRequestFlow.collectAsState()

    // 0c. 响应桌面长按 App 图标「听歌识曲」快捷方式：清浮层并一步直达听歌识曲页
    LaunchedEffect(openAudioRecognizeRequestToken) {
        if (openAudioRecognizeRequestToken == 0L) return@LaunchedEffect
        MainActivity.openAudioRecognizeRequestFlow.value = 0L
        showNowPlaying = false
        overlayState.dismissTransientGlobalOverlays(clearReopenMarks = true)
        navController.navigate("audio_recognize") { launchSingleTop = true }
    }

    // 0b. 响应桌面长按小组件「编辑/设置」：直达设置 → 桌面小组件
    LaunchedEffect(openWidgetStudioRequest) {
        if (openWidgetStudioRequest == null) return@LaunchedEffect
        showNowPlaying = false
        overlayState.dismissTransientGlobalOverlays(clearReopenMarks = true)
        navController.navigate("settings") { launchSingleTop = true }
    }

    // 0. 响应桌面小组件点击：直达全屏沉浸播放页（清理残留浮层与陈旧返回标记，支持冷启动等待队列水合后自动滑出）
    LaunchedEffect(openNowPlayingRequestToken, currentSong) {
        if (openNowPlayingRequestToken == 0L) return@LaunchedEffect
        if (currentSong != null) {
            overlayState.dismissTransientGlobalOverlays(clearReopenMarks = true)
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
        val rawArtistArg = targetRoute.substringAfter("artist_detail/")
        val isSameArtist = targetRoute.startsWith("artist_detail/") &&
            curRoutePattern == "artist_detail/{artistId}" &&
            currentEntry?.arguments?.getString("artistId").let { arg ->
                arg == rawArtistArg || arg == android.net.Uri.decode(rawArtistArg)
            }
        val rawAlbumArg = targetRoute.substringAfter("album_detail/")
        val isSameAlbum = targetRoute.startsWith("album_detail/") &&
            curRoutePattern == "album_detail/{albumId}" &&
            currentEntry?.arguments?.getString("albumId").let { arg ->
                arg == rawAlbumArg || arg == android.net.Uri.decode(rawAlbumArg)
            }

        showCommentsScreen = false
        showViperEffectOverlay = false
        if (isSameArtist || isSameAlbum) {
            if (wasInPlayer) {
                reopenNowPlayingSameRouteEntryId = currentEntry?.id
                showNowPlaying = false
            }
        } else {
            if (wasInPlayer) {
                reopenNowPlayingAtBackStackId = currentEntry?.id
                reopenNowPlayingSameRouteEntryId = null
                showNowPlaying = false
            }
            navController.navigate(targetRoute) { launchSingleTop = true }
        }
    }

    val safePopForEntry: (String) -> Unit = { entryId ->
        if (navController.currentBackStackEntry?.id == entryId &&
            navController.previousBackStackEntry != null
        ) {
            navController.popBackStack()
        }
    }

    val handleSubPageBackForEntry: (String) -> Unit = { entryId ->
        if (navController.currentBackStackEntry?.id == entryId) {
            if (reopenNowPlayingSameRouteEntryId == entryId) {
                reopenNowPlayingSameRouteEntryId = null
                showNowPlaying = true
            } else if (navController.previousBackStackEntry != null) {
                val prevId = navController.previousBackStackEntry?.id
                val shouldReopenPlayer = reopenNowPlayingAtBackStackId != null && prevId == reopenNowPlayingAtBackStackId
                navController.popBackStack()
                if (shouldReopenPlayer) {
                    reopenNowPlayingAtBackStackId = null
                    showNowPlaying = true
                }
            }
        }
    }

    // 监听系统侧滑返回：当回退栈退回到从播放页出发前的 Entry 时，自动恢复打开播放页；
    // 回到主舞台根路由时自动清理可能残留的同路由恢复标记，杜绝跨页泄漏。
    LaunchedEffect(navBackStackEntry?.id, navRoute) {
        val currentId = navBackStackEntry?.id
        if (reopenNowPlayingAtBackStackId != null && currentId == reopenNowPlayingAtBackStackId) {
            reopenNowPlayingAtBackStackId = null
            showNowPlaying = true
        }
        if (reopenNowPlayingSameRouteEntryId != null && navRoute == Screen.Discover.route) {
            reopenNowPlayingSameRouteEntryId = null
        }
    }

    val isSameRouteReopenBackActive = shouldEnableSameRouteReopenBack(
        reopenEntryId = reopenNowPlayingSameRouteEntryId,
        currentEntryId = navBackStackEntry?.id,
        hasBlockingGlobalOverlay = isNavContentCoveredByGlobalOverlay
    )

    // 在主路由停留在「我的」页且无任何上层浮层时，按系统返回键平滑水平滑回「发现」页（与历史回退栈体验保持一致）
    androidx.activity.compose.BackHandler(
        enabled = navRoute == Screen.Discover.route &&
            navMode != com.concept.music.ui.theme.ConceptNavigationMode.DUAL_PANE_HOME &&
            selectedMainTab == 1 &&
            !isMainSubSheetOpen &&
            !isNavContentCoveredByGlobalOverlay &&
            !isSameRouteReopenBackActive
    ) {
        selectedMainTab = 0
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
        currentRoute == "audio_recognize" ||
        currentRoute == "settings" ||
        currentRoute == "download_queue" ||
        currentRoute == "vip_center" ||
        currentRoute == "viper_effect"

    val showFloatingMiniBar = currentRoute != "login" &&
        currentRoute != "accounts" &&
        currentRoute != "settings" &&
        currentRoute != "vip_center" &&
        currentRoute != "viper_effect" &&
        currentRoute != "audio_recognize"
    val showBottomNavBar = navMode == com.concept.music.ui.theme.ConceptNavigationMode.BOTTOM_BAR &&
        showFloatingMiniBar && !isSubDetail && !showNowPlaying && !showViperEffectOverlay

    val baseHomeOverlayOpen = showCommentsScreen || showNowPlaying || showViperEffectOverlay || isSubDetail || activeResourceCommentTarget != null

    val renderDiscoverScreen: @Composable (isTabActive: Boolean, modifier: Modifier) -> Unit = { isTabActive, paneModifier ->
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
            onRecognizeClick = {
                navController.navigate("audio_recognize") { launchSingleTop = true }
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
            isOverlayOpen = baseHomeOverlayOpen || !isTabActive,
            onSubSheetOpenChanged = { isHomeSubSheetOpen = it },
            modifier = paneModifier
        )
    }

    val renderLibraryScreen: @Composable (isTabActive: Boolean, modifier: Modifier) -> Unit = { isTabActive, paneModifier ->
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
            isOverlayOpen = baseHomeOverlayOpen || !isTabActive,
            onSubSheetOpenChanged = { isLibrarySubSheetOpen = it },
            modifier = paneModifier
        )
    }

    // 根容器铺设主题背景色，且主界面保持 100% 满幅尺寸不内缩，彻底杜绝全屏浮层进出时四周露出窗口白边；
    // 关键返回栈架构：直接使用普通 Surface（非 SubcomposeLayout 的 Scaffold）承载 NavHost，
    // 确保 NavHost 内部 BackHandler 在 Composition 阶段严格早于 MainGlobalOverlaysHost 的常驻播放页/同路由 BackHandler 注册，
    // 并通过 LocalGlobalOverlayCoversNavContent 通知二级路由内部局部 BackHandler 在全局浮层覆盖时自动让位。
    val reducedMotion = LocalReducedMotionEnabled.current
    val isLargeScreen = adaptiveInfo.isLargeScreenDevice
    val hasFullScreenImmersiveOverlay = (showNowPlaying && currentSong != null) ||
        showCommentsScreen ||
        activeResourceCommentTarget != null
    val navStageRecedeScaleState = animateFloatAsState(
        targetValue = if (hasFullScreenImmersiveOverlay && !reducedMotion) 0.968f else 1f,
        animationSpec = ConceptMotion.spatialPageSpring(
            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        ),
        visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD,
        label = "navStageRecedeScale"
    )
    // 顶层自动淡出 Toast 状态：融合播放器提示（3.2s）与首次自动识别车机提示（4.0s），无论主页或全屏播放页均清晰可见
    val carAutoDetectedNotice by com.concept.music.service.CarSessionManager.autoDetectedCarNotice.collectAsState()
    val playerToastText = (playerToastMessage ?: playerError)?.takeIf { it.isNotBlank() }
    val carNoticeText = carAutoDetectedNotice?.second?.takeIf { it.isNotBlank() }
    val isCarAutoNoticeActive = playerToastText == null && carNoticeText != null
    val activeToastText = playerToastText ?: carNoticeText
    val activeToastToken = when {
        playerToastText != null -> "p:${playerToastEventId}|${playerToastText}"
        carAutoDetectedNotice != null -> "c:${carAutoDetectedNotice!!.first}|${carAutoDetectedNotice!!.second}"
        else -> null
    }
    var lastVisibleToastText by remember { mutableStateOf("") }
    var isGlobalToastVisible by remember { mutableStateOf(false) }
    if (activeToastText != null) {
        lastVisibleToastText = activeToastText
    }
    LaunchedEffect(activeToastToken) {
        if (activeToastToken != null) {
            isGlobalToastVisible = true
            kotlinx.coroutines.delay(if (isCarAutoNoticeActive) 4_000L else 3_200L)
            isGlobalToastVisible = false
            kotlinx.coroutines.delay(280L)
            if (isCarAutoNoticeActive) {
                com.concept.music.service.CarSessionManager.clearAutoDetectedCarNotice()
            } else {
                musicPlayerViewModel.clearToastAndError()
            }
        } else {
            isGlobalToastVisible = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val s = navStageRecedeScaleState.value
                    scaleX = s
                    scaleY = s
                },
            color = MaterialTheme.colorScheme.background
        ) {
            CompositionLocalProvider(
                LocalGlobalOverlayCoversNavContent provides isNavContentCoveredByGlobalOverlay
            ) {
            androidx.compose.foundation.layout.Row(
                modifier = Modifier.fillMaxSize()
            ) {
                NavHost(
                    navController = navController,
                    startDestination = Screen.Discover.route,
                    contentAlignment = Alignment.TopStart,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize(),
                enterTransition = {
                    when {
                        reducedMotion -> fadeIn(tween(90))
                        isLargeScreen -> slideInHorizontally(
                            initialOffsetX = { fullWidth -> (fullWidth * 0.22f).toInt().coerceAtMost(320) },
                            animationSpec = tween(durationMillis = 400, easing = ConceptMotion.ExpressivePageEasing)
                        ) + scaleIn(
                            initialScale = 0.96f,
                            transformOrigin = TransformOrigin(0.80f, 0.5f),
                            animationSpec = tween(durationMillis = 400, easing = ConceptMotion.ExpressivePageEasing)
                        ) + fadeIn(tween(durationMillis = 280, delayMillis = 30, easing = ConceptMotion.EmphasizedDecelerate))
                        else -> slideInHorizontally(
                            initialOffsetX = { fullWidth -> (fullWidth * 0.34f).toInt() },
                            animationSpec = tween(durationMillis = ConceptMotion.PAGE_ENTER_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                        ) + scaleIn(
                            initialScale = 0.95f,
                            transformOrigin = TransformOrigin(0.82f, 0.5f),
                            animationSpec = tween(durationMillis = ConceptMotion.PAGE_ENTER_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                        ) + fadeIn(tween(durationMillis = 300, delayMillis = 35, easing = ConceptMotion.EmphasizedDecelerate))
                    }
                },
                exitTransition = {
                    when {
                        reducedMotion -> fadeOut(tween(90))
                        isLargeScreen -> slideOutHorizontally(
                            targetOffsetX = { fullWidth -> -(fullWidth * 0.10f).toInt().coerceAtMost(150) },
                            animationSpec = tween(durationMillis = 400, easing = ConceptMotion.ExpressivePageEasing)
                        ) + scaleOut(
                            targetScale = 0.97f,
                            transformOrigin = TransformOrigin(0.35f, 0.5f),
                            animationSpec = tween(durationMillis = 400, easing = ConceptMotion.ExpressivePageEasing)
                        ) + fadeOut(tween(durationMillis = 200, easing = ConceptMotion.EmphasizedAccelerate))
                        else -> slideOutHorizontally(
                            targetOffsetX = { fullWidth -> -(fullWidth * 0.14f).toInt() },
                            animationSpec = tween(durationMillis = ConceptMotion.PAGE_ENTER_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                        ) + scaleOut(
                            targetScale = 0.96f,
                            transformOrigin = TransformOrigin(0.35f, 0.5f),
                            animationSpec = tween(durationMillis = ConceptMotion.PAGE_ENTER_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                        ) + fadeOut(tween(durationMillis = 220, easing = ConceptMotion.EmphasizedAccelerate))
                    }
                },
                popEnterTransition = {
                    when {
                        reducedMotion -> fadeIn(tween(90))
                        isLargeScreen -> slideInHorizontally(
                            initialOffsetX = { fullWidth -> -(fullWidth * 0.10f).toInt().coerceAtMost(150) },
                            animationSpec = tween(durationMillis = 340, easing = ConceptMotion.ExpressivePageEasing)
                        ) + scaleIn(
                            initialScale = 0.97f,
                            transformOrigin = TransformOrigin(0.35f, 0.5f),
                            animationSpec = tween(durationMillis = 340, easing = ConceptMotion.ExpressivePageEasing)
                        ) + fadeIn(tween(durationMillis = 240, delayMillis = 20, easing = ConceptMotion.EmphasizedDecelerate))
                        else -> slideInHorizontally(
                            initialOffsetX = { fullWidth -> -(fullWidth * 0.14f).toInt() },
                            animationSpec = tween(durationMillis = ConceptMotion.PAGE_EXIT_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                        ) + scaleIn(
                            initialScale = 0.96f,
                            transformOrigin = TransformOrigin(0.35f, 0.5f),
                            animationSpec = tween(durationMillis = ConceptMotion.PAGE_EXIT_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                        ) + fadeIn(tween(durationMillis = 260, delayMillis = 25, easing = ConceptMotion.EmphasizedDecelerate))
                    }
                },
                popExitTransition = {
                    when {
                        reducedMotion -> fadeOut(tween(90))
                        isLargeScreen -> slideOutHorizontally(
                            targetOffsetX = { fullWidth -> (fullWidth * 0.22f).toInt().coerceAtMost(320) },
                            animationSpec = tween(durationMillis = 340, easing = ConceptMotion.ExpressivePageEasing)
                        ) + scaleOut(
                            targetScale = 0.96f,
                            transformOrigin = TransformOrigin(0.80f, 0.5f),
                            animationSpec = tween(durationMillis = 340, easing = ConceptMotion.ExpressivePageEasing)
                        ) + fadeOut(tween(durationMillis = 190, easing = ConceptMotion.EmphasizedAccelerate))
                        else -> slideOutHorizontally(
                            targetOffsetX = { fullWidth -> (fullWidth * 0.34f).toInt() },
                            animationSpec = tween(durationMillis = ConceptMotion.PAGE_EXIT_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                        ) + scaleOut(
                            targetScale = 0.95f,
                            transformOrigin = TransformOrigin(0.82f, 0.5f),
                            animationSpec = tween(durationMillis = ConceptMotion.PAGE_EXIT_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                        ) + fadeOut(tween(durationMillis = 210, easing = ConceptMotion.EmphasizedAccelerate))
                    }
                }
            ) {
                // 主舞台统一根路由：
                // - 平板横屏 DUAL_PANE_HOME：左栏发现页 + 右栏我的页同屏平铺展示；
                // - 手机与平板竖屏/分屏：由 MainHomeTabsStage 执行 120Hz 纯 GPU 同平面左右水平滑动，彻底隔离 NavHost 2.7.7 竞态
                spatialComposable(Screen.Discover.route, enableEdgeShadow = false) {
                    if (navMode == com.concept.music.ui.theme.ConceptNavigationMode.DUAL_PANE_HOME) {
                        androidx.compose.foundation.layout.Row(
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(0.53f)
                                    .fillMaxSize()
                            ) {
                                tabSaveableStateHolder.SaveableStateProvider(key = Screen.Discover.route) {
                                    renderDiscoverScreen(true, Modifier.fillMaxSize())
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .width(0.8.dp)
                                    .fillMaxHeight()
                                    .padding(vertical = 18.dp)
                                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f))
                            )

                            Box(
                                modifier = Modifier
                                    .weight(0.47f)
                                    .fillMaxSize()
                            ) {
                                tabSaveableStateHolder.SaveableStateProvider(key = Screen.Library.route) {
                                    renderLibraryScreen(true, Modifier.fillMaxSize())
                                }
                            }
                        }
                    } else {
                        MainHomeTabsStage(
                            selectedTab = selectedMainTab,
                            tabSaveableStateHolder = tabSaveableStateHolder,
                            discoverContent = { isTabActive ->
                                renderDiscoverScreen(isTabActive, Modifier.fillMaxSize())
                            },
                            libraryContent = { isTabActive ->
                                renderLibraryScreen(isTabActive, Modifier.fillMaxSize())
                            }
                        )
                    }
                }

                // 每日推荐独立页
                spatialComposable("daily_recommend") { backStackEntry ->
                    DailyRecommendScreen(
                        viewModel = homeViewModel,
                        onBack = { safePopForEntry(backStackEntry.id) },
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
                spatialComposable("new_song_express") { backStackEntry ->
                    NewSongExpressScreen(
                        viewModel = homeViewModel,
                        onBack = { safePopForEntry(backStackEntry.id) },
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
                spatialComposable("rank_detail/{rankId}") { backStackEntry ->
                    val rankId = backStackEntry.arguments?.getString("rankId")?.toIntOrNull() ?: 6666
                    RankDetailScreen(
                        viewModel = homeViewModel,
                        initialRankId = rankId,
                        onBack = { safePopForEntry(backStackEntry.id) },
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
                spatialComposable("radio_station/{channelId}") { backStackEntry ->
                    val channelId = backStackEntry.arguments?.getString("channelId") ?: "all"
                    RadioScreen(
                        viewModel = homeViewModel,
                        initialChannelId = channelId,
                        onBack = { safePopForEntry(backStackEntry.id) },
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

                // 兼容旧版进程状态恢复：若历史 SavedState 栈顶停留在 "library"，自动切至「我的」Tab 并归并回统一主路由
                composable(
                    route = Screen.Library.route,
                    enterTransition = { androidx.compose.animation.EnterTransition.None },
                    exitTransition = { androidx.compose.animation.ExitTransition.None },
                    popEnterTransition = { androidx.compose.animation.EnterTransition.None },
                    popExitTransition = { androidx.compose.animation.ExitTransition.None }
                ) {
                    LaunchedEffect(Unit) {
                        selectedMainTab = 1
                        navController.popBackStack(Screen.Discover.route, inclusive = false)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                    )
                }

                // 本地/云盘双页中心独立页面（兼容保留 "cloud_disk" 路由名）
                spatialComposable("cloud_disk") { backStackEntry ->
                    LocalAndCloudMusicScreen(
                        viewModel = libraryViewModel,
                        currentPlayingSongId = currentSong?.id,
                        isPlaying = isPlaying,
                        onBack = { safePopForEntry(backStackEntry.id) },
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
                        onOpenDownloadSettings = {
                            navController.navigate("settings") { launchSingleTop = true }
                        },
                        onLocalLyricsUpdated = {
                            musicPlayerViewModel.reloadCurrentSongLyric()
                        }
                    )
                }

                // 云端听歌排行独立页面
                spatialComposable("listen_rank") { backStackEntry ->
                    ListenRankScreen(
                        viewModel = libraryViewModel,
                        currentPlayingSongId = currentSong?.id,
                        isPlaying = isPlaying,
                        onBack = { safePopForEntry(backStackEntry.id) },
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
                spatialComposable("vip_center") { backStackEntry ->
                    val account by libraryViewModel.accountState.collectAsState()
                    val vip by libraryViewModel.vipState.collectAsState()
                    val isLoggedIn = account.auth == AuthState.READY
                    VipCenterScreen(
                        state = vip,
                        loggedIn = isLoggedIn,
                        autoClaim = account.current?.autoClaim ?: false,
                        onBack = { safePopForEntry(backStackEntry.id) },
                        onClaim = { libraryViewModel.claimVip() },
                        onAutoChange = { libraryViewModel.setAuto(it) },
                        onRefresh = { libraryViewModel.refreshAccount() },
                        onLogin = openLogin
                    )
                }

                // 设置与播放偏好中心
                spatialComposable("settings") { backStackEntry ->
                    SettingsScreen(
                        viewModel = musicPlayerViewModel,
                        onBackClick = { safePopForEntry(backStackEntry.id) },
                        onOpenViperEffect = {
                            navController.navigate("viper_effect") { launchSingleTop = true }
                        }
                    )
                }

                // 蝰蛇音效与专业均衡器独立页面路由
                spatialComposable("viper_effect") { backStackEntry ->
                    ViperSoundEffectScreen(
                        onBack = { safePopForEntry(backStackEntry.id) }
                    )
                }

                // 下载队列独立页面路由（我的页右上角动态下载图标一键直达）
                spatialComposable("download_queue") { backStackEntry ->
                    com.concept.music.ui.settings.DownloadQueueScreen(
                        onBack = { safePopForEntry(backStackEntry.id) }
                    )
                }

                // 歌单详情页
                spatialComposable("playlist_detail/{playlistId}") { backStackEntry ->
                    val playlistId = backStackEntry.arguments?.getString("playlistId") ?: "like"
                    PlaylistDetailScreen(
                        viewModel = libraryViewModel,
                        playlistId = playlistId,
                        onBack = { safePopForEntry(backStackEntry.id) },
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
                spatialComposable("album_detail/{albumId}") { backStackEntry ->
                    val albumId = backStackEntry.arguments?.getString("albumId") ?: ""
                    AlbumDetailScreen(
                        albumId = albumId,
                        onBack = { handleSubPageBackForEntry(backStackEntry.id) },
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
                spatialComposable("artist_detail/{artistId}") { backStackEntry ->
                    val artistId = backStackEntry.arguments?.getString("artistId") ?: ""
                    val followedArtists by libraryViewModel.followedArtists.collectAsState()
                    val isArtistFollowed = libraryViewModel.isArtistFollowed(artistId, followedArtists)
                    ArtistDetailScreen(
                        artistId = artistId,
                        onBack = { handleSubPageBackForEntry(backStackEntry.id) },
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
                spatialComposable("search") { backStackEntry ->
                    SearchScreen(
                        viewModel = searchViewModel,
                        onBack = { safePopForEntry(backStackEntry.id) },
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
                        onRecognizeClick = {
                            navController.navigate("audio_recognize") { launchSingleTop = true }
                        },
                        currentSong = currentSong,
                        onSongMoreClick = { song ->
                            actionSheetSong = song
                            actionSheetRemoveCallback = null
                        }
                    )
                }

                // 听歌识曲独立页（发现页搜索左侧 / 搜索页右侧 / 桌面快捷方式统一入口）
                spatialComposable("audio_recognize") { backStackEntry ->
                    AudioRecognizeScreen(
                        onBack = { safePopForEntry(backStackEntry.id) },
                        onBeforeStartListening = {
                            musicPlayerViewModel.ensurePaused()
                        },
                        onSongClick = { song, list ->
                            musicPlayerViewModel.playSong(song, list)
                            showNowPlaying = true
                        },
                        onPlayNext = { song ->
                            musicPlayerViewModel.playNext(song)
                            Toast.makeText(context, "已加入下一首播放：${song.title}", Toast.LENGTH_SHORT).show()
                        },
                        onSongMoreClick = { song ->
                            actionSheetSong = song
                            actionSheetRemoveCallback = null
                        },
                        onOpenSearch = {
                            searchViewModel.resetTabToDefault()
                            navController.navigate("search") { launchSingleTop = true }
                        },
                        currentSong = currentSong
                    )
                }

                // 登录与账号管理
                spatialComposable("login") { backStackEntry ->
                    LoginScreen(libraryViewModel, onBack = { safePopForEntry(backStackEntry.id) })
                }
                spatialComposable("accounts") { backStackEntry ->
                    AccountsScreen(libraryViewModel, onBack = { safePopForEntry(backStackEntry.id) }, onLogin = openLogin)
                }

                }
            }
            }
        }

        // 「发现 / 我的」主导航栏：平板竖屏/分屏悬浮于左侧垂直居中 (Alignment.CenterStart)，手机端贴底展示 (Alignment.BottomCenter)
        AnimatedVisibility(
            visible = showBottomNavBar && !isMainSubSheetOpen,
            modifier = Modifier.align(if (adaptiveInfo.isLargeScreenDevice) Alignment.CenterStart else Alignment.BottomCenter),
            enter = if (reducedMotion) {
                fadeIn(tween(100))
            } else if (adaptiveInfo.isLargeScreenDevice) {
                slideInHorizontally(
                    initialOffsetX = { -it },
                    animationSpec = ConceptMotion.spatialSheetSpring()
                ) + fadeIn(animationSpec = tween(durationMillis = 220, easing = ConceptMotion.EmphasizedDecelerate))
            } else {
                slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = ConceptMotion.spatialSheetSpring()
                ) + fadeIn(animationSpec = tween(durationMillis = 220, easing = ConceptMotion.EmphasizedDecelerate))
            },
            exit = if (reducedMotion) {
                fadeOut(tween(90))
            } else if (adaptiveInfo.isLargeScreenDevice) {
                slideOutHorizontally(
                    targetOffsetX = { -it },
                    animationSpec = tween(durationMillis = 240, easing = ConceptMotion.GentleSpatialExitEasing)
                ) + fadeOut(animationSpec = tween(durationMillis = 180, easing = ConceptMotion.GentleSpatialExitEasing))
            } else {
                slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = tween(durationMillis = 240, easing = ConceptMotion.GentleSpatialExitEasing)
                ) + fadeOut(animationSpec = tween(durationMillis = 180, easing = ConceptMotion.GentleSpatialExitEasing))
            }
        ) {
            BottomNavBar(
                currentRoute = currentRoute,
                onNavigate = { route ->
                    val targetTab = mainTabIndex(route)
                    if (targetTab >= 0) {
                        if (navRoute != Screen.Discover.route) {
                            reopenNowPlayingAtBackStackId = null
                            reopenNowPlayingSameRouteEntryId = null
                            navController.popBackStack(Screen.Discover.route, inclusive = false)
                        }
                        if (selectedMainTab != targetTab) {
                            selectedMainTab = targetTab
                        }
                    }
                }
            )
        }

        // 精确校正避让距离至 -60.dp（严格贴合 58.8.dp 底栏 + 呼吸间隙），并改用临界阻尼零过冲曲线与亚像素收敛阈值
        val navBarAvoidOffsetPx = with(density) { (-60.dp).toPx() }
        val shouldAvoidBottomNav = !adaptiveInfo.isLargeScreenDevice &&
            !isSubDetail &&
            navMode == com.concept.music.ui.theme.ConceptNavigationMode.BOTTOM_BAR
        val miniBarOffsetYState = animateFloatAsState(
            targetValue = if (shouldAvoidBottomNav) navBarAvoidOffsetPx else 0f,
            animationSpec = ConceptMotion.spatialSheetSpring(
                visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
            ),
            visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD,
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
                // 控制条进出播放页/评论页/音效页及抽屉弹窗：统一纳入 !showCommentsScreen 与 !isMainSubSheetOpen，临界阻尼零过冲丝滑升降
                val isMiniBarVisibleOnScreen = currentSong != null &&
                    !showNowPlaying &&
                    !showCommentsScreen &&
                    !showViperEffectOverlay &&
                    !isMainSubSheetOpen
                AnimatedVisibility(
                    visible = isMiniBarVisibleOnScreen,
                    enter = if (reducedMotion) {
                        fadeIn(tween(100))
                    } else {
                        slideInVertically(
                            initialOffsetY = { (it * 0.85f).toInt() },
                            animationSpec = ConceptMotion.spatialSheetSpring()
                        ) + fadeIn(tween(durationMillis = 220, easing = ConceptMotion.EmphasizedDecelerate))
                    },
                    exit = if (reducedMotion) {
                        fadeOut(tween(90))
                    } else {
                        slideOutVertically(
                            targetOffsetY = { (it * 0.85f).toInt() },
                            animationSpec = tween(durationMillis = 230, easing = ConceptMotion.GentleSpatialExitEasing)
                        ) + fadeOut(tween(durationMillis = 180, easing = ConceptMotion.GentleSpatialExitEasing))
                    }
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
            currentBackStackEntryId = navBackStackEntry?.id,
            isNavContentCoveredByGlobalOverlay = isNavContentCoveredByGlobalOverlay,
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

        // 全局顶层悬浮提示胶囊（层级高于全屏播放页与所有浮层，超时 3.2s 自动平滑淡出，支持轻触立即关闭）
        ConceptSoftFloatingVisibility(
            visible = isGlobalToastVisible && lastVisibleToastText.isNotBlank(),
            slideOffsetYDp = (-16).dp,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 12.dp, start = 20.dp, end = 20.dp)
                .zIndex(200f)
        ) { progressProvider ->
            val toastTextNow = lastVisibleToastText
            val isSkipNotice = toastTextNow.contains("自动跳过")
            val isCarNotice = toastTextNow.contains("车载模式")
            val isDarkNow = com.concept.music.ui.theme.LocalIsDarkTheme.current || showNowPlaying
            Box(
                modifier = Modifier
                    .widthIn(max = 380.dp)
                    .conceptSoftPopupShadow(
                        cornerRadius = 18.dp,
                        isDark = isDarkNow,
                        ambientAlphaMultiplier = 0.85f,
                        progressProvider = progressProvider
                    )
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (isDarkNow) Color(0xFF141E30) else conceptSheetContainerColor(),
                    contentColor = if (isDarkNow) Color.White else MaterialTheme.colorScheme.onSurface,
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .graphicsLayer {
                            alpha = (progressProvider() * 1.35f).coerceIn(0f, 1f)
                        }
                        .softCardClickable(shape = RoundedCornerShape(18.dp)) {
                            isGlobalToastVisible = false
                            musicPlayerViewModel.clearToastAndError()
                            com.concept.music.service.CarSessionManager.clearAutoDetectedCarNotice()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = when {
                                isCarNotice -> Icons.Rounded.DirectionsCar
                                isSkipNotice -> Icons.Rounded.SkipNext
                                else -> Icons.Rounded.Info
                            },
                            contentDescription = null,
                            tint = if (isCarNotice || isSkipNotice) ConceptCyanAccent else ConceptCoralAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = toastTextNow,
                            color = if (isDarkNow) Color.White else MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * 主页面（「发现」与「我的」）120Hz 同平面水平滑轨舞台：
 * - 两页始终在全屏固定约束下测量，仅在 GPU `graphicsLayer` 阶段按临界阻尼连续弹簧相位做 100% 满屏宽水平位移 (`dir * fullWidth`)、
 *   C1 连续微景深缩放与速度联动方向性运动虚化，彻底杜绝 `navigation-compose 2.7.7` 下因 `visibleEntries` / `saveState` 竞态触发默认
 *   `SizeTransform(clip=true)` 而产生的「居中窗口向四周扩散填充满屏幕」异常，并配合亚像素收敛阈值 (`0.00025f`) 保证零过冲、零末端跳变；
 * - 支持中途快速往返点击时的连续速度平滑反转；静止后自动卸载非激活 Tab 并通过 `SaveableStateHolder` 无损保留两页滚动位置。
 */
@Composable
private fun MainHomeTabsStage(
    selectedTab: Int,
    tabSaveableStateHolder: SaveableStateHolder,
    discoverContent: @Composable (isTabActive: Boolean) -> Unit,
    libraryContent: @Composable (isTabActive: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val tabProgress = remember {
        Animatable(
            initialValue = selectedTab.toFloat(),
            visibilityThreshold = MAIN_TAB_PROGRESS_VISIBILITY_THRESHOLD
        )
    }

    LaunchedEffect(selectedTab) {
        val target = selectedTab.toFloat()
        if (tabProgress.value != target || tabProgress.targetValue != target) {
            tabProgress.animateTo(
                targetValue = target,
                animationSpec = ConceptMotion.coplanarTabSpring(
                    visibilityThreshold = MAIN_TAB_PROGRESS_VISIBILITY_THRESHOLD
                )
            )
        }
    }

    val renderDiscover by remember(selectedTab) {
        derivedStateOf {
            shouldRenderMainTab(
                tabIndex = 0,
                selectedTab = selectedTab,
                progress = tabProgress.value,
                isAnimating = tabProgress.isRunning
            )
        }
    }
    val renderLibrary by remember(selectedTab) {
        derivedStateOf {
            shouldRenderMainTab(
                tabIndex = 1,
                selectedTab = selectedTab,
                progress = tabProgress.value,
                isAnimating = tabProgress.isRunning
            )
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
    ) {
        if (renderDiscover) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(if (selectedTab == 0) 1f else 0f)
                    .graphicsLayer {
                        val tf = computeMainTabLayerTransform(
                            tabIndex = 0,
                            progress = tabProgress.value,
                            fullWidth = size.width,
                            selectedTab = selectedTab
                        )
                        translationX = tf.translationX
                        scaleX = tf.scale
                        scaleY = tf.scale
                        alpha = tf.alpha
                    }
            ) {
                tabSaveableStateHolder.SaveableStateProvider(key = Screen.Discover.route) {
                    discoverContent(selectedTab == 0)
                }
            }
        }

        if (renderLibrary) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(if (selectedTab == 1) 1f else 0f)
                    .graphicsLayer {
                        val tf = computeMainTabLayerTransform(
                            tabIndex = 1,
                            progress = tabProgress.value,
                            fullWidth = size.width,
                            selectedTab = selectedTab
                        )
                        translationX = tf.translationX
                        scaleX = tf.scale
                        scaleY = tf.scale
                        alpha = tf.alpha
                    }
            ) {
                tabSaveableStateHolder.SaveableStateProvider(key = Screen.Library.route) {
                    libraryContent(selectedTab == 1)
                }
            }
        }
    }
}
