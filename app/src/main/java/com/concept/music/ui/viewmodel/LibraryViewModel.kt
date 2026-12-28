package com.concept.music.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.concept.music.data.kugou.*
import com.concept.music.data.model.CloudDiskSummary
import com.concept.music.data.model.CloudSongItem
import com.concept.music.data.model.CloudUploadTaskItem
import com.concept.music.data.model.FollowedArtist
import com.concept.music.data.model.ListenRankItem
import com.concept.music.data.model.LoginDeviceItem
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.PurchasedAlbumItem
import com.concept.music.data.model.PurchasedSongItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.UserGradeInfo
import com.concept.music.data.repository.LocalPlaylistRepository
import com.concept.music.data.repository.PlaylistSyncStamp
import com.concept.music.data.repository.deduplicateAndMergeSongs
import com.concept.music.data.repository.isSameMusicTrack
import com.concept.music.data.vip.ListeningGradeManager
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop

import com.concept.music.data.repository.SongIdentityIndex

object LoginTabs {
    const val PHONE = 0
    const val KUGOU_QR = 1
    const val QQ_QR = 2
}

data class LoginUiState(
    val tab: Int = LoginTabs.PHONE,
    val mobile: String = "",
    val code: String = "",
    val busy: Boolean = false,
    val resendSeconds: Int = 0,
    val qr: KugouQrCode? = null,
    val qrStatus: String = "生成二维码后使用酷狗音乐 App 扫码",
    val qqQrImageUrl: String? = null,
    val qqQrStatus: String = "生成二维码后使用手机 QQ 扫码登录",
    val candidates: List<LoginCandidate> = emptyList(),
    val message: String? = null,
    val completed: Boolean = false
)

class LibraryViewModel(
    internal val accounts: AccountRepository = VipManager.accounts,
    internal val auth: AuthRepository = VipManager.auth,
    internal val vip: VipRepository = VipManager.vip,
    internal val verification: VerificationCoordinator = VipManager.verification
) : ViewModel() {
    val accountState = accounts.state
    val vipState = vip.state
    val pendingVerification = verification.pending
    internal val loginMutable = MutableStateFlow(LoginUiState())
    val login = loginMutable.asStateFlow()
    internal val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists = _playlists.asStateFlow()
    val customCoverOverrides = VipManager.playlistCoverOverrides.overrides
    internal val _likedSongs = MutableStateFlow<List<Song>>(emptyList())
    val likedSongs = _likedSongs.asStateFlow()
    internal val _librarySongs = MutableStateFlow<List<Song>>(emptyList())
    val librarySongs = _librarySongs.asStateFlow()
    internal val _libraryLoading = MutableStateFlow(false)
    val libraryLoading = _libraryLoading.asStateFlow()
    internal val _libraryError = MutableStateFlow<String?>(null)
    val libraryError = _libraryError.asStateFlow()
    internal val _librarySection = MutableStateFlow("我喜欢")
    val librarySection = _librarySection.asStateFlow()

    // 持久化「我的页」资产分组 Tab 状态与列表/网格视图状态（修复浏览已购专辑或收藏歌单返回后被重置回「自建」的问题）
    internal val _selectedAssetTab = MutableStateFlow(0) // 0: 自建, 1: 收藏, 2: 关注, 3: 已购
    val selectedAssetTab = _selectedAssetTab.asStateFlow()

    internal val _isGridView = MutableStateFlow(false)
    val isGridView = _isGridView.asStateFlow()

    fun setSelectedAssetTab(tab: Int) {
        val coerced = tab.coerceIn(0, 3)
        _selectedAssetTab.value = coerced
        if (coerced == 2 && _followedArtists.value.isEmpty() && !_followedArtistsLoading.value) {
            refreshFollowedArtists()
        } else if (coerced == 3 && _purchasedAlbums.value.isEmpty() && _purchasedSongs.value.isEmpty() && !_purchasedAssetsLoading.value) {
            refreshPurchasedAssets()
        }
    }

    fun toggleGridView() {
        _isGridView.value = !_isGridView.value
    }

    // 听歌统计、已购、关注歌手与收藏专辑
    internal val _userGrade = MutableStateFlow(UserGradeInfo())
    val userGrade = _userGrade.asStateFlow()

    internal val _purchasedSongs = MutableStateFlow<List<PurchasedSongItem>>(emptyList())
    val purchasedSongs = _purchasedSongs.asStateFlow()

    internal val _purchasedAlbums = MutableStateFlow<List<PurchasedAlbumItem>>(emptyList())
    val purchasedAlbums = _purchasedAlbums.asStateFlow()

    internal val _purchasedAssetsLoading = MutableStateFlow(false)
    val purchasedAssetsLoading = _purchasedAssetsLoading.asStateFlow()

    internal val _followedArtists = MutableStateFlow<List<FollowedArtist>>(emptyList())
    val followedArtists = _followedArtists.asStateFlow()

    internal val _followedArtistsLoading = MutableStateFlow(false)
    val followedArtistsLoading = _followedArtistsLoading.asStateFlow()

    // 个人音乐云盘（本地秒开 + 无上限流式全量同步 + 后台静默补封面）
    internal val _cloudDiskSummary = MutableStateFlow(CloudDiskSummary())
    val cloudDiskSummary = _cloudDiskSummary.asStateFlow()

    internal val _cloudDiskLoading = MutableStateFlow(false)
    val cloudDiskLoading = _cloudDiskLoading.asStateFlow()

    internal val _cloudDiskLoadingMore = MutableStateFlow(false)
    val cloudDiskLoadingMore = _cloudDiskLoadingMore.asStateFlow()

    internal val _cloudDiskDeleting = MutableStateFlow(false)
    val cloudDiskDeleting = _cloudDiskDeleting.asStateFlow()

    internal val _cloudDiskError = MutableStateFlow<String?>(null)
    val cloudDiskError = _cloudDiskError.asStateFlow()

    internal val _cloudUploadTasks = MutableStateFlow<List<CloudUploadTaskItem>>(emptyList())
    val cloudUploadTasks = _cloudUploadTasks.asStateFlow()

    // 本地音乐曲库（多目录 SAF 增量扫描 + Hi-Res/无损识别 + 独立歌词匹配 + 默认显示页偏好）
    val localFolders = VipManager.localMusic.folders
    val localLyricFolders = VipManager.localMusic.lyricFolders
    val localTracks = VipManager.localMusic.tracks
    val localSummary = VipManager.localMusic.summary
    val localScanProgress = VipManager.localMusic.scanProgress
    val localCloudDefaultTab = VipManager.localMusic.defaultTab
    val localOnlineLyricFallback = VipManager.localMusic.onlineLyricFallbackEnabled

    // 微风本机听歌排行（近一周 0 / 近一月 2 / 总排行 1，纯微风使用记录 + 歌手榜与累计时长）
    internal val _listenRankWeek = MutableStateFlow<List<ListenRankItem>>(emptyList())
    val listenRankWeek = _listenRankWeek.asStateFlow()

    internal val _listenRankMonth = MutableStateFlow<List<ListenRankItem>>(emptyList())
    val listenRankMonth = _listenRankMonth.asStateFlow()

    internal val _listenRankAll = MutableStateFlow<List<ListenRankItem>>(emptyList())
    val listenRankAll = _listenRankAll.asStateFlow()

    internal val _listenRankWeekPlayedMs = MutableStateFlow(0L)
    val listenRankWeekPlayedMs = _listenRankWeekPlayedMs.asStateFlow()

    internal val _listenRankMonthPlayedMs = MutableStateFlow(0L)
    val listenRankMonthPlayedMs = _listenRankMonthPlayedMs.asStateFlow()

    internal val _listenRankAllPlayedMs = MutableStateFlow(0L)
    val listenRankAllPlayedMs = _listenRankAllPlayedMs.asStateFlow()

    internal val _rankArtistMetaCache = MutableStateFlow<Map<String, Pair<String, String>>>(emptyMap())
    val rankArtistMetaCache = _rankArtistMetaCache.asStateFlow()

    // 异步暴露最近播放历史与累计播放次数（后台 IO 加载，供 LibraryScreen 彻底消除组合期主线程同步磁盘读）
    internal val _recentHistorySongs = MutableStateFlow<List<Song>>(emptyList())
    val recentHistorySongs: StateFlow<List<Song>> = _recentHistorySongs.asStateFlow()

    internal val _totalListenPlayCount = MutableStateFlow(0)
    val totalListenPlayCount: StateFlow<Int> = _totalListenPlayCount.asStateFlow()

    fun refreshLocalStatsAndHistory() {
        val uid = accountState.value.currentId
        viewModelScope.launch(Dispatchers.IO) {
            refreshLocalStatsAndHistoryInternal(uid)
        }
    }

    internal fun refreshLocalStatsAndHistoryInternal(uid: String?) {
        val historyList = runCatching { VipManager.history.get(uid) }.getOrDefault(emptyList())
        val totalCount = runCatching { VipManager.listenStats.getTotalPlayCount(uid) }.getOrDefault(0)
        if (accountState.value.currentId != uid) return
        _recentHistorySongs.value = historyList
        _totalListenPlayCount.value = totalCount
    }

    // 登录设备管理 (Tier 2 #11)
    internal val _loginDevices = MutableStateFlow<List<LoginDeviceItem>>(emptyList())
    val loginDevices = _loginDevices.asStateFlow()

    internal val _loginDevicesLoading = MutableStateFlow(false)
    val loginDevicesLoading = _loginDevicesLoading.asStateFlow()

    internal val _loginDevicesError = MutableStateFlow<String?>(null)
    val loginDevicesError = _loginDevicesError.asStateFlow()

    internal var accountJob: Job? = null
    internal var musicLibraryJob: Job? = null
    internal var librarySilentPreloadJob: Job? = null
    internal var rankArtistEnrichJob: Job? = null
    internal var followedArtistsJob: Job? = null
    internal var purchasedAssetsJob: Job? = null
    @Volatile
    internal var purchasedAssetsSyncedUserId: String? = null
    internal var cloudDiskJob: Job? = null
    internal var cloudDiskPreloadJob: Job? = null
    internal var cloudDiskCoverFillJob: Job? = null
    internal val cloudUploadRunnerLock = Any()
    @Volatile
    internal var cloudUploadRunnerJob: Job? = null
    @Volatile
    internal var cloudUploadActiveTaskId: String? = null
    @Volatile
    internal var cloudUploadCurrentTaskJob: Job? = null
    internal val cloudDiskDeletingFlag = java.util.concurrent.atomic.AtomicBoolean(false)
    internal val accountGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    internal val favoriteToggleInFlightKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    internal var loginDevicesJob: Job? = null
    internal var claimJob: Job? = null
    internal var loginJob: Job? = null
    internal var countdownJob: Job? = null
    internal var qrJob: Job? = null
    internal var activeQqQrSession: QqQrSession? = null
    internal var loginVisible = false
    internal var foreground = false
    internal val foregroundFlow = MutableStateFlow(false)
    internal var loginVersion = 0L
    internal val autoAttempts = mutableMapOf<String, Long>()

    val isGradeSyncing = ListeningGradeManager.isSyncing
    internal var loadedLibraryUserId: String? = "__UNINITIALIZED__"
    internal var loadedLibraryAuth: AuthState? = null
    @Volatile
    internal var latestCloudPlaylists: List<Playlist> = emptyList()
    private val libraryHydrationWakeSignal = CompletableDeferred<Unit>()

    /**
     * 立即唤醒离屏「我的页」本地缓存与听歌统计水合（在用户切入「我的」Tab 或展开播放页时 0ms 触发）。
     */
    fun ensureLibraryHydrated() {
        if (!libraryHydrationWakeSignal.isCompleted) {
            libraryHydrationWakeSignal.complete(Unit)
        }
    }

    internal fun isSameAccountContext(expectedUid: String?, expectedGeneration: Long): Boolean =
        accountGeneration.get() == expectedGeneration && accountState.value.currentId == expectedUid

    internal fun mergePlaylistsWithLocalStore(userId: String?, cloudPlaylists: List<Playlist>): List<Playlist> {
        return VipManager.localPlaylists.mergeWithCloudPlaylists(
            userId = userId,
            cloudPlaylists = cloudPlaylists.filterNot { it.isPureLocalPlaylist },
            localMusicRepo = VipManager.localMusic
        )
    }

    internal fun publishCloudPlaylists(
        userId: String?,
        cloudPlaylists: List<Playlist>,
        persistToCache: Boolean = true
    ) {
        val cleanCloud = cloudPlaylists.filterNot { it.isPureLocalPlaylist }
        latestCloudPlaylists = cleanCloud
        _playlists.value = mergePlaylistsWithLocalStore(userId, cleanCloud)
        if (persistToCache && userId != null) {
            val persistableCloud = cleanCloud.filter { it.isCreatedByMe || it.isFavorite }
            VipManager.discoverCache.saveUserPlaylists(userId, persistableCloud)
        }
    }

    fun peekCachedPlaylistMeta(playlistId: String): Playlist? =
        VipManager.music.peekCollectedPlaylistMetaById(playlistId)

    internal fun refreshMergedPlaylistsFromLocalStore(userId: String? = accountState.value.currentId) {
        _playlists.value = mergePlaylistsWithLocalStore(userId, latestCloudPlaylists)
    }

    init {
        // 使用 drop(1) 跳过 StateFlow 初始回放值，彻底消除冷启动与下方 hydrate/accountState 叠加触发的三重重复水合
        viewModelScope.launch(Dispatchers.IO) {
            VipManager.listenStats.statsVersion.drop(1).collect {
                val uid = accountState.value.currentId
                refreshLocalListenRanksInternal(uid, enrichAvatars = false)
                val totalCount = runCatching { VipManager.listenStats.getTotalPlayCount(uid) }.getOrDefault(0)
                if (accountState.value.currentId == uid) {
                    _totalListenPlayCount.value = totalCount
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val historyVersionFlow = runCatching { VipManager.history.historyVersion }.getOrNull() ?: return@launch
            historyVersionFlow.drop(1).collect {
                val uid = accountState.value.currentId
                val historyList = runCatching { VipManager.history.get(uid) }.getOrDefault(emptyList())
                if (accountState.value.currentId == uid) {
                    _recentHistorySongs.value = historyList
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            VipManager.localPlaylists.version.drop(1).collect {
                refreshMergedPlaylistsFromLocalStore(accountState.value.currentId)
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            // 手机竖屏冷启动默认落在「发现页」，将离屏「我的页」的歌单/喜欢/关注/已购/云盘/听歌统计/历史全套磁盘水合
            // 错峰至 750ms 后（或用户切入我的页/播放页时通过 ensureLibraryHydrated() 即刻零延迟唤醒），彻底清空冷启动前 750ms 磁盘与 GC 竞争
            val shouldDeferOffscreenHydration = VipManager.appContext != null &&
                !com.concept.music.BuildConfig.IS_TABLET_FLAVOR &&
                !com.concept.music.BuildConfig.IS_CAR_FLAVOR
            if (shouldDeferOffscreenHydration) {
                withTimeoutOrNull(1_400L) { libraryHydrationWakeSignal.await() }
            }
            val initUid = accountState.value.currentId
            hydrateLibraryFromLocalCache(initUid)
            refreshLocalListenRanksInternal(initUid, enrichAvatars = false)
            refreshLocalStatsAndHistoryInternal(initUid)
            var hydratedUidOnBoot = initUid
            accountState.collect { state ->
                if (state.auth != AuthState.RESTORING) {
                    if (state.currentId != loadedLibraryUserId || state.auth != loadedLibraryAuth) {
                        val isActualAccountSwitch = loadedLibraryUserId != "__UNINITIALIZED__" && state.currentId != loadedLibraryUserId
                        val needsDiskHydrate = state.currentId != hydratedUidOnBoot
                        loadedLibraryUserId = state.currentId
                        loadedLibraryAuth = state.auth
                        hydratedUidOnBoot = state.currentId
                        if (isActualAccountSwitch || needsDiskHydrate) {
                            accountGeneration.incrementAndGet()
                            musicLibraryJob?.cancel()
                            librarySilentPreloadJob?.cancel()
                            purchasedAssetsJob?.cancel()
                            latestCloudPlaylists = emptyList()
                            favoriteToggleInFlightKeys.clear()
                            cloudDiskJob?.cancel()
                            cloudDiskPreloadJob?.cancel()
                            cloudDiskCoverFillJob?.cancel()
                            synchronized(cloudUploadRunnerLock) {
                                cloudUploadCurrentTaskJob?.cancel()
                                cloudUploadRunnerJob?.cancel()
                                cloudUploadCurrentTaskJob = null
                                cloudUploadRunnerJob = null
                                cloudUploadActiveTaskId = null
                            }
                            cloudDiskDeletingFlag.set(false)
                            _cloudUploadTasks.value = emptyList()
                            loginDevicesJob?.cancel()
                            rankArtistEnrichJob?.cancel()
                            followedArtistsJob?.cancel()
                            LocalBlacklistFilter.clear()
                            _likedSongs.value = emptyList()
                            _librarySongs.value = emptyList()
                            _followedArtists.value = emptyList()
                            _followedArtistsLoading.value = false
                            _purchasedSongs.value = emptyList()
                            _purchasedAlbums.value = emptyList()
                            _purchasedAssetsLoading.value = false
                            purchasedAssetsSyncedUserId = null
                            _userGrade.value = UserGradeInfo()
                            _libraryLoading.value = false
                            _libraryError.value = null
                            _cloudDiskSummary.value = CloudDiskSummary()
                            _cloudDiskLoading.value = false
                            _cloudDiskLoadingMore.value = false
                            _cloudDiskDeleting.value = false
                            _cloudDiskError.value = null
                            _listenRankWeek.value = emptyList()
                            _listenRankMonth.value = emptyList()
                            _listenRankAll.value = emptyList()
                            _listenRankWeekPlayedMs.value = 0L
                            _listenRankMonthPlayedMs.value = 0L
                            _listenRankAllPlayedMs.value = 0L
                            _recentHistorySongs.value = emptyList()
                            _totalListenPlayCount.value = 0
                            _loginDevices.value = emptyList()
                            _loginDevicesLoading.value = false
                            _loginDevicesError.value = null
                        }
                        val targetUid = state.currentId
                        val targetGen = accountGeneration.get()
                        if (needsDiskHydrate) {
                            hydrateLibraryFromLocalCache(targetUid)
                            refreshLocalListenRanksInternal(targetUid, enrichAvatars = false)
                            refreshLocalStatsAndHistoryInternal(targetUid)
                        }
                        val hasCached = _playlists.value.isNotEmpty() || _likedSongs.value.isNotEmpty()
                        // 无论是否有本地缓存，冷启动阶段均错峰让出前段网络与 CPU 给发现页首屏与自动续播；
                        // 若用户已主动切入我的页且本地缓存为空，则缩短至 100ms 疾速起拉。
                        val libraryRefreshDelayMs = when {
                            hasCached -> 1_150L
                            libraryHydrationWakeSignal.isCompleted -> 100L
                            else -> 600L
                        }
                        delay(libraryRefreshDelayMs)
                        if (!isActive || !viewModelScope.isActive || !isSameAccountContext(targetUid, targetGen)) return@collect
                        loadMusicLibrary()
                        if (!isActive || !viewModelScope.isActive || !isSameAccountContext(targetUid, targetGen)) return@collect
                        if (state.auth == AuthState.READY) {
                            // 静默同步已购数字专辑与单曲，保证无论默认处于「我喜欢」还是其他分区，「我的」页已购计数均实时准确
                            if (libraryHydrationWakeSignal.isCompleted) {
                                refreshPurchasedAssets(force = false)
                            } else {
                                delay(350L)
                                if (isActive && viewModelScope.isActive && isSameAccountContext(targetUid, targetGen)) {
                                    refreshPurchasedAssets(force = false)
                                }
                            }
                            delay(2_200L)
                            if (isActive && viewModelScope.isActive && isSameAccountContext(targetUid, targetGen)) {
                                preloadCloudDiskSummarySilently()
                            }
                        }
                        val curAcc = state.current
                        val bgGuardianAllowed = AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)
                        if (foreground && state.auth == AuthState.READY && bgGuardianAllowed &&
                            curAcc != null && curAcc.autoClaim && curAcc.completedDay != today() &&
                            accountJob?.isActive != true && claimJob?.isActive != true
                        ) {
                            refreshAccount()
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            ListeningGradeManager.gradeInfo.collect { info ->
                _userGrade.value = info
            }
        }
    }

    internal fun hydrateLibraryFromLocalCache(userId: String?) {
        val cache = VipManager.discoverCache
        val cachedPlaylists = cache.getUserPlaylists(userId).filterNot { it.isPureLocalPlaylist }
        if (latestCloudPlaylists.isEmpty() && cachedPlaylists.isNotEmpty()) {
            latestCloudPlaylists = cachedPlaylists
        }
        _playlists.value = mergePlaylistsWithLocalStore(userId, latestCloudPlaylists)
        val cachedLiked = cache.getLikedSongs(userId)
        if (_likedSongs.value.isEmpty() && cachedLiked.isNotEmpty()) {
            _likedSongs.value = cachedLiked
        }
        val cachedFollowed = cache.getFollowedArtists(userId)
        if (_followedArtists.value.isEmpty() && cachedFollowed.isNotEmpty()) {
            _followedArtists.value = cachedFollowed
        }
        val cachedPurchasedAlbums = cache.getPurchasedAlbums(userId)
        if (_purchasedAlbums.value.isEmpty() && cachedPurchasedAlbums.isNotEmpty()) {
            _purchasedAlbums.value = cachedPurchasedAlbums
        }
        val cachedPurchasedSongs = cache.getPurchasedSongs(userId)
        if (_purchasedSongs.value.isEmpty() && cachedPurchasedSongs.isNotEmpty()) {
            _purchasedSongs.value = cachedPurchasedSongs
        }
        val cachedCloud = cache.getCloudDiskSummary(userId)
        if (_cloudDiskSummary.value.songs.isEmpty() && cachedCloud != null && cachedCloud.songs.isNotEmpty()) {
            _cloudDiskSummary.value = cachedCloud
        }
    }

    fun isSameSong(a: Song, b: Song): Boolean = isSameMusicTrack(a, b)

    @Volatile
    private var cachedLikedIndexSnapshot: Pair<List<Song>, SongIdentityIndex>? = null

    private fun obtainLikedSongIndex(likedList: List<Song>): SongIdentityIndex {
        val snap = cachedLikedIndexSnapshot
        if (snap != null && snap.first === likedList) {
            return snap.second
        }
        val built = SongIdentityIndex.fromSongs(likedList)
        cachedLikedIndexSnapshot = likedList to built
        return built
    }

    fun isSongLiked(song: Song?, likedList: List<Song> = _likedSongs.value): Boolean {
        if (song == null || likedList.isEmpty()) return false
        return obtainLikedSongIndex(likedList).contains(song)
    }

    /**
     * 严格边界：打开歌单详情页时仅加载该歌单的曲目列表，不重复全量拉取听歌等级、已购资产、关注歌手或全部歌单
     */
    fun openLibrarySection(section: String) {
        _librarySection.value = section
        loadSectionSongsOnly(section = section, forceRefresh = false)
    }

    /**
     * 严格边界：仅刷新当前歌单详情页内的歌曲列表
     */
    fun refreshCurrentPlaylistOnly(playlistId: String) {
        val section = when (playlistId) {
            "like" -> "我喜欢"
            "history" -> "最近"
            else -> "歌单:$playlistId"
        }
        _librarySection.value = section
        loadSectionSongsOnly(section = section, forceRefresh = true)
    }

    /**
     * 严格边界：仅刷新「自建/收藏歌单」列表，不触发关注歌手、已购资产或听歌等级同步；
     * 「我喜欢」曲目按云端版本号/曲目数比对按需增量同步，版本未变时 0 流量跳过全量重拉。
     */
    fun refreshPlaylistsOnly(forceRefresh: Boolean = false) {
        val userId = accountState.value.currentId
        val gen = accountGeneration.get()
        if (userId == null || accountState.value.auth != AuthState.READY) {
            refreshMergedPlaylistsFromLocalStore(userId)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _libraryLoading.value = true
            _libraryError.value = null
            try {
                val lists = VipManager.music.userPlaylists()
                if (isSameAccountContext(userId, gen)) {
                    publishCloudPlaylists(userId, lists, persistToCache = true)
                    val likedPl = lists.firstOrNull { it.isLiked }
                    if (likedPl != null) {
                        val cachedLiked = _likedSongs.value.ifEmpty { VipManager.discoverCache.getLikedSongs(userId) }
                        val likedStamp = VipManager.discoverCache.getLikedSyncStamp(userId)
                        val skipLikedSync = shouldSkipPlaylistFullSync(
                            playlist = likedPl,
                            cachedSongs = cachedLiked,
                            stamp = likedStamp,
                            forceRefresh = forceRefresh
                        )
                        if (!skipLikedSync) {
                            val likedResult = suspendRunCatching {
                                VipManager.music.playlistSongsDetailed(
                                    playlist = likedPl,
                                    existingTracksHint = cachedLiked
                                )
                            }.getOrNull()
                            if (likedResult != null && isSameAccountContext(userId, gen)) {
                                _likedSongs.value = likedResult.songs
                                if (_librarySection.value == "我喜欢") {
                                    _librarySongs.value = likedResult.songs
                                }
                                if (likedResult.songs.isNotEmpty() || likedResult.isComplete) {
                                    VipManager.discoverCache.saveLikedSongs(userId, likedResult.songs, allowEmpty = likedResult.isComplete)
                                    VipManager.discoverCache.saveLikedSyncStamp(
                                        userId,
                                        buildPlaylistSyncStamp(likedPl, likedResult)
                                    )
                                }
                            }
                        } else if (_likedSongs.value.isEmpty() && cachedLiked.isNotEmpty()) {
                            _likedSongs.value = cachedLiked
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isSameAccountContext(userId, gen) && _playlists.value.isEmpty()) {
                    _libraryError.value = e.message ?: "歌单列表刷新失败"
                }
            } finally {
                if (isSameAccountContext(userId, gen)) {
                    _libraryLoading.value = false
                }
            }
        }
    }

    internal fun loadSectionSongsOnly(section: String, forceRefresh: Boolean) {
        val userId = accountState.value.currentId
        val gen = accountGeneration.get()
        if (section == "最近") {
            _libraryLoading.value = true
            _libraryError.value = null
            musicLibraryJob?.cancel()
            musicLibraryJob = viewModelScope.launch(Dispatchers.IO) {
                val selfJob = coroutineContext[Job]
                try {
                    val localHistory = VipManager.history.get(userId)
                    if (!isSameAccountContext(userId, gen)) return@launch
                    if (localHistory.isNotEmpty() && _librarySection.value == "最近") {
                        _librarySongs.value = localHistory
                        _libraryLoading.value = false
                    }
                    val cloudLatest = if (userId != null && accountState.value.auth == AuthState.READY) {
                        suspendRunCatching { VipManager.music.latestListenSongs(pageSize = 200) }.getOrDefault(emptyList())
                    } else emptyList()
                    if (!isSameAccountContext(userId, gen)) return@launch
                    val mergedHistory = if (cloudLatest.isNotEmpty()) {
                        deduplicateAndMergeSongs(localHistory + cloudLatest).also {
                            if (isSameAccountContext(userId, gen)) {
                                VipManager.history.saveAll(userId, it)
                            }
                        }
                    } else {
                        deduplicateAndMergeSongs(localHistory)
                    }
                    if (isSameAccountContext(userId, gen)) {
                        if (_librarySection.value == "最近") {
                            _librarySongs.value = mergedHistory
                        }
                        _recentHistorySongs.value = mergedHistory
                    }
                } catch (e: CancellationException) {
                    throw e
                } finally {
                    if (isSameAccountContext(userId, gen) && musicLibraryJob === selfJob) {
                        _libraryLoading.value = false
                    }
                }
            }
            return
        }

        if (section == "我喜欢") {
            val cachedLiked = _likedSongs.value.ifEmpty { VipManager.discoverCache.getLikedSongs(userId) }
            if (cachedLiked.isNotEmpty()) {
                _likedSongs.value = cachedLiked
                _librarySongs.value = cachedLiked
                if (!forceRefresh) return
            }
            musicLibraryJob?.cancel()
            musicLibraryJob = viewModelScope.launch(Dispatchers.IO) {
                val selfJob = coroutineContext[Job]
                if (_librarySongs.value.isEmpty() || forceRefresh) {
                    _libraryLoading.value = true
                }
                _libraryError.value = null
                try {
                    val lists = latestCloudPlaylists.ifEmpty {
                        if (userId != null && accountState.value.auth == AuthState.READY) {
                            suspendRunCatching { VipManager.music.userPlaylists() }.getOrDefault(emptyList()).also {
                                if (isSameAccountContext(userId, gen)) {
                                    publishCloudPlaylists(userId, it, persistToCache = true)
                                }
                            }
                        } else emptyList()
                    }
                    if (!isSameAccountContext(userId, gen)) return@launch
                    val likedPl = lists.firstOrNull { it.isLiked }
                    val likedResult = if (likedPl != null) {
                        suspendRunCatching {
                            VipManager.music.playlistSongsDetailed(
                                playlist = likedPl,
                                onProgress = { partial ->
                                    if (partial.isNotEmpty() && isSameAccountContext(userId, gen) && _librarySection.value == "我喜欢") {
                                        _librarySongs.value = partial
                                        _libraryLoading.value = false
                                    }
                                },
                                existingTracksHint = cachedLiked
                            )
                        }.getOrNull()
                    } else null
                    val likedTracks = likedResult?.songs
                        ?: if (isSameAccountContext(userId, gen)) _likedSongs.value else emptyList()
                    if (isSameAccountContext(userId, gen)) {
                        _likedSongs.value = likedTracks
                        if (_librarySection.value == "我喜欢") {
                            _librarySongs.value = likedTracks
                        }
                        if (likedResult != null && (likedTracks.isNotEmpty() || likedResult.isComplete)) {
                            VipManager.discoverCache.saveLikedSongs(userId, likedTracks, allowEmpty = likedResult.isComplete)
                            VipManager.discoverCache.saveLikedSyncStamp(
                                userId,
                                buildPlaylistSyncStamp(likedPl, likedResult)
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } finally {
                    if (isSameAccountContext(userId, gen) && musicLibraryJob === selfJob) {
                        _libraryLoading.value = false
                    }
                }
            }
            return
        }

        if (section.startsWith("歌单:")) {
            val targetPlaylistId = section.removePrefix("歌单:")
            if (LocalPlaylistRepository.isPureLocalPlaylistId(targetPlaylistId)) {
                musicLibraryJob?.cancel()
                _libraryError.value = null
                _libraryLoading.value = false
                refreshMergedPlaylistsFromLocalStore(userId)
                _librarySongs.value = VipManager.localPlaylists.getLocalPlaylistTracks(
                    playlistId = targetPlaylistId,
                    localMusicRepo = VipManager.localMusic
                )
                return
            }

            val knownTarget = _playlists.value.firstOrNull {
                (it.isCreatedByMe || it.isFavorite) && it.matchesIdentifier(targetPlaylistId)
            }
            val allowExternalCacheRead = targetPlaylistId.startsWith("collection_", ignoreCase = true)
            val cachedCloudTracks = when {
                knownTarget != null -> {
                    VipManager.discoverCache.getPlaylistSongs(targetPlaylistId).ifEmpty {
                        knownTarget.globalCollectionId.takeIf { it.isNotBlank() && it != targetPlaylistId }
                            ?.let { VipManager.discoverCache.getPlaylistSongs(it) }
                            .orEmpty()
                    }
                }
                allowExternalCacheRead -> VipManager.discoverCache.getPlaylistSongs(targetPlaylistId)
                else -> emptyList()
            }
            val targetSyncStamp = when {
                knownTarget != null -> {
                    VipManager.discoverCache.getPlaylistSyncStamp(targetPlaylistId)
                        ?: knownTarget.globalCollectionId.takeIf { it.isNotBlank() && it != targetPlaylistId }
                            ?.let { VipManager.discoverCache.getPlaylistSyncStamp(it) }
                }
                allowExternalCacheRead -> VipManager.discoverCache.getPlaylistSyncStamp(targetPlaylistId)
                else -> null
            }
            val initialMergedCached = if (knownTarget != null) {
                VipManager.localPlaylists.mergeCloudAndAttachedLocalTracks(
                    userId = userId,
                    playlist = knownTarget,
                    cloudTracks = cachedCloudTracks,
                    localMusicRepo = VipManager.localMusic
                )
            } else {
                cachedCloudTracks
            }
            // 本地已完整缓存且云端版本/曲目数未变化（或仍在有效保鲜窗口内）且非手动强刷时，0 网络请求直接秒开
            if (!forceRefresh && shouldSkipPlaylistFullSync(
                    playlist = knownTarget,
                    cachedSongs = cachedCloudTracks,
                    stamp = targetSyncStamp,
                    forceRefresh = false
                )
            ) {
                musicLibraryJob?.cancel()
                _libraryError.value = null
                _libraryLoading.value = false
                _librarySongs.value = initialMergedCached
                return
            }
            // 进入新歌单时立即重置曲目列表为当前歌单缓存（无缓存则置空，彻底杜绝空歌单残留展示上一个歌单的 50 首歌）
            _librarySongs.value = if (!forceRefresh) initialMergedCached else emptyList()
            musicLibraryJob?.cancel()
            musicLibraryJob = viewModelScope.launch(Dispatchers.IO) {
                val selfJob = coroutineContext[Job]
                if (initialMergedCached.isEmpty() || forceRefresh) {
                    _libraryLoading.value = true
                }
                _libraryError.value = null
                try {
                    val cloudLists = latestCloudPlaylists.ifEmpty {
                        if (userId != null && accountState.value.auth == AuthState.READY) {
                            suspendRunCatching { VipManager.music.userPlaylists() }.getOrDefault(emptyList()).also {
                                if (isSameAccountContext(userId, gen)) {
                                    publishCloudPlaylists(userId, it, persistToCache = true)
                                }
                            }
                        } else emptyList()
                    }
                    if (!isSameAccountContext(userId, gen)) return@launch
                    val selected = cloudLists.firstOrNull {
                        (it.isCreatedByMe || it.isFavorite) && it.matchesIdentifier(targetPlaylistId)
                    }
                    val effectiveInfoQueryId = selected?.listCreateGid?.takeIf { it.startsWith("collection_", ignoreCase = true) }
                        ?: selected?.specialId?.takeIf { it.isNotBlank() && it != "0" }
                        ?: targetPlaylistId
                    val needExtInfo = forceRefresh ||
                        selected == null ||
                        selected.coverUrl.isBlank() ||
                        selected.description.isBlank() ||
                        (!selected.isCreatedByMe && selected.creatorName.isBlank())
                    val extInfoDef = if (needExtInfo) {
                        async { suspendRunCatching { VipManager.music.playlistInfo(effectiveInfoQueryId) }.getOrNull() }
                    } else null
                    val progressCallback: (List<Song>) -> Unit = { partial ->
                        if (partial.isNotEmpty() && isSameAccountContext(userId, gen) && _librarySection.value == section) {
                            val mergedPartial = if (selected != null) {
                                VipManager.localPlaylists.mergeCloudAndAttachedLocalTracks(
                                    userId = userId,
                                    playlist = selected,
                                    cloudTracks = partial,
                                    localMusicRepo = VipManager.localMusic
                                )
                            } else partial
                            _librarySongs.value = mergedPartial
                            _libraryLoading.value = false
                        }
                    }

                    if (selected != null) {
                        val primaryResult = suspendRunCatching {
                            VipManager.music.playlistSongsDetailed(
                                playlist = selected,
                                onProgress = progressCallback,
                                existingTracksHint = cachedCloudTracks
                            )
                        }.getOrDefault(PlaylistSongsFetchResult(isComplete = false))
                        val extInfo = extInfoDef?.await()
                        if (!isSameAccountContext(userId, gen)) return@launch
                        val effectiveResult = if (primaryResult.songs.isNotEmpty()) {
                            primaryResult
                        } else {
                            suspendRunCatching {
                                VipManager.music.fetchPlaylistSongsAllDetailed(
                                    collectionId = effectiveInfoQueryId,
                                    onProgress = progressCallback,
                                    specialIdHint = selected.specialId.ifBlank { extInfo?.specialId.orEmpty() },
                                    existingTracksHint = cachedCloudTracks
                                )
                            }.getOrDefault(PlaylistSongsFetchResult(isComplete = false))
                        }
                        val finalCloudTracks = effectiveResult.songs
                        if (!isSameAccountContext(userId, gen)) return@launch
                        val resolvedCount = resolveUpdatedPlaylistTrackCount(
                            existing = selected,
                            fetchedResult = effectiveResult,
                            extInfo = extInfo
                        )
                        val firstTrackCover = finalCloudTracks.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl.orEmpty()
                        val cloudCoverWasBlank = selected.coverUrl.isBlank() && extInfo?.coverUrl.isNullOrBlank()
                        val enriched = selected.copy(
                            description = selected.description.ifBlank { extInfo?.description.orEmpty() },
                            coverUrl = selected.coverUrl.ifBlank { extInfo?.coverUrl?.ifBlank { firstTrackCover } ?: firstTrackCover },
                            creatorName = selected.creatorName.ifBlank { extInfo?.creatorName.orEmpty() },
                            trackCount = resolvedCount,
                            specialId = selected.specialId.ifBlank { extInfo?.specialId.orEmpty() },
                            listVersion = maxOf(selected.listVersion, effectiveResult.listVersion)
                        )
                        if (finalCloudTracks.isNotEmpty() && (effectiveResult.isComplete || cachedCloudTracks.isEmpty())) {
                            VipManager.discoverCache.savePlaylistSongs(targetPlaylistId, finalCloudTracks, allowEmpty = false)
                            val newStamp = buildPlaylistSyncStamp(enriched, effectiveResult)
                            VipManager.discoverCache.savePlaylistSyncStamp(targetPlaylistId, newStamp)
                            val canonGid = enriched.globalCollectionId.trim()
                            if (canonGid.isNotEmpty() && canonGid != targetPlaylistId) {
                                VipManager.discoverCache.savePlaylistSongs(canonGid, finalCloudTracks, allowEmpty = false)
                                VipManager.discoverCache.savePlaylistSyncStamp(canonGid, newStamp)
                            }
                        } else if (finalCloudTracks.isEmpty() && effectiveResult.isComplete && resolvedCount == 0) {
                            VipManager.discoverCache.savePlaylistSongs(targetPlaylistId, emptyList(), allowEmpty = true)
                            VipManager.discoverCache.savePlaylistSyncStamp(
                                targetPlaylistId,
                                buildPlaylistSyncStamp(enriched, effectiveResult)
                            )
                        }
                        val mergedTracks = VipManager.localPlaylists.mergeCloudAndAttachedLocalTracks(
                            userId = userId,
                            playlist = selected,
                            cloudTracks = finalCloudTracks,
                            localMusicRepo = VipManager.localMusic
                        )
                        if (_librarySection.value == section) {
                            _librarySongs.value = mergedTracks
                        }
                        VipManager.music.cacheCollectedPlaylistMeta(enriched)
                        val updatedCloud = latestCloudPlaylists.map { if (it.isSamePlaylistAs(selected)) enriched else it }
                        if (isSameAccountContext(userId, gen)) {
                            publishCloudPlaylists(userId, updatedCloud, persistToCache = true)
                            if (cloudCoverWasBlank && selected.isCreatedByMe && !selected.isPureLocalPlaylist && finalCloudTracks.isNotEmpty()) {
                                syncCloudPlaylistAutoCoverIfNeeded(
                                    uid = userId,
                                    targetPlaylist = selected,
                                    candidateSongs = finalCloudTracks,
                                    onlyWhenBlank = false
                                )
                            }
                        }
                    } else {
                        val cachedMetaHint = VipManager.music.peekCollectedPlaylistMetaById(targetPlaylistId)
                        val extPlaylist = extInfoDef?.await()
                        if (!isSameAccountContext(userId, gen)) return@launch
                        val resolvedSpecialHint = extPlaylist?.specialId?.ifBlank { cachedMetaHint?.specialId.orEmpty() }
                            ?: cachedMetaHint?.specialId.orEmpty()
                        val trackResult = suspendRunCatching {
                            VipManager.music.fetchPlaylistSongsAllDetailed(
                                collectionId = extPlaylist?.globalCollectionId?.ifBlank { targetPlaylistId } ?: targetPlaylistId,
                                onProgress = progressCallback,
                                specialIdHint = resolvedSpecialHint,
                                existingTracksHint = cachedCloudTracks
                            )
                        }.getOrDefault(PlaylistSongsFetchResult(isComplete = false))
                        val trackList = trackResult.songs
                        if (!isSameAccountContext(userId, gen)) return@launch
                        val parsedTargetGid = Playlist.parseCollectionGid(targetPlaylistId)
                        val baseResolved = (extPlaylist ?: cachedMetaHint?.copy(isFavorite = false, isCreatedByMe = false, listId = 0L) ?: Playlist(
                            id = targetPlaylistId,
                            title = "精选歌单",
                            isCreatedByMe = false,
                            globalCollectionId = targetPlaylistId
                        )).let { pl ->
                            val effectiveBaseCount = if (pl.trackCount > 0) pl.trackCount else (cachedMetaHint?.trackCount ?: 0)
                            val countHolder = pl.copy(trackCount = effectiveBaseCount)
                            pl.copy(
                                title = pl.title.ifBlank { cachedMetaHint?.title.orEmpty().ifBlank { "精选歌单" } },
                                coverUrl = pl.coverUrl.ifBlank { cachedMetaHint?.coverUrl.orEmpty() }
                                    .ifBlank { trackList.firstOrNull()?.coverUrl.orEmpty() },
                                creatorName = pl.creatorName.ifBlank { cachedMetaHint?.creatorName.orEmpty() },
                                description = pl.description.ifBlank { cachedMetaHint?.description.orEmpty() },
                                specialId = pl.specialId.ifBlank { cachedMetaHint?.specialId.orEmpty() },
                                trackCount = resolveUpdatedPlaylistTrackCount(
                                    existing = countHolder,
                                    fetchedResult = trackResult,
                                    extInfo = extPlaylist
                                ),
                                listCreateUserid = pl.listCreateUserid.ifBlank { parsedTargetGid?.ownerUid.orEmpty() },
                                listCreateListid = pl.listCreateListid.ifBlank { parsedTargetGid?.ownerListId.orEmpty() }
                            )
                        }
                        val matchedFavorite = latestCloudPlaylists.firstOrNull { it.isFavorite && it.isSamePlaylistAs(baseResolved) }
                        val resolvedPl = if (matchedFavorite != null) {
                            baseResolved.copy(
                                isFavorite = true,
                                isCreatedByMe = false,
                                listId = if (matchedFavorite.listId > 0L) matchedFavorite.listId else baseResolved.listId
                            )
                        } else {
                            baseResolved
                        }
                        VipManager.music.cacheCollectedPlaylistMeta(resolvedPl)
                        val updatedCloud = if (matchedFavorite != null) {
                            latestCloudPlaylists.map {
                                if (it.isSamePlaylistAs(resolvedPl)) {
                                    it.copy(
                                        isFavorite = true,
                                        coverUrl = it.coverUrl.ifBlank { resolvedPl.coverUrl },
                                        trackCount = resolveUpdatedPlaylistTrackCount(
                                            existing = it,
                                            fetchedResult = trackResult,
                                            extInfo = extPlaylist
                                        ),
                                        description = it.description.ifBlank { resolvedPl.description },
                                        creatorName = it.creatorName.ifBlank { resolvedPl.creatorName },
                                        globalCollectionId = it.globalCollectionId.ifBlank { resolvedPl.globalCollectionId },
                                        listCreateGid = it.listCreateGid.ifBlank { resolvedPl.listCreateGid },
                                        listCreateListid = it.listCreateListid.ifBlank { resolvedPl.listCreateListid },
                                        listCreateUserid = it.listCreateUserid.ifBlank { resolvedPl.listCreateUserid },
                                        specialId = it.specialId.ifBlank { resolvedPl.specialId }
                                    )
                                } else it
                            }
                        } else {
                            latestCloudPlaylists.filterNot {
                                it.matchesIdentifier(targetPlaylistId) || it.isSamePlaylistAs(resolvedPl)
                            } + resolvedPl
                        }
                        if (isSameAccountContext(userId, gen)) {
                            publishCloudPlaylists(userId, updatedCloud, persistToCache = false)
                            if (_librarySection.value == section) {
                                _librarySongs.value = trackList
                            }
                            if ((matchedFavorite != null || allowExternalCacheRead) &&
                                trackList.isNotEmpty() &&
                                (trackResult.isComplete || cachedCloudTracks.isEmpty())
                            ) {
                                VipManager.discoverCache.savePlaylistSongs(targetPlaylistId, trackList, allowEmpty = false)
                                VipManager.discoverCache.savePlaylistSyncStamp(
                                    targetPlaylistId,
                                    buildPlaylistSyncStamp(resolvedPl, trackResult)
                                )
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (isSameAccountContext(userId, gen) && _librarySection.value == section && _librarySongs.value.isEmpty()) {
                        _libraryError.value = e.message ?: "歌单加载失败"
                    }
                } finally {
                    if (isSameAccountContext(userId, gen) && musicLibraryJob === selfJob) {
                        _libraryLoading.value = false
                    }
                }
            }
            return
        }
    }

    fun refreshMusicLibrary() = loadMusicLibrary(forceRefresh = true)

    fun clearHistory() {
        val userId = accountState.value.currentId
        VipManager.history.clear(userId)
        _recentHistorySongs.value = emptyList()
        if (_librarySection.value == "最近") {
            _librarySongs.value = emptyList()
        }
    }

    fun refreshPurchasedAssets(force: Boolean = false) {
        val userId = accountState.value.currentId ?: return
        val gen = accountGeneration.get()
        if (accountState.value.auth != AuthState.READY) return
        if (!force && purchasedAssetsJob?.isActive == true) return
        if (!force && purchasedAssetsSyncedUserId == userId) return
        if (force) {
            purchasedAssetsJob?.cancel()
        }
        purchasedAssetsJob = viewModelScope.launch(Dispatchers.IO) {
            val selfJob = coroutineContext[Job]
            _purchasedAssetsLoading.value = true
            try {
                val songsDef = async { suspendRunCatching { VipManager.music.userPurchasedSongs() } }
                val albumsDef = async { suspendRunCatching { VipManager.music.userPurchasedAlbums() } }
                val songsResult = songsDef.await()
                val albumsResult = albumsDef.await()
                val pSongs = songsResult.getOrNull()
                val pAlbums = albumsResult.getOrNull()
                if (isSameAccountContext(userId, gen)) {
                    if (!pSongs.isNullOrEmpty()) {
                        _purchasedSongs.value = pSongs
                        VipManager.discoverCache.savePurchasedSongs(userId, pSongs)
                    } else if (_purchasedSongs.value.isEmpty()) {
                        val cachedSongs = VipManager.discoverCache.getPurchasedSongs(userId)
                        if (cachedSongs.isNotEmpty()) {
                            _purchasedSongs.value = cachedSongs
                        }
                    }
                    if (!pAlbums.isNullOrEmpty()) {
                        _purchasedAlbums.value = pAlbums
                        VipManager.discoverCache.savePurchasedAlbums(userId, pAlbums)
                    } else if (_purchasedAlbums.value.isEmpty()) {
                        val cachedAlbums = VipManager.discoverCache.getPurchasedAlbums(userId)
                        if (cachedAlbums.isNotEmpty()) {
                            _purchasedAlbums.value = cachedAlbums
                        }
                    }
                    if (songsResult.isSuccess && albumsResult.isSuccess) {
                        purchasedAssetsSyncedUserId = userId
                    }
                }
            } finally {
                if (purchasedAssetsJob === selfJob) {
                    _purchasedAssetsLoading.value = false
                }
            }
        }
    }

    // 刷新关注歌手列表（去重防抖 + 本地 SWR 持久化 + 网络异常不覆盖已有缓存）
    fun refreshFollowedArtists(force: Boolean = false) {
        val userId = accountState.value.currentId ?: return
        val gen = accountGeneration.get()
        if (accountState.value.auth != AuthState.READY) return
        if (!force && followedArtistsJob?.isActive == true) return
        if (force) {
            followedArtistsJob?.cancel()
        }
        followedArtistsJob = viewModelScope.launch(Dispatchers.IO) {
            val selfJob = coroutineContext[Job]
            _followedArtistsLoading.value = true
            try {
                suspendRunCatching { VipManager.music.followedArtists() }
                    .onSuccess { artists ->
                        if (isSameAccountContext(userId, gen)) {
                            _followedArtists.value = artists
                            VipManager.discoverCache.saveFollowedArtists(userId, artists, allowEmpty = true)
                        }
                    }
            } finally {
                if (followedArtistsJob === selfJob) {
                    _followedArtistsLoading.value = false
                }
            }
        }
    }

    fun isArtistFollowed(artistId: String, list: List<FollowedArtist> = _followedArtists.value): Boolean {
        val cleanId = artistId.trim()
        if (cleanId.isBlank() || cleanId == "0") return false
        return list.any { it.id == cleanId || (it.targetUserId.isNotBlank() && it.targetUserId == cleanId) }
    }

    fun toggleFollowArtist(
        artist: com.concept.music.data.model.ArtistItem,
        onResult: (Boolean, Boolean, String) -> Unit = { _, _, _ -> }
    ) {
        if (accountState.value.auth != AuthState.READY) {
            onResult(false, false, "请先登录酷狗账号")
            return
        }
        val uid = accountState.value.currentId
        val gen = accountGeneration.get()
        val artistId = artist.id.trim()
        if (artistId.isBlank() || artistId == "0") {
            onResult(false, false, "无效的歌手 ID")
            return
        }
        viewModelScope.launch {
            val prevList = _followedArtists.value
            val matchedItem = prevList.firstOrNull {
                it.id == artistId ||
                    (it.targetUserId.isNotBlank() && it.targetUserId == artistId) ||
                    (artist.name.isNotBlank() && it.name == artist.name)
            }
            val currentlyFollowed = matchedItem != null
            if (currentlyFollowed) {
                _followedArtists.value = prevList.filterNot {
                    it.id == artistId ||
                        (it.targetUserId.isNotBlank() && it.targetUserId == artistId) ||
                        (matchedItem != null && it.id == matchedItem.id)
                }
                val ok = suspendRunCatching {
                    VipManager.music.unfollowArtist(
                        artistId = matchedItem?.id?.ifBlank { artistId } ?: artistId,
                        fallbackTargetUserId = matchedItem?.targetUserId.orEmpty()
                    )
                }.getOrDefault(false)
                if (!isSameAccountContext(uid, gen)) return@launch
                if (ok) {
                    VipManager.discoverCache.saveFollowedArtists(uid, _followedArtists.value, allowEmpty = true)
                    onResult(true, false, "已取消关注 ${artist.name}")
                } else {
                    _followedArtists.value = prevList
                    onResult(false, true, "取消关注失败，请稍后重试")
                }
            } else {
                val added = FollowedArtist(
                    id = artistId,
                    name = artist.name,
                    avatarUrl = artist.avatarUrl,
                    songCount = artist.songCount
                )
                _followedArtists.value = listOf(added) + prevList
                val ok = suspendRunCatching { VipManager.music.followArtist(artistId) }.getOrDefault(false)
                if (!isSameAccountContext(uid, gen)) return@launch
                if (ok) {
                    VipManager.discoverCache.saveFollowedArtists(uid, _followedArtists.value, allowEmpty = true)
                    onResult(true, true, "已关注歌手 ${artist.name}")
                } else {
                    _followedArtists.value = prevList
                    onResult(false, false, "关注失败，请稍后重试")
                }
            }
        }
    }

    // 外部歌单文本或酷狗歌单分享链接批量导入
    fun importExternalPlaylist(name: String, rawText: String, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        if (accountState.value.auth != AuthState.READY) {
            onResult(false, "请先登录酷狗账号")
            return
        }
        val trimmedText = rawText.trim()
        if (trimmedText.isBlank()) {
            onResult(false, "请输入酷狗歌单分享链接或曲目列表（歌名 - 歌手）")
            return
        }
        viewModelScope.launch {
            if (com.concept.music.data.share.KugouShareLinkParser.containsKugouShareSignal(trimmedText)) {
                val resolved = runCatching { VipManager.music.resolveSharedMusicText(trimmedText) }.getOrNull()
                when (resolved) {
                    is com.concept.music.data.share.ResolvedSharedMusicTarget.SharedPlaylist -> {
                        val pl = resolved.playlist
                        val songs = runCatching {
                            if (pl != null) {
                                VipManager.music.playlistSongs(pl)
                            } else {
                                VipManager.music.fetchPlaylistSongsAll(resolved.playlistId)
                            }
                        }.getOrDefault(emptyList()).ifEmpty { resolved.fallbackSongs }

                        if (songs.isNotEmpty()) {
                            VipManager.discoverCache.savePlaylistSongs(resolved.playlistId, songs, allowEmpty = false)
                            if (pl != null && pl.id.isNotBlank()) {
                                VipManager.discoverCache.savePlaylistSongs(pl.id, songs, allowEmpty = false)
                            }
                        }

                        if (songs.isNotEmpty()) {
                            val targetName = name.ifBlank { pl?.title ?: "导入分享歌单" }
                            val count = runCatching {
                                VipManager.music.importPlaylistSongsDirect(targetName, songs)
                            }.getOrDefault(0)
                            if (count > 0) {
                                loadMusicLibrary()
                                onResult(true, "成功从分享链接导入 $count 首歌曲至自建歌单「$targetName」")
                                return@launch
                            }
                        }

                        if (pl != null) {
                            val collected = runCatching { VipManager.music.collectPlaylist(pl) }.getOrDefault(false)
                            if (collected) {
                                loadMusicLibrary()
                                onResult(true, "已成功解析并收藏歌单「${pl.title}」")
                                return@launch
                            }
                        }
                        onResult(false, "未能从该分享链接中获取可导入的曲目")
                        return@launch
                    }
                    is com.concept.music.data.share.ResolvedSharedMusicTarget.SharedSong -> {
                        val s = resolved.song
                        val targetName = name.ifBlank { "导入分享歌单" }
                        val count = runCatching {
                            VipManager.music.importPlaylistSongsDirect(targetName, listOf(s))
                        }.getOrDefault(0)
                        if (count > 0) {
                            loadMusicLibrary()
                            onResult(true, "已将分享单曲《${s.title}》导入至歌单「$targetName」")
                            return@launch
                        }
                    }
                    null -> {
                        onResult(false, "无法解析该酷狗分享链接，请检查链接是否完整")
                        return@launch
                    }
                }
            }

            val lines = trimmedText.lines().map { it.trim() }.filter { it.isNotBlank() }
            if (lines.isEmpty()) {
                onResult(false, "请输入至少一首歌曲名称（格式：歌名 - 歌手）或酷狗分享链接")
                return@launch
            }
            val count = runCatching { VipManager.music.importExternalPlaylist(name, lines) }.getOrDefault(0)
            if (count > 0) {
                loadMusicLibrary()
                onResult(true, "成功导入 $count 首歌曲至歌单「${name.ifBlank { "导入歌单" }}」")
            } else {
                onResult(false, "未能匹配或导入歌曲，请检查链接或文本格式后重试")
            }
        }
    }

    internal fun loadMusicLibrary(forceRefresh: Boolean = false) {
        val userId = accountState.value.currentId
        val gen = accountGeneration.get()
        val section = librarySection.value

        if (section == "最近") {
            _libraryLoading.value = true
            _libraryError.value = null
            musicLibraryJob?.cancel()
            musicLibraryJob = viewModelScope.launch {
                val selfJob = coroutineContext[Job]
                try {
                    val localHistory = VipManager.history.get(userId)
                    val cloudLatest = if (userId != null && accountState.value.auth == AuthState.READY) {
                        suspendRunCatching { VipManager.music.latestListenSongs(pageSize = 200) }.getOrDefault(emptyList())
                    } else emptyList()
                    if (!isSameAccountContext(userId, gen)) return@launch

                    val mergedHistory = if (cloudLatest.isNotEmpty()) {
                        deduplicateAndMergeSongs(localHistory + cloudLatest).also {
                            if (isSameAccountContext(userId, gen)) {
                                VipManager.history.saveAll(userId, it)
                            }
                        }
                    } else {
                        deduplicateAndMergeSongs(localHistory)
                    }
                    if (isSameAccountContext(userId, gen)) {
                        if (_librarySection.value == "最近") {
                            _librarySongs.value = mergedHistory
                        }
                        _recentHistorySongs.value = mergedHistory
                        if (userId != null && accountState.value.auth == AuthState.READY) {
                            launch { ListeningGradeManager.syncGrade(forceRefresh = false) }
                            refreshPurchasedAssets()
                            refreshFollowedArtists()
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } finally {
                    if (isSameAccountContext(userId, gen) && musicLibraryJob === selfJob) {
                        _libraryLoading.value = false
                    }
                }
            }
            return
        }

        if (userId == null || accountState.value.auth != AuthState.READY) {
            _librarySongs.value = emptyList()
            if (section.startsWith("歌单:")) {
                val targetPlaylistId = section.removePrefix("歌单:")
                if (LocalPlaylistRepository.isPureLocalPlaylistId(targetPlaylistId)) {
                    musicLibraryJob?.cancel()
                    _libraryLoading.value = false
                    _libraryError.value = null
                    publishCloudPlaylists(null, emptyList(), persistToCache = false)
                    _librarySongs.value = VipManager.localPlaylists.getLocalPlaylistTracks(
                        playlistId = targetPlaylistId,
                        localMusicRepo = VipManager.localMusic
                    )
                    return
                }
                musicLibraryJob?.cancel()
                musicLibraryJob = viewModelScope.launch {
                    val selfJob = coroutineContext[Job]
                    _libraryLoading.value = true
                    _libraryError.value = null
                    try {
                        val infoDef = async { suspendRunCatching { VipManager.music.playlistInfo(targetPlaylistId) }.getOrNull() }
                        val songsDef = async { suspendRunCatching { VipManager.music.fetchPlaylistSongsAllDetailed(targetPlaylistId) }.getOrDefault(PlaylistSongsFetchResult(isComplete = false)) }
                        val extPlaylist = infoDef.await()
                        val trackResult = songsDef.await()
                        val trackList = trackResult.songs
                        if (!isSameAccountContext(userId, gen)) return@launch
                        val parsedGuestGid = Playlist.parseCollectionGid(targetPlaylistId)
                        val cachedMetaHint = VipManager.music.peekCollectedPlaylistMetaById(targetPlaylistId)
                        val resolvedPl = (extPlaylist ?: cachedMetaHint?.copy(isFavorite = false, isCreatedByMe = false, listId = 0L) ?: Playlist(
                            id = targetPlaylistId,
                            title = "精选歌单",
                            isCreatedByMe = false,
                            globalCollectionId = targetPlaylistId
                        )).let { pl ->
                            pl.copy(
                                coverUrl = pl.coverUrl.ifBlank { cachedMetaHint?.coverUrl.orEmpty() }
                                    .ifBlank { trackList.firstOrNull()?.coverUrl.orEmpty() },
                                trackCount = resolveUpdatedPlaylistTrackCount(
                                    existing = pl,
                                    fetchedResult = trackResult,
                                    extInfo = extPlaylist
                                ),
                                listCreateUserid = pl.listCreateUserid.ifBlank { parsedGuestGid?.ownerUid.orEmpty() },
                                listCreateListid = pl.listCreateListid.ifBlank { parsedGuestGid?.ownerListId.orEmpty() }
                            )
                        }
                        val updatedCloud = (latestCloudPlaylists.filterNot {
                            it.id == targetPlaylistId || it.id == resolvedPl.id || it.globalCollectionId == targetPlaylistId
                        } + resolvedPl)
                        if (isSameAccountContext(userId, gen)) {
                            publishCloudPlaylists(null, updatedCloud, persistToCache = false)
                            if (_librarySection.value == section) {
                                _librarySongs.value = trackList
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (isSameAccountContext(userId, gen)) {
                            _libraryError.value = e.message ?: "歌单加载失败"
                        }
                    } finally {
                        if (isSameAccountContext(userId, gen) && musicLibraryJob === selfJob) {
                            _libraryLoading.value = false
                        }
                    }
                }
                return
            }
            publishCloudPlaylists(null, emptyList(), persistToCache = false)
            _likedSongs.value = emptyList()
            _librarySongs.value = emptyList()
            _followedArtists.value = emptyList()
            _purchasedSongs.value = emptyList()
            _purchasedAlbums.value = emptyList()
            return
        }
        if (!viewModelScope.isActive) return
        musicLibraryJob?.cancel()
        // 统一在 Dispatchers.IO 执行云端歌单同步与本地歌单锁合并，彻底避免主线程竞争 LocalPlaylistRepository 写盘锁
        musicLibraryJob = viewModelScope.launch(Dispatchers.IO) {
            val selfJob = coroutineContext[Job]
            _libraryLoading.value = true; _libraryError.value = null
            try {
                val targetPlaylistId: String? = if (section.startsWith("歌单:")) section.removePrefix("歌单:") else null
                val isPureLocalTarget = LocalPlaylistRepository.isPureLocalPlaylistId(targetPlaylistId)
                val cachedSpecialHint = if (targetPlaylistId != null && !isPureLocalTarget) {
                    VipManager.music.peekCollectedPlaylistMetaById(targetPlaylistId)?.specialId.orEmpty()
                } else ""

                val lists = VipManager.music.userPlaylists()
                if (!isSameAccountContext(userId, gen)) return@launch
                publishCloudPlaylists(userId, lists, persistToCache = true)
                val likedPl = lists.firstOrNull { it.isLiked }
                val cachedLiked = _likedSongs.value.ifEmpty { VipManager.discoverCache.getLikedSongs(userId) }
                val likedStamp = VipManager.discoverCache.getLikedSyncStamp(userId)
                val shouldSkipLikedSync = likedPl != null && shouldSkipPlaylistFullSync(
                    playlist = likedPl,
                    cachedSongs = cachedLiked,
                    stamp = likedStamp,
                    forceRefresh = forceRefresh
                )
                val likedTracks = when {
                    likedPl == null -> emptyList()
                    shouldSkipLikedSync -> cachedLiked
                    else -> {
                        val likedResult = suspendRunCatching {
                            VipManager.music.playlistSongsDetailed(
                                playlist = likedPl,
                                existingTracksHint = cachedLiked
                            )
                        }.getOrNull()
                        if (likedResult != null) {
                            if (isSameAccountContext(userId, gen) && (likedResult.songs.isNotEmpty() || likedResult.isComplete)) {
                                VipManager.discoverCache.saveLikedSongs(userId, likedResult.songs, allowEmpty = likedResult.isComplete)
                                VipManager.discoverCache.saveLikedSyncStamp(
                                    userId,
                                    buildPlaylistSyncStamp(likedPl, likedResult)
                                )
                            }
                            likedResult.songs
                        } else {
                            if (isSameAccountContext(userId, gen)) cachedLiked else emptyList()
                        }
                    }
                }
                if (!isSameAccountContext(userId, gen)) return@launch
                _likedSongs.value = likedTracks

                val selected = when (section) {
                    "我喜欢" -> likedPl
                    "我创建的歌单" -> null
                    "收藏的歌单" -> null
                    else -> targetPlaylistId?.let { id ->
                        lists.firstOrNull { (it.isCreatedByMe || it.isFavorite) && it.matchesIdentifier(id) }
                    }
                }
                when (section) {
                    "我创建的歌单", "收藏的歌单" -> if (_librarySection.value == section) _librarySongs.value = emptyList()
                    "我喜欢" -> if (_librarySection.value == section) _librarySongs.value = likedTracks
                    else -> {
                        if (isPureLocalTarget && targetPlaylistId != null) {
                            if (_librarySection.value == section) {
                                _librarySongs.value = VipManager.localPlaylists.getLocalPlaylistTracks(
                                    playlistId = targetPlaylistId,
                                    localMusicRepo = VipManager.localMusic
                                )
                            }
                        } else if (selected != null && targetPlaylistId != null) {
                            val cachedTargetTracks = VipManager.discoverCache.getPlaylistSongs(targetPlaylistId).ifEmpty {
                                selected.globalCollectionId.takeIf { it.isNotBlank() && it != targetPlaylistId }
                                    ?.let { VipManager.discoverCache.getPlaylistSongs(it) }
                                    .orEmpty()
                            }
                            val targetStamp = VipManager.discoverCache.getPlaylistSyncStamp(targetPlaylistId)
                                ?: selected.globalCollectionId.takeIf { it.isNotBlank() && it != targetPlaylistId }
                                    ?.let { VipManager.discoverCache.getPlaylistSyncStamp(it) }
                            if (shouldSkipPlaylistFullSync(
                                    playlist = selected,
                                    cachedSongs = cachedTargetTracks,
                                    stamp = targetStamp,
                                    forceRefresh = forceRefresh
                                )
                            ) {
                                val mergedCached = VipManager.localPlaylists.mergeCloudAndAttachedLocalTracks(
                                    userId = userId,
                                    playlist = selected,
                                    cloudTracks = cachedTargetTracks,
                                    localMusicRepo = VipManager.localMusic
                                )
                                if (_librarySection.value == section) {
                                    _librarySongs.value = mergedCached
                                }
                            } else {
                                val effectiveInfoQueryId = selected.listCreateGid.takeIf { it.startsWith("collection_", ignoreCase = true) }
                                    ?: selected.specialId.takeIf { it.isNotBlank() && it != "0" }
                                    ?: targetPlaylistId
                                val needExtInfo = forceRefresh ||
                                    selected.coverUrl.isBlank() ||
                                    selected.description.isBlank() ||
                                    (!selected.isCreatedByMe && selected.creatorName.isBlank())
                                val extInfoDef = if (needExtInfo) {
                                    async { suspendRunCatching { VipManager.music.playlistInfo(effectiveInfoQueryId) }.getOrNull() }
                                } else null
                                // 彻底消除旧版同时并发 extSongsDef + playlistSongsDetailed 的双倍全量拉取，仅在主链路返回空时才按需回退
                                val primaryResult = suspendRunCatching {
                                    VipManager.music.playlistSongsDetailed(
                                        playlist = selected,
                                        existingTracksHint = cachedTargetTracks
                                    )
                                }.getOrDefault(PlaylistSongsFetchResult(isComplete = false))
                                val extInfo = extInfoDef?.await()
                                if (!isSameAccountContext(userId, gen)) return@launch
                                val effectiveResult = if (primaryResult.songs.isNotEmpty()) {
                                    primaryResult
                                } else {
                                    suspendRunCatching {
                                        VipManager.music.fetchPlaylistSongsAllDetailed(
                                            collectionId = effectiveInfoQueryId,
                                            specialIdHint = selected.specialId.ifBlank { extInfo?.specialId.orEmpty() }.ifBlank { cachedSpecialHint },
                                            existingTracksHint = cachedTargetTracks
                                        )
                                    }.getOrDefault(PlaylistSongsFetchResult(isComplete = false))
                                }
                                val finalCloudTracks = effectiveResult.songs
                                if (!isSameAccountContext(userId, gen)) return@launch
                                val resolvedCount = resolveUpdatedPlaylistTrackCount(
                                    existing = selected,
                                    fetchedResult = effectiveResult,
                                    extInfo = extInfo
                                )
                                val firstTrackCover = finalCloudTracks.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl.orEmpty()
                                val cloudCoverWasBlank = selected.coverUrl.isBlank() && extInfo?.coverUrl.isNullOrBlank()
                                val enriched = selected.copy(
                                    description = selected.description.ifBlank { extInfo?.description.orEmpty() },
                                    coverUrl = selected.coverUrl.ifBlank { extInfo?.coverUrl?.ifBlank { firstTrackCover } ?: firstTrackCover },
                                    creatorName = selected.creatorName.ifBlank { extInfo?.creatorName.orEmpty() },
                                    trackCount = resolvedCount,
                                    listVersion = maxOf(selected.listVersion, effectiveResult.listVersion)
                                )
                                if (finalCloudTracks.isNotEmpty() && (effectiveResult.isComplete || cachedTargetTracks.isEmpty())) {
                                    VipManager.discoverCache.savePlaylistSongs(targetPlaylistId, finalCloudTracks, allowEmpty = false)
                                    val newStamp = buildPlaylistSyncStamp(enriched, effectiveResult)
                                    VipManager.discoverCache.savePlaylistSyncStamp(targetPlaylistId, newStamp)
                                    val canonGid = enriched.globalCollectionId.trim()
                                    if (canonGid.isNotEmpty() && canonGid != targetPlaylistId) {
                                        VipManager.discoverCache.savePlaylistSongs(canonGid, finalCloudTracks, allowEmpty = false)
                                        VipManager.discoverCache.savePlaylistSyncStamp(canonGid, newStamp)
                                    }
                                }
                                val mergedTracks = VipManager.localPlaylists.mergeCloudAndAttachedLocalTracks(
                                    userId = userId,
                                    playlist = selected,
                                    cloudTracks = finalCloudTracks,
                                    localMusicRepo = VipManager.localMusic
                                )
                                if (_librarySection.value == section) {
                                    _librarySongs.value = mergedTracks
                                }
                                VipManager.music.cacheCollectedPlaylistMeta(enriched)
                                val updatedCloud = latestCloudPlaylists.map { if (it.isSamePlaylistAs(selected)) enriched else it }
                                if (isSameAccountContext(userId, gen)) {
                                    publishCloudPlaylists(userId, updatedCloud, persistToCache = true)
                                    if (cloudCoverWasBlank && selected.isCreatedByMe && !selected.isPureLocalPlaylist && finalCloudTracks.isNotEmpty()) {
                                        syncCloudPlaylistAutoCoverIfNeeded(
                                            uid = userId,
                                            targetPlaylist = selected,
                                            candidateSongs = finalCloudTracks,
                                            onlyWhenBlank = false
                                        )
                                    }
                                }
                            }
                        } else if (targetPlaylistId != null) {
                            val allowExternalCache = targetPlaylistId.startsWith("collection_", ignoreCase = true)
                            val cachedExternalTracks = if (allowExternalCache) {
                                VipManager.discoverCache.getPlaylistSongs(targetPlaylistId)
                            } else emptyList()
                            val externalStamp = if (allowExternalCache) {
                                VipManager.discoverCache.getPlaylistSyncStamp(targetPlaylistId)
                            } else null
                            if (allowExternalCache && shouldSkipPlaylistFullSync(
                                    playlist = null,
                                    cachedSongs = cachedExternalTracks,
                                    stamp = externalStamp,
                                    forceRefresh = forceRefresh
                                )
                            ) {
                                if (_librarySection.value == section) {
                                    _librarySongs.value = cachedExternalTracks
                                }
                            } else {
                                val cachedMetaHint = VipManager.music.peekCollectedPlaylistMetaById(targetPlaylistId)
                                val extInfoDef = async { suspendRunCatching { VipManager.music.playlistInfo(targetPlaylistId) }.getOrNull() }
                                val extSongsDef = async {
                                    suspendRunCatching {
                                        VipManager.music.fetchPlaylistSongsAllDetailed(
                                            collectionId = targetPlaylistId,
                                            specialIdHint = cachedSpecialHint,
                                            existingTracksHint = cachedExternalTracks
                                        )
                                    }.getOrDefault(PlaylistSongsFetchResult(isComplete = false))
                                }
                                val extPlaylist = extInfoDef.await()
                                val trackResult = extSongsDef.await()
                                val trackList = trackResult.songs
                                if (!isSameAccountContext(userId, gen)) return@launch
                                val parsedTargetGid = Playlist.parseCollectionGid(targetPlaylistId)
                                val baseResolved = (extPlaylist ?: cachedMetaHint?.copy(isFavorite = false, isCreatedByMe = false, listId = 0L) ?: Playlist(
                                    id = targetPlaylistId,
                                    title = "精选歌单",
                                    isCreatedByMe = false,
                                    globalCollectionId = targetPlaylistId
                                )).let { pl ->
                                    pl.copy(
                                        title = pl.title.ifBlank { cachedMetaHint?.title.orEmpty().ifBlank { "精选歌单" } },
                                        coverUrl = pl.coverUrl.ifBlank { cachedMetaHint?.coverUrl.orEmpty() }
                                            .ifBlank { trackList.firstOrNull()?.coverUrl.orEmpty() },
                                        creatorName = pl.creatorName.ifBlank { cachedMetaHint?.creatorName.orEmpty() },
                                        description = pl.description.ifBlank { cachedMetaHint?.description.orEmpty() },
                                        specialId = pl.specialId.ifBlank { cachedMetaHint?.specialId.orEmpty() },
                                        trackCount = resolveUpdatedPlaylistTrackCount(
                                            existing = pl,
                                            fetchedResult = trackResult,
                                            extInfo = extPlaylist
                                        ),
                                        listCreateUserid = pl.listCreateUserid.ifBlank { parsedTargetGid?.ownerUid.orEmpty() },
                                        listCreateListid = pl.listCreateListid.ifBlank { parsedTargetGid?.ownerListId.orEmpty() }
                                    )
                                }
                                val matchedFavorite = lists.firstOrNull { it.isFavorite && it.isSamePlaylistAs(baseResolved) }
                                val resolvedPl = if (matchedFavorite != null) {
                                    baseResolved.copy(
                                        isFavorite = true,
                                        isCreatedByMe = false,
                                        listId = if (matchedFavorite.listId > 0L) matchedFavorite.listId else baseResolved.listId
                                    )
                                } else {
                                    baseResolved
                                }
                                VipManager.music.cacheCollectedPlaylistMeta(resolvedPl)
                                val updatedCloud = if (matchedFavorite != null) {
                                    latestCloudPlaylists.map {
                                        if (it.isSamePlaylistAs(resolvedPl)) {
                                            it.copy(
                                                isFavorite = true,
                                                coverUrl = it.coverUrl.ifBlank { resolvedPl.coverUrl },
                                                trackCount = resolveUpdatedPlaylistTrackCount(
                                                    existing = it,
                                                    fetchedResult = trackResult,
                                                    extInfo = extPlaylist
                                                ),
                                                description = it.description.ifBlank { resolvedPl.description },
                                                creatorName = it.creatorName.ifBlank { resolvedPl.creatorName }
                                            )
                                        } else it
                                    }
                                } else {
                                    latestCloudPlaylists.filterNot {
                                        it.matchesIdentifier(targetPlaylistId) || it.isSamePlaylistAs(resolvedPl)
                                    } + resolvedPl
                                }
                                if (isSameAccountContext(userId, gen)) {
                                    publishCloudPlaylists(userId, updatedCloud, persistToCache = false)
                                    if (_librarySection.value == section) {
                                        _librarySongs.value = trackList
                                    }
                                    if ((matchedFavorite != null || allowExternalCache) &&
                                        trackList.isNotEmpty() &&
                                        (trackResult.isComplete || cachedExternalTracks.isEmpty())
                                    ) {
                                        VipManager.discoverCache.savePlaylistSongs(targetPlaylistId, trackList, allowEmpty = false)
                                        VipManager.discoverCache.savePlaylistSyncStamp(
                                            targetPlaylistId,
                                            buildPlaylistSyncStamp(resolvedPl, trackResult)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (isSameAccountContext(userId, gen)) {
                    refreshFollowedArtists()
                    scheduleStaggeredLibrarySilentPreload(userId, lists, gen)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val hasCachedSnapshot = _playlists.value.isNotEmpty() || _librarySongs.value.isNotEmpty()
                if (isSameAccountContext(userId, gen) && !hasCachedSnapshot) {
                    _libraryError.value = e.message ?: "音乐库加载失败"
                }
            } finally {
                if (isSameAccountContext(userId, gen) && musicLibraryJob === selfJob) {
                    _libraryLoading.value = false
                }
            }
        }
    }

    /**
     * 启动进入页面后错峰逐项静默加载「我的」其余子板块（听歌等级、关注歌手、已购资产、云端最近播放、自建/收藏歌单曲目），
     * 保证每次启动所有板块均完成最新刷新，且全程单并发 + 帧间让出，完全不影响启动速度与前台流畅度。
     */
    internal fun scheduleStaggeredLibrarySilentPreload(
        userId: String,
        playlists: List<Playlist>,
        expectedGen: Long = accountGeneration.get()
    ) {
        librarySilentPreloadJob?.cancel()
        librarySilentPreloadJob = viewModelScope.launch(Dispatchers.IO) {
            // 推迟至冷启动首屏稳态 5.5s 后，仅静默同步轻量的听歌等级与最近 50 首云端播放记录；
            // 关注歌手、已购专辑/单曲与各歌单曲目全部按需在用户切至对应 Tab/详情页时加载，
            // 彻底消除冷启动后台 N+1 请求雪崩与数千首歌曲全量 enrichSongsPrivilegeLite 制造的 450MB 堆垃圾。
            delay(5_500L)
            if (!isSameAccountContext(userId, expectedGen) || accountState.value.auth != AuthState.READY) return@launch

            // 1. 静默同步听歌等级
            suspendRunCatching { ListeningGradeManager.syncGrade(forceRefresh = false) }
            delay(600L)
            if (!isSameAccountContext(userId, expectedGen)) return@launch

            // 2. 轻量静默同步云端最近 50 首播放记录（合并本地历史）
            suspendRunCatching {
                val localHistory = VipManager.history.get(userId)
                val cloudLatest = VipManager.music.latestListenSongs(pageSize = 50)
                if (cloudLatest.isNotEmpty() && isSameAccountContext(userId, expectedGen)) {
                    val merged = deduplicateAndMergeSongs(localHistory + cloudLatest)
                    VipManager.history.saveAll(userId, merged)
                    _recentHistorySongs.value = merged
                    if (_librarySection.value == "最近") {
                        _librarySongs.value = merged
                    }
                }
            }
        }
    }

    fun refreshGradeInfo(onResult: ((Boolean, String) -> Unit)? = null) {
        if (accountState.value.auth != AuthState.READY) {
            onResult?.invoke(false, "请先登录酷狗账号")
            return
        }
        val uid = accountState.value.currentId
        val gen = accountGeneration.get()
        viewModelScope.launch {
            val result = ListeningGradeManager.syncGrade(forceRefresh = true)
            if (!isSameAccountContext(uid, gen)) return@launch
            if (result.isSuccess) {
                val grade = result.getOrNull()
                if (grade != null) _userGrade.value = grade
                onResult?.invoke(true, "听歌等级与时长已同步至官方云端")
            } else {
                onResult?.invoke(false, result.exceptionOrNull()?.message ?: "同步失败，请检查网络")
            }
        }
    }

    fun createLocalOnlyPlaylist(
        name: String,
        initialSongs: List<Song> = emptyList(),
        onCreatedPlaylist: ((Playlist?) -> Unit)? = null,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) = createLocalOnlyPlaylistImpl(name, initialSongs, onCreatedPlaylist, onResult)

    fun createPlaylist(
        name: String,
        onCreatedPlaylist: ((Playlist?) -> Unit)? = null,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) = createPlaylistImpl(name, onCreatedPlaylist, onResult)

    fun collectPlaylist(playlist: Playlist, onResult: (Boolean, String) -> Unit = { _, _ -> }) =
        collectPlaylistImpl(playlist, onResult)

    fun deletePlaylist(playlist: Playlist, onResult: (Boolean, String) -> Unit = { _, _ -> }) =
        deletePlaylistImpl(playlist, onResult)

    fun toggleFavorite(song: Song, onResult: (Boolean, Boolean, String) -> Unit = { _, _, _ -> }) =
        toggleFavoriteImpl(song, onResult)

    fun addSongToPlaylist(
        targetPlaylist: Playlist,
        song: Song,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) = addSongToPlaylistImpl(targetPlaylist, song, onResult)

    fun addSongsToPlaylistBatch(
        targetPlaylist: Playlist,
        songs: List<Song>,
        onResult: (Int, String) -> Unit = { _, _ -> }
    ) = addSongsToPlaylistBatchImpl(targetPlaylist, songs, onResult)

    fun addSongToPlaylist(
        playlistId: Long,
        song: Song,
        playlistName: String = "",
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) = addSongToPlaylistImpl(playlistId, song, playlistName, onResult)

    fun addSongsToPlaylistBatch(
        playlistId: Long,
        songs: List<Song>,
        playlistName: String = "",
        onResult: (Int, String) -> Unit = { _, _ -> }
    ) = addSongsToPlaylistBatchImpl(playlistId, songs, playlistName, onResult)

    fun removeSongFromPlaylist(
        targetPlaylist: Playlist,
        song: Song,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) = removeSongFromPlaylistImpl(targetPlaylist, song, onResult)

    fun removeSongsFromPlaylistBatch(
        targetPlaylist: Playlist,
        songs: List<Song>,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) = removeSongsFromPlaylistBatchImpl(targetPlaylist, songs, onResult)

    fun removeSongFromPlaylist(
        playlistId: Long,
        song: Song,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) = removeSongFromPlaylistImpl(playlistId, song, onResult)

    fun removeSongsFromPlaylistBatch(
        playlistId: Long,
        songs: List<Song>,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) = removeSongsFromPlaylistBatchImpl(playlistId, songs, onResult)

    // ==================== 模块化扩展方法门面委托（保持外部调用签名 100% 兼容） ====================
    fun onForeground(active: Boolean) = onForegroundImpl(active)
    fun refreshAccount() = refreshAccountImpl()
    fun selectAccount(id: String) = selectAccountImpl(id)
    fun removeAccount(id: String) = removeAccountImpl(id)
    fun setAuto(enabled: Boolean) = setAutoImpl(enabled)
    fun claimVip() = claimVipImpl()
    fun openLogin() = openLoginImpl()
    fun closeLogin() = closeLoginImpl()
    fun onLoginRoute(active: Boolean) = onLoginRouteImpl(active)
    fun chooseTab(tab: Int) = chooseTabImpl(tab)
    fun setMobile(value: String) = setMobileImpl(value)
    fun setCode(value: String) = setCodeImpl(value)
    fun sendCode() = sendCodeImpl()
    fun phoneLogin(id: String? = null) = phoneLoginImpl(id)
    fun createQr() = createQrImpl()
    fun createQqQr() = createQqQrImpl()
    fun verificationAnswer(id: String, answer: VerificationAnswer?) = verificationAnswerImpl(id, answer)
    fun loadLoginDevices() = loadLoginDevicesImpl()
    fun kickLoginDevice(device: LoginDeviceItem, onResult: (Boolean, String) -> Unit = { _, _ -> }) =
        kickLoginDeviceImpl(device, onResult)

    fun updatePlaylistMeta(
        playlist: Playlist,
        newName: String,
        newIntro: String,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) = updatePlaylistMetaImpl(playlist, newName, newIntro, onResult)

    fun hasCustomPlaylistCover(
        playlist: Playlist?,
        fallbackPlaylistId: String = "",
        overrides: Map<String, String> = customCoverOverrides.value
    ): Boolean = hasCustomPlaylistCoverImpl(playlist, fallbackPlaylistId, overrides)

    fun resolveEffectivePlaylistCover(
        playlist: Playlist?,
        fallbackPlaylistId: String = "",
        fallbackSongCover: String = "",
        overrides: Map<String, String> = customCoverOverrides.value
    ): String = resolveEffectivePlaylistCoverImpl(playlist, fallbackPlaylistId, fallbackSongCover, overrides)

    fun resetPlaylistCustomCover(
        playlist: Playlist?,
        fallbackPlaylistId: String = "",
        fallbackSongs: List<Song> = emptyList(),
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) = resetPlaylistCustomCoverImpl(playlist, fallbackPlaylistId, fallbackSongs, onResult)

    fun updatePlaylistCover(
        playlist: Playlist?,
        fallbackPlaylistId: String = "",
        croppedJpegBytes: ByteArray,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) = updatePlaylistCoverImpl(playlist, fallbackPlaylistId, croppedJpegBytes, onResult)

    fun reorderPlaylistSongs(
        playlist: Playlist,
        orderedSongs: List<Song>,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) = reorderPlaylistSongsImpl(playlist, orderedSongs, onResult)

    fun reorderUserPlaylists(
        isCreatedByMe: Boolean,
        orderedSubset: List<Playlist>,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) = reorderUserPlaylistsImpl(isCreatedByMe, orderedSubset, onResult)

    fun preloadCloudDiskSummarySilently() = preloadCloudDiskSummarySilentlyImpl()
    fun loadCloudDisk(force: Boolean = false) = loadCloudDiskImpl(force)
    fun deleteCloudSongsBatch(items: List<CloudSongItem>, onResult: (Boolean, String) -> Unit = { _, _ -> }) =
        deleteCloudSongsBatchImpl(items, onResult)
    fun enqueueCloudUploadFromUris(
        context: android.content.Context,
        uris: List<android.net.Uri>,
        onSummary: (String) -> Unit = {}
    ) = enqueueCloudUploadFromUrisImpl(context, uris, onSummary)
    fun enqueueCloudUploadFromLocalTracks(
        context: android.content.Context,
        tracks: List<com.concept.music.data.model.LocalAudioTrack>,
        onSummary: (String) -> Unit = {}
    ) = enqueueCloudUploadFromLocalTracksImpl(context, tracks, onSummary)
    fun retryCloudUploadTask(
        context: android.content.Context,
        taskId: String,
        onSummary: (String) -> Unit = {}
    ) = retryCloudUploadTaskImpl(context, taskId, onSummary)
    fun cancelCloudUploadTask(taskId: String) = cancelCloudUploadTaskImpl(taskId)
    fun cancelAllCloudUploads() = cancelAllCloudUploadsImpl()
    fun clearFinishedCloudUploadTasks() = clearFinishedCloudUploadTasksImpl()
    fun loadListenRank(type: Int = 0, force: Boolean = false) = loadListenRankImpl(type, force)
    fun clearLocalListenStats(onDone: () -> Unit = {}) = clearLocalListenStatsImpl(onDone)
    fun setLocalCloudDefaultTab(tab: com.concept.music.data.model.LocalCloudDefaultTab) =
        setLocalCloudDefaultTabImpl(tab)
    fun setLocalOnlineLyricFallback(enabled: Boolean) = setLocalOnlineLyricFallbackImpl(enabled)
    fun importLocalMusicFolder(treeUri: android.net.Uri, onResult: (Boolean, String) -> Unit = { _, _ -> }) =
        importLocalMusicFolderImpl(treeUri, onResult)
    fun rescanLocalMusicFolder(folderId: String, onResult: (Boolean, String) -> Unit = { _, _ -> }) =
        rescanLocalMusicFolderImpl(folderId, onResult)
    fun rescanAllLocalMusic(onResult: (Boolean, String) -> Unit = { _, _ -> }) = rescanAllLocalMusicImpl(onResult)
    fun removeLocalMusicFolder(folderId: String, onResult: (String) -> Unit = {}) =
        removeLocalMusicFolderImpl(folderId, onResult)
    fun removeLocalTrack(trackId: String, onResult: (String) -> Unit = {}) = removeLocalTrackImpl(trackId, onResult)
    fun removeLocalTracksBatch(trackIds: Collection<String>, onResult: (String) -> Unit = {}) =
        removeLocalTracksBatchImpl(trackIds, onResult)
    fun importLocalLyricFolder(treeUri: android.net.Uri, onResult: (Boolean, String) -> Unit = { _, _ -> }) =
        importLocalLyricFolderImpl(treeUri, onResult)
    fun removeLocalLyricFolder(folderId: String, onResult: (String) -> Unit = {}) =
        removeLocalLyricFolderImpl(folderId, onResult)
    fun bindLocalLyricToSong(songId: String, lyricUri: android.net.Uri, onResult: (Boolean, String) -> Unit = { _, _ -> }) =
        bindLocalLyricToSongImpl(songId, lyricUri, onResult)

    override fun onCleared() { verification.cancel(); super.onCleared() }
}

/**
 * 统一校准进入歌单并拉取曲目后的歌单展示曲目总数：
 * 1. 若分页拉取未完整结束（`!isComplete`）或本次拉取结果为空，严禁将原本与官方 App 一致的 `existing.trackCount` 覆盖缩小；
 * 2. 对自建 /「我喜欢」歌单，完整拉取后以实时返回曲目数为准；
 * 3. 对收藏 / 外部歌单：
 *    - 若作者新增曲目使实际曲目数大于旧值，则同步上调；
 *    - 仅当歌单详情接口 `extInfo.trackCount` 与本次完整拉取结果一致确认为真实删歌时才下调；
 *    - 若因服务端返回 `shield: 1` 占位条目或详情仍报告原总数导致可见曲目略少于标称数，保持权威服务端总数不变，避免退出后列表数字跳变。
 */
internal fun resolveUpdatedPlaylistTrackCount(
    existing: Playlist,
    fetchedResult: PlaylistSongsFetchResult,
    extInfo: Playlist? = null
): Int {
    val fetchedSize = fetchedResult.songs.size
    val extCount = extInfo?.trackCount ?: 0
    val baseCount = if (existing.trackCount > 0) existing.trackCount else extCount
    if (!fetchedResult.isComplete) {
        return maxOf(baseCount, fetchedSize)
    }
    if (fetchedSize == 0) {
        return baseCount
    }
    if (existing.isCreatedByMe || existing.isLiked) {
        return fetchedSize
    }
    if (baseCount <= 0) {
        return maxOf(fetchedSize, fetchedResult.reportedTotal)
    }
    if (fetchedSize >= baseCount) {
        return maxOf(fetchedSize, extCount)
    }
    if (fetchedResult.shieldedCount > 0) {
        return baseCount
    }
    if (extCount in 1..fetchedSize) {
        return fetchedSize
    }
    return baseCount
}

internal const val PLAYLIST_SYNC_FALLBACK_FRESH_TTL_MS = 10L * 60L * 1000L

/**
 * 歌单全量回源跳过判定器（精准平衡流量控制与跨端数据一致性）：
 * 1. 手动下拉强刷 (`forceRefresh = true`) 永远回源；
 * 2. 缺失同步戳或上次同步不完整 (`!stamp.isComplete`) 必须回源修复；
 * 3. 云端标称曲目数 (`playlist.trackCount`) 发生变化（任意端增删曲目）立刻回源；
 * 4. 优先比对单歌单版本 (`listVersion` / `updateTimeSec`)：一致则 0 流量跳过，变化则立刻回源；
 * 5. 若服务端未返回单歌单版本字段，则先比对账号级 `totalVersion`（未变即跳过），否则在曲目数一致的前提下使用 10 分钟保鲜窗兜底。
 */
internal fun shouldSkipPlaylistFullSync(
    playlist: Playlist?,
    cachedSongs: List<Song>,
    stamp: PlaylistSyncStamp?,
    forceRefresh: Boolean,
    nowMs: Long = System.currentTimeMillis(),
    fallbackTtlMs: Long = PLAYLIST_SYNC_FALLBACK_FRESH_TTL_MS
): Boolean {
    if (forceRefresh) return false
    if (stamp == null || !stamp.isComplete) return false

    if (cachedSongs.isEmpty()) {
        if (playlist == null || playlist.trackCount != 0 || stamp.reportedTrackCount != 0 || stamp.cachedSongCount != 0) {
            return false
        }
    }

    if (playlist != null) {
        if (playlist.trackCount > 0) {
            if (stamp.reportedTrackCount > 0 && playlist.trackCount != stamp.reportedTrackCount) {
                return false
            }
            if (stamp.reportedTrackCount <= 0 && cachedSongs.size != playlist.trackCount) {
                return false
            }
        }
        if (playlist.listVersion > 0L && stamp.listVersion > 0L) {
            return playlist.listVersion == stamp.listVersion
        }
        if (playlist.updateTimeSec > 0L && stamp.updateTimeSec > 0L) {
            return playlist.updateTimeSec == stamp.updateTimeSec
        }
        if (playlist.totalVersion > 0L && stamp.totalVersion > 0L && playlist.totalVersion == stamp.totalVersion) {
            return true
        }
        return stamp.syncedAtMs > 0L && (nowMs - stamp.syncedAtMs) in 0L..fallbackTtlMs
    }

    return stamp.syncedAtMs > 0L && (nowMs - stamp.syncedAtMs) in 0L..fallbackTtlMs
}

internal fun buildPlaylistSyncStamp(
    playlist: Playlist?,
    fetchedResult: PlaylistSongsFetchResult,
    nowMs: Long = System.currentTimeMillis()
): PlaylistSyncStamp {
    val reportedCount = playlist?.trackCount?.takeIf { it > 0 }
        ?: fetchedResult.reportedTotal.takeIf { it > 0 }
        ?: fetchedResult.songs.size
    return PlaylistSyncStamp(
        listVersion = maxOf(playlist?.listVersion ?: 0L, fetchedResult.listVersion).coerceAtLeast(0L),
        updateTimeSec = (playlist?.updateTimeSec ?: 0L).coerceAtLeast(0L),
        totalVersion = (playlist?.totalVersion ?: 0L).coerceAtLeast(0L),
        reportedTrackCount = reportedCount.coerceAtLeast(0),
        cachedSongCount = fetchedResult.songs.size.coerceAtLeast(0),
        isComplete = fetchedResult.isComplete,
        syncedAtMs = nowMs
    )
}

internal fun updateSyncStampAfterLocalMutation(
    previous: PlaylistSyncStamp?,
    newTrackCount: Int,
    newCachedSongCount: Int,
    newListVersion: Long = 0L,
    nowMs: Long = System.currentTimeMillis()
): PlaylistSyncStamp {
    val safeCount = newTrackCount.coerceAtLeast(0)
    val safeCached = newCachedSongCount.coerceAtLeast(0)
    return PlaylistSyncStamp(
        listVersion = if (newListVersion > 0L) newListVersion else 0L,
        updateTimeSec = 0L,
        totalVersion = 0L,
        reportedTrackCount = safeCount,
        cachedSongCount = safeCached,
        isComplete = previous?.isComplete ?: (safeCached > 0 || safeCount == 0),
        syncedAtMs = nowMs
    )
}
