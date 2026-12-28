package com.concept.music.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.concept.music.data.kugou.KugouSigner
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.CloudDiskSummary
import com.concept.music.data.model.FmChannel
import com.concept.music.data.model.FollowedArtist
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.PurchasedAlbumItem
import com.concept.music.data.model.PurchasedSongItem
import com.concept.music.data.model.RankItem
import com.concept.music.data.model.Song
import com.concept.music.util.AtomicFilePersistence
import com.google.gson.reflect.TypeToken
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
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

private val SAFE_HISTORY_FILE_KEY_REGEX = Regex("[^a-zA-Z0-9_.-]")

/**
 * 判断两首 Song 是否代表同一首歌曲（跨音质档位、跨接口来源去重，零临时集合分配实现）
 */
fun isSameMusicTrack(a: Song, b: Song): Boolean {
    if (a.id.isNotBlank() && b.id.isNotBlank() && a.id.equals(b.id, ignoreCase = true)) return true
    if (a.audioId > 0L && b.audioId > 0L && a.audioId == b.audioId) return true
    if (a.albumAudioId > 0L && b.albumAudioId > 0L && a.albumAudioId == b.albumAudioId) return true

    fun matchesAny32(targetRaw: String, s: Song): Boolean {
        val target = targetRaw.trim()
        if (target.length != 32) return false
        return (s.hash.trim().length == 32 && target.equals(s.hash.trim(), ignoreCase = true)) ||
            (s.hash128.trim().length == 32 && target.equals(s.hash128.trim(), ignoreCase = true)) ||
            (s.hash320.trim().length == 32 && target.equals(s.hash320.trim(), ignoreCase = true)) ||
            (s.hashFlac.trim().length == 32 && target.equals(s.hashFlac.trim(), ignoreCase = true)) ||
            (s.hashHiRes.trim().length == 32 && target.equals(s.hashHiRes.trim(), ignoreCase = true))
    }

    if (matchesAny32(a.hash, b) ||
        matchesAny32(a.hash128, b) ||
        matchesAny32(a.hash320, b) ||
        matchesAny32(a.hashFlac, b) ||
        matchesAny32(a.hashHiRes, b)
    ) {
        return true
    }

    val normTitleA = a.title.trim()
    val normTitleB = b.title.trim()
    val normArtistA = a.artist.trim()
    val normArtistB = b.artist.trim()
    if (normTitleA.isNotEmpty() && normTitleA.equals(normTitleB, ignoreCase = true) &&
        normArtistA.isNotEmpty() && normArtistA.equals(normArtistB, ignoreCase = true)
    ) {
        val normAlbumA = a.album.trim()
        val normAlbumB = b.album.trim()
        if (normAlbumA.isEmpty() || normAlbumB.isEmpty() || normAlbumA.equals(normAlbumB, ignoreCase = true)) {
            return true
        }
    }
    return false
}

/**
 * 合并同一首歌曲在两个不同来源下的最高音质与最全元数据（避免同一首歌同时出现 Hi-Res 与 SQ 两条记录）
 */
fun mergeTrackHigherQuality(preferredOrderSong: Song, otherSong: Song): Song {
    val bestHiResHash = preferredOrderSong.hashHiRes.ifBlank { otherSong.hashHiRes }
    val bestFlacHash = preferredOrderSong.hashFlac.ifBlank { otherSong.hashFlac }
    val best320Hash = preferredOrderSong.hash320.ifBlank { otherSong.hash320 }
    val best128Hash = preferredOrderSong.hash128.ifBlank { otherSong.hash128 }
    val hasHiRes = preferredOrderSong.isHiRes || otherSong.isHiRes || bestHiResHash.isNotBlank()
    val hasFlac = preferredOrderSong.isLossless || otherSong.isLossless || bestFlacHash.isNotBlank() || hasHiRes
    val has320 = best320Hash.isNotBlank() || preferredOrderSong.quality == "320" || otherSong.quality == "320" || hasFlac
    val mergedQualities = buildList {
        add(AudioQuality.STANDARD)
        if (has320) add(AudioQuality.HIGH)
        if (hasFlac) add(AudioQuality.LOSSLESS)
        if (hasHiRes) add(AudioQuality.HI_RES)
    }
    val bestHash = when {
        hasHiRes && bestHiResHash.isNotBlank() -> bestHiResHash
        hasFlac && bestFlacHash.isNotBlank() -> bestFlacHash
        has320 && best320Hash.isNotBlank() -> best320Hash
        best128Hash.isNotBlank() -> best128Hash
        else -> preferredOrderSong.hash.ifBlank { otherSong.hash }
    }
    return preferredOrderSong.copy(
        id = preferredOrderSong.id.ifBlank { otherSong.id },
        hash = bestHash,
        hash128 = best128Hash,
        hash320 = best320Hash,
        hashFlac = bestFlacHash,
        hashHiRes = bestHiResHash,
        album = preferredOrderSong.album.ifBlank { otherSong.album },
        albumId = preferredOrderSong.albumId.ifBlank { otherSong.albumId },
        coverUrl = preferredOrderSong.coverUrl.ifBlank { otherSong.coverUrl },
        durationMs = preferredOrderSong.durationMs.takeIf { it > 0L } ?: otherSong.durationMs,
        isVip = preferredOrderSong.isVip || otherSong.isVip,
        isLossless = hasFlac,
        isHiRes = hasHiRes,
        albumAudioId = preferredOrderSong.albumAudioId.takeIf { it > 0L } ?: otherSong.albumAudioId,
        audioId = preferredOrderSong.audioId.takeIf { it > 0L } ?: otherSong.audioId,
        mixSongId = preferredOrderSong.mixSongId.ifBlank { otherSong.mixSongId },
        quality = if (hasHiRes) "high" else if (hasFlac) "flac" else if (has320) "320" else "128",
        availableQualities = mergedQualities,
        bitrateKbps = maxOf(preferredOrderSong.bitrateKbps, otherSong.bitrateKbps),
        fileSizeByte = maxOf(preferredOrderSong.fileSizeByte, otherSong.fileSizeByte),
        publishDate = preferredOrderSong.publishDate.ifBlank { otherSong.publishDate },
        copyrightUnavailable = preferredOrderSong.copyrightUnavailable && otherSong.copyrightUnavailable,
        isOriginal = preferredOrderSong.isOriginal || otherSong.isOriginal,
        isLegacyCopyright = preferredOrderSong.isLegacyCopyright && otherSong.isLegacyCopyright,
        heatLevel = maxOf(preferredOrderSong.heatLevel, otherSong.heatLevel),
        ownerCount = maxOf(preferredOrderSong.ownerCount, otherSong.ownerCount)
    )
}

/**
 * 对歌曲列表按同一首歌曲进行 O(N) 快速去重并合并最高音质标识
 */
fun deduplicateAndMergeSongs(songs: List<Song>): List<Song> =
    SongIdentityIndex.deduplicateAndMergeFast(songs)

open class PlaybackHistoryRepository(private val context: Context?) {
    companion object {
        const val MAX_HISTORY_ENTRIES = 3_000
    }

    private val prefs: SharedPreferences? by lazy {
        try {
            context?.applicationContext?.getSharedPreferences("play_history", Context.MODE_PRIVATE)
        } catch (_: Exception) {
            null
        }
    }
    private val historyDir: File? by lazy {
        try {
            context?.applicationContext?.filesDir?.resolve("play_history_store")?.apply {
                if (!exists()) mkdirs()
            }
        } catch (_: Exception) {
            null
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val memoryHistory = ConcurrentHashMap<String, List<Song>>()

    /**
     * 仅释放内存中的播放历史列表（绝不删除磁盘文件），默认保留当前活跃账号避免返回列表闪烁。
     */
    @Synchronized
    fun trimMemoryCaches(activeUserId: String?, keepActiveUser: Boolean = true) {
        val activeKey = "songs_${activeUserId ?: "guest"}"
        if (keepActiveUser) {
            val iter = memoryHistory.keys.iterator()
            while (iter.hasNext()) {
                val k = iter.next()
                if (k != activeKey) iter.remove()
            }
        } else {
            flushPendingPersist()
            memoryHistory.clear()
        }
    }

    private val _historyVersion = MutableStateFlow(0)
    val historyVersion: StateFlow<Int> = _historyVersion.asStateFlow()

    private fun historyFileFor(key: String): File? {
        val dir = historyDir ?: return null
        val safeName = key.replace(SAFE_HISTORY_FILE_KEY_REGEX, "_")
        return File(dir, "$safeName.json")
    }

    @Synchronized
    open fun get(userId: String?): List<Song> {
        val key = "songs_${userId ?: "guest"}"
        memoryHistory[key]?.let { return it }
        val file = historyFileFor(key)
        val deduped = if (file != null && file.exists()) {
            try {
                val parsed = file.bufferedReader(Charsets.UTF_8).use { reader ->
                    KugouSigner.gson.fromJson<List<Song?>>(reader, object : TypeToken<List<Song?>>() {}.type)
                }
                if (parsed == null) {
                    AtomicFilePersistence.backupCorruptFileIfNeeded(file)
                    emptyList()
                } else {
                    // KugouSigner.gson 已通过 FastModelTypeAdapters.songAdapter 在流式解析中内联完成 sanitize，免去二次全量深拷贝
                    deduplicateAndMergeSongs(parsed.filterNotNull())
                        .take(MAX_HISTORY_ENTRIES)
                }
            } catch (_: Throwable) {
                AtomicFilePersistence.backupCorruptFileIfNeeded(file)
                emptyList()
            }
        } else {
            runCatching {
                val raw = prefs?.getString(key, "[]") ?: "[]"
                val parsed = KugouSigner.gson.fromJson<List<Song?>>(raw, object : TypeToken<List<Song?>>() {}.type)
                    ?.filterNotNull()
                    ?: emptyList()
                deduplicateAndMergeSongs(parsed).take(MAX_HISTORY_ENTRIES)
            }.getOrDefault(emptyList())
        }
        memoryHistory[key] = deduped
        return deduped
    }

    private val pendingPersistJobs = ConcurrentHashMap<String, Job>()
    private val pendingPersistDirtyKeys = ConcurrentHashMap.newKeySet<String>()

    private fun writeHistoryNow(key: String, songs: List<Song>, syncToDisk: Boolean) {
        runCatching {
            val file = historyFileFor(key)
            if (file != null) {
                file.parentFile?.let { dir -> if (!dir.exists()) dir.mkdirs() }
                AtomicFilePersistence.writeJsonAtomically(file, syncToDisk = syncToDisk) { writer ->
                    KugouSigner.gson.toJson(songs, writer)
                }
                if (prefs?.contains(key) == true) {
                    prefs?.edit()?.remove(key)?.apply()
                }
            } else {
                val json = KugouSigner.gson.toJson(songs)
                prefs?.edit()?.putString(key, json)?.apply()
            }
            Unit
        }
    }

    private fun persistHistoryAsync(key: String, songs: List<Song>, debounced: Boolean = false) {
        if (!debounced) {
            pendingPersistJobs.remove(key)?.cancel()
            pendingPersistDirtyKeys.remove(key)
            ioScope.launch {
                writeHistoryNow(key, songs, syncToDisk = true)
            }
            return
        }
        pendingPersistDirtyKeys.add(key)
        pendingPersistJobs.remove(key)?.cancel()
        pendingPersistJobs[key] = ioScope.launch {
            delay(2_500L)
            val latest = synchronized(this@PlaybackHistoryRepository) {
                pendingPersistJobs.remove(key)
                if (!pendingPersistDirtyKeys.remove(key)) return@synchronized null
                memoryHistory[key]
            } ?: return@launch
            writeHistoryNow(key, latest, syncToDisk = false)
        }
    }

    @Synchronized
    fun flushPendingPersist() {
        if (pendingPersistDirtyKeys.isEmpty()) return
        val keys = pendingPersistDirtyKeys.toList()
        keys.forEach { key ->
            pendingPersistJobs.remove(key)?.cancel()
            pendingPersistDirtyKeys.remove(key)
            val latest = memoryHistory[key] ?: return@forEach
            ioScope.launch {
                writeHistoryNow(key, latest, syncToDisk = false)
            }
        }
    }

    @Synchronized
    open fun add(userId: String?, song: Song) {
        val key = "songs_${userId ?: "guest"}"
        val current = get(userId)
        // 单遍去重合并（消除旧版 firstOrNull + filterNot 双遍线性扫描）
        var matchedExisting: Song? = null
        val updated = ArrayList<Song>((current.size + 1).coerceAtMost(MAX_HISTORY_ENTRIES))
        updated.add(song)
        for (item in current) {
            if (isSameMusicTrack(item, song)) {
                if (matchedExisting == null) {
                    matchedExisting = item
                }
            } else if (updated.size < MAX_HISTORY_ENTRIES) {
                updated.add(item)
            }
        }
        if (matchedExisting != null) {
            updated[0] = mergeTrackHigherQuality(song, matchedExisting)
        }
        memoryHistory[key] = updated
        _historyVersion.value += 1
        // 连续快速切歌合并为单次 2.5s 防抖落盘，避免每次切歌全量序列化 3000 首并阻塞 fsync
        persistHistoryAsync(key, updated, debounced = true)
    }

    @Synchronized
    open fun saveAll(userId: String?, songs: List<Song>) {
        val key = "songs_${userId ?: "guest"}"
        val deduped = deduplicateAndMergeSongs(songs).take(MAX_HISTORY_ENTRIES)
        val existing = memoryHistory[key]
        if (existing != null && existing == deduped) {
            val file = historyFileFor(key)
            if (file == null || file.exists()) return
        }
        memoryHistory[key] = deduped
        _historyVersion.value += 1
        persistHistoryAsync(key, deduped)
    }

    @Synchronized
    open fun clear(userId: String?) {
        val key = "songs_${userId ?: "guest"}"
        // 先置空列表再异步串行删盘，彻底杜绝删盘完成前并发 get() 读旧文件导致已清空历史复活
        pendingPersistJobs.remove(key)?.cancel()
        pendingPersistDirtyKeys.remove(key)
        memoryHistory[key] = emptyList()
        _historyVersion.value += 1
        ioScope.launch {
            runCatching {
                historyFileFor(key)?.takeIf { it.exists() }?.delete()
                prefs?.edit()?.remove(key)?.apply()
            }
        }
    }
}

/**
 * 发现页、歌单、榜单与电台曲目本地持久化秒开缓存 (Stale-While-Revalidate)
 * - 使用单线程串行调度器保证并发落盘严格保序；
 * - 歌单详情缓存拆分为独立 JSON 文件，防止单 SharedPreferences XML 膨胀引发 Activity.onStop() ANR；
 * - 支持 allowEmpty=true 覆盖写入空列表，修复取消最后一条收藏或删除最后一个歌单后重启复活的 Bug。
 */
/**
 * 歌单云端同步版本指纹（持久化在 `concept_discover_swr_cache_v3` 轻量偏好中）：
 * - 精准记录上次完整拉取时的 `listVersion`、`updateTimeSec`、`totalVersion`、云端曲目数与同步时间戳；
 * - 支撑冷启动、重复进入大歌单与单曲收藏时的 O(1) 版本比对跳过，避免对几千首大歌单反复全量回源。
 */
data class PlaylistSyncStamp(
    val listVersion: Long = 0L,
    val updateTimeSec: Long = 0L,
    val totalVersion: Long = 0L,
    val reportedTrackCount: Int = 0,
    val cachedSongCount: Int = 0,
    val isComplete: Boolean = false,
    val syncedAtMs: Long = 0L
) {
    fun encodeCompact(): String =
        "v1|$listVersion|$updateTimeSec|$totalVersion|$reportedTrackCount|$cachedSongCount|${if (isComplete) 1 else 0}|$syncedAtMs"

    companion object {
        fun decodeCompact(raw: String?): PlaylistSyncStamp? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split('|')
            if (parts.size < 8 || parts[0] != "v1") return null
            return PlaylistSyncStamp(
                listVersion = parts[1].toLongOrNull() ?: 0L,
                updateTimeSec = parts[2].toLongOrNull() ?: 0L,
                totalVersion = parts[3].toLongOrNull() ?: 0L,
                reportedTrackCount = parts[4].toIntOrNull() ?: 0,
                cachedSongCount = parts[5].toIntOrNull() ?: 0,
                isComplete = parts[6] == "1",
                syncedAtMs = parts[7].toLongOrNull() ?: 0L
            )
        }
    }
}

class DiscoverLocalCache(context: Context? = null) {
    private val appCtx: Context? = try { context?.applicationContext } catch (_: Exception) { null }
    private val prefs: SharedPreferences? by lazy {
        try {
            appCtx?.getSharedPreferences("concept_discover_swr_cache_v3", Context.MODE_PRIVATE)
        } catch (_: Exception) {
            null
        }
    }
    private val playlistCacheDir: File? by lazy {
        try {
            appCtx?.cacheDir?.resolve("swr_playlists")?.apply { if (!exists()) mkdirs() }
        } catch (_: Exception) {
            null
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val cacheIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private val memorySongListMap: MutableMap<String, List<Song>> = Collections.synchronizedMap(
        object : LinkedHashMap<String, List<Song>>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Song>>?): Boolean = size > 64
        }
    )
    private val memoryRankList = ConcurrentHashMap<String, List<RankItem>>()
    private val memoryFmChannelList = ConcurrentHashMap<String, List<FmChannel>>()
    private val memoryFmRotationState = ConcurrentHashMap<String, Pair<Int, List<String>>>()
    private val memoryPlaylistList = ConcurrentHashMap<String, List<Playlist>>()
    private val memoryFollowedArtistList = ConcurrentHashMap<String, List<FollowedArtist>>()
    private val memoryPurchasedAlbumList = ConcurrentHashMap<String, List<PurchasedAlbumItem>>()
    private val memoryPurchasedSongList = ConcurrentHashMap<String, List<PurchasedSongItem>>()
    private val memoryCloudDiskSummary = ConcurrentHashMap<String, CloudDiskSummary>()
    private val memoryDailyHistoryIndex = ConcurrentHashMap<String, List<String>>()
    private val memorySyncStampMap = ConcurrentHashMap<String, PlaylistSyncStamp>()
    // 按缓存键粒度的单飞读锁：冷启动 VipManager 预热与 HomeViewModel 水合并发命中同一文件时仅反序列化 1 次
    private val keyLoadLocks = ConcurrentHashMap<String, Any>()
    private val swrWriteCounter = java.util.concurrent.atomic.AtomicInteger(0)
    private fun keyLockFor(key: String): Any = keyLoadLocks.computeIfAbsent(key) { Any() }

    /**
     * 仅释放纯内存 SWR 歌单/榜单/歌手副本与闲置锁对象（严格保留磁盘 `swr_playlists/`，随时可秒级读盘恢复）。
     */
    fun trimMemoryCaches() {
        memorySongListMap.clear()
        memoryRankList.clear()
        memoryFmChannelList.clear()
        memoryPlaylistList.clear()
        memoryFollowedArtistList.clear()
        memoryPurchasedAlbumList.clear()
        memoryPurchasedSongList.clear()
        memoryCloudDiskSummary.clear()
        memoryDailyHistoryIndex.clear()
        memorySyncStampMap.clear()
        if (keyLoadLocks.size > 64) {
            keyLoadLocks.clear()
        }
    }

    private fun pruneSwrPlaylistDirIfNeeded(dir: File) {
        val files = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".json") } ?: return
        val maxFiles = 96
        val maxTotalBytes = 24L * 1024L * 1024L
        var totalBytes = files.sumOf { it.length() }
        if (files.size <= maxFiles && totalBytes <= maxTotalBytes) return
        val sorted = files.sortedBy { it.lastModified() }
        var remainingCount = sorted.size
        for (file in sorted) {
            if (remainingCount <= 76 && totalBytes <= (maxTotalBytes * 3L) / 4L) break
            val len = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) {
                remainingCount--
                totalBytes = (totalBytes - len).coerceAtLeast(0L)
            }
        }
    }

    private val songListType by lazy(LazyThreadSafetyMode.PUBLICATION) { object : TypeToken<List<Song?>>() {}.type }
    private val stringListType by lazy(LazyThreadSafetyMode.PUBLICATION) { object : TypeToken<List<String>>() {}.type }
    private val rankListType by lazy(LazyThreadSafetyMode.PUBLICATION) { object : TypeToken<List<RankItem>>() {}.type }
    private val fmChannelListType by lazy(LazyThreadSafetyMode.PUBLICATION) { object : TypeToken<List<FmChannel>>() {}.type }
    private val playlistListType by lazy(LazyThreadSafetyMode.PUBLICATION) { object : TypeToken<List<Playlist>>() {}.type }
    private val followedArtistListType by lazy(LazyThreadSafetyMode.PUBLICATION) { object : TypeToken<List<FollowedArtist>>() {}.type }
    private val purchasedAlbumListType by lazy(LazyThreadSafetyMode.PUBLICATION) { object : TypeToken<List<PurchasedAlbumItem>>() {}.type }
    private val purchasedSongListType by lazy(LazyThreadSafetyMode.PUBLICATION) { object : TypeToken<List<PurchasedSongItem>>() {}.type }

    private fun sanitizeCachedSong(s: Song): Song {
        // KugouSigner.gson 已通过 FastModelTypeAdapters.songAdapter 完成字段空值清洗；非 Hi-Res 歌曲零拷贝直通
        if (!s.isHiRes) return s
        val isVerifiedHiRes = s.hashHiRes.isNotBlank() &&
            !s.hashHiRes.equals(s.hash320, ignoreCase = true) &&
            !s.hashHiRes.equals(s.hash128, ignoreCase = true)
        if (isVerifiedHiRes) return s
        val downgradeFlac = s.hashFlac.ifBlank { s.hashHiRes }
        val cleanedQualities = s.effectiveQualities.filter { it != AudioQuality.HI_RES }.let { q ->
            if (downgradeFlac.isNotBlank() && AudioQuality.LOSSLESS !in q) q + AudioQuality.LOSSLESS else q
        }.ifEmpty { listOf(AudioQuality.STANDARD) }
        return s.copy(
            hashHiRes = "",
            hashFlac = downgradeFlac,
            isHiRes = false,
            isLossless = downgradeFlac.isNotBlank() || s.isLossless,
            quality = if (downgradeFlac.isNotBlank() || s.isLossless) "flac" else "320",
            availableQualities = cleanedQualities
        )
    }

    private fun playlistFileFor(key: String): File? {
        val dir = playlistCacheDir ?: return null
        val safeName = key.replace(SAFE_HISTORY_FILE_KEY_REGEX, "_")
        return File(dir, "$safeName.json")
    }

    private fun hasPersistedDedicatedFile(key: String): Boolean {
        val f = playlistFileFor(key) ?: return true
        return f.exists()
    }

    private fun <T> readDedicatedJson(key: String, type: java.lang.reflect.Type): T? {
        val f = playlistFileFor(key)
        if (f != null && f.exists()) {
            val fromFile = runCatching {
                f.bufferedReader(Charsets.UTF_8, 16 * 1024).use { reader ->
                    KugouSigner.gson.fromJson<T>(reader, type)
                }
            }.getOrNull()
            if (fromFile != null) return fromFile
        }
        val legacyRaw = prefs?.getString(key, null) ?: return null
        return runCatching { KugouSigner.gson.fromJson<T>(legacyRaw, type) }.getOrNull()
    }

    private fun writeDedicatedJsonAsync(key: String, payload: Any) {
        cacheIoScope.launch {
            runCatching {
                val f = playlistFileFor(key)
                if (f != null) {
                    f.parentFile?.mkdirs()
                    // SWR 缓存位于 cacheDir 且可随时由云端重建：保留临时文件+flush+原子 rename，关闭 fsync 消除冷启动闪存阻塞
                    AtomicFilePersistence.writeJsonAtomically(f, syncToDisk = false) { writer ->
                        KugouSigner.gson.toJson(payload, writer)
                    }
                    if ((swrWriteCounter.incrementAndGet() and 7) == 0) {
                        f.parentFile?.let { pruneSwrPlaylistDirIfNeeded(it) }
                    }
                    if (prefs?.contains(key) == true) {
                        prefs?.edit()?.remove(key)?.apply()
                    }
                } else {
                    prefs?.edit()?.putString(key, KugouSigner.gson.toJson(payload))?.apply()
                }
                Unit
            }
        }
    }

    private fun getSongList(key: String, useDedicatedFile: Boolean = true): List<Song> {
        memorySongListMap[key]?.let { return it }
        return synchronized(keyLockFor(key)) {
            memorySongListMap[key]?.let { return@synchronized it }
            runCatching {
                val rawList: List<Song?> = if (useDedicatedFile && playlistCacheDir != null) {
                    readDedicatedJson<List<Song?>>(key, songListType) ?: return@synchronized emptyList()
                } else {
                    val raw = prefs?.getString(key, null) ?: return@synchronized emptyList()
                    KugouSigner.gson.fromJson(raw, songListType) ?: emptyList()
                }
                val list = ArrayList<Song>(rawList.size)
                for (i in 0 until rawList.size) {
                    val item = rawList[i] ?: continue
                    list.add(sanitizeCachedSong(item))
                }
                memorySongListMap[key] = list
                list
            }.getOrDefault(emptyList())
        }
    }

    private fun saveSongList(
        key: String,
        songs: List<Song>,
        maxPersistCount: Int = Int.MAX_VALUE,
        allowEmpty: Boolean = false,
        useDedicatedFile: Boolean = true
    ) {
        if (songs.isEmpty() && !allowEmpty) return
        val persisted = if (maxPersistCount < songs.size) songs.take(maxPersistCount) else songs
        val prev = memorySongListMap[key]
        if (prev != null && prev == persisted && (!useDedicatedFile || hasPersistedDedicatedFile(key))) {
            return
        }
        memorySongListMap[key] = persisted
        if (useDedicatedFile && playlistCacheDir != null) {
            writeDedicatedJsonAsync(key, persisted)
        } else {
            cacheIoScope.launch {
                runCatching {
                    prefs?.edit()?.putString(key, KugouSigner.gson.toJson(persisted))?.apply()
                }
            }
        }
    }

    fun getDailyRecommend(userId: String?): List<Song> =
        getSongList("daily_rec_${userId ?: "guest"}")

    fun saveDailyRecommend(userId: String?, songs: List<Song>) =
        saveSongList("daily_rec_${userId ?: "guest"}", songs)

    /**
     * 按账号 + 8位日期 (yyyyMMdd) 归档当日真实日推曲目快照（最多保留最近 10 天，保证含今日在内完整 7 天回溯不断档）
     */
    fun saveDailyRecommendHistorySnapshot(userId: String?, compactDate: String, songs: List<Song>) {
        val cleanDate = compactDate.filter { it.isDigit() }
        if (cleanDate.length != 8 || songs.isEmpty()) return
        val uid = userId?.takeIf { it.isNotBlank() } ?: "guest"
        val snapKey = "daily_rec_hist_${uid}_$cleanDate"
        saveSongList(snapKey, songs, allowEmpty = false, useDedicatedFile = true)

        val idxKey = "daily_rec_hist_dates_$uid"
        val existing = listDailyRecommendHistoryDates(userId).toMutableList()
        existing.remove(cleanDate)
        existing.add(0, cleanDate)
        val sorted = existing.distinct().sortedDescending()
        val kept = sorted.take(10)
        val dropped = sorted.drop(10)
        memoryDailyHistoryIndex[idxKey] = kept
        cacheIoScope.launch {
            runCatching {
                prefs?.edit()?.putString(idxKey, KugouSigner.gson.toJson(kept))?.apply()
                dropped.forEach { oldDate ->
                    val oldKey = "daily_rec_hist_${uid}_$oldDate"
                    memorySongListMap.remove(oldKey)
                    playlistFileFor(oldKey)?.let { if (it.exists()) runCatching { it.delete() } }
                }
            }
        }
    }

    fun getDailyRecommendHistorySnapshot(userId: String?, compactDate: String): List<Song> {
        val cleanDate = compactDate.filter { it.isDigit() }
        if (cleanDate.length != 8) return emptyList()
        val uid = userId?.takeIf { it.isNotBlank() } ?: "guest"
        return getSongList("daily_rec_hist_${uid}_$cleanDate", useDedicatedFile = true)
    }

    fun listDailyRecommendHistoryDates(userId: String?): List<String> {
        val uid = userId?.takeIf { it.isNotBlank() } ?: "guest"
        val idxKey = "daily_rec_hist_dates_$uid"
        memoryDailyHistoryIndex[idxKey]?.let { return it }
        return runCatching {
            val raw = prefs?.getString(idxKey, null) ?: return emptyList()
            val list: List<String> = KugouSigner.gson.fromJson(raw, stringListType) ?: emptyList()
            val clean = list.map { it.filter(Char::isDigit) }.filter { it.length == 8 }.distinct().sortedDescending()
            memoryDailyHistoryIndex[idxKey] = clean
            clean
        }.getOrDefault(emptyList())
    }

    /**
     * 按账号独立文件缓存完整音乐云盘曲目与容量摘要，支持秒开
     */
    fun getCloudDiskSummary(userId: String?): CloudDiskSummary? {
        val uid = userId?.takeIf { it.isNotBlank() } ?: "guest"
        val key = "cloud_disk_summary_$uid"
        memoryCloudDiskSummary[key]?.let { return it }
        return synchronized(keyLockFor(key)) {
            memoryCloudDiskSummary[key]?.let { return@synchronized it }
            runCatching {
                val f = playlistFileFor(key)
                if (f == null || !f.exists()) return@synchronized null
                val parsed = f.bufferedReader(Charsets.UTF_8, 16 * 1024).use { reader ->
                    KugouSigner.gson.fromJson(reader, CloudDiskSummary::class.java)
                } ?: return@synchronized null
                memoryCloudDiskSummary[key] = parsed
                parsed
            }.getOrNull()
        }
    }

    fun saveCloudDiskSummary(userId: String?, summary: CloudDiskSummary) {
        val uid = userId?.takeIf { it.isNotBlank() } ?: "guest"
        val key = "cloud_disk_summary_$uid"
        if (memoryCloudDiskSummary[key] == summary && hasPersistedDedicatedFile(key)) return
        memoryCloudDiskSummary[key] = summary
        cacheIoScope.launch {
            runCatching {
                val f = playlistFileFor(key) ?: return@launch
                f.parentFile?.mkdirs()
                AtomicFilePersistence.writeJsonAtomically(f, syncToDisk = false) { writer ->
                    KugouSigner.gson.toJson(summary, writer)
                }
            }
        }
    }

    fun getPersonalFm(userId: String?): List<Song> =
        getSongList("personal_fm_${userId ?: "guest"}")

    fun savePersonalFm(userId: String?, songs: List<Song>) =
        saveSongList("personal_fm_${userId ?: "guest"}", songs)

    fun getNewSongs(periodKey: String): List<Song> =
        getSongList("new_songs_${periodKey.uppercase()}")

    fun saveNewSongs(periodKey: String, songs: List<Song>) =
        saveSongList("new_songs_${periodKey.uppercase()}", songs)

    fun getRanks(): List<RankItem> {
        memoryRankList["ranks_all"]?.takeIf { it.isNotEmpty() }?.let { return it }
        return synchronized(keyLockFor("ranks_all")) {
            memoryRankList["ranks_all"]?.takeIf { it.isNotEmpty() }?.let { return@synchronized it }
            runCatching {
                val list: List<RankItem> = readDedicatedJson("ranks_all", rankListType) ?: emptyList()
                if (list.isNotEmpty()) {
                    memoryRankList["ranks_all"] = list
                }
                list
            }.getOrDefault(emptyList())
        }
    }

    fun saveRanks(ranks: List<RankItem>) {
        if (ranks.isEmpty()) return
        if (memoryRankList["ranks_all"] == ranks && hasPersistedDedicatedFile("ranks_all")) return
        memoryRankList["ranks_all"] = ranks
        writeDedicatedJsonAsync("ranks_all", ranks)
    }

    fun getFmChannels(): List<FmChannel> {
        memoryFmChannelList["fm_channels_all"]?.takeIf { it.isNotEmpty() }?.let { return it }
        return synchronized(keyLockFor("fm_channels_all")) {
            memoryFmChannelList["fm_channels_all"]?.takeIf { it.isNotEmpty() }?.let { return@synchronized it }
            runCatching {
                val list: List<FmChannel> = readDedicatedJson("fm_channels_all", fmChannelListType) ?: emptyList()
                if (list.isNotEmpty()) {
                    memoryFmChannelList["fm_channels_all"] = list
                }
                list
            }.getOrDefault(emptyList())
        }
    }

    fun saveFmChannels(channels: List<FmChannel>) {
        if (channels.isEmpty()) return
        if (memoryFmChannelList["fm_channels_all"] == channels && hasPersistedDedicatedFile("fm_channels_all")) return
        memoryFmChannelList["fm_channels_all"] = channels
        writeDedicatedJsonAsync("fm_channels_all", channels)
    }

    fun getRankSongs(rankId: Int): List<Song> =
        getSongList("rank_songs_$rankId", useDedicatedFile = true)

    fun saveRankSongs(rankId: Int, songs: List<Song>) =
        saveSongList("rank_songs_$rankId", songs, useDedicatedFile = true)

    fun getFmChannelSongs(channelId: String): List<Song> =
        getSongList("fm_channel_songs_$channelId", useDedicatedFile = true)

    fun saveFmChannelSongs(channelId: String, songs: List<Song>) =
        saveSongList("fm_channel_songs_$channelId", songs, useDedicatedFile = true)

    fun getFmChannelRotationState(channelId: String): Pair<Int, List<String>> {
        if (channelId.isBlank()) return 0 to emptyList()
        memoryFmRotationState[channelId]?.let { return it }
        return runCatching {
            val sp = prefs ?: return 0 to emptyList()
            val cursor = sp.getInt("fm_rot_cursor_$channelId", 0).coerceAtLeast(0)
            val rawKeys = sp.getString("fm_rot_keys_$channelId", null).orEmpty()
            val keys = if (rawKeys.isBlank()) {
                emptyList()
            } else {
                rawKeys.split('\n').filter { it.isNotBlank() }
            }
            (cursor to keys).also {
                if (cursor > 0 || keys.isNotEmpty()) {
                    memoryFmRotationState[channelId] = it
                }
            }
        }.getOrDefault(0 to emptyList())
    }

    fun saveFmChannelRotationState(channelId: String, cursor: Int, seenKeys: List<String>) {
        if (channelId.isBlank()) return
        val safeCursor = cursor.coerceAtLeast(0)
        val boundedKeys = seenKeys.takeLast(360)
        memoryFmRotationState[channelId] = safeCursor to boundedKeys
        cacheIoScope.launch {
            runCatching {
                prefs?.edit()
                    ?.putInt("fm_rot_cursor_$channelId", safeCursor)
                    ?.putString("fm_rot_keys_$channelId", boundedKeys.joinToString("\n"))
                    ?.apply()
            }
        }
    }

    fun getPlaylistSongs(playlistId: String): List<Song> =
        getSongList("playlist_songs_$playlistId", useDedicatedFile = true)

    fun savePlaylistSongs(playlistId: String, songs: List<Song>, allowEmpty: Boolean = true) =
        saveSongList("playlist_songs_$playlistId", songs, allowEmpty = allowEmpty, useDedicatedFile = true)

    private fun getSyncStampByKey(key: String): PlaylistSyncStamp? {
        memorySyncStampMap[key]?.let { return it }
        val raw = runCatching { prefs?.getString(key, null) }.getOrNull() ?: return null
        val parsed = PlaylistSyncStamp.decodeCompact(raw) ?: return null
        memorySyncStampMap[key] = parsed
        return parsed
    }

    private fun saveSyncStampByKey(key: String, stamp: PlaylistSyncStamp) {
        if (memorySyncStampMap[key] == stamp) return
        memorySyncStampMap[key] = stamp
        cacheIoScope.launch {
            runCatching {
                prefs?.edit()?.putString(key, stamp.encodeCompact())?.apply()
            }
        }
    }

    private fun clearSyncStampByKey(key: String) {
        memorySyncStampMap.remove(key)
        cacheIoScope.launch {
            runCatching {
                prefs?.edit()?.remove(key)?.apply()
            }
        }
    }

    fun getPlaylistSyncStamp(playlistId: String): PlaylistSyncStamp? {
        val clean = playlistId.trim()
        if (clean.isEmpty()) return null
        return getSyncStampByKey("pl_sync_stamp_$clean")
    }

    fun savePlaylistSyncStamp(playlistId: String, stamp: PlaylistSyncStamp) {
        val clean = playlistId.trim()
        if (clean.isEmpty()) return
        saveSyncStampByKey("pl_sync_stamp_$clean", stamp)
    }

    fun clearPlaylistSyncStamp(playlistId: String) {
        val clean = playlistId.trim()
        if (clean.isEmpty()) return
        clearSyncStampByKey("pl_sync_stamp_$clean")
    }

    fun getLikedSyncStamp(userId: String?): PlaylistSyncStamp? =
        getSyncStampByKey("liked_sync_stamp_${userId ?: "guest"}")

    fun saveLikedSyncStamp(userId: String?, stamp: PlaylistSyncStamp) =
        saveSyncStampByKey("liked_sync_stamp_${userId ?: "guest"}", stamp)

    fun clearLikedSyncStamp(userId: String?) =
        clearSyncStampByKey("liked_sync_stamp_${userId ?: "guest"}")

    fun getUserPlaylists(userId: String?): List<Playlist> {
        val key = "user_playlists_${userId ?: "guest"}"
        memoryPlaylistList[key]?.let { list -> return list }
        return synchronized(keyLockFor(key)) {
            memoryPlaylistList[key]?.let { return@synchronized it }
            runCatching {
                val list: List<Playlist> = (readDedicatedJson<List<Playlist>>(key, playlistListType) ?: emptyList()).filterNot { it.isDefaultCollect }
                memoryPlaylistList[key] = list
                list
            }.getOrDefault(emptyList())
        }
    }

    fun saveUserPlaylists(userId: String?, playlists: List<Playlist>, allowEmpty: Boolean = true) {
        if (playlists.isEmpty() && !allowEmpty) return
        val key = "user_playlists_${userId ?: "guest"}"
        val cleaned = playlists.filterNot { it.isDefaultCollect }
        if (memoryPlaylistList[key] == cleaned && hasPersistedDedicatedFile(key)) return
        memoryPlaylistList[key] = cleaned
        writeDedicatedJsonAsync(key, cleaned)
    }

    fun getLikedSongs(userId: String?): List<Song> =
        getSongList("liked_songs_${userId ?: "guest"}", useDedicatedFile = true)

    fun saveLikedSongs(userId: String?, songs: List<Song>, allowEmpty: Boolean = true) =
        saveSongList("liked_songs_${userId ?: "guest"}", songs, allowEmpty = allowEmpty, useDedicatedFile = true)

    fun getFollowedArtists(userId: String?): List<FollowedArtist> {
        val key = "followed_artists_${userId ?: "guest"}"
        memoryFollowedArtistList[key]?.let { return it }
        return synchronized(keyLockFor(key)) {
            memoryFollowedArtistList[key]?.let { return@synchronized it }
            runCatching {
                val list: List<FollowedArtist> = readDedicatedJson(key, followedArtistListType) ?: emptyList()
                if (list.isNotEmpty()) {
                    memoryFollowedArtistList[key] = list
                }
                list
            }.getOrDefault(emptyList())
        }
    }

    fun saveFollowedArtists(userId: String?, artists: List<FollowedArtist>, allowEmpty: Boolean = true) {
        if (artists.isEmpty() && !allowEmpty) return
        val key = "followed_artists_${userId ?: "guest"}"
        if (memoryFollowedArtistList[key] == artists && hasPersistedDedicatedFile(key)) return
        memoryFollowedArtistList[key] = artists
        writeDedicatedJsonAsync(key, artists)
    }

    fun getPurchasedAlbums(userId: String?): List<PurchasedAlbumItem> {
        val key = "purchased_albums_${userId ?: "guest"}"
        memoryPurchasedAlbumList[key]?.let { return it }
        return synchronized(keyLockFor(key)) {
            memoryPurchasedAlbumList[key]?.let { return@synchronized it }
            runCatching {
                val list: List<PurchasedAlbumItem> = readDedicatedJson(key, purchasedAlbumListType) ?: emptyList()
                if (list.isNotEmpty()) {
                    memoryPurchasedAlbumList[key] = list
                }
                list
            }.getOrDefault(emptyList())
        }
    }

    fun savePurchasedAlbums(userId: String?, albums: List<PurchasedAlbumItem>, allowEmpty: Boolean = false) {
        if (albums.isEmpty() && !allowEmpty) return
        val key = "purchased_albums_${userId ?: "guest"}"
        if (memoryPurchasedAlbumList[key] == albums && hasPersistedDedicatedFile(key)) return
        memoryPurchasedAlbumList[key] = albums
        writeDedicatedJsonAsync(key, albums)
    }

    fun getPurchasedSongs(userId: String?): List<PurchasedSongItem> {
        val key = "purchased_songs_${userId ?: "guest"}"
        memoryPurchasedSongList[key]?.let { return it }
        return synchronized(keyLockFor(key)) {
            memoryPurchasedSongList[key]?.let { return@synchronized it }
            runCatching {
                val list: List<PurchasedSongItem> = readDedicatedJson(key, purchasedSongListType) ?: emptyList()
                if (list.isNotEmpty()) {
                    memoryPurchasedSongList[key] = list
                }
                list
            }.getOrDefault(emptyList())
        }
    }

    fun savePurchasedSongs(userId: String?, songs: List<PurchasedSongItem>, allowEmpty: Boolean = false) {
        if (songs.isEmpty() && !allowEmpty) return
        val key = "purchased_songs_${userId ?: "guest"}"
        if (memoryPurchasedSongList[key] == songs && hasPersistedDedicatedFile(key)) return
        memoryPurchasedSongList[key] = songs
        writeDedicatedJsonAsync(key, songs)
    }

    fun clearAll() {
        memorySongListMap.clear()
        memoryRankList.clear()
        memoryFmChannelList.clear()
        memoryFmRotationState.clear()
        memoryPlaylistList.clear()
        memoryFollowedArtistList.clear()
        memoryPurchasedAlbumList.clear()
        memoryPurchasedSongList.clear()
        memoryCloudDiskSummary.clear()
        memoryDailyHistoryIndex.clear()
        memorySyncStampMap.clear()
        cacheIoScope.launch {
            runCatching { prefs?.edit()?.clear()?.apply() }
            runCatching {
                playlistCacheDir?.listFiles()?.forEach { f ->
                    if (f.isFile) runCatching { f.delete() }
                }
            }
        }
    }
}
