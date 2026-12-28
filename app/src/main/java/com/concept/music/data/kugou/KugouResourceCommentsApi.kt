package com.concept.music.data.kugou

import com.concept.music.data.model.CommentTargetType
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongComment
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.Locale

private fun extractResolvedCommentResource(resp: ApiResponse): Pair<String, String> {
    val d = resp.data
    val topId = d.text("childrenid") ?: d.text("special_child_id") ?: resp.body.text("childrenid") ?: ""
    val topName = d.text("childrenname") ?: d.text("special_child_name") ?: ""
    val firstItem = (d.arr("list") ?: d.arr("weight_list") ?: d.arr("hot_list"))
        ?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
    val itemId = firstItem?.text("special_child_id") ?: firstItem?.text("childrenid") ?: ""
    val itemName = firstItem?.text("special_child_name") ?: firstItem?.text("childrenname") ?: ""
    return (topId.ifBlank { itemId }) to (topName.ifBlank { itemName })
}

suspend fun MusicApiRepository.deleteComment(
    targetType: CommentTargetType,
    targetId: String,
    commentId: String,
    tid: String? = null,
    song: Song? = null
): Boolean = auth { ctx ->
    val session = ctx.session
    if (session.token.isBlank()) throw ApiFailure(20010, "请先登录酷狗账号后再删除评论")
    val d = device()
    val code = targetType.commentPoolCode()
    val cleanTargetId = targetId.trim().takeIf { it.isNotBlank() && it != "0" }
    val cacheKey = "${targetType.name}:${cleanTargetId.orEmpty()}"
    val cachedResource = commentResolvedResourceCache[cacheKey]

    val preferredTargetId = if (targetType == CommentTargetType.SONG && cleanTargetId != null && hex32HashRegex.matches(cleanTargetId)) {
        null
    } else {
        cleanTargetId
    }
    val resolvedChildrenId = commentSpecialChildIdCache[commentId]?.takeIf { it.isNotBlank() && it != "0" }
        ?: cachedResource?.first?.takeIf { it.isNotBlank() && it != "0" }
        ?: preferredTargetId
        ?: song?.let { suspendRunCatching { resolveCommentMixSongId(it) }.getOrDefault(0L).takeIf { id -> id > 0L }?.toString() }
        ?: cleanTargetId
        ?: song?.hash?.trim()?.lowercase(Locale.ROOT)
        ?: return@auth false

    suspend fun sendDelRequest(childrenIdVal: String): ApiResponse {
        val nowSec = System.currentTimeMillis() / 1000
        val query = linkedMapOf(
            "r" to "commentsv2/delcomment",
            "code" to code,
            "childrenid" to childrenIdVal,
            "cid" to commentId,
            "kugouid" to session.userId,
            "ver" to "6",
            "clienttoken" to session.token,
            "appid" to KugouSigner.APP_ID.toString(),
            "clientver" to KugouSigner.CLIENT_VERSION.toString(),
            "mid" to d.mid,
            "clienttime" to nowSec.toString(),
            "key" to KugouSigner.paramsKey(nowSec, d.mid),
            "uuid" to "-",
            "dfid" to d.dfid.ifBlank { "-" }
        )
        if (!tid.isNullOrBlank()) {
            query["tid"] = tid
        }
        return transport.callAdvanced(
            path = "/index.php",
            session = session,
            query = query,
            method = "GET",
            headers = mapOf("x-router" to "m.comment.service.kugou.com"),
            sign = false,
            includeDefaultParams = false
        )
    }

    var resp = sendDelRequest(resolvedChildrenId)
    if (resp.code == 20010) throw ApiFailure(20010, resp.errorMsg())
    val isMockEmpty = resp.body.entrySet().isEmpty() && resp.httpCode in 200..299
    if (!resp.success && !isMockEmpty && cleanTargetId != null && cleanTargetId != resolvedChildrenId) {
        resp = sendDelRequest(cleanTargetId)
    }
    resp.success || (resp.body.entrySet().isEmpty() && resp.httpCode in 200..299)
}

internal fun isResourceLevel1PreviewCandidate(rootCmt: SongComment, reply: SongComment): Boolean {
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

suspend fun MusicApiRepository.fetchResourceComments(
    targetType: CommentTargetType,
    resourceId: String,
    type: String = "hot",
    page: Int = 1,
    pageSize: Int = 30,
    prefetchFloorPreviews: Boolean = true
): Pair<Int, List<SongComment>> = coroutineScope {
    val cleanId = resourceId.trim()
    if (cleanId.isEmpty()) return@coroutineScope 0 to emptyList()
    val session = accounts.context()?.session
    val code = targetType.commentPoolCode()
    val isHotTab = type != "new"
    val params = linkedMapOf(
        "childrenid" to cleanId,
        "need_show_image" to "1",
        "p" to page.coerceAtLeast(1).toString(),
        "pagesize" to pageSize.coerceIn(1, 50).toString(),
        "show_classify" to "1",
        "show_hotword_list" to "1",
        "sort" to if (isHotTab) "2" else "1",
        "code" to code
    )
    if (targetType == CommentTargetType.PLAYLIST) {
        params["content_type"] = "0"
        params["tag"] = "5"
    }
    val resp = transport.call(
        path = "/m.comment.service/v1/cmtlist",
        session = session,
        method = "POST",
        query = params,
        idempotent = true
    )
    val (resolvedCid, resolvedName) = extractResolvedCommentResource(resp)
    if (resolvedCid.isNotBlank() || resolvedName.isNotBlank()) {
        val prev = commentResolvedResourceCache["${targetType.name}:$cleanId"]
        commentResolvedResourceCache["${targetType.name}:$cleanId"] =
            (resolvedCid.ifBlank { prev?.first ?: cleanId }) to (resolvedName.ifBlank { prev?.second.orEmpty() })
    }
    val total = listOfNotNull(
        resp.body.number("count"),
        resp.body.number("total"),
        resp.data.number("count"),
        resp.data.number("total"),
        resp.data.number("total_count")
    ).maxOrNull() ?: 0
    val rawList = parseCommentList(resp.data, preferHotList = isHotTab, page = page)
    val effectiveSpecialId = resolvedCid.ifBlank { cleanId }
    val normalizedList = rawList.map { cmt ->
        val sid = cmt.specialChildId.takeIf { it.isNotBlank() && it != "0" } ?: effectiveSpecialId
        if (cmt.id.isNotBlank() && sid.isNotBlank()) {
            commentSpecialChildIdCache[cmt.id] = sid
        }
        if (cmt.specialChildId.isBlank() && sid.isNotBlank()) cmt.copy(specialChildId = sid) else cmt
    }

    val sortedList = if (isHotTab) {
        normalizedList.sortedWith(
            compareByDescending<SongComment> { if (page == 1) it.isHot else false }
                .thenByDescending { it.likeCount }
                .thenByDescending { it.replyCount }
                .thenByDescending { it.timestampMs }
        )
    } else {
        normalizedList.sortedWith(
            compareByDescending<SongComment> { it.timestampMs }
                .thenByDescending { it.id.toLongOrNull() ?: 0L }
                .thenByDescending { it.id }
        )
    }

    if (!prefetchFloorPreviews || sortedList.isEmpty()) {
        return@coroutineScope maxOf(total, sortedList.size) to sortedList
    }

    // 对齐歌曲评论区：并发预取本页前 4 条含楼中楼回复的评论预览，确保卡片默认可直接呈现前 3 条一级回复
    val previewCandidates = sortedList
        .filter { cmt ->
            val level1Count = cmt.replies.count { isResourceLevel1PreviewCandidate(cmt, it) }
            cmt.replyCount > 0 && level1Count < minOf(cmt.replyCount, 3) && cmt.id.isNotBlank()
        }
        .take(4)

    if (previewCandidates.isEmpty()) {
        return@coroutineScope maxOf(total, sortedList.size) to sortedList
    }

    val repliesByParentId = previewCandidates.map { parentCmt ->
        async {
            val fetchedReplies = suspendRunCatching {
                fetchResourceCommentReplies(
                    targetType = targetType,
                    resourceId = effectiveSpecialId,
                    commentId = parentCmt.id,
                    page = 1,
                    pageSize = 8,
                    specialChildId = parentCmt.specialChildId,
                    fastPreviewOnly = true
                )
            }.getOrDefault(emptyList())
            parentCmt.id to fetchedReplies
        }
    }.associate { it.await() }

    val enriched = sortedList.map { cmt ->
        val fetched = repliesByParentId[cmt.id]
        if (!fetched.isNullOrEmpty()) {
            val combinedReplies = (cmt.replies + fetched).distinctBy { it.id }
            cmt.copy(
                replies = combinedReplies,
                replyCount = maxOf(cmt.replyCount, combinedReplies.size)
            )
        } else {
            cmt
        }
    }
    maxOf(total, enriched.size) to enriched
}

/**
 * 拉取歌单 / 专辑楼中楼回复（对齐 KuGouMusicApi module/comment_floor.js）：
 * 主通道 `/m.comment.service/v1/hot_replylist` + 兜底 `/m.comment.service/v1/replylist` 与 `/mcomment/v1/hot_replylist`。
 */
suspend fun MusicApiRepository.fetchResourceCommentReplies(
    targetType: CommentTargetType,
    resourceId: String,
    commentId: String,
    page: Int = 1,
    pageSize: Int = 30,
    specialChildId: String = "",
    fastPreviewOnly: Boolean = false
): List<SongComment> = coroutineScope {
    val cleanCommentId = commentId.trim()
    val cleanResourceId = resourceId.trim()
    if (cleanCommentId.isBlank()) return@coroutineScope emptyList()
    val session = accounts.context()?.session
    val code = targetType.commentPoolCode()
    val resolvedSpecialChildId = specialChildId.trim().takeIf { it.isNotBlank() && it != "0" }
        ?: commentSpecialChildIdCache[cleanCommentId]?.takeIf { it.isNotBlank() && it != "0" }
        ?: commentResolvedResourceCache["${targetType.name}:$cleanResourceId"]?.first?.takeIf { it.isNotBlank() && it != "0" }
        ?: cleanResourceId
    if (resolvedSpecialChildId.isBlank()) return@coroutineScope emptyList()
    commentSpecialChildIdCache[cleanCommentId] = resolvedSpecialChildId

    val baseQuery = linkedMapOf(
        "childrenid" to resolvedSpecialChildId,
        "special_id" to resolvedSpecialChildId,
        "need_show_image" to "1",
        "p" to page.coerceAtLeast(1).toString(),
        "pagesize" to pageSize.coerceIn(1, 50).toString(),
        "show_classify" to "1",
        "show_hotword_list" to "1",
        "code" to code,
        "tid" to cleanCommentId,
        "cmtid" to cleanCommentId,
        "p_id" to cleanCommentId
    )

    val collected = LinkedHashMap<String, SongComment>()
    fun mergeInto(items: List<SongComment>) {
        for (item in items) {
            val normalized = if (item.specialChildId.isBlank()) {
                item.copy(specialChildId = resolvedSpecialChildId)
            } else item
            if (normalized.id.isNotBlank()) {
                commentSpecialChildIdCache[normalized.id] = normalized.specialChildId.ifBlank { resolvedSpecialChildId }
            }
            val key = normalized.id.ifBlank { "${normalized.userName}_${normalized.timeFormatted}_${normalized.content}" }
            collected.putIfAbsent(key, normalized)
        }
    }

    if (fastPreviewOnly) {
        val primary = suspendRunCatching {
            val resp = transport.call(
                path = "/m.comment.service/v1/hot_replylist",
                method = "POST",
                session = session,
                query = baseQuery,
                idempotent = true
            )
            parseReplyItems(resp.data, parentCommentId = cleanCommentId)
        }.getOrDefault(emptyList())
        mergeInto(primary)
        if (collected.isEmpty()) {
            val fallback = suspendRunCatching {
                val resp = transport.call(
                    path = "/m.comment.service/v1/replylist",
                    method = "POST",
                    session = session,
                    query = baseQuery + mapOf("ver" to "6"),
                    idempotent = true
                )
                parseReplyItems(resp.data, parentCommentId = cleanCommentId)
            }.getOrDefault(emptyList())
            mergeInto(fallback)
        }
        return@coroutineScope collected.values.toList()
    }

    val serviceHotDef = async {
        suspendRunCatching {
            val resp = transport.call(
                path = "/m.comment.service/v1/hot_replylist",
                method = "POST",
                session = session,
                query = baseQuery,
                idempotent = true
            )
            parseReplyItems(resp.data, parentCommentId = cleanCommentId)
        }.getOrDefault(emptyList())
    }
    val serviceAllDef = async {
        suspendRunCatching {
            val resp = transport.call(
                path = "/m.comment.service/v1/replylist",
                method = "POST",
                session = session,
                query = baseQuery + mapOf("ver" to "6"),
                idempotent = true
            )
            parseReplyItems(resp.data, parentCommentId = cleanCommentId)
        }.getOrDefault(emptyList())
    }
    mergeInto(serviceHotDef.await())
    mergeInto(serviceAllDef.await())

    if (collected.size < pageSize / 2) {
        val mcommentHot = suspendRunCatching {
            val resp = transport.call(
                path = "/mcomment/v1/hot_replylist",
                method = "POST",
                session = session,
                query = baseQuery,
                idempotent = true
            )
            parseReplyItems(resp.data, parentCommentId = cleanCommentId)
        }.getOrDefault(emptyList())
        mergeInto(mcommentHot)
    }

    collected.values.toList()
}

/**
 * 歌单 / 专辑评论与楼层回复点赞/取消点赞（需要已登录酷狗账号）。
 */
suspend fun MusicApiRepository.likeResourceComment(
    targetType: CommentTargetType,
    resourceId: String,
    commentId: String,
    like: Boolean,
    specialChildId: String = ""
): Boolean {
    val session = accounts.context()?.session ?: return false
    val cleanCommentId = commentId.trim()
    if (session.token.isBlank() || cleanCommentId.isBlank()) return false
    val cleanResourceId = resourceId.trim()
    val resolvedSpecialChildId = specialChildId.trim().takeIf { it.isNotBlank() && it != "0" }
        ?: commentSpecialChildIdCache[cleanCommentId]?.takeIf { it.isNotBlank() && it != "0" }
        ?: commentResolvedResourceCache["${targetType.name}:$cleanResourceId"]?.first?.takeIf { it.isNotBlank() && it != "0" }
        ?: cleanResourceId
    val code = targetType.commentPoolCode()
    val query = linkedMapOf(
        "childrenid" to resolvedSpecialChildId,
        "special_id" to resolvedSpecialChildId,
        "cmtid" to cleanCommentId,
        "action" to (if (like) "1" else "0"),
        "code" to code,
        "token" to session.token,
        "userid" to session.userId
    )
    val primaryOk = suspendRunCatching {
        val resp = transport.call(
            path = "/m.comment.service/v1/cmt_like",
            method = "POST",
            query = query,
            session = session
        )
        resp.status == 1 || resp.code == 0 || (resp.body.entrySet().isEmpty() && resp.httpCode in 200..299)
    }.getOrDefault(false)
    if (primaryOk) return true

    return suspendRunCatching {
        val resp = transport.call(
            path = "/mcomment/v1/cmt_like",
            method = "POST",
            query = query,
            session = session
        )
        resp.status == 1 || resp.code == 0 || (resp.body.entrySet().isEmpty() && resp.httpCode in 200..299)
    }.getOrDefault(false)
}

suspend fun MusicApiRepository.postResourceComment(
    targetType: CommentTargetType,
    resourceId: String,
    resourceName: String,
    content: String,
    replyToCommentId: String? = null,
    replyToUserName: String? = null,
    rootCommentId: String? = null,
    replyToContent: String? = null
): SongComment = auth { ctx ->
    val session = ctx.session
    if (session.token.isBlank()) throw ApiFailure(20010, "请先登录酷狗账号后再发表评论")
    val profile = accounts.state.value.profile
    val d = device()
    val code = targetType.commentPoolCode()
    val cleanId = resourceId.trim()
    val cacheKey = "${targetType.name}:$cleanId"
    var resolvedPair = commentResolvedResourceCache[cacheKey]
    if (resolvedPair == null && targetType != CommentTargetType.SONG && cleanId.isNotBlank()) {
        // 对齐 comment_playlist_send.js / comment_album_send.js：发评前若未缓存服务端资源映射则轻量预解析一次
        suspendRunCatching {
            fetchResourceComments(
                targetType = targetType,
                resourceId = cleanId,
                type = "new",
                page = 1,
                pageSize = 1,
                prefetchFloorPreviews = false
            )
        }
        resolvedPair = commentResolvedResourceCache[cacheKey]
    }
    val effectiveResourceId = replyToCommentId?.let { commentSpecialChildIdCache[it] }
        ?.takeIf { it.isNotBlank() && it != "0" }
        ?: rootCommentId?.let { commentSpecialChildIdCache[it] }?.takeIf { it.isNotBlank() && it != "0" }
        ?: resolvedPair?.first?.takeIf { it.isNotBlank() && it != "0" }
        ?: cleanId
    val effectiveResourceName = resourceName.trim().ifBlank { resolvedPair?.second.orEmpty() }
    val clientTime = System.currentTimeMillis() / 1000

    val tidVal = rootCommentId?.trim()?.takeIf { it.isNotBlank() } ?: replyToCommentId?.trim()
    val isNestedSubReply = !replyToCommentId.isNullOrBlank() && !tidVal.isNullOrBlank() && tidVal != replyToCommentId.trim()
    val pidVal = if (isNestedSubReply) replyToCommentId!!.trim() else "0"
    val isTopLevelReplyVal = if (isNestedSubReply) "0" else "1"
    val cleanReplyUser = replyToUserName?.trim().orEmpty()
    val cleanReplyQuoted = replyToContent?.trim().orEmpty()
    val wireReplyContent = if (
        isNestedSubReply &&
        cleanReplyUser.isNotBlank() &&
        cleanReplyQuoted.isNotBlank() &&
        !content.contains("//@")
    ) {
        "$content//@$cleanReplyUser:$cleanReplyQuoted"
    } else {
        content
    }

    val resp = if (!replyToCommentId.isNullOrBlank() && !tidVal.isNullOrBlank()) {
        val query = linkedMapOf(
            "r" to "commentsv2/reply",
            "code" to code,
            "childrenid" to effectiveResourceId,
            "childrenname" to effectiveResourceName,
            "kugouid" to session.userId,
            "ver" to "6",
            "clienttoken" to session.token,
            "appid" to KugouSigner.APP_ID.toString(),
            "clientver" to KugouSigner.CLIENT_VERSION.toString(),
            "mid" to d.mid,
            "clienttime" to clientTime.toString(),
            "key" to KugouSigner.paramsKey(clientTime, d.mid),
            "uuid" to "-",
            "dfid" to d.dfid.ifBlank { "-" },
            "content" to wireReplyContent,
            "tid" to tidVal,
            "is_t" to isTopLevelReplyVal,
            "pid" to pidVal
        )
        transport.callAdvanced(
            path = "/index.php",
            session = session,
            query = query,
            method = "POST",
            headers = mapOf("x-router" to "m.comment.service.kugou.com"),
            sign = false,
            includeDefaultParams = false
        )
    } else {
        val contentData = JsonObject().apply {
            addProperty("content", content)
            add("images", JsonArray())
        }
        val payloadObj = JsonObject().apply { add("data", contentData) }
        val payloadJson = KugouSigner.gson.toJson(payloadObj)
        val query = linkedMapOf(
            "r" to "commentsv3/add",
            "code" to code,
            "childrenid" to effectiveResourceId,
            "childrenname" to effectiveResourceName,
            "kugouid" to session.userId,
            "ver" to "6",
            "clienttoken" to session.token,
            "appid" to KugouSigner.APP_ID.toString(),
            "clientver" to KugouSigner.CLIENT_VERSION.toString(),
            "mid" to d.mid,
            "clienttime" to clientTime.toString(),
            "key" to KugouSigner.paramsKey(clientTime, "${d.mid}$payloadJson"),
            "uuid" to "-",
            "dfid" to d.dfid.ifBlank { "-" }
        )
        transport.callAdvanced(
            path = "/index.php",
            session = session,
            query = query,
            body = payloadObj,
            method = "POST",
            headers = mapOf(
                "x-router" to "m.comment.service.kugou.com",
                "Content-Type" to "application/json; charset=UTF-8"
            ),
            sign = false,
            includeDefaultParams = false
        )
    }

    val isMockEmpty = resp.body.entrySet().isEmpty() && resp.httpCode in 200..299
    if (!resp.success && !isMockEmpty) {
        resp.requireSuccess()
    }
    val respData = resp.data.obj("data") ?: resp.data
    val createdId = respData.text("id")
        ?: respData.text("cid")
        ?: respData.text("cmtid")
        ?: respData.text("reply_id")
        ?: resp.body.text("id")
        ?: resp.body.text("cid")
        ?: "c_${targetType.name.lowercase()}_${System.currentTimeMillis()}"
    commentSpecialChildIdCache[createdId] = effectiveResourceId
    SongComment(
        id = createdId,
        userId = session.userId,
        userName = profile?.nickname?.takeIf { it.isNotBlank() } ?: "乐迷_${session.userId}",
        userAvatar = profile?.avatarUrl.orEmpty(),
        content = content,
        timeFormatted = "刚刚",
        parentId = replyToCommentId,
        rootId = tidVal,
        replyUserName = replyToUserName,
        replyTargetCommentId = if (isNestedSubReply) replyToCommentId else null,
        replyQuotedContent = if (isNestedSubReply && cleanReplyQuoted.isNotBlank()) cleanReplyQuoted else null,
        specialChildId = effectiveResourceId,
        timestampMs = System.currentTimeMillis()
    )
}
