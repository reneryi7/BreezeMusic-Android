package com.concept.music.data.kugou

import com.concept.music.data.model.Playlist
import com.concept.music.data.model.Song
import com.concept.music.data.model.stripKnownAudioFileExtension
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal val SESSION_EXPIRED_ERROR_CODES = setOf(20010, 20018)

internal fun ApiResponse.throwIfInvalidSession(): ApiResponse {
    val errCode = code
    if (errCode != null && errCode in SESSION_EXPIRED_ERROR_CODES) {
        throw ApiFailure(errCode, resolveErrorMessage(), effectiveSsaCode)
    }
    return this
}

internal fun JsonObject.throwIfInvalidSession() {
    val nested = obj("data")
    val errCode = number("error_code")
        ?: number("err_code")
        ?: number("errcode")
        ?: nested?.let { d -> d.number("error_code") ?: d.number("err_code") ?: d.number("errcode") }
    if (errCode != null && errCode in SESSION_EXPIRED_ERROR_CODES) {
        val msg = nonBlankText("error_msg")
            ?: nonBlankText("errmsg")
            ?: nonBlankText("msg")
            ?: nested?.nonBlankText("error_msg")
            ?: nested?.nonBlankText("errmsg")
            ?: "登录状态已过期或凭证待刷新，请重试"
        throw ApiFailure(errCode, msg)
    }
}

internal suspend fun MusicApiRepository.userPlaylistsImpl(): List<Playlist> = auth { ctx ->
    val reqQuery = mapOf("plat" to "1")
    val pageSize = 100
    val maxPages = 50 // 安全护栏：支持高达 5,000 个自建与收藏歌单
    var useFallbackPath = false
    val allPlaylists = mutableListOf<Playlist>()
    val seenPlaylistKeys = HashSet<String>()

    for (page in 1..maxPages) {
        currentCoroutineContext().ensureActive()
        val reqBody = json("total_ver" to 979, "type" to 2, "page" to page, "pagesize" to pageSize)
        val response = if (!useFallbackPath) {
            val primaryAttempt = suspendRunCatching {
                transport.call(
                    "/v7/get_all_list",
                    ctx.session,
                    method = "POST",
                    query = reqQuery,
                    body = reqBody,
                    headers = mapOf("x-router" to "cloudlist.service.kugou.com"),
                    idempotent = true
                )
            }
            primaryAttempt.exceptionOrNull()?.let { ex ->
                if (ex is ApiFailure && ex.invalidSession) throw ex
            }
            val primaryResp = primaryAttempt.getOrNull()
            primaryResp?.throwIfInvalidSession()
            if (primaryResp != null && primaryResp.success) {
                primaryResp
            } else {
                val fallbackResp = suspendRunCatching {
                    transport.call(
                        "/cloudlist.service/v7/get_all_list",
                        ctx.session,
                        method = "POST",
                        query = reqQuery,
                        body = reqBody,
                        idempotent = true
                    )
                }.onFailure { ex ->
                    if (ex is ApiFailure && ex.invalidSession) throw ex
                }.getOrNull()
                fallbackResp?.throwIfInvalidSession()
                when {
                    fallbackResp != null && fallbackResp.success -> {
                        useFallbackPath = true
                        fallbackResp
                    }
                    page > 1 -> break
                    primaryResp != null -> primaryResp.requireSuccess()
                    fallbackResp != null -> fallbackResp.requireSuccess()
                    else -> throw (primaryAttempt.exceptionOrNull() ?: java.io.IOException("歌单列表请求失败，请检查网络后重试"))
                }
            }
        } else {
            val fallbackResp = suspendRunCatching {
                transport.call(
                    "/cloudlist.service/v7/get_all_list",
                    ctx.session,
                    method = "POST",
                    query = reqQuery,
                    body = reqBody,
                    idempotent = true
                )
            }.onFailure { ex ->
                if (ex is ApiFailure && ex.invalidSession) throw ex
            }.getOrNull()
            fallbackResp?.throwIfInvalidSession()
            if (fallbackResp != null && fallbackResp.success) {
                fallbackResp
            } else {
                break
            }
        }

        val topTotalVer = response.data.text("total_ver")?.toLongOrNull()
            ?: response.body.text("total_ver")?.toLongOrNull()
            ?: 0L
        val rawInfoObjects = response.data.objects("info")
        if (rawInfoObjects.isEmpty()) break

        var addedInPage = 0
        rawInfoObjects.filterNot { item -> item.number("is_def") == 1 || (item.text("name") ?: item.text("listname")).orEmpty().trim() == "默认收藏" }.forEach { item ->
            val name = item.text("name") ?: item.text("listname") ?: "未命名歌单"
            val listId = item.text("listid")?.toLongOrNull() ?: 0L
            val listCreateUserid = item.text("list_create_userid") ?: ""
            val listCreateListid = item.text("list_create_listid") ?: ""
            val rawListCreateGid = item.text("list_create_gid") ?: ""
            val listCreateGid = if (rawListCreateGid.startsWith("gcid_", ignoreCase = true)) {
                com.concept.music.data.share.KugouShareLinkParser.decodeKugouGcidToCollectionId(rawListCreateGid)
                    .ifBlank { rawListCreateGid }
            } else {
                rawListCreateGid
            }
            val isDefault = item.number("is_def") == 2 || name == "我喜欢"
            val isFav = item.text("type") == "1"
            val global = if (isFav && listCreateGid.startsWith("collection_", ignoreCase = true)) {
                listCreateGid
            } else {
                (item.text("global_collection_id") ?: "").ifBlank { listCreateGid }
            }
            val rawPic = item.text("pic") ?: item.text("cover")
            val resolvedCoverUrl = imageUrl(rawPic)
            val isExplicitCustomCover = !rawPic.isNullOrBlank() && (
                item.number("is_custom_pic") == 1 ||
                    item.number("custom_pic") == 1 ||
                    Playlist.isCustomPlaylistCoverUrl(rawPic) ||
                    Playlist.isCustomPlaylistCoverUrl(resolvedCoverUrl)
                )
            val basePl = Playlist(
                id = global.ifBlank { listCreateListid.ifBlank { listId.toString() } },
                title = name,
                coverUrl = resolvedCoverUrl,
                trackCount = item.number("count") ?: 0,
                isCreatedByMe = !isFav,
                isFavorite = isFav,
                isLiked = isDefault,
                listId = listId,
                globalCollectionId = global,
                totalVersion = item.text("total_ver")?.toLongOrNull()?.takeIf { it > 0L } ?: topTotalVer,
                listCreateUserid = listCreateUserid,
                listCreateListid = listCreateListid,
                listCreateGid = listCreateGid,
                hasCustomCover = isExplicitCustomCover
            )
            val resolvedPl = if (!isFav) {
                basePl
            } else {
                val cachedMeta = peekCollectedPlaylistMeta(basePl)
                val merged = if (cachedMeta != null) {
                    basePl.copy(
                        coverUrl = basePl.coverUrl.ifBlank { cachedMeta.coverUrl },
                        trackCount = if (basePl.trackCount > 0) basePl.trackCount else cachedMeta.trackCount,
                        playCount = basePl.playCount.ifBlank { cachedMeta.playCount },
                        description = basePl.description.ifBlank { cachedMeta.description },
                        creatorName = basePl.creatorName.ifBlank { cachedMeta.creatorName },
                        globalCollectionId = basePl.globalCollectionId.ifBlank { cachedMeta.globalCollectionId },
                        listCreateGid = basePl.listCreateGid.ifBlank { cachedMeta.listCreateGid },
                        listCreateListid = basePl.listCreateListid.ifBlank { cachedMeta.listCreateListid },
                        listCreateUserid = basePl.listCreateUserid.ifBlank { cachedMeta.listCreateUserid },
                        specialId = basePl.specialId.ifBlank { cachedMeta.specialId }
                    )
                } else {
                    basePl
                }
                cacheCollectedPlaylistMeta(merged)
                merged
            }
            val dedupKey = if (resolvedPl.listId > 0L) "lid_${resolvedPl.listId}" else "id_${resolvedPl.id}"
            if (seenPlaylistKeys.add(dedupKey)) {
                allPlaylists.add(resolvedPl)
                addedInPage++
            }
        }
        if (rawInfoObjects.size < pageSize || addedInPage == 0) break
    }
    allPlaylists
}

// 新建歌单 (对齐 MakcRe/KuGouMusicApi module/playlist_add.js，支持双路由网关云同步)

internal suspend fun MusicApiRepository.createPlaylistImpl(name: String): Boolean = auth { ctx ->
    val session = ctx.session
    val clientTime = System.currentTimeMillis() / 1000
    val body = JsonObject().apply {
        addProperty("userid", session.userId.toLongOrNull() ?: 0L)
        addProperty("token", session.token)
        addProperty("total_ver", 0)
        addProperty("name", name)
        addProperty("type", 0)
        addProperty("source", 1)
        addProperty("is_pri", 0)
        addProperty("list_create_userid", session.userId.toLongOrNull() ?: 0L)
        addProperty("list_create_listid", 0)
        addProperty("list_create_gid", "")
        addProperty("from_shupinmv", 0)
    }
    val query = mapOf(
        "last_time" to clientTime.toString(),
        "last_area" to "gztx",
        "userid" to session.userId,
        "token" to session.token
    )
    val primaryOk = suspendRunCatching {
        val response = transport.call(
            path = "/cloudlist.service/v5/add_list",
            session = session,
            query = query,
            body = body,
            method = "POST"
        ).throwIfInvalidSession()
        response.status == 1 || response.code == 0
    }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)
    if (primaryOk) return@auth true

    suspendRunCatching {
        val response = transport.call(
            path = "/v5/add_list",
            session = session,
            query = query,
            body = body,
            headers = mapOf("x-router" to "cloudlist.service.kugou.com"),
            method = "POST"
        ).throwIfInvalidSession()
        response.status == 1 || response.code == 0
    }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)
}

// 收藏歌单 (对齐 MakcRe/KuGouMusicApi module/playlist_add.js，补齐 source_listid/gid 并支持双路由云端同步)

internal suspend fun MusicApiRepository.collectPlaylistImpl(playlist: Playlist): Boolean = auth { ctx ->
    val session = ctx.session
    val clientTime = System.currentTimeMillis() / 1000
    cacheCollectedPlaylistMeta(playlist.copy(isFavorite = true, isCreatedByMe = false))
    var authorUid = playlist.listCreateUserid.ifBlank { "0" }
    var authorListId = playlist.listCreateListid.ifBlank { "0" }
    var gid = playlist.globalCollectionId.ifBlank { playlist.listCreateGid.ifBlank { playlist.id } }
    if (!gid.contains("_") && gid.all { it.isDigit() }) {
        suspendRunCatching {
            playlistInfo(gid)?.let { resolved ->
                if (resolved.globalCollectionId.isNotBlank()) gid = resolved.globalCollectionId
                if (resolved.listCreateUserid.isNotBlank()) authorUid = resolved.listCreateUserid
                if (resolved.listCreateListid.isNotBlank()) authorListId = resolved.listCreateListid
                cacheCollectedPlaylistMeta(
                    playlist.copy(
                        isFavorite = true,
                        isCreatedByMe = false,
                        globalCollectionId = gid,
                        listCreateGid = gid,
                        listCreateUserid = authorUid,
                        listCreateListid = authorListId,
                        coverUrl = playlist.coverUrl.ifBlank { resolved.coverUrl },
                        trackCount = if (playlist.trackCount > 0) playlist.trackCount else resolved.trackCount,
                        creatorName = playlist.creatorName.ifBlank { resolved.creatorName },
                        description = playlist.description.ifBlank { resolved.description }
                    )
                )
            }
        }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }
    }
    if ((authorUid == "0" || authorListId == "0") && gid.contains("_")) {
        val parts = gid.split("_")
        if (parts.size >= 4) {
            authorUid = parts[2]
            authorListId = parts[3]
        }
    }
    val body = JsonObject().apply {
        addProperty("userid", session.userId.toLongOrNull() ?: 0L)
        addProperty("token", session.token)
        addProperty("total_ver", 0)
        addProperty("name", playlist.title)
        addProperty("type", 1)
        addProperty("source", 1)
        addProperty("is_pri", 0)
        addProperty("list_create_userid", authorUid.toLongOrNull() ?: 0L)
        addProperty("list_create_listid", authorListId.toLongOrNull() ?: 0L)
        addProperty("list_create_gid", gid)
        addProperty("from_shupinmv", 0)
    }
    val query = mapOf(
        "last_time" to clientTime.toString(),
        "last_area" to "gztx",
        "userid" to session.userId,
        "token" to session.token
    )
    var assignedListId = 0L
    val primaryOk = suspendRunCatching {
        val response = transport.call(
            path = "/cloudlist.service/v5/add_list",
            session = session,
            query = query,
            body = body,
            method = "POST"
        ).throwIfInvalidSession()
        assignedListId = response.data.text("listid")?.toLongOrNull()
            ?: response.data.obj("info")?.text("listid")?.toLongOrNull()
            ?: 0L
        response.status == 1 || response.code == 0
    }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)
    if (primaryOk) {
        cacheCollectedPlaylistMeta(
            playlist.copy(
                isFavorite = true,
                isCreatedByMe = false,
                listId = if (assignedListId > 0L) assignedListId else playlist.listId,
                globalCollectionId = gid,
                listCreateGid = gid,
                listCreateUserid = authorUid,
                listCreateListid = authorListId
            )
        )
        return@auth true
    }

    val fallbackOk = suspendRunCatching {
        val response = transport.call(
            path = "/v5/add_list",
            session = session,
            query = query,
            body = body,
            headers = mapOf("x-router" to "cloudlist.service.kugou.com"),
            method = "POST"
        ).throwIfInvalidSession()
        assignedListId = response.data.text("listid")?.toLongOrNull()
            ?: response.data.obj("info")?.text("listid")?.toLongOrNull()
            ?: assignedListId
        response.status == 1 || response.code == 0
    }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)
    if (fallbackOk) {
        cacheCollectedPlaylistMeta(
            playlist.copy(
                isFavorite = true,
                isCreatedByMe = false,
                listId = if (assignedListId > 0L) assignedListId else playlist.listId,
                globalCollectionId = gid,
                listCreateGid = gid,
                listCreateUserid = authorUid,
                listCreateListid = authorListId
            )
        )
    }
    fallbackOk
}

// 取消收藏或删除自建歌单

internal suspend fun MusicApiRepository.deleteOrUncollectPlaylistImpl(playlist: Playlist): Boolean = auth { ctx ->
    if (playlist.isPureLocalPlaylist) return@auth false
    val session = ctx.session
    var resolvedListId = playlist.listId.takeIf { it > 0L }
        ?: peekCollectedPlaylistMeta(playlist)?.listId?.takeIf { it > 0L }
        ?: 0L
    if (resolvedListId <= 0L && !playlist.isCreatedByMe) {
        // 取消收藏外部歌单时，若当前对象仅持有 specialId 或 global_collection_id，自动从云端歌单列表反查用户专属的 listId
        val cloudLists = suspendRunCatching { userPlaylists() }
            .onFailure { if (it is ApiFailure && it.invalidSession) throw it }
            .getOrDefault(emptyList())
        val matchedCloud = cloudLists.firstOrNull { cloudPl ->
            cloudPl.isFavorite && cloudPl.isSamePlaylistAs(playlist)
        }
        if (matchedCloud != null && matchedCloud.listId > 0L) {
            resolvedListId = matchedCloud.listId
        }
    }
    val listId = resolvedListId.takeIf { it > 0L }
        ?: playlist.listCreateListid.toLongOrNull()
        ?: playlist.id.toLongOrNull()
        ?: 0L
    val ptype = if (playlist.isCreatedByMe) 0 else 1
    val clientTime = System.currentTimeMillis() / 1000

    val dataMap = JsonObject().apply {
        addProperty("listid", listId)
        addProperty("total_ver", 0)
        addProperty("type", ptype)
        addProperty("userid", session.userId.toLongOrNull() ?: 0L)
        addProperty("token", session.token)
    }

    val (aesKey, aesCipher) = KugouSigner.playlistAesEncrypt(KugouSigner.gson.toJson(dataMap))
    val pInner = KugouSigner.gson.toJson(mapOf(
        "aes" to aesKey,
        "uid" to (session.userId.toLongOrNull() ?: 0L),
        "token" to session.token
    ))
    val isLite = KugouSigner.APP_ID == 3116
    val p = KugouSigner.rsaPkcs1(pInner, lite = isLite)
    val key = KugouSigner.md5("${KugouSigner.APP_ID}LnT6xpN3khm36zse0QzvmgTZ3waWdRSA11440$clientTime")

    val query = mapOf(
        "clienttime" to clientTime.toString(),
        "key" to key,
        "last_area" to "gztx",
        "clientver" to "11440",
        "appid" to "3116",
        "last_time" to clientTime.toString(),
        "p" to p
    )

    val headers = mapOf("x-router" to "cloudlist.service.kugou.com")
    val rawBytes = suspendRunCatching {
        transport.requestRawBytes(
            path = "/v2/delete_list",
            session = session,
            query = query,
            rawBody = aesCipher,
            headers = headers,
            method = "POST"
        )
    }.onFailure { if (it is ApiFailure) throw it }.getOrNull()

    if (rawBytes != null && rawBytes.isNotEmpty()) {
        val json = decodeEncryptedJsonResponse(rawBytes, aesKey)
        json?.throwIfInvalidSession()
        val errCode = json?.number("err_code") ?: json?.number("error_code") ?: json?.number("errcode") ?: 0
        return@auth json != null && json.number("status") == 1 && errCode == 0
    }
    false
}

// 向歌单添加歌曲 (对齐 MakcRe/KuGouMusicApi module/playlist_tracks_add.js，补齐歌手-歌名标准格式与双路由同步)

internal suspend fun MusicApiRepository.addSongToPlaylistImpl(playlistId: Long, song: Song): Boolean = auth { ctx ->
    if (playlistId <= 0L || song.isLocalSong) return@auth false
    val session = ctx.session
    val clientTime = System.currentTimeMillis() / 1000
    val query = mapOf(
        "last_time" to clientTime.toString(),
        "last_area" to "gztx",
        "userid" to session.userId,
        "token" to session.token
    )
    val cleanTitle = stripKnownAudioFileExtension(song.title)
    val fullTrackName = if (song.artist.isNotBlank() && song.artist != "未知歌手" && !cleanTitle.contains(" - ")) {
        "${song.artist} - $cleanTitle"
    } else {
        cleanTitle
    }
    val mixId = song.albumAudioId.takeIf { it > 0L } ?: song.audioId.takeIf { it > 0L } ?: song.mixSongId.toLongOrNull()?.takeIf { it > 0L } ?: song.id.toLongOrNull() ?: 0L
    val primaryHash = song.hash128.ifBlank { song.hash }.uppercase()
    val songItem = JsonObject().apply {
        addProperty("number", 1)
        addProperty("name", fullTrackName)
        addProperty("hash", primaryHash)
        addProperty("size", song.fileSizeByte.coerceAtLeast(0L))
        addProperty("sort", 0)
        addProperty("timelen", (song.durationMs / 1000).coerceAtLeast(0L))
        addProperty("bitrate", song.bitrateKbps.takeIf { it > 0 } ?: 128)
        addProperty("album_id", song.albumId.toLongOrNull() ?: 0L)
        addProperty("mixsongid", mixId)
    }
    val dataArr = JsonArray().apply { add(songItem) }
    val body = JsonObject().apply {
        addProperty("listid", playlistId)
        addProperty("userid", session.userId.toLongOrNull() ?: 0L)
        addProperty("token", session.token)
        addProperty("list_ver", 0)
        addProperty("type", 0)
        addProperty("slow_upload", 1)
        addProperty("scene", "false;null")
        add("data", dataArr)
    }
    val primaryOk = suspendRunCatching {
        val response = transport.call(
            path = "/cloudlist.service/v6/add_song",
            session = session,
            query = query,
            body = body,
            method = "POST"
        ).throwIfInvalidSession()
        response.status == 1 || response.code == 0
    }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)
    if (primaryOk) return@auth true

    suspendRunCatching {
        val response = transport.call(
            path = "/v6/add_song",
            session = session,
            query = query,
            body = body,
            headers = mapOf("x-router" to "cloudlist.service.kugou.com"),
            method = "POST"
        ).throwIfInvalidSession()
        response.status == 1 || response.code == 0
    }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)
}

// 批量向歌单添加歌曲 (对齐 MakcRe/KuGouMusicApi module/playlist_tracks_add.js，单次请求批量提交曲目数组)

internal suspend fun MusicApiRepository.addSongsToPlaylistBatchImpl(playlistId: Long, songs: List<Song>): Int = auth { ctx ->
    val cloudSongs = songs.filterNot { it.isLocalSong }
    if (playlistId <= 0L || cloudSongs.isEmpty()) return@auth 0
    val session = ctx.session
    val clientTime = System.currentTimeMillis() / 1000
    val query = mapOf(
        "last_time" to clientTime.toString(),
        "last_area" to "gztx",
        "userid" to session.userId,
        "token" to session.token
    )
    val dataArr = JsonArray()
    cloudSongs.forEachIndexed { idx, song ->
        val cleanTitle = stripKnownAudioFileExtension(song.title)
        val fullTrackName = if (song.artist.isNotBlank() && song.artist != "未知歌手" && !cleanTitle.contains(" - ")) {
            "${song.artist} - $cleanTitle"
        } else {
            cleanTitle
        }
        val mixId = song.albumAudioId.takeIf { it > 0L } ?: song.audioId.takeIf { it > 0L } ?: song.mixSongId.toLongOrNull()?.takeIf { it > 0L } ?: song.id.toLongOrNull() ?: 0L
        val primaryHash = song.hash128.ifBlank { song.hash }.uppercase()
        val songItem = JsonObject().apply {
            addProperty("number", idx + 1)
            addProperty("name", fullTrackName)
            addProperty("hash", primaryHash)
            addProperty("size", song.fileSizeByte.coerceAtLeast(0L))
            addProperty("sort", 0)
            addProperty("timelen", (song.durationMs / 1000).coerceAtLeast(0L))
            addProperty("bitrate", song.bitrateKbps.takeIf { it > 0 } ?: 128)
            addProperty("album_id", song.albumId.toLongOrNull() ?: 0L)
            addProperty("mixsongid", mixId)
        }
        dataArr.add(songItem)
    }
    val body = JsonObject().apply {
        addProperty("listid", playlistId)
        addProperty("userid", session.userId.toLongOrNull() ?: 0L)
        addProperty("token", session.token)
        addProperty("list_ver", 0)
        addProperty("type", 0)
        addProperty("slow_upload", 1)
        addProperty("scene", "false;null")
        add("data", dataArr)
    }
    val primaryOk = suspendRunCatching {
        val response = transport.call(
            path = "/cloudlist.service/v6/add_song",
            session = session,
            query = query,
            body = body,
            method = "POST"
        ).throwIfInvalidSession()
        response.status == 1 || response.code == 0
    }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)
    if (primaryOk) return@auth cloudSongs.size

    val fallbackOk = suspendRunCatching {
        val response = transport.call(
            path = "/v6/add_song",
            session = session,
            query = query,
            body = body,
            headers = mapOf("x-router" to "cloudlist.service.kugou.com"),
            method = "POST"
        ).throwIfInvalidSession()
        response.status == 1 || response.code == 0
    }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)
    if (fallbackOk) cloudSongs.size else 0
}

// 从歌单删除歌曲 (对齐 MakcRe/KuGouMusicApi module/playlist_tracks_del.js，当 fileId 为 0 时自动解析云端真实 fileid)

internal suspend fun MusicApiRepository.removeSongFromPlaylistImpl(playlistId: Long, song: Song): Boolean = auth { ctx ->
    if (playlistId <= 0L || song.isLocalSong) return@auth false
    val session = ctx.session
    val clientTime = System.currentTimeMillis() / 1000
    val query = mapOf(
        "last_time" to clientTime.toString(),
        "last_area" to "gztx",
        "userid" to session.userId,
        "token" to session.token
    )
    var resolvedFileId = song.fileId
    if (resolvedFileId <= 0L) {
        suspendRunCatching {
            val targetPl = userPlaylists().firstOrNull { it.listId == playlistId }
            if (targetPl != null) {
                val tracks = fetchPlaylistSongsAll(targetPl.globalCollectionId.ifBlank { targetPl.id }, session)
                val matched = tracks.firstOrNull { t ->
                    (t.hash.isNotBlank() && t.hash.equals(song.hash, ignoreCase = true)) ||
                        (t.albumAudioId > 0L && t.albumAudioId == song.albumAudioId) ||
                        (t.id.isNotBlank() && t.id == song.id)
                }
                if (matched != null && matched.fileId > 0L) {
                    resolvedFileId = matched.fileId
                }
            }
        }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }
    }
    val songItem = JsonObject().apply {
        addProperty("fileid", resolvedFileId)
        if (song.hash.isNotBlank()) {
            addProperty("hash", song.hash.uppercase())
        }
        val mixId = song.albumAudioId.takeIf { it > 0L } ?: song.audioId.takeIf { it > 0L } ?: song.mixSongId.toLongOrNull()?.takeIf { it > 0L } ?: 0L
        if (mixId > 0L) {
            addProperty("mixsongid", mixId)
        }
    }
    val dataArr = JsonArray().apply { add(songItem) }
    val body = JsonObject().apply {
        addProperty("listid", playlistId)
        addProperty("userid", session.userId.toLongOrNull() ?: 0L)
        addProperty("token", session.token)
        addProperty("type", 0)
        addProperty("list_ver", 0)
        add("data", dataArr)
    }
    val primaryOk = suspendRunCatching {
        val response = transport.call(
            path = "/cloudlist.service/v4/delete_songs",
            session = session,
            query = query,
            body = body,
            method = "POST"
        ).throwIfInvalidSession()
        response.status == 1 || response.code == 0
    }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)
    if (primaryOk) return@auth true

    suspendRunCatching {
        val response = transport.call(
            path = "/v4/delete_songs",
            session = session,
            query = query,
            body = body,
            headers = mapOf("x-router" to "cloudlist.service.kugou.com"),
            method = "POST"
        ).throwIfInvalidSession()
        response.status == 1 || response.code == 0
    }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)
}

/**
 * 从自建歌单批量移除多首歌曲（对齐 MakcRe/KuGouMusicApi module/playlist_tracks_del.js，一次请求提交全部 fileid）
 */

internal suspend fun MusicApiRepository.removeSongsFromPlaylistBatchImpl(playlistId: Long, songs: List<Song>): Boolean = auth { ctx ->
    val cloudSongs = songs.filterNot { it.isLocalSong }
    if (playlistId <= 0L || cloudSongs.isEmpty()) return@auth false
    val session = ctx.session
    val clientTime = System.currentTimeMillis() / 1000
    val query = mapOf(
        "last_time" to clientTime.toString(),
        "last_area" to "gztx",
        "userid" to session.userId,
        "token" to session.token
    )

    // 若存在 fileId 缺失曲目，仅拉取一次歌单完整曲目表批量补齐 fileid
    var remoteTracks: List<Song>? = null
    if (cloudSongs.any { it.fileId <= 0L }) {
        remoteTracks = suspendRunCatching {
            val targetPl = userPlaylists().firstOrNull { it.listId == playlistId }
            if (targetPl != null) {
                fetchPlaylistSongsAll(targetPl.globalCollectionId.ifBlank { targetPl.id }, session)
            } else null
        }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrNull()
    }

    val remoteByHash = HashMap<String, Song>()
    val remoteByAlbumAudioId = HashMap<Long, Song>()
    val remoteById = HashMap<String, Song>()
    if (!remoteTracks.isNullOrEmpty()) {
        for (t in remoteTracks) {
            if (t.fileId <= 0L) continue
            if (t.hash.isNotBlank()) remoteByHash.putIfAbsent(t.hash.lowercase(), t)
            if (t.albumAudioId > 0L) remoteByAlbumAudioId.putIfAbsent(t.albumAudioId, t)
            if (t.id.isNotBlank()) remoteById.putIfAbsent(t.id, t)
        }
    }

    val dataArr = JsonArray()
    val seenKeys = HashSet<String>(cloudSongs.size * 2)
    cloudSongs.forEach { song ->
        var resolvedFileId = song.fileId
        if (resolvedFileId <= 0L && !remoteTracks.isNullOrEmpty()) {
            val matched = (song.hash.takeIf { it.isNotBlank() }?.let { remoteByHash[it.lowercase()] })
                ?: (song.albumAudioId.takeIf { it > 0L }?.let { remoteByAlbumAudioId[it] })
                ?: (song.id.takeIf { it.isNotBlank() }?.let { remoteById[it] })
            if (matched != null && matched.fileId > 0L) {
                resolvedFileId = matched.fileId
            }
        }
        val dedup = if (resolvedFileId > 0L) "f:$resolvedFileId" else "h:${song.hash.lowercase()}|${song.id}"
        if (!seenKeys.add(dedup)) return@forEach
        val songItem = JsonObject().apply {
            addProperty("fileid", resolvedFileId)
            if (song.hash.isNotBlank()) {
                addProperty("hash", song.hash.uppercase())
            }
            val mixId = song.albumAudioId.takeIf { it > 0L }
                ?: song.audioId.takeIf { it > 0L }
                ?: song.mixSongId.toLongOrNull()?.takeIf { it > 0L }
                ?: 0L
            if (mixId > 0L) {
                addProperty("mixsongid", mixId)
            }
        }
        dataArr.add(songItem)
    }
    if (dataArr.size() == 0) return@auth false

    val body = JsonObject().apply {
        addProperty("listid", playlistId)
        addProperty("userid", session.userId.toLongOrNull() ?: 0L)
        addProperty("token", session.token)
        addProperty("type", 0)
        addProperty("list_ver", 0)
        add("data", dataArr)
    }
    val primaryOk = suspendRunCatching {
        val response = transport.call(
            path = "/cloudlist.service/v4/delete_songs",
            session = session,
            query = query,
            body = body,
            method = "POST"
        ).throwIfInvalidSession()
        response.status == 1 || response.code == 0
    }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)
    if (primaryOk) return@auth true

    suspendRunCatching {
        val response = transport.call(
            path = "/v4/delete_songs",
            session = session,
            query = query,
            body = body,
            headers = mapOf("x-router" to "cloudlist.service.kugou.com"),
            method = "POST"
        ).throwIfInvalidSession()
        response.status == 1 || response.code == 0
    }.onFailure { if (it is ApiFailure) throw it }.getOrDefault(false)
}

internal suspend fun MusicApiRepository.playlistSongsImpl(
    playlist: Playlist,
    onProgress: ((List<Song>) -> Unit)? = null
): List<Song> = auth { ctx ->
    if (playlist.isFavorite || !playlist.isCreatedByMe) {
        cacheCollectedPlaylistMeta(playlist)
    }
    val collectionId = if (playlist.isFavorite && playlist.listCreateGid.startsWith("collection_", ignoreCase = true)) {
        playlist.listCreateGid
    } else {
        playlist.globalCollectionId.ifBlank { playlist.listCreateGid.ifBlank { playlist.id } }
    }
    val list = fetchPlaylistSongsAll(
        collectionId = collectionId,
        session = ctx.session,
        onProgress = onProgress,
        specialIdHint = playlist.specialId
    )
    if (playlist.isLiked || playlist.title.contains("喜欢")) {
        recordUserTasteSeeds(list.take(80))
    }
    list
}

internal suspend fun MusicApiRepository.fetchPlaylistSongsAllImpl(
    collectionId: String,
    session: KugouSession? = accounts.context()?.session,
    onProgress: ((List<Song>) -> Unit)? = null,
    specialIdHint: String = "",
    maxPages: Int = 100
): List<Song> {
    if (collectionId.isBlank()) return emptyList()

    // 若传入的是纯数字 specialid，先尝试通过 playlistInfo 解析其 global_collection_id
    var effectiveGid = collectionId
    if (collectionId.all { it.isDigit() }) {
        val resolvedGid = suspendRunCatching { playlistInfo(collectionId)?.globalCollectionId }.getOrNull()
        if (!resolvedGid.isNullOrBlank()) {
            effectiveGid = resolvedGid
        }
    }

    // 若该歌单是当前登录用户自建私有歌单（collection_3_{uid}_{listid}_...），优先走权威云端 /v4/get_list_all_file_v3：
    // 1. 实时反映刚保存的自定义排序与曲目增删（绕过公共 pubsongs CDN 缓存延迟）；
    // 2. 每首歌曲直接携带真实 fileId，支持页内无缝拖拽重排。
    if (session != null && effectiveGid.startsWith("collection_3_", ignoreCase = true)) {
        val parts = effectiveGid.split("_")
        val ownerUid = parts.getOrNull(2)?.trim().orEmpty()
        val embeddedListId = parts.getOrNull(3)?.trim()?.toLongOrNull() ?: 0L
        if (ownerUid == session.userId && embeddedListId > 0L) {
            val (_, cloudTracks) = suspendRunCatching {
                fetchCloudPlaylistTracksWithVer(
                    listId = embeddedListId,
                    type = 0,
                    sessionOverride = session,
                    onProgress = onProgress
                )
            }.getOrDefault(0L to emptyList())
            if (cloudTracks.isNotEmpty()) {
                return cloudTracks
            }
        }
    }

    val allSongs = mutableListOf<Song>()
    val seenKeys = mutableSetOf<String>()
    var beginIdx = 0
    val pageSize = 200
    var pageCount = 0
    var expectedTotal = 0
    val pageLimit = maxPages.coerceIn(1, 100)

    suspend fun fetchRawPlaylistPage(offset: Int): Pair<List<Song>, Int>? {
        val response = suspendRunCatching {
            transport.call(
                "/pubsongs/v2/get_other_list_file_nofilt",
                session,
                query = mapOf(
                    "area_code" to "1",
                    "begin_idx" to offset.toString(),
                    "plat" to "1",
                    "type" to "1",
                    "mode" to "1",
                    "personal_switch" to "1",
                    "pagesize" to pageSize.toString(),
                    "global_collection_id" to effectiveGid
                )
            ).requireSuccess()
        }.getOrNull() ?: return null
        val dataObj = response.data.obj("data") ?: response.data
        val total = dataObj.number("total") ?: dataObj.number("count")
            ?: response.data.number("total") ?: response.data.number("count") ?: 0
        return parseSongs(response.data) to total
    }

    // 第 1 页先行拉取：1 次 RTT 立即吐出首屏 200 首并拿到 expectedTotal
    val firstPageResult = fetchRawPlaylistPage(0)
    if (firstPageResult != null && firstPageResult.first.isNotEmpty()) {
        val rawFirst = firstPageResult.first
        expectedTotal = firstPageResult.second
        if (onProgress != null) {
            val previewFirstPage = rawFirst.distinctBy { it.hash.ifBlank { it.id }.lowercase() }
            if (previewFirstPage.isNotEmpty()) {
                onProgress.invoke(previewFirstPage)
            }
        }
        val enrichedFirst = suspendRunCatching { enrichSongsPrivilegeLite(rawFirst) }.getOrDefault(rawFirst)
        var addedFirst = 0
        for (song in enrichedFirst) {
            if (seenKeys.add(song.hash.ifBlank { song.id }.lowercase())) {
                allSongs.add(song)
                addedFirst++
            }
        }
        pageCount = 1
        beginIdx = pageSize
        if (addedFirst > 0) {
            onProgress?.invoke(allSongs.toList())
        }

        val needMorePages = addedFirst > 0 && pageCount < pageLimit &&
            (if (expectedTotal > 0) allSongs.size < expectedTotal else rawFirst.size >= 30)

        if (needMorePages && expectedTotal > pageSize) {
            // 已知总曲目数：对后续页按每组 3 页有界并行拉取 + 并行补全音质元数据，大歌单加载提速 2.5~3 倍
            val totalPagesNeeded = ((expectedTotal + pageSize - 1) / pageSize).coerceAtMost(pageLimit)
            val remainingOffsets = (1 until totalPagesNeeded).map { it * pageSize }
            for (offsetGroup in remainingOffsets.chunked(3)) {
                currentCoroutineContext().ensureActive()
                val enrichedBatches = coroutineScope {
                    offsetGroup.map { offset ->
                        async {
                            val pagePair = fetchRawPlaylistPage(offset) ?: return@async emptyList<Song>()
                            if (pagePair.first.isEmpty()) return@async emptyList<Song>()
                            suspendRunCatching { enrichSongsPrivilegeLite(pagePair.first) }.getOrDefault(pagePair.first)
                        }
                    }.map { it.await() }
                }
                var addedGroup = 0
                var hitEmpty = false
                for (batch in enrichedBatches) {
                    if (batch.isEmpty()) {
                        hitEmpty = true
                        continue
                    }
                    for (song in batch) {
                        if (seenKeys.add(song.hash.ifBlank { song.id }.lowercase())) {
                            allSongs.add(song)
                            addedGroup++
                        }
                    }
                }
                if (addedGroup > 0) {
                    onProgress?.invoke(allSongs.toList())
                }
                if (addedGroup == 0 || hitEmpty || allSongs.size >= expectedTotal) break
            }
        } else if (needMorePages) {
            // 未知总数时退回顺序翻页，直到空页
            while (pageCount < pageLimit) {
                currentCoroutineContext().ensureActive()
                val pagePair = fetchRawPlaylistPage(beginIdx) ?: break
                val rawBatch = pagePair.first
                if (rawBatch.isEmpty()) break
                if (expectedTotal <= 0 && pagePair.second > 0) expectedTotal = pagePair.second
                val batch = suspendRunCatching { enrichSongsPrivilegeLite(rawBatch) }.getOrDefault(rawBatch)
                var addedInBatch = 0
                for (song in batch) {
                    if (seenKeys.add(song.hash.ifBlank { song.id }.lowercase())) {
                        allSongs.add(song)
                        addedInBatch++
                    }
                }
                pageCount++
                beginIdx += pageSize
                if (addedInBatch > 0) {
                    onProgress?.invoke(allSongs.toList())
                }
                if (addedInBatch == 0) break
                if (expectedTotal > 0 && allSongs.size >= expectedTotal) break
                if (expectedTotal <= 0 && rawBatch.size < 30) break
            }
        }
    }
    if (allSongs.isNotEmpty()) {
        return allSongs
    }

    // 备用 1：/v4/get_other_list_file 网关多页拉取
    val v4Songs = mutableListOf<Song>()
    val v4Seen = mutableSetOf<String>()
    for (page in 1..100) {
        currentCoroutineContext().ensureActive()
        val rawBatch = suspendRunCatching {
            val response = transport.callAdvanced(
                path = "/v4/get_other_list_file",
                session = session,
                query = mapOf(
                    "global_collection_id" to effectiveGid,
                    "page" to page.toString(),
                    "pagesize" to "100",
                    "is_publish" to "1"
                ),
                headers = mapOf("x-router" to "pubsongs.kugou.com"),
                sign = true,
                includeDefaultParams = true
            ).requireSuccess()
            parseSongs(response.data)
        }.getOrDefault(emptyList())
        if (rawBatch.isEmpty()) break
        val batch = suspendRunCatching { enrichSongsPrivilegeLite(rawBatch) }.getOrDefault(rawBatch)
        var added = 0
        for (s in batch) {
            if (v4Seen.add(s.hash.ifBlank { s.id }.lowercase())) {
                v4Songs.add(s)
                added++
            }
        }
        if (added > 0) {
            onProgress?.invoke(v4Songs.toList())
        }
        if (added == 0 || rawBatch.size < 20) break
    }
    if (v4Songs.isNotEmpty()) {
        return v4Songs
    }

    // 备用 2：提取真实 specialid（优先从缓存或 /v3/get_list_info 反查，切勿将 collection_3_uid_279_0 中的 279 误当成 specialid）走 CDN 歌单曲目接口 (/api/v3/special/song) 多页拉取
    val numericSpecialId = specialIdHint.trim().takeIf { Playlist.isPositiveNumericId(it) }
        ?: collectionId.trim().takeIf { Playlist.isPositiveNumericId(it) }
        ?: peekCollectedPlaylistMetaById(collectionId)?.specialId?.trim()?.takeIf { Playlist.isPositiveNumericId(it) }
        ?: peekCollectedPlaylistMetaById(effectiveGid)?.specialId?.trim()?.takeIf { Playlist.isPositiveNumericId(it) }
        ?: suspendRunCatching { playlistInfo(effectiveGid)?.specialId?.trim() }.getOrNull()?.takeIf { Playlist.isPositiveNumericId(it) }
        ?: Playlist.extractLegacySpecialIdFromGid(effectiveGid)
    if (!numericSpecialId.isNullOrBlank()) {
        val cdnSongs = mutableListOf<Song>()
        val cdnSeen = mutableSetOf<String>()
        for (page in 1..100) {
            currentCoroutineContext().ensureActive()
            val rawBatch = suspendRunCatching {
                val response = transport.callAdvanced(
                    path = "/api/v3/special/song",
                    host = "http://mobilecdnbj.kugou.com",
                    query = mapOf(
                        "version" to "9108",
                        "specialid" to numericSpecialId,
                        "plat" to "0",
                        "pagesize" to "100",
                        "page" to page.toString(),
                        "area_code" to "1"
                    ),
                    sign = false,
                    includeDefaultParams = false
                ).requireSuccess()
                parseSongs(response.data)
            }.getOrDefault(emptyList())
            if (rawBatch.isEmpty()) break
            val batch = suspendRunCatching { enrichSongsPrivilegeLite(rawBatch) }.getOrDefault(rawBatch)
            var added = 0
            for (s in batch) {
                if (cdnSeen.add(s.hash.ifBlank { s.id }.lowercase())) {
                    cdnSongs.add(s)
                    added++
                }
            }
            if (added > 0) {
                onProgress?.invoke(cdnSongs.toList())
            }
            if (added == 0 || rawBatch.size < 20) break
        }
        if (cdnSongs.isNotEmpty()) {
            return cdnSongs
        }
    }

    return emptyList()
}

internal suspend fun MusicApiRepository.playlistInfoImpl(playlistId: String): Playlist? {
    if (playlistId.isBlank()) return null
    val session = accounts.context()?.session

    val gatewayPlaylist = suspendRunCatching {
        val listArr = JsonArray().apply {
            add(JsonObject().apply {
                addProperty("global_collection_id", playlistId)
                if (playlistId.all { it.isDigit() }) {
                    addProperty("specialid", playlistId.toLongOrNull() ?: 0L)
                }
            })
        }
        val body = JsonObject().apply {
            add("data", listArr)
            addProperty("userid", session?.userId?.toLongOrNull() ?: 0L)
            addProperty("token", session?.token.orEmpty())
        }
        val response = transport.callAdvanced(
            path = "/v3/get_list_info",
            method = "POST",
            session = session,
            body = body,
            headers = mapOf("x-router" to "pubsongs.kugou.com"),
            sign = true,
            includeDefaultParams = true,
            idempotent = true
        ).requireSuccess()

        val infoObj = response.data.arr("data")?.firstOrNull().asSafeJsonObject()
            ?: response.data.obj("data") ?: response.data
        val name = (infoObj.text("name") ?: infoObj.text("listname") ?: infoObj.text("specialname") ?: "")
            .replace("<em>", "").replace("</em>", "").trim()
        val pic = infoObj.text("pic") ?: infoObj.text("cover") ?: infoObj.text("img") ?: infoObj.text("imgurl") ?: infoObj.text("flexible_cover")
        val count = infoObj.number("count") ?: infoObj.number("songcount") ?: infoObj.number("song_count") ?: 0
        val gid = infoObj.text("global_collection_id") ?: infoObj.text("list_create_gid") ?: playlistId
        val desc = infoObj.text("intro") ?: infoObj.text("description") ?: infoObj.text("special_desc") ?: ""
        val playCnt = infoObj.text("play_count") ?: infoObj.text("playcount") ?: ""
        val createUid = infoObj.text("list_create_userid") ?: infoObj.text("userid") ?: ""
        val specialIdVal = infoObj.text("specialid")?.takeIf { it != "0" }.orEmpty()
        val createListId = infoObj.text("list_create_listid") ?: infoObj.text("listid") ?: specialIdVal
        val creator = infoObj.text("nickname") ?: infoObj.text("username") ?: infoObj.text("user_name") ?: infoObj.text("list_create_username") ?: ""

        if (name.isBlank() && pic.isNullOrBlank() && count <= 0) {
            null
        } else {
            Playlist(
                id = gid.ifBlank { playlistId },
                title = name.ifBlank { "精选歌单" },
                coverUrl = imageUrl(pic),
                trackCount = count,
                playCount = playCnt,
                description = desc,
                creatorName = creator,
                isCreatedByMe = false,
                isFavorite = false,
                isLiked = false,
                globalCollectionId = gid.ifBlank { playlistId },
                listCreateUserid = createUid,
                listCreateListid = createListId,
                listCreateGid = gid.ifBlank { playlistId },
                specialId = specialIdVal
            )
        }
    }.getOrNull()

    if (gatewayPlaylist != null) {
        cacheCollectedPlaylistMeta(gatewayPlaylist)
        if (gatewayPlaylist.description.isNotBlank() &&
            gatewayPlaylist.specialId.isNotBlank() &&
            gatewayPlaylist.globalCollectionId.startsWith("collection_", ignoreCase = true)
        ) {
            return gatewayPlaylist
        }
    }

    // 备用：CDN 歌单详情接口 (/api/v3/special/info) —— 仅在拥有可信全局 specialId 时调用，严禁把 collection_3_ 的局部 listid 误作 specialId
    val numericSpecialId = gatewayPlaylist?.specialId?.trim()?.takeIf { Playlist.isPositiveNumericId(it) }
        ?: playlistId.trim().takeIf { Playlist.isPositiveNumericId(it) }
        ?: peekCollectedPlaylistMetaById(playlistId)?.specialId?.trim()?.takeIf { Playlist.isPositiveNumericId(it) }
        ?: Playlist.extractLegacySpecialIdFromGid(playlistId)
    if (!numericSpecialId.isNullOrBlank()) {
        val cdnPlaylist = suspendRunCatching {
            val response = transport.callAdvanced(
                path = "/api/v3/special/info",
                host = "http://mobilecdnbj.kugou.com",
                query = mapOf(
                    "version" to "9108",
                    "specialid" to numericSpecialId,
                    "plat" to "0"
                ),
                sign = false,
                includeDefaultParams = false
            ).requireSuccess()
            val infoObj = response.data.obj("data") ?: response.data
            val name = (infoObj.text("specialname") ?: infoObj.text("name") ?: "精选歌单")
                .replace("<em>", "").replace("</em>", "").trim()
            val pic = infoObj.text("imgurl") ?: infoObj.text("pic") ?: infoObj.text("cover")
            val count = infoObj.number("songcount") ?: infoObj.number("count") ?: 0
            val gid = infoObj.text("global_collection_id") ?: infoObj.text("global_specialid") ?: infoObj.text("gid") ?: playlistId
            val desc = infoObj.text("intro") ?: ""
            val playCnt = infoObj.text("playcount") ?: ""
            val createUid = infoObj.text("suid") ?: infoObj.text("userid") ?: infoObj.text("uid") ?: ""
            val parsedCdnGid = Playlist.parseCollectionGid(gid)
            val createListId = infoObj.text("slid")?.takeIf { it != "0" }
                ?: parsedCdnGid?.ownerListId
                ?: if (parsedCdnGid == null) numericSpecialId else ""
            val creator = infoObj.text("nickname") ?: infoObj.text("username") ?: infoObj.text("user_name") ?: ""
            Playlist(
                id = gid.ifBlank { playlistId },
                title = name,
                coverUrl = imageUrl(pic),
                trackCount = count,
                playCount = playCnt,
                description = desc,
                creatorName = creator,
                isCreatedByMe = false,
                isFavorite = false,
                isLiked = false,
                globalCollectionId = gid.ifBlank { playlistId },
                listCreateUserid = createUid.ifBlank { parsedCdnGid?.ownerUid.orEmpty() },
                listCreateListid = createListId,
                listCreateGid = gid.ifBlank { playlistId },
                specialId = numericSpecialId
            )
        }.getOrNull()
        if (cdnPlaylist != null) {
            val isCompatibleWithGateway = gatewayPlaylist == null || gatewayPlaylist.isSamePlaylistAs(cdnPlaylist)
            if (isCompatibleWithGateway) {
                val mergedCdn = if (gatewayPlaylist != null) {
                    val effectiveGid = if (gatewayPlaylist.globalCollectionId.startsWith("collection_", ignoreCase = true)) {
                        gatewayPlaylist.globalCollectionId
                    } else {
                        cdnPlaylist.globalCollectionId.ifBlank { gatewayPlaylist.globalCollectionId }
                    }
                    gatewayPlaylist.copy(
                        description = gatewayPlaylist.description.ifBlank { cdnPlaylist.description },
                        coverUrl = gatewayPlaylist.coverUrl.ifBlank { cdnPlaylist.coverUrl },
                        trackCount = if (gatewayPlaylist.trackCount > 0) gatewayPlaylist.trackCount else cdnPlaylist.trackCount,
                        globalCollectionId = effectiveGid,
                        listCreateGid = effectiveGid,
                        listCreateUserid = gatewayPlaylist.listCreateUserid.ifBlank { cdnPlaylist.listCreateUserid },
                        listCreateListid = gatewayPlaylist.listCreateListid.ifBlank { cdnPlaylist.listCreateListid },
                        specialId = gatewayPlaylist.specialId.ifBlank { cdnPlaylist.specialId }
                    )
                } else cdnPlaylist
                cacheCollectedPlaylistMeta(mergedCdn)
                return mergedCdn
            }
        }
    }

    if (gatewayPlaylist != null) {
        cacheCollectedPlaylistMeta(gatewayPlaylist)
    }
    return gatewayPlaylist
}

internal suspend fun MusicApiRepository.importPlaylistSongsDirectImpl(name: String, songs: List<Song>): Int = auth { _ ->
    val cleanName = name.trim().ifBlank { "导入歌单" }
    if (songs.isEmpty()) return@auth 0

    createPlaylist(cleanName)
    val targetPlaylist = suspendRunCatching {
        userPlaylists().firstOrNull { it.isCreatedByMe && it.title == cleanName }
    }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrNull() ?: return@auth 0

    val batchCount = suspendRunCatching {
        addSongsToPlaylistBatch(targetPlaylist.listId, songs)
    }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrDefault(0)
    val finalCount = if (batchCount > 0) {
        batchCount
    } else {
        var importedCount = 0
        for (song in songs) {
            currentCoroutineContext().ensureActive()
            val added = suspendRunCatching { addSongToPlaylist(targetPlaylist.listId, song) }
                .onFailure { if (it is ApiFailure && it.invalidSession) throw it }
                .getOrDefault(false)
            if (added) importedCount++
        }
        importedCount
    }
    if (finalCount > 0) {
        suspendRunCatching {
            resolveLatestCloudSongCoverForPlaylistSync(songs)?.let { coverUrl ->
                syncPlaylistSongCoverOnCloud(targetPlaylist, coverUrl)
            }
        }
    }
    finalCount
}

// 外部歌单文本批量匹配导入

internal suspend fun MusicApiRepository.importExternalPlaylistImpl(name: String, rawLines: List<String>): Int = auth { _ ->
    val cleanName = name.trim().ifBlank { "导入歌单" }
    val cleanLines = rawLines.map { it.trim() }.filter { it.isNotBlank() }
    if (cleanLines.isEmpty()) return@auth 0

    createPlaylist(cleanName)
    val targetPlaylist = suspendRunCatching {
        userPlaylists().firstOrNull { it.isCreatedByMe && it.title == cleanName }
    }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrNull() ?: return@auth 0

    // 5 路有界并发搜索 + 单次批量写入歌单，将 2N 次串行 HTTP 请求压缩为 ~N/5 + 1 次
    val matchedSongs = coroutineScope {
        val gate = Semaphore(5)
        cleanLines.map { line ->
            async {
                gate.withPermit {
                    suspendRunCatching {
                        searchSongs(line, page = 1, pageSize = 3).songs.firstOrNull()
                    }.getOrNull()
                }
            }
        }.mapNotNull { it.await() }
    }
    if (matchedSongs.isEmpty()) return@auth 0

    val addedCount = suspendRunCatching {
        addSongsToPlaylistBatch(targetPlaylist.listId, matchedSongs)
    }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrElse {
        // 批量端点降级兜底
        var fallbackAdded = 0
        for (song in matchedSongs) {
            currentCoroutineContext().ensureActive()
            if (suspendRunCatching { addSongToPlaylist(targetPlaylist.listId, song) }
                    .onFailure { if (it is ApiFailure && it.invalidSession) throw it }
                    .getOrDefault(false)
            ) {
                fallbackAdded++
            }
        }
        fallbackAdded
    }
    if (addedCount > 0) {
        suspendRunCatching {
            resolveLatestCloudSongCoverForPlaylistSync(matchedSongs.asReversed())?.let { coverUrl ->
                syncPlaylistSongCoverOnCloud(targetPlaylist, coverUrl)
            }
        }
    }
    addedCount
}
