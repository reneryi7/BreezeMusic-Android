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

internal fun isSubDetailRoute(currentRoute: String): Boolean =
    currentRoute.startsWith("playlist_detail") ||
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
        currentRoute == "viper_effect" ||
        currentRoute == "accounts" ||
        currentRoute == "login"

internal fun shouldShowFloatingMiniBarForRoute(currentRoute: String): Boolean =
    currentRoute != "login" &&
        currentRoute != "accounts" &&
        !currentRoute.startsWith("settings") &&
        currentRoute != "vip_center" &&
        currentRoute != "viper_effect" &&
        currentRoute != "audio_recognize"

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
internal fun AnimatedContentScope.ConceptSpatialPageFrame(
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

internal fun NavGraphBuilder.spatialComposable(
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

