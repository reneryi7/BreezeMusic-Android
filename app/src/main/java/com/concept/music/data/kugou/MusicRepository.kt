package com.concept.music.data.kugou

import com.concept.music.data.model.AlbumItem
import com.concept.music.data.model.ArtistItem
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.ComplexSearchResult
import com.concept.music.data.model.FmChannel
import com.concept.music.data.model.FollowedArtist
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.PlaylistItem
import com.concept.music.data.model.PurchasedAlbumItem
import com.concept.music.data.model.PurchasedSongItem
import com.concept.music.data.model.RankItem
import com.concept.music.data.model.SearchResult
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongComment
import com.concept.music.data.model.SongDetailInfo
import com.concept.music.data.model.UserGradeInfo
import com.google.gson.JsonObject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext

private val PUBLISH_DATE_YMD_REGEX = Regex("""(\d{4})[-./](\d{1,2})[-./](\d{1,2})""")
private val CLEAN_SORT_TITLE_LEADING_REGEX = Regex("""^[\s《》〈〉「」『』【】()（）\[\]"'“”‘’·\-_:：]+""")

private val cachedIcuTransliteratorPair: Pair<Any, java.lang.reflect.Method>? by lazy {
    runCatching {
        val cls = Class.forName("android.icu.text.Transliterator")
        val getInst = cls.getMethod("getInstance", String::class.java)
        val inst = getInst.invoke(null, "Han-Latin; NFD; [[:Nonspacing Mark:]] Remove; Upper()") ?: return@runCatching null
        val method = cls.getMethod("transliterate", String::class.java)
        inst to method
    }.getOrNull()
}

private val chinaCollatorThreadLocal = object : ThreadLocal<java.text.Collator>() {
    override fun initialValue(): java.text.Collator = java.text.Collator.getInstance(java.util.Locale.CHINA)
}

private val PINYIN_INITIAL_BOUNDARIES = listOf(
    'A' to "阿", 'B' to "八", 'C' to "擦", 'D' to "搭", 'E' to "蛾",
    'F' to "发", 'G' to "噶", 'H' to "哈", 'J' to "击", 'K' to "喀",
    'L' to "垃", 'M' to "妈", 'N' to "拿", 'O' to "哦", 'P' to "啪",
    'Q' to "期", 'R' to "然", 'S' to "撒", 'T' to "塌", 'W' to "挖",
    'X' to "昔", 'Y' to "压", 'Z' to "匝"
)

internal data class SongStreamSpec(
    val hash: String,
    val sizeBytes: Long,
    val bitrateKbps: Int,
    val extName: String = "",
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0
)

internal data class SongTechMeta(
    val specs: Map<AudioQuality, SongStreamSpec> = emptyMap(),
    val albumName: String = "",
    val publishDate: String = "",
    val company: String = "",
    val durationMs: Long = 0L
)

class MusicApiRepository(
    internal val transport: KugouTransport,
    internal val accounts: AccountRepository,
    internal val device: () -> DeviceIdentity = { DeviceIdentity("00000000-0000-0000-0000-000000000000", "0", "Android") }
) {
    @Volatile
    internal var ensureDfid: (suspend () -> String?)? = null
    /**
     * 获取已向酷狗风控注册过的合法 dfid：
     * - 本地已有合法注册 dfid 时零开销直接返回；
     * - 冷启动注册尚未返回时单飞短等待（≤ 1.5s），若远端不可达则严格返回 "-"，绝不合成未注册的假 MD5 dfid。
     */
    internal suspend fun resolveEffectiveDfid(): String {
        val current = device().dfid.trim()
        if (current.isNotEmpty() && current != "-") return current
        val fetched = ensureDfid?.let { provider ->
            kotlinx.coroutines.withTimeoutOrNull(1_500L) {
                suspendRunCatching { provider() }.getOrNull()
            }
        }?.trim().orEmpty()
        if (fetched.isNotEmpty() && fetched != "-") return fetched
        val rechecked = device().dfid.trim()
        return if (rechecked.isNotEmpty() && rechecked != "-") rechecked else "-"
    }
    internal data class CacheEntry<T>(
        val value: T,
        val savedAtMs: Long
    )

    internal val inFlightScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val inFlightPlayback = ConcurrentHashMap<String, Deferred<PlaybackResult>>()
    internal val playbackResultCache = ConcurrentHashMap<String, CacheEntry<PlaybackResult>>()
    internal val accompanyMissCache = ConcurrentHashMap<String, Long>()
    internal val playbackCacheTtlMs = 20 * 60 * 1000L
    internal val accompanyMissCacheTtlMs = 90 * 1000L
    // 容量提升至 5,000 且仅按主 hash / 请求 hash 建索引（避免单曲写入 5~9 条 relate_goods 引发大歌单 LRU 抖动）
    internal val privilegeLiteObjCache = com.concept.music.util.BoundedLruCache<String, JsonObject>(5000)

    // 记录每个电台与随心听的漫游偏移游标与已推去重池，确保每次刷新/换一批/继续漫游都获取 20 首全新曲目
    internal val fmChannelCursorMap = ConcurrentHashMap<String, AtomicInteger>()
    internal val fmChannelMetaMap = ConcurrentHashMap<String, FmChannel>()
    internal val fmChannelInitialSongsMap = ConcurrentHashMap<String, List<Song>>()
    internal val fmChannelPlaylistIdCache = ConcurrentHashMap<String, List<String>>()
    internal val seenFmChannelHashes = ConcurrentHashMap<String, com.concept.music.util.BoundedLruSet<String>>()
    internal val personalFmPoolCursor = AtomicInteger(0)
    internal val seenPersonalFmHashes = com.concept.music.util.BoundedLruSet<String>(600)
    private val userTasteSeedsLock = Any()
    @Volatile
    internal var userTasteSeedsCache: List<Song> = emptyList()
    internal val rankLatestVolMap = ConcurrentHashMap<String, Int>()
    internal val rankLatestVolFetchedAtMap = ConcurrentHashMap<String, Long>()
    internal val rankHighFreqIds = ConcurrentHashMap.newKeySet<Int>().apply {
        add(119413) // 在听热度榜（实时更新）
        add(90379)  // 星曜星光榜（每小时更新）
        add(106125) // 飙升榜·小时榜
    }
    internal val rankApiTypeMap = ConcurrentHashMap<Int, Int>()
    internal val rankSongTrendCache = com.concept.music.util.BoundedLruCache<String, Map<String, com.concept.music.data.model.RankSongTrend>>(64)
    internal val songRankingSummaryCache = com.concept.music.util.BoundedLruCache<Long, com.concept.music.data.model.SongRankingSummary>(400)
    internal val sceneSubTagCatalogCache = com.concept.music.util.BoundedLruCache<String, com.concept.music.data.model.SceneSubTagCatalog>(32)
    internal val albumPublishDateCache = com.concept.music.util.BoundedLruCache<String, String>(2500)
    internal val albumLanguageCache = com.concept.music.util.BoundedLruCache<String, String>(2500)
    internal val albumCompanyCache = com.concept.music.util.BoundedLruCache<String, String>(2500)
    internal val albumNameCache = com.concept.music.util.BoundedLruCache<String, String>(3000)
    internal val collectedPlaylistMetaCache = com.concept.music.util.BoundedLruCache<String, Playlist>(400)
    internal val commentResolvedResourceCache = com.concept.music.util.BoundedLruCache<String, Pair<String, String>>(400)

    fun cacheCollectedPlaylistMeta(playlist: Playlist) {
        val cacheKeys = playlist.globalCacheKeys()
        if (cacheKeys.isEmpty()) return
        val prev = cacheKeys.asSequence()
            .mapNotNull { collectedPlaylistMetaCache[it] }
            .firstOrNull { it.isSamePlaylistAs(playlist) }
        val merged = if (prev != null) {
            playlist.copy(
                coverUrl = playlist.coverUrl.ifBlank { prev.coverUrl },
                trackCount = if (playlist.trackCount > 0) playlist.trackCount else prev.trackCount,
                playCount = playlist.playCount.ifBlank { prev.playCount },
                description = playlist.description.ifBlank { prev.description },
                creatorName = playlist.creatorName.ifBlank { prev.creatorName },
                listId = if (playlist.listId > 0L) playlist.listId else prev.listId,
                globalCollectionId = playlist.globalCollectionId.ifBlank { prev.globalCollectionId },
                listCreateUserid = playlist.listCreateUserid.ifBlank { prev.listCreateUserid },
                listCreateListid = playlist.listCreateListid.ifBlank { prev.listCreateListid },
                listCreateGid = playlist.listCreateGid.ifBlank { prev.listCreateGid },
                specialId = playlist.specialId.ifBlank { prev.specialId }
            )
        } else {
            playlist
        }
        merged.globalCacheKeys().forEach { key ->
            collectedPlaylistMetaCache[key] = merged
        }
    }

    fun peekCollectedPlaylistMeta(playlist: Playlist): Playlist? {
        for (k in playlist.globalCacheKeys()) {
            val candidate = collectedPlaylistMetaCache[k] ?: continue
            if (candidate.isSamePlaylistAs(playlist)) {
                return candidate
            }
        }
        return null
    }

    fun peekCollectedPlaylistMetaById(rawId: String?): Playlist? {
        val clean = rawId?.trim().orEmpty()
        if (clean.isEmpty() || clean == "0") return null
        val lookupKeys = LinkedHashSet<String>()
        val cleanLower = clean.lowercase(java.util.Locale.ROOT)
        val parsed = Playlist.parseCollectionGid(clean)
        if (parsed != null) {
            lookupKeys.add(cleanLower)
            lookupKeys.add(parsed.canonicalCore)
            lookupKeys.add(parsed.ownerCompositeKey)
            if (parsed.isLegacySpecialCollection) {
                lookupKeys.add("sid:${parsed.ownerListId}")
            }
        } else if (Playlist.isPositiveNumericId(clean)) {
            lookupKeys.add("sid:$clean")
        } else {
            lookupKeys.add(cleanLower)
        }
        for (k in lookupKeys) {
            val candidate = collectedPlaylistMetaCache[k] ?: continue
            if (candidate.matchesIdentifier(clean)) {
                return candidate
            }
        }
        return null
    }

    internal fun cleanResolvedAlbumName(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val cleaned = raw.replace("<em>", "").replace("</em>", "").trim()
        if (cleaned.isEmpty() || cleaned == "0" || cleaned == "未知专辑" || cleaned == "精选专辑" || cleaned.equals("null", ignoreCase = true)) {
            return ""
        }
        return cleaned
    }

    private fun lookupTechAlbumByKey(rawKey: String): String? {
        if (rawKey.isEmpty()) return null
        val directHit = songTechMetaCache[rawKey]?.albumName
        if (!directHit.isNullOrBlank()) return directHit
        val normKey = rawKey.trim().lowercase()
        if (normKey.isEmpty()) return null
        return songTechMetaCache[normKey]?.albumName?.takeIf { it.isNotBlank() }
    }

    fun peekCachedAlbumName(song: Song): String {
        val direct = cleanResolvedAlbumName(song.album)
        if (direct.isNotBlank()) return direct
        val aid = song.albumId.trim()
        if (aid.isNotBlank() && aid != "0") {
            albumNameCache[aid]?.let { if (it.isNotBlank()) return it }
        }
        val aaid = song.albumAudioId.takeIf { it > 0L } ?: song.audioId.takeIf { it > 0L } ?: 0L
        if (aaid > 0L) {
            albumNameCache["aaid_$aaid"]?.let { if (it.isNotBlank()) return it }
        }
        if (songTechMetaCache.isEmpty()) return ""
        val fromTech = lookupTechAlbumByKey(song.hash)
            ?: lookupTechAlbumByKey(song.id)
            ?: lookupTechAlbumByKey(song.hash128)
            ?: lookupTechAlbumByKey(song.hash320)
            ?: lookupTechAlbumByKey(song.hashFlac)
            ?: lookupTechAlbumByKey(song.hashHiRes)
        return cleanResolvedAlbumName(fromTech)
    }

    internal val songTechMetaCache = com.concept.music.util.BoundedLruCache<String, SongTechMeta>(1500)

    internal fun cacheSongTechMeta(keys: Iterable<String>, meta: SongTechMeta) {
        for (rawKey in keys) {
            val k = rawKey.trim().lowercase()
            if (k.isNotBlank() && k != "0") {
                val existing = songTechMetaCache[k]
                if (existing == null) {
                    songTechMetaCache[k] = meta
                } else {
                    val mergedSpecs = existing.specs.toMutableMap()
                    for ((qKey, incomingSpec) in meta.specs) {
                        val prev = mergedSpecs[qKey]
                        if (prev != null) {
                            mergedSpecs[qKey] = incomingSpec.copy(
                                hash = incomingSpec.hash.ifBlank { prev.hash },
                                sizeBytes = if (incomingSpec.sizeBytes > 0L) incomingSpec.sizeBytes else prev.sizeBytes,
                                bitrateKbps = if (incomingSpec.bitrateKbps > 0) incomingSpec.bitrateKbps else prev.bitrateKbps,
                                extName = incomingSpec.extName.ifBlank { prev.extName },
                                sampleRateHz = if (incomingSpec.sampleRateHz > 0) incomingSpec.sampleRateHz else prev.sampleRateHz,
                                bitDepth = if (incomingSpec.bitDepth > 0) incomingSpec.bitDepth else prev.bitDepth
                            )
                        } else {
                            mergedSpecs[qKey] = incomingSpec
                        }
                    }
                    songTechMetaCache[k] = SongTechMeta(
                        specs = mergedSpecs,
                        albumName = meta.albumName.ifBlank { existing.albumName },
                        publishDate = meta.publishDate.ifBlank { existing.publishDate },
                        company = meta.company.ifBlank { existing.company },
                        durationMs = if (meta.durationMs > 0L) meta.durationMs else existing.durationMs
                    )
                }
            }
        }
    }
    @Volatile
    internal var lastPersonalFmSong: Song? = null

    internal fun normalizePublishDate(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val trimmed = raw.trim()
        if (trimmed == "0" || trimmed.startsWith("0000") || trimmed.startsWith("1900") || trimmed.startsWith("1970-01-01")) return ""
        val dateMatch = PUBLISH_DATE_YMD_REGEX.find(trimmed)
        if (dateMatch != null) {
            val y = dateMatch.groupValues[1].toIntOrNull() ?: return ""
            val m = dateMatch.groupValues[2].toIntOrNull() ?: return ""
            val d = dateMatch.groupValues[3].toIntOrNull() ?: return ""
            if (y in 1971..2100 && m in 1..12 && d in 1..31) {
                return runCatching { java.time.LocalDate.of(y, m, d).toString() }.getOrDefault("")
            }
        }
        if (trimmed.length >= 8 && trimmed.take(8).all { it.isDigit() }) {
            val y = trimmed.substring(0, 4).toIntOrNull() ?: 0
            val m = trimmed.substring(4, 6).toIntOrNull() ?: 0
            val d = trimmed.substring(6, 8).toIntOrNull() ?: 0
            if (y in 2000..2100 && m in 1..12 && d in 1..31) {
                return runCatching { java.time.LocalDate.of(y, m, d).toString() }.getOrDefault("")
            }
        }
        val num = trimmed.toLongOrNull()
        if (num != null && num > 100_000_000L) {
            return runCatching {
                val instant = if (num > 10_000_000_000L) java.time.Instant.ofEpochMilli(num) else java.time.Instant.ofEpochSecond(num)
                instant.atZone(CHINA_ZONE).toLocalDate().toString()
            }.getOrDefault("")
        }
        return ""
    }

    internal fun cleanTitleForSort(rawTitle: String): String {
        val stripped = rawTitle.trim()
            .replace(CLEAN_SORT_TITLE_LEADING_REGEX, "")
            .trim()
        return stripped.ifBlank { rawTitle.trim() }
    }

    internal fun extractTitleFirstLetter(rawTitle: String): Char {
        val clean = cleanTitleForSort(rawTitle)
        if (clean.isEmpty()) return '#'
        val firstChar = clean[0]
        if (firstChar in 'a'..'z') return firstChar.uppercaseChar()
        if (firstChar in 'A'..'Z') return firstChar
        if (firstChar in '0'..'9') return firstChar

        // 优先复用预缓存的 Android ICU Transliterator (Han-Latin) 反射句柄，零重复反射开销
        val icuPair = cachedIcuTransliteratorPair
        if (icuPair != null) {
            val icuInitial = runCatching {
                val latin = synchronized(icuPair.first) {
                    icuPair.second.invoke(icuPair.first, firstChar.toString()) as? String
                }?.trim().orEmpty()
                latin.firstOrNull { it in 'A'..'Z' }
            }.getOrNull()
            if (icuInitial != null) return icuInitial
        }

        val collator = chinaCollatorThreadLocal.get() ?: java.text.Collator.getInstance(java.util.Locale.CHINA)
        val target = firstChar.toString()
        for (i in PINYIN_INITIAL_BOUNDARIES.indices.reversed()) {
            if (collator.compare(target, PINYIN_INITIAL_BOUNDARIES[i].second) >= 0) {
                return PINYIN_INITIAL_BOUNDARIES[i].first
            }
        }
        return '#'
    }

    internal val newSongExpressComparator = Comparator<Song> { a, b ->
        // 1. 严格按发行日期降序（越新越靠前，如 2026-10-17 在 2026-10-16 之前）
        val dateCmp = b.publishDate.compareTo(a.publishDate)
        if (dateCmp != 0) return@Comparator dateCmp

        // 2. 相同发行时间按歌名首字母升序 (A -> Z)
        val initA = extractTitleFirstLetter(a.title)
        val initB = extractTitleFirstLetter(b.title)
        if (initA != initB) return@Comparator initA.compareTo(initB)

        // 3. 首字母相同时按完整歌名拼音/字典序升序
        val collator = chinaCollatorThreadLocal.get() ?: java.text.Collator.getInstance(java.util.Locale.CHINA)
        val titleCmp = collator.compare(cleanTitleForSort(a.title), cleanTitleForSort(b.title))
        if (titleCmp != 0) titleCmp else a.artist.compareTo(b.artist)
    }

    internal fun recordUserTasteSeeds(songs: List<Song>) {
        if (songs.isEmpty()) return
        val valid = songs.filter { it.hash.isNotBlank() && it.title != "未知歌曲" }
        if (valid.isEmpty()) return
        synchronized(userTasteSeedsLock) {
            userTasteSeedsCache = (valid + userTasteSeedsCache)
                .distinctBy { it.hash.ifBlank { it.id }.lowercase() }
                .take(160)
        }
    }

    internal fun diversifyArtistOrder(songs: List<Song>): List<Song> {
        if (songs.size <= 2) return songs
        val remaining = java.util.LinkedList(songs)
        val result = ArrayList<Song>(songs.size)
        while (remaining.isNotEmpty()) {
            val prev = if (result.isNotEmpty()) result[result.size - 1] else null
            if (prev == null) {
                result.add(remaining.removeFirst())
            } else {
                var picked: Song? = null
                val iter = remaining.iterator()
                while (iter.hasNext()) {
                    val cand = iter.next()
                    if (!cand.artist.equals(prev.artist, ignoreCase = true) &&
                        (cand.coverUrl.isBlank() || cand.coverUrl != prev.coverUrl)
                    ) {
                        picked = cand
                        iter.remove()
                        break
                    }
                }
                result.add(picked ?: remaining.removeFirst())
            }
        }
        return result
    }

    // 本地已关注歌手增量缓存与 singerid <-> target_userid 双向映射（防止关注/取关后因云端延迟或 ID 类型差异导致状态不同步）
    internal val localFollowedArtistsMap = ConcurrentHashMap<String, FollowedArtist>()
    internal val artistSingerToUserMap = ConcurrentHashMap<String, String>()
    internal val artistUserToSingerMap = ConcurrentHashMap<String, String>()
    internal val locallyUnfollowedArtistIds = ConcurrentHashMap.newKeySet<String>()

    internal fun putPlaybackCacheForTest(key: String, result: PlaybackResult) {
        playbackResultCache[key] = CacheEntry(result, System.currentTimeMillis())
    }

    fun onAccountChanged() {
        clearPlaybackCache()
        privilegeLiteObjCache.clear()
        localFollowedArtistsMap.clear()
        artistSingerToUserMap.clear()
        artistUserToSingerMap.clear()
        locallyUnfollowedArtistIds.clear()
        synchronized(userTasteSeedsLock) {
            userTasteSeedsCache = emptyList()
        }
        seenPersonalFmHashes.clear()
        collectedPlaylistMetaCache.clear()
        commentResolvedResourceCache.clear()
        synchronized(songCommentCountLock) {
            songCommentCountEntryCache.clear()
            latestCommentSongKey = null
        }
        KugouCsccReporter.onAccountChanged()
        LocalBlacklistFilter.clear()
    }

    fun clearUserTasteSeedsCache() {
        synchronized(userTasteSeedsLock) {
            userTasteSeedsCache = emptyList()
        }
    }

    fun seedSeenPersonalFmHashes(hashes: Collection<String>) {
        hashes.forEach { raw ->
            val clean = raw.trim().lowercase()
            if (clean.isNotBlank()) seenPersonalFmHashes.add(clean)
        }
    }

    fun seedSeenFmChannelSongs(channelId: String, songs: Collection<Song>) {
        if (channelId.isBlank() || songs.isEmpty()) return
        val seenSet = seenFmChannelHashes.getOrPut(channelId) {
            com.concept.music.util.BoundedLruSet(1800)
        }
        for (song in songs) {
            song.fmDeduplicationKeys().forEach { seenSet.add(it) }
        }
    }

    /**
     * 从磁盘缓存水合单台电台的滚动游标与历史已看指纹，确保跨重启刷新依旧给出完全不同的新歌。
     */
    fun seedFmChannelRotationState(channelId: String, cursor: Int, seenKeys: Collection<String>) {
        if (channelId.isBlank()) return
        if (cursor > 0) {
            val atomic = fmChannelCursorMap.getOrPut(channelId) { AtomicInteger(0) }
            if (atomic.get() < cursor) {
                atomic.compareAndSet(0, cursor)
            }
        }
        if (seenKeys.isNotEmpty()) {
            val seenSet = seenFmChannelHashes.getOrPut(channelId) {
                com.concept.music.util.BoundedLruSet(1800)
            }
            seenSet.addAll(seenKeys)
        }
    }

    /**
     * 导出单台电台当前游标与紧凑指纹快照（仅保存高辨识度曲目指纹，避免持久化膨胀）。
     */
    fun exportFmChannelRotationState(channelId: String, maxKeys: Int = 360): Pair<Int, List<String>> {
        if (channelId.isBlank()) return 0 to emptyList()
        val cursor = fmChannelCursorMap[channelId]?.get() ?: 0
        val allKeys = seenFmChannelHashes[channelId]?.toList().orEmpty()
        val compactKeys = allKeys
            .filter { it.startsWith("bta:") || it.startsWith("ta:") || it.startsWith("id:") || it.startsWith("aid:") }
            .takeLast(maxKeys)
        return cursor to compactKeys
    }

    fun cachedMetadataCount(): Int {
        return playbackResultCache.size +
            privilegeLiteObjCache.size +
            songTechMetaCache.size +
            albumNameCache.size +
            albumPublishDateCache.size
    }

    fun clearRuntimeMetadataCache() {
        clearPlaybackCache()
        privilegeLiteObjCache.clear()
        songTechMetaCache.clear()
        albumNameCache.clear()
        albumPublishDateCache.clear()
        albumCompanyCache.clear()
        albumLanguageCache.clear()
        collectedPlaylistMetaCache.clear()
        sceneSubTagCatalogCache.clear()
        commentResolvedResourceCache.clear()
        synchronized(songCommentCountLock) {
            songCommentCountEntryCache.clear()
        }
        commentSpecialChildIdCache.clear()
        commentMixSongIdCache.clear()
        trimFmChannelCachesLocked(maxChannels = 12)
    }

    internal fun trimFmChannelCachesLocked(maxChannels: Int = 24) {
        if (fmChannelInitialSongsMap.size > maxChannels) {
            val overflow = fmChannelInitialSongsMap.size - maxChannels
            fmChannelInitialSongsMap.keys.take(overflow).forEach { fmChannelInitialSongsMap.remove(it) }
        }
        if (seenFmChannelHashes.size > maxChannels) {
            val overflow = seenFmChannelHashes.size - maxChannels
            seenFmChannelHashes.keys.take(overflow).forEach { seenFmChannelHashes.remove(it) }
        }
        if (fmChannelPlaylistIdCache.size > maxChannels) {
            val overflow = fmChannelPlaylistIdCache.size - maxChannels
            fmChannelPlaylistIdCache.keys.take(overflow).forEach { fmChannelPlaylistIdCache.remove(it) }
        }
    }

    fun clearPlaybackCache(hash: String? = null) {
        if (hash.isNullOrBlank()) {
            playbackResultCache.clear()
        } else {
            val needle = hash.lowercase()
            playbackResultCache.keys.filter { it.startsWith(needle) || it.contains("_${needle}_") }.forEach {
                playbackResultCache.remove(it)
            }
        }
    }

    /**
     * 清理指定曲目全部音质档位（标准/高品/无损/Hi-Res/伴奏）的解析缓存，
     * 避免切音质或错误重试时因仅清主 hash 导致高音质缓存命中失效链接。
     */
    fun clearSongPlaybackCache(song: Song) {
        val needles = HashSet<String>(12)
        fun addHash(raw: String) {
            val clean = raw.trim().lowercase()
            if (clean.isNotEmpty()) needles.add(clean)
        }
        addHash(song.hash)
        addHash(song.hash128)
        addHash(song.mp3Hash128)
        addHash(song.hash320)
        addHash(song.hashFlac)
        addHash(song.hashHiRes)
        addHash(song.accompanyHash)
        addHash(song.hashMultitrack)
        if (needles.isEmpty()) return
        // 单遍扫描缓存键，替代原先 7 遍重复遍历
        val iter = playbackResultCache.keys.iterator()
        while (iter.hasNext()) {
            val key = iter.next()
            var matched = false
            for (needle in needles) {
                if (key.startsWith(needle) || key.contains("_${needle}_")) {
                    matched = true
                    break
                }
            }
            if (matched) {
                iter.remove()
            }
        }
        val missIter = accompanyMissCache.keys.iterator()
        while (missIter.hasNext()) {
            val key = missIter.next()
            for (needle in needles) {
                if (key.endsWith("_$needle")) {
                    missIter.remove()
                    break
                }
            }
        }
    }

    internal fun isAccompanyNegativeCached(missKey: String): Boolean {
        val savedAt = accompanyMissCache[missKey] ?: return false
        val age = System.currentTimeMillis() - savedAt
        if (age in 0L..accompanyMissCacheTtlMs) return true
        accompanyMissCache.remove(missKey, savedAt)
        return false
    }

    internal fun markAccompanyNegativeCache(missKey: String) {
        val now = System.currentTimeMillis()
        if (accompanyMissCache.size > 256) {
            accompanyMissCache.entries.removeIf { (_, ts) -> now - ts > accompanyMissCacheTtlMs }
            if (accompanyMissCache.size > 256) {
                accompanyMissCache.clear()
            }
        }
        accompanyMissCache[missKey] = now
    }

    internal fun clearAccompanyNegativeCache(missKey: String) {
        if (missKey.isNotBlank()) {
            accompanyMissCache.remove(missKey)
        }
    }

    internal fun getValidCachedPlayback(cacheKey: String, legacyKey: String? = null): PlaybackResult? {
        val keyToUse = when {
            playbackResultCache.containsKey(cacheKey) -> cacheKey
            legacyKey != null && playbackResultCache.containsKey(legacyKey) -> legacyKey
            else -> return null
        }
        val entry = playbackResultCache[keyToUse] ?: return null
        if (entry.value.isFreePart) {
            playbackResultCache.remove(keyToUse, entry)
            return null
        }
        val ageMs = System.currentTimeMillis() - entry.savedAtMs
        if (ageMs in 0L..playbackCacheTtlMs) {
            return entry.value
        }
        playbackResultCache.remove(keyToUse, entry)
        return null
    }

    internal fun putCachedPlayback(cacheKey: String, result: PlaybackResult, vararg aliasKeys: String) {
        if (result.isFreePart) return
        val now = System.currentTimeMillis()
        if (playbackResultCache.size > 512) {
            playbackResultCache.entries
                .filter { (_, entry) -> now - entry.savedAtMs > playbackCacheTtlMs }
                .forEach { (k, entry) ->
                    playbackResultCache.remove(k, entry)
                }
            if (playbackResultCache.size > 512) {
                playbackResultCache.entries
                    .sortedBy { it.value.savedAtMs }
                    .take(128)
                    .forEach { (k, entry) ->
                        playbackResultCache.remove(k, entry)
                    }
            }
        }
        val entry = CacheEntry(result, now)
        playbackResultCache[cacheKey] = entry
        aliasKeys.forEach { alias ->
            if (alias.isNotBlank()) {
                playbackResultCache[alias] = entry
            }
        }
    }

    /**
     * 零延迟同步探查内存中的播放解析结果缓存：
     * 若命中且未过期，直接返回 PlaybackResult，使点击播放无需等待异步网络解析。
     */
    fun peekCachedPlayback(
        song: Song,
        preferredQuality: AudioQuality = song.highestQuality,
        useAccompaniment: Boolean = false
    ): PlaybackResult? {
        val userScope = accounts.context()?.session?.userId ?: "guest"
        if (useAccompaniment) {
            val baseHashLower = song.hash
                .ifBlank { song.hash320 }
                .ifBlank { song.hash128 }
                .ifBlank { song.mp3Hash128 }
                .ifBlank { song.hashFlac }
                .trim().lowercase()
            if (baseHashLower.isBlank()) return null
            val accCacheKey = "${userScope}_acc3_${baseHashLower}_${preferredQuality.apiValue}"
            return getValidCachedPlayback(accCacheKey)?.takeIf {
                it.accompanySourceType != AccompanySourceType.NONE && it.url.isNotBlank()
            }
        }
        val targetHash = song.hashForQuality(preferredQuality).ifBlank { song.hash }
        if (targetHash.isBlank() && song.hash.isBlank()) return null
        val primaryHashLower = targetHash.ifBlank { song.hash }.lowercase()
        val legacyKey = "${primaryHashLower}_${preferredQuality.apiValue}"
        val cacheKey = "${userScope}_$legacyKey"
        getValidCachedPlayback(cacheKey, legacyKey)?.let { return it }
        if (song.hash.isNotBlank() && !song.hash.equals(primaryHashLower, ignoreCase = true)) {
            val baseLegacy = "${song.hash.lowercase()}_${preferredQuality.apiValue}"
            val baseKey = "${userScope}_$baseLegacy"
            getValidCachedPlayback(baseKey, baseLegacy)?.let { return it }
        }
        return null
    }

    /**
     * 后台静默预热列表前排歌曲的播放直链缓存，使点击列表任意首屏歌曲时直接 0ms 命中缓存起播。
     */
    suspend fun prewarmSongsPlayback(
        songs: List<Song>,
        preferredQuality: AudioQuality = AudioQuality.HIGH,
        maxCount: Int = 3
    ) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val candidates = songs
            .filter { it.hash.isNotBlank() || it.hash128.isNotBlank() || it.hash320.isNotBlank() }
            .take(maxCount.coerceIn(1, 6))
        if (candidates.isEmpty()) return@withContext
        coroutineScope {
            candidates.map { song ->
                async {
                    val q = if (preferredQuality in song.effectiveQualities) preferredQuality else song.highestQuality
                    if (peekCachedPlayback(song, q, useAccompaniment = false) == null) {
                        suspendRunCatching { resolvePlayback(song, q, useAccompaniment = false) }
                    }
                }
            }.forEach { it.await() }
        }
    }

    internal suspend fun <T> auth(block: suspend (AccountContext) -> T): T {
        val context = accounts.context() ?: throw ApiFailure(20010, "请先登录酷狗账号")
        return accounts.authenticated(context) { freshSession ->
            block(context.copy(session = freshSession))
        }
    }

    internal val discoveryStyleTagGroups = listOf(
        "S11",   // 摇滚
        "S6",    // 爵士
        "S5",    // 民谣
        "S7",    // R&B
        "S3",    // 电子
        "S10",   // ACG
        "S2",    // 国风
        "S20",   // 纯音乐
        "S12",   // 古典乐
        "S8"     // 乡村
    )

    private data class TimedCommentCount(
        val count: Int,
        val savedAtMs: Long
    )

    private val songCommentCountLock = Any()
    @Volatile
    private var latestCommentSongKey: String? = null
    private val songCommentCountEntryCache = com.concept.music.util.BoundedLruCache<String, TimedCommentCount>(600)
    private val songCommentCountFreshTtlMs = 5 * 60 * 1000L

    internal fun songCommentCountKey(song: Song): String =
        "${song.id.trim()}_${song.hash.trim()}".lowercase(java.util.Locale.ROOT)

    fun getSongCommentCount(song: Song): Int = synchronized(songCommentCountLock) {
        songCommentCountEntryCache[songCommentCountKey(song)]?.count ?: 0
    }

    /**
     * 获取仍在新鲜期（5 分钟内）内的已确认评论计数（可区分“未拉取过/已过期” `null` 与“真实 0 评论” `0`）。
     */
    fun getFreshSongCommentCount(song: Song): Int? = synchronized(songCommentCountLock) {
        val entry = songCommentCountEntryCache[songCommentCountKey(song)] ?: return null
        if (System.currentTimeMillis() - entry.savedAtMs > songCommentCountFreshTtlMs) return null
        entry.count
    }

    internal fun markActiveCommentSong(songKey: String) {
        if (songKey.isBlank()) return
        synchronized(songCommentCountLock) {
            latestCommentSongKey = songKey
        }
    }

    internal fun recordSongCommentCount(songKey: String, count: Int, resetIfZero: Boolean = false): Int {
        if (songKey.isBlank()) return 0
        val sanitized = count.coerceAtLeast(0)
        return synchronized(songCommentCountLock) {
            val prev = songCommentCountEntryCache[songKey]?.count ?: 0
            val next = if (resetIfZero && sanitized == 0) {
                0
            } else {
                maxOf(prev, sanitized)
            }
            songCommentCountEntryCache[songKey] = TimedCommentCount(next, System.currentTimeMillis())
            next
        }
    }

    val lastSongCommentCount: Int
        get() {
            val key = latestCommentSongKey ?: return 0
            return synchronized(songCommentCountLock) { songCommentCountEntryCache[key]?.count ?: 0 }
        }
    internal val commentSpecialChildIdCache = com.concept.music.util.BoundedLruCache<String, String>(800)
    internal val commentMixSongIdCache = com.concept.music.util.BoundedLruCache<String, Long>(600)

    /**
     * 严格对齐 MakcRe/KuGouMusicApi module/comment_floor.js:
     * 主接口为 POST /mcomment/v1/hot_replylist，同时并发融合 /mcomment/v1/replylist 与 /m.comment.service/v1/replylist 分页，
     * 确保不仅能拉取前排高赞楼层回复，还能在「查看全部回复」时完整分页加载后续全部楼层评论。
     */

    /**
     * 当应用退入后台 (`TRIM_MEMORY_UI_HIDDEN`) 且未播放音频时温和修剪非核心大体积元数据缓存，降低后台驻留内存。
     */
    fun trimNonEssentialRuntimeCaches() {
        privilegeLiteObjCache.trimToSize(256)
        songTechMetaCache.trimToSize(300)
        albumNameCache.trimToSize(300)
        albumPublishDateCache.trimToSize(300)
        albumCompanyCache.trimToSize(200)
        albumLanguageCache.trimToSize(200)
        synchronized(songCommentCountLock) {
            songCommentCountEntryCache.trimToSize(120)
        }
        commentSpecialChildIdCache.trimToSize(160)
        sceneSubTagCatalogCache.trimToSize(8)
    }

    // ==================== 领域子模块门面委托 ====================
    suspend fun dailyRecommend(): List<Song> = dailyRecommendImpl()
    suspend fun userPlaylists(): List<Playlist> = userPlaylistsImpl()
    suspend fun createPlaylist(name: String): Boolean = createPlaylistImpl(name)
    suspend fun collectPlaylist(playlist: Playlist): Boolean = collectPlaylistImpl(playlist)
    suspend fun deleteOrUncollectPlaylist(playlist: Playlist): Boolean = deleteOrUncollectPlaylistImpl(playlist)
    suspend fun addSongToPlaylist(playlistId: Long, song: Song): Boolean = addSongToPlaylistImpl(playlistId, song)
    internal suspend fun addSongToPlaylistDetailed(playlistId: Long, song: Song): AddPlaylistSongResult =
        addSongToPlaylistDetailedImpl(playlistId, song)
    suspend fun addSongsToPlaylistBatch(playlistId: Long, songs: List<Song>): Int = addSongsToPlaylistBatchImpl(playlistId, songs)
    suspend fun removeSongFromPlaylist(playlistId: Long, song: Song): Boolean = removeSongFromPlaylistImpl(playlistId, song)
    suspend fun removeSongsFromPlaylistBatch(playlistId: Long, songs: List<Song>): Boolean = removeSongsFromPlaylistBatchImpl(playlistId, songs)
    suspend fun playlistSongs(
        playlist: Playlist,
        onProgress: ((List<Song>) -> Unit)? = null,
        existingTracksHint: List<Song> = emptyList()
    ): List<Song> = playlistSongsImpl(playlist, onProgress, existingTracksHint)
    internal suspend fun playlistSongsDetailed(
        playlist: Playlist,
        onProgress: ((List<Song>) -> Unit)? = null,
        existingTracksHint: List<Song> = emptyList()
    ): PlaylistSongsFetchResult = playlistSongsDetailedImpl(playlist, onProgress, existingTracksHint)
    suspend fun fetchPlaylistSongsAll(
        collectionId: String,
        session: KugouSession? = accounts.context()?.session,
        onProgress: ((List<Song>) -> Unit)? = null,
        specialIdHint: String = "",
        maxPages: Int = 100,
        existingTracksHint: List<Song> = emptyList()
    ): List<Song> = fetchPlaylistSongsAllImpl(collectionId, session, onProgress, specialIdHint, maxPages, existingTracksHint)
    internal suspend fun fetchPlaylistSongsAllDetailed(
        collectionId: String,
        session: KugouSession? = accounts.context()?.session,
        onProgress: ((List<Song>) -> Unit)? = null,
        specialIdHint: String = "",
        maxPages: Int = 100,
        existingTracksHint: List<Song> = emptyList()
    ): PlaylistSongsFetchResult = fetchPlaylistSongsAllDetailedImpl(collectionId, session, onProgress, specialIdHint, maxPages, existingTracksHint)
    suspend fun playlistInfo(playlistId: String): Playlist? = playlistInfoImpl(playlistId)
    suspend fun enrichSongsPrivilegeLite(songs: List<Song>): List<Song> = enrichSongsPrivilegeLiteImpl(songs)
    suspend fun enrichSongsAlbumNamesBatch(songs: List<Song>): List<Song> = enrichSongsAlbumNamesBatchImpl(songs)
    suspend fun resolveSongAlbumMeta(song: Song): Pair<String, String> = resolveSongAlbumMetaImpl(song)
    suspend fun resolvePlayback(
    song: Song,
    preferredQuality: AudioQuality = song.highestQuality,
    useAccompaniment: Boolean = false
): PlaybackResult = resolvePlaybackImpl(song, preferredQuality, useAccompaniment)
    internal fun deduceQuality(
    url: String,
    bitrateRaw: Long?,
    fileSizeBytes: Long,
    durationMs: Long,
    extName: String?,
    requestedQuality: AudioQuality? = null,
    knownSpecs: Map<AudioQuality, SongStreamSpec> = emptyMap(),
    responseQuality: String? = null
): Pair<AudioQuality, Int> = deduceQualityImpl(url, bitrateRaw, fileSizeBytes, durationMs, extName, requestedQuality, knownSpecs, responseQuality)
    suspend fun searchSongs(keyword: String, page: Int = 1, pageSize: Int = 50): SearchResult = searchSongsImpl(keyword, page, pageSize)
    suspend fun searchHot(): List<String> = searchHotImpl()
    suspend fun searchSuggest(keyword: String): List<String> = searchSuggestImpl(keyword)
    internal fun normalizeSearchToken(raw: String): String = normalizeSearchTokenImpl(raw)
    internal fun extractArtistNameVariants(rawName: String): Set<String> = extractArtistNameVariantsImpl(rawName)
    internal fun extractBaseAlbumName(rawAlbumName: String): String = extractBaseAlbumNameImpl(rawAlbumName)
    internal fun extractBaseSongTitle(rawTitle: String): String = extractBaseSongTitleImpl(rawTitle)
    suspend fun searchComplex(keyword: String): ComplexSearchResult = searchComplexImpl(keyword)
    suspend fun searchAlbums(keyword: String, page: Int = 1, pageSize: Int = 30): List<AlbumItem> = searchAlbumsImpl(keyword, page, pageSize)
    suspend fun searchPlaylists(keyword: String, page: Int = 1, pageSize: Int = 30): List<PlaylistItem> = searchPlaylistsImpl(keyword, page, pageSize)
    suspend fun searchArtists(
    keyword: String,
    page: Int = 1,
    pageSize: Int = 30,
    allowSongFallback: Boolean = true
): List<ArtistItem> = searchArtistsImpl(keyword, page, pageSize, allowSongFallback)
    suspend fun albumSongs(albumId: String): List<Song> = albumSongsImpl(albumId)
    suspend fun albumDetail(albumId: String): AlbumItem? = albumDetailImpl(albumId)
    suspend fun artistDetail(artistId: String): ArtistItem? = artistDetailImpl(artistId)
    suspend fun artistSongs(artistId: String, sort: String = "hot", page: Int = 1, pageSize: Int = 100): List<Song> = artistSongsImpl(artistId, sort, page, pageSize)
    suspend fun artistAlbums(artistId: String, page: Int = 1, pageSize: Int = 50, sort: String = "new"): List<AlbumItem> = artistAlbumsImpl(artistId, page, pageSize, sort)
    suspend fun rankList(): List<RankItem> = rankListImpl()
    suspend fun rankRecommendedList(): List<RankItem> = rankRecommendedListImpl()
    suspend fun rankVolumes(
        rankId: Int,
        apiRankType: Int = resolveRankApiType(rankId)
    ): List<com.concept.music.data.model.RankVolumeYearGroup> = rankVolumesImpl(rankId, apiRankType)
    fun cachedRankSongTrends(rankId: Int, volId: Int = 0): Map<String, com.concept.music.data.model.RankSongTrend> =
        rankSongTrendCache["${rankId}_${volId.coerceAtLeast(0)}"] ?: emptyMap()
    suspend fun rankSongs(
    rankId: Int,
    page: Int = 1,
    pageSize: Int = 100,
    enrichPrivilege: Boolean = true,
    volId: Int? = null,
    apiRankType: Int? = null
): List<Song> = rankSongsImpl(rankId, page, pageSize, enrichPrivilege, volId, apiRankType)
    suspend fun rankSongsAll(
    rankId: Int,
    maxSongs: Int = 500,
    pageSize: Int = 100,
    volId: Int? = null,
    apiRankType: Int? = null,
    onProgress: ((List<Song>) -> Unit)? = null
): List<Song> = rankSongsAllImpl(rankId, maxSongs, pageSize, volId, apiRankType, onProgress)
    fun invalidateRankLatestVol(rankId: Int? = null) {
        if (rankId == null) {
            rankLatestVolMap.clear()
            rankLatestVolFetchedAtMap.clear()
        } else {
            val prefix = "${rankId}_"
            rankLatestVolMap.keys.removeIf { it.startsWith(prefix) }
            rankLatestVolFetchedAtMap.keys.removeIf { it.startsWith(prefix) }
        }
    }
    suspend fun playlistTags(): List<com.concept.music.data.model.PlaylistTagItem> =
        playlistTagsImpl()
    suspend fun topSpecialPlaylists(categoryId: Int = 0, sort: Int = 1, page: Int = 1, pageSize: Int = 30): List<PlaylistItem> =
        topSpecialPlaylistsImpl(categoryId, sort, page, pageSize)
    suspend fun topSpecialPlaylistsPage(
        categoryId: Int = 0,
        sort: Int = 1,
        page: Int = 1,
        pageSize: Int = 30,
        sessionToken: String = "",
        preferredChannel: String = ""
    ): com.concept.music.data.model.CurationPlaylistPage =
        topSpecialPlaylistsPageImpl(categoryId, sort, page, pageSize, sessionToken, preferredChannel)
    suspend fun themePlaylists(): List<com.concept.music.data.model.ThemePlaylistItem> =
        themePlaylistsImpl()
    suspend fun themePlaylistSongs(themeId: String): List<Song> =
        themePlaylistSongsImpl(themeId)
    suspend fun soundEffectPlaylists(page: Int = 1, pageSize: Int = 30): List<PlaylistItem> =
        soundEffectPlaylistsImpl(page, pageSize)
    suspend fun soundEffectPlaylistsPage(
        page: Int = 1,
        pageSize: Int = 30
    ): com.concept.music.data.model.CurationPlaylistPage =
        soundEffectPlaylistsPageImpl(page, pageSize)
    suspend fun songRankingSummary(song: Song): com.concept.music.data.model.SongRankingSummary? {
        val aaId = song.albumAudioId.takeIf { it > 0L }
            ?: song.mixSongId.toLongOrNull()?.takeIf { it > 0L }
            ?: return null
        return songRankingSummaryImpl(aaId)
    }
    suspend fun sceneRankCategories(): List<com.concept.music.data.model.SceneCategoryItem> =
        sceneRankCategoriesImpl()
    suspend fun sceneRankSubTagCatalog(
        sceneId: String,
        sceneTitle: String = "",
        forceRefresh: Boolean = false
    ): com.concept.music.data.model.SceneSubTagCatalog =
        sceneRankSubTagCatalogImpl(sceneId, sceneTitle, forceRefresh)
    suspend fun sceneRankSubTags(
        sceneId: String,
        sceneTitle: String = "",
        forceRefresh: Boolean = false
    ): List<com.concept.music.data.model.SceneSubTagItem> =
        sceneRankSubTagsImpl(sceneId, sceneTitle, forceRefresh)
    suspend fun sceneRankPlaylistsPage(
        sceneId: String,
        sceneTitle: String = "",
        tagId: Int = 0,
        catalogOverride: com.concept.music.data.model.SceneSubTagCatalog? = null,
        remainingGroupPages: Map<Int, Int>? = null,
        nextGroupCursor: Int = 0,
        orderBase: Int = 0
    ): com.concept.music.data.model.ScenePlaylistPage =
        sceneRankPlaylistsPageImpl(sceneId, sceneTitle, tagId, catalogOverride, remainingGroupPages, nextGroupCursor, orderBase)
    suspend fun sceneRankPlaylists(
        sceneId: String,
        sort: String = "hot",
        tagId: Int = 0,
        page: Int = 1,
        pageSize: Int = 24
    ): List<PlaylistItem> =
        sceneRankPlaylistsImpl(sceneId, sort, tagId, page, pageSize)
    suspend fun newSongExpress(
    periodKey: String = "CHINESE",
    size: Int = 200,
    page: Int = 1,
    referenceDate: java.time.LocalDate = java.time.LocalDate.now(CHINA_ZONE)
): List<Song> = newSongExpressImpl(periodKey, size, page, referenceDate)
    internal suspend fun recallPersonalFmStream(
    mode: com.concept.music.data.recommendation.RecommendationMode,
    anchorSong: Song?,
    batchIdx: Int,
    subIdx: Int
): List<Song> = recallPersonalFmStreamImpl(mode, anchorSong, batchIdx, subIdx)
    internal suspend fun recallAiSeedRecommend(seedSongs: List<Song>): List<Song> = recallAiSeedRecommendImpl(seedSongs)
    internal suspend fun recallConceptAiSongs(page: Int): List<Song> = recallConceptAiSongsImpl(page)
    internal suspend fun recallLegacySingleCard(cardId: String, seedSongs: List<Song>): List<Song> = recallLegacySingleCardImpl(cardId, seedSongs)
    internal suspend fun recallEverydayStyleSongs(tagIds: String): List<Song> = recallEverydayStyleSongsImpl(tagIds)
    internal suspend fun recallOfficialCategoryPlaylistSongs(categoryId: Int, page: Int = 1): List<Song> =
        recallOfficialCategoryPlaylistSongsImpl(categoryId, page)
    suspend fun personalFm(
    size: Int = 20,
    mode: String = "normal",
    poolId: Int = 0
): List<Song> = personalFmImpl(size, mode, poolId)
    suspend fun guessYouLike(
    batchIndex: Int = personalFmPoolCursor.getAndIncrement(),
    minSize: Int = 20,
    userSeeds: List<Song> = emptyList(),
    noveltyMode: Boolean = false
): List<Song> = guessYouLikeImpl(batchIndex, minSize, userSeeds, noveltyMode)
    suspend fun sceneRecommendSongs(sceneId: String, size: Int = 20): List<Song> = sceneRecommendSongsImpl(sceneId, size)
    suspend fun fmChannels(): List<FmChannel> = fmChannelsImpl()
    suspend fun fmSongs(
    channelId: String = "hot",
    size: Int = 20,
    forceNextBatch: Boolean = true,
    excludeSongs: List<Song> = emptyList()
): List<Song> = fmSongsImpl(channelId, size, forceNextBatch, excludeSongs)
    fun resolveStandardClientLocalDiffSec(userId: String, rawServerSeconds: Long): Long = resolveStandardClientLocalDiffSecImpl(userId, rawServerSeconds)
    suspend fun userGradeInfo(dSec: Long? = null, diffSec: Long? = null): UserGradeInfo = userGradeInfoImpl(dSec, diffSec)
    suspend fun latestListenSongs(pageSize: Int = 50): List<Song> = latestListenSongsImpl(pageSize)
    suspend fun uploadPlayHistory(song: Song): Boolean = uploadPlayHistoryImpl(song)
    suspend fun userPurchasedSongs(page: Int = 1, pageSize: Int = 50): List<PurchasedSongItem> = userPurchasedSongsImpl(page, pageSize)
    suspend fun userPurchasedAlbums(page: Int = 1, pageSize: Int = 20): List<PurchasedAlbumItem> = userPurchasedAlbumsImpl(page, pageSize)
    suspend fun followedArtists(page: Int = 1, pageSize: Int = 50): List<FollowedArtist> = followedArtistsImpl(page, pageSize)
    suspend fun followArtist(artistId: String): Boolean = followArtistImpl(artistId)
    suspend fun unfollowArtist(artistId: String, fallbackTargetUserId: String = ""): Boolean = unfollowArtistImpl(artistId, fallbackTargetUserId)
    suspend fun importPlaylistSongsDirect(name: String, songs: List<Song>): Int = importPlaylistSongsDirectImpl(name, songs)
    suspend fun importExternalPlaylist(name: String, rawLines: List<String>): Int = importExternalPlaylistImpl(name, rawLines)
    internal suspend fun resolveCommentMixSongId(song: Song): Long = resolveCommentMixSongIdImpl(song)
    suspend fun fetchSongCommentCount(song: Song, resolvedMixId: Long = 0L): Int = fetchSongCommentCountImpl(song, resolvedMixId)

    /**
     * 可区分“拉取成功（含真实 0 评论）”与“网络/后台异常 (`null`)”的评论总数查询接口，
     * 供切歌角标在息屏/弱网失败后回前台自动补拉自愈。
     */
    suspend fun fetchSongCommentCountResult(song: Song, resolvedMixId: Long = 0L): Int? =
        fetchSongCommentCountResultImpl(song, resolvedMixId)
    suspend fun songComments(song: Song, type: String = "hot", page: Int = 1, pageSize: Int = 30): List<SongComment> = songCommentsImpl(song, type, page, pageSize)
    suspend fun songCommentReplies(
    song: Song,
    commentId: String,
    page: Int = 1,
    pageSize: Int = 30,
    resolvedMixSongId: Long = 0L,
    specialChildId: String = ""
): List<SongComment> = songCommentRepliesImpl(song, commentId, page, pageSize, resolvedMixSongId, specialChildId)
    suspend fun likeSongComment(song: Song, commentId: String, like: Boolean): Boolean = likeSongCommentImpl(song, commentId, like)
    internal fun parseCommentList(root: JsonObject, preferHotList: Boolean, page: Int = 1): List<SongComment> = parseCommentListImpl(root, preferHotList, page)
    fun songDetail(song: Song): SongDetailInfo = songDetailImpl(song)
    suspend fun fetchSongDetail(song: Song): SongDetailInfo = fetchSongDetailImpl(song)
    internal fun parseSongs(root: JsonObject): List<Song> = parseSongsImpl(root)
    internal fun parseSong(o: JsonObject): Song = parseSongImpl(o)
    suspend fun postSongComment(
    song: Song,
    content: String,
    replyToCommentId: String? = null,
    replyToUserName: String? = null
): SongComment = postSongCommentImpl(song, content, replyToCommentId, replyToUserName)
    suspend fun fetchViperSoundEffects(): Map<String, com.concept.music.service.ViperOnlineEffectMeta> = fetchViperSoundEffectsImpl()
    suspend fun resolveSharedMusicText(
    rawText: String
): com.concept.music.data.share.ResolvedSharedMusicTarget? = resolveSharedMusicTextImpl(rawText)
    suspend fun enrichSongForShare(song: Song): Song = enrichSongForShareImpl(song)
    suspend fun enrichPlaylistForShare(playlist: Playlist): Playlist = enrichPlaylistForShareImpl(playlist)
}
