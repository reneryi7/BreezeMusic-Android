package com.concept.music.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.concept.music.data.kugou.*
import com.concept.music.data.model.AlbumItem
import com.concept.music.data.model.ArtistListenRankItem
import com.concept.music.data.model.BlacklistEntry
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
import com.concept.music.data.model.UserListeningPreference
import com.concept.music.data.repository.LocalListenStatsRepository
import com.concept.music.data.repository.LocalPlaylistRepository
import com.concept.music.data.repository.deduplicateAndMergeSongs
import com.concept.music.data.repository.isSameMusicTrack
import com.concept.music.data.vip.ListeningGradeManager
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableStateFlow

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
        if (coerced == 3 && _purchasedAlbums.value.isEmpty() && _purchasedSongs.value.isEmpty()) {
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

    internal val _followedArtists = MutableStateFlow<List<FollowedArtist>>(emptyList())
    val followedArtists = _followedArtists.asStateFlow()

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

    internal val _listenRankWeekArtists = MutableStateFlow<List<ArtistListenRankItem>>(emptyList())
    val listenRankWeekArtists = _listenRankWeekArtists.asStateFlow()

    internal val _listenRankMonthArtists = MutableStateFlow<List<ArtistListenRankItem>>(emptyList())
    val listenRankMonthArtists = _listenRankMonthArtists.asStateFlow()

    internal val _listenRankAllArtists = MutableStateFlow<List<ArtistListenRankItem>>(emptyList())
    val listenRankAllArtists = _listenRankAllArtists.asStateFlow()

    internal val _listenRankWeekPlayedMs = MutableStateFlow(0L)
    val listenRankWeekPlayedMs = _listenRankWeekPlayedMs.asStateFlow()

    internal val _listenRankMonthPlayedMs = MutableStateFlow(0L)
    val listenRankMonthPlayedMs = _listenRankMonthPlayedMs.asStateFlow()

    internal val _listenRankAllPlayedMs = MutableStateFlow(0L)
    val listenRankAllPlayedMs = _listenRankAllPlayedMs.asStateFlow()

    internal val _listenRankWeekLoading = MutableStateFlow(false)
    val listenRankWeekLoading = _listenRankWeekLoading.asStateFlow()

    internal val _listenRankMonthLoading = MutableStateFlow(false)
    val listenRankMonthLoading = _listenRankMonthLoading.asStateFlow()

    internal val _listenRankAllLoading = MutableStateFlow(false)
    val listenRankAllLoading = _listenRankAllLoading.asStateFlow()

    internal val _listenRankLoading = MutableStateFlow(false)
    val listenRankLoading = _listenRankLoading.asStateFlow()

    internal val _listenRankError = MutableStateFlow<String?>(null)
    val listenRankError = _listenRankError.asStateFlow()

    internal val _rankArtistMetaCache = MutableStateFlow<Map<String, Pair<String, String>>>(emptyMap())
    val rankArtistMetaCache = _rankArtistMetaCache.asStateFlow()

    // 听歌偏好与内容黑名单 (Tier 2 #9)
    internal val _listeningPreference = MutableStateFlow<UserListeningPreference?>(null)
    val listeningPreference = _listeningPreference.asStateFlow()

    internal val _blacklistedSongs = MutableStateFlow<List<BlacklistEntry>>(emptyList())
    val blacklistedSongs = _blacklistedSongs.asStateFlow()

    internal val _blacklistedSingers = MutableStateFlow<List<BlacklistEntry>>(emptyList())
    val blacklistedSingers = _blacklistedSingers.asStateFlow()

    internal val _preferenceLoading = MutableStateFlow(false)
    val preferenceLoading = _preferenceLoading.asStateFlow()

    internal val _preferenceError = MutableStateFlow<String?>(null)
    val preferenceError = _preferenceError.asStateFlow()

    // 登录设备管理 (Tier 2 #11)
    internal val _loginDevices = MutableStateFlow<List<LoginDeviceItem>>(emptyList())
    val loginDevices = _loginDevices.asStateFlow()

    internal val _loginDevicesLoading = MutableStateFlow(false)
    val loginDevicesLoading = _loginDevicesLoading.asStateFlow()

    internal val _loginDevicesError = MutableStateFlow<String?>(null)
    val loginDevicesError = _loginDevicesError.asStateFlow()

    internal val _favoriteAlbums = MutableStateFlow<List<AlbumItem>>(emptyList())
    val favoriteAlbums = _favoriteAlbums.asStateFlow()
    internal var accountJob: Job? = null
    internal var musicLibraryJob: Job? = null
    internal var librarySilentPreloadJob: Job? = null
    internal var purchasedAssetsJob: Job? = null
    internal var cloudDiskJob: Job? = null
    internal var cloudDiskCoverFillJob: Job? = null
    internal var cloudUploadRunnerJob: Job? = null
    internal var cloudUploadActiveTaskId: String? = null
    internal var cloudUploadCurrentTaskJob: Job? = null
    internal var listenRankWeekJob: Job? = null
    internal var listenRankMonthJob: Job? = null
    internal var listenRankAllJob: Job? = null
    internal var preferenceJob: Job? = null
    internal var loginDevicesJob: Job? = null
    internal var claimJob: Job? = null
    internal var loginJob: Job? = null
    internal var countdownJob: Job? = null
    internal var qrJob: Job? = null
    internal var activeQqQrSession: QqQrSession? = null
    internal var loginVisible = false
    internal var foreground = false
    internal var loginVersion = 0L
    internal val autoAttempts = mutableMapOf<String, Long>()

    val isGradeSyncing = ListeningGradeManager.isSyncing
    internal var loadedLibraryUserId: String? = "__UNINITIALIZED__"
    internal var loadedLibraryAuth: AuthState? = null
    @Volatile
    internal var latestCloudPlaylists: List<Playlist> = emptyList()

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
        viewModelScope.launch(Dispatchers.IO) {
            VipManager.listenStats.statsVersion.collect {
                refreshLocalListenRanksInternal(accountState.value.currentId)
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val initUid = accountState.value.currentId
            hydrateLibraryFromLocalCache(initUid)
            refreshLocalListenRanksInternal(initUid)
            accountState.collect { state ->
                if (state.auth != AuthState.RESTORING) {
                    if (state.currentId != loadedLibraryUserId || state.auth != loadedLibraryAuth) {
                        val userChanged = state.currentId != loadedLibraryUserId
                        loadedLibraryUserId = state.currentId
                        loadedLibraryAuth = state.auth
                        if (userChanged) {
                            latestCloudPlaylists = emptyList()
                            cloudDiskJob?.cancel()
                            cloudDiskCoverFillJob?.cancel()
                            cloudUploadCurrentTaskJob?.cancel()
                            cloudUploadRunnerJob?.cancel()
                            cloudUploadActiveTaskId = null
                            _cloudUploadTasks.value = emptyList()
                            listenRankWeekJob?.cancel()
                            listenRankMonthJob?.cancel()
                            listenRankAllJob?.cancel()
                            preferenceJob?.cancel()
                            loginDevicesJob?.cancel()
                            LocalBlacklistFilter.clear()
                            _cloudDiskSummary.value = CloudDiskSummary()
                            _cloudDiskLoading.value = false
                            _cloudDiskLoadingMore.value = false
                            _cloudDiskDeleting.value = false
                            _cloudDiskError.value = null
                            _listenRankWeek.value = emptyList()
                            _listenRankMonth.value = emptyList()
                            _listenRankAll.value = emptyList()
                            _listenRankWeekArtists.value = emptyList()
                            _listenRankMonthArtists.value = emptyList()
                            _listenRankAllArtists.value = emptyList()
                            _listenRankWeekPlayedMs.value = 0L
                            _listenRankMonthPlayedMs.value = 0L
                            _listenRankAllPlayedMs.value = 0L
                            _listenRankWeekLoading.value = false
                            _listenRankMonthLoading.value = false
                            _listenRankAllLoading.value = false
                            _listenRankLoading.value = false
                            _listenRankError.value = null
                            _listeningPreference.value = null
                            _blacklistedSongs.value = emptyList()
                            _blacklistedSingers.value = emptyList()
                            _preferenceLoading.value = false
                            _preferenceError.value = null
                            _loginDevices.value = emptyList()
                            _loginDevicesLoading.value = false
                            _loginDevicesError.value = null
                        }
                        hydrateLibraryFromLocalCache(state.currentId)
                        refreshLocalListenRanksInternal(state.currentId)
                        val hasCached = _playlists.value.isNotEmpty() || _likedSongs.value.isNotEmpty()
                        if (hasCached) {
                            // 开屏页展示期间在 IO 线程静默同步歌单与喜欢曲库
                            delay(80L)
                        }
                        loadMusicLibrary()
                        if (state.auth == AuthState.READY) {
                            preloadCloudDiskSummarySilently()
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
     * 严格边界：仅刷新「自建/收藏歌单」列表，不触发关注歌手、已购资产或听歌等级同步
     */
    fun refreshPlaylistsOnly() {
        val userId = accountState.value.currentId
        if (userId == null || accountState.value.auth != AuthState.READY) {
            refreshMergedPlaylistsFromLocalStore(userId)
            return
        }
        viewModelScope.launch {
            _libraryLoading.value = true
            _libraryError.value = null
            try {
                val lists = VipManager.music.userPlaylists()
                if (accounts.state.value.currentId == userId) {
                    publishCloudPlaylists(userId, lists, persistToCache = true)
                    val likedPl = lists.firstOrNull { it.isLiked }
                    if (likedPl != null) {
                        val likedTracks = runCatching { VipManager.music.playlistSongs(likedPl) }.getOrDefault(_likedSongs.value)
                        _likedSongs.value = likedTracks
                    }
                }
            } catch (e: Exception) {
                if (accounts.state.value.currentId == userId && _playlists.value.isEmpty()) {
                    _libraryError.value = e.message ?: "歌单列表刷新失败"
                }
            } finally {
                if (accounts.state.value.currentId == userId) {
                    _libraryLoading.value = false
                }
            }
        }
    }

    internal fun loadSectionSongsOnly(section: String, forceRefresh: Boolean) {
        val userId = accountState.value.currentId
        if (section == "最近") {
            _libraryLoading.value = true
            _libraryError.value = null
            musicLibraryJob?.cancel()
            musicLibraryJob = viewModelScope.launch(Dispatchers.IO) {
                val localHistory = VipManager.history.get(userId)
                if (localHistory.isNotEmpty()) {
                    _librarySongs.value = localHistory
                    _libraryLoading.value = false
                }
                val cloudLatest = if (userId != null && accountState.value.auth == AuthState.READY) {
                    runCatching { VipManager.music.latestListenSongs(pageSize = 200) }.getOrDefault(emptyList())
                } else emptyList()
                val mergedHistory = if (cloudLatest.isNotEmpty()) {
                    deduplicateAndMergeSongs(localHistory + cloudLatest).also {
                        VipManager.history.saveAll(userId, it)
                    }
                } else {
                    deduplicateAndMergeSongs(localHistory)
                }
                _librarySongs.value = mergedHistory
                _libraryLoading.value = false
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
                if (_librarySongs.value.isEmpty() || forceRefresh) {
                    _libraryLoading.value = true
                }
                _libraryError.value = null
                try {
                    val lists = latestCloudPlaylists.ifEmpty {
                        if (userId != null && accountState.value.auth == AuthState.READY) {
                            runCatching { VipManager.music.userPlaylists() }.getOrDefault(emptyList()).also {
                                publishCloudPlaylists(userId, it, persistToCache = true)
                            }
                        } else emptyList()
                    }
                    val likedPl = lists.firstOrNull { it.isLiked }
                    val likedTracks = if (likedPl != null) {
                        runCatching {
                            VipManager.music.playlistSongs(likedPl) { partial ->
                                if (partial.isNotEmpty()) {
                                    _librarySongs.value = partial
                                    _libraryLoading.value = false
                                }
                            }
                        }.getOrDefault(_likedSongs.value)
                    } else emptyList()
                    _likedSongs.value = likedTracks
                    _librarySongs.value = likedTracks
                    VipManager.discoverCache.saveLikedSongs(userId, likedTracks, allowEmpty = true)
                } finally {
                    _libraryLoading.value = false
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
            val cachedCloudTracks = if (knownTarget != null) {
                VipManager.discoverCache.getPlaylistSongs(targetPlaylistId)
            } else {
                emptyList()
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
            // 进入新歌单时立即重置曲目列表为当前歌单缓存（无缓存则置空，彻底杜绝空歌单残留展示上一个歌单的 50 首歌）
            _librarySongs.value = if (!forceRefresh) initialMergedCached else emptyList()
            musicLibraryJob?.cancel()
            musicLibraryJob = viewModelScope.launch(Dispatchers.IO) {
                if (initialMergedCached.isEmpty() || forceRefresh) {
                    _libraryLoading.value = true
                }
                _libraryError.value = null
                try {
                    val cloudLists = latestCloudPlaylists.ifEmpty {
                        if (userId != null && accountState.value.auth == AuthState.READY) {
                            runCatching { VipManager.music.userPlaylists() }.getOrDefault(emptyList()).also {
                                publishCloudPlaylists(userId, it, persistToCache = true)
                            }
                        } else emptyList()
                    }
                    val selected = cloudLists.firstOrNull {
                        (it.isCreatedByMe || it.isFavorite) && it.matchesIdentifier(targetPlaylistId)
                    }
                    val effectiveInfoQueryId = selected?.listCreateGid?.takeIf { it.startsWith("collection_", ignoreCase = true) }
                        ?: selected?.specialId?.takeIf { it.isNotBlank() && it != "0" }
                        ?: targetPlaylistId
                    val extInfoDef = async { runCatching { VipManager.music.playlistInfo(effectiveInfoQueryId) }.getOrNull() }
                    val progressCallback: (List<Song>) -> Unit = { partial ->
                        if (partial.isNotEmpty()) {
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
                        val tracks = runCatching {
                            VipManager.music.playlistSongs(selected, onProgress = progressCallback)
                        }.getOrDefault(emptyList())
                        val extInfo = extInfoDef.await()
                        val finalCloudTracks = if (tracks.isNotEmpty()) {
                            tracks
                        } else {
                            runCatching {
                                VipManager.music.fetchPlaylistSongsAll(
                                    collectionId = effectiveInfoQueryId,
                                    onProgress = progressCallback,
                                    specialIdHint = selected.specialId.ifBlank { extInfo?.specialId.orEmpty() }
                                )
                            }.getOrDefault(emptyList())
                        }
                        if (finalCloudTracks.isNotEmpty()) {
                            VipManager.discoverCache.savePlaylistSongs(targetPlaylistId, finalCloudTracks, allowEmpty = false)
                        }
                        val mergedTracks = VipManager.localPlaylists.mergeCloudAndAttachedLocalTracks(
                            userId = userId,
                            playlist = selected,
                            cloudTracks = finalCloudTracks,
                            localMusicRepo = VipManager.localMusic
                        )
                        _librarySongs.value = mergedTracks
                        val firstTrackCover = finalCloudTracks.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl.orEmpty()
                        val cloudCoverWasBlank = selected.coverUrl.isBlank() && extInfo?.coverUrl.isNullOrBlank()
                        val enriched = selected.copy(
                            description = selected.description.ifBlank { extInfo?.description.orEmpty() },
                            coverUrl = selected.coverUrl.ifBlank { extInfo?.coverUrl?.ifBlank { firstTrackCover } ?: firstTrackCover },
                            creatorName = selected.creatorName.ifBlank { extInfo?.creatorName.orEmpty() },
                            trackCount = if (finalCloudTracks.isNotEmpty()) finalCloudTracks.size else if (selected.trackCount > 0) selected.trackCount else (extInfo?.trackCount ?: 0),
                            specialId = selected.specialId.ifBlank { extInfo?.specialId.orEmpty() }
                        )
                        VipManager.music.cacheCollectedPlaylistMeta(enriched)
                        val updatedCloud = latestCloudPlaylists.map { if (it.isSamePlaylistAs(selected)) enriched else it }
                        publishCloudPlaylists(userId, updatedCloud, persistToCache = true)
                        if (cloudCoverWasBlank && selected.isCreatedByMe && !selected.isPureLocalPlaylist && finalCloudTracks.isNotEmpty()) {
                            syncCloudPlaylistAutoCoverIfNeeded(
                                uid = userId,
                                targetPlaylist = selected,
                                candidateSongs = finalCloudTracks,
                                onlyWhenBlank = false
                            )
                        }
                    } else {
                        val cachedMetaHint = VipManager.music.peekCollectedPlaylistMetaById(targetPlaylistId)
                        val extPlaylist = extInfoDef.await()
                        val resolvedSpecialHint = extPlaylist?.specialId?.ifBlank { cachedMetaHint?.specialId.orEmpty() }
                            ?: cachedMetaHint?.specialId.orEmpty()
                        val trackList = runCatching {
                            VipManager.music.fetchPlaylistSongsAll(
                                collectionId = extPlaylist?.globalCollectionId?.ifBlank { targetPlaylistId } ?: targetPlaylistId,
                                onProgress = progressCallback,
                                specialIdHint = resolvedSpecialHint
                            )
                        }.getOrDefault(emptyList())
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
                                trackCount = if (trackList.isNotEmpty()) trackList.size else if (pl.trackCount > 0) pl.trackCount else (cachedMetaHint?.trackCount ?: 0),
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
                                        trackCount = if (resolvedPl.trackCount > 0) resolvedPl.trackCount else it.trackCount,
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
                        publishCloudPlaylists(userId, updatedCloud, persistToCache = false)
                        _librarySongs.value = trackList
                        if (matchedFavorite != null && trackList.isNotEmpty()) {
                            VipManager.discoverCache.savePlaylistSongs(targetPlaylistId, trackList, allowEmpty = false)
                        }
                    }
                } catch (e: Exception) {
                    if (_librarySongs.value.isEmpty()) {
                        _libraryError.value = e.message ?: "歌单加载失败"
                    }
                } finally {
                    _libraryLoading.value = false
                }
            }
            return
        }
    }

    fun refreshMusicLibrary() = loadMusicLibrary()

    fun clearHistory() {
        val userId = accountState.value.currentId
        VipManager.history.clear(userId)
        if (_librarySection.value == "最近") {
            _librarySongs.value = emptyList()
        }
    }

    fun refreshPurchasedAssets() {
        val userId = accountState.value.currentId ?: return
        if (accountState.value.auth != AuthState.READY) return
        purchasedAssetsJob?.cancel()
        purchasedAssetsJob = viewModelScope.launch {
            val songsDef = async { runCatching { VipManager.music.userPurchasedSongs() }.getOrNull() }
            val albumsDef = async { runCatching { VipManager.music.userPurchasedAlbums() }.getOrNull() }
            val pSongs = songsDef.await()
            val pAlbums = albumsDef.await()
            if (accounts.state.value.currentId == userId) {
                if (!pSongs.isNullOrEmpty()) {
                    _purchasedSongs.value = pSongs
                    VipManager.discoverCache.savePurchasedSongs(userId, pSongs)
                } else if (_purchasedSongs.value.isEmpty()) {
                    _purchasedSongs.value = VipManager.discoverCache.getPurchasedSongs(userId)
                }
                if (!pAlbums.isNullOrEmpty()) {
                    _purchasedAlbums.value = pAlbums
                    VipManager.discoverCache.savePurchasedAlbums(userId, pAlbums)
                } else if (_purchasedAlbums.value.isEmpty()) {
                    _purchasedAlbums.value = VipManager.discoverCache.getPurchasedAlbums(userId)
                }
            }
        }
    }

    // 刷新关注歌手列表
    fun refreshFollowedArtists() {
        val userId = accountState.value.currentId ?: return
        if (accountState.value.auth != AuthState.READY) return
        viewModelScope.launch {
            val artists = runCatching { VipManager.music.followedArtists() }.getOrDefault(emptyList())
            if (accounts.state.value.currentId == userId) {
                _followedArtists.value = artists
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
                val ok = runCatching {
                    VipManager.music.unfollowArtist(
                        artistId = matchedItem?.id?.ifBlank { artistId } ?: artistId,
                        fallbackTargetUserId = matchedItem?.targetUserId.orEmpty()
                    )
                }.getOrDefault(false)
                if (ok) {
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
                val ok = runCatching { VipManager.music.followArtist(artistId) }.getOrDefault(false)
                if (ok) {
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

    internal fun loadMusicLibrary() {
        val userId = accountState.value.currentId
        val section = librarySection.value

        if (section == "最近") {
            _libraryLoading.value = true
            _libraryError.value = null
            musicLibraryJob?.cancel()
            musicLibraryJob = viewModelScope.launch {
                val localHistory = VipManager.history.get(userId)
                val cloudLatest = if (userId != null && accountState.value.auth == AuthState.READY) {
                    runCatching { VipManager.music.latestListenSongs(pageSize = 200) }.getOrDefault(emptyList())
                } else emptyList()

                val mergedHistory = if (cloudLatest.isNotEmpty()) {
                    deduplicateAndMergeSongs(localHistory + cloudLatest).also {
                        VipManager.history.saveAll(userId, it)
                    }
                } else {
                    deduplicateAndMergeSongs(localHistory)
                }
                _librarySongs.value = mergedHistory
                if (userId != null && accountState.value.auth == AuthState.READY) {
                    launch { ListeningGradeManager.syncGrade(forceRefresh = false) }
                    refreshPurchasedAssets()
                    launch {
                        val artists = runCatching { VipManager.music.followedArtists() }.getOrDefault(emptyList())
                        if (accounts.state.value.currentId == userId) {
                            _followedArtists.value = artists
                        }
                    }
                }
                _libraryLoading.value = false
            }
            return
        }

        _librarySongs.value = emptyList()
        if (userId == null || accountState.value.auth != AuthState.READY) {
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
                    _libraryLoading.value = true
                    _libraryError.value = null
                    try {
                        val infoDef = async { runCatching { VipManager.music.playlistInfo(targetPlaylistId) }.getOrNull() }
                        val songsDef = async { runCatching { VipManager.music.fetchPlaylistSongsAll(targetPlaylistId) }.getOrDefault(emptyList()) }
                        val extPlaylist = infoDef.await()
                        val trackList = songsDef.await()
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
                                trackCount = if (trackList.isNotEmpty()) trackList.size else pl.trackCount,
                                listCreateUserid = pl.listCreateUserid.ifBlank { parsedGuestGid?.ownerUid.orEmpty() },
                                listCreateListid = pl.listCreateListid.ifBlank { parsedGuestGid?.ownerListId.orEmpty() }
                            )
                        }
                        val updatedCloud = (latestCloudPlaylists.filterNot {
                            it.id == targetPlaylistId || it.id == resolvedPl.id || it.globalCollectionId == targetPlaylistId
                        } + resolvedPl)
                        publishCloudPlaylists(null, updatedCloud, persistToCache = false)
                        _librarySongs.value = trackList
                    } catch (e: Exception) {
                        _libraryError.value = e.message ?: "歌单加载失败"
                    } finally {
                        _libraryLoading.value = false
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
            _favoriteAlbums.value = emptyList()
            return
        }
        musicLibraryJob?.cancel()
        musicLibraryJob = viewModelScope.launch {
            _libraryLoading.value = true; _libraryError.value = null
            try {
                val targetPlaylistId: String? = if (section.startsWith("歌单:")) section.removePrefix("歌单:") else null
                val isPureLocalTarget = LocalPlaylistRepository.isPureLocalPlaylistId(targetPlaylistId)
                val extInfoDef: Deferred<Playlist?>? = if (targetPlaylistId != null && !isPureLocalTarget) {
                    async<Playlist?> { runCatching { VipManager.music.playlistInfo(targetPlaylistId) }.getOrNull() }
                } else null
                val cachedSpecialHint = if (targetPlaylistId != null && !isPureLocalTarget) {
                    VipManager.music.peekCollectedPlaylistMetaById(targetPlaylistId)?.specialId.orEmpty()
                } else ""
                val extSongsDef: Deferred<List<Song>>? = if (targetPlaylistId != null && !isPureLocalTarget) {
                    async<List<Song>> {
                        runCatching {
                            VipManager.music.fetchPlaylistSongsAll(
                                collectionId = targetPlaylistId,
                                specialIdHint = cachedSpecialHint
                            )
                        }.getOrDefault(emptyList())
                    }
                } else null

                val lists = VipManager.music.userPlaylists()
                if (accounts.state.value.currentId != userId) return@launch
                publishCloudPlaylists(userId, lists, persistToCache = true)
                val likedPl = lists.firstOrNull { it.isLiked }
                val likedTracks = if (likedPl != null) {
                    runCatching { VipManager.music.playlistSongs(likedPl) }.getOrDefault(_likedSongs.value)
                } else emptyList()
                _likedSongs.value = likedTracks
                if (likedTracks.isNotEmpty()) {
                    VipManager.discoverCache.saveLikedSongs(userId, likedTracks)
                }

                val selected = when (section) {
                    "我喜欢" -> likedPl
                    "我创建的歌单" -> null
                    "收藏的歌单" -> null
                    else -> targetPlaylistId?.let { id ->
                        lists.firstOrNull { (it.isCreatedByMe || it.isFavorite) && it.matchesIdentifier(id) }
                    }
                }
                when (section) {
                    "我创建的歌单", "收藏的歌单" -> _librarySongs.value = emptyList()
                    "我喜欢" -> _librarySongs.value = likedTracks
                    else -> {
                        if (isPureLocalTarget && targetPlaylistId != null) {
                            _librarySongs.value = VipManager.localPlaylists.getLocalPlaylistTracks(
                                playlistId = targetPlaylistId,
                                localMusicRepo = VipManager.localMusic
                            )
                        } else if (selected != null) {
                            val tracks = runCatching { VipManager.music.playlistSongs(selected) }.getOrDefault(emptyList())
                            val finalCloudTracks = tracks.ifEmpty { extSongsDef?.await().orEmpty() }
                            val mergedTracks = VipManager.localPlaylists.mergeCloudAndAttachedLocalTracks(
                                userId = userId,
                                playlist = selected,
                                cloudTracks = finalCloudTracks,
                                localMusicRepo = VipManager.localMusic
                            )
                            _librarySongs.value = mergedTracks
                            val extInfo = extInfoDef?.await()
                            val firstTrackCover = finalCloudTracks.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl.orEmpty()
                            val cloudCoverWasBlank = selected.coverUrl.isBlank() && extInfo?.coverUrl.isNullOrBlank()
                            val enriched = selected.copy(
                                description = selected.description.ifBlank { extInfo?.description.orEmpty() },
                                coverUrl = selected.coverUrl.ifBlank { extInfo?.coverUrl?.ifBlank { firstTrackCover } ?: firstTrackCover },
                                creatorName = selected.creatorName.ifBlank { extInfo?.creatorName.orEmpty() },
                                trackCount = if (finalCloudTracks.isNotEmpty()) finalCloudTracks.size else if (selected.trackCount > 0) selected.trackCount else (extInfo?.trackCount ?: 0)
                            )
                            VipManager.music.cacheCollectedPlaylistMeta(enriched)
                            val updatedCloud = latestCloudPlaylists.map { if (it.isSamePlaylistAs(selected)) enriched else it }
                            publishCloudPlaylists(userId, updatedCloud, persistToCache = true)
                            if (cloudCoverWasBlank && selected.isCreatedByMe && !selected.isPureLocalPlaylist && finalCloudTracks.isNotEmpty()) {
                                syncCloudPlaylistAutoCoverIfNeeded(
                                    uid = userId,
                                    targetPlaylist = selected,
                                    candidateSongs = finalCloudTracks,
                                    onlyWhenBlank = false
                                )
                            }
                        } else if (targetPlaylistId != null) {
                            val cachedMetaHint = VipManager.music.peekCollectedPlaylistMetaById(targetPlaylistId)
                            val extPlaylist = extInfoDef?.await()
                            val trackList = extSongsDef?.await().orEmpty()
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
                                    trackCount = if (trackList.isNotEmpty()) trackList.size else pl.trackCount,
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
                                            trackCount = if (resolvedPl.trackCount > 0) resolvedPl.trackCount else it.trackCount,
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
                            publishCloudPlaylists(userId, updatedCloud, persistToCache = false)
                            _librarySongs.value = trackList
                        }
                    }
                }
                scheduleStaggeredLibrarySilentPreload(userId, lists)
            } catch (e: Exception) {
                val hasCachedSnapshot = _playlists.value.isNotEmpty() || _librarySongs.value.isNotEmpty()
                if (accounts.state.value.currentId == userId && !hasCachedSnapshot) {
                    _libraryError.value = e.message ?: "音乐库加载失败"
                }
            } finally { if (accounts.state.value.currentId == userId) _libraryLoading.value = false }
        }
    }

    /**
     * 启动进入页面后错峰逐项静默加载「我的」其余子板块（听歌等级、关注歌手、已购资产、云端最近播放、自建/收藏歌单曲目），
     * 保证每次启动所有板块均完成最新刷新，且全程单并发 + 帧间让出，完全不影响启动速度与前台流畅度。
     */
    internal fun scheduleStaggeredLibrarySilentPreload(userId: String, playlists: List<Playlist>) {
        librarySilentPreloadJob?.cancel()
        librarySilentPreloadJob = viewModelScope.launch(Dispatchers.IO) {
            delay(450L)
            if (accounts.state.value.currentId != userId || accountState.value.auth != AuthState.READY) return@launch

            // 1. 静默同步听歌等级
            runCatching { ListeningGradeManager.syncGrade(forceRefresh = false) }
            delay(220L)
            if (accounts.state.value.currentId != userId) return@launch

            // 2. 静默刷新关注歌手列表
            val artists = runCatching { VipManager.music.followedArtists() }.getOrDefault(emptyList())
            if (accounts.state.value.currentId == userId) {
                _followedArtists.value = artists
            }
            delay(220L)
            if (accounts.state.value.currentId != userId) return@launch

            // 3. 静默刷新已购单曲与已购专辑
            refreshPurchasedAssets()
            delay(260L)
            if (accounts.state.value.currentId != userId) return@launch

            // 4. 静默刷新「最近播放」板块（合并本地与云端最新播放记录）
            runCatching {
                val localHistory = VipManager.history.get(userId)
                val cloudLatest = VipManager.music.latestListenSongs(pageSize = 200)
                if (cloudLatest.isNotEmpty() && accounts.state.value.currentId == userId) {
                    val merged = deduplicateAndMergeSongs(localHistory + cloudLatest)
                    VipManager.history.saveAll(userId, merged)
                    if (_librarySection.value == "最近") {
                        _librarySongs.value = merged
                    }
                }
            }
            delay(260L)

            // 5. 逐个静默预热用户前排自建/收藏歌单曲目，并为历史无封面的非自定义自建歌单自动回填并同步云端封面
            for (pl in playlists.filter { !it.isLiked }.take(6)) {
                if (accounts.state.value.currentId != userId) break
                runCatching {
                    val tracks = VipManager.music.playlistSongs(pl)
                    if (tracks.isNotEmpty() && accounts.state.value.currentId == userId) {
                        VipManager.discoverCache.savePlaylistSongs(pl.id, tracks, allowEmpty = false)
                        if (pl.isCreatedByMe && !pl.isPureLocalPlaylist && pl.coverUrl.isBlank()) {
                            syncCloudPlaylistAutoCoverIfNeeded(
                                uid = userId,
                                targetPlaylist = pl,
                                candidateSongs = tracks,
                                onlyWhenBlank = true
                            )
                        }
                    }
                }
                delay(240L)
            }
        }
    }

    fun refreshGradeInfo(onResult: ((Boolean, String) -> Unit)? = null) {
        if (accountState.value.auth != AuthState.READY) {
            onResult?.invoke(false, "请先登录酷狗账号")
            return
        }
        viewModelScope.launch {
            val result = ListeningGradeManager.syncGrade(forceRefresh = true)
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
    fun loadMoreCloudDisk() = loadMoreCloudDiskImpl()
    fun deleteCloudSong(item: CloudSongItem, onResult: (Boolean, String) -> Unit = { _, _ -> }) =
        deleteCloudSongImpl(item, onResult)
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
    fun loadListeningPreferenceAndBlacklist() = loadListeningPreferenceAndBlacklistImpl()
    fun updateListeningMode(mode: Int, onResult: (Boolean, String) -> Unit = { _, _ -> }) =
        updateListeningModeImpl(mode, onResult)
    fun blockSongInRecommendations(song: Song, onResult: (Boolean, String) -> Unit = { _, _ -> }) =
        blockSongInRecommendationsImpl(song, onResult)
    fun blockArtistInRecommendations(artistId: String, artistName: String, onResult: (Boolean, String) -> Unit = { _, _ -> }) =
        blockArtistInRecommendationsImpl(artistId, artistName, onResult)
    fun removeFromBlacklist(entry: BlacklistEntry, onResult: (Boolean, String) -> Unit = { _, _ -> }) =
        removeFromBlacklistImpl(entry, onResult)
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
