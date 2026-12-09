package com.concept.music.data.kugou

import com.concept.music.data.model.ArtistListenRankItem
import com.concept.music.data.model.BlacklistEntry
import com.concept.music.data.model.ListenRankItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.UserListeningPreference
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.Instant
import java.util.Collections
import java.util.Locale

private val ARTIST_NORM_DOT_SPACE_REGEX = Regex("[.\\s·]+")

object LocalBlacklistFilter {
    private data class Snapshot(
        val songHashes: Set<String> = emptySet(),
        val songMixIds: Set<String> = emptySet(),
        val artistIds: Set<String> = emptySet(),
        val artistNames: Set<String> = emptySet()
    ) {
        val isEmpty: Boolean
            get() = songHashes.isEmpty() &&
                songMixIds.isEmpty() &&
                artistIds.isEmpty() &&
                artistNames.isEmpty()
    }

    private val EMPTY = Snapshot()
    private val mutationLock = Any()

    @Volatile
    private var snapshot: Snapshot = EMPTY

    private fun freezeSet(raw: Set<String>): Set<String> =
        if (raw.isEmpty()) emptySet() else Collections.unmodifiableSet(HashSet(raw))

    fun clear() {
        synchronized(mutationLock) {
            snapshot = EMPTY
        }
    }

    fun syncFromEntries(songs: List<BlacklistEntry>, singers: List<BlacklistEntry>) {
        val nextHashes = HashSet<String>(songs.size * 2)
        val nextMixIds = HashSet<String>(songs.size)
        songs.forEach { entry ->
            val k = entry.key.trim().lowercase(Locale.ROOT)
            if (k.isNotEmpty()) nextHashes.add(k)
            val m = entry.mixSongId.trim()
            if (m.isNotEmpty()) nextMixIds.add(m)
        }
        val nextArtistIds = HashSet<String>(singers.size * 2)
        val nextArtistNames = HashSet<String>(singers.size * 2)
        singers.forEach { entry ->
            val k = entry.key.trim()
            if (k.isNotEmpty()) nextArtistIds.add(k)
            val n = entry.name.trim().lowercase(Locale.ROOT)
            if (n.isNotEmpty()) nextArtistNames.add(n)
        }
        val nextSnapshot = Snapshot(
            songHashes = freezeSet(nextHashes),
            songMixIds = freezeSet(nextMixIds),
            artistIds = freezeSet(nextArtistIds),
            artistNames = freezeSet(nextArtistNames)
        )
        synchronized(mutationLock) {
            snapshot = nextSnapshot
        }
    }

    fun addSong(song: Song) {
        val addHashes = ArrayList<String>(6)
        listOf(song.hash, song.hash128, song.mp3Hash128, song.hash320, song.hashFlac, song.hashHiRes)
            .forEach { h ->
                val clean = h.trim().lowercase(Locale.ROOT)
                if (clean.isNotEmpty()) addHashes.add(clean)
            }
        val addMixIds = ArrayList<String>(2)
        song.mixSongId.trim().takeIf { it.isNotEmpty() }?.let { addMixIds.add(it) }
        song.albumAudioId.takeIf { it > 0L }?.toString()?.let { addMixIds.add(it) }
        if (addHashes.isEmpty() && addMixIds.isEmpty()) return

        synchronized(mutationLock) {
            val cur = snapshot
            val nextHashes = if (addHashes.isEmpty()) cur.songHashes else freezeSet(HashSet(cur.songHashes).apply { addAll(addHashes) })
            val nextMixIds = if (addMixIds.isEmpty()) cur.songMixIds else freezeSet(HashSet(cur.songMixIds).apply { addAll(addMixIds) })
            snapshot = cur.copy(songHashes = nextHashes, songMixIds = nextMixIds)
        }
    }

    fun removeSongEntry(entry: BlacklistEntry) {
        val k = entry.key.trim().lowercase(Locale.ROOT)
        val mix = entry.mixSongId.trim()
        if (k.isEmpty() && mix.isEmpty()) return

        synchronized(mutationLock) {
            val cur = snapshot
            val nextHashes = if (k.isNotEmpty() && k in cur.songHashes) {
                freezeSet(HashSet(cur.songHashes).apply { remove(k) })
            } else {
                cur.songHashes
            }
            val nextMixIds = if (mix.isNotEmpty() && mix in cur.songMixIds) {
                freezeSet(HashSet(cur.songMixIds).apply { remove(mix) })
            } else {
                cur.songMixIds
            }
            snapshot = cur.copy(songHashes = nextHashes, songMixIds = nextMixIds)
        }
    }

    fun addArtist(artistId: String, artistName: String) {
        val cleanId = artistId.trim().takeIf { it.isNotEmpty() && it != "0" }
        val names = artistName.split("、", "/", ",", "&", "，")
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() && it != "未知歌手" }
        if (cleanId == null && names.isEmpty()) return

        synchronized(mutationLock) {
            val cur = snapshot
            val nextArtistIds = if (cleanId != null) {
                freezeSet(HashSet(cur.artistIds).apply { add(cleanId) })
            } else {
                cur.artistIds
            }
            val nextArtistNames = if (names.isNotEmpty()) {
                freezeSet(HashSet(cur.artistNames).apply { addAll(names) })
            } else {
                cur.artistNames
            }
            snapshot = cur.copy(artistIds = nextArtistIds, artistNames = nextArtistNames)
        }
    }

    fun removeArtistEntry(entry: BlacklistEntry) {
        val cleanId = entry.key.trim().takeIf { it.isNotEmpty() }
        val names = entry.name.split("、", "/", ",", "&", "，")
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
        if (cleanId == null && names.isEmpty()) return

        synchronized(mutationLock) {
            val cur = snapshot
            val nextArtistIds = if (cleanId != null && cleanId in cur.artistIds) {
                freezeSet(HashSet(cur.artistIds).apply { remove(cleanId) })
            } else {
                cur.artistIds
            }
            val nextArtistNames = if (names.isNotEmpty() && names.any { it in cur.artistNames }) {
                freezeSet(HashSet(cur.artistNames).apply { removeAll(names.toSet()) })
            } else {
                cur.artistNames
            }
            snapshot = cur.copy(artistIds = nextArtistIds, artistNames = nextArtistNames)
        }
    }

    fun blockedArtistNamesSnapshot(): Set<String> = snapshot.artistNames

    fun hasAnyEntries(): Boolean = !snapshot.isEmpty

    private fun isBlockedWithSnapshot(song: Song, snap: Snapshot): Boolean {
        if (snap.isEmpty) return false
        if (snap.songHashes.isNotEmpty()) {
            fun hitHash(raw: String): Boolean {
                val clean = raw.trim()
                return clean.isNotEmpty() && clean.lowercase(Locale.ROOT) in snap.songHashes
            }
            if (hitHash(song.hash) || hitHash(song.hash128) || hitHash(song.mp3Hash128) ||
                hitHash(song.hash320) || hitHash(song.hashFlac) || hitHash(song.hashHiRes)
            ) return true
        }
        if (snap.songMixIds.isNotEmpty()) {
            val mix = song.mixSongId.trim()
            if (mix.isNotEmpty() && mix in snap.songMixIds) return true
            if (song.albumAudioId > 0L && song.albumAudioId.toString() in snap.songMixIds) return true
        }
        if (snap.artistIds.isNotEmpty()) {
            val aid = song.artistId.trim()
            if (aid.isNotEmpty() && aid in snap.artistIds) return true
        }
        if (snap.artistNames.isNotEmpty() && song.artist.isNotBlank()) {
            val singers = com.concept.music.data.recommendation.PersonalTasteProfileRepository
                .splitNormalizedArtistsLower(song.artist)
            for (i in 0 until singers.size) {
                if (singers[i] in snap.artistNames) return true
            }
        }
        return false
    }

    fun isBlocked(song: Song): Boolean = isBlockedWithSnapshot(song, snapshot)

    fun filterSongs(songs: List<Song>): List<Song> {
        if (songs.isEmpty()) return songs
        val snap = snapshot
        if (snap.isEmpty) return songs
        return songs.filterNot { isBlockedWithSnapshot(it, snap) }
    }
}

fun sortListenRankItems(
    items: List<ListenRankItem>,
    ascending: Boolean = false
): List<ListenRankItem> {
    if (items.isEmpty()) return emptyList()
    val sorted = if (ascending) {
        items.sortedWith(
            compareBy<ListenRankItem> { it.playCount }
                .thenByDescending { it.rank }
        )
    } else {
        items.sortedWith(
            compareByDescending<ListenRankItem> { it.playCount }
                .thenBy { it.rank }
        )
    }
    return sorted.mapIndexed { index, item ->
        item.copy(rank = index + 1)
    }
}

fun aggregateArtistListenRank(
    items: List<ListenRankItem>,
    ascending: Boolean = false
): List<ArtistListenRankItem> {
    if (items.isEmpty()) return emptyList()
    class Acc(
        var displayName: String,
        var artistId: String,
        var avatarUrl: String,
        var totalPlays: Int = 0,
        val songsByKey: LinkedHashMap<String, Pair<Song, Int>> = LinkedHashMap()
    )
    val map = LinkedHashMap<String, Acc>()
    for (entry in items) {
        val song = entry.song
        val count = entry.playCount.coerceAtLeast(1)
        val rawSingers = song.artist.split("、", "/", ",", "&")
            .map { it.trim() }
            .filter { it.isNotBlank() && it != "未知歌手" && it != "群星" }
        if (rawSingers.isEmpty()) continue
        rawSingers.forEachIndexed { idx, singerName ->
            val normKey = singerName.lowercase(Locale.ROOT)
                .replace(ARTIST_NORM_DOT_SPACE_REGEX, "")
            if (normKey.isEmpty()) return@forEachIndexed
            val acc = map.getOrPut(normKey) {
                Acc(
                    displayName = singerName,
                    artistId = if (idx == 0 && rawSingers.size == 1) song.artistId else "",
                    avatarUrl = song.coverUrl
                )
            }
            if (acc.artistId.isBlank() && idx == 0 && rawSingers.size == 1 && song.artistId.isNotBlank()) {
                acc.artistId = song.artistId
            }
            if (acc.avatarUrl.isBlank() && song.coverUrl.isNotBlank()) {
                acc.avatarUrl = song.coverUrl
            }
            acc.totalPlays += count
            val songKey = song.hash.ifBlank { song.id }.lowercase(Locale.ROOT)
            val prev = acc.songsByKey[songKey]
            if (prev == null || count > prev.second) {
                acc.songsByKey[songKey] = song.copy(playCount = count) to count
            }
        }
    }
    val rawList = map.values.map { acc ->
        val orderedSongs = acc.songsByKey.values
            .sortedByDescending { it.second }
            .map { it.first }
        ArtistListenRankItem(
            rank = 0,
            artistName = acc.displayName,
            artistId = acc.artistId,
            avatarUrl = acc.avatarUrl,
            totalPlayCount = acc.totalPlays,
            trackCount = orderedSongs.size,
            topSongTitle = orderedSongs.firstOrNull()?.title.orEmpty(),
            songs = orderedSongs
        )
    }
    val sorted = if (ascending) {
        rawList.sortedWith(
            compareBy<ArtistListenRankItem> { it.totalPlayCount }
                .thenBy { it.trackCount }
                .thenBy { it.artistName }
        )
    } else {
        rawList.sortedWith(
            compareByDescending<ArtistListenRankItem> { it.totalPlayCount }
                .thenByDescending { it.trackCount }
                .thenBy { it.artistName }
        )
    }
    return sorted.mapIndexed { idx, item -> item.copy(rank = idx + 1) }
}

private suspend fun MusicApiRepository.fetchListenServiceRawList(
    session: KugouSession,
    listType: Int
): List<Pair<Song, Int>> {
    val clientTime = System.currentTimeMillis() / 1000
    val uidLong = session.userId.toLongOrNull() ?: 0L
    val pPayload = KugouSigner.gson.toJson(mapOf("clienttime" to clientTime, "token" to session.token))
    val p = KugouSigner.rsa(pPayload, useStandardKey = false).uppercase(Locale.ROOT)
    val body = JsonObject().apply {
        addProperty("t_userid", uidLong)
        addProperty("userid", uidLong)
        addProperty("list_type", listType)
        addProperty("area_code", 1)
        addProperty("cover", 2)
        addProperty("p", p)
    }
    val resp = transport.call(
        path = "/v2/get_list",
        session = session,
        method = "POST",
        query = mapOf("clienttime" to clientTime.toString(), "plat" to "0"),
        body = body,
        headers = mapOf("x-router" to "listenservice.kugou.com")
    )
    if (resp.code == 20010 || resp.code == 20018) throw ApiFailure(resp.code, resp.errorMsg())
    val dataObj = resp.data
    val arr = dataObj.arr("lists")
        ?: dataObj.arr("list")
        ?: dataObj.arr("songs")
        ?: dataObj.arr("info")
        ?: resp.body.arr("data")
    val rawPairs = mutableListOf<Pair<Song, Int>>()
    if (arr != null) {
        for (el in arr) {
            if (!el.isJsonObject) continue
            val obj = el.asJsonObject
            val song = parseSong(obj)
            val count = obj.number("nums")
                ?: obj.number("play_count")
                ?: obj.number("pc")
                ?: obj.number("count")
                ?: 1
            if (song.title.isNotBlank() || song.hash.isNotBlank()) {
                val safeCount = count.coerceAtLeast(1)
                rawPairs.add(song.copy(playCount = safeCount) to safeCount)
            }
        }
    }
    return rawPairs
}

/**
 * 获取个人云端听歌排行：
 * - type = 0：近一周（周榜）
 * - type = 2：近一月（月榜：优先探测 listenservice 月度列表并结合云端 30 天内播放历史频次与周/总榜校准）
 * - type = 1：累计总榜
 */
suspend fun MusicApiRepository.fetchUserListenRank(type: Int = 0): List<ListenRankItem> {
    if (accounts.context()?.session == null) return emptyList()
    return auth { ctx ->
        val session = ctx.session
        val rawPairs: List<Pair<Song, Int>> = if (type == 2) {
            coroutineScope {
                val directMonthDef = async {
                    suspendRunCatching { fetchListenServiceRawList(session, listType = 2) }.getOrDefault(emptyList())
                }
                val weekDef = async {
                    suspendRunCatching { fetchListenServiceRawList(session, listType = 0) }.getOrDefault(emptyList())
                }
                val allDef = async {
                    suspendRunCatching { fetchListenServiceRawList(session, listType = 1) }.getOrDefault(emptyList())
                }
                val history30dDef = async {
                    suspendRunCatching {
                        val resp = transport.call(
                            path = "/playhistory/v1/get_songs",
                            session = session,
                            method = "POST",
                            body = json(
                                "userid" to (session.userId.toLongOrNull() ?: 0L),
                                "token" to session.token,
                                "source_classify" to "app",
                                "to_subdivide_sr" to 1
                            )
                        )
                        val cutoffSec = (Instant.now().epochSecond) - 30L * 86_400L
                        val arr = resp.data.arr("songs") ?: resp.data.arr("list") ?: resp.data.arr("info")
                        val list = mutableListOf<Pair<Song, Int>>()
                        if (arr != null) {
                            for (el in arr) {
                                if (!el.isJsonObject) continue
                                val obj = el.asJsonObject
                                val ot = obj.longVal("ot") ?: obj.longVal("time") ?: obj.longVal("play_time") ?: 0L
                                val otSec = if (ot > 10_000_000_000L) ot / 1000L else ot
                                if (otSec in 1L until cutoffSec) continue
                                val s = parseSong(obj)
                                val pc = (obj.number("pc") ?: obj.number("play_count") ?: obj.number("nums") ?: 1).coerceAtLeast(1)
                                if (s.title.isNotBlank() || s.hash.isNotBlank()) {
                                    list.add(s.copy(playCount = pc) to pc)
                                }
                            }
                        }
                        list
                    }.getOrDefault(emptyList())
                }

                val directMonth = directMonthDef.await()
                val weekList = weekDef.await()
                val allList = allDef.await()
                val hist30d = history30dDef.await()

                val isDirectDistinctFromWeekAndAll = directMonth.isNotEmpty() &&
                    directMonth.map { it.first.hash to it.second } != weekList.map { it.first.hash to it.second } &&
                    directMonth.map { it.first.hash to it.second } != allList.map { it.first.hash to it.second }

                if (isDirectDistinctFromWeekAndAll) {
                    directMonth
                } else {
                    // 基于周榜保底 + 近 30 天云端历史频次叠加 + 总榜上限约束，精准还原近 30 天月度排行
                    val allCapByKey = HashMap<String, Int>()
                    allList.forEach { (s, c) ->
                        val k = s.hash.ifBlank { s.id }.lowercase(Locale.ROOT)
                        if (k.isNotBlank()) allCapByKey[k] = c
                    }
                    val merged = LinkedHashMap<String, Pair<Song, Int>>()
                    weekList.forEach { (s, c) ->
                        val k = s.hash.ifBlank { s.id }.lowercase(Locale.ROOT)
                        if (k.isNotBlank()) merged[k] = s to c
                    }
                    hist30d.forEach { (s, c) ->
                        val k = s.hash.ifBlank { s.id }.lowercase(Locale.ROOT)
                        if (k.isBlank()) return@forEach
                        val prev = merged[k]
                        val cap = allCapByKey[k] ?: Int.MAX_VALUE
                        val nextCount = if (prev == null) {
                            minOf(c, cap).coerceAtLeast(1)
                        } else {
                            minOf(maxOf(prev.second, c), cap).coerceAtLeast(prev.second)
                        }
                        merged[k] = (prev?.first ?: s).copy(playCount = nextCount) to nextCount
                    }
                    if (merged.size < 25 && allList.isNotEmpty()) {
                        // 若近一周曲目较少，补充近期活跃的总榜高频曲目（按月度衰减或云端上限展示）
                        for ((s, totalCount) in allList) {
                            if (merged.size >= 80) break
                            val k = s.hash.ifBlank { s.id }.lowercase(Locale.ROOT)
                            if (k.isBlank() || merged.containsKey(k)) continue
                            if (hist30d.isEmpty()) {
                                val estimatedMonth = (totalCount * 35 / 100).coerceAtLeast(1)
                                merged[k] = s.copy(playCount = estimatedMonth) to estimatedMonth
                            }
                        }
                    }
                    merged.values.toList()
                }
            }
        } else {
            fetchListenServiceRawList(session, listType = if (type == 1) 1 else 0)
        }

        if (rawPairs.isEmpty()) return@auth emptyList()
        val sortedPairs = rawPairs.sortedByDescending { it.second }
        val enriched = suspendRunCatching { enrichSongsPrivilegeLite(sortedPairs.map { it.first }) }
            .getOrDefault(sortedPairs.map { it.first })
        enriched.mapIndexed { idx, s ->
            val count = sortedPairs.getOrNull(idx)?.second ?: s.playCount.coerceAtLeast(1)
            ListenRankItem(rank = idx + 1, song = s.copy(playCount = count), playCount = count)
        }
    }
}

// =========================================================================
// 猜你喜欢（私人 FM）负反馈调校 & 听歌偏好 & 专属黑名单（修正裸模幂 RSA + KG-TID=474）
// =========================================================================
suspend fun MusicApiRepository.sendPersonalFmFeedback(
    action: String,
    song: Song? = null,
    songPoolId: Int = 0,
    playTimeSec: Int = 0,
    isOverplay: Boolean = false,
    modeOverride: String? = null,
    curMark: String = "",
    expectedContext: AccountContext? = null
): List<Song> {
    if (expectedContext != null && !accounts.isCurrent(expectedContext)) {
        return emptyList()
    }
    val ctx = expectedContext ?: accounts.context()
    val session = ctx?.session
    val d = device()
    val nowSec = System.currentTimeMillis() / 1000L
    val coercedPool = songPoolId.coerceIn(0, 2)
    val effectiveMode = modeOverride?.takeIf { it.isNotBlank() }
        ?: if (coercedPool == 2) "small" else "normal"
    val body = JsonObject().apply {
        addProperty("appid", KugouSigner.APP_ID)
        addProperty("clienttime", nowSec)
        addProperty("mid", d.mid)
        addProperty("action", action)
        addProperty("recommend_source_locked", 0)
        addProperty("song_pool_id", coercedPool)
        addProperty("callerid", 0)
        addProperty("m_type", 1)
        addProperty("platform", "ios")
        addProperty("area_code", 1)
        addProperty("remain_songcnt", 0)
        addProperty("clientver", KugouSigner.CLIENT_VERSION)
        addProperty("is_overplay", if (isOverplay) 1 else 0)
        addProperty("mode", effectiveMode)
        addProperty("fakem", "ca981cfc583a4c37f28d2d49000013c16a0a")
        addProperty("key", KugouSigner.paramsKey(nowSec))
        if (playTimeSec > 0) {
            addProperty("playtime", playTimeSec)
        }
        if (curMark.isNotBlank()) {
            addProperty("cur_mark", curMark)
        }
        if (session != null) {
            val uidNum = session.userId.toLongOrNull() ?: 0L
            addProperty("userid", uidNum)
            addProperty("kguid", uidNum)
            addProperty("token", session.token)
        }
        if (song != null) {
            val lowerHash = song.hash.trim().lowercase(Locale.ROOT)
            if (lowerHash.isNotBlank()) addProperty("hash", lowerHash)
            val sid = song.audioId.takeIf { it > 0L }
                ?: song.albumAudioId.takeIf { it > 0L }
                ?: song.mixSongId.toLongOrNull()
            if (sid != null && sid > 0L) addProperty("songid", sid)
        }
    }
    val resp = suspendRunCatching {
        transport.call(
            path = "/v2/personal_recommend",
            session = session,
            method = "POST",
            body = body,
            headers = mapOf("x-router" to "persnfm.service.kugou.com")
        )
    }.getOrNull() ?: return emptyList()
    if (ctx != null && !accounts.isCurrent(ctx)) return emptyList()
    val songs = parseSongs(resp.data)
    return suspendRunCatching { enrichSongsPrivilegeLite(songs) }.getOrDefault(songs)
}

/**
 * 批量查询候选曲目的真实语种（language）与风格标签（tags），单次并发拉取 /kmr/v2/albums + /kmr/v2/audio
 * 返回 key（songPrimaryKey / aa:<albumAudioId> / alb:<albumId>） -> Pair(rawLanguage, rawTags)
 */
suspend fun MusicApiRepository.batchFetchSongLanguageAndTags(
    songs: List<Song>
): Map<String, Pair<String, List<String>>> = coroutineScope {
    if (songs.isEmpty()) return@coroutineScope emptyMap()
    val session = accounts.context()?.session
    val result = java.util.concurrent.ConcurrentHashMap<String, Pair<String, List<String>>>()

    val albumIds = songs.map { it.albumId.trim() }
        .filter { it.isNotBlank() && it != "0" }
        .distinct()
        .take(320)
    val audioIds = songs.map { it.albumAudioId }
        .filter { it > 0L }
        .distinct()
        .take(300)

    val albumJob = async {
        if (albumIds.isEmpty()) return@async
        albumIds.chunked(50).map { chunk ->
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
                        addProperty("fields", "album_id,language")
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
                        includeDefaultParams = true
                    )
                    val arr = resp.data.arr("data") ?: resp.body.arr("data")
                    arr?.filter { it.isJsonObject }?.map { it.asJsonObject }?.forEach { obj ->
                        val aid = (obj.text("album_id") ?: obj.text("albumid") ?: "").trim()
                        val lang = (obj.text("language") ?: "").trim()
                        if (aid.isNotBlank() && lang.isNotBlank()) {
                            result["alb:$aid"] = lang to emptyList()
                            albumLanguageCache[aid] = lang
                        }
                    }
                }
            }
        }.awaitAll()
    }

    val audioJob = async {
        if (audioIds.isEmpty()) return@async
        audioIds.chunked(50).map { chunk ->
            async {
                suspendRunCatching {
                    val dataArr = JsonArray().apply {
                        chunk.forEach { aaid ->
                            add(JsonObject().apply { addProperty("entity_id", aaid) })
                        }
                    }
                    val body = JsonObject().apply {
                        add("data", dataArr)
                        addProperty("fields", "base,album_info,tags")
                    }
                    val resp = transport.callAdvanced(
                        path = "/kmr/v2/audio",
                        method = "POST",
                        session = session,
                        body = body,
                        headers = mapOf(
                            "x-router" to "openapi.kugou.com",
                            "KG-TID" to "238"
                        ),
                        sign = true,
                        includeDefaultParams = true
                    )
                    val arr = resp.data.arr("data") ?: resp.body.arr("data")
                    arr?.filter { it.isJsonObject }?.map { it.asJsonObject }?.forEach { item ->
                        val baseObj = item.obj("base") ?: item
                        val albObj = item.obj("album_info")
                        val aaid = baseObj.longVal("album_audio_id")
                            ?: item.longVal("album_audio_id")
                            ?: item.longVal("entity_id")
                            ?: 0L
                        val lang = (baseObj.text("language")
                            ?: albObj?.text("language")
                            ?: item.text("language")
                            ?: "").trim()
                        val tags = mutableListOf<String>()
                        val rawTagsEl = item.get("tags") ?: baseObj.get("tags")
                        if (rawTagsEl != null) {
                            when {
                                rawTagsEl.isJsonArray -> rawTagsEl.asJsonArray.forEach { el ->
                                    when {
                                        el.isJsonPrimitive -> el.asString.trim().takeIf { it.isNotBlank() }?.let(tags::add)
                                        el.isJsonObject -> {
                                            val tObj = el.asJsonObject
                                            (tObj.text("tag_name") ?: tObj.text("name") ?: tObj.text("tagname"))
                                                ?.trim()?.takeIf { it.isNotBlank() }?.let(tags::add)
                                        }
                                    }
                                }
                                rawTagsEl.isJsonObject -> {
                                    rawTagsEl.asJsonObject.entrySet().forEach { (_, v) ->
                                        if (v.isJsonPrimitive) {
                                            v.asString.trim().takeIf { it.isNotBlank() }?.let(tags::add)
                                        }
                                    }
                                }
                            }
                        }
                        if (aaid > 0L && (lang.isNotBlank() || tags.isNotEmpty())) {
                            result["aa:$aaid"] = lang to tags
                            if (lang.isNotBlank()) {
                                albumLanguageCache["aaid_$aaid"] = lang
                            }
                        }
                    }
                }
            }
        }.awaitAll()
    }

    albumJob.await()
    audioJob.await()

    // 合并每个曲目的 album 与 audio 结果
    val finalMap = LinkedHashMap<String, Pair<String, List<String>>>(songs.size)
    for (s in songs) {
        val primaryKey = s.hash.ifBlank { s.id }.trim().lowercase(Locale.ROOT)
        val fromAudio = if (s.albumAudioId > 0L) result["aa:${s.albumAudioId}"] else null
        val fromAlbum = s.albumId.trim().takeIf { it.isNotBlank() && it != "0" }?.let { result["alb:$it"] }
        val lang = fromAudio?.first?.takeIf { it.isNotBlank() } ?: fromAlbum?.first.orEmpty()
        val tags = (fromAudio?.second.orEmpty() + fromAlbum?.second.orEmpty()).distinct()
        if (lang.isNotBlank() || tags.isNotEmpty()) {
            finalMap[primaryKey] = lang to tags
        }
    }
    finalMap
}

/**
 * 概念版单卡个性推荐（对接 module/top_card_youth.js）
 * cardId: 3001=私人专属好歌, 3004=小众宝藏佳作, 3005=潮流尝鲜, 3014=喜欢这首歌的TA也喜欢
 */
suspend fun MusicApiRepository.fetchYouthSingleCardRecommend(
    cardId: Int,
    tagId: String = "",
    pageSize: Int = 30
): List<Song> {
    val session = accounts.context()?.session
    val body = json(
        "tagid" to tagId,
        "u_info" to "",
        "source_mixsong" to ""
    )
    val resp = suspendRunCatching {
        transport.callAdvanced(
            path = "/youth/v1/song/single_card_recommend",
            method = "POST",
            session = session,
            query = mapOf(
                "card_id" to cardId.toString(),
                "area_code" to "1",
                "platform" to "ios",
                "module_id" to "1",
                "ver" to "v2",
                "pagesize" to pageSize.coerceIn(10, 40).toString(),
                "clientver" to "11490"
            ),
            body = body,
            sign = true,
            includeDefaultParams = true
        ).requireSuccess()
    }.getOrNull() ?: return emptyList()
    val parsed = parseSongs(resp.data)
    return if (parsed.isNotEmpty()) parsed else parseSongs(resp.body)
}

/**
 * 概念版曲风盲盒（对接 module/top_tag_card_youth.js），用于尝鲜模式高纯度探索召回
 */
suspend fun MusicApiRepository.fetchYouthTagCardRecommend(): List<Song> {
    val session = accounts.context()?.session
    val body = json(
        "tagid" to "",
        "u_info" to "",
        "source_mixsong" to ""
    )
    val resp = suspendRunCatching {
        transport.callAdvanced(
            path = "/youth/v1/song/tag_card_recommend",
            method = "POST",
            session = session,
            query = mapOf(
                "ver" to "v2",
                "area_code" to "1",
                "platform" to "ios",
                "module_id" to "1",
                "clientver" to "11490"
            ),
            body = body,
            sign = true,
            includeDefaultParams = true
        ).requireSuccess()
    }.getOrNull() ?: return emptyList()
    val parsed = parseSongs(resp.data)
    return if (parsed.isNotEmpty()) parsed else parseSongs(resp.body)
}

suspend fun MusicApiRepository.fetchUserListeningPreference(
    expectedContext: AccountContext? = null
): UserListeningPreference? {
    val ctx = expectedContext ?: accounts.context() ?: return null
    if (!accounts.isCurrent(ctx)) return null
    val session = ctx.session
    val d = device()
    val clientTime = System.currentTimeMillis() / 1000
    val strG2 = KugouSigner.random(16)
    val pPayload = KugouSigner.gson.toJson(mapOf("key" to strG2, "clienttime" to clientTime.toString()))
    // 对齐 MakcRe/KuGouMusicApi module/user_preference.js：rsaEncrypt2 返回小写 HEX
    val p = KugouSigner.rsaPkcs1(pPayload, lite = true).lowercase(Locale.ROOT)
    val encParams = KugouSigner.encrypt(KugouSigner.gson.toJson(mapOf("token" to session.token)), temporaryKey = strG2).ciphertext
    val body = JsonObject().apply {
        addProperty("plat", 1)
        addProperty("userid", session.userId.toLongOrNull() ?: 0L)
        addProperty("p", p)
        addProperty("params", encParams)
    }
    val resp = suspendRunCatching {
        transport.callAdvanced(
            path = "/userpreferservice/v1/get_user_conf",
            session = session,
            method = "POST",
            query = mapOf(
                "appid" to KugouSigner.APP_ID.toString(),
                "clientver" to KugouSigner.CLIENT_VERSION.toString(),
                "clienttime" to clientTime.toString(),
                "mid" to d.mid,
                "dfid" to d.dfid.ifBlank { "-" },
                "uuid" to "-"
            ),
            body = body,
            headers = mapOf(
                "Content-Type" to "application/json",
                "User-Agent" to "Android15-1070-${KugouSigner.CLIENT_VERSION}-201-0-get_user_conf-wifi",
                "KG-Rec" to "1",
                "KG-RC" to "1"
            ),
            sign = true,
            includeDefaultParams = false
        )
    }.getOrNull() ?: return null
    if (!accounts.isCurrent(ctx)) return null
    if ((resp.code != null && resp.code != 0) || resp.httpCode !in 200..299) return null
    val dataObj = resp.data.obj("data") ?: resp.data
    val mode = dataObj.number("mode") ?: 0
    return UserListeningPreference(
        mode = mode.coerceIn(0, 2),
        gender = dataObj.text("gender").orEmpty(),
        age = dataObj.text("age").orEmpty(),
        langRaw = dataObj.text("lang").orEmpty(),
        styleRaw = dataObj.text("style").orEmpty(),
        songLangRaw = dataObj.text("song_lang").orEmpty(),
        inactiveSingerList = dataObj.text("inactive_singerlist").orEmpty(),
        rawJson = KugouSigner.gson.toJson(dataObj)
    )
}

suspend fun MusicApiRepository.updateUserListeningPreference(
    mode: Int? = null,
    langRaw: String? = null,
    styleRaw: String? = null,
    songLangRaw: String? = null,
    inactiveSingerList: String? = null,
    expectedContext: AccountContext? = null
): Boolean {
    val targetCtx = expectedContext ?: accounts.context() ?: throw ApiFailure(20010, "请先登录酷狗账号")
    return accounts.authenticated(targetCtx) { session ->
        val d = device()
        val clientTime = System.currentTimeMillis() / 1000
        val dataObj = JsonObject().apply {
            if (mode != null) addProperty("mode", mode.coerceIn(0, 2).toString())
            if (langRaw != null) addProperty("lang", langRaw)
            if (styleRaw != null) addProperty("style", styleRaw)
            if (songLangRaw != null) addProperty("song_lang", songLangRaw)
            if (inactiveSingerList != null) addProperty("inactive_singerlist", inactiveSingerList)
        }
        if (dataObj.size() == 0) return@authenticated false
        val strG2 = KugouSigner.random(16)
        val pPayload = KugouSigner.gson.toJson(mapOf("key" to strG2, "clienttime" to clientTime.toString()))
        // 对齐 MakcRe/KuGouMusicApi module/user_preference.js：rsaEncrypt2 返回小写 HEX
        val p = KugouSigner.rsaPkcs1(pPayload, lite = true).lowercase(Locale.ROOT)
        val encParams = KugouSigner.encrypt(KugouSigner.gson.toJson(mapOf("token" to session.token)), temporaryKey = strG2).ciphertext
        val body = JsonObject().apply {
            addProperty("plat", 1)
            addProperty("userid", session.userId.toLongOrNull() ?: 0L)
            addProperty("p", p)
            add("data", dataObj)
            addProperty("params", encParams)
        }
        val resp = transport.callAdvanced(
            path = "/userpreferservice/v1/update_user_conf",
            session = session,
            method = "POST",
            query = mapOf(
                "appid" to KugouSigner.APP_ID.toString(),
                "clientver" to KugouSigner.CLIENT_VERSION.toString(),
                "clienttime" to clientTime.toString(),
                "mid" to d.mid,
                "dfid" to d.dfid.ifBlank { "-" },
                "uuid" to "-"
            ),
            body = body,
            headers = mapOf(
                "Content-Type" to "application/json",
                "User-Agent" to "Android15-1070-${KugouSigner.CLIENT_VERSION}-201-0-update_user_conf-wifi",
                "KG-Rec" to "1",
                "KG-RC" to "1"
            ),
            sign = true,
            includeDefaultParams = false
        )
        if (resp.code == 20010 || resp.code == 20018) throw ApiFailure(resp.code, resp.errorMsg())
        resp.success
    }
}

suspend fun MusicApiRepository.fetchContentBlacklist(
    label: String = "song",
    page: Int = 1,
    pageSize: Int = 100,
    expectedContext: AccountContext? = null
): List<BlacklistEntry> {
    val targetCtx = expectedContext ?: accounts.context() ?: return emptyList()
    return accounts.authenticated(targetCtx) { session ->
        val clientTime = System.currentTimeMillis() / 1000
        val normalizedLabel = if (label == "singer") "singer" else "song"
        val source = if (normalizedLabel == "singer") 4 else 3
        val pPayload = KugouSigner.gson.toJson(mapOf("clienttime" to clientTime, "token" to session.token))
        // 严格对齐 MakcRe/KuGouMusicApi module/blacklist_list.js：cryptoRSAEncrypt 返回小写 HEX（不转大写），支持直连与网关回退
        val pLower = runCatching { KugouSigner.rsa(pPayload, useStandardKey = false).lowercase(Locale.ROOT) }
            .getOrElse { KugouSigner.rsaPkcs1(pPayload, lite = true).lowercase(Locale.ROOT) }
        val body = JsonObject().apply {
            addProperty("userid", session.userId.toLongOrNull() ?: 0L)
            addProperty("source", source)
            addProperty("label", normalizedLabel)
            addProperty("p", pLower)
            addProperty("page", page.coerceAtLeast(1))
            addProperty("pagesize", pageSize.coerceIn(1, 500))
        }
        val resp = suspendRunCatching {
            transport.call(
                path = "/v2/get_list_items",
                host = "https://relationuser.kugou.com",
                session = session,
                method = "POST",
                body = body,
                headers = mapOf(
                    "KG-TID" to "474"
                )
            )
        }.getOrElse {
            transport.call(
                path = "/v2/get_list_items",
                session = session,
                method = "POST",
                body = body,
                headers = mapOf(
                    "x-router" to "relationuser.kugou.com",
                    "KG-TID" to "474"
                )
            )
        }
        if (resp.code == 20010 || resp.code == 20018) throw ApiFailure(resp.code, resp.errorMsg())

        val arr = resp.data.arr("items")
            ?: resp.data.arr("list")
            ?: resp.data.arr("lists")
            ?: resp.body.arr("data")
        if ((resp.code != null && resp.code != 0) || resp.httpCode !in 200..299 || (!resp.success && arr == null)) {
            resp.requireSuccess()
        }

        val entries = mutableListOf<BlacklistEntry>()
        if (arr != null) {
            for (el in arr) {
                if (!el.isJsonObject) continue
                val obj = el.asJsonObject
                val rawKey = if (normalizedLabel == "singer") {
                    obj.text("singer_k") ?: obj.text("k") ?: ""
                } else {
                    obj.text("song_k") ?: obj.text("k") ?: ""
                }.trim()
                val key = if (normalizedLabel == "song") rawKey.lowercase(Locale.ROOT) else rawKey
                if (key.isBlank()) continue
                val vFieldName = if (normalizedLabel == "singer") "singer_v" else "song_v"
                val vEl = obj.get(vFieldName) ?: obj.get("v")
                val parsedV = when {
                    vEl != null && vEl.isJsonObject -> vEl.asJsonObject
                    vEl != null && vEl.isJsonPrimitive -> {
                        val s = vEl.asString.trim()
                        if (s.startsWith("{")) runCatching { JsonParser.parseString(s).asJsonObject }.getOrNull() else null
                    }
                    else -> null
                }
                val rawVText = if (vEl != null && vEl.isJsonPrimitive) vEl.asString else ""
                val name = parsedV?.text("n")?.takeIf { it.isNotBlank() } ?: rawVText.ifBlank { key }
                val mixId = parsedV?.text("m").orEmpty()
                val ts = parsedV?.longVal("t") ?: obj.longVal("t") ?: 0L
                entries.add(
                    BlacklistEntry(
                        key = key,
                        name = name,
                        label = normalizedLabel,
                        mixSongId = mixId,
                        addedAtSec = ts
                    )
                )
            }
        }
        entries.distinctBy { it.key }
    }
}

suspend fun MusicApiRepository.editContentBlacklist(
    label: String,
    key: String,
    name: String,
    mixSongId: String = "",
    isDelete: Boolean = false,
    moduleId: Int = 474,
    expectedContext: AccountContext? = null
): Boolean {
    val targetCtx = expectedContext ?: accounts.context() ?: throw ApiFailure(20010, "请先登录酷狗账号")
    return accounts.authenticated(targetCtx) { session ->
        val normalizedLabel = if (label == "singer") "singer" else "song"
        val source = if (normalizedLabel == "singer") 4 else 3
        val clientTime = System.currentTimeMillis() / 1000
        val cleanKey = if (normalizedLabel == "song") key.trim().lowercase(Locale.ROOT) else key.trim()
        if (cleanKey.isBlank()) return@authenticated false

        val vObj = JsonObject().apply {
            addProperty("n", name)
            if (normalizedLabel == "song") addProperty("m", mixSongId)
            addProperty("t", clientTime.toString())
        }
        val itemArr = JsonArray().apply {
            add(JsonObject().apply {
                addProperty("k", cleanKey)
                addProperty("v", KugouSigner.gson.toJson(vObj))
            })
        }
        val pPayload = KugouSigner.gson.toJson(mapOf("clienttime" to clientTime, "token" to session.token))
        // 严格对齐 MakcRe/KuGouMusicApi module/blacklist.js：cryptoRSAEncrypt 返回小写 HEX，支持直连与网关回退
        val pLower = runCatching { KugouSigner.rsa(pPayload, useStandardKey = false).lowercase(Locale.ROOT) }
            .getOrElse { KugouSigner.rsaPkcs1(pPayload, lite = true).lowercase(Locale.ROOT) }
        val body = JsonObject().apply {
            addProperty("userid", session.userId.toLongOrNull() ?: 0L)
            addProperty("source", source)
            addProperty("label", normalizedLabel)
            add("items", itemArr)
            addProperty("action", if (isDelete) "delete" else "add")
            addProperty("p", pLower)
        }
        val resp = suspendRunCatching {
            transport.call(
                path = "/v1/edit_list_items",
                host = "https://relationuser.kugou.com",
                session = session,
                method = "POST",
                body = body,
                headers = mapOf(
                    "KG-TID" to moduleId.toString()
                )
            )
        }.getOrElse {
            transport.call(
                path = "/v1/edit_list_items",
                session = session,
                method = "POST",
                body = body,
                headers = mapOf(
                    "x-router" to "relationuser.kugou.com",
                    "KG-TID" to moduleId.toString()
                )
            )
        }
        if (resp.code == 20010 || resp.code == 20018) throw ApiFailure(resp.code, resp.errorMsg())
        resp.success
    }
}
