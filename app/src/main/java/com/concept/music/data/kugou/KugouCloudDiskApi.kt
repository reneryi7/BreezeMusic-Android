package com.concept.music.data.kugou

import com.concept.music.data.model.ArtistListenRankItem
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.BlacklistEntry
import com.concept.music.data.model.CloudDiskSummary
import com.concept.music.data.model.CloudSongItem
import com.concept.music.data.model.CommentTargetType
import com.concept.music.data.model.DailyHistoryEntry
import com.concept.music.data.model.ListenRankItem
import com.concept.music.data.model.LoginDeviceItem
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.SearchResult
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongComment
import com.concept.music.data.model.UserListeningPreference
import com.concept.music.data.model.stripKnownAudioFileExtension
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.util.SecurityGuards
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit


private val CLOUD_LOSSLESS_EXTENSIONS = setOf("flac", "ape", "wav", "dsf", "dff", "alac")

/**
 * 精准解析云盘曲目的真实码率 (kbps)、扩展名与音质等级：
 * - 酷狗 mcloudservice 的 `bitrate` 在 `1..10` 范围是内部音质品质枚举（4=无损FLAC, 3=320k HQ, 1..2=128k标准, >=5=Hi-Res），绝不是 kbps；
 * - 优先使用有效 kbps，再按 `fileSize * 8 / durationMs` 推算（有损格式规整至标准档位），彻底根治 `FLAC 4kbps` / `MP3 3kbps` / 误标标准。
 */
internal fun parseCloudDiskBitrateAndQuality(
    brRaw: Int,
    extRaw: String,
    fileSize: Long,
    durationMs: Long,
    enrichedSong: Song? = null
): Triple<String, Int, AudioQuality> {
    val qualityCode = if (brRaw in 1..10) brRaw else 0
    val explicitKbps = when {
        brRaw > 10_000 -> brRaw / 1000
        brRaw >= 32 -> brRaw
        else -> 0
    }
    val estimatedKbps = if (durationMs > 1_000L && fileSize > 0L) {
        ((fileSize * 8L) / durationMs).toInt().coerceAtLeast(0)
    } else 0

    val cleanExt = extRaw.trim().trimStart('.').lowercase(Locale.ROOT)
    val effectiveExt = when {
        cleanExt.isNotBlank() -> cleanExt
        qualityCode >= 4 || explicitKbps >= 600 || estimatedKbps >= 550 -> "flac"
        else -> "mp3"
    }
    val isLosslessExt = effectiveExt in CLOUD_LOSSLESS_EXTENSIONS

    fun snapLossyKbps(est: Int): Int = when {
        est >= 285 -> 320
        est >= 224 -> 256
        est >= 168 -> 192
        est >= 112 -> 128
        est in 64..111 -> 96
        else -> 0
    }

    val enrichedKbps = enrichedSong?.bitrateKbps?.takeIf { it >= 32 } ?: 0
    val resolvedKbps = if (isLosslessExt) {
        when {
            explicitKbps >= 450 -> explicitKbps
            estimatedKbps in 450..12_000 -> estimatedKbps
            enrichedKbps >= 450 -> enrichedKbps
            else -> 0
        }
    } else {
        when {
            explicitKbps in 32..512 -> explicitKbps
            qualityCode == 3 -> 320
            estimatedKbps in 64..512 -> snapLossyKbps(estimatedKbps)
            enrichedKbps in 32..512 -> enrichedKbps
            qualityCode in 1..2 -> 128
            else -> 0
        }
    }

    val resolvedQuality = when {
        qualityCode >= 5 -> AudioQuality.HI_RES
        isLosslessExt && (resolvedKbps >= 1450 || enrichedSong?.isHiRes == true) -> AudioQuality.HI_RES
        qualityCode == 4 || isLosslessExt || resolvedKbps >= 700 -> AudioQuality.LOSSLESS
        qualityCode == 3 || resolvedKbps >= 256 -> AudioQuality.HIGH
        qualityCode in 1..2 || resolvedKbps in 32..255 -> AudioQuality.STANDARD
        enrichedSong?.isHiRes == true -> AudioQuality.HI_RES
        enrichedSong?.isLossless == true -> AudioQuality.LOSSLESS
        (enrichedSong?.highestQuality?.ordinal ?: 0) >= AudioQuality.HIGH.ordinal -> AudioQuality.HIGH
        else -> AudioQuality.STANDARD
    }

    return Triple(effectiveExt, resolvedKbps, resolvedQuality)
}

private fun cloudSongDedupKey(item: CloudSongItem): String = when {
    item.kvId > 0L -> "kv:${item.kvId}"
    item.hash.isNotBlank() -> "h:${item.hash.lowercase(Locale.ROOT)}"
    else -> "n:${item.name.lowercase(Locale.ROOT)}_${item.fileSize}"
}

suspend fun MusicApiRepository.fetchUserCloudDisk(
    page: Int = 1,
    pageSize: Int = 100,
    enrichMetadata: Boolean = true
): CloudDiskSummary {
    if (accounts.context()?.session == null) return CloudDiskSummary()
    return auth { ctx ->
        val session = ctx.session
        val d = device()
        val clientTime = System.currentTimeMillis() / 1000
        val reqPageSize = pageSize.coerceIn(1, 100)
        val dataObj = JsonObject().apply {
            addProperty("page", page.coerceAtLeast(1))
            addProperty("pagesize", reqPageSize)
            addProperty("getkmr", 1)
        }
        val (aesKey, cipherBytes) = KugouSigner.playlistAesEncryptBytes(KugouSigner.gson.toJson(dataObj))
        val pJson = KugouSigner.gson.toJson(
            mapOf(
                "aes" to aesKey,
                "uid" to (session.userId.toLongOrNull() ?: 0L),
                "token" to session.token
            )
        )
        val p = KugouSigner.rsaPkcs1(pJson, lite = true).uppercase(Locale.ROOT)
        val query = linkedMapOf(
            "clienttime" to clientTime.toString(),
            "mid" to d.mid,
            "key" to KugouSigner.paramsKey(clientTime),
            "clientver" to KugouSigner.CLIENT_VERSION.toString(),
            "appid" to KugouSigner.APP_ID.toString(),
            "p" to p
        )
        val rawBytes = transport.requestBinaryBytes(
            path = "/v1/get_list",
            session = session,
            query = query,
            rawBodyBytes = cipherBytes,
            host = "https://mcloudservice.kugou.com",
            method = "POST",
            headers = mapOf("Content-Type" to "application/octet-stream"),
            sign = false,
            includeDefaultParams = false,
            device = d
        )
        val root = decodeEncryptedJsonResponse(rawBytes, aesKey)
            ?: throw IOException("云盘响应解析失败，请稍后重试")
        val errCode = root.number("err_code") ?: root.number("error_code") ?: root.number("errcode")
        if (errCode == 20010) throw ApiFailure(20010, root.text("error_msg") ?: "登录已过期")
        val dataNode = root.obj("data") ?: root
        val listArr = dataNode.arr("list") ?: dataNode.arr("info") ?: root.arr("list")
        val rawParsed = mutableListOf<Triple<CloudSongItem, Int, Boolean>>()
        if (listArr != null) {
            for (el in listArr) {
                if (!el.isJsonObject) continue
                val obj = el.asJsonObject
                val kmrObj = obj.obj("kmr")
                    ?: obj.arr("kmr")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
                    ?: obj.obj("audio_info")
                    ?: obj.obj("base")
                val kmrBase = kmrObj?.obj("base") ?: kmrObj
                val kmrAudio = kmrObj?.obj("audio_info") ?: kmrObj
                val kmrAlbum = kmrObj?.obj("album_info") ?: kmrObj

                val hash = (obj.text("hash")
                    ?: obj.text("file_hash")
                    ?: kmrAudio?.text("hash")
                    ?: kmrObj?.text("hash")
                    ?: "").trim()
                if (hash.isBlank()) continue

                val rawName = obj.text("name") ?: obj.text("filename") ?: obj.text("songname") ?: "未命名云盘曲目"
                val parts = rawName.split(" - ", limit = 2)
                val explicitArtist = obj.text("singer_name")
                    ?: obj.text("author_name")
                    ?: kmrBase?.text("author_name")
                    ?: kmrObj?.text("author_name")
                    ?: kmrObj?.text("singername")
                val explicitTitle = obj.text("song_name")
                    ?: obj.text("songname")
                    ?: kmrBase?.text("song_name")
                    ?: kmrObj?.text("song_name")
                    ?: kmrBase?.text("audio_name")?.substringAfter(" - ")
                    ?: kmrObj?.text("audio_name")?.substringAfter(" - ")

                val hasExplicitMeta = !explicitArtist.isNullOrBlank() && !explicitTitle.isNullOrBlank()
                val artist = explicitArtist?.takeIf { it.isNotBlank() }
                    ?: if (parts.size == 2) parts[0].trim() else "云盘曲目"
                val title = explicitTitle?.takeIf { it.isNotBlank() }
                    ?: if (parts.size == 2) stripKnownAudioExtension(parts[1]) else stripKnownAudioExtension(rawName)

                val kvId = obj.longVal("kv_id") ?: obj.longVal("fileid") ?: obj.longVal("id") ?: 0L
                val fSize = obj.longVal("size")
                    ?: obj.longVal("filesize")
                    ?: kmrAudio?.longVal("filesize")
                    ?: kmrObj?.longVal("filesize")
                    ?: 0L
                val durRaw = obj.longVal("timelen")
                    ?: obj.longVal("duration")
                    ?: kmrAudio?.longVal("timelength")
                    ?: kmrAudio?.longVal("duration")
                    ?: kmrObj?.longVal("timelength")
                    ?: 0L
                val durMs = if (durRaw in 1L..10_000L) durRaw * 1000L else durRaw
                val brRaw = obj.number("bitrate")
                    ?: kmrAudio?.number("bitrate")
                    ?: kmrObj?.number("bitrate")
                    ?: 0
                val rawExt = obj.text("ext")
                    ?: obj.text("extname")
                    ?: obj.text("file_ext")
                    ?: kmrAudio?.text("extname")
                    ?: kmrObj?.text("extname")
                    ?: rawName.substringAfterLast('.', "").takeIf { it.length in 2..5 }
                    ?: ""
                val (resolvedExt, resolvedKbps, prelimQuality) = parseCloudDiskBitrateAndQuality(
                    brRaw = brRaw,
                    extRaw = rawExt,
                    fileSize = fSize,
                    durationMs = durMs,
                    enrichedSong = null
                )

                val cover = imageUrl(
                    obj.text("sizable_cover")
                        ?: obj.text("cover")
                        ?: obj.text("union_cover")
                        ?: kmrObj?.obj("trans_param")?.text("union_cover")
                        ?: kmrAlbum?.text("sizable_cover")
                        ?: kmrBase?.text("sizable_cover")
                        ?: kmrObj?.text("sizable_cover")
                        ?: ""
                )
                val albumName = obj.text("album_name")
                    ?: kmrAlbum?.text("album_name")
                    ?: kmrObj?.text("album_name")
                    ?: ""
                val albumId = obj.text("album_id")
                    ?: kmrAlbum?.text("album_id")
                    ?: kmrObj?.text("album_id")
                    ?: ""
                val addTimeSec = obj.longVal("addtime") ?: obj.longVal("add_time") ?: 0L
                val item = CloudSongItem(
                    kvId = kvId,
                    hash = hash,
                    name = rawName,
                    title = title.ifBlank { rawName },
                    artist = artist.ifBlank { "云盘曲目" },
                    album = albumName,
                    albumId = albumId,
                    fileSize = fSize,
                    durationMs = durMs,
                    bitrate = resolvedKbps,
                    extName = resolvedExt,
                    albumAudioId = obj.longVal("album_audio_id")
                        ?: obj.longVal("mixsongid")
                        ?: kmrBase?.longVal("album_audio_id")
                        ?: kmrObj?.longVal("album_audio_id")
                        ?: 0L,
                    audioId = obj.longVal("audio_id")
                        ?: kmrBase?.longVal("audio_id")
                        ?: kmrObj?.longVal("audio_id")
                        ?: 0L,
                    coverUrl = cover,
                    addTime = formatEpochSeconds(addTimeSec),
                    addTimestampSec = addTimeSec,
                    resolvedQuality = prelimQuality
                )
                rawParsed.add(Triple(item, brRaw, hasExplicitMeta))
            }
        }

        // 批量轻量回填高清封面、所属专辑、真实音质等级与校正反转的歌名/歌手（不再同步阻塞调 resolveSongAlbumMeta）
        val items = if (enrichMetadata && rawParsed.isNotEmpty()) {
            val baseSongs = rawParsed.map { it.first.toSong() }
            val enrichedSongs = suspendRunCatching { enrichSongsPrivilegeLite(baseSongs) }.getOrDefault(baseSongs)
            rawParsed.mapIndexed { idx, (item, brRaw, hasExplicitMeta) ->
                val es = enrichedSongs.getOrNull(idx) ?: return@mapIndexed item
                val effectiveDuration = item.durationMs.takeIf { it > 0L } ?: es.durationMs
                val preliminarySize = item.fileSize.takeIf { it > 0L } ?: es.fileSizeByte
                val (finalExt, finalKbps, inferredQuality) = parseCloudDiskBitrateAndQuality(
                    brRaw = brRaw,
                    extRaw = item.extName,
                    fileSize = preliminarySize,
                    durationMs = effectiveDuration,
                    enrichedSong = es
                )
                val resolvedSize = item.fileSize.takeIf { it > 0L }
                    ?: es.fileSizeByte.takeIf { it > 0L }
                    ?: when (inferredQuality) {
                        AudioQuality.HI_RES, AudioQuality.LOSSLESS -> es.fileSizeFlac.takeIf { it > 0L } ?: es.fileSize320
                        AudioQuality.HIGH -> es.fileSize320.takeIf { it > 0L } ?: es.fileSize128
                        AudioQuality.STANDARD -> es.fileSize128
                    }
                    ?: 0L
                val cleanEsAlbum = cleanResolvedAlbumName(es.album).takeIf { it != "我的音乐云盘" }.orEmpty()
                val esHasReliableTitleArtist = es.title.isNotBlank() &&
                    es.title != "未知歌曲" &&
                    es.artist.isNotBlank() &&
                    es.artist != "未知歌手" &&
                    es.artist != "云盘曲目"
                // 若文件本身无显式元数据，且文件名疑似「歌名 - 歌手」写反（如标题其实是歌手名），使用曲库权威标题/歌手校正
                val looksSwapped = esHasReliableTitleArtist &&
                    !hasExplicitMeta &&
                    item.title.equals(es.artist, ignoreCase = true) &&
                    item.artist.equals(es.title, ignoreCase = true)
                val resolvedTitle = when {
                    looksSwapped -> es.title
                    item.title.isBlank() || item.title == "未命名云盘曲目" -> es.title.ifBlank { item.title }
                    else -> item.title
                }
                val resolvedArtist = when {
                    looksSwapped -> es.artist
                    item.artist == "云盘曲目" && esHasReliableTitleArtist -> es.artist
                    else -> item.artist
                }
                item.copy(
                    title = resolvedTitle,
                    artist = resolvedArtist,
                    coverUrl = item.coverUrl.ifBlank { es.coverUrl },
                    album = item.album.ifBlank { cleanEsAlbum },
                    albumId = item.albumId.ifBlank { es.albumId },
                    fileSize = resolvedSize,
                    durationMs = effectiveDuration,
                    bitrate = finalKbps,
                    extName = finalExt,
                    albumAudioId = item.albumAudioId.takeIf { it > 0L } ?: es.albumAudioId,
                    audioId = item.audioId.takeIf { it > 0L } ?: es.audioId,
                    resolvedQuality = inferredQuality
                )
            }
        } else {
            rawParsed.map { it.first }
        }

        val reportedTotal = listOfNotNull(
            dataNode.number("list_count"),
            dataNode.number("file_count"),
            dataNode.number("total_count"),
            dataNode.number("all_count"),
            dataNode.number("song_count"),
            dataNode.number("total"),
            dataNode.number("count"),
            root.number("list_count"),
            root.number("total_count"),
            root.number("total"),
            root.number("count")
        ).firstOrNull { it > 0 } ?: 0

        val used = dataNode.longVal("used_size")
            ?: dataNode.longVal("used_space")
            ?: dataNode.longVal("avail_use_size")
            ?: 0L
        val max = dataNode.longVal("max_size")
            ?: dataNode.longVal("total_space")
            ?: dataNode.longVal("all_size")
            ?: 0L
        // 若服务端未返回准确总数字段，只要本页非空即继续探测下一页，彻底突破 50 首假截断
        val hasMore = when {
            items.isEmpty() -> false
            reportedTotal > 0 -> page * reqPageSize < reportedTotal
            else -> items.size >= minOf(reqPageSize, 20)
        }
        CloudDiskSummary(
            songs = items,
            totalCount = maxOf(reportedTotal, items.size),
            usedBytes = used,
            maxBytes = max,
            hasMore = hasMore
        )
    }
}

/**
 * 自动流式加载个人音乐云盘的全部曲目（不做曲目总数硬上限）：
 * - 每页 100 首连续分页，按 `kvId` / `hash` 去重，直到服务端返回空或无任何新增曲目为止；
 * - 每拉取完一页立即通过 `onPageLoaded` 流式推送最新全量快照给 UI，实现首屏秒出与无感增量追加。
 */
suspend fun MusicApiRepository.fetchAllUserCloudDisk(
    pageSize: Int = 100,
    enrichMetadata: Boolean = true,
    onPageLoaded: (suspend (CloudDiskSummary) -> Unit)? = null
): CloudDiskSummary {
    if (accounts.context()?.session == null) return CloudDiskSummary()
    val reqSize = pageSize.coerceIn(20, 100)
    val merged = mutableListOf<CloudSongItem>()
    val seen = HashSet<String>()
    var usedBytes = 0L
    var maxBytes = 0L
    var reportedTotal = 0
    var page = 1
    val safetyMaxPages = 500 // 防服务端异常死循环保护（支持高达 50,000 首云盘曲目）

    while (page <= safetyMaxPages) {
        val pageSummary = try {
            fetchUserCloudDisk(page = page, pageSize = reqSize, enrichMetadata = enrichMetadata)
        } catch (e: Exception) {
            if (page == 1) throw e
            break
        }
        if (pageSummary.usedBytes > 0L) usedBytes = pageSummary.usedBytes
        if (pageSummary.maxBytes > 0L) maxBytes = pageSummary.maxBytes
        if (pageSummary.totalCount > reportedTotal) reportedTotal = pageSummary.totalCount

        if (pageSummary.songs.isEmpty()) break

        var addedThisPage = 0
        for (item in pageSummary.songs) {
            if (seen.add(cloudSongDedupKey(item))) {
                merged.add(item)
                addedThisPage++
            }
        }
        // 服务端翻页越界后重复返回旧页时立即终止
        if (addedThisPage == 0) break

        val hasNext = page < safetyMaxPages && (pageSummary.hasMore || (reportedTotal > merged.size) || addedThisPage >= 20)
        val snapshot = CloudDiskSummary(
            songs = merged.toList(),
            totalCount = maxOf(reportedTotal, merged.size),
            usedBytes = usedBytes,
            maxBytes = maxBytes,
            hasMore = hasNext
        )
        onPageLoaded?.invoke(snapshot)
        if (!hasNext) break
        page++
    }

    return CloudDiskSummary(
        songs = merged.toList(),
        totalCount = merged.size,
        usedBytes = usedBytes,
        maxBytes = maxBytes,
        hasMore = false
    )
}

/**
 * 后台低优先级静默补全云盘缺失封面与专辑信息（不阻塞列表首屏与滚动）
 */
suspend fun MusicApiRepository.fillMissingCloudDiskCovers(
    items: List<CloudSongItem>,
    maxBatchCount: Int = 40,
    onPatch: suspend (Map<String, Pair<String, String>>) -> Unit
) = coroutineScope {
    val missing = items.filter { it.coverUrl.isBlank() }.take(maxBatchCount)
    if (missing.isEmpty()) return@coroutineScope
    val gate = Semaphore(4)
    val patches = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
    missing.map { target ->
        async {
            gate.withPermit {
                val (metaAlbum, metaCover) = suspendRunCatching {
                    resolveSongAlbumMeta(target.toSong())
                }.getOrDefault("" to "")
                if (metaCover.isNotBlank() || metaAlbum.isNotBlank()) {
                    patches[cloudSongDedupKey(target)] = metaCover to metaAlbum
                }
            }
        }
    }.awaitAll()
    if (patches.isNotEmpty()) {
        onPatch(patches.toMap())
    }
}

suspend fun MusicApiRepository.resolveUserCloudPlayback(song: Song): PlaybackResult = auth { ctx ->
    val session = ctx.session
    val hashLower = song.hash.trim().lowercase(Locale.ROOT)
    if (hashLower.isBlank()) throw IOException("云盘曲目缺少有效 Hash")
    val resp = transport.call(
        path = "/bsstrackercdngz/v2/query_musicclound_url",
        session = session,
        method = "GET",
        query = mapOf(
            "hash" to hashLower,
            "ssa_flag" to "is_fromtrack",
            "version" to "20102",
            "ssl" to "1",
            "album_audio_id" to song.albumAudioId.toString(),
            "pid" to "20026",
            "audio_id" to song.audioId.toString(),
            "kv_id" to (song.cloudKvId.takeIf { it > 0L } ?: 2L).toString(),
            "key" to KugouSigner.signCloudKey(hashLower, 20026),
            "bucket" to "musicclound",
            "name" to "${song.artist} - ${song.title}",
            "with_res_tag" to "0"
        )
    )
    if (resp.code == 20010) {
        throw ApiFailure(20010, resp.errorMsg())
    }
    val root = resp.data
    val directUrl = root.text("url")
        ?: root.arr("url")?.firstOrNull()?.takeIf { it.isJsonPrimitive }?.asString
        ?: root.arr("backupUrl")?.firstOrNull()?.takeIf { it.isJsonPrimitive }?.asString
        ?: resp.body.text("url")
        ?: resp.body.arr("url")?.firstOrNull()?.takeIf { it.isJsonPrimitive }?.asString
        ?: ""
    if (directUrl.isBlank()) {
        throw IOException("无法获取该云盘歌曲播放链接，请稍后重试")
    }
    val fSize = root.longVal("fileSize") ?: root.longVal("filesize") ?: song.fileSizeByte
    val br = root.number("bitRate") ?: root.number("bitrate") ?: song.bitrateKbps
    val ext = root.text("extName") ?: root.text("extname")
    val (q, kbps) = deduceQuality(directUrl, br.toLong(), fSize, song.durationMs, ext)
    PlaybackResult(
        url = directUrl,
        actualQuality = q,
        bitrateKbps = kbps,
        fileSizeByte = fSize,
        resolvedHash = hashLower
    )
}

suspend fun MusicApiRepository.deleteUserCloudSongs(items: List<CloudSongItem>): Boolean = auth { ctx ->
    if (items.isEmpty()) return@auth false
    val session = ctx.session
    val d = device()
    val arr = JsonArray()
    items.forEach { item ->
        if (item.kvId > 0L) {
            arr.add(JsonObject().apply {
                addProperty("kv_id", item.kvId)
                addProperty("album_audio_id", item.albumAudioId)
            })
        }
    }
    if (arr.size() == 0) return@auth false
    val dataObj = JsonObject().apply { add("data", arr) }

    suspend fun attemptDelete(uidAsString: Boolean): JsonObject? {
        val clientTime = System.currentTimeMillis() / 1000
        val (aesKey, cipherBytes) = KugouSigner.playlistAesEncryptBytes(KugouSigner.gson.toJson(dataObj))
        val uidValue: Any = if (uidAsString) session.userId else (session.userId.toLongOrNull() ?: 0L)
        val pJson = KugouSigner.gson.toJson(
            mapOf(
                "aes" to aesKey,
                "uid" to uidValue,
                "token" to session.token
            )
        )
        val p = KugouSigner.rsaPkcs1(pJson, lite = true).uppercase(Locale.ROOT)
        val query = linkedMapOf(
            "clienttime" to clientTime.toString(),
            "mid" to d.mid,
            "key" to KugouSigner.paramsKey(clientTime),
            "clientver" to KugouSigner.CLIENT_VERSION.toString(),
            "appid" to KugouSigner.APP_ID.toString(),
            "p" to p
        )
        val rawBytes = transport.requestBinaryBytes(
            path = "/v1/del_files",
            session = session,
            query = query,
            rawBodyBytes = cipherBytes,
            host = "https://mcloudservice.kugou.com",
            method = "POST",
            headers = mapOf("Content-Type" to "application/octet-stream"),
            sign = false,
            includeDefaultParams = false,
            device = d
        )
        return decodeEncryptedJsonResponse(rawBytes, aesKey)
    }

    // 对齐 user_cloud_del.js（优先使用 String uid，若服务端校验数值型 uid 则回退一次）
    var resp = suspendRunCatching { attemptDelete(uidAsString = true) }.getOrNull()
    var errCode = resp?.number("err_code") ?: resp?.number("error_code") ?: resp?.number("errcode") ?: 0
    if (errCode == 20010) {
        throw ApiFailure(20010, resp?.text("error_msg") ?: "登录已过期")
    }
    if (resp == null || resp.number("status") != 1 || errCode != 0) {
        resp = suspendRunCatching { attemptDelete(uidAsString = false) }.getOrNull()
        errCode = resp?.number("err_code") ?: resp?.number("error_code") ?: resp?.number("errcode") ?: 0
        if (errCode == 20010) {
            throw ApiFailure(20010, resp?.text("error_msg") ?: "登录已过期")
        }
    }
    resp != null && resp.number("status") == 1 && errCode == 0
}

// =========================================================================
// 云端听歌排行（周榜 0 / 月榜 2 / 总榜 1 + 播放次数升降序 + 最常听歌手排行）
// =========================================================================
