package com.concept.music.data.kugou

import com.concept.music.data.model.AlbumItem
import com.concept.music.data.model.ArtistItem
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.ComplexSearchResult
import com.concept.music.data.model.FmChannel
import com.concept.music.data.model.FollowedArtist
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.PlaylistItem
import com.concept.music.data.model.PurchasedAlbumItem
import com.concept.music.data.model.PurchasedSongItem
import com.concept.music.data.model.RankItem
import com.concept.music.data.model.SearchIntent
import com.concept.music.data.model.SearchResult
import com.concept.music.data.model.Song
import com.concept.music.data.model.stripKnownAudioFileExtension
import com.concept.music.data.model.KugouCommentEmojiParser
import com.concept.music.data.model.SongComment
import com.concept.music.data.model.SongDetailInfo
import com.concept.music.data.model.UserGradeInfo
import com.concept.music.data.model.NewSongPeriodGroup
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext

internal suspend fun MusicApiRepository.collectUserTasteSeeds(): List<Song> = coroutineScope {
    // 严格界定刷新边界：若已有口味种子缓存，直接复用，绝不在刷新随心听时重拉每日推荐或用户歌单列表
    if (userTasteSeedsCache.isNotEmpty()) {
        return@coroutineScope userTasteSeedsCache.toList()
    }
    val session = accounts.context()?.session
    val recent = if (session != null) {
        runCatching { latestListenSongs(pageSize = 30) }.getOrDefault(emptyList())
    } else emptyList()
    val combined = recent
        .filter { it.hash.isNotBlank() && it.title != "未知歌曲" }
        .distinctBy { it.hash.ifBlank { it.id }.lowercase() }
    recordUserTasteSeeds(combined)
    userTasteSeedsCache.toList()
}

internal suspend fun MusicApiRepository.recallPersonalFmStreamImpl(
    mode: com.concept.music.data.recommendation.RecommendationMode,
    anchorSong: Song?,
    batchIdx: Int,
    subIdx: Int
): List<Song> {
    val session = accounts.context()?.session
    val d = device()
    val clientTime = System.currentTimeMillis() / 1000
    val uidNum = session?.userId?.toLongOrNull() ?: 0L
    val effectiveApiMode = if (mode == com.concept.music.data.recommendation.RecommendationMode.DISCOVERY) "small" else "normal"
    val reqPoolId = when (mode) {
        com.concept.music.data.recommendation.RecommendationMode.FAMILIAR -> 1
        com.concept.music.data.recommendation.RecommendationMode.DISCOVERY -> 2
        com.concept.music.data.recommendation.RecommendationMode.BALANCED -> (batchIdx + subIdx) % 2
    }
    val body = JsonObject().apply {
        addProperty("appid", KugouSigner.APP_ID)
        addProperty("clienttime", clientTime)
        addProperty("mid", d.mid)
        addProperty("action", "play")
        addProperty("recommend_source_locked", if (mode != com.concept.music.data.recommendation.RecommendationMode.BALANCED) 1 else 0)
        addProperty("song_pool_id", reqPoolId)
        addProperty("callerid", 0)
        addProperty("m_type", 1)
        addProperty("platform", "ios")
        addProperty("area_code", 1)
        addProperty("remain_songcnt", 0)
        addProperty("clientver", KugouSigner.CLIENT_VERSION)
        addProperty("is_overplay", 0)
        addProperty("mode", effectiveApiMode)
        addProperty("fakem", "ca981cfc583a4c37f28d2d49000013c16a0a")
        addProperty("key", KugouSigner.paramsKey(clientTime))
        if (anchorSong != null && !LocalBlacklistFilter.isBlocked(anchorSong)) {
            if (anchorSong.hash.isNotBlank()) addProperty("hash", anchorSong.hash.lowercase())
            val sid = anchorSong.audioId.takeIf { it > 0L } ?: anchorSong.albumAudioId
            if (sid > 0L) addProperty("songid", sid)
        }
        if (session != null) {
            addProperty("userid", uidNum)
            addProperty("kguid", uidNum)
            addProperty("token", session.token)
            addProperty("vip_type", 6)
        }
    }
    val response = transport.callAdvanced(
        path = "/v2/personal_recommend",
        session = session,
        body = body,
        method = "POST",
        headers = mapOf("x-router" to "persnfm.service.kugou.com"),
        sign = true,
        includeDefaultParams = true
    ).requireSuccess()
    val parsed = parseSongs(response.data)
    return if (parsed.isNotEmpty()) parsed else parseSongs(response.body)
}

/**
 * 引擎二召回：协同过滤相似曲风召回（/recommend, songlistairec.kugou.com）
 */

internal suspend fun MusicApiRepository.recallAiSeedRecommendImpl(seedSongs: List<Song>): List<Song> {
    val session = accounts.context()?.session
    val d = device()
    val clientTime = System.currentTimeMillis() / 1000
    val uidNum = session?.userId?.toLongOrNull() ?: 0L
    val seedIds = seedSongs.mapNotNull { s ->
        s.albumAudioId.takeIf { it > 0L } ?: s.audioId.takeIf { it > 0L }
    }.distinct().take(10)
    if (seedIds.isEmpty()) return emptyList()
    val recSourceArr = JsonArray().apply {
        seedIds.forEach { idNum -> add(JsonObject().apply { addProperty("ID", idNum) }) }
    }
    val body = JsonObject().apply {
        addProperty("platform", "ios")
        addProperty("clientver", KugouSigner.CLIENT_VERSION)
        addProperty("clienttime", clientTime)
        addProperty("userid", uidNum)
        add("client_playlist", JsonArray())
        addProperty("source_type", 2)
        addProperty("playlist_ver", 2)
        addProperty("area_code", 1)
        addProperty("appid", KugouSigner.APP_ID)
        addProperty("key", KugouSigner.paramsKey(clientTime))
        addProperty("mid", d.mid)
        add("recommend_source", recSourceArr)
    }
    val response = transport.callAdvanced(
        path = "/recommend",
        method = "POST",
        session = session,
        body = body,
        headers = mapOf("x-router" to "songlistairec.kugou.com"),
        sign = true,
        includeDefaultParams = true
    ).requireSuccess()
    val parsed = parseSongs(response.data)
    return if (parsed.isNotEmpty()) parsed else parseSongs(response.body)
}

/**
 * 引擎三召回：概念版原生 AI 个性化推荐（/concepts/v1/ai/recommend_song）
 */

internal suspend fun MusicApiRepository.recallConceptAiSongsImpl(page: Int): List<Song> {
    val session = accounts.context()?.session
    val body = json(
        "apiver" to 2,
        "source" to 2,
        "pagesize" to 30,
        "page" to page.coerceAtLeast(1)
    )
    val response = transport.callAdvanced(
        path = "/concepts/v1/ai/recommend_song",
        method = "POST",
        session = session,
        body = body,
        sign = true,
        includeDefaultParams = true
    ).requireSuccess()
    val parsed = parseSongs(response.data)
    return if (parsed.isNotEmpty()) parsed else parseSongs(response.body)
}

/**
 * 引擎四召回：传统单卡推荐（/singlecardrec.service/v1/single_card_recommend）
 */

internal suspend fun MusicApiRepository.recallLegacySingleCardImpl(cardId: String, seedSongs: List<Song>): List<Song> {
    val session = accounts.context()?.session
    val d = device()
    val clientTime = System.currentTimeMillis() / 1000
    val uidNum = session?.userId?.toLongOrNull() ?: 0L
    val clientPlaylistArr = JsonArray().apply {
        seedSongs.take(6).forEach { s ->
            if (s.hash.isNotBlank()) {
                add(JsonObject().apply {
                    addProperty("hash", s.hash.lowercase())
                    val aid = s.albumAudioId.takeIf { it > 0L } ?: s.audioId
                    if (aid > 0L) addProperty("album_audio_id", aid)
                })
            }
        }
    }
    val body = JsonObject().apply {
        addProperty("appid", KugouSigner.APP_ID)
        addProperty("clientver", KugouSigner.CLIENT_VERSION)
        addProperty("platform", "android")
        addProperty("clienttime", clientTime)
        addProperty("userid", uidNum)
        addProperty("key", KugouSigner.paramsKey(clientTime))
        addProperty("fakem", "60f7ebf1f812edbac3c63a7310001701760f")
        addProperty("area_code", 1)
        addProperty("mid", d.mid)
        addProperty("uuid", "-")
        add("client_playlist", clientPlaylistArr)
        addProperty("u_info", "a0c35cd40af564444b5584c2754dedec")
    }
    val response = transport.callAdvanced(
        path = "/singlecardrec.service/v1/single_card_recommend",
        method = "POST",
        session = session,
        query = mapOf(
            "card_id" to cardId,
            "fakem" to "60f7ebf1f812edbac3c63a7310001701760f",
            "area_code" to "1",
            "platform" to "ios"
        ),
        body = body,
        sign = true,
        includeDefaultParams = true
    ).requireSuccess()
    val parsed = parseSongs(response.data)
    return if (parsed.isNotEmpty()) parsed else parseSongs(response.body)
}

/**
 * 引擎五召回：风格日推（/everydayrec.service/everyday_style_recommend）
 */

internal suspend fun MusicApiRepository.recallEverydayStyleSongsImpl(tagIds: String): List<Song> {
    val session = accounts.context()?.session
    val response = transport.callAdvanced(
        path = "/everydayrec.service/everyday_style_recommend",
        method = "POST",
        session = session,
        query = mapOf("tagids" to tagIds),
        body = JsonObject(),
        sign = true,
        includeDefaultParams = true
    ).requireSuccess()
    val parsed = parseSongs(response.data)
    return if (parsed.isNotEmpty()) parsed else parseSongs(response.body)
}

internal suspend fun MusicApiRepository.personalFmImpl(
    size: Int = 20,
    mode: String = "normal",
    poolId: Int = 0
): List<Song> = coroutineScope {
    val session = accounts.context()?.session
    val d = device()
    val clientTime = System.currentTimeMillis() / 1000
    val uidNum = session?.userId?.toLongOrNull() ?: 0L
    val batchIdx = personalFmPoolCursor.getAndIncrement()
    val coercedPool = poolId.coerceIn(0, 2)
    val effectiveApiMode = when {
        coercedPool == 2 -> "small"
        mode.isNotBlank() -> mode
        else -> "normal"
    }

    if (seenPersonalFmHashes.size > 600) {
        val keepRecent = seenPersonalFmHashes.toList().takeLast(240)
        seenPersonalFmHashes.clear()
        seenPersonalFmHashes.addAll(keepRecent)
    }

    // 获取用户真实的听歌口味种子（用于「熟悉」模式的相似风味锚定，以及「尝鲜」模式的常听歌手反向避让）
    val allUserSeeds = runCatching { collectUserTasteSeeds() }.getOrDefault(emptyList())
    val exactSeedHashes = allUserSeeds.flatMap { it.allLowercaseHashes() }.toHashSet()
    val habitualArtistsLower = allUserSeeds
        .flatMap { it.artist.split("、", "/", "&", ",") }
        .map { it.trim().lowercase() }
        .filter { it.isNotBlank() && it != "未知歌手" && it != "群星" }
        .groupingBy { it }
        .eachCount()
        .entries
        .sortedByDescending { it.value }
        .take(18)
        .map { it.key }
        .toHashSet()
    val blockedArtistsLower = LocalBlacklistFilter.blockedArtistNamesSnapshot()

    val rotatedSeeds = if (allUserSeeds.isNotEmpty()) {
        val filteredSeeds = allUserSeeds.filterNot { LocalBlacklistFilter.isBlocked(it) }
        val activeSeeds = filteredSeeds.ifEmpty { allUserSeeds }
        val offset = (batchIdx * 7) % activeSeeds.size
        (activeSeeds.drop(offset) + activeSeeds.take(offset)).take(12)
    } else emptyList()

    // 1. 引擎一：module/personal_fm.js (POST /v2/personal_recommend, x-router: persnfm.service.kugou.com)
    val pfmDeferreds = (0..1).map { subIdx ->
        async {
            runCatching {
                val anchorSong = if (coercedPool == 2) null else (rotatedSeeds.getOrNull(subIdx * 3) ?: lastPersonalFmSong)
                val reqPoolId = when (coercedPool) {
                    1 -> 1 // 严格锁定熟悉曲池
                    2 -> 2 // 严格锁定小众探索尝鲜曲池
                    else -> (batchIdx + subIdx) % 3
                }
                val body = JsonObject().apply {
                    addProperty("appid", KugouSigner.APP_ID)
                    addProperty("clienttime", clientTime)
                    addProperty("mid", d.mid)
                    addProperty("action", "play")
                    addProperty("recommend_source_locked", if (coercedPool in 1..2) 1 else 0)
                    addProperty("song_pool_id", reqPoolId)
                    addProperty("callerid", 0)
                    addProperty("m_type", 1)
                    addProperty("platform", "ios")
                    addProperty("area_code", 1)
                    addProperty("remain_songcnt", 0)
                    addProperty("clientver", KugouSigner.CLIENT_VERSION)
                    addProperty("is_overplay", 1)
                    addProperty("mode", effectiveApiMode)
                    addProperty("fakem", "ca981cfc583a4c37f28d2d49000013c16a0a")
                    addProperty("key", KugouSigner.paramsKey(clientTime))
                    if (anchorSong != null && !LocalBlacklistFilter.isBlocked(anchorSong)) {
                        if (anchorSong.hash.isNotBlank()) addProperty("hash", anchorSong.hash.lowercase())
                        val sid = anchorSong.audioId.takeIf { it > 0L } ?: anchorSong.albumAudioId
                        if (sid > 0L) addProperty("songid", sid)
                        addProperty("playtime", 180)
                    }
                    if (session != null) {
                        addProperty("userid", uidNum)
                        addProperty("kguid", uidNum)
                        addProperty("token", session.token)
                        addProperty("vip_type", 6)
                    }
                }
                val response = transport.callAdvanced(
                    path = "/v2/personal_recommend",
                    session = session,
                    body = body,
                    method = "POST",
                    headers = mapOf("x-router" to "persnfm.service.kugou.com"),
                    sign = true,
                    includeDefaultParams = true
                ).requireSuccess()
                val parsed = parseSongs(response.data)
                if (parsed.isNotEmpty()) parsed else parseSongs(response.body)
            }.getOrDefault(emptyList())
        }
    }

    // 2. 引擎二：module/ai_recommend.js (/recommend, songlistairec.kugou.com) — 熟悉/平衡模式核心协同过滤相似曲风召回
    val aiSeedRecDef = async {
        if (coercedPool == 2) return@async emptyList<Song>()
        runCatching {
            val seedIds = rotatedSeeds.mapNotNull { s ->
                s.albumAudioId.takeIf { it > 0L } ?: s.audioId.takeIf { it > 0L }
            }.distinct().take(10)
            if (seedIds.isEmpty()) return@runCatching emptyList<Song>()
            val recSourceArr = JsonArray().apply {
                seedIds.forEach { idNum ->
                    add(JsonObject().apply { addProperty("ID", idNum) })
                }
            }
            val body = JsonObject().apply {
                addProperty("platform", "ios")
                addProperty("clientver", KugouSigner.CLIENT_VERSION)
                addProperty("clienttime", clientTime)
                addProperty("userid", uidNum)
                add("client_playlist", JsonArray())
                addProperty("source_type", 2)
                addProperty("playlist_ver", 2)
                addProperty("area_code", 1)
                addProperty("appid", KugouSigner.APP_ID)
                addProperty("key", KugouSigner.paramsKey(clientTime))
                addProperty("mid", d.mid)
                add("recommend_source", recSourceArr)
            }
            val response = transport.callAdvanced(
                path = "/recommend",
                method = "POST",
                session = session,
                body = body,
                headers = mapOf("x-router" to "songlistairec.kugou.com"),
                sign = true,
                includeDefaultParams = true
            ).requireSuccess()
            val parsed = parseSongs(response.data)
            if (parsed.isNotEmpty()) parsed else parseSongs(response.body)
        }.getOrDefault(emptyList())
    }

    // 3. 引擎三：module/ai_recommend_song.js (/concepts/v1/ai/recommend_song) — 尝鲜模式下深入长尾探索页码
    val conceptAiSongDef = async {
        runCatching {
            val targetPage = if (coercedPool == 2) ((batchIdx % 6) + 3) else ((batchIdx % 5) + 1)
            val body = json(
                "apiver" to 2,
                "source" to 2,
                "pagesize" to 30,
                "page" to targetPage
            )
            val response = transport.callAdvanced(
                path = "/concepts/v1/ai/recommend_song",
                method = "POST",
                session = session,
                body = body,
                sign = true,
                includeDefaultParams = true
            ).requireSuccess()
            val parsed = parseSongs(response.data)
            if (parsed.isNotEmpty()) parsed else parseSongs(response.body)
        }.getOrDefault(emptyList())
    }

    // 4. 引擎四：module/top_card.js (/singlecardrec.service/v1/single_card_recommend)
    val singleCardDef = async {
        runCatching {
            val cardId = when (coercedPool) {
                1 -> "1" // 熟悉品味卡
                2 -> "3" // 新鲜探索卡
                else -> ((batchIdx % 3) + 1).toString()
            }
            val clientPlaylistArr = JsonArray().apply {
                if (coercedPool != 2) {
                    rotatedSeeds.take(6).forEach { s ->
                        if (s.hash.isNotBlank()) {
                            add(JsonObject().apply {
                                addProperty("hash", s.hash.lowercase())
                                val aid = s.albumAudioId.takeIf { it > 0L } ?: s.audioId
                                if (aid > 0L) addProperty("album_audio_id", aid)
                            })
                        }
                    }
                }
            }
            val body = JsonObject().apply {
                addProperty("appid", KugouSigner.APP_ID)
                addProperty("clientver", KugouSigner.CLIENT_VERSION)
                addProperty("platform", "android")
                addProperty("clienttime", clientTime)
                addProperty("userid", uidNum)
                addProperty("key", KugouSigner.paramsKey(clientTime))
                addProperty("fakem", "60f7ebf1f812edbac3c63a7310001701760f")
                addProperty("area_code", 1)
                addProperty("mid", d.mid)
                addProperty("uuid", "-")
                add("client_playlist", clientPlaylistArr)
                addProperty("u_info", "a0c35cd40af564444b5584c2754dedec")
            }
            val response = transport.callAdvanced(
                path = "/singlecardrec.service/v1/single_card_recommend",
                method = "POST",
                session = session,
                query = mapOf(
                    "card_id" to cardId,
                    "fakem" to "60f7ebf1f812edbac3c63a7310001701760f",
                    "area_code" to "1",
                    "platform" to "ios"
                ),
                body = body,
                sign = true,
                includeDefaultParams = true
            ).requireSuccess()
            val parsed = parseSongs(response.data)
            if (parsed.isNotEmpty()) parsed else parseSongs(response.body)
        }.getOrDefault(emptyList())
    }

    // 5. 引擎五：module/everyday_style_recommend.js — 尝鲜模式下主动注入跨流派异质风格标签
    val styleRecDef = async {
        runCatching {
            val tagArg = if (coercedPool == 2) {
                val g1 = discoveryStyleTagGroups[batchIdx % discoveryStyleTagGroups.size]
                val g2 = discoveryStyleTagGroups[(batchIdx + 3) % discoveryStyleTagGroups.size]
                "$g1,$g2"
            } else ""
            val response = transport.callAdvanced(
                path = "/everydayrec.service/everyday_style_recommend",
                method = "POST",
                session = session,
                query = mapOf("tagids" to tagArg),
                body = JsonObject(),
                sign = true,
                includeDefaultParams = true
            ).requireSuccess()
            val parsed = parseSongs(response.data)
            if (parsed.isNotEmpty()) parsed else parseSongs(response.body)
        }.getOrDefault(emptyList())
    }

    // 6. 尝鲜模式专属：跨电台新鲜流派抽样（爵士/独立/民谣/复古电子等非常规热歌池）
    val noveltyChannelDef = async {
        if (coercedPool != 2) return@async emptyList<Song>()
        val channels = listOf("jazz_lofi", "folk", "rnb", "rock", "indie")
        val ch = channels[batchIdx % channels.size]
        runCatching { fmSongs(ch, size = 16, forceNextBatch = true) }.getOrDefault(emptyList())
    }

    val collected = mutableListOf<Song>()
    val batchKeys = HashSet<String>()

    fun isHabitualArtist(song: Song): Boolean {
        if (habitualArtistsLower.isEmpty()) return false
        return song.artist.split("、", "/", "&", ",")
            .map { it.trim().lowercase() }
            .any { it in habitualArtistsLower }
    }

    fun tryCollect(
        candidates: List<Song>,
        rejectRecentSeeds: Boolean,
        rejectHabitualArtists: Boolean
    ) {
        for (s in candidates) {
            if (collected.size >= size) break
            val key = s.hash.ifBlank { s.id }.lowercase()
            if (key.isBlank() || s.title == "未知歌曲") continue
            if (LocalBlacklistFilter.isBlocked(s)) continue
            if (blockedArtistsLower.isNotEmpty() && s.artist.split("、", "/", "&", ",").any { it.trim().lowercase() in blockedArtistsLower }) continue
            if (seenPersonalFmHashes.contains(key)) continue
            if (rejectRecentSeeds && s.allLowercaseHashes().any { it in exactSeedHashes }) continue
            if (rejectHabitualArtists && isHabitualArtist(s)) continue
            if (batchKeys.add(key)) {
                collected.add(s)
            }
        }
    }

    val pfmResults = pfmDeferreds.flatMap { it.await() }
    val aiSeedResults = aiSeedRecDef.await()
    val conceptAiResults = conceptAiSongDef.await()
    val singleCardResults = singleCardDef.await()
    val styleResults = styleRecDef.await()
    val noveltyChannelResults = noveltyChannelDef.await()

    when (coercedPool) {
        1 -> {
            // 「偏好熟悉」：优先选取与用户口味高度相似（协同过滤相似曲 + 私人FM熟悉池），但严格剔除刚听过的原曲与已推过的曲目，杜绝老歌机械重推
            val orderedPools = listOf(aiSeedResults, pfmResults, singleCardResults, styleResults, conceptAiResults)
            val maxLen = orderedPools.maxOfOrNull { it.size } ?: 0
            val interleaved = buildList {
                for (i in 0 until maxLen) {
                    for (p in orderedPools) if (i < p.size) add(p[i])
                }
            }
            tryCollect(interleaved, rejectRecentSeeds = true, rejectHabitualArtists = false)
            if (collected.size < size) {
                val needed = size - collected.size
                val extraFamiliar = guessYouLike(
                    batchIndex = batchIdx,
                    minSize = needed + 10,
                    userSeeds = rotatedSeeds,
                    noveltyMode = false
                )
                tryCollect(extraFamiliar, rejectRecentSeeds = true, rejectHabitualArtists = false)
            }
            // 极端小样本账号保底
            if (collected.size < size) {
                tryCollect(interleaved, rejectRecentSeeds = false, rejectHabitualArtists = false)
            }
        }
        2 -> {
            // 「更多尝鲜」：优先跨流派风格曲池、小众电台与探索曲池，且主动避开用户日常高频常听歌手与熟歌
            val noveltyPools = listOf(pfmResults, styleResults, noveltyChannelResults, singleCardResults, conceptAiResults)
            val maxLen = noveltyPools.maxOfOrNull { it.size } ?: 0
            val interleaved = buildList {
                for (i in 0 until maxLen) {
                    for (p in noveltyPools) if (i < p.size) add(p[i])
                }
            }
            tryCollect(interleaved, rejectRecentSeeds = true, rejectHabitualArtists = true)
            if (collected.size < size) {
                val needed = size - collected.size
                val extraNovel = guessYouLike(
                    batchIndex = batchIdx,
                    minSize = needed + 10,
                    userSeeds = rotatedSeeds,
                    noveltyMode = true
                )
                tryCollect(extraNovel, rejectRecentSeeds = true, rejectHabitualArtists = true)
            }
            if (collected.size < size) {
                tryCollect(interleaved, rejectRecentSeeds = true, rejectHabitualArtists = false)
            }
        }
        else -> {
            // 「默认平衡」：均衡融合 5 大个性化引擎，剔除已推历史与刚播过的重复曲
            val balancedPools = listOf(pfmResults, aiSeedResults, conceptAiResults, singleCardResults, styleResults)
            val maxLen = balancedPools.maxOfOrNull { it.size } ?: 0
            val interleaved = buildList {
                for (i in 0 until maxLen) {
                    for (p in balancedPools) if (i < p.size) add(p[i])
                }
            }
            tryCollect(interleaved, rejectRecentSeeds = true, rejectHabitualArtists = false)
            if (collected.size < size) {
                val needed = size - collected.size
                val extra = guessYouLike(
                    batchIndex = batchIdx,
                    minSize = needed + 10,
                    userSeeds = rotatedSeeds,
                    noveltyMode = false
                )
                tryCollect(extra, rejectRecentSeeds = true, rejectHabitualArtists = false)
            }
            if (collected.size < size) {
                tryCollect(interleaved, rejectRecentSeeds = false, rejectHabitualArtists = false)
            }
        }
    }

    val diversified = diversifyArtistOrder(collected.take(size))
    val enriched = runCatching { enrichSongsPrivilegeLite(diversified) }.getOrDefault(diversified)
    val finalClean = LocalBlacklistFilter.filterSongs(enriched).ifEmpty { enriched }
    for (s in finalClean) {
        val key = s.hash.ifBlank { s.id }.lowercase()
        if (key.isNotBlank()) seenPersonalFmHashes.add(key)
    }
    if (finalClean.isNotEmpty()) {
        lastPersonalFmSong = finalClean.last()
    }
    finalClean
}

/**
 * 扩展「猜你喜欢」候选池：
 * - 熟悉/平衡模式（noveltyMode = false）：选取用户常听歌手深层曲目库（页码 2+ 的非烂熟遗珠或新发单曲），绝不直接塞回刚听过的原种子曲目；
 * - 尝鲜模式（noveltyMode = true）：拉取跨风格新歌速递与多元曲风电台佳作，主动避开常听歌手。
 */

internal suspend fun MusicApiRepository.guessYouLikeImpl(
    batchIndex: Int = personalFmPoolCursor.getAndIncrement(),
    minSize: Int = 20,
    userSeeds: List<Song> = emptyList(),
    noveltyMode: Boolean = false
): List<Song> = coroutineScope {
    val effectiveSeeds = userSeeds.ifEmpty { userTasteSeedsCache.toList() }
    val seedHashes = effectiveSeeds.flatMap { it.allLowercaseHashes() }.toHashSet()
    val results = mutableListOf<Song>()

    if (noveltyMode) {
        val tags = listOf("KOREA", "EUROPE_AMERICA", "JAPAN", "CANTONESE", "TODAY")
        val chosenTag = tags[batchIndex % tags.size]
        val freshExpressDef = async {
            runCatching {
                newSongExpress(chosenTag, size = minSize + 8, page = (batchIndex % 3) + 1)
            }.getOrDefault(emptyList())
        }
        val altFmDef = async {
            val altChannels = listOf("jazz_lofi", "folk", "rnb", "rock")
            runCatching {
                fmSongs(altChannels[(batchIndex + 1) % altChannels.size], size = minSize, forceNextBatch = true)
            }.getOrDefault(emptyList())
        }
        results.addAll(altFmDef.await())
        results.addAll(freshExpressDef.await())
    } else {
        val userArtists = effectiveSeeds
            .filterNot { LocalBlacklistFilter.isBlocked(it) }
            .flatMap { s ->
                s.artist.split("、", "/", "&", ",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() && it != "未知歌手" && it != "群星" }
                    .map { name -> name to s.artistId }
            }
            .distinctBy { it.first.lowercase() }

        if (userArtists.isNotEmpty()) {
            val chosenArtists = (0 until 3.coerceAtMost(userArtists.size)).map { idx ->
                userArtists[(batchIndex * 3 + idx) % userArtists.size]
            }
            // 选择第 2~4 页深层好歌或最新作品，避免只推最常听的 Top 3 老歌
            val deepPage = ((batchIndex % 3) + 2)
            val artistDefs = chosenArtists.map { (artistName, artistId) ->
                async {
                    val byId = if (artistId.isNotBlank() && artistId != "0") {
                        runCatching {
                            artistSongs(artistId, sort = if (batchIndex % 2 == 0) "new" else "hot", page = deepPage, pageSize = 15)
                        }.getOrDefault(emptyList()).ifEmpty {
                            runCatching { artistSongs(artistId, sort = "new", page = 1, pageSize = 15) }.getOrDefault(emptyList())
                        }
                    } else emptyList()
                    if (byId.isNotEmpty()) byId
                    else runCatching { searchSongs(artistName, page = deepPage, pageSize = 15).songs }.getOrDefault(emptyList())
                }
            }
            val lists = artistDefs.map { it.await() }
            val maxLen = lists.maxOfOrNull { it.size } ?: 0
            for (i in 0 until maxLen) {
                for (l in lists) {
                    if (i < l.size) results.add(l[i])
                }
            }
        }
    }

    val filtered = results.filter { s ->
        val k = s.hash.ifBlank { s.id }.lowercase()
        k.isNotBlank() &&
            !seenPersonalFmHashes.contains(k) &&
            !LocalBlacklistFilter.isBlocked(s) &&
            s.allLowercaseHashes().none { it in seedHashes }
    }.distinctBy { it.hash.ifBlank { it.id }.lowercase() }

    if (filtered.size >= minSize) return@coroutineScope filtered

    val fallbackNew = runCatching {
        newSongExpress("TODAY", size = minSize + 10, page = (batchIndex % 3) + 1)
    }.getOrDefault(emptyList()).filterNot { LocalBlacklistFilter.isBlocked(it) }
    (filtered + fallbackNew).distinctBy { it.hash.ifBlank { it.id }.lowercase() }
}

// 场景化音乐推荐歌曲（供心流番茄工作台等调用）

internal suspend fun MusicApiRepository.sceneRecommendSongsImpl(sceneId: String, size: Int = 20): List<Song> {
    return when (sceneId.uppercase()) {
        "STUDY", "沉浸学习", "101", "CH_STUDY" -> fmSongs("jazz_lofi", size = size, forceNextBatch = true)
        "SLEEP", "深夜助眠", "102", "CH_SLEEP" -> fmSongs("sleep", size = size, forceNextBatch = true)
        "WORKOUT", "燃动运动", "106", "CH_WORKOUT" -> fmSongs("rock", size = size, forceNextBatch = true)
        "DRIVE", "自驾旅行", "105", "CH_DRIVE" -> fmSongs("hot", size = size, forceNextBatch = true)
        "HEALING", "治愈微风", "103", "CH_HEALING" -> fmSongs("folk", size = size, forceNextBatch = true)
        "CAFE", "独立爵士", "CH_CAFE" -> fmSongs("rnb", size = size, forceNextBatch = true)
        else -> personalFm(size = size)
    }
}

// =========================================================================
// 电台 / FM 体系（对齐 MakcRe/KuGouMusicApi: fm_recommend, fm_class, fm_songs）
// =========================================================================

internal suspend fun MusicApiRepository.fmChannelsImpl(): List<FmChannel> = coroutineScope {
    defaultFmChannels().forEach { fmChannelMetaMap[it.id] = it }

    val session = accounts.context()?.session
    val d = device()
    val clientTime = System.currentTimeMillis() / 1000
    val uidNum = session?.userId?.toLongOrNull() ?: 0L

    val rcmdDef = async {
        runCatching {
            val response = transport.callAdvanced(
                path = "/v1/rcmd_list",
                method = "POST",
                session = session,
                body = json(
                    "appid" to KugouSigner.APP_ID,
                    "clientver" to KugouSigner.CLIENT_VERSION,
                    "clienttime" to clientTime,
                    "mid" to d.mid,
                    "key" to KugouSigner.paramsKey(clientTime),
                    "rcmdsongcount" to 20,
                    "level" to 0,
                    "area_code" to 1,
                    "get_tracker" to 1,
                    "uid" to uidNum
                ),
                headers = mapOf("x-router" to "fm.service.kugou.com"),
                sign = true,
                includeDefaultParams = true
            ).requireSuccess()
            parseFmChannelsFromResponse(response.data, defaultCategory = "推荐电台")
        }.getOrNull().orEmpty()
    }

    val classDef = async {
        runCatching {
            val response = transport.callAdvanced(
                path = "/v1/class_fm_song",
                method = "POST",
                session = session,
                body = json(
                    "kguid" to uidNum,
                    "clienttime" to clientTime,
                    "mid" to d.mid,
                    "platform" to "android",
                    "clientver" to KugouSigner.CLIENT_VERSION,
                    "uid" to uidNum,
                    "get_tracker" to 1,
                    "key" to KugouSigner.paramsKey(clientTime),
                    "appid" to KugouSigner.APP_ID
                ),
                headers = mapOf("x-router" to "fm.service.kugou.com"),
                sign = true,
                includeDefaultParams = true
            ).requireSuccess()
            parseFmChannelsFromResponse(response.data, defaultCategory = "分类电台")
        }.getOrNull().orEmpty()
    }

    val timeDef = async {
        runCatching {
            val response = transport.callAdvanced(
                path = "/v1/time_fm_info",
                method = "GET",
                query = mapOf("operator" to "7", "plat" to "0", "type" to "11", "area_code" to "1", "req_multi" to "1"),
                headers = mapOf("x-router" to "fm.service.kugou.com"),
                sign = false,
                includeDefaultParams = true
            ).requireSuccess()
            parseFmChannelsFromResponse(response.data, defaultCategory = "心情场景")
        }.getOrNull().orEmpty()
    }

    val rcmdList = rcmdDef.await()
    val classList = classDef.await()
    val timeList = timeDef.await()

    val combined = (rcmdList + classList + timeList + defaultFmChannels()).distinctBy { it.id }
    combined.forEach { fmChannelMetaMap[it.id] = it }

    combined.mapIndexed { idx, fm ->
        async {
            if (fm.coverUrl.isNotBlank() && !fm.coverUrl.contains("20210519")) {
                fm
            } else if (idx < 8) {
                val realCover = runCatching {
                    fmChannelInitialSongsMap[fm.id]?.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl
                        ?: searchPlaylists(fm.name, page = 1, pageSize = 2)
                            .firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl
                }.getOrNull().orEmpty()
                val updated = if (realCover.isNotBlank()) fm.copy(coverUrl = realCover) else fm
                fmChannelMetaMap[updated.id] = updated
                updated
            } else {
                fm
            }
        }
    }.map { it.await() }
}

internal fun MusicApiRepository.parseFmChannelsFromResponse(root: JsonObject, defaultCategory: String): List<FmChannel> {
    val dataNode = root.obj("data") ?: root
    val rawItems = buildList {
        addAll(root.objects("data"))
        addAll(dataNode.objects("list"))
        addAll(dataNode.objects("channels"))
        addAll(dataNode.objects("fm_list"))
        addAll(dataNode.objects("info"))
        dataNode.objects("data").forEach { group ->
            addAll(group.objects("channels"))
            addAll(group.objects("fm_list"))
            addAll(group.objects("list"))
        }
        root.objects("data").forEach { group ->
            addAll(group.objects("channels"))
            addAll(group.objects("fm_list"))
            addAll(group.objects("list"))
        }
    }
    val seen = HashSet<String>()
    return rawItems.mapNotNull { ch ->
        val id = (ch.text("fmid") ?: ch.text("channel_id") ?: ch.text("id") ?: "").trim()
        if (id.isBlank() || !seen.add(id)) return@mapNotNull null
        val name = (ch.text("fmname") ?: ch.text("channel_name") ?: ch.text("name") ?: "").trim()
        if (name.isBlank()) return@mapNotNull null
        val embeddedSongs = parseSongs(ch)
        if (embeddedSongs.isNotEmpty()) {
            fmChannelInitialSongsMap[id] = embeddedSongs
        }
        val img = imageUrl(
            ch.text("imgurl") ?: ch.text("imgUrl150") ?: ch.text("imgUrl100")
                ?: ch.text("cover") ?: ch.text("pic") ?: ch.text("img")
        ).ifBlank { embeddedSongs.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl.orEmpty() }
        val desc = ch.text("desc") ?: ch.text("intro") ?: ch.text("description") ?: "全天候动态漫游伴听"
        val fmType = ch.number("fmtype") ?: ch.number("type") ?: 2
        val rawCat = ch.text("class_name") ?: ch.text("category") ?: ""
        val cat = when {
            rawCat.isNotBlank() -> rawCat
            name.contains("粤") || name.contains("英") || name.contains("日") || name.contains("韩") || name.contains("经典") || name.contains("80") || name.contains("90") || name.contains("00") -> "年代语种"
            name.contains("摇滚") || name.contains("民谣") || name.contains("R&B") || name.contains("电子") || name.contains("DJ") || name.contains("说唱") || name.contains("古风") -> "曲风流派"
            name.contains("睡") || name.contains("咖啡") || name.contains("学习") || name.contains("工作") || name.contains("伤感") || name.contains("安静") || name.contains("纯音") || name.contains("轻音") -> "心情场景"
            else -> defaultCategory
        }
        FmChannel(
            id = id,
            name = name,
            coverUrl = img,
            desc = desc,
            category = cat,
            fmType = fmType,
            listenerCountText = "${(12 + (id.hashCode() and 0x7F) % 85)}k 正在漫游"
        )
    }
}

internal fun MusicApiRepository.defaultFmChannels(): List<FmChannel> = listOf(
    FmChannel("hot", "流行风向标", "", "全网实时热播流行金曲，不间断漫游", "推荐电台", 2, "86.4k 正在漫游"),
    FmChannel("classics", "华语经典台", "", "岁月沉淀的华语时代金曲，首首大合唱", "年代语种", 2, "64.2k 正在漫游"),
    FmChannel("canton", "粤语港乐台", "", "维多利亚港的晚风与经典粤语情怀", "年代语种", 2, "52.8k 正在漫游"),
    FmChannel("english", "欧美潮流台", "", "Billboard 热单与欧美独立流行", "年代语种", 2, "41.5k 正在漫游"),
    FmChannel("acg", "二次元幻想台", "", "高燃番剧 OP/ED 与日系治愈声线", "年代语种", 2, "38.9k 正在漫游"),
    FmChannel("rock", "摇滚失真台", "", "鼓点与失真吉他，释放内心热血", "曲风流派", 2, "29.1k 正在漫游"),
    FmChannel("folk", "民谣理想台", "", "一把木吉他与远方的来信", "曲风流派", 2, "33.6k 正在漫游"),
    FmChannel("rnb", "R&B 微醺台", "", "丝滑转音与律动，适合夜晚独处", "曲风流派", 2, "27.4k 正在漫游"),
    FmChannel("jazz_lofi", "Lofi 咖啡馆", "", "慵懒爵士与黑胶采样，工作阅读伴侣", "心情场景", 2, "45.0k 正在漫游"),
    FmChannel("sleep", "助眠轻音台", "", "纯净钢琴与自然氛围，伴你安然入眠", "心情场景", 2, "59.3k 正在漫游")
)

internal fun MusicApiRepository.resolveFmCategoryKeywords(channelId: String, meta: FmChannel?): List<String> {
    val name = meta?.name.orEmpty()
    val idLower = channelId.lowercase()
    return when {
        idLower == "canton" || name.contains("粤语") || name.contains("港乐") -> listOf(
            "粤语经典 港乐金曲", "陈奕迅 张敬轩 杨千嬅 粤语", "Beyond 李克勤 王菲 粤语", "张学友 梅艳芳 谭咏麟 陈慧娴", "粤语热歌 港风"
        )
        idLower == "classics" || name.contains("经典") || name.contains("老歌") || name.contains("怀旧") || name.contains("80") || name.contains("90") -> listOf(
            "华语金曲 经典老歌", "周杰伦 林俊杰 陶喆 经典", "孙燕姿 梁静茹 蔡依林 经典", "王力宏 张惠妹 莫文蔚 经典", "时代金曲 华语怀旧"
        )
        idLower == "english" || name.contains("欧美") || name.contains("英文") || name.contains("英语") -> listOf(
            "欧美流行 Billboard 热单", "Taylor Swift Ed Sheeran Bruno Mars", "Coldplay OneRepublic Maroon 5", "The Weeknd Ariana Grande Lady Gaga", "欧美经典 英文金曲"
        )
        idLower == "acg" || name.contains("二次元") || name.contains("动漫") || name.contains("日") -> listOf(
            "二次元 动漫神曲 日语", "YOASOBI 米津玄师 Aimer", "RADWIMPS LiSA 动漫OP", "治愈日系 动漫原声", "泽野弘之 久石让 动漫"
        )
        idLower == "rock" || name.contains("摇滚") || name.contains("乐队") -> listOf(
            "中国摇滚 经典乐队", "五月天 新裤子 痛仰 万能青年旅店", "Beyond 伍佰 唐朝 黑豹", "Linkin Park Queen 摇滚", "独立摇滚 Livehouse"
        )
        idLower == "folk" || name.contains("民谣") -> listOf(
            "民谣 吉他 诗和远方", "毛不易 赵雷 朴树 民谣", "宋冬野 陈粒 房东的猫", "鹿先森 痛仰 独立民谣", "治愈温暖 城市民谣"
        )
        idLower == "rnb" || name.contains("R&B") || name.contains("微醺") || name.contains("蓝调") -> listOf(
            "华语R&B 陶喆 方大同", "节奏布鲁斯 微醺 R&B", "周杰伦 袁娅维 单依纯 R&B", "欧美R&B Soul 律动", "夜晚独处 丝滑R&B"
        )
        idLower == "jazz_lofi" || name.contains("咖啡") || name.contains("爵士") || name.contains("Lofi") || name.contains("阅读") || name.contains("学习") -> listOf(
            "爵士 咖啡馆 Lofi", "Bossa Nova 慵懒 钢琴", "Lofi HipHop 学习 伴奏", "轻爵士 萨克斯 午后", "安静自习 纯音乐"
        )
        idLower == "sleep" || name.contains("助眠") || name.contains("睡") || name.contains("轻音") || name.contains("纯音") || name.contains("安静") -> listOf(
            "助眠 纯音乐 钢琴", "轻音乐 自然 雨声 治愈", "大提琴 舒缓 冥想 睡眠", "晚安 纯音 疗愈", "安静 睡前 轻柔钢琴"
        )
        name.contains("短视频") || name.contains("抖音") || name.contains("网红") -> listOf(
            "抖音热歌 短视频热门", "网红热歌 飙升榜", "全网热播 短视频BGM", "卡点热歌 潮流流行", "爆款热歌 单曲循环"
        )
        name.contains("车载") || name.contains("DJ") || name.contains("电音") -> listOf(
            "车载音乐 兜风流行", "车载DJ 重低音 节奏", "电音 潮流 燃曲", "公路自驾 经典车载"
        )
        name.contains("古风") || name.contains("国风") -> listOf(
            "国风 戏腔 古风精选", "周深 银临 双笙 国风", "古风唯美 诗词仙侠", "国潮新歌 经典古风"
        )
        name.contains("伤感") || name.contains("情歌") || name.contains("治愈") -> listOf(
            "伤感情歌 走心催泪", "深夜治愈 温柔慢歌", "华语苦情歌 薛之谦 陈奕迅", "失恋情歌 抒情独白"
        )
        name.isNotBlank() -> listOf(
            "$name 精选", "$name 热门", "$name 经典", "$name 必听"
        )
        else -> listOf(
            "热歌榜 流行精选", "飙升 热门 华语流行", "概念版 必听 新歌", "全网热播 单曲循环"
        )
    }
}

private val FM_DEDUP_WHITESPACE_REGEX = Regex("""\s+""")

/**
 * 抽取电台单曲的全维度去重指纹：
 * 同时覆盖 id / audioId / albumAudioId / mixSongId / 全档位音质 hash (hash/128/mp3_128/320/flac/hiRes)
 * 以及归一化「歌名 + 歌手」，彻底消除跨接口与提权前后 hash 变更导致的去重漏网问题。
 */
internal fun Song.fmDeduplicationKeys(): List<String> {
    val keys = ArrayList<String>(10)
    fun addKey(prefix: String, raw: String) {
        val clean = raw.trim().lowercase(java.util.Locale.ROOT)
        if (clean.isNotEmpty() && clean != "0") {
            keys.add("$prefix:$clean")
        }
    }
    addKey("id", id)
    if (audioId > 0L) keys.add("aid:$audioId")
    if (albumAudioId > 0L) keys.add("aaid:$albumAudioId")
    val cleanMix = mixSongId.trim()
    if (cleanMix.isNotEmpty() && cleanMix != "0") {
        keys.add("mix:${cleanMix.lowercase(java.util.Locale.ROOT)}")
    }
    addKey("h", hash)
    addKey("h", hash128)
    addKey("h", mp3Hash128)
    addKey("h", hash320)
    addKey("h", hashFlac)
    addKey("h", hashHiRes)
    val normTitle = title.trim().lowercase(java.util.Locale.ROOT).replace(FM_DEDUP_WHITESPACE_REGEX, " ")
    val normArtist = artist.split('、', '/', ',', '&', '，')
        .map { it.trim().lowercase(java.util.Locale.ROOT).replace(FM_DEDUP_WHITESPACE_REGEX, " ") }
        .filter { it.isNotEmpty() && it != "未知歌手" }
        .sorted()
        .joinToString(",")
    if (normTitle.isNotEmpty() && normTitle != "未知歌曲" && normArtist.isNotEmpty()) {
        keys.add("ta:$normTitle\u0000$normArtist")
    }
    return keys
}

/**
 * 电台歌曲动态流 (彻底修复电台刷新固定第一首及部分曲目重复问题)：
 * 1. 全维度指纹去重 + 提权前后双阶段指纹写入，杜绝原始 128k hash 与提权后 Hi-Res/SQ/HQ hash 失配绕过去重；
 * 2. 主动「换一批 / +20首」严格跳过静态预览曲池 (`fmChannelInitialSongsMap`) 并强制排除当前屏幕曲目 (`excludeSongs`)；
 * 3. 对数字 fmid 电台采用 `offset = -1` 官方随机游标 + 不重叠滚动偏移窗口与切片轮换，结合最多 5 张主题歌单轮转与多页关键词兜底。
 */

internal suspend fun MusicApiRepository.fmSongsImpl(
    channelId: String = "hot",
    size: Int = 20,
    forceNextBatch: Boolean = true,
    excludeSongs: List<Song> = emptyList()
): List<Song> = coroutineScope {
    val cursor = fmChannelCursorMap.getOrPut(channelId) { AtomicInteger(0) }
    val batchIndex = if (forceNextBatch) cursor.getAndIncrement() else cursor.get()
    val seenSet = seenFmChannelHashes.getOrPut(channelId) {
        com.concept.music.util.BoundedLruSet(1200)
    }

    val hardExcludeKeys = HashSet<String>(excludeSongs.size * 6 + 8)
    for (ex in excludeSongs) {
        for (k in ex.fmDeduplicationKeys()) {
            hardExcludeKeys.add(k)
            seenSet.add(k)
        }
    }

    val collected = mutableListOf<Song>()
    val batchKeys = HashSet<String>(size * 8 + 16)
    val relaxedPool = mutableListOf<Song>()
    val relaxedKeys = HashSet<String>(size * 8 + 16)

    fun collectSongs(items: List<Song>, allowSeenHistory: Boolean = false) {
        for (s in items) {
            if (collected.size >= size) break
            if (s.title.isBlank() || s.title == "未知歌曲") continue
            val keys = s.fmDeduplicationKeys()
            if (keys.isEmpty()) continue
            if (keys.any { it in hardExcludeKeys }) continue
            if (keys.any { it in batchKeys }) continue
            val alreadySeen = forceNextBatch && keys.any { it in seenSet }
            if (alreadySeen && !allowSeenHistory) {
                if (relaxedPool.size < size * 2 && keys.none { it in relaxedKeys }) {
                    relaxedKeys.addAll(keys)
                    relaxedPool.add(s)
                }
                continue
            }
            batchKeys.addAll(keys)
            collected.add(s)
        }
    }

    val session = accounts.context()?.session
    val d = device()
    val clientTime = System.currentTimeMillis() / 1000
    val uidNum = session?.userId?.toLongOrNull() ?: 0L
    val stationMeta = fmChannelMetaMap[channelId] ?: defaultFmChannels().firstOrNull { it.id == channelId }
    val fmType = stationMeta?.fmType ?: 2

    // 0. 仅首次开台且无当前排除列表时才纳入 /v1/rcmd_list 或 /v1/class_fm_song 下发的静态预览曲目池；
    // 主动「换一批 / +20首」完全跳过，彻底避免预览曲第 1 首反复钉死在列表顶部。
    if (!forceNextBatch && excludeSongs.isEmpty() && batchIndex == 0) {
        fmChannelInitialSongsMap[channelId]?.let { initialList ->
            if (initialList.isNotEmpty()) {
                collectSongs(initialList)
            }
        }
    }

    // 1. 若 channelId 为数字 fmid，调用官方 /v1/app_song_list_offset (module/fm_songs.js)
    // 主动换一批时第 1 切片使用官方随机游标 offset = -1，其余 3 切片使用不重叠滚动偏移窗口并按批次轮换拼接顺序
    if (channelId.all { it.isDigit() } && collected.size < size) {
        val baseOffset = (batchIndex * 20) % 240
        val sliceOffsets = if (forceNextBatch) {
            listOf(-1, baseOffset, (baseOffset + 10) % 240, (baseOffset + 20) % 240)
        } else {
            listOf(baseOffset, (baseOffset + 5) % 240, (baseOffset + 10) % 240, (baseOffset + 15) % 240)
        }
        val sliceDeferreds = sliceOffsets.mapIndexed { sliceIdx, sliceOffset ->
            async {
                runCatching {
                    val reqTime = clientTime + sliceIdx + (batchIndex % 17)
                    val fmDataArr = JsonArray().apply {
                        add(JsonObject().apply {
                            addProperty("fmid", channelId)
                            addProperty("fmtype", fmType)
                            addProperty("offset", sliceOffset)
                            addProperty("size", 20)
                            addProperty("singername", "")
                        })
                    }
                    val body = JsonObject().apply {
                        addProperty("appid", KugouSigner.APP_ID)
                        addProperty("area_code", 1)
                        addProperty("clienttime", reqTime)
                        addProperty("clientver", KugouSigner.CLIENT_VERSION)
                        add("data", fmDataArr)
                        addProperty("get_tracker", 1)
                        addProperty("key", KugouSigner.paramsKey(reqTime))
                        addProperty("mid", d.mid)
                        addProperty("uid", uidNum)
                    }
                    val response = transport.callAdvanced(
                        path = "/v1/app_song_list_offset",
                        method = "POST",
                        session = session,
                        body = body,
                        headers = mapOf(
                            "x-router" to "fm.service.kugou.com",
                            "Content-Type" to "application/json"
                        ),
                        sign = true,
                        includeDefaultParams = true
                    ).requireSuccess()
                    val songs = mutableListOf<Song>()
                    val dataArr = response.data.arr("data") ?: response.body.arr("data")
                    dataArr?.filter { it.isJsonObject }?.map { it.asJsonObject }?.forEach { group ->
                        songs.addAll(parseSongs(group))
                    }
                    if (songs.isEmpty()) songs.addAll(parseSongs(response.data))
                    songs
                }.getOrDefault(emptyList())
            }
        }
        val sliceResults = sliceDeferreds.map { it.await() }
        val rotation = if (sliceResults.isNotEmpty()) batchIndex % sliceResults.size else 0
        for (i in sliceResults.indices) {
            collectSongs(sliceResults[(i + rotation) % sliceResults.size])
            if (collected.size >= size) break
        }
    }

    // 2. 若官方单次返回不足，轮转匹配最多 5 张与该电台同名的官方精选主题歌单曲库
    if (collected.size < size && stationMeta != null && stationMeta.name.isNotBlank()) {
        runCatching {
            val candidatePids = fmChannelPlaylistIdCache[channelId]?.takeIf { it.isNotEmpty() } ?: run {
                val found = searchPlaylists(stationMeta.name, page = 1, pageSize = 10)
                    .filter { it.id.isNotBlank() && it.trackCount >= 15 }
                    .map { it.id }
                    .distinct()
                    .take(5)
                if (found.isNotEmpty()) fmChannelPlaylistIdCache[channelId] = found
                found
            }
            if (candidatePids.isNotEmpty()) {
                val startPlIdx = batchIndex % candidatePids.size
                val tryCount = minOf(2, candidatePids.size)
                for (offsetIdx in 0 until tryCount) {
                    if (collected.size >= size) break
                    val targetPid = candidatePids[(startPlIdx + offsetIdx) % candidatePids.size]
                    val plSongs = fetchPlaylistSongsAll(targetPid, session)
                    if (plSongs.isNotEmpty()) {
                        val shift = ((batchIndex + offsetIdx + 1) * 19) % plSongs.size
                        collectSongs(plSongs.drop(shift) + plSongs.take(shift))
                    }
                }
            }
        }
    }

    // 3. 兜底：使用严格匹配该电台分类的关键词池多轮跨页探索补齐至完整 size 首
    val keywordRotations = resolveFmCategoryKeywords(channelId, stationMeta)
    var attempt = 0
    val maxAttempts = minOf(5, keywordRotations.size + 1)
    while (collected.size < size && attempt < maxAttempts) {
        val kwIndex = (batchIndex + attempt) % keywordRotations.size
        val currentKeyword = keywordRotations[kwIndex]
        val currentPage = (((batchIndex + attempt) / keywordRotations.size) % 6) + 1
        val searched = runCatching {
            searchSongs(currentKeyword, page = currentPage, pageSize = 30).songs
        }.getOrDefault(emptyList())
        collectSongs(searched)
        attempt++
    }

    // 4. 极端曲库见底兜底：仅放宽历史已看记录，但仍严格死守 hardExcludeKeys（绝不与当前屏幕列表重复）
    if (collected.size < size && relaxedPool.isNotEmpty()) {
        collectSongs(relaxedPool, allowSeenHistory = true)
    }

    val rawFinal = diversifyArtistOrder(collected.take(size))
    val finalSongs = runCatching { enrichSongsPrivilegeLite(rawFinal) }.getOrDefault(rawFinal)
    // 必须同时写入提权前 (rawFinal) 与提权后 (finalSongs) 的全维度指纹，彻底根治 hash 升级失配漏洞
    for (s in rawFinal) {
        s.fmDeduplicationKeys().forEach { seenSet.add(it) }
    }
    for (s in finalSongs) {
        s.fmDeduplicationKeys().forEach { seenSet.add(it) }
    }
    finalSongs
}
