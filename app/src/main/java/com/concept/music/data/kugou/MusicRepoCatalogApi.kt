package com.concept.music.data.kugou

import com.concept.music.data.model.AlbumItem
import com.concept.music.data.model.ArtistItem
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.FollowedArtist
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongDetailInfo
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withPermit

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun MusicApiRepository.albumSongsImpl(albumId: String): List<Song> {
    if (albumId.isBlank()) return emptyList()
    val session = accounts.context()?.session
    val allSongs = mutableListOf<Song>()
    val seenKeys = mutableSetOf<String>()
    var page = 1
    val pageSize = 50
    var expectedTotal = 0
    while (page <= 50) {
        currentCoroutineContext().ensureActive()
        var response: ApiResponse? = null
        for (attempt in 0..1) {
            currentCoroutineContext().ensureActive()
            val callRes = suspendRunCatching {
                transport.callAdvanced(
                    path = "/v1/album_audio/lite",
                    method = "POST",
                    session = session,
                    body = json(
                        "album_id" to albumId,
                        "is_buy" to "",
                        "page" to page,
                        "pagesize" to pageSize,
                        "area_code" to 1
                    ),
                    headers = mapOf(
                        "x-router" to "openapi.kugou.com",
                        "kg-tid" to "255"
                    ),
                    sign = true,
                    includeDefaultParams = true,
                    idempotent = true
                )
            }
            val resp = callRes.getOrNull()
            if (resp != null && resp.success) {
                response = resp
                break
            }
            val isTransient = callRes.exceptionOrNull() != null ||
                resp == null ||
                resp.httpCode in setOf(408, 429, 500, 502, 503, 504)
            if (!isTransient) break
            if (attempt == 0) kotlinx.coroutines.delay(200L)
        }
        val okResponse = response ?: break

        val dataObj = okResponse.data.obj("data") ?: okResponse.data
        if (expectedTotal <= 0) {
            expectedTotal = dataObj.number("total") ?: okResponse.data.number("total") ?: 0
        }
        val batch = parseSongs(okResponse.data).map {
            if (it.albumId.isBlank()) it.copy(albumId = albumId) else it
        }
        if (batch.isEmpty()) break
        var added = 0
        for (s in batch) {
            if (seenKeys.add(playlistTrackDedupKey(s))) {
                allSongs.add(s)
                added++
            }
        }
        if (added == 0) break
        if (expectedTotal > 0 && allSongs.size >= expectedTotal) break
        if (expectedTotal <= 0 && batch.size < 10) break
        page++
    }

    // 仅当 /v1/album_audio/lite 未返回任何曲目时，才回退拉取 CDN 专辑接口 (/api/v3/album/song)；
    // 已有曲目将直接进入下文 enrichSongsPrivilegeLite 一次补全 320/SQ/Hi-Res 全档位哈希，省去 2~10 轮冗余串行分页请求。
    val cdnSongs = mutableListOf<Song>()
    if (allSongs.isEmpty()) {
        val cdnSeen = mutableSetOf<String>()
        for (p in 1..50) {
            currentCoroutineContext().ensureActive()
            val batch = suspendRunCatching {
                val response = transport.callAdvanced(
                    path = "/api/v3/album/song",
                    host = "http://mobilecdnbj.kugou.com",
                    query = mapOf(
                        "version" to "9108",
                        "albumid" to albumId,
                        "plat" to "0",
                        "pagesize" to "50",
                        "page" to p.toString(),
                        "area_code" to "1"
                    ),
                    sign = false,
                    includeDefaultParams = false
                ).requireSuccess()
                parseSongs(response.data).map {
                    if (it.albumId.isBlank()) it.copy(albumId = albumId) else it
                }
            }.getOrDefault(emptyList())
            if (batch.isEmpty()) break
            var added = 0
            for (s in batch) {
                if (cdnSeen.add(s.hash.ifBlank { s.id }.lowercase())) {
                    cdnSongs.add(s)
                    added++
                }
            }
            if (added == 0 || batch.size < 10) break
        }
    }

    val mergedBase = if (allSongs.isNotEmpty()) {
        val cdnByTitleOrId = cdnSongs.associateBy { it.audioId.takeIf { id -> id > 0 }?.toString() ?: it.title.lowercase() }
        allSongs.map { gwSong ->
            val cdnMatch = cdnByTitleOrId[gwSong.audioId.takeIf { it > 0 }?.toString()]
                ?: cdnByTitleOrId[gwSong.title.lowercase()]
            if (cdnMatch != null && !gwSong.isLossless && !gwSong.isHiRes) {
                val sqH = gwSong.hashFlac.ifBlank { cdnMatch.hashFlac }
                val hqH = gwSong.hash320.ifBlank { cdnMatch.hash320 }
                val resH = gwSong.hashHiRes.ifBlank { cdnMatch.hashHiRes }
                val stdH = gwSong.hash128.ifBlank { cdnMatch.hash128.ifBlank { gwSong.hash } }
                val hasHiRes = resH.isNotBlank()
                val hasFlac = sqH.isNotBlank() || cdnMatch.isLossless
                val has320 = hqH.isNotBlank() || cdnMatch.quality == "320"
                val qualities = buildList {
                    add(AudioQuality.STANDARD)
                    if (has320 || hasFlac || hasHiRes) add(AudioQuality.HIGH)
                    if (hasFlac || hasHiRes) add(AudioQuality.LOSSLESS)
                    if (hasHiRes) add(AudioQuality.HI_RES)
                }
                gwSong.copy(
                    hash = when {
                        hasHiRes -> resH
                        hasFlac && sqH.isNotBlank() -> sqH
                        has320 && hqH.isNotBlank() -> hqH
                        else -> gwSong.hash
                    },
                    hash128 = stdH,
                    hash320 = hqH,
                    hashFlac = sqH,
                    hashHiRes = resH,
                    isHiRes = hasHiRes,
                    isLossless = hasFlac || hasHiRes,
                    quality = if (hasHiRes) "high" else if (hasFlac) "flac" else if (has320) "320" else gwSong.quality,
                    availableQualities = qualities
                )
            } else gwSong
        }
    } else {
        cdnSongs
    }

    // 最后通过 /v2/get_res_privilege/lite 批量补全真实音质标签（解决已购专辑内歌曲无音质标签问题）
    return suspendRunCatching { enrichSongsPrivilegeLite(mergedBase) }.getOrDefault(mergedBase)
}

internal suspend fun MusicApiRepository.albumDetailImpl(albumId: String): AlbumItem? {
    if (albumId.isBlank()) return null
    val session = accounts.context()?.session

    val gatewayDetail = suspendRunCatching {
        val itemArr = JsonArray().apply {
            add(JsonObject().apply { addProperty("album_id", albumId) })
        }
        val body = JsonObject().apply {
            add("data", itemArr)
            addProperty("is_buy", 0)
            addProperty("fields", "album_id,album_name,publish_date,sizable_cover,intro,language,is_publish,heat,type,quality,authors,exclusive,author_name,publish_company,song_count")
        }
        val response = transport.callAdvanced(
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
        ).requireSuccess()

        val array = response.data.arr("data")
        val obj = array?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            ?: response.data.obj("data") ?: response.data
        val id = obj.text("album_id") ?: albumId
        val name = (obj.text("album_name") ?: obj.text("albumname") ?: "").trim()
        val author = (obj.text("author_name") ?: obj.text("singername")
            ?: obj.objects("authors").firstOrNull()?.text("author_name") ?: "群星").trim()
        val cover = imageUrl(obj.text("sizable_cover") ?: obj.text("album_img") ?: obj.text("imgurl") ?: obj.text("pic"))
        val intro = obj.text("intro") ?: ""
        val pubDate = (obj.text("publish_date") ?: obj.text("publishtime") ?: "").take(10)
        val count = obj.number("song_count") ?: obj.number("songcount") ?: 0
        val company = obj.text("publish_company") ?: obj.text("company") ?: ""
        if (id.isNotBlank() && cleanResolvedAlbumName(name).isNotBlank()) {
            albumNameCache[id.trim()] = cleanResolvedAlbumName(name)
        }
        if (name.isBlank() && cover.isBlank()) {
            null
        } else {
            AlbumItem(
                id = id,
                name = name.ifBlank { "精选专辑" },
                artist = author,
                coverUrl = cover,
                songCount = count,
                publishDate = pubDate,
                intro = intro,
                company = company
            )
        }
    }.getOrNull()

    if (gatewayDetail != null && gatewayDetail.intro.length >= 30 && gatewayDetail.artist != "群星") return gatewayDetail

    return suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/api/v3/album/info",
            host = "http://mobilecdnbj.kugou.com",
            query = mapOf(
                "version" to "9108",
                "albumid" to albumId,
                "plat" to "0"
            ),
            sign = false,
            includeDefaultParams = false
        ).requireSuccess()
        val obj = response.data.obj("data") ?: response.data
                    val id = obj.text("albumid") ?: obj.text("album_id") ?: albumId
        val rawCdnName = obj.text("albumname") ?: obj.text("album_name") ?: ""
        if (id.isNotBlank() && cleanResolvedAlbumName(rawCdnName).isNotBlank()) {
            albumNameCache[id.trim()] = cleanResolvedAlbumName(rawCdnName)
        }
        val name = rawCdnName.ifBlank { "精选专辑" }
        val author = obj.text("singername") ?: obj.text("author_name") ?: "群星"
        val cover = imageUrl(obj.text("imgurl") ?: obj.text("sizable_cover") ?: obj.text("pic"))
        val intro = obj.text("intro") ?: ""
        val pubDate = (obj.text("publishtime") ?: obj.text("publish_date") ?: "").take(10)
        val count = obj.number("songcount") ?: obj.number("song_count") ?: 0
        val company = obj.text("company") ?: obj.text("publish_company") ?: ""
        val cdnItem = AlbumItem(
            id = id,
            name = name,
            artist = author,
            coverUrl = cover,
            songCount = count,
            publishDate = pubDate,
            intro = intro,
            company = company
        )
        if (gatewayDetail != null) {
            gatewayDetail.copy(
                artist = if (gatewayDetail.artist.isBlank() || gatewayDetail.artist == "群星") cdnItem.artist else gatewayDetail.artist,
                intro = if (cdnItem.intro.length > gatewayDetail.intro.length) cdnItem.intro else gatewayDetail.intro,
                publishDate = gatewayDetail.publishDate.ifBlank { cdnItem.publishDate },
                company = gatewayDetail.company.ifBlank { cdnItem.company },
                songCount = maxOf(gatewayDetail.songCount, cdnItem.songCount)
            )
        } else cdnItem
    }.getOrNull() ?: gatewayDetail
}

internal suspend fun MusicApiRepository.artistDetailImpl(artistId: String): ArtistItem? {
    if (artistId.isBlank()) return null
    val session = accounts.context()?.session

    val gatewayArtist = suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/kmr/v3/author",
            method = "POST",
            session = session,
            body = json(
                "author_id" to (artistId.toLongOrNull() ?: artistId),
                "fields" to "base,extra",
                "area_code" to 1
            ),
            headers = mapOf(
                "x-router" to "openapi.kugou.com",
                "kg-tid" to "36"
            ),
            sign = true,
            includeDefaultParams = true,
            idempotent = true
        ).requireSuccess()

        val dataObj = response.data.obj("data") ?: response.data
        val baseObj = dataObj.obj("base") ?: dataObj
        val extraObj = dataObj.obj("extra") ?: dataObj

        val id = baseObj.text("author_id") ?: dataObj.text("author_id") ?: artistId
        val name = (baseObj.text("author_name") ?: dataObj.text("author_name") ?: baseObj.text("singername") ?: "").trim()
        val avatar = imageUrl(
            baseObj.text("sizable_avatar") ?: baseObj.text("avatar")
                ?: dataObj.text("sizable_avatar") ?: dataObj.text("avatar")
                ?: baseObj.text("pic") ?: dataObj.text("pic")
        )
        val intro = extraObj.text("long_intro") ?: baseObj.text("long_intro")
            ?: extraObj.text("intro") ?: baseObj.text("intro")
            ?: dataObj.text("intro") ?: ""
        val songCount = extraObj.number("audio_count") ?: baseObj.number("audio_count")
            ?: dataObj.number("audio_count") ?: dataObj.number("songcount") ?: 0
        val albumCount = extraObj.number("album_count") ?: baseObj.number("album_count")
            ?: dataObj.number("album_count") ?: dataObj.number("albumcount") ?: 0

        if (name.isBlank() && avatar.isBlank()) {
            null
        } else {
            ArtistItem(
                id = id,
                name = name.ifBlank { "歌手" },
                avatarUrl = avatar,
                songCount = songCount,
                albumCount = albumCount,
                intro = intro
            )
        }
    }.getOrNull()

    if (gatewayArtist != null && gatewayArtist.avatarUrl.isNotBlank() && gatewayArtist.songCount > 0 && gatewayArtist.intro.length >= 200) {
        return gatewayArtist
    }

    val cdnArtist = suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/api/v3/singer/info",
            host = "http://mobilecdnbj.kugou.com",
            query = mapOf(
                "version" to "9108",
                "singerid" to artistId,
                "plat" to "0"
            ),
            sign = false,
            includeDefaultParams = false
        ).requireSuccess()
        val dataObj = response.data.obj("data") ?: response.data
        val id = dataObj.text("singerid") ?: dataObj.text("author_id") ?: artistId
        val name = dataObj.text("singername") ?: dataObj.text("author_name") ?: gatewayArtist?.name ?: "歌手"
        val avatar = imageUrl(dataObj.text("imgurl") ?: dataObj.text("avatar") ?: dataObj.text("pic"))
            .ifBlank { gatewayArtist?.avatarUrl.orEmpty() }
        val rawIntro = dataObj.text("intro") ?: ""
        val rawProfile = dataObj.text("profile") ?: ""
        val combinedCdnIntro = when {
            rawIntro.isNotBlank() && rawProfile.isNotBlank() && !rawIntro.contains(rawProfile.take(20)) -> "$rawIntro\n\n$rawProfile"
            rawIntro.isNotBlank() -> rawIntro
            else -> rawProfile
        }.trim()
        val gwIntro = gatewayArtist?.intro.orEmpty()
        val intro = if (combinedCdnIntro.length > gwIntro.length) combinedCdnIntro else gwIntro
        val songCount = maxOf(dataObj.number("songcount") ?: dataObj.number("audio_count") ?: 0, gatewayArtist?.songCount ?: 0)
        val albumCount = maxOf(dataObj.number("albumcount") ?: dataObj.number("album_count") ?: 0, gatewayArtist?.albumCount ?: 0)
        ArtistItem(
            id = id,
            name = name,
            avatarUrl = avatar,
            songCount = songCount,
            albumCount = albumCount,
            intro = intro
        )
    }.getOrNull()

    return cdnArtist ?: gatewayArtist
}

internal suspend fun MusicApiRepository.artistSongsImpl(artistId: String, sort: String = "hot", page: Int = 1, pageSize: Int = 100): List<Song> = coroutineScope {
    if (artistId.isBlank()) return@coroutineScope emptyList()
    val session = accounts.context()?.session

    // 对齐 MakcRe/KuGouMusicApi module/artist_audios_new.js (/openapi/kmr/v2/audio_group/author):
    // 携带 replace_api_version=1, replace_need=1, show_audio_honor=1, show_audio_tag=1 获取概念版官方"歌手-单曲"列表（含替换后的 Hi-Res 资源）
    val v2Def = async {
        val queryParams = mapOf(
            "author_id" to artistId,
            "area_code" to "all",
            "Filter" to "filter",
            "page" to page.toString(),
            "pagesize" to pageSize.toString(),
            "replace_api_version" to "1",
            "sort" to (if (sort == "hot") "1" else "2"),
            "mvdata_need" to "1",
            "show_audio_honor" to "1",
            "show_audio_tag" to "1",
            "replace_need" to "1"
        )
        suspendRunCatching {
            val resp = transport.callAdvanced(
                path = "/openapi/kmr/v2/audio_group/author",
                method = "GET",
                session = session,
                query = queryParams,
                headers = mapOf("kg-tid" to "220"),
                sign = true,
                includeDefaultParams = true
            ).requireSuccess()
            parseSongs(resp.data).ifEmpty { parseSongs(resp.body) }
        }.getOrNull().takeIf { !it.isNullOrEmpty() } ?: suspendRunCatching {
            val resp = transport.callAdvanced(
                path = "/openapi/kmr/v2/audio_group/author",
                method = "GET",
                session = session,
                query = queryParams,
                headers = mapOf("x-router" to "openapi.kugou.com", "kg-tid" to "220"),
                sign = true,
                includeDefaultParams = true
            ).requireSuccess()
            parseSongs(resp.data).ifEmpty { parseSongs(resp.body) }
        }.getOrNull()
    }

    val v1Def = async {
        suspendRunCatching {
            val clienttime = System.currentTimeMillis() / 1000
            val response = transport.callAdvanced(
                path = "/kmr/v1/audio_group/author",
                method = "POST",
                session = session,
                body = json(
                    "appid" to KugouSigner.APP_ID,
                    "clientver" to KugouSigner.CLIENT_VERSION,
                    "clienttime" to clienttime,
                    "key" to KugouSigner.paramsKey(clienttime),
                    "author_id" to artistId,
                    "pagesize" to pageSize,
                    "page" to page,
                    "sort" to if (sort == "hot") 1 else 2,
                    "area_code" to "all",
                    "replace_api_version" to 1,
                    "replace_need" to 1,
                    "show_audio_honor" to 1,
                    "show_audio_tag" to 1
                ),
                headers = mapOf(
                    "x-router" to "openapi.kugou.com",
                    "kg-tid" to "220"
                ),
                sign = true,
                includeDefaultParams = true,
                idempotent = true
            ).requireSuccess()
            parseSongs(response.data).ifEmpty { parseSongs(response.body) }
        }.getOrNull()
    }

    val v2Songs = v2Def.await()
    val v1Songs = v1Def.await()
    val baseList = when {
        !v2Songs.isNullOrEmpty() && !v1Songs.isNullOrEmpty() -> {
            val v1ByAudioId = v1Songs.filter { it.audioId > 0L }.groupBy { it.audioId }
            val v1ByTitle = v1Songs.groupBy { it.title.trim().lowercase() }
            v2Songs.map { s2 ->
                val candidates = (if (s2.audioId > 0L) v1ByAudioId[s2.audioId].orEmpty() else emptyList()) +
                    v1ByTitle[s2.title.trim().lowercase()].orEmpty()
                val s1 = candidates.firstOrNull { it.hashHiRes.isNotBlank() || it.isHiRes }
                    ?: candidates.firstOrNull { it.hashFlac.isNotBlank() || it.isLossless }
                    ?: candidates.firstOrNull()
                if (s1 != null) {
                    val mergedRes = s2.hashHiRes.ifBlank { s1.hashHiRes }
                    val mergedFlac = s2.hashFlac.ifBlank { s1.hashFlac }
                    val merged320 = s2.hash320.ifBlank { s1.hash320 }
                    val merged128 = s2.hash128.ifBlank { s1.hash128 }
                    val hasRes = s2.isHiRes || s1.isHiRes || mergedRes.isNotBlank()
                    val hasSq = s2.isLossless || s1.isLossless || mergedFlac.isNotBlank() || hasRes
                    val hasHq = merged320.isNotBlank() || hasSq
                    val mergedQualities = buildList {
                        add(AudioQuality.STANDARD)
                        if (hasHq) add(AudioQuality.HIGH)
                        if (hasSq) add(AudioQuality.LOSSLESS)
                        if (hasRes) add(AudioQuality.HI_RES)
                    }
                    s2.copy(
                        hash = if (mergedRes.isNotBlank()) mergedRes else s2.hash,
                        hash128 = merged128,
                        hash320 = merged320,
                        hashFlac = mergedFlac,
                        hashHiRes = mergedRes,
                        isVip = s2.isVip || s1.isVip,
                        isHiRes = hasRes,
                        isLossless = hasSq,
                        quality = if (hasRes) "high" else if (hasSq) "flac" else if (hasHq) "320" else s2.quality,
                        availableQualities = mergedQualities
                    )
                } else s2
            }
        }
        !v2Songs.isNullOrEmpty() -> v2Songs
        !v1Songs.isNullOrEmpty() -> v1Songs
        else -> emptyList()
    }
    if (baseList.isNotEmpty()) {
        return@coroutineScope suspendRunCatching { enrichSongsPrivilegeLite(baseList) }.getOrDefault(baseList)
    }

    return@coroutineScope suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/api/v3/singer/song",
            host = "http://mobilecdnbj.kugou.com",
            query = mapOf(
                "version" to "9108",
                "singerid" to artistId,
                "plat" to "0",
                "pagesize" to pageSize.toString(),
                "page" to page.toString(),
                "sorttype" to (if (sort == "hot") "2" else "1"),
                "area_code" to "1"
            ),
            sign = false,
            includeDefaultParams = false
        ).requireSuccess()
        val raw = parseSongs(response.data)
        suspendRunCatching { enrichSongsPrivilegeLite(raw) }.getOrDefault(raw)
    }.getOrDefault(emptyList())
}

internal suspend fun MusicApiRepository.artistAlbumsImpl(artistId: String, page: Int = 1, pageSize: Int = 50, sort: String = "new"): List<AlbumItem> {
    if (artistId.isBlank()) return emptyList()
    val session = accounts.context()?.session

    val gatewayAlbums = suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/kmr/v1/author/albums",
            method = "POST",
            session = session,
            body = json(
                "author_id" to artistId,
                "pagesize" to pageSize,
                "page" to page,
                "sort" to if (sort == "hot") 3 else 1,
                "category" to 1,
                "area_code" to "all"
            ),
            headers = mapOf(
                "x-router" to "openapi.kugou.com",
                "kg-tid" to "36"
            ),
            sign = true,
            includeDefaultParams = true,
            idempotent = true
        ).requireSuccess()
        parseAlbumItems(response.data)
    }.getOrNull()
    if (!gatewayAlbums.isNullOrEmpty()) return gatewayAlbums

    return suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/api/v3/singer/album",
            host = "http://mobilecdnbj.kugou.com",
            query = mapOf(
                "version" to "9108",
                "singerid" to artistId,
                "plat" to "0",
                "pagesize" to pageSize.toString(),
                "page" to page.toString()
            ),
            sign = false,
            includeDefaultParams = false
        ).requireSuccess()
        parseAlbumItems(response.data)
    }.getOrDefault(emptyList())
}

// =========================================================================
// 排行榜体系（严格对齐 MakcRe/KuGouMusicApi: rank_list.js, rank_vol.js, rank_info.js, rank_audio.js）
// - 修复此前缺少 showtype=2 及硬编码 rank_cid=0 导致榜单停留在旧快照、未能每日实时刷新的问题
// - 自动解析每个榜单当日最新期数 volid / rank_cid，并实时刷新发现页榜单卡片的前三名预览曲目
// =========================================================================

internal suspend fun MusicApiRepository.followedArtistsImpl(page: Int = 1, pageSize: Int = 50): List<FollowedArtist> {
    val ctx = accounts.context()
    if (ctx == null) return localFollowedArtistsMap.values.toList()
    if (!accounts.isCurrent(ctx)) return emptyList()

    val safePageSize = pageSize.coerceAtLeast(20)
    val pagesToFetch = if (page <= 1) (1..50) else (page..page)
    val baseList = suspendRunCatching {
        accounts.authenticated(ctx) { session ->
            val clientTime = System.currentTimeMillis() / 1000
            val pJson = KugouSigner.gson.toJson(mapOf("clienttime" to clientTime, "token" to session.token))
            val pEncrypted = suspendRunCatching { KugouSigner.rsa(pJson).uppercase() }.getOrDefault("")

            val fromV4 = mutableListOf<FollowedArtist>()
            val seenFollowKeys = HashSet<String>()
            for (curPage in pagesToFetch) {
                currentCoroutineContext().ensureActive()
                if (!accounts.isCurrent(ctx)) return@authenticated emptyList()
                val pageBatch = suspendRunCatching {
                    val response = transport.callAdvanced(
                        path = "/v4/follow_list",
                        method = "POST",
                        session = session,
                        query = mapOf("plat" to "1"),
                        body = json(
                            "merge" to 2,
                            "need_iden_type" to 1,
                            "ext_params" to "k_pic,jumptype,singerid,score",
                            "userid" to (session.userId.toLongOrNull() ?: session.userId),
                            "type" to 0,
                            "id_type" to 0,
                            "page" to curPage,
                            "pagesize" to safePageSize,
                            "p" to pEncrypted
                        ),
                        headers = mapOf("x-router" to "relationuser.kugou.com"),
                        sign = true,
                        includeDefaultParams = true,
                        idempotent = true
                    ).throwIfInvalidSession()
                    if (!accounts.isCurrent(ctx)) emptyList() else parseFollowedArtistsFromJson(response.body, ctx)
                }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrNull().orEmpty()
                if (pageBatch.isEmpty()) break
                var addedInPage = 0
                for (artistItem in pageBatch) {
                    val dedupKey = artistItem.id.ifBlank { artistItem.name }
                    if (seenFollowKeys.add(dedupKey)) {
                        fromV4.add(artistItem)
                        addedInPage++
                    }
                }
                if (addedInPage == 0 || pageBatch.size < safePageSize) break
            }
            if (!accounts.isCurrent(ctx)) return@authenticated emptyList()
            if (fromV4.isNotEmpty()) return@authenticated fromV4

            // 备用通道：若 /v4/follow_list 仍未返回，尝试从关注歌手新歌流 (/feed/v1/follownewsong_album_list, module/artist_follow_newsongs.js) 提取已关注歌手
            suspendRunCatching {
                val resp = transport.callAdvanced(
                    path = "/feed/v1/follownewsong_album_list",
                    method = "POST",
                    session = session,
                    query = mapOf("last_album_id" to "0", "page_size" to pageSize.toString(), "opt_sort" to "1"),
                    body = json("last_album_id" to 0),
                    sign = true,
                    includeDefaultParams = true,
                    idempotent = true
                ).throwIfInvalidSession()
                if (!accounts.isCurrent(ctx)) emptyList() else parseFollowedArtistsFromJson(resp.body, ctx)
            }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrDefault(emptyList())
        }
    }.getOrDefault(emptyList())
    if (!accounts.isCurrent(ctx)) return emptyList()

    // 若部分关注项只有歌手昵称与酷狗 userid，缺少真实 singerid 或头像，优先复用会话缓存并以受限 3 路并发补全（防 N+1 网络风暴）
    val enrichSemaphore = kotlinx.coroutines.sync.Semaphore(3)
    val enriched = coroutineScope {
        baseList.map { item ->
            async {
                val cached = item.id.takeIf { it.isNotBlank() && it != "0" }?.let { localFollowedArtistsMap[it] }
                if (cached != null && cached.avatarUrl.isNotBlank() && cached.songCount > 0) {
                    item.copy(
                        id = cached.id.ifBlank { item.id },
                        name = item.name.ifBlank { cached.name },
                        avatarUrl = item.avatarUrl.ifBlank { cached.avatarUrl },
                        songCount = if (item.songCount > 0) item.songCount else cached.songCount
                    )
                } else if (item.id.isNotBlank() && item.id != "0" && item.avatarUrl.isNotBlank() && item.songCount > 0) {
                    item
                } else if (item.name.isNotBlank() && item.name != "关注歌手") {
                    enrichSemaphore.withPermit {
                        val detailById = if (item.id.isNotBlank() && item.id != "0") {
                            suspendRunCatching { artistDetail(item.id) }.getOrNull()
                        } else null
                        if (detailById != null && detailById.songCount > 0) {
                            item.copy(
                                id = detailById.id.ifBlank { item.id },
                                name = detailById.name.ifBlank { item.name },
                                avatarUrl = item.avatarUrl.ifBlank { detailById.avatarUrl },
                                songCount = detailById.songCount
                            )
                        } else {
                            val searched = suspendRunCatching {
                                searchArtists(item.name, page = 1, pageSize = 2, allowSongFallback = true).firstOrNull()
                            }.getOrNull()
                            if (searched != null) {
                                item.copy(
                                    id = searched.id.ifBlank { item.id },
                                    avatarUrl = item.avatarUrl.ifBlank { searched.avatarUrl },
                                    songCount = if (item.songCount > 0) item.songCount else searched.songCount
                                )
                            } else item
                        }
                    }
                } else item
            }
        }.map { it.await() }
    }

    if (!accounts.isCurrent(ctx)) return emptyList()

    val filteredEnriched = enriched.filterNot { item ->
        locallyUnfollowedArtistIds.contains(item.id) ||
            (item.targetUserId.isNotBlank() && locallyUnfollowedArtistIds.contains(item.targetUserId))
    }
    filteredEnriched.forEach { item ->
        if (item.id.isNotBlank() && accounts.isCurrent(ctx)) {
            localFollowedArtistsMap[item.id] = item
            if (item.targetUserId.isNotBlank()) {
                artistSingerToUserMap[item.id] = item.targetUserId
                artistUserToSingerMap[item.targetUserId] = item.id
            }
        }
    }
    if (!accounts.isCurrent(ctx)) return emptyList()
    return (localFollowedArtistsMap.values + filteredEnriched)
        .filterNot { item ->
            locallyUnfollowedArtistIds.contains(item.id) ||
                (item.targetUserId.isNotBlank() && locallyUnfollowedArtistIds.contains(item.targetUserId))
        }
        .distinctBy { it.id.ifBlank { it.name } }
}

internal fun MusicApiRepository.parseFollowedArtistsFromJson(
    root: JsonObject,
    expectedContext: AccountContext? = null
): List<FollowedArtist> {
    val dataObj = root.obj("data") ?: root
    val array = listOf("lists", "list", "info", "follow_list", "authors", "singers", "data").asSequence()
        .mapNotNull { key ->
            (dataObj.arr(key) ?: root.arr(key))?.takeIf { it.size() > 0 }
        }.firstOrNull() ?: return emptyList()

    val seen = HashSet<String>()
    return array.mapNotNull { it.asSafeJsonObject() }.mapNotNull { o ->
        val ext = o.obj("ext_params") ?: o.obj("extra")
        val singerId = (o.text("singerid") ?: ext?.text("singerid")
            ?: o.text("author_id") ?: ext?.text("author_id")
            ?: o.text("singer_id") ?: o.text("AuthorID") ?: "").trim().takeIf { it != "0" }.orEmpty()
        val fallbackUserId = (o.text("target_userid") ?: o.text("userid") ?: o.text("id") ?: "").trim().takeIf { it != "0" }.orEmpty()
        val rawName = (o.text("singername") ?: o.text("author_name")
            ?: o.text("nickname") ?: o.text("username")
            ?: o.text("r_nick") ?: o.text("name")
            ?: ext?.text("singername") ?: "").trim()

        // 在 /v4/follow_list 中，仅当仍属同一账号上下文时记录 singerid 与 target_userid 双向映射，防跨账号污染
        if (singerId.isNotBlank() && fallbackUserId.isNotBlank() &&
            (expectedContext == null || accounts.isCurrent(expectedContext))
        ) {
            artistSingerToUserMap[singerId] = fallbackUserId
            artistUserToSingerMap[fallbackUserId] = singerId
        }

        val effectiveId = singerId.ifBlank { fallbackUserId }
        if (effectiveId.isBlank() && rawName.isBlank()) return@mapNotNull null
        val dedupKey = effectiveId.ifBlank { rawName }
        if (!seen.add(dedupKey)) return@mapNotNull null

        val avatarRaw = o.text("k_pic") ?: ext?.text("k_pic")
            ?: o.text("pic") ?: o.text("img")
            ?: o.text("avatar") ?: o.text("sizable_avatar") ?: o.text("imgurl")
        val fans = o.text("fanscount")?.toLongOrNull()
            ?: o.text("fans_count")?.toLongOrNull()
            ?: o.text("fansnum")?.toLongOrNull() ?: 0L
        val songCount = o.number("songcount") ?: o.number("song_count") ?: o.number("audio_count") ?: 0

        FollowedArtist(
            id = effectiveId,
            name = rawName.ifBlank { "关注歌手" },
            avatarUrl = imageUrl(avatarRaw),
            songCount = songCount,
            fansCount = fans,
            targetUserId = fallbackUserId
        )
    }
}

/**
 * 关注歌手 (严格对齐 MakcRe/KuGouMusicApi module/artist_follow.js & util/crypto.js):
 * 关键修复：
 * 1. module/artist_follow.js 使用的是 rsaEncrypt2({ clienttime, key: encrypt.key }).toUpperCase()，
 *    在 util/crypto.js 中 rsaEncrypt2 为 RSAES-PKCS1-V1_5 (即 KugouSigner.rsaPkcs1)，而非无填充的 KugouSigner.rsa！
 * 2. 同时兼容 singerid 为 Number 与 String 的 AES 载荷，并同步清除本地取关屏蔽集。
 */

internal suspend fun MusicApiRepository.followArtistImpl(artistId: String): Boolean = auth { ctx ->
    val cleanId = artistId.trim()
    val mappedSingerId = artistUserToSingerMap[cleanId] ?: cleanId
    val mappedUserId = artistSingerToUserMap[cleanId] ?: cleanId
    locallyUnfollowedArtistIds.remove(cleanId)
    locallyUnfollowedArtistIds.remove(mappedSingerId)
    locallyUnfollowedArtistIds.remove(mappedUserId)

    val targetId = mappedSingerId.toLongOrNull() ?: cleanId.toLongOrNull() ?: return@auth false
    val session = ctx.session
    val clientTime = System.currentTimeMillis() / 1000

    // 通道 1: /followservice/v3/follow_singer (对齐 MakcRe/KuGouMusicApi module/artist_follow.js: rsaEncrypt2 -> rsaPkcs1)
    val v3Pkcs1Ok = suspendRunCatching {
        val enc = KugouSigner.encrypt(KugouSigner.gson.toJson(mapOf("singerid" to targetId, "token" to session.token)))
        val pRsa = KugouSigner.rsaPkcs1(
            KugouSigner.gson.toJson(mapOf("clienttime" to clientTime, "key" to enc.key)),
            lite = true
        ).uppercase()
        val resp = transport.callAdvanced(
            path = "/followservice/v3/follow_singer",
            method = "POST",
            session = session,
            query = mapOf("clienttime" to clientTime.toString()),
            body = json(
                "plat" to 0,
                "userid" to (session.userId.toLongOrNull() ?: 0L),
                "singerid" to targetId,
                "source" to 7,
                "p" to pRsa,
                "params" to enc.ciphertext
            ),
            sign = true,
            includeDefaultParams = true
        ).throwIfInvalidSession()
        resp.status == 1 || resp.code == 0
    }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)

    if (v3Pkcs1Ok) return@auth true

    // 通道 2: 兼容标准版公钥或字符串型 singerid 的 /followservice/v3/follow_singer
    val v3FallbackOk = suspendRunCatching {
        val enc = KugouSigner.encrypt(KugouSigner.gson.toJson(mapOf("singerid" to targetId.toString(), "token" to session.token)))
        val pRsa = KugouSigner.rsaPkcs1(
            KugouSigner.gson.toJson(mapOf("clienttime" to clientTime, "key" to enc.key)),
            lite = false
        ).uppercase()
        val resp = transport.callAdvanced(
            path = "/followservice/v3/follow_singer",
            method = "POST",
            session = session,
            query = mapOf("clienttime" to clientTime.toString()),
            body = json(
                "plat" to 0,
                "userid" to (session.userId.toLongOrNull() ?: 0L),
                "singerid" to targetId,
                "source" to 7,
                "p" to pRsa,
                "params" to enc.ciphertext
            ),
            sign = true,
            includeDefaultParams = true
        ).throwIfInvalidSession()
        resp.status == 1 || resp.code == 0
    }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)

    if (v3FallbackOk) return@auth true

    // 通道 3: relationuser.kugou.com /v4/follow
    val v4Ok = suspendRunCatching {
        val pJson = KugouSigner.gson.toJson(mapOf("clienttime" to clientTime, "token" to session.token))
        val pEncrypted = KugouSigner.rsaPkcs1(pJson, lite = true).uppercase()
        val targetUserLong = mappedUserId.toLongOrNull() ?: targetId
        val response = transport.callAdvanced(
            path = "/v4/follow",
            method = "POST",
            session = session,
            query = mapOf("plat" to "1"),
            body = json(
                "userid" to (session.userId.toLongOrNull() ?: 0L),
                "target_userid" to targetUserLong,
                "singerid" to targetId,
                "type" to 1,
                "id_type" to 1,
                "source" to 13,
                "p" to pEncrypted
            ),
            headers = mapOf("x-router" to "relationuser.kugou.com"),
            sign = true,
            includeDefaultParams = true
        ).throwIfInvalidSession()
        response.status == 1 || response.code == 0
    }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)

    v4Ok
}

/**
 * 取消关注歌手 (严格对齐 MakcRe/KuGouMusicApi module/artist_unfollow.js & util/crypto.js):
 * 关键修复：
 * 1. module/artist_unfollow.js 使用的是 rsaEncrypt2({ clienttime, key: encrypt.key }).toUpperCase()，
 *    即 PKCS#1 v1.5 填充的 RSA 加密 (KugouSigner.rsaPkcs1)，此前误用裸模幂 KugouSigner.rsa 导致服务端解密 key 失败返回错误！
 * 2. 同时支持通过 singerid 与 /v4/follow_list 返回的 target_userid 双 ID 取关，并维护本地取关屏蔽集。
 */

internal suspend fun MusicApiRepository.unfollowArtistImpl(artistId: String, fallbackTargetUserId: String = ""): Boolean = auth { ctx ->
    val cleanId = artistId.trim()
    val mappedSingerId = artistUserToSingerMap[cleanId] ?: cleanId
    val mappedUserId = fallbackTargetUserId.trim().ifBlank {
        artistSingerToUserMap[cleanId]
            ?: localFollowedArtistsMap[cleanId]?.targetUserId.orEmpty()
    }

    localFollowedArtistsMap.remove(cleanId)
    localFollowedArtistsMap.remove(mappedSingerId)
    if (mappedUserId.isNotBlank()) {
        localFollowedArtistsMap.remove(mappedUserId)
    }
    locallyUnfollowedArtistIds.add(cleanId)
    if (mappedSingerId.isNotBlank()) locallyUnfollowedArtistIds.add(mappedSingerId)
    if (mappedUserId.isNotBlank()) locallyUnfollowedArtistIds.add(mappedUserId)

    val candidateSingerIds = listOf(mappedSingerId, cleanId, mappedUserId)
        .mapNotNull { it.trim().toLongOrNull() }
        .filter { it > 0L }
        .distinct()
    if (candidateSingerIds.isEmpty()) return@auth true

    val session = ctx.session
    val clientTime = System.currentTimeMillis() / 1000
    var anySuccess = false

    // 通道 1: 严格对齐 module/artist_unfollow.js (/followservice/v3/unfollow_singer + rsaPkcs1)
    for (sid in candidateSingerIds) {
        currentCoroutineContext().ensureActive()
        val okNum = suspendRunCatching {
            val enc = KugouSigner.encrypt(KugouSigner.gson.toJson(mapOf("singerid" to sid, "token" to session.token)))
            val pRsa = KugouSigner.rsaPkcs1(
                KugouSigner.gson.toJson(mapOf("clienttime" to clientTime, "key" to enc.key)),
                lite = true
            ).uppercase()
            val resp = transport.callAdvanced(
                path = "/followservice/v3/unfollow_singer",
                method = "POST",
                session = session,
                query = mapOf("clienttime" to clientTime.toString()),
                body = json(
                    "plat" to 0,
                    "userid" to (session.userId.toLongOrNull() ?: 0L),
                    "singerid" to sid,
                    "source" to 7,
                    "p" to pRsa,
                    "params" to enc.ciphertext
                ),
                sign = true,
                includeDefaultParams = true
            ).throwIfInvalidSession()
            resp.status == 1 || resp.code == 0
        }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)

        if (okNum) {
            anySuccess = true
            break
        }

        // 兼容 singerid 作为字符串传入 AES 载荷或标准版 RSA 公钥
        val okStr = suspendRunCatching {
            val enc = KugouSigner.encrypt(KugouSigner.gson.toJson(mapOf("singerid" to sid.toString(), "token" to session.token)))
            val pRsa = KugouSigner.rsaPkcs1(
                KugouSigner.gson.toJson(mapOf("clienttime" to clientTime, "key" to enc.key)),
                lite = true
            ).uppercase()
            val resp = transport.callAdvanced(
                path = "/followservice/v3/unfollow_singer",
                method = "POST",
                session = session,
                query = mapOf("clienttime" to clientTime.toString()),
                body = json(
                    "plat" to 0,
                    "userid" to (session.userId.toLongOrNull() ?: 0L),
                    "singerid" to sid,
                    "source" to 7,
                    "p" to pRsa,
                    "params" to enc.ciphertext
                ),
                sign = true,
                includeDefaultParams = true
            ).throwIfInvalidSession()
            resp.status == 1 || resp.code == 0
        }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)

        if (okStr) {
            anySuccess = true
            break
        }
    }

    // 通道 2: relationuser.kugou.com /v4/unfollow (同时尝试 rsaPkcs1 与 rsa，并覆盖 target_userid / singerid)
    if (!anySuccess) {
        val primarySid = candidateSingerIds.first()
        val primaryUid = mappedUserId.toLongOrNull() ?: primarySid
        for (usePkcs1 in listOf(true, false)) {
            currentCoroutineContext().ensureActive()
            val v4Ok = suspendRunCatching {
                val pJson = KugouSigner.gson.toJson(mapOf("clienttime" to clientTime, "token" to session.token))
                val pEncrypted = if (usePkcs1) {
                    KugouSigner.rsaPkcs1(pJson, lite = true).uppercase()
                } else {
                    KugouSigner.rsa(pJson).uppercase()
                }
                val response = transport.callAdvanced(
                    path = "/v4/unfollow",
                    method = "POST",
                    session = session,
                    query = mapOf("plat" to "1"),
                    body = json(
                        "userid" to (session.userId.toLongOrNull() ?: 0L),
                        "target_userid" to primaryUid,
                        "singerid" to primarySid,
                        "type" to 1,
                        "id_type" to if (primaryUid != primarySid) 0 else 1,
                        "source" to 13,
                        "p" to pEncrypted
                    ),
                    headers = mapOf("x-router" to "relationuser.kugou.com"),
                    sign = true,
                    includeDefaultParams = true
                ).throwIfInvalidSession()
                response.status == 1 || response.code == 0
            }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)
            if (v4Ok) {
                anySuccess = true
                break
            }
        }
    }

    anySuccess
}

    // 外部歌单已知 Song 列表直接批量导入（用于酷狗分享歌单直接转存为自建歌单）

internal fun MusicApiRepository.isValidHash(h: String?): Boolean {
    if (h.isNullOrBlank()) return false
    val clean = h.trim()
    if (clean.length != 32) return false
    if (clean.all { it == '0' }) return false
    return true
}

/**
 * 歌曲技术参数与音频详情（严格对齐当前实际播放档位或音源最高已验证档位，消除音质标签与码率/大小不匹配的矛盾）
 */

internal fun MusicApiRepository.songDetailImpl(song: Song): SongDetailInfo {
    if (song.isLocalSong) {
        val track = com.concept.music.data.vip.VipManager.localMusic.findTrackBySongId(song.id)
        val fmt = (track?.format?.ifBlank { null } ?: song.localFormat.ifBlank { "LOCAL" })
            .uppercase(java.util.Locale.ROOT)
        val srHz = track?.sampleRateHz?.takeIf { it > 0 } ?: song.sampleRateHz
        val bitDepth = track?.bitDepth?.takeIf { it > 0 } ?: song.bitDepth
        val bitrate = track?.bitrateKbps?.takeIf { it > 0 } ?: song.bitrateKbps
        val sizeBytes = track?.fileSizeBytes?.takeIf { it > 0L } ?: song.fileSizeByte
        val folderLabel = (track?.folderName?.ifBlank { null } ?: song.localFolderName)
            .ifBlank { "本地曲库" }
        val sampleRateStr = buildList {
            if (srHz > 0) add(String.format(java.util.Locale.US, "%.1f kHz", srHz / 1000.0))
            if (bitDepth > 0) add("$bitDepth bit")
        }.joinToString(" / ").ifBlank { "容器原生规格 ($fmt)" }
        val qualityDesc = when {
            song.isHiRes -> "Hi-Res 高解析度本地母带 ($fmt · $sampleRateStr)"
            song.isLossless -> "本地无损音频 ($fmt · $sampleRateStr)"
            else -> "本地音频 ($fmt${if (bitrate > 0) " · ${bitrate}kbps" else ""})"
        }
        val lyricSourceLabel = when {
            track?.manualLyricUri?.isNotBlank() == true -> "手动绑定独立歌词"
            track?.sidecarLyricUri?.isNotBlank() == true -> "同目录同名歌词"
            track?.embeddedLyric?.isNotBlank() == true -> "音频内嵌歌词"
            else -> "本地文件"
        }
        val fileSizeStr = if (sizeBytes > 0L) {
            com.concept.music.data.model.LocalMusicQueryEngine.formatBytes(sizeBytes)
        } else "未知大小"
        return SongDetailInfo(
            song = song,
            albumName = (track?.album?.ifBlank { null } ?: song.album).ifBlank { "未知专辑" },
            singerName = song.artist.ifBlank { "未知歌手" },
            publishTime = (track?.year?.ifBlank { null } ?: song.publishDate).ifBlank { "本地文件" },
            company = "本地目录 · $folderLabel（$lyricSourceLabel）",
            audioQuality = qualityDesc,
            sampleRate = sampleRateStr,
            bitRate = if (bitrate > 0) "$bitrate kbps" else "原生编码 ($fmt)",
            fileSize = fileSizeStr,
            fileHash = track?.fileName?.ifBlank { song.id } ?: song.id
        )
    }
    val cachedMeta = listOf(song.id, song.hash, song.hash128, song.hash320, song.hashFlac, song.hashHiRes)
        .map { it.trim().lowercase() }
        .firstNotNullOfOrNull { if (it.isNotBlank()) songTechMetaCache[it] else null }

    val activeQuality = song.actualPlayQuality ?: when {
        song.isHiRes && song.hashHiRes.isNotBlank() -> AudioQuality.HI_RES
        song.isLossless || song.hashFlac.isNotBlank() -> AudioQuality.LOSSLESS
        song.hash320.isNotBlank() || song.quality == "320" -> AudioQuality.HIGH
        else -> AudioQuality.STANDARD
    }

    val tierSpec = cachedMeta?.specs?.get(activeQuality)
    val effectiveDurMs = song.durationMs.takeIf { it > 0L } ?: cachedMeta?.durationMs ?: 0L

    // 严格对齐 MakcRe/KuGouMusicApi module/privilege_lite.js:
    // 优先使用 /v2/get_res_privilege/lite relate_goods 中对应档位 (level 1/2/4/5/6) 的精确字节大小或实测播放流大小
    val resolvedSizeBytes = when {
        tierSpec != null && tierSpec.sizeBytes > 0L -> tierSpec.sizeBytes
        song.actualPlayQuality == activeQuality && song.fileSizeByte > 0L -> song.fileSizeByte
        song.fileSizeByte > 0L && activeQuality == song.highestQuality -> song.fileSizeByte
        effectiveDurMs >= 15_000L -> {
            val estKbps = when (activeQuality) {
                AudioQuality.HI_RES -> 2304L
                AudioQuality.LOSSLESS -> 920L
                AudioQuality.HIGH -> 320L
                AudioQuality.STANDARD -> 128L
            }
            (effectiveDurMs * estKbps) / 8L
        }
        else -> 0L
    }

    val sizeDerivedKbps = if (resolvedSizeBytes > 0L && effectiveDurMs >= 15_000L) {
        ((resolvedSizeBytes * 8L) / effectiveDurMs).toInt()
    } else 0

    val resolvedKbps = when (activeQuality) {
        AudioQuality.HI_RES -> {
            tierSpec?.bitrateKbps?.takeIf { it in 400..6500 }
                ?: sizeDerivedKbps.takeIf { it in 400..6500 }
                ?: if (song.actualPlayQuality == AudioQuality.HI_RES && song.bitrateKbps in 400..6500) song.bitrateKbps else null
                ?: song.bitrateKbps.takeIf { it in 400..6500 }
                ?: 2304
        }
        AudioQuality.LOSSLESS -> {
            tierSpec?.bitrateKbps?.takeIf { it in 350..1850 }
                ?: sizeDerivedKbps.takeIf { it in 350..1850 }
                ?: if (song.actualPlayQuality == AudioQuality.LOSSLESS && song.bitrateKbps in 350..1850) song.bitrateKbps else null
                ?: song.bitrateKbps.takeIf { it in 350..1850 }
                ?: 920
        }
        AudioQuality.HIGH -> {
            tierSpec?.bitrateKbps?.takeIf { it in 220..400 }
                ?: if (song.actualPlayQuality == AudioQuality.HIGH && song.bitrateKbps in 220..400) song.bitrateKbps else 320
        }
        AudioQuality.STANDARD -> {
            tierSpec?.bitrateKbps?.takeIf { it in 64..200 }
                ?: if (song.actualPlayQuality == AudioQuality.STANDARD && song.bitrateKbps in 64..200) song.bitrateKbps else 128
        }
    }

    val extUpper = (tierSpec?.extName?.takeIf { it.isNotBlank() } ?: when (activeQuality) {
        AudioQuality.HI_RES, AudioQuality.LOSSLESS -> "flac"
        AudioQuality.HIGH -> "mp3"
        AudioQuality.STANDARD -> "ogg"
    }).uppercase()

    val probedSrHz = tierSpec?.sampleRateHz?.takeIf { it in 8000..384000 } ?: 0
    val probedBitDepth = tierSpec?.bitDepth?.takeIf { it in 8..32 } ?: 0

    val sampleRate = if (probedSrHz > 0) {
        val khzStr = String.format(java.util.Locale.US, "%.1f kHz", probedSrHz / 1000.0)
        val depth = if (probedBitDepth > 0) probedBitDepth else if (activeQuality == AudioQuality.HI_RES) 24 else 16
        when (activeQuality) {
            AudioQuality.HI_RES, AudioQuality.LOSSLESS -> "$khzStr / $depth bit"
            AudioQuality.HIGH, AudioQuality.STANDARD -> "$khzStr / $depth bit ($extUpper)"
        }
    } else {
        // 尚未完成流头部 STREAMINFO 探测时的初始估算：
        // 酷狗概念版 Hi-Res (level=6) 含有大量 24bit/44.1kHz 母带（未压缩 PCM 为 2116kbps，FLAC 压缩后通常在 1350~1680kbps，如 1555kbps），
        // 而 24bit/48.0kHz 压缩后通常在 1680~1950kbps；打开详情弹窗时 fetchSongDetail 会读取 FLAC STREAMINFO 前 42 字节替换为真实采样率
        when (activeQuality) {
            AudioQuality.HI_RES -> when {
                resolvedKbps >= 3200 -> "192.0 kHz / 24 bit"
                resolvedKbps >= 1950 -> "96.0 kHz / 24 bit"
                resolvedKbps >= 1680 -> "48.0 kHz / 24 bit"
                else -> "44.1 kHz / 24 bit"
            }
            AudioQuality.LOSSLESS -> if (resolvedKbps >= 1060) "48.0 kHz / 16 bit" else "44.1 kHz / 16 bit"
            AudioQuality.HIGH -> "44.1 kHz / 16 bit ($extUpper)"
            AudioQuality.STANDARD -> "44.1 kHz / 16 bit ($extUpper)"
        }
    }

    val effectiveBitDepth = if (probedBitDepth > 0) {
        probedBitDepth
    } else if (activeQuality == AudioQuality.HI_RES) {
        24
    } else {
        16
    }

    val qualityDesc = when (activeQuality) {
        AudioQuality.HI_RES -> "Hi-Res 高解析度无损 ($extUpper ${sampleRate.substringBefore(" /")} / ${effectiveBitDepth}bit)"
        AudioQuality.LOSSLESS -> "SQ 无损音质 ($extUpper ${sampleRate.substringBefore(" /")} / ${effectiveBitDepth}bit)"
        AudioQuality.HIGH -> "HQ 高品音质 (${resolvedKbps}kbps $extUpper)"
        AudioQuality.STANDARD -> "标准音质 (${resolvedKbps}kbps $extUpper)"
    }

    val fileSizeStr = if (resolvedSizeBytes > 0L) {
        String.format(java.util.Locale.getDefault(), "%.2f MB", resolvedSizeBytes / (1024.0 * 1024.0))
    } else "未知大小"

    val targetHash = (tierSpec?.hash?.takeIf { it.isNotBlank() }
        ?: song.hashForQuality(activeQuality).ifBlank { song.hash }).uppercase()

    val pubDate = song.publishDate.ifBlank {
        cachedMeta?.publishDate.orEmpty().ifBlank {
            albumPublishDateCache[song.albumId.trim()].orEmpty()
        }
    }
    val companyName = cachedMeta?.company.orEmpty().ifBlank {
        albumCompanyCache[song.albumId.trim()].orEmpty()
    }.ifBlank { "正版数字曲库" }
    val albumTitle = song.album.ifBlank { cachedMeta?.albumName.orEmpty() }.ifBlank { "单曲发行" }

    return SongDetailInfo(
        song = song,
        albumName = albumTitle,
        singerName = song.artist,
        publishTime = pubDate.ifBlank { "未知日期" },
        company = companyName,
        audioQuality = qualityDesc,
        sampleRate = sampleRate,
        bitRate = "$resolvedKbps kbps",
        fileSize = fileSizeStr,
        fileHash = targetHash
    )
}

/**
 * 异步实时补全单曲完整技术参数与唱片公司/发行时间详情
 * 对接 MakcRe/KuGouMusicApi:
 * 1. /v2/get_res_privilege/lite (module/privilege_lite.js) 获取各档位精确 filesize, bitrate, extname 与 hash
 * 2. /kmr/v2/albums (module/album.js) 与 /kmr/v2/audio (module/krm_audio.js) 获取 publish_company 与 publish_date
 */

internal suspend fun MusicApiRepository.fetchSongDetailImpl(song: Song): SongDetailInfo = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    if (song.isLocalSong) {
        return@withContext songDetail(song)
    }
    val lockedCtx = accounts.context()
    val session = lockedCtx?.session
    val enrichedSongDef = async {
        suspendRunCatching { enrichSongsPrivilegeLite(listOf(song)).firstOrNull() }.getOrNull() ?: song
    }
    // 对接 MakcRe/KuGouMusicApi module/krm_audio.js (/kmr/v2/audio, KG-TID: 238) 实时补全专辑、发行公司与发行时间
    val krmMetaDef = async {
        val entityId = song.albumAudioId.takeIf { it > 0L } ?: song.audioId.takeIf { it > 0L } ?: song.mixSongId.toLongOrNull()?.takeIf { it > 0L } ?: 0L
        if (entityId > 0L) {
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
                resp.data.arr("data")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            }.getOrNull()
        } else null
    }

    val enrichedBase = enrichedSongDef.await()
    val krmObj = krmMetaDef.await()
    val krmBase = krmObj?.obj("base")
    val krmAlbum = krmObj?.obj("album_info")
    val krmAudio = krmObj?.obj("audio_info")

    val resolvedAlbumId = enrichedBase.albumId.ifBlank {
        (krmAlbum?.text("album_id") ?: krmBase?.text("album_id") ?: "").takeIf { it != "0" }.orEmpty()
    }
    val alb = if (resolvedAlbumId.isNotBlank() && resolvedAlbumId != "0") {
        suspendRunCatching { albumDetail(resolvedAlbumId) }.getOrNull()
    } else null

    val krmAlbumName = (krmAlbum?.text("album_name") ?: krmBase?.text("album_name") ?: "").trim()
    val krmPubDate = normalizePublishDate(
        krmAlbum?.text("publish_date") ?: krmBase?.text("publish_date") ?: krmAudio?.text("publish_date")
    )
    val krmCompany = (krmAlbum?.text("publish_company") ?: krmAlbum?.text("company")
        ?: krmBase?.text("publish_company") ?: krmBase?.text("company") ?: "").trim()
    val krmDurMs = (krmAudio?.text("duration")?.toLongOrNull() ?: krmAudio?.text("timelength")?.toLongOrNull() ?: 0L).let {
        if (it in 1L until 10000L) it * 1000L else it
    }

    val finalAlbumName = enrichedBase.album.ifBlank { alb?.name.orEmpty().ifBlank { krmAlbumName } }
    val finalPubDate = enrichedBase.publishDate.ifBlank { normalizePublishDate(alb?.publishDate).ifBlank { krmPubDate } }
    val finalCompany = alb?.company.orEmpty().ifBlank { krmCompany }
    val finalDurMs = enrichedBase.durationMs.takeIf { it > 0L } ?: krmDurMs

    if (resolvedAlbumId.isNotBlank()) {
        if (finalPubDate.isNotBlank()) albumPublishDateCache[resolvedAlbumId] = finalPubDate
        if (finalCompany.isNotBlank()) albumCompanyCache[resolvedAlbumId] = finalCompany
    }
    cacheSongTechMeta(
        keys = listOf(enrichedBase.id, enrichedBase.hash, enrichedBase.hash128, enrichedBase.hash320, enrichedBase.hashFlac, enrichedBase.hashHiRes),
        meta = SongTechMeta(
            albumName = finalAlbumName,
            publishDate = finalPubDate,
            company = finalCompany,
            durationMs = finalDurMs
        )
    )

    val activeQuality = song.actualPlayQuality ?: when {
        enrichedBase.isHiRes && enrichedBase.hashHiRes.isNotBlank() -> AudioQuality.HI_RES
        enrichedBase.isLossless || enrichedBase.hashFlac.isNotBlank() -> AudioQuality.LOSSLESS
        enrichedBase.hash320.isNotBlank() || enrichedBase.quality == "320" -> AudioQuality.HIGH
        else -> AudioQuality.STANDARD
    }

    var cachedSpecs = listOf(enrichedBase.id, enrichedBase.hash, enrichedBase.hash128, enrichedBase.hash320, enrichedBase.hashFlac, enrichedBase.hashHiRes)
        .map { it.trim().lowercase() }
        .firstNotNullOfOrNull { if (it.isNotBlank()) songTechMetaCache[it]?.specs else null }
        .orEmpty()

    // 3. 实时读取音频流头部前 512 字节（FLAC STREAMINFO / OGG Vorbis / MP3 Frame Header），获取与椒盐音乐 (Salt Player) 完全一致的真实采样率与位深
    val currentTierSpec = cachedSpecs[activeQuality]
    val sameAccountScope = if (lockedCtx != null) accounts.isCurrent(lockedCtx) else accounts.context() == null
    if (sameAccountScope && (currentTierSpec == null || currentTierSpec.sampleRateHz <= 0)) {
        val streamPlayRes = suspendRunCatching {
            peekCachedPlayback(enrichedBase, activeQuality, useAccompaniment = false)
                ?: resolvePlayback(enrichedBase, activeQuality, useAccompaniment = false)
        }.getOrNull()
        if (streamPlayRes != null && streamPlayRes.url.isNotBlank()) {
            val headerInfo = probeAudioStreamHeader(streamPlayRes.url)
            if (headerInfo != null && headerInfo.sampleRateHz > 0) {
                val updatedSpec = (currentTierSpec ?: SongStreamSpec(
                    hash = streamPlayRes.resolvedHash.ifBlank { enrichedBase.hashForQuality(activeQuality).ifBlank { enrichedBase.hash } },
                    sizeBytes = streamPlayRes.fileSizeByte,
                    bitrateKbps = streamPlayRes.bitrateKbps,
                    extName = headerInfo.containerFormat.lowercase()
                )).copy(
                    sampleRateHz = headerInfo.sampleRateHz,
                    bitDepth = headerInfo.bitDepth
                )
                cacheSongTechMeta(
                    keys = listOf(enrichedBase.id, enrichedBase.hash, enrichedBase.hash128, enrichedBase.hash320, enrichedBase.hashFlac, enrichedBase.hashHiRes),
                    meta = SongTechMeta(specs = mapOf(activeQuality to updatedSpec))
                )
                cachedSpecs = listOf(enrichedBase.id, enrichedBase.hash, enrichedBase.hash128, enrichedBase.hash320, enrichedBase.hashFlac, enrichedBase.hashHiRes)
                    .map { it.trim().lowercase() }
                    .firstNotNullOfOrNull { if (it.isNotBlank()) songTechMetaCache[it]?.specs else null }
                    .orEmpty()
            }
        }
    }

    val enrichedSong = enrichedBase.let { s ->
        val playQ = song.actualPlayQuality
        if (playQ != null) {
            val matchedSpec = cachedSpecs[playQ]
            s.copy(
                actualPlayQuality = playQ,
                bitrateKbps = matchedSpec?.bitrateKbps?.takeIf { it > 0 } ?: song.bitrateKbps.takeIf { it > 0 } ?: s.bitrateKbps,
                fileSizeByte = matchedSpec?.sizeBytes?.takeIf { it > 0L } ?: song.fileSizeByte.takeIf { it > 0L } ?: s.fileSizeByte,
                album = finalAlbumName,
                albumId = resolvedAlbumId,
                publishDate = finalPubDate,
                durationMs = finalDurMs
            )
        } else {
            s.copy(
                album = finalAlbumName,
                albumId = resolvedAlbumId,
                publishDate = finalPubDate,
                durationMs = finalDurMs
            )
        }
    }
    songDetail(enrichedSong)
}
