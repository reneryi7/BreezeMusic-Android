package com.concept.music.data.repository

import android.content.Context
import com.concept.music.data.kugou.KugouSigner
import com.concept.music.data.model.ArtistListenRankItem
import com.concept.music.data.model.ListenRankItem
import com.concept.music.data.model.Song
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
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 微风本地单次有效收听事件（预留 deviceId / syncSource / eventId 以备未来跨设备续播合并记录）
 */
data class LocalListenEvent(
    val eventId: String = UUID.randomUUID().toString(),
    val songKey: String = "",
    val timestampMs: Long = 0L,
    val playedMs: Long = 0L,
    val deviceId: String = "local_android",
    val syncSource: String = "local"
) {
    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): LocalListenEvent = LocalListenEvent(
        eventId = ((eventId as Any?) as? String) ?: UUID.randomUUID().toString(),
        songKey = ((songKey as Any?) as? String) ?: "",
        timestampMs = timestampMs,
        playedMs = playedMs,
        deviceId = ((deviceId as Any?) as? String) ?: "local_android",
        syncSource = ((syncSource as Any?) as? String) ?: "local"
    )
}

/**
 * 单首曲目的历史累计统计与最新元数据快照
 */
data class LocalListenTrackRecord(
    val songKey: String = "",
    val song: Song = Song(id = "", title = "", artist = ""),
    val totalPlayCount: Int = 0,
    val totalPlayedMs: Long = 0L,
    val lastPlayedAtMs: Long = 0L
) {
    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): LocalListenTrackRecord = LocalListenTrackRecord(
        songKey = ((songKey as Any?) as? String) ?: "",
        song = ((song as Any?) as? Song)?.sanitizeFromJson() ?: Song(id = "", title = "", artist = ""),
        totalPlayCount = totalPlayCount.coerceAtLeast(0),
        totalPlayedMs = totalPlayedMs.coerceAtLeast(0L),
        lastPlayedAtMs = lastPlayedAtMs.coerceAtLeast(0L)
    )
}

/**
 * 账号级微风本地听歌统计存储结构
 */
data class LocalListenStatsStore(
    val version: Int = LocalListenStatsRepository.CURRENT_SCHEMA_VERSION,
    val deviceId: String = "local_android",
    val tracks: MutableMap<String, LocalListenTrackRecord> = LinkedHashMap(),
    val events: MutableList<LocalListenEvent> = ArrayList()
) {
    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): LocalListenStatsStore {
        val safeTracks = LinkedHashMap<String, LocalListenTrackRecord>()
        val rawTracks = (tracks as Any?) as? Map<*, *>
        rawTracks?.forEach { (k, v) ->
            val key = k as? String
            val rec = v as? LocalListenTrackRecord
            if (!key.isNullOrBlank() && rec != null) {
                val cleaned = rec.sanitizeFromJson()
                safeTracks[key] = cleaned.copy(songKey = cleaned.songKey.ifBlank { key })
            }
        }
        val rawEvents = (events as Any?) as? Iterable<*>
        val safeEvents = ArrayList<LocalListenEvent>()
        rawEvents?.forEach { item ->
            if (item is LocalListenEvent) {
                safeEvents.add(item.sanitizeFromJson())
            }
        }
        return LocalListenStatsStore(
            version = version.coerceAtLeast(1),
            deviceId = (((deviceId as Any?) as? String) ?: "local_android").ifBlank { "local_android" },
            tracks = safeTracks,
            events = safeEvents
        )
    }
}

/**
 * 按周期（0=近一周 / 1=近一月 / 2=总排行）聚合后的听歌排行快照
 */
data class LocalListenRankSnapshot(
    val period: Int,
    val songs: List<ListenRankItem>,
    val artists: List<ArtistListenRankItem>,
    val totalPlayCount: Int,
    val totalPlayedMs: Long
)

/**
 * 微风本机听歌排行与收听记录仓库：
 * - 完全基于微风客户端真实播放行为本地统计，不依赖酷狗云端听歌排行接口，未登录亦可直接查看；
 * - 永久保留累计曲目总次数/总时长（支撑「总排行」），同时维护近 35 天明细事件日志（精准支撑「近一周 / 近一月」）；
 * - 模型内预留 `deviceId`、`syncSource`、`eventId` 字段，便于日后打通跨设备续播后统一微风播放记录。
 */
open class LocalListenStatsRepository(
    private val context: Context?,
    private val customStoreDir: File? = null
) {
    companion object {
        const val PERIOD_WEEK = 0
        const val PERIOD_MONTH = 1
        const val PERIOD_ALL = 2
        const val CURRENT_SCHEMA_VERSION = 2

        private const val DAY_MS = 86_400_000L
        private const val EVENT_RETENTION_MS = 35L * DAY_MS
        private const val MAX_RETAINED_EVENTS = 12_000
        internal const val MAX_RETAINED_TRACKS = 10_000

        // v1.4.1 旧版 CSCC 60s 切段重复事件特征阈值（用于 v1 -> v2 一次性无损去重迁移）
        private const val V1_DUP_EVENT_MIN_PLAYED_MS = 14_000L
        private const val V1_DUP_EVENT_MAX_PLAYED_MS = 25_000L
        private const val V1_CSCC_MIN_GAP_MS = 50_000L
        private const val V1_CSCC_MAX_GAP_MS = 90_000L
        private const val V1_CSCC_MIN_TRACK_DURATION_MS = 80_000L
        private const val V1_UNKNOWN_DURATION_MAX_SPAN_MS = 300_000L
        private const val V1_UNKNOWN_DURATION_MAX_CLUSTER = 5
        private val SAFE_FILE_KEY_REGEX = Regex("[^a-zA-Z0-9_.-]")
    }

    private data class CachedRankEntry(
        val version: Long,
        val nowMs: Long,
        val snapshot: LocalListenRankSnapshot
    )

    private val rankCache = ConcurrentHashMap<String, CachedRankEntry>()

    private val storeDir: File? by lazy {
        customStoreDir ?: try {
            context?.applicationContext?.filesDir?.resolve("local_listen_stats")?.apply {
                if (!exists()) mkdirs()
            }
        } catch (_: Exception) {
            null
        }
    }

    private class TrackLookupIndex {
        private val byId = HashMap<String, String>()
        private val byAudioId = HashMap<Long, String>()
        private val byAlbumAudioId = HashMap<Long, String>()
        private val byHash32 = HashMap<String, String>()
        private val byTitleArtist = HashMap<String, MutableList<Pair<String, String>>>()

        private fun normalizeHash32(raw: String): String? {
            if (raw.length < 32) return null
            val t = raw.trim()
            return if (t.length == 32) t.lowercase(Locale.ROOT) else null
        }

        fun register(trackKey: String, song: Song) {
            if (song.id.isNotBlank()) {
                byId.putIfAbsent(song.id.trim().lowercase(Locale.ROOT), trackKey)
            }
            if (song.audioId > 0L) {
                byAudioId.putIfAbsent(song.audioId, trackKey)
            }
            if (song.albumAudioId > 0L) {
                byAlbumAudioId.putIfAbsent(song.albumAudioId, trackKey)
            }
            normalizeHash32(song.hash)?.let { byHash32.putIfAbsent(it, trackKey) }
            normalizeHash32(song.hash128)?.let { byHash32.putIfAbsent(it, trackKey) }
            normalizeHash32(song.hash320)?.let { byHash32.putIfAbsent(it, trackKey) }
            normalizeHash32(song.hashFlac)?.let { byHash32.putIfAbsent(it, trackKey) }
            normalizeHash32(song.hashHiRes)?.let { byHash32.putIfAbsent(it, trackKey) }

            val normTitle = song.title.trim().lowercase(Locale.ROOT)
            val normArtist = song.artist.trim().lowercase(Locale.ROOT)
            if (normTitle.isNotEmpty() && normArtist.isNotEmpty()) {
                val normAlbum = song.album.trim().lowercase(Locale.ROOT)
                val bucket = byTitleArtist.getOrPut("$normTitle\u0000$normArtist") { ArrayList(2) }
                if (bucket.none { it.second == trackKey && it.first == normAlbum }) {
                    bucket.add(normAlbum to trackKey)
                }
            }
        }

        fun findMatchingTrackKey(song: Song, tracks: Map<String, LocalListenTrackRecord>): String? {
            if (song.id.isNotBlank()) {
                val hit = byId[song.id.trim().lowercase(Locale.ROOT)]
                if (hit != null && tracks.containsKey(hit)) return hit
            }
            if (song.audioId > 0L) {
                val hit = byAudioId[song.audioId]
                if (hit != null && tracks.containsKey(hit)) return hit
            }
            if (song.albumAudioId > 0L) {
                val hit = byAlbumAudioId[song.albumAudioId]
                if (hit != null && tracks.containsKey(hit)) return hit
            }
            fun hitHash(raw: String): String? {
                val h = normalizeHash32(raw) ?: return null
                val candidate = byHash32[h] ?: return null
                return candidate.takeIf { tracks.containsKey(it) }
            }
            hitHash(song.hash)?.let { return it }
            hitHash(song.hash128)?.let { return it }
            hitHash(song.hash320)?.let { return it }
            hitHash(song.hashFlac)?.let { return it }
            hitHash(song.hashHiRes)?.let { return it }

            val normTitle = song.title.trim().lowercase(Locale.ROOT)
            val normArtist = song.artist.trim().lowercase(Locale.ROOT)
            if (normTitle.isNotEmpty() && normArtist.isNotEmpty()) {
                val bucket = byTitleArtist["$normTitle\u0000$normArtist"]
                if (bucket != null) {
                    val normAlbum = song.album.trim().lowercase(Locale.ROOT)
                    for ((existAlbum, trackKey) in bucket) {
                        if (!tracks.containsKey(trackKey)) continue
                        if (normAlbum.isEmpty() || existAlbum.isEmpty() || existAlbum == normAlbum) {
                            return trackKey
                        }
                    }
                }
            }
            return null
        }

        companion object {
            fun fromTracks(tracks: Map<String, LocalListenTrackRecord>): TrackLookupIndex {
                val idx = TrackLookupIndex()
                tracks.forEach { (trackKey, rec) ->
                    idx.register(trackKey, rec.song)
                }
                return idx
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val memoryStores = ConcurrentHashMap<String, LocalListenStatsStore>()
    private val memoryTrackIndexes = ConcurrentHashMap<String, TrackLookupIndex>()
    private val pendingDurationPersistJobs = ConcurrentHashMap<String, Job>()
    private val pendingDurationDirtyKeys = ConcurrentHashMap.newKeySet<String>()

    private val _statsVersion = MutableStateFlow(0L)
    val statsVersion: StateFlow<Long> = _statsVersion.asStateFlow()

    private fun userStoreKey(userId: String?): String =
        "stats_${userId?.trim()?.takeIf { it.isNotBlank() } ?: "guest"}"

    /**
     * 释放非活跃账号（或在严重内存压力且无待落盘脏数据时释放闲置账号）的内存统计库与 8 路查找索引，不删除磁盘文件。
     */
    @Synchronized
    fun trimMemoryCaches(activeUserId: String?, evictActiveIfClean: Boolean = false) {
        val activeKey = userStoreKey(activeUserId)
        val keys = memoryStores.keys.toList()
        for (k in keys) {
            if (k == activeKey && !evictActiveIfClean) continue
            if (k in pendingDurationDirtyKeys) continue
            memoryStores.remove(k)
            memoryTrackIndexes.remove(k)
        }
    }

    private fun storeFileFor(key: String): File? {
        val dir = storeDir ?: return null
        if (!dir.exists()) runCatching { dir.mkdirs() }
        val safeName = key.replace(SAFE_FILE_KEY_REGEX, "_")
        return File(dir, "$safeName.json")
    }

    private fun validHash32LowerOrNull(raw: String): String? {
        if (raw.length < 32) return null
        val t = raw.trim()
        return if (t.length == 32) t.lowercase(Locale.ROOT) else null
    }

    private fun normalizeSongKey(song: Song): String {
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

    @Synchronized
    private fun loadStore(userId: String?): LocalListenStatsStore {
        val key = userStoreKey(userId)
        memoryStores[key]?.let { return it }
        var needsPersistAfterMigration = false
        val file = storeFileFor(key)
        val loaded = if (file != null && file.exists()) {
            try {
                // KugouSigner.gson 已通过 FastModelTypeAdapters.localListenStatsStoreAdapter 在单遍流式读取中完成全部清洗，
                // 彻底消除旧版 4 遍全量 tracks/songs/events 深拷贝风暴
                val parsed = file.bufferedReader(Charsets.UTF_8, 16 * 1024).use { reader ->
                    KugouSigner.gson.fromJson(reader, LocalListenStatsStore::class.java)
                }
                if (parsed == null) {
                    AtomicFilePersistence.backupCorruptFileIfNeeded(file)
                    LocalListenStatsStore()
                } else {
                    if (parsed.events.any { it.songKey.isBlank() || it.timestampMs <= 0L }) {
                        parsed.events.removeAll { it.songKey.isBlank() || it.timestampMs <= 0L }
                    }
                    if (parsed.version < CURRENT_SCHEMA_VERSION) {
                        needsPersistAfterMigration = true
                        migrateV1ToV2(parsed)
                    } else {
                        parsed
                    }
                }
            } catch (_: Throwable) {
                AtomicFilePersistence.backupCorruptFileIfNeeded(file)
                LocalListenStatsStore()
            }
        } else {
            LocalListenStatsStore()
        }
        val pruned = pruneTracksLocked(key, loaded, protectedKey = null)
        memoryStores[key] = loaded
        if (!pruned) {
            memoryTrackIndexes[key] = TrackLookupIndex.fromTracks(loaded.tracks)
        }
        if (needsPersistAfterMigration || pruned) {
            persistStoreSnapshotAsync(key, snapshotStore(loaded))
        }
        return loaded
    }

    /**
     * 限制单账号曲目表容量上限（最多保留 MAX_RETAINED_TRACKS = 10_000 轨），
     * 按「受保护当前轨 > 最高频 > 最近播放 > 总时长」择优保留并重建内存哈希索引。
     */
    private fun pruneTracksLocked(
        key: String,
        store: LocalListenStatsStore,
        protectedKey: String?
    ): Boolean {
        if (store.tracks.size <= MAX_RETAINED_TRACKS) return false
        val keptKeys = store.tracks.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, LocalListenTrackRecord>> { it.key == protectedKey }
                    .thenByDescending { it.value.totalPlayCount }
                    .thenByDescending { it.value.lastPlayedAtMs }
                    .thenByDescending { it.value.totalPlayedMs }
            )
            .take(MAX_RETAINED_TRACKS)
            .map { it.key }
            .toHashSet()
        val iter = store.tracks.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().key !in keptKeys) {
                iter.remove()
            }
        }
        if (store.events.isNotEmpty()) {
            store.events.removeAll { !store.tracks.containsKey(it.songKey) }
        }
        memoryTrackIndexes[key] = TrackLookupIndex.fromTracks(store.tracks)
        return true
    }

    /**
     * 一次性无损迁移（v1 -> v2）：
     * 针对 v1.4.1 中「酷狗 CSCC 60s 检查点反复重置 15s 计次标志」导致同一首歌单次播放产生 4~5 条
     * 相邻间隔 50~90 秒、单次时长约 15~25 秒连续异常事件进行智能归并，校准播放次数与收听时长。
     */
    private fun migrateV1ToV2(v1Store: LocalListenStatsStore): LocalListenStatsStore {
        if (v1Store.events.isEmpty()) {
            return v1Store.copy(version = CURRENT_SCHEMA_VERSION)
        }

        val eventsBySong = LinkedHashMap<String, MutableList<LocalListenEvent>>()
        v1Store.events.forEach { ev ->
            eventsBySong.getOrPut(ev.songKey) { mutableListOf() }.add(ev)
        }

        val migratedTracks = LinkedHashMap(v1Store.tracks)
        val mergedAllEvents = ArrayList<LocalListenEvent>(v1Store.events.size)

        eventsBySong.forEach { (songKey, rawList) ->
            val sorted = rawList.sortedBy { it.timestampMs }
            val track = migratedTracks[songKey]
            val durationMs = track?.song?.durationMs ?: 0L
            // v1.4.1 中 CSCC 60s 切段仅在 played >= 60s 且 remain >= 20s 时触发，曲长 < 80s 不会触发切段重记
            val canHaveCsccDuplicate = durationMs <= 0L || durationMs >= V1_CSCC_MIN_TRACK_DURATION_MS
            val maxClusterSpanMs = if (durationMs > 0L) {
                (durationMs - 10_000L).coerceAtLeast(60_000L)
            } else {
                V1_UNKNOWN_DURATION_MAX_SPAN_MS
            }

            val songMergedEvents = ArrayList<LocalListenEvent>(sorted.size)
            var removedPlayCount = 0
            var removedRawPlayedMs = 0L
            var addedCalibratedMs = 0L

            var i = 0
            while (i < sorted.size) {
                val first = sorted[i]
                val isFirstCandidate = canHaveCsccDuplicate &&
                    first.playedMs in V1_DUP_EVENT_MIN_PLAYED_MS..V1_DUP_EVENT_MAX_PLAYED_MS

                if (!isFirstCandidate) {
                    songMergedEvents.add(first)
                    i++
                    continue
                }

                val cluster = mutableListOf(first)
                var j = i + 1
                while (j < sorted.size) {
                    val prev = cluster.last()
                    val cand = sorted[j]
                    val gap = cand.timestampMs - prev.timestampMs
                    val span = cand.timestampMs - first.timestampMs
                    val isCandDuplicate = cand.playedMs in V1_DUP_EVENT_MIN_PLAYED_MS..V1_DUP_EVENT_MAX_PLAYED_MS &&
                        gap in V1_CSCC_MIN_GAP_MS..V1_CSCC_MAX_GAP_MS &&
                        span <= maxClusterSpanMs &&
                        (durationMs > 0L || cluster.size < V1_UNKNOWN_DURATION_MAX_CLUSTER)
                    if (isCandDuplicate) {
                        cluster.add(cand)
                        j++
                    } else {
                        break
                    }
                }

                if (cluster.size == 1) {
                    songMergedEvents.add(first)
                } else {
                    val sumRawMs = cluster.sumOf { it.playedMs.coerceAtLeast(1_000L) }
                    val rawEstimate = (cluster.last().timestampMs - first.timestampMs) + 30_000L
                    val calibratedMs = if (durationMs > 0L) {
                        rawEstimate.coerceIn(minOf(sumRawMs, durationMs), durationMs)
                    } else {
                        rawEstimate.coerceAtLeast(sumRawMs).coerceAtMost(360_000L)
                    }
                    songMergedEvents.add(
                        first.copy(
                            playedMs = calibratedMs
                        )
                    )
                    removedPlayCount += (cluster.size - 1)
                    removedRawPlayedMs += sumRawMs
                    addedCalibratedMs += calibratedMs
                }
                i = j
            }

            mergedAllEvents.addAll(songMergedEvents)

            if (track != null && removedPlayCount > 0) {
                val minEventCount = songMergedEvents.size
                val minEventPlayedMs = songMergedEvents.sumOf { it.playedMs.coerceAtLeast(1_000L) }
                val nextTotalCount = (track.totalPlayCount - removedPlayCount).coerceAtLeast(minEventCount)
                val nextTotalPlayedMs = (track.totalPlayedMs - removedRawPlayedMs + addedCalibratedMs)
                    .coerceAtLeast(minEventPlayedMs)
                migratedTracks[songKey] = track.copy(
                    totalPlayCount = nextTotalCount,
                    totalPlayedMs = nextTotalPlayedMs
                )
            }
        }

        mergedAllEvents.sortBy { it.timestampMs }
        return LocalListenStatsStore(
            version = CURRENT_SCHEMA_VERSION,
            deviceId = v1Store.deviceId,
            tracks = migratedTracks,
            events = mergedAllEvents
        )
    }

    private fun snapshotStore(store: LocalListenStatsStore): LocalListenStatsStore =
        LocalListenStatsStore(
            version = store.version,
            deviceId = store.deviceId,
            tracks = LinkedHashMap(store.tracks),
            events = ArrayList(store.events)
        )

    private fun persistStoreSnapshotAsync(
        key: String,
        snapshot: LocalListenStatsStore,
        syncToDisk: Boolean = true
    ) {
        if (storeDir == null) return
        pendingDurationPersistJobs.remove(key)?.cancel()
        pendingDurationDirtyKeys.remove(key)
        ioScope.launch {
            runCatching {
                val target = storeFileFor(key) ?: return@launch
                AtomicFilePersistence.writeJsonAtomically(target, syncToDisk = syncToDisk) { writer ->
                    KugouSigner.gson.toJson(snapshot, writer)
                }
            }
        }
    }

    /**
     * 增量时长回补防抖落盘：合并高频暂停/缓冲/周期 tick，且不调用阻塞型 fsync 屏障
     * （新播计次 recordPlay / 清空 / 迁移仍立即原子落盘并 fsync）。
     */
    private fun scheduleDebouncedDurationPersistLocked(key: String) {
        if (storeDir == null) return
        pendingDurationDirtyKeys.add(key)
        if (pendingDurationPersistJobs[key]?.isActive == true) return
        val job = ioScope.launch {
            delay(4_000L)
            val snapshot = synchronized(this@LocalListenStatsRepository) {
                pendingDurationPersistJobs.remove(key)
                if (!pendingDurationDirtyKeys.remove(key)) return@synchronized null
                memoryStores[key]?.let { snapshotStore(it) }
            } ?: return@launch
            runCatching {
                val target = storeFileFor(key) ?: return@launch
                AtomicFilePersistence.writeJsonAtomically(target, syncToDisk = false) { writer ->
                    KugouSigner.gson.toJson(snapshot, writer)
                }
            }
        }
        pendingDurationPersistJobs[key] = job
    }

    @Synchronized
    fun flushPendingPersist() {
        if (storeDir == null || pendingDurationDirtyKeys.isEmpty()) return
        val keys = pendingDurationDirtyKeys.toList()
        keys.forEach { key ->
            pendingDurationPersistJobs.remove(key)?.cancel()
            pendingDurationDirtyKeys.remove(key)
            val store = memoryStores[key] ?: return@forEach
            val snapshot = snapshotStore(store)
            ioScope.launch {
                runCatching {
                    val target = storeFileFor(key) ?: return@launch
                    AtomicFilePersistence.writeJsonAtomically(target, syncToDisk = false) { writer ->
                        KugouSigner.gson.toJson(snapshot, writer)
                    }
                }
            }
        }
    }

    /**
     * 记录一次有效收听（由独立进程级状态机 `ListenSessionTracker` 在单曲满足有效收听门槛时调用），
     * 返回唯一 `eventId` 供同一会话在继续播完/切歌/暂停时增量回补剩余收听时长（绝不重复加次数）。
     */
    @Synchronized
    open fun recordPlay(
        userId: String?,
        song: Song,
        playedMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        deviceId: String = "local_android",
        syncSource: String = "local"
    ): String? {
        if (song.title.isBlank() && song.hash.isBlank() && song.id.isBlank()) return null
        val key = userStoreKey(userId)
        val store = loadStore(userId)
        val safePlayedMs = playedMs.coerceAtLeast(1_000L)
        val sanitizedSong = song.sanitizeFromJson()

        // 优先经由 O(1) 规范化曲目内存索引匹配同一首歌的已有 key（跨音质档位/不同歌单来源合并计次），消除锁内线性扫描
        val index = memoryTrackIndexes.getOrPut(key) { TrackLookupIndex.fromTracks(store.tracks) }
        val directKey = normalizeSongKey(sanitizedSong)
        val effectiveKey = when {
            store.tracks.containsKey(directKey) -> directKey
            else -> index.findMatchingTrackKey(sanitizedSong, store.tracks) ?: directKey
        }

        val prev = store.tracks[effectiveKey]
        val mergedSong = if (prev != null) mergeTrackHigherQuality(sanitizedSong, prev.song) else sanitizedSong
        store.tracks[effectiveKey] = LocalListenTrackRecord(
            songKey = effectiveKey,
            song = mergedSong,
            totalPlayCount = (prev?.totalPlayCount ?: 0) + 1,
            totalPlayedMs = (prev?.totalPlayedMs ?: 0L) + safePlayedMs,
            lastPlayedAtMs = maxOf(prev?.lastPlayedAtMs ?: 0L, nowMs)
        )
        index.register(effectiveKey, mergedSong)

        val eventId = UUID.randomUUID().toString()
        store.events.add(
            LocalListenEvent(
                eventId = eventId,
                songKey = effectiveKey,
                timestampMs = nowMs,
                playedMs = safePlayedMs,
                deviceId = deviceId.ifBlank { "local_android" },
                syncSource = syncSource.ifBlank { "local" }
            )
        )

        // 裁剪超过 35 天明细事件，避免无限膨胀；同时强制约束 tracks 容量上限防长期 OOM
        val cutoff = nowMs - EVENT_RETENTION_MS
        if (store.events.size > 64) {
            store.events.removeAll { it.timestampMs < cutoff }
        }
        if (store.events.size > MAX_RETAINED_EVENTS) {
            val dropCount = store.events.size - MAX_RETAINED_EVENTS
            store.events.subList(0, dropCount).clear()
        }
        if (store.tracks.size > MAX_RETAINED_TRACKS) {
            pruneTracksLocked(key, store, protectedKey = effectiveKey)
        }

        persistStoreSnapshotAsync(key, snapshotStore(store))
        _statsVersion.value = _statsVersion.value + 1L
        return eventId
    }

    /**
     * 向已达标落盘的同一次有效收听事件增量回补后半段真实收听时长（只累加时长，绝不增加播放次数）。
     * 若期间用户手动清空了统计导致 eventId 不再存在，则安全忽略（不复活已清空记录）。
     */
    @Synchronized
    open fun appendPlayedDuration(
        userId: String?,
        eventId: String,
        deltaPlayedMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (eventId.isBlank() || deltaPlayedMs <= 0L) return false
        val key = userStoreKey(userId)
        val store = loadStore(userId)
        val idx = store.events.indexOfLast { it.eventId == eventId }
        if (idx < 0) return false

        val existingEvent = store.events[idx]
        store.events[idx] = existingEvent.copy(
            playedMs = existingEvent.playedMs + deltaPlayedMs
        )
        val existingTrack = store.tracks[existingEvent.songKey]
        if (existingTrack != null) {
            store.tracks[existingEvent.songKey] = existingTrack.copy(
                totalPlayedMs = existingTrack.totalPlayedMs + deltaPlayedMs,
                lastPlayedAtMs = maxOf(existingTrack.lastPlayedAtMs, nowMs)
            )
        }

        scheduleDebouncedDurationPersistLocked(key)
        _statsVersion.value = _statsVersion.value + 1L
        return true
    }

    /**
     * 查询指定周期（近一周 / 近一月 / 总排行）的本机听歌统计快照（带版本化快照缓存，可按需跳过歌手聚合）。
     */
    @Synchronized
    open fun queryRank(
        userId: String?,
        period: Int,
        nowMs: Long = System.currentTimeMillis(),
        includeArtists: Boolean = true
    ): LocalListenRankSnapshot {
        val ver = _statsVersion.value
        val cacheKey = "${userStoreKey(userId)}|$period|$includeArtists"
        rankCache[cacheKey]?.let { cached ->
            if (cached.version == ver && (period == PERIOD_ALL || kotlin.math.abs(nowMs - cached.nowMs) < 5_000L)) {
                return cached.snapshot
            }
        }

        val store = loadStore(userId)

        data class TrackAcc(
            val song: Song,
            var count: Int = 0,
            var playedMs: Long = 0L,
            var lastPlayedAtMs: Long = 0L
        )

        val accMap = LinkedHashMap<String, TrackAcc>(store.tracks.size * 2)
        if (period == PERIOD_ALL) {
            store.tracks.values.forEach { rec ->
                if (rec.totalPlayCount > 0) {
                    accMap[rec.songKey] = TrackAcc(
                        song = rec.song,
                        count = rec.totalPlayCount,
                        playedMs = rec.totalPlayedMs,
                        lastPlayedAtMs = rec.lastPlayedAtMs
                    )
                }
            }
        } else {
            val windowMs = if (period == PERIOD_WEEK) 7L * DAY_MS else 30L * DAY_MS
            val minTs = nowMs - windowMs
            store.events.forEach { ev ->
                if (ev.timestampMs >= minTs) {
                    val rec = store.tracks[ev.songKey] ?: return@forEach
                    val acc = accMap.getOrPut(ev.songKey) {
                        TrackAcc(song = rec.song, lastPlayedAtMs = ev.timestampMs)
                    }
                    acc.count += 1
                    acc.playedMs += ev.playedMs.coerceAtLeast(1_000L)
                    if (ev.timestampMs > acc.lastPlayedAtMs) {
                        acc.lastPlayedAtMs = ev.timestampMs
                    }
                }
            }
        }

        val sortedTracks = accMap.values
            .sortedWith(
                compareByDescending<TrackAcc> { it.count }
                    .thenByDescending { it.playedMs }
                    .thenByDescending { it.lastPlayedAtMs }
            )

        val songRanks = sortedTracks.mapIndexed { idx, acc ->
            ListenRankItem(
                rank = idx + 1,
                song = acc.song,
                playCount = acc.count,
                playedMs = acc.playedMs,
                lastPlayedAtMs = acc.lastPlayedAtMs
            )
        }

        val artistRanks = if (includeArtists) aggregateArtistRanks(songRanks) else emptyList()
        var totalCount = 0
        var totalMs = 0L
        for (acc in sortedTracks) {
            totalCount += acc.count
            totalMs += acc.playedMs
        }

        val snapshot = LocalListenRankSnapshot(
            period = period,
            songs = songRanks,
            artists = artistRanks,
            totalPlayCount = totalCount,
            totalPlayedMs = totalMs
        )
        rankCache[cacheKey] = CachedRankEntry(ver, nowMs, snapshot)
        return snapshot
    }

    /**
     * 仅聚合严格晚于 [sinceMs] 的本机有效收听记录（供推荐画像重置后的净空重建使用，不改写原始听歌排行数据）。
     */
    @Synchronized
    open fun queryRankSince(
        userId: String?,
        sinceMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        includeArtists: Boolean = false
    ): LocalListenRankSnapshot {
        if (sinceMs <= 0L) {
            return queryRank(userId, PERIOD_ALL, nowMs = nowMs, includeArtists = includeArtists)
        }
        val store = loadStore(userId)

        data class TrackAcc(
            val song: Song,
            var count: Int = 0,
            var playedMs: Long = 0L,
            var lastPlayedAtMs: Long = 0L
        )

        val accMap = LinkedHashMap<String, TrackAcc>()
        store.events.forEach { ev ->
            if (ev.timestampMs > sinceMs) {
                val rec = store.tracks[ev.songKey] ?: return@forEach
                val acc = accMap.getOrPut(ev.songKey) {
                    TrackAcc(song = rec.song, lastPlayedAtMs = ev.timestampMs)
                }
                acc.count += 1
                acc.playedMs += ev.playedMs.coerceAtLeast(1_000L)
                if (ev.timestampMs > acc.lastPlayedAtMs) {
                    acc.lastPlayedAtMs = ev.timestampMs
                }
            }
        }

        // 若距重置已超过 35 天明细保留期，补充回纳在重置后有新收听的曲目快照（不重算重置前历史）
        if (nowMs - sinceMs > EVENT_RETENTION_MS) {
            val eventRetentionCutoff = nowMs - EVENT_RETENTION_MS
            store.tracks.values.forEach { rec ->
                if (rec.totalPlayCount > 0 &&
                    rec.lastPlayedAtMs > sinceMs &&
                    rec.lastPlayedAtMs < eventRetentionCutoff &&
                    !accMap.containsKey(rec.songKey)
                ) {
                    accMap[rec.songKey] = TrackAcc(
                        song = rec.song,
                        count = 1,
                        playedMs = rec.totalPlayedMs.coerceAtMost(240_000L).coerceAtLeast(1_000L),
                        lastPlayedAtMs = rec.lastPlayedAtMs
                    )
                }
            }
        }

        val sortedTracks = accMap.values
            .sortedWith(
                compareByDescending<TrackAcc> { it.count }
                    .thenByDescending { it.playedMs }
                    .thenByDescending { it.lastPlayedAtMs }
            )
        val songRanks = sortedTracks.mapIndexed { idx, acc ->
            ListenRankItem(
                rank = idx + 1,
                song = acc.song,
                playCount = acc.count,
                playedMs = acc.playedMs,
                lastPlayedAtMs = acc.lastPlayedAtMs
            )
        }
        val artistRanks = if (includeArtists) aggregateArtistRanks(songRanks) else emptyList()
        var totalCount = 0
        var totalMs = 0L
        for (acc in sortedTracks) {
            totalCount += acc.count
            totalMs += acc.playedMs
        }
        return LocalListenRankSnapshot(
            period = PERIOD_ALL,
            songs = songRanks,
            artists = artistRanks,
            totalPlayCount = totalCount,
            totalPlayedMs = totalMs
        )
    }

    @Synchronized
    open fun getTotalPlayCount(userId: String?): Int {
        val store = loadStore(userId)
        return store.tracks.values.sumOf { it.totalPlayCount }
    }

    @Synchronized
    open fun clear(userId: String?) {
        val key = userStoreKey(userId)
        val empty = LocalListenStatsStore()
        memoryStores[key] = empty
        memoryTrackIndexes[key] = TrackLookupIndex()
        persistStoreSnapshotAsync(key, empty)
        _statsVersion.value = _statsVersion.value + 1L
    }

    private fun aggregateArtistRanks(items: List<ListenRankItem>): List<ArtistListenRankItem> {
        if (items.isEmpty()) return emptyList()

        data class ArtistAcc(
            val name: String,
            var artistId: String = "",
            var avatarUrl: String = "",
            var totalPlayCount: Int = 0,
            var totalPlayedMs: Long = 0L,
            var topSongTitle: String = "",
            var topSongCount: Int = -1,
            val songs: MutableList<Song> = mutableListOf(),
            val seenSongKeys: MutableSet<String> = mutableSetOf()
        )

        val map = LinkedHashMap<String, ArtistAcc>()
        for (item in items) {
            val song = item.song
            val count = item.playCount.coerceAtLeast(1)
            val rawArtists = song.artist
                .split("、", "/", "&", ",", "，", "feat.", "Feat.", "FT.")
                .map { it.trim() }
                .filter { it.isNotBlank() && it != "未知歌手" && it != "群星" && it != "云盘曲目" }
                .ifEmpty { listOf(song.artist.trim().ifBlank { "未知歌手" }) }
                .distinct()

            rawArtists.forEachIndexed { idx, name ->
                val normKey = name.lowercase(Locale.ROOT)
                val acc = map.getOrPut(normKey) { ArtistAcc(name = name) }
                if (idx == 0 && acc.artistId.isBlank() && song.artistId.isNotBlank() && song.artistId != "0") {
                    acc.artistId = song.artistId
                }
                if (acc.avatarUrl.isBlank() && song.coverUrl.isNotBlank()) {
                    acc.avatarUrl = song.coverUrl
                }
                acc.totalPlayCount += count
                acc.totalPlayedMs += item.playedMs
                if (count > acc.topSongCount && song.title.isNotBlank()) {
                    acc.topSongCount = count
                    acc.topSongTitle = song.title
                }
                val sKey = song.hash.ifBlank { song.id }.lowercase(Locale.ROOT)
                if (acc.seenSongKeys.add(sKey)) {
                    acc.songs.add(song)
                }
            }
        }

        return map.values
            .sortedWith(
                compareByDescending<ArtistAcc> { it.totalPlayCount }
                    .thenByDescending { it.totalPlayedMs }
                    .thenByDescending { it.songs.size }
            )
            .mapIndexed { idx, acc ->
                ArtistListenRankItem(
                    rank = idx + 1,
                    artistName = acc.name,
                    artistId = acc.artistId,
                    avatarUrl = acc.avatarUrl,
                    totalPlayCount = acc.totalPlayCount,
                    trackCount = acc.songs.size,
                    topSongTitle = acc.topSongTitle,
                    songs = acc.songs.toList(),
                    totalPlayedMs = acc.totalPlayedMs
                )
            }
    }
}
