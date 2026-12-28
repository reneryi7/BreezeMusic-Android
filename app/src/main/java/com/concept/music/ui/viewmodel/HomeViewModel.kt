package com.concept.music.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.concept.music.data.kugou.AuthState
import com.concept.music.data.kugou.LocalBlacklistFilter
import com.concept.music.data.kugou.MAX_PAST_DAILY_HISTORY_DAYS
import com.concept.music.data.kugou.fetchDailyRecommendHistoryList
import com.concept.music.data.kugou.fetchDailyRecommendHistorySongs
import com.concept.music.data.kugou.sendPersonalFmFeedback
import com.concept.music.data.kugou.suspendRunCatching
import com.concept.music.data.kugou.today
import com.concept.music.data.model.BlacklistEntry
import com.concept.music.data.model.DailyHistoryEntry
import com.concept.music.data.model.FmChannel
import com.concept.music.data.model.PlaylistItem
import com.concept.music.data.model.RankItem
import com.concept.music.data.model.Song
import com.concept.music.data.recommendation.PersonalRecommendationEngine
import com.concept.music.data.recommendation.PersonalTasteProfileRepository
import com.concept.music.data.recommendation.RecommendationMode
import com.concept.music.data.repository.isSameMusicTrack
import com.concept.music.data.vip.VipManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * 猜你喜欢可撤销负反馈动作快照（支持单曲不感兴趣与少推该歌手两种粒度）
 */
data class PersonalFmDislikeUndoToken(
    val dislikedSong: Song,
    val isArtistDislike: Boolean,
    val targetArtistName: String = "",
    val targetArtistKey: String = "",
    val previousQueue: List<Song>,
    val previousIndex: Int,
    val isReducedLanguageProbe: Boolean = false
)

class HomeViewModel : ViewModel() {
    // 每日推荐（保持酷狗官方下发的完整 30 首原貌，与桌面端 BreezeMusic For Windows 完全一致；历史日推快照同样原貌留存）
    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val dailyRecommendSongs: StateFlow<List<Song>> = _songs.asStateFlow()

    private val _dailyRefreshing = MutableStateFlow(false)
    val dailyRefreshing: StateFlow<Boolean> = _dailyRefreshing.asStateFlow()

    // 历史每日推荐回溯（过去 6 天 + 今日 = 最近完整 7 天一周）
    private val _dailyHistoryEntries = MutableStateFlow<List<DailyHistoryEntry>>(emptyList())
    val dailyHistoryEntries: StateFlow<List<DailyHistoryEntry>> = _dailyHistoryEntries.asStateFlow()

    private val _selectedDailyHistory = MutableStateFlow<DailyHistoryEntry?>(null)
    val selectedDailyHistory: StateFlow<DailyHistoryEntry?> = _selectedDailyHistory.asStateFlow()

    private val _dailyHistorySongs = MutableStateFlow<List<Song>>(emptyList())
    val dailyHistorySongs: StateFlow<List<Song>> = _dailyHistorySongs.asStateFlow()

    private val _dailyHistoryLoading = MutableStateFlow(false)
    val dailyHistoryLoading: StateFlow<Boolean> = _dailyHistoryLoading.asStateFlow()

    // 猜你喜欢（端云混合推荐引擎：独立刷新、长期画像精排与偏好闭环）
    private val _personalFmSongs = MutableStateFlow<List<Song>>(emptyList())
    val personalFmSongs: StateFlow<List<Song>> = _personalFmSongs.asStateFlow()

    private val _personalFmReasons = MutableStateFlow<Map<String, String>>(emptyMap())
    val personalFmReasons: StateFlow<Map<String, String>> = _personalFmReasons.asStateFlow()

    private val _personalFmIndex = MutableStateFlow(0)
    val personalFmIndex: StateFlow<Int> = _personalFmIndex.asStateFlow()

    private val _personalFmRefreshing = MutableStateFlow(false)
    val personalFmRefreshing: StateFlow<Boolean> = _personalFmRefreshing.asStateFlow()

    // 推荐模式：0=默认平衡, 1=偏好熟悉, 2=更多尝鲜
    private val _fmSongPoolId = MutableStateFlow(0)
    val fmSongPoolId: StateFlow<Int> = _fmSongPoolId.asStateFlow()

    private var dailyHistoryJob: Job? = null
    private var dailyHistoryListJob: Job? = null
    private var fmPoolJob: Job? = null
    private var fmPreferenceSyncJob: Job? = null
    private var fmPrefAutoRefreshJob: Job? = null
    private var fmRefillJob: Job? = null
    private var fmTailSkipJob: Job? = null
    private var newSongJob: Job? = null
    private val fmDislikeJobs = ConcurrentHashMap<String, Job>()
    private val accountGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private val fmRefillLock = Any()
    private var fmRefillSeq: Long = 0L
    private var activeFmRefillToken: Long = 0L
    private val pendingFmRefillAppendedCallbacks = mutableListOf<(List<Song>) -> Unit>()
    private val pendingFmRefillFinishedCallbacks = mutableListOf<(List<Song>) -> Unit>()
    private var lastObservedPrefSignature: String = ""
    private var lastObservedContentPrefSignature: String = ""
    private var lastObservedTasteResetVersion: Long = 0L
    // 会话级已推送「猜你喜欢」曲目滚动去重池（双键：songKey + 归一化标题主歌手，切账号自动清空，保障连续刷新不重样）
    private val sessionShownFmLock = Any()
    private val sessionShownFmSongKeys = LinkedHashSet<String>(128)
    private val sessionShownFmTrackKeys = LinkedHashSet<String>(128)

    // 新歌速递（独立刷新边界）
    private val _selectedNewSongPeriod = MutableStateFlow("CHINESE")
    val selectedNewSongPeriod: StateFlow<String> = _selectedNewSongPeriod.asStateFlow()

    private val _currentNewSongs = MutableStateFlow<List<Song>>(emptyList())
    val currentNewSongs: StateFlow<List<Song>> = _currentNewSongs.asStateFlow()

    private val _newSongsLoading = MutableStateFlow(false)
    val newSongsLoading: StateFlow<Boolean> = _newSongsLoading.asStateFlow()

    private val newSongCache = ConcurrentHashMap<String, List<Song>>()
    private val rankSongsCache = ConcurrentHashMap<Int, List<Song>>()
    private val fmChannelSongsCache = ConcurrentHashMap<String, List<Song>>()
    private val refreshedRanksInSession = ConcurrentHashMap.newKeySet<Int>()
    private val refreshedFmChannelsInSession = ConcurrentHashMap.newKeySet<String>()

    companion object {
        private val ALL_NEW_SONG_PERIOD_KEYS = listOf("CHINESE", "WESTERN", "JPKR", "CANTON")
    }

    // 实时场景电台列表 (FM Channels)
    private val _fmChannels = MutableStateFlow<List<FmChannel>>(emptyList())
    val fmChannels: StateFlow<List<FmChannel>> = _fmChannels.asStateFlow()

    // 巅峰排行榜列表
    private val _ranks = MutableStateFlow<List<RankItem>>(emptyList())
    val ranks: StateFlow<List<RankItem>> = _ranks.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    val accountState = VipManager.accounts.state

    private var request: Job? = null
    private var silentPreloadJob: Job? = null
    private var stage2HydrationJob: Job? = null
    private var loadedUser: String? = "__UNINITIALIZED__"
    private var hasInitialLoaded: Boolean = false
    private var hasSyncedPrefsOnBoot: Boolean = false

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val initialUserId = accountState.value.currentId
            val initialLoggedIn = accountState.value.auth == AuthState.READY
            // 冷启动 0ms 先从磁盘水合持久化偏好与黑名单，彻底消除首屏模式竞态
            val hydratedPref = VipManager.recommendationPrefs.activateUser(initialUserId, isLoggedIn = initialLoggedIn)
            _fmSongPoolId.value = hydratedPref.mode.code
            val initPrefState = VipManager.recommendationPrefs.uiState.value
            lastObservedPrefSignature = buildPreferenceSignature(initPrefState)
            lastObservedContentPrefSignature = buildContentPreferenceSignature(initPrefState)
            lastObservedTasteResetVersion = VipManager.tasteProfile.resetVersion.value

            hydrateFromLocalCache(initialUserId, deferBelowFoldForFirstFrame = true)
            loadedUser = initialUserId
            val hasCachedAtBoot = hasAnyContentLoaded()
            val deferUntilRestoreFinishes = accountState.value.auth == AuthState.RESTORING && hasCachedAtBoot
            hasInitialLoaded = !deferUntilRestoreFinishes
            if (!deferUntilRestoreFinishes) {
                refresh(isBackgroundRevalidate = hasCachedAtBoot, allowWhileRestoring = true)
            }

            // 监听设置页/云端偏好变更，实时联动模式徽章与猜你喜欢曲池（不影响每日推荐官方完整 30 首）
            launch {
                VipManager.recommendationPrefs.uiState.collect { prefState ->
                    val currentUid = accountState.value.currentId
                    if (prefState.userId != currentUid) return@collect
                    val nextMode = prefState.preference.mode.code
                    val sig = buildPreferenceSignature(prefState)
                    val contentSig = buildContentPreferenceSignature(prefState)
                    val modeChanged = nextMode != _fmSongPoolId.value
                    val prefChanged = sig != lastObservedPrefSignature
                    val contentPrefChanged = contentSig != lastObservedContentPrefSignature
                    lastObservedPrefSignature = sig
                    lastObservedContentPrefSignature = contentSig
                    if (modeChanged) {
                        _fmSongPoolId.value = nextMode
                    }
                    if (prefChanged && hasInitialLoaded) {
                        applyPersonalFmBlacklistFilterOnly()
                        if (modeChanged) {
                            fmPrefAutoRefreshJob?.cancel()
                            refreshPersonalFm(force = true)
                        } else if (contentPrefChanged) {
                            // 语种/内容强度或偏好曲风变更后防抖 400ms 自动焕新「猜你喜欢」曲池，无需手动切模式
                            fmPrefAutoRefreshJob?.cancel()
                            fmPrefAutoRefreshJob = launch {
                                delay(400L)
                                if (accountState.value.currentId == currentUid) {
                                    refreshPersonalFm(force = true)
                                }
                            }
                        }
                    }
                }
            }

            // 监听设置页「重置日常听歌习惯记录」：立即清空旧种子与早期会话去重池，并按净空画像刷新一批全新不重样曲目
            launch {
                VipManager.tasteProfile.resetVersion.collect { ver ->
                    if (ver <= lastObservedTasteResetVersion) return@collect
                    lastObservedTasteResetVersion = ver
                    VipManager.music.clearUserTasteSeedsCache()
                    clearSessionShownFmHistory(keepSongs = _personalFmSongs.value)
                    if (hasInitialLoaded) {
                        fmPrefAutoRefreshJob?.cancel()
                        refreshPersonalFm(force = true)
                    }
                }
            }

            accountState.collect { state ->
                if (state.auth != AuthState.RESTORING) {
                    if (state.currentId != loadedUser || !hasInitialLoaded) {
                        val isAccountChanged = loadedUser != "__UNINITIALIZED__" && state.currentId != loadedUser
                        loadedUser = state.currentId
                        hasInitialLoaded = true
                        accountGeneration.incrementAndGet()
                        request?.cancel()
                        silentPreloadJob?.cancel()
                        stage2HydrationJob?.cancel()
                        dailyHistoryListJob?.cancel()
                        dailyHistoryJob?.cancel()
                        fmPoolJob?.cancel()
                        fmPreferenceSyncJob?.cancel()
                        fmPrefAutoRefreshJob?.cancel()
                        fmDislikeJobs.values.forEach { it.cancel() }
                        fmDislikeJobs.clear()
                        val orphanedFinishedCallbacks = synchronized(fmRefillLock) {
                            activeFmRefillToken = 0L
                            pendingFmRefillAppendedCallbacks.clear()
                            pendingFmRefillFinishedCallbacks.toList().also { pendingFmRefillFinishedCallbacks.clear() }
                        }
                        fmRefillJob?.cancel()
                        fmTailSkipJob?.cancel()
                        if (orphanedFinishedCallbacks.isNotEmpty()) {
                            withContext(Dispatchers.Main) {
                                orphanedFinishedCallbacks.forEach { cb -> runCatching { cb(emptyList()) } }
                            }
                        }
                        LocalBlacklistFilter.clear()
                        if (isAccountChanged) {
                            _songs.value = emptyList()
                            _personalFmSongs.value = emptyList()
                            _personalFmReasons.value = emptyMap()
                            _personalFmIndex.value = 0
                            _dailyRefreshing.value = false
                            _personalFmRefreshing.value = false
                            loadedDailyHistoryDay = null
                            clearSessionShownFmHistory()
                            clearDiscoverSessionCaches()
                        }
                        _selectedDailyHistory.value = null
                        _dailyHistoryEntries.value = emptyList()
                        _dailyHistorySongs.value = emptyList()
                        _dailyHistoryLoading.value = false
                        val userPref = VipManager.recommendationPrefs.activateUser(
                            state.currentId,
                            isLoggedIn = state.auth == AuthState.READY
                        )
                        _fmSongPoolId.value = userPref.mode.code
                        val activatedState = VipManager.recommendationPrefs.uiState.value
                        lastObservedPrefSignature = buildPreferenceSignature(activatedState)
                        lastObservedContentPrefSignature = buildContentPreferenceSignature(activatedState)
                        hydrateFromLocalCache(state.currentId)
                        if (state.auth == AuthState.READY) {
                            syncPersonalFmPreferenceAndBlacklistSilently(state.currentId)
                        }
                        refresh(
                            isBackgroundRevalidate = !isAccountChanged && hasAnyContentLoaded(),
                            allowWhileRestoring = false
                        )
                    } else if (state.auth == AuthState.READY && !hasSyncedPrefsOnBoot) {
                        hasSyncedPrefsOnBoot = true
                        syncPersonalFmPreferenceAndBlacklistSilently(state.currentId)
                    }
                }
            }
        }
    }

    private fun buildPreferenceSignature(state: com.concept.music.data.recommendation.RecommendationPreferenceUiState): String {
        val p = state.preference
        return "${p.mode.code}|${p.songLangWeights.toSortedMap()}|${p.enabledStyleIds.sorted()}|${p.inactiveSingers.sorted()}|${state.blacklistedSongs.size}|${state.blacklistedSingers.size}"
    }

    private fun buildContentPreferenceSignature(state: com.concept.music.data.recommendation.RecommendationPreferenceUiState): String {
        val p = state.preference
        return "${p.songLangWeights.toSortedMap()}|${p.enabledStyleIds.sorted()}"
    }

    private fun mergePersonalFmReasons(songs: List<Song>, replaceAll: Boolean = false) {
        val fresh = VipManager.recommendationEngine.snapshotReasonsFor(songs)
        if (replaceAll) {
            _personalFmReasons.value = fresh
        } else if (fresh.isNotEmpty()) {
            val merged = LinkedHashMap<String, String>(_personalFmReasons.value.size + fresh.size)
            merged.putAll(_personalFmReasons.value)
            merged.putAll(fresh)
            if (merged.size > 200) {
                val trim = merged.entries.toList().takeLast(200)
                val bounded = LinkedHashMap<String, String>(trim.size)
                trim.forEach { bounded[it.key] = it.value }
                _personalFmReasons.value = bounded
            } else {
                _personalFmReasons.value = merged
            }
        }
    }

    private fun markFmTrackExposedAsync(userId: String?, song: Song?) {
        if (song == null) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { VipManager.tasteProfile.markSingleTrackExposed(userId, song) }
        }
    }

    private fun syncPersonalFmPreferenceAndBlacklistSilently(expectedUserId: String?) {
        fmPreferenceSyncJob?.cancel()
        fmPreferenceSyncJob = viewModelScope.launch(Dispatchers.IO) {
            delay(450L)
            if (accountState.value.currentId != expectedUserId || accountState.value.auth != AuthState.READY) {
                return@launch
            }
            val (syncedOk, changed) = suspendRunCatching {
                VipManager.recommendationPrefs.syncFromCloud(expectedUserId, VipManager.music)
            }.getOrDefault(false to false)
            if (syncedOk && accountState.value.currentId == expectedUserId) {
                val latestMode = VipManager.recommendationPrefs.currentPreference(expectedUserId).mode.code
                val modeChanged = latestMode != _fmSongPoolId.value
                _fmSongPoolId.value = latestMode
                if (changed || modeChanged) {
                    applyPersonalFmBlacklistFilterOnly()
                    refreshPersonalFm()
                }
            }
        }
    }

    private fun buildExcludeKeyPairs(songs: List<Song>): Pair<Set<String>, Set<String>> {
        if (songs.isEmpty()) return emptySet<String>() to emptySet()
        val sKeys = HashSet<String>(songs.size * 2)
        val tKeys = HashSet<String>(songs.size * 2)
        for (s in songs) {
            sKeys.add(PersonalTasteProfileRepository.normalizeSongKey(s))
            val tk = PersonalRecommendationEngine.normalizeTrackDedupeKey(s)
            if (tk.isNotEmpty()) tKeys.add(tk)
        }
        return sKeys to tKeys
    }

    private fun recordSessionShownFm(songs: List<Song>) {
        if (songs.isEmpty()) return
        val maxEntries = 320
        synchronized(sessionShownFmLock) {
            for (s in songs) {
                val sk = PersonalTasteProfileRepository.normalizeSongKey(s)
                sessionShownFmSongKeys.remove(sk)
                sessionShownFmSongKeys.add(sk)
                val tk = PersonalRecommendationEngine.normalizeTrackDedupeKey(s)
                if (tk.isNotEmpty()) {
                    sessionShownFmTrackKeys.remove(tk)
                    sessionShownFmTrackKeys.add(tk)
                }
            }
            while (sessionShownFmSongKeys.size > maxEntries) {
                val iter = sessionShownFmSongKeys.iterator()
                if (iter.hasNext()) { iter.next(); iter.remove() } else break
            }
            while (sessionShownFmTrackKeys.size > maxEntries) {
                val iter = sessionShownFmTrackKeys.iterator()
                if (iter.hasNext()) { iter.next(); iter.remove() } else break
            }
        }
    }

    private fun snapshotSessionShownFm(): Pair<Set<String>, Set<String>> = synchronized(sessionShownFmLock) {
        HashSet(sessionShownFmSongKeys) to HashSet(sessionShownFmTrackKeys)
    }

    private fun clearSessionShownFmHistory(keepSongs: List<Song> = emptyList()) {
        synchronized(sessionShownFmLock) {
            sessionShownFmSongKeys.clear()
            sessionShownFmTrackKeys.clear()
        }
        if (keepSongs.isNotEmpty()) {
            recordSessionShownFm(keepSongs)
        }
    }

    private fun filterFallbackFmSongs(
        raw: List<Song>,
        userId: String?,
        hardExcludeSongs: List<Song>,
        hardExcludeSongKeys: Set<String>,
        hardExcludeTrackKeys: Set<String>
    ): List<Song> {
        if (raw.isEmpty()) return emptyList()
        val pref = VipManager.recommendationPrefs.currentPreference(userId)
        val seenKeys = HashSet<String>(raw.size * 2)
        val seenTrackKeys = HashSet<String>(raw.size * 2)
        return raw.filter { s ->
            if (PersonalRecommendationEngine.isUnplayableCandidate(s)) return@filter false
            if (VipManager.recommendationPrefs.isHardBlocked(s, VipManager.songTagCache.resolveFast(s), pref)) return@filter false
            val sk = PersonalTasteProfileRepository.normalizeSongKey(s)
            if (sk in hardExcludeSongKeys || !seenKeys.add(sk)) return@filter false
            val tk = PersonalRecommendationEngine.normalizeTrackDedupeKey(s)
            if (tk.isNotEmpty() && (tk in hardExcludeTrackKeys || !seenTrackKeys.add(tk))) return@filter false
            if (hardExcludeSongs.any { isSameMusicTrack(it, s) }) return@filter false
            true
        }
    }

    private suspend fun fetchPersonalizedFmBatch(
        userId: String?,
        modeCode: Int,
        size: Int = 20,
        extraExcludeKeys: Set<String> = emptySet(),
        extraExcludeTrackKeys: Set<String> = emptySet(),
        sessionExcludeKeys: Set<String> = emptySet(),
        sessionExcludeTrackKeys: Set<String> = emptySet(),
        hardExcludeSongs: List<Song> = emptyList(),
        contextAnchorSong: Song? = null,
        markShownImmediately: Boolean = false
    ): List<Song> {
        val mode = RecommendationMode.fromCode(modeCode)
        val liked = VipManager.discoverCache.getLikedSongs(userId)
        val recent = VipManager.history.get(userId)
        val (sessKeys, sessTrackKeys) = if (sessionExcludeKeys.isEmpty() && sessionExcludeTrackKeys.isEmpty()) {
            snapshotSessionShownFm()
        } else {
            sessionExcludeKeys to sessionExcludeTrackKeys
        }
        val result = suspendRunCatching {
            VipManager.recommendationEngine.recommendPersonalFm(
                userId = userId,
                mode = mode,
                size = size,
                musicRepo = VipManager.music,
                preferenceRepo = VipManager.recommendationPrefs,
                tasteProfileRepo = VipManager.tasteProfile,
                tagCache = VipManager.songTagCache,
                listenStats = VipManager.listenStats,
                likedSongs = liked,
                recentHistory = recent,
                extraExcludeKeys = extraExcludeKeys,
                extraExcludeTrackKeys = extraExcludeTrackKeys,
                sessionExcludeKeys = sessKeys,
                sessionExcludeTrackKeys = sessTrackKeys,
                contextAnchorSong = contextAnchorSong,
                markShownImmediately = markShownImmediately
            )
        }.getOrDefault(emptyList()).ifEmpty {
            val fallbackRaw = suspendRunCatching {
                VipManager.music.personalFm(size = size, poolId = mode.code)
            }.getOrDefault(emptyList())
            filterFallbackFmSongs(
                raw = fallbackRaw,
                userId = userId,
                hardExcludeSongs = hardExcludeSongs,
                hardExcludeSongKeys = extraExcludeKeys,
                hardExcludeTrackKeys = extraExcludeTrackKeys
            )
        }
        return result
    }

    private fun hasAnyContentLoaded(): Boolean {
        return _songs.value.isNotEmpty() ||
            _personalFmSongs.value.isNotEmpty() ||
            _currentNewSongs.value.isNotEmpty() ||
            _ranks.value.isNotEmpty()
    }

    private suspend fun awaitFirstFrameRenderedOrTimeout(timeoutMs: Long = 550L) {
        val done = CompletableDeferred<Unit>()
        val scheduled = runCatching {
            val mainLooper = android.os.Looper.getMainLooper() ?: return
            val mainHandler = android.os.Handler(mainLooper)
            mainHandler.post {
                runCatching {
                    android.view.Choreographer.getInstance().postFrameCallback {
                        // Choreographer CALLBACK_ANIMATION 运行在同帧 CALLBACK_TRAVERSAL 之前；
                        // 在此投递主线程消息可确保在首帧 measure/layout/draw/SyncQueued 完整提交后再无缝衔接第 2 帧水合。
                        mainHandler.post { done.complete(Unit) }
                    }
                }.onFailure { done.complete(Unit) }
            }
            true
        }.getOrDefault(false)
        if (!scheduled) return
        withTimeoutOrNull(timeoutMs) { done.await() }
    }

    private suspend fun hydrateFromLocalCache(
        userId: String?,
        deferBelowFoldForFirstFrame: Boolean = false
    ) {
        val cache = VipManager.discoverCache
        val activePeriod = _selectedNewSongPeriod.value
        val expectedGen = accountGeneration.get()
        // 仅并行读取发现页首屏立即可见的 5 组核心 SWR 缓存（与 VipManager 单飞共享锁，绝不重复反序列化）；
        // 其余 3 个非当前新歌语种、榜单完整曲目 (rank_songs_8888.json 等数百 KB) 及电台曲目改为点击按需秒读，彻底消除冷启动离屏磁盘风暴。
        val activeNewSongsDeferred = viewModelScope.async(Dispatchers.IO) { cache.getNewSongs(activePeriod) }
        val ranksDeferred = viewModelScope.async(Dispatchers.IO) { cache.getRanks() }
        val channelsDeferred = viewModelScope.async(Dispatchers.IO) { cache.getFmChannels() }

        val (cachedDaily, cachedFm) = coroutineScope {
            val dailyDeferred = async { cache.getDailyRecommend(userId) }
            val fmDeferred = async { cache.getPersonalFm(userId) }
            dailyDeferred.await() to fmDeferred.await()
        }

        // Stage 1 (0ms，首帧绘制前立即推送)：首屏 Hero 区（每日推荐 + 私人随心听 FM）直接满数据渲染，首帧即呈真实内容
        if (cachedDaily.isNotEmpty()) {
            _songs.value = cachedDaily
        }

        if (cachedFm.isNotEmpty()) {
            val pref = VipManager.recommendationPrefs.currentPreference(userId)
            val quickFilteredFm = if (pref.blockedCodes().isEmpty()) {
                val emptyMeta = com.concept.music.data.recommendation.SongTagMeta()
                cachedFm.filterNot { s ->
                    VipManager.recommendationPrefs.isHardBlocked(s, emptyMeta, pref)
                }
            } else {
                // 存在语种/内容硬屏蔽时先走零盘读快路径，同时后台异步预热 700KB+ song_tag_meta_cache_v1.json
                VipManager.songTagCache.prewarmDiskCacheAsync()
                cachedFm.filterNot { s ->
                    VipManager.recommendationPrefs.isHardBlocked(
                        s,
                        VipManager.songTagCache.resolveFast(s, loadDiskIfNeeded = false),
                        pref
                    )
                }
            }
            _personalFmSongs.value = quickFilteredFm
            recordSessionShownFm(quickFilteredFm)
            VipManager.music.seedSeenPersonalFmHashes(quickFilteredFm.mapNotNull { it.hash.takeIf { h -> h.isNotBlank() } })
        }

        val hasStage1Hero = cachedDaily.isNotEmpty() || cachedFm.isNotEmpty()
        val publishStage2: suspend () -> Unit = {
            val cachedActiveNewSongs = activeNewSongsDeferred.await()
            val cachedRanks = ranksDeferred.await()
            val cachedChannels = channelsDeferred.await()
            if (accountGeneration.get() == expectedGen && accountState.value.currentId == userId) {
                if (cachedActiveNewSongs.isNotEmpty()) {
                    if (newSongCache[activePeriod].isNullOrEmpty()) {
                        newSongCache[activePeriod] = cachedActiveNewSongs
                    }
                    if (_currentNewSongs.value.isEmpty() && _selectedNewSongPeriod.value == activePeriod) {
                        _currentNewSongs.value = cachedActiveNewSongs
                    }
                }
                if (deferBelowFoldForFirstFrame && hasStage1Hero && VipManager.appContext != null) {
                    // 将完全处于折线下方的榜单与电台再错开 1 帧(16ms)，确保第 2 帧仅轻量淡入新歌速递不掉帧
                    delay(16L)
                }
                if (accountGeneration.get() == expectedGen && accountState.value.currentId == userId) {
                    if (_ranks.value.isEmpty() && cachedRanks.isNotEmpty()) {
                        val sanitizedRanks = cachedRanks.filterNot { item ->
                            com.concept.music.data.kugou.isExcludedNonPlayableRank(
                                rankId = item.rankId,
                                rankName = item.rankName
                            )
                        }
                        if (sanitizedRanks.isNotEmpty()) {
                            _ranks.value = sanitizedRanks
                        }
                    }
                    if (_fmChannels.value.isEmpty() && cachedChannels.isNotEmpty()) {
                        _fmChannels.value = cachedChannels
                    }
                }
            }
        }

        if (deferBelowFoldForFirstFrame && hasStage1Hero && VipManager.appContext != null) {
            // Stage 2 (首帧提交后的第 2 帧)：将下半屏新歌三行横流与折线下榜单/电台移出首帧 measure 关键路径，
            // 同时数据早已在后台 IO 解析完毕常驻内存，首帧落盘即以内置 200ms Crossfade 无缝呈现，实现 TTID 与 TTFD 双重极致提速
            stage2HydrationJob?.cancel()
            stage2HydrationJob = viewModelScope.launch(Dispatchers.IO) {
                awaitFirstFrameRenderedOrTimeout(timeoutMs = 550L)
                publishStage2()
            }
        } else {
            publishStage2()
        }
    }

    fun refresh(
        isBackgroundRevalidate: Boolean = false,
        allowWhileRestoring: Boolean = false,
        onFinished: (() -> Unit)? = null
    ) {
        request?.cancel()
        val authState = accountState.value.auth
        if (authState == AuthState.RESTORING && !allowWhileRestoring) {
            onFinished?.invoke()
            return
        }

        val currentUserId = accountState.value.currentId
        request = viewModelScope.launch(Dispatchers.IO) {
            if (!isBackgroundRevalidate) {
                _loading.value = true
            } else {
                // 已有本地缓存瞬间铺屏时，将后台静默更新错峰至 1.2s 后，避开首帧绘制、音频起播与首屏封面解码窗口
                delay(1_200L)
            }
            _error.value = null
            try {
                val dailyJob = launch {
                    val daily = runCatching { VipManager.music.dailyRecommend() }.getOrDefault(emptyList())
                    if (accountState.value.currentId == currentUserId && daily.isNotEmpty()) {
                        // 原始日推完整展示（与桌面端 BreezeMusic For Windows 保持 30 首完全一致），并存档供历史日推回溯
                        VipManager.discoverCache.saveDailyRecommend(currentUserId, daily)
                        val todayCompact = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).let { d ->
                            String.format(java.util.Locale.US, "%04d%02d%02d", d.year, d.monthValue, d.dayOfMonth)
                        }
                        VipManager.discoverCache.saveDailyRecommendHistorySnapshot(currentUserId, todayCompact, daily)
                        if (accountState.value.currentId == currentUserId && _songs.value != daily) {
                            _songs.value = daily
                        }
                    }
                }
                val fmJob = launch {
                    // 清缓存/下拉刷新快速微错峰(40ms)让各模块并发回包；后台静默更新将较重的个性化精排与 720KB 标签库延后至 1.8s 错峰，消除启动前 3s GC 尖峰
                    delay(if (isBackgroundRevalidate) 1_800L else 40L)
                    val activePool = _fmSongPoolId.value
                    val prevBatch = if (!isBackgroundRevalidate) _personalFmSongs.value else emptyList()
                    val (hardKeys, hardTrackKeys) = buildExcludeKeyPairs(prevBatch)
                    val fm = fetchPersonalizedFmBatch(
                        userId = currentUserId,
                        modeCode = activePool,
                        size = 20,
                        extraExcludeKeys = hardKeys,
                        extraExcludeTrackKeys = hardTrackKeys,
                        hardExcludeSongs = prevBatch
                    )
                    if (accountState.value.currentId == currentUserId && fm.isNotEmpty()) {
                        val wasEmpty = _personalFmSongs.value.isEmpty()
                        if (wasEmpty || !isBackgroundRevalidate) {
                            _personalFmSongs.value = fm
                            _personalFmIndex.value = 0
                            mergePersonalFmReasons(fm, replaceAll = true)
                            recordSessionShownFm(fm)
                            VipManager.tasteProfile.markSingleTrackExposed(currentUserId, fm.first())
                            VipManager.music.seedSeenPersonalFmHashes(fm.mapNotNull { it.hash.takeIf(String::isNotBlank) })
                        }
                        VipManager.discoverCache.savePersonalFm(currentUserId, fm)
                    }
                }
                val isCarFlavor = com.concept.music.BuildConfig.IS_CAR_FLAVOR
                val refreshNewSongJob = if (!isCarFlavor) {
                    launch {
                        delay(if (isBackgroundRevalidate) 1_200L else 80L)
                        val period = _selectedNewSongPeriod.value
                        if (_currentNewSongs.value.isEmpty()) {
                            _newSongsLoading.value = true
                        }
                        try {
                            val list = suspendRunCatching { VipManager.music.newSongExpress(periodKey = period) }.getOrDefault(emptyList())
                            if (accountState.value.currentId == currentUserId && list.isNotEmpty()) {
                                newSongCache[period] = list
                                VipManager.discoverCache.saveNewSongs(period, list)
                                if (_selectedNewSongPeriod.value == period && _currentNewSongs.value != list) {
                                    _currentNewSongs.value = list
                                }
                            }
                        } finally {
                            if (_selectedNewSongPeriod.value == period && newSongJob?.isActive != true) {
                                _newSongsLoading.value = false
                            }
                        }
                    }
                } else null
                val rankJob = launch {
                    if (isCarFlavor) delay(1_200L) else delay(if (isBackgroundRevalidate) 1_500L else 120L)
                    if (!isBackgroundRevalidate) {
                        refreshedRanksInSession.clear()
                        VipManager.music.invalidateRankLatestVol()
                    }
                    val rankList = suspendRunCatching { VipManager.music.rankList() }.getOrDefault(emptyList())
                    if (accountState.value.currentId == currentUserId && rankList.isNotEmpty()) {
                        if (_ranks.value != rankList) {
                            _ranks.value = rankList
                        }
                        VipManager.discoverCache.saveRanks(rankList)
                    }
                }
                val radioJob = launch {
                    if (isCarFlavor) delay(900L) else delay(if (isBackgroundRevalidate) 2_000L else 160L)
                    val radios = suspendRunCatching { VipManager.music.fmChannels() }.getOrDefault(emptyList())
                    if (accountState.value.currentId == currentUserId && radios.isNotEmpty()) {
                        if (_fmChannels.value != radios) {
                            _fmChannels.value = radios
                        }
                        VipManager.discoverCache.saveFmChannels(radios)
                    }
                }
                dailyJob.join()
                fmJob.join()
                refreshNewSongJob?.join()
                rankJob.join()
                radioJob.join()
                if (!isCarFlavor) {
                    scheduleStaggeredSilentPreload(currentUserId)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (accountState.value.currentId == currentUserId && !hasAnyContentLoaded()) {
                    _error.value = e.message ?: "发现页内容加载失败"
                }
            } finally {
                _loading.value = false
                if (onFinished != null) {
                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                        onFinished.invoke()
                    }
                }
            }
        }
    }

    fun refreshDailyRecommend(onLoaded: (List<Song>) -> Unit = {}) {
        if (_dailyRefreshing.value) return
        val currentUserId = accountState.value.currentId
        val gen = accountGeneration.get()
        viewModelScope.launch(Dispatchers.IO) {
            _dailyRefreshing.value = true
            try {
                val daily = suspendRunCatching { VipManager.music.dailyRecommend() }.getOrDefault(emptyList())
                if (daily.isNotEmpty() && accountState.value.currentId == currentUserId && accountGeneration.get() == gen) {
                    VipManager.discoverCache.saveDailyRecommend(currentUserId, daily)
                    val todayCompact = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).let { d ->
                        String.format(java.util.Locale.US, "%04d%02d%02d", d.year, d.monthValue, d.dayOfMonth)
                    }
                    VipManager.discoverCache.saveDailyRecommendHistorySnapshot(currentUserId, todayCompact, daily)
                    _songs.value = daily
                }
            } finally {
                _dailyRefreshing.value = false
            }
            if (accountState.value.currentId == currentUserId && accountGeneration.get() == gen) {
                withContext(Dispatchers.Main) {
                    onLoaded(_songs.value)
                }
            }
        }
    }

    /**
     * 刷新「猜你喜欢」曲池：通过端云混合引擎严格按当前模式（平衡 / 熟悉 / 尝鲜）、偏好约束与长期画像召回精排新曲
     */
    fun refreshPersonalFm(
        force: Boolean = false,
        onLoaded: (List<Song>) -> Unit = {}
    ) {
        if (!force && _personalFmRefreshing.value) return
        val currentUserId = accountState.value.currentId
        val activePool = _fmSongPoolId.value
        val previousBatch = _personalFmSongs.value
        recordSessionShownFm(previousBatch)
        val (hardExcludeKeys, hardExcludeTrackKeys) = buildExcludeKeyPairs(previousBatch)
        val (sessKeys, sessTrackKeys) = snapshotSessionShownFm()
        VipManager.music.seedSeenPersonalFmHashes(previousBatch.mapNotNull { it.hash.takeIf(String::isNotBlank) })
        fmPoolJob?.cancel()
        fmPoolJob = viewModelScope.launch(Dispatchers.IO) {
            val selfJob = coroutineContext[Job]
            _personalFmRefreshing.value = true
            try {
                val nextBatch = fetchPersonalizedFmBatch(
                    userId = currentUserId,
                    modeCode = activePool,
                    size = 20,
                    extraExcludeKeys = hardExcludeKeys,
                    extraExcludeTrackKeys = hardExcludeTrackKeys,
                    sessionExcludeKeys = sessKeys,
                    sessionExcludeTrackKeys = sessTrackKeys,
                    hardExcludeSongs = previousBatch,
                    markShownImmediately = false
                ).ifEmpty {
                    val fallbackPoolRaw = suspendRunCatching {
                        VipManager.music.sendPersonalFmFeedback(
                            action = "change_song_pool",
                            song = null,
                            songPoolId = activePool
                        )
                    }.getOrDefault(emptyList())
                    filterFallbackFmSongs(
                        raw = fallbackPoolRaw,
                        userId = currentUserId,
                        hardExcludeSongs = previousBatch,
                        hardExcludeSongKeys = hardExcludeKeys,
                        hardExcludeTrackKeys = hardExcludeTrackKeys
                    )
                }
                if (accountState.value.currentId == currentUserId && nextBatch.isNotEmpty()) {
                    _personalFmSongs.value = nextBatch
                    _personalFmIndex.value = 0
                    mergePersonalFmReasons(nextBatch, replaceAll = true)
                    recordSessionShownFm(nextBatch)
                    VipManager.tasteProfile.markSingleTrackExposed(currentUserId, nextBatch.first())
                    VipManager.music.seedSeenPersonalFmHashes(nextBatch.mapNotNull { it.hash.takeIf(String::isNotBlank) })
                    VipManager.discoverCache.savePersonalFm(currentUserId, nextBatch)
                }
            } finally {
                if (fmPoolJob === selfJob) {
                    _personalFmRefreshing.value = false
                }
            }
            withContext(Dispatchers.Main) {
                onLoaded(_personalFmSongs.value)
            }
        }
    }

    /**
     * 无限续播：当「猜你喜欢」播放队列剩余 <= 3 首或到达队尾时，静默按当前模式补拉 20 首去重新曲追加到队列末尾。
     * - 支持 `contextAnchorSong`（默认队列末首）增强续播上下文连贯性；
     * - 若已有进行中补拉任务，自动复用并挂载 `onAppended` / `onFinished`，保证队尾兜底永不假挂起超时；
     * - 无论成功追加、去重为空还是网络异常，最终均在 `Dispatchers.Main` 调用 `onFinished`。
     */
    fun refillMorePersonalFmSongs(
        existingQueue: List<Song>,
        contextAnchorSong: Song? = existingQueue.lastOrNull(),
        onAppended: (List<Song>) -> Unit = {},
        onFinished: ((List<Song>) -> Unit)? = null
    ) {
        val uid = accountState.value.currentId
        val activePool = _fmSongPoolId.value
        val combinedPool = existingQueue + _personalFmSongs.value
        recordSessionShownFm(combinedPool)
        val (excludeKeys, excludeTrackKeys) = buildExcludeKeyPairs(combinedPool)
        val (sessKeys, sessTrackKeys) = snapshotSessionShownFm()
        synchronized(fmRefillLock) {
            pendingFmRefillAppendedCallbacks.add(onAppended)
            if (onFinished != null) {
                pendingFmRefillFinishedCallbacks.add(onFinished)
            }
            if (activeFmRefillToken != 0L && fmRefillJob?.isActive == true) {
                return
            }
            val launchToken = ++fmRefillSeq
            activeFmRefillToken = launchToken
            VipManager.music.seedSeenPersonalFmHashes(combinedPool.mapNotNull { it.hash.takeIf(String::isNotBlank) })
            fmRefillJob = viewModelScope.launch(Dispatchers.IO) {
                var appendedResult: List<Song> = emptyList()
                try {
                    val fresh = fetchPersonalizedFmBatch(
                        userId = uid,
                        modeCode = activePool,
                        size = 20,
                        extraExcludeKeys = excludeKeys,
                        extraExcludeTrackKeys = excludeTrackKeys,
                        sessionExcludeKeys = sessKeys,
                        sessionExcludeTrackKeys = sessTrackKeys,
                        hardExcludeSongs = combinedPool,
                        contextAnchorSong = contextAnchorSong
                    )
                    if (fresh.isNotEmpty() && accountState.value.currentId == uid) {
                        val cur = _personalFmSongs.value
                        val curCombined = cur + existingQueue
                        val (curAndQueueKeys, curAndQueueTrackKeys) = buildExcludeKeyPairs(curCombined)
                        val uniqueNew = fresh.filterNot { s ->
                            val sk = PersonalTasteProfileRepository.normalizeSongKey(s)
                            val tk = PersonalRecommendationEngine.normalizeTrackDedupeKey(s)
                            sk in curAndQueueKeys ||
                                (tk.isNotEmpty() && tk in curAndQueueTrackKeys) ||
                                curCombined.any { isSameMusicTrack(it, s) }
                        }
                        if (uniqueNew.isNotEmpty()) {
                            val rawMerged = cur + uniqueNew
                            val maxRetained = 120
                            val dropCount = (rawMerged.size - maxRetained).coerceAtLeast(0)
                            val merged = if (dropCount > 0) rawMerged.drop(dropCount) else rawMerged
                            _personalFmSongs.value = merged
                            mergePersonalFmReasons(uniqueNew, replaceAll = false)
                            recordSessionShownFm(uniqueNew)
                            if (dropCount > 0) {
                                _personalFmIndex.value = (_personalFmIndex.value - dropCount).coerceIn(0, (merged.size - 1).coerceAtLeast(0))
                            }
                            VipManager.music.seedSeenPersonalFmHashes(uniqueNew.mapNotNull { it.hash.takeIf(String::isNotBlank) })
                            VipManager.discoverCache.savePersonalFm(uid, merged)
                            appendedResult = uniqueNew
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    appendedResult = emptyList()
                } finally {
                    val (appendedCallbacks, finishedCallbacks) = synchronized(fmRefillLock) {
                        if (activeFmRefillToken == launchToken) {
                            activeFmRefillToken = 0L
                            val a = pendingFmRefillAppendedCallbacks.toList()
                            val f = pendingFmRefillFinishedCallbacks.toList()
                            pendingFmRefillAppendedCallbacks.clear()
                            pendingFmRefillFinishedCallbacks.clear()
                            a to f
                        } else {
                            emptyList<(List<Song>) -> Unit>() to emptyList<(List<Song>) -> Unit>()
                        }
                    }
                    if (appendedCallbacks.isNotEmpty() || finishedCallbacks.isNotEmpty()) {
                        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                            if (appendedResult.isNotEmpty()) {
                                appendedCallbacks.forEach { cb -> runCatching { cb(appendedResult) } }
                            }
                            finishedCallbacks.forEach { cb -> runCatching { cb(appendedResult) } }
                        }
                    }
                }
            }
            if (fmRefillJob?.isCancelled == true && activeFmRefillToken == launchToken) {
                activeFmRefillToken = 0L
            }
        }
    }

    fun setPersonalFmIndex(index: Int) {
        val list = _personalFmSongs.value
        if (list.isNotEmpty()) {
            val safe = index.coerceIn(0, list.lastIndex)
            _personalFmIndex.value = safe
            markFmTrackExposedAsync(accountState.value.currentId, list.getOrNull(safe))
        }
    }

    fun skipToNextPersonalFm(
        autoAppendEnabled: Boolean = true,
        onPlay: (Song, List<Song>) -> Unit
    ) {
        val list = _personalFmSongs.value
        if (list.isEmpty()) {
            refreshPersonalFm { loaded ->
                if (loaded.isNotEmpty()) {
                    _personalFmIndex.value = 0
                    onPlay(loaded.first(), loaded)
                }
            }
            return
        }
        val nextIdx = _personalFmIndex.value + 1
        if (nextIdx < list.size) {
            _personalFmIndex.value = nextIdx
            markFmTrackExposedAsync(accountState.value.currentId, list[nextIdx])
            onPlay(list[nextIdx], list)
            if (autoAppendEnabled && list.size - 1 - nextIdx <= 3) {
                refillMorePersonalFmSongs(
                    existingQueue = list,
                    contextAnchorSong = list.lastOrNull()
                )
            }
        } else if (!autoAppendEnabled) {
            _personalFmIndex.value = 0
            onPlay(list.first(), list)
        } else {
            // 到达猜你喜欢队尾时改为去重增量追加而非整批覆写，保持 FM 队列血缘连续与去重池同步
            val uid = accountState.value.currentId
            val activePool = _fmSongPoolId.value
            recordSessionShownFm(list)
            val (excludeKeys, excludeTrackKeys) = buildExcludeKeyPairs(list)
            val (sessKeys, sessTrackKeys) = snapshotSessionShownFm()
            VipManager.music.seedSeenPersonalFmHashes(list.mapNotNull { it.hash.takeIf(String::isNotBlank) })
            fmTailSkipJob?.cancel()
            fmTailSkipJob = viewModelScope.launch(Dispatchers.IO) {
                val selfJob = coroutineContext[Job]
                _personalFmRefreshing.value = true
                var playTarget: Pair<Song, List<Song>>? = null
                try {
                    val fresh = fetchPersonalizedFmBatch(
                        userId = uid,
                        modeCode = activePool,
                        size = 20,
                        extraExcludeKeys = excludeKeys,
                        extraExcludeTrackKeys = excludeTrackKeys,
                        sessionExcludeKeys = sessKeys,
                        sessionExcludeTrackKeys = sessTrackKeys,
                        hardExcludeSongs = list,
                        contextAnchorSong = list.lastOrNull()
                    )
                    if (accountState.value.currentId == uid) {
                        val cur = _personalFmSongs.value
                        val (curKeys, curTrackKeys) = buildExcludeKeyPairs(cur)
                        val uniqueNew = fresh.filterNot { s ->
                            val sk = PersonalTasteProfileRepository.normalizeSongKey(s)
                            val tk = PersonalRecommendationEngine.normalizeTrackDedupeKey(s)
                            sk in curKeys || (tk.isNotEmpty() && tk in curTrackKeys) || cur.any { isSameMusicTrack(it, s) }
                        }
                        if (uniqueNew.isNotEmpty()) {
                            val rawMerged = cur + uniqueNew
                            val maxRetained = 120
                            val dropCount = (rawMerged.size - maxRetained).coerceAtLeast(0)
                            val merged = if (dropCount > 0) rawMerged.drop(dropCount) else rawMerged
                            val nextSong = uniqueNew.first()
                            val newIdx = merged.indexOfFirst { it.id == nextSong.id }.coerceAtLeast(0)
                            _personalFmSongs.value = merged
                            _personalFmIndex.value = newIdx
                            mergePersonalFmReasons(uniqueNew, replaceAll = false)
                            recordSessionShownFm(uniqueNew)
                            VipManager.music.seedSeenPersonalFmHashes(uniqueNew.mapNotNull { it.hash.takeIf(String::isNotBlank) })
                            VipManager.discoverCache.savePersonalFm(uid, merged)
                            playTarget = nextSong to merged
                        }
                    }
                } finally {
                    if (fmTailSkipJob === selfJob) {
                        _personalFmRefreshing.value = false
                    }
                }
                val resolved = playTarget
                if (resolved != null) {
                    withContext(Dispatchers.Main) {
                        onPlay(resolved.first, resolved.second)
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        refreshPersonalFm { loaded ->
                            if (loaded.isNotEmpty()) {
                                _personalFmIndex.value = 0
                                onPlay(loaded.first(), loaded)
                            }
                        }
                    }
                }
            }
        }
    }

    fun peekCachedNewSongs(periodKey: String): List<Song> {
        newSongCache[periodKey]?.let { if (it.isNotEmpty()) return it }
        return VipManager.discoverCache.getNewSongs(periodKey).also {
            if (it.isNotEmpty()) newSongCache[periodKey] = it
        }
    }

    fun selectNewSongPeriod(periodKey: String, forceRefresh: Boolean = false) {
        _selectedNewSongPeriod.value = periodKey
        newSongJob?.cancel()
        val cached = newSongCache[periodKey] ?: VipManager.discoverCache.getNewSongs(periodKey).also {
            if (it.isNotEmpty()) newSongCache[periodKey] = it
        }
        if (!cached.isNullOrEmpty()) {
            _currentNewSongs.value = cached
            if (!forceRefresh) {
                _newSongsLoading.value = false
                return
            }
        } else {
            _currentNewSongs.value = emptyList()
        }
        newSongJob = viewModelScope.launch(Dispatchers.IO) {
            val selfJob = coroutineContext[Job]
            if (_currentNewSongs.value.isEmpty() || forceRefresh) {
                _newSongsLoading.value = true
            }
            try {
                val list = suspendRunCatching { VipManager.music.newSongExpress(periodKey = periodKey) }.getOrDefault(emptyList())
                if (list.isNotEmpty()) {
                    newSongCache[periodKey] = list
                    VipManager.discoverCache.saveNewSongs(periodKey, list)
                    if (_selectedNewSongPeriod.value == periodKey) {
                        _currentNewSongs.value = list
                    }
                }
            } finally {
                if (newSongJob === selfJob || _selectedNewSongPeriod.value == periodKey) {
                    _newSongsLoading.value = false
                }
            }
        }
    }

    private fun scheduleStaggeredSilentPreload(expectedUserId: String?) {
        silentPreloadJob?.cancel()
        silentPreloadJob = viewModelScope.launch(Dispatchers.IO) {
            // 大幅后移并极度克制静默预热：仅在首屏稳态 4.5s 后轻量补齐前 3 个榜单的 Top3 预览曲目（pageSize=20），
            // 其余新歌语种与电台曲目改为用户点击时按需秒拉，彻底终结冷启动后 10~15 秒内 450MB 堆垃圾与连续 GC 停顿！
            delay(4_500L)
            if (accountState.value.currentId != expectedUserId) return@launch

            val ranksNeedingPreview = _ranks.value
                .take(4)
                .filter { it.topSongsPreview.isEmpty() || it.coverUrl.isBlank() || it.coverUrl.contains("20210729") }
                .take(3)
            val rankUpdates = HashMap<Int, Pair<List<String>, String>>()
            for (rank in ranksNeedingPreview) {
                if (accountState.value.currentId != expectedUserId) return@launch
                val rankSongs = runCatching {
                    VipManager.music.rankSongs(rank.rankId, page = 1, pageSize = 20)
                }.getOrDefault(emptyList())
                if (rankSongs.isNotEmpty() && accountState.value.currentId == expectedUserId) {
                    if (rankSongsCache[rank.rankId].isNullOrEmpty()) {
                        rankSongsCache[rank.rankId] = rankSongs
                    }
                    val previewLines = rankSongs.take(3).mapIndexed { i, s -> "${i + 1}. ${s.title} - ${s.artist}" }
                    val liveCover = rankSongs.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl.orEmpty()
                    rankUpdates[rank.rankId] = previewLines to liveCover
                }
                delay(450L)
            }
            if (rankUpdates.isNotEmpty() && accountState.value.currentId == expectedUserId) {
                val updatedList = _ranks.value.map { item ->
                    val upd = rankUpdates[item.rankId] ?: return@map item
                    val (previewLines, liveCover) = upd
                    item.copy(
                        topSongsPreview = if (previewLines.isNotEmpty()) previewLines else item.topSongsPreview,
                        coverUrl = if (liveCover.isNotBlank() && (item.coverUrl.isBlank() || item.coverUrl.contains("20210729"))) liveCover else item.coverUrl
                    )
                }
                if (_ranks.value != updatedList) {
                    _ranks.value = updatedList
                    VipManager.discoverCache.saveRanks(updatedList)
                }
            }
        }
    }

    fun getCachedFmChannelSongs(channelId: String): List<Song> {
        val (savedCursor, savedSeenKeys) = VipManager.discoverCache.getFmChannelRotationState(channelId)
        if (savedCursor > 0 || savedSeenKeys.isNotEmpty()) {
            VipManager.music.seedFmChannelRotationState(channelId, savedCursor, savedSeenKeys)
        }
        return fmChannelSongsCache[channelId]?.takeIf { it.isNotEmpty() }
            ?: VipManager.discoverCache.getFmChannelSongs(channelId).also { diskSongs ->
                if (diskSongs.isNotEmpty()) {
                    fmChannelSongsCache[channelId] = diskSongs
                    VipManager.music.seedSeenFmChannelSongs(channelId, diskSongs)
                }
            }
    }

    suspend fun getFmChannelSongs(
        channelId: String,
        size: Int = 20,
        forceNextBatch: Boolean = true,
        excludeSongs: List<Song> = emptyList()
    ): List<Song> = withContext(Dispatchers.IO) {
        val (savedCursor, savedSeenKeys) = VipManager.discoverCache.getFmChannelRotationState(channelId)
        if (savedCursor > 0 || savedSeenKeys.isNotEmpty()) {
            VipManager.music.seedFmChannelRotationState(channelId, savedCursor, savedSeenKeys)
        }
        if (!forceNextBatch && excludeSongs.isEmpty() && refreshedFmChannelsInSession.contains(channelId)) {
            val cached = getCachedFmChannelSongs(channelId)
            if (cached.isNotEmpty()) return@withContext cached
        }
        val fresh = VipManager.music.fmSongs(
            channelId = channelId,
            size = size,
            forceNextBatch = forceNextBatch,
            excludeSongs = excludeSongs
        )
        if (fresh.isNotEmpty()) {
            fmChannelSongsCache[channelId] = fresh
            refreshedFmChannelsInSession.add(channelId)
            VipManager.discoverCache.saveFmChannelSongs(channelId, fresh)
            val (nextCursor, nextSeenKeys) = VipManager.music.exportFmChannelRotationState(channelId)
            VipManager.discoverCache.saveFmChannelRotationState(channelId, nextCursor, nextSeenKeys)
        }
        fresh
    }

    private val rankVolumesCache = com.concept.music.util.BoundedLruCache<Int, List<com.concept.music.data.model.RankVolumeYearGroup>>(32)
    private val rankVolumeSongsCache = com.concept.music.util.BoundedLruCache<String, List<Song>>(24)

    fun getCachedRankSongs(rankId: Int): List<Song> {
        return rankSongsCache[rankId]?.takeIf { it.isNotEmpty() }
            ?: VipManager.discoverCache.getRankSongs(rankId)
    }

    fun getCachedRankTrends(rankId: Int, volId: Int = 0): Map<String, com.concept.music.data.model.RankSongTrend> {
        return VipManager.music.cachedRankSongTrends(rankId, volId)
    }

    suspend fun getRankVolumes(rankId: Int, apiRankType: Int? = null): List<com.concept.music.data.model.RankVolumeYearGroup> =
        withContext(Dispatchers.IO) {
            rankVolumesCache[rankId]?.takeIf { it.isNotEmpty() }?.let { return@withContext it }
            val fetched = if (apiRankType != null && apiRankType > 0) {
                VipManager.music.rankVolumes(rankId, apiRankType)
            } else {
                VipManager.music.rankVolumes(rankId)
            }
            if (fetched.isNotEmpty()) {
                rankVolumesCache.put(rankId, fetched)
            }
            fetched
        }

    suspend fun getRankSongs(rankId: Int): List<Song> = withContext(Dispatchers.IO) {
        val list = VipManager.music.rankSongs(rankId, page = 1, pageSize = 100)
        if (list.isNotEmpty()) {
            // 仅缓存首页快捷播放结果，不标记为已拉取全量（避免 TOP500 / 300 首榜进入详情页被截断为 100 首）
            val existing = rankSongsCache[rankId]
            if (existing == null || existing.size <= list.size) {
                rankSongsCache[rankId] = list
                VipManager.discoverCache.saveRankSongs(rankId, list)
            }
        }
        list
    }

    suspend fun getRankSongsAll(
        rankId: Int,
        maxSongs: Int = 500,
        volId: Int? = null,
        apiRankType: Int? = null,
        forceRefresh: Boolean = false,
        onProgress: ((List<Song>) -> Unit)? = null
    ): List<Song> = withContext(Dispatchers.IO) {
        if (forceRefresh && (volId == null || volId <= 0)) {
            VipManager.music.invalidateRankLatestVol(rankId)
        }
        if (volId != null && volId > 0) {
            val volKey = "${rankId}_$volId"
            if (!forceRefresh) {
                rankVolumeSongsCache[volKey]?.takeIf { it.isNotEmpty() }?.let { cached ->
                    onProgress?.invoke(cached)
                    return@withContext cached
                }
            }
            val list = VipManager.music.rankSongsAll(
                rankId = rankId,
                maxSongs = maxSongs,
                pageSize = 100,
                volId = volId,
                apiRankType = apiRankType,
                onProgress = onProgress
            )
            if (list.isNotEmpty()) {
                rankVolumeSongsCache.put(volKey, list)
            }
            return@withContext list
        }
        if (!forceRefresh && refreshedRanksInSession.contains(rankId)) {
            val cached = rankSongsCache[rankId]
            if (!cached.isNullOrEmpty()) {
                return@withContext cached
            }
        }
        val list = VipManager.music.rankSongsAll(
            rankId = rankId,
            maxSongs = maxSongs,
            pageSize = 100,
            apiRankType = apiRankType,
            onProgress = onProgress
        )
        if (list.isNotEmpty()) {
            rankSongsCache[rankId] = list
            refreshedRanksInSession.add(rankId)
            VipManager.discoverCache.saveRankSongs(rankId, list)
        }
        list
    }

    /**
     * 猜你喜欢黑名单与硬屏蔽同步过滤（立即从待播池移除命中项）
     */
    fun applyPersonalFmBlacklistFilterOnly() {
        val uid = accountState.value.currentId
        val pref = VipManager.recommendationPrefs.currentPreference(uid)
        val curFm = _personalFmSongs.value
        val nextFm = curFm.filterNot { song ->
            VipManager.recommendationPrefs.isHardBlocked(song, VipManager.songTagCache.resolveFast(song), pref)
        }
        if (nextFm.size != curFm.size) {
            _personalFmSongs.value = nextFm
            _personalFmIndex.value = _personalFmIndex.value.coerceIn(0, (nextFm.size - 1).coerceAtLeast(0))
            VipManager.discoverCache.savePersonalFm(uid, nextFm)
        }
    }

    private var loadedDailyHistoryDay: String? = null

    /**
     * 加载真实历史每日推荐日期列表（过去最多 6 天 + 今日 = 完整 7 天，仅返回服务端真实批次与本机已存档的过去日推，绝不伪造无数据日期）
     */
    fun loadDailyHistoryList(force: Boolean = false) {
        val todayKey = today()
        val dayRolledOver = loadedDailyHistoryDay != null && loadedDailyHistoryDay != todayKey
        if (!force && !dayRolledOver && _dailyHistoryEntries.value.isNotEmpty()) return
        if (!force && dailyHistoryListJob?.isActive == true) return
        if (accountState.value.auth != AuthState.READY) return
        val uid = accountState.value.currentId
        dailyHistoryListJob?.cancel()
        dailyHistoryListJob = viewModelScope.launch(Dispatchers.IO) {
            val entries = suspendRunCatching { VipManager.music.fetchDailyRecommendHistoryList() }.getOrDefault(emptyList())
            if (accountState.value.currentId == uid) {
                loadedDailyHistoryDay = todayKey
                _dailyHistoryEntries.value = entries.take(MAX_PAST_DAILY_HISTORY_DAYS)
            }
        }
    }

    fun selectDailyHistory(entry: DailyHistoryEntry?) {
        dailyHistoryJob?.cancel()
        _selectedDailyHistory.value = entry
        if (entry == null) {
            _dailyHistoryLoading.value = false
            return
        }
        val uid = accountState.value.currentId
        _dailyHistorySongs.value = emptyList()
        _dailyHistoryLoading.value = true
        dailyHistoryJob = viewModelScope.launch(Dispatchers.IO) {
            val list = suspendRunCatching {
                VipManager.music.fetchDailyRecommendHistorySongs(
                    historyName = entry.historyName,
                    date = entry.compactDate.ifBlank { entry.dateLabel }
                )
            }.getOrDefault(emptyList())
            if (accountState.value.currentId == uid && _selectedDailyHistory.value?.historyName == entry.historyName) {
                _dailyHistorySongs.value = list
                _dailyHistoryLoading.value = false
            }
        }
    }

    private fun dislikeSongJobKey(song: Song): String =
        "song:" + song.hash.ifBlank { song.mixSongId.ifBlank { song.id } }.trim().lowercase()

    private fun dislikeArtistJobKey(artistKey: String): String =
        "artist:" + artistKey.trim().lowercase()

    /**
     * 猜你喜欢负反馈 — 「不听这首歌」：
     * 1. 立即同步剔除本地队列并毫秒级切歌；
     * 2. 异步向酷狗私人 FM 引擎上报 action="garbage" 并写入猜你喜欢专属云端黑名单（KG-TID=474）；
     * 3. 若剩余待播曲目不足 4 首，后台自动按当前模式静默续池。
     */
    fun dislikeCurrentPersonalFmSong(
        song: Song,
        onNextPlay: (Song, List<Song>) -> Unit = { _, _ -> },
        onFeedbackMessage: (String) -> Unit = {}
    ): PersonalFmDislikeUndoToken {
        val uid = accountState.value.currentId
        val gen = accountGeneration.get()
        val isLoggedIn = accountState.value.auth == AuthState.READY
        val prevList = _personalFmSongs.value
        val prevIndex = _personalFmIndex.value
        val remaining = prevList.filterNot {
            it.id == song.id || (song.hash.isNotBlank() && it.hash.equals(song.hash, ignoreCase = true))
        }
        LocalBlacklistFilter.addSong(song)
        _personalFmSongs.value = remaining
        val nextIdx = prevIndex.coerceIn(0, (remaining.size - 1).coerceAtLeast(0))
        _personalFmIndex.value = nextIdx
        VipManager.discoverCache.savePersonalFm(uid, remaining)

        val immediateNext = remaining.getOrNull(nextIdx) ?: remaining.firstOrNull()
        if (immediateNext != null) {
            onNextPlay(immediateNext, remaining)
        }
        onFeedbackMessage(
            if (isLoggedIn) "已减少《${song.title}》及同类推荐" else "已跳过《${song.title}》并减少本机推送"
        )

        val initPref = VipManager.recommendationPrefs.currentPreference(uid)
        val initMeta = VipManager.songTagCache.resolveFast(song, loadDiskIfNeeded = false)
        val wasReducedProbe = initPref.mode == RecommendationMode.DISCOVERY &&
            initMeta.languageCode.isNotBlank() &&
            initPref.weightForCode(initMeta.languageCode) in 1..49

        val jobKey = dislikeSongJobKey(song)
        fmDislikeJobs.remove(jobKey)?.cancel()
        val dislikeJob = viewModelScope.launch(Dispatchers.IO) {
            val selfJob = coroutineContext[Job]
            try {
                val poolId = _fmSongPoolId.value
                val pref = VipManager.recommendationPrefs.currentPreference(uid)
                val meta = VipManager.songTagCache.resolveFast(song)
                val isReducedProbe = wasReducedProbe || (pref.mode == RecommendationMode.DISCOVERY &&
                    meta.languageCode.isNotBlank() &&
                    pref.weightForCode(meta.languageCode) in 1..49)
                if (!isActive || accountState.value.currentId != uid || accountGeneration.get() != gen) return@launch
                VipManager.tasteProfile.recordExplicitDislike(
                    userId = uid,
                    song = song,
                    meta = meta,
                    isArtistDislike = false,
                    isReducedLanguageProbe = isReducedProbe
                )

                val feedbackSongs = suspendRunCatching {
                    VipManager.music.sendPersonalFmFeedback(
                        action = "garbage",
                        song = song,
                        songPoolId = poolId
                    )
                }.getOrDefault(emptyList())

                if (!isActive || accountState.value.currentId != uid || accountGeneration.get() != gen) return@launch
                VipManager.recommendationPrefs.addBlockedSong(
                    userId = uid,
                    song = song,
                    musicRepo = VipManager.music,
                    isLoggedIn = isLoggedIn,
                    moduleId = 474
                )

                if (isActive && accountState.value.currentId == uid && accountGeneration.get() == gen && _personalFmSongs.value.size < 4) {
                    val replenished = fetchPersonalizedFmBatch(
                        userId = uid,
                        modeCode = poolId,
                        size = 20
                    ).ifEmpty {
                        feedbackSongs.filterNot { s ->
                            VipManager.recommendationPrefs.isHardBlocked(s, VipManager.songTagCache.resolveFast(s), pref)
                        }
                    }
                    if (replenished.isNotEmpty() && accountState.value.currentId == uid && accountGeneration.get() == gen) {
                        val cur = _personalFmSongs.value
                        val curHashes = cur.map { (it.hash.ifBlank { it.id }).lowercase() }.toHashSet()
                        val merged = cur + replenished.filter { (it.hash.ifBlank { it.id }).lowercase() !in curHashes }
                        _personalFmSongs.value = merged
                        mergePersonalFmReasons(replenished, replaceAll = false)
                        VipManager.discoverCache.savePersonalFm(uid, merged)
                        if (cur.isEmpty()) {
                            val first = merged.first()
                            _personalFmIndex.value = 0
                            VipManager.tasteProfile.markSingleTrackExposed(uid, first)
                            withContext(Dispatchers.Main) {
                                onNextPlay(first, merged)
                            }
                        }
                    }
                }
            } finally {
                if (selfJob != null) {
                    fmDislikeJobs.remove(jobKey, selfJob)
                }
            }
        }
        fmDislikeJobs[jobKey] = dislikeJob
        return PersonalFmDislikeUndoToken(
            dislikedSong = song,
            isArtistDislike = false,
            previousQueue = prevList,
            previousIndex = prevIndex,
            isReducedLanguageProbe = wasReducedProbe
        )
    }

    /**
     * 猜你喜欢负反馈 — 「少推该歌手」：
     * 1. 立即清空当前猜你喜欢队列中该歌手的所有曲目并切歌；
     * 2. 上报私人 FM garbage + black_singer 负反馈 + 云端黑名单 singer (KG-TID=474) + 追加合并 inactive_singerlist；
     * 3. 后台立即补拉不含该歌手的新推荐池。
     */
    fun dislikeCurrentPersonalFmArtist(
        song: Song,
        onNextPlay: (Song, List<Song>) -> Unit = { _, _ -> },
        onFeedbackMessage: (String) -> Unit = {}
    ): PersonalFmDislikeUndoToken {
        val uid = accountState.value.currentId
        val gen = accountGeneration.get()
        val isLoggedIn = accountState.value.auth == AuthState.READY
        val primaryArtist = song.artist.split("、", "/", ",", "&").firstOrNull()?.trim().orEmpty().ifBlank { song.artist.trim() }
        val artistKey = song.artistId.trim().takeIf { it.isNotBlank() && it != "0" } ?: primaryArtist
        val prevList = _personalFmSongs.value
        val prevIndex = _personalFmIndex.value

        LocalBlacklistFilter.addArtist(artistId = artistKey, artistName = primaryArtist)
        val remaining = LocalBlacklistFilter.filterSongs(prevList)
        _personalFmSongs.value = remaining
        val nextIdx = prevIndex.coerceIn(0, (remaining.size - 1).coerceAtLeast(0))
        _personalFmIndex.value = nextIdx
        VipManager.discoverCache.savePersonalFm(uid, remaining)

        val immediateNext = remaining.getOrNull(nextIdx) ?: remaining.firstOrNull()
        if (immediateNext != null) {
            onNextPlay(immediateNext, remaining)
        }
        onFeedbackMessage(
            if (primaryArtist.isNotBlank()) "已减少推荐歌手「$primaryArtist」的作品" else "已减少该歌手推荐"
        )

        val initPref = VipManager.recommendationPrefs.currentPreference(uid)
        val initMeta = VipManager.songTagCache.resolveFast(song, loadDiskIfNeeded = false)
        val wasReducedProbe = initPref.mode == RecommendationMode.DISCOVERY &&
            initMeta.languageCode.isNotBlank() &&
            initPref.weightForCode(initMeta.languageCode) in 1..49

        val jobKey = dislikeArtistJobKey(artistKey)
        fmDislikeJobs.remove(jobKey)?.cancel()
        val dislikeJob = viewModelScope.launch(Dispatchers.IO) {
            val selfJob = coroutineContext[Job]
            try {
                val poolId = _fmSongPoolId.value
                val pref = VipManager.recommendationPrefs.currentPreference(uid)
                val meta = VipManager.songTagCache.resolveFast(song)
                val isReducedProbe = wasReducedProbe || (pref.mode == RecommendationMode.DISCOVERY &&
                    meta.languageCode.isNotBlank() &&
                    pref.weightForCode(meta.languageCode) in 1..49)
                if (!isActive || accountState.value.currentId != uid || accountGeneration.get() != gen) return@launch
                VipManager.tasteProfile.recordExplicitDislike(
                    userId = uid,
                    song = song,
                    meta = meta,
                    isArtistDislike = true,
                    isReducedLanguageProbe = isReducedProbe
                )

                val feedbackSongs = suspendRunCatching {
                    VipManager.music.sendPersonalFmFeedback(
                        action = "garbage",
                        song = song,
                        songPoolId = poolId
                    )
                }.getOrDefault(emptyList())

                if (!isActive || accountState.value.currentId != uid || accountGeneration.get() != gen) return@launch
                VipManager.recommendationPrefs.addBlockedArtist(
                    userId = uid,
                    artistId = artistKey,
                    artistName = primaryArtist,
                    sampleSong = song,
                    musicRepo = VipManager.music,
                    isLoggedIn = isLoggedIn,
                    moduleId = 474
                )

                if (isActive && accountState.value.currentId == uid && accountGeneration.get() == gen && _personalFmSongs.value.size < 5) {
                    val freshBatch = fetchPersonalizedFmBatch(
                        userId = uid,
                        modeCode = poolId,
                        size = 20
                    ).ifEmpty {
                        feedbackSongs.filterNot { s ->
                            VipManager.recommendationPrefs.isHardBlocked(s, VipManager.songTagCache.resolveFast(s), pref)
                        }
                    }
                    if (freshBatch.isNotEmpty() && accountState.value.currentId == uid && accountGeneration.get() == gen) {
                        val cur = _personalFmSongs.value
                        val curHashes = cur.map { (it.hash.ifBlank { it.id }).lowercase() }.toHashSet()
                        val merged = cur + freshBatch.filter { (it.hash.ifBlank { it.id }).lowercase() !in curHashes }
                        _personalFmSongs.value = merged
                        mergePersonalFmReasons(freshBatch, replaceAll = false)
                        VipManager.discoverCache.savePersonalFm(uid, merged)
                        if (cur.isEmpty()) {
                            val first = merged.first()
                            _personalFmIndex.value = 0
                            VipManager.tasteProfile.markSingleTrackExposed(uid, first)
                            withContext(Dispatchers.Main) {
                                onNextPlay(first, merged)
                            }
                        }
                    }
                }
            } finally {
                if (selfJob != null) {
                    fmDislikeJobs.remove(jobKey, selfJob)
                }
            }
        }
        fmDislikeJobs[jobKey] = dislikeJob
        return PersonalFmDislikeUndoToken(
            dislikedSong = song,
            isArtistDislike = true,
            targetArtistName = primaryArtist,
            targetArtistKey = artistKey,
            previousQueue = prevList,
            previousIndex = prevIndex,
            isReducedLanguageProbe = wasReducedProbe
        )
    }

    /**
     * 撤销刚才在猜你喜欢中触发的「不听这首 / 少推该歌手」操作
     */
    fun undoPersonalFmDislike(
        token: PersonalFmDislikeUndoToken,
        onRestored: (Song, List<Song>) -> Unit = { _, _ -> }
    ) {
        val uid = accountState.value.currentId
        val gen = accountGeneration.get()
        val song = token.dislikedSong
        // 先取消并接管在途 dislike 协程，彻底杜绝撤销与在途写入并发造成的时序反转
        val jobKey = if (token.isArtistDislike) {
            dislikeArtistJobKey(token.targetArtistKey)
        } else {
            dislikeSongJobKey(song)
        }
        val pendingDislikeJob = fmDislikeJobs.remove(jobKey)
        pendingDislikeJob?.cancel()

        val entryToRemove = if (token.isArtistDislike) {
            BlacklistEntry(
                key = token.targetArtistKey,
                name = token.targetArtistName,
                label = "singer"
            )
        } else {
            val songKey = song.hash.ifBlank { song.mixSongId }.trim().lowercase()
            BlacklistEntry(
                key = songKey,
                name = "${song.artist} - ${song.title}",
                label = "song",
                mixSongId = song.mixSongId
            )
        }
        if (token.isArtistDislike) {
            LocalBlacklistFilter.removeArtistEntry(entryToRemove)
        } else {
            LocalBlacklistFilter.removeSongEntry(entryToRemove)
        }
        val restoredList = token.previousQueue.ifEmpty {
            (listOf(song) + _personalFmSongs.value).distinctBy { (it.hash.ifBlank { it.id }).lowercase() }
        }
        val restoredIndex = token.previousIndex.coerceIn(0, (restoredList.size - 1).coerceAtLeast(0))
        _personalFmSongs.value = restoredList
        _personalFmIndex.value = restoredIndex
        VipManager.discoverCache.savePersonalFm(uid, restoredList)
        onRestored(song, restoredList)

        val isLoggedIn = accountState.value.auth == AuthState.READY
        viewModelScope.launch(Dispatchers.IO) {
            // 等待在途 dislike 协程彻底收束后再执行黑名单移除，保证严格偏序
            pendingDislikeJob?.join()
            if (accountState.value.currentId != uid || accountGeneration.get() != gen) return@launch
            val meta = VipManager.songTagCache.resolveFast(song)
            val pref = VipManager.recommendationPrefs.currentPreference(uid)
            val effectiveReducedProbe = token.isReducedLanguageProbe || (
                pref.mode == RecommendationMode.DISCOVERY &&
                    meta.languageCode.isNotBlank() &&
                    pref.weightForCode(meta.languageCode) in 1..49
                )
            VipManager.tasteProfile.rollbackExplicitDislike(
                userId = uid,
                song = song,
                meta = meta,
                isArtistDislike = token.isArtistDislike,
                isReducedLanguageProbe = effectiveReducedProbe
            )
            VipManager.recommendationPrefs.removeBlacklistEntry(
                userId = uid,
                entry = entryToRemove,
                sampleSong = song,
                musicRepo = VipManager.music,
                isLoggedIn = isLoggedIn,
                moduleId = 474
            )
        }
    }

    /**
     * 切换猜你喜欢推荐模式（0=默认平衡 / 1=偏好熟悉 / 2=更多尝鲜）：
     * 同步持久化并更新酷狗云端用户偏好与私人 FM 曲池，立即按端云混合引擎拉取整批新推荐歌曲。
     */
    fun switchPersonalFmPool(
        poolId: Int,
        onLoaded: (List<Song>) -> Unit = {}
    ) {
        val coerced = poolId.coerceIn(0, 2)
        if (_fmSongPoolId.value == coerced && _personalFmSongs.value.isNotEmpty() && !_personalFmRefreshing.value) {
            onLoaded(_personalFmSongs.value)
            return
        }
        val uid = accountState.value.currentId
        val isLoggedIn = accountState.value.auth == AuthState.READY
        val previousBatch = _personalFmSongs.value
        recordSessionShownFm(previousBatch)
        val (hardExcludeKeys, hardExcludeTrackKeys) = buildExcludeKeyPairs(previousBatch)
        val (sessKeys, sessTrackKeys) = snapshotSessionShownFm()
        VipManager.music.seedSeenPersonalFmHashes(previousBatch.mapNotNull { it.hash.takeIf(String::isNotBlank) })
        _fmSongPoolId.value = coerced
        fmPoolJob?.cancel()
        fmPoolJob = viewModelScope.launch(Dispatchers.IO) {
            val selfJob = coroutineContext[Job]
            _personalFmRefreshing.value = true
            try {
                VipManager.recommendationPrefs.updateMode(
                    userId = uid,
                    mode = RecommendationMode.fromCode(coerced),
                    musicRepo = VipManager.music,
                    isLoggedIn = isLoggedIn
                )
                val nextBatch = fetchPersonalizedFmBatch(
                    userId = uid,
                    modeCode = coerced,
                    size = 20,
                    extraExcludeKeys = hardExcludeKeys,
                    extraExcludeTrackKeys = hardExcludeTrackKeys,
                    sessionExcludeKeys = sessKeys,
                    sessionExcludeTrackKeys = sessTrackKeys,
                    hardExcludeSongs = previousBatch
                )
                if (accountState.value.currentId == uid && nextBatch.isNotEmpty()) {
                    _personalFmSongs.value = nextBatch
                    _personalFmIndex.value = 0
                    mergePersonalFmReasons(nextBatch, replaceAll = true)
                    recordSessionShownFm(nextBatch)
                    VipManager.tasteProfile.markSingleTrackExposed(uid, nextBatch.first())
                    VipManager.music.seedSeenPersonalFmHashes(nextBatch.mapNotNull { it.hash.takeIf(String::isNotBlank) })
                    VipManager.discoverCache.savePersonalFm(uid, nextBatch)
                }
            } finally {
                if (fmPoolJob === selfJob) {
                    _personalFmRefreshing.value = false
                }
            }
            withContext(Dispatchers.Main) {
                onLoaded(_personalFmSongs.value)
            }
        }
    }

    // =========================================================================
    // 发现页「灵感歌单」（精选歌单 + 场景热榜）按需懒加载缓存（零冷启动请求 + 5 分钟 TTL）
    // =========================================================================
    private data class TimedDiscoverEntry<T>(val data: T, val cachedAtMs: Long) {
        fun isFresh(ttlMs: Long): Boolean = (System.currentTimeMillis() - cachedAtMs) < ttlMs
    }

    data class PagedPlaylistSnapshot(
        val items: List<PlaylistItem> = emptyList(),
        val loadedPage: Int = 0,
        val hasMore: Boolean = false,
        val totalCount: Int = 0,
        val sessionToken: String = "",
        val sourceChannel: String = "",
        val cachedAtMs: Long = 0L,
        val failed: Boolean = false,
        val consecutiveNoNew: Int = 0
    ) {
        fun isFresh(ttlMs: Long): Boolean = cachedAtMs > 0L && (System.currentTimeMillis() - cachedAtMs) < ttlMs
    }

    data class PagedScenePoolSnapshot(
        val entries: List<com.concept.music.data.model.ScenePlaylistEntry> = emptyList(),
        val remainingGroupPages: Map<Int, Int> = emptyMap(),
        val nextGroupCursor: Int = 0,
        val hasMore: Boolean = false,
        val cachedAtMs: Long = 0L,
        val failed: Boolean = false,
        val consecutiveNoNew: Int = 0
    ) {
        fun isFresh(ttlMs: Long): Boolean = cachedAtMs > 0L && (System.currentTimeMillis() - cachedAtMs) < ttlMs
    }

    private val curationCacheTtlMs = 5L * 60L * 1000L
    private val curationTagsTtlMs = 30L * 60L * 1000L

    private var playlistTagsCache: TimedDiscoverEntry<List<com.concept.music.data.model.PlaylistTagItem>>? = null
    private val topPlaylistsCache = com.concept.music.util.BoundedLruCache<String, PagedPlaylistSnapshot>(48)
    private var themePlaylistsCache: TimedDiscoverEntry<List<com.concept.music.data.model.ThemePlaylistItem>>? = null
    private val themeSongsCache = com.concept.music.util.BoundedLruCache<String, TimedDiscoverEntry<List<Song>>>(16)
    private var soundEffectPlaylistsCache: PagedPlaylistSnapshot? = null
    private var sceneCategoriesCache: TimedDiscoverEntry<List<com.concept.music.data.model.SceneCategoryItem>>? = null
    private val sceneSubTagCatalogCache = com.concept.music.util.BoundedLruCache<String, TimedDiscoverEntry<com.concept.music.data.model.SceneSubTagCatalog>>(24)
    // 场景歌单按 sceneId + tagId 共享底池，切换「最热 / 推荐 / 最新」时 0ms 本地瞬时重排，避免重复请求网络
    private val scenePlaylistsPoolCache = com.concept.music.util.BoundedLruCache<String, PagedScenePoolSnapshot>(48)
    private val inFlightCurationLoadMoreKeys = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun clearDiscoverSessionCaches() {
        rankSongsCache.clear()
        refreshedRanksInSession.clear()
        rankVolumesCache.clear()
        rankVolumeSongsCache.clear()
        playlistTagsCache = null
        topPlaylistsCache.clear()
        themePlaylistsCache = null
        themeSongsCache.clear()
        soundEffectPlaylistsCache = null
        sceneCategoriesCache = null
        sceneSubTagCatalogCache.clear()
        scenePlaylistsPoolCache.clear()
        inFlightCurationLoadMoreKeys.clear()
    }

    fun peekCachedPlaylistTags(): List<com.concept.music.data.model.PlaylistTagItem> =
        playlistTagsCache?.takeIf { it.data.size > 2 }?.data.orEmpty()

    fun peekCachedTopSpecialPage(categoryId: Int = 0, sort: Int = 1): PagedPlaylistSnapshot? {
        val safeSort = com.concept.music.data.kugou.normalizeSpecialPlaylistSort(sort)
        return topPlaylistsCache["${categoryId}_${safeSort}"]?.takeIf { it.items.isNotEmpty() }
    }

    fun peekCachedTopSpecialPlaylists(categoryId: Int = 0, sort: Int = 1): List<PlaylistItem> =
        peekCachedTopSpecialPage(categoryId, sort)?.items.orEmpty()

    fun peekCachedThemePlaylists(): List<com.concept.music.data.model.ThemePlaylistItem> =
        themePlaylistsCache?.data.orEmpty()

    fun peekCachedThemePlaylistSongs(themeId: String): List<Song> =
        themeSongsCache[themeId]?.data.orEmpty()

    fun peekCachedSoundEffectPage(): PagedPlaylistSnapshot? =
        soundEffectPlaylistsCache?.takeIf { it.items.isNotEmpty() }

    fun peekCachedSoundEffectPlaylists(): List<PlaylistItem> =
        peekCachedSoundEffectPage()?.items.orEmpty()

    fun peekCachedSceneCategories(): List<com.concept.music.data.model.SceneCategoryItem> =
        sceneCategoriesCache?.data.orEmpty()

    fun peekCachedSceneSubTagCatalog(sceneId: String): com.concept.music.data.model.SceneSubTagCatalog? =
        if (sceneId.isBlank()) null else sceneSubTagCatalogCache[sceneId]?.data

    fun peekCachedSceneSubTags(sceneId: String): List<com.concept.music.data.model.SceneSubTagItem> =
        peekCachedSceneSubTagCatalog(sceneId)?.subTags.orEmpty()

    fun peekCachedScenePlaylistPool(sceneId: String, tagId: Int = 0): PagedScenePoolSnapshot? =
        if (sceneId.isBlank()) null else scenePlaylistsPoolCache["${sceneId}_${tagId}"]?.takeIf { it.entries.isNotEmpty() }

    fun peekCachedScenePlaylists(sceneId: String, sort: String = "hot", tagId: Int = 0): List<PlaylistItem> {
        val pool = peekCachedScenePlaylistPool(sceneId, tagId) ?: return emptyList()
        return com.concept.music.data.kugou.sortScenePlaylistEntries(pool.entries, sort)
    }

    suspend fun loadPlaylistTags(forceRefresh: Boolean = false): List<com.concept.music.data.model.PlaylistTagItem> {
        if (!forceRefresh) {
            playlistTagsCache?.takeIf { it.isFresh(curationTagsTtlMs) && it.data.size > 2 }?.let { return it.data }
        }
        return withContext(Dispatchers.IO) {
            val fetched = suspendRunCatching { VipManager.music.playlistTags() }.getOrDefault(emptyList())
            if (fetched.size > 2) {
                playlistTagsCache = TimedDiscoverEntry(fetched, System.currentTimeMillis())
                fetched
            } else {
                playlistTagsCache?.data ?: listOf(
                    com.concept.music.data.model.PlaylistTagItem(0, "推荐", "精选"),
                    com.concept.music.data.model.PlaylistTagItem(11292, "Hi-Res", "精选")
                )
            }
        }
    }

    private fun mergePlaylistSnapshot(
        existing: PagedPlaylistSnapshot?,
        pageResp: com.concept.music.data.model.CurationPlaylistPage,
        isAppend: Boolean
    ): PagedPlaylistSnapshot {
        val now = System.currentTimeMillis()
        if (!isAppend || existing == null) {
            if (pageResp.failed) {
                return existing?.copy(failed = true) ?: PagedPlaylistSnapshot(failed = true)
            }
            return PagedPlaylistSnapshot(
                items = pageResp.items,
                loadedPage = pageResp.page.coerceAtLeast(1),
                hasMore = pageResp.hasMore,
                totalCount = pageResp.totalCount.coerceAtLeast(if (pageResp.hasMore) 0 else pageResp.items.size),
                sessionToken = pageResp.sessionToken,
                sourceChannel = pageResp.sourceChannel,
                cachedAtMs = now,
                failed = false,
                consecutiveNoNew = 0
            )
        }
        if (pageResp.failed) {
            return existing.copy(failed = true)
        }
        val seen = existing.items.asSequence().map { it.id }.toHashSet()
        val added = pageResp.items.filter { seen.add(it.id) }
        val merged = if (added.isEmpty()) existing.items else existing.items + added
        val noNewStreak = if (added.isEmpty()) existing.consecutiveNoNew + 1 else 0
        val effectiveHasMore = pageResp.hasMore && noNewStreak < 2
        val effectiveTotal = maxOf(existing.totalCount, pageResp.totalCount)
            .let { if (!effectiveHasMore && merged.isNotEmpty()) merged.size else it }
        return PagedPlaylistSnapshot(
            items = merged,
            loadedPage = pageResp.page.coerceAtLeast(existing.loadedPage + 1),
            hasMore = effectiveHasMore,
            totalCount = effectiveTotal,
            sessionToken = pageResp.sessionToken.ifBlank { existing.sessionToken },
            sourceChannel = pageResp.sourceChannel.ifBlank { existing.sourceChannel },
            cachedAtMs = now,
            failed = false,
            consecutiveNoNew = noNewStreak
        )
    }

    suspend fun loadTopSpecialPlaylistsPage(
        categoryId: Int = 0,
        sort: Int = 1,
        loadMore: Boolean = false,
        forceRefresh: Boolean = false
    ): PagedPlaylistSnapshot {
        val safeSort = com.concept.music.data.kugou.normalizeSpecialPlaylistSort(sort)
        val key = "${categoryId}_${safeSort}"
        val existing = topPlaylistsCache[key]
        if (!loadMore && !forceRefresh) {
            existing?.takeIf { it.isFresh(curationCacheTtlMs) && it.items.isNotEmpty() }?.let { return it }
        }
        val lockKey = "special_$key"
        if (loadMore) {
            if (existing == null || !existing.hasMore) return existing ?: PagedPlaylistSnapshot()
            if (!inFlightCurationLoadMoreKeys.add(lockKey)) return existing
        }
        return try {
            withContext(Dispatchers.IO) {
                val targetPage = if (loadMore && existing != null) existing.loadedPage + 1 else 1
                val sessionTok = if (loadMore && existing != null) existing.sessionToken else ""
                val prefChannel = if (loadMore && existing != null) existing.sourceChannel else ""
                val resp = suspendRunCatching {
                    VipManager.music.topSpecialPlaylistsPage(
                        categoryId = categoryId,
                        sort = safeSort,
                        page = targetPage,
                        pageSize = 30,
                        sessionToken = sessionTok,
                        preferredChannel = prefChannel
                    )
                }.getOrElse { com.concept.music.data.model.CurationPlaylistPage(page = targetPage, failed = true) }
                val merged = mergePlaylistSnapshot(existing, resp, isAppend = loadMore)
                if (merged.items.isNotEmpty() && !merged.failed) {
                    topPlaylistsCache.put(key, merged)
                }
                merged
            }
        } finally {
            if (loadMore) inFlightCurationLoadMoreKeys.remove(lockKey)
        }
    }

    suspend fun loadTopSpecialPlaylists(
        categoryId: Int = 0,
        sort: Int = 1,
        forceRefresh: Boolean = false
    ): List<PlaylistItem> = loadTopSpecialPlaylistsPage(
        categoryId = categoryId,
        sort = sort,
        loadMore = false,
        forceRefresh = forceRefresh
    ).items

    suspend fun loadThemePlaylists(forceRefresh: Boolean = false): List<com.concept.music.data.model.ThemePlaylistItem> {
        if (!forceRefresh) {
            themePlaylistsCache?.takeIf { it.isFresh(curationCacheTtlMs) && it.data.isNotEmpty() }?.let { return it.data }
        }
        return withContext(Dispatchers.IO) {
            suspendRunCatching { VipManager.music.themePlaylists() }
                .getOrDefault(emptyList())
                .also { if (it.isNotEmpty()) themePlaylistsCache = TimedDiscoverEntry(it, System.currentTimeMillis()) }
        }
    }

    suspend fun loadThemePlaylistSongs(themeId: String, forceRefresh: Boolean = false): List<Song> {
        if (!forceRefresh) {
            themeSongsCache[themeId]?.takeIf { it.isFresh(curationCacheTtlMs) && it.data.isNotEmpty() }?.let { return it.data }
        }
        return withContext(Dispatchers.IO) {
            suspendRunCatching { VipManager.music.themePlaylistSongs(themeId) }
                .getOrDefault(emptyList())
                .also { if (it.isNotEmpty()) themeSongsCache.put(themeId, TimedDiscoverEntry(it, System.currentTimeMillis())) }
        }
    }

    suspend fun loadSoundEffectPlaylistsPage(
        loadMore: Boolean = false,
        forceRefresh: Boolean = false
    ): PagedPlaylistSnapshot {
        val existing = soundEffectPlaylistsCache
        if (!loadMore && !forceRefresh) {
            existing?.takeIf { it.isFresh(curationCacheTtlMs) && it.items.isNotEmpty() }?.let { return it }
        }
        val lockKey = "effect"
        if (loadMore) {
            if (existing == null || !existing.hasMore) return existing ?: PagedPlaylistSnapshot()
            if (!inFlightCurationLoadMoreKeys.add(lockKey)) return existing
        }
        return try {
            withContext(Dispatchers.IO) {
                val targetPage = if (loadMore && existing != null) existing.loadedPage + 1 else 1
                val resp = suspendRunCatching {
                    VipManager.music.soundEffectPlaylistsPage(page = targetPage, pageSize = 30)
                }.getOrElse { com.concept.music.data.model.CurationPlaylistPage(page = targetPage, failed = true) }
                val merged = mergePlaylistSnapshot(existing, resp, isAppend = loadMore)
                if (merged.items.isNotEmpty() && !merged.failed) {
                    soundEffectPlaylistsCache = merged
                }
                merged
            }
        } finally {
            if (loadMore) inFlightCurationLoadMoreKeys.remove(lockKey)
        }
    }

    suspend fun loadSoundEffectPlaylists(forceRefresh: Boolean = false): List<PlaylistItem> =
        loadSoundEffectPlaylistsPage(loadMore = false, forceRefresh = forceRefresh).items

    suspend fun loadSceneCategories(forceRefresh: Boolean = false): List<com.concept.music.data.model.SceneCategoryItem> {
        if (!forceRefresh) {
            sceneCategoriesCache?.takeIf { it.isFresh(curationTagsTtlMs) && it.data.isNotEmpty() }?.let { return it.data }
        }
        return withContext(Dispatchers.IO) {
            suspendRunCatching { VipManager.music.sceneRankCategories() }
                .getOrDefault(emptyList())
                .also { if (it.isNotEmpty()) sceneCategoriesCache = TimedDiscoverEntry(it, System.currentTimeMillis()) }
        }
    }

    suspend fun loadSceneSubTagCatalog(
        sceneId: String,
        sceneTitle: String = "",
        forceRefresh: Boolean = false
    ): com.concept.music.data.model.SceneSubTagCatalog {
        if (sceneId.isBlank()) return com.concept.music.data.model.SceneSubTagCatalog()
        if (!forceRefresh) {
            sceneSubTagCatalogCache[sceneId]
                ?.takeIf { it.isFresh(curationTagsTtlMs) && (it.data.subTags.isNotEmpty() || it.data.officialAllTagIds.isNotEmpty()) }
                ?.let { return it.data }
        }
        return withContext(Dispatchers.IO) {
            suspendRunCatching {
                VipManager.music.sceneRankSubTagCatalog(sceneId, sceneTitle = sceneTitle, forceRefresh = forceRefresh)
            }.getOrElse {
                sceneSubTagCatalogCache[sceneId]?.data ?: com.concept.music.data.model.SceneSubTagCatalog()
            }.also { cat ->
                if (cat.subTags.isNotEmpty() || cat.officialAllTagIds.isNotEmpty()) {
                    sceneSubTagCatalogCache.put(sceneId, TimedDiscoverEntry(cat, System.currentTimeMillis()))
                }
            }
        }
    }

    suspend fun loadSceneSubTags(
        sceneId: String,
        sceneTitle: String = "",
        forceRefresh: Boolean = false
    ): List<com.concept.music.data.model.SceneSubTagItem> =
        loadSceneSubTagCatalog(sceneId, sceneTitle, forceRefresh).subTags

    suspend fun loadScenePlaylistsPage(
        sceneId: String,
        sceneTitle: String = "",
        tagId: Int = 0,
        loadMore: Boolean = false,
        forceRefresh: Boolean = false
    ): PagedScenePoolSnapshot {
        if (sceneId.isBlank()) return PagedScenePoolSnapshot()
        val key = "${sceneId}_${tagId}"
        val existing = scenePlaylistsPoolCache[key]
        if (!loadMore && !forceRefresh) {
            existing?.takeIf { it.isFresh(curationCacheTtlMs) && it.entries.isNotEmpty() }?.let { return it }
        }
        val lockKey = "scene_$key"
        if (loadMore) {
            if (existing == null || !existing.hasMore) return existing ?: PagedScenePoolSnapshot()
            if (!inFlightCurationLoadMoreKeys.add(lockKey)) return existing
        }
        return try {
            withContext(Dispatchers.IO) {
                val catalog = loadSceneSubTagCatalog(sceneId, sceneTitle = sceneTitle, forceRefresh = false)
                var accEntries = if (loadMore && existing != null) existing.entries else emptyList()
                val seenIds = accEntries.asSequence().map { it.playlist.id }.toHashSet()
                var groupPages: Map<Int, Int>? = if (loadMore && existing != null) existing.remainingGroupPages else null
                var cursor = if (loadMore && existing != null) existing.nextGroupCursor else 0
                var hasMore = true
                var noNewStreak = if (loadMore && existing != null) existing.consecutiveNoNew else 0
                var failed = false

                // 跨分组衔接时（例如官方总池翻尽转入细分标签）可能命中高度重叠切片，最多自动顺延 2 轮以减少空翻
                val maxRounds = if (loadMore) 3 else 1
                var round = 0
                while (round < maxRounds && hasMore) {
                    round += 1
                    val pageResp = suspendRunCatching {
                        VipManager.music.sceneRankPlaylistsPage(
                            sceneId = sceneId,
                            sceneTitle = sceneTitle,
                            tagId = tagId,
                            catalogOverride = catalog,
                            remainingGroupPages = groupPages,
                            nextGroupCursor = cursor,
                            orderBase = accEntries.size
                        )
                    }.getOrElse { com.concept.music.data.model.ScenePlaylistPage(failed = true) }

                    if (pageResp.failed) {
                        failed = true
                        break
                    }
                    val added = pageResp.entries.filter { seenIds.add(it.playlist.id) }
                    if (added.isNotEmpty()) {
                        accEntries = accEntries + added
                        noNewStreak = 0
                    } else {
                        noNewStreak += 1
                    }
                    groupPages = pageResp.remainingGroupPages
                    cursor = pageResp.nextGroupCursor
                    hasMore = pageResp.hasMore && noNewStreak < 3
                    if (added.isNotEmpty()) break
                }

                val snapshot = if (failed && accEntries.isNotEmpty()) {
                    (existing ?: PagedScenePoolSnapshot(entries = accEntries)).copy(failed = true)
                } else if (failed) {
                    PagedScenePoolSnapshot(failed = true)
                } else {
                    PagedScenePoolSnapshot(
                        entries = accEntries,
                        remainingGroupPages = groupPages.orEmpty(),
                        nextGroupCursor = cursor,
                        hasMore = hasMore,
                        cachedAtMs = System.currentTimeMillis(),
                        failed = false,
                        consecutiveNoNew = noNewStreak
                    )
                }
                if (snapshot.entries.isNotEmpty() && !snapshot.failed) {
                    scenePlaylistsPoolCache.put(key, snapshot)
                }
                snapshot
            }
        } finally {
            if (loadMore) inFlightCurationLoadMoreKeys.remove(lockKey)
        }
    }

    suspend fun loadScenePlaylists(
        sceneId: String,
        sort: String = "hot",
        tagId: Int = 0,
        forceRefresh: Boolean = false
    ): List<PlaylistItem> {
        val pool = loadScenePlaylistsPage(sceneId = sceneId, tagId = tagId, loadMore = false, forceRefresh = forceRefresh)
        return com.concept.music.data.kugou.sortScenePlaylistEntries(pool.entries, sort)
    }
}
