package com.concept.music.data.kugou

import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.Song
import com.concept.music.data.model.stripKnownAudioFileExtension
import com.google.gson.JsonArray
import com.google.gson.JsonObject

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal fun MusicApiRepository.parseSongsImpl(root: JsonObject): List<Song> {
    val arrayKeys = listOf(
        "songs", "songlist", "song_list", "info", "data", "files", "lists", "list",
        "audio_list", "audios", "recommend_list", "song_info_list", "album_audio_list",
        "card_list", "module_list", "items", "rows", "result", "newsong_list", "publish_list"
    )
    val collectedObjects = mutableListOf<JsonObject>()

    fun isLikelySongObject(obj: JsonObject): Boolean {
        return obj.has("hash") || obj.has("FileHash") || obj.has("hash_128") || obj.has("hash_320") ||
            obj.has("audio_info") || obj.has("song_info") || obj.has("base") ||
            obj.has("songname") || obj.has("song_name") || obj.has("SongName") ||
            obj.has("audio_name") || obj.has("filename") || obj.has("FileName") ||
            obj.has("OriSongName") || (obj.has("name") && (obj.has("audio_id") || obj.has("album_audio_id") || obj.has("mixsongid") || obj.has("add_mixsongid") || obj.has("fileid") || obj.has("singername") || obj.has("author_name") || obj.has("relate_goods")))
    }

    fun extractFromElement(el: com.google.gson.JsonElement?, depth: Int) {
        if (el == null || depth > 4) return
        if (el.isJsonArray) {
            for (item in el.asJsonArray) {
                if (item.isJsonObject) {
                    val obj = item.asJsonObject
                    if (isLikelySongObject(obj)) {
                        collectedObjects.add(obj)
                    } else {
                        extractFromElement(obj, depth + 1)
                    }
                }
            }
        } else if (el.isJsonObject) {
            val obj = el.asJsonObject
            var foundArray = false
            for (k in arrayKeys) {
                val arr = obj.arr(k)
                if (arr != null && arr.size() > 0) {
                    foundArray = true
                    extractFromElement(arr, depth + 1)
                }
            }
            if (!foundArray) {
                for ((k, v) in obj.entrySet()) {
                    if (k != "relate_goods" && k != "authors" && k != "Singers" && k != "singerinfo" && k != "trans_param") {
                        if (v.isJsonObject || v.isJsonArray) {
                            extractFromElement(v, depth + 1)
                        }
                    }
                }
            }
        }
    }

    extractFromElement(root, 0)
    return collectedObjects
        .map { parseSong(it) }
        .filter { (it.hash.isNotBlank() || it.id.isNotBlank()) && it.title != "未知歌曲" }
}

internal fun MusicApiRepository.parseSongImpl(o: JsonObject): Song {
    val replaceObj = o.obj("replace") ?: o.obj("replace_info")
        ?: o.arr("replace")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
    val replaceAudioInfo = replaceObj?.obj("audio_info") ?: replaceObj
    val base = o.obj("base") ?: o.obj("song")?.obj("base") ?: replaceObj?.obj("base")
    val audioInfo = o.obj("audio_info") ?: o.obj("audio") ?: o.obj("song_info") ?: o.obj("song") ?: o.obj("track") ?: replaceAudioInfo
    val albumInfo = o.obj("album_info") ?: o.obj("albuminfo") ?: audioInfo?.obj("album_info") ?: replaceObj?.obj("album_info")
    val transParam = o.obj("trans_param") ?: audioInfo?.obj("trans_param") ?: base?.obj("trans_param")
    val deprecated = o.obj("deprecated") ?: audioInfo?.obj("deprecated")

    val oriSongName = o.text("OriSongName") ?: o.text("ori_song_name")
    val suffix = o.text("Suffix") ?: o.text("suffix")
    val combinedOriTitle = if (!oriSongName.isNullOrBlank()) {
        if (!suffix.isNullOrBlank() && !oriSongName.contains(suffix)) "$oriSongName $suffix" else oriSongName
    } else null

    var title = combinedOriTitle
        ?: o.text("songname") ?: o.text("song_name") ?: o.text("SongName")
        ?: base?.text("audio_name") ?: o.text("audio_name")
        ?: audioInfo?.text("audio_name") ?: audioInfo?.text("songname")
        ?: o.text("name") ?: ""

    val authorsList = listOfNotNull(
        o.objects("authors").takeIf { it.isNotEmpty() },
        base?.objects("authors")?.takeIf { it.isNotEmpty() },
        o.objects("Singers").takeIf { it.isNotEmpty() },
        o.objects("singerinfo").takeIf { it.isNotEmpty() }
    ).firstOrNull().orEmpty()

    val joinedAuthors = authorsList.mapNotNull {
        it.text("author_name") ?: it.text("name") ?: it.text("singername")
    }.filter { it.isNotBlank() }.joinToString("、")

    var artist = o.text("singername") ?: o.text("singer_name") ?: o.text("author_name") ?: o.text("SingerName")
        ?: base?.text("author_name") ?: audioInfo?.text("author_name") ?: audioInfo?.text("singername")
        ?: joinedAuthors.takeIf { it.isNotBlank() }
        ?: ""

    val firstSingerIdFromArray = o.arr("SingerId")?.firstOrNull()
        ?.takeIf { it.isJsonPrimitive }?.asString?.trim()
        ?: o.arr("singerid")?.firstOrNull()
            ?.takeIf { it.isJsonPrimitive }?.asString?.trim()

    val artistId = (o.text("AuthorId") ?: o.text("author_id") ?: o.text("SingerId") ?: o.text("singerid")
        ?: firstSingerIdFromArray
        ?: base?.text("author_id")
        ?: authorsList.firstOrNull()?.let { it.text("author_id") ?: it.text("id") ?: it.text("singerid") }
        ?: "").trim().takeIf { it != "0" }.orEmpty()

    val rawFilename = stripKnownAudioFileExtension(
        o.text("filename") ?: o.text("FileName")
            ?: base?.text("filename") ?: audioInfo?.text("filename") ?: ""
    )
    if (title.isBlank() && rawFilename.contains("-")) {
        val parts = rawFilename.split("-", limit = 2)
        if (artist.isBlank() || artist == "未知歌手" || artist == "群星") artist = parts[0].trim()
        title = parts[1].trim()
    }
    if (title.isBlank()) title = rawFilename.ifBlank { "未知歌曲" }

    if (title.contains(" - ")) {
        val parts = title.split(" - ", limit = 2)
        val prefix = parts[0].trim()
        val cleanTitle = parts[1].trim()
        if (artist.isBlank() || artist == "群星" || artist == "未知歌手" || artist.equals(prefix, ignoreCase = true) || prefix.contains(artist)) {
            if (artist.isBlank() || artist == "群星" || artist == "未知歌手") {
                artist = prefix
            }
            title = cleanTitle
        }
    }

    title = stripKnownAudioFileExtension(title.replace("<em>", "").replace("</em>", "").trim())
    artist = artist.replace("<em>", "").replace("</em>", "").trim()
    if (artist.isBlank()) artist = "群星"

    val albumId = (o.text("album_id") ?: o.text("AlbumID") ?: o.text("albumid")
        ?: base?.text("album_id") ?: base?.text("albumid")
        ?: audioInfo?.text("album_id") ?: audioInfo?.text("albumid")
        ?: albumInfo?.text("album_id") ?: albumInfo?.text("albumid") ?: albumInfo?.text("id")
        ?: replaceAudioInfo?.text("album_id")
        ?: deprecated?.text("album_id") ?: "")
        .trim().takeIf { it != "0" }.orEmpty()

    val rawAlbumCandidate = o.text("album_name") ?: o.text("AlbumName") ?: o.text("albumname")
        ?: albumInfo?.text("album_name") ?: albumInfo?.text("albumname") ?: albumInfo?.text("name") ?: albumInfo?.text("AlbumName")
        ?: base?.text("album_name") ?: base?.text("albumname")
        ?: audioInfo?.text("album_name") ?: audioInfo?.text("albumname") ?: audioInfo?.text("remark")
        ?: replaceAudioInfo?.text("album_name") ?: replaceAudioInfo?.text("albumname")
        ?: deprecated?.text("album_name") ?: deprecated?.text("albumname")
        ?: transParam?.text("album_name")
        ?: o.text("remark") ?: o.text("Remark")
        ?: (if (albumId.isNotBlank()) albumNameCache[albumId] else null)
        ?: ""
    val album = cleanResolvedAlbumName(rawAlbumCandidate)
    if (albumId.isNotBlank() && album.isNotBlank()) {
        albumNameCache[albumId] = album
    }

    val coverRaw = o.text("Image") ?: o.text("image") ?: o.text("cover") ?: o.text("Cover")
        ?: o.text("album_sizable_cover") ?: o.text("sizable_cover") ?: o.text("album_img") ?: o.text("union_cover")
        ?: o.text("pic") ?: o.text("Pic") ?: o.text("img") ?: o.text("Img")
        ?: transParam?.text("union_cover") ?: transParam?.text("sizable_cover")
        ?: albumInfo?.text("sizable_cover") ?: albumInfo?.text("cover") ?: albumInfo?.text("img") ?: albumInfo?.text("album_img")
        ?: base?.text("sizable_cover") ?: base?.text("cover") ?: base?.text("img")
        ?: audioInfo?.text("sizable_cover") ?: audioInfo?.text("cover") ?: audioInfo?.text("img")
    val cover = imageUrl(coverRaw)

    val durationRaw = o.text("duration") ?: o.text("timelen") ?: o.text("time_length") ?: o.text("timelength") ?: o.text("Duration")
        ?: audioInfo?.text("duration") ?: audioInfo?.text("timelength") ?: audioInfo?.text("timelen")
        ?: base?.text("duration")
    val durationMs = durationRaw?.toLongOrNull()?.let { if (it in 1 until 10000) it * 1000 else it } ?: 0L

    val privSubObj = o.obj("privilege") ?: audioInfo?.obj("privilege") ?: base?.obj("privilege")
    val hasRelateVip = (o.objects("relate_goods") + audioInfo?.objects("relate_goods").orEmpty() +
        base?.objects("relate_goods").orEmpty() + replaceObj?.objects("relate_goods").orEmpty()).any { rg ->
        val rgInfo = rg.obj("info")
        val lvl = rg.number("level") ?: rgInfo?.number("level") ?: -1
        val p = rg.number("privilege") ?: rgInfo?.number("privilege") ?: -1
        val pt = rg.number("pay_type") ?: rgInfo?.number("pay_type") ?: -1
        val fp = rg.number("fail_process") ?: rgInfo?.number("fail_process") ?: -1
        lvl in 1..6 && (p == 10 || pt == 3 || fp == 4)
    }
    val isVip = o.number("is_vip") == 1 ||
        o.number("Privilege") == 10 || o.number("privilege") == 10 ||
        o.number("pay_type") == 3 || o.number("PayType") == 3 ||
        o.number("fail_process") == 4 || o.number("FailProcess") == 4 ||
        audioInfo?.number("is_vip") == 1 ||
        audioInfo?.number("privilege") == 10 ||
        audioInfo?.number("privilege_128") == 10 ||
        audioInfo?.number("privilege_320") == 10 ||
        audioInfo?.number("privilege_flac") == 10 ||
        audioInfo?.number("privilege_high") == 10 ||
        audioInfo?.number("pay_type") == 3 ||
        audioInfo?.number("fail_process") == 4 ||
        replaceAudioInfo?.number("privilege") == 10 ||
        replaceAudioInfo?.number("privilege_128") == 10 ||
        replaceAudioInfo?.number("privilege_320") == 10 ||
        replaceAudioInfo?.number("privilege_flac") == 10 ||
        replaceAudioInfo?.number("privilege_high") == 10 ||
        replaceAudioInfo?.number("pay_type") == 3 ||
        replaceAudioInfo?.number("fail_process") == 4 ||
        base?.number("is_vip") == 1 ||
        base?.number("privilege") == 10 ||
        base?.number("pay_type") == 3 ||
        privSubObj?.number("privilege") == 10 ||
        privSubObj?.number("pay_type") == 3 ||
        transParam?.number("pay_block_tpl") == 1 ||
        hasRelateVip

    val audioId = (o.text("audio_id") ?: o.text("Audioid") ?: o.text("songid")
        ?: base?.text("audio_id") ?: audioInfo?.text("audio_id") ?: o.text("mixsongid") ?: o.text("MixSongID"))?.toLongOrNull() ?: 0L
    val albumAudioId = (o.text("album_audio_id") ?: o.text("AlbumAudioId") ?: o.text("AlbumAudioID")
        ?: o.text("mixsongid") ?: o.text("MixSongID") ?: o.text("MixSongId") ?: o.text("add_mixsongid") ?: o.text("scid")
        ?: base?.text("album_audio_id") ?: audioInfo?.text("album_audio_id")
        ?: o.text("id") ?: o.text("ID"))?.toLongOrNull() ?: audioId

    // 严格对齐 MakcRe/KuGouMusicApi module/privilege_lite.js 的 relate_goods 等级规范：
    // level: 1/2 = 128k, 4 = 320k(HQ), 5 = flac(SQ 无损), 6 = Hi-Res, 0/7 = 正式版酷狗 suvip 蝰蛇/多轨合成音效（非概念版音质）
    var relateResHash = ""
    var relateSqHash = ""
    var relateHqHash = ""
    var relateStdHash = ""
    var relateMp3StdHash = ""
    var relateAccHash = ""
    var relateResSize = 0L
    var relateSqSize = 0L
    var relateHqSize = 0L
    var relateStdSize = 0L
    var relateMp3StdSize = 0L
    var effectiveDurMs = durationMs
    val allRelateGoods = o.objects("relate_goods") + audioInfo?.objects("relate_goods").orEmpty() +
        base?.objects("relate_goods").orEmpty() + replaceObj?.objects("relate_goods").orEmpty()

    for (rg in allRelateGoods) {
        val rgInfo = rg.obj("info")
        val durRaw = (rg.number("duration") ?: rgInfo?.number("duration") ?: rgInfo?.number("timelength") ?: 0).toLong()
        if (effectiveDurMs <= 0L && durRaw > 0L) {
            effectiveDurMs = if (durRaw in 1 until 10000) durRaw * 1000L else durRaw
        }
        val levelNum = rg.number("level") ?: rgInfo?.number("level") ?: -1
        val qStr = (rg.text("quality") ?: rg.text("type") ?: rgInfo?.text("quality") ?: "").lowercase()
        val sz = (rg.text("size")?.toLongOrNull() ?: rg.text("filesize")?.toLongOrNull()
            ?: rg.text("file_size")?.toLongOrNull() ?: rgInfo?.text("filesize")?.toLongOrNull()
            ?: rgInfo?.text("size")?.toLongOrNull() ?: 0L)
        if ((levelNum == 5 || qStr.contains("flac") || qStr.contains("sq") || qStr.contains("lossless")) && sz > relateSqSize) {
            relateSqSize = sz
        }
    }

    for (rg in allRelateGoods) {
        val h = rg.text("hash")?.takeIf { isValidHash(it) } ?: continue
        val rgInfo = rg.obj("info")
        val levelNum = rg.number("level") ?: rgInfo?.number("level") ?: -1
        val qStr = (rg.text("quality") ?: rg.text("type") ?: rgInfo?.text("quality") ?: "").lowercase()
        val nameStr = (rg.text("name") ?: rg.text("extname") ?: rgInfo?.text("extname") ?: "").lowercase()
        val sz = (rg.text("size")?.toLongOrNull() ?: rg.text("filesize")?.toLongOrNull()
            ?: rg.text("file_size")?.toLongOrNull() ?: rgInfo?.text("filesize")?.toLongOrNull()
            ?: rgInfo?.text("size")?.toLongOrNull() ?: 0L)
        val brRaw = (rg.number("bitrate") ?: rg.number("bitRate")
            ?: rgInfo?.number("bitrate") ?: rgInfo?.number("bitRate") ?: 0).toLong()
        val reportedKbps = if (brRaw > 50000L) (brRaw / 1000L).toInt() else brRaw.toInt()

        when {
            qStr.contains("accompany") || qStr.contains("伴奏") || nameStr.contains("伴奏") -> {
                if (relateAccHash.isBlank()) relateAccHash = h
            }
            // 跳过正统酷狗 suvip 专属蝰蛇母带/全景声/超清/多轨合成流
            levelNum == 7 || qStr.startsWith("viper") || qStr == "super" || qStr == "multitrack" ||
                nameStr.contains("蝰蛇") || nameStr.contains("全景") ||
                (levelNum == 0 && qStr !in listOf("128", "320", "flac", "high", "sq", "hires", "hi-res", "res")) -> {
                // Do not mark synthetic Viper / DSD streams as Concept Hi-Res
            }
            // 对齐 MakcRe/KuGouMusicApi privilege_lite.js: level == 6 && quality == "high" 为酷狗概念版官方 Hi-Res
            levelNum == 6 || qStr == "hires" || qStr == "hi-res" || qStr == "res" || (qStr == "high" && (levelNum == 6 || levelNum == 0)) -> {
                val isDistinctFromSq = relateSqSize <= 0L || sz <= 0L ||
                    sz >= (relateSqSize * 1.08).toLong() ||
                    reportedKbps >= 1100
                val isVerifiedHiRes = (sz <= 0L || sz >= 7_500_000L) &&
                    (relateSqSize <= 0L || sz <= 0L || sz > relateSqSize) &&
                    isDistinctFromSq
                if (isVerifiedHiRes) {
                    if (relateResHash.isBlank()) relateResHash = h
                    if (relateResSize <= 0L && sz > 0L) relateResSize = sz
                } else if (sz >= 4_000_000L) {
                    if (relateSqHash.isBlank()) relateSqHash = h
                    if (relateSqSize <= 0L && sz > 0L) relateSqSize = sz
                } else if (sz in 2_500_000L until 4_000_000L && relateHqHash.isBlank()) {
                    relateHqHash = h
                    relateHqSize = sz
                }
            }
            // 真 SQ 无损 (FLAC): level == 5 或明确标记为 flac / sq / lossless
            levelNum == 5 || qStr.contains("flac") || qStr.contains("sq") || qStr.contains("lossless") || qStr.contains("ape") -> {
                if (relateSqHash.isBlank()) relateSqHash = h
                if (relateSqSize <= 0L && sz > 0L) relateSqSize = sz
            }
            // HQ 320K: level == 4 或标记为 320 / hq / high(非level 6)
            levelNum == 4 || qStr.contains("320") || qStr.contains("hq") || (qStr == "high" && levelNum != 6 && levelNum != 0) -> {
                if (relateHqHash.isBlank()) relateHqHash = h
                if (relateHqSize <= 0L && sz > 0L) relateHqSize = sz
            }
            // 标准 128K: level == 1 / 2 或标记为 128
            levelNum == 1 || levelNum == 2 || qStr.contains("128") -> {
                if (levelNum == 2 || (qStr.contains("128") && levelNum != 1 && !nameStr.contains("ogg"))) {
                    if (relateMp3StdHash.isBlank() || levelNum == 2) relateMp3StdHash = h
                    if (relateMp3StdSize <= 0L && sz > 0L) relateMp3StdSize = sz
                }
                if (relateStdHash.isBlank()) relateStdHash = h
                if (relateStdSize <= 0L && sz > 0L) relateStdSize = sz
            }
        }
    }

    // 提取全格式品质特征码与文件大小（严禁将 hash_super / SuperFileHash 蝰蛇合成流当成原生 Hi-Res！）
    val topExplicitResSize = o.longVal("ResFileSize") ?: o.longVal("HiResFileSize") ?: o.longVal("hiresfilesize")
        ?: o.longVal("filesize_res") ?: audioInfo?.longVal("filesize_res") ?: replaceAudioInfo?.longVal("filesize_res") ?: 0L

    val sqSize = o.longVal("SQFileSize") ?: o.longVal("sqfilesize") ?: o.longVal("filesize_flac")
        ?: o.longVal("filesize_sq")
        ?: audioInfo?.longVal("filesize_flac") ?: audioInfo?.longVal("sqfilesize")
        ?: replaceAudioInfo?.longVal("filesize_flac")
        ?: relateSqSize.takeIf { it > 0L } ?: 0L

    val hqSize = o.longVal("HQFileSize") ?: o.longVal("320filesize") ?: o.longVal("filesize_320")
        ?: o.longVal("filesize_hq")
        ?: audioInfo?.longVal("filesize_320") ?: audioInfo?.longVal("320filesize")
        ?: replaceAudioInfo?.longVal("filesize_320")
        ?: transParam?.longVal("ogg_320_filesize")
        ?: relateHqSize.takeIf { it > 0L } ?: 0L

    val stdSize = o.longVal("FileSize") ?: o.longVal("filesize") ?: o.longVal("filesize_128")
        ?: audioInfo?.longVal("filesize_128") ?: audioInfo?.longVal("filesize")
        ?: replaceAudioInfo?.longVal("filesize_128")
        ?: transParam?.longVal("ogg_128_filesize")
        ?: relateStdSize.takeIf { it > 0L } ?: 0L

    val sqHash = o.text("SQFileHash")?.takeIf { isValidHash(it) }
        ?: o.text("sqhash")?.takeIf { isValidHash(it) }
        ?: o.text("sq_hash")?.takeIf { isValidHash(it) }
        ?: o.text("hash_flac")?.takeIf { isValidHash(it) }
        ?: o.text("flac_hash")?.takeIf { isValidHash(it) }
        ?: replaceAudioInfo?.text("hash_flac")?.takeIf { isValidHash(it) }
        ?: audioInfo?.text("hash_flac")?.takeIf { isValidHash(it) }
        ?: audioInfo?.text("flac_hash")?.takeIf { isValidHash(it) }
        ?: audioInfo?.text("sqhash")?.takeIf { isValidHash(it) }
        ?: relateSqHash

    val explicitHqHash = o.text("HQFileHash")?.takeIf { isValidHash(it) }
        ?: o.text("320hash")?.takeIf { isValidHash(it) }
        ?: o.text("hqhash")?.takeIf { isValidHash(it) }
        ?: o.text("hq_hash")?.takeIf { isValidHash(it) }
        ?: o.text("hash_320")?.takeIf { isValidHash(it) }
        ?: replaceAudioInfo?.text("hash_320")?.takeIf { isValidHash(it) }
        ?: audioInfo?.text("hash_320")?.takeIf { isValidHash(it) }
        ?: audioInfo?.text("320hash")?.takeIf { isValidHash(it) }
        ?: audioInfo?.text("hqhash")?.takeIf { isValidHash(it) }

    // 在 KMR 接口 (artist_audios_new.js / artist_audios.js / krm_audio.js / album_songs.js) 中，audio_info.hash_high 即为官方 Hi-Res (quality="high")
    val audioInfoHighSize = (replaceAudioInfo?.text("filesize_high")?.toLongOrNull()
        ?: audioInfo?.text("filesize_high")?.toLongOrNull()
        ?: o.text("filesize_high")?.toLongOrNull() ?: 0L)
    val audioInfoHighHash = (replaceAudioInfo?.text("hash_high")?.takeIf { isValidHash(it) }
        ?: replaceAudioInfo?.text("hash_hires")?.takeIf { isValidHash(it) }
        ?: replaceAudioInfo?.text("hires_hash")?.takeIf { isValidHash(it) }
        ?: audioInfo?.text("hash_high")?.takeIf { isValidHash(it) }
        ?: audioInfo?.text("hash_hires")?.takeIf { isValidHash(it) }
        ?: audioInfo?.text("hires_hash")?.takeIf { isValidHash(it) }
        ?: o.text("hash_high")?.takeIf { isValidHash(it) }
        ?: o.text("hash_hires")?.takeIf { isValidHash(it) })
    val isKmrHighActuallyHiRes = audioInfoHighHash != null &&
        !audioInfoHighHash.equals(sqHash, ignoreCase = true) &&
        !audioInfoHighHash.equals(explicitHqHash, ignoreCase = true) &&
        (audioInfoHighSize <= 0L || (audioInfoHighSize >= 7_500_000L && (sqSize <= 0L || audioInfoHighSize > sqSize)))

    val explicitTopResHash = o.text("ResFileHash")?.takeIf { isValidHash(it) }
        ?: o.text("HiResFileHash")?.takeIf { isValidHash(it) }
        ?: o.text("res_hash")?.takeIf { isValidHash(it) }
        ?: o.text("hires_hash")?.takeIf { isValidHash(it) }
        ?: replaceAudioInfo?.text("hash_res")?.takeIf { isValidHash(it) }
        ?: audioInfo?.text("hash_res")?.takeIf { isValidHash(it) }
        ?: audioInfo?.text("res_hash")?.takeIf { isValidHash(it) }

    val verifiedExplicitResHash = explicitTopResHash?.takeIf {
        ((topExplicitResSize <= 0L && sqSize <= 0L && o.longVal("ResFileSize") == null) || (topExplicitResSize >= 7_500_000L && (sqSize <= 0L || topExplicitResSize > sqSize)))
    }

    val resHashCandidate = verifiedExplicitResHash
        ?: (if (isKmrHighActuallyHiRes) audioInfoHighHash else null)
        ?: relateResHash.takeIf {
            it.isNotBlank() && ((relateResSize <= 0L && sqSize <= 0L) || (relateResSize >= 7_500_000L && (sqSize <= 0L || relateResSize > sqSize)))
        }.orEmpty()

    val hqHash = explicitHqHash
        ?: (if (!isKmrHighActuallyHiRes) audioInfoHighHash else null)
        ?: o.text("high_hash")?.takeIf { isValidHash(it) }
        ?: audioInfo?.text("high_hash")?.takeIf { isValidHash(it) }
        ?: transParam?.text("ogg_320_hash")?.takeIf { isValidHash(it) }
        ?: relateHqHash

    val rawMp3Hash128 = o.text("FileHash")?.takeIf { isValidHash(it) }
        ?: o.text("128hash")?.takeIf { isValidHash(it) }
        ?: o.text("hash_128")?.takeIf { isValidHash(it) }
        ?: o.text("hash128")?.takeIf { isValidHash(it) }
        ?: o.text("hash")?.takeIf { isValidHash(it) }
        ?: o.text("Hash")?.takeIf { isValidHash(it) }
        ?: o.text("audio_hash")?.takeIf { isValidHash(it) }
        ?: base?.text("hash_128")?.takeIf { isValidHash(it) }
        ?: base?.text("hash")?.takeIf { isValidHash(it) }
        ?: replaceAudioInfo?.text("hash_128")?.takeIf { isValidHash(it) }
        ?: audioInfo?.text("hash_128")?.takeIf { isValidHash(it) }
        ?: audioInfo?.text("hash")?.takeIf { isValidHash(it) }
        ?: audioInfo?.text("FileHash")?.takeIf { isValidHash(it) }
        ?: deprecated?.text("hash")?.takeIf { isValidHash(it) }
        ?: relateMp3StdHash.takeIf { isValidHash(it) }
        ?: relateStdHash

    val rawMp3Size128 = o.longVal("FileSize") ?: o.longVal("filesize") ?: o.longVal("128filesize") ?: o.longVal("filesize_128")
        ?: audioInfo?.longVal("filesize_128") ?: audioInfo?.longVal("filesize")
        ?: replaceAudioInfo?.longVal("filesize_128")
        ?: relateMp3StdSize.takeIf { it > 0L } ?: stdSize

    val stdHash = transParam?.text("ogg_128_hash")?.takeIf { isValidHash(it) }
        ?: rawMp3Hash128

    val rawResSize = if (topExplicitResSize > 0L) topExplicitResSize else relateResSize
    val resSize = if (rawResSize > 0L) rawResSize else if (isKmrHighActuallyHiRes) audioInfoHighSize else 0L

    val resHash = resHashCandidate.takeIf {
        it.isNotBlank() &&
            ((resSize <= 0L && sqSize <= 0L && o.longVal("ResFileSize") == null) || (resSize >= 7_500_000L && (sqSize <= 0L || resSize > sqSize))) &&
            !it.equals(sqHash, ignoreCase = true) &&
            !it.equals(hqHash, ignoreCase = true) &&
            !it.equals(stdHash, ignoreCase = true)
    }.orEmpty()

    val hasHiRes = resHash.isNotBlank()

    val hasFlac = sqHash.isNotBlank() || sqSize > 0L || o.number("is_flac") == 1 || o.number("is_lossless") == 1
        || o.text("has_flac") == "1" || o.text("quality")?.contains("flac", ignoreCase = true) == true

    val has320 = hqHash.isNotBlank() || hqSize > 0L || o.text("has_320") == "1" || o.number("is_320") == 1
        || o.text("quality")?.contains("320") == true

    val qualities = mutableListOf<AudioQuality>()
    qualities.add(AudioQuality.STANDARD)
    if (has320 || hasFlac || hasHiRes) {
        qualities.add(AudioQuality.HIGH)
    }
    if (hasFlac || hasHiRes) {
        qualities.add(AudioQuality.LOSSLESS)
    }
    if (hasHiRes) {
        qualities.add(AudioQuality.HI_RES)
    }

    val primaryHash = when {
        hasHiRes && resHash.isNotBlank() -> resHash
        hasFlac && sqHash.isNotBlank() -> sqHash
        has320 && hqHash.isNotBlank() -> hqHash
        stdHash.isNotBlank() -> stdHash
        else -> o.text("hash") ?: o.text("FileHash") ?: audioInfo?.text("hash") ?: ""
    }

    val isLossless = hasFlac || hasHiRes
    val maxFileSize = when {
        hasHiRes && resSize > 0L -> resSize
        hasFlac && sqSize > 0L -> sqSize
        has320 && hqSize > 0L -> hqSize
        stdSize > 0L -> stdSize
        else -> 0L
    }

    val accHash = o.text("AccompanyFileHash")?.takeIf { isValidHash(it) }
        ?: o.text("accompany_hash")?.takeIf { isValidHash(it) }
        ?: audioInfo?.text("accompany_hash")?.takeIf { isValidHash(it) }
        ?: transParam?.text("ogg_320_accompany_hash")?.takeIf { isValidHash(it) }
        ?: transParam?.text("accompany_hash")?.takeIf { isValidHash(it) }
        ?: relateAccHash

    val isOriginal = o.number("IsOriginal") == 1 ||
        o.number("is_original") == 1 ||
        transParam?.number("is_original") == 1 ||
        audioInfo?.number("is_original") == 1 ||
        base?.number("is_original") == 1
    val isLegacyCopyright = o.number("OldCpy") == 1 || o.number("old_cpy") == 1
    val heatLevel = (o.number("HeatLevel") ?: o.number("heat_level") ?: 0).coerceAtLeast(0)
    val ownerCount = (o.number("OwnerCount") ?: o.number("owner_count") ?: 0).coerceAtLeast(0)

    val topPublish = o.number("Publish") ?: o.number("publish") ?: o.number("is_publish")
        ?: audioInfo?.number("publish") ?: base?.number("publish")
    val mainPriv = o.number("Privilege") ?: o.number("privilege")
        ?: audioInfo?.number("privilege") ?: base?.number("privilege") ?: privSubObj?.number("privilege")
    val hqPriv = o.number("HQPrivilege") ?: o.number("A320Privilege") ?: audioInfo?.number("privilege_320")
    val sqPriv = o.number("SQPrivilege") ?: o.number("ASQPrivilege") ?: audioInfo?.number("privilege_flac")
    val coreRelateGoods = allRelateGoods.filter { rg ->
        val rgInfo = rg.obj("info")
        val lvl = rg.number("level") ?: rgInfo?.number("level") ?: -1
        val q = (rg.text("quality") ?: rg.text("type") ?: rgInfo?.text("quality") ?: "").lowercase()
        lvl in 1..6 || q in listOf("128", "320", "flac", "high", "sq", "hires", "hi-res", "res")
    }
    val hasPlayableRelateCore = coreRelateGoods.any { rg ->
        val rgInfo = rg.obj("info")
        val pub = (rg.number("publish") ?: rgInfo?.number("publish") ?: 1) != 0 &&
            (rg.number("is_publish") ?: rgInfo?.number("is_publish") ?: 1) != 0
        val p = rg.number("privilege") ?: rgInfo?.number("privilege") ?: -1
        pub && p in setOf(0, 8, 10)
    }
    val allRelateCoreUnavailable = coreRelateGoods.isNotEmpty() && coreRelateGoods.all { rg ->
        val rgInfo = rg.obj("info")
        val pub = (rg.number("publish") ?: rgInfo?.number("publish") ?: 1) != 0 &&
            (rg.number("is_publish") ?: rgInfo?.number("is_publish") ?: 1) != 0
        val p = rg.number("privilege") ?: rgInfo?.number("privilege") ?: -1
        !pub || p == 5
    }
    val isCopyrightUnavailable = when {
        topPublish == 0 -> true
        allRelateCoreUnavailable -> true
        mainPriv == 5 &&
            hqPriv !in setOf(0, 8, 10) &&
            sqPriv !in setOf(0, 8, 10) &&
            !hasPlayableRelateCore -> true
        else -> false
    }

    val isFreePrivilege = !isCopyrightUnavailable && !isVip && (
        o.number("privilege") == 0 || o.number("Privilege") == 0 ||
            transParam?.number("free_for_vip") == 1 || o.number("fail_process") == 0
        )

    val fileId = o.text("fileid")?.toLongOrNull() ?: o.text("file_id")?.toLongOrNull() ?: 0L
    val rawAddTime = o.text("addtime") ?: o.text("add_time") ?: o.text("collecttime") ?: o.text("collect_time")
        ?: o.text("inlist_time") ?: o.text("create_time")
        ?: audioInfo?.text("addtime") ?: audioInfo?.text("add_time") ?: base?.text("addtime")
    val addTimeSec = rawAddTime?.trim()?.toLongOrNull()?.let { rawTs ->
        when {
            rawTs > 10_000_000_000L -> rawTs / 1000L
            rawTs > 0L -> rawTs
            else -> 0L
        }
    } ?: 0L
    val cloudSortOrder = (o.text("sort") ?: o.text("sort_id") ?: o.text("order")
        ?: audioInfo?.text("sort") ?: base?.text("sort"))
        ?.trim()?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
    val rawPublishDate = o.text("publish_date") ?: o.text("publish_time") ?: o.text("publishtime")
        ?: o.text("PublishDate") ?: o.text("PublishTime") ?: o.text("release_date")
        ?: o.text("online_time") ?: o.text("inlist_time")
        ?: base?.text("publish_date") ?: base?.text("publish_time")
        ?: audioInfo?.text("publish_date") ?: audioInfo?.text("publish_time") ?: audioInfo?.text("publishtime")
        ?: albumInfo?.text("publish_date") ?: albumInfo?.text("publishtime") ?: albumInfo?.text("publish_time")
        ?: transParam?.text("publish_date") ?: transParam?.text("publish_time")
        ?: deprecated?.text("publish_date")
    val publishDate = normalizePublishDate(rawPublishDate)

    val finalDurMs = effectiveDurMs.takeIf { it > 0L } ?: durationMs
    val estimatedKbps = when {
        finalDurMs >= 30_000L && maxFileSize > 0L -> ((maxFileSize * 8L) / finalDurMs).toInt()
        hasHiRes -> 2304
        hasFlac -> 920
        has320 -> 320
        else -> 128
    }
    val isStdOgg = transParam?.text("ogg_128_hash")?.equals(stdHash, ignoreCase = true) == true
    val parsedSpecs = buildMap {
        if (stdHash.isNotBlank() || stdSize > 0L) {
            put(AudioQuality.STANDARD, SongStreamSpec(stdHash.ifBlank { primaryHash }, stdSize, 128, if (isStdOgg) "ogg" else "mp3"))
        }
        if (hqHash.isNotBlank() || hqSize > 0L) {
            put(AudioQuality.HIGH, SongStreamSpec(hqHash, hqSize, 320, "mp3"))
        }
        if (sqHash.isNotBlank() || sqSize > 0L) {
            val sqK = if (finalDurMs >= 30_000L && sqSize > 0L) ((sqSize * 8L) / finalDurMs).toInt() else 920
            put(AudioQuality.LOSSLESS, SongStreamSpec(sqHash, sqSize, sqK, "flac"))
        }
        if (hasHiRes && resHash.isNotBlank()) {
            val resK = if (finalDurMs >= 30_000L && resSize > 0L) ((resSize * 8L) / finalDurMs).toInt() else 2304
            put(AudioQuality.HI_RES, SongStreamSpec(resHash, resSize, resK, "flac"))
        }
    }
    val resolvedSongId = audioId.takeIf { it > 0 }?.toString()
        ?: primaryHash.takeIf { it.isNotBlank() }
        ?: albumAudioId.takeIf { it > 0 }?.toString()
        ?: "${title}_${artist}".hashCode().toUInt().toString()
    cacheSongTechMeta(
        keys = listOf(resolvedSongId, primaryHash, stdHash, hqHash, sqHash, resHash),
        meta = SongTechMeta(
            specs = parsedSpecs,
            albumName = album,
            publishDate = publishDate,
            durationMs = finalDurMs
        )
    )

    val parsedLanguage = (transParam?.text("language")
        ?: o.text("language")
        ?: audioInfo?.text("language")
        ?: base?.text("language")
        ?: o.objects("tags").firstOrNull { tagObj ->
            val tn = tagObj.text("tag_name").orEmpty()
            tn == "国语" || tn == "粤语" || tn == "英语" || tn == "日语" || tn == "韩语" ||
                tn == "纯音乐" || tn == "闽南语" || tn == "法语" || tn == "小语种"
        }?.text("tag_name")
        ?: "").trim()

    return Song(
        id = resolvedSongId,
        hash = primaryHash,
        hash128 = stdHash,
        mp3Hash128 = rawMp3Hash128.ifBlank { stdHash },
        hash320 = hqHash,
        hashFlac = sqHash,
        hashHiRes = resHash,
        accompanyHash = accHash,
        fileSize128 = rawMp3Size128,
        fileSize320 = hqSize,
        fileSizeFlac = sqSize,
        title = title,
        artist = artist,
        artistId = artistId,
        album = album,
        albumId = albumId,
        coverUrl = cover,
        durationMs = finalDurMs,
        isVip = isVip,
        isFreePrivilege = isFreePrivilege,
        isLossless = isLossless,
        isHiRes = hasHiRes,
        playUrl = o.text("url") ?: "",
        albumAudioId = albumAudioId,
        audioId = audioId,
        mixSongId = (albumAudioId.takeIf { it > 0L } ?: audioId.takeIf { it > 0L })?.toString().orEmpty(),
        quality = if (hasHiRes) "high" else if (hasFlac) "flac" else if (has320) "320" else "128",
        fileId = fileId,
        availableQualities = qualities,
        bitrateKbps = estimatedKbps,
        fileSizeByte = maxFileSize,
        publishDate = publishDate,
        addTimeSec = addTimeSec,
        cloudSortOrder = cloudSortOrder,
        copyrightUnavailable = isCopyrightUnavailable,
        isOriginal = isOriginal,
        isLegacyCopyright = isLegacyCopyright,
        heatLevel = heatLevel,
        ownerCount = ownerCount,
        language = parsedLanguage
    )
}

internal suspend fun MusicApiRepository.fetchViperSoundEffectsImpl(): Map<String, com.concept.music.service.ViperOnlineEffectMeta> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val result = LinkedHashMap<String, com.concept.music.service.ViperOnlineEffectMeta>()
    val session = accounts.context()?.session

    // 1. 尝试调用酷狗音效社区与音效详情网关 (get_model / get_mode_info)
    suspendRunCatching {
        val resp = transport.call(
            path = "/v1/get_model",
            session = session,
            query = mapOf("page" to "1", "pagesize" to "30"),
            headers = mapOf("x-router" to "ksyx.kugou.com")
        )
        val list = resp.data.objects("list").ifEmpty { resp.data.objects("info") }
        list.forEach { item ->
            val id = item.text("mode_id") ?: item.text("id") ?: return@forEach
            val name = item.text("name") ?: item.text("mode_name") ?: return@forEach
            val intro = item.text("intro") ?: item.text("desc") ?: ""
            val count = item.number("use_count") ?: item.number("user_count") ?: 0
            val author = item.text("author_name") ?: item.text("username") ?: "酷狗认证调音师"
            val usageStr = if (count >= 100_000_000) String.format("%.1f亿人使用", count / 100_000_000.0)
            else if (count >= 10_000) "${count / 10_000}万人使用"
            else "官方精调"
            result[id] = com.concept.music.service.ViperOnlineEffectMeta(
                modeId = id,
                name = name,
                description = intro,
                usageText = usageStr,
                authorName = author,
                tuningSummary = item.text("param_desc").orEmpty()
            )
        }
    }

    // 2. 并发补充拉取指定模式详情 (get_mode_info)，将 6 次串行网络往返压缩为 1 个 RTT
    val missingIds = listOf("1001", "1002", "1003", "1004", "1005", "1006").filterNot { result.containsKey(it) }
    if (missingIds.isNotEmpty()) {
        val fetchedExtra = coroutineScope {
            missingIds.map { modeId ->
                async {
                    suspendRunCatching {
                        val infoResp = transport.call(
                            path = "/v1/get_mode_info",
                            session = session,
                            query = mapOf("mode_id" to modeId),
                            headers = mapOf("x-router" to "ksyx.kugou.com")
                        )
                        val d = infoResp.data
                        val name = d.text("name") ?: d.text("mode_name")
                        if (!name.isNullOrBlank()) {
                            modeId to com.concept.music.service.ViperOnlineEffectMeta(
                                modeId = modeId,
                                name = name,
                                description = d.text("intro") ?: d.text("desc") ?: "",
                                usageText = d.text("use_count_str") ?: "官方旗舰",
                                authorName = d.text("author_name") ?: "蝰蛇声学实验室",
                                tuningSummary = d.text("eq_summary") ?: ""
                            )
                        } else null
                    }.getOrNull()
                }
            }.mapNotNull { it.await() }
        }
        for ((id, meta) in fetchedExtra) {
            result[id] = meta
        }
    }

    result
}

/**
 * 解析官方酷狗音乐 / 酷狗概念版分享链接或口令文本，还原为可播放的 [Song] 或可浏览/导入的 [Playlist]
 */

internal suspend fun MusicApiRepository.resolveSharedMusicTextImpl(
    rawText: String
): com.concept.music.data.share.ResolvedSharedMusicTarget? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val descriptor = com.concept.music.data.share.KugouShareLinkParser.parseShareText(rawText)
        ?: return@withContext null

    when (descriptor) {
        is com.concept.music.data.share.ParsedKugouShareDescriptor.SingleSongDescriptor -> {
            val resolvedSong = resolveSharedSingleSong(descriptor) ?: return@withContext null
            com.concept.music.data.share.ResolvedSharedMusicTarget.SharedSong(resolvedSong)
        }
        is com.concept.music.data.share.ParsedKugouShareDescriptor.PlaylistDescriptor -> {
            val candidateIds = buildList {
                if (descriptor.globalCollectionId.startsWith("collection_", ignoreCase = true)) {
                    add(descriptor.globalCollectionId)
                }
                if (descriptor.specialId.isNotBlank() && descriptor.specialId != "0") {
                    add(descriptor.specialId)
                }
                if (descriptor.globalCollectionId.isNotBlank() && !descriptor.globalCollectionId.startsWith("collection_", ignoreCase = true)) {
                    add(descriptor.globalCollectionId)
                }
                if (descriptor.listId.isNotBlank() && descriptor.listId != "0") {
                    add(descriptor.listId)
                }
            }.distinct()

            var playlistObj: Playlist? = null
            for (cid in candidateIds) {
                currentCoroutineContext().ensureActive()
                val info = suspendRunCatching { playlistInfo(cid) }.getOrNull()
                if (info != null) {
                    playlistObj = info
                    break
                }
            }
            val targetId = playlistObj?.id?.takeIf { it.isNotBlank() }
                ?: candidateIds.firstOrNull().orEmpty()

            val fallbackSongs = if (descriptor.embeddedSongs.isNotEmpty()) {
                val rawList = descriptor.embeddedSongs.mapIndexed { idx, sDesc ->
                    val h = sDesc.hash.uppercase()
                    val aaid = sDesc.albumAudioId.toLongOrNull() ?: 0L
                    val aid = sDesc.audioId.toLongOrNull() ?: 0L
                    Song(
                        id = h.ifBlank { sDesc.albumAudioId.ifBlank { "shared_$idx" } },
                        hash = h,
                        hash128 = h,
                        mp3Hash128 = h,
                        hash320 = sDesc.hash320.uppercase(),
                        hashFlac = sDesc.hashFlac.uppercase(),
                        title = sDesc.titleHint.ifBlank { "未知歌曲" },
                        artist = sDesc.artistHint.ifBlank { "未知歌手" },
                        album = sDesc.albumNameHint,
                        albumId = sDesc.albumId,
                        coverUrl = imageUrl(sDesc.coverUrlHint),
                        durationMs = sDesc.durationSecHint * 1000L,
                        albumAudioId = aaid,
                        audioId = aid,
                        mixSongId = sDesc.albumAudioId
                    )
                }
                suspendRunCatching { enrichSongsPrivilegeLite(rawList) }.getOrDefault(rawList)
            } else emptyList()

            val effectivePlaylist = playlistObj ?: if (targetId.isNotBlank() || fallbackSongs.isNotEmpty()) {
                val resolvedId = descriptor.specialId.ifBlank { targetId.ifBlank { "shared_playlist_${System.currentTimeMillis()}" } }
                val fallbackPl = Playlist(
                    id = resolvedId,
                    title = descriptor.titleHint.ifBlank { "酷狗分享歌单" },
                    coverUrl = imageUrl(descriptor.coverUrlHint).ifBlank { fallbackSongs.firstOrNull()?.coverUrl.orEmpty() },
                    trackCount = fallbackSongs.size,
                    creatorName = descriptor.creatorNameHint.ifBlank { "酷狗音乐分享" },
                    isCreatedByMe = false,
                    globalCollectionId = descriptor.globalCollectionId.takeIf { it.startsWith("collection_", ignoreCase = true) }.orEmpty(),
                    listCreateUserid = descriptor.uid,
                    listCreateListid = descriptor.listId.ifBlank { descriptor.specialId },
                    listCreateGid = descriptor.globalCollectionId,
                    specialId = descriptor.specialId
                )
                cacheCollectedPlaylistMeta(fallbackPl)
                fallbackPl
            } else null

            if (effectivePlaylist == null && targetId.isBlank()) return@withContext null
            if (effectivePlaylist != null) {
                cacheCollectedPlaylistMeta(effectivePlaylist)
            }
            com.concept.music.data.share.ResolvedSharedMusicTarget.SharedPlaylist(
                playlistId = effectivePlaylist?.id ?: targetId,
                playlist = effectivePlaylist,
                fallbackSongs = fallbackSongs
            )
        }
    }
}

/**
 * 分享歌曲前实时校准官方酷狗标准版 128k MP3 hash、各档位精确 filesize、album_id 与真实 album_audio_id（MixSongID）。
 * 通过酷狗官方 H5 免鉴权接口 `m3ws.kugou.com/api/v1/song/get_by_hashs_album` 实现任意音质 hash -> 标准 MP3 128k 分享元数据的精确映射。
 */

internal suspend fun MusicApiRepository.enrichSongForShareImpl(song: Song): Song = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val candidateHash = song.mp3Hash128
        .ifBlank { song.hash128 }
        .ifBlank { song.hash320 }
        .ifBlank { song.hashFlac }
        .ifBlank { song.hash }
        .trim()
        .uppercase()

    if (candidateHash.isBlank()) return@withContext song
    val albumIdLong = song.albumId.trim().toLongOrNull() ?: 0L

    val m3wsUpdated = suspendRunCatching {
        val paramsJson = KugouSigner.gson.toJson(
            JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("hash", candidateHash)
                    addProperty("albumid", albumIdLong)
                })
            }
        )
        val resp = transport.callAdvanced(
            path = "/api/v1/song/get_by_hashs_album",
            host = "https://m3ws.kugou.com",
            query = mapOf("params" to paramsJson),
            sign = false,
            includeDefaultParams = false
        )
        val item = resp.data.arr("data")?.firstOrNull()?.asSafeJsonObject()
            ?: return@suspendRunCatching null
        val extra = item.obj("extra")
        val mp3Hash = (extra?.text("128hash") ?: item.text("hash"))
            ?.takeIf { isValidHash(it) }?.uppercase().orEmpty()
        val mp3Size = extra?.longVal("128filesize") ?: item.longVal("filesize") ?: 0L
        val h320 = extra?.text("320hash")?.takeIf { isValidHash(it) }?.uppercase().orEmpty()
        val s320 = extra?.longVal("320filesize") ?: 0L
        val hSq = extra?.text("sqhash")?.takeIf { isValidHash(it) }?.uppercase().orEmpty()
        val sSq = extra?.longVal("sqfilesize") ?: 0L
        val resolvedAlbumId = (item.text("albumid") ?: item.text("album_id"))
            ?.takeIf { it != "0" && it.isNotBlank() }.orEmpty()
        val resolvedAlbumAudioId = item.longVal("album_audio_id")
            ?: item.longVal("mixsongid")
            ?: 0L
        val durSec = item.longVal("duration") ?: extra?.longVal("timelength")?.let { it / 1000L } ?: 0L

        song.copy(
            mp3Hash128 = mp3Hash.ifBlank { song.mp3Hash128.ifBlank { song.hash128.ifBlank { song.hash } } },
            fileSize128 = if (mp3Size > 0L) mp3Size else song.fileSize128,
            hash320 = h320.ifBlank { song.hash320 },
            fileSize320 = if (s320 > 0L) s320 else song.fileSize320,
            hashFlac = hSq.ifBlank { song.hashFlac },
            fileSizeFlac = if (sSq > 0L) sSq else song.fileSizeFlac,
            albumId = resolvedAlbumId.ifBlank { song.albumId },
            albumAudioId = if (resolvedAlbumAudioId > 0L) resolvedAlbumAudioId else song.albumAudioId,
            mixSongId = if (resolvedAlbumAudioId > 0L) resolvedAlbumAudioId.toString() else song.mixSongId,
            durationMs = if (song.durationMs > 0L) song.durationMs else if (durSec > 0L) durSec * 1000L else 0L
        )
    }.getOrNull()

    if (m3wsUpdated != null) return@withContext m3wsUpdated

    // 兜底：若 m3ws 未命中，走 privilege_lite 补全
    suspendRunCatching { enrichSongsPrivilegeLite(listOf(song)).firstOrNull() }.getOrNull() ?: song
}

/**
 * 分享歌单前实时补全歌单的 specialId、globalCollectionId、listCreateUserid 与 listCreateListid，
 * 确保概念版 (cmd=103302) 与标准版 (cmd=302) 唤醒参数及 H5 落地页参数 100% 完整。
 */

internal suspend fun MusicApiRepository.enrichPlaylistForShareImpl(playlist: Playlist): Playlist = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val cached = peekCollectedPlaylistMeta(playlist)
    val mergedCached = if (cached != null) {
        playlist.copy(
            coverUrl = playlist.coverUrl.ifBlank { cached.coverUrl },
            description = playlist.description.ifBlank { cached.description },
            creatorName = playlist.creatorName.ifBlank { cached.creatorName },
            globalCollectionId = playlist.globalCollectionId.ifBlank { cached.globalCollectionId },
            listCreateUserid = playlist.listCreateUserid.ifBlank { cached.listCreateUserid },
            listCreateListid = playlist.listCreateListid.ifBlank { cached.listCreateListid },
            listCreateGid = playlist.listCreateGid.ifBlank { cached.listCreateGid },
            specialId = playlist.specialId.ifBlank { cached.specialId }
        )
    } else playlist

    val hasGid = mergedCached.globalCollectionId.startsWith("collection_", ignoreCase = true) ||
        mergedCached.listCreateGid.startsWith("collection_", ignoreCase = true)
    val hasSpecialId = mergedCached.specialId.isNotBlank() && mergedCached.specialId != "0"

    if (hasGid && hasSpecialId) return@withContext mergedCached

    val queryId = mergedCached.globalCollectionId.takeIf { it.startsWith("collection_", ignoreCase = true) }
        ?: mergedCached.listCreateGid.takeIf { it.startsWith("collection_", ignoreCase = true) }
        ?: mergedCached.specialId.takeIf { it.isNotBlank() && it != "0" }
        ?: mergedCached.id.takeIf { it.isNotBlank() && it != "0" }
        ?: return@withContext mergedCached

    val remote = suspendRunCatching { playlistInfo(queryId) }.getOrNull() ?: return@withContext mergedCached
    val finalPl = mergedCached.copy(
        coverUrl = mergedCached.coverUrl.ifBlank { remote.coverUrl },
        description = mergedCached.description.ifBlank { remote.description },
        creatorName = mergedCached.creatorName.ifBlank { remote.creatorName },
        globalCollectionId = mergedCached.globalCollectionId.takeIf { it.startsWith("collection_", ignoreCase = true) }
            ?: remote.globalCollectionId.ifBlank { mergedCached.globalCollectionId },
        listCreateUserid = mergedCached.listCreateUserid.ifBlank { remote.listCreateUserid },
        listCreateListid = mergedCached.listCreateListid.ifBlank { remote.listCreateListid },
        listCreateGid = mergedCached.listCreateGid.takeIf { it.startsWith("collection_", ignoreCase = true) }
            ?: remote.listCreateGid.ifBlank { mergedCached.listCreateGid },
        specialId = mergedCached.specialId.ifBlank { remote.specialId }
    )
    cacheCollectedPlaylistMeta(finalPl)
    finalPl
}

internal suspend fun MusicApiRepository.resolveSharedSingleSong(
    descriptor: com.concept.music.data.share.ParsedKugouShareDescriptor.SingleSongDescriptor
): Song? {
    val session = accounts.context()?.session
    var hash = descriptor.hash.trim().uppercase()
    var hash320 = descriptor.hash320.trim().uppercase()
    var hashFlac = descriptor.hashFlac.trim().uppercase()
    var title = descriptor.titleHint.trim()
    var artist = descriptor.artistHint.trim()
    var albumName = descriptor.albumNameHint.trim()
    var albumId = descriptor.albumId.trim().takeIf { it != "0" }.orEmpty()
    var albumAudioId = descriptor.albumAudioId.trim().toLongOrNull() ?: 0L
    var audioId = descriptor.audioId.trim().toLongOrNull() ?: 0L
    val rawHintCover = imageUrl(descriptor.coverUrlHint)
    var coverUrl = rawHintCover.takeUnless { it.contains("singerimg", ignoreCase = true) }.orEmpty()
    var durationMs = if (descriptor.durationSecHint > 0L) descriptor.durationSecHint * 1000L else 0L

    // 1. 若有 albumAudioId 或 audioId，调用 /kmr/v2/audio 补全 hash 与基础信息
    val entityId = albumAudioId.takeIf { it > 0L } ?: audioId.takeIf { it > 0L } ?: 0L
    if (entityId > 0L && (hash.isBlank() || title.isBlank() || artist.isBlank() || coverUrl.isBlank())) {
        suspendRunCatching {
            val dataArr = JsonArray().apply {
                add(JsonObject().apply { addProperty("entity_id", entityId) })
            }
            val body = JsonObject().apply {
                add("data", dataArr)
                addProperty("fields", "base,album_info,audio_info")
            }
            val resp = transport.callAdvanced(
                path = "/kmr/v2/audio",
                method = "POST",
                session = session,
                body = body,
                headers = mapOf("x-router" to "openapi.kugou.com", "KG-TID" to "238"),
                sign = true,
                includeDefaultParams = true,
                idempotent = true
            )
            val item = resp.data.arr("data")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            val baseObj = item?.obj("base")
            val albObj = item?.obj("album_info")
            val audioObj = item?.obj("audio_info")

            if (hash.isBlank()) {
                hash = (audioObj?.text("hash") ?: audioObj?.text("hash_128") ?: baseObj?.text("hash") ?: "").trim().uppercase()
            }
            if (hash320.isBlank()) {
                hash320 = (audioObj?.text("hash_320") ?: audioObj?.text("320hash") ?: "").trim().uppercase()
            }
            if (hashFlac.isBlank()) {
                hashFlac = (audioObj?.text("hash_flac") ?: audioObj?.text("sqhash") ?: "").trim().uppercase()
            }
            if (title.isBlank()) {
                title = (baseObj?.text("audio_name") ?: baseObj?.text("songname") ?: item?.text("audio_name") ?: "").trim()
            }
            if (artist.isBlank()) {
                artist = (baseObj?.text("author_name") ?: baseObj?.text("singername") ?: item?.text("author_name") ?: "").trim()
            }
            if (albumName.isBlank()) {
                albumName = cleanResolvedAlbumName(albObj?.text("album_name") ?: baseObj?.text("album_name"))
            }
            if (albumId.isBlank()) {
                albumId = (albObj?.text("album_id") ?: baseObj?.text("album_id") ?: "").trim().takeIf { it != "0" }.orEmpty()
            }
            if (coverUrl.isBlank()) {
                coverUrl = imageUrl(
                    albObj?.text("sizable_cover")
                        ?: albObj?.text("cover")
                        ?: baseObj?.text("sizable_cover")
                        ?: baseObj?.text("img")
                ).takeUnless { it.contains("singerimg", ignoreCase = true) }.orEmpty()
            }
            if (durationMs <= 0L) {
                val rawDur = audioObj?.longVal("duration") ?: audioObj?.longVal("timelength") ?: 0L
                if (rawDur > 0L) {
                    durationMs = if (rawDur in 1L until 10000L) rawDur * 1000L else rawDur
                }
            }
        }
    }

    if (hash.isBlank() && entityId <= 0L) return null

    val seedSong = Song(
        id = hash.ifBlank { entityId.toString() },
        hash = hash,
        hash128 = hash,
        hash320 = hash320,
        hashFlac = hashFlac,
        title = title.ifBlank { "未知歌曲" },
        artist = artist.ifBlank { "未知歌手" },
        album = albumName,
        albumId = albumId,
        coverUrl = coverUrl,
        durationMs = durationMs,
        albumAudioId = albumAudioId,
        audioId = audioId,
        mixSongId = if (albumAudioId > 0L) albumAudioId.toString() else ""
    )

    val enriched = suspendRunCatching { enrichSongsPrivilegeLite(listOf(seedSong)).firstOrNull() }.getOrNull() ?: seedSong

    // 从 privilegeLiteObjCache 提取可能缺失的歌名、歌手、album_audio_id
    val cachedPrivObj = listOf(enriched.hash, enriched.hash128, enriched.hash320, enriched.hashFlac)
        .map { it.trim().lowercase() }
        .firstNotNullOfOrNull { if (it.isNotBlank()) privilegeLiteObjCache[it] else null }

    var finalTitle = enriched.title
    var finalArtist = enriched.artist
    var finalAlbumAudioId = enriched.albumAudioId
    var finalCover = enriched.coverUrl.takeUnless { it.contains("singerimg", ignoreCase = true) }.orEmpty()

    if (cachedPrivObj != null) {
        val rawName = (cachedPrivObj.text("name") ?: cachedPrivObj.text("songname") ?: "").trim()
        val rawSinger = (cachedPrivObj.text("singername") ?: cachedPrivObj.text("author_name") ?: "").trim()
        if (finalTitle == "未知歌曲" || finalTitle.isBlank()) {
            if (rawName.contains(" - ")) {
                val parts = rawName.split(" - ", limit = 2)
                if (finalArtist == "未知歌手" || finalArtist.isBlank()) {
                    finalArtist = parts[0].trim()
                }
                finalTitle = parts[1].trim()
            } else if (rawName.isNotBlank()) {
                finalTitle = rawName
            }
        }
        if ((finalArtist == "未知歌手" || finalArtist.isBlank()) && rawSinger.isNotBlank()) {
            finalArtist = rawSinger
        }
        if (finalAlbumAudioId <= 0L) {
            finalAlbumAudioId = cachedPrivObj.longVal("album_audio_id")
                ?: cachedPrivObj.longVal("mixsongid")
                ?: 0L
        }
        if (finalCover.isBlank()) {
            finalCover = imageUrl(
                cachedPrivObj.text("sizable_cover")
                    ?: cachedPrivObj.obj("trans_param")?.text("union_cover")
            )
        }
    }

    return enriched.copy(
        title = finalTitle.ifBlank { "未知歌曲" },
        artist = finalArtist.ifBlank { "未知歌手" },
        albumAudioId = finalAlbumAudioId,
        mixSongId = enriched.mixSongId.ifBlank { if (finalAlbumAudioId > 0L) finalAlbumAudioId.toString() else "" },
        coverUrl = finalCover.ifBlank { rawHintCover }
    )
}
