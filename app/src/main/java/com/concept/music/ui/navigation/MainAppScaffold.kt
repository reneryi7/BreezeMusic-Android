package com.concept.music.ui.navigation

import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.zIndex
import kotlin.math.abs
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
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
import com.concept.music.ui.components.VipCenterScreen
import com.concept.music.ui.components.ViperSoundEffectScreen
import com.concept.music.ui.components.parseSongArtistNames
import com.concept.music.ui.home.DailyRecommendScreen
import com.concept.music.ui.home.HomeScreen
import com.concept.music.ui.home.InspirationPlaylistScreen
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
import com.concept.music.ui.settings.SettingsCategory
import com.concept.music.ui.settings.SettingsScreen
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.LocalConceptBackdropState
import com.concept.music.ui.theme.conceptBackdropSource
import com.concept.music.ui.theme.rememberConceptBackdropState
import com.concept.music.ui.theme.LocalGlobalOverlayCoversNavContent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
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
    isAnimating: Boolean,
    hasVisited: Boolean = false
): Boolean {
    if (tabIndex == selectedTab || hasVisited) return true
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

internal fun resolveEffectiveNowPlayingVisible(
    showNowPlaying: Boolean,
    hasCurrentSong: Boolean
): Boolean = showNowPlaying && hasCurrentSong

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
    hasBlockingGlobalOverlay: Boolean,
    hasCurrentSong: Boolean = true
): Boolean = hasCurrentSong &&
    !reopenEntryId.isNullOrBlank() &&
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
            tween(durationMillis = if (reducedMotion) 80 else ConceptMotion.PAGE_ENTER_DURATION_MS, easing = ConceptMotion.EmphasizedDecelerate)
        },
        label = "spatialPageScrimAlpha"
    ) { state ->
        if (state == EnterExitState.PostExit) targetScrim else 0f
    }
    val edgeShadowAlphaState = transition.animateFloat(
        transitionSpec = {
            tween(durationMillis = if (reducedMotion) 70 else ConceptMotion.PAGE_EXIT_DURATION_MS, easing = ConceptMotion.EmphasizedDecelerate)
        },
        label = "spatialPageEdgeShadowAlpha"
    ) { state ->
        if (!reducedMotion && enableEdgeShadow && state == EnterExitState.PreEnter) 1f else 0f
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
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
    arguments: List<NamedNavArgument> = emptyList(),
    enableEdgeShadow: Boolean = true,
    content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit
) {
    composable(route = route, arguments = arguments) { backStackEntry ->
        ConceptSpatialPageFrame(enableEdgeShadow = enableEdgeShadow) {
            content(backStackEntry)
        }
    }
}

internal enum class GlobalDismissableSheetKey {
    ACTION_SHEET,
    PLAYLIST_SORT,
    SONG_SHARE,
    PLAYLIST_SHARE,
    ADD_TO_PLAYLIST,
    CREATE_PLAYLIST,
    SONG_DETAIL,
    SONG_DOWNLOAD,
    MULTI_ARTIST_PICKER
}

internal fun resolveSongByPendingManualLyricId(
    songId: String,
    currentSong: Song?,
    queue: List<Song>,
    localTracks: List<com.concept.music.data.model.LocalAudioTrack>
): Song? {
    val clean = songId.trim()
    if (clean.isBlank()) return null
    val normalizedRaw = clean.removePrefix("local_")
    if (currentSong != null &&
        (currentSong.id == clean || currentSong.id.removePrefix("local_") == normalizedRaw)
    ) {
        return currentSong
    }
    queue.firstOrNull {
        it.id == clean || it.id.removePrefix("local_") == normalizedRaw
    }?.let { return it }
    localTracks.firstOrNull {
        it.id == clean || it.id == normalizedRaw || "local_${it.id}" == clean
    }?.let { return it.toSong() }
    return null
}

@Stable
internal class MainOverlayStateHolder(
    val showNowPlayingState: MutableState<Boolean> = mutableStateOf(false),
    val showCommentsScreenState: MutableState<Boolean> = mutableStateOf(false),
    val showViperEffectOverlayState: MutableState<Boolean> = mutableStateOf(false),
    val pendingManualLyricBindSongIdState: MutableState<String?> = mutableStateOf(null)
) {
    val nowPlayingDismissedByGestureState = mutableStateOf(false)
    val isNowPlayingDraggingState = mutableStateOf(false)
    val nowPlayingInnerBackInterceptorState = mutableStateOf<(() -> Boolean)?>(null)
    val showGlobalQueueSheetState = mutableStateOf(false)
    val activeResourceCommentTargetState = mutableStateOf<ResourceCommentOverlayTarget?>(null)
    val reopenNowPlayingAtBackStackIdState = mutableStateOf<String?>(null)
    val reopenNowPlayingSameRouteEntryIdState = mutableStateOf<String?>(null)
    val actionSheetSongState = mutableStateOf<Song?>(null)
    val actionSheetRemoveCallbackState = mutableStateOf<(() -> Unit)?>(null)
    val songToAddToPlaylistState = mutableStateOf<Song?>(null)
    val addToPlaylistStyleFromPlayerState = mutableStateOf(false)
    val showCreatePlaylistFromGlobalState = mutableStateOf(false)
    val detailSheetSongState = mutableStateOf<Song?>(null)
    val songToDownloadState = mutableStateOf<Song?>(null)
    val songToShareState = mutableStateOf<Song?>(null)
    val playlistToShareState = mutableStateOf<Playlist?>(null)
    val detectedSharedTargetState = mutableStateOf<ResolvedSharedMusicTarget?>(null)
    val multiArtistPickerSongState = mutableStateOf<Song?>(null)
    val isHomeSubSheetOpenState = mutableStateOf(false)
    val isLibrarySubSheetOpenState = mutableStateOf(false)
    val activeDetailSubSheetOwnersState = mutableStateOf<Set<String>>(emptySet())
    val globalPlaylistSortIsCreatedByMeState = mutableStateOf<Boolean?>(null)
    val dismissingGlobalSheetsState = mutableStateOf<Set<GlobalDismissableSheetKey>>(emptySet())
    var pendingEntityNavigationJob: Job? = null

    fun setDetailSubSheetOpen(owner: String, open: Boolean) {
        val current = activeDetailSubSheetOwnersState.value
        val next = if (open) current + owner else current - owner
        if (next != current) {
            activeDetailSubSheetOwnersState.value = next
        }
    }

    fun hasActiveDetailSubSheet(): Boolean = activeDetailSubSheetOwnersState.value.isNotEmpty()

    /**
     * 当播放队列清空、移出最后一首、删除唯一活跃队列或账号切换导致无当前曲目时，
     * 原子复位全屏播放页展开态、拖拽/内部返回拦截器与详情页回返标记，防止底栏失踪及后续播歌自动弹回播放页。
     */
    fun dismissNowPlayingForEmptyTrack() {
        showNowPlayingState.value = false
        nowPlayingDismissedByGestureState.value = false
        isNowPlayingDraggingState.value = false
        nowPlayingInnerBackInterceptorState.value = null
        reopenNowPlayingAtBackStackIdState.value = null
        reopenNowPlayingSameRouteEntryIdState.value = null
    }

    fun cancelPendingEntityNavigation() {
        pendingEntityNavigationJob?.cancel()
        pendingEntityNavigationJob = null
    }

    fun onGlobalSheetOpened(key: GlobalDismissableSheetKey) {
        val current = dismissingGlobalSheetsState.value
        if (key in current) {
            dismissingGlobalSheetsState.value = current - key
        }
    }

    fun onGlobalSheetDismissStart(key: GlobalDismissableSheetKey) {
        val current = dismissingGlobalSheetsState.value
        if (key !in current) {
            dismissingGlobalSheetsState.value = current + key
        }
    }

    fun onGlobalSheetDismissed(key: GlobalDismissableSheetKey) {
        val current = dismissingGlobalSheetsState.value
        if (key in current) {
            dismissingGlobalSheetsState.value = current - key
        }
    }

    fun pruneStaleDismissingSheets() {
        val current = dismissingGlobalSheetsState.value
        if (current.isEmpty()) return
        val cleaned = current.filter { key ->
            when (key) {
                GlobalDismissableSheetKey.ACTION_SHEET -> actionSheetSongState.value != null
                GlobalDismissableSheetKey.PLAYLIST_SORT -> globalPlaylistSortIsCreatedByMeState.value != null
                GlobalDismissableSheetKey.SONG_SHARE -> songToShareState.value != null
                GlobalDismissableSheetKey.PLAYLIST_SHARE -> playlistToShareState.value != null
                GlobalDismissableSheetKey.ADD_TO_PLAYLIST -> songToAddToPlaylistState.value != null
                GlobalDismissableSheetKey.CREATE_PLAYLIST -> showCreatePlaylistFromGlobalState.value
                GlobalDismissableSheetKey.SONG_DETAIL -> detailSheetSongState.value != null
                GlobalDismissableSheetKey.SONG_DOWNLOAD -> songToDownloadState.value != null
                GlobalDismissableSheetKey.MULTI_ARTIST_PICKER -> multiArtistPickerSongState.value != null
            }
        }.toSet()
        if (cleaned != current) {
            dismissingGlobalSheetsState.value = cleaned
        }
    }

    /**
     * 统计当前活跃且未进入离场动画的全局抽屉/弹窗数量：
     * - 支持连环抽屉切换（如歌曲菜单跳转分享/歌单/下载抽屉）与多抽屉叠加，只要仍有任一活跃抽屉未退场，底栏绝不闪现。
     */
    fun activeUndismissingGlobalSheetCount(): Int {
        val dismissing = dismissingGlobalSheetsState.value
        var count = 0
        if (actionSheetSongState.value != null && GlobalDismissableSheetKey.ACTION_SHEET !in dismissing) count++
        if (globalPlaylistSortIsCreatedByMeState.value != null && GlobalDismissableSheetKey.PLAYLIST_SORT !in dismissing) count++
        if (songToShareState.value != null && GlobalDismissableSheetKey.SONG_SHARE !in dismissing) count++
        if (playlistToShareState.value != null && GlobalDismissableSheetKey.PLAYLIST_SHARE !in dismissing) count++
        if (songToAddToPlaylistState.value != null && GlobalDismissableSheetKey.ADD_TO_PLAYLIST !in dismissing) count++
        if (showCreatePlaylistFromGlobalState.value && GlobalDismissableSheetKey.CREATE_PLAYLIST !in dismissing) count++
        if (detailSheetSongState.value != null && GlobalDismissableSheetKey.SONG_DETAIL !in dismissing) count++
        if (songToDownloadState.value != null && GlobalDismissableSheetKey.SONG_DOWNLOAD !in dismissing) count++
        if (detectedSharedTargetState.value != null) count++
        if (multiArtistPickerSongState.value != null && GlobalDismissableSheetKey.MULTI_ARTIST_PICKER !in dismissing) count++
        return count
    }

    fun dismissTransientGlobalOverlays(clearReopenMarks: Boolean = true) {
        cancelPendingEntityNavigation()
        showCommentsScreenState.value = false
        showViperEffectOverlayState.value = false
        activeResourceCommentTargetState.value = null
        showGlobalQueueSheetState.value = false
        actionSheetSongState.value = null
        actionSheetRemoveCallbackState.value = null
        songToAddToPlaylistState.value = null
        addToPlaylistStyleFromPlayerState.value = false
        showCreatePlaylistFromGlobalState.value = false
        detailSheetSongState.value = null
        songToDownloadState.value = null
        songToShareState.value = null
        playlistToShareState.value = null
        detectedSharedTargetState.value = null
        multiArtistPickerSongState.value = null
        globalPlaylistSortIsCreatedByMeState.value = null
        dismissingGlobalSheetsState.value = emptySet()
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

    // 绑定猜你喜欢无限续播回调：当私人 FM 播放队列剩余 <= 3 首或播至队尾时静默追加下一批 20 首
    DisposableEffect(musicPlayerViewModel, homeViewModel) {
        musicPlayerViewModel.onPersonalFmQueueNeedsRefill = { currentQueue ->
            homeViewModel.refillMorePersonalFmSongs(
                existingQueue = currentQueue,
                contextAnchorSong = currentQueue.lastOrNull(),
                onAppended = { moreSongs ->
                    musicPlayerViewModel.appendPersonalFmQueueSongs(moreSongs)
                }
            )
        }
        musicPlayerViewModel.onPersonalFmTailExhaustedRefill = { currentQueue, onResult ->
            homeViewModel.refillMorePersonalFmSongs(
                existingQueue = currentQueue,
                contextAnchorSong = currentQueue.lastOrNull(),
                onFinished = onResult
            )
        }
        onDispose {
            musicPlayerViewModel.onPersonalFmQueueNeedsRefill = null
            musicPlayerViewModel.onPersonalFmTailExhaustedRefill = null
        }
    }

    // 独立叶子组件静默预热首页首屏封面图到 Coil 缓存，避免在根组件 MainContent 订阅高频列表引发整树重组
    CoverPrewarmEffect(homeViewModel = homeViewModel)

    // 关键性能优化：在根组件 MainContent 层仅订阅低频状态（当前曲目、播放状态），
    // 高频播放进度由 playbackPositionFlow 与 currentSmoothPositionMs() 按需在叶节点绘制期读取，
    // 错误轻提示已上移至 MainGlobalOverlaysHost 顶层独立订阅，避免错误状态触发主壳层重组
    val playerStateHolder = musicPlayerViewModel.uiState.collectAsState()
    val currentSong by remember(playerStateHolder) {
        derivedStateOf { playerStateHolder.value.currentSong }
    }
    val hasCurrentSong = currentSong != null
    val hasCommentOverlayTarget by remember(playerStateHolder) {
        derivedStateOf {
            val st = playerStateHolder.value
            (st.commentTargetSong ?: st.currentSong) != null
        }
    }
    val isPlaying by remember(playerStateHolder) {
        derivedStateOf { playerStateHolder.value.isPlaying }
    }
    val personalFmAutoAppendEnabled by remember(playerStateHolder) {
        derivedStateOf { playerStateHolder.value.personalFmAutoAppendEnabled }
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

    val savedShowNowPlayingState = rememberSaveable { mutableStateOf(false) }
    val savedShowCommentsScreenState = rememberSaveable { mutableStateOf(false) }
    val savedShowViperEffectOverlayState = rememberSaveable { mutableStateOf(false) }
    val savedPendingManualLyricBindSongIdState = rememberSaveable { mutableStateOf<String?>(null) }
    val overlayState = remember(
        savedShowNowPlayingState,
        savedShowCommentsScreenState,
        savedShowViperEffectOverlayState,
        savedPendingManualLyricBindSongIdState
    ) {
        MainOverlayStateHolder(
            showNowPlayingState = savedShowNowPlayingState,
            showCommentsScreenState = savedShowCommentsScreenState,
            showViperEffectOverlayState = savedShowViperEffectOverlayState,
            pendingManualLyricBindSongIdState = savedPendingManualLyricBindSongIdState
        )
    }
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
    var pendingManualLyricBindSongId by overlayState.pendingManualLyricBindSongIdState
    var playlistToShare by overlayState.playlistToShareState
    var detectedSharedTarget by overlayState.detectedSharedTargetState
    var multiArtistPickerSong by overlayState.multiArtistPickerSongState
    var isHomeSubSheetOpen by overlayState.isHomeSubSheetOpenState
    var isLibrarySubSheetOpen by overlayState.isLibrarySubSheetOpenState
    var globalPlaylistSortIsCreatedByMe by overlayState.globalPlaylistSortIsCreatedByMeState
    val safeNavigate: (String) -> Boolean = { route ->
        navController.safeNavigate(route)
    }
    val openSongActionSheet: (Song, (() -> Unit)?) -> Unit = { song, removeCallback ->
        overlayState.onGlobalSheetOpened(GlobalDismissableSheetKey.ACTION_SHEET)
        actionSheetSong = song
        actionSheetRemoveCallback = removeCallback
    }
    val manualLyricFilePicker = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        val targetSongId = pendingManualLyricBindSongId?.trim()?.takeIf { it.isNotBlank() }
        pendingManualLyricBindSongId = null
        if (uri != null && targetSongId != null) {
            val restoredTarget = resolveSongByPendingManualLyricId(
                songId = targetSongId,
                currentSong = musicPlayerViewModel.uiState.value.currentSong,
                queue = musicPlayerViewModel.uiState.value.playlistQueue,
                localTracks = libraryViewModel.localTracks.value
            )
            val effectiveSongId = restoredTarget?.id ?: targetSongId
            libraryViewModel.bindLocalLyricToSong(effectiveSongId, uri) { ok, msg ->
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                if (ok) {
                    musicPlayerViewModel.reloadCurrentSongLyric(effectiveSongId)
                }
            }
        }
    }

    val hasGlobalExtendedSheet = globalPlaylistSortIsCreatedByMe != null
    LaunchedEffect(
        actionSheetSong,
        globalPlaylistSortIsCreatedByMe,
        songToShare,
        playlistToShare,
        songToAddToPlaylist,
        showCreatePlaylistFromGlobal,
        detailSheetSong,
        songToDownload,
        multiArtistPickerSong
    ) {
        overlayState.pruneStaleDismissingSheets()
    }
    val hasActiveGlobalSheet = overlayState.activeUndismissingGlobalSheetCount() > 0
    val isNowPlayingActive = resolveEffectiveNowPlayingVisible(
        showNowPlaying = showNowPlaying,
        hasCurrentSong = hasCurrentSong
    )
    LaunchedEffect(
        hasCurrentSong,
        showNowPlaying,
        reopenNowPlayingAtBackStackId,
        reopenNowPlayingSameRouteEntryId
    ) {
        if (!hasCurrentSong && (
                showNowPlaying ||
                    reopenNowPlayingAtBackStackId != null ||
                    reopenNowPlayingSameRouteEntryId != null
                )
        ) {
            overlayState.dismissNowPlayingForEmptyTrack()
        }
    }
    LaunchedEffect(showCommentsScreen, hasCommentOverlayTarget) {
        if (showCommentsScreen && !hasCommentOverlayTarget) {
            showCommentsScreen = false
        }
    }
    val isMainSubSheetOpen = isHomeSubSheetOpen || isLibrarySubSheetOpen ||
        overlayState.hasActiveDetailSubSheet() ||
        hasActiveGlobalSheet ||
        activeResourceCommentTarget != null

    val isNavContentCoveredByGlobalOverlay = hasBlockingGlobalOverlayForNavContent(
        showNowPlaying = showNowPlaying,
        hasCurrentSong = hasCurrentSong,
        showCommentsScreen = showCommentsScreen,
        showViperEffectOverlay = showViperEffectOverlay,
        hasActiveResourceComment = activeResourceCommentTarget != null,
        showGlobalQueueSheet = showGlobalQueueSheet && !isNowPlayingActive,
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
    val incomingIntentShareEvent by MainActivity.incomingSharedTextFlow.collectAsState()
    val openNowPlayingRequestToken by MainActivity.openNowPlayingRequestFlow.collectAsState()
    val openWidgetStudioRequest by MainActivity.openWidgetStudioRequestFlow.collectAsState()
    val openAudioRecognizeRequestToken by MainActivity.openAudioRecognizeRequestFlow.collectAsState()

    // 0c. 响应桌面长按 App 图标「听歌识曲」快捷方式：清浮层并一步直达听歌识曲页
    LaunchedEffect(openAudioRecognizeRequestToken) {
        if (openAudioRecognizeRequestToken == 0L) return@LaunchedEffect
        MainActivity.openAudioRecognizeRequestFlow.value = 0L
        showNowPlaying = false
        overlayState.dismissTransientGlobalOverlays(clearReopenMarks = true)
        safeNavigate("audio_recognize")
    }

    // 0b. 响应桌面长按小组件「编辑/设置」：直达设置 → 桌面小组件
    LaunchedEffect(openWidgetStudioRequest) {
        if (openWidgetStudioRequest == null) return@LaunchedEffect
        showNowPlaying = false
        overlayState.dismissTransientGlobalOverlays(clearReopenMarks = true)
        safeNavigate("settings")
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

    // 绑定桌面小组件与系统媒体通知栏/锁屏/控制中心/流体云红心喜欢回调，确保前台与「我喜欢」歌单双向实时同步
    DisposableEffect(musicPlayerViewModel, libraryViewModel, context) {
        val toggleCurrentFavorite: (Boolean?) -> Unit = { desiredFavorite ->
            val target = musicPlayerViewModel.uiState.value.currentSong
            if (target != null) {
                val currentlyLiked = libraryViewModel.isSongLiked(target)
                if (desiredFavorite != null && currentlyLiked == desiredFavorite) {
                    com.concept.music.service.PlaybackCoordinator.updateCurrentSongFavoriteState(currentlyLiked)
                    com.concept.music.service.ConceptMusicWidgetUpdater.updateState(
                        context = context.applicationContext,
                        isFavorite = currentlyLiked
                    )
                } else {
                    mainScope.launch {
                        libraryViewModel.toggleFavorite(target) { _, isLikedNow, msg ->
                            com.concept.music.service.PlaybackCoordinator.updateCurrentSongFavoriteState(isLikedNow)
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
        }
        com.concept.music.service.ConceptMusicWidgetUpdater.onToggleFavorite = {
            toggleCurrentFavorite(null)
        }
        com.concept.music.service.PlaybackCoordinator.onToggleFavoriteDelegate = toggleCurrentFavorite
        onDispose {
            com.concept.music.service.ConceptMusicWidgetUpdater.onToggleFavorite = null
            com.concept.music.service.PlaybackCoordinator.onToggleFavoriteDelegate = null
        }
    }

    // 1. 响应系统分享菜单 (ACTION_SEND / ACTION_VIEW) 传入的酷狗分享链接（基于唯一 eventId 防同内容二次分享被 StateFlow 吞掉）
    LaunchedEffect(incomingIntentShareEvent) {
        val event = incomingIntentShareEvent ?: return@LaunchedEffect
        MainActivity.incomingSharedTextFlow.compareAndSet(event, null)
        val raw = event.text
        com.concept.music.service.AppPermissionManager.markClipboardTextHandled(raw)
        val resolved = withContext(Dispatchers.IO) {
            try {
                VipManager.music.resolveSharedMusicText(raw)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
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
                        try {
                            VipManager.music.resolveSharedMusicText(clipText)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            null
                        }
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
        val wasInPlayer = isNowPlayingActive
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

        overlayState.dismissTransientGlobalOverlays(clearReopenMarks = true)
        showNowPlaying = false
        if (isSameArtist || isSameAlbum) {
            if (wasInPlayer) {
                reopenNowPlayingSameRouteEntryId = currentEntry?.id
            }
        } else {
            if (wasInPlayer) {
                reopenNowPlayingAtBackStackId = currentEntry?.id
            }
            safeNavigate(targetRoute)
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
                if (hasCurrentSong) {
                    showNowPlaying = true
                }
            } else if (navController.previousBackStackEntry != null) {
                val prevId = navController.previousBackStackEntry?.id
                val shouldReopenPlayer = reopenNowPlayingAtBackStackId != null && prevId == reopenNowPlayingAtBackStackId
                navController.popBackStack()
                if (shouldReopenPlayer) {
                    reopenNowPlayingAtBackStackId = null
                    if (hasCurrentSong) {
                        showNowPlaying = true
                    }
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
            if (hasCurrentSong) {
                showNowPlaying = true
            }
        }
        if (reopenNowPlayingSameRouteEntryId != null && navRoute == Screen.Discover.route) {
            reopenNowPlayingSameRouteEntryId = null
        }
    }

    val isSameRouteReopenBackActive = shouldEnableSameRouteReopenBack(
        reopenEntryId = reopenNowPlayingSameRouteEntryId,
        currentEntryId = navBackStackEntry?.id,
        hasBlockingGlobalOverlay = isNavContentCoveredByGlobalOverlay,
        hasCurrentSong = hasCurrentSong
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

    // 路由切换、主 Tab 切换或全屏播放页开关变化时自动取消在途的慢速歌手/专辑解析任务，杜绝过时结果劫持导航
    LaunchedEffect(navBackStackEntry?.id, selectedMainTab, showNowPlaying) {
        overlayState.cancelPendingEntityNavigation()
    }
    DisposableEffect(overlayState) {
        onDispose { overlayState.cancelPendingEntityNavigation() }
    }

    val navigateToSingleArtist: (String, String?) -> Unit = { artistName, preResolvedId ->
        overlayState.cancelPendingEntityNavigation()
        val cleanId = preResolvedId?.trim().orEmpty()
        if (cleanId.isNotBlank() && cleanId != "0") {
            openSubRouteFromContext("artist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(cleanId)}")
        } else {
            val cleanArtist = artistName.trim()
            if (cleanArtist.isBlank()) {
                Toast.makeText(context, "未获取到歌手信息", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "正在进入「$cleanArtist」主页...", Toast.LENGTH_SHORT).show()
                val startEntryId = navController.currentBackStackEntry?.id
                val startTab = selectedMainTab
                val startInNowPlaying = showNowPlaying
                val job = mainScope.launch {
                    val resolvedId = withContext(Dispatchers.IO) {
                        try {
                            VipManager.music.searchArtists(cleanArtist, page = 1, pageSize = 5)
                                .firstOrNull { it.id.isNotBlank() && it.id != "0" }
                                ?.id
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            null
                        }
                    }
                    coroutineContext.ensureActive()
                    if (navController.currentBackStackEntry?.id != startEntryId ||
                        selectedMainTab != startTab ||
                        showNowPlaying != startInNowPlaying
                    ) {
                        return@launch
                    }
                    if (overlayState.pendingEntityNavigationJob === coroutineContext[Job]) {
                        overlayState.pendingEntityNavigationJob = null
                    }
                    if (!resolvedId.isNullOrBlank()) {
                        openSubRouteFromContext("artist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(resolvedId)}")
                    } else if (isActive) {
                        Toast.makeText(context, "未找到「$cleanArtist」的歌手主页", Toast.LENGTH_SHORT).show()
                    }
                }
                overlayState.pendingEntityNavigationJob = job
            }
        }
    }

    val navigateToSongArtist: (Song) -> Unit = { targetSong ->
        val artistNames = com.concept.music.ui.components.parseSongArtistNames(targetSong.artist)
        if (artistNames.size >= 2) {
            overlayState.onGlobalSheetOpened(GlobalDismissableSheetKey.MULTI_ARTIST_PICKER)
            multiArtistPickerSong = targetSong
        } else {
            val singleName = artistNames.firstOrNull() ?: targetSong.artist.trim()
            navigateToSingleArtist(singleName, targetSong.artistId)
        }
    }

    val navigateToSongAlbum: (Song) -> Unit = { targetSong ->
        overlayState.cancelPendingEntityNavigation()
        val directAlbumId = targetSong.albumId.trim()
        if (directAlbumId.isNotBlank() && directAlbumId != "0") {
            openSubRouteFromContext("album_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(directAlbumId)}")
        } else {
            Toast.makeText(context, "正在定位所属专辑...", Toast.LENGTH_SHORT).show()
            val startEntryId = navController.currentBackStackEntry?.id
            val startTab = selectedMainTab
            val startInNowPlaying = showNowPlaying
            val job = mainScope.launch {
                val resolvedAlbumId = withContext(Dispatchers.IO) {
                    try {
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
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        null
                    }
                }
                coroutineContext.ensureActive()
                if (navController.currentBackStackEntry?.id != startEntryId ||
                    selectedMainTab != startTab ||
                    showNowPlaying != startInNowPlaying
                ) {
                    return@launch
                }
                if (overlayState.pendingEntityNavigationJob === coroutineContext[Job]) {
                    overlayState.pendingEntityNavigationJob = null
                }
                if (!resolvedAlbumId.isNullOrBlank()) {
                    openSubRouteFromContext("album_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(resolvedAlbumId)}")
                } else if (isActive) {
                    Toast.makeText(context, "该曲目暂无关联专辑详情", Toast.LENGTH_SHORT).show()
                }
            }
            overlayState.pendingEntityNavigationJob = job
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
        overlayState.dismissTransientGlobalOverlays(clearReopenMarks = true)
        showNowPlaying = false
        libraryViewModel.openLogin()
        safeNavigate("login")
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
        currentRoute.startsWith("inspiration_playlists") ||
        currentRoute == "search" ||
        currentRoute == "audio_recognize" ||
        currentRoute.startsWith("settings") ||
        currentRoute == "download_queue" ||
        currentRoute == "vip_center" ||
        currentRoute == "viper_effect"

    val showFloatingMiniBar = currentRoute != "login" &&
        currentRoute != "accounts" &&
        !currentRoute.startsWith("settings") &&
        currentRoute != "vip_center" &&
        currentRoute != "viper_effect" &&
        currentRoute != "audio_recognize"
    val showBottomNavBar = navMode == com.concept.music.ui.theme.ConceptNavigationMode.BOTTOM_BAR &&
        showFloatingMiniBar && !isSubDetail && !isNowPlayingActive && !showViperEffectOverlay

    val baseHomeOverlayOpen = showCommentsScreen || isNowPlayingActive || showViperEffectOverlay || isSubDetail || activeResourceCommentTarget != null

    val renderDiscoverScreen: @Composable (isTabActive: Boolean, modifier: Modifier) -> Unit = { isTabActive, paneModifier ->
        HomeScreen(
            viewModel = homeViewModel,
            onSongClick = { song, list ->
                musicPlayerViewModel.playSong(song, list)
            },
            onSongClickWithSource = { song, list, sourceKey ->
                musicPlayerViewModel.playSong(
                    song = song,
                    queue = list,
                    queueSourceKey = sourceKey
                )
            },
            onPlayPersonalFm = { song, list ->
                musicPlayerViewModel.playSong(
                    song = song,
                    queue = list,
                    isPersonalFm = true,
                    queueSourceKey = "personal_fm"
                )
            },
            onSyncActiveQueue = { sourceKey, songs ->
                musicPlayerViewModel.syncOrAppendSourceQueue(sourceKey, songs)
            },
            onSearchClick = {
                searchViewModel.resetTabToDefault()
                safeNavigate("search")
            },
            onRecognizeClick = {
                safeNavigate("audio_recognize")
            },
            onOpenDailyRecommend = {
                safeNavigate("daily_recommend")
            },
            onOpenNewSongExpress = {
                safeNavigate("new_song_express")
            },
            onOpenRank = { rankId ->
                safeNavigate("rank_detail/$rankId")
            },
            onOpenRadio = { channelId ->
                val target = com.concept.music.util.SecurityGuards.encodeSafeNavSegment(channelId.ifBlank { "all" }, "all")
                safeNavigate("radio_station/$target")
            },
            onOpenInspirationPlaylists = { tabKey, sceneId ->
                val safeTab = com.concept.music.util.SecurityGuards.encodeSafeNavSegment(
                    tabKey.ifBlank { "PLAYLISTS" },
                    "PLAYLISTS"
                )
                val safeScene = if (sceneId.isBlank()) {
                    ""
                } else {
                    com.concept.music.util.SecurityGuards.encodeSafeNavSegment(sceneId, "")
                }
                safeNavigate("inspiration_playlists?tab=$safeTab&sceneId=$safeScene")
            },
            onOpenPlaylist = { playlistId ->
                safeNavigate("playlist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(playlistId)}")
            },
            currentSong = currentSong,
            isPlaying = isPlaying,
            onTogglePlayPause = { musicPlayerViewModel.togglePlayPause() },
            onSongMoreClick = { song ->
                openSongActionSheet(song, null)
            },
            isOverlayOpen = baseHomeOverlayOpen || !isTabActive,
            onSubSheetOpenChanged = { isHomeSubSheetOpen = it },
            personalFmAutoAppendEnabled = personalFmAutoAppendEnabled,
            onSetPersonalFmAutoAppendEnabled = { musicPlayerViewModel.setPersonalFmAutoAppendEnabled(it) },
            onOpenRecommendationPreference = {
                safeNavigate("settings?category=${SettingsCategory.RECOMMENDATION_PREFERENCE.name}&direct=true")
            },
            modifier = paneModifier
        )
    }

    val renderLibraryScreen: @Composable (isTabActive: Boolean, modifier: Modifier) -> Unit = { isTabActive, paneModifier ->
        LibraryScreen(
            viewModel = libraryViewModel,
            onLogin = openLogin,
            onAccounts = { safeNavigate("accounts") },
            onOpenPlaylist = { playlistId ->
                safeNavigate("playlist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(playlistId, "like")}")
            },
            onOpenSearch = {
                searchViewModel.resetTabToDefault()
                safeNavigate("search")
            },
            onOpenSettings = {
                safeNavigate("settings")
            },
            onOpenDownloadQueue = {
                safeNavigate("download_queue")
            },
            onOpenVipCenter = {
                safeNavigate("vip_center")
            },
            onOpenArtist = { artistId ->
                safeNavigate("artist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(artistId)}")
            },
            onOpenAlbum = { albumId ->
                safeNavigate("album_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(albumId)}")
            },
            onPlaySong = { song, list ->
                musicPlayerViewModel.playSong(song, list)
            },
            onOpenCloudDisk = {
                safeNavigate("cloud_disk")
            },
            onOpenListenRank = {
                safeNavigate("listen_rank")
            },
            onOpenPlaylistSortSheet = { isCreated ->
                overlayState.onGlobalSheetOpened(GlobalDismissableSheetKey.PLAYLIST_SORT)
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
    val hasFullScreenImmersiveOverlay = isNowPlayingActive ||
        showCommentsScreen ||
        activeResourceCommentTarget != null ||
        showViperEffectOverlay
    val isNowPlayingDragging by overlayState.isNowPlayingDraggingState
    var isImmersiveOverlaySettled by remember { mutableStateOf(false) }
    LaunchedEffect(hasFullScreenImmersiveOverlay) {
        if (hasFullScreenImmersiveOverlay) {
            kotlinx.coroutines.delay(500L)
            isImmersiveOverlaySettled = true
        } else {
            isImmersiveOverlaySettled = false
        }
    }
    // 全屏播放页/评论页/蝰蛇音效页进场落位且非手势下拉态时，直接裁剪底层被 100% 不透明遮挡的 NavHost 绘制，
    // 消除双应用重叠光栅化；转场途中改用零字体重光栅的纯垂直微视差位移 + 零 FBO 柔暗景深遮罩（彻底移除导致 Skia 逐帧重烤中文字体的整页缩放）
    val hideObscuredNavStage = hasFullScreenImmersiveOverlay && isImmersiveOverlaySettled && !isNowPlayingDragging
    val allowNavStageRecedeDepth = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S

    val navStageRecedeProgressState = animateFloatAsState(
        targetValue = if (hasFullScreenImmersiveOverlay && !reducedMotion && allowNavStageRecedeDepth) 1f else 0f,
        animationSpec = ConceptMotion.spatialPageSpring(
            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        ),
        visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD,
        label = "navStageRecedeDepth"
    )

    val isRecedingNow by remember {
        derivedStateOf { allowNavStageRecedeDepth && (hasFullScreenImmersiveOverlay || navStageRecedeProgressState.value > 0.002f) }
    }

    val mainBackdropState = rememberConceptBackdropState()
    val captureMainBackdrop = !hideObscuredNavStage &&
        (showBottomNavBar || (showFloatingMiniBar && hasCurrentSong)) &&
        !isNowPlayingActive &&
        !showCommentsScreen &&
        !showViperEffectOverlay

    // 将全屏沉浸浮层覆盖状态即时同步至全局嵌套毛玻璃门控，避免播放页/评论/音效页进出过渡期间
    // 二级页面局部 conceptBackdropSource（回顶/定位/多选毛玻璃）持续在底层双层空录与重模糊。
    androidx.compose.runtime.SideEffect {
        com.concept.music.ui.theme.ConceptBackdropState.isGlobalImmersiveOverlayActive = hasFullScreenImmersiveOverlay
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            com.concept.music.ui.theme.ConceptBackdropState.isGlobalImmersiveOverlayActive = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (isRecedingNow && !hideObscuredNavStage) Modifier.background(MaterialTheme.colorScheme.background) else Modifier)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (hideObscuredNavStage) {
                        Modifier.drawWithContent { }
                    } else {
                        // 始终为底层主舞台 Surface 建立独立硬件 RenderNodeLayer（默认 CompositingStrategy.Auto，0 额外离屏 FBO）：
                        // 彻底隔离兄弟层 MiniPlayerBar 30fps 旋转对 AndroidComposeView 根显示列表的重绘穿透，
                        // 使首页/我的页静置播放时 mainBackdropState.drawWithContent 0 触发（RenderThread 与主线程降耗 80%+），
                        // 同时 NavHost 内部真实滚动与切页仍正常失效并驱动 60Hz 合批实时毛玻璃。
                        Modifier
                            .graphicsLayer {
                                translationY = if (isRecedingNow) {
                                    -12.dp.toPx() * navStageRecedeProgressState.value
                                } else {
                                    0f
                                }
                            }
                            .then(
                                if (isRecedingNow) {
                                    Modifier.drawWithContent {
                                        drawContent()
                                        val dimA = 0.20f * navStageRecedeProgressState.value.coerceIn(0f, 1f)
                                        if (dimA > 0.004f) {
                                            drawRect(color = Color.Black.copy(alpha = dimA))
                                        }
                                    }
                                } else {
                                    Modifier
                                }
                            )
                            .conceptBackdropSource(
                                state = mainBackdropState,
                                enabled = captureMainBackdrop,
                                isGlobalHost = true
                            )
                    }
                ),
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
                // 零离屏 FBO 纯实体流体物理弹簧空间推入/视差退场（满帧 60/120Hz 丰富减速尾帧、任意打断速度连续、0MB Scratch RenderTarget）
                enterTransition = {
                    when {
                        reducedMotion -> fadeIn(tween(90))
                        else -> slideInHorizontally(
                            initialOffsetX = { fullWidth -> fullWidth },
                            animationSpec = ConceptMotion.spatialPageOffsetSpring()
                        )
                    }
                },
                exitTransition = {
                    when {
                        reducedMotion -> fadeOut(tween(90))
                        else -> slideOutHorizontally(
                            targetOffsetX = { fullWidth -> -(fullWidth * 0.24f).toInt() },
                            animationSpec = ConceptMotion.spatialPageOffsetSpring()
                        )
                    }
                },
                popEnterTransition = {
                    when {
                        reducedMotion -> fadeIn(tween(90))
                        else -> slideInHorizontally(
                            initialOffsetX = { fullWidth -> -(fullWidth * 0.24f).toInt() },
                            animationSpec = ConceptMotion.spatialPageExitOffsetSpring()
                        )
                    }
                },
                popExitTransition = {
                    when {
                        reducedMotion -> fadeOut(tween(90))
                        else -> slideOutHorizontally(
                            targetOffsetX = { fullWidth -> fullWidth },
                            animationSpec = ConceptMotion.spatialPageExitOffsetSpring()
                        )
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
                        onShufflePlay = { list ->
                            musicPlayerViewModel.playSongsShuffled(list)
                        },
                        onPlayNextBatch = { list ->
                            val added = musicPlayerViewModel.playNextBatch(list)
                            if (added > 0) {
                                Toast.makeText(context, "已将 $added 首加入下一首播放", Toast.LENGTH_SHORT).show()
                            }
                        },
                        currentSong = currentSong,
                        onSongMoreClick = { song ->
                            openSongActionSheet(song, null)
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
                            openSongActionSheet(song, null)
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
                        onSongClickWithSource = { song, list, sourceKey ->
                            musicPlayerViewModel.playSong(
                                song = song,
                                queue = list,
                                queueSourceKey = sourceKey
                            )
                        },
                        onSyncActiveQueue = { sourceKey, songs ->
                            musicPlayerViewModel.syncOrAppendSourceQueue(sourceKey, songs)
                        },
                        onShufflePlay = { list, sourceKey ->
                            musicPlayerViewModel.playSongsShuffled(list, sourceKey)
                        },
                        onPlayNextBatch = { list ->
                            val added = musicPlayerViewModel.playNextBatch(list)
                            if (added > 0) {
                                Toast.makeText(context, "已将 $added 首加入下一首播放", Toast.LENGTH_SHORT).show()
                            }
                        },
                        currentSong = currentSong,
                        onSongMoreClick = { song ->
                            openSongActionSheet(song, null)
                        },
                        onSubSheetOpenChanged = {
                            overlayState.setDetailSubSheetOpen("rank_detail:${backStackEntry.id}", it)
                        }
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
                        onSongClickWithSource = { song, list, sourceKey ->
                            musicPlayerViewModel.playSong(
                                song = song,
                                queue = list,
                                queueSourceKey = sourceKey
                            )
                        },
                        onSyncActiveQueue = { sourceKey, songs ->
                            musicPlayerViewModel.syncOrAppendSourceQueue(sourceKey, songs)
                        },
                        currentSong = currentSong,
                        isPlaying = isPlaying,
                        onSongMoreClick = { song ->
                            openSongActionSheet(song, null)
                        }
                    )
                }

                // 灵感歌单独立页（聚合精选 / 主题 / 音效 / 全部分类与场景氛围歌单）
                spatialComposable(
                    route = "inspiration_playlists?tab={tab}&sceneId={sceneId}",
                    arguments = listOf(
                        navArgument("tab") {
                            type = NavType.StringType
                            defaultValue = "PLAYLISTS"
                        },
                        navArgument("sceneId") {
                            type = NavType.StringType
                            defaultValue = ""
                        }
                    )
                ) { backStackEntry ->
                    val tabKey = backStackEntry.arguments?.getString("tab").orEmpty()
                    val sceneId = backStackEntry.arguments?.getString("sceneId").orEmpty()
                    InspirationPlaylistScreen(
                        viewModel = homeViewModel,
                        initialTabKey = tabKey,
                        initialSceneId = sceneId,
                        onBack = { safePopForEntry(backStackEntry.id) },
                        onOpenPlaylist = { playlistId ->
                            safeNavigate("playlist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(playlistId)}")
                        },
                        onSongClick = { song, list ->
                            musicPlayerViewModel.playSong(song, list)
                        },
                        onSongClickWithSource = { song, list, sourceKey ->
                            musicPlayerViewModel.playSong(
                                song = song,
                                queue = list,
                                queueSourceKey = sourceKey
                            )
                        },
                        currentSong = currentSong,
                        onSongMoreClick = { song ->
                            openSongActionSheet(song, null)
                        },
                        onSearchKeyword = { keyword ->
                            val clean = keyword.trim()
                            if (clean.isNotEmpty()) {
                                searchViewModel.search(clean)
                                safeNavigate("search")
                            }
                        },
                        onSubSheetOpenChanged = {
                            overlayState.setDetailSubSheetOpen("inspiration_playlists:${backStackEntry.id}", it)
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
                        val popped = navController.popBackStack(Screen.Discover.route, inclusive = false)
                        if (!popped) {
                            navController.safeNavigate(Screen.Discover.route) {
                                popUpTo(Screen.Library.route) { inclusive = true }
                                launchSingleTop = true
                            }
                        }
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
                            openSongActionSheet(song, null)
                        },
                        onOpenDownloadSettings = {
                            safeNavigate("settings")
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
                            openSongActionSheet(song, null)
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

                // 设置与播放偏好中心（支持可选 category 与 direct 参数一步直达二级设置，100% 兼容无参 "settings"）
                spatialComposable(
                    route = "settings?category={category}&direct={direct}",
                    arguments = listOf(
                        navArgument("category") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("direct") {
                            type = NavType.BoolType
                            defaultValue = false
                        }
                    )
                ) { backStackEntry ->
                    val rawCategory = backStackEntry.arguments?.getString("category")
                    val initialCategory = remember(rawCategory) {
                        rawCategory?.let { name -> runCatching { SettingsCategory.valueOf(name) }.getOrNull() }
                    }
                    val directReturn = backStackEntry.arguments?.getBoolean("direct") ?: false
                    SettingsScreen(
                        viewModel = musicPlayerViewModel,
                        onBackClick = { safePopForEntry(backStackEntry.id) },
                        onOpenViperEffect = {
                            safeNavigate("viper_effect")
                        },
                        initialCategory = initialCategory,
                        returnDirectlyFromInitialCategory = directReturn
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
                        onSongClickWithSource = { song, list, sourceKey ->
                            musicPlayerViewModel.playSong(
                                song = song,
                                queue = list,
                                queueSourceKey = sourceKey
                            )
                        },
                        onSyncActiveQueue = { sourceKey, songs ->
                            musicPlayerViewModel.syncOrAppendSourceQueue(sourceKey, songs)
                        },
                        onShufflePlay = { list, sourceKey ->
                            musicPlayerViewModel.playSongsShuffled(list, sourceKey)
                        },
                        onPlayNextBatch = { list ->
                            val added = musicPlayerViewModel.playNextBatch(list)
                            if (added > 0) {
                                Toast.makeText(context, "已将 $added 首加入下一首播放", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onAddNextPlay = { song ->
                            musicPlayerViewModel.playNext(song)
                        },
                        currentSong = currentSong,
                        onSongMoreClick = { song, removeCallback ->
                            openSongActionSheet(song, removeCallback)
                        },
                        onSharePlaylist = { targetPlaylist ->
                            overlayState.onGlobalSheetOpened(GlobalDismissableSheetKey.PLAYLIST_SHARE)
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
                            safeNavigate("settings")
                        },
                        onSubSheetOpenChanged = {
                            overlayState.setDetailSubSheetOpen("playlist_detail:${backStackEntry.id}", it)
                        }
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
                        onShufflePlay = { list ->
                            musicPlayerViewModel.playSongsShuffled(list)
                        },
                        onPlayNextBatch = { list ->
                            val added = musicPlayerViewModel.playNextBatch(list)
                            if (added > 0) {
                                Toast.makeText(context, "已将 $added 首加入下一首播放", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onAddNextPlay = { song ->
                            musicPlayerViewModel.playNext(song)
                        },
                        onArtistClick = { anchorSong ->
                            navigateToSongArtist(anchorSong)
                        },
                        currentSong = currentSong,
                        onSongMoreClick = { song ->
                            openSongActionSheet(song, null)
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
                        onSongClickWithSource = { song, list, sourceKey ->
                            musicPlayerViewModel.playSong(
                                song = song,
                                queue = list,
                                queueSourceKey = sourceKey
                            )
                        },
                        onSyncActiveQueue = { sourceKey, songs ->
                            musicPlayerViewModel.syncOrAppendSourceQueue(sourceKey, songs)
                        },
                        onShufflePlay = { list, sourceKey ->
                            musicPlayerViewModel.playSongsShuffled(list, sourceKey)
                        },
                        onPlayNextBatch = { list ->
                            val added = musicPlayerViewModel.playNextBatch(list)
                            if (added > 0) {
                                Toast.makeText(context, "已将 $added 首加入下一首播放", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onAlbumClick = { albumId ->
                            safeNavigate("album_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(albumId)}")
                        },
                        currentSong = currentSong,
                        onSongMoreClick = { song ->
                            openSongActionSheet(song, null)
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
                            if (musicPlayerViewModel.uiState.value.currentSong != null) {
                                showNowPlaying = true
                            }
                        },
                        onAlbumClick = { albumId ->
                            safeNavigate("album_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(albumId)}")
                        },
                        onPlaylistClick = { playlistId ->
                            safeNavigate("playlist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(playlistId, "like")}")
                        },
                        onArtistClick = { artistId ->
                            safeNavigate("artist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(artistId)}")
                        },
                        onRecognizeClick = {
                            safeNavigate("audio_recognize")
                        },
                        currentSong = currentSong,
                        onSongMoreClick = { song ->
                            openSongActionSheet(song, null)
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
                            if (musicPlayerViewModel.uiState.value.currentSong != null) {
                                showNowPlaying = true
                            }
                        },
                        onPlayNext = { song ->
                            musicPlayerViewModel.playNext(song)
                            Toast.makeText(context, "已加入下一首播放：${song.title}", Toast.LENGTH_SHORT).show()
                        },
                        onSongMoreClick = { song ->
                            openSongActionSheet(song, null)
                        },
                        onOpenSearch = {
                            searchViewModel.resetTabToDefault()
                            safeNavigate("search")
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

        // 「发现 / 我的」主导航栏：进出场对称临界阻尼物理弹簧，手机端贴底栏纯垂直滑入滑出零离屏 FBO，退场期冻结毛玻璃采帧复用纹理；
        // 恒定静态层级 zIndex(20f) 与悬浮播放条 zIndex(21f) 位于页内/歌曲更多抽屉 (0f..14f) 之上、全屏浮层 (40f+) 之下，
        // 使歌曲更多抽屉退出时与「猜你喜欢」抽屉保持完全一致的前景同步浮现体验。
        val isBottomNavVisibleNow = showBottomNavBar && !isMainSubSheetOpen
        AnimatedVisibility(
            visible = isBottomNavVisibleNow,
            modifier = Modifier
                .align(if (adaptiveInfo.isLargeScreenDevice) Alignment.CenterStart else Alignment.BottomCenter)
                .zIndex(20f),
            enter = if (reducedMotion) {
                fadeIn(tween(100))
            } else if (adaptiveInfo.isLargeScreenDevice) {
                slideInHorizontally(
                    initialOffsetX = { -it },
                    animationSpec = ConceptMotion.spatialSheetOffsetSpring()
                ) + fadeIn(animationSpec = tween(durationMillis = 250, easing = ConceptMotion.EmphasizedDecelerate))
            } else {
                slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = ConceptMotion.spatialSheetOffsetSpring()
                )
            },
            exit = if (reducedMotion) {
                fadeOut(tween(90))
            } else if (adaptiveInfo.isLargeScreenDevice) {
                slideOutHorizontally(
                    targetOffsetX = { -it },
                    animationSpec = ConceptMotion.spatialSheetExitOffsetSpring()
                ) + fadeOut(animationSpec = tween(durationMillis = 230, easing = ConceptMotion.EmphasizedDecelerate))
            } else {
                slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = ConceptMotion.spatialSheetExitOffsetSpring()
                )
            }
        ) {
            CompositionLocalProvider(
                com.concept.music.ui.theme.LocalConceptBackdropState provides mainBackdropState
            ) {
            BottomNavBar(
                currentRoute = currentRoute,
                freezeBackdrop = !isBottomNavVisibleNow,
                onNavigate = { route ->
                    val targetTab = mainTabIndex(route)
                    if (targetTab >= 0) {
                        if (navRoute != Screen.Discover.route) {
                            reopenNowPlayingAtBackStackId = null
                            reopenNowPlayingSameRouteEntryId = null
                            val popped = navController.popBackStack(Screen.Discover.route, inclusive = false)
                            if (!popped) {
                                safeNavigate(Screen.Discover.route)
                            }
                        }
                        if (selectedMainTab != targetTab) {
                            selectedMainTab = targetTab
                        }
                    }
                }
            )
            }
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
                    .zIndex(21f)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 10.dp)
                    .graphicsLayer {
                        translationY = miniBarOffsetYState.value
                    }
            ) {
                // 控制条进出抽屉弹窗与全屏浮层：采用轻盈景深退隐（微下沉 28% + 0.94x 柔和景深缩放 + 同步羽化淡出），
                // 彻底根治旧版 115% 向下俯冲撞向升起抽屉并在底栏边距处生硬裁切的不自然观感，且进出场物理曲线高度对称
                val isMiniBarVisibleOnScreen = hasCurrentSong &&
                    !isNowPlayingActive &&
                    !showCommentsScreen &&
                    !showViperEffectOverlay &&
                    !isMainSubSheetOpen
                AnimatedVisibility(
                    visible = isMiniBarVisibleOnScreen,
                    enter = if (reducedMotion) {
                        fadeIn(tween(80))
                    } else {
                        slideInVertically(
                            initialOffsetY = { (it * 0.28f).toInt() },
                            animationSpec = ConceptMotion.spatialSheetOffsetSpring()
                        ) + scaleIn(
                            initialScale = 0.94f,
                            animationSpec = ConceptMotion.spatialSheetSpring()
                        ) + fadeIn(
                            animationSpec = tween(durationMillis = 270, easing = ConceptMotion.EmphasizedDecelerate)
                        )
                    },
                    exit = if (reducedMotion) {
                        fadeOut(tween(80))
                    } else {
                        slideOutVertically(
                            targetOffsetY = { (it * 0.28f).toInt() },
                            animationSpec = ConceptMotion.spatialSheetExitOffsetSpring()
                        ) + scaleOut(
                            targetScale = 0.94f,
                            animationSpec = ConceptMotion.spatialSheetExitSpring()
                        ) + fadeOut(
                            animationSpec = tween(durationMillis = 240, easing = ConceptMotion.EmphasizedDecelerate)
                        )
                    }
                ) {
                    CompositionLocalProvider(
                        com.concept.music.ui.theme.LocalConceptBackdropState provides mainBackdropState
                    ) {
                        IsolatedMiniPlayerBarHost(
                            viewModel = musicPlayerViewModel,
                            isVisibleOnScreen = isMiniBarVisibleOnScreen,
                            freezeBackdrop = !isMiniBarVisibleOnScreen,
                            onBarClick = {
                                if (musicPlayerViewModel.uiState.value.currentSong != null) {
                                    showNowPlaying = true
                                }
                            },
                            onQueueClick = { showGlobalQueueSheet = true }
                        )
                    }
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
                pendingManualLyricBindSongId = targetSong.id
                runCatching {
                    manualLyricFilePicker.launch(arrayOf("*/*"))
                }.onFailure {
                    pendingManualLyricBindSongId = null
                    Toast.makeText(context, "无法打开系统文件选择器", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

/**
 * 主页面（「发现」与「我的」）120Hz 同平面水平滑轨舞台：
 * - 两页始终在全屏固定约束下测量，仅在 GPU `graphicsLayer` 阶段按临界阻尼连续弹簧相位做 100% 满屏宽水平位移 (`dir * fullWidth`)
 *   与 C1 连续微景深缩放，彻底杜绝 `navigation-compose 2.7.7` 下的居中窗口扩散异常，并配合亚像素收敛阈值 (`0.00025f`) 保证零过冲、零末端跳变；
 * - 首次访问后双主 Tab 保持轻量驻留（冷启动仅挂载当前激活页），切页仅做 `graphicsLayer` 变换与动画/可见性门控，彻底消除每次切回「我的」全树重建卡顿。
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

    var hasVisitedDiscover by rememberSaveable { mutableStateOf(selectedTab == 0) }
    var hasVisitedLibrary by rememberSaveable { mutableStateOf(selectedTab == 1) }
    if (selectedTab == 0 && !hasVisitedDiscover) {
        hasVisitedDiscover = true
    } else if (selectedTab == 1 && !hasVisitedLibrary) {
        hasVisitedLibrary = true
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

    val renderDiscover by remember(selectedTab, hasVisitedDiscover) {
        derivedStateOf {
            shouldRenderMainTab(
                tabIndex = 0,
                selectedTab = selectedTab,
                progress = tabProgress.value,
                isAnimating = tabProgress.isRunning,
                hasVisited = hasVisitedDiscover
            )
        }
    }
    val renderLibrary by remember(selectedTab, hasVisitedLibrary) {
        derivedStateOf {
            shouldRenderMainTab(
                tabIndex = 1,
                selectedTab = selectedTab,
                progress = tabProgress.value,
                isAnimating = tabProgress.isRunning,
                hasVisited = hasVisitedLibrary
            )
        }
    }
    val parentCoveredByOverlay = LocalGlobalOverlayCoversNavContent.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
    ) {
        if (renderDiscover) {
            val isDiscoverActive = selectedTab == 0
            // 保持 graphicsLayer 节点稳定且全程 alpha = 1f、scale = 1f（纯水平位移，0 离屏 FBO、0 节点拆装抖动、0 字体缩放重绘）
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(if (isDiscoverActive) 1f else 0f)
                    .graphicsLayer {
                        val dir = -tabProgress.value
                        translationX = dir * size.width
                    }
            ) {
                CompositionLocalProvider(
                    LocalGlobalOverlayCoversNavContent provides (parentCoveredByOverlay || !isDiscoverActive)
                ) {
                    tabSaveableStateHolder.SaveableStateProvider(key = Screen.Discover.route) {
                        discoverContent(isDiscoverActive)
                    }
                }
            }
        }

        if (renderLibrary) {
            val isLibraryActive = selectedTab == 1
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(if (isLibraryActive) 1f else 0f)
                    .graphicsLayer {
                        val dir = 1f - tabProgress.value
                        translationX = dir * size.width
                    }
            ) {
                CompositionLocalProvider(
                    LocalGlobalOverlayCoversNavContent provides (parentCoveredByOverlay || !isLibraryActive)
                ) {
                    tabSaveableStateHolder.SaveableStateProvider(key = Screen.Library.route) {
                        libraryContent(isLibraryActive)
                    }
                }
            }
        }
    }
}
