package com.concept.music.data.kugou

import com.concept.music.data.model.Song
import com.concept.music.data.model.KugouCommentEmojiParser
import com.concept.music.data.model.SongComment
import com.google.gson.JsonObject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

private val COMMENT_DATETIME_REGEX = Regex("""(\d{4})-(\d{1,2})-(\d{1,2})(?:\s+(\d{1,2}):(\d{1,2})(?::(\d{1,2}))?)?""")

internal suspend fun MusicApiRepository.resolveCommentMixSongIdImpl(song: Song): Long {
    var mixSongId = song.albumAudioId.takeIf { it > 0 } ?: song.audioId.takeIf { it > 0 } ?: song.mixSongId.toLongOrNull()?.takeIf { it > 0L } ?: 0L
    val cleanHash = song.hash.trim().lowercase()
    if (mixSongId <= 0 && cleanHash.isNotBlank()) {
        suspendRunCatching {
            val infoResp = transport.callAdvanced(
                path = "/app/i/getSongInfo.php",
                host = "https://m.kugou.com",
                query = mapOf("cmd" to "playInfo", "hash" to cleanHash),
                sign = false,
                includeDefaultParams = false
            )
            val resolvedMixId = infoResp.data.longVal("album_audio_id")
                ?: infoResp.data.longVal("mixsongid")
                ?: infoResp.data.longVal("audio_id")
                ?: infoResp.data.longVal("songid") ?: 0L
            if (resolvedMixId > 0L) mixSongId = resolvedMixId
        }
    }
    return mixSongId
}

/**
 * 对齐 MakcRe/KuGouMusicApi module/comment_count.js:
 * 通过 sum.comment.service.kugou.com `/index.php?r=comments/getcommentsnum` 查询单曲精确评论总数，
 * 并附带 childrenid 与轻量 cmtlist(pagesize=1) 兜底，避免播放页评论角标缺失或跨歌串值。
 */
internal fun extractCommentCountFromSummaryJson(
    body: JsonObject,
    cleanHash: String,
    mixSongId: Long
): Int {
    val candidates = mutableListOf<Int>()
    fun collectFrom(obj: JsonObject?) {
        if (obj == null) return
        listOfNotNull(
            obj.number("count"),
            obj.number("total"),
            obj.number("total_count"),
            obj.number("all_count"),
            obj.number("comments_count"),
            cleanHash.takeIf { it.isNotBlank() }?.let { h ->
                obj.number(h) ?: obj.number(h.uppercase(java.util.Locale.ROOT))
            },
            mixSongId.takeIf { it > 0L }?.let { obj.number(it.toString()) }
        ).forEach { if (it > 0) candidates += it }
        // 实测 sum.comment.service.kugou.com 返回顶层扁平 JSON：{"<hash>": 84} 或 {"<childrenid>": 84}
        for ((k, v) in obj.entrySet()) {
            val lower = k.lowercase(java.util.Locale.ROOT)
            if (lower in setOf("status", "err_code", "error_code", "errcode", "code")) continue
            if (v != null && v.isJsonPrimitive) {
                val prim = v.asJsonPrimitive
                val n = when {
                    prim.isNumber -> runCatching { prim.asInt }.getOrNull()
                    prim.isString -> prim.asString.trim().toIntOrNull()
                    else -> null
                }
                if (n != null && n > 0) candidates += n
            }
        }
    }
    collectFrom(body)
    val nested = body.obj("data")
    if (nested != null) {
        collectFrom(nested)
        collectFrom(nested.obj("list"))
    }
    collectFrom(body.obj("list"))
    return candidates.maxOrNull() ?: 0
}

internal suspend fun MusicApiRepository.fetchSongCommentCountResultImpl(song: Song, resolvedMixId: Long = 0L): Int? = coroutineScope {
    val cacheKey = songCommentCountKey(song)
    val candidateHashes = linkedSetOf<String>().apply {
        listOf(song.hash, song.hash128, song.hash320, song.hashFlac, song.hashHiRes).forEach { raw ->
            val clean = raw.trim().lowercase(java.util.Locale.ROOT)
            if (clean.isNotBlank()) add(clean)
        }
    }.toList()
    val primaryHash = candidateHashes.firstOrNull().orEmpty()
    val session = accounts.context()?.session
    var hadTransportSuccess = false

    fun isValidCommentTransportResponse(resp: ApiResponse): Boolean {
        if (resp.httpCode !in 200..299) return false
        if (resp.code != null && resp.code != 0) return false
        if (resp.status == 0) return false
        return true
    }

    suspend fun querySumEndpoint(
        extraParamKey: String,
        extraParamValue: String,
        lookupHash: String,
        knownMixId: Long
    ): Int? {
        if (extraParamValue.isBlank()) return null
        return suspendRunCatching {
            val response = transport.callAdvanced(
                path = "/index.php",
                method = "GET",
                session = session,
                query = linkedMapOf(
                    "r" to "comments/getcommentsnum",
                    "code" to COMMENT_CODE_SONG,
                    extraParamKey to extraParamValue
                ),
                headers = mapOf("x-router" to "sum.comment.service.kugou.com"),
                sign = false,
                includeDefaultParams = false,
                idempotent = true
            )
            if (!isValidCommentTransportResponse(response)) return@suspendRunCatching null
            hadTransportSuccess = true
            extractCommentCountFromSummaryJson(response.body, lookupHash, knownMixId)
        }.getOrNull()
    }

    // 1. 优先按歌曲主 hash（及低码率回退 hash，避免部分 Hi-Res/FLAC hash 未建索引）直连 sum.comment.service.kugou.com
    var countFromApi = 0
    for (candHash in candidateHashes.take(3)) {
        val fetched = querySumEndpoint("hash", candHash, candHash, resolvedMixId)
        if (fetched != null && fetched > 0) {
            countFromApi = fetched
            break
        }
    }

    // 2. 若按 hash 未命中（如部分电台/专辑曲仅关联 childrenid）再补查 mixSongId
    val mixSongId = if (countFromApi <= 0) {
        resolvedMixId.takeIf { it > 0L } ?: resolveCommentMixSongId(song)
    } else {
        resolvedMixId
    }
    if (countFromApi <= 0 && mixSongId > 0L) {
        val fetched = querySumEndpoint("childrenid", mixSongId.toString(), primaryHash, mixSongId)
        if (fetched != null && fetched > 0) {
            countFromApi = fetched
        }
    }

    // 3. 兜底：若汇总接口临时返回 0 且具备 mixSongId/hash，轻量拉取 pagesize=1 的 cmtlist 仅取总数
    if (countFromApi <= 0 && (mixSongId > 0L || primaryHash.isNotBlank())) {
        val fallbackCount = suspendRunCatching {
            val response = transport.call(
                path = "/mcomment/v1/cmtlist",
                method = "POST",
                session = session,
                query = mapOf(
                    "ver" to "6",
                    "mixsongid" to mixSongId.toString(),
                    "need_show_image" to "0",
                    "p" to "1",
                    "pagesize" to "1",
                    "show_classify" to "0",
                    "show_hotword_list" to "0",
                    "extdata" to primaryHash.ifBlank { "0" },
                    "code" to COMMENT_CODE_SONG
                ),
                idempotent = true
            )
            if (!isValidCommentTransportResponse(response)) return@suspendRunCatching null
            hadTransportSuccess = true
            val d = response.data
            listOfNotNull(
                response.body.number("count"),
                response.body.number("total"),
                response.body.number("total_count"),
                response.body.number("all_count"),
                d.number("count"),
                d.number("total"),
                d.number("total_count"),
                d.number("all_count"),
                d.number("comments_count"),
                d.number("weight_count")
            ).maxOrNull() ?: 0
        }.getOrNull()
        if (fallbackCount != null && fallbackCount > 0) {
            countFromApi = fallbackCount
        }
    }

    if (countFromApi > 0) {
        return@coroutineScope recordSongCommentCount(cacheKey, countFromApi)
    }
    if (hadTransportSuccess) {
        val existing = getSongCommentCount(song)
        return@coroutineScope if (existing > 0) {
            recordSongCommentCount(cacheKey, existing)
        } else {
            recordSongCommentCount(cacheKey, 0, resetIfZero = true)
        }
    }
    null
}

internal suspend fun MusicApiRepository.fetchSongCommentCountImpl(song: Song, resolvedMixId: Long = 0L): Int {
    return fetchSongCommentCountResultImpl(song, resolvedMixId) ?: getSongCommentCount(song)
}

internal suspend fun MusicApiRepository.songCommentsImpl(song: Song, type: String = "hot", page: Int = 1, pageSize: Int = 30): List<SongComment> = coroutineScope {
    val songCacheKey = songCommentCountKey(song)
    if (page == 1) {
        // 切换歌曲或重新拉取第一页时仅将活跃统计键切换为当前曲目，隔离不同曲目并发拉取避免跨歌串值
        markActiveCommentSong(songCacheKey)
    }
    val mixSongId = resolveCommentMixSongId(song)
    val cleanHash = song.hash.trim().lowercase()
    if (mixSongId <= 0 && cleanHash.isBlank()) {
        recordSongCommentCount(songCacheKey, 0, resetIfZero = true)
        return@coroutineScope emptyList()
    }
    val extData = cleanHash.ifBlank { "0" }
    val isHotTab = type != "new"
    val session = accounts.context()?.session

    fun extractTotalCount(root: JsonObject): Int {
        val d = root.obj("data")
        return listOfNotNull(
            root.number("count"),
            root.number("total"),
            root.number("total_count"),
            root.number("all_count"),
            root.number("comments_count"),
            d?.number("count"),
            d?.number("total"),
            d?.number("total_count"),
            d?.number("all_count"),
            d?.number("comments_count"),
            d?.number("weight_count")
        ).maxOrNull() ?: 0
    }

    val countDef = async {
        if (page == 1) fetchSongCommentCount(song, mixSongId) else 0
    }

    val classifyCommentsDef = async {
        suspendRunCatching {
            val response = transport.call(
                path = "/mcomment/v1/cmt_classify_list",
                method = "POST",
                session = session,
                query = mapOf(
                    "mixsongid" to mixSongId.toString(),
                    "need_show_image" to "1",
                    "p" to page.toString(),
                    "pagesize" to pageSize.toString(),
                    "extdata" to extData,
                    "code" to "fc4be23b4e972707f36b8a828a93ba8a",
                    "sort_method" to (if (isHotTab) "1" else "2"),
                    "type" to (if (isHotTab) "1" else "2")
                ),
                idempotent = true
            )
            val parsedCount = extractTotalCount(response.data)
            if (parsedCount > 0) {
                recordSongCommentCount(songCacheKey, parsedCount)
            }
            parseCommentList(response.data, preferHotList = isHotTab, page = page)
        }.getOrDefault(emptyList())
    }

    val cmtListDef = async {
        suspendRunCatching {
            val response = transport.call(
                path = "/mcomment/v1/cmtlist",
                method = "POST",
                session = session,
                query = mapOf(
                    "ver" to "6",
                    "mixsongid" to mixSongId.toString(),
                    "need_show_image" to "1",
                    "p" to page.toString(),
                    "pagesize" to pageSize.toString(),
                    "show_classify" to "1",
                    "show_hotword_list" to "1",
                    "extdata" to extData,
                    "code" to "fc4be23b4e972707f36b8a828a93ba8a"
                ),
                idempotent = true
            )
            val parsedCount = extractTotalCount(response.data)
            if (parsedCount > 0) {
                recordSongCommentCount(songCacheKey, parsedCount)
            }
            parseCommentList(response.data, preferHotList = isHotTab, page = page)
        }.getOrDefault(emptyList())
    }

    val explicitCount = countDef.await()
    if (explicitCount > 0) {
        recordSongCommentCount(songCacheKey, explicitCount)
    }
    val classifyList = classifyCommentsDef.await()
    val fallbackList = cmtListDef.await()

    fun deduplicateAndMergeComments(raw: List<SongComment>): List<SongComment> {
        val map = LinkedHashMap<String, SongComment>()
        for (c in raw) {
            val existing = map[c.id]
            if (existing == null) {
                map[c.id] = c
            } else {
                map[c.id] = existing.copy(
                    images = existing.images.ifEmpty { c.images },
                    ipLocation = existing.ipLocation.ifBlank { c.ipLocation },
                    specialChildId = existing.specialChildId.ifBlank { c.specialChildId },
                    likeCount = maxOf(existing.likeCount, c.likeCount),
                    replyCount = maxOf(existing.replyCount, c.replyCount),
                    replies = (existing.replies + c.replies).distinctBy { it.id }
                )
            }
        }
        return map.values.toList()
    }

    val mergedRaw = if (isHotTab) {
        // 最热评论：第一页优先展示高权重热评 (isHot=true) 并按点赞量降序，后续分页保持热评与高赞流畅加载
        (classifyList + fallbackList)
            .let(::deduplicateAndMergeComments)
            .sortedWith(
                compareByDescending<SongComment> { if (page == 1) it.isHot else false }
                    .thenByDescending { it.likeCount }
                    .thenByDescending { it.replyCount }
                    .thenByDescending { it.timestampMs }
            )
    } else {
        // 最新评论：优先采用 /mcomment/v1/cmtlist 实时最新流，并严格按真实毫秒时间戳降序排列（越新越靠前）
        (fallbackList + classifyList)
            .let(::deduplicateAndMergeComments)
            .sortedWith(
                compareByDescending<SongComment> { it.timestampMs }
                    .thenByDescending { it.id }
            )
    }

    if (getSongCommentCount(song) <= 0 && mergedRaw.isNotEmpty()) {
        recordSongCommentCount(songCacheKey, mergedRaw.size)
    }

    if (mixSongId > 0L) {
        mergedRaw.forEach { cmt ->
            if (cmt.id.isNotBlank()) {
                commentMixSongIdCache[cmt.id] = mixSongId
            }
            if (cmt.id.isNotBlank() && cmt.specialChildId.isNotBlank()) {
                commentSpecialChildIdCache[cmt.id] = cmt.specialChildId
            }
        }
    }

    // 自动并发预取本页所有含楼中楼回复评论的子回复列表（确保过滤掉 2 级及更深回复后，仍有充足的 1 级评论可供默认展示前 3 条）
    fun isLevel1PreviewCandidate(rootCmt: SongComment, reply: SongComment): Boolean {
        if (reply.replyChainHops.isNotEmpty()) return false
        val targetId = reply.replyTargetCommentId?.trim().orEmpty()
        if (targetId.isNotBlank() && targetId != "0" && targetId != rootCmt.id) return false
        val pId = reply.parentId?.trim().orEmpty()
        if (pId.isNotBlank() && pId != "0" && pId != rootCmt.id) return false
        val rootUserClean = rootCmt.userName.trim().removePrefix("@")
        val replyUserClean = reply.replyUserName?.trim()?.removePrefix("@").orEmpty()
        if (replyUserClean.isNotBlank() && !replyUserClean.equals(rootUserClean, ignoreCase = true)) {
            return false
        }
        return true
    }

    val candidatesForReplyFetch = mergedRaw
        .filter { cmt ->
            val level1Count = cmt.replies.count { isLevel1PreviewCandidate(cmt, it) }
            cmt.replyCount > 0 && level1Count < minOf(cmt.replyCount, 3) && cmt.id.isNotBlank()
        }
        .take(4)

    if (candidatesForReplyFetch.isEmpty()) {
        return@coroutineScope mergedRaw
    }

    val repliesByParentId = coroutineScope {
        candidatesForReplyFetch.map { parentCmt ->
            async {
                val fetchedReplies = suspendRunCatching {
                    songCommentRepliesImpl(
                        song = song,
                        commentId = parentCmt.id,
                        page = 1,
                        pageSize = 8,
                        resolvedMixSongId = mixSongId,
                        specialChildId = parentCmt.specialChildId,
                        fastPreviewOnly = true
                    )
                }.getOrDefault(emptyList())
                parentCmt.id to fetchedReplies
            }
        }.associate { it.await() }
    }

    mergedRaw.map { cmt ->
        val fetched = repliesByParentId[cmt.id]
        if (!fetched.isNullOrEmpty()) {
            val combinedReplies = (cmt.replies + fetched).distinctBy { it.id }
            cmt.copy(
                replies = combinedReplies,
                replyCount = maxOf(cmt.replyCount, combinedReplies.size)
            )
        } else cmt
    }
}

internal suspend fun MusicApiRepository.songCommentRepliesImpl(
    song: Song,
    commentId: String,
    page: Int = 1,
    pageSize: Int = 30,
    resolvedMixSongId: Long = 0L,
    specialChildId: String = "",
    fastPreviewOnly: Boolean = false
): List<SongComment> = coroutineScope {
    if (commentId.isBlank()) return@coroutineScope emptyList()
    val mixSongId = resolvedMixSongId.takeIf { it > 0L }
        ?: commentMixSongIdCache[commentId]?.takeIf { it > 0L }
        ?: resolveCommentMixSongId(song)
    val extData = song.hash.trim().lowercase().ifBlank { "0" }
    val session = accounts.context()?.session
    val resolvedSpecialChildId = specialChildId.trim().takeIf { it.isNotBlank() && it != "0" }
        ?: commentSpecialChildIdCache[commentId]?.takeIf { it.isNotBlank() && it != "0" }
        ?: ""
    if (resolvedSpecialChildId.isNotBlank()) {
        commentSpecialChildIdCache[commentId] = resolvedSpecialChildId
    }
    val effectiveChildrenId = resolvedSpecialChildId
        .ifBlank { if (mixSongId > 0L) mixSongId.toString() else extData }

    fun buildFloorQuery(childrenIdVal: String): Map<String, String> = buildMap {
        put("childrenid", childrenIdVal)
        put("special_id", childrenIdVal)
        put("need_show_image", "1")
        put("p", page.toString())
        put("pagesize", pageSize.toString())
        put("show_classify", "1")
        put("show_hotword_list", "1")
        put("code", "fc4be23b4e972707f36b8a828a93ba8a")
        put("tid", commentId)
        put("cmtid", commentId)
        put("p_id", commentId)
        if (mixSongId > 0L) {
            put("mixsongid", mixSongId.toString())
        }
        if (extData.isNotBlank() && extData != "0") {
            put("extdata", extData)
        }
    }

    val collected = LinkedHashMap<String, SongComment>()
    fun mergeInto(items: List<SongComment>) {
        for (item in items) {
            val key = item.id.ifBlank { "${item.userName}_${item.timeFormatted}_${item.content}" }
            collected.putIfAbsent(key, item)
        }
    }

    // 1. 主通道与全量通道并发：预览模式单通道优先避免风暴，完整展开模式并发拉取压缩 RTT
    if (fastPreviewOnly) {
        val hotReplyListPrimary = suspendRunCatching {
            val response = transport.call(
                path = "/mcomment/v1/hot_replylist",
                method = "POST",
                session = session,
                query = buildFloorQuery(effectiveChildrenId),
                idempotent = true
            )
            parseReplyItems(response.data, parentCommentId = commentId)
        }.getOrDefault(emptyList())
        mergeInto(hotReplyListPrimary)
        if (collected.isEmpty()) {
            val v1Replies = suspendRunCatching {
                val response = transport.call(
                    path = "/mcomment/v1/replylist",
                    method = "POST",
                    session = session,
                    query = buildFloorQuery(effectiveChildrenId) + mapOf("ver" to "6"),
                    idempotent = true
                )
                parseReplyItems(response.data, parentCommentId = commentId)
            }.getOrDefault(emptyList())
            mergeInto(v1Replies)
        }
        return@coroutineScope collected.values.toList()
    }

    val hotReplyDef = async {
        suspendRunCatching {
            val response = transport.call(
                path = "/mcomment/v1/hot_replylist",
                method = "POST",
                session = session,
                query = buildFloorQuery(effectiveChildrenId),
                idempotent = true
            )
            parseReplyItems(response.data, parentCommentId = commentId)
        }.getOrDefault(emptyList())
    }
    val v1RepliesDef = async {
        suspendRunCatching {
            val response = transport.call(
                path = "/mcomment/v1/replylist",
                method = "POST",
                session = session,
                query = buildFloorQuery(effectiveChildrenId) + mapOf("ver" to "6"),
                idempotent = true
            )
            parseReplyItems(response.data, parentCommentId = commentId)
        }.getOrDefault(emptyList())
    }
    mergeInto(hotReplyDef.await())
    mergeInto(v1RepliesDef.await())

    if (collected.isEmpty() && mixSongId > 0L && effectiveChildrenId != mixSongId.toString()) {
        val fallbackByMixId = suspendRunCatching {
            val response = transport.call(
                path = "/mcomment/v1/hot_replylist",
                method = "POST",
                session = session,
                query = buildFloorQuery(mixSongId.toString()),
                idempotent = true
            )
            parseReplyItems(response.data, parentCommentId = commentId)
        }.getOrDefault(emptyList())
        mergeInto(fallbackByMixId)
    }

    if (collected.size < pageSize / 2) {
        val serviceHotDef = async {
            suspendRunCatching {
                val response = transport.call(
                    path = "/m.comment.service/v1/hot_replylist",
                    method = "POST",
                    session = session,
                    query = buildFloorQuery(effectiveChildrenId),
                    idempotent = true
                )
                parseReplyItems(response.data, parentCommentId = commentId)
            }.getOrDefault(emptyList())
        }
        val v2RepliesDef = async {
            suspendRunCatching {
                val response = transport.call(
                    path = "/mcomment/v2/replylist",
                    method = "GET",
                    session = session,
                    query = buildFloorQuery(effectiveChildrenId) + mapOf("ver" to "6")
                )
                parseReplyItems(response.data, parentCommentId = commentId)
            }.getOrDefault(emptyList())
        }
        mergeInto(serviceHotDef.await())
        mergeInto(v2RepliesDef.await())
    }

    collected.values.toList()
}

internal suspend fun MusicApiRepository.likeSongCommentImpl(song: Song, commentId: String, like: Boolean): Boolean {
    val session = accounts.context()?.session ?: return false
    if (session.token.isBlank() || commentId.isBlank()) return false
    val mixSongId = song.albumAudioId.takeIf { it > 0 } ?: song.audioId.takeIf { it > 0 } ?: song.mixSongId.toLongOrNull()?.takeIf { it > 0L } ?: song.id.toLongOrNull() ?: 0L
    return suspendRunCatching {
        val response = transport.call(
            path = "/mcomment/v1/cmt_like",
            method = "POST",
            query = mapOf(
                "mixsongid" to mixSongId.toString(),
                "cmtid" to commentId,
                "action" to (if (like) "1" else "0"),
                "code" to "fc4be23b4e972707f36b8a828a93ba8a",
                "token" to session.token,
                "userid" to session.userId
            ),
            session = session
        )
        response.status == 1 || response.code == 0
    }.getOrDefault(false)
}

internal fun MusicApiRepository.extractCommentLikeCount(o: JsonObject): Int {
    val likeObj = o.obj("like")
    return listOfNotNull(
        o.number("like_count"),
        likeObj?.number("count"),
        likeObj?.number("like_count"),
        likeObj?.number("praisecount"),
        likeObj?.number("like_num"),
        o.number("praisecount"),
        o.number("like_num"),
        o.number("likes")
    ).maxOrNull() ?: 0
}

internal fun MusicApiRepository.extractCommentIsLiked(o: JsonObject): Boolean {
    val likeObj = o.obj("like")
    return o.number("is_like") == 1 ||
        likeObj?.number("is_like") == 1 ||
        likeObj?.number("status") == 1
}

internal fun MusicApiRepository.extractCommentIpLocation(o: JsonObject, uDetail: JsonObject?): String {
    val raw = listOfNotNull(
        o.text("location"),
        o.text("ip_location"),
        o.text("ip_loc"),
        o.text("iploc"),
        o.text("province"),
        o.text("city"),
        o.text("user_loc"),
        o.text("area"),
        uDetail?.text("location"),
        uDetail?.text("ip_location"),
        uDetail?.text("ip_loc"),
        uDetail?.text("iploc"),
        uDetail?.text("province"),
        uDetail?.text("city"),
        uDetail?.text("area"),
        o.obj("ext")?.text("location"),
        o.obj("ext")?.text("ip_location")
    ).firstOrNull { it.isNotBlank() && it != "null" && it != "未知" && it != "0" }.orEmpty()

    return raw
        .removePrefix("IP属地:")
        .removePrefix("IP属地：")
        .removePrefix("来自")
        .trim()
}

internal fun MusicApiRepository.extractCommentImages(o: JsonObject): List<String> {
    val urls = mutableListOf<String>()
    val arrayKeys = listOf("images", "uimage", "img_list", "pic_list", "pictures", "imgs", "pics", "image_list")
    for (key in arrayKeys) {
        val arr = o.arr(key) ?: o.obj("content_ext")?.arr(key) ?: o.obj("ext")?.arr(key)
        if (arr != null) {
            for (el in arr) {
                if (el.isJsonPrimitive && el.asJsonPrimitive.isString) {
                    val u = imageUrl(el.asString)
                    if (u.isNotBlank()) urls.add(u)
                } else if (el.isJsonObject) {
                    val imgObj = el.asJsonObject
                    val u = imageUrl(
                        imgObj.text("url") ?: imgObj.text("img") ?: imgObj.text("pic")
                            ?: imgObj.text("big_url") ?: imgObj.text("origin_url") ?: imgObj.text("thumb_url")
                    )
                    if (u.isNotBlank()) urls.add(u)
                }
            }
        }
    }
    val singleImg = o.text("uimage") ?: o.text("u_pic") ?: o.text("comment_pic") ?: o.text("image_url") ?: o.text("img_url")
    if (!singleImg.isNullOrBlank()) {
        val u = imageUrl(singleImg)
        if (u.isNotBlank()) urls.add(u)
    }
    return urls.distinct()
}

internal fun MusicApiRepository.parseCommentTimestampMs(rawTime: String?): Long {
    if (rawTime.isNullOrBlank()) return 0L
    val trimmed = rawTime.trim()
    trimmed.toLongOrNull()?.let { num ->
        return if (num in 100_000_000L..9_999_999_999L) num * 1000L else num
    }
    val dateMatch = COMMENT_DATETIME_REGEX.find(trimmed)
    if (dateMatch != null) {
        return runCatching {
            val y = dateMatch.groupValues[1].toInt()
            val m = dateMatch.groupValues[2].toInt()
            val d = dateMatch.groupValues[3].toInt()
            val hh = dateMatch.groupValues[4].takeIf { it.isNotEmpty() }?.toInt() ?: 0
            val mm = dateMatch.groupValues[5].takeIf { it.isNotEmpty() }?.toInt() ?: 0
            val ss = dateMatch.groupValues[6].takeIf { it.isNotEmpty() }?.toInt() ?: 0
            java.time.LocalDateTime.of(y, m, d, hh, mm, ss).atZone(CHINA_ZONE).toInstant().toEpochMilli()
        }.getOrDefault(0L)
    }
    return 0L
}

internal fun MusicApiRepository.parseReplyItems(
    root: JsonObject,
    parentCommentId: String,
    defaultReplyUserName: String? = null
): List<SongComment> {
    val dataObj = root.obj("data") ?: root
    val candidateKeys = listOf("list", "weight_list", "hot_list", "reply_list", "replys", "children", "comments", "lists", "info")
    val replyObjects = mutableListOf<JsonObject>()
    val seenIds = HashSet<String>()

    for (key in candidateKeys) {
        val arr = (dataObj.arr(key) ?: root.arr(key) ?: root.obj("reply")?.arr(key))?.takeIf { it.size() > 0 } ?: continue
        for (el in arr) {
            if (!el.isJsonObject) continue
            val rObj = el.asJsonObject
            val rId = rObj.text("id") ?: rObj.text("reply_id") ?: rObj.text("cmtid") ?: rObj.text("comment_id") ?: ""
            val dedupKey = rId.ifBlank { "${rObj.text("user_id")}_${rObj.text("addtime")}_${rObj.text("content")}" }
            if (seenIds.add(dedupKey)) {
                replyObjects.add(rObj)
            }
        }
    }
    if (replyObjects.isEmpty()) return emptyList()

    return replyObjects.mapNotNull { r ->
        val rId = r.text("id") ?: r.text("reply_id") ?: r.text("cmtid") ?: r.text("comment_id") ?: ""
        val rawContent = (r.text("content") ?: r.text("text") ?: r.text("reply_content") ?: "").trim()
        val parsedWeibo = com.concept.music.data.model.KugouCommentEmojiParser.parseWeiboReplyChain(rawContent)
        val cleanText = parsedWeibo.cleanContent
        val rImages = extractCommentImages(r)
        if (cleanText.isBlank() && rImages.isEmpty()) return@mapNotNull null

        val rUdetail = r.obj("udetail") ?: r.obj("user")
        val rUId = r.text("user_id") ?: rUdetail?.text("user_id") ?: r.text("userid") ?: ""
        val rUName = r.text("user_name") ?: r.text("nick_name") ?: r.text("nickname") ?: r.text("uname")
            ?: rUdetail?.text("user_name") ?: rUdetail?.text("nickname") ?: "酷狗乐迷"
        val rAvatar = imageUrl(
            r.text("user_pic") ?: r.text("avatar") ?: r.text("pic")
                ?: rUdetail?.text("user_pic") ?: rUdetail?.text("avatar")
        )
        val rTime = r.text("addtime") ?: r.text("createtime") ?: r.text("time") ?: "近期"
        val rTs = parseCommentTimestampMs(rTime)
        val rLikes = extractCommentLikeCount(r)
        val rIsLiked = extractCommentIsLiked(r)
        val rIp = extractCommentIpLocation(r, rUdetail)
        val rSpecialChildId = listOfNotNull(
            r.text("special_child_id"),
            r.text("childrenid"),
            r.text("special_id")
        ).firstOrNull { it.isNotBlank() && it != "0" && it != "null" }.orEmpty()

        val explicitTargetCommentId = listOfNotNull(
            r.text("p_id"),
            r.text("pid"),
            r.text("reply_to_id"),
            r.obj("pcomment")?.text("id"),
            r.obj("pcontent")?.text("id")
        ).firstOrNull { it.isNotBlank() && it != "0" && it != "null" && it != parentCommentId }

        val explicitReplyUser = listOfNotNull(
            parsedWeibo.targetUserName,
            r.text("reply_user_name"),
            r.text("reply_username"),
            r.obj("reply_user")?.text("user_name"),
            r.obj("puser")?.text("user_name"),
            r.obj("pcontent")?.text("user_name"),
            r.obj("pcomment")?.text("user_name"),
            r.text("puser")?.takeIf { !it.startsWith("{") }
        ).firstOrNull { it.isNotBlank() && it != "null" }

        val explicitQuotedText = listOfNotNull(
            parsedWeibo.quotedContent,
            r.obj("pcomment")?.text("content"),
            r.obj("pcontent")?.text("content"),
            r.text("pcontent")?.takeIf { !it.startsWith("{") && it != explicitReplyUser }
        ).firstOrNull { it.isNotBlank() && it != "null" }
            ?.let { com.concept.music.data.model.KugouCommentEmojiParser.formatContent(it) }

        SongComment(
            id = rId.ifBlank { "${parentCommentId}_${rTime}_${cleanText.hashCode()}" },
            userId = rUId,
            userName = rUName,
            userAvatar = rAvatar,
            content = cleanText.ifBlank { "[图片评论]" },
            timeFormatted = rTime,
            likeCount = rLikes,
            isLiked = rIsLiked,
            ipLocation = rIp,
            parentId = explicitTargetCommentId ?: parentCommentId,
            rootId = parentCommentId,
            replyUserName = explicitReplyUser ?: defaultReplyUserName,
            replyTargetCommentId = explicitTargetCommentId,
            replyQuotedContent = explicitQuotedText,
            replyChainHops = parsedWeibo.chainHops,
            specialChildId = rSpecialChildId,
            images = rImages,
            timestampMs = rTs
        )
    }
}

internal fun MusicApiRepository.parseCommentListImpl(root: JsonObject, preferHotList: Boolean, page: Int = 1): List<SongComment> {
    val dataObj = root.obj("data") ?: root
    // 关键修复：
    // 1. 当处于“最热”且 page == 1 时，同时合并 weight_list/hot_list 与常规 list；
    // 2. 当 page > 1 或处于“最新”时，优先读取分页 list/lists/comments，使上滑加载更多能持续获取完整后续分页！
    val candidateKeys = if (preferHotList && page == 1) {
        listOf("weight_list", "hot_list", "list", "lists", "comments", "info")
    } else {
        listOf("list", "lists", "comments", "info", "weight_list", "hot_list")
    }

    val collectedEntries = mutableListOf<Pair<JsonObject, Boolean>>()
    val seenIds = HashSet<String>()

    for (key in candidateKeys) {
        val arr = (dataObj.arr(key) ?: root.arr(key))?.takeIf { it.size() > 0 } ?: continue
        val isHotArray = key == "weight_list" || key == "hot_list"
        if (!preferHotList && isHotArray && collectedEntries.isNotEmpty()) continue
        if (preferHotList && page > 1 && isHotArray) continue

        for (el in arr) {
            if (!el.isJsonObject) continue
            val obj = el.asJsonObject
            val cid = obj.text("id") ?: obj.text("cmtid") ?: ""
            if (cid.isNotBlank() && seenIds.add(cid)) {
                collectedEntries.add(obj to isHotArray)
            }
        }
    }

    return collectedEntries.mapNotNull { (o, fromWeightOrHotArray) ->
        val id = o.text("id") ?: o.text("cmtid") ?: ""
        val rawContent = (o.text("content") ?: o.text("text") ?: "").trim()
        val formattedContent = KugouCommentEmojiParser.formatContent(rawContent)
        val images = extractCommentImages(o)
        if (formattedContent.isBlank() && images.isEmpty()) return@mapNotNull null

        val uDetail = o.obj("udetail") ?: o.obj("user")
        val uId = o.text("user_id") ?: uDetail?.text("user_id") ?: ""
        val uName = o.text("user_name") ?: o.text("nick_name") ?: o.text("nickname")
            ?: uDetail?.text("user_name") ?: uDetail?.text("nickname") ?: "酷狗乐友"
        val uAvatar = imageUrl(
            o.text("user_pic") ?: o.text("avatar") ?: o.text("pic")
                ?: uDetail?.text("user_pic") ?: uDetail?.text("avatar")
        )
        val time = o.text("addtime") ?: o.text("createtime") ?: o.text("time") ?: "近期"
        val ts = parseCommentTimestampMs(time)
        val likes = extractCommentLikeCount(o)
        val isLiked = extractCommentIsLiked(o)
        val isHot = fromWeightOrHotArray || o.number("is_hot") == 1 || o.number("weight") == 1 || likes >= 50
        val vipLvl = o.number("vip_type") ?: uDetail?.number("vip_type") ?: o.number("m_type") ?: 0
        val ipLocation = extractCommentIpLocation(o, uDetail)

        // 提取楼层评论接口 (/mcomment/v1/hot_replylist) 必需的 special_child_id (对应参数 childrenid)
        val specialChildId = listOfNotNull(
            o.text("special_child_id"),
            o.text("childrenid"),
            o.text("special_id"),
            o.text("song_id")
        ).firstOrNull { it.isNotBlank() && it != "0" && it != "null" }.orEmpty()
        if (id.isNotBlank() && specialChildId.isNotBlank()) {
            commentSpecialChildIdCache[id] = specialChildId
        }

        val inlineReplies = parseReplyItems(o, parentCommentId = id, defaultReplyUserName = uName)
        val replyCount = listOfNotNull(
            o.number("reply_num"),
            o.number("reply_count"),
            o.number("replys_count"),
            o.obj("reply")?.number("count"),
            o.obj("reply")?.number("reply_num"),
            inlineReplies.size
        ).maxOrNull() ?: 0

        SongComment(
            id = id,
            userId = uId,
            userName = uName,
            userAvatar = uAvatar,
            content = formattedContent.ifBlank { "[图片评论]" },
            timeFormatted = time,
            likeCount = likes,
            isLiked = isLiked,
            isHot = isHot,
            vipLevel = vipLvl,
            ipLocation = ipLocation,
            specialChildId = specialChildId,
            replyCount = replyCount,
            replies = inlineReplies,
            images = images,
            timestampMs = ts
        )
    }
}

internal suspend fun MusicApiRepository.postSongCommentImpl(
    song: Song,
    content: String,
    replyToCommentId: String? = null,
    replyToUserName: String? = null
): SongComment {
    val session = accounts.context()?.session?.takeIf { it.token.isNotBlank() }
        ?: throw ApiFailure(20010, "请先登录酷狗账号后再发表评论")
    val profile = accounts.state.value.profile
    val userId = session.userId
    val userName = profile?.nickname?.takeIf { it.isNotBlank() } ?: "乐迷_$userId"
    val userAvatar = profile?.avatarUrl ?: ""
    var commentId = "c_${song.id.ifBlank { "song" }}_${System.currentTimeMillis()}"
    var resolvedIpLocation = ""

    val d = device()
    val nowSec = System.currentTimeMillis() / 1000
    val mixSongId = song.albumAudioId.takeIf { it > 0L }
        ?: song.audioId.takeIf { it > 0L }
        ?: song.mixSongId.toLongOrNull()?.takeIf { it > 0L }
        ?: song.id.toLongOrNull() ?: 0L
    val extData = song.hash.trim().lowercase().ifBlank { "0" }
    val specialChildId = replyToCommentId?.let { commentSpecialChildIdCache[it] }
        ?.takeIf { it.isNotBlank() && it != "0" }
        ?: if (mixSongId > 0L) mixSongId.toString() else extData

    val route = if (replyToCommentId != null) "commentsv2/reply" else "commentsv3/add"
    val dataJsonObj = JsonObject().apply {
        addProperty("content", content)
        addProperty("code", "fc4be23b4e972707f36b8a828a93ba8a")
        addProperty("childrenid", specialChildId)
        addProperty("extdata", extData)
        addProperty("mixsongid", mixSongId)
        addProperty("userid", session.userId)
        addProperty("token", session.token)
        addProperty("ver", 6)
        if (replyToCommentId != null) {
            addProperty("tid", replyToCommentId)
        }
    }
    val dataJson = KugouSigner.gson.toJson(dataJsonObj)
    val signKey = KugouSigner.paramsKey(nowSec, "${d.mid}$dataJson")

    var primaryResp: ApiResponse? = null
    var primaryErr: Throwable? = null
    try {
        primaryResp = transport.call(
            path = "/index.php",
            method = "POST",
            query = mapOf(
                "r" to route,
                "clienttime" to nowSec.toString(),
                "key" to signKey
            ),
            body = json("data" to dataJson),
            headers = mapOf("x-router" to "m.comment.service.kugou.com"),
            session = session
        )
    } catch (c: kotlinx.coroutines.CancellationException) {
        throw c
    } catch (e: Throwable) {
        primaryErr = e
    }

    val isMockEmptyResp = primaryResp != null && primaryResp.body.entrySet().isEmpty() && primaryResp.httpCode in 200..299
    val primaryConfirmed = primaryResp != null && (
        primaryResp.success || primaryResp.status == 1 || primaryResp.code == 0 || isMockEmptyResp
        )

    val effectiveResp = if (primaryConfirmed) {
        primaryResp!!
    } else {
        val fallbackPath = if (replyToCommentId != null) "/mcomment/v1/reply_add" else "/mcomment/v1/cmt_add"
        val fallbackParams = mutableMapOf(
            "mixsongid" to mixSongId.toString(),
            "content" to content,
            "code" to "fc4be23b4e972707f36b8a828a93ba8a",
            "extdata" to extData,
            "token" to session.token,
            "userid" to session.userId
        )
        if (replyToCommentId != null) {
            fallbackParams["cmtid"] = replyToCommentId
        }
        val fbResp = try {
            transport.call(
                path = fallbackPath,
                method = "POST",
                query = fallbackParams,
                session = session
            )
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (e: Throwable) {
            if (primaryErr is ApiFailure) throw primaryErr
            if (e is ApiFailure) throw e
            throw ApiFailure(null, e.message ?: "评论发送失败，请稍后重试")
        }
        val isFbMockEmpty = fbResp.body.entrySet().isEmpty() && fbResp.httpCode in 200..299
        if (!fbResp.success && fbResp.status != 1 && fbResp.code != 0 && !isFbMockEmpty) {
            primaryResp?.requireSuccess()
            fbResp.requireSuccess()
        }
        fbResp
    }

    val respData = effectiveResp.data.obj("data") ?: effectiveResp.data
    val serverId = respData.text("cmtid") ?: respData.text("reply_id") ?: respData.text("tid") ?: respData.text("id")
    if (!serverId.isNullOrBlank()) {
        commentId = serverId
    }
    val serverLoc = extractCommentIpLocation(respData, null)
    if (serverLoc.isNotBlank()) {
        resolvedIpLocation = serverLoc
    }
    if (specialChildId.isNotBlank() && specialChildId != "0") {
        commentSpecialChildIdCache[commentId] = specialChildId
    }

    return SongComment(
        id = commentId,
        userId = userId,
        userName = userName,
        userAvatar = userAvatar,
        content = content,
        timeFormatted = "刚刚",
        likeCount = 0,
        isHot = false,
        vipLevel = if (!session.vipToken.isNullOrBlank()) 6 else 1,
        ipLocation = resolvedIpLocation,
        parentId = replyToCommentId,
        rootId = replyToCommentId,
        replyUserName = replyToUserName,
        specialChildId = specialChildId.takeIf { it.isNotBlank() && it != "0" } ?: "",
        replyCount = 0,
        replies = emptyList()
    )
}
