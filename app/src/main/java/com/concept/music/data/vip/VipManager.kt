package com.concept.music.data.vip

import android.content.Context
import com.concept.music.data.kugou.*
import com.concept.music.data.recommendation.PersonalRecommendationEngine
import com.concept.music.data.recommendation.PersonalTasteProfileRepository
import com.concept.music.data.recommendation.RecommendationPreferenceRepository
import com.concept.music.data.recommendation.SongTagMetadataCache
import com.concept.music.data.repository.DiscoverLocalCache
import com.concept.music.data.repository.LocalListenStatsRepository
import com.concept.music.data.repository.LocalMusicRepository
import com.concept.music.data.repository.LocalPlaylistRepository
import com.concept.music.data.repository.PlaybackHistoryRepository
import com.concept.music.data.repository.PlaylistCoverOverrideRepository
import com.concept.music.data.repository.RecognizeHistoryRepository
import com.concept.music.data.repository.SearchHistoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Application-scoped dependencies. Account actions are owned by LibraryViewModel. */
object VipManager {
    private val initScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    internal var appContext: Context? = null
        private set

    lateinit var accounts: AccountRepository; private set
    lateinit var auth: AuthRepository; private set
    lateinit var vip: VipRepository; private set
    lateinit var verification: VerificationCoordinator; private set
    lateinit var music: MusicApiRepository; private set
    lateinit var lyric: LyricRepository; private set
    lateinit var history: PlaybackHistoryRepository; private set
    private val fallbackInitLock = Any()
    // 惰性按需回退空实例：双检同步锁杜绝并发初始化产生双实例，同时保持 JVM 单测兼容
    @Volatile private var _listenStats: LocalListenStatsRepository? = null
    val listenStats: LocalListenStatsRepository
        get() = _listenStats ?: synchronized(fallbackInitLock) {
            _listenStats ?: LocalListenStatsRepository(null).also { _listenStats = it }
        }
    @Volatile private var _localMusic: LocalMusicRepository? = null
    val localMusic: LocalMusicRepository
        get() = _localMusic ?: synchronized(fallbackInitLock) {
            _localMusic ?: LocalMusicRepository(null).also { _localMusic = it }
        }
    @Volatile private var _localPlaylists: LocalPlaylistRepository? = null
    val localPlaylists: LocalPlaylistRepository
        get() = _localPlaylists ?: synchronized(fallbackInitLock) {
            _localPlaylists ?: LocalPlaylistRepository(null).also { _localPlaylists = it }
        }
    @Volatile private var _searchHistoryRepo: SearchHistoryRepository? = null
    val searchHistoryRepo: SearchHistoryRepository
        get() = _searchHistoryRepo ?: synchronized(fallbackInitLock) {
            _searchHistoryRepo ?: SearchHistoryRepository(null).also { _searchHistoryRepo = it }
        }
    @Volatile private var _recognizeHistoryRepo: RecognizeHistoryRepository? = null
    val recognizeHistoryRepo: RecognizeHistoryRepository
        get() = _recognizeHistoryRepo ?: synchronized(fallbackInitLock) {
            _recognizeHistoryRepo ?: RecognizeHistoryRepository(null).also { _recognizeHistoryRepo = it }
        }
    @Volatile private var _discoverCache: DiscoverLocalCache? = null
    val discoverCache: DiscoverLocalCache
        get() = _discoverCache ?: synchronized(fallbackInitLock) {
            _discoverCache ?: DiscoverLocalCache(null).also { _discoverCache = it }
        }
    @Volatile private var _playlistCoverOverrides: PlaylistCoverOverrideRepository? = null
    val playlistCoverOverrides: PlaylistCoverOverrideRepository
        get() = _playlistCoverOverrides ?: synchronized(fallbackInitLock) {
            _playlistCoverOverrides ?: PlaylistCoverOverrideRepository(null).also { _playlistCoverOverrides = it }
        }
    @Volatile private var _songTagCache: SongTagMetadataCache? = null
    val songTagCache: SongTagMetadataCache
        get() = _songTagCache ?: synchronized(fallbackInitLock) {
            _songTagCache ?: SongTagMetadataCache(null).also { _songTagCache = it }
        }
    @Volatile private var _recommendationPrefs: RecommendationPreferenceRepository? = null
    val recommendationPrefs: RecommendationPreferenceRepository
        get() = _recommendationPrefs ?: synchronized(fallbackInitLock) {
            _recommendationPrefs ?: RecommendationPreferenceRepository(null).also { _recommendationPrefs = it }
        }
    @Volatile private var _tasteProfile: PersonalTasteProfileRepository? = null
    val tasteProfile: PersonalTasteProfileRepository
        get() = _tasteProfile ?: synchronized(fallbackInitLock) {
            _tasteProfile ?: PersonalTasteProfileRepository(null).also { _tasteProfile = it }
        }
    @Volatile private var _recommendationEngine: PersonalRecommendationEngine? = null
    val recommendationEngine: PersonalRecommendationEngine
        get() = _recommendationEngine ?: synchronized(fallbackInitLock) {
            _recommendationEngine ?: PersonalRecommendationEngine().also { _recommendationEngine = it }
        }
    lateinit var device: () -> DeviceIdentity; private set

    @Synchronized
    fun initialize(context: Context) {
        if (::accounts.isInitialized) return
        val appCtx = context.applicationContext
        appContext = appCtx
        val store = EncryptedSessionStore(appCtx)
        val transport = DirectKugouTransport(store::device)
        device = store::device
        auth = AuthRepository(transport, store)
        accounts = AccountRepository(store, auth, transport)
        verification = VerificationCoordinator(transport, store::device)
        music = MusicApiRepository(transport, accounts, store::device).apply {
            ensureDfid = { auth.registerDevice(forceRefresh = false) }
        }
        vip = VipRepository(
            transport = transport,
            accounts = accounts,
            verification = verification,
            onVipActivated = {
                music.clearPlaybackCache()
                initScope.launch {
                    accounts.context()?.let { ctx ->
                        if (ctx.session.vipToken.isNullOrBlank()) {
                            suspendRunCatching { accounts.refreshSession(ctx, forceRefresh = true) }
                        }
                    }
                }
            }
        )
        lyric = LyricRepository(transport, store::device, diskCacheDir = java.io.File(appCtx.cacheDir, "lyric_cache_v1"))
        history = PlaybackHistoryRepository(appCtx)
        synchronized(fallbackInitLock) {
            _listenStats = LocalListenStatsRepository(appCtx)
            _localMusic = LocalMusicRepository(appCtx)
            _localPlaylists = LocalPlaylistRepository(appCtx)
            _searchHistoryRepo = SearchHistoryRepository(appCtx)
            _recognizeHistoryRepo = RecognizeHistoryRepository(appCtx)
            _discoverCache = DiscoverLocalCache(appCtx)
            _playlistCoverOverrides = PlaylistCoverOverrideRepository(appCtx)
            _songTagCache = SongTagMetadataCache(appCtx)
            _recommendationPrefs = RecommendationPreferenceRepository(appCtx)
            _tasteProfile = PersonalTasteProfileRepository(appCtx)
            _recommendationEngine = PersonalRecommendationEngine()
        }

        initScope.launch {
            val activeUid = suspendRunCatching { store.activeId() }.getOrNull()
            // 提前在后台线程预热播放器 SharedPreferences，消除 MusicPlayerViewModel 主线程首次读取阻塞
            launch { suspendRunCatching { appCtx.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE) } }
            // 最高优先级独立并发预热 KeyStore 加密会话并原子注入 AccountRepository.activeSnapshot，零阻塞主线程
            if (activeUid != null) {
                launch { suspendRunCatching { accounts.prewarmSession(activeUid) } }
            }
            // 在进程启动初期（系统图标动画尚未结束前）第一时间并发发起单飞 dfid 风控注册
            if (!store.isDfidRegistered() || store.device().dfid == "-") {
                launch { suspendRunCatching { auth.registerDevice(forceRefresh = false) } }
            }
            // 并行预热发现页首屏立即可见的 5 个轻量 SWR 缓存与推荐偏好（与 HomeViewModel 单飞共享锁，绝不重复反序列化）
            launch { suspendRunCatching { recommendationPrefs.activateUser(activeUid, isLoggedIn = !activeUid.isNullOrBlank()) } }
            launch { suspendRunCatching { discoverCache.getDailyRecommend(activeUid) } }
            launch { suspendRunCatching { discoverCache.getPersonalFm(activeUid) } }
            launch { suspendRunCatching { discoverCache.getNewSongs("CHINESE") } }
            launch { suspendRunCatching { discoverCache.getRanks() } }
            launch { suspendRunCatching { discoverCache.getFmChannels() } }
            // 听歌等级偏好错峰延后后台初始化，彻底避开冷启动首帧窗口
            launch {
                delay(650L)
                suspendRunCatching { ListeningGradeManager.initialize(appCtx) }
            }
        }
    }

    @Synchronized
    internal fun initializeForTest(
        accounts: AccountRepository,
        auth: AuthRepository,
        vip: VipRepository,
        verification: VerificationCoordinator,
        music: MusicApiRepository,
        lyric: LyricRepository,
        history: PlaybackHistoryRepository,
        device: () -> DeviceIdentity = { DeviceIdentity("00000000-0000-0000-0000-000000000000", "0", "Android") },
        listenStats: LocalListenStatsRepository = LocalListenStatsRepository(null),
        localPlaylists: LocalPlaylistRepository = LocalPlaylistRepository(null),
        songTagCache: SongTagMetadataCache = SongTagMetadataCache(null),
        recommendationPrefs: RecommendationPreferenceRepository = RecommendationPreferenceRepository(null),
        tasteProfile: PersonalTasteProfileRepository = PersonalTasteProfileRepository(null)
    ) {
        this.accounts = accounts
        this.auth = auth
        this.vip = vip
        this.verification = verification
        this.music = music
        this.lyric = lyric
        this.history = history
        synchronized(fallbackInitLock) {
            this._listenStats = listenStats
            this._localPlaylists = localPlaylists
            this._songTagCache = songTagCache
            this._recommendationPrefs = recommendationPrefs
            this._tasteProfile = tasteProfile
            this._recommendationEngine = PersonalRecommendationEngine()
        }
        this.device = device
    }

    /**
     * 供 `ConceptMusicApp.onTrimMemory` / `onLowMemory` 统一调用的纯内存裁剪入口：
     * - 绝不强制初始化尚未构建的懒仓库，也绝不删除任何磁盘缓存或用户持久化文件；
     * - `fullTrim = false`（如 `TRIM_MEMORY_UI_HIDDEN`）：仅释放非当前账号的内存统计/历史/画像副本；
     * - `fullTrim = true`（前台低内存或后台中/重度压力）：额外释放可从磁盘秒级恢复的 SWR 歌单/标签/歌词/元数据内存副本。
     */
    fun trimMemoryCaches(fullTrim: Boolean, isPlaybackActive: Boolean) {
        if (!::accounts.isInitialized) return
        val activeUid = runCatching { accounts.state.value.currentId }.getOrNull()
        runCatching {
            if (::history.isInitialized) {
                history.trimMemoryCaches(activeUserId = activeUid, keepActiveUser = !fullTrim || isPlaybackActive)
            }
        }
        runCatching {
            _listenStats?.trimMemoryCaches(activeUserId = activeUid, evictActiveIfClean = fullTrim && !isPlaybackActive)
        }
        runCatching {
            _tasteProfile?.trimMemoryCaches(activeUserId = activeUid)
        }
        if (fullTrim) {
            runCatching { _discoverCache?.trimMemoryCaches() }
            runCatching { _songTagCache?.trimMemoryCaches() }
            runCatching {
                if (::lyric.isInitialized) {
                    lyric.trimMemoryCaches(keepCacheKey = null)
                }
            }
            runCatching {
                if (::music.isInitialized) {
                    music.clearRuntimeMetadataCache()
                }
            }
        }
    }
}
