package com.concept.music.data.recommendation

import android.content.Context
import com.concept.music.data.kugou.KugouSigner
import com.concept.music.data.model.Song
import com.concept.music.data.repository.LocalListenStatsRepository
import com.concept.music.util.AtomicFilePersistence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.pow

data class ArtistImplicitSignal(
    val displayName: String = "",
    val fmCompletedCount: Int = 0,
    val fmLikedCount: Int = 0,
    val fmQuickSkipCount: Int = 0,
    val lastQuickSkipMs: Long = 0L,
    val explicitPenalty: Double = 0.0,
    val lastUpdatedMs: Long = 0L
) {
    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): ArtistImplicitSignal = ArtistImplicitSignal(
        displayName = ((displayName as Any?) as? String) ?: "",
        fmCompletedCount = fmCompletedCount.coerceAtLeast(0),
        fmLikedCount = fmLikedCount.coerceAtLeast(0),
        fmQuickSkipCount = fmQuickSkipCount.coerceAtLeast(0),
        lastQuickSkipMs = lastQuickSkipMs,
        explicitPenalty = if (explicitPenalty.isFinite()) explicitPenalty else 0.0,
        lastUpdatedMs = lastUpdatedMs
    )
}

data class FmPositiveRecord(
    val songKey: String = "",
    val song: Song = Song(id = "", title = "", artist = ""),
    val score: Double = 0.0,
    val timestampMs: Long = 0L
) {
    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): FmPositiveRecord = FmPositiveRecord(
        songKey = ((songKey as Any?) as? String) ?: "",
        song = ((song as Any?) as? Song)?.sanitizeFromJson() ?: Song(id = "", title = "", artist = ""),
        score = if (score.isFinite()) score else 0.0,
        timestampMs = timestampMs
    )
}

data class BetaBanditArm(
    val alpha: Double = PersonalTasteProfileRepository.BANDIT_PRIOR_ALPHA,
    val beta: Double = PersonalTasteProfileRepository.BANDIT_PRIOR_BETA,
    val lastUpdatedMs: Long = 0L
) {
    fun sanitizeFromJson(): BetaBanditArm = BetaBanditArm(
        alpha = if (alpha.isFinite()) alpha.coerceIn(0.5, 80.0) else PersonalTasteProfileRepository.BANDIT_PRIOR_ALPHA,
        beta = if (beta.isFinite()) beta.coerceIn(0.5, 80.0) else PersonalTasteProfileRepository.BANDIT_PRIOR_BETA,
        lastUpdatedMs = lastUpdatedMs.coerceAtLeast(0L)
    )
}

internal data class PersistedTasteProfile(
    val version: Int = 2,
    val artistSignals: MutableMap<String, ArtistImplicitSignal> = LinkedHashMap(),
    val probeRejectStreaks: MutableMap<String, Int> = LinkedHashMap(),
    val probeRejectLastAtMs: MutableMap<String, Long> = LinkedHashMap(),
    val probeAcceptCounts: MutableMap<String, Int> = LinkedHashMap(),
    val songCooldownUntilMs: MutableMap<String, Long> = LinkedHashMap(),
    val fmQuickSkipTotal: Int = 0,
    val fmPositiveTotal: Int = 0,
    // timeSlotKey -> (featureKey "lang:L1" or "style:1" -> weighted score)
    val timeSlotFeatureScores: MutableMap<String, MutableMap<String, Double>> = LinkedHashMap(),
    val timeSlotEventCounts: MutableMap<String, Int> = LinkedHashMap(),
    val timeSlotLastUpdatedMs: MutableMap<String, Long> = LinkedHashMap(),
    val recentFmPositives: MutableList<FmPositiveRecord> = ArrayList(),
    // 语种/曲风级折扣汤普森采样 Beta 分布臂（key: "lang:L3" / "style:16"）
    val banditArms: MutableMap<String, BetaBanditArm> = LinkedHashMap(),
    // 用户点击「重置日常听歌习惯记录」的时间戳水位线（>0 时忽略重置前的本地统计与旧红心对口味权重的影响）
    val tasteResetAtMs: Long = 0L
) {
    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): PersistedTasteProfile {
        val cleanArtists = LinkedHashMap<String, ArtistImplicitSignal>()
        ((artistSignals as Any?) as? Map<*, *>)?.forEach { (k, v) ->
            val key = k as? String
            val sig = v as? ArtistImplicitSignal
            if (!key.isNullOrBlank() && sig != null) {
                cleanArtists[key] = sig.sanitizeFromJson()
            }
        }
        fun cleanIntMutableMap(raw: Any?): MutableMap<String, Int> {
            val out = LinkedHashMap<String, Int>()
            (raw as? Map<*, *>)?.forEach { (k, v) ->
                val key = k as? String ?: return@forEach
                val num = (v as? Number)?.toInt() ?: return@forEach
                if (key.isNotBlank()) out[key] = num
            }
            return out
        }
        fun cleanLongMutableMap(raw: Any?): MutableMap<String, Long> {
            val out = LinkedHashMap<String, Long>()
            (raw as? Map<*, *>)?.forEach { (k, v) ->
                val key = k as? String ?: return@forEach
                val ts = (v as? Number)?.toLong() ?: return@forEach
                if (key.isNotBlank()) out[key] = ts
            }
            return out
        }
        val cleanSlotScores = LinkedHashMap<String, MutableMap<String, Double>>()
        ((timeSlotFeatureScores as Any?) as? Map<*, *>)?.forEach { (k, v) ->
            val slotKey = k as? String ?: return@forEach
            val innerRaw = v as? Map<*, *> ?: return@forEach
            if (slotKey.isBlank()) return@forEach
            val innerClean = LinkedHashMap<String, Double>()
            for ((fk, fv) in innerRaw) {
                val fKey = fk as? String ?: continue
                val fVal = (fv as? Number)?.toDouble() ?: continue
                if (fKey.isNotBlank() && fVal.isFinite()) {
                    innerClean[fKey] = fVal
                }
            }
            cleanSlotScores[slotKey] = innerClean
        }
        val cleanPositives = ArrayList<FmPositiveRecord>()
        ((recentFmPositives as Any?) as? Iterable<*>)?.forEach { item ->
            if (item is FmPositiveRecord) {
                cleanPositives.add(item.sanitizeFromJson())
            }
        }
        val cleanBanditArms = LinkedHashMap<String, BetaBanditArm>()
        ((banditArms as Any?) as? Map<*, *>)?.forEach { (k, v) ->
            val key = k as? String
            val arm = v as? BetaBanditArm
            if (!key.isNullOrBlank() && arm != null) {
                cleanBanditArms[key] = arm.sanitizeFromJson()
            }
        }
        return PersistedTasteProfile(
            version = version.coerceAtLeast(1),
            artistSignals = cleanArtists,
            probeRejectStreaks = cleanIntMutableMap(probeRejectStreaks as Any?),
            probeRejectLastAtMs = cleanLongMutableMap(probeRejectLastAtMs as Any?),
            probeAcceptCounts = cleanIntMutableMap(probeAcceptCounts as Any?),
            songCooldownUntilMs = cleanLongMutableMap(songCooldownUntilMs as Any?),
            fmQuickSkipTotal = fmQuickSkipTotal.coerceAtLeast(0),
            fmPositiveTotal = fmPositiveTotal.coerceAtLeast(0),
            timeSlotFeatureScores = cleanSlotScores,
            timeSlotEventCounts = cleanIntMutableMap(timeSlotEventCounts as Any?),
            timeSlotLastUpdatedMs = cleanLongMutableMap(timeSlotLastUpdatedMs as Any?),
            recentFmPositives = cleanPositives,
            banditArms = cleanBanditArms,
            tasteResetAtMs = tasteResetAtMs.coerceAtLeast(0L)
        )
    }
}

/**
 * 供精排与召回消费的瞬时画像快照（融合全站长期统计 + 时间衰减 + FM 隐式交互 + 4 时段分布）
 */
data class TasteScoringSnapshot(
    val userId: String?,
    val artistAffinity: Map<String, Double>,
    val languageAffinity: Map<String, Double>,
    val styleAffinity: Map<String, Double>,
    val currentSlot: ListenTimeSlot,
    val timeSlotEnabled: Boolean,
    val timeSlotDeltaByFeature: Map<String, Double>,
    val artistPenalty: Map<String, Double>,
    val probeRejectStreaks: Map<String, Int>,
    val cooldownSongKeys: Set<String>,
    val recentlyPlayed7dKeys: Set<String>,
    val familiarRediscoveryCandidates: List<Song>,
    val topTasteSeeds: List<Song>,
    val habitualTopArtistsLower: Set<String>,
    val summary: TasteProfileSummary,
    val banditArmParams: Map<String, Pair<Double, Double>> = emptyMap(),
    val boostedLanguageSeeds: Map<String, List<Song>> = emptyMap(),
    val collectedSongKeys: Set<String> = emptySet(),
    val collectedTrackKeys: Set<String> = emptySet(),
    val isTasteResetClean: Boolean = false
)

/**
 * 微风本地长期听歌画像与隐式反馈仓库（按 userId 隔离持久化）：
 * - 全站正向底色：融合本机周/月/总听歌统计 + 红心收藏 + FM 完播/循环，遵循半衰期 45 天衰减公式 `w(t) = 0.25 + 0.75 * 2^(-Δd/45)`；
 * - FM 专属隐式负反馈：仅在「猜你喜欢」播放队列内采集秒切（2.5s~15s，过滤 <2.5s 误触/快速翻歌）信号，触发 30 天单曲冷却、温和歌手降权与尝鲜探针指数收敛 `0.45^streak`；
 * - 4 时段轻度感知：单时段累计有效收听 >= 15 首后启用，精排微调严格封顶 ±10%；
 * - 久违熟歌池：自动沉淀红心/高完播且距今 >= 7 天未听的珍藏曲目，供「熟悉 / 平衡」模式自然回味；
 * - 支持一键「重置本地隐式权重」（仅清空秒切惩罚、探针收敛与冷却，不动统计/红心/黑名单）。
 */
open class PersonalTasteProfileRepository(
    private val context: Context?,
    private val customStoreDir: File? = null
) {
    companion object {
        const val DAY_MS = 86_400_000L
        const val HALF_LIFE_DAYS = 45.0
        const val FM_SHOWN_COOLDOWN_MS = 72L * 3_600_000L
        const val FM_QUICK_SKIP_COOLDOWN_MS = 30L * DAY_MS
        const val RECENTLY_PLAYED_COOLDOWN_MS = 7L * DAY_MS
        const val QUICK_SKIP_MIN_MS = 2_500L
        const val QUICK_SKIP_THRESHOLD_MS = 15_000L
        const val TIME_SLOT_ACTIVATION_MIN_EVENTS = 15
        const val TIME_SLOT_MAX_DELTA = 0.10
        const val PROBE_DECAY_BASE = 0.45
        const val PROBE_STREAK_DECAY_DAYS = 7L
        const val BANDIT_PRIOR_ALPHA = 1.5
        const val BANDIT_PRIOR_BETA = 1.5
        const val BANDIT_HALF_LIFE_DAYS = 14.0
        private const val BANDIT_MAX_EVIDENCE = 60.0
        private const val TIME_SLOT_HALF_LIFE_DAYS = 60.0
        private const val ARTIST_SKIP_COOLDOWN_MS = 14L * DAY_MS
        private const val MAX_COOLDOWN_ENTRIES = 1_600
        private const val MAX_FM_POSITIVES = 120
        internal const val MAX_ARTIST_SIGNALS = 500
        private const val PERSIST_DEBOUNCE_MS = 1_500L
        private val CHINA_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
        private val SAFE_FILE_KEY_REGEX = Regex("[^a-zA-Z0-9_.-]")
        private val ARTIST_SPLIT_DELIMS = arrayOf("、", "/", "&", ",", "，", "feat.", "Feat.", "FT.")

        private fun resolveUserZone(): ZoneId =
            runCatching { ZoneId.systemDefault() }.getOrDefault(CHINA_ZONE)

        /**
         * 折扣汤普森采样（DS-TS）Beta 分布时间衰减：将超出均匀先验 `(1.5, 1.5)` 的历史证据按 14 天半衰期平滑回落至先验。
         */
        fun computeDiscountedBanditArm(arm: BetaBanditArm, nowMs: Long): Pair<Double, Double> {
            val elapsedMs = if (arm.lastUpdatedMs > 0L) (nowMs - arm.lastUpdatedMs).coerceAtLeast(0L) else 0L
            val elapsedDays = elapsedMs.toDouble() / DAY_MS.toDouble()
            val gamma = 2.0.pow(-elapsedDays / BANDIT_HALF_LIFE_DAYS)
            val effAlpha = BANDIT_PRIOR_ALPHA + (arm.alpha - BANDIT_PRIOR_ALPHA).coerceAtLeast(0.0) * gamma
            val effBeta = BANDIT_PRIOR_BETA + (arm.beta - BANDIT_PRIOR_BETA).coerceAtLeast(0.0) * gamma
            return effAlpha to effBeta
        }

        /**
         * 降权语种探针连续拒绝计数自然回暖：每 7 天无新拒绝自动 -1，避免永久锁死。
         */
        fun computeDecayedProbeStreak(rawStreak: Int, lastRejectAtMs: Long, nowMs: Long): Int {
            if (rawStreak <= 0) return 0
            if (lastRejectAtMs <= 0L) return rawStreak.coerceAtMost(8)
            val elapsedMs = (nowMs - lastRejectAtMs).coerceAtLeast(0L)
            val recoveredSteps = (elapsedMs / (PROBE_STREAK_DECAY_DAYS * DAY_MS)).toInt()
            return (rawStreak.coerceAtMost(8) - recoveredSteps).coerceAtLeast(0)
        }

        /**
         * 时间衰减公式：w(t) = 0.25 + 0.75 * 2^(-Δd / 45)
         */
        fun computeTimeDecayWeight(elapsedMs: Long): Double {
            val safeDays = (elapsedMs.coerceAtLeast(0L).toDouble()) / DAY_MS.toDouble()
            return 0.25 + 0.75 * 2.0.pow(-safeDays / HALF_LIFE_DAYS)
        }

        /**
         * 尝鲜模式降权语种破圈探针概率衰减因子：0.45 ^ rejectStreak
         */
        fun computeProbeMultiplier(rejectStreak: Int): Double {
            if (rejectStreak <= 0) return 1.0
            return PROBE_DECAY_BASE.pow(rejectStreak.coerceAtMost(8))
        }

        private fun validHash32LowerOrNull(raw: String): String? {
            val len = raw.length
            if (len < 32) return null
            if (len == 32 && raw[0] > ' ' && raw[31] > ' ') {
                var hasUpper = false
                for (i in 0 until 32) {
                    if (raw[i] in 'A'..'Z') {
                        hasUpper = true
                        break
                    }
                }
                return if (!hasUpper) raw else raw.lowercase(Locale.ROOT)
            }
            val t = raw.trim()
            return if (t.length == 32) t.lowercase(Locale.ROOT) else null
        }

        fun normalizeSongKey(song: Song): String {
            validHash32LowerOrNull(song.hash)?.let { return "h:$it" }
            validHash32LowerOrNull(song.hashHiRes)?.let { return "h:$it" }
            validHash32LowerOrNull(song.hashFlac)?.let { return "h:$it" }
            validHash32LowerOrNull(song.hash320)?.let { return "h:$it" }
            validHash32LowerOrNull(song.hash128)?.let { return "h:$it" }
            if (song.albumAudioId > 0L) return "aa:${song.albumAudioId}"
            if (song.audioId > 0L) return "a:${song.audioId}"
            if (song.id.isNotBlank()) return "id:${song.id.trim().lowercase(Locale.ROOT)}"
            return "ta:${song.title.trim().lowercase(Locale.ROOT)}|${song.artist.trim().lowercase(Locale.ROOT)}"
        }

        private fun hasArtistSplitSeparator(s: String): Boolean {
            for (i in 0 until s.length) {
                val ch = s[i]
                if (ch == '、' || ch == '/' || ch == '&' || ch == ',' || ch == '，' || ch == '.') {
                    return true
                }
            }
            return false
        }

        private fun isIgnoredArtistToken(s: String): Boolean =
            s.isEmpty() || s == "未知歌手" || s == "群星" || s == "云盘曲目"

        private fun lowercaseFast(s: String): String {
            for (i in 0 until s.length) {
                if (s[i] in 'A'..'Z') return s.lowercase(Locale.ROOT)
            }
            return s
        }

        fun splitNormalizedArtists(rawArtist: String): List<String> {
            val trimmed = rawArtist.trim()
            if (trimmed.isEmpty()) return emptyList()
            if (!hasArtistSplitSeparator(trimmed)) {
                return if (isIgnoredArtistToken(trimmed)) emptyList() else listOf(trimmed)
            }
            return trimmed.split(*ARTIST_SPLIT_DELIMS)
                .map { it.trim() }
                .filter { !isIgnoredArtistToken(it) }
                .distinctBy { lowercaseFast(it) }
        }

        /**
         * 零正则单遍手写歌手名拆分与小写归一化（消除高频精排中 `String.split(*vararg)` 的临时对象风暴）。
         */
        internal fun splitNormalizedArtistsLower(rawArtist: String): List<String> {
            val len = rawArtist.length
            var start = 0
            while (start < len && rawArtist[start] <= ' ') start++
            var end = len
            while (end > start && rawArtist[end - 1] <= ' ') end--
            if (start >= end) return emptyList()

            val result = ArrayList<String>(2)
            var segStart = start
            var i = start

            fun flush(segEnd: Int) {
                var s = segStart
                var e = segEnd
                while (s < e && rawArtist[s] <= ' ') s++
                while (e > s && rawArtist[e - 1] <= ' ') e--
                if (s >= e) return
                val tok = if (s == 0 && e == len) rawArtist else rawArtist.substring(s, e)
                if (isIgnoredArtistToken(tok)) return
                val low = lowercaseFast(tok)
                if (result.isEmpty() || (result.size == 1 && result[0] != low) || low !in result) {
                    result.add(low)
                }
            }

            while (i < end) {
                val ch = rawArtist[i]
                if (ch == '、' || ch == '/' || ch == '&' || ch == ',' || ch == '，') {
                    flush(i)
                    i++
                    segStart = i
                    continue
                }
                if ((ch == 'f' || ch == 'F') && i + 5 <= end &&
                    (rawArtist.regionMatches(i, "feat.", 0, 5) || rawArtist.regionMatches(i, "Feat.", 0, 5))
                ) {
                    flush(i)
                    i += 5
                    segStart = i
                    continue
                }
                if (ch == 'F' && i + 3 <= end && rawArtist.regionMatches(i, "FT.", 0, 3)) {
                    flush(i)
                    i += 3
                    segStart = i
                    continue
                }
                i++
            }
            flush(end)
            return result
        }
    }

    private val storeDir: File? by lazy {
        customStoreDir ?: runCatching {
            context?.applicationContext?.filesDir?.resolve("personal_taste_profile")?.apply {
                if (!exists()) mkdirs()
            }
        }.getOrNull()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val memoryProfiles = ConcurrentHashMap<String, PersistedTasteProfile>()
    private val persistLock = Any()
    private val pendingPersistJobs = HashMap<String, Job>()
    private val dirtyKeys = HashSet<String>()
    private val inFlightWrites = AtomicInteger(0)

    private val _profileVersion = MutableStateFlow(0L)
    val profileVersion: StateFlow<Long> = _profileVersion.asStateFlow()

    private val _resetVersion = MutableStateFlow(0L)
    val resetVersion: StateFlow<Long> = _resetVersion.asStateFlow()

    private fun userKey(userId: String?): String =
        "taste_${userId?.trim()?.takeIf { it.isNotBlank() } ?: "guest"}"

    /**
     * 仅释放非当前活跃且无待落盘脏数据的账号画像内存副本（绝不删除磁盘文件）。
     */
    fun trimMemoryCaches(activeUserId: String?) {
        val activeKey = userKey(activeUserId)
        synchronized(persistLock) {
            val iter = memoryProfiles.keys.iterator()
            while (iter.hasNext()) {
                val k = iter.next()
                if (k != activeKey && k !in dirtyKeys && pendingPersistJobs[k]?.isActive != true) {
                    iter.remove()
                }
            }
        }
    }

    private fun fileFor(key: String): File? {
        val dir = storeDir ?: return null
        if (!dir.exists()) runCatching { dir.mkdirs() }
        val safe = key.replace(SAFE_FILE_KEY_REGEX, "_")
        return File(dir, "$safe.json")
    }

    private fun cloneProfileSnapshot(profile: PersistedTasteProfile): PersistedTasteProfile =
        PersistedTasteProfile(
            version = profile.version,
            artistSignals = LinkedHashMap(profile.artistSignals),
            probeRejectStreaks = LinkedHashMap(profile.probeRejectStreaks),
            probeRejectLastAtMs = LinkedHashMap(profile.probeRejectLastAtMs),
            probeAcceptCounts = LinkedHashMap(profile.probeAcceptCounts),
            songCooldownUntilMs = LinkedHashMap(profile.songCooldownUntilMs),
            fmQuickSkipTotal = profile.fmQuickSkipTotal,
            fmPositiveTotal = profile.fmPositiveTotal,
            timeSlotFeatureScores = LinkedHashMap<String, MutableMap<String, Double>>().apply {
                profile.timeSlotFeatureScores.forEach { (k, v) -> put(k, LinkedHashMap(v)) }
            },
            timeSlotEventCounts = LinkedHashMap(profile.timeSlotEventCounts),
            timeSlotLastUpdatedMs = LinkedHashMap(profile.timeSlotLastUpdatedMs),
            recentFmPositives = ArrayList(profile.recentFmPositives),
            banditArms = LinkedHashMap(profile.banditArms),
            tasteResetAtMs = profile.tasteResetAtMs
        )

    @Synchronized
    private fun loadProfile(userId: String?): PersistedTasteProfile {
        val key = userKey(userId)
        memoryProfiles[key]?.let { return it }
        val f = fileFor(key)
        val loaded = if (f != null && f.exists()) {
            try {
                val parsed = f.bufferedReader(Charsets.UTF_8).use { reader ->
                    KugouSigner.gson.fromJson(reader, PersistedTasteProfile::class.java)
                }?.sanitizeFromJson()
                if (parsed == null) {
                    AtomicFilePersistence.backupCorruptFileIfNeeded(f)
                    PersistedTasteProfile()
                } else {
                    parsed
                }
            } catch (_: Throwable) {
                AtomicFilePersistence.backupCorruptFileIfNeeded(f)
                PersistedTasteProfile()
            }
        } else {
            PersistedTasteProfile()
        }
        pruneArtistSignals(loaded, System.currentTimeMillis())
        memoryProfiles[key] = loaded
        return loaded
    }

    @Synchronized
    private fun takeDirtySnapshotIfNeeded(key: String): PersistedTasteProfile? {
        val wasDirty = synchronized(persistLock) {
            dirtyKeys.remove(key)
        }
        if (!wasDirty) return null
        val profile = memoryProfiles[key] ?: return null
        return cloneProfileSnapshot(profile)
    }

    private fun flushKeyOnIo(key: String) {
        val snapshot = takeDirtySnapshotIfNeeded(key) ?: return
        val f = fileFor(key) ?: return
        inFlightWrites.incrementAndGet()
        try {
            runCatching {
                AtomicFilePersistence.writeJsonAtomically(f) { writer ->
                    KugouSigner.gson.toJson(snapshot, writer)
                }
            }
        } finally {
            inFlightWrites.decrementAndGet()
        }
    }

    private fun persistAsync(
        userId: String?,
        profile: PersistedTasteProfile,
        immediate: Boolean = false
    ) {
        val key = userKey(userId)
        memoryProfiles[key] = profile
        _profileVersion.value = _profileVersion.value + 1L
        if (storeDir == null) return
        synchronized(persistLock) {
            dirtyKeys.add(key)
            pendingPersistJobs.remove(key)?.cancel()
            lateinit var job: Job
            job = ioScope.launch {
                try {
                    if (!immediate) delay(PERSIST_DEBOUNCE_MS)
                    flushKeyOnIo(key)
                } finally {
                    synchronized(persistLock) {
                        if (pendingPersistJobs[key] === job) {
                            pendingPersistJobs.remove(key)
                        }
                    }
                }
            }
            pendingPersistJobs[key] = job
        }
    }

    /**
     * 立即落盘防抖队列中所有待写画像（或指定 userId 的画像），
     * 在非主线程调用时会同步等待串行 IO 写入（含已在途写盘）完成，用于切账号、进程退出前及单测持久化校验兜底。
     */
    fun flush(userId: String? = null) {
        if (storeDir == null) return
        val keysToFlush: List<String> = synchronized(this) {
            synchronized(persistLock) {
                val targets = if (userId != null) {
                    val k = userKey(userId)
                    if (k in dirtyKeys || k in pendingPersistJobs) listOf(k) else emptyList()
                } else {
                    (dirtyKeys + pendingPersistJobs.keys).toList()
                }
                targets.forEach { k ->
                    pendingPersistJobs.remove(k)?.cancel()
                }
                targets.filter { it in dirtyKeys }
            }
        }
        if (keysToFlush.isEmpty() && inFlightWrites.get() <= 0) return
        val latch = CountDownLatch(1)
        ioScope.launch {
            try {
                for (k in keysToFlush) {
                    flushKeyOnIo(k)
                }
            } finally {
                latch.countDown()
            }
        }
        val isMainThread = runCatching {
            val myLooper = android.os.Looper.myLooper()
            myLooper != null && myLooper == android.os.Looper.getMainLooper()
        }.getOrDefault(false)
        if (!isMainThread) {
            runCatching { latch.await(5L, TimeUnit.SECONDS) }
        }
    }

    private fun computeArtistSignalRetentionWeight(sig: ArtistImplicitSignal, nowMs: Long): Double {
        val rawStrength = sig.fmLikedCount * 3.0 +
            sig.fmCompletedCount * 1.5 +
            sig.explicitPenalty * 2.0 +
            sig.fmQuickSkipCount * 0.8
        val refTs = maxOf(sig.lastUpdatedMs, sig.lastQuickSkipMs)
        val elapsed = if (refTs > 0L) (nowMs - refTs).coerceAtLeast(0L) else 365L * DAY_MS
        val decay = computeTimeDecayWeight(elapsed)
        return rawStrength * decay
    }

    private fun pruneArtistSignals(profile: PersistedTasteProfile, nowMs: Long) {
        if (profile.artistSignals.size <= MAX_ARTIST_SIGNALS) return
        val keptKeys = profile.artistSignals.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, ArtistImplicitSignal>> {
                    computeArtistSignalRetentionWeight(it.value, nowMs)
                }.thenByDescending { maxOf(it.value.lastUpdatedMs, it.value.lastQuickSkipMs) }
            )
            .take(MAX_ARTIST_SIGNALS)
            .map { it.key }
            .toHashSet()
        val iter = profile.artistSignals.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().key !in keptKeys) iter.remove()
        }
    }

    private fun pruneCooldowns(profile: PersistedTasteProfile, nowMs: Long) {
        if (profile.songCooldownUntilMs.size <= MAX_COOLDOWN_ENTRIES / 2) return
        val iter = profile.songCooldownUntilMs.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value <= nowMs) iter.remove()
        }
        if (profile.songCooldownUntilMs.size > MAX_COOLDOWN_ENTRIES) {
            val overflow = profile.songCooldownUntilMs.entries
                .sortedBy { it.value }
                .take(profile.songCooldownUntilMs.size - MAX_COOLDOWN_ENTRIES)
                .map { it.key }
            overflow.forEach { profile.songCooldownUntilMs.remove(it) }
        }
    }

    private fun updateBanditArm(
        profile: PersistedTasteProfile,
        featureKey: String,
        successDelta: Double,
        failureDelta: Double,
        nowMs: Long
    ) {
        if (featureKey.isBlank() || (successDelta == 0.0 && failureDelta == 0.0)) return
        val prev = profile.banditArms[featureKey]
        val (baseAlpha, baseBeta) = if (prev != null) {
            computeDiscountedBanditArm(prev, nowMs)
        } else {
            BANDIT_PRIOR_ALPHA to BANDIT_PRIOR_BETA
        }
        val nextAlpha = (baseAlpha + successDelta).coerceIn(BANDIT_PRIOR_ALPHA, BANDIT_PRIOR_ALPHA + BANDIT_MAX_EVIDENCE)
        val nextBeta = (baseBeta + failureDelta).coerceIn(BANDIT_PRIOR_BETA, BANDIT_PRIOR_BETA + BANDIT_MAX_EVIDENCE)
        profile.banditArms[featureKey] = BetaBanditArm(
            alpha = nextAlpha,
            beta = nextBeta,
            lastUpdatedMs = nowMs
        )
    }

    private fun updateBanditArmsForMeta(
        profile: PersistedTasteProfile,
        meta: SongTagMeta,
        langSuccess: Double = 0.0,
        langFailure: Double = 0.0,
        styleSuccess: Double = 0.0,
        styleFailure: Double = 0.0,
        nowMs: Long
    ) {
        if (meta.languageCode.isNotBlank() && (langSuccess != 0.0 || langFailure != 0.0)) {
            updateBanditArm(profile, "lang:${meta.languageCode}", langSuccess, langFailure, nowMs)
        }
        if (meta.styleIds.isNotEmpty() && (styleSuccess != 0.0 || styleFailure != 0.0)) {
            for (sid in meta.styleIds) {
                updateBanditArm(profile, "style:$sid", styleSuccess, styleFailure, nowMs)
            }
        }
    }

    private fun recordTimeSlotFeatures(
        profile: PersistedTasteProfile,
        meta: SongTagMeta,
        weight: Double,
        nowMs: Long
    ) {
        if (weight <= 0.0) return
        val hour = runCatching { Instant.ofEpochMilli(nowMs).atZone(resolveUserZone()).hour }.getOrDefault(20)
        val slot = ListenTimeSlot.fromHour(hour)
        val bucket = profile.timeSlotFeatureScores.getOrPut(slot.key) { LinkedHashMap() }
        val lastTs = profile.timeSlotLastUpdatedMs[slot.key] ?: 0L
        if (lastTs > 0L && nowMs > lastTs) {
            val elapsedDays = (nowMs - lastTs).toDouble() / DAY_MS.toDouble()
            if (elapsedDays >= 1.0 && bucket.isNotEmpty()) {
                val decay = 2.0.pow(-elapsedDays / TIME_SLOT_HALF_LIFE_DAYS)
                val iter = bucket.entries.iterator()
                while (iter.hasNext()) {
                    val e = iter.next()
                    val v = e.value * decay
                    if (v < 0.02) iter.remove() else e.setValue(v)
                }
            }
        }
        profile.timeSlotLastUpdatedMs[slot.key] = nowMs
        profile.timeSlotEventCounts[slot.key] = (profile.timeSlotEventCounts[slot.key] ?: 0) + 1
        if (meta.languageCode.isNotBlank()) {
            val lk = "lang:${meta.languageCode}"
            bucket[lk] = (bucket[lk] ?: 0.0) + weight
        }
        for (sid in meta.styleIds) {
            val sk = "style:$sid"
            bucket[sk] = (bucket[sk] ?: 0.0) + weight * 0.85
        }
    }

    /**
     * 记录单次播放结算信号（全站正向均采集，FM 秒切负反馈严格限定在 isFromPersonalFm == true 时触发）
     */
    @Synchronized
    fun recordListenSignal(
        userId: String?,
        song: Song,
        meta: SongTagMeta,
        playedMs: Long,
        durationMs: Long,
        isFromPersonalFm: Boolean,
        isNaturalComplete: Boolean,
        isRepeat: Boolean,
        isManualSkip: Boolean,
        isReducedLanguageProbe: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val profile = loadProfile(userId)
        val songKey = normalizeSongKey(song)
        val effectiveDur = durationMs.takeIf { it > 0L } ?: song.durationMs.takeIf { it > 0L } ?: 180_000L
        val completionRatio = (playedMs.toDouble() / effectiveDur.toDouble()).coerceIn(0.0, 1.5)
        val artists = splitNormalizedArtists(song.artist)

        // 1. 猜你喜欢专属隐式「秒切」负反馈：播放 2.5s~15s 且用户主动切歌（<2.5s 视为误触/快速翻歌，不触发冷却与歌手惩罚）
        val isQuickSkip = isFromPersonalFm &&
            isManualSkip &&
            !isNaturalComplete &&
            playedMs in QUICK_SKIP_MIN_MS until QUICK_SKIP_THRESHOLD_MS &&
            completionRatio < 0.25

        if (isQuickSkip) {
            profile.songCooldownUntilMs[songKey] = maxOf(
                profile.songCooldownUntilMs[songKey] ?: 0L,
                nowMs + FM_QUICK_SKIP_COOLDOWN_MS
            )
            var nextSkipTotal = profile.fmQuickSkipTotal + 1
            for (artistName in artists) {
                val ak = artistName.lowercase(Locale.ROOT)
                val prev = profile.artistSignals[ak] ?: ArtistImplicitSignal(displayName = artistName)
                profile.artistSignals[ak] = prev.copy(
                    displayName = prev.displayName.ifBlank { artistName },
                    fmQuickSkipCount = prev.fmQuickSkipCount + 1,
                    explicitPenalty = (prev.explicitPenalty + 0.6).coerceAtMost(8.0),
                    lastQuickSkipMs = nowMs,
                    lastUpdatedMs = nowMs
                )
            }
            if (isReducedLanguageProbe && meta.languageCode.isNotBlank()) {
                val curStreak = computeDecayedProbeStreak(
                    rawStreak = profile.probeRejectStreaks[meta.languageCode] ?: 0,
                    lastRejectAtMs = profile.probeRejectLastAtMs[meta.languageCode] ?: 0L,
                    nowMs = nowMs
                )
                profile.probeRejectStreaks[meta.languageCode] = (curStreak + 1).coerceAtMost(8)
                profile.probeRejectLastAtMs[meta.languageCode] = nowMs
            }
            updateBanditArmsForMeta(
                profile = profile,
                meta = meta,
                langFailure = 1.0,
                styleFailure = 0.65,
                nowMs = nowMs
            )
            pruneCooldowns(profile, nowMs)
            pruneArtistSignals(profile, nowMs)
            val updated = profile.copy(fmQuickSkipTotal = nextSkipTotal)
            memoryProfiles[userKey(userId)] = updated
            persistAsync(userId, updated)
            return
        }

        // 2. 全站正向有效收听判定（完播 >=80% 或单曲循环或有效收听 >=30s）
        val signalWeight = when {
            isRepeat -> 2.2
            isNaturalComplete || completionRatio >= 0.80 -> 1.5
            playedMs >= 30_000L || completionRatio >= 0.45 -> 0.8
            else -> 0.0
        }
        if (signalWeight <= 0.0) return

        recordTimeSlotFeatures(profile, meta, signalWeight, nowMs)
        val baseBanditReward = when {
            isRepeat -> 1.3
            isNaturalComplete || completionRatio >= 0.80 -> 1.0
            else -> 0.5
        }
        val sourceScale = if (isFromPersonalFm) 1.0 else 0.75
        updateBanditArmsForMeta(
            profile = profile,
            meta = meta,
            langSuccess = baseBanditReward * sourceScale,
            styleSuccess = baseBanditReward * sourceScale * 0.8,
            nowMs = nowMs
        )

        if (isFromPersonalFm) {
            for (artistName in artists) {
                val ak = artistName.lowercase(Locale.ROOT)
                val prev = profile.artistSignals[ak] ?: ArtistImplicitSignal(displayName = artistName)
                profile.artistSignals[ak] = prev.copy(
                    displayName = prev.displayName.ifBlank { artistName },
                    fmCompletedCount = prev.fmCompletedCount + 1,
                    explicitPenalty = (prev.explicitPenalty - 0.5).coerceAtLeast(0.0),
                    lastUpdatedMs = nowMs
                )
            }
            if (meta.languageCode.isNotBlank() && (isNaturalComplete || completionRatio >= 0.80)) {
                // 完播降权语种探针 -> 清空连续拒绝并记录接受
                if ((profile.probeRejectStreaks[meta.languageCode] ?: 0) > 0) {
                    profile.probeRejectStreaks[meta.languageCode] = 0
                    profile.probeRejectLastAtMs.remove(meta.languageCode)
                }
                profile.probeAcceptCounts[meta.languageCode] =
                    (profile.probeAcceptCounts[meta.languageCode] ?: 0) + 1
            }
            profile.recentFmPositives.removeAll { it.songKey == songKey }
            profile.recentFmPositives.add(
                0,
                FmPositiveRecord(
                    songKey = songKey,
                    song = song.sanitizeFromJson(),
                    score = signalWeight,
                    timestampMs = nowMs
                )
            )
            if (profile.recentFmPositives.size > MAX_FM_POSITIVES) {
                profile.recentFmPositives.subList(MAX_FM_POSITIVES, profile.recentFmPositives.size).clear()
            }
            pruneArtistSignals(profile, nowMs)
            val updated = profile.copy(fmPositiveTotal = profile.fmPositiveTotal + 1)
            memoryProfiles[userKey(userId)] = updated
            persistAsync(userId, updated)
        } else {
            // 站内主动搜索/专辑/歌单有效完播或循环同样沉淀为近期正向种子（不虚增 fmPositiveTotal）
            if (isRepeat || isNaturalComplete || completionRatio >= 0.80 || playedMs >= 45_000L) {
                profile.recentFmPositives.removeAll { it.songKey == songKey }
                profile.recentFmPositives.add(
                    0,
                    FmPositiveRecord(
                        songKey = songKey,
                        song = song.sanitizeFromJson(),
                        score = signalWeight * 0.75,
                        timestampMs = nowMs
                    )
                )
                if (profile.recentFmPositives.size > MAX_FM_POSITIVES) {
                    profile.recentFmPositives.subList(MAX_FM_POSITIVES, profile.recentFmPositives.size).clear()
                }
            }
            persistAsync(userId, profile)
        }
    }

    /**
     * 记录红心收藏 / 取消红心信号
     */
    @Synchronized
    fun recordFavoriteSignal(
        userId: String?,
        song: Song,
        meta: SongTagMeta,
        isLiked: Boolean,
        isFromPersonalFm: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val profile = loadProfile(userId)
        val songKey = normalizeSongKey(song)
        val artists = splitNormalizedArtists(song.artist)
        if (isLiked) {
            recordTimeSlotFeatures(profile, meta, 3.0, nowMs)
            for (artistName in artists) {
                val ak = artistName.lowercase(Locale.ROOT)
                val prev = profile.artistSignals[ak] ?: ArtistImplicitSignal(displayName = artistName)
                profile.artistSignals[ak] = prev.copy(
                    displayName = prev.displayName.ifBlank { artistName },
                    fmLikedCount = prev.fmLikedCount + 1,
                    explicitPenalty = 0.0,
                    lastUpdatedMs = nowMs
                )
            }
            if (meta.languageCode.isNotBlank()) {
                profile.probeRejectStreaks[meta.languageCode] = 0
                profile.probeRejectLastAtMs.remove(meta.languageCode)
                profile.probeAcceptCounts[meta.languageCode] =
                    (profile.probeAcceptCounts[meta.languageCode] ?: 0) + 2
            }
            updateBanditArmsForMeta(
                profile = profile,
                meta = meta,
                langSuccess = 1.6,
                styleSuccess = 1.1,
                nowMs = nowMs
            )
            profile.recentFmPositives.removeAll { it.songKey == songKey }
            profile.recentFmPositives.add(
                0,
                FmPositiveRecord(
                    songKey = songKey,
                    song = song.sanitizeFromJson().copy(isFavorite = true),
                    score = 3.0,
                    timestampMs = nowMs
                )
            )
            if (profile.recentFmPositives.size > MAX_FM_POSITIVES) {
                profile.recentFmPositives.subList(MAX_FM_POSITIVES, profile.recentFmPositives.size).clear()
            }
            pruneArtistSignals(profile, nowMs)
            val updated = if (isFromPersonalFm) {
                profile.copy(fmPositiveTotal = profile.fmPositiveTotal + 1)
            } else profile
            memoryProfiles[userKey(userId)] = updated
            persistAsync(userId, updated)
        } else {
            profile.recentFmPositives.removeAll { it.songKey == songKey }
            persistAsync(userId, profile)
        }
    }

    /**
     * 记录显式「不听这首歌 / 少推该歌手」负反馈到隐式画像（同步触发降权与探针收敛）
     */
    @Synchronized
    fun recordExplicitDislike(
        userId: String?,
        song: Song,
        meta: SongTagMeta,
        isArtistDislike: Boolean,
        isReducedLanguageProbe: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val profile = loadProfile(userId)
        val songKey = normalizeSongKey(song)
        profile.songCooldownUntilMs[songKey] = nowMs + 365L * DAY_MS
        val deltaPenalty = if (isArtistDislike) 5.0 else 1.5
        for (artistName in splitNormalizedArtists(song.artist)) {
            val ak = artistName.lowercase(Locale.ROOT)
            val prev = profile.artistSignals[ak] ?: ArtistImplicitSignal(displayName = artistName)
            profile.artistSignals[ak] = prev.copy(
                displayName = prev.displayName.ifBlank { artistName },
                explicitPenalty = (prev.explicitPenalty + deltaPenalty).coerceAtMost(10.0),
                lastQuickSkipMs = nowMs,
                lastUpdatedMs = nowMs
            )
        }
        if (isReducedLanguageProbe && meta.languageCode.isNotBlank()) {
            val cur = computeDecayedProbeStreak(
                rawStreak = profile.probeRejectStreaks[meta.languageCode] ?: 0,
                lastRejectAtMs = profile.probeRejectLastAtMs[meta.languageCode] ?: 0L,
                nowMs = nowMs
            )
            profile.probeRejectStreaks[meta.languageCode] = (cur + 2).coerceAtMost(8)
            profile.probeRejectLastAtMs[meta.languageCode] = nowMs
        }
        updateBanditArmsForMeta(
            profile = profile,
            meta = meta,
            langFailure = 1.8,
            styleFailure = 1.0,
            nowMs = nowMs
        )
        pruneCooldowns(profile, nowMs)
        pruneArtistSignals(profile, nowMs)
        persistAsync(userId, profile)
    }

    /**
     * 撤销显式「不听这首歌 / 少推该歌手」时完整回滚本地 365 天冷却、歌手降权、探针拒绝计数与 Beta 负向臂。
     */
    @Synchronized
    fun rollbackExplicitDislike(
        userId: String?,
        song: Song,
        meta: SongTagMeta,
        isArtistDislike: Boolean,
        isReducedLanguageProbe: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val profile = loadProfile(userId)
        val songKey = normalizeSongKey(song)
        profile.songCooldownUntilMs.remove(songKey)
        val deltaPenalty = if (isArtistDislike) 5.0 else 1.5
        for (artistName in splitNormalizedArtists(song.artist)) {
            val ak = artistName.lowercase(Locale.ROOT)
            val prev = profile.artistSignals[ak] ?: continue
            val nextPen = (prev.explicitPenalty - deltaPenalty).coerceAtLeast(0.0)
            if (nextPen <= 0.0 && prev.fmCompletedCount == 0 && prev.fmLikedCount == 0 && prev.fmQuickSkipCount == 0) {
                profile.artistSignals.remove(ak)
            } else {
                profile.artistSignals[ak] = prev.copy(
                    explicitPenalty = nextPen,
                    lastUpdatedMs = nowMs
                )
            }
        }
        if (isReducedLanguageProbe && meta.languageCode.isNotBlank()) {
            val cur = profile.probeRejectStreaks[meta.languageCode] ?: 0
            val next = (cur - 2).coerceAtLeast(0)
            if (next <= 0) {
                profile.probeRejectStreaks.remove(meta.languageCode)
                profile.probeRejectLastAtMs.remove(meta.languageCode)
            } else {
                profile.probeRejectStreaks[meta.languageCode] = next
            }
        }
        updateBanditArmsForMeta(
            profile = profile,
            meta = meta,
            langFailure = -1.8,
            styleFailure = -1.0,
            nowMs = nowMs
        )
        persistAsync(userId, profile)
    }

    /**
     * 标记单首实际曝光上屏或已播放的「猜你喜欢」曲目进入 72 小时去重冷却，避免未浏览的队尾曲目白白耗尽稀缺候选。
     */
    @Synchronized
    fun markSingleTrackExposed(
        userId: String?,
        song: Song,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val profile = loadProfile(userId)
        val key = normalizeSongKey(song)
        val expireAt = nowMs + FM_SHOWN_COOLDOWN_MS
        val prev = profile.songCooldownUntilMs[key] ?: 0L
        if (expireAt - prev < 60_000L && prev >= expireAt) return
        profile.songCooldownUntilMs[key] = maxOf(prev, expireAt)
        pruneCooldowns(profile, nowMs)
        persistAsync(userId, profile)
    }

    /**
     * 标记本批猜你喜欢曲目已曝光，写入 72 小时持久化冷却去重池
     */
    @Synchronized
    fun markRecommendedShown(
        userId: String?,
        songs: List<Song>,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (songs.isEmpty()) return
        val profile = loadProfile(userId)
        val expireAt = nowMs + FM_SHOWN_COOLDOWN_MS
        songs.forEach { song ->
            val key = normalizeSongKey(song)
            profile.songCooldownUntilMs[key] = maxOf(profile.songCooldownUntilMs[key] ?: 0L, expireAt)
        }
        pruneCooldowns(profile, nowMs)
        pruneArtistSignals(profile, nowMs)
        persistAsync(userId, profile)
    }

    /**
     * 一键重置微风本地日常听歌习惯记录：
     * 彻底清空本机学习到的歌手/语种/曲风隐式权重、时段微调、秒切惩罚、探索臂、近期 FM 正向记录与冷却池，
     * 并记录重置水位线 [PersistedTasteProfile.tasteResetAtMs]，使重置前的听歌统计与旧红心不再影响口味总结与推荐打分
     * （绝不删除听歌排行原始数据、红心歌单或云端屏蔽名单）。
     */
    @Synchronized
    fun resetImplicitWeights(userId: String?, nowMs: Long = System.currentTimeMillis()) {
        val prev = loadProfile(userId)
        val reset = PersistedTasteProfile(
            version = prev.version.coerceAtLeast(2),
            artistSignals = LinkedHashMap(),
            probeRejectStreaks = LinkedHashMap(),
            probeRejectLastAtMs = LinkedHashMap(),
            probeAcceptCounts = LinkedHashMap(),
            songCooldownUntilMs = LinkedHashMap(),
            fmQuickSkipTotal = 0,
            fmPositiveTotal = 0,
            timeSlotFeatureScores = LinkedHashMap(),
            timeSlotEventCounts = LinkedHashMap(),
            timeSlotLastUpdatedMs = LinkedHashMap(),
            recentFmPositives = ArrayList(),
            banditArms = LinkedHashMap(),
            tasteResetAtMs = nowMs.coerceAtLeast(1L)
        )
        memoryProfiles[userKey(userId)] = reset
        persistAsync(userId, reset, immediate = true)
        _resetVersion.value = _resetVersion.value + 1L
    }

    /**
     * 构建完整的精排与召回画像快照（同时生成供设置页展示的可读 TasteProfileSummary）
     */
    @Synchronized
    fun buildScoringSnapshot(
        userId: String?,
        listenStats: LocalListenStatsRepository,
        likedSongs: List<Song>,
        recentHistory: List<Song>,
        tagCache: SongTagMetadataCache,
        preference: StructuredListeningPreference,
        nowMs: Long = System.currentTimeMillis()
    ): TasteScoringSnapshot {
        val profile = loadProfile(userId)
        val resetAtMs = profile.tasteResetAtMs
        val hasReset = resetAtMs > 0L
        val allRank = if (hasReset) {
            listenStats.queryRankSince(userId, sinceMs = resetAtMs, nowMs = nowMs, includeArtists = false)
        } else {
            listenStats.queryRank(userId, LocalListenStatsRepository.PERIOD_ALL, nowMs = nowMs, includeArtists = false)
        }
        val weekRank = listenStats.queryRank(userId, LocalListenStatsRepository.PERIOD_WEEK, nowMs = nowMs, includeArtists = false)

        val artistScoreAcc = LinkedHashMap<String, Double>()
        val artistDisplayNames = LinkedHashMap<String, String>()
        val langScoreAcc = LinkedHashMap<String, Double>()
        val confirmedLangScoreAcc = LinkedHashMap<String, Double>()
        val styleScoreAcc = LinkedHashMap<String, Double>()
        val seedCandidates = LinkedHashMap<String, Pair<Song, Double>>()

        // 完整采集用户全部「我喜欢」收藏标识（无论是否重置，都用于严格控制各模式已收藏歌曲推送占比上限）
        val collectedSongKeys = HashSet<String>((likedSongs.size * 2).coerceAtLeast(16))
        val collectedTrackKeys = HashSet<String>((likedSongs.size * 2).coerceAtLeast(16))
        for (song in likedSongs) {
            collectedSongKeys.add(normalizeSongKey(song))
            val tk = PersonalRecommendationEngine.normalizeTrackDedupeKey(song)
            if (tk.isNotEmpty()) collectedTrackKeys.add(tk)
        }

        // 7 天内已播放曲目集合（用于严防熟歌机械重推；历史记录仅截取近 24 首防久远记录误伤）
        val recentlyPlayed7d = HashSet<String>()
        val sevenDayCutoff = nowMs - RECENTLY_PLAYED_COOLDOWN_MS
        weekRank.songs.forEach { item ->
            if (item.lastPlayedAtMs >= sevenDayCutoff) {
                recentlyPlayed7d.add(normalizeSongKey(item.song))
            }
        }
        recentHistory.take(24).forEach { s ->
            recentlyPlayed7d.add(normalizeSongKey(s))
        }
        val seedMetaLangByKey = HashMap<String, String>()

        // 1. 融合本机听歌统计（带 45 天半衰期时间衰减；若已重置则仅计入重置后的新收听）
        val familiarPoolAcc = LinkedHashMap<String, Pair<Song, Double>>()
        for (item in allRank.songs) {
            val s = item.song
            val sk = normalizeSongKey(s)
            val elapsed = (nowMs - item.lastPlayedAtMs).coerceAtLeast(0L)
            val decay = computeTimeDecayWeight(elapsed)
            val countFactor = kotlin.math.ln(1.0 + item.playCount.coerceAtLeast(1).toDouble()) + 1.0
            val totalW = countFactor * decay * 1.4
            val meta = tagCache.resolveFast(s)

            splitNormalizedArtists(s.artist).forEach { a ->
                val ak = a.lowercase(Locale.ROOT)
                artistDisplayNames.putIfAbsent(ak, a)
                artistScoreAcc[ak] = (artistScoreAcc[ak] ?: 0.0) + totalW
            }
            if (meta.languageCode.isNotBlank()) {
                langScoreAcc[meta.languageCode] = (langScoreAcc[meta.languageCode] ?: 0.0) + totalW
                if (meta.hasConfirmedLanguage()) {
                    confirmedLangScoreAcc[meta.languageCode] = (confirmedLangScoreAcc[meta.languageCode] ?: 0.0) + totalW
                }
                seedMetaLangByKey[sk] = meta.languageCode
            }
            meta.styleIds.forEach { sid ->
                styleScoreAcc[sid] = (styleScoreAcc[sid] ?: 0.0) + totalW
            }

            val prevSeed = seedCandidates[sk]
            if (prevSeed == null || totalW > prevSeed.second) {
                seedCandidates[sk] = s to totalW
            }

            // 久违熟歌：历史高完播（>=2次）且至少 7 天未听
            if (item.playCount >= 2 && sk !in recentlyPlayed7d && elapsed >= RECENTLY_PLAYED_COOLDOWN_MS) {
                val nostalgiaBonus = 1.0 + kotlin.math.min(elapsed.toDouble() / (30.0 * DAY_MS), 2.5) * 0.35
                familiarPoolAcc[sk] = s to (countFactor * nostalgiaBonus)
            }
        }

        // 2. 融合「我喜欢」红心歌单（若用户手动重置过口味记录，不再将重置前的旧红心灌入口味画像权重）
        if (!hasReset) {
            likedSongs.take(300).forEachIndexed { idx, song ->
                val sk = normalizeSongKey(song)
                val recencyDecay = 0.45 + 0.55 * (1.0 - (idx.toDouble() / 320.0).coerceIn(0.0, 1.0))
                val likeW = 3.0 * recencyDecay
                val meta = tagCache.resolveFast(song)

                splitNormalizedArtists(song.artist).forEach { a ->
                    val ak = a.lowercase(Locale.ROOT)
                    artistDisplayNames.putIfAbsent(ak, a)
                    artistScoreAcc[ak] = (artistScoreAcc[ak] ?: 0.0) + likeW
                }
                if (meta.languageCode.isNotBlank()) {
                    langScoreAcc[meta.languageCode] = (langScoreAcc[meta.languageCode] ?: 0.0) + likeW
                    if (meta.hasConfirmedLanguage()) {
                        confirmedLangScoreAcc[meta.languageCode] = (confirmedLangScoreAcc[meta.languageCode] ?: 0.0) + likeW
                    }
                    seedMetaLangByKey[sk] = meta.languageCode
                }
                meta.styleIds.forEach { sid ->
                    styleScoreAcc[sid] = (styleScoreAcc[sid] ?: 0.0) + likeW
                }
                val prevSeed = seedCandidates[sk]
                seedCandidates[sk] = song to ((prevSeed?.second ?: 0.0) + likeW)

                if (sk !in recentlyPlayed7d) {
                    val prevFam = familiarPoolAcc[sk]
                    familiarPoolAcc[sk] = song to ((prevFam?.second ?: 0.0) + 3.2 * (0.6 + 0.4 * recencyDecay))
                }
            }
        }

        // 3. 融合 FM 与站内实时正向事件（高时效权重；若已重置则仅计入重置后的新事件）
        var postResetPositiveEvents = 0
        for (ev in profile.recentFmPositives) {
            if (hasReset && ev.timestampMs <= resetAtMs) continue
            postResetPositiveEvents++
            val decay = computeTimeDecayWeight(nowMs - ev.timestampMs)
            val w = ev.score * decay * 1.35
            val meta = tagCache.resolveFast(ev.song)
            splitNormalizedArtists(ev.song.artist).forEach { a ->
                val ak = a.lowercase(Locale.ROOT)
                artistDisplayNames.putIfAbsent(ak, a)
                artistScoreAcc[ak] = (artistScoreAcc[ak] ?: 0.0) + w
            }
            if (meta.languageCode.isNotBlank()) {
                langScoreAcc[meta.languageCode] = (langScoreAcc[meta.languageCode] ?: 0.0) + w
                if (meta.hasConfirmedLanguage()) {
                    confirmedLangScoreAcc[meta.languageCode] = (confirmedLangScoreAcc[meta.languageCode] ?: 0.0) + w
                }
                seedMetaLangByKey[ev.songKey] = meta.languageCode
            }
            meta.styleIds.forEach { sid ->
                styleScoreAcc[sid] = (styleScoreAcc[sid] ?: 0.0) + w
            }
            val prevSeed = seedCandidates[ev.songKey]
            seedCandidates[ev.songKey] = ev.song to ((prevSeed?.second ?: 0.0) + w)
        }

        // 4. 叠加官方显式勾选的 style 曲风偏好
        preference.enabledStyleIds.forEach { sid ->
            styleScoreAcc[sid] = (styleScoreAcc[sid] ?: 0.0) + 4.0
        }

        // 5. 计算隐式歌手惩罚（连续 3 次秒切触发 14 天强降权，其余随时间衰减）
        val artistPenalty = LinkedHashMap<String, Double>()
        profile.artistSignals.forEach { (ak, sig) ->
            if (sig.explicitPenalty > 0.01) {
                val elapsed = (nowMs - sig.lastQuickSkipMs).coerceAtLeast(0L)
                val streakBoost = if (sig.fmQuickSkipCount >= 3 && elapsed < ARTIST_SKIP_COOLDOWN_MS) 1.6 else 1.0
                val decay = 2.0.pow(-(elapsed.toDouble() / (21.0 * DAY_MS)))
                val effective = (sig.explicitPenalty * streakBoost * decay).coerceIn(0.0, 10.0)
                if (effective > 0.05) {
                    artistPenalty[ak] = effective
                }
            }
        }

        // 6. 归一化向量到 [0, 1]
        fun normalizeMap(src: Map<String, Double>): Map<String, Double> {
            val maxV = src.values.maxOrNull()?.takeIf { it > 0.0 } ?: return emptyMap()
            return src.mapValues { (_, v) -> (v / maxV).coerceIn(0.0, 1.0) }
        }
        val normArtist = normalizeMap(artistScoreAcc)
        val normLang = normalizeMap(langScoreAcc)
        val normStyle = normalizeMap(styleScoreAcc)

        // 7. 4 时段轻度微调（仅在当前时段累计 >= 15 首有效收听时启用，幅度锁定 ±0.10，支持本机时区与 60 天半衰期衰减）
        val curHour = runCatching { Instant.ofEpochMilli(nowMs).atZone(resolveUserZone()).hour }.getOrDefault(20)
        val curSlot = ListenTimeSlot.fromHour(curHour)
        val slotCount = profile.timeSlotEventCounts[curSlot.key] ?: 0
        val slotEnabled = slotCount >= TIME_SLOT_ACTIVATION_MIN_EVENTS
        val slotDelta = LinkedHashMap<String, Double>()
        if (slotEnabled) {
            fun decayedSlotMap(slotKey: String): Map<String, Double> {
                val raw = profile.timeSlotFeatureScores[slotKey].orEmpty()
                if (raw.isEmpty()) return emptyMap()
                val lastTs = profile.timeSlotLastUpdatedMs[slotKey] ?: 0L
                if (lastTs <= 0L || nowMs <= lastTs) return raw
                val elapsedDays = (nowMs - lastTs).toDouble() / DAY_MS.toDouble()
                val decay = 2.0.pow(-elapsedDays / TIME_SLOT_HALF_LIFE_DAYS)
                return raw.mapValues { (_, v) -> v * decay }
            }
            val slotScores = decayedSlotMap(curSlot.key)
            val slotTotal = slotScores.values.sum().takeIf { it > 0.0 } ?: 1.0
            val allSlotTotals = LinkedHashMap<String, Double>()
            profile.timeSlotFeatureScores.keys.forEach { skey ->
                decayedSlotMap(skey).forEach { (fk, v) -> allSlotTotals[fk] = (allSlotTotals[fk] ?: 0.0) + v }
            }
            val grandTotal = allSlotTotals.values.sum().takeIf { it > 0.0 } ?: 1.0
            for ((fk, sv) in slotScores) {
                val slotRatio = sv / slotTotal
                val globalRatio = (allSlotTotals[fk] ?: 0.0) / grandTotal
                val diff = (slotRatio - globalRatio) * 0.5
                slotDelta[fk] = diff.coerceIn(-TIME_SLOT_MAX_DELTA, TIME_SLOT_MAX_DELTA)
            }
        }

        // 8. 活跃冷却集合（72h FM 已曝光 + 30d 秒切 + 365d 不听）
        val activeCooldowns = profile.songCooldownUntilMs
            .filterValues { it > nowMs }
            .keys
            .toHashSet()

        // 9. 久违熟歌候选 & 多语种平衡口味种子 & 加大语种专属扩散种子 & 常听 Top 20 歌手
        val familiarCandidates = familiarPoolAcc.values
            .sortedByDescending { it.second }
            .map { it.first }
            .filterNot { normalizeSongKey(it) in activeCooldowns }
            .take(80)

        val sortedSeedEntries = seedCandidates.entries.sortedByDescending { it.value.second }
        val boostedLangSet = preference.boostedLanguageCodes().toSet()
        val boostedLanguageSeeds = LinkedHashMap<String, MutableList<Song>>()
        val topSeeds = ArrayList<Song>(60)
        val chosenSeedKeys = HashSet<String>(96)
        val perLangReserved = HashMap<String, Int>()
        // 优先为各语种（特别是用户「加大」的少听语种）预留种子席位，打破 Top 60 单语种回音室
        for (entry in sortedSeedEntries) {
            val lang = seedMetaLangByKey[entry.key].orEmpty()
            if (lang.isNotBlank() && lang in boostedLangSet) {
                val list = boostedLanguageSeeds.getOrPut(lang) { ArrayList(8) }
                if (list.size < 8) list.add(entry.value.first)
            }
            if (lang.isNotBlank()) {
                val cap = if (lang in boostedLangSet) 8 else 4
                val cnt = perLangReserved[lang] ?: 0
                if (cnt < cap && topSeeds.size < 60 && chosenSeedKeys.add(entry.key)) {
                    topSeeds.add(entry.value.first)
                    perLangReserved[lang] = cnt + 1
                }
            }
        }
        for (entry in sortedSeedEntries) {
            if (topSeeds.size >= 60) break
            if (chosenSeedKeys.add(entry.key)) {
                topSeeds.add(entry.value.first)
            }
        }

        val topArtistsSorted = artistScoreAcc.entries
            .sortedByDescending { it.value }
            .take(20)
        val habitualArtistsLower = topArtistsSorted.map { it.key }.toHashSet()

        // 9b. 折扣汤普森采样 Beta 分布臂参数与自然衰减后的探针拒绝计数
        val decayedStreaks = LinkedHashMap<String, Int>()
        profile.probeRejectStreaks.forEach { (code, raw) ->
            val eff = computeDecayedProbeStreak(raw, profile.probeRejectLastAtMs[code] ?: 0L, nowMs)
            if (eff > 0) decayedStreaks[code] = eff
        }
        val discountedBanditParams = LinkedHashMap<String, Pair<Double, Double>>(profile.banditArms.size)
        profile.banditArms.forEach { (fk, arm) ->
            val (a, b) = computeDiscountedBanditArm(arm, nowMs)
            if ((a - BANDIT_PRIOR_ALPHA) > 0.02 || (b - BANDIT_PRIOR_BETA) > 0.02) {
                discountedBanditParams[fk] = a to b
            }
        }

        // 10. 构建设置页可读画像摘要（优先采用权威已确认语种占比，减少未缓存曲目字符集误推断干扰）
        val confirmedTotal = confirmedLangScoreAcc.values.sum()
        val rawLangTotal = langScoreAcc.values.sum()
        val displayLangAcc = if (confirmedTotal >= 4.0 && confirmedTotal >= rawLangTotal * 0.25) {
            confirmedLangScoreAcc
        } else {
            langScoreAcc
        }
        val langTotal = displayLangAcc.values.sum().takeIf { it > 0.0 } ?: 0.0
        val langShares = if (langTotal > 0.0) {
            displayLangAcc.entries
                .sortedByDescending { it.value }
                .take(4)
                .mapNotNull { (code, v) ->
                    val label = SongLangTag.fromCode(code)?.label ?: return@mapNotNull null
                    label to (v / langTotal).toFloat().coerceIn(0f, 1f)
                }
        } else emptyList()

        val tightenedProbes = preference.reducedLanguageCodes().mapNotNull { code ->
            val streak = decayedStreaks[code] ?: 0
            if (streak >= 2) SongLangTag.fromCode(code)?.label else null
        }

        val warmingUp = discountedBanditParams.entries
            .asSequence()
            .mapNotNull { (fk, pair) ->
                val (a, b) = pair
                val evidence = (a - BANDIT_PRIOR_ALPHA) + (b - BANDIT_PRIOR_BETA)
                val mean = a / (a + b)
                if (evidence < 0.8 || mean < 0.58) return@mapNotNull null
                val label = when {
                    fk.startsWith("lang:") -> SongLangTag.fromCode(fk.substring(5))?.label
                    fk.startsWith("style:") -> StylePrefTag.fromId(fk.substring(6))?.label
                    else -> null
                } ?: return@mapNotNull null
                label to mean
            }
            .sortedByDescending { it.second }
            .map { it.first }
            .distinct()
            .take(4)
            .toList()

        val trackedPositives = if (hasReset) {
            allRank.totalPlayCount + maxOf(profile.fmPositiveTotal, postResetPositiveEvents)
        } else {
            allRank.totalPlayCount + likedSongs.size + profile.fmPositiveTotal
        }

        val summary = TasteProfileSummary(
            languageShares = langShares,
            topArtists = topArtistsSorted.take(5).map { artistDisplayNames[it.key] ?: it.key },
            activeTimeSlot = curSlot,
            timeSlotAdjustmentActive = slotEnabled,
            activeTimeSlotHint = if (slotEnabled) {
                "${curSlot.label}时段微调已启用"
            } else {
                "${curSlot.label}时段累计 $slotCount/${TIME_SLOT_ACTIVATION_MIN_EVENTS} 首后启用"
            },
            tightenedProbeLanguages = tightenedProbes,
            quickSkipCount = profile.fmQuickSkipTotal,
            trackedPositiveCount = trackedPositives,
            warmingUpExplorations = warmingUp,
            isResetCleanSlate = hasReset && trackedPositives == 0 && profile.fmQuickSkipTotal == 0
        )

        return TasteScoringSnapshot(
            userId = userId,
            artistAffinity = normArtist,
            languageAffinity = normLang,
            styleAffinity = normStyle,
            currentSlot = curSlot,
            timeSlotEnabled = slotEnabled,
            timeSlotDeltaByFeature = slotDelta,
            artistPenalty = artistPenalty,
            probeRejectStreaks = decayedStreaks,
            cooldownSongKeys = activeCooldowns,
            recentlyPlayed7dKeys = recentlyPlayed7d,
            familiarRediscoveryCandidates = familiarCandidates,
            topTasteSeeds = topSeeds,
            habitualTopArtistsLower = habitualArtistsLower,
            summary = summary,
            banditArmParams = discountedBanditParams,
            boostedLanguageSeeds = boostedLanguageSeeds,
            collectedSongKeys = collectedSongKeys,
            collectedTrackKeys = collectedTrackKeys,
            isTasteResetClean = hasReset && topSeeds.isEmpty()
        )
    }

}
