package com.concept.music.data.kugou

import com.concept.music.data.model.AlbumItem
import com.concept.music.data.model.AlbumShopSection
import com.concept.music.data.model.ArtistItem
import com.concept.music.data.model.IpZoneItem
import com.concept.music.data.model.LongAudioRankEntry
import com.concept.music.data.model.LongAudioRankSection
import com.concept.music.data.model.PlaylistItem
import com.concept.music.data.model.PlaylistTagItem
import com.concept.music.data.model.SceneCategoryItem
import com.concept.music.data.model.SheetRankItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongRankingSummary
import com.concept.music.data.model.ThemePlaylistItem
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.net.URLDecoder
import java.util.Locale

private fun normalizeExtendedCoverUrl(raw: String?, size: Int = 400): String {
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

private fun extractIpIdFromSpecialLink(specialLink: String?): Int {
    val raw = specialLink?.trim().orEmpty()
    if (raw.isEmpty()) return 0
    fun parseQuery(src: String): Map<String, String> {
        val query = src.substringAfter('?', src)
        val out = LinkedHashMap<String, String>()
        query.split('&').forEach { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = pair.substring(0, idx).trim()
                val v = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }
                    .getOrDefault(pair.substring(idx + 1))
                out[k] = v
            }
        }
        return out
    }
    val top = parseQuery(raw)
    top["ip_id"]?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
    val innerPath = top["path"].orEmpty()
    if (innerPath.isNotBlank()) {
        val nested = parseQuery(innerPath)
        nested["ip_id"]?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
    }
    val regex = Regex("""ip_id=(\d+)""")
    return regex.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
}

internal fun parsePlaylistItemFromJson(o: JsonObject): PlaylistItem? {
    val id = o.nonBlankText("global_collection_id")
        ?: o.nonBlankText("specialid")
        ?: o.nonBlankText("list_create_gid")
        ?: o.nonBlankText("gid")
        ?: o.nonBlankText("id")
        ?: return null
    val name = o.nonBlankText("specialname")
        ?: o.nonBlankText("name")
        ?: o.nonBlankText("title")
        ?: return null
    val cover = normalizeExtendedCoverUrl(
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
        ?: 0
    val creator = o.nonBlankText("nickname")
        ?: o.nonBlankText("username")
        ?: o.nonBlankText("list_create_username")
        ?: o.nonBlankText("author_name")
        ?: ""
    val intro = o.nonBlankText("intro")
        ?: o.nonBlankText("desc")
        ?: o.nonBlankText("reason")
        ?: ""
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

internal fun parseAlbumItemFromJson(o: JsonObject): AlbumItem? {
    val id = o.nonBlankText("albumid")
        ?: o.nonBlankText("album_id")
        ?: o.nonBlankText("id")
        ?: return null
    val name = o.nonBlankText("albumname")
        ?: o.nonBlankText("album_name")
        ?: o.nonBlankText("name")
        ?: o.nonBlankText("title")
        ?: return null
    val artist = o.nonBlankText("singername")
        ?: o.nonBlankText("singer_name")
        ?: o.nonBlankText("author_name")
        ?: o.objects("authors").mapNotNull { it.nonBlankText("author_name") ?: it.nonBlankText("singer_name") }
            .takeIf { it.isNotEmpty() }?.joinToString(" / ")
        ?: ""
    val cover = normalizeExtendedCoverUrl(
        o.nonBlankText("imgurl")
            ?: o.nonBlankText("sizable_cover")
            ?: o.nonBlankText("album_img")
            ?: o.nonBlankText("cover")
            ?: o.nonBlankText("pic")
            ?: o.nonBlankText("img")
    )
    val songCount = o.number("songcount") ?: o.number("song_count") ?: 0
    val publishDate = o.nonBlankText("publishtime")
        ?: o.nonBlankText("publish_date")
        ?: o.nonBlankText("publish_time")
        ?: ""
    val intro = o.nonBlankText("intro") ?: o.nonBlankText("desc") ?: o.nonBlankText("slogan") ?: ""
    val company = o.nonBlankText("company") ?: ""
    return AlbumItem(
        id = id,
        name = name,
        artist = artist,
        coverUrl = cover,
        songCount = songCount.coerceAtLeast(0),
        publishDate = publishDate.take(10),
        intro = intro,
        company = company
    )
}

/** 1. 热门歌手榜（`singer_list.js`: GET `/ocean/v6/singer/list`） */
internal suspend fun MusicApiRepository.singerRankListImpl(
    type: Int = 0,
    sexType: Int = 0,
    hotSize: Int = 100
): List<ArtistItem> {
    val session = accounts.context()?.session
    val resp = transport.call(
        path = "/ocean/v6/singer/list",
        session = session,
        method = "GET",
        query = mapOf(
            "hotsize" to hotSize.coerceIn(20, 200).toString(),
            "musician" to "0",
            "sextype" to sexType.toString(),
            "showtype" to "2",
            "type" to type.toString()
        ),
        idempotent = true
    )
    val root = resp.data.firstDataObject()
    val rawGroups = root.objects("info").ifEmpty { root.objects("list") }
    val out = ArrayList<ArtistItem>(64)
    val seen = HashSet<String>()
    fun appendArtist(o: JsonObject) {
        val id = o.nonBlankText("singerid") ?: o.nonBlankText("author_id") ?: o.nonBlankText("id") ?: return
        if (!seen.add(id)) return
        val name = o.nonBlankText("singername") ?: o.nonBlankText("author_name") ?: o.nonBlankText("name") ?: return
        val avatar = normalizeExtendedCoverUrl(
            o.nonBlankText("imgurl") ?: o.nonBlankText("sizable_avatar") ?: o.nonBlankText("avatar") ?: o.nonBlankText("pic")
        )
        val songCount = o.number("songcount") ?: o.number("song_count") ?: 0
        val albumCount = o.number("albumcount") ?: o.number("album_count") ?: 0
        val fans = o.longNumber("fanscount") ?: o.longNumber("heat") ?: 0L
        val intro = o.nonBlankText("intro")
            ?: fans.takeIf { it > 0L }?.let { "热度 ${formatCompactCount(it)}" }
            ?: ""
        out.add(
            ArtistItem(
                id = id,
                name = name,
                avatarUrl = avatar,
                songCount = songCount.coerceAtLeast(0),
                albumCount = albumCount.coerceAtLeast(0),
                intro = intro
            )
        )
    }
    for (group in rawGroups) {
        val nested = group.objects("singer")
            .ifEmpty { group.objects("singers") }
            .ifEmpty { group.objects("list") }
        if (nested.isNotEmpty()) {
            nested.forEach(::appendArtist)
        } else {
            appendArtist(group)
        }
    }
    return out
}

/** 2a. 新碟上架（`top_album.js`: POST `/musicadservice/v1/mobile_newalbum_sp`） */
internal suspend fun MusicApiRepository.topNewAlbumsImpl(
    page: Int = 1,
    pageSize: Int = 30
): List<AlbumItem> {
    val session = accounts.context()?.session
    val body = JsonObject().apply {
        addProperty("apiver", 20)
        addProperty("token", session?.token.orEmpty())
        addProperty("page", page.coerceAtLeast(1))
        addProperty("pagesize", pageSize.coerceIn(10, 60))
        addProperty("withpriv", 1)
    }
    val resp = transport.call(
        path = "/musicadservice/v1/mobile_newalbum_sp",
        session = session,
        method = "POST",
        body = body,
        idempotent = true
    )
    val root = resp.data.firstDataObject()
    val candidates = root.objects("list")
        .ifEmpty { root.objects("info") }
        .ifEmpty { root.obj("data")?.objects("list").orEmpty() }
    val seen = HashSet<String>()
    return candidates.mapNotNull { o ->
        val parsed = parseAlbumItemFromJson(o) ?: return@mapNotNull null
        if (seen.add(parsed.id)) parsed else null
    }
}

/** 2b. 官方唱片店（`album_shop.js`: GET `/zhuanjidata/v3/album_shop_v2/get_classify_data`） */
internal suspend fun MusicApiRepository.albumShopSectionsImpl(): List<AlbumShopSection> {
    val session = accounts.context()?.session
    val resp = transport.call(
        path = "/zhuanjidata/v3/album_shop_v2/get_classify_data",
        session = session,
        method = "GET",
        idempotent = true
    )
    val root = resp.data.firstDataObject()
    val list = root.objects("list")
        .ifEmpty { root.objects("info") }
        .ifEmpty { root.objects("classify") }
    val sections = ArrayList<AlbumShopSection>()
    val loose = ArrayList<AlbumItem>()
    for (entry in list) {
        val children = entry.objects("album_list")
            .ifEmpty { entry.objects("albums") }
            .ifEmpty { entry.objects("list") }
            .ifEmpty { entry.objects("info") }
            .ifEmpty { entry.objects("data") }
        if (children.isNotEmpty()) {
            val title = entry.nonBlankText("name")
                ?: entry.nonBlankText("title")
                ?: entry.nonBlankText("classify_name")
                ?: "精选专辑"
            val albums = children.mapNotNull(::parseAlbumItemFromJson).distinctBy { it.id }
            if (albums.isNotEmpty()) {
                sections.add(AlbumShopSection(title = title, albums = albums))
            }
        } else {
            parseAlbumItemFromJson(entry)?.let(loose::add)
        }
    }
    if (sections.isEmpty() && loose.isNotEmpty()) {
        sections.add(AlbumShopSection(title = "唱片店精选", albums = loose.distinctBy { it.id }))
    }
    return sections
}

/** 3a. 歌单分类标签（`playlist_tags.js`: POST `/pubsongs/v1/get_tags_by_type`） */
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
    )
    val root = resp.data.firstDataObject()
    val groups = root.objects("info")
        .ifEmpty { root.objects("list") }
        .ifEmpty { root.objects("tags") }
    val out = ArrayList<PlaylistTagItem>()
    val seen = HashSet<Int>()
    // 置顶「推荐」与「Hi-Res」快捷标签（对齐 top_playlist.js）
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

/** 3b. 类目精选歌单（`top_playlist.js`: POST `/v2/special_recommend`） */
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
        addProperty("withsong", 0)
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
    )
    val root = resp.data.firstDataObject()
    val raw = root.objects("special_list")
        .ifEmpty { resp.data.objects("special_list") }
        .ifEmpty { root.objects("list") }
    return raw.mapNotNull(::parsePlaylistItemFromJson).distinctBy { it.id }
}

/** 3c. 官方主题歌单（`theme_playlist.js`: POST `/v2/getthemelist`） */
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
    )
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
        val cover = normalizeExtendedCoverUrl(
            o.nonBlankText("pic")
                ?: o.nonBlankText("imgurl")
                ?: o.nonBlankText("cover")
                ?: o.nonBlankText("pic_url")
                ?: o.nonBlankText("bg_pic")
        )
        val playCount = o.longNumber("play_count") ?: o.longNumber("playcount") ?: 0L
        val tag = o.nonBlankText("tag_name") ?: fallbackTag
        out.add(ThemePlaylistItem(id = id, title = title, subtitle = subtitle, coverUrl = cover, playCount = playCount, tag = tag))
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

/** 3d. 主题歌单曲目（`theme_playlist_track.js`: POST `/v2/gettheme_songidlist`） */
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
    )
    val parsed = parseSongs(resp.data)
    if (parsed.isNotEmpty()) {
        return suspendRunCatching { enrichSongsPrivilegeLite(parsed) }.getOrDefault(parsed)
    }
    return emptyList()
}

/** 3e. 音效歌单（`playlist_effect.js`: POST `/pubsongs/v1/get_sound_effect_list`） */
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
    )
    val root = resp.data.firstDataObject()
    val raw = root.objects("list")
        .ifEmpty { root.objects("info") }
        .ifEmpty { root.objects("special_list") }
    return raw.mapNotNull(::parsePlaylistItemFromJson).distinctBy { it.id }
}

/** 4. 单曲官方成绩单概要（`song_ranking.js`: GET `/grow/v1/song_ranking/play_page/ranking_info`，免登录） */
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
        )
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
    val rankCount = data.number("rank_count")
        ?: data.number("total_rank_count")
        ?: data.number("on_rank_count")
        ?: 0

    fun inspectObj(o: JsonObject) {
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

    val directHeadline = data.nonBlankText("desc")
        ?: data.nonBlankText("title")
        ?: data.nonBlankText("summary")
        ?: data.nonBlankText("copywriting")
        ?: ""
    val badgeList = badges.take(4).toList()
    val hasAny = badgeList.isNotEmpty() || directHeadline.isNotBlank() || rankCount > 0 || bestRank > 0
    if (!hasAny) {
        return SongRankingSummary(hasRanking = false)
    }
    val headline = directHeadline.ifBlank {
        when {
            topRankName.isNotBlank() && bestRank > 0 -> "曾登 $topRankName 第 $bestRank 名"
            rankCount > 0 -> "累计上榜 $rankCount 次"
            badgeList.isNotEmpty() -> badgeList.first()
            else -> "酷狗官方在榜曲目"
        }
    }
    return SongRankingSummary(
        hasRanking = true,
        headline = headline,
        badges = badgeList,
        rankCount = rankCount.coerceAtLeast(badgeList.size),
        bestRank = bestRank,
        topRankName = topRankName
    )
}

/** 5a. [后置] 场景热榜类目（`scene_lists.js`: GET `/scene/v1/scene/list`） */
internal suspend fun MusicApiRepository.sceneRankCategoriesImpl(): List<SceneCategoryItem> {
    val session = accounts.context()?.session
    val resp = transport.call(
        path = "/scene/v1/scene/list",
        session = session,
        method = "GET",
        idempotent = true
    )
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
        val subtitle = o.nonBlankText("desc") ?: o.nonBlankText("sub_title") ?: o.nonBlankText("intro") ?: ""
        val cover = normalizeExtendedCoverUrl(
            o.nonBlankText("pic") ?: o.nonBlankText("cover") ?: o.nonBlankText("imgurl") ?: o.nonBlankText("icon")
        )
        out.add(SceneCategoryItem(id = id, name = name, subtitle = subtitle, coverUrl = cover))
    }
    for (g in raw) {
        val nested = g.objects("scenes").ifEmpty { g.objects("scene_list") }.ifEmpty { g.objects("list") }
        if (nested.isNotEmpty()) nested.forEach(::appendScene) else appendScene(g)
    }
    return out
}

/** 5b. [后置] 场景热榜歌单（`scene_lists_v2.js`: POST `/scene/v1/scene/list_v2`） */
internal suspend fun MusicApiRepository.sceneRankPlaylistsImpl(
    sceneId: String,
    sort: String = "hot",
    page: Int = 1,
    pageSize: Int = 24
): List<PlaylistItem> {
    val cleanId = sceneId.trim()
    if (cleanId.isEmpty()) return emptyList()
    val session = accounts.context()?.session
    val sortType = when (sort) {
        "hot" -> "2"
        "new" -> "3"
        else -> "1"
    }
    val body = JsonObject().apply {
        add("exposure", JsonArray())
    }
    val resp = transport.call(
        path = "/scene/v1/scene/list_v2",
        session = session,
        method = "POST",
        query = mapOf(
            "scene_id" to cleanId,
            "page" to page.coerceAtLeast(1).toString(),
            "pagesize" to pageSize.coerceIn(10, 40).toString(),
            "sort_type" to sortType,
            "kugouid" to (session?.userId?.takeIf { it.isNotBlank() } ?: "0")
        ),
        body = body,
        idempotent = true
    )
    val root = resp.data.firstDataObject()
    val lists = root.objects("lists")
        .ifEmpty { root.objects("list") }
        .ifEmpty { root.objects("special_list") }
        .ifEmpty { root.objects("info") }
    return lists.mapNotNull { entry ->
        parsePlaylistItemFromJson(entry.obj("special_info") ?: entry.obj("info") ?: entry)
    }.distinctBy { it.id }
}

/** 6a. [后置] IP 专区列表（`ip_zone.js`: GET `/v1/zone/index`, `x-router: yuekucategory.kugou.com`） */
internal suspend fun MusicApiRepository.ipZoneListImpl(): List<IpZoneItem> {
    val session = accounts.context()?.session
    val resp = transport.call(
        path = "/v1/zone/index",
        session = session,
        method = "GET",
        headers = mapOf("x-router" to "yuekucategory.kugou.com"),
        idempotent = true
    )
    val root = resp.data.firstDataObject()
    val raw = root.objects("list").ifEmpty { root.objects("info") }
    val seen = HashSet<String>()
    return raw.mapNotNull { o ->
        val name = o.nonBlankText("name") ?: o.nonBlankText("title") ?: return@mapNotNull null
        val ipId = (o.number("ip_id") ?: 0).takeIf { it > 0 }
            ?: extractIpIdFromSpecialLink(o.nonBlankText("special_link"))
        val id = o.nonBlankText("id") ?: ipId.takeIf { it > 0 }?.toString() ?: name
        if (!seen.add(id)) return@mapNotNull null
        val cover = normalizeExtendedCoverUrl(
            o.nonBlankText("imgurl") ?: o.nonBlankText("pic") ?: o.nonBlankText("cover") ?: o.nonBlankText("banner")
        )
        val subtitle = o.nonBlankText("desc") ?: o.nonBlankText("intro") ?: o.nonBlankText("sub_title") ?: ""
        IpZoneItem(id = id, ipId = ipId, name = name, subtitle = subtitle, coverUrl = cover)
    }
}

/** 6b. [后置] IP 专区歌单（`ip_playlist.js`: POST `/ocean/v6/pubsongs/list_info_for_ip`） */
internal suspend fun MusicApiRepository.ipZonePlaylistsImpl(
    ipId: Int,
    page: Int = 1,
    pageSize: Int = 24
): List<PlaylistItem> {
    if (ipId <= 0) return emptyList()
    val session = accounts.context()?.session
    val resp = transport.call(
        path = "/ocean/v6/pubsongs/list_info_for_ip",
        session = session,
        method = "POST",
        query = mapOf(
            "ip" to ipId.toString(),
            "page" to page.coerceAtLeast(1).toString(),
            "pagesize" to pageSize.coerceIn(10, 40).toString()
        ),
        idempotent = true
    )
    val root = resp.data.firstDataObject()
    val raw = root.objects("info")
        .ifEmpty { root.objects("list") }
        .ifEmpty { root.objects("special_list") }
    return raw.mapNotNull(::parsePlaylistItemFromJson).distinctBy { it.id }
}

/** 7. [后置] 听书榜推荐（`longaudio_rank_recommend.js`: GET `/longaudio/v1/home_new/rank_card_recommend?platform=ios`） */
internal suspend fun MusicApiRepository.longAudioRankSectionsImpl(): List<LongAudioRankSection> {
    val session = accounts.context()?.session
    val resp = transport.call(
        path = "/longaudio/v1/home_new/rank_card_recommend",
        session = session,
        method = "GET",
        query = mapOf("platform" to "ios"),
        idempotent = true
    )
    val root = resp.data.firstDataObject()
    val cards = root.objects("rank_list")
        .ifEmpty { root.objects("list") }
        .ifEmpty { root.objects("cards") }
        .ifEmpty { root.objects("info") }
    fun parseEntry(o: JsonObject, fallbackCat: String): LongAudioRankEntry? {
        val title = o.nonBlankText("album_name")
            ?: o.nonBlankText("title")
            ?: o.nonBlankText("name")
            ?: return null
        val id = o.nonBlankText("album_id") ?: o.nonBlankText("id") ?: title
        val author = o.nonBlankText("author_name")
            ?: o.nonBlankText("anchor_name")
            ?: o.nonBlankText("singer_name")
            ?: o.nonBlankText("announcer")
            ?: ""
        val cover = normalizeExtendedCoverUrl(
            o.nonBlankText("sizable_cover")
                ?: o.nonBlankText("cover")
                ?: o.nonBlankText("imgurl")
                ?: o.nonBlankText("pic")
                ?: o.nonBlankText("album_img")
        )
        val count = o.longNumber("play_count")
            ?: o.longNumber("playcount")
            ?: o.longNumber("hot")
            ?: 0L
        val countText = o.nonBlankText("play_count_str")
            ?: o.nonBlankText("heat_text")
            ?: formatCompactCount(count)
        val intro = o.nonBlankText("intro") ?: o.nonBlankText("desc") ?: o.nonBlankText("reason") ?: ""
        val cat = o.nonBlankText("category_name") ?: o.nonBlankText("tag") ?: fallbackCat
        return LongAudioRankEntry(
            id = id,
            title = title,
            author = author,
            coverUrl = cover,
            playCountText = countText,
            intro = intro,
            category = cat
        )
    }
    val sections = ArrayList<LongAudioRankSection>()
    val loose = ArrayList<LongAudioRankEntry>()
    for (card in cards) {
        val cardTitle = card.nonBlankText("rank_name")
            ?: card.nonBlankText("title")
            ?: card.nonBlankText("name")
            ?: "热门听书榜"
        val cardSub = card.nonBlankText("sub_title") ?: card.nonBlankText("desc") ?: card.nonBlankText("update_time") ?: ""
        val children = card.objects("album_list")
            .ifEmpty { card.objects("albums") }
            .ifEmpty { card.objects("items") }
            .ifEmpty { card.objects("list") }
            .ifEmpty { card.objects("songs") }
        if (children.isNotEmpty()) {
            val entries = children.mapNotNull { parseEntry(it, cardTitle) }.distinctBy { it.id }
            if (entries.isNotEmpty()) {
                sections.add(LongAudioRankSection(title = cardTitle, subtitle = cardSub, items = entries))
            }
        } else {
            parseEntry(card, "听书")?.let(loose::add)
        }
    }
    if (sections.isEmpty() && loose.isNotEmpty()) {
        sections.add(LongAudioRankSection(title = "听书热榜", subtitle = "酷狗长音频推荐", items = loose.distinctBy { it.id }))
    }
    return sections
}

/** 8. [后置] 曲谱榜（`sheet_rank.js`: POST `/opern/v1/home/get_rank_opern`） */
internal suspend fun MusicApiRepository.sheetMusicRankListImpl(
    instrument: Int = 1,
    level: Int = 0,
    page: Int = 1,
    pageSize: Int = 30
): List<SheetRankItem> {
    val session = accounts.context()?.session
    val resp = transport.call(
        path = "/opern/v1/home/get_rank_opern",
        session = session,
        method = "POST",
        query = mapOf(
            "pagesize" to pageSize.coerceIn(10, 50).toString(),
            "page" to page.coerceAtLeast(1).toString(),
            "opern_level" to level.toString(),
            "instruments" to instrument.toString(),
            "tagid" to "0"
        ),
        idempotent = true
    )
    val instLabel = when (instrument) {
        3 -> "钢琴"
        2 -> "尤克里里"
        4 -> "简谱"
        else -> "吉他"
    }
    val lvlLabel = when {
        instrument == 1 && level == 2 -> "基础"
        instrument == 1 && level == 0 -> "中级"
        instrument == 1 && level == 1 -> "进阶"
        level == 1 -> "进阶"
        else -> "基础"
    }
    val root = resp.data.firstDataObject()
    val raw = root.objects("list")
        .ifEmpty { root.objects("opern_list") }
        .ifEmpty { root.objects("info") }
    val seen = HashSet<String>()
    return raw.mapNotNull { o ->
        val title = o.nonBlankText("song_name")
            ?: o.nonBlankText("opern_name")
            ?: o.nonBlankText("title")
            ?: o.nonBlankText("name")
            ?: return@mapNotNull null
        val id = o.nonBlankText("opern_id") ?: o.nonBlankText("id") ?: title
        if (!seen.add(id)) return@mapNotNull null
        val artist = o.nonBlankText("singer_name")
            ?: o.nonBlankText("author_name")
            ?: o.nonBlankText("artist")
            ?: ""
        val cover = normalizeExtendedCoverUrl(
            o.nonBlankText("cover")
                ?: o.nonBlankText("album_img")
                ?: o.nonBlankText("imgurl")
                ?: o.nonBlankText("sizable_cover")
                ?: o.nonBlankText("pic")
        )
        val count = o.longNumber("view_count")
            ?: o.longNumber("play_count")
            ?: o.longNumber("hot")
            ?: o.longNumber("use_count")
            ?: 0L
        val albumAudioId = o.nonBlankText("album_audio_id") ?: o.nonBlankText("mixsongid") ?: ""
        SheetRankItem(
            id = id,
            title = title,
            artist = artist,
            coverUrl = cover,
            instrumentLabel = o.nonBlankText("instrument_name") ?: instLabel,
            levelLabel = o.nonBlankText("level_name") ?: lvlLabel,
            playCount = count.coerceAtLeast(0L),
            albumAudioId = albumAudioId
        )
    }
}
