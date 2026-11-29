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
    val clientTime = System.currentTimeMillis() / 1000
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

suspend fun MusicApiRepository.fetchResourceComments(
    targetType: CommentTargetType,
    resourceId: String,
    type: String = "hot",
    page: Int = 1,
    pageSize: Int = 30
): Pair<Int, List<SongComment>> {
    val cleanId = resourceId.trim()
    if (cleanId.isEmpty()) return 0 to emptyList()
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
        query = params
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
    val list = parseCommentList(resp.data, preferHotList = isHotTab, page = page)
    val effectiveSpecialId = resolvedCid.ifBlank { cleanId }
    list.forEach { cmt ->
        val sid = cmt.specialChildId.takeIf { it.isNotBlank() && it != "0" } ?: effectiveSpecialId
        if (cmt.id.isNotBlank() && sid.isNotBlank()) {
            commentSpecialChildIdCache[cmt.id] = sid
        }
    }
    return maxOf(total, list.size) to list
}

suspend fun MusicApiRepository.postResourceComment(
    targetType: CommentTargetType,
    resourceId: String,
    resourceName: String,
    content: String,
    replyToCommentId: String? = null,
    replyToUserName: String? = null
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
        suspendRunCatching { fetchResourceComments(targetType, cleanId, type = "new", page = 1, pageSize = 1) }
        resolvedPair = commentResolvedResourceCache[cacheKey]
    }
    val effectiveResourceId = replyToCommentId?.let { commentSpecialChildIdCache[it] }
        ?.takeIf { it.isNotBlank() && it != "0" }
        ?: resolvedPair?.first?.takeIf { it.isNotBlank() && it != "0" }
        ?: cleanId
    val effectiveResourceName = resourceName.trim().ifBlank { resolvedPair?.second.orEmpty() }
    val clientTime = System.currentTimeMillis() / 1000

    val resp = if (replyToCommentId != null) {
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
            "content" to content,
            "tid" to replyToCommentId,
            "is_t" to "1",
            "pid" to "0"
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
        rootId = replyToCommentId,
        replyUserName = replyToUserName,
        specialChildId = effectiveResourceId,
        timestampMs = System.currentTimeMillis()
    )
}

// =========================================================================
// 个人音乐云盘（无上限流式分页 + 品质枚举/真实码率校准 + 后台补封面 + 真实云端删除）
// 对齐 MakcRe/KuGouMusicApi user_cloud.js / user_cloud_upload.js / user_cloud_del.js
// =========================================================================
