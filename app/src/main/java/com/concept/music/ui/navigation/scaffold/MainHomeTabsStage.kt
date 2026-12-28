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


/**
 * 主页面（「发现」与「我的」）120Hz 同平面水平滑轨舞台：
 * - 两页始终在全屏固定约束下测量，仅在 GPU `graphicsLayer` 阶段按临界阻尼连续弹簧相位做 100% 满屏宽水平位移 (`dir * fullWidth`)
 *   与 C1 连续微景深缩放，彻底杜绝 `navigation-compose 2.7.7` 下的居中窗口扩散异常，并配合亚像素收敛阈值 (`0.00025f`) 保证零过冲、零末端跳变；
 * - 首次访问后双主 Tab 保持轻量驻留（冷启动仅挂载当前激活页），切页仅做 `graphicsLayer` 变换与动画/可见性门控，彻底消除每次切回「我的」全树重建卡顿。
 */
@Composable
internal fun MainHomeTabsStage(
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
