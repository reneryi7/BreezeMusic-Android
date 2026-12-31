package com.concept.music.data.kugou

import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.Song
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 判断本地缓存中的曲目是否已具备完整音质/版权富化元数据，可在歌单同步时直接复用而无需重复请求 `/v2/get_res_privilege/lite` 与 `/kmr/v2/albums`。
 */
internal fun isReusableEnrichedTrack(song: Song): Boolean {
    if (song.availableQualities.isEmpty()) return false
    val hasAnyHash = song.hash128.isNotBlank() || song.hash.isNotBlank()
    if (!hasAnyHash) return false
    return song.copyrightUnavailable ||
        song.fileSizeByte > 0L ||
        song.fileSize128 > 0L ||
        song.fileSize320 > 0L ||
        song.fileSizeFlac > 0L ||
        song.hash320.isNotBlank() ||
        song.hashFlac.isNotBlank() ||
        song.hashHiRes.isNotBlank() ||
        song.album.isNotBlank()
}

/**
 * 歌单同步增量元数据复用索引：
 * - 建索引 O(N)，单曲匹配 O(1)，确保大歌单（如 2,000~5,000 首）同步或下拉刷新时，
 *   已有且未变更的旧曲目 100% 复用本地 SWR 缓存中的多档音质 hash、文件大小、专辑名、发行日期与版权标记，
 *   仅对真正新增/未富化的曲目发起 `/v2/get_res_privilege/lite` 与 `/kmr/v2/albums`。
 */
internal class PlaylistTrackReuseIndex private constructor(
    private val byFileId: HashMap<Long, Song>,
    private val byHash: HashMap<String, MutableList<Song>>
) {
    val isEmpty: Boolean get() = byFileId.isEmpty() && byHash.isEmpty()

    private fun songKnownHashes(song: Song): Set<String> {
        val set = HashSet<String>(6)
        fun addIfValid(raw: String) {
            val clean = raw.trim().lowercase(java.util.Locale.ROOT)
            if (clean.length >= 16) set.add(clean)
        }
        addIfValid(song.hash)
        addIfValid(song.hash128)
        addIfValid(song.mp3Hash128)
        addIfValid(song.hash320)
        addIfValid(song.hashFlac)
        addIfValid(song.hashHiRes)
        return set
    }

    private fun isAlbumCompatible(raw: Song, cached: Song): Boolean {
        if (raw.albumAudioId > 0L && cached.albumAudioId > 0L && raw.albumAudioId != cached.albumAudioId) {
            return false
        }
        val rawAid = raw.albumId.trim()
        val cachedAid = cached.albumId.trim()
        if (rawAid.isNotEmpty() && rawAid != "0" && cachedAid.isNotEmpty() && cachedAid != "0" && rawAid != cachedAid) {
            return false
        }
        return true
    }

    fun findReusableMatch(raw: Song): Song? {
        if (isEmpty) return null
        val rawHashes = songKnownHashes(raw)
        if (raw.fileId > 0L) {
            val byFid = byFileId[raw.fileId]
            if (byFid != null && isAlbumCompatible(raw, byFid)) {
                val cachedHashes = songKnownHashes(byFid)
                val identityOk = rawHashes.isEmpty() ||
                    rawHashes.any { it in cachedHashes } ||
                    (raw.albumAudioId > 0L && raw.albumAudioId == byFid.albumAudioId) ||
                    (raw.title.isNotBlank() && raw.title.equals(byFid.title, ignoreCase = true))
                if (identityOk) return byFid
            }
        }
        for (h in rawHashes) {
            val candidates = byHash[h] ?: continue
            for (cand in candidates) {
                if (isAlbumCompatible(raw, cand)) {
                    return cand
                }
            }
        }
        return null
    }

    fun mergeIntoRaw(raw: Song, cached: Song): Song {
        val freshTitle = raw.title.takeIf { it.isNotBlank() && it != "未知歌曲" } ?: cached.title
        val freshArtist = raw.artist.takeIf { it.isNotBlank() && it != "未知歌手" } ?: cached.artist
        val freshAlbumId = raw.albumId.takeIf { it.isNotBlank() && it != "0" } ?: cached.albumId
        val freshAlbumAudioId = if (raw.albumAudioId > 0L) raw.albumAudioId else cached.albumAudioId
        val freshAudioId = if (raw.audioId > 0L) raw.audioId else cached.audioId
        return cached.copy(
            id = raw.id.ifBlank { cached.id },
            title = freshTitle,
            artist = freshArtist,
            artistId = raw.artistId.ifBlank { cached.artistId },
            album = cached.album.ifBlank { raw.album },
            albumId = freshAlbumId,
            coverUrl = cached.coverUrl.ifBlank { raw.coverUrl },
            durationMs = if (raw.durationMs > 0L) raw.durationMs else cached.durationMs,
            albumAudioId = freshAlbumAudioId,
            audioId = freshAudioId,
            mixSongId = raw.mixSongId.ifBlank { cached.mixSongId },
            fileId = if (raw.fileId > 0L) raw.fileId else cached.fileId,
            addTimeSec = if (raw.addTimeSec > 0L) raw.addTimeSec else cached.addTimeSec,
            cloudSortOrder = raw.cloudSortOrder,
            hash = cached.hash.ifBlank { raw.hash },
            hash128 = cached.hash128.ifBlank { raw.hash128.ifBlank { raw.hash } }
        )
    }

    companion object {
        val EMPTY = PlaylistTrackReuseIndex(HashMap(0), HashMap(0))

        fun fromTracks(existingTracks: List<Song>): PlaylistTrackReuseIndex {
            if (existingTracks.isEmpty()) return EMPTY
            val byFileId = HashMap<Long, Song>(existingTracks.size)
            val byHash = HashMap<String, MutableList<Song>>(existingTracks.size * 2)
            for (song in existingTracks) {
                if (!isReusableEnrichedTrack(song)) continue
                if (song.fileId > 0L) {
                    byFileId.putIfAbsent(song.fileId, song)
                }
                val keys = arrayOf(song.hash128, song.mp3Hash128, song.hash, song.hash320, song.hashFlac, song.hashHiRes)
                for (rawKey in keys) {
                    val clean = rawKey.trim().lowercase(java.util.Locale.ROOT)
                    if (clean.length >= 16) {
                        val bucket = byHash.getOrPut(clean) { ArrayList(2) }
                        if (bucket.size < 4 && bucket.none { it === song }) {
                            bucket.add(song)
                        }
                    }
                }
            }
            return if (byFileId.isEmpty() && byHash.isEmpty()) EMPTY else PlaylistTrackReuseIndex(byFileId, byHash)
        }
    }
}

internal suspend fun MusicApiRepository.enrichPlaylistPageIncremental(
    rawSongs: List<Song>,
    reuseIndex: PlaylistTrackReuseIndex?
): List<Song> {
    if (rawSongs.isEmpty()) return rawSongs
    if (reuseIndex == null || reuseIndex.isEmpty) {
        return enrichSongsPrivilegeLite(rawSongs)
    }
    val mergedSlots = arrayOfNulls<Song>(rawSongs.size)
    val pendingIndices = ArrayList<Int>(rawSongs.size)
    val pendingSongs = ArrayList<Song>(rawSongs.size)
    for (i in rawSongs.indices) {
        val raw = rawSongs[i]
        val reusable = reuseIndex.findReusableMatch(raw)
        if (reusable != null) {
            mergedSlots[i] = reuseIndex.mergeIntoRaw(raw, reusable)
        } else {
            pendingIndices.add(i)
            pendingSongs.add(raw)
        }
    }
    if (pendingSongs.isNotEmpty()) {
        val enrichedPending = suspendRunCatching { enrichSongsPrivilegeLite(pendingSongs) }.getOrDefault(pendingSongs)
        for (k in pendingIndices.indices) {
            mergedSlots[pendingIndices[k]] = enrichedPending.getOrNull(k) ?: pendingSongs[k]
        }
    }
    return List(rawSongs.size) { idx -> mergedSlots[idx] ?: rawSongs[idx] }
}

/**
 * 对齐 MakcRe/KuGouMusicApi module/privilege_lite.js:
 * 批量调用 /v2/get_res_privilege/lite (x-router: media.store.kugou.com)
 * 补全专辑或已购曲目中缺失的音质标签 (level 2=128, 4=320, 5=flac/SQ, 6=Hi-Res)
 */

internal suspend fun MusicApiRepository.enrichSongsPrivilegeLiteImpl(songs: List<Song>): List<Song> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    if (songs.isEmpty()) return@withContext songs

    val session = accounts.context()?.session
    // 严格对齐 MakcRe/KuGouMusicApi module/privilege_lite.js UPSTREAM_QUALITIES：
    // 上游一次请求完整音质列表才能拿到 128 的 ogg (level=1) 与全部 relate_goods 条目
    val upstreamQualitiesArr = JsonArray().apply {
        listOf("128", "320", "flac", "high", "viper_atmos", "viper_tape", "viper_clear", "super", "multitrack").forEach { add(it) }
    }

    val enrichedByHash = ConcurrentHashMap<String, JsonObject>()
    val hashToSongMap = HashMap<String, Song>()
    songs.forEach { s ->
        listOf(s.hash128, s.hash320, s.hashFlac, s.hashHiRes, s.hash)
            .map { it.trim().lowercase() }
            .filter { isValidHash(it) }
            .forEach { h ->
                hashToSongMap.putIfAbsent(h, s)
                privilegeLiteObjCache[h]?.let { cachedObj ->
                    enrichedByHash[h] = cachedObj
                }
            }
    }

    // 每首歌仅需提交 1 个代表性 hash（上游 relate=1 会一次性返回 128/320/flac/high 全档位 relate_goods），
    // 将载荷与批次数压缩约 75%，同时并发预拉已知 albumId 的 /kmr/v2/albums，折叠 3 阶段串行 RTT 瀑布。
    val allQueryHashes = songs.mapNotNull { s ->
        val hashes = listOf(s.hash128, s.hash320, s.hashFlac, s.hashHiRes, s.hash)
            .map { it.trim().lowercase() }
            .filter { isValidHash(it) }
        if (hashes.isEmpty() || hashes.any { enrichedByHash.containsKey(it) }) {
            null
        } else {
            hashes.first()
        }
    }.distinct()

    val preKnownMissingAlbumIds = songs
        .filter { (cleanResolvedAlbumName(it.album).isBlank() || it.publishDate.isBlank()) && it.albumId.isNotBlank() && it.albumId != "0" }
        .map { it.albumId.trim() }
        .distinct()
        .filterNot { albumNameCache.containsKey(it) && albumPublishDateCache.containsKey(it) }

    if (allQueryHashes.isNotEmpty() || preKnownMissingAlbumIds.isNotEmpty()) {
        coroutineScope {
            val privJobs = allQueryHashes.chunked(80).map { hashChunk ->
                async {
                    val resourceArr = JsonArray()
                    for (h in hashChunk) {
                        val owner = hashToSongMap[h]
                        resourceArr.add(JsonObject().apply {
                            addProperty("type", "audio")
                            addProperty("page_id", 1)
                            addProperty("id", 0)
                            addProperty("area_code", 1)
                            addProperty("album_audio_id", owner?.albumAudioId ?: 0L)
                            addProperty("album_id", owner?.albumId?.toLongOrNull() ?: 0L)
                            addProperty("hash", h)
                        })
                    }
                    if (resourceArr.size() == 0) return@async

                    val d = device()
                    val body = JsonObject().apply {
                        addProperty("appid", KugouSigner.APP_ID)
                        addProperty("clientver", KugouSigner.CLIENT_VERSION)
                        addProperty("mid", d.mid)
                        addProperty("clienttime", System.currentTimeMillis() / 1000)
                        addProperty("support_verify", 1)
                        addProperty("area_code", 1)
                        addProperty("behavior", "play")
                        addProperty("need_hash_offset", 1)
                        addProperty("relate", 1)
                        add("qualities", upstreamQualitiesArr)
                        add("resource", resourceArr)
                    }

                    suspendRunCatching {
                        val resp = transport.callAdvanced(
                            path = "/v2/get_res_privilege/lite",
                            method = "POST",
                            session = session,
                            body = body,
                            headers = mapOf("x-router" to "media.store.kugou.com"),
                            sign = true,
                            includeDefaultParams = true,
                            idempotent = true
                        )
                        val dataArr = resp.body.arr("data") ?: resp.data.arr("data") ?: resp.data.arr("resource")
                        val items = dataArr?.filter { it.isJsonObject }?.map { it.asJsonObject }.orEmpty()
                        // 两阶段写入：优先锁定每首曲目自身的直接响应 hash，再以 putIfAbsent 回填 relate_goods 关联档位，
                        // 防止同批不同专辑/版本的曲目共享同一 FLAC/Hi-Res relate_goods 时互相覆盖专辑与版权元数据
                        items.forEach { item ->
                            val h = (item.text("hash") ?: "").lowercase()
                            if (h.isNotBlank()) {
                                enrichedByHash[h] = item
                                privilegeLiteObjCache[h] = item
                            }
                        }
                        items.forEach { item ->
                            item.objects("relate_goods").forEach { rg ->
                                val rgH = (rg.text("hash") ?: "").lowercase()
                                if (rgH.isNotBlank()) {
                                    // 仅写入当前批次映射表 enrichedByHash，不再把每首歌 5~9 个 relate_goods 全量塞入全局 LRU，
                                    // 彻底消除千首歌单单次扫描即挤出自身前段条目的 LRU 缓存抖动（Cache Thrashing）与跨专辑 shared-FLAC 串味。
                                    enrichedByHash.putIfAbsent(rgH, item)
                                }
                            }
                        }
                        if (items.size == hashChunk.size) {
                            items.forEachIndexed { idx, item ->
                                hashChunk.getOrNull(idx)?.let { reqHash ->
                                    if (reqHash.isNotBlank()) {
                                        enrichedByHash.putIfAbsent(reqHash, item)
                                        if (privilegeLiteObjCache[reqHash] == null) {
                                            privilegeLiteObjCache[reqHash] = item
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val preAlbumJobs = preKnownMissingAlbumIds.chunked(45).map { chunk ->
                async {
                    suspendRunCatching {
                        val itemArr = JsonArray().apply {
                            chunk.forEach { aid ->
                                add(JsonObject().apply {
                                    val numId = aid.toLongOrNull()
                                    if (numId != null) addProperty("album_id", numId)
                                    else addProperty("album_id", aid)
                                })
                            }
                        }
                        val body = JsonObject().apply {
                            add("data", itemArr)
                            addProperty("is_buy", 0)
                            addProperty("fields", "album_id,album_name,publish_date,sizable_cover,author_name,publish_company,language")
                        }
                        val resp = transport.callAdvanced(
                            path = "/kmr/v2/albums",
                            method = "POST",
                            session = session,
                            body = body,
                            headers = mapOf(
                                "x-router" to "openapi.kugou.com",
                                "kg-tid" to "255"
                            ),
                            sign = true,
                            includeDefaultParams = true,
                            idempotent = true
                        )
                        val returnedIds = HashSet<String>(chunk.size)
                        val arr = resp.data.arr("data") ?: resp.body.arr("data")
                        arr?.filter { it.isJsonObject }?.map { it.asJsonObject }?.forEach { obj ->
                            val aid = (obj.text("album_id") ?: obj.text("albumid") ?: "").trim()
                            val aName = cleanResolvedAlbumName(obj.text("album_name") ?: obj.text("albumname") ?: obj.text("name"))
                            val pub = normalizePublishDate(
                                obj.text("publish_date") ?: obj.text("publishtime") ?: obj.text("publish_time")
                            )
                            val comp = (obj.text("publish_company") ?: obj.text("company") ?: "").trim()
                            val lang = (obj.text("language") ?: "").trim()
                            if (aid.isNotBlank() && aid != "0") {
                                returnedIds.add(aid)
                                // 对服务端返回空专辑名/发行日写入空串负缓存（不覆盖已有非空缓存），防止紧接着触发第二次重复 /kmr/v2/albums
                                if (aName.isNotBlank() || !albumNameCache.containsKey(aid)) {
                                    albumNameCache[aid] = aName
                                }
                                if (pub.isNotBlank() || !albumPublishDateCache.containsKey(aid)) {
                                    albumPublishDateCache[aid] = pub
                                }
                                if (comp.isNotBlank()) albumCompanyCache[aid] = comp
                                if (lang.isNotBlank()) albumLanguageCache[aid] = lang
                            }
                        }
                        if (arr != null) {
                            chunk.forEach { aid ->
                                if (aid !in returnedIds) {
                                    albumNameCache.getOrPut(aid) { "" }
                                    albumPublishDateCache.getOrPut(aid) { "" }
                                }
                            }
                        }
                    }
                }
            }
            privJobs.forEach { it.await() }
            preAlbumJobs.forEach { it.await() }
        }
    }

    if (enrichedByHash.isEmpty()) return@withContext enrichSongsAlbumNamesBatch(songs)

    val privMappedSongs = songs.map { s ->
        val matchedPrivObjs = listOf(s.hash128, s.hash320, s.hashFlac, s.hashHiRes, s.hash)
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .mapNotNull { enrichedByHash[it] }
            .distinct()
        val privObj = matchedPrivObjs.firstOrNull() ?: return@map s
        val relateGoods = matchedPrivObjs
            .flatMap { it.objects("relate_goods") }
            .distinctBy { (it.text("hash") ?: "").lowercase() to (it.number("level") ?: -1) }
        val transParam = privObj.obj("trans_param")

        // 对齐 privilege_lite.js oggOf(quality, resource):
        // 概念版 128 优先取 trans_param.ogg_128_hash / ogg_128_filesize (level=1)，320 支持 trans_param.ogg_320_hash / ogg_320_filesize
        val ogg128Hash = transParam?.text("ogg_128_hash")?.takeIf { isValidHash(it) }.orEmpty()
        val ogg128Size = transParam?.longVal("ogg_128_filesize") ?: 0L
        val ogg320Hash = transParam?.text("ogg_320_hash")?.takeIf { isValidHash(it) }.orEmpty()
        val ogg320Size = transParam?.longVal("ogg_320_filesize") ?: 0L

        var stdHash = ogg128Hash.ifBlank { s.hash128 }
        var mp3StdHash = s.mp3Hash128.takeIf { isValidHash(it) }.orEmpty()
        var mp3StdSize = s.fileSize128
        var hqHash = s.hash320.ifBlank { ogg320Hash }
        var sqHash = s.hashFlac
        var resHash = s.hashHiRes
        var resSize = if (s.isHiRes && s.fileSizeByte > 0L) s.fileSizeByte else 0L
        var sqSize = if (!s.isHiRes && s.isLossless && s.fileSizeByte > 0L) s.fileSizeByte else s.fileSizeFlac
        var hqSize = if (ogg320Size > 0L) ogg320Size else s.fileSize320
        var stdSize = if (ogg128Size > 0L) ogg128Size else s.fileSize128
        var resKbps = if (s.isHiRes && s.bitrateKbps > 0) s.bitrateKbps else 0
        var sqKbps = if (!s.isHiRes && s.isLossless && s.bitrateKbps > 0) s.bitrateKbps else 0
        var hqKbps = if (hqSize > 0L) 320 else 0
        var stdKbps = if (stdSize > 0L) 128 else 0
        var effectiveDurMs = s.durationMs
        val specsMap = mutableMapOf<AudioQuality, SongStreamSpec>()
        var hasLevel1OggStd = ogg128Hash.isNotBlank() && ogg128Size > 0L
        if (hasLevel1OggStd) {
            specsMap[AudioQuality.STANDARD] = SongStreamSpec(ogg128Hash, ogg128Size, 128, "ogg")
        }
        if (ogg320Hash.isNotBlank() && ogg320Size > 0L) {
            specsMap[AudioQuality.HIGH] = SongStreamSpec(ogg320Hash, ogg320Size, 320, "ogg")
        }

        // 第一遍扫描：提取准确的 sqSize (level=5, quality=flac) 和 durationMs
        for (rg in relateGoods) {
            val rgInfo = rg.obj("info")
            val isPublished = (rg.number("publish") ?: 1) != 0 && (rg.number("is_publish") ?: 1) != 0
            if (!isPublished) continue
            val durRaw = (rg.number("duration") ?: rgInfo?.number("duration") ?: rgInfo?.number("timelength") ?: 0).toLong()
            if (effectiveDurMs <= 0L && durRaw > 0L) {
                effectiveDurMs = if (durRaw in 1 until 10000) durRaw * 1000L else durRaw
            }
            val level = rg.number("level") ?: rgInfo?.number("level") ?: -1
            val qStr = (rg.text("quality") ?: rg.text("type") ?: rgInfo?.text("quality") ?: "").lowercase()
            val sz = (rg.text("size")?.toLongOrNull() ?: rg.text("filesize")?.toLongOrNull()
                ?: rg.text("file_size")?.toLongOrNull() ?: rgInfo?.text("filesize")?.toLongOrNull()
                ?: rgInfo?.text("size")?.toLongOrNull() ?: 0L)
            if ((level == 5 || qStr == "flac" || qStr == "sq" || qStr == "lossless") && sz > sqSize) {
                sqSize = sz
            }
        }

        // 第二遍扫描：严格对齐 MakcRe/KuGouMusicApi module/privilege_lite.js:
        // QUALITY_LEVEL = { 128: [1, 2], 320: [4], flac: [5], high: [6], super: [7] }
        // QUALITY_VIP_TYPE = { viper_tape: 'suvip', viper_clear: 'suvip', viper_atmos: 'suvip' } (正统酷狗超级VIP专属，概念版VIP不可播)
        for (rg in relateGoods) {
            val rgInfo = rg.obj("info")
            val rgHash = (rg.text("hash") ?: rgInfo?.text("hash"))?.takeIf { isValidHash(it) } ?: continue
            val isPublished = (rg.number("publish") ?: 1) != 0 && (rg.number("is_publish") ?: 1) != 0
            if (!isPublished) continue
            val level = rg.number("level") ?: rgInfo?.number("level") ?: -1
            val qStr = (rg.text("quality") ?: rg.text("type") ?: rgInfo?.text("quality") ?: "").lowercase()
            val extStr = (rg.text("extname") ?: rgInfo?.text("extname") ?: rg.text("name") ?: "").lowercase()
            val sz = (rg.text("size")?.toLongOrNull() ?: rg.text("filesize")?.toLongOrNull()
                ?: rg.text("file_size")?.toLongOrNull() ?: rgInfo?.text("filesize")?.toLongOrNull()
                ?: rgInfo?.text("size")?.toLongOrNull() ?: 0L)
            val brRaw = (rg.number("bitrate") ?: rg.number("bitRate")
                ?: rgInfo?.number("bitrate") ?: rgInfo?.number("bitRate") ?: 0).toLong()
            val reportedKbps = if (brRaw > 50000L) (brRaw / 1000L).toInt() else brRaw.toInt()
            val sizeDerivedKbps = if (effectiveDurMs >= 30_000L && sz > 0L) {
                ((sz * 8L) / effectiveDurMs).toInt()
            } else 0
            val bestTierKbps = when {
                reportedKbps in 64..6500 && reportedKbps !in listOf(999, 2000) -> reportedKbps
                sizeDerivedKbps in 64..6500 -> sizeDerivedKbps
                reportedKbps > 0 -> reportedKbps
                else -> 0
            }

            when {
                // 严格剔除正统版《酷狗音乐》专属 suvip 合成音效 (viper_tape / viper_clear / viper_atmos / super / multitrack / level=7)
                level == 7 || qStr == "super" || qStr.startsWith("viper") || qStr == "multitrack" ||
                    extStr.contains("蝰蛇") || extStr.contains("全景") ||
                    (level == 0 && qStr !in listOf("128", "320", "flac", "high", "sq", "hires", "hi-res", "res")) -> {
                    // Ignore formal KuGou suvip-only Viper / DSD / multitrack streams
                }
                // 对齐 privilege_lite.js: level == 6 && quality == "high" 为官方概念版 Hi-Res (涵盖 24bit/48kHz ~850-1150kbps 与 24bit/96kHz/192kHz)
                level == 6 || qStr == "hires" || qStr == "hi-res" || qStr == "res" || (qStr == "high" && (level == 6 || level == 0)) -> {
                    // 仅排除与 16-bit SQ 文件体积完全相同/近似克隆的伪造条目（真实 24-bit 音源体积显著大于 16-bit SQ，或带明确高码率标识）
                    val isDistinctFromSq = sqSize <= 0L || sz <= 0L ||
                        sz >= (sqSize * 1.08).toLong() ||
                        reportedKbps >= 1100
                    val isTrueHiRes = (sz <= 0L || sz >= 7_500_000L) &&
                        (sqSize <= 0L || sz <= 0L || sz > sqSize) &&
                        isDistinctFromSq
                    if (isTrueHiRes) {
                        resHash = rgHash
                        if (sz > resSize) resSize = sz
                        val hiResKbps = bestTierKbps.takeIf { it >= 400 } ?: sizeDerivedKbps.takeIf { it >= 400 } ?: 2304
                        if (hiResKbps > resKbps) resKbps = hiResKbps
                        specsMap[AudioQuality.HI_RES] = SongStreamSpec(
                            hash = rgHash,
                            sizeBytes = sz,
                            bitrateKbps = hiResKbps,
                            extName = extStr.takeIf { it in listOf("flac", "wav", "ape") } ?: "flac"
                        )
                    } else if (sz >= 4_000_000L) {
                        if (sqHash.isBlank()) sqHash = rgHash
                        if (sz > sqSize) sqSize = sz
                        if (bestTierKbps > sqKbps) sqKbps = bestTierKbps
                        if (AudioQuality.LOSSLESS !in specsMap) {
                            specsMap[AudioQuality.LOSSLESS] = SongStreamSpec(rgHash, sz, bestTierKbps.takeIf { it > 0 } ?: 920, "flac")
                        }
                    }
                }
                // 对齐 privilege_lite.js: level == 5 && quality == "flac" 为官方 SQ 无损
                level == 5 || qStr == "flac" || qStr == "sq" || qStr == "lossless" -> {
                    if (sz <= 0L || sz >= 3_500_000L) {
                        sqHash = rgHash
                        if (sz > sqSize) sqSize = sz
                        val flacKbps = bestTierKbps.takeIf { it in 350..1850 } ?: sizeDerivedKbps.takeIf { it in 350..1850 } ?: 920
                        if (flacKbps > sqKbps) sqKbps = flacKbps
                        specsMap[AudioQuality.LOSSLESS] = SongStreamSpec(
                            hash = rgHash,
                            sizeBytes = sz,
                            bitrateKbps = flacKbps,
                            extName = extStr.takeIf { it in listOf("flac", "ape", "wav") } ?: "flac"
                        )
                    }
                }
                // 对齐 privilege_lite.js: level == 4 && quality == "320" 为 HQ 高品 (若已有 ogg_320_hash 则保留 ogg 或记录真实 320 规格)
                level == 4 || qStr == "320" || qStr == "hq" || (qStr == "high" && level != 6 && level != 0) -> {
                    val useOgg320 = ogg320Hash.isNotBlank() && ogg320Size > 0L
                    hqHash = if (useOgg320) ogg320Hash else rgHash
                    hqSize = if (useOgg320) ogg320Size else if (sz > 0L) sz else hqSize
                    hqKbps = reportedKbps.takeIf { it in 220..400 } ?: 320
                    specsMap[AudioQuality.HIGH] = SongStreamSpec(
                        hash = hqHash,
                        sizeBytes = hqSize,
                        bitrateKbps = hqKbps,
                        extName = if (useOgg320) "ogg" else (extStr.takeIf { it in listOf("mp3", "ogg", "m4a", "aac") } ?: "mp3")
                    )
                }
                // 对齐 privilege_lite.js: 128 优先 level=1 / ogg_128_hash（概念版播放的 ogg 版本），其次 level=2（mp3 版本）
                level == 1 || level == 2 || qStr == "128" -> {
                    if (level == 2 || (qStr == "128" && level != 1 && extStr != "ogg")) {
                        if (mp3StdHash.isBlank() || level == 2) {
                            mp3StdHash = rgHash
                        }
                        if (sz > 0L) {
                            mp3StdSize = sz
                        }
                    }
                    if (level == 1 || !hasLevel1OggStd) {
                        if (level == 1) hasLevel1OggStd = true
                        val useOgg128 = ogg128Hash.isNotBlank() && ogg128Size > 0L
                        stdHash = if (useOgg128) ogg128Hash else rgHash
                        stdSize = if (useOgg128) ogg128Size else if (sz > 0L) sz else stdSize
                        stdKbps = reportedKbps.takeIf { it in 64..200 } ?: 128
                        specsMap[AudioQuality.STANDARD] = SongStreamSpec(
                            hash = stdHash,
                            sizeBytes = stdSize,
                            bitrateKbps = stdKbps,
                            extName = if (level == 1 || useOgg128) (extStr.takeIf { it.isNotBlank() } ?: "ogg") else (extStr.takeIf { it.isNotBlank() } ?: "mp3")
                        )
                    }
                }
            }
        }

        if (resHash.isNotBlank()) {
            val sameAsLower = resHash.equals(sqHash, ignoreCase = true) ||
                resHash.equals(hqHash, ignoreCase = true) ||
                resHash.equals(stdHash, ignoreCase = true)
            val notLargerThanSq = resSize > 0L && sqSize > 0L && resSize <= sqSize
            if (sameAsLower || notLargerThanSq) {
                if (sqHash.isBlank() && !resHash.equals(hqHash, ignoreCase = true) && !resHash.equals(stdHash, ignoreCase = true)) {
                    sqHash = resHash
                }
                resHash = ""
                specsMap.remove(AudioQuality.HI_RES)
            }
        }

        val hasHiRes = resHash.isNotBlank() && (resSize <= 0L || resSize >= 7_500_000L)
        val hasFlac = sqHash.isNotBlank() && (relateGoods.isEmpty() || sqSize <= 0L || sqSize >= 3_500_000L)
        val has320 = hqHash.isNotBlank() || hqSize > 0L || s.quality == "320"

        val qualities = buildList {
            add(AudioQuality.STANDARD)
            if (has320 || hasFlac || hasHiRes) add(AudioQuality.HIGH)
            if (hasFlac || hasHiRes) add(AudioQuality.LOSSLESS)
            if (hasHiRes) add(AudioQuality.HI_RES)
        }
        val primaryHash = when {
            hasHiRes -> resHash
            hasFlac && sqHash.isNotBlank() -> sqHash
            has320 && hqHash.isNotBlank() -> hqHash
            stdHash.isNotBlank() -> stdHash
            else -> s.hash
        }
        val bestSize = when {
            hasHiRes && resSize > 0L -> resSize
            hasFlac && sqSize > 0L -> sqSize
            has320 && hqSize > 0L -> hqSize
            stdSize > 0L -> stdSize
            else -> s.fileSizeByte
        }
        val bestKbps = when {
            hasHiRes && resKbps > 0 -> resKbps
            hasFlac && sqKbps > 0 -> sqKbps
            has320 -> hqKbps.takeIf { it > 0 } ?: 320
            stdKbps > 0 -> stdKbps
            effectiveDurMs >= 15_000L && bestSize > 0L -> ((bestSize * 8L) / effectiveDurMs).toInt()
            else -> s.bitrateKbps
        }

        val topPriv = privObj.number("privilege") ?: privObj.number("Privilege") ?: -1
        val topPayType = privObj.number("pay_type") ?: privObj.number("PayType") ?: -1
        val topFailProcess = privObj.number("fail_process") ?: privObj.number("FailProcess") ?: -1
        val topPublish = privObj.number("publish") ?: privObj.number("is_publish") ?: 1
        val coreRelateGoods = relateGoods.filter { rg ->
            val rgInfo = rg.obj("info")
            val lvl = rg.number("level") ?: rgInfo?.number("level") ?: -1
            val q = (rg.text("quality") ?: rg.text("type") ?: rgInfo?.text("quality") ?: "").lowercase()
            lvl in 1..6 || q in listOf("128", "320", "flac", "high", "sq", "hires", "hi-res", "res")
        }
        val hasPlayableCoreTier = coreRelateGoods.any { rg ->
            val rgInfo = rg.obj("info")
            val isPub = (rg.number("publish") ?: rgInfo?.number("publish") ?: 1) != 0 &&
                (rg.number("is_publish") ?: rgInfo?.number("is_publish") ?: 1) != 0
            val p = rg.number("privilege") ?: rgInfo?.number("privilege") ?: -1
            isPub && p in setOf(0, 8, 10)
        }
        val allCoreTiersUnavailable = coreRelateGoods.isNotEmpty() && coreRelateGoods.all { rg ->
            val rgInfo = rg.obj("info")
            val isPub = (rg.number("publish") ?: rgInfo?.number("publish") ?: 1) != 0 &&
                (rg.number("is_publish") ?: rgInfo?.number("is_publish") ?: 1) != 0
            val p = rg.number("privilege") ?: rgInfo?.number("privilege") ?: -1
            !isPub || p == 5
        }
        val resolvedCopyrightUnavailable = when {
            topPublish == 0 -> true
            allCoreTiersUnavailable -> true
            topPriv == 5 && !hasPlayableCoreTier -> true
            hasPlayableCoreTier -> false
            topPriv in setOf(0, 8, 10) -> false
            else -> s.copyrightUnavailable
        }
        val resolvedIsOriginal = s.isOriginal ||
            privObj.number("is_original") == 1 ||
            privObj.number("IsOriginal") == 1 ||
            transParam?.number("is_original") == 1
        val stdGoodsPriv = relateGoods.firstOrNull { (it.number("level") ?: 0) in 1..2 }?.number("privilege") ?: -1
        val anyTierVip = coreRelateGoods.any { rg ->
            val rgInfo = rg.obj("info")
            val p = rg.number("privilege") ?: rgInfo?.number("privilege") ?: -1
            val pt = rg.number("pay_type") ?: rgInfo?.number("pay_type") ?: -1
            val fp = rg.number("fail_process") ?: rgInfo?.number("fail_process") ?: -1
            p == 10 || pt == 3 || fp == 4
        }
        val isVipPriv = when {
            resolvedCopyrightUnavailable -> false
            s.isVip -> true
            topPriv == 10 || topPayType == 3 || topFailProcess == 4 || stdGoodsPriv == 10 || anyTierVip -> true
            transParam?.number("pay_block_tpl") == 1 -> true
            topPriv in listOf(0, 8) && topPayType == 0 && !anyTierVip -> false
            else -> s.isVip
        }
        // 对齐 privilege_lite.js: const freeListen = isLite && quality === '128' && neesuvip
        val isLiteFreeListen = !resolvedCopyrightUnavailable && (!isVipPriv || stdGoodsPriv == 0 || transParam?.number("free_for_vip") == 1)
        val privCover = imageUrl(
            privObj.text("sizable_cover") ?: privObj.text("album_img") ?: privObj.text("union_cover")
                ?: transParam?.text("union_cover")
                ?: privObj.obj("album_info")?.text("sizable_cover")
        )
        val privAlbumId = (privObj.text("album_id") ?: privObj.text("albumid") ?: privObj.text("AlbumID")
            ?: privObj.obj("album_info")?.text("album_id") ?: privObj.obj("album_info")?.text("id")
            ?: relateGoods.firstNotNullOfOrNull { rg ->
                (rg.text("album_id") ?: rg.text("albumid") ?: rg.obj("info")?.text("album_id"))?.takeIf { it.isNotBlank() && it != "0" }
            } ?: "")
            .takeIf { it != "0" }.orEmpty()
        val resolvedAid = s.albumId.ifBlank { privAlbumId }.trim()
        val privAlbumName = cleanResolvedAlbumName(
            privObj.text("album_name") ?: privObj.text("albumname") ?: privObj.text("AlbumName")
                ?: privObj.obj("album_info")?.text("album_name") ?: privObj.obj("album_info")?.text("albumname")
                ?: privObj.obj("album_info")?.text("name")
                ?: privObj.text("remark") ?: privObj.text("Remark")
                ?: relateGoods.firstNotNullOfOrNull { rg ->
                    cleanResolvedAlbumName(
                        rg.text("album_name") ?: rg.text("albumname") ?: rg.text("remark")
                            ?: rg.obj("info")?.text("album_name") ?: rg.obj("info")?.text("albumname")
                            ?: rg.obj("info")?.text("remark")
                    ).takeIf { it.isNotBlank() }
                }
                ?: if (resolvedAid.isNotBlank()) albumNameCache[resolvedAid] else null
        )
        if (resolvedAid.isNotBlank() && privAlbumName.isNotBlank()) {
            albumNameCache[resolvedAid] = privAlbumName
        }
        val privPubDate = normalizePublishDate(
            privObj.text("publish_date") ?: privObj.text("publish_time") ?: privObj.text("publishtime")
                ?: privObj.obj("album_info")?.text("publish_date")
                ?: transParam?.text("publish_date")
        )

        val mergedAlbumName = cleanResolvedAlbumName(s.album).ifBlank { privAlbumName }
        cacheSongTechMeta(
            keys = listOf(s.id, primaryHash, stdHash, hqHash, sqHash, resHash),
            meta = SongTechMeta(
                specs = specsMap,
                albumName = mergedAlbumName,
                publishDate = privPubDate.ifBlank { s.publishDate },
                durationMs = effectiveDurMs
            )
        )

        val resolvedAlbumAudioId = s.albumAudioId.takeIf { it > 0L && it != s.audioId }
            ?: privObj.longVal("album_audio_id")?.takeIf { it > 0L }
            ?: privObj.longVal("mixsongid")?.takeIf { it > 0L }
            ?: s.albumAudioId

        val resolvedMultitrackHash = transParam?.text("hash_multitrack")?.takeIf { isValidHash(it) }
            ?: privObj.text("hash_multitrack")?.takeIf { isValidHash(it) }
            ?: s.hashMultitrack

        s.copy(
            hash = primaryHash,
            hash128 = stdHash,
            mp3Hash128 = mp3StdHash.ifBlank { s.mp3Hash128.ifBlank { stdHash } },
            hash320 = hqHash,
            hashFlac = sqHash,
            hashHiRes = if (hasHiRes) resHash else "",
            hashMultitrack = resolvedMultitrackHash,
            fileSize128 = if (mp3StdSize > 0L) mp3StdSize else if (stdSize > 0L) stdSize else s.fileSize128,
            fileSize320 = if (hqSize > 0L) hqSize else s.fileSize320,
            fileSizeFlac = if (sqSize > 0L) sqSize else s.fileSizeFlac,
            album = mergedAlbumName,
            albumId = resolvedAid,
            albumAudioId = resolvedAlbumAudioId,
            mixSongId = if (resolvedAlbumAudioId > 0L) resolvedAlbumAudioId.toString() else s.mixSongId,
            coverUrl = s.coverUrl.ifBlank { privCover },
            durationMs = effectiveDurMs,
            isHiRes = hasHiRes,
            isLossless = hasFlac || hasHiRes,
            isVip = isVipPriv,
            isFreePrivilege = isLiteFreeListen,
            quality = if (hasHiRes) "high" else if (hasFlac) "flac" else if (has320) "320" else "128",
            availableQualities = qualities,
            bitrateKbps = bestKbps,
            fileSizeByte = bestSize,
            publishDate = s.publishDate.ifBlank { privPubDate },
            copyrightUnavailable = resolvedCopyrightUnavailable,
            isOriginal = resolvedIsOriginal
        )
    }
    return@withContext enrichSongsAlbumNamesBatch(privMappedSongs)
}

/**
 * 对齐 MakcRe/KuGouMusicApi module/album.js (/kmr/v2/albums) 与 module/krm_audio.js (/kmr/v2/audio):
 * 针对拥有有效 albumId 或 albumAudioId 但列表接口未返回 album_name 的歌曲（如日推、随心听、部分歌单），
 * 批量补全真实专辑名称与 albumId，彻底解决点击更多菜单时显示“查看专辑：未知专辑”但点击又能进专辑页的问题。
 */

internal suspend fun MusicApiRepository.enrichSongsAlbumNamesBatchImpl(songs: List<Song>): List<Song> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    if (songs.isEmpty()) return@withContext songs

    // 并发执行：有 albumId 缺专辑名的走 /kmr/v2/albums，无 albumId 但有 entityId 的同步走 /kmr/v2/audio
    val missingAlbumIds = songs
        .filter { cleanResolvedAlbumName(it.album).isBlank() && it.albumId.isNotBlank() && it.albumId != "0" }
        .map { it.albumId.trim() }
        .distinct()
        .filterNot { albumNameCache.containsKey(it) }

    val noAlbumIdAudioEntities = songs
        .filter {
            cleanResolvedAlbumName(it.album).isBlank() &&
                (it.albumId.isBlank() || it.albumId == "0") &&
                (it.albumAudioId > 0L || it.audioId > 0L)
        }
        .map { if (it.albumAudioId > 0L) it.albumAudioId else it.audioId }
        .distinct()
        .filterNot { albumNameCache.containsKey("aaid_$it") }

    suspend fun fetchKmrAudioBatch(entityIds: List<Long>) {
        if (entityIds.isEmpty()) return
        val session = accounts.context()?.session
        coroutineScope {
            entityIds.chunked(40).map { chunk ->
                async {
                    suspendRunCatching {
                        val dataArr = JsonArray().apply {
                            chunk.forEach { entityId ->
                                add(JsonObject().apply { addProperty("entity_id", entityId) })
                            }
                        }
                        val body = JsonObject().apply {
                            add("data", dataArr)
                            addProperty("fields", "base,album_info")
                        }
                        val resp = transport.callAdvanced(
                            path = "/kmr/v2/audio",
                            method = "POST",
                            session = session,
                            body = body,
                            headers = mapOf(
                                "x-router" to "openapi.kugou.com",
                                "kg-tid" to "36"
                            ),
                            sign = true,
                            includeDefaultParams = true,
                            idempotent = true
                        )
                        val arr = resp.data.arr("data") ?: resp.body.arr("data")
                        arr?.filter { it.isJsonObject }?.map { it.asJsonObject }?.forEach { item ->
                            val baseObj = item.obj("base") ?: item
                            val albObj = item.obj("album_info")
                            val aaid = baseObj.longVal("album_audio_id")
                                ?: item.longVal("album_audio_id")
                                ?: item.longVal("entity_id")
                                ?: baseObj.longVal("audio_id") ?: 0L
                            val aid = (albObj?.text("album_id") ?: baseObj.text("album_id") ?: item.text("album_id") ?: "")
                                .trim().takeIf { it != "0" }.orEmpty()
                            val aName = cleanResolvedAlbumName(
                                albObj?.text("album_name") ?: albObj?.text("albumname") ?: albObj?.text("name")
                                    ?: baseObj.text("album_name") ?: baseObj.text("albumname")
                                    ?: item.text("album_name") ?: item.text("remark")
                            )
                            val pub = normalizePublishDate(
                                baseObj.text("publish_date") ?: baseObj.text("publish_time")
                                    ?: albObj?.text("publish_date") ?: item.text("publish_date")
                            )
                            if (aaid > 0L) {
                                if (aName.isNotBlank()) albumNameCache["aaid_$aaid"] = aName
                                if (aid.isNotBlank()) albumNameCache["aaid_id_$aaid"] = aid
                                if (pub.isNotBlank()) albumPublishDateCache["aaid_$aaid"] = pub
                            }
                            if (aid.isNotBlank() && aName.isNotBlank()) {
                                albumNameCache[aid] = aName
                            }
                        }
                    }
                }
            }.forEach { it.await() }
        }
    }

    if (missingAlbumIds.isNotEmpty() || noAlbumIdAudioEntities.isNotEmpty()) {
        val session = accounts.context()?.session
        coroutineScope {
            val albumJobs = missingAlbumIds.chunked(45).map { chunk ->
                async {
                    suspendRunCatching {
                        val itemArr = JsonArray().apply {
                            chunk.forEach { aid ->
                                add(JsonObject().apply {
                                    val numId = aid.toLongOrNull()
                                    if (numId != null) addProperty("album_id", numId)
                                    else addProperty("album_id", aid)
                                })
                            }
                        }
                        val body = JsonObject().apply {
                            add("data", itemArr)
                            addProperty("is_buy", 0)
                            addProperty("fields", "album_id,album_name,publish_date,sizable_cover,author_name,publish_company,language")
                        }
                        val resp = transport.callAdvanced(
                            path = "/kmr/v2/albums",
                            method = "POST",
                            session = session,
                            body = body,
                            headers = mapOf(
                                "x-router" to "openapi.kugou.com",
                                "kg-tid" to "255"
                            ),
                            sign = true,
                            includeDefaultParams = true,
                            idempotent = true
                        )
                        val returnedIds = HashSet<String>(chunk.size)
                        val arr = resp.data.arr("data") ?: resp.body.arr("data")
                        arr?.filter { it.isJsonObject }?.map { it.asJsonObject }?.forEach { obj ->
                            val aid = (obj.text("album_id") ?: obj.text("albumid") ?: "").trim()
                            val aName = cleanResolvedAlbumName(obj.text("album_name") ?: obj.text("albumname") ?: obj.text("name"))
                            val pub = normalizePublishDate(
                                obj.text("publish_date") ?: obj.text("publishtime") ?: obj.text("publish_time")
                            )
                            val comp = (obj.text("publish_company") ?: obj.text("company") ?: "").trim()
                            val lang = (obj.text("language") ?: "").trim()
                            if (aid.isNotBlank() && aid != "0") {
                                returnedIds.add(aid)
                                // 对服务端返回空专辑名/发行日写入空串负缓存（不覆盖已有非空缓存），防止紧接着触发第二次重复 /kmr/v2/albums
                                if (aName.isNotBlank() || !albumNameCache.containsKey(aid)) {
                                    albumNameCache[aid] = aName
                                }
                                if (pub.isNotBlank() || !albumPublishDateCache.containsKey(aid)) {
                                    albumPublishDateCache[aid] = pub
                                }
                                if (comp.isNotBlank()) albumCompanyCache[aid] = comp
                                if (lang.isNotBlank()) albumLanguageCache[aid] = lang
                            }
                        }
                        if (arr != null) {
                            chunk.forEach { aid ->
                                if (aid !in returnedIds) {
                                    albumNameCache.getOrPut(aid) { "" }
                                    albumPublishDateCache.getOrPut(aid) { "" }
                                }
                            }
                        }
                    }
                }
            }
            val audioJob = if (noAlbumIdAudioEntities.isNotEmpty()) {
                async { fetchKmrAudioBatch(noAlbumIdAudioEntities) }
            } else null
            albumJobs.forEach { it.await() }
            audioJob?.await()
        }
    }

    val afterAlbumIdPass = songs.map { s ->
        val aid = s.albumId.trim()
        val curAlb = cleanResolvedAlbumName(s.album)
        val resolvedAlb = curAlb.ifBlank { if (aid.isNotBlank()) albumNameCache[aid].orEmpty() else "" }
        val resolvedPub = s.publishDate.ifBlank { if (aid.isNotBlank()) albumPublishDateCache[aid].orEmpty() else "" }
        if (resolvedAlb != s.album || resolvedPub != s.publishDate) {
            if (resolvedAlb.isNotBlank()) {
                cacheSongTechMeta(
                    keys = listOf(s.id, s.hash, s.hash128, s.hash320, s.hashFlac, s.hashHiRes),
                    meta = SongTechMeta(albumName = resolvedAlb, publishDate = resolvedPub)
                )
            }
            s.copy(album = resolvedAlb, publishDate = resolvedPub)
        } else s
    }

    // 兜底：仅对有 albumId 但 /kmr/v2/albums 未返回名称的极少数歌曲再补查 /kmr/v2/audio
    val alreadyQueriedEntities = noAlbumIdAudioEntities.toHashSet()
    val missingAudioEntityIds = afterAlbumIdPass
        .filter { cleanResolvedAlbumName(it.album).isBlank() && (it.albumAudioId > 0L || it.audioId > 0L) }
        .map { if (it.albumAudioId > 0L) it.albumAudioId else it.audioId }
        .distinct()
        .filterNot { it in alreadyQueriedEntities || albumNameCache.containsKey("aaid_$it") }

    if (missingAudioEntityIds.isNotEmpty()) {
        fetchKmrAudioBatch(missingAudioEntityIds)
    }

    return@withContext afterAlbumIdPass.map { s ->
        val entityId = if (s.albumAudioId > 0L) s.albumAudioId else s.audioId
        val resolvedAid = s.albumId.ifBlank {
            if (entityId > 0L) albumNameCache["aaid_id_$entityId"].orEmpty() else ""
        }.trim()
        val curAlb = cleanResolvedAlbumName(s.album)
        val resolvedAlb = curAlb.ifBlank {
            (if (resolvedAid.isNotBlank()) albumNameCache[resolvedAid]?.takeIf { it.isNotBlank() } else null)
                ?: (if (entityId > 0L) albumNameCache["aaid_$entityId"]?.takeIf { it.isNotBlank() } else null)
                ?: ""
        }
        val resolvedPub = s.publishDate.ifBlank {
            (if (resolvedAid.isNotBlank()) albumPublishDateCache[resolvedAid]?.takeIf { it.isNotBlank() } else null)
                ?: (if (entityId > 0L) albumPublishDateCache["aaid_$entityId"]?.takeIf { it.isNotBlank() } else null)
                ?: ""
        }
        if (resolvedAlb != s.album || resolvedAid != s.albumId || resolvedPub != s.publishDate) {
            if (resolvedAlb.isNotBlank()) {
                cacheSongTechMeta(
                    keys = listOf(s.id, s.hash, s.hash128, s.hash320, s.hashFlac, s.hashHiRes),
                    meta = SongTechMeta(albumName = resolvedAlb, publishDate = resolvedPub)
                )
            }
            s.copy(album = resolvedAlb, albumId = resolvedAid, publishDate = resolvedPub)
        } else s
    }
}

/**
 * 针对单曲实时解析真实专辑名与 albumId（用于点击列表更多菜单 SongActionBottomSheet 或播放页更多弹窗时兜底补全）：
 * 优先命中内存缓存 -> /kmr/v2/albums -> /kmr/v2/audio -> /api/v3/album/info
 * 若歌曲确实无关联专辑，则返回空字符串 "" 与空 albumId ""。
 */

internal suspend fun MusicApiRepository.resolveSongAlbumMetaImpl(song: Song): Pair<String, String> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val cachedName = peekCachedAlbumName(song)
    val initialAid = song.albumId.trim().takeIf { it != "0" }.orEmpty()
    if (cachedName.isNotBlank() && initialAid.isNotBlank()) {
        return@withContext cachedName to initialAid
    }

    val batchEnriched = suspendRunCatching { enrichSongsAlbumNamesBatch(listOf(song)).firstOrNull() }.getOrNull() ?: song
    var resolvedName = cleanResolvedAlbumName(batchEnriched.album)
    var resolvedAid = batchEnriched.albumId.trim().takeIf { it != "0" }.orEmpty()

    if (resolvedName.isBlank() && resolvedAid.isNotBlank()) {
        val detail = suspendRunCatching { albumDetail(resolvedAid) }.getOrNull()
        val detailName = cleanResolvedAlbumName(detail?.name)
        if (detailName.isNotBlank()) {
            resolvedName = detailName
            albumNameCache[resolvedAid] = detailName
        }
    }

    if (resolvedName.isBlank() && (song.hash.isNotBlank() || song.albumAudioId > 0L || song.audioId > 0L)) {
        val privEnriched = suspendRunCatching { enrichSongsPrivilegeLite(listOf(batchEnriched)).firstOrNull() }.getOrNull()
        if (privEnriched != null) {
            if (resolvedName.isBlank()) resolvedName = cleanResolvedAlbumName(privEnriched.album)
            if (resolvedAid.isBlank()) resolvedAid = privEnriched.albumId.trim().takeIf { it != "0" }.orEmpty()
        }
    }

    if (resolvedName.isBlank() && resolvedAid.isNotBlank()) {
        val detail = suspendRunCatching { albumDetail(resolvedAid) }.getOrNull()
        val detailName = cleanResolvedAlbumName(detail?.name)
        if (detailName.isNotBlank()) {
            resolvedName = detailName
            albumNameCache[resolvedAid] = detailName
        }
    }

    if (resolvedName.isNotBlank()) {
        if (resolvedAid.isNotBlank()) albumNameCache[resolvedAid] = resolvedName
        val entityId = if (song.albumAudioId > 0L) song.albumAudioId else song.audioId
        if (entityId > 0L) albumNameCache["aaid_$entityId"] = resolvedName
        cacheSongTechMeta(
            keys = listOf(song.id, song.hash, song.hash128, song.hash320, song.hashFlac, song.hashHiRes),
            meta = SongTechMeta(albumName = resolvedName)
        )
    }
    resolvedName to resolvedAid
}
