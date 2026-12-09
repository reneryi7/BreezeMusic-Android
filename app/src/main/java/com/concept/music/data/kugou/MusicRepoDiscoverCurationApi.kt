package com.concept.music.data.kugou

import com.concept.music.data.model.PlaylistItem
import com.concept.music.data.model.PlaylistTagItem
import com.concept.music.data.model.SceneCategoryItem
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

private fun normalizeCurationCoverUrl(raw: String?, size: Int = 400): String {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return ""
    val resized = trimmed
        .replace("{size}", size.toString())
        .replace("{SIZE}", size.toString())
    return when {
        resized.startsWith("https://", ignoreCase = true) -> resized
        resized.startsWith("http://", ignoreCase = true) -> "https://${resized.substring(7)}"
        resized.startsWith("//") -> "https:$resized"
        else -> resized
    }
}

private fun formatCompactCount(count: Long): String {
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
    // 优先使用规范全局 ID（global_collection_id / content_id，兼容 collection_3_* 与 specialid）
    val id = o.nonBlankText("global_collection_id")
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

/** 1b. 类目精选歌单（`top_playlist.js`: POST `/v2/special_recommend`） */
internal suspend fun MusicApiRepository.topSpecialPlaylistsImpl(
    categoryId: Int = 0,
    sort: Int = 1,
    page: Int = 1,
    pageSize: Int = 30
): List<PlaylistItem> {
    val session = accounts.context()?.session
    val clientTime = System.currentTimeMillis() / 1000L
    val mid = runCatching { device().mid }.getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: "10000000000000000000000000000000"
    val uidNum = session?.userId?.toLongOrNull() ?: 0L
    val specialRecommend = JsonObject().apply {
        addProperty("withtag", 1)
        addProperty("withsong", 1)
        addProperty("sort", sort)
        addProperty("ugc", 1)
        addProperty("is_selected", 0)
        addProperty("withrecommend", 1)
        addProperty("area_code", 1)
        addProperty("categoryid", categoryId)
    }
    val body = JsonObject().apply {
        addProperty("appid", KugouSigner.APP_ID)
        addProperty("mid", mid)
        addProperty("clientver", KugouSigner.CLIENT_VERSION)
        addProperty("platform", "android")
        addProperty("clienttime", clientTime.toString())
        addProperty("userid", uidNum)
        addProperty("module_id", 1)
        addProperty("page", page.coerceAtLeast(1))
        addProperty("pagesize", pageSize.coerceIn(10, 50))
        addProperty("key", KugouSigner.paramsKey(clientTime))
        add("special_recommend", specialRecommend)
        addProperty("req_multi", 1)
        addProperty("retrun_min", 5)
        addProperty("return_special_falg", 1)
    }
    val resp = transport.callAdvanced(
        path = "/v2/special_recommend",
        method = "POST",
        session = session,
        body = body,
        headers = mapOf("x-router" to "specialrec.service.kugou.com"),
        sign = true,
        includeDefaultParams = true,
        idempotent = true
    ).requireSuccess()
    val root = resp.data.firstDataObject()
    val raw = root.objects("special_list")
        .ifEmpty { resp.data.objects("special_list") }
        .ifEmpty { root.objects("list") }
    return raw.mapNotNull(::parsePlaylistItemFromJson).distinctBy { it.id }
}

private fun mapThemeTypeLabel(rawType: String?): String = when (rawType?.trim()?.lowercase(Locale.US)) {
    "time_scene" -> "时段场景"
    "mood", "emotion" -> "心情氛围"
    "style", "genre" -> "曲风流派"
    "scene" -> "生活场景"
    "language" -> "语种精选"
    else -> ""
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
        val timeWindow = o.objects("show_tm").firstOrNull()?.let { tm ->
            val beg = tm.nonBlankText("beg")
            val end = tm.nonBlankText("end")
            if (beg != null && end != null) "$beg-$end" else null
        }
        val tagParts = listOfNotNull(
            o.nonBlankText("tag_name")
                ?: mapThemeTypeLabel(o.nonBlankText("type")).takeIf { it.isNotBlank() }
                ?: o.nonBlankText("theme_list_title")
                ?: fallbackTag.takeIf { it.isNotBlank() },
            timeWindow
        )
        out.add(
            ThemePlaylistItem(
                id = id,
                title = title,
                subtitle = subtitle,
                coverUrl = cover,
                playCount = playCount,
                tag = tagParts.joinToString(" · ")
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

/** 1e. 音效歌单（`playlist_effect.js`: POST `/pubsongs/v1/get_sound_effect_list`） */
internal suspend fun MusicApiRepository.soundEffectPlaylistsImpl(
    page: Int = 1,
    pageSize: Int = 30
): List<PlaylistItem> {
    val session = accounts.context()?.session
    val body = JsonObject().apply {
        addProperty("page", page.coerceAtLeast(1))
        addProperty("pagesize", pageSize.coerceIn(10, 50))
    }
    val resp = transport.call(
        path = "/pubsongs/v1/get_sound_effect_list",
        session = session,
        method = "POST",
        body = body,
        idempotent = true
    ).requireSuccess()
    val root = resp.data.firstDataObject()
    val raw = root.objects("list")
        .ifEmpty { root.objects("info") }
        .ifEmpty { root.objects("special_list") }
    return raw.mapNotNull(::parsePlaylistItemFromJson).distinctBy { it.id }
}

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
        val cover = normalizeCurationCoverUrl(
            o.nonBlankText("pic")
                ?: o.nonBlankText("bg_pic")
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

/** 2b. 场景官方歌单子标签（`scene_module.js`: POST `/scene/v1/scene/module`，筛选 `content_type == 1`） */
internal suspend fun MusicApiRepository.sceneRankSubTagsImpl(
    sceneId: String,
    forceRefresh: Boolean = false
): List<SceneSubTagItem> {
    val cleanId = sceneId.trim()
    if (cleanId.isEmpty()) return emptyList()
    if (!forceRefresh) {
        sceneSubTagsCache[cleanId]?.takeIf { it.isNotEmpty() }?.let { return it }
    }
    val session = accounts.context()?.session
    val resp = transport.call(
        path = "/scene/v1/scene/module",
        session = session,
        method = "POST",
        query = mapOf("scene_id" to cleanId),
        idempotent = true
    ).requireSuccess()
    val root = resp.data.firstDataObject()
    val musicModules = root.obj("content")?.objects("music")
        .orEmpty()
        .ifEmpty { root.objects("music") }
    val out = ArrayList<SceneSubTagItem>()
    val seen = HashSet<Int>()
    for (mod in musicModules) {
        for (ex in mod.objects("extra")) {
            if ((ex.number("content_type") ?: 0) != 1) continue
            val tagId = ex.number("tag_id") ?: continue
            val tagName = ex.nonBlankText("tag_name") ?: continue
            if (tagId > 0 && seen.add(tagId)) {
                out.add(SceneSubTagItem(tagId = tagId, name = tagName))
            }
        }
    }
    if (out.isNotEmpty()) {
        sceneSubTagsCache.put(cleanId, out)
    }
    return out
}

/**
 * 2c. 场景热榜歌单（官方正确链路：`scene_module` → `content_type == 1` 的 `tag_id` →
 * `scene_collection_list.js`: POST `/scene/v1/distribution/collection_list`）
 */
internal suspend fun MusicApiRepository.sceneRankPlaylistsImpl(
    sceneId: String,
    sort: String = "hot",
    tagId: Int = 0,
    page: Int = 1,
    pageSize: Int = 24
): List<PlaylistItem> = coroutineScope {
    val cleanId = sceneId.trim()
    if (cleanId.isEmpty()) return@coroutineScope emptyList()
    val targetTagIds = if (tagId > 0) {
        listOf(tagId)
    } else {
        sceneRankSubTagsImpl(cleanId).take(3).map { it.tagId }
    }
    if (targetTagIds.isEmpty()) return@coroutineScope emptyList()

    val session = accounts.context()?.session
    val uidNum = session?.userId?.toLongOrNull() ?: 0L
    val perTagSize = if (targetTagIds.size == 1) pageSize.coerceIn(10, 40) else 16

    data class TaggedPlaylist(val item: PlaylistItem, val createTime: Long, val order: Int)

    val batches = targetTagIds.mapIndexed { tagIdx, tid ->
        async {
            suspendRunCatching {
                val body = JsonObject().apply {
                    addProperty("appid", KugouSigner.APP_ID)
                    addProperty("clientver", KugouSigner.CLIENT_VERSION)
                    addProperty("token", session?.token.orEmpty())
                    addProperty("userid", uidNum)
                    addProperty("tag_id", tid)
                    addProperty("page", page.coerceAtLeast(1))
                    addProperty("page_size", perTagSize)
                    add("exposed_data", JsonArray())
                }
                val resp = transport.call(
                    path = "/scene/v1/distribution/collection_list",
                    session = session,
                    method = "POST",
                    body = body,
                    idempotent = true
                ).requireSuccess()
                val root = resp.data.firstDataObject()
                val raw = root.objects("list")
                    .ifEmpty { root.objects("lists") }
                    .ifEmpty { root.objects("info") }
                raw.mapIndexedNotNull { idx, entry ->
                    val pl = parsePlaylistItemFromJson(entry.obj("special_info") ?: entry) ?: return@mapIndexedNotNull null
                    val ct = entry.longNumber("create_time") ?: 0L
                    TaggedPlaylist(pl, ct, tagIdx * 100 + idx)
                }
            }.getOrDefault(emptyList())
        }
    }.awaitAll().flatten()

    val seen = HashSet<String>()
    val deduped = batches.filter { seen.add(it.item.id) }
    val sorted = when (sort) {
        "hot" -> deduped.sortedByDescending { it.item.playCount }
        "new" -> deduped.sortedByDescending { it.createTime }
        else -> deduped.sortedBy { it.order }
    }
    sorted.map { it.item }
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
