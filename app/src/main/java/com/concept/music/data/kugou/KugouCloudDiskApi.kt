package com.concept.music.data.kugou

import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.CloudDeleteBatchResult
import com.concept.music.data.model.CloudDiskSummary
import com.concept.music.data.model.CloudSongItem
import com.concept.music.data.model.CloudTrackMatchInfo
import com.concept.music.data.model.CloudUploadResult
import com.concept.music.data.model.CloudUploadStage
import com.concept.music.data.model.Song
import com.concept.music.data.model.stripKnownAudioFileExtension
import com.concept.music.util.AtomicFilePersistence
import com.concept.music.util.SecurityGuards
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.coroutineContext

private val CLOUD_LOSSLESS_EXTENSIONS = setOf("flac", "ape", "wav", "dsf", "dff", "alac")
private const val CLOUD_UPLOAD_BUCKET = "musicclound"
internal const val CLOUD_UPLOAD_CHUNK_SIZE_BYTES = 1024 * 1024 // 1 MB 分片（对齐 user_cloud_upload.js）
private const val CLOUD_DELETE_MAX_BATCH_SIZE = 30
private const val CLOUD_TRUNCATION_SUSPECT_SOURCE_BYTES = 12L * 1024L * 1024L
private const val CLOUD_TRUNCATION_CEILING_BYTES = 11L * 1024L * 1024L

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
            device = d,
            idempotent = true
        )
        val root = decodeEncryptedJsonResponse(rawBytes, aesKey)
            ?: throw IOException("云盘响应解析失败，请稍后重试")
        root.throwIfInvalidSession()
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
        coroutineContext.ensureActive()
        val pageSummary = try {
            fetchUserCloudDisk(page = page, pageSize = reqSize, enrichMetadata = enrichMetadata)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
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
 * 校验云盘封面 URL 是否为合法可加载的地址（拦截旧版误把纯数字 albumId 写入 coverUrl 的脏缓存）。
 */
internal fun isValidCloudCoverUrl(raw: String?): Boolean {
    val s = raw?.trim().orEmpty()
    if (s.isBlank()) return false
    return s.startsWith("https://", ignoreCase = true) ||
        s.startsWith("http://", ignoreCase = true) ||
        s.startsWith("file://", ignoreCase = true) ||
        s.startsWith("content://", ignoreCase = true)
}

/**
 * 本地持久化云盘上传曲目内嵌封面存储（`filesDir/cloud_uploaded_covers/<hash>.jpg`）：
 * - 酷狗 `/v1/add_files` 本身不接受自定义图片上传，系统文件/本地曲库上传音频若未命中官方曲库 MD5，云端封面为空；
 * - 上传前将内嵌封面按安全尺寸压缩落盘并以文件 MD5 / 云端 hash 关联，云盘列表与播放页立即还原原文件封面，不受清缓存误删。
 */
object CloudUploadedCoverStore {
    private const val COVER_DIR_NAME = "cloud_uploaded_covers"
    private const val MAX_COVER_DIMENSION = 640
    private const val MAX_CLOUD_COVER_BYTES = 8 * 1024 * 1024

    private fun sanitizeHashKey(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).filter { it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }
            .take(64)

    fun saveCoverBytesForKeys(context: android.content.Context, keys: Collection<String>, rawBytes: ByteArray): String {
        if (rawBytes.isEmpty() || rawBytes.size > MAX_CLOUD_COVER_BYTES) return ""
        if (!SecurityGuards.isSafeImagePayload(rawBytes, maxBytes = MAX_CLOUD_COVER_BYTES)) return ""
        val cleanKeys = keys.map(::sanitizeHashKey).filter { it.isNotBlank() }.distinct()
        if (cleanKeys.isEmpty()) return ""
        return runCatching {
            val coverDir = java.io.File(context.applicationContext.filesDir, COVER_DIR_NAME).apply {
                if (!exists()) mkdirs()
            }
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) return ""
            var sampleSize = 1
            while (sampleSize > 0 && sampleSize < (1 shl 30) &&
                ((srcW / sampleSize) > MAX_COVER_DIMENSION * 2 || (srcH / sampleSize) > MAX_COVER_DIMENSION * 2)
            ) {
                sampleSize *= 2
            }
            val decodeOpts = android.graphics.BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
            }
            val decoded = android.graphics.BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                ?: return ""
            val finalBmp = try {
                val maxSide = maxOf(decoded.width, decoded.height)
                if (maxSide > MAX_COVER_DIMENSION) {
                    val scale = MAX_COVER_DIMENSION.toFloat() / maxSide.toFloat()
                    val dstW = (decoded.width * scale).toInt().coerceAtLeast(1)
                    val dstH = (decoded.height * scale).toInt().coerceAtLeast(1)
                    android.graphics.Bitmap.createScaledBitmap(decoded, dstW, dstH, true).also {
                        if (it !== decoded) decoded.recycle()
                    }
                } else {
                    decoded
                }
            } catch (_: Throwable) {
                decoded
            }
            val jpegBytes = try {
                java.io.ByteArrayOutputStream().use { baos ->
                    finalBmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, baos)
                    baos.toByteArray()
                }
            } finally {
                finalBmp.recycle()
            }
            if (jpegBytes.isEmpty() || jpegBytes.size > MAX_CLOUD_COVER_BYTES) return ""
            var primaryPath = ""
            cleanKeys.forEachIndexed { index, key ->
                val outFile = java.io.File(coverDir, "$key.jpg")
                AtomicFilePersistence.writeFileAtomically(outFile) { fos ->
                    fos.write(jpegBytes)
                }
                if (index == 0) primaryPath = outFile.absolutePath
            }
            primaryPath
        }.getOrDefault("")
    }

    fun copyCoverFileForKeys(context: android.content.Context, keys: Collection<String>, sourcePathOrUri: String): String {
        val clean = sourcePathOrUri.trim().removePrefix("file://")
        if (clean.isBlank()) return ""
        val srcFile = java.io.File(clean)
        val fileLen = srcFile.length()
        if (!srcFile.exists() || !srcFile.isFile || fileLen <= 0L || fileLen > MAX_CLOUD_COVER_BYTES.toLong()) return ""
        val cleanKeys = keys.map(::sanitizeHashKey).filter { it.isNotBlank() }.distinct()
        if (cleanKeys.isEmpty()) return ""
        return runCatching {
            val coverDir = java.io.File(context.applicationContext.filesDir, COVER_DIR_NAME).apply {
                if (!exists()) mkdirs()
            }
            val bytes = srcFile.inputStream().use { input ->
                val out = java.io.ByteArrayOutputStream(fileLen.toInt().coerceAtMost(MAX_CLOUD_COVER_BYTES))
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_CLOUD_COVER_BYTES) return ""
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
            if (bytes.isEmpty() || !SecurityGuards.isSafeImagePayload(bytes, maxBytes = MAX_CLOUD_COVER_BYTES)) {
                return ""
            }
            var primaryPath = ""
            cleanKeys.forEachIndexed { index, key ->
                val outFile = java.io.File(coverDir, "$key.jpg")
                if (outFile.canonicalPath != srcFile.canonicalPath) {
                    AtomicFilePersistence.writeFileAtomically(outFile) { fos ->
                        fos.write(bytes)
                    }
                }
                if (index == 0) primaryPath = outFile.absolutePath
            }
            primaryPath
        }.getOrDefault("")
    }

    fun resolveCoverUriForHash(context: android.content.Context?, hash: String): String {
        if (context == null) return ""
        val key = sanitizeHashKey(hash)
        if (key.isBlank()) return ""
        val file = java.io.File(java.io.File(context.applicationContext.filesDir, COVER_DIR_NAME), "$key.jpg")
        return if (file.exists() && file.length() > 0L) "file://${file.absolutePath}" else ""
    }
}

/**
 * 后台低优先级静默补全云盘缺失封面与专辑信息（不阻塞列表首屏与滚动）：
 * 1. 先通过 `/v2/get_res_privilege/lite` 与 `/kmr/v2/albums` 批量取回真实 HTTPS 封面 URL 与专辑名（严禁误用 albumId）；
 * 2. 若仍有已知 albumId 但缺封面，查专辑详情取官方高清封面；
 * 3. 若因本地转码/改标签导致 MD5 未命中官方库，再按「歌手 + 歌名」轻量检索精准匹配封面兜底。
 */
suspend fun MusicApiRepository.fillMissingCloudDiskCovers(
    items: List<CloudSongItem>,
    maxBatchCount: Int = 40,
    onPatch: suspend (Map<String, Pair<String, String>>) -> Unit
) = coroutineScope {
    val missing = items.filter { !isValidCloudCoverUrl(it.coverUrl) }.take(maxBatchCount)
    if (missing.isEmpty()) return@coroutineScope
    val patches = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()

    // 1. 先一次性批量拉取全部缺封面云盘曲目的权限/封面元数据，将 40 次单首 HTTP 压缩为 1~2 次批量请求
    val baseSongs = missing.map { it.toSong() }
    val batchEnrichedPriv = suspendRunCatching {
        enrichSongsPrivilegeLite(baseSongs)
    }.getOrDefault(baseSongs)
    val privByHash = HashMap<String, Song>(batchEnrichedPriv.size * 2)
    for (s in batchEnrichedPriv) {
        val h = s.hash.trim().lowercase(Locale.ROOT)
        if (h.isNotEmpty()) privByHash[h] = s
    }

    // 2. 对仍缺封面或专辑名的曲目再做一次性批量专辑补全
    val stillNeedAlbumSongs = ArrayList<Song>()
    val workingSongs = ArrayList<Song>(missing.size)
    for (i in missing.indices) {
        val target = missing[i]
        val privSong = privByHash[target.hash.trim().lowercase(Locale.ROOT)] ?: baseSongs[i]
        workingSongs.add(privSong)
        val hasCover = isValidCloudCoverUrl(privSong.coverUrl)
        val hasAlbum = target.album.trim().isNotBlank() ||
            cleanResolvedAlbumName(privSong.album).takeIf { it != "我的音乐云盘" }.orEmpty().isNotBlank()
        if (!hasCover || !hasAlbum) {
            stillNeedAlbumSongs.add(privSong)
        }
    }
    val albumByHash = HashMap<String, Song>(stillNeedAlbumSongs.size * 2)
    if (stillNeedAlbumSongs.isNotEmpty()) {
        val batchAlbums = suspendRunCatching {
            enrichSongsAlbumNamesBatch(stillNeedAlbumSongs)
        }.getOrDefault(emptyList())
        for (s in batchAlbums) {
            val h = s.hash.trim().lowercase(Locale.ROOT)
            if (h.isNotEmpty()) albumByHash[h] = s
        }
    }

    // 3. 仅对批量补全后仍无封面的极少数曲目并发做 albumDetail / 搜索兜底
    val fallbackQueue = ArrayList<Triple<CloudSongItem, String, String>>()
    for (i in missing.indices) {
        val target = missing[i]
        val hKey = target.hash.trim().lowercase(Locale.ROOT)
        val privSong = privByHash[hKey]
        val albumSong = albumByHash[hKey]
        var resolvedCover = ""
        var resolvedAlbum = target.album.trim()
        var resolvedAlbumId = target.albumId.trim().takeIf { it != "0" }.orEmpty()

        if (privSong != null) {
            if (isValidCloudCoverUrl(privSong.coverUrl)) resolvedCover = privSong.coverUrl
            val privAlbum = cleanResolvedAlbumName(privSong.album).takeIf { it != "我的音乐云盘" }.orEmpty()
            if (resolvedAlbum.isBlank() && privAlbum.isNotBlank()) resolvedAlbum = privAlbum
            if (resolvedAlbumId.isBlank()) resolvedAlbumId = privSong.albumId.trim().takeIf { it != "0" }.orEmpty()
        }
        if (albumSong != null) {
            if (resolvedCover.isBlank() && isValidCloudCoverUrl(albumSong.coverUrl)) resolvedCover = albumSong.coverUrl
            val bAlbum = cleanResolvedAlbumName(albumSong.album).takeIf { it != "我的音乐云盘" }.orEmpty()
            if (resolvedAlbum.isBlank() && bAlbum.isNotBlank()) resolvedAlbum = bAlbum
            if (resolvedAlbumId.isBlank()) resolvedAlbumId = albumSong.albumId.trim().takeIf { it != "0" }.orEmpty()
        }

        if (isValidCloudCoverUrl(resolvedCover)) {
            patches[cloudSongDedupKey(target)] = resolvedCover to resolvedAlbum
        } else {
            fallbackQueue.add(Triple(target, resolvedAlbum, resolvedAlbumId))
        }
    }

    if (fallbackQueue.isNotEmpty()) {
        val gate = Semaphore(4)
        fallbackQueue.map { (target, initAlbum, resolvedAlbumId) ->
            async {
                gate.withPermit {
                    var resolvedCover = ""
                    var resolvedAlbum = initAlbum
                    if (resolvedAlbumId.isNotBlank()) {
                        val detail = suspendRunCatching { albumDetail(resolvedAlbumId) }.getOrNull()
                        if (detail != null) {
                            if (isValidCloudCoverUrl(detail.coverUrl)) resolvedCover = detail.coverUrl
                            val dAlbum = cleanResolvedAlbumName(detail.name)
                            if (resolvedAlbum.isBlank() && dAlbum.isNotBlank()) resolvedAlbum = dAlbum
                        }
                    }

                    // 兜底：上传的本地音频若因重新编码/修改标签而未命中 MD5 官方库，按「歌手 + 歌名」精确检索封面
                    if (resolvedCover.isBlank()) {
                        val cleanTitle = extractBaseSongTitle(target.title).ifBlank { target.title.trim() }
                        val cleanArtist = target.artist.trim().takeIf {
                            it.isNotBlank() && it != "云盘曲目" && it != "未知歌手"
                        }.orEmpty()
                        if (cleanTitle.isNotBlank() && cleanTitle != "未命名云盘曲目" && cleanTitle != "未知歌曲") {
                            val query = "$cleanArtist $cleanTitle".trim()
                            val searchHits = suspendRunCatching {
                                searchSongs(query, page = 1, pageSize = 5).songs
                            }.getOrDefault(emptyList())
                            val normTargetTitle = cleanTitle.lowercase(Locale.ROOT)
                            val normTargetArtist = cleanArtist.lowercase(Locale.ROOT)
                            val best = searchHits.firstOrNull { cand ->
                                if (!isValidCloudCoverUrl(cand.coverUrl)) return@firstOrNull false
                                val cTitle = extractBaseSongTitle(cand.title).ifBlank { cand.title.trim() }.lowercase(Locale.ROOT)
                                val titleMatch = cTitle == normTargetTitle ||
                                    (normTargetTitle.length >= 2 && (cTitle.contains(normTargetTitle) || normTargetTitle.contains(cTitle)))
                                val artistMatch = normTargetArtist.isBlank() ||
                                    cand.artist.lowercase(Locale.ROOT).contains(normTargetArtist) ||
                                    normTargetArtist.contains(cand.artist.lowercase(Locale.ROOT))
                                titleMatch && artistMatch
                            } ?: searchHits.firstOrNull { cand ->
                                if (!isValidCloudCoverUrl(cand.coverUrl)) return@firstOrNull false
                                val cTitle = extractBaseSongTitle(cand.title).ifBlank { cand.title.trim() }.lowercase(Locale.ROOT)
                                cTitle == normTargetTitle
                            }
                            if (best != null) {
                                resolvedCover = best.coverUrl
                                if (resolvedAlbum.isBlank()) {
                                    resolvedAlbum = cleanResolvedAlbumName(best.album)
                                }
                            }
                        }
                    }

                    if (isValidCloudCoverUrl(resolvedCover) || resolvedAlbum.isNotBlank()) {
                        patches[cloudSongDedupKey(target)] = resolvedCover to resolvedAlbum
                    }
                }
            }
        }.awaitAll()
    }
    if (patches.isNotEmpty()) {
        onPatch(patches.toMap())
    }
}

/**
 * 校验并规范化云盘分片上传服务端返回的 `external_host`：
 * - 强制规范为 HTTPS（非测试回环环境下绝不降级明文 HTTP）；
 * - 严格校验主机名属于 `kugou.com` 或其子域且非私网/回环地址，防止凭据外泄或 SSRF。
 */
internal fun resolveSafeCloudUploadBaseUrl(
    rawExternalHost: String,
    allowLoopbackForTest: Boolean = false
): String {
    val trimmed = rawExternalHost.trim().trimEnd('/')
    if (trimmed.isBlank()) throw IOException("云盘分片上传节点地址为空")
    val withScheme = when {
        trimmed.startsWith("https://", ignoreCase = true) -> trimmed
        trimmed.startsWith("http://", ignoreCase = true) -> {
            if (allowLoopbackForTest) trimmed else "https://" + trimmed.substring(7)
        }
        else -> "https://$trimmed"
    }
    val parsed = withScheme.toHttpUrlOrNull()
        ?: throw IOException("云盘分片上传节点地址非法: $rawExternalHost")
    if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
        throw SecurityException("已拦截携带认证信息的异常上传节点地址")
    }
    val hostLower = parsed.host.trimEnd('.').lowercase(Locale.ROOT)
    val isLoopback = NetworkClientProvider.isLocalLoopbackOrJvmMockHost(hostLower)
    if (allowLoopbackForTest && isLoopback) {
        return "${parsed.scheme}://${parsed.host}" + if (parsed.port != okhttp3.HttpUrl.defaultPort(parsed.scheme)) ":${parsed.port}" else ""
    }
    if (!parsed.isHttps) {
        throw SecurityException("云盘分片上传节点必须使用 HTTPS: $hostLower")
    }
    if (SecurityGuards.isDisallowedNonPublicHost(hostLower) ||
        !SecurityGuards.matchesDomainOrSubdomain(hostLower, "kugou.com")
    ) {
        throw SecurityException("已拦截非酷狗授信域名的云盘上传节点: $hostLower")
    }
    val portSuffix = if (parsed.port != 443) ":${parsed.port}" else ""
    return "https://${parsed.host}$portSuffix"
}

/**
 * 将本地音频的扩展名/码率映射为酷狗云盘 `add_files` 内部品质枚举（与 `parseCloudDiskBitrateAndQuality` 互逆）：
 * - 5: Hi-Res 无损（>=1450kbps 或 DSD）
 * - 4: 标准无损（FLAC/WAV/APE/ALAC 或 >=700kbps）
 * - 3: 高品 320K（>=256kbps）
 * - 2: 标准音质
 */
internal fun resolveCloudUploadBitrateCode(
    extName: String,
    bitrateKbps: Int,
    fileSizeBytes: Long,
    durationMs: Long
): Int {
    val cleanExt = extName.trim().trimStart('.').lowercase(Locale.ROOT)
    val estKbps = if (bitrateKbps >= 32) {
        bitrateKbps
    } else if (durationMs > 1_000L && fileSizeBytes > 0L) {
        ((fileSizeBytes * 8L) / durationMs).toInt()
    } else 0
    return when {
        cleanExt in setOf("dsf", "dff", "dsd") -> 5
        cleanExt in CLOUD_LOSSLESS_EXTENSIONS && estKbps >= 1450 -> 5
        cleanExt in CLOUD_LOSSLESS_EXTENSIONS || estKbps >= 700 -> 4
        estKbps >= 256 -> 3
        else -> 2
    }
}

/**
 * 流式计算输入流 MD5（32 位小写 hex）与精确总字节数，全程仅占用 64KB 堆内存，零整文件 OOM 风险。
 */
internal suspend fun computeStreamMd5AndSize(
    openStream: () -> InputStream,
    onBytesHashed: ((Long) -> Unit)? = null
): Pair<String, Long> = withContext(Dispatchers.IO) {
    val digest = MessageDigest.getInstance("MD5")
    val buf = ByteArray(64 * 1024)
    var total = 0L
    var lastNotify = 0L
    openStream().use { input ->
        while (true) {
            coroutineContext.ensureActive()
            val n = input.read(buf)
            if (n == -1) break
            if (n > 0) {
                digest.update(buf, 0, n)
                total += n
                if (total - lastNotify >= 512 * 1024L) {
                    lastNotify = total
                    onBytesHashed?.invoke(total)
                }
            }
        }
    }
    onBytesHashed?.invoke(total)
    val hex = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    hex to total
}

private fun readExactChunk(input: InputStream, maxSize: Int): ByteArray {
    val buf = ByteArray(maxSize)
    var offset = 0
    while (offset < maxSize) {
        val n = input.read(buf, offset, maxSize - offset)
        if (n == -1) break
        if (n > 0) offset += n
    }
    return if (offset == maxSize) buf else buf.copyOf(offset)
}

private fun parseCloudMatchCandidate(el: JsonElement?): CloudTrackMatchInfo? {
    val candidate = when {
        el == null || el.isJsonNull -> null
        el.isJsonArray -> el.asJsonArray.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
        el.isJsonObject -> el.asJsonObject
        else -> null
    } ?: return null
    val audioInfo = candidate.obj("audio_info")
    val albumInfo = candidate.obj("album_info")
    val albumAudioId = candidate.longVal("album_audio_id") ?: 0L
    val audioId = audioInfo?.longVal("audio_id") ?: candidate.longVal("audio_id") ?: 0L
    val hashStd = (audioInfo?.text("hash") ?: candidate.text("hash") ?: "").trim().lowercase(Locale.ROOT)
    if (albumAudioId <= 0L && audioId <= 0L && hashStd.isBlank()) return null
    val rawCover = albumInfo?.text("sizable_cover")
        ?: candidate.text("sizable_cover")
        ?: candidate.obj("trans_param")?.text("union_cover")
        ?: ""
    return CloudTrackMatchInfo(
        albumAudioId = albumAudioId,
        audioId = audioId,
        hashStd = hashStd,
        authorName = (candidate.text("author_name") ?: candidate.text("singer_name") ?: "").trim(),
        audioName = (candidate.text("ori_audio_name")
            ?: candidate.text("audio_name")
            ?: candidate.text("songname")
            ?: "").trim(),
        albumName = (albumInfo?.text("album_name") ?: candidate.text("album_name") ?: "").trim(),
        coverUrl = imageUrl(rawCover)
    )
}

/**
 * 云盘上传前曲库匹配（纯端侧全 HTTPS 移植 MakcRe/KuGouMusicApi `user_cloud_match.js`）：
 * 通过 `gateway.kugou.com/v2/album_audio/audio` + `x-router: kmr.service.kugou.com` 根据文件 MD5 匹配官方曲库信息，
 * 获取 `hash_std`、`audio_id`、`album_audio_id` 以便上传后云盘自动关联官方封面与歌词。
 */
suspend fun MusicApiRepository.matchUserCloudTracks(
    hashes: List<String>,
    albumAudioIds: List<Long> = emptyList()
): List<CloudTrackMatchInfo> {
    val cleanHashes = hashes.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotBlank() }.distinct()
    if (cleanHashes.isEmpty()) return emptyList()
    return auth { ctx ->
        val d = device()
        val clientTime = System.currentTimeMillis() / 1000
        val dataArr = JsonArray().apply {
            cleanHashes.forEachIndexed { idx, hash ->
                add(JsonObject().apply {
                    addProperty("hash", hash)
                    val aid = albumAudioIds.getOrNull(idx) ?: albumAudioIds.firstOrNull() ?: 0L
                    if (aid > 0L) addProperty("album_audio_id", aid.toString())
                })
            }
        }
        val body = JsonObject().apply {
            addProperty("appid", KugouSigner.APP_ID)
            addProperty("clienttime", clientTime)
            addProperty("clientver", KugouSigner.CLIENT_VERSION)
            add("data", dataArr)
            addProperty("dfid", d.dfid.ifBlank { "-" })
            addProperty("key", KugouSigner.paramsKey(clientTime))
            addProperty("mid", d.mid)
            addProperty("show_privilege", 0)
            addProperty("show_author_alias", 0)
            addProperty("show_rel_album_audio_info", 0)
            addProperty("show_remarks", 0)
        }
        val resp = transport.callAdvanced(
            path = "/v2/album_audio/audio",
            host = "https://gateway.kugou.com",
            method = "POST",
            body = body,
            session = ctx.session,
            headers = mapOf(
                "x-router" to "kmr.service.kugou.com",
                "Content-Type" to "application/json"
            ),
            sign = false,
            includeDefaultParams = false,
            device = d,
            idempotent = true
        )
        if (resp.body.number("status") != 1) return@auth emptyList()
        val arr = resp.body.arr("data") ?: resp.data.arr("data") ?: return@auth emptyList()
        arr.mapNotNull { parseCloudMatchCandidate(it) }
    }
}

/**
 * 纯 Kotlin 端侧流式上传本地音频至酷狗个人音乐云盘（移植自 MakcRe/KuGouMusicApi `user_cloud_upload.js`）：
 * 1. Pass 1 64KB 流式计算 MD5 与文件精确大小（零整文件入堆 OOM）；
 * 2. 自动曲库匹配（`matchUserCloudTracks`）；
 * 3. `GET https://gateway.kugou.com/bsstrackercdngz/v1/upload/auth` 获取 BSS 授权；
 * 4. `POST https://bssulbig.kugou.com/v2/multipart/initiate/music` 初始化分片上传并判断秒传；
 * 5. 若非秒传：`POST https://<external_host>/v3/multipart/upload` 按 1MB 逐片流式上传（单片失败自动重试）+ `/v3/multipart/complete` 完成合并；
 * 6. `POST https://mcloudservice.kugou.com/v1/add_files`（AES+RSA）同步添加至用户个人音乐云盘。
 */
suspend fun MusicApiRepository.uploadUserCloudTrack(
    openStream: () -> InputStream,
    fileName: String,
    extName: String,
    title: String,
    artist: String,
    fileSizeBytes: Long = 0L,
    durationMs: Long = 0L,
    bitrateKbps: Int = 0,
    autoMatch: Boolean = true,
    preComputedMd5AndSize: Pair<String, Long>? = null,
    allowLoopbackHostForTest: Boolean = false,
    onProgress: (stage: CloudUploadStage, progress: Float, uploadedBytes: Long, uploadedParts: Int, totalParts: Int) -> Unit = { _, _, _, _, _ -> }
): CloudUploadResult = auth { ctx ->
    val session = ctx.session
    val d = device()
    val uuid = d.guid.ifBlank { "-" }
    val dfid = d.dfid.ifBlank { "-" }
    val cleanExt = extName.trim().trimStart('.').lowercase(Locale.ROOT).ifBlank {
        fileName.substringAfterLast('.', "mp3").lowercase(Locale.ROOT)
    }

    // 阶段 0：流式 MD5 与精确字节数计算（若调用方已前置计算则直接复用，零重复 IO）
    val (fileMd5, actualFileSize) = if (preComputedMd5AndSize != null && preComputedMd5AndSize.first.isNotBlank() && preComputedMd5AndSize.second > 0L) {
        onProgress(CloudUploadStage.HASHING, 0.10f, 0L, 0, 0)
        preComputedMd5AndSize.first.lowercase(Locale.ROOT) to preComputedMd5AndSize.second
    } else {
        onProgress(CloudUploadStage.HASHING, 0.03f, 0L, 0, 0)
        computeStreamMd5AndSize(openStream) { hashed ->
            val frac = if (fileSizeBytes > 0L) (hashed.toFloat() / fileSizeBytes.toFloat()).coerceIn(0f, 1f) else 0.5f
            onProgress(CloudUploadStage.HASHING, 0.03f + frac * 0.07f, 0L, 0, 0)
        }
    }
    if (actualFileSize <= 0L) throw IOException("所选音频文件为空，无法上传")

    // 阶段 1：可选自动曲库匹配
    var matchInfo: CloudTrackMatchInfo? = null
    if (autoMatch) {
        onProgress(CloudUploadStage.MATCHING, 0.12f, 0L, 0, 0)
        matchInfo = suspendRunCatching { matchUserCloudTracks(listOf(fileMd5)).firstOrNull() }.getOrNull()
    }

    val hashStd = matchInfo?.hashStd?.takeIf { it.isNotBlank() } ?: fileMd5
    val audioId = matchInfo?.audioId ?: 0L
    val albumAudioId = matchInfo?.albumAudioId ?: 0L
    val cleanArtist = artist.trim().takeIf { it.isNotBlank() && it != "未知歌手" }
        ?: matchInfo?.authorName.orEmpty()
    val cleanTitle = title.trim().takeIf { it.isNotBlank() && it != "未知歌曲" }
        ?: matchInfo?.audioName?.takeIf { it.isNotBlank() }
        ?: stripKnownAudioFileExtension(fileName).ifBlank { fileMd5 }
    val cloudDisplayName = buildString {
        if (cleanArtist.isNotBlank()) append("$cleanArtist - ")
        append(cleanTitle)
        append(".$cleanExt")
    }

    fun buildBssHeaders(authorization: String? = null, contentType: String? = null): Map<String, String> =
        linkedMapOf<String, String>().apply {
            put("User-Agent", "Android15-1070-${KugouSigner.CLIENT_VERSION}-201-0-wifi")
            put("KG-RC", "1")
            put("KG-Rec", "1")
            put("KG-THash", KugouSigner.randomHex(7))
            if (!authorization.isNullOrBlank()) put("Authorization", authorization)
            if (!contentType.isNullOrBlank()) put("Content-Type", contentType)
        }

    fun signBssQuery(raw: LinkedHashMap<String, String>): LinkedHashMap<String, String> {
        raw["signature"] = KugouSigner.signature(raw, "", web = false)
        return raw
    }

    fun parseJsonBytes(bytes: ByteArray, stageLabel: String): JsonObject {
        val text = String(bytes, Charsets.UTF_8).trim()
        val parsed = runCatching { JsonParser.parseString(text) }.getOrNull()
        if (parsed != null && parsed.isJsonObject) return parsed.asJsonObject
        throw IOException("${stageLabel}返回了无法识别的响应")
    }

    // 阶段 2：获取 BSS 上传授权
    coroutineContext.ensureActive()
    onProgress(CloudUploadStage.AUTHORIZING, 0.16f, 0L, 0, 0)
    val authQuery = signBssQuery(
        linkedMapOf(
            "bucket" to CLOUD_UPLOAD_BUCKET,
            "filename" to fileMd5,
            "method" to "POST",
            "loginType" to if (session.token.isNotBlank() && session.userId != "0") "1" else "0",
            "buVerifyCode" to KugouSigner.bssVerifyCode(CLOUD_UPLOAD_BUCKET, KugouSigner.APP_ID),
            "extranet" to "1",
            "userid" to session.userId,
            "token" to session.token,
            "version" to KugouSigner.CLIENT_VERSION.toString(),
            "dfid" to dfid,
            "mid" to d.mid,
            "uuid" to uuid,
            "appid" to KugouSigner.APP_ID.toString(),
            "clientver" to KugouSigner.CLIENT_VERSION.toString(),
            "clienttime" to (System.currentTimeMillis() / 1000).toString()
        )
    )
    val authResp = transport.callAdvanced(
        path = "/bsstrackercdngz/v1/upload/auth",
        host = "https://gateway.kugou.com",
        method = "GET",
        query = authQuery,
        session = session,
        headers = buildBssHeaders(),
        sign = false,
        includeDefaultParams = false,
        device = d
    )
    authResp.throwIfInvalidSession()
    val authorization = authResp.data.text("authorization")?.takeIf { it.isNotBlank() }
        ?: authResp.body.obj("data")?.text("authorization")?.takeIf { it.isNotBlank() }
        ?: throw IOException(authResp.errorMsg().ifBlank { "获取云盘上传授权失败" })

    // 阶段 3：初始化分片上传（全 HTTPS）并检测是否命中极速秒传
    coroutineContext.ensureActive()
    onProgress(CloudUploadStage.AUTHORIZING, 0.20f, 0L, 0, 0)
    val initQuery = signBssQuery(
        linkedMapOf(
            "bucket" to CLOUD_UPLOAD_BUCKET,
            "filename" to fileMd5,
            "ssl" to "1",
            "extendname" to cleanExt,
            "version" to KugouSigner.CLIENT_VERSION.toString(),
            "userid" to session.userId,
            "token" to session.token,
            "authorization" to authorization,
            "dfid" to dfid,
            "mid" to d.mid,
            "uuid" to uuid,
            "appid" to KugouSigner.APP_ID.toString(),
            "clientver" to KugouSigner.CLIENT_VERSION.toString(),
            "clienttime" to (System.currentTimeMillis() / 1000).toString()
        )
    )
    val initRawBytes = transport.requestBinaryBytes(
        path = "/v2/multipart/initiate/music",
        host = "https://bssulbig.kugou.com",
        method = "POST",
        query = initQuery,
        rawBodyBytes = ByteArray(0),
        session = session,
        headers = buildBssHeaders(authorization = authorization, contentType = "application/octet-stream"),
        sign = false,
        includeDefaultParams = false,
        device = d
    )
    val initJson = parseJsonBytes(initRawBytes, "初始化云盘上传")
    initJson.throwIfInvalidSession()
    val initStatus = initJson.number("status")
    val initErrCode = initJson.number("err_code") ?: initJson.number("errcode") ?: initJson.number("error_code") ?: 0
    if ((initStatus != null && initStatus != 1) || initErrCode != 0) {
        throw IOException(
            initJson.text("errmsg")
                ?: initJson.text("error_msg")
                ?: initJson.text("msg")
                ?: "初始化云盘上传失败 (code=$initErrCode)"
        )
    }
    val initData = initJson.obj("data") ?: JsonObject()
    val uploadId = initData.text("upload_id").orEmpty().trim()
    val externalHostRaw = initData.text("external_host").orEmpty().trim()
    var bssFileHash = initData.text("x-bss-filename")?.takeIf { it.isNotBlank() }
        ?: initData.text("x-bss-hash")?.takeIf { it.isNotBlank() }
        ?: fileMd5
    val isInstantUpload = uploadId.isBlank()

    // 阶段 4 & 5：仅当未命中秒传时，执行 1MB 流式分片上传与分片合并
    if (!isInstantUpload) {
        if (externalHostRaw.isBlank()) {
            throw IOException(initJson.text("errmsg") ?: initJson.text("msg") ?: "云盘初始化未返回有效上传节点")
        }
        val uploadBaseUrl = resolveSafeCloudUploadBaseUrl(
            rawExternalHost = externalHostRaw,
            allowLoopbackForTest = allowLoopbackHostForTest
        )
        val totalParts = ((actualFileSize + CLOUD_UPLOAD_CHUNK_SIZE_BYTES - 1L) / CLOUD_UPLOAD_CHUNK_SIZE_BYTES)
            .toInt()
            .coerceAtLeast(1)
        var uploadedBytes = 0L
        var uploadedParts = 0

        onProgress(CloudUploadStage.UPLOADING, 0.22f, 0L, 0, totalParts)

        openStream().use { input ->
            for (partIdx in 0 until totalParts) {
                coroutineContext.ensureActive()
                val chunk = readExactChunk(input, CLOUD_UPLOAD_CHUNK_SIZE_BYTES)
                if (chunk.isEmpty()) break
                val partNumber = partIdx + 1

                var lastPartError: Exception? = null
                var partOk = false
                for (attempt in 0 until 3) {
                    coroutineContext.ensureActive()
                    try {
                        val partQuery = signBssQuery(
                            linkedMapOf(
                                "bucket" to CLOUD_UPLOAD_BUCKET,
                                "authorization" to authorization,
                                "filename" to fileMd5,
                                "partnumber" to partNumber.toString(),
                                "upload_id" to uploadId,
                                "body_empty" to "1",
                                "version" to KugouSigner.CLIENT_VERSION.toString(),
                                "userid" to session.userId,
                                "token" to session.token,
                                "dfid" to dfid,
                                "mid" to d.mid,
                                "uuid" to uuid,
                                "appid" to KugouSigner.APP_ID.toString(),
                                "clientver" to KugouSigner.CLIENT_VERSION.toString(),
                                "clienttime" to (System.currentTimeMillis() / 1000).toString()
                            )
                        )
                        val partRespBytes = transport.requestBinaryBytes(
                            path = "/v3/multipart/upload",
                            host = uploadBaseUrl,
                            method = "POST",
                            query = partQuery,
                            rawBodyBytes = chunk,
                            session = session,
                            headers = buildBssHeaders(authorization = authorization, contentType = "application/octet-stream"),
                            sign = false,
                            includeDefaultParams = false,
                            device = d
                        )
                        val partJson = parseJsonBytes(partRespBytes, "分片 #$partNumber 上传")
                        if (partJson.number("status") == 1) {
                            partOk = true
                            break
                        }
                        lastPartError = IOException(partJson.text("errmsg") ?: partJson.text("msg") ?: "分片 #$partNumber 上传被服务端拒绝")
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException || e is SecurityException) throw e
                        lastPartError = e
                    }
                    if (attempt < 2) {
                        delay(450L * (attempt + 1))
                    }
                }
                if (!partOk) {
                    throw (lastPartError ?: IOException("分片 #$partNumber 上传失败"))
                }

                uploadedParts = partNumber
                uploadedBytes = (uploadedBytes + chunk.size).coerceAtMost(actualFileSize)
                val partFrac = (uploadedBytes.toFloat() / actualFileSize.toFloat()).coerceIn(0f, 1f)
                onProgress(CloudUploadStage.UPLOADING, 0.22f + partFrac * 0.66f, uploadedBytes, uploadedParts, totalParts)
            }
        }

        // 阶段 5：完成分片合并
        coroutineContext.ensureActive()
        onProgress(CloudUploadStage.COMMITTING, 0.90f, actualFileSize, uploadedParts, totalParts)
        val completeQuery = signBssQuery(
            linkedMapOf(
                "bucket" to CLOUD_UPLOAD_BUCKET,
                "authorization" to authorization,
                "filename" to fileMd5,
                "partnumber" to uploadedParts.coerceAtLeast(1).toString(),
                "upload_id" to uploadId,
                "md5" to fileMd5,
                "version" to KugouSigner.CLIENT_VERSION.toString(),
                "userid" to session.userId,
                "token" to session.token,
                "if_id3" to "1",
                "dfid" to dfid,
                "mid" to d.mid,
                "uuid" to uuid,
                "appid" to KugouSigner.APP_ID.toString(),
                "clientver" to KugouSigner.CLIENT_VERSION.toString(),
                "clienttime" to (System.currentTimeMillis() / 1000).toString()
            )
        )
        val completeRespBytes = transport.requestBinaryBytes(
            path = "/v3/multipart/complete",
            host = uploadBaseUrl,
            method = "POST",
            query = completeQuery,
            rawBodyBytes = ByteArray(0),
            session = session,
            headers = buildBssHeaders(authorization = authorization, contentType = "application/octet-stream"),
            sign = false,
            includeDefaultParams = false,
            device = d
        )
        val completeJson = parseJsonBytes(completeRespBytes, "完成云盘上传合并")
        if (completeJson.number("status") != 1) {
            throw IOException(completeJson.text("errmsg") ?: completeJson.text("msg") ?: "完成分片合并失败")
        }
        completeJson.obj("data")?.text("x-bss-filename")?.takeIf { it.isNotBlank() }?.let {
            bssFileHash = it
        }
    } else {
        onProgress(CloudUploadStage.COMMITTING, 0.86f, actualFileSize, 1, 1)
    }

    // 阶段 6：AES + RSA 提交文件记录至酷狗个人云盘 (/v1/add_files)
    coroutineContext.ensureActive()
    val bitrateCode = resolveCloudUploadBitrateCode(cleanExt, bitrateKbps, actualFileSize, durationMs)
    val timeLenSec = (durationMs / 1000L).coerceAtLeast(0L)
    val addPayload = JsonObject().apply {
        add(
            "data",
            JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("name", cloudDisplayName)
                    addProperty("ext", cleanExt)
                    addProperty("author_name", cleanArtist)
                    addProperty("hash", bssFileHash)
                    addProperty("hash_std", hashStd)
                    addProperty("audio_id", audioId)
                    addProperty("bitrate", bitrateCode)
                    addProperty("album_audio_id", albumAudioId)
                    addProperty("size", actualFileSize)
                    addProperty("timelen", timeLenSec)
                })
            }
        )
        addProperty("list_ver", 0)
    }

    suspend fun attemptAddFiles(uidAsString: Boolean): JsonObject? {
        val clientTime = System.currentTimeMillis() / 1000
        val (aesKey, cipherBytes) = KugouSigner.playlistAesEncryptBytes(KugouSigner.gson.toJson(addPayload))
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
            path = "/v1/add_files",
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

    var addResp = suspendRunCatching { attemptAddFiles(uidAsString = true) }
        .onFailure { if (it is ApiFailure) throw it }
        .getOrNull()
    addResp?.throwIfInvalidSession()
    var addErrCode = addResp?.number("err_code") ?: addResp?.number("error_code") ?: addResp?.number("errcode") ?: 0
    if (addResp == null || addResp.number("status") != 1 || addErrCode != 0) {
        addResp = suspendRunCatching { attemptAddFiles(uidAsString = false) }
            .onFailure { if (it is ApiFailure) throw it }
            .getOrNull()
        addResp?.throwIfInvalidSession()
        addErrCode = addResp?.number("err_code") ?: addResp?.number("error_code") ?: addResp?.number("errcode") ?: 0
    }
    if (addResp == null || addResp.number("status") != 1 || addErrCode != 0) {
        val msg = addResp?.text("error_msg") ?: addResp?.text("errmsg") ?: addResp?.text("msg")
            ?: "文件已上传但同步云盘列表失败，请稍后刷新重试"
        throw IOException(msg)
    }

    val addedData = addResp.obj("data")
    val firstItem = addedData?.arr("list")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
        ?: addedData?.arr("info")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
        ?: addResp.arr("data")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
    val resolvedKvId = firstItem?.longVal("kv_id") ?: firstItem?.longVal("fileid") ?: addedData?.longVal("kv_id") ?: 0L

    onProgress(
        if (isInstantUpload) CloudUploadStage.INSTANT_COMPLETED else CloudUploadStage.COMPLETED,
        1f,
        actualFileSize,
        if (isInstantUpload) 1 else ((actualFileSize + CLOUD_UPLOAD_CHUNK_SIZE_BYTES - 1L) / CLOUD_UPLOAD_CHUNK_SIZE_BYTES).toInt().coerceAtLeast(1),
        if (isInstantUpload) 1 else ((actualFileSize + CLOUD_UPLOAD_CHUNK_SIZE_BYTES - 1L) / CLOUD_UPLOAD_CHUNK_SIZE_BYTES).toInt().coerceAtLeast(1)
    )

    CloudUploadResult(
        hash = bssFileHash,
        localMd5 = fileMd5,
        hashStd = hashStd,
        audioId = audioId,
        albumAudioId = albumAudioId,
        kvId = resolvedKvId,
        fileSize = actualFileSize,
        instantUpload = isInstantUpload,
        matchedOfficial = matchInfo != null,
        displayName = cloudDisplayName
    )
}

/**
 * 三层云盘音源直链解析（播放与下载共用）：
 * 1. 通道 1：`query_musicclound_url`（`ssl=1`，真实 `kv_id`）；
 * 2. 通道 2：`query_musicclound_url`（`ssl=0`，`kv_id=2` 兼容上游抓包参数）；
 * 3. 通道 3：当云盘直链失败或命中酷狗 ~10MB 接口截断限制、且曲目已匹配酷狗官方曲库时，平滑回退概念版官方音源通道（`/v6/priv_url` → `/v5/url`）补位获取完整无损/高品直链。
 */
suspend fun MusicApiRepository.resolveUserCloudPlayback(
    song: Song,
    preferredQuality: AudioQuality = song.actualPlayQuality ?: song.highestQuality,
    allowCatalogFallback: Boolean = true
): PlaybackResult = auth { ctx ->
    val session = ctx.session
    val hashLower = song.hash.trim().lowercase(Locale.ROOT)
    if (hashLower.isBlank()) throw IOException("云盘曲目缺少有效 Hash")

    suspend fun queryDirectCloudUrl(sslFlag: String, kvIdValue: Long): PlaybackResult? {
        val resp = transport.call(
            path = "/bsstrackercdngz/v2/query_musicclound_url",
            session = session,
            method = "GET",
            query = mapOf(
                "hash" to hashLower,
                "ssa_flag" to "is_fromtrack",
                "version" to "20102",
                "ssl" to sslFlag,
                "album_audio_id" to song.albumAudioId.toString(),
                "pid" to "20026",
                "audio_id" to song.audioId.toString(),
                "kv_id" to kvIdValue.toString(),
                "key" to KugouSigner.signCloudKey(hashLower, 20026),
                "bucket" to CLOUD_UPLOAD_BUCKET,
                "name" to "${song.artist} - ${song.title}",
                "with_res_tag" to "0"
            )
        )
        resp.throwIfInvalidSession()
        val root = resp.data
        val directUrl = root.text("url")
            ?: root.arr("url")?.firstOrNull()?.takeIf { it.isJsonPrimitive }?.asString
            ?: root.arr("backupUrl")?.firstOrNull()?.takeIf { it.isJsonPrimitive }?.asString
            ?: resp.body.text("url")
            ?: resp.body.arr("url")?.firstOrNull()?.takeIf { it.isJsonPrimitive }?.asString
            ?: ""
        if (directUrl.isBlank()) return null
        val fSize = root.longVal("fileSize") ?: root.longVal("filesize") ?: song.fileSizeByte
        val br = root.number("bitRate") ?: root.number("bitrate") ?: song.bitrateKbps
        val ext = (root.text("extName") ?: root.text("extname"))?.takeIf { it.isNotBlank() }
            ?: song.cloudExtName.takeIf { it.isNotBlank() }
        val (q, kbps) = deduceQuality(directUrl, br.toLong(), fSize, song.durationMs, ext)
        return PlaybackResult(
            url = directUrl,
            actualQuality = q,
            bitrateKbps = kbps,
            fileSizeByte = fSize,
            resolvedHash = hashLower
        )
    }

    val primaryKvId = song.cloudKvId.takeIf { it > 0L } ?: 2L
    val directAttempt1 = suspendRunCatching { queryDirectCloudUrl(sslFlag = "1", kvIdValue = primaryKvId) }.let { res ->
        val ex = res.exceptionOrNull()
        if (ex is ApiFailure && ex.code in SESSION_EXPIRED_ERROR_CODES) throw ex
        res.getOrNull()
    }
    val directResult = directAttempt1 ?: suspendRunCatching {
        queryDirectCloudUrl(sslFlag = "0", kvIdValue = 2L)
    }.let { res ->
        val ex = res.exceptionOrNull()
        if (ex is ApiFailure && ex.code in SESSION_EXPIRED_ERROR_CODES) throw ex
        res.getOrNull()
    }

    val suspectedCloudTruncation = directResult != null &&
        song.fileSizeByte >= CLOUD_TRUNCATION_SUSPECT_SOURCE_BYTES &&
        directResult.fileSizeByte in 1L..CLOUD_TRUNCATION_CEILING_BYTES &&
        directResult.fileSizeByte < (song.fileSizeByte * 65L) / 100L

    val hasCatalogIdentity = song.albumAudioId > 0L || song.audioId > 0L
    if (allowCatalogFallback && (directResult == null || suspectedCloudTruncation) && hasCatalogIdentity) {
        val catalogFallback = suspendRunCatching {
            val proxyBase = song.copy(
                id = "catalog_cloud_${hashLower.take(12)}",
                cloudKvId = 0L
            )
            val enrichedProxy = suspendRunCatching {
                enrichSongsPrivilegeLite(listOf(proxyBase)).firstOrNull()
            }.getOrNull() ?: proxyBase
            resolvePlaybackInternal(enrichedProxy, session, preferredQuality)
        }.getOrNull()
        if (catalogFallback != null &&
            catalogFallback.url.isNotBlank() &&
            !catalogFallback.isFreePart &&
            (directResult == null || catalogFallback.fileSizeByte > directResult.fileSizeByte || catalogFallback.actualQuality.ordinal > directResult.actualQuality.ordinal)
        ) {
            return@auth catalogFallback
        }
    }

    directResult ?: throw IOException("无法获取该云盘歌曲直链，请稍后重试")
}

/**
 * 批量同步删除酷狗个人云盘曲目（自动按每批最多 30 首分片提交至 `/v1/del_files`，返回精确成功/失败集合）。
 */
suspend fun MusicApiRepository.deleteUserCloudSongsBatchDetailed(
    items: List<CloudSongItem>,
    batchSize: Int = CLOUD_DELETE_MAX_BATCH_SIZE
): CloudDeleteBatchResult = auth { ctx ->
    val validItems = items.filter { it.kvId > 0L }.distinctBy { it.kvId }
    if (validItems.isEmpty()) {
        return@auth CloudDeleteBatchResult(errorMessage = "所选云盘曲目缺少有效云端文件 ID")
    }
    val session = ctx.session
    val d = device()
    val effectiveBatchSize = batchSize.coerceIn(1, CLOUD_DELETE_MAX_BATCH_SIZE)
    val deletedIds = LinkedHashSet<Long>()
    val failedIds = LinkedHashSet<Long>()
    var lastErrorMsg: String? = null

    for (chunk in validItems.chunked(effectiveBatchSize)) {
        coroutineContext.ensureActive()
        val arr = JsonArray()
        chunk.forEach { item ->
            arr.add(JsonObject().apply {
                addProperty("kv_id", item.kvId)
                addProperty("album_audio_id", item.albumAudioId)
            })
        }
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
        var resp = suspendRunCatching { attemptDelete(uidAsString = true) }
            .onFailure { if (it is ApiFailure) throw it }
            .getOrNull()
        resp?.throwIfInvalidSession()
        var errCode = resp?.number("err_code") ?: resp?.number("error_code") ?: resp?.number("errcode") ?: 0
        if (resp == null || resp.number("status") != 1 || errCode != 0) {
            resp = suspendRunCatching { attemptDelete(uidAsString = false) }
                .onFailure { if (it is ApiFailure) throw it }
                .getOrNull()
            resp?.throwIfInvalidSession()
            errCode = resp?.number("err_code") ?: resp?.number("error_code") ?: resp?.number("errcode") ?: 0
        }
        if (resp != null && resp.number("status") == 1 && errCode == 0) {
            chunk.forEach { deletedIds.add(it.kvId) }
        } else {
            chunk.forEach { failedIds.add(it.kvId) }
            lastErrorMsg = resp?.text("error_msg") ?: resp?.text("errmsg") ?: "部分云盘曲目删除失败"
        }
    }

    CloudDeleteBatchResult(
        deletedKvIds = deletedIds,
        failedKvIds = failedIds,
        errorMessage = lastErrorMsg
    )
}

suspend fun MusicApiRepository.deleteUserCloudSongs(items: List<CloudSongItem>): Boolean {
    return deleteUserCloudSongsBatchDetailed(items).allSucceeded
}
