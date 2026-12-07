package com.concept.music.data.kugou

import com.concept.music.data.model.RankItem
import com.concept.music.data.model.Song
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun MusicApiRepository.dailyRecommendImpl(): List<Song> {
    val initialCtx = accounts.context()
    val initialUserId = accounts.state.value.currentId
    val session = initialCtx?.session
    fun isAccountUnchanged(): Boolean =
        if (initialCtx != null) accounts.isCurrent(initialCtx)
        else accounts.state.value.currentId == initialUserId && accounts.context() == null

    if (session != null) {
        // 通道 1a（首选）：POST /everyday_song_recommend body={platform:"android", userid}
        val primarySongs = suspendRunCatching {
            val response = transport.call(
                "/everyday_song_recommend",
                session,
                method = "POST",
                body = json("platform" to "android", "userid" to session.userId),
                headers = mapOf("x-router" to "everydayrec.service.kugou.com"),
                idempotent = true
            )
            parseSongs(response.data)
        }.getOrNull()

        if (!primarySongs.isNullOrEmpty()) {
            val enrichedPrimary = suspendRunCatching { enrichSongsPrivilegeLite(primarySongs) }.getOrDefault(primarySongs)
            if (isAccountUnchanged()) {
                recordUserTasteSeeds(enrichedPrimary)
            }
            return enrichedPrimary
        }

        // 通道 1b（备选，对齐桌面端与 everyday_recommend.js）：POST /everyday_song_recommend?platform=ios
        val iosSongs = suspendRunCatching {
            val response = transport.call(
                "/everyday_song_recommend",
                session,
                method = "POST",
                query = mapOf("platform" to "ios"),
                headers = mapOf("x-router" to "everydayrec.service.kugou.com"),
                idempotent = true
            )
            parseSongs(response.data)
        }.getOrNull()

        if (!iosSongs.isNullOrEmpty()) {
            val enrichedIos = suspendRunCatching { enrichSongsPrivilegeLite(iosSongs) }.getOrDefault(iosSongs)
            if (isAccountUnchanged()) {
                recordUserTasteSeeds(enrichedIos)
            }
            return enrichedIos
        }
    }

    // 通道 2（备选，对齐桌面端与 everyday_style_recommend.js）
    val styleSongs = suspendRunCatching {
        val response = transport.call(
            "/everydayrec.service/everyday_style_recommend",
            session,
            method = "POST",
            query = mapOf("tagids" to ""),
            body = JsonObject(),
            idempotent = true
        )
        parseSongs(response.data)
    }.getOrNull()

    if (!styleSongs.isNullOrEmpty()) {
        val enrichedStyle = suspendRunCatching { enrichSongsPrivilegeLite(styleSongs) }.getOrDefault(styleSongs)
        if (isAccountUnchanged()) {
            recordUserTasteSeeds(enrichedStyle)
        }
        return enrichedStyle
    }

    // 当个性化日推暂未生成或未登录时，自动平滑加载概念精选推荐，确保首屏不出现 0 首
    val fallbackSongs = suspendRunCatching {
        searchSongs("热歌", page = 1, pageSize = 30)
    }.getOrNull()

    return fallbackSongs?.songs ?: emptyList()
}

internal suspend fun MusicApiRepository.resolveLatestRankVolId(rankId: Int): Int {
    val todayKey = "${rankId}_${today()}"
    rankLatestVolMap[todayKey]?.let { if (it > 0) return it }
    val minuteStamp = (System.currentTimeMillis() / 60_000L).toString()
    val fetchedVol = suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/api/v3/rank/vol",
            host = "http://mobilecdnbj.kugou.com",
            query = mapOf(
                "plat" to "0",
                "ranktype" to "2",
                "rankid" to rankId.toString(),
                "with_res_tag" to "0",
                "_t" to minuteStamp
            ),
            sign = false,
            includeDefaultParams = false
        ).requireSuccess()
        val infoArr = response.data.obj("data")?.arr("info")
            ?: response.data.arr("info")
            ?: response.data.arr("vol_list")
        val latestObj = infoArr?.firstOrNull { it.isJsonObject }?.asJsonObject
        latestObj?.number("volid") ?: latestObj?.number("rank_cid") ?: 0
    }.getOrDefault(0)
    if (fetchedVol > 0) {
        rankLatestVolMap[todayKey] = fetchedVol
    }
    return fetchedVol
}

internal suspend fun MusicApiRepository.rankListImpl(): List<RankItem> = coroutineScope {
    val minuteStamp = (System.currentTimeMillis() / 60_000L).toString()
    val todayKeySuffix = today()
    val rawRanks = suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/api/v3/rank/list",
            host = "http://mobilecdnbj.kugou.com",
            query = mapOf(
                "version" to "9108",
                "plat" to "0",
                "showtype" to "2",
                "withsong" to "1",
                "parentid" to "0",
                "apiver" to "6",
                "area_code" to "1",
                "_t" to minuteStamp
            ),
            sign = false,
            includeDefaultParams = false
        ).requireSuccess()
        val topArray = response.data.obj("data")?.arr("info")
            ?: response.data.arr("info") ?: return@suspendRunCatching emptyList<RankItem>()

        // showtype=2 下既可能是平铺榜单，也可能包含 children 子榜单列表
        val flatObjects = mutableListOf<JsonObject>()
        for (el in topArray) {
            if (el.isJsonObject) {
                val obj = el.asJsonObject
                val children = obj.arr("children")
                if (children != null && children.size() > 0) {
                    children.filter { it.isJsonObject }.forEach { flatObjects.add(it.asJsonObject) }
                }
                if (obj.number("rankid") != null) {
                    flatObjects.add(obj)
                }
            }
        }

        val seenRankIds = HashSet<Int>()
        flatObjects.mapNotNull { o ->
            val id = o.number("rankid") ?: return@mapNotNull null
            if (id <= 0 || !seenRankIds.add(id)) return@mapNotNull null
            val name = (o.text("rankname") ?: "").trim()
            if (name.isBlank()) return@mapNotNull null

            val volId = o.number("volid") ?: o.number("rank_cid") ?: 0
            if (volId > 0) {
                rankLatestVolMap["${id}_$todayKeySuffix"] = volId
            }

            val coverRaw = o.text("imgurl") ?: o.text("pic") ?: o.text("banner7url") ?: o.text("album_img")
            val rawUpdate = (o.text("update_frequency") ?: "").trim()
            val isDailyRank = name.contains("飙升") || name.contains("TOP") || name.contains("新歌") ||
                name.contains("热歌") || name.contains("红歌") || name.contains("分享") ||
                name.contains("雷达") || name.contains("每日") || name.contains("DJ") ||
                name.contains("抖音") || name.contains("快手") || rawUpdate.contains("天") || rawUpdate.contains("日")
            val update = if (isDailyRank) "每日实时更新" else rawUpdate.ifBlank { "每日更新" }

            val classify = o.number("classify") ?: 0
            val category = when {
                name.contains("飙升") || name.contains("TOP") || name.contains("热歌") || name.contains("新歌") || name.contains("分享") || name.contains("红歌") || classify == 1 -> "官方热榜"
                name.contains("ビルボード") || name.contains("Billboard") || name.contains("UK") || name.contains("韩国") || name.contains("日本") || name.contains("欧美") || classify == 4 -> "全球权威"
                else -> "特色曲风"
            }
            val totalCount = o.number("songcount") ?: o.number("count") ?: if (name.contains("500")) 500 else 100
            val songsArr = o.arr("songinfo") ?: o.arr("songs")
            val topSongs = songsArr?.filter { it.isJsonObject }?.take(3)?.mapNotNull {
                val s = it.asJsonObject
                val sName = s.text("songname") ?: s.text("name") ?: s.text("audio_name") ?: ""
                val singer = s.text("singername") ?: s.text("author_name") ?: ""
                if (sName.isNotBlank()) {
                    if (singer.isNotBlank() && !sName.contains(singer)) "$sName - $singer" else sName
                } else null
            } ?: emptyList()

            RankItem(
                rankId = id,
                rankName = name,
                coverUrl = imageUrl(coverRaw),
                updateFrequency = update,
                topSongsPreview = topSongs,
                rankType = classify,
                category = category,
                totalSongs = totalCount
            )
        }
    }.getOrDefault(emptyList())

    val priorityRankOrder = listOf(6666, 8888, 31308, 23784, 52144, 59703, 24971, 33162, 4681, 4673, 38623)
    val sortedRawRanks = rawRanks.sortedWith(
        compareBy<RankItem> { item ->
            val pIdx = priorityRankOrder.indexOf(item.rankId)
            when {
                pIdx >= 0 -> pIdx
                item.category == "官方热榜" -> 100
                item.category == "特色曲风" -> 200
                else -> 300
            }
        }
    )
    val baseList = if (sortedRawRanks.isNotEmpty()) sortedRawRanks else defaultRanks()

    // 仅对前 4 个核心展示榜单在缺失预览曲目时按需补全，避免首屏并发数十个请求拖慢加载速度
    baseList.mapIndexed { idx, item ->
        async {
            if (idx < 4 && item.topSongsPreview.isEmpty()) {
                val liveTop = suspendRunCatching { rankSongs(item.rankId, page = 1, pageSize = 5, enrichPrivilege = false) }
                    .getOrDefault(emptyList())
                if (liveTop.isNotEmpty()) {
                    val previewLines = liveTop.take(3).mapIndexed { i, s ->
                        "${i + 1}. ${s.title} - ${s.artist}"
                    }
                    val liveCover = liveTop.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl.orEmpty()
                    item.copy(
                        topSongsPreview = previewLines,
                        coverUrl = if (liveCover.isNotBlank() && (item.coverUrl.isBlank() || item.coverUrl.contains("20210729"))) liveCover else item.coverUrl
                    )
                } else item
            } else item
        }
    }.map { it.await() }
}

/**
 * 排行榜单页曲目（实时三通道）：
 * 1. 优先解析该榜单今日最新期数 volid / rank_cid，调用实时官方榜单接口 /api/v3/rank/song
 * 2. 网关通道 /openapi/kmr/v2/rank/audio 传入最新 rank_cid（不再硬编码为 0，避免返回历史旧快照）
 * 3. 移动 Web 实时榜单通道 http://m.kugou.com/rank/info/
 */

internal suspend fun MusicApiRepository.rankSongsImpl(
    rankId: Int,
    page: Int = 1,
    pageSize: Int = 100,
    enrichPrivilege: Boolean = true
): List<Song> {
    val session = accounts.context()?.session
    val minuteStamp = (System.currentTimeMillis() / 60_000L).toString()
    val latestVolId = resolveLatestRankVolId(rankId)

    // 通道 1：官方实时排行榜曲目接口 /api/v3/rank/song（附带最新期数 volid 与实时防缓存时间戳）
    val cdnList = suspendRunCatching {
        val queryMap = linkedMapOf(
            "version" to "9108",
            "ranktype" to "2",
            "rankid" to rankId.toString(),
            "page" to page.toString(),
            "pagesize" to pageSize.toString(),
            "plat" to "0",
            "area_code" to "1",
            "_t" to minuteStamp
        )
        if (latestVolId > 0) {
            queryMap["volid"] = latestVolId.toString()
        }
        val response = transport.callAdvanced(
            path = "/api/v3/rank/song",
            host = "http://mobilecdnbj.kugou.com",
            query = queryMap,
            sign = false,
            includeDefaultParams = false
        ).requireSuccess()
        parseSongs(response.data)
    }.getOrNull()

    // 若带 volid 请求未返回，尝试不带 volid 直连最新默认期
    val effectiveCdnList = if (!cdnList.isNullOrEmpty()) {
        cdnList
    } else if (latestVolId > 0) {
        suspendRunCatching {
            val response = transport.callAdvanced(
                path = "/api/v3/rank/song",
                host = "http://mobilecdnbj.kugou.com",
                query = mapOf(
                    "version" to "9108",
                    "rankid" to rankId.toString(),
                    "page" to page.toString(),
                    "pagesize" to pageSize.toString(),
                    "plat" to "0",
                    "area_code" to "1",
                    "_t" to minuteStamp
                ),
                sign = false,
                includeDefaultParams = false
            ).requireSuccess()
            parseSongs(response.data)
        }.getOrNull()
    } else null

    if (!effectiveCdnList.isNullOrEmpty()) {
        return if (enrichPrivilege) {
            suspendRunCatching { enrichSongsPrivilegeLite(effectiveCdnList) }.getOrDefault(effectiveCdnList)
        } else effectiveCdnList
    }

    // 通道 2：KMR 网关接口 /openapi/kmr/v2/rank/audio (传入解析到的今日最新 rank_cid)
    val gatewayList = suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/openapi/kmr/v2/rank/audio",
            method = "POST",
            session = session,
            body = json(
                "show_portrait_mv" to 1,
                "show_type_total" to 1,
                "filter_original_remarks" to 1,
                "area_code" to 1,
                "pagesize" to pageSize,
                "rank_cid" to latestVolId,
                "type" to 1,
                "page" to page,
                "rank_id" to rankId
            ),
            headers = mapOf(
                "x-router" to "openapi.kugou.com",
                "kg-tid" to "369"
            ),
            sign = true,
            includeDefaultParams = true,
            idempotent = true
        ).requireSuccess()
        val parsed = parseSongs(response.data)
        if (parsed.isNotEmpty()) parsed else parseSongs(response.body)
    }.getOrNull()

    if (!gatewayList.isNullOrEmpty()) {
        return if (enrichPrivilege) {
            suspendRunCatching { enrichSongsPrivilegeLite(gatewayList) }.getOrDefault(gatewayList)
        } else gatewayList
    }

    // 通道 3：M 站实时榜单接口
    val mList = suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/rank/info/",
            host = "https://m.kugou.com",
            query = mapOf(
                "rankid" to rankId.toString(),
                "page" to page.toString(),
                "json" to "true",
                "_t" to minuteStamp
            ),
            sign = false,
            includeDefaultParams = false
        ).requireSuccess()
        val songsObj = response.data.obj("songs") ?: response.data
        parseSongs(songsObj)
    }.getOrDefault(emptyList())

    return if (enrichPrivilege && mList.isNotEmpty()) {
        suspendRunCatching { enrichSongsPrivilegeLite(mList) }.getOrDefault(mList)
    } else mList
}

/**
 * 排行榜全量曲目多页聚合拉取（支持每页到达后增量回调 onProgress，以实现首屏瞬时渲染 + 后台静默补齐 500 首）
 */

internal suspend fun MusicApiRepository.rankSongsAllImpl(
    rankId: Int,
    maxSongs: Int = 500,
    pageSize: Int = 100,
    onProgress: ((List<Song>) -> Unit)? = null
): List<Song> {
    val maxPages = ((maxSongs + pageSize - 1) / pageSize).coerceIn(1, 8)
    val allSongs = mutableListOf<Song>()
    val seenKeys = HashSet<String>()
    for (page in 1..maxPages) {
        currentCoroutineContext().ensureActive()
        val batch = suspendRunCatching { rankSongs(rankId, page = page, pageSize = pageSize) }.getOrDefault(emptyList())
        if (batch.isEmpty()) break
        var added = 0
        for (song in batch) {
            val key = song.hash.ifBlank { song.id }.lowercase()
            if (seenKeys.add(key)) {
                allSongs.add(song)
                added++
            }
        }
        if (added > 0) {
            onProgress?.invoke(allSongs.take(maxSongs))
        }
        if (allSongs.size >= maxSongs || added == 0 || batch.size < 20) break
    }
    return allSongs.take(maxSongs)
}

// =========================================================================
// 新歌速递 (New Song Express) —— 严格审核近一周（当天往前推6天，共7天）内发行的新歌：
// 1. 数据源：对接 MakcRe/KuGouMusicApi module/top_song.js (/musicadservice/container/v1/newsong_publish)
//    结合 /kmr/v2/albums (module/album.js) 批量补全每首歌的精确发行日期 publish_date (yyyy-MM-dd)
// 2. 严格时间审核：仅保留 publishDate 处于 [today.minusDays(6), today] 近7天窗口内的歌曲
// 3. 动态数量：不设固定上限或补齐数量，每天随实际近7日发歌量自然变化
// 4. 严格排序：按发行时间降序排列（最新日期在前）；同一发行日期的歌曲按歌名首字母升序排列 (A -> Z)
// =========================================================================

internal suspend fun MusicApiRepository.enrichSongsPublishDateByAlbums(songs: List<Song>): List<Song> {
    val missingAlbumIds = songs
        .filter { it.publishDate.isBlank() && it.albumId.isNotBlank() && it.albumId != "0" }
        .map { it.albumId.trim() }
        .distinct()
        .filterNot { albumPublishDateCache.containsKey(it) }

    if (missingAlbumIds.isNotEmpty()) {
        val session = accounts.context()?.session
        coroutineScope {
            missingAlbumIds.chunked(45).map { chunk ->
                async {
                    suspendRunCatching {
                        val itemArr = JsonArray().apply {
                            chunk.forEach { aid ->
                                add(JsonObject().apply {
                                    val numId = aid.toLongOrNull()
                                    if (numId != null) addProperty("album_id", numId)
                                    else addProperty("album_id", aid)
                                })
                            }
                        }
                        val body = JsonObject().apply {
                            add("data", itemArr)
                            addProperty("is_buy", 0)
                            addProperty("fields", "album_id,album_name,publish_date,sizable_cover,author_name,language")
                        }
                        val resp = transport.callAdvanced(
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
                        )
                        val arr = resp.data.arr("data") ?: resp.body.arr("data")
                        arr?.filter { it.isJsonObject }?.map { it.asJsonObject }?.forEach { obj ->
                            val aid = (obj.text("album_id") ?: obj.text("albumid") ?: "").trim()
                            val pub = normalizePublishDate(
                                obj.text("publish_date") ?: obj.text("publishtime") ?: obj.text("publish_time")
                            )
                            val lang = (obj.text("language") ?: "").trim()
                            if (aid.isNotBlank() && pub.isNotBlank()) {
                                albumPublishDateCache[aid] = pub
                            }
                            if (aid.isNotBlank() && lang.isNotBlank()) {
                                albumLanguageCache[aid] = lang
                            }
                        }
                    }
                }
            }.forEach { it.await() }
        }
    }

    val afterAlbumEnrich = songs.map { s ->
        if (s.publishDate.isNotBlank()) s
        else {
            val cachedPub = albumPublishDateCache[s.albumId.trim()].orEmpty()
            if (cachedPub.isNotBlank()) s.copy(publishDate = cachedPub) else s
        }
    }

    // 二级兜底：对仍缺少 publishDate 但有 albumAudioId 的单曲，通过 /kmr/v2/audio 批量查询 base,album_info 的 publish_date
    val stillMissingAudioIds = afterAlbumEnrich
        .filter { it.publishDate.isBlank() && it.albumAudioId > 0L }
        .map { it.albumAudioId }
        .distinct()
        .filterNot { albumPublishDateCache.containsKey("aaid_$it") }

    if (stillMissingAudioIds.isNotEmpty()) {
        val session = accounts.context()?.session
        coroutineScope {
            stillMissingAudioIds.chunked(40).map { chunk ->
                async {
                    suspendRunCatching {
                        val dataArr = JsonArray().apply {
                            chunk.forEach { aaid ->
                                add(JsonObject().apply { addProperty("entity_id", aaid) })
                            }
                        }
                        val body = JsonObject().apply {
                            add("data", dataArr)
                            addProperty("fields", "base,album_info")
                        }
                        val resp = transport.callAdvanced(
                            path = "/kmr/v2/audio",
                            method = "POST",
                            session = session,
                            body = body,
                            headers = mapOf(
                                "x-router" to "openapi.kugou.com",
                                "kg-tid" to "36"
                            ),
                            sign = true,
                            includeDefaultParams = true,
                            idempotent = true
                        )
                        val arr = resp.data.arr("data") ?: resp.body.arr("data")
                        arr?.filter { it.isJsonObject }?.map { it.asJsonObject }?.forEach { item ->
                            val baseObj = item.obj("base") ?: item
                            val albObj = item.obj("album_info")
                            val aaid = baseObj.longVal("album_audio_id")
                                ?: item.longVal("album_audio_id")
                                ?: item.longVal("entity_id")
                                ?: 0L
                            val pub = normalizePublishDate(
                                baseObj.text("publish_date") ?: baseObj.text("publish_time")
                                    ?: albObj?.text("publish_date") ?: item.text("publish_date")
                            )
                            val lang = (baseObj.text("language") ?: albObj?.text("language") ?: item.text("language") ?: "").trim()
                            if (aaid > 0L && pub.isNotBlank()) {
                                albumPublishDateCache["aaid_$aaid"] = pub
                            }
                            if (aaid > 0L && lang.isNotBlank()) {
                                albumLanguageCache["aaid_$aaid"] = lang
                            }
                        }
                    }
                }
            }.forEach { it.await() }
        }
    }

    return afterAlbumEnrich.map { s ->
        if (s.publishDate.isNotBlank()) s
        else {
            val cachedPub = albumPublishDateCache["aaid_${s.albumAudioId}"].orEmpty()
            if (cachedPub.isNotBlank()) s.copy(publishDate = cachedPub) else s
        }
    }
}

internal fun MusicApiRepository.containsJapaneseKana(text: String): Boolean {
    return text.any { ch ->
        ch.code in 0x3040..0x309F || ch.code in 0x30A0..0x30FF || ch.code in 0x31F0..0x31FF
    }
}

internal fun MusicApiRepository.containsKoreanHangul(text: String): Boolean {
    return text.any { ch ->
        ch.code in 0xAC00..0xD7AF || ch.code in 0x1100..0x11FF || ch.code in 0x3130..0x318F
    }
}

internal fun MusicApiRepository.containsCjkIdeograph(text: String): Boolean {
    return text.any { ch -> ch.code in 0x4E00..0x9FFF }
}

internal fun MusicApiRepository.isJapaneseSongCandidate(song: Song, explicitSourceRankId: Int = 0): Boolean {
    if (explicitSourceRankId == 31312 || explicitSourceRankId == 4673) return true
    val rawLang = (
        albumLanguageCache[song.albumId.trim()]
            ?: albumLanguageCache["aaid_${song.albumAudioId}"]
            ?: ""
        ).lowercase()
    if (rawLang.contains("日") || rawLang.contains("jp") || rawLang.contains("japan")) return true
    val combined = "${song.title} ${song.artist} ${song.album}"
    return containsJapaneseKana(combined)
}

internal fun MusicApiRepository.matchesNewSongTag(
    song: Song,
    normalizedTag: String,
    isFromPrimaryContainer: Boolean,
    sourceChartRankId: Int = 0
): Boolean {
    val rawLang = (
        albumLanguageCache[song.albumId.trim()]
            ?: albumLanguageCache["aaid_${song.albumAudioId}"]
            ?: ""
        ).trim().lowercase()
    val combinedText = "${song.title} ${song.artist} ${song.album}"
    val hasKana = containsJapaneseKana(combinedText)
    val hasHangul = containsKoreanHangul(combinedText)
    val hasHan = containsCjkIdeograph(combinedText)
    val hasLatin = combinedText.any { it in 'a'..'z' || it in 'A'..'Z' }

    return when (normalizedTag) {
        "CHINESE" -> {
            if (hasKana || hasHangul) return false
            if (rawLang.isNotBlank()) {
                if (rawLang.contains("日") || rawLang.contains("韩") || rawLang.contains("英") ||
                    rawLang.contains("法") || rawLang.contains("德") || rawLang.contains("西") ||
                    rawLang.contains("俄") || rawLang.contains("泰")
                ) return false
                if (rawLang.contains("国") || rawLang.contains("华") || rawLang.contains("中") || rawLang.contains("普")) {
                    return true
                }
            }
            if (isFromPrimaryContainer) true else hasHan
        }
        "WESTERN" -> {
            if (hasKana || hasHangul) return false
            if (rawLang.isNotBlank()) {
                if (rawLang.contains("国") || rawLang.contains("华") || rawLang.contains("粤") ||
                    rawLang.contains("日") || rawLang.contains("韩") || rawLang.contains("中") ||
                    rawLang.contains("闽")
                ) return false
                if (rawLang.contains("英") || rawLang.contains("欧") || rawLang.contains("美") ||
                    rawLang.contains("法") || rawLang.contains("西") || rawLang.contains("德") ||
                    rawLang.contains("意") || rawLang.contains("拉丁")
                ) return true
            }
            if (isFromPrimaryContainer) {
                !(hasHan && !song.artist.any { it in 'a'..'z' || it in 'A'..'Z' })
            } else {
                hasLatin && !containsCjkIdeograph(song.artist)
            }
        }
        "JPKR" -> {
            if (rawLang.isNotBlank()) {
                if (rawLang.contains("日") || rawLang.contains("韩")) return true
                if (rawLang.contains("国") || rawLang.contains("华") || rawLang.contains("粤") ||
                    rawLang.contains("中") || rawLang.contains("闽")
                ) return false
            }
            if (hasKana || hasHangul) return true
            if (sourceChartRankId in listOf(31312, 4673, 31311, 38623) || isFromPrimaryContainer) {
                !rawLang.contains("国") && !rawLang.contains("华") && !rawLang.contains("粤")
            } else {
                false
            }
        }
        "CANTON" -> {
            if (hasKana || hasHangul) return false
            if (rawLang.isNotBlank()) {
                if (rawLang.contains("粤")) return true
                if (rawLang.contains("日") || rawLang.contains("韩") || rawLang.contains("英") ||
                    rawLang.contains("国") || rawLang.contains("普")
                ) return false
            }
            if (isFromPrimaryContainer || sourceChartRankId == 31313) true else hasHan
        }
        else -> true
    }
}

internal suspend fun MusicApiRepository.newSongExpressImpl(
    periodKey: String = "CHINESE",
    size: Int = 200,
    page: Int = 1,
    referenceDate: java.time.LocalDate = java.time.LocalDate.now(CHINA_ZONE)
): List<Song> = coroutineScope {
    val session = accounts.context()?.session
    val uidNum = session?.userId?.toLongOrNull() ?: 0L
    val windowStartDate = referenceDate.minusDays(6) // 当天往前推 6 天，共 7 天窗口
    val normalizedTag = when (periodKey.uppercase()) {
        "WESTERN", "21609" -> "WESTERN"
        "JPKR", "21610" -> "JPKR"
        "CANTON", "21611" -> "CANTON"
        else -> "CHINESE"
    }

    suspend fun fetchOfficialTopSongPublish(rankId: Int, targetPage: Int, pageSize: Int = 40): List<Song> {
        return suspendRunCatching {
            val body = JsonObject().apply {
                addProperty("rank_id", rankId)
                addProperty("userid", uidNum)
                addProperty("page", targetPage)
                addProperty("pagesize", pageSize)
                add("tags", JsonArray())
            }
            val response = transport.callAdvanced(
                path = "/musicadservice/container/v1/newsong_publish",
                method = "POST",
                session = session,
                body = body,
                sign = true,
                includeDefaultParams = true,
                idempotent = true
            ).requireSuccess()
            val parsed = parseSongs(response.data)
            if (parsed.isNotEmpty()) parsed else parseSongs(response.body)
        }.getOrDefault(emptyList())
    }

    data class TaggedCandidate(
        val song: Song,
        val fromPrimaryContainer: Boolean,
        val sourceChartRankId: Int = 0
    )

    fun interleaveCandidateLists(lists: List<List<TaggedCandidate>>): List<TaggedCandidate> {
        val maxLen = lists.maxOfOrNull { it.size } ?: 0
        val out = ArrayList<TaggedCandidate>(lists.sumOf { it.size })
        for (i in 0 until maxLen) {
            for (l in lists) {
                if (i < l.size) out.add(l[i])
            }
        }
        return out
    }

    val taggedCandidates: List<TaggedCandidate> = when (normalizedTag) {
        "CHINESE" -> {
            val pubDefs = (1..3).map { p -> async { fetchOfficialTopSongPublish(21608, targetPage = p, pageSize = 40) } }
            val chartDef = async {
                suspendRunCatching { rankSongs(31308, page = 1, pageSize = 80, enrichPrivilege = false) }.getOrDefault(emptyList())
            }
            val primary = pubDefs.flatMap { it.await() }.map { TaggedCandidate(it, fromPrimaryContainer = true, sourceChartRankId = 21608) }
            val chart = chartDef.await().map { TaggedCandidate(it, fromPrimaryContainer = false, sourceChartRankId = 31308) }
            primary + chart
        }
        "WESTERN" -> {
            val pubDefs = (1..3).map { p -> async { fetchOfficialTopSongPublish(21609, targetPage = p, pageSize = 40) } }
            val chartDef = async {
                suspendRunCatching { rankSongs(31310, page = 1, pageSize = 80, enrichPrivilege = false) }.getOrDefault(emptyList())
            }
            val billboardDef = async {
                suspendRunCatching { rankSongs(4681, page = 1, pageSize = 40, enrichPrivilege = false) }.getOrDefault(emptyList())
            }
            val primary = pubDefs.flatMap { it.await() }.map { TaggedCandidate(it, fromPrimaryContainer = true, sourceChartRankId = 21609) }
            val chart = chartDef.await().map { TaggedCandidate(it, fromPrimaryContainer = false, sourceChartRankId = 31310) }
            val bb = billboardDef.await().map { TaggedCandidate(it, fromPrimaryContainer = false, sourceChartRankId = 4681) }
            primary + chart + bb
        }
        "JPKR" -> {
            // 同时拉取官方日韩新歌速递(21610)、日本新歌榜(31312)、韩国新歌榜(31311)、日本公信榜(4673)、韩国Melon榜(38623)，
            // 并将日语新歌与韩语新歌交错编排，彻底解决「日韩分类下没有日语歌」的问题
            val pubDefs = (1..2).map { p -> async { fetchOfficialTopSongPublish(21610, targetPage = p, pageSize = 40) } }
            val jpNewChartDef = async {
                suspendRunCatching { rankSongs(31312, page = 1, pageSize = 80, enrichPrivilege = false) }.getOrDefault(emptyList())
            }
            val krNewChartDef = async {
                suspendRunCatching { rankSongs(31311, page = 1, pageSize = 80, enrichPrivilege = false) }.getOrDefault(emptyList())
            }
            val jpOriconDef = async {
                suspendRunCatching { rankSongs(4673, page = 1, pageSize = 50, enrichPrivilege = false) }.getOrDefault(emptyList())
            }
            val krMelonDef = async {
                suspendRunCatching { rankSongs(38623, page = 1, pageSize = 40, enrichPrivilege = false) }.getOrDefault(emptyList())
            }
            val primary = pubDefs.flatMap { it.await() }.map { TaggedCandidate(it, fromPrimaryContainer = true, sourceChartRankId = 21610) }
            val jpNew = jpNewChartDef.await().map { TaggedCandidate(it, fromPrimaryContainer = false, sourceChartRankId = 31312) }
            val krNew = krNewChartDef.await().map { TaggedCandidate(it, fromPrimaryContainer = false, sourceChartRankId = 31311) }
            val jpOricon = jpOriconDef.await().map { TaggedCandidate(it, fromPrimaryContainer = false, sourceChartRankId = 4673) }
            val krMelon = krMelonDef.await().map { TaggedCandidate(it, fromPrimaryContainer = false, sourceChartRankId = 38623) }
            interleaveCandidateLists(listOf(primary, jpNew, krNew, jpOricon, krMelon))
        }
        else -> {
            // CANTON (粤语)
            val pubDefs = (1..3).map { p -> async { fetchOfficialTopSongPublish(21611, targetPage = p, pageSize = 40) } }
            val chartDef = async {
                suspendRunCatching { rankSongs(31313, page = 1, pageSize = 80, enrichPrivilege = false) }.getOrDefault(emptyList())
            }
            val primary = pubDefs.flatMap { it.await() }.map { TaggedCandidate(it, fromPrimaryContainer = true, sourceChartRankId = 21611) }
            val chart = chartDef.await().map { TaggedCandidate(it, fromPrimaryContainer = false, sourceChartRankId = 31313) }
            primary + chart
        }
    }

    val originMap = HashMap<String, TaggedCandidate>()
    val deduped = ArrayList<Song>(taggedCandidates.size)
    for (tc in taggedCandidates) {
        val s = tc.song
        val key = s.hash.ifBlank { s.id }.lowercase()
        if (key.isNotBlank() && !originMap.containsKey(key)) {
            originMap[key] = tc
            deduped.add(s)
        }
    }

    // 先通过 privilege/lite 与 /kmr/v2/albums 批量补全每首歌的真实发行时间 publishDate、语种 language 与音质标签
    val privEnriched = suspendRunCatching { enrichSongsPrivilegeLite(deduped) }.getOrDefault(deduped)
    val dateEnriched = suspendRunCatching { enrichSongsPublishDateByAlbums(privEnriched) }.getOrDefault(privEnriched)

    fun isWithinSevenDays(pubDateStr: String): Boolean {
        if (pubDateStr.isBlank()) return false
        val pubLocal = runCatching { java.time.LocalDate.parse(pubDateStr) }.getOrNull() ?: return false
        return !pubLocal.isBefore(windowStartDate) && !pubLocal.isAfter(referenceDate)
    }

    // 严格审核发行日期与语种 Tag：仅保留发行日期处于 [referenceDate.minusDays(6), referenceDate] 共 7 天内且符合当前 Tag 的新歌
    val auditedSevenDaySongs = dateEnriched.filter { song ->
        if (!isWithinSevenDays(song.publishDate)) return@filter false
        val key = song.hash.ifBlank { song.id }.lowercase()
        val origin = originMap[key]
        matchesNewSongTag(
            song = song,
            normalizedTag = normalizedTag,
            isFromPrimaryContainer = origin?.fromPrimaryContainer ?: true,
            sourceChartRankId = origin?.sourceChartRankId ?: 0
        )
    }.toMutableList()

    // 针对「日韩 (JPKR)」分类：若首轮 7 日严审后日语新歌数量不足（如部分日语新歌仅在最新日语专辑中发布），
    // 专项检索近 7 日最新发行的日语专辑与日语新歌并做严格 7 日 + 日语核验，确保日韩分类稳定包含最新日语歌曲
    if (normalizedTag == "JPKR") {
        val currentJpCount = auditedSevenDaySongs.count { s ->
            val origin = originMap[s.hash.ifBlank { s.id }.lowercase()]
            isJapaneseSongCandidate(s, origin?.sourceChartRankId ?: 0)
        }
        if (currentJpCount < 5) {
            val yearStr = referenceDate.year.toString()
            val jpExtraCandidates = coroutineScope {
                val jpAlbumsDef = async {
                    val albums = suspendRunCatching { searchAlbums("$yearStr 日语", page = 1, pageSize = 25) }.getOrDefault(emptyList())
                        .filter { isWithinSevenDays(normalizePublishDate(it.publishDate)) }
                    albums.take(6).map { alb ->
                        async {
                            val normDate = normalizePublishDate(alb.publishDate)
                            suspendRunCatching { albumSongs(alb.id) }.getOrDefault(emptyList()).map { s ->
                                if (alb.id.isNotBlank()) albumLanguageCache[alb.id] = "日语"
                                s.copy(
                                    publishDate = s.publishDate.ifBlank { normDate },
                                    coverUrl = s.coverUrl.ifBlank { alb.coverUrl }
                                )
                            }
                        }
                    }.flatMap { it.await() }
                }
                val jpSearchDef = async {
                    suspendRunCatching { searchSongs("日语 $yearStr", page = 1, pageSize = 35).songs }.getOrDefault(emptyList())
                }
                jpAlbumsDef.await() + jpSearchDef.await()
            }
            if (jpExtraCandidates.isNotEmpty()) {
                val jpPriv = suspendRunCatching { enrichSongsPrivilegeLite(jpExtraCandidates) }.getOrDefault(jpExtraCandidates)
                val jpDated = suspendRunCatching { enrichSongsPublishDateByAlbums(jpPriv) }.getOrDefault(jpPriv)
                val validJpSongs = jpDated.filter { s ->
                    isWithinSevenDays(s.publishDate) && isJapaneseSongCandidate(s, 31312)
                }
                auditedSevenDaySongs.addAll(validJpSongs)
            }
        }
    }

    // 若特定分类在离线或网关未返回 publish_date 时为空，按对应语种检索近 7 日新发行专辑曲目
    val finalVerifiedSongs = if (auditedSevenDaySongs.isNotEmpty()) {
        auditedSevenDaySongs
    } else {
        val yearStr = referenceDate.year.toString()
        val tagAlbumQuery = when (normalizedTag) {
            "WESTERN" -> "$yearStr 欧美"
            "JPKR" -> "$yearStr 日语 韩语"
            "CANTON" -> "$yearStr 粤语"
            else -> "$yearStr 华语"
        }
        val recentAlbums = suspendRunCatching { searchAlbums(tagAlbumQuery, page = 1, pageSize = 30) }.getOrDefault(emptyList())
            .filter { alb -> isWithinSevenDays(normalizePublishDate(alb.publishDate)) }
        val fromRecentAlbums = coroutineScope {
            recentAlbums.take(8).map { alb ->
                async {
                    val normDate = normalizePublishDate(alb.publishDate)
                    suspendRunCatching { albumSongs(alb.id) }.getOrDefault(emptyList()).map { s ->
                        s.copy(
                            publishDate = s.publishDate.ifBlank { normDate },
                            coverUrl = s.coverUrl.ifBlank { alb.coverUrl }
                        )
                    }
                }
            }.flatMap { it.await() }
        }
        fromRecentAlbums.filter { s ->
            isWithinSevenDays(s.publishDate) &&
                matchesNewSongTag(s, normalizedTag, isFromPrimaryContainer = false, sourceChartRankId = 0)
        }
    }

    // 严格排序：1. 发行时间降序（最新日期在前） 2. 相同发行时间按歌名首字母升序 (A -> Z)
    val sorted = finalVerifiedSongs
        .distinctBy { it.hash.ifBlank { it.id }.lowercase() }
        .sortedWith(newSongExpressComparator)
    val pageOffset = ((page - 1).coerceAtLeast(0) * 10).takeIf { it < sorted.size } ?: 0
    sorted.drop(pageOffset).take(size.coerceAtLeast(1))
}

// =========================================================================
// 私人随心听 FM（定位「猜你喜欢」：严格对接 MakcRe/KuGouMusicApi 5 大个性化推荐引擎 + 用户真实听歌口味锚点）
// 1. module/ai_recommend.js (/recommend, x-router: songlistairec.kugou.com, 传入用户真实红心/历史曲目 album_audio_id)
// 2. module/ai_recommend_song.js (/concepts/v1/ai/recommend_song, 概念版原生 AI 个性化推荐歌曲)
// 3. module/top_card.js (/singlecardrec.service/v1/single_card_recommend, card_id=1/2/3 猜你喜欢单卡推荐)
// 4. module/personal_fm.js (/v2/personal_recommend, x-router: persnfm.service.kugou.com, platform=ios 私人FM推荐流)
// 5. module/everyday_style_recommend.js (/everydayrec.service/everyday_style_recommend, 个人风格推荐)
// =========================================================================

internal fun MusicApiRepository.defaultRanks(): List<RankItem> = listOf(
    RankItem(6666, "酷狗飙升榜", "https://imge.kugou.com/commendpic/20210729/20210729175317789524.jpg", "每天更新", listOf("1. 瞬 - 告五人", "2. 奢香夫人 - 凤凰传奇", "3. 离别开出花 - 就是南方凯"), 1, "官方热榜", 100),
    RankItem(8888, "酷狗TOP500", "https://imge.kugou.com/commendpic/20210729/20210729175249561655.jpg", "每天更新", listOf("1. 晴天 - 周杰伦", "2. 爱在西元前 - 周杰伦", "3. 篇章 - 张韶涵"), 1, "官方热榜", 500),
    RankItem(23784, "网络红歌榜", "https://imge.kugou.com/commendpic/20210729/20210729175344315250.jpg", "每天更新", listOf("1. 悬溺 - 葛东琪", "2. 若把你 - Kirsty刘瑾睿", "3. 晚风告白 - 星野"), 1, "官方热榜", 100),
    RankItem(31308, "华语新歌榜", "https://imge.kugou.com/commendpic/20210729/20210729175317789524.jpg", "每天更新", listOf("1. 向云端 - 小霞", "2. 笼 - 张碧晨", "3. 想见你想见你想见你 - 八三夭"), 1, "官方热榜", 100),
    RankItem(24971, "粤语金曲榜", "https://imge.kugou.com/commendpic/20210729/20210729175409477029.jpg", "每周更新", listOf("1. 富士山下 - 陈奕迅", "2. 月半小夜曲 - 李克勤", "3. 海阔天空 - Beyond"), 2, "特色曲风", 100),
    RankItem(33162, "欧美金曲榜", "https://imge.kugou.com/commendpic/20210729/20210729175249561655.jpg", "每周更新", listOf("1. Cruel Summer - Taylor Swift", "2. Counting Stars - OneRepublic", "3. Flowers - Miley Cyrus"), 2, "特色曲风", 100),
    RankItem(4681, "美国BillBoard榜", "https://imge.kugou.com/commendpic/20210729/20210729175344315250.jpg", "每周更新", listOf("1. Die With A Smile - Lady Gaga", "2. Birds of a Feather - Billie Eilish", "3. Espresso - Sabrina Carpenter"), 4, "全球权威", 100),
    RankItem(4673, "日本公信榜", "https://imge.kugou.com/commendpic/20210729/20210729175409477029.jpg", "每周更新", listOf("1. Idol - YOASOBI", "2. Lemon - 米津玄师", "3. 怪兽的花呗 - Vaundy"), 4, "全球权威", 100)
)
