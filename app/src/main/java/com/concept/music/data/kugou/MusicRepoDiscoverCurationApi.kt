package com.concept.music.data.kugou

import com.concept.music.data.model.CurationPlaylistPage
import com.concept.music.data.model.PlaylistItem
import com.concept.music.data.model.PlaylistTagItem
import com.concept.music.data.model.SceneCategoryItem
import com.concept.music.data.model.ScenePlaylistEntry
import com.concept.music.data.model.ScenePlaylistPage
import com.concept.music.data.model.SceneSubTagCatalog
import com.concept.music.data.model.SceneSubTagItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongRankingSummary
import com.concept.music.data.model.ThemePlaylistItem
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.Locale

private const val STANDARD_APP_ID = 1005
private const val STANDARD_CLIENT_VER = 20489
private const val SPECIAL_REC_ROUTER = "specialrec.service.kugou.com"
private const val MOBILE_CDN_HOST = "http://mobilecdnbj.kugou.com"

private val GENERIC_SCENE_MODULE_TITLES = setOf(
    "歌单推荐", "广场舞曲", "推荐歌单", "精选歌单", "热门歌单", "全部", "其他"
)

private val SHORT_SCENE_QUALIFIERS = setOf(
    "中文", "英文", "日韩", "华语", "英语", "粤语", "日语", "韩语", "纯乐", "纯音乐", "国风", "其他"
)

private val LEADING_PROMO_STAMP_REGEX =
    Regex("^(?:20\\d{2}|(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01]))[\\s_\\-·]*")

private val TRAILING_PROMO_STAMP_REGEX =
    Regex("[\\s_\\-·]*(?:20\\d{2}|(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01]))$")

private val MODULE_TITLE_SPLIT_REGEX = Regex("[丨｜|]")
private val MODULE_PREFIX_SUFFIX_REGEX = Regex("(?:音乐|必备|精选|歌单)$")

/**
 * 复用项目全局 [imageUrl] 协议策略（单级 `imge.kugou.com` / `c1.kgimg.com` 升 HTTPS，
 * 多级 `*.bssdl.kugou.com` 保留 HTTP 以免触发 `SSLPeerUnverifiedException` 导致 11 个场景封面全部加载失败），
 * 并修正官方场景接口中 `mobileservicebssdl.kugou.com` 缺失点号的已知域名拼写错误。
 */
internal fun normalizeCurationCoverUrl(raw: String?, size: Int = 400): String {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return ""
    val normalized = trimmed
        .replace("mobileservicebssdl.kugou.com", "mobileservice.bssdl.kugou.com", ignoreCase = true)
        .replace("{size}", size.toString())
        .replace("{SIZE}", size.toString())
    return imageUrl(normalized)
}

internal fun formatCompactCount(count: Long): String {
    if (count <= 0L) return ""
    return when {
        count >= 100_000_000L -> String.format(Locale.US, "%.1f亿", count / 100_000_000.0)
        count >= 10_000L -> String.format(Locale.US, "%.1f万", count / 10_000.0)
        else -> count.toString()
    }
}

private fun JsonObject.firstDataObject(): JsonObject {
    return obj("data") ?: this
}

internal fun parsePlaylistItemFromJson(o: JsonObject): PlaylistItem? {
    // 优先使用规范全局 ID（global_collection_id / global_specialid / content_id，兼容 collection_3_* 与 specialid）
    val id = o.nonBlankText("global_collection_id")
        ?: o.nonBlankText("global_specialid")
        ?: o.nonBlankText("content_id")
        ?: o.nonBlankText("specialid")
        ?: o.nonBlankText("list_create_gid")
        ?: o.nonBlankText("gid")
        ?: o.nonBlankText("id")
        ?: return null
    val name = o.nonBlankText("specialname")
        ?: o.nonBlankText("name")
        ?: o.nonBlankText("title")
        ?: return null
    val cover = normalizeCurationCoverUrl(
        o.nonBlankText("imgurl")
            ?: o.nonBlankText("flexible_cover")
            ?: o.nonBlankText("pic")
            ?: o.nonBlankText("cover")
            ?: o.nonBlankText("img")
            ?: o.nonBlankText("sizable_cover")
    )
    val playCount = o.longNumber("playcount")
        ?: o.longNumber("play_count")
        ?: o.longNumber("collectcount")
        ?: o.longNumber("heat")
        ?: 0L
    val trackCount = o.number("songcount")
        ?: o.number("song_count")
        ?: o.number("count")
        ?: o.arr("songs")?.size()
        ?: 0
    val creator = o.nonBlankText("nickname")
        ?: o.nonBlankText("username")
        ?: o.nonBlankText("list_create_username")
        ?: o.nonBlankText("author_name")
        ?: o.obj("author_info")?.nonBlankText("user_name")
        ?: o.obj("author_info")?.nonBlankText("nickname")
        ?: ""
    val tagHint = o.objects("tags")
        .mapNotNull { it.nonBlankText("tag_name") ?: it.nonBlankText("name") }
        .ifEmpty {
            o.objects("musiclib_tags").mapNotNull { it.nonBlankText("tag_name") ?: it.nonBlankText("name") }
        }
        .take(3)
        .joinToString(" · ")
    val intro = o.nonBlankText("intro")
        ?: o.nonBlankText("desc")
        ?: o.nonBlankText("reason")
        ?: o.nonBlankText("show")
        ?: tagHint
    return PlaylistItem(
        id = id,
        name = name,
        coverUrl = cover,
        playCount = playCount.coerceAtLeast(0L),
        trackCount = trackCount.coerceAtLeast(0),
        creatorName = creator,
        intro = intro
    )
}

internal fun parsePlaylistTagsFromJson(raw: JsonObject): List<PlaylistTagItem> {
    val root = raw.firstDataObject()
    // 真实 /pubsongs/v1/get_tags_by_type 的 body.data 是 JsonArray（6 大类共 90 个子标签）
    val groups = raw.objects("data")
        .ifEmpty { root.objects("data") }
        .ifEmpty { root.objects("info") }
        .ifEmpty { root.objects("list") }
        .ifEmpty { root.objects("tags") }
    val out = ArrayList<PlaylistTagItem>(96)
    val seen = HashSet<Int>()
    out.add(PlaylistTagItem(id = 0, name = "推荐", category = "精选"))
    out.add(PlaylistTagItem(id = 11292, name = "Hi-Res", category = "精选"))
    seen.add(0)
    seen.add(11292)

    fun addTag(o: JsonObject, cat: String) {
        val id = o.number("tag_id") ?: o.number("id") ?: o.number("categoryid") ?: return
        val name = o.nonBlankText("tag_name") ?: o.nonBlankText("name") ?: return
        if (id > 0 && seen.add(id)) {
            out.add(PlaylistTagItem(id = id, name = name, category = cat))
        }
    }
    for (g in groups) {
        val catName = g.nonBlankText("tag_name") ?: g.nonBlankText("name") ?: "全部"
        val children = g.objects("son")
            .ifEmpty { g.objects("children") }
            .ifEmpty { g.objects("list") }
            .ifEmpty { g.objects("tags") }
        if (children.isNotEmpty()) {
            children.forEach { addTag(it, catName) }
        } else {
            addTag(g, "热门")
        }
    }
    return out
}

/** 1a. 歌单分类标签（`playlist_tags.js`: POST `/pubsongs/v1/get_tags_by_type`） */
internal suspend fun MusicApiRepository.playlistTagsImpl(): List<PlaylistTagItem> {
    val session = accounts.context()?.session
    val body = JsonObject().apply {
        addProperty("tag_type", "collection")
        addProperty("tag_id", 0)
        addProperty("source", 3)
    }
    val resp = transport.call(
        path = "/pubsongs/v1/get_tags_by_type",
        session = session,
        method = "POST",
        body = body,
        idempotent = true
    ).requireSuccess()
    return parsePlaylistTagsFromJson(resp.body)
}

internal fun normalizeSpecialPlaylistSort(sort: Int): Int = when (sort) {
    1, 3, 5 -> sort
    6 -> 3
    7 -> 5
    else -> 1 // /v2/special_recommend 传入 sort=2 会静默返回空列表，统一归并到 1（最热）
}

private fun mapSpecialSortToCdnSort(normalizedSort: Int): Int = when (normalizedSort) {
    5 -> 2 // mobilecdnbj sort=2 为最新
    3 -> 3 // mobilecdnbj sort=3 为推荐/飙升
    else -> 1 // mobilecdnbj sort=1 为最热/经典
}

private fun buildSpecialRecommendBody(
    appId: Int,
    clientVer: Int,
    mid: String,
    uidNum: Long,
    clientTime: Long,
    paramsKey: String,
    categoryId: Int,
    sort: Int,
    page: Int,
    pageSize: Int,
    sessionToken: String
): JsonObject {
    val specialRecommend = JsonObject().apply {
        addProperty("withtag", 1)
        // 画廊卡片无需内嵌 preview 曲目，withsong=0 可将单页响应体由 ~175KB 压缩至 ~32KB（-81%）
        addProperty("withsong", 0)
        addProperty("sort", sort)
        addProperty("ugc", 1)
        addProperty("is_selected", 0)
        addProperty("withrecommend", 1)
        addProperty("area_code", 1)
        addProperty("categoryid", categoryId)
    }
    return JsonObject().apply {
        addProperty("appid", appId)
        addProperty("mid", mid)
        addProperty("clientver", clientVer)
        addProperty("platform", "android")
        addProperty("clienttime", clientTime.toString())
        addProperty("userid", uidNum)
        addProperty("module_id", 1)
        addProperty("page", page)
        addProperty("pagesize", pageSize)
        addProperty("key", paramsKey)
        add("special_recommend", specialRecommend)
        if (sessionToken.isNotBlank()) {
            addProperty("session", sessionToken)
        }
        addProperty("req_multi", 1)
        addProperty("retrun_min", 5)
        addProperty("return_special_falg", 1)
    }
}

private data class GatewaySpecialAttempt(
    val pageResult: CurationPlaylistPage,
    val hasListField: Boolean
)

private suspend fun MusicApiRepository.fetchSpecialRecommendGateway(
    channel: String,
    useStandardApp: Boolean,
    dev: DeviceIdentity,
    session: KugouSession?,
    categoryId: Int,
    sort: Int,
    page: Int,
    pageSize: Int,
    sessionToken: String
): GatewaySpecialAttempt {
    val clientTime = System.currentTimeMillis() / 1000L
    val appId = if (useStandardApp) STANDARD_APP_ID else KugouSigner.APP_ID
    val clientVer = if (useStandardApp) STANDARD_CLIENT_VER else KugouSigner.CLIENT_VERSION
    val mid = dev.mid.ifBlank { "10000000000000000000000000000000" }
    val dfid = dev.dfid.ifBlank { "-" }
    val uidNum = session?.userId?.toLongOrNull() ?: 0L
    val key = if (useStandardApp) {
        KugouSigner.paramsKeyStandard(clientTime, appId = appId, clientVer = clientVer)
    } else {
        KugouSigner.paramsKey(clientTime)
    }
    val body = buildSpecialRecommendBody(
        appId = appId,
        clientVer = clientVer,
        mid = mid,
        uidNum = uidNum,
        clientTime = clientTime,
        paramsKey = key,
        categoryId = categoryId,
        sort = sort,
        page = page,
        pageSize = pageSize,
        sessionToken = sessionToken
    )
    val resp = if (useStandardApp) {
        val signQuery = sortedMapOf(
            "appid" to appId.toString(),
            "clienttime" to clientTime.toString(),
            "clientver" to clientVer.toString(),
            "dfid" to dfid,
            "mid" to mid,
            "uuid" to "-"
        )
        if (session != null) {
            if (session.token.isNotBlank()) signQuery["token"] = session.token
            if (session.userId.isNotBlank()) signQuery["userid"] = session.userId
        }
        val bodyStr = KugouSigner.gson.toJson(body)
        val sig = KugouSigner.signatureStandard(signQuery, bodyStr)
        val finalQuery = LinkedHashMap(signQuery).apply { put("signature", sig) }
        transport.callAdvanced(
            path = "/v2/special_recommend",
            method = "POST",
            session = session,
            query = finalQuery,
            body = body,
            headers = mapOf("x-router" to SPECIAL_REC_ROUTER),
            device = dev,
            sign = false,
            includeDefaultParams = false,
            idempotent = true
        ).requireSuccess()
    } else {
        // 显式透传对齐后的 clienttime 与 device，避免跨秒时 query/body 时间戳漂移
        transport.callAdvanced(
            path = "/v2/special_recommend",
            method = "POST",
            session = session,
            query = mapOf("clienttime" to clientTime.toString()),
            body = body,
            headers = mapOf("x-router" to SPECIAL_REC_ROUTER),
            device = dev,
            sign = true,
            includeDefaultParams = true,
            idempotent = true
        ).requireSuccess()
    }
    val root = resp.data.firstDataObject()
    val hasListField = root.has("special_list") || resp.data.has("special_list") || root.has("list")
    val raw = root.objects("special_list")
        .ifEmpty { resp.data.objects("special_list") }
        .ifEmpty { root.objects("list") }
    val items = raw.mapNotNull(::parsePlaylistItemFromJson).distinctBy { it.id }
    val total = (root.number("total") ?: resp.data.number("total") ?: 0).coerceAtLeast(0)
    val explicitHasNext = root.number("has_next") ?: resp.data.number("has_next")
    val nextSession = root.nonBlankText("session") ?: resp.data.nonBlankText("session").orEmpty()
    // 网关过滤失效歌单后单页可能返回 27~29 条但 has_next=1，优先信任 has_next 与 total
    val hasMore = when {
        items.isEmpty() -> false
        explicitHasNext != null -> explicitHasNext == 1
        total > 0 -> page * pageSize < total
        else -> raw.size >= (pageSize - 5).coerceAtLeast(10)
    }
    return GatewaySpecialAttempt(
        pageResult = CurationPlaylistPage(
            items = items,
            page = page,
            hasMore = hasMore,
            totalCount = total,
            sessionToken = nextSession,
            sourceChannel = channel
        ),
        hasListField = hasListField
    )
}

private suspend fun MusicApiRepository.fetchSpecialRecommendPublicCdn(
    categoryId: Int,
    sort: Int,
    page: Int,
    pageSize: Int
): CurationPlaylistPage {
    val cdnSort = mapSpecialSortToCdnSort(sort)
    val query = mapOf(
        "plat" to "0",
        "ugc" to "1",
        "tagid" to categoryId.toString(),
        "page" to page.toString(),
        "pagesize" to pageSize.toString(),
        "sort" to cdnSort.toString()
    )
    // mobilecdnbj 公开歌单目录不携带任何登录凭证（部分节点 HTTPS 为网宿共享证书，遵循 MusicRepoCatalogApi 既有用例直连 HTTP）
    val resp = transport.callAdvanced(
        path = "/api/v3/tag/specialList",
        host = MOBILE_CDN_HOST,
        method = "GET",
        session = null,
        query = query,
        sign = false,
        includeDefaultParams = false,
        idempotent = true
    ).requireSuccess()
    val root = resp.data.firstDataObject()
    val raw = root.objects("info").ifEmpty { root.objects("list") }
    val items = raw.mapNotNull(::parsePlaylistItemFromJson).distinctBy { it.id }
    val total = (root.number("total") ?: 0).coerceAtLeast(0)
    val hasMore = when {
        items.isEmpty() -> false
        total > 0 -> page * pageSize < total
        else -> raw.size >= (pageSize - 5).coerceAtLeast(10)
    }
    return CurationPlaylistPage(
        items = items,
        page = page,
        hasMore = hasMore,
        totalCount = total,
        sourceChannel = "cdn"
    )
}

/**
 * 1b. 类目精选歌单分页（三层高可用无感回退）：
 * - `lite`：概念版 `POST /v2/special_recommend`（`appid=3116`, `withsong=0`）；
 * - `std`：当概念版触发 `OlexpIds` 静默限流空回或异常时，降级标准版（`appid=1005`, `signatureStandard`）；
 * - `cdn`：仍为空回或受账号风控影响时，回退免登录公开 CDN `mobilecdnbj.kugou.com/api/v3/tag/specialList`（92/92 分类可用）。
 */
internal suspend fun MusicApiRepository.topSpecialPlaylistsPageImpl(
    categoryId: Int = 0,
    sort: Int = 1,
    page: Int = 1,
    pageSize: Int = 30,
    sessionToken: String = "",
    preferredChannel: String = ""
): CurationPlaylistPage {
    val safePage = page.coerceAtLeast(1)
    val safeSize = pageSize.coerceIn(10, 50)
    val safeSort = normalizeSpecialPlaylistSort(sort)
    val session = accounts.context()?.session
    val dev = suspendRunCatching { device() }.getOrElse {
        DeviceIdentity(guid = "", mid = "10000000000000000000000000000000", dev = "", dfid = "-")
    }
    val channels = when (preferredChannel) {
        "std" -> listOf("std", "cdn")
        "cdn" -> listOf("cdn")
        else -> listOf("lite", "std", "cdn")
    }
    var hadException = false
    var lastValidEmpty: CurationPlaylistPage? = null

    for (channel in channels) {
        val activeSessionToken = if (channel == preferredChannel) sessionToken else ""
        when (channel) {
            "lite", "std" -> {
                val useStd = channel == "std"
                val attempt = suspendRunCatching {
                    fetchSpecialRecommendGateway(
                        channel = channel,
                        useStandardApp = useStd,
                        dev = dev,
                        session = if (useStd && categoryId > 0) null else session,
                        categoryId = categoryId,
                        sort = safeSort,
                        page = safePage,
                        pageSize = safeSize,
                        sessionToken = activeSessionToken
                    )
                }.onFailure { hadException = true }.getOrNull() ?: continue

                if (attempt.pageResult.items.isNotEmpty()) {
                    return attempt.pageResult
                }
                val reachedGenuineEnd = safePage > 1 &&
                    attempt.hasListField &&
                    attempt.pageResult.totalCount > 0 &&
                    (safePage - 1) * safeSize >= attempt.pageResult.totalCount
                if (reachedGenuineEnd) {
                    return attempt.pageResult
                }
                if (attempt.hasListField) {
                    lastValidEmpty = attempt.pageResult
                }
            }
            "cdn" -> {
                val cdnPage = suspendRunCatching {
                    fetchSpecialRecommendPublicCdn(
                        categoryId = categoryId,
                        sort = safeSort,
                        page = safePage,
                        pageSize = safeSize
                    )
                }.onFailure { hadException = true }.getOrNull() ?: continue

                if (cdnPage.items.isNotEmpty()) {
                    return cdnPage
                }
                lastValidEmpty = cdnPage
            }
        }
    }

    return lastValidEmpty ?: CurationPlaylistPage(
        items = emptyList(),
        page = safePage,
        hasMore = false,
        sourceChannel = preferredChannel,
        failed = hadException || safePage == 1
    )
}

/** 1b-compat. 类目精选歌单列表（兼容既有调用签名） */
internal suspend fun MusicApiRepository.topSpecialPlaylistsImpl(
    categoryId: Int = 0,
    sort: Int = 1,
    page: Int = 1,
    pageSize: Int = 30
): List<PlaylistItem> = topSpecialPlaylistsPageImpl(
    categoryId = categoryId,
    sort = sort,
    page = page,
    pageSize = pageSize
).items

internal fun mapThemeTypeLabel(rawType: String?): String = when (rawType?.trim()?.lowercase(Locale.US)) {
    "time_scene" -> "时段场景"
    "mood", "emotion" -> "心情氛围"
    "style", "genre" -> "曲风流派"
    "scene" -> "生活场景"
    "language" -> "语种精选"
    "years", "era" -> "年代记忆"
    "persona", "people" -> "人声与人群"
    // 酷狗 /v2/getthemelist 服务端原始拼写为 "issiues"
    "issiues", "issues", "topic" -> "热门专题"
    else -> ""
}

private fun parseClockMinutes(raw: String?): Int? {
    val parts = raw?.trim()?.split(':') ?: return null
    if (parts.size < 2) return null
    val h = parts[0].toIntOrNull()?.takeIf { it in 0..24 } ?: return null
    val m = parts[1].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
    return if (h == 24 && m == 0) 24 * 60 - 1 else (h * 60 + m).coerceIn(0, 24 * 60 - 1)
}

internal fun parseShowTimeWindows(rawArray: List<JsonObject>): List<Pair<Int, Int>> {
    if (rawArray.isEmpty()) return emptyList()
    val out = ArrayList<Pair<Int, Int>>(rawArray.size)
    for (tm in rawArray) {
        val beg = parseClockMinutes(tm.nonBlankText("beg")) ?: continue
        val end = parseClockMinutes(tm.nonBlankText("end")) ?: continue
        out.add(beg to end)
    }
    return out
}

/** 1c. 官方主题歌单（`theme_playlist.js`: POST `/v2/getthemelist`） */
internal suspend fun MusicApiRepository.themePlaylistsImpl(): List<ThemePlaylistItem> {
    val session = accounts.context()?.session
    val body = JsonObject().apply {
        addProperty("platform", "android")
        addProperty("clientver", KugouSigner.CLIENT_VERSION)
        addProperty("clienttime", System.currentTimeMillis())
        addProperty("area_code", 1)
        addProperty("module_id", 1)
        addProperty("userid", session?.userId?.toLongOrNull() ?: 0L)
    }
    val resp = transport.call(
        path = "/v2/getthemelist",
        session = session,
        method = "POST",
        body = body,
        headers = mapOf("x-router" to "everydayrec.service.kugou.com"),
        idempotent = true
    ).requireSuccess()
    val root = resp.data.firstDataObject()
    val categories = root.objects("theme_list")
        .ifEmpty { root.objects("list") }
        .ifEmpty { root.objects("info") }
    val out = ArrayList<ThemePlaylistItem>()
    val seen = HashSet<String>()
    fun addTheme(o: JsonObject, fallbackTag: String) {
        val id = o.nonBlankText("id") ?: o.nonBlankText("theme_id") ?: return
        if (!seen.add(id)) return
        val title = o.nonBlankText("title") ?: o.nonBlankText("name") ?: return
        val subtitle = o.nonBlankText("desc")
            ?: o.nonBlankText("sub_title")
            ?: o.nonBlankText("intro")
            ?: ""
        val cover = normalizeCurationCoverUrl(
            o.nonBlankText("pic")
                ?: o.nonBlankText("detail_pic")
                ?: o.nonBlankText("pic_net_save")
                ?: o.nonBlankText("imgurl")
                ?: o.nonBlankText("cover")
                ?: o.nonBlankText("pic_url")
                ?: o.nonBlankText("bg_pic")
        )
        val playCount = o.longNumber("play_count") ?: o.longNumber("playcount") ?: 0L
        val rawWindows = o.objects("show_tm")
        val timeWindows = parseShowTimeWindows(rawWindows)
        val timeWindowLabel = rawWindows.firstOrNull()?.let { tm ->
            val beg = tm.nonBlankText("beg")
            val end = tm.nonBlankText("end")
            if (beg != null && end != null) "$beg-$end" else null
        }
        val tagParts = listOfNotNull(
            o.nonBlankText("tag_name")
                ?: mapThemeTypeLabel(o.nonBlankText("type")).takeIf { it.isNotBlank() }
                ?: o.nonBlankText("theme_list_title")
                ?: fallbackTag.takeIf { it.isNotBlank() },
            timeWindowLabel
        )
        out.add(
            ThemePlaylistItem(
                id = id,
                title = title,
                subtitle = subtitle,
                coverUrl = cover,
                playCount = playCount,
                tag = tagParts.joinToString(" · "),
                showTimeWindows = timeWindows
            )
        )
    }
    for (cat in categories) {
        val tagName = cat.nonBlankText("name") ?: cat.nonBlankText("title") ?: ""
        val sub = cat.objects("themes").ifEmpty { cat.objects("theme_list") }.ifEmpty { cat.objects("list") }
        if (sub.isNotEmpty()) {
            sub.forEach { addTheme(it, tagName) }
        } else {
            addTheme(cat, "")
        }
    }
    return out
}

/** 1d. 主题歌单曲目（`theme_playlist_track.js`: POST `/v2/gettheme_songidlist`） */
internal suspend fun MusicApiRepository.themePlaylistSongsImpl(themeId: String): List<Song> {
    val cleanId = themeId.trim()
    if (cleanId.isEmpty()) return emptyList()
    val session = accounts.context()?.session
    val body = JsonObject().apply {
        addProperty("platform", "android")
        addProperty("clientver", KugouSigner.CLIENT_VERSION)
        addProperty("clienttime", System.currentTimeMillis())
        addProperty("area_code", 1)
        addProperty("module_id", 1)
        addProperty("userid", session?.userId?.toLongOrNull() ?: 0L)
        addProperty("theme_id", cleanId.toLongOrNull() ?: 0L)
    }
    val resp = transport.call(
        path = "/v2/gettheme_songidlist",
        session = session,
        method = "POST",
        body = body,
        headers = mapOf("x-router" to "everydayrec.service.kugou.com"),
        idempotent = true
    ).requireSuccess()
    val parsed = parseSongs(resp.data)
    if (parsed.isNotEmpty()) {
        return suspendRunCatching { enrichSongsPrivilegeLite(parsed) }.getOrDefault(parsed)
    }
    return emptyList()
}

/** 1e. 音效歌单分页（`playlist_effect.js`: POST `/pubsongs/v1/get_sound_effect_list`，线上总量 ~2671 张） */
internal suspend fun MusicApiRepository.soundEffectPlaylistsPageImpl(
    page: Int = 1,
    pageSize: Int = 30
): CurationPlaylistPage {
    val safePage = page.coerceAtLeast(1)
    val safeSize = pageSize.coerceIn(10, 50)
    val session = accounts.context()?.session
    val body = JsonObject().apply {
        addProperty("page", safePage)
        addProperty("pagesize", safeSize)
    }
    val resp = suspendRunCatching {
        transport.call(
            path = "/pubsongs/v1/get_sound_effect_list",
            session = session,
            method = "POST",
            body = body,
            idempotent = true
        ).requireSuccess()
    }.getOrNull() ?: return CurationPlaylistPage(page = safePage, failed = true)
    val root = resp.data.firstDataObject()
    val raw = root.objects("list")
        .ifEmpty { root.objects("info") }
        .ifEmpty { root.objects("special_list") }
    val items = raw.mapNotNull(::parsePlaylistItemFromJson).distinctBy { it.id }
    val total = (root.number("total") ?: resp.data.number("total") ?: 0).coerceAtLeast(0)
    val explicitHasNext = root.number("has_next") ?: resp.data.number("has_next")
    val hasMore = when {
        items.isEmpty() -> false
        explicitHasNext != null -> explicitHasNext == 1
        total > 0 -> safePage * safeSize < total
        else -> raw.size >= safeSize
    }
    return CurationPlaylistPage(
        items = items,
        page = safePage,
        hasMore = hasMore,
        totalCount = total,
        sourceChannel = "effect"
    )
}

/** 1e-compat. 音效歌单列表（兼容既有调用签名） */
internal suspend fun MusicApiRepository.soundEffectPlaylistsImpl(
    page: Int = 1,
    pageSize: Int = 30
): List<PlaylistItem> = soundEffectPlaylistsPageImpl(page, pageSize).items

/** 2a. 场景热榜类目（`scene_lists.js`: GET `/scene/v1/scene/list`） */
internal suspend fun MusicApiRepository.sceneRankCategoriesImpl(): List<SceneCategoryItem> {
    val session = accounts.context()?.session
    val resp = transport.call(
        path = "/scene/v1/scene/list",
        session = session,
        method = "GET",
        idempotent = true
    ).requireSuccess()
    val root = resp.data.firstDataObject()
    val raw = root.objects("list")
        .ifEmpty { root.objects("scenes") }
        .ifEmpty { root.objects("info") }
    val out = ArrayList<SceneCategoryItem>()
    val seen = HashSet<String>()
    fun appendScene(o: JsonObject) {
        val id = o.nonBlankText("scene_id") ?: o.nonBlankText("id") ?: return
        if (!seen.add(id)) return
        val name = o.nonBlankText("scene_name") ?: o.nonBlankText("name") ?: o.nonBlankText("title") ?: return
        // 真实 scene/list 副标题键为 label（如 "催眠/纯音/雨声"），intro 往往为空
        val subtitle = o.nonBlankText("label")
            ?: o.nonBlankText("desc")
            ?: o.nonBlankText("sub_title")
            ?: o.nonBlankText("intro")
            ?: ""
        // 实机验证 scene/list 的 pic 多数自带纯白外框小图，bg_pic 为全出血氛围图（11/11 可达），优先使用 bg_pic 提升深/浅色视觉质感
        val cover = normalizeCurationCoverUrl(
            o.nonBlankText("bg_pic")
                ?: o.nonBlankText("pic")
                ?: o.nonBlankText("cover")
                ?: o.nonBlankText("imgurl")
                ?: o.nonBlankText("icon")
        )
        val extra = o.obj("extra")
        val viewNum = extra?.longNumber("view_num") ?: 0L
        val songCount = extra?.number("song_count") ?: 0
        out.add(
            SceneCategoryItem(
                id = id,
                name = name,
                subtitle = subtitle,
                coverUrl = cover,
                viewCountText = formatCompactCount(viewNum),
                songCount = songCount.coerceAtLeast(0)
            )
        )
    }
    for (g in raw) {
        val nested = g.objects("scenes").ifEmpty { g.objects("scene_list") }.ifEmpty { g.objects("list") }
        if (nested.isNotEmpty()) nested.forEach(::appendScene) else appendScene(g)
    }
    return out
}

private fun hasScenePromoStamp(raw: String): Boolean =
    LEADING_PROMO_STAMP_REGEX.containsMatchIn(raw) || TRAILING_PROMO_STAMP_REGEX.containsMatchIn(raw)

private fun cleanSceneTagLabel(raw: String): String {
    var s = raw.trim()
    val stripped = s
        .replace(LEADING_PROMO_STAMP_REGEX, "")
        .replace(TRAILING_PROMO_STAMP_REGEX, "")
        .trim()
    if (stripped.length >= 2) s = stripped
    if (s.length >= 4 && s.endsWith("歌单") && s != "官方歌单") {
        s = s.dropLast(2).trim()
    }
    return s
}

private fun splitSceneModuleTitle(raw: String?): Pair<String, String> {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return "" to ""
    val parts = trimmed.split(MODULE_TITLE_SPLIT_REGEX).map { it.trim() }.filter { it.isNotEmpty() }
    return (parts.firstOrNull().orEmpty()) to parts.drop(1).joinToString(" · ")
}

private fun isSceneAllAggregateModule(modMain: String, sceneTitle: String): Boolean {
    if (modMain.isEmpty()) return true
    if (modMain in GENERIC_SCENE_MODULE_TITLES) return true
    val sceneCore = sceneTitle.trim().removeSuffix("专区").trim()
    return sceneCore.isNotEmpty() &&
        modMain.contains(sceneCore) &&
        (modMain.contains("精选") || modMain.contains("推荐") || modMain.contains("全部"))
}

/**
 * 解析并清洗 `/scene/v1/scene/module` 返回的官方歌单子标签（`content_type == 1`）：
 * 1. 优先消费带标题的正牌内容板块（`module_style != 9`），再补充无标题快捷位，避免残缺小池（如店铺 `42834` 仅 5 张）盖过正牌大池（`42383` 176 张）；
 * 2. 将专区总汇下的 `"全部"`（店铺精选 `42379`、广场舞 `42389`、婚礼 `42623`）吸收进 [SceneSubTagCatalog.officialAllTagIds]，
 *    将具体子行业下的 `"全部"`（如 `餐饮店 -> 42583`）重命名为 `"餐饮全部"`；
 * 3. 自动替换超长 SEO 堆砌标签（如运动专区 43 字平板撑串）与前后 4 位日期戳，并按规范化名称合并多 `tag_id` 进 [SceneSubTagItem.aliasTagIds]。
 */
internal fun parseSceneSubTagCatalogFromJson(
    raw: JsonObject,
    sceneTitle: String = ""
): SceneSubTagCatalog {
    val root = raw.firstDataObject()
    val musicModules = root.obj("content")?.objects("music")
        .orEmpty()
        .ifEmpty { root.objects("music") }
        .filter { mod -> mod.objects("extra").any { (it.number("content_type") ?: 0) == 1 } }
    if (musicModules.isEmpty()) return SceneSubTagCatalog()

    fun moduleTitleText(mod: JsonObject): String =
        mod.nonBlankText("title")
            ?: mod.nonBlankText("module_name")
            ?: mod.nonBlankText("name")
            ?: ""

    val orderedModules = musicModules.sortedBy { mod ->
        val hasTitle = moduleTitleText(mod).isNotBlank()
        val isQuickGrid = (mod.number("module_style") ?: 0) == 9
        when {
            hasTitle && !isQuickGrid -> 0
            hasTitle -> 1
            else -> 2
        }
    }

    val officialAllIds = LinkedHashSet<Int>()
    val seenTagIds = HashSet<Int>()
    val items = ArrayList<SceneSubTagItem>()
    val indexByNormKey = HashMap<String, Int>()

    for (mod in orderedModules) {
        val (modMain, modSub) = splitSceneModuleTitle(moduleTitleText(mod))
        val ct1 = mod.objects("extra").filter { ex ->
            (ex.number("content_type") ?: 0) == 1 &&
                (ex.number("tag_id") ?: 0) > 0 &&
                !ex.nonBlankText("tag_name").isNullOrBlank()
        }
        val isMulti = ct1.size > 1
        val isGenericMod = modMain in GENERIC_SCENE_MODULE_TITLES
        val groupName = if (isMulti && modMain.isNotEmpty() && !isGenericMod) modMain else ""

        for (ex in ct1) {
            val tagId = ex.number("tag_id") ?: continue
            val rawName = ex.nonBlankText("tag_name")?.trim() ?: continue
            if (rawName == "全部" && isSceneAllAggregateModule(modMain, sceneTitle)) {
                officialAllIds.add(tagId)
                seenTagIds.add(tagId)
                continue
            }
            if (!seenTagIds.add(tagId)) continue

            var subtitle = modSub
            val displayName = when {
                rawName == "全部" && modMain.isNotEmpty() -> "${modMain.removeSuffix("店")}全部"
                !isMulti && modMain.isNotEmpty() && !isGenericMod &&
                    (rawName.length > 10 || hasScenePromoStamp(rawName)) -> modMain
                else -> {
                    val cleaned = cleanSceneTagLabel(rawName)
                    if (subtitle.isEmpty() && !isMulti && modMain.isNotEmpty() && !isGenericMod && modMain != cleaned) {
                        subtitle = modMain
                    }
                    cleaned
                }
            }
            if (displayName.isEmpty()) continue

            val needsGroupPrefix = groupName.isNotEmpty() && displayName in SHORT_SCENE_QUALIFIERS
            val chipLabel = if (needsGroupPrefix) {
                val prefix = groupName.replace(MODULE_PREFIX_SUFFIX_REGEX, "").trim()
                if (prefix.length in 2..3) "$prefix·$displayName" else displayName
            } else {
                displayName
            }
            val normKey = if (needsGroupPrefix) {
                "${groupName.lowercase(Locale.ROOT)}:${displayName.lowercase(Locale.ROOT)}"
            } else {
                displayName.lowercase(Locale.ROOT)
            }
            val existingIdx = indexByNormKey[normKey]
            if (existingIdx != null) {
                val existing = items[existingIdx]
                if (tagId !in existing.aliasTagIds) {
                    items[existingIdx] = existing.copy(aliasTagIds = existing.aliasTagIds + tagId)
                }
            } else {
                indexByNormKey[normKey] = items.size
                items.add(
                    SceneSubTagItem(
                        tagId = tagId,
                        name = displayName,
                        chipLabel = chipLabel,
                        groupName = groupName,
                        aliasTagIds = listOf(tagId),
                        subtitle = subtitle
                    )
                )
            }
        }
    }

    return SceneSubTagCatalog(
        subTags = items,
        officialAllTagIds = officialAllIds.toList()
    )
}

/** 2b. 场景官方歌单子标签目录（`scene_module.js`: POST `/scene/v1/scene/module`） */
internal suspend fun MusicApiRepository.sceneRankSubTagCatalogImpl(
    sceneId: String,
    sceneTitle: String = "",
    forceRefresh: Boolean = false
): SceneSubTagCatalog {
    val cleanId = sceneId.trim()
    if (cleanId.isEmpty()) return SceneSubTagCatalog()
    if (!forceRefresh) {
        sceneSubTagCatalogCache[cleanId]?.takeIf { it.subTags.isNotEmpty() || it.officialAllTagIds.isNotEmpty() }?.let {
            return it
        }
    }
    val session = accounts.context()?.session
    val resp = transport.call(
        path = "/scene/v1/scene/module",
        session = session,
        method = "POST",
        query = mapOf("scene_id" to cleanId),
        idempotent = true
    ).requireSuccess()
    val catalog = parseSceneSubTagCatalogFromJson(resp.data, sceneTitle = sceneTitle)
    if (catalog.subTags.isNotEmpty() || catalog.officialAllTagIds.isNotEmpty()) {
        sceneSubTagCatalogCache.put(cleanId, catalog)
    }
    return catalog
}

internal suspend fun MusicApiRepository.sceneRankSubTagsImpl(
    sceneId: String,
    sceneTitle: String = "",
    forceRefresh: Boolean = false
): List<SceneSubTagItem> = sceneRankSubTagCatalogImpl(sceneId, sceneTitle, forceRefresh).subTags

private data class SceneTagFetchBatch(
    val entries: List<ScenePlaylistEntry>,
    val rawCount: Int,
    val succeeded: Boolean
)

private suspend fun MusicApiRepository.fetchSceneCollectionTagPage(
    tagId: Int,
    page: Int,
    pageSize: Int,
    baseOrder: Int,
    session: KugouSession?
): SceneTagFetchBatch {
    suspend fun requestOnce(activeSession: KugouSession?): SceneTagFetchBatch {
        val uidNum = activeSession?.userId?.toLongOrNull() ?: 0L
        val body = JsonObject().apply {
            addProperty("appid", KugouSigner.APP_ID)
            addProperty("clientver", KugouSigner.CLIENT_VERSION)
            addProperty("token", activeSession?.token.orEmpty())
            addProperty("userid", uidNum)
            addProperty("tag_id", tagId)
            addProperty("page", page)
            addProperty("page_size", pageSize)
            add("exposed_data", JsonArray())
        }
        val resp = transport.call(
            path = "/scene/v1/distribution/collection_list",
            session = activeSession,
            method = "POST",
            body = body,
            idempotent = true
        ).requireSuccess()
        val root = resp.data.firstDataObject()
        val raw = root.objects("list")
            .ifEmpty { root.objects("lists") }
            .ifEmpty { root.objects("info") }
        val entries = raw.mapIndexedNotNull { idx, entry ->
            val pl = parsePlaylistItemFromJson(entry.obj("special_info") ?: entry) ?: return@mapIndexedNotNull null
            val ct = entry.longNumber("create_time") ?: 0L
            ScenePlaylistEntry(playlist = pl, createTimeSec = ct, orderIndex = baseOrder + idx)
        }
        return SceneTagFetchBatch(entries = entries, rawCount = raw.size, succeeded = true)
    }

    val first = suspendRunCatching { requestOnce(session) }.getOrNull()
    if (first != null && (first.entries.isNotEmpty() || session == null || page > 1)) {
        return first
    }
    // 首页带登录态空回或失败时，做 1 次免登录重试兜底
    if (session != null) {
        suspendRunCatching { requestOnce(null) }.getOrNull()?.let { return it }
    }
    return first ?: SceneTagFetchBatch(entries = emptyList(), rawCount = 0, succeeded = false)
}

internal fun buildSceneAllTagGroups(catalog: SceneSubTagCatalog): Pair<List<List<Int>>, Boolean> {
    val official = catalog.officialAllTagIds.filter { it > 0 }.distinct()
    val officialSet = official.toHashSet()
    val others = LinkedHashSet<Int>()
    for (sub in catalog.subTags) {
        val ids = sub.aliasTagIds.ifEmpty { listOf(sub.tagId) }
        for (id in ids) {
            if (id > 0 && id !in officialSet) others.add(id)
        }
    }
    return if (official.isNotEmpty()) {
        val groups = ArrayList<List<Int>>()
        groups.add(official)
        groups.addAll(others.toList().chunked(5))
        groups to true
    } else {
        others.toList().chunked(5) to false
    }
}

internal fun sortScenePlaylistEntries(
    entries: List<ScenePlaylistEntry>,
    sort: String
): List<PlaylistItem> = when (sort) {
    "hot" -> entries.sortedWith(
        compareByDescending<ScenePlaylistEntry> { it.playlist.playCount }.thenBy { it.orderIndex }
    )
    "new" -> entries.sortedWith(
        compareByDescending<ScenePlaylistEntry> { it.createTimeSec }.thenBy { it.orderIndex }
    )
    else -> entries.sortedBy { it.orderIndex }
}.map { it.playlist }

/**
 * 2c. 场景热榜歌单多分组全覆盖分页：
 * - 选具体二级分类：并发拉取主 `tagId` 与同名合并的 `aliasTagIds`（`page_size = 50`）；
 * - 选「全部」：存在官方总池（店铺 `42379` / 广场舞 `42389` / 婚礼 `42623`）时优先深翻总池，
 *   耗尽后继续覆盖其余子标签；无总池时以 5 标签为一组轮询推进，彻底解除旧版 `.take(3)` 与 `perTagSize = 16` 截断。
 */
internal suspend fun MusicApiRepository.sceneRankPlaylistsPageImpl(
    sceneId: String,
    sceneTitle: String = "",
    tagId: Int = 0,
    catalogOverride: SceneSubTagCatalog? = null,
    remainingGroupPages: Map<Int, Int>? = null,
    nextGroupCursor: Int = 0,
    orderBase: Int = 0
): ScenePlaylistPage = coroutineScope {
    val cleanId = sceneId.trim()
    if (cleanId.isEmpty()) return@coroutineScope ScenePlaylistPage()
    val catalog = catalogOverride?.takeIf { it.subTags.isNotEmpty() || it.officialAllTagIds.isNotEmpty() }
        ?: suspendRunCatching { sceneRankSubTagCatalogImpl(cleanId, sceneTitle) }.getOrNull()
        ?: return@coroutineScope ScenePlaylistPage(failed = true)

    val (groups, preferFirstGroupUntilExhausted, perTagSize) = if (tagId > 0) {
        val matched = catalog.subTags.firstOrNull { it.tagId == tagId || tagId in it.aliasTagIds }
        val ids = (matched?.aliasTagIds ?: listOf(tagId)).filter { it > 0 }.distinct()
        Triple(if (ids.isEmpty()) emptyList() else listOf(ids), true, 50)
    } else {
        val (allGroups, hasOfficialPool) = buildSceneAllTagGroups(catalog)
        val size = when {
            hasOfficialPool -> 50
            allGroups.size <= 1 -> 30
            else -> 20
        }
        Triple(allGroups, hasOfficialPool, size)
    }
    if (groups.isEmpty()) return@coroutineScope ScenePlaylistPage()

    val stateMap = LinkedHashMap<Int, Int>()
    if (remainingGroupPages == null) {
        groups.indices.forEach { idx -> stateMap[idx] = 1 }
    } else {
        remainingGroupPages.forEach { (idx, p) ->
            if (idx in groups.indices && p >= 1) stateMap[idx] = p
        }
    }
    if (stateMap.isEmpty()) return@coroutineScope ScenePlaylistPage(hasMore = false)

    val activeIndices = stateMap.keys.sorted()
    val chosenGroupIdx = if (preferFirstGroupUntilExhausted && 0 in stateMap) {
        0
    } else {
        activeIndices.firstOrNull { it >= nextGroupCursor } ?: activeIndices.first()
    }
    val chosenPage = stateMap[chosenGroupIdx] ?: 1
    val targetTagIds = groups[chosenGroupIdx]
    val effectivePageSize = if (preferFirstGroupUntilExhausted && chosenGroupIdx != 0) 24 else perTagSize
    val session = accounts.context()?.session

    val batches = targetTagIds.mapIndexed { idx, tid ->
        async {
            fetchSceneCollectionTagPage(
                tagId = tid,
                page = chosenPage,
                pageSize = effectivePageSize,
                baseOrder = orderBase + idx * 100,
                session = session
            )
        }
    }.awaitAll()

    val anySucceeded = batches.any { it.succeeded }
    if (!anySucceeded) {
        return@coroutineScope ScenePlaylistPage(
            remainingGroupPages = stateMap,
            nextGroupCursor = chosenGroupIdx,
            hasMore = stateMap.isNotEmpty(),
            failed = true
        )
    }

    val continueThreshold = (effectivePageSize - 4).coerceAtLeast(10)
    val groupStillHasMore = batches.any { it.rawCount >= continueThreshold }
    if (groupStillHasMore) {
        stateMap[chosenGroupIdx] = chosenPage + 1
    } else {
        stateMap.remove(chosenGroupIdx)
    }
    val updatedCursor = if (preferFirstGroupUntilExhausted && 0 in stateMap) {
        0
    } else {
        (chosenGroupIdx + 1) % groups.size
    }

    val seen = HashSet<String>()
    val deduped = batches.flatMap { it.entries }.filter { seen.add(it.playlist.id) }
    ScenePlaylistPage(
        entries = deduped,
        remainingGroupPages = stateMap,
        nextGroupCursor = updatedCursor,
        hasMore = stateMap.isNotEmpty(),
        failed = false
    )
}

/** 2c-compat. 场景热榜歌单列表（兼容既有调用签名） */
internal suspend fun MusicApiRepository.sceneRankPlaylistsImpl(
    sceneId: String,
    sort: String = "hot",
    tagId: Int = 0,
    page: Int = 1,
    @Suppress("UNUSED_PARAMETER") pageSize: Int = 24
): List<PlaylistItem> {
    val initialMap = if (page <= 1) null else mapOf(0 to page)
    val result = sceneRankPlaylistsPageImpl(
        sceneId = sceneId,
        tagId = tagId,
        remainingGroupPages = initialMap
    )
    return sortScenePlaylistEntries(result.entries, sort)
}

/** 3. 单曲官方成绩单概要（`song_ranking.js`: GET `/grow/v1/song_ranking/play_page/ranking_info`，免登录，供歌曲详情页使用） */
internal suspend fun MusicApiRepository.songRankingSummaryImpl(albumAudioId: Long): SongRankingSummary? {
    if (albumAudioId <= 0L) return null
    songRankingSummaryCache[albumAudioId]?.let { cached ->
        return if (cached.hasRanking) cached else null
    }
    val session = accounts.context()?.session
    val resp = suspendRunCatching {
        transport.call(
            path = "/grow/v1/song_ranking/play_page/ranking_info",
            session = session,
            method = "GET",
            query = mapOf("album_audio_id" to albumAudioId.toString()),
            idempotent = true
        ).requireSuccess()
    }.getOrNull() ?: return null
    val parsed = parseSongRankingSummary(resp.data)
    songRankingSummaryCache.put(albumAudioId, parsed)
    return if (parsed.hasRanking) parsed else null
}

internal fun parseSongRankingSummary(rawJson: JsonObject): SongRankingSummary {
    val data = rawJson.obj("data") ?: rawJson
    val badges = LinkedHashSet<String>()
    var bestRank = 0
    var topRankName = ""
    var totalRankingTimes = 0
    val platformNum = data.number("platform_num") ?: 0
    val platformTotal = data.number("platform_total") ?: 0
    val explicitRankCount = data.number("rank_count")
        ?: data.number("total_rank_count")
        ?: data.number("on_rank_count")
        ?: 0

    fun inspectObj(o: JsonObject) {
        // 真实 /grow/v1/song_ranking/play_page/ranking_info 结构：platform_name / ranking_num / ranking_times / last_time
        val platformName = o.nonBlankText("platform_name")
        if (platformName != null) {
            val rNum = o.number("ranking_num") ?: 0
            val rTimes = o.number("ranking_times") ?: 0
            totalRankingTimes += rTimes.coerceAtLeast(0)
            if (topRankName.isBlank()) topRankName = platformName
            val badge = when {
                rNum > 0 && rTimes > 0 -> "$platformName ${rNum}榜·${formatCompactCount(rTimes.toLong())}次"
                rNum > 0 -> "$platformName ${rNum}榜"
                rTimes > 0 -> "$platformName ${formatCompactCount(rTimes.toLong())}次"
                else -> platformName
            }
            badges.add(badge)
            return
        }

        val rName = o.nonBlankText("rank_name")
            ?: o.nonBlankText("rankname")
            ?: o.nonBlankText("name")
            ?: o.nonBlankText("title")
            ?: ""
        val sort = o.number("rank")
            ?: o.number("best_rank")
            ?: o.number("highest_rank")
            ?: o.number("sort")
            ?: 0
        val desc = o.nonBlankText("desc")
            ?: o.nonBlankText("text")
            ?: o.nonBlankText("label")
            ?: o.nonBlankText("copywriting")
            ?: ""
        if (sort > 0 && (bestRank == 0 || sort < bestRank)) {
            bestRank = sort
            if (rName.isNotBlank()) topRankName = rName
        } else if (topRankName.isBlank() && rName.isNotBlank()) {
            topRankName = rName
        }
        when {
            rName.isNotBlank() && sort > 0 -> badges.add("$rName 第${sort}名")
            rName.isNotBlank() -> badges.add(rName)
            desc.isNotBlank() && desc.length <= 28 -> badges.add(desc)
        }
    }

    val listKeys = listOf("list", "ranking_list", "rank_list", "tags", "records", "info")
    for (k in listKeys) {
        val arr = data.arr(k) ?: continue
        for (el in arr) {
            val o = el.asSafeJsonObject()
            if (o != null) {
                inspectObj(o)
            } else {
                val s = el.asSafeString()?.trim().orEmpty()
                if (s.isNotEmpty() && s.length <= 28) badges.add(s)
            }
        }
    }
    data.obj("highest_rank_info")?.let(::inspectObj)
    data.obj("top_rank")?.let(::inspectObj)
    data.obj("current_rank")?.let(::inspectObj)

    val title1 = data.nonBlankText("title1")
    val directHeadline = title1?.let { t1 ->
        if (totalRankingTimes > 0) "$t1 · 累计上榜 ${formatCompactCount(totalRankingTimes.toLong())} 次" else t1
    } ?: data.nonBlankText("desc")
        ?: data.nonBlankText("title")
        ?: data.nonBlankText("summary")
        ?: data.nonBlankText("copywriting")
        ?: ""
    val badgeList = badges.take(4).toList()
    val effectiveRankCount = when {
        explicitRankCount > 0 -> explicitRankCount
        totalRankingTimes > 0 -> totalRankingTimes
        platformNum > 0 -> platformNum
        else -> badgeList.size
    }
    val hasAny = badgeList.isNotEmpty() || directHeadline.isNotBlank() || effectiveRankCount > 0 || bestRank > 0
    if (!hasAny) {
        return SongRankingSummary(hasRanking = false)
    }
    val headline = directHeadline.ifBlank {
        when {
            topRankName.isNotBlank() && bestRank > 0 -> "曾登 $topRankName 第 $bestRank 名"
            platformNum > 0 && platformTotal > 0 -> "已登 $platformNum/$platformTotal 个音乐平台榜单"
            effectiveRankCount > 0 -> "累计上榜 $effectiveRankCount 次"
            badgeList.isNotEmpty() -> badgeList.first()
            else -> "酷狗官方在榜曲目"
        }
    }
    return SongRankingSummary(
        hasRanking = true,
        headline = headline,
        badges = badgeList,
        rankCount = effectiveRankCount.coerceAtLeast(badgeList.size),
        bestRank = bestRank,
        topRankName = topRankName
    )
}
