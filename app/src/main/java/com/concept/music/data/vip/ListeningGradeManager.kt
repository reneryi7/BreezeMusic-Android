package com.concept.music.data.vip

import android.content.Context
import android.content.SharedPreferences
import com.concept.music.data.kugou.AuthState
import com.concept.music.data.kugou.suspendRunCatching
import com.concept.music.data.model.Song
import com.concept.music.data.model.UserGradeInfo
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 听歌时长与等级同步管理器：
 * 1. 严格仅在实际播放音乐过程中累计有效播放秒数并更新 UI；
 * 2. 以官方 /v3/get_my_info (module/user_detail.js) 与 /v2/get_grade_info (module/user_grade_info.js) 返回的真实听歌时长（r_duration / duration 分钟）为显示权威基准，完全与 VIP 领取解耦；
 * 3. 多账号切换时通过快照比对与锁保护严防 A 账号在途增量写入 B 账号。
 */
object ListeningGradeManager {
    private data class SaveSnapshot(
        val userId: String,
        val officialSec: Long,
        val rawDsec: Long,
        val pendingDiffSec: Long,
        val generation: Long
    )

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val stateLock = Any()
    private val syncMutex = Mutex()
    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var currentUserId: String? = null
    private var syncedOfficialListenSec: Long = 0L
    private var syncedRawServerDsec: Long = 0L
    private var pendingDiffSec: Long = 0L

    private val _gradeInfo = MutableStateFlow(UserGradeInfo())
    val gradeInfo = _gradeInfo.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing = _isSyncing.asStateFlow()

    private var saveJob: Job? = null
    private var saveGeneration: Long = 0L
    private var pendingDebouncedSnapshot: SaveSnapshot? = null

    @Volatile
    internal var debounceDelayMs: Long = 3_000L

    @Volatile
    internal var gradeFetcherForTest: (suspend (dSec: Long?, diffSec: Long?) -> UserGradeInfo)? = null

    fun initialize(context: Context) {
        val shouldStartCollector = synchronized(stateLock) {
            if (prefs != null) {
                false
            } else {
                prefs = context.applicationContext.getSharedPreferences("listening_grade_prefs", Context.MODE_PRIVATE)
                // 防止冷启动早期 onOfficialProfileSynced 先于 650ms 延迟初始化写入 currentUserId 时漏读磁盘缓存
                currentUserId?.takeIf { it.isNotEmpty() }?.let { existingUid ->
                    mergePersistedUserDataLocked(existingUid)
                }
                true
            }
        }
        if (!shouldStartCollector) return
        scope.launch {
            var lastAuthState: AuthState? = null
            VipManager.accounts.state.collect { state ->
                val newId = state.currentId
                val userChanged = synchronized(stateLock) { newId != currentUserId }
                val authBecameReady = state.auth == AuthState.READY && lastAuthState != AuthState.READY
                lastAuthState = state.auth
                if (userChanged) {
                    onAccountChanged(newId)
                }
                if ((userChanged || authBecameReady) && state.auth == AuthState.READY && !newId.isNullOrEmpty()) {
                    syncGrade(forceRefresh = true)
                } else if (newId.isNullOrEmpty()) {
                    _gradeInfo.value = UserGradeInfo()
                }
            }
        }
    }

    /**
     * 切换或登出账号前同步刷盘旧账号未落盘的防抖脏数据，再取消旧防抖与旧账号云端对账任务并加载新账号状态，
     * 彻底杜绝切账号丢失最后 3 秒听歌时长或旧防抖快照串写。
     */
    fun onAccountChanged(newUserId: String?) {
        synchronized(stateLock) {
            val previousUserId = currentUserId
            if (previousUserId == newUserId) return
            val pending = pendingDebouncedSnapshot
            val hasDirtyDebounce = pending != null || saveJob?.isActive == true
            if (hasDirtyDebounce) {
                val flushSnapshot = when {
                    !previousUserId.isNullOrBlank() -> SaveSnapshot(
                        userId = previousUserId,
                        officialSec = syncedOfficialListenSec,
                        rawDsec = syncedRawServerDsec,
                        pendingDiffSec = pendingDiffSec,
                        generation = ++saveGeneration
                    )
                    pending != null && pending.userId.isNotBlank() -> pending.copy(generation = ++saveGeneration)
                    else -> null
                }
                if (flushSnapshot != null) {
                    prefs?.let { sp -> writeSnapshotToPrefsLocked(sp, flushSnapshot) }
                }
            }
            saveJob?.cancel()
            saveJob = null
            pendingDebouncedSnapshot = null
            csccCloudSyncJob?.cancel()
            csccCloudSyncJob = null
            consecutiveReportFailures = 0
            lastAutoSyncAttemptMs = 0L
            lastCloudSyncWallMs = 0L
            autoSyncCooldownMs = MIN_AUTO_SYNC_COOLDOWN_MS
            hasPendingCloudGradeReconcile = false
            currentUserId = newUserId
            loadUserDataLocked(newUserId)
        }
    }

    private fun mergePersistedUserDataLocked(userId: String) {
        val sp = prefs ?: return
        val cachedOfficial = sp.getLong("official_listen_sec_v5_$userId", 0L)
        val cachedRawDsec = sp.getLong("raw_server_dsec_v5_$userId", cachedOfficial)
        val cachedBase = if (cachedRawDsec > 0L) cachedRawDsec else cachedOfficial
        val cachedPending = sp.getLong("pending_diff_v5_$userId", 0L).coerceIn(0L, 1_800L)
        if (cachedBase > syncedOfficialListenSec) {
            syncedOfficialListenSec = cachedBase
        }
        if (cachedRawDsec > syncedRawServerDsec) {
            syncedRawServerDsec = cachedRawDsec
        }
        if (pendingDiffSec == 0L && cachedPending > 0L) {
            pendingDiffSec = cachedPending
        }
        if (syncedOfficialListenSec > 0L) {
            val totalSec = syncedOfficialListenSec + pendingDiffSec
            _gradeInfo.update { cur ->
                if (totalSec > cur.totalListenSeconds) cur.copy(rawServerDsec = maxOf(cur.rawServerDsec, syncedRawServerDsec)).withUpdatedSeconds(totalSec)
                else cur
            }
        }
    }

    private fun loadUserDataLocked(userId: String?) {
        if (userId.isNullOrEmpty()) {
            syncedOfficialListenSec = 0L
            syncedRawServerDsec = 0L
            pendingDiffSec = 0L
            _gradeInfo.value = UserGradeInfo()
            return
        }
        val sp = prefs ?: return
        val cachedOfficial = sp.getLong("official_listen_sec_v5_$userId", 0L)
        val cachedRawDsec = sp.getLong("raw_server_dsec_v5_$userId", cachedOfficial)
        // 若旧版本曾写入带硬编码偏移的 cachedOfficial，回正至真实服务端 raw_server_dsec 基准
        syncedOfficialListenSec = if (cachedRawDsec > 0L) cachedRawDsec else cachedOfficial
        syncedRawServerDsec = cachedRawDsec
        pendingDiffSec = sp.getLong("pending_diff_v5_$userId", 0L).coerceIn(0L, 1_800L)
        if (syncedOfficialListenSec > 0L) {
            _gradeInfo.value = UserGradeInfo(rawServerDsec = syncedRawServerDsec)
                .withUpdatedSeconds(syncedOfficialListenSec + pendingDiffSec)
        } else {
            _gradeInfo.value = UserGradeInfo()
        }
    }

    private fun writeSnapshotToPrefsLocked(sp: SharedPreferences, snapshot: SaveSnapshot) {
        sp.edit()
            .putLong("official_listen_sec_v5_${snapshot.userId}", snapshot.officialSec)
            .putLong("raw_server_dsec_v5_${snapshot.userId}", snapshot.rawDsec)
            .putLong("pending_diff_v5_${snapshot.userId}", snapshot.pendingDiffSec)
            .apply()
    }

    private fun flushDebouncedSnapshotIfCurrent(sp: SharedPreferences, expectedGeneration: Long) {
        synchronized(stateLock) {
            if (prefs !== sp) return
            val pending = pendingDebouncedSnapshot ?: return
            if (pending.generation != expectedGeneration) return
            writeSnapshotToPrefsLocked(sp, pending)
            pendingDebouncedSnapshot = null
            saveJob = null
        }
    }

    private fun saveUserDataForUser(
        userId: String,
        officialSnapshot: Long,
        rawDsecSnapshot: Long,
        diffSnapshot: Long,
        immediate: Boolean = false
    ) {
        if (userId.isBlank()) return
        val sp = prefs ?: return
        synchronized(stateLock) {
            if (immediate) {
                val gen = ++saveGeneration
                saveJob?.cancel()
                saveJob = null
                pendingDebouncedSnapshot = null
                val snapshot = SaveSnapshot(
                    userId = userId,
                    officialSec = officialSnapshot,
                    rawDsec = rawDsecSnapshot,
                    pendingDiffSec = diffSnapshot,
                    generation = gen
                )
                writeSnapshotToPrefsLocked(sp, snapshot)
                return
            }
            val delayMs = debounceDelayMs.coerceAtLeast(0L)
            // 已有同代防抖协程在途时直接原地更新快照，彻底消除播放期每秒 cancel/launch 协程抖动
            if (saveJob?.isActive == true && pendingDebouncedSnapshot?.userId == userId) {
                pendingDebouncedSnapshot = SaveSnapshot(
                    userId = userId,
                    officialSec = officialSnapshot,
                    rawDsec = rawDsecSnapshot,
                    pendingDiffSec = diffSnapshot,
                    generation = saveGeneration
                )
                return
            }
            val gen = ++saveGeneration
            saveJob?.cancel()
            pendingDebouncedSnapshot = SaveSnapshot(
                userId = userId,
                officialSec = officialSnapshot,
                rawDsec = rawDsecSnapshot,
                pendingDiffSec = diffSnapshot,
                generation = gen
            )
            saveJob = scope.launch {
                if (delayMs > 0L) {
                    delay(delayMs)
                }
                flushDebouncedSnapshotIfCurrent(sp, gen)
            }
        }
    }

    fun onOfficialProfileSynced(userId: String, officialDurationMinutes: Long, officialLevel: Int = 0) {
        if (userId.isBlank() || officialDurationMinutes <= 0L) return
        val shouldSyncFullGrade: Boolean
        synchronized(stateLock) {
            if (currentUserId == null) {
                currentUserId = userId
            }
            if (currentUserId != userId) return
            val rawProfileSec = if (officialDurationMinutes > 2_000_000L) officialDurationMinutes else officialDurationMinutes * 60L
            val remainderSec = if (rawProfileSec % 60L == 0L && syncedOfficialListenSec > 0L && syncedOfficialListenSec / 60L == rawProfileSec / 60L) {
                syncedOfficialListenSec % 60L
            } else 0L
            val candidateOfficialSec = if (rawProfileSec > 0L) rawProfileSec + remainderSec else syncedOfficialListenSec
            val prevOfficialSec = syncedOfficialListenSec
            val prevExpectedTotalSec = prevOfficialSec + pendingDiffSec
            val newOfficialSec = maxOf(prevOfficialSec, candidateOfficialSec)
            if (prevOfficialSec > 0L && newOfficialSec >= prevExpectedTotalSec && newOfficialSec > prevOfficialSec) {
                pendingDiffSec = 0L
            } else if (prevOfficialSec > 0L && newOfficialSec > prevOfficialSec) {
                val credited = newOfficialSec - prevOfficialSec
                pendingDiffSec = (pendingDiffSec - credited).coerceAtLeast(0L)
            }
            syncedOfficialListenSec = newOfficialSec
            if (syncedRawServerDsec <= 0L || newOfficialSec > syncedRawServerDsec) {
                syncedRawServerDsec = maxOf(syncedRawServerDsec, rawProfileSec)
            }
            saveUserDataForUser(userId, syncedOfficialListenSec, syncedRawServerDsec, pendingDiffSec, immediate = true)
            val totalSec = newOfficialSec + pendingDiffSec
            _gradeInfo.update { cur ->
                val updatedLevel = if (officialLevel > 0) maxOf(cur.level, officialLevel) else cur.level
                cur.copy(level = updatedLevel).withUpdatedSeconds(totalSec)
            }
            val cloudSyncStale = lastCloudSyncWallMs == 0L ||
                (System.currentTimeMillis() - lastCloudSyncWallMs) >= FOREGROUND_STALE_RESYNC_MS
            shouldSyncFullGrade = _gradeInfo.value.score <= 0L || syncedRawServerDsec <= rawProfileSec || cloudSyncStale
        }
        if (shouldSyncFullGrade) {
            scope.launch {
                syncGrade(forceRefresh = true)
            }
        }
    }

    private var consecutiveReportFailures: Int = 0
    private const val MAX_CHUNK_SECONDS = 300L
    private const val AUTO_SYNC_PENDING_THRESHOLD_SEC = 180L
    private const val MIN_AUTO_SYNC_COOLDOWN_MS = 60_000L
    private const val MAX_AUTO_SYNC_COOLDOWN_MS = 300_000L
    // 放宽前台自动重同步节流至 3 分钟（手动「同步云端」与本地累积上报仍即时触发），避免切回前台高频 5 路 RSA 并发射频唤醒
    private const val FOREGROUND_STALE_RESYNC_MS = 180_000L
    private var lastAutoSyncAttemptMs: Long = 0L
    @Volatile
    private var lastCloudSyncWallMs: Long = 0L
    private var autoSyncCooldownMs: Long = MIN_AUTO_SYNC_COOLDOWN_MS
    @Volatile
    private var hasPendingCloudGradeReconcile: Boolean = false
    @Volatile
    internal var isAppForegroundAndInteractiveProvider: () -> Boolean = {
        com.concept.music.service.SystemLyricBridge.isScreenInteractiveCached
    }
    private var csccCloudSyncJob: Job? = null

    private fun safeNowElapsedMs(): Long =
        runCatching { android.os.SystemClock.elapsedRealtime() }.getOrDefault(0L)
            .takeIf { it > 0L } ?: System.currentTimeMillis()

    fun onAppForegroundResumed() {
        val pendingReconcile = hasPendingCloudGradeReconcile
        val uid = synchronized(stateLock) {
            currentUserId ?: runCatching { VipManager.accounts.state.value.currentId }.getOrNull()
        }
        if (uid.isNullOrEmpty()) {
            hasPendingCloudGradeReconcile = false
            return
        }
        val nowWall = System.currentTimeMillis()
        val isStale = lastCloudSyncWallMs == 0L || (nowWall - lastCloudSyncWallMs) >= FOREGROUND_STALE_RESYNC_MS
        if (!pendingReconcile && !isStale) return
        if (pendingReconcile) {
            hasPendingCloudGradeReconcile = false
        }
        synchronized(stateLock) {
            csccCloudSyncJob?.cancel()
            csccCloudSyncJob = scope.launch {
                delay(if (pendingReconcile) 1_500L else 800L)
                suspendRunCatching { syncGrade(forceRefresh = true) }
            }
        }
    }

    /**
     * 供「我的」页切入或下拉刷新时按节流窗口主动拉取官方云端最新听歌时长（覆盖官方 App 侧增长）。
     */
    fun syncIfStale(minIntervalMs: Long = 30_000L) {
        val uid = synchronized(stateLock) {
            currentUserId ?: runCatching { VipManager.accounts.state.value.currentId }.getOrNull()
        }
        if (uid.isNullOrEmpty() || _isSyncing.value) return
        val nowWall = System.currentTimeMillis()
        if (lastCloudSyncWallMs > 0L && (nowWall - lastCloudSyncWallMs) < minIntervalMs) return
        scope.launch {
            suspendRunCatching { syncGrade(forceRefresh = true) }
        }
    }

    fun recordPlaybackSeconds(seconds: Long, song: Song? = null) {
        if (song == null || seconds <= 0L) return
        val shouldSync: Boolean
        synchronized(stateLock) {
            val uid = currentUserId ?: return
            if (uid.isEmpty()) return
            val clampedSec = seconds.coerceIn(1L, 600L)
            pendingDiffSec = (pendingDiffSec + clampedSec).coerceAtMost(1_800L)
            saveUserDataForUser(uid, syncedOfficialListenSec, syncedRawServerDsec, pendingDiffSec, immediate = false)
            if (syncedOfficialListenSec > 0L) {
                val currentTotalSec = syncedOfficialListenSec + pendingDiffSec
                _gradeInfo.update { old ->
                    if (currentTotalSec != old.totalListenSeconds) old.withUpdatedSeconds(currentTotalSec) else old
                }
            }
            val nowElapsed = safeNowElapsedMs()
            val cooldownElapsed = lastAutoSyncAttemptMs == 0L || (nowElapsed - lastAutoSyncAttemptMs) >= autoSyncCooldownMs
            shouldSync = pendingDiffSec >= AUTO_SYNC_PENDING_THRESHOLD_SEC &&
                !_isSyncing.value &&
                cooldownElapsed
            if (shouldSync) {
                lastAutoSyncAttemptMs = nowElapsed
            }
        }
        if (shouldSync) {
            scope.launch {
                syncGrade(forceRefresh = false)
            }
        }
    }

    /**
     * 当 KugouCsccReporter 成功向 d.kugou.com 上报 10048 end 结算报文后调用：
     * 酷狗流式计算后台约在 10~15 秒内将 duration 毫秒数计入 /v4/get_grade_info 的 d_sec；
     * - 前台亮屏态：合并为 12 秒后单次权威对账（移除过早的 +2.5s 冗余唤醒）；
     * - 后台/熄屏态：仅置位待对账标记，待用户回到前台亮屏时一次性同步，消除蜂窝 RRC 尾态驻留。
     */
    fun scheduleCloudSyncAfterCscc(reportedSec: Long) {
        if (reportedSec <= 0L) return
        if (!isAppForegroundAndInteractiveProvider()) {
            hasPendingCloudGradeReconcile = true
            return
        }
        hasPendingCloudGradeReconcile = false
        synchronized(stateLock) {
            csccCloudSyncJob?.cancel()
            csccCloudSyncJob = scope.launch {
                delay(12_000L)
                if (!isAppForegroundAndInteractiveProvider()) {
                    hasPendingCloudGradeReconcile = true
                    return@launch
                }
                suspendRunCatching { syncGrade(forceRefresh = true) }
            }
        }
    }

    fun onSongCompleted(song: Song? = null, skipHistoryUpload: Boolean = false) {
        if (song != null) {
            scope.launch {
                if (!skipHistoryUpload && !song.isLocalSong && !song.isCloudSong) {
                    suspendRunCatching { VipManager.music.uploadPlayHistory(song) }
                }
                val shouldSyncNow = synchronized(stateLock) {
                    if (pendingDiffSec <= 0L) {
                        false
                    } else if (!isAppForegroundAndInteractiveProvider()) {
                        hasPendingCloudGradeReconcile = true
                        false
                    } else {
                        val nowElapsed = safeNowElapsedMs()
                        val ready = lastAutoSyncAttemptMs == 0L || (nowElapsed - lastAutoSyncAttemptMs) >= autoSyncCooldownMs
                        if (ready) lastAutoSyncAttemptMs = nowElapsed
                        ready
                    }
                }
                if (shouldSyncNow) {
                    syncGrade(forceRefresh = false)
                }
            }
        }
    }

    suspend fun syncGrade(forceRefresh: Boolean = false): Result<UserGradeInfo> = withContext(Dispatchers.IO) {
        val targetUserId = synchronized(stateLock) {
            currentUserId ?: runCatching {
                VipManager.accounts.state.value
                    .takeIf { it.auth == AuthState.READY }
                    ?.currentId
            }.getOrNull()?.also { adoptedUid ->
                if (adoptedUid.isNotEmpty()) {
                    currentUserId = adoptedUid
                    loadUserDataLocked(adoptedUid)
                }
            }
        }
        if (targetUserId.isNullOrEmpty()) return@withContext Result.failure(Exception("请先登录"))
        if (_isSyncing.value && !forceRefresh) {
            return@withContext Result.success(_gradeInfo.value)
        }

        syncMutex.withLock {
            currentCoroutineContext().ensureActive()
            if (synchronized(stateLock) { currentUserId } != targetUserId) {
                return@withLock Result.failure(CancellationException("账号已切换"))
            }
            _isSyncing.value = true
            var stateDirtyToPersist = false
            var creditedAnyPending = false
            var serverQuerySucceeded = false
            var reportSucceeded = false
            try {
                val fetcher = gradeFetcherForTest
                val serverQuery = suspendRunCatching {
                    if (fetcher != null) fetcher(null, null) else VipManager.music.userGradeInfo()
                }.getOrNull()
                if (synchronized(stateLock) { currentUserId } != targetUserId) {
                    return@withLock Result.failure(CancellationException("账号已切换"))
                }
                if (serverQuery != null && (serverQuery.level > 0 || serverQuery.totalListenSeconds > 0L)) {
                    serverQuerySucceeded = true
                    lastCloudSyncWallMs = System.currentTimeMillis()
                    synchronized(stateLock) {
                        if (currentUserId == targetUserId) {
                            val rawServerNow = serverQuery.rawServerDsec
                            val prevSyncedRawServerDsec = syncedRawServerDsec
                            val prevOfficialListenSec = syncedOfficialListenSec
                            val prevPending = pendingDiffSec
                            val prevExpectedTotalSec = prevOfficialListenSec + prevPending

                            if (rawServerNow > 0L && prevSyncedRawServerDsec > 0L && rawServerNow > prevSyncedRawServerDsec) {
                                val creditedByServer = rawServerNow - prevSyncedRawServerDsec
                                pendingDiffSec = (pendingDiffSec - creditedByServer).coerceAtLeast(0L)
                            }

                            val rawCandidateSec = serverQuery.totalListenSeconds
                            // 防护：若本次仅回退到分钟级滞后接口（如 /v3/get_my_info 返回整分钟且落后于已有权威秒数），严禁倒退显示时长
                            val isLaggingMinuteFallback = rawCandidateSec % 60L == 0L &&
                                prevOfficialListenSec > rawCandidateSec
                            val candidateSec = if (isLaggingMinuteFallback) {
                                prevOfficialListenSec
                            } else {
                                rawCandidateSec
                            }

                            if (prevOfficialListenSec > 0L && candidateSec >= prevExpectedTotalSec) {
                                pendingDiffSec = 0L
                            }
                            if (pendingDiffSec < prevPending) {
                                creditedAnyPending = true
                            }
                            syncedOfficialListenSec = candidateSec
                            if (rawServerNow > 0L) {
                                val isMinuteTruncatedLag = rawServerNow % 60L == 0L &&
                                    prevSyncedRawServerDsec > rawServerNow
                                if (!isMinuteTruncatedLag) {
                                    syncedRawServerDsec = rawServerNow
                                }
                            } else if (syncedRawServerDsec <= 0L) {
                                syncedRawServerDsec = syncedOfficialListenSec
                            }
                            stateDirtyToPersist = true
                            val optimisticSec = syncedOfficialListenSec + pendingDiffSec
                            _gradeInfo.value = serverQuery.withUpdatedSeconds(optimisticSec)
                        }
                    }
                } else {
                    synchronized(stateLock) {
                        if (currentUserId == targetUserId) {
                            consecutiveReportFailures = (consecutiveReportFailures + 1).coerceAtMost(4)
                            autoSyncCooldownMs = (MIN_AUTO_SYNC_COOLDOWN_MS shl (consecutiveReportFailures - 1))
                                .coerceAtMost(MAX_AUTO_SYNC_COOLDOWN_MS)
                            lastAutoSyncAttemptMs = safeNowElapsedMs()
                        }
                    }
                }

                val (toReportDiff, toReportDsec) = synchronized(stateLock) {
                    if (currentUserId == targetUserId && pendingDiffSec > 0L && syncedRawServerDsec > 0L) {
                        val diff = pendingDiffSec.coerceIn(1L, MAX_CHUNK_SECONDS)
                        diff to (syncedRawServerDsec + diff)
                    } else 0L to 0L
                }

                if (toReportDiff > 0L && toReportDsec > 0L) {
                    currentCoroutineContext().ensureActive()
                    val reportResult = if (fetcher != null) {
                        fetcher(toReportDsec, toReportDiff)
                    } else {
                        VipManager.music.userGradeInfo(dSec = toReportDsec, diffSec = toReportDiff)
                    }
                    synchronized(stateLock) {
                        if (currentUserId == targetUserId) {
                            if (reportResult.level > 0 || reportResult.totalListenSeconds > 0L) {
                                reportSucceeded = true
                                lastCloudSyncWallMs = System.currentTimeMillis()
                                val rawAfterReport = reportResult.rawServerDsec
                                val prevSyncedRawAfterReport = syncedRawServerDsec
                                val prevOfficialAfterReport = syncedOfficialListenSec
                                val prevPendingAfterReport = pendingDiffSec
                                val prevExpectedTotalAfterReport = prevOfficialAfterReport + prevPendingAfterReport
                                if (rawAfterReport > 0L && prevSyncedRawAfterReport > 0L && rawAfterReport > prevSyncedRawAfterReport) {
                                    val credited = rawAfterReport - prevSyncedRawAfterReport
                                    pendingDiffSec = (pendingDiffSec - credited).coerceAtLeast(0L)
                                    syncedRawServerDsec = rawAfterReport
                                    syncedOfficialListenSec = maxOf(syncedOfficialListenSec, reportResult.totalListenSeconds)
                                }
                                if (prevOfficialAfterReport > 0L && reportResult.totalListenSeconds >= prevExpectedTotalAfterReport) {
                                    pendingDiffSec = 0L
                                    syncedOfficialListenSec = maxOf(syncedOfficialListenSec, reportResult.totalListenSeconds)
                                }
                                if (pendingDiffSec < prevPendingAfterReport) {
                                    creditedAnyPending = true
                                }
                                if (creditedAnyPending || pendingDiffSec < AUTO_SYNC_PENDING_THRESHOLD_SEC) {
                                    consecutiveReportFailures = 0
                                    autoSyncCooldownMs = MIN_AUTO_SYNC_COOLDOWN_MS
                                } else {
                                    // 服务端尚未入账：应用指数退避冷却（60s -> 120s -> 240s -> 300s），杜绝 1Hz 同步风暴
                                    consecutiveReportFailures = (consecutiveReportFailures + 1).coerceAtMost(4)
                                    autoSyncCooldownMs = (MIN_AUTO_SYNC_COOLDOWN_MS shl (consecutiveReportFailures - 1))
                                        .coerceAtMost(MAX_AUTO_SYNC_COOLDOWN_MS)
                                }
                                lastAutoSyncAttemptMs = safeNowElapsedMs()
                                stateDirtyToPersist = true
                                val displaySec = syncedOfficialListenSec + pendingDiffSec
                                _gradeInfo.value = reportResult.withUpdatedSeconds(displaySec)
                            } else {
                                consecutiveReportFailures = (consecutiveReportFailures + 1).coerceAtMost(4)
                                autoSyncCooldownMs = (MIN_AUTO_SYNC_COOLDOWN_MS shl (consecutiveReportFailures - 1))
                                    .coerceAtMost(MAX_AUTO_SYNC_COOLDOWN_MS)
                                lastAutoSyncAttemptMs = safeNowElapsedMs()
                            }
                        }
                    }
                } else if (creditedAnyPending) {
                    synchronized(stateLock) {
                        consecutiveReportFailures = 0
                        autoSyncCooldownMs = MIN_AUTO_SYNC_COOLDOWN_MS
                        lastAutoSyncAttemptMs = safeNowElapsedMs()
                    }
                }

                if (stateDirtyToPersist) {
                    synchronized(stateLock) {
                        if (currentUserId == targetUserId) {
                            saveUserDataForUser(targetUserId, syncedOfficialListenSec, syncedRawServerDsec, pendingDiffSec, immediate = true)
                        }
                    }
                }

                if (!serverQuerySucceeded && !reportSucceeded) {
                    Result.failure(Exception("未能从云端获取最新听歌时长，请稍后重试"))
                } else {
                    Result.success(_gradeInfo.value)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                synchronized(stateLock) {
                    if (currentUserId == targetUserId) {
                        consecutiveReportFailures = (consecutiveReportFailures + 1).coerceAtMost(4)
                        autoSyncCooldownMs = (MIN_AUTO_SYNC_COOLDOWN_MS shl (consecutiveReportFailures - 1))
                            .coerceAtMost(MAX_AUTO_SYNC_COOLDOWN_MS)
                        lastAutoSyncAttemptMs = safeNowElapsedMs()
                        if (stateDirtyToPersist) {
                            saveUserDataForUser(targetUserId, syncedOfficialListenSec, syncedRawServerDsec, pendingDiffSec, immediate = true)
                        }
                    }
                }
                Result.failure(e)
            } finally {
                _isSyncing.value = false
            }
        }
    }

    internal fun resetForTest(
        sharedPrefs: SharedPreferences?,
        userId: String? = null,
        debounceDelayMs: Long = 3_000L,
        gradeFetcher: (suspend (dSec: Long?, diffSec: Long?) -> UserGradeInfo)? = null
    ) {
        synchronized(stateLock) {
            saveJob?.cancel()
            saveJob = null
            pendingDebouncedSnapshot = null
            csccCloudSyncJob?.cancel()
            csccCloudSyncJob = null
            consecutiveReportFailures = 0
            lastAutoSyncAttemptMs = 0L
            lastCloudSyncWallMs = 0L
            autoSyncCooldownMs = MIN_AUTO_SYNC_COOLDOWN_MS
            hasPendingCloudGradeReconcile = false
            saveGeneration = 0L
            this.debounceDelayMs = debounceDelayMs
            gradeFetcherForTest = gradeFetcher
            prefs = sharedPrefs
            currentUserId = userId
            syncedOfficialListenSec = 0L
            syncedRawServerDsec = 0L
            pendingDiffSec = 0L
            _gradeInfo.value = UserGradeInfo()
            _isSyncing.value = false
            if (!userId.isNullOrEmpty()) {
                loadUserDataLocked(userId)
            }
        }
    }

    internal fun snapshotStateForTest(): Triple<Long, Long, Long> = synchronized(stateLock) {
        Triple(syncedOfficialListenSec, syncedRawServerDsec, pendingDiffSec)
    }
}
