package com.concept.music.ui.navigation

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import com.concept.music.data.model.Song
import com.concept.music.data.vip.VipManager
import com.concept.music.service.SystemLyricBridge
import com.concept.music.ui.comment.CommentsScreen
import com.concept.music.ui.comment.ResourceCommentsScreen
import com.concept.music.ui.components.AddToPlaylistDialog
import com.concept.music.ui.components.ConceptSoftFloatingVisibility
import com.concept.music.ui.components.CreatePlaylistDialog
import com.concept.music.ui.components.FloatingLyricOverlay
import com.concept.music.ui.components.MiniPlayerBar
import com.concept.music.ui.components.NowPlayingSheet
import com.concept.music.ui.components.QueueBottomSheet
import com.concept.music.ui.components.SongActionBottomSheet
import com.concept.music.ui.components.SongDetailSheet
import com.concept.music.ui.components.ViperSoundEffectScreen
import com.concept.music.ui.components.conceptSoftPopupShadow
import com.concept.music.ui.components.parseSongArtistNames
import com.concept.music.ui.library.PlaylistOrderSortSheet
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.viewmodel.HomeViewModel
import com.concept.music.ui.viewmodel.LibraryViewModel
import com.concept.music.ui.viewmodel.MusicPlayerViewModel

@Composable
internal fun BoxScope.MainGlobalOverlaysHost(
    overlayState: MainOverlayStateHolder,
    navController: NavHostController,
    currentBackStackEntryId: String? = null,
    isNavContentCoveredByGlobalOverlay: Boolean = false,
    musicPlayerViewModel: MusicPlayerViewModel,
    libraryViewModel: LibraryViewModel,
    currentSong: Song?,
    navigateToSingleArtist: (String, String?) -> Unit,
    navigateToSongArtist: (Song) -> Unit,
    navigateToSongAlbum: (Song) -> Unit,
    onLaunchManualLyricPicker: (Song) -> Unit
) {
    val context = LocalContext.current
    val reducedMotion = LocalReducedMotionEnabled.current
    var showNowPlaying by overlayState.showNowPlayingState
    var nowPlayingDismissedByGesture by overlayState.nowPlayingDismissedByGestureState
    var nowPlayingInnerBackInterceptor by overlayState.nowPlayingInnerBackInterceptorState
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
    var playlistToShare by overlayState.playlistToShareState
    var detectedSharedTarget by overlayState.detectedSharedTargetState
    var multiArtistPickerSong by overlayState.multiArtistPickerSongState
    var globalPlaylistSortIsCreatedByMe by overlayState.globalPlaylistSortIsCreatedByMeState

        // 独立轻量预热当前正在播放曲目的高清封面与主色调色板，仅在前台亮屏可见时运行，保证零闪烁且杜绝后台/熄屏切歌浪费流量与解码功耗
        ActiveSongCoverAndPalettePrewarmEffect(
            currentSong = currentSong,
            musicPlayerViewModel = musicPlayerViewModel
        )

        val hasCurrentSong = currentSong != null
        val isNowPlayingActive = resolveEffectiveNowPlayingVisible(
            showNowPlaying = showNowPlaying,
            hasCurrentSong = hasCurrentSong
        )

        // 从底部悬浮控制条点击队列按钮直接弹出的播放队列抽屉（局部隔离 uiState 订阅，避免歌词换句重组整个全局浮层宿主）
        if (showGlobalQueueSheet && !isNowPlayingActive) {
            GlobalQueueSheetHost(
                musicPlayerViewModel = musicPlayerViewModel,
                onDismiss = { showGlobalQueueSheet = false }
            )
        }

        // 同路由返回恢复播放页拦截器（置于 NavHost 之后、常驻播放页 BackHandler 之前）：
        // 保证在「歌手/专辑页 → 播放页 → 同歌手/同专辑」场景下，侧边返回严格优先于 NavHost 出栈，
        // 且绑定精确的 entryId（下钻新页、无当前曲目或被全局浮层覆盖时自动让位，杜绝跨页泄漏与空曲目滞留）。
        val isSameRouteReopenBackActive = shouldEnableSameRouteReopenBack(
            reopenEntryId = reopenNowPlayingSameRouteEntryId,
            currentEntryId = currentBackStackEntryId,
            hasBlockingGlobalOverlay = isNavContentCoveredByGlobalOverlay,
            hasCurrentSong = hasCurrentSong
        )
        androidx.activity.compose.BackHandler(enabled = isSameRouteReopenBackActive) {
            reopenNowPlayingSameRouteEntryId = null
            if (currentSong != null) {
                showNowPlaying = true
            }
        }

        // 常驻根层级播放页返回拦截器（脱离 AnimatedVisibility 生命周期，且因 MainAppScaffold 移除 Scaffold SubcomposeLayout 而严格注册在 NavHost 之后）：
        // 1. 彻底修复后台点击小组件经 onNewIntent 打开播放页后，ColorOS / Android 14+ 预测性返回漏截直接退回桌面的问题；
        // 2. 彻底修复从歌单/歌手/专辑等二级路由点击悬浮播放条进入播放页后，首次侧边返回被 NavHost 抢先偷弹底层页面的缺陷。
        androidx.activity.compose.BackHandler(
            enabled = shouldEnableHoistedNowPlayingBack(
                showNowPlaying = showNowPlaying,
                hasCurrentSong = currentSong != null,
                showCommentsScreen = showCommentsScreen,
                showViperEffectOverlay = showViperEffectOverlay,
                hasActiveResourceComment = activeResourceCommentTarget != null,
                hasActionSheetSong = actionSheetSong != null,
                hasSongToAddToPlaylist = songToAddToPlaylist != null,
                showCreatePlaylistFromGlobal = showCreatePlaylistFromGlobal,
                hasDetailSheetSong = detailSheetSong != null,
                hasSongToDownload = songToDownload != null,
                hasSongToShare = songToShare != null,
                hasPlaylistToShare = playlistToShare != null,
                hasDetectedSharedTarget = detectedSharedTarget != null,
                hasMultiArtistPickerSong = multiArtistPickerSong != null,
                hasGlobalPlaylistSortSheet = globalPlaylistSortIsCreatedByMe != null
            )
        ) {
            val consumedByInner = nowPlayingInnerBackInterceptor?.invoke() == true
            if (!consumedByInner) {
                showNowPlaying = false
                reopenNowPlayingAtBackStackId = null
                reopenNowPlayingSameRouteEntryId = null
            }
        }

        // 精准计算全屏播放页当前是否真正在屏幕前台无遮挡可见：
        // 只要不在播放页（含退场动画期间）或被评论页/蝰蛇音效页/资源评论/下载/详情弹窗覆盖，立即向播放页下发 false 彻底挂起全部后台渲染。
        val isNowPlayingVisibleOnScreen = isNowPlayingActive &&
            !showCommentsScreen &&
            !showViperEffectOverlay &&
            activeResourceCommentTarget == null &&
            songToDownload == null &&
            detailSheetSong == null

        LaunchedEffect(isNowPlayingVisibleOnScreen) {
            musicPlayerViewModel.setPlayerSheetExpanded(isNowPlayingVisibleOnScreen)
        }
        DisposableEffect(musicPlayerViewModel) {
            onDispose {
                musicPlayerViewModel.setPlayerSheetExpanded(false)
            }
        }

        // 沉浸式全屏 Edge-to-Edge 播放器（方案 1A L2 统一 380ms/310ms 零过冲曲线；手势下拉滑出时自动跳过二次退场彻底根治闪回）
        LaunchedEffect(showNowPlaying) {
            if (showNowPlaying) {
                nowPlayingDismissedByGesture = false
            }
        }
        AnimatedVisibility(
            visible = isNowPlayingActive,
            modifier = Modifier.zIndex(40f),
            enter = if (reducedMotion) {
                fadeIn(tween(90))
            } else {
                slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = ConceptMotion.spatialSheetOffsetSpring()
                )
            },
            exit = when {
                nowPlayingDismissedByGesture -> ExitTransition.None
                reducedMotion -> fadeOut(tween(90))
                else -> slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = ConceptMotion.spatialSheetExitOffsetSpring()
                )
            }
        ) {
            IsolatedNowPlayingHost(
                musicPlayerViewModel = musicPlayerViewModel,
                libraryViewModel = libraryViewModel,
                isVisibleOnScreen = isNowPlayingVisibleOnScreen,
                onDismiss = {
                    overlayState.dismissNowPlayingForEmptyTrack()
                },
                onDismissByGesture = {
                    nowPlayingDismissedByGesture = true
                    showNowPlaying = false
                    reopenNowPlayingAtBackStackId = null
                    reopenNowPlayingSameRouteEntryId = null
                },
                onAddToPlaylist = {
                    overlayState.onGlobalSheetOpened(GlobalDismissableSheetKey.ADD_TO_PLAYLIST)
                    overlayState.addToPlaylistStyleFromPlayerState.value = true
                    songToAddToPlaylist = it
                },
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
                },
                onVerticalDragActiveChanged = { dragging ->
                    overlayState.isNowPlayingDraggingState.value = dragging
                }
            )
        }

        // 从播放页进入的独立全屏「蝰蛇音效与专业均衡器」页面（零离屏 FBO 纯流体物理弹簧推入）
        AnimatedVisibility(
            visible = showViperEffectOverlay,
            modifier = Modifier.zIndex(45f),
            enter = if (reducedMotion) {
                fadeIn(tween(90))
            } else {
                slideInHorizontally(
                    initialOffsetX = { fullWidth -> fullWidth },
                    animationSpec = ConceptMotion.spatialPageOffsetSpring()
                )
            },
            exit = if (reducedMotion) {
                fadeOut(tween(90))
            } else {
                slideOutHorizontally(
                    targetOffsetX = { fullWidth -> fullWidth },
                    animationSpec = ConceptMotion.spatialPageExitOffsetSpring()
                )
            }
        ) {
            ViperSoundEffectScreen(
                onBack = { showViperEffectOverlay = false },
                isBackHandlerEnabled = showViperEffectOverlay
            )
        }

        // 独立全屏评论浮层（零离屏 FBO 流体物理弹簧垂直滑入滑出，退场期自动释放 BackHandler）
        AnimatedVisibility(
            visible = showCommentsScreen,
            modifier = Modifier.zIndex(50f),
            enter = if (reducedMotion) {
                fadeIn(tween(90))
            } else {
                slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = ConceptMotion.spatialSheetOffsetSpring()
                )
            },
            exit = if (reducedMotion) {
                fadeOut(tween(90))
            } else {
                slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = ConceptMotion.spatialSheetExitOffsetSpring()
                )
            }
        ) {
            IsolatedCommentsScreenHost(
                musicPlayerViewModel = musicPlayerViewModel,
                isBackHandlerEnabled = showCommentsScreen,
                onBack = {
                    showCommentsScreen = false
                    musicPlayerViewModel.closeCommentsForTargetSong()
                }
            )
        }

        val dynamicAccentEnabled by remember(musicPlayerViewModel) {
            musicPlayerViewModel.uiState
                .map { it.dynamicCoverAccentEnabled }
                .distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = musicPlayerViewModel.uiState.value.dynamicCoverAccentEnabled)

        // 独立歌单 / 专辑评论浮层（缓存最近目标确保退场滑出动画完整播放，退场期自动释放 BackHandler）
        var lastResourceCommentTarget by remember { mutableStateOf<ResourceCommentOverlayTarget?>(null) }
        LaunchedEffect(activeResourceCommentTarget) {
            if (activeResourceCommentTarget != null) {
                lastResourceCommentTarget = activeResourceCommentTarget
            }
        }
        AnimatedVisibility(
            visible = activeResourceCommentTarget != null,
            modifier = Modifier.zIndex(55f),
            enter = if (reducedMotion) {
                fadeIn(tween(90))
            } else {
                slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = ConceptMotion.spatialSheetOffsetSpring()
                )
            },
            exit = if (reducedMotion) {
                fadeOut(tween(90))
            } else {
                slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = ConceptMotion.spatialSheetExitOffsetSpring()
                )
            }
        ) {
            val target = activeResourceCommentTarget ?: lastResourceCommentTarget
            if (target != null) {
                ResourceCommentsScreen(
                    targetType = target.targetType,
                    resourceId = target.resourceId,
                    resourceTitle = target.title,
                    resourceSubtitle = target.subtitle,
                    resourceCoverUrl = target.coverUrl,
                    dynamicCoverAccentEnabled = dynamicAccentEnabled,
                    isBackHandlerEnabled = activeResourceCommentTarget != null,
                    onBack = { activeResourceCommentTarget = null }
                )
            }
        }

        if (actionSheetSong != null) {
            val targetSong = actionSheetSong!!
            // 展开歌曲更多菜单时在后台 IO 前置预热封面取色缓存，点击「评论」时即 0ms 同步命中动态色板
            LaunchedEffect(targetSong.coverUrl, dynamicAccentEnabled) {
                val url = targetSong.coverUrl.trim()
                if (dynamicAccentEnabled &&
                    url.isNotBlank() &&
                    com.concept.music.ui.components.resolveCachedCoverPaletteSync(url) == null
                ) {
                    withContext(Dispatchers.IO) {
                        com.concept.music.ui.components.extractCoverMeshColors(context, url)
                    }
                }
            }
            val likedSongs by libraryViewModel.likedSongs.collectAsStateWithLifecycle()
            val isTargetLiked = libraryViewModel.isSongLiked(targetSong, likedSongs)
            SongActionBottomSheet(
                song = targetSong,
                isFavorite = isTargetLiked,
                // 恒定静态层级 zIndex(10f)：严格高于 NavHost 页内抽屉（如猜你喜欢抽屉 0f），
                // 又位于主底栏 (20f) 与悬浮播放条 (21f) 之下；普通退出/非连环动作在退场首帧立即同步通知
                // onGlobalSheetDismissStart(ACTION_SHEET)，让底栏与悬浮播放条与「猜你喜欢」抽屉一致丝滑同步浮现，
                // 而连环跳转分享/加入歌单/下载/详情/评论/多歌手弹窗时内部自动抑制该回调防止切换间隙闪现。
                zIndex = 10f,
                onDismissStart = {
                    overlayState.onGlobalSheetDismissStart(GlobalDismissableSheetKey.ACTION_SHEET)
                },
                onDismiss = {
                    overlayState.onGlobalSheetDismissed(GlobalDismissableSheetKey.ACTION_SHEET)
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
                    overlayState.onGlobalSheetOpened(GlobalDismissableSheetKey.ADD_TO_PLAYLIST)
                    overlayState.addToPlaylistStyleFromPlayerState.value = false
                    songToAddToPlaylist = targetSong
                },
                onShareSong = {
                    overlayState.onGlobalSheetOpened(GlobalDismissableSheetKey.SONG_SHARE)
                    songToShare = targetSong
                },
                onDownloadSong = {
                    overlayState.onGlobalSheetOpened(GlobalDismissableSheetKey.SONG_DOWNLOAD)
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
                    overlayState.onGlobalSheetOpened(GlobalDismissableSheetKey.SONG_DETAIL)
                    detailSheetSong = targetSong
                },
                onRemoveFromCurrentPlaylist = actionSheetRemoveCallback,
                onBindLocalLyric = if (targetSong.isLocalSong) {
                    { onLaunchManualLyricPicker(targetSong) }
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
                    onDismissStart = {
                        overlayState.onGlobalSheetDismissStart(GlobalDismissableSheetKey.PLAYLIST_SORT)
                    },
                    onDismiss = {
                        overlayState.onGlobalSheetDismissed(GlobalDismissableSheetKey.PLAYLIST_SORT)
                        globalPlaylistSortIsCreatedByMe = null
                    }
                )
            } else {
                LaunchedEffect(sortIsCreated) {
                    overlayState.onGlobalSheetDismissed(GlobalDismissableSheetKey.PLAYLIST_SORT)
                    globalPlaylistSortIsCreatedByMe = null
                }
            }
        }

        val addDialogFromPlayer = overlayState.addToPlaylistStyleFromPlayerState.value
        val activeAddDialogSong = songToAddToPlaylist
        var playerDialogPrimaryAccent by remember { mutableStateOf(com.concept.music.ui.theme.ConceptPrimary) }
        var playerDialogSecondaryAccent by remember { mutableStateOf(com.concept.music.ui.theme.ConceptCyanAccent) }
        LaunchedEffect(addDialogFromPlayer, activeAddDialogSong?.id, activeAddDialogSong?.coverUrl, dynamicAccentEnabled) {
            if (!addDialogFromPlayer || !dynamicAccentEnabled || activeAddDialogSong == null) {
                playerDialogPrimaryAccent = com.concept.music.ui.theme.ConceptPrimary
                playerDialogSecondaryAccent = com.concept.music.ui.theme.ConceptCyanAccent
            } else {
                val url = activeAddDialogSong.coverUrl
                if (url.isBlank()) {
                    playerDialogPrimaryAccent = com.concept.music.ui.theme.ConceptPrimary
                    playerDialogSecondaryAccent = com.concept.music.ui.theme.ConceptCyanAccent
                } else {
                    val cached = com.concept.music.ui.components.coverPaletteMemoryCache[url]
                        ?: com.concept.music.ui.components.coverPaletteMemoryCache[
                            com.concept.music.ui.components.normalizeKugouThumbUrl(url, "150")
                        ]
                    if (cached != null) {
                        playerDialogPrimaryAccent = cached.dominantAccent
                        playerDialogSecondaryAccent = cached.secondaryAccent
                    } else {
                        val extracted = withContext(Dispatchers.IO) {
                            com.concept.music.ui.components.extractCoverMeshColors(context, url)
                        }
                        if (extracted != null) {
                            playerDialogPrimaryAccent = extracted.dominantAccent
                            playerDialogSecondaryAccent = extracted.secondaryAccent
                        } else {
                            playerDialogPrimaryAccent = com.concept.music.ui.theme.ConceptPrimary
                            playerDialogSecondaryAccent = com.concept.music.ui.theme.ConceptCyanAccent
                        }
                    }
                }
            }
        }

        if (songToAddToPlaylist != null) {
            val targetSong = songToAddToPlaylist!!
            val playlists by libraryViewModel.playlists.collectAsState()
            val syncPalette = remember(addDialogFromPlayer, dynamicAccentEnabled, targetSong.coverUrl) {
                if (addDialogFromPlayer && dynamicAccentEnabled && targetSong.coverUrl.isNotBlank()) {
                    com.concept.music.ui.components.coverPaletteMemoryCache[targetSong.coverUrl]
                        ?: com.concept.music.ui.components.coverPaletteMemoryCache[
                            com.concept.music.ui.components.normalizeKugouThumbUrl(targetSong.coverUrl, "150")
                        ]
                } else null
            }
            val resolvedPrimary = syncPalette?.dominantAccent ?: playerDialogPrimaryAccent
            val resolvedSecondary = syncPalette?.secondaryAccent ?: playerDialogSecondaryAccent
            AddToPlaylistDialog(
                song = targetSong,
                playlists = playlists,
                isPlayerStyle = addDialogFromPlayer,
                accentColor = resolvedPrimary,
                secondaryAccentColor = resolvedSecondary,
                headerSubtitleOverride = if (targetSong.isLocalSong) {
                    "本地歌曲仅保存在本机，不会同步到云端"
                } else null,
                createPlaylistHint = if (targetSong.isLocalSong) {
                    "将创建纯本地歌单，不同步云端"
                } else null,
                onSelectPlaylist = { targetPl ->
                    overlayState.onGlobalSheetDismissed(GlobalDismissableSheetKey.ADD_TO_PLAYLIST)
                    songToAddToPlaylist = null
                    overlayState.addToPlaylistStyleFromPlayerState.value = false
                    libraryViewModel.addSongToPlaylist(targetPl, targetSong) { _, msg ->
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                },
                onCreateNewPlaylist = {
                    overlayState.onGlobalSheetOpened(GlobalDismissableSheetKey.CREATE_PLAYLIST)
                    showCreatePlaylistFromGlobal = true
                },
                onDismissStart = {
                    overlayState.onGlobalSheetDismissStart(GlobalDismissableSheetKey.ADD_TO_PLAYLIST)
                },
                onDismiss = {
                    overlayState.onGlobalSheetDismissed(GlobalDismissableSheetKey.ADD_TO_PLAYLIST)
                    songToAddToPlaylist = null
                    if (!showCreatePlaylistFromGlobal) {
                        overlayState.addToPlaylistStyleFromPlayerState.value = false
                    }
                }
            )
        }

        if (showCreatePlaylistFromGlobal) {
            val pendingSong = songToAddToPlaylist
            val createLocalOnly = pendingSong?.isLocalSong == true
            val syncCreatePalette = remember(addDialogFromPlayer, dynamicAccentEnabled, pendingSong?.coverUrl) {
                val url = pendingSong?.coverUrl.orEmpty()
                if (addDialogFromPlayer && dynamicAccentEnabled && url.isNotBlank()) {
                    com.concept.music.ui.components.coverPaletteMemoryCache[url]
                        ?: com.concept.music.ui.components.coverPaletteMemoryCache[
                            com.concept.music.ui.components.normalizeKugouThumbUrl(url, "150")
                        ]
                } else null
            }
            CreatePlaylistDialog(
                title = if (createLocalOnly) "新建本地歌单" else "新建歌单",
                subtitle = if (createLocalOnly) {
                    "纯本地歌单仅保存在本机，不会同步云端，并会立即加入当前本地歌曲"
                } else {
                    "输入歌单名称，创建专属音乐集"
                },
                isPlayerStyle = addDialogFromPlayer,
                accentColor = syncCreatePalette?.dominantAccent ?: playerDialogPrimaryAccent,
                secondaryAccentColor = syncCreatePalette?.secondaryAccent ?: playerDialogSecondaryAccent,
                onDismissStart = {
                    overlayState.onGlobalSheetDismissStart(GlobalDismissableSheetKey.CREATE_PLAYLIST)
                },
                onDismiss = {
                    overlayState.onGlobalSheetDismissed(GlobalDismissableSheetKey.CREATE_PLAYLIST)
                    showCreatePlaylistFromGlobal = false
                    if (songToAddToPlaylist == null) {
                        overlayState.addToPlaylistStyleFromPlayerState.value = false
                    }
                },
                onConfirmWithCallback = { name, onComplete ->
                    if (createLocalOnly) {
                        libraryViewModel.createLocalOnlyPlaylist(
                            name = name,
                            initialSongs = listOfNotNull(pendingSong),
                            onCreatedPlaylist = { createdPl ->
                                if (createdPl != null) {
                                    overlayState.onGlobalSheetDismissed(GlobalDismissableSheetKey.ADD_TO_PLAYLIST)
                                    songToAddToPlaylist = null
                                    overlayState.addToPlaylistStyleFromPlayerState.value = false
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
                                    overlayState.onGlobalSheetDismissed(GlobalDismissableSheetKey.ADD_TO_PLAYLIST)
                                    songToAddToPlaylist = null
                                    overlayState.addToPlaylistStyleFromPlayerState.value = false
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
                onDismissStart = {
                    overlayState.onGlobalSheetDismissStart(GlobalDismissableSheetKey.SONG_DETAIL)
                },
                onDismiss = {
                    overlayState.onGlobalSheetDismissed(GlobalDismissableSheetKey.SONG_DETAIL)
                    detailSheetSong = null
                }
            )
        }

        if (songToDownload != null) {
            com.concept.music.ui.components.SongDownloadDialog(
                song = songToDownload!!,
                onDismissStart = {
                    overlayState.onGlobalSheetDismissStart(GlobalDismissableSheetKey.SONG_DOWNLOAD)
                },
                onDismiss = {
                    overlayState.onGlobalSheetDismissed(GlobalDismissableSheetKey.SONG_DOWNLOAD)
                    songToDownload = null
                },
                onOpenDownloadSettings = {
                    overlayState.dismissTransientGlobalOverlays(clearReopenMarks = true)
                    showNowPlaying = false
                    navController.safeNavigate("settings")
                }
            )
        }

        if (songToShare != null) {
            val shareTarget = songToShare!!
            com.concept.music.ui.components.ShareMusicBottomSheet(
                song = shareTarget,
                zIndex = 14f,
                onDismissStart = {
                    overlayState.onGlobalSheetDismissStart(GlobalDismissableSheetKey.SONG_SHARE)
                },
                onDismiss = {
                    overlayState.onGlobalSheetDismissed(GlobalDismissableSheetKey.SONG_SHARE)
                    songToShare = null
                }
            )
        }

        if (playlistToShare != null) {
            val sharePlaylistTarget = playlistToShare!!
            com.concept.music.ui.components.ShareMusicBottomSheet(
                playlist = sharePlaylistTarget,
                zIndex = 14f,
                onDismissStart = {
                    overlayState.onGlobalSheetDismissStart(GlobalDismissableSheetKey.PLAYLIST_SHARE)
                },
                onDismiss = {
                    overlayState.onGlobalSheetDismissed(GlobalDismissableSheetKey.PLAYLIST_SHARE)
                    playlistToShare = null
                }
            )
        }

        if (detectedSharedTarget != null) {
            val target = detectedSharedTarget!!
            com.concept.music.ui.components.DetectedShareLinkDialog(
                target = target,
                onDismiss = { detectedSharedTarget = null },
                onPlaySongNow = { sharedSong ->
                    overlayState.dismissTransientGlobalOverlays(clearReopenMarks = true)
                    musicPlayerViewModel.playSongInCurrentQueue(sharedSong)
                    if (musicPlayerViewModel.uiState.value.currentSong != null) {
                        showNowPlaying = true
                    }
                },
                onPlaySongNext = { sharedSong ->
                    musicPlayerViewModel.playNext(sharedSong)
                    Toast.makeText(context, "已加入下一首播放：${sharedSong.title}", Toast.LENGTH_SHORT).show()
                },
                onOpenPlaylist = { playlistId, _, fallbackSongs ->
                    if (playlistId.isNotBlank() && !playlistId.startsWith("shared_playlist_")) {
                        overlayState.dismissTransientGlobalOverlays(clearReopenMarks = true)
                        showNowPlaying = false
                        navController.safeNavigate(
                            "playlist_detail/${com.concept.music.util.SecurityGuards.encodeSafeNavSegment(playlistId, "like")}"
                        )
                    } else if (fallbackSongs.isNotEmpty()) {
                        overlayState.dismissTransientGlobalOverlays(clearReopenMarks = true)
                        musicPlayerViewModel.playSong(fallbackSongs.first(), fallbackSongs)
                        if (musicPlayerViewModel.uiState.value.currentSong != null) {
                            showNowPlaying = true
                        }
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
                    overlayState.onGlobalSheetDismissed(GlobalDismissableSheetKey.MULTI_ARTIST_PICKER)
                    multiArtistPickerSong = null
                    navigateToSingleArtist(chosenName, resolvedId)
                },
                onDismissStart = {
                    overlayState.onGlobalSheetDismissStart(GlobalDismissableSheetKey.MULTI_ARTIST_PICKER)
                },
                onDismiss = {
                    overlayState.onGlobalSheetDismissed(GlobalDismissableSheetKey.MULTI_ARTIST_PICKER)
                    multiArtistPickerSong = null
                }
            )
        }

        // 独立隔离状态订阅的「桌面歌词」宿主
        IsolatedDesktopLyricHost(
            viewModel = musicPlayerViewModel,
            visible = !showViperEffectOverlay,
            onOpenPlayer = {
                if (musicPlayerViewModel.uiState.value.currentSong != null) {
                    showNowPlaying = true
                }
            }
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

        // 全局最顶层 3 秒自动平滑淡出播放提示胶囊（覆盖全屏播放页与所有抽屉之上，轻触立即关闭）
        IsolatedPlayerErrorToastHost(
            musicPlayerViewModel = musicPlayerViewModel
        )
    }

@Immutable
private data class MiniBarUiSlice(
    val currentSong: Song?,
    val isPlaying: Boolean,
    val isLoading: Boolean,
    val durationMs: Long,
    val pausedPositionMs: Long
)

@Composable
internal fun IsolatedWidgetFavoriteSyncHost(
    musicPlayerViewModel: MusicPlayerViewModel,
    libraryViewModel: LibraryViewModel
) {
    val context = LocalContext.current
    // 单源零重组监听当前曲目与「我喜欢」列表变更，统一同步系统媒体通知/锁屏/控制中心/流体云与桌面小组件红心；
    // 当 activeSong == null（如冷启动队列尚未水合）时严格跳过，防止误发 isFavorite = false 覆写状态。
    LaunchedEffect(musicPlayerViewModel, libraryViewModel, context) {
        kotlinx.coroutines.flow.combine(
            musicPlayerViewModel.uiState.map { it.currentSong }.distinctUntilChanged(),
            libraryViewModel.likedSongs
        ) { activeSong, likedList ->
            if (activeSong == null) null
            else activeSong.id to libraryViewModel.isSongLiked(activeSong, likedList)
        }.distinctUntilChanged().collect { snapshot ->
            if (snapshot != null) {
                val isLikedNow = snapshot.second
                com.concept.music.service.PlaybackCoordinator.updateCurrentSongFavoriteState(isLikedNow)
                com.concept.music.service.ConceptMusicWidgetUpdater.updateState(
                    context = context.applicationContext,
                    isFavorite = isLikedNow
                )
            }
        }
    }
}

@Composable
internal fun IsolatedMiniPlayerBarHost(
    viewModel: MusicPlayerViewModel,
    isVisibleOnScreen: Boolean = true,
    freezeBackdrop: Boolean = false,
    onBarClick: () -> Unit,
    onQueueClick: () -> Unit
) {
    val sliceFlow = remember(viewModel) {
        viewModel.uiState
            .map { st ->
                MiniBarUiSlice(
                    currentSong = st.currentSong,
                    isPlaying = st.isPlaying,
                    isLoading = st.loading && st.isPlaying,
                    durationMs = st.durationMs,
                    pausedPositionMs = if (st.isPlaying) 0L else st.currentPositionMs
                )
            }
            .distinctUntilChanged()
    }
    val initialState = viewModel.uiState.value
    val slice by sliceFlow.collectAsStateWithLifecycle(
        initialValue = MiniBarUiSlice(
            currentSong = initialState.currentSong,
            isPlaying = initialState.isPlaying,
            isLoading = initialState.loading && initialState.isPlaying,
            durationMs = initialState.durationMs,
            pausedPositionMs = if (initialState.isPlaying) 0L else initialState.currentPositionMs
        )
    )
    val positionProvider = remember(viewModel) { { viewModel.currentSmoothPositionMs() } }
    MiniPlayerBar(
        currentSong = slice.currentSong,
        isPlaying = slice.isPlaying,
        isLoading = slice.isLoading,
        currentPositionMs = slice.pausedPositionMs,
        durationMs = slice.durationMs,
        isVisibleOnScreen = isVisibleOnScreen,
        positionProvider = positionProvider,
        freezeBackdrop = freezeBackdrop,
        onTogglePlay = { viewModel.togglePlayPause() },
        onNextClick = { viewModel.skipToNext() },
        onPreviousClick = { viewModel.skipToPrevious() },
        onBarClick = onBarClick,
        onQueueClick = onQueueClick
    )
}

@Composable
internal fun CoverPrewarmEffect(homeViewModel: HomeViewModel) {
    val context = LocalContext.current
    val dailySongsForPrewarm by homeViewModel.dailyRecommendSongs.collectAsState()
    val fmSongsForPrewarm by homeViewModel.personalFmSongs.collectAsState()
    val newSongsForPrewarm by homeViewModel.currentNewSongs.collectAsState()
    LaunchedEffect(dailySongsForPrewarm.firstOrNull()?.coverUrl, fmSongsForPrewarm.firstOrNull()?.coverUrl, newSongsForPrewarm.size) {
        // 错峰让出首帧绘制关键窗口（200ms），尽快完成 Hero 封面预热并控制节奏避免解码风暴
        kotlinx.coroutines.delay(200L)
        withContext(Dispatchers.IO) {
            val heroUrls = buildList {
                dailySongsForPrewarm.firstOrNull()?.coverUrl?.takeIf { it.isNotBlank() }?.let(::add)
                fmSongsForPrewarm.firstOrNull()?.coverUrl?.takeIf { it.isNotBlank() }?.let(::add)
            }.distinct()
            val urlsToPrewarm = buildList {
                dailySongsForPrewarm.take(2).forEach { if (it.coverUrl.isNotBlank()) add(it.coverUrl) }
                fmSongsForPrewarm.take(2).forEach { if (it.coverUrl.isNotBlank()) add(it.coverUrl) }
                newSongsForPrewarm.take(4).forEach { if (it.coverUrl.isNotBlank()) add(it.coverUrl) }
            }.distinct()
            if (urlsToPrewarm.isEmpty() && heroUrls.isEmpty()) return@withContext
            val imageLoader = coil.Coil.imageLoader(context)
            // 同步对齐发现页 Hero 卡片（240/s240）与列表行缩略图（150/s144）的精确内存缓存 Key，实现首屏零穿透命中
            heroUrls.forEach { url ->
                val thumb240 = com.concept.music.ui.components.normalizeKugouThumbUrl(url, "240")
                if (thumb240.isNotEmpty()) {
                    runCatching {
                        imageLoader.enqueue(
                            coil.request.ImageRequest.Builder(context)
                                .data(thumb240)
                                .size(240, 240)
                                .precision(coil.size.Precision.INEXACT)
                                .memoryCacheKey("${thumb240}_s240")
                                .diskCacheKey(thumb240)
                                .allowHardware(android.os.Build.VERSION.SDK_INT < 34)
                                .crossfade(false)
                                .build()
                        )
                    }
                }
            }
            urlsToPrewarm.forEachIndexed { idx, url ->
                if (idx > 0 && idx % 3 == 0) {
                    kotlinx.coroutines.delay(80L)
                }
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
                                .allowHardware(android.os.Build.VERSION.SDK_INT < 34)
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
private fun ActiveSongCoverAndPalettePrewarmEffect(
    currentSong: Song?,
    musicPlayerViewModel: MusicPlayerViewModel
) {
    val context = LocalContext.current
    val isScreenActive = com.concept.music.ui.theme.rememberIsScreenActiveAndVisible()
    val coverUrl = currentSong?.coverUrl.orEmpty()
    val uiSnapshot = musicPlayerViewModel.uiState.value
    val isImmersiveCoverStyle = uiSnapshot.coverStyle == com.concept.music.ui.viewmodel.CoverStyle.IMMERSIVE
    val needsCoverBlurThumb = uiSnapshot.playerBackgroundStyle ==
        com.concept.music.ui.viewmodel.PlayerBackgroundStyle.COVER_BLUR ||
        (isImmersiveCoverStyle && uiSnapshot.landscapeImmersiveBackgroundStyle ==
            com.concept.music.ui.viewmodel.PlayerBackgroundStyle.COVER_BLUR)
    val needsImmersiveMistThumb = isImmersiveCoverStyle
    LaunchedEffect(coverUrl, isScreenActive, needsCoverBlurThumb, needsImmersiveMistThumb) {
        if (!isScreenActive || coverUrl.isBlank()) return@LaunchedEffect
        // 让出切歌与冷启动首帧 180ms 黄金窗口，优先保证音频解码与主线程 UI 帧率
        kotlinx.coroutines.delay(180L)
        withContext(Dispatchers.IO) {
            val imageLoader = coil.Coil.imageLoader(context)
            val thumb480 = com.concept.music.ui.components.normalizeKugouThumbUrl(coverUrl, "480")
            if (thumb480.isNotEmpty()) {
                val managedLocal = com.concept.music.data.repository.PlaylistCoverOverrideRepository
                    .resolveVerifiedManagedCoverFile(context, thumb480)
                runCatching {
                    imageLoader.enqueue(
                        coil.request.ImageRequest.Builder(context)
                            .data(managedLocal ?: thumb480)
                            .size(640, 640)
                            .precision(coil.size.Precision.INEXACT)
                            .memoryCacheKey("${thumb480}_s640")
                            .diskCacheKey(thumb480)
                            .allowHardware(android.os.Build.VERSION.SDK_INT < 34)
                            .crossfade(false)
                            .build()
                    )
                }
            }
            if (needsCoverBlurThumb || needsImmersiveMistThumb) {
                kotlinx.coroutines.delay(120L)
                val thumb400 = com.concept.music.ui.components.normalizeKugouThumbUrl(coverUrl, "400").ifBlank { coverUrl }
                if (thumb400.isNotEmpty()) {
                    val managedLocal400 = com.concept.music.data.repository.PlaylistCoverOverrideRepository
                        .resolveVerifiedManagedCoverFile(context, thumb400)
                    if (needsCoverBlurThumb) {
                        runCatching {
                            imageLoader.enqueue(
                                coil.request.ImageRequest.Builder(context)
                                    .data(managedLocal400 ?: thumb400)
                                    .size(400, 400)
                                    .precision(coil.size.Precision.INEXACT)
                                    .memoryCacheKey("${thumb400}_s400")
                                    .diskCacheKey(thumb400)
                                    .allowHardware(android.os.Build.VERSION.SDK_INT < 34)
                                    .crossfade(false)
                                    .build()
                            )
                        }
                    }
                    // 沉浸柔雾微澜对齐真实解码尺寸与内存缓存键（_mist_s256 / _mist_s48），避免 400x400 重复解码空转
                    if (needsImmersiveMistThumb) {
                        val mistDecodeSize = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) 256 else 48
                        runCatching {
                            imageLoader.enqueue(
                                coil.request.ImageRequest.Builder(context)
                                    .data(managedLocal400 ?: thumb400)
                                    .size(mistDecodeSize, mistDecodeSize)
                                    .precision(coil.size.Precision.INEXACT)
                                    .memoryCacheKey("${thumb400}_mist_s$mistDecodeSize")
                                    .diskCacheKey(thumb400)
                                    .allowHardware(android.os.Build.VERSION.SDK_INT < 34)
                                    .crossfade(false)
                                    .build()
                            )
                        }
                    }
                }
            }
            // 同步将封面动态色板预热至 coverPaletteMemoryCache，确保展开 NowPlayingSheet 首帧零色偏
            runCatching {
                com.concept.music.ui.components.extractCoverMeshColors(context, coverUrl)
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
    onDismissByGesture: () -> Unit = onDismiss,
    onAddToPlaylist: (Song) -> Unit,
    onOpenComments: () -> Unit,
    onOpenViperEffectPage: () -> Unit,
    onOpenArtist: (Song) -> Unit = {},
    onOpenSingleArtist: ((artistName: String, resolvedArtistId: String?) -> Unit)? = null,
    onOpenAlbum: (Song) -> Unit = {},
    onRegisterInnerBackHandler: (((() -> Boolean))?) -> Unit = {},
    onVerticalDragActiveChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    LaunchedEffect(musicPlayerViewModel, libraryViewModel) {
        musicPlayerViewModel.ensureRecentQueuesLoaded()
        libraryViewModel.ensureLibraryHydrated()
    }
    val playerUiState by musicPlayerViewModel.uiState.collectAsStateWithLifecycle()
    // 缓存最近有效曲目，确保在播放页内清空队列/移出末首触发下滑退场动画期间内容完整留存，退场卸载后自动释放
    var lastActiveNowPlayingSong by remember { mutableStateOf<Song?>(null) }
    val liveCurrentSong = playerUiState.currentSong
    if (liveCurrentSong != null) {
        lastActiveNowPlayingSong = liveCurrentSong
    }
    val currentSong = liveCurrentSong ?: lastActiveNowPlayingSong ?: return
    val likedSongs by libraryViewModel.likedSongs.collectAsStateWithLifecycle()
    val isCurrentSongLiked = remember(currentSong.id, currentSong.hash, likedSongs) {
        libraryViewModel.isSongLiked(currentSong, likedSongs)
    }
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
        onDeleteRecentQueue = { targetQueueId ->
            if (playerUiState.recentQueues.size <= 1 && targetQueueId == playerUiState.activeQueueId) {
                onDismiss()
            }
            musicPlayerViewModel.deleteRecentQueue(targetQueueId)
        },
        coverStyle = playerUiState.coverStyle,
        landscapeCoverStyle = playerUiState.landscapeCoverStyle,
        playerBackgroundStyle = playerUiState.playerBackgroundStyle,
        landscapeImmersiveBackgroundStyle = playerUiState.landscapeImmersiveBackgroundStyle,
        dynamicCoverAccentEnabled = playerUiState.dynamicCoverAccentEnabled,
        onSelectCoverStyle = { musicPlayerViewModel.setCoverStyle(it) },
        onSelectLandscapeCoverStyle = { musicPlayerViewModel.setLandscapeCoverStyle(it) },
        onSelectPlayerBackgroundStyle = { musicPlayerViewModel.setPlayerBackgroundStyle(it) },
        onSelectLandscapeImmersiveBackgroundStyle = { musicPlayerViewModel.setLandscapeImmersiveBackgroundStyle(it) },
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
        sleepTimerSelectedPresetMinutes = playerUiState.sleepTimerSelectedPresetMinutes,
        sleepStopAfterCurrentSong = playerUiState.sleepStopAfterCurrentSong,
        sleepPendingStopAtTrackEnd = playerUiState.sleepPendingStopAtTrackEnd,
        sleepExitAppOnFinish = playerUiState.sleepExitAppOnFinish,
        climaxModeEnabled = playerUiState.climaxModeEnabled,
        climaxUnlockedForCurrentSong = playerUiState.climaxUnlockedForCurrentSong,
        accompanyModeEnabled = playerUiState.accompanyModeEnabled,
        accompanySourceType = playerUiState.accompanySourceType,
        realtimeVocalSuppressionEnabled = playerUiState.realtimeVocalSuppressionEnabled,
        realtimeVocalRetentionRatio = playerUiState.realtimeVocalRetentionRatio,
        isFavorite = isCurrentSongLiked,
        onToggleFavorite = {
            val activeSong = playerUiState.currentSong ?: return@NowPlayingSheet
            libraryViewModel.toggleFavorite(activeSong) { _, _, msg ->
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        },
        onAddToPlaylist = {
            val activeSong = playerUiState.currentSong ?: return@NowPlayingSheet
            onAddToPlaylist(activeSong)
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
        onVerticalDragActiveChanged = onVerticalDragActiveChanged,
        onSetPlaybackSpeed = { musicPlayerViewModel.setPlaybackSpeed(it) },
        onSetPlaybackPitch = { musicPlayerViewModel.setPlaybackPitch(it) },
        onSetLinkPitchToSpeed = { musicPlayerViewModel.setLinkPitchToSpeed(it) },
        onResetSpeedAndPitch = { musicPlayerViewModel.resetSpeedAndPitch() },
        onSetSleepTimer = { mins, stopAfter -> musicPlayerViewModel.setSleepTimer(mins, stopAfter) },
        onSetSleepStopAfterCurrentSongPref = { musicPlayerViewModel.setSleepStopAfterCurrentSongPreference(it) },
        onSetSleepExitAppOnFinishPref = { musicPlayerViewModel.setSleepExitAppOnFinishPreference(it) },
        onCancelSleepTimer = { musicPlayerViewModel.cancelSleepTimer() },
        onToggleClimaxMode = { musicPlayerViewModel.toggleClimaxMode() },
        onUnlockFullTrack = { musicPlayerViewModel.unlockFullTrackForCurrentSong() },
        onToggleAccompanyMode = { musicPlayerViewModel.toggleAccompanyMode() },
        onToggleRealtimeVocalSuppression = { musicPlayerViewModel.toggleRealtimeVocalSuppression() },
        onSetRealtimeVocalRetentionRatio = { musicPlayerViewModel.setRealtimeVocalRetentionRatio(it) },
        onReorderQueueByMood = { mode -> musicPlayerViewModel.reorderQueueByMood(mode) },
        onMoveQueueItem = { fromIdx, toIdx -> musicPlayerViewModel.moveQueueItem(fromIdx, toIdx) },
        songDetail = playerUiState.songDetail,
        onDismiss = onDismiss,
        onDismissByGesture = onDismissByGesture,
        onTogglePlay = { musicPlayerViewModel.togglePlayPause() },
        onPrevious = { musicPlayerViewModel.skipToPrevious() },
        onNext = { musicPlayerViewModel.skipToNext() },
        onSeekTo = { musicPlayerViewModel.seekTo(it) },
        onSeekToLyricLine = { musicPlayerViewModel.seekToLyricLine(it) },
        onCyclePlayMode = { musicPlayerViewModel.cyclePlayMode() },
        onSelectQuality = { musicPlayerViewModel.setPreferredQuality(it) },
        onPlayQueueSong = {
            if (playerUiState.playlistQueue.isEmpty()) return@NowPlayingSheet
            musicPlayerViewModel.playSong(
                song = it,
                queue = playerUiState.playlistQueue,
                isPersonalFm = playerUiState.isPersonalFmQueue,
                queueSourceKey = playerUiState.activeQueueSourceKey
            )
        },
        onRemoveFromQueue = {
            if (playerUiState.playlistQueue.size <= 1) {
                onDismiss()
            }
            musicPlayerViewModel.removeFromQueue(it)
        },
        onClearQueue = {
            onDismiss()
            musicPlayerViewModel.clearQueue()
        },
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
    val bridgeState by SystemLyricBridge.state.collectAsStateWithLifecycle()
    // 当桌面歌词总开关关闭或已由系统级跨应用悬浮窗接管时，跳过应用内悬浮歌词树与高频状态订阅
    if (!bridgeState.floatingCapsuleEnabled || bridgeState.systemOverlayActive) return
    val playerUiState by viewModel.uiState.collectAsStateWithLifecycle()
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
        onClickCapsule = onOpenPlayer,
        modifier = Modifier.zIndex(100f)
    )
}

private data class CommentsSheetSlice(
    val song: Song?,
    val comments: List<com.concept.music.data.model.SongComment>,
    val totalCount: Int,
    val loading: Boolean,
    val currentType: String,
    val hasMore: Boolean,
    val dynamicCoverAccentEnabled: Boolean
)

@Composable
private fun IsolatedCommentsScreenHost(
    musicPlayerViewModel: MusicPlayerViewModel,
    isBackHandlerEnabled: Boolean,
    onBack: () -> Unit
) {
    // 精准切片评论状态，避免后台歌词/播放进度变化导致整个评论页重组
    val sliceFlow = remember(musicPlayerViewModel) {
        musicPlayerViewModel.uiState
            .map { st ->
                CommentsSheetSlice(
                    song = st.commentTargetSong ?: st.currentSong,
                    comments = st.comments,
                    totalCount = st.commentCount,
                    loading = st.commentsLoading,
                    currentType = st.commentType,
                    hasMore = st.commentsHasMore,
                    dynamicCoverAccentEnabled = st.dynamicCoverAccentEnabled
                )
            }
            .distinctUntilChanged()
    }
    val initialSlice = remember(musicPlayerViewModel) {
        val st = musicPlayerViewModel.uiState.value
        CommentsSheetSlice(
            song = st.commentTargetSong ?: st.currentSong,
            comments = st.comments,
            totalCount = st.commentCount,
            loading = st.commentsLoading,
            currentType = st.commentType,
            hasMore = st.commentsHasMore,
            dynamicCoverAccentEnabled = st.dynamicCoverAccentEnabled
        )
    }
    val slice by sliceFlow.collectAsState(initial = initialSlice)
    val accountSnapshot by VipManager.accounts.state.collectAsState()
    val userAvatar = accountSnapshot.profile?.avatarUrl ?: ""
    CommentsScreen(
        song = slice.song,
        comments = slice.comments,
        totalCount = slice.totalCount,
        loading = slice.loading,
        currentType = slice.currentType,
        hasMore = slice.hasMore,
        currentUserAvatar = userAvatar,
        currentUserId = accountSnapshot.currentId.orEmpty(),
        dynamicCoverAccentEnabled = slice.dynamicCoverAccentEnabled,
        isBackHandlerEnabled = isBackHandlerEnabled,
        onBack = onBack,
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

private data class QueueSheetSlice(
    val playlistQueue: List<Song>,
    val currentIndex: Int,
    val recentQueues: List<com.concept.music.ui.viewmodel.SavedPlayQueue>,
    val activeQueueId: String,
    val playMode: com.concept.music.ui.viewmodel.PlayMode,
    val climaxModeEnabled: Boolean,
    val isPersonalFmQueue: Boolean,
    val activeQueueSourceKey: String
)

@Composable
private fun GlobalQueueSheetHost(
    musicPlayerViewModel: MusicPlayerViewModel,
    onDismiss: () -> Unit
) {
    LaunchedEffect(musicPlayerViewModel) {
        musicPlayerViewModel.ensureRecentQueuesLoaded()
    }
    // 精准切片队列相关字段，彻底隔绝歌词换行与进度刷新对播放队列抽屉的无效重组
    val queueSliceFlow = remember(musicPlayerViewModel) {
        musicPlayerViewModel.uiState
            .map { st ->
                QueueSheetSlice(
                    playlistQueue = st.playlistQueue,
                    currentIndex = st.currentIndex,
                    recentQueues = st.recentQueues,
                    activeQueueId = st.activeQueueId,
                    playMode = st.playMode,
                    climaxModeEnabled = st.climaxModeEnabled,
                    isPersonalFmQueue = st.isPersonalFmQueue,
                    activeQueueSourceKey = st.activeQueueSourceKey
                )
            }
            .distinctUntilChanged()
    }
    val initialQueueSlice = remember(musicPlayerViewModel) {
        val st = musicPlayerViewModel.uiState.value
        QueueSheetSlice(
            playlistQueue = st.playlistQueue,
            currentIndex = st.currentIndex,
            recentQueues = st.recentQueues,
            activeQueueId = st.activeQueueId,
            playMode = st.playMode,
            climaxModeEnabled = st.climaxModeEnabled,
            isPersonalFmQueue = st.isPersonalFmQueue,
            activeQueueSourceKey = st.activeQueueSourceKey
        )
    }
    val playerUiState by queueSliceFlow.collectAsState(initial = initialQueueSlice)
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
        onDismiss = onDismiss,
        onSongClick = { song ->
            musicPlayerViewModel.playSong(
                song = song,
                queue = playerUiState.playlistQueue,
                isPersonalFm = playerUiState.isPersonalFmQueue,
                queueSourceKey = playerUiState.activeQueueSourceKey
            )
            onDismiss()
        },
        onRemoveSong = { musicPlayerViewModel.removeFromQueue(it) },
        onClear = { musicPlayerViewModel.clearQueue() },
        onReorderQueueByMood = { mode -> musicPlayerViewModel.reorderQueueByMood(mode) },
        onMoveQueueItem = { fromIdx, toIdx -> musicPlayerViewModel.moveQueueItem(fromIdx, toIdx) }
    )
}

internal const val PLAYER_ERROR_TOAST_AUTO_DISMISS_MS = 3_000L

@Composable
private fun BoxScope.IsolatedPlayerErrorToastHost(
    musicPlayerViewModel: MusicPlayerViewModel
) {
    val errorSliceFlow = remember(musicPlayerViewModel) {
        musicPlayerViewModel.uiState
            .map { it.error to it.errorEventId }
            .distinctUntilChanged()
    }
    val initialSlice = remember(musicPlayerViewModel) {
        val st = musicPlayerViewModel.uiState.value
        st.error to st.errorEventId
    }
    val errorSlice by errorSliceFlow.collectAsState(initial = initialSlice)
    val playerError = errorSlice.first?.takeIf { it.isNotBlank() }
    val errorEventId = errorSlice.second
    val reducedMotion = LocalReducedMotionEnabled.current

    var visible by remember { mutableStateOf(false) }
    var displayedMessage by remember { mutableStateOf("") }

    LaunchedEffect(errorEventId, playerError) {
        if (playerError != null) {
            displayedMessage = playerError
            visible = true
            delay(PLAYER_ERROR_TOAST_AUTO_DISMISS_MS)
            visible = false
            musicPlayerViewModel.clearError()
        } else {
            visible = false
        }
    }

    ConceptSoftFloatingVisibility(
        visible = visible && displayedMessage.isNotBlank(),
        slideOffsetYDp = (-18).dp,
        modifier = Modifier
            .align(Alignment.TopCenter)
            .zIndex(120f)
            .statusBarsPadding()
            .padding(top = 12.dp, start = 16.dp, end = 16.dp)
    ) { progressProvider ->
        Box(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .conceptSoftPopupShadow(
                    cornerRadius = 16.dp,
                    isDark = true,
                    ambientAlphaMultiplier = 0.92f,
                    progressProvider = progressProvider
                )
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF1B2333),
                contentColor = Color.White,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = (progressProvider() * 1.45f).coerceIn(0f, 1f)
                    }
                    .softCardClickable(shape = RoundedCornerShape(16.dp)) {
                        visible = false
                        musicPlayerViewModel.clearError()
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = ConceptCoralAccent,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = displayedMessage,
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = Color.White,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 17.sp
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭提示",
                        tint = Color.White.copy(alpha = 0.65f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}
