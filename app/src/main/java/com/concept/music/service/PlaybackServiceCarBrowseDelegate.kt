package com.concept.music.service

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Rating
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.concept.music.data.kugou.suspendRunCatching
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArraySet

/**
 * 统一安全异步 Future 桥接器：
 * - 任意异常通过 `future.setException(t)` 完整回传，根除协程失败时 Media3/Android Auto 永不完成的挂起 Future；
 * - 协程取消或服务销毁时经 `invokeOnCompletion` 同步取消 Future；外部取消 Future 时反向取消在途协程。
 */
private fun <T> CoroutineScope.launchSettableFuture(
    block: suspend CoroutineScope.() -> T
): ListenableFuture<T> {
    val future = SettableFuture.create<T>()
    val job = launch {
        try {
            val result = block()
            if (!future.isDone) {
                future.set(result)
            }
        } catch (ce: CancellationException) {
            if (!future.isDone) {
                future.cancel(false)
            }
            throw ce
        } catch (t: Throwable) {
            if (!future.isDone) {
                future.setException(t)
            }
        }
    }
    job.invokeOnCompletion {
        if (!future.isDone) {
            future.cancel(false)
        }
    }
    future.addListener(
        {
            if (future.isCancelled && job.isActive) {
                job.cancel()
            }
        },
        MoreExecutors.directExecutor()
    )
    return future
}

internal fun PlaybackService.createCarMediaLibrarySessionCallback(
    exoPlayer: ExoPlayer,
    libraryScope: CoroutineScope,
    verifiedCarControllers: CopyOnWriteArraySet<MediaSession.ControllerInfo>,
    onStartDesktopLyricTicker: () -> Unit
): MediaLibraryService.MediaLibrarySession.Callback = object : MediaLibraryService.MediaLibrarySession.Callback {
    @OptIn(UnstableApi::class)
    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo
    ): MediaSession.ConnectionResult {
        val isSelfOrSystem = isVerifiedSystemOrSelfController(controller)
        val isCarHost = isVerifiedCarHostController(controller)
        if (isCarHost && verifiedCarControllers.add(controller)) {
            CarSessionManager.onProjectionControllerConnected(applicationContext, controller.packageName)
        }
        val customButtons = PlaybackService.buildNotificationCustomLayout()
        return when {
            isSelfOrSystem -> {
                val availableSessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                    .buildUpon()
                    .add(PlaybackService.SESSION_COMMAND_TOGGLE_FAVORITE)
                    .add(PlaybackService.SESSION_COMMAND_DESKTOP_LYRIC_OR_UNLOCK)
                    .add(PlaybackService.SESSION_COMMAND_TOGGLE_DESKTOP_LYRIC)
                    .add(PlaybackService.SESSION_COMMAND_TOGGLE_DESKTOP_LYRIC_LOCK)
                    .add(SessionCommand(SessionCommand.COMMAND_CODE_SESSION_SET_RATING))
                    .build()
                // 音乐场景剥离播客快退/快进位（REWIND / FAST_FORWARD），对齐标准音乐会话位图
                // 避免部分 OEM 媒体卡片/流体云（如 ColorOS 16）因多余播控位挤压自定义收藏槽位
                val musicPlayerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
                    .buildUpon()
                    .remove(Player.COMMAND_SEEK_BACK)
                    .remove(Player.COMMAND_SEEK_FORWARD)
                    .build()
                MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(availableSessionCommands)
                    .setAvailablePlayerCommands(musicPlayerCommands)
                    .setCustomLayout(customButtons)
                    .build()
            }
            isCarHost -> {
                val carSessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                    .buildUpon()
                    .add(SessionCommand(SessionCommand.COMMAND_CODE_SESSION_SET_RATING))
                    .build()
                val carPlayerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
                    .buildUpon()
                    .remove(Player.COMMAND_SEEK_BACK)
                    .remove(Player.COMMAND_SEEK_FORWARD)
                    .build()
                MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(carSessionCommands)
                    .setAvailablePlayerCommands(carPlayerCommands)
                    .build()
            }
            else -> {
                val restrictedPlayerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
                    .buildUpon()
                    .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                    .remove(Player.COMMAND_SET_MEDIA_ITEM)
                    .build()
                MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS)
                    .setAvailablePlayerCommands(restrictedPlayerCommands)
                    .build()
            }
        }
    }

    override fun onDisconnected(
        session: MediaSession,
        controller: MediaSession.ControllerInfo
    ) {
        if (verifiedCarControllers.remove(controller)) {
            CarSessionManager.onProjectionControllerDisconnected(applicationContext, controller.packageName)
        }
        super.onDisconnected(session, controller)
    }

    override fun onPostConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo
    ) {
        super.onPostConnect(session, controller)
        if (!isVerifiedSystemOrSelfController(controller)) return
        val customButtons = PlaybackService.buildNotificationCustomLayout()
        runCatching {
            session.setCustomLayout(controller, customButtons)
        }
    }

    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: LibraryParams?
    ): ListenableFuture<LibraryResult<MediaItem>> {
        if (!isVerifiedSystemOrSelfController(browser) && !isVerifiedCarHostController(browser)) {
            return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_PERMISSION_DENIED))
        }
        return Futures.immediateFuture(
            LibraryResult.ofItem(CarMediaLibraryHelper.buildRootMediaItem(), params)
        )
    }

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        if (!isVerifiedSystemOrSelfController(browser) && !isVerifiedCarHostController(browser)) {
            return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_PERMISSION_DENIED))
        }
        return libraryScope.launchSettableFuture {
            val allItems = suspendRunCatching {
                CarMediaLibraryHelper.loadChildrenForParent(applicationContext, parentId)
            }.getOrDefault(emptyList())
            val paged = if (page >= 0 && pageSize > 0 && pageSize < Int.MAX_VALUE / 2) {
                val from = (page.toLong() * pageSize.toLong()).coerceAtMost(allItems.size.toLong()).toInt()
                val to = ((page.toLong() + 1L) * pageSize.toLong()).coerceAtMost(allItems.size.toLong()).toInt()
                if (from < to) allItems.subList(from, to) else emptyList()
            } else {
                allItems
            }
            LibraryResult.ofItemList(ImmutableList.copyOf(paged), params)
        }
    }

    @OptIn(UnstableApi::class)
    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val safeIdx = if (startIndex in mediaItems.indices) startIndex else 0
        val targetRawItem = mediaItems.getOrNull(safeIdx)
        val rawMediaId = targetRawItem?.mediaId.orEmpty()
        if (!rawMediaId.startsWith(CarMediaLibraryHelper.PREFIX_TRACK)) {
            return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
        }
        if (!isVerifiedSystemOrSelfController(controller) && !isVerifiedCarHostController(controller)) {
            return Futures.immediateFuture(
                MediaSession.MediaItemsWithStartPosition(emptyList(), C.INDEX_UNSET, C.TIME_UNSET)
            )
        }
        return libraryScope.launchSettableFuture {
            val lookup = CarMediaLibraryHelper.lookupSongAndContextQueue(rawMediaId)
            val resolvedPair = if (lookup != null) {
                CarMediaLibraryHelper.resolvePlayableItemForCarSelection(applicationContext, lookup.first)
            } else null
            if (lookup != null && resolvedPair != null) {
                val (resolvedSong, playableMediaItem) = resolvedPair
                val parentKey = CarMediaLibraryHelper.parseCarTrackMediaId(rawMediaId)?.first.orEmpty()
                val isFm = parentKey == CarMediaLibraryHelper.TAB_PERSONAL_FM
                PlaybackCoordinator.adoptCarSelectedSongInBackground(
                    context = applicationContext,
                    resolvedSong = resolvedSong,
                    queue = lookup.second,
                    isPersonalFm = isFm
                )
                MediaSession.MediaItemsWithStartPosition(
                    listOf(playableMediaItem),
                    0,
                    startPositionMs.coerceAtLeast(0L)
                )
            } else {
                MediaSession.MediaItemsWithStartPosition(emptyList(), C.INDEX_UNSET, C.TIME_UNSET)
            }
        }
    }

    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>
    ): ListenableFuture<MutableList<MediaItem>> {
        val hasCarBrowseItem = mediaItems.any { it.mediaId.startsWith(CarMediaLibraryHelper.PREFIX_TRACK) }
        if (!hasCarBrowseItem) {
            return super.onAddMediaItems(mediaSession, controller, mediaItems)
        }
        if (!isVerifiedSystemOrSelfController(controller) && !isVerifiedCarHostController(controller)) {
            return Futures.immediateFuture(mutableListOf())
        }
        val itemsSnapshot = mediaItems.toList()
        return libraryScope.launchSettableFuture {
            val out = mutableListOf<MediaItem>()
            for (rawItem in itemsSnapshot) {
                if (rawItem.mediaId.startsWith(CarMediaLibraryHelper.PREFIX_TRACK)) {
                    val lookup = CarMediaLibraryHelper.lookupSongAndContextQueue(rawItem.mediaId)
                    val resolved = lookup?.let {
                        CarMediaLibraryHelper.resolvePlayableItemForCarSelection(applicationContext, it.first)
                    }
                    if (lookup != null && resolved != null) {
                        val parentKey = CarMediaLibraryHelper.parseCarTrackMediaId(rawItem.mediaId)?.first.orEmpty()
                        PlaybackCoordinator.adoptCarSelectedSongInBackground(
                            context = applicationContext,
                            resolvedSong = resolved.first,
                            queue = lookup.second,
                            isPersonalFm = parentKey == CarMediaLibraryHelper.TAB_PERSONAL_FM
                        )
                        out.add(resolved.second)
                    }
                } else {
                    out.add(rawItem)
                }
            }
            out
        }
    }

    override fun onSearch(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: LibraryParams?
    ): ListenableFuture<LibraryResult<Void>> {
        if (!isVerifiedSystemOrSelfController(browser) && !isVerifiedCarHostController(browser)) {
            return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_PERMISSION_DENIED))
        }
        return libraryScope.launchSettableFuture {
            val items = suspendRunCatching {
                CarMediaLibraryHelper.searchVoiceTracks(applicationContext, query, params?.extras)
            }.getOrDefault(emptyList())
            runCatching {
                session.notifySearchResultChanged(browser, query, items.size, params)
            }
            LibraryResult.ofVoid(params)
        }
    }

    override fun onGetSearchResult(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        if (!isVerifiedSystemOrSelfController(browser) && !isVerifiedCarHostController(browser)) {
            return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_PERMISSION_DENIED))
        }
        return libraryScope.launchSettableFuture {
            val cached = CarMediaLibraryHelper.getCachedVoiceSearchResults(query)
            val allItems = if (cached.isNotEmpty()) {
                cached
            } else {
                suspendRunCatching {
                    CarMediaLibraryHelper.searchVoiceTracks(applicationContext, query, params?.extras)
                }.getOrDefault(emptyList())
            }
            val paged = if (page >= 0 && pageSize > 0 && pageSize < Int.MAX_VALUE / 2) {
                val from = (page.toLong() * pageSize.toLong()).coerceAtMost(allItems.size.toLong()).toInt()
                val to = ((page.toLong() + 1L) * pageSize.toLong()).coerceAtMost(allItems.size.toLong()).toInt()
                if (from < to) allItems.subList(from, to) else emptyList()
            } else {
                allItems
            }
            LibraryResult.ofItemList(ImmutableList.copyOf(paged), params)
        }
    }

    @OptIn(UnstableApi::class)
    override fun onPlaybackResumption(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        if (!isVerifiedSystemOrSelfController(controller) && !isVerifiedCarHostController(controller)) {
            return Futures.immediateFuture(
                MediaSession.MediaItemsWithStartPosition(emptyList(), C.INDEX_UNSET, C.TIME_UNSET)
            )
        }
        return libraryScope.launchSettableFuture {
            val appCtx = applicationContext
            val resumptionData = withContext(Dispatchers.IO) {
                runCatching { com.concept.music.data.vip.VipManager.initialize(appCtx) }
                val p = appCtx.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE)
                val uid = runCatching { com.concept.music.data.vip.VipManager.accounts.state.value.currentId ?: "guest" }
                    .getOrDefault("guest")
                val rawJson = PlaybackCoordinator.readPersistedQueueJson(
                    appCtx,
                    p,
                    uid.takeIf { it != "guest" }
                )
                val parsedQueue = if (!rawJson.isNullOrBlank()) {
                    runCatching {
                        val type = object : com.google.gson.reflect.TypeToken<List<com.concept.music.data.model.Song>>() {}.type
                        com.concept.music.data.kugou.KugouSigner.gson
                            .fromJson<List<com.concept.music.data.model.Song>>(rawJson, type)
                            ?.map { PlaybackCoordinator.sanitizePersistedStartupSong(it) }
                            .orEmpty()
                    }.getOrDefault(emptyList())
                } else emptyList()
                val effectiveQueue = parsedQueue.ifEmpty {
                    val singleJson = p.getString("saved_current_song_json_$uid", null)
                    if (singleJson.isNullOrBlank()) {
                        emptyList()
                    } else {
                        runCatching {
                            com.concept.music.data.kugou.KugouSigner.gson
                                .fromJson(singleJson, com.concept.music.data.model.Song::class.java)
                                ?.let { listOf(PlaybackCoordinator.sanitizePersistedStartupSong(it)) }
                                .orEmpty()
                        }.getOrDefault(emptyList())
                    }
                }
                val idx = p.getInt("saved_current_index_$uid", p.getInt("saved_current_index", 0))
                    .coerceIn(0, (effectiveQueue.size - 1).coerceAtLeast(0))
                val savedPos = p.getLong("saved_position_ms_$uid", p.getLong("saved_position_ms", 0L))
                    .coerceAtLeast(0L)
                val isPersonalFm = p.getBoolean("saved_is_personal_fm_$uid", false)
                Triple(effectiveQueue, effectiveQueue.getOrNull(idx), savedPos to isPersonalFm)
            }
            val (queue, targetSong, posAndFm) = resumptionData
            val (savedPos, isPersonalFm) = posAndFm
            val resumed = if (targetSong != null) {
                val resolved = CarMediaLibraryHelper.resolvePlayableItemForCarSelection(appCtx, targetSong)
                if (resolved != null) {
                    PlaybackCoordinator.adoptCarSelectedSongInBackground(
                        context = appCtx,
                        resolvedSong = resolved.first,
                        queue = queue,
                        isPersonalFm = isPersonalFm
                    )
                    MediaSession.MediaItemsWithStartPosition(listOf(resolved.second), 0, savedPos)
                } else null
            } else null
            resumed ?: MediaSession.MediaItemsWithStartPosition(emptyList(), C.INDEX_UNSET, C.TIME_UNSET)
        }
    }

    override fun onSetRating(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        rating: Rating
    ): ListenableFuture<SessionResult> {
        return handleExternalHeartRating(controller, rating)
    }

    override fun onSetRating(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaId: String,
        rating: Rating
    ): ListenableFuture<SessionResult> {
        return handleExternalHeartRating(controller, rating)
    }

    private fun handleExternalHeartRating(
        controller: MediaSession.ControllerInfo,
        rating: Rating
    ): ListenableFuture<SessionResult> {
        if (!isVerifiedSystemOrSelfController(controller) && !isVerifiedCarHostController(controller)) {
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_PERMISSION_DENIED))
        }
        if (rating is HeartRating) {
            val desired = if (rating.isRated) rating.isHeart else null
            PlaybackCoordinator.handleToggleFavoriteFromMediaControl(
                context = applicationContext,
                desiredFavorite = desired
            )
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
    }

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle
    ): ListenableFuture<SessionResult> {
        if (!isVerifiedSystemOrSelfController(controller)) {
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_PERMISSION_DENIED))
        }
        when (customCommand.customAction) {
            PlaybackService.ACTION_CUSTOM_TOGGLE_FAVORITE -> {
                PlaybackCoordinator.handleToggleFavoriteFromMediaControl(applicationContext)
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            PlaybackService.ACTION_CUSTOM_DESKTOP_LYRIC_OR_UNLOCK -> {
                SystemLyricBridge.handleNotificationDesktopLyricOrUnlock(applicationContext)
                refreshMediaSessionCustomLayoutInternal()
                if (SystemLyricBridge.state.value.floatingCapsuleEnabled && exoPlayer.isPlaying) {
                    onStartDesktopLyricTicker()
                }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            PlaybackService.ACTION_CUSTOM_TOGGLE_DESKTOP_LYRIC -> {
                SystemLyricBridge.handleNotificationToggleDesktopLyric(applicationContext)
                refreshMediaSessionCustomLayoutInternal()
                if (SystemLyricBridge.state.value.floatingCapsuleEnabled && exoPlayer.isPlaying) {
                    onStartDesktopLyricTicker()
                }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            PlaybackService.ACTION_CUSTOM_TOGGLE_DESKTOP_LYRIC_LOCK -> {
                SystemLyricBridge.handleNotificationToggleLock(applicationContext)
                refreshMediaSessionCustomLayoutInternal()
                if (SystemLyricBridge.state.value.floatingCapsuleEnabled && exoPlayer.isPlaying) {
                    onStartDesktopLyricTicker()
                }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
        }
        return super.onCustomCommand(session, controller, customCommand, args)
    }

    override fun onMediaButtonEvent(
        session: MediaSession,
        controllerInfo: MediaSession.ControllerInfo,
        intent: Intent
    ): Boolean {
        if (!isVerifiedSystemOrSelfController(controllerInfo) && !isVerifiedCarHostController(controllerInfo)) {
            return false
        }
        val keyEvent = PlaybackService.extractMediaKeyEvent(intent)
        if (keyEvent != null) {
            if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.AUDIO_HARDWARE)) {
                // 关闭外设音频与耳机线控权限后，显式消费拦截事件，不再回落交由 Media3 默认响应
                return true
            }
            if (PlaybackService.handleHeadsetKeyEvent(applicationContext, keyEvent)) {
                return true
            }
        }
        return super.onMediaButtonEvent(session, controllerInfo, intent)
    }
}

internal fun PlaybackService.isVerifiedCarHostController(controller: MediaSession.ControllerInfo): Boolean {
    return CarSessionManager.isPhoneCarFeatureSupported() &&
        CarMediaLibraryHelper.isVerifiedCarProjectionController(
            packageManager = packageManager,
            packageName = controller.packageName,
            uid = controller.uid
        )
}

@OptIn(UnstableApi::class)
internal fun PlaybackService.isVerifiedSystemOrSelfController(controller: MediaSession.ControllerInfo): Boolean {
    val uid = controller.uid
    if (uid == android.os.Process.myUid() ||
        uid == android.os.Process.SYSTEM_UID ||
        uid == android.os.Process.BLUETOOTH_UID ||
        uid == android.os.Process.PHONE_UID
    ) {
        return true
    }
    if (controller.isTrusted) {
        return true
    }
    if (uid <= 0) return false
    val pkg = controller.packageName
    if (pkg.isBlank()) return false
    if (pkg == packageName && uid == applicationInfo.uid) return true
    // 严格要求内核级 Binder UID > 0 且与 PackageManager 登记的系统预装应用 UID 完全一致，杜绝 uid <= 0 伪造包名越权
    return runCatching {
        val uidPackages = packageManager.getPackagesForUid(uid)
        if (uidPackages == null || pkg !in uidPackages) return@runCatching false
        val appInfo = packageManager.getApplicationInfo(pkg, 0)
        val isSystemFlagged = (appInfo.flags and (
            android.content.pm.ApplicationInfo.FLAG_SYSTEM or
                android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            )) != 0
        isSystemFlagged && appInfo.uid == uid
    }.getOrDefault(false)
}
