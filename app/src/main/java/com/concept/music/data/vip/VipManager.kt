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
    var listenStats: LocalListenStatsRepository = LocalListenStatsRepository(null); private set
    var localMusic: LocalMusicRepository = LocalMusicRepository(null); private set
    var localPlaylists: LocalPlaylistRepository = LocalPlaylistRepository(null); private set
    var searchHistoryRepo: SearchHistoryRepository = SearchHistoryRepository(null); private set
    var recognizeHistoryRepo: RecognizeHistoryRepository = RecognizeHistoryRepository(null); private set
    var discoverCache: DiscoverLocalCache = DiscoverLocalCache(null); private set
    var playlistCoverOverrides: PlaylistCoverOverrideRepository = PlaylistCoverOverrideRepository(null); private set
    var songTagCache: SongTagMetadataCache = SongTagMetadataCache(null); private set
    var recommendationPrefs: RecommendationPreferenceRepository = RecommendationPreferenceRepository(null); private set
    var tasteProfile: PersonalTasteProfileRepository = PersonalTasteProfileRepository(null); private set
    var recommendationEngine: PersonalRecommendationEngine = PersonalRecommendationEngine(); private set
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
                            runCatching { accounts.refreshSession(ctx) }
                        }
                    }
                }
            }
        )
        lyric = LyricRepository(transport, store::device)
        history = PlaybackHistoryRepository(appCtx)
        listenStats = LocalListenStatsRepository(appCtx)
        localMusic = LocalMusicRepository(appCtx)
        localPlaylists = LocalPlaylistRepository(appCtx)
        searchHistoryRepo = SearchHistoryRepository(appCtx)
        recognizeHistoryRepo = RecognizeHistoryRepository(appCtx)
        discoverCache = DiscoverLocalCache(appCtx)
        playlistCoverOverrides = PlaylistCoverOverrideRepository(appCtx)
        songTagCache = SongTagMetadataCache(appCtx)
        recommendationPrefs = RecommendationPreferenceRepository(appCtx)
        tasteProfile = PersonalTasteProfileRepository(appCtx)
        recommendationEngine = PersonalRecommendationEngine()
        ListeningGradeManager.initialize(appCtx)

        initScope.launch {
            // 在进程启动初期（系统图标动画尚未结束前）第一时间并发发起单飞 dfid 风控注册，并水合磁盘快照与 KeyStore 会话
            val dfidJob = if (!store.isDfidRegistered() || store.device().dfid == "-") {
                launch { runCatching { auth.registerDevice(forceRefresh = false) } }
            } else null
            val activeUid = runCatching { store.activeId() }.getOrNull()
            launch {
                runCatching {
                    recommendationPrefs.activateUser(activeUid, isLoggedIn = !activeUid.isNullOrBlank())
                    discoverCache.getDailyRecommend(activeUid)
                    discoverCache.getPersonalFm(activeUid)
                    discoverCache.getNewSongs("CHINESE")
                    discoverCache.getRanks()
                    discoverCache.getFmChannels()
                    discoverCache.getUserPlaylists(activeUid)
                    discoverCache.getLikedSongs(activeUid)
                }
            }
            runCatching {
                activeUid?.let { uid -> store.session(uid) }
            }
            dfidJob?.join()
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
        this.listenStats = listenStats
        this.localPlaylists = localPlaylists
        this.songTagCache = songTagCache
        this.recommendationPrefs = recommendationPrefs
        this.tasteProfile = tasteProfile
        this.recommendationEngine = PersonalRecommendationEngine()
        this.device = device
    }
}
