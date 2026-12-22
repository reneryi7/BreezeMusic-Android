package com.concept.music.data.kugou

import com.concept.music.data.model.Playlist
import com.concept.music.data.model.Song
import com.concept.music.data.model.stripKnownAudioFileExtension
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.util.SecurityGuards
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.StringReader
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

private val defaultKugouImageUploadClient by lazy {
    NetworkClientProvider.baseClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
}

private val noProxyKugouImageUploadClient by lazy {
    defaultKugouImageUploadClient.newBuilder()
        .proxy(java.net.Proxy.NO_PROXY)
        .build()
}

private fun parseStrictJsonObject(raw: String): JsonObject? {
    val trimmed = raw.trim()
    if (trimmed.length < 2 || !trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
    return runCatching {
        val reader = JsonReader(StringReader(trimmed)).apply { setStrictness(Strictness.STRICT) }
        val parsed = JsonParser.parseReader(reader)
        if (parsed.isJsonObject && reader.peek() == JsonToken.END_DOCUMENT) {
            parsed.asSafeJsonObject()
        } else {
            null
        }
    }.getOrNull()
}

internal fun decodeEncryptedJsonResponse(rawBytes: ByteArray, aesKey: String): JsonObject? {
    if (rawBytes.isEmpty()) return null
    val utf8Text = String(rawBytes, Charsets.UTF_8).trim()
    // 严格完整 JSON 文档校验替代脆弱的 startsWith("{") 判断，彻底消除 AES 密文首字节 1/256 撞 '{' 误判
    parseStrictJsonObject(utf8Text)?.let { return it }
    val plain = runCatching { KugouSigner.playlistAesDecrypt(rawBytes, aesKey) }
        .getOrElse {
            runCatching { KugouSigner.playlistAesDecrypt(aesKey, utf8Text) }.getOrDefault(utf8Text)
        }
        .trim()
    return parseStrictJsonObject(plain)
        ?: runCatching { JsonParser.parseString(plain) }.getOrNull().asSafeJsonObject()
}

/**
 * 酷狗云歌单服务加密通用请求（严格对齐 MakcRe/KuGouMusicApi util/request.js createCloudRequest）
 */
internal suspend fun MusicApiRepository.callCloudListEncrypted(
    path: String,
    dataObj: JsonObject
): JsonObject? = auth { ctx ->
    val session = ctx.session
    val d = device()
    val clientTime = System.currentTimeMillis() / 1000
    val payloadObj = dataObj.deepCopy()
    val (aesKey, cipherBytes) = KugouSigner.playlistAesEncryptBytes(KugouSigner.gson.toJson(payloadObj))
    val uidLong = session.userId.toLongOrNull() ?: 0L
    val portraitJson = KugouSigner.gson.toJson(
        mapOf(
            "aes" to aesKey,
            "uid" to uidLong,
            "token" to session.token
        )
    )
    val portrait = KugouSigner.rsaPkcs1(portraitJson, lite = true).uppercase(Locale.ROOT)
    val key = KugouSigner.paramsKey(clientTime)
    val query = linkedMapOf(
        "appid" to KugouSigner.APP_ID.toString(),
        "clientver" to KugouSigner.CLIENT_VERSION.toString(),
        "mid" to d.mid,
        "clienttime" to clientTime.toString(),
        "key" to key,
        "dfid" to d.dfid.ifBlank { "-" },
        "p" to portrait
    )
    val headers = mapOf(
        "x-router" to "cloudlist.service.kugou.com",
        "Content-Type" to "application/json;charset=utf-8"
    )
    val rawBytes = transport.requestBinaryBytes(
        path = path,
        session = session,
        query = query,
        rawBodyBytes = cipherBytes,
        host = "https://gateway.kugou.com",
        method = "POST",
        headers = headers,
        sign = false,
        includeDefaultParams = false,
        device = d
    )
    val parsed = decodeEncryptedJsonResponse(rawBytes, aesKey)
    parsed?.throwIfInvalidSession()
    parsed
}

private fun normalizePlaylistEpochSec(raw: Long?): Long {
    val v = raw ?: return 0L
    return when {
        v > 10_000_000_000L -> v / 1000L
        v > 0L -> v
        else -> 0L
    }
}

/**
 * 将酷狗私有云接口 /v4/get_list_all_file_v3 返回的曲目数组还原为酷狗官方云端默认顺序：
 * 1. 已通过自定义排序写入云端序号（cloudSortOrder > 0）的曲目按 cloudSortOrder 升序排列；
 * 2. 未自定义排序或自定义排序后新加入的曲目（cloudSortOrder == 0）排在顶部，并按添加时间 addTimeSec 降序（最新添加在前）；
 * 3. 当 addTimeSec 相等或缺失时，依次按 fileId 降序与原始数组倒序，彻底纠正服务端按插入顺序升序返回的问题。
 */
internal fun sortCloudPlaylistTracksToOfficialOrder(tracks: List<Song>): List<Song> {
    if (tracks.size <= 1) return tracks
    return tracks.withIndex()
        .sortedWith(
            compareBy<IndexedValue<Song>> { it.value.cloudSortOrder.coerceAtLeast(0L) }
                .thenByDescending { it.value.addTimeSec }
                .thenByDescending { it.value.fileId }
                .thenByDescending { it.index }
        )
        .map { it.value }
}

internal data class CloudPlaylistTracksFetchResult(
    val listVer: Long = 0L,
    val songs: List<Song> = emptyList(),
    val reportedTotal: Int = 0,
    val rawSlotCount: Int = 0,
    val shieldedCount: Int = 0,
    val isComplete: Boolean = true
)

internal suspend fun MusicApiRepository.fetchCloudPlaylistTracksDetailed(
    listId: Long,
    type: Int = 0,
    sessionOverride: KugouSession? = null,
    onProgress: ((List<Song>) -> Unit)? = null,
    existingTracksHint: List<Song> = emptyList()
): CloudPlaylistTracksFetchResult {
    if (listId <= 0L) return CloudPlaylistTracksFetchResult()
    val reuseIndex = PlaylistTrackReuseIndex.fromTracks(existingTracksHint)

    suspend fun fetchWithSession(session: KugouSession): CloudPlaylistTracksFetchResult {
        if (session.token.isBlank()) return CloudPlaylistTracksFetchResult()
        val allSongs = mutableListOf<Song>()
        val seenTrackKeys = HashSet<String>()
        var resolvedListVer = 0L
        var expectedCount = 0
        var rawTotalSeen = 0
        var totalShielded = 0
        var anyPageFailed = false
        val pageSize = 300
        var effectivePageSize = pageSize
        for (page in 1..40) {
            currentCoroutineContext().ensureActive()
            val body = json(
                "listid" to listId,
                "userid" to session.userId,
                "type" to type,
                "page" to page,
                "pagesize" to pageSize,
                "area_code" to 1,
                "allplatform" to 1,
                "show_cover" to 1,
                "token" to session.token
            )
            var resp: ApiResponse? = null
            var lastTransientFailure = false
            for (attempt in 0..2) {
                currentCoroutineContext().ensureActive()
                val callResult = suspendRunCatching {
                    transport.callAdvanced(
                        path = "/v4/get_list_all_file_v3",
                        session = session,
                        method = "POST",
                        body = body,
                        headers = mapOf("x-router" to "cloudlist.service.kugou.com"),
                        sign = true,
                        includeDefaultParams = true,
                        idempotent = true
                    ).throwIfInvalidSession()
                }
                val ex = callResult.exceptionOrNull()
                if (ex is ApiFailure && ex.invalidSession) throw ex
                val candidate = callResult.getOrNull()
                if (candidate != null && candidate.success) {
                    resp = candidate
                    lastTransientFailure = false
                    break
                }
                val isTransient = ex != null ||
                    candidate == null ||
                    candidate.httpCode in setOf(408, 429, 500, 502, 503, 504) ||
                    (candidate.httpCode in 200..299 && candidate.body.entrySet().isEmpty())
                if (!isTransient) {
                    resp = candidate
                    lastTransientFailure = false
                    break
                }
                lastTransientFailure = true
                if (attempt < 2) {
                    delay(if (attempt == 0) 200L else 500L)
                }
            }
            if (resp == null || !resp.success) {
                if (lastTransientFailure) anyPageFailed = true
                break
            }

            val dataObj = resp.data.obj("data") ?: resp.data
            val ver = dataObj.longVal("list_ver")
                ?: dataObj.longVal("ver")
                ?: resp.data.longVal("list_ver")
                ?: 0L
            if (ver > resolvedListVer) resolvedListVer = ver
            val pageExpected = dataObj.number("count") ?: dataObj.number("total") ?: resp.data.number("count") ?: 0
            if (pageExpected > expectedCount) expectedCount = pageExpected
            val arr = dataObj.arr("info")
                ?: dataObj.arr("list")
                ?: dataObj.arr("lists")
                ?: dataObj.arr("songs")
                ?: resp.data.arr("info")
                ?: resp.data.arr("list")
                ?: break
            if (arr.size() == 0) break

            if (page == 1 && arr.size() in 1 until pageSize && expectedCount > arr.size()) {
                effectivePageSize = arr.size()
            }
            rawTotalSeen += arr.size()

            val rawPageSongs = mutableListOf<Song>()
            val pageCloudMeta = ArrayList<PlaylistTrackOriginMeta>(arr.size())
            for (el in arr) {
                val obj = el.asSafeJsonObject() ?: continue
                val fid = obj.longVal("fileid") ?: obj.longVal("file_id") ?: 0L
                val isShielded = isShieldedPlaylistEntry(obj)
                if (isShielded) {
                    totalShielded++
                    continue
                }
                val addSec = normalizePlaylistEpochSec(
                    obj.longVal("addtime") ?: obj.longVal("add_time")
                        ?: obj.longVal("collecttime") ?: obj.longVal("collect_time")
                        ?: obj.longVal("inlist_time") ?: obj.longVal("create_time")
                )
                val sortVal = (obj.longVal("sort") ?: obj.longVal("sort_id") ?: obj.longVal("order") ?: 0L).coerceAtLeast(0L)
                val parsed = parseSong(obj).let { s ->
                    val cleanTitle = stripKnownAudioFileExtension(s.title)
                    s.copy(
                        title = cleanTitle,
                        fileId = if (fid > 0L) fid else s.fileId,
                        addTimeSec = if (addSec > 0L) addSec else s.addTimeSec,
                        cloudSortOrder = if (sortVal > 0L) sortVal else s.cloudSortOrder
                    )
                }
                if ((parsed.title.isNotBlank() && parsed.title != "未知歌曲") || parsed.hash.isNotBlank()) {
                    rawPageSongs.add(parsed)
                    pageCloudMeta.add(
                        PlaylistTrackOriginMeta(
                            fileId = parsed.fileId,
                            mixSongId = parsed.albumAudioId,
                            rawHash = parsed.hash128.ifBlank { parsed.hash },
                            addTimeSec = parsed.addTimeSec,
                            cloudSortOrder = parsed.cloudSortOrder
                        )
                    )
                }
            }
            if (rawPageSongs.isNotEmpty()) {
                val enriched = suspendRunCatching {
                    enrichPlaylistPageIncremental(rawPageSongs, reuseIndex)
                }.getOrDefault(rawPageSongs)
                var addedInPage = 0
                enriched.forEachIndexed { idx, s ->
                    val meta = pageCloudMeta.getOrNull(idx)
                    val origFid = meta?.fileId ?: s.fileId
                    val origMix = meta?.mixSongId ?: s.albumAudioId
                    val origRawHash = meta?.rawHash ?: s.hash128.ifBlank { s.hash }
                    val origAddSec = meta?.addTimeSec ?: s.addTimeSec
                    val origSort = meta?.cloudSortOrder ?: s.cloudSortOrder
                    val restored = s.copy(
                        title = stripKnownAudioFileExtension(s.title),
                        fileId = if (origFid > 0L) origFid else s.fileId,
                        addTimeSec = if (origAddSec > 0L) origAddSec else s.addTimeSec,
                        cloudSortOrder = if (origSort > 0L) origSort else s.cloudSortOrder
                    )
                    val dedupeKey = playlistTrackDedupKey(restored, origFid, origMix, origRawHash)
                    if (seenTrackKeys.add(dedupeKey)) {
                        allSongs.add(restored)
                        addedInPage++
                    }
                }
                if (addedInPage > 0) {
                    onProgress?.invoke(sortCloudPlaylistTracksToOfficialOrder(allSongs))
                }
                if (addedInPage == 0 && (expectedCount <= 0 || rawTotalSeen >= expectedCount)) break
            }
            if (expectedCount > 0 && rawTotalSeen >= expectedCount) break
            if (arr.size() < effectivePageSize && (expectedCount <= 0 || rawTotalSeen >= expectedCount)) break
        }
        return CloudPlaylistTracksFetchResult(
            listVer = resolvedListVer,
            songs = sortCloudPlaylistTracksToOfficialOrder(allSongs),
            reportedTotal = expectedCount,
            rawSlotCount = rawTotalSeen,
            shieldedCount = totalShielded,
            isComplete = !anyPageFailed
        )
    }

    if (sessionOverride != null) {
        return fetchWithSession(sessionOverride)
    }
    if (accounts.context()?.session?.token.isNullOrBlank()) return CloudPlaylistTracksFetchResult()
    return auth { ctx -> fetchWithSession(ctx.session) }
}

/**
 * 通过私有云歌单权威接口 /v4/get_list_all_file_v3 获取歌单实时 list_ver 与包含真实 fileid、addtime、sort 的完整歌曲列表：
 * - 彻底解决公共 CDN /pubsongs 接口不返回 fileid 导致自定义排序为空、以及修改排序后 CDN 缓存延迟不刷新的问题；
 * - 按官方云端排序规则（sort 升序 + 同组 addtime/fileId 降序）输出默认顺序。
 */
suspend fun MusicApiRepository.fetchCloudPlaylistTracksWithVer(
    listId: Long,
    type: Int = 0,
    sessionOverride: KugouSession? = null,
    onProgress: ((List<Song>) -> Unit)? = null,
    existingTracksHint: List<Song> = emptyList()
): Pair<Long, List<Song>> {
    val detailed = fetchCloudPlaylistTracksDetailed(
        listId = listId,
        type = type,
        sessionOverride = sessionOverride,
        onProgress = onProgress,
        existingTracksHint = existingTracksHint
    )
    return detailed.listVer to detailed.songs
}

/**
 * 轻量反查云歌单曲目真实 `fileId`（用于删除缺少 `fileId` 的曲目）：
 * - 直连 `/v4/get_list_all_file_v3` 且完全跳过 `enrichSongsPrivilegeLite` 与 `/kmr/v2/albums`；
 * - 酷狗云歌单按插入顺序升序分页，新收藏/刚添加的歌曲位于末尾页，因此在探测第 1 页获知总页数后立即从末页倒序扫描，
 *   一旦找齐所有目标曲目的 `fileId` 即刻早停，将几千首歌单删歌时的反查流量压低 95%+。
 */
internal suspend fun MusicApiRepository.resolveCloudPlaylistFileIdsLightweight(
    listId: Long,
    targetSongs: List<Song>,
    session: KugouSession,
    type: Int = 0
): Map<String, Long> {
    if (listId <= 0L || targetSongs.isEmpty() || session.token.isBlank()) return emptyMap()
    val remaining = LinkedHashMap<String, Song>(targetSongs.size)
    for (s in targetSongs) {
        val k = playlistFileIdLookupKey(s)
        if (k.isNotEmpty()) remaining[k] = s
    }
    if (remaining.isEmpty()) return emptyMap()

    val resolved = HashMap<String, Long>(remaining.size)
    val pageSize = 300

    suspend fun fetchRawPage(page: Int): Pair<Int, JsonArray?> {
        val body = json(
            "listid" to listId,
            "userid" to session.userId,
            "type" to type,
            "page" to page,
            "pagesize" to pageSize,
            "area_code" to 1,
            "allplatform" to 1,
            "show_cover" to 0,
            "token" to session.token
        )
        val resp = suspendRunCatching {
            transport.callAdvanced(
                path = "/v4/get_list_all_file_v3",
                session = session,
                method = "POST",
                body = body,
                headers = mapOf("x-router" to "cloudlist.service.kugou.com"),
                sign = true,
                includeDefaultParams = true,
                idempotent = true
            ).throwIfInvalidSession()
        }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrNull() ?: return 0 to null
        if (!resp.success) return 0 to null
        val dataObj = resp.data.obj("data") ?: resp.data
        val expected = dataObj.number("count") ?: dataObj.number("total") ?: resp.data.number("count") ?: 0
        val arr = dataObj.arr("info")
            ?: dataObj.arr("list")
            ?: dataObj.arr("lists")
            ?: dataObj.arr("songs")
            ?: resp.data.arr("info")
            ?: resp.data.arr("list")
        return expected to arr
    }

    fun scanArray(arr: JsonArray?) {
        if (arr == null || arr.size() == 0 || remaining.isEmpty()) return
        for (el in arr) {
            val obj = el.asSafeJsonObject() ?: continue
            val fid = obj.longVal("fileid") ?: obj.longVal("file_id") ?: 0L
            if (fid <= 0L) continue
            val rawHashes = listOfNotNull(
                obj.nonBlankText("hash"),
                obj.nonBlankText("FileHash"),
                obj.nonBlankText("320hash"),
                obj.nonBlankText("sqhash"),
                obj.nonBlankText("highhash")
            ).map { it.lowercase(Locale.ROOT) }.toSet()
            val mixId = obj.longVal("mixsongid") ?: obj.longVal("album_audio_id") ?: obj.longVal("audio_id") ?: 0L
            val songId = obj.nonBlankText("id") ?: obj.nonBlankText("songid") ?: ""

            val matchedKeys = mutableListOf<String>()
            for ((k, target) in remaining) {
                val tHashes = listOf(target.hash, target.hash128, target.mp3Hash128, target.hash320, target.hashFlac, target.hashHiRes)
                    .map { it.trim().lowercase(Locale.ROOT) }
                    .filter { it.isNotEmpty() }
                val hashHit = rawHashes.isNotEmpty() && tHashes.any { it in rawHashes }
                val mixHit = mixId > 0L && (target.albumAudioId == mixId || target.audioId == mixId || target.mixSongId == mixId.toString())
                val idHit = songId.isNotEmpty() && target.id == songId
                if (hashHit || mixHit || idHit) {
                    resolved[k] = fid
                    matchedKeys.add(k)
                }
            }
            for (k in matchedKeys) remaining.remove(k)
            if (remaining.isEmpty()) return
        }
    }

    val (expectedCount, firstArr) = fetchRawPage(1)
    scanArray(firstArr)
    if (remaining.isEmpty() || firstArr == null || firstArr.size() == 0) return resolved

    val effectivePageSize = if (firstArr.size() in 1 until pageSize && expectedCount > firstArr.size()) {
        firstArr.size()
    } else {
        pageSize
    }
    if (expectedCount > effectivePageSize) {
        val totalPages = ((expectedCount + effectivePageSize - 1) / effectivePageSize).coerceIn(1, 40)
        // 从最后一页倒序扫描（新添加且缺失 fileId 的曲目优先命中末尾页）
        for (page in totalPages downTo 2) {
            currentCoroutineContext().ensureActive()
            val (_, arr) = fetchRawPage(page)
            scanArray(arr)
            if (remaining.isEmpty()) break
        }
    } else if (expectedCount <= 0 && firstArr.size() >= effectivePageSize) {
        for (page in 2..40) {
            currentCoroutineContext().ensureActive()
            val (_, arr) = fetchRawPage(page)
            if (arr == null || arr.size() == 0) break
            scanArray(arr)
            if (remaining.isEmpty() || arr.size() < effectivePageSize) break
        }
    }
    return resolved
}

internal fun playlistFileIdLookupKey(song: Song): String {
    val primaryHash = song.hash128.ifBlank { song.hash }.trim().lowercase(Locale.ROOT)
    return when {
        primaryHash.isNotEmpty() -> "h:$primaryHash"
        song.albumAudioId > 0L -> "m:${song.albumAudioId}"
        song.id.isNotBlank() -> "id:${song.id.trim()}"
        else -> ""
    }
}

// =========================================================================
// 搜索专属：同原唱、同歌曲、非 Live 多版本查询（供搜索结果展开更多版本使用）
// =========================================================================

suspend fun MusicApiRepository.updatePlaylistInfo(
    playlist: Playlist,
    newName: String? = null,
    newIntro: String? = null,
    newTags: String? = null,
    newPic: String? = null,
    includeName: Boolean = true
): Boolean {
    val listId = playlist.resolveEffectiveListId().takeIf { it > 0L } ?: return false
    val cachedMeta = peekCollectedPlaylistMeta(playlist)
    val effectiveTotalVer = playlist.totalVersion.takeIf { it > 0L } ?: cachedMeta?.totalVersion ?: 0L

    fun buildPayload(ver: Long, includeEmptyTagsFallback: Boolean): JsonObject = JsonObject().apply {
        addProperty("total_ver", ver)
        addProperty("listid", listId)
        addProperty("type", if (playlist.isCreatedByMe || playlist.isLiked) 0 else 1)
        addProperty("sort", 0)
        if (newTags != null) {
            addProperty("tags", newTags)
        } else if (includeEmptyTagsFallback) {
            addProperty("tags", "")
        }
        addProperty("intro", newIntro ?: playlist.description)
        val resolvedName = newName?.trim()?.takeIf { it.isNotBlank() }
            ?: if (includeName) playlist.title.trim().takeIf { it.isNotBlank() } else null
        if (!resolvedName.isNullOrBlank()) {
            addProperty("name", resolvedName)
        }
        if (!newPic.isNullOrBlank()) {
            addProperty("pic", newPic.trim())
        }
    }

    var resp = suspendRunCatching {
        callCloudListEncrypted("/v1/modify_list", buildPayload(effectiveTotalVer, false))
    }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrNull()
    var errCode = resp?.number("err_code") ?: resp?.number("error_code") ?: resp?.number("errcode") ?: 0
    if (resp == null || resp.number("status") != 1 || errCode != 0) {
        // 若 total_ver 过期或缺少默认 tags 字段，使用 total_ver=0 + tags 兜底重试一次
        resp = suspendRunCatching {
            callCloudListEncrypted("/v1/modify_list", buildPayload(0L, true))
        }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrNull()
        errCode = resp?.number("err_code") ?: resp?.number("error_code") ?: resp?.number("errcode") ?: 0
    }
    return resp != null && resp.number("status") == 1 && errCode == 0
}

private const val KUGOU_IMAGE_UPLOAD_SALT = "hewry678WEK23D"

internal fun computeKugouImageUploadMd5(dateStr: String): String =
    KugouSigner.md5("${dateStr.trim()}$KUGOU_IMAGE_UPLOAD_SALT")

/**
 * 直连酷狗官方自定义封面图床（对齐 MakcRe/KuGouMusicApi module/playlist_pic_upload.js）：
 * - 不携带任何用户登录凭证，使用 NetworkClientProvider.baseClient（含公网 DNS 防重绑定）；
 * - 优先尝试 HTTPS，遇到证书/连接异常时平滑回退官方 HTTP 图床通道；
 * - 返回服务端分配的 FileName（用于组合 pic = "custom/<FileName>" 写入 /v1/modify_list）。
 */
suspend fun MusicApiRepository.uploadPlaylistCustomCover(
    imageBytes: ByteArray,
    extendName: String = ".jpg",
    uploadEndpointOverride: String? = null
): String? = withContext(Dispatchers.IO) {
    if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.NETWORK_ACCESS)) {
        throw IOException("已关闭「网络访问与网络状态检测」权限，无法上传封面至云端")
    }
    if (imageBytes.isEmpty() || imageBytes.size > SecurityGuards.MAX_COVER_IMAGE_BYTES || !SecurityGuards.isSafeImagePayload(imageBytes)) {
        return@withContext null
    }
    val dateStr = ZonedDateTime.now(CHINA_ZONE).format(DateTimeFormatter.ofPattern("yyyyMMdd", Locale.ROOT))
    val md5Token = computeKugouImageUploadMd5(dateStr)
    val safeExt = if (extendName.startsWith(".")) extendName.lowercase(Locale.ROOT) else ".${extendName.lowercase(Locale.ROOT)}"
    val candidateEndpoints = if (!uploadEndpointOverride.isNullOrBlank()) {
        listOf(uploadEndpointOverride.trim())
    } else {
        listOf(
            "https://imgphp.kugou.com/imageupload/stream.php",
            "http://imgphp.kugou.com/imageupload/stream.php"
        )
    }

    val uploadClient = if (uploadEndpointOverride.isNullOrBlank()) {
        defaultKugouImageUploadClient
    } else {
        noProxyKugouImageUploadClient
    }

    for (endpoint in candidateEndpoints) {
        val uploadedName = suspendRunCatching {
            val url = endpoint.toHttpUrl().newBuilder()
                .addQueryParameter("type", "custom")
                .addQueryParameter("extendName", safeExt)
                .addQueryParameter("md5", md5Token)
                .addQueryParameter("jsonResponse", "1")
                .build()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Android15-1070-11440-46-0-DiscoveryDRADProtocol-wifi")
                .post(imageBytes.toRequestBody("application/octet-stream".toMediaType()))
                .build()
            uploadClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@suspendRunCatching null
                val rawBody = SecurityGuards.readBoundedUtf8(resp.body, SecurityGuards.MAX_API_RESPONSE_BYTES).trim()
                if (rawBody.isEmpty()) return@suspendRunCatching null
                val root = runCatching { JsonParser.parseString(rawBody) }.getOrNull().asSafeJsonObject()
                    ?: return@suspendRunCatching null
                val isSuccess = root.get("IsSuccess").asSafeBoolean() == true
                if (!isSuccess) return@suspendRunCatching null
                val fnEl = root.get("FileName")
                val resolvedName = when {
                    fnEl == null || fnEl.isJsonNull -> ""
                    fnEl.isJsonPrimitive -> fnEl.asSafeString()?.trim().orEmpty()
                    fnEl.isJsonArray -> fnEl.asSafeJsonArray()?.firstOrNull().asSafeString()?.trim().orEmpty()
                    else -> ""
                }
                resolvedName.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
        if (!uploadedName.isNullOrBlank()) {
            return@withContext uploadedName
        }
    }
    null
}

/**
 * 两步同步更新歌单自定义封面：先上传图床获取 FileName，再经云歌单加密接口 /v1/modify_list 写入 custom/<FileName>。
 */
suspend fun MusicApiRepository.updatePlaylistCoverOnCloud(
    playlist: Playlist,
    imageBytes: ByteArray,
    uploadEndpointOverride: String? = null
): Pair<Boolean, String?> {
    val fileName = uploadPlaylistCustomCover(
        imageBytes = imageBytes,
        extendName = ".jpg",
        uploadEndpointOverride = uploadEndpointOverride
    ) ?: return false to null
    val picPath = if (fileName.startsWith("custom/", ignoreCase = true)) fileName else "custom/$fileName"
    val updated = updatePlaylistInfo(
        playlist = playlist,
        newPic = picPath,
        includeName = !playlist.isLiked
    )
    return updated to fileName
}

/**
 * 将酷狗歌曲封面 URL 或相对路径归一化为 `/v1/modify_list_pic` 要求的 `stdmusic/<FileName>` 相对路径：
 * - 严格对齐 MakcRe/KuGouMusicApi `module/playlist_pic.js`；
 * - 仅接受酷狗标准曲库封面 (`stdmusic/...` 或 `imge.kugou.com/stdmusic/...`)；
 * - 显式拒绝本机 `file://` / `content://` 路径、歌手头像 (`singerimg`)、自定义图床 (`custom/`) 及异常路径。
 */
internal fun normalizeKugouStdMusicPicPath(rawCoverUrl: String?): String? {
    val trimmed = rawCoverUrl?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    val withoutQuery = trimmed.substringBefore('?').substringBefore('#').trim()
    if (withoutQuery.isEmpty()) return null
    val lower = withoutQuery.lowercase(Locale.ROOT)
    if (lower.startsWith("file:") || lower.startsWith("content:") ||
        lower.contains("singerimg") || lower.contains("/custom/") || lower.startsWith("custom/") ||
        lower.contains("..")
    ) {
        return null
    }
    val isStdMusic = lower.startsWith("stdmusic/") ||
        ((lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("//")) &&
            (lower.contains("kugou.com/") || lower.contains("kgimg.com/")) &&
            lower.contains("/stdmusic/"))
    if (!isStdMusic) return null
    val fileName = withoutQuery.substringAfterLast('/').trim()
    if (fileName.isEmpty() || !fileName.contains('.')) return null
    val ext = fileName.substringAfterLast('.').lowercase(Locale.ROOT)
    if (ext !in setOf("jpg", "jpeg", "png", "webp")) return null
    return "stdmusic/$fileName"
}

/**
 * 从待添加/当前歌单云端曲目列表中解析最适合作为「歌单默认封面」的标准曲库封面 URL：
 * - 严禁处理本地歌曲（零云同步隔离）；
 * - 优先零网络直接取前排已携带有效 `stdmusic` 封面的歌曲；
 * - 若前排歌曲缺少封面 URL，再为最多 3 首候选曲目通过 `enrichSongsPrivilegeLite` 轻量补齐封面。
 */
suspend fun MusicApiRepository.resolveLatestCloudSongCoverForPlaylistSync(
    songs: List<Song>
): String? {
    val cloudCandidates = songs.filterNot { it.isLocalSong }
    if (cloudCandidates.isEmpty()) return null

    for (song in cloudCandidates) {
        if (normalizeKugouStdMusicPicPath(song.coverUrl) != null) {
            return imageUrl(song.coverUrl)
        }
    }

    val toEnrich = cloudCandidates
        .filter { s ->
            listOf(s.hash, s.hash128, s.hash320, s.hashFlac, s.hashHiRes).any { it.trim().length == 32 }
        }
        .take(3)
    if (toEnrich.isEmpty()) return null

    val enriched = suspendRunCatching { enrichSongsPrivilegeLite(toEnrich) }.getOrDefault(emptyList())
    for (song in enriched) {
        if (normalizeKugouStdMusicPicPath(song.coverUrl) != null) {
            return imageUrl(song.coverUrl)
        }
    }
    return null
}

/**
 * 将最新歌曲的系统标准封面 (`stdmusic/<FileName>`) 同步为云端歌单封面：
 * - 严格对齐 MakcRe/KuGouMusicApi `module/playlist_pic.js` (`/v1/modify_list_pic`)；
 * - 纯本地歌单、非 `stdmusic` 封面或无效 `listId` 直接返回 false（严格维持零云同步隔离）；
 * - 若因 `total_ver` 过期导致首次同步失败，自动回退 `total_ver=0` 并按需拉取最新云端 `total_ver` 重试。
 */
suspend fun MusicApiRepository.syncPlaylistSongCoverOnCloud(
    playlist: Playlist,
    songCoverUrl: String
): Boolean {
    if (playlist.isPureLocalPlaylist) return false
    val listId = playlist.resolveEffectiveListId().takeIf { it > 0L } ?: return false
    val picPath = normalizeKugouStdMusicPicPath(songCoverUrl) ?: return false
    val playlistType = if (playlist.isCreatedByMe || playlist.isLiked) 0 else 1
    val cachedMeta = peekCollectedPlaylistMeta(playlist)
    val initialTotalVer = playlist.totalVersion.takeIf { it > 0L } ?: cachedMeta?.totalVersion ?: 0L

    suspend fun attemptSync(totalVer: Long): Boolean {
        val resourceArr = JsonArray().apply {
            add(JsonObject().apply {
                addProperty("listid", listId)
                addProperty("type", playlistType)
                addProperty("pic", picPath)
            })
        }
        val payload = JsonObject().apply {
            addProperty("total_ver", totalVer)
            add("data", resourceArr)
        }
        val resp = suspendRunCatching {
            callCloudListEncrypted("/v1/modify_list_pic", payload)
        }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrNull()
        val errCode = resp?.number("err_code") ?: resp?.number("error_code") ?: resp?.number("errcode") ?: 0
        return resp != null && resp.number("status") == 1 && errCode == 0
    }

    val triedVersions = HashSet<Long>(3)
    if (triedVersions.add(initialTotalVer) && attemptSync(initialTotalVer)) {
        return true
    }
    if (triedVersions.add(0L) && attemptSync(0L)) {
        return true
    }
    val latestRemoteVer = suspendRunCatching {
        userPlaylists().firstOrNull { it.resolveEffectiveListId() == listId }?.totalVersion ?: 0L
    }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrDefault(0L)
    if (latestRemoteVer > 0L && triedVersions.add(latestRemoteVer) && attemptSync(latestRemoteVer)) {
        return true
    }
    return false
}

suspend fun MusicApiRepository.sortPlaylistTracks(
    playlist: Playlist,
    orderedSongs: List<Song>,
    listVer: Long = 0L
): Boolean {
    val listId = playlist.resolveEffectiveListId().takeIf { it > 0L } ?: return false
    val playlistType = if (playlist.isCreatedByMe || playlist.isLiked) 0 else 1

    // 优先通过私有云 /v4/get_list_all_file_v3 获取权威 list_ver 与真实 fileid 映射
    var effectiveListVer = listVer
    val fallbackFileIdByHash = HashMap<String, Long>()
    val fallbackFileIdByAudioId = HashMap<Long, Long>()
    val fallbackFileIdByTitleArtist = HashMap<String, Long>()

    if (effectiveListVer <= 0L || orderedSongs.any { it.fileId <= 0L }) {
        val (remoteVer, remoteTracks) = suspendRunCatching {
            fetchCloudPlaylistTracksWithVer(listId = listId, type = playlistType)
        }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrDefault(0L to emptyList())
        if (remoteVer > 0L) effectiveListVer = remoteVer
        for (t in remoteTracks) {
            if (t.fileId <= 0L) continue
            t.allLowercaseHashes().forEach { h -> fallbackFileIdByHash.putIfAbsent(h, t.fileId) }
            if (t.albumAudioId > 0L) fallbackFileIdByAudioId.putIfAbsent(t.albumAudioId, t.fileId)
            if (t.audioId > 0L) fallbackFileIdByAudioId.putIfAbsent(t.audioId, t.fileId)
            val normTa = "${normalizeSearchToken(t.title)}_${normalizeSearchToken(t.artist)}"
            if (normTa.length > 2) fallbackFileIdByTitleArtist.putIfAbsent(normTa, t.fileId)
        }
    }

    val resourceArr = JsonArray()
    val usedFileIds = HashSet<Long>()
    var sortIdx = 0
    orderedSongs.forEach { song ->
        val normTa = "${normalizeSearchToken(song.title)}_${normalizeSearchToken(song.artist)}"
        val fid = song.fileId.takeIf { it > 0L }
            ?: song.allLowercaseHashes().firstNotNullOfOrNull { fallbackFileIdByHash[it] }
            ?: song.albumAudioId.takeIf { it > 0L }?.let { fallbackFileIdByAudioId[it] }
            ?: song.audioId.takeIf { it > 0L }?.let { fallbackFileIdByAudioId[it] }
            ?: fallbackFileIdByTitleArtist[normTa]
            ?: 0L
        if (fid > 0L && usedFileIds.add(fid)) {
            sortIdx += 1
            resourceArr.add(JsonObject().apply {
                addProperty("fileid", fid)
                addProperty("sort", sortIdx)
            })
        }
    }
    if (resourceArr.size() == 0) return false

    fun buildSortPayload(ver: Long): JsonObject = JsonObject().apply {
        addProperty("listid", listId)
        addProperty("list_ver", ver)
        addProperty("type", playlistType)
        add("data", resourceArr)
    }

    var resp = suspendRunCatching {
        callCloudListEncrypted("/v1/modify_song_sort", buildSortPayload(effectiveListVer))
    }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrNull()
    var errCode = resp?.number("err_code") ?: resp?.number("error_code") ?: resp?.number("errcode") ?: 0
    if ((resp == null || resp.number("status") != 1 || errCode != 0) && effectiveListVer > 0L) {
        // 若云端返回版本冲突，使用 list_ver=0 强制覆盖重试一次
        resp = suspendRunCatching {
            callCloudListEncrypted("/v1/modify_song_sort", buildSortPayload(0L))
        }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrNull()
        errCode = resp?.number("err_code") ?: resp?.number("error_code") ?: resp?.number("errcode") ?: 0
    }
    return resp != null && resp.number("status") == 1 && errCode == 0
}

suspend fun MusicApiRepository.sortUserPlaylists(
    orderedPlaylists: List<Playlist>,
    isCreatedByMe: Boolean = true,
    totalVer: Long = 0L
): Boolean {
    val type = if (isCreatedByMe) 0 else 1
    val resourceArr = JsonArray()
    var sortIdx = 0
    orderedPlaylists.forEach { pl ->
        val lid = pl.resolveEffectiveListId()
        if (lid > 0L) {
            sortIdx += 1
            resourceArr.add(JsonObject().apply {
                addProperty("listid", lid)
                addProperty("type", type)
                addProperty("sort", sortIdx)
            })
        }
    }
    if (resourceArr.size() == 0) return false
    val effectiveVer = totalVer.takeIf { it > 0L } ?: orderedPlaylists.maxOfOrNull { it.totalVersion } ?: 0L
    val dataObj = JsonObject().apply {
        addProperty("total_ver", effectiveVer)
        add("data", resourceArr)
    }
    val resp = suspendRunCatching {
        callCloudListEncrypted("/v1/modify_list_sort", dataObj)
    }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrNull()
    val errCode = resp?.number("err_code") ?: resp?.number("error_code") ?: resp?.number("errcode") ?: 0
    return resp != null && resp.number("status") == 1 && errCode == 0
}
