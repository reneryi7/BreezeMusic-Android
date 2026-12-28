package com.concept.music.data.kugou

import com.concept.music.data.model.Playlist
import com.concept.music.data.model.Song
import com.concept.music.data.model.stripKnownAudioFileExtension
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Locale


internal suspend fun MusicApiRepository.playlistSongsImpl(
    playlist: Playlist,
    onProgress: ((List<Song>) -> Unit)? = null,
    existingTracksHint: List<Song> = emptyList()
): List<Song> = playlistSongsDetailedImpl(playlist, onProgress, existingTracksHint).songs

internal suspend fun MusicApiRepository.playlistSongsDetailedImpl(
    playlist: Playlist,
    onProgress: ((List<Song>) -> Unit)? = null,
    existingTracksHint: List<Song> = emptyList()
): PlaylistSongsFetchResult = auth { ctx ->
    if (playlist.isFavorite || !playlist.isCreatedByMe) {
        cacheCollectedPlaylistMeta(playlist)
    }
    val collectionId = if (playlist.isFavorite && playlist.listCreateGid.startsWith("collection_", ignoreCase = true)) {
        playlist.listCreateGid
    } else {
        playlist.globalCollectionId.ifBlank { playlist.listCreateGid.ifBlank { playlist.id } }
    }

    // 1. 当前用户自建或「我喜欢」歌单：只要拥有有效 listId 即优先直连私有云 /v4/get_list_all_file_v3(type=0)，
    //    即使该歌单尚未返回 collection_3_* GID（如新建空歌单或仅含 listId 的云端记录）也能实时精准同步。
    if (playlist.isCreatedByMe || playlist.isLiked) {
        val ownListId = playlist.resolveEffectiveListId()
        if (ownListId > 0L) {
            val cloudRes = suspendRunCatching {
                fetchCloudPlaylistTracksDetailed(
                    listId = ownListId,
                    type = 0,
                    sessionOverride = ctx.session,
                    onProgress = onProgress,
                    existingTracksHint = existingTracksHint
                )
            }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrNull()
            if (cloudRes != null && cloudRes.songs.isNotEmpty()) {
                if (playlist.isLiked || playlist.title.contains("喜欢")) {
                    recordUserTasteSeeds(cloudRes.songs.take(80))
                }
                return@auth PlaylistSongsFetchResult(
                    songs = cloudRes.songs,
                    reportedTotal = cloudRes.reportedTotal,
                    rawSlotCount = cloudRes.rawSlotCount,
                    shieldedCount = cloudRes.shieldedCount,
                    isComplete = cloudRes.isComplete,
                    listVersion = cloudRes.listVer
                )
            }
            // 若自建歌单确实无 collection_* GID，绝不可将本地 listId 误作公开 specialid 请求 CDN
            if (!collectionId.startsWith("collection_", ignoreCase = true)) {
                return@auth PlaylistSongsFetchResult(
                    songs = emptyList(),
                    reportedTotal = cloudRes?.reportedTotal ?: 0,
                    rawSlotCount = cloudRes?.rawSlotCount ?: 0,
                    shieldedCount = cloudRes?.shieldedCount ?: 0,
                    isComplete = cloudRes?.isComplete ?: true,
                    listVersion = cloudRes?.listVer ?: 0L
                )
            }
        }
    }

    var result = fetchPlaylistSongsAllDetailedImpl(
        collectionId = collectionId,
        session = ctx.session,
        onProgress = onProgress,
        specialIdHint = playlist.specialId,
        existingTracksHint = existingTracksHint
    )

    // 2. 收藏歌单（isFavorite && listId > 0）：若公共 pubsongs 返回为空、分页不完整、或扣除已识别下架/屏蔽槽位后仍少于歌单标称总数，
    //    主动补查云歌单权威接口 /v4/get_list_all_file_v3(listid, type=1) 补齐缺失曲目，绝不丢歌；
    //    若已完整覆盖标称总槽位（songs.size + shieldedCount >= trackCount 或 rawSlotCount >= trackCount），则跳过重复双倍全量拉取。
    val accountedTrackSlots = maxOf(result.songs.size + result.shieldedCount, result.rawSlotCount)
    val needsCloudSupplement = playlist.isFavorite &&
        !playlist.isCreatedByMe &&
        playlist.listId > 0L &&
        (result.songs.isEmpty() || !result.isComplete || (playlist.trackCount > 0 && accountedTrackSlots < playlist.trackCount))
    if (needsCloudSupplement) {
        val cloudFav = suspendRunCatching {
            fetchCloudPlaylistTracksDetailed(
                listId = playlist.listId,
                type = 1,
                sessionOverride = ctx.session,
                onProgress = if (result.songs.isEmpty()) onProgress else null,
                existingTracksHint = existingTracksHint.ifEmpty { result.songs }
            )
        }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrNull()
        if (cloudFav != null && cloudFav.songs.isNotEmpty()) {
            if (result.songs.isEmpty()) {
                result = PlaylistSongsFetchResult(
                    songs = cloudFav.songs,
                    reportedTotal = maxOf(cloudFav.reportedTotal, result.reportedTotal),
                    rawSlotCount = maxOf(cloudFav.rawSlotCount, result.rawSlotCount),
                    shieldedCount = cloudFav.shieldedCount,
                    isComplete = cloudFav.isComplete,
                    listVersion = cloudFav.listVer
                )
            } else {
                val existingFileIds = HashSet<Long>(result.songs.size * 2)
                val existingMixIds = HashSet<Long>(result.songs.size * 2)
                val existingHashes = HashSet<String>(result.songs.size * 2)
                for (s in result.songs) {
                    if (s.fileId > 0L) existingFileIds.add(s.fileId)
                    if (s.albumAudioId > 0L) existingMixIds.add(s.albumAudioId)
                    if (s.hash.isNotBlank()) existingHashes.add(s.hash.lowercase(Locale.ROOT))
                    if (s.hash128.isNotBlank()) existingHashes.add(s.hash128.lowercase(Locale.ROOT))
                }
                val missingFromCloud = cloudFav.songs.filter { c ->
                    val fidHit = c.fileId > 0L && c.fileId in existingFileIds
                    val mixHit = c.albumAudioId > 0L && c.albumAudioId in existingMixIds
                    val hashHit = (c.hash.isNotBlank() && c.hash.lowercase(Locale.ROOT) in existingHashes) ||
                        (c.hash128.isNotBlank() && c.hash128.lowercase(Locale.ROOT) in existingHashes)
                    !fidHit && !mixHit && !hashHit
                }
                if (missingFromCloud.isNotEmpty()) {
                    val mergedSongs = result.songs + missingFromCloud
                    onProgress?.invoke(mergedSongs)
                    result = result.copy(
                        songs = mergedSongs,
                        reportedTotal = maxOf(result.reportedTotal, cloudFav.reportedTotal),
                        isComplete = result.isComplete || cloudFav.isComplete
                    )
                }
            }
        }
    }

    if (playlist.isLiked || playlist.title.contains("喜欢")) {
        recordUserTasteSeeds(result.songs.take(80))
    }
    result
}

private data class RawPlaylistPage(
    val songs: List<Song>,
    val originMetas: List<PlaylistTrackOriginMeta>,
    val rawSlotCount: Int,
    val shieldedCount: Int,
    val reportedTotal: Int,
    val reportedPageSize: Int,
    val failed: Boolean = false
)

internal suspend fun MusicApiRepository.fetchPlaylistSongsAllImpl(
    collectionId: String,
    session: KugouSession? = accounts.context()?.session,
    onProgress: ((List<Song>) -> Unit)? = null,
    specialIdHint: String = "",
    maxPages: Int = 100,
    existingTracksHint: List<Song> = emptyList()
): List<Song> = fetchPlaylistSongsAllDetailedImpl(
    collectionId = collectionId,
    session = session,
    onProgress = onProgress,
    specialIdHint = specialIdHint,
    maxPages = maxPages,
    existingTracksHint = existingTracksHint
).songs

internal suspend fun MusicApiRepository.fetchPlaylistSongsAllDetailedImpl(
    collectionId: String,
    session: KugouSession? = accounts.context()?.session,
    onProgress: ((List<Song>) -> Unit)? = null,
    specialIdHint: String = "",
    maxPages: Int = 100,
    existingTracksHint: List<Song> = emptyList()
): PlaylistSongsFetchResult {
    if (collectionId.isBlank()) return PlaylistSongsFetchResult()
    val reuseIndex = PlaylistTrackReuseIndex.fromTracks(existingTracksHint)

    // 若传入的是纯数字 specialid，先尝试通过 playlistInfo 解析其 global_collection_id
    var effectiveGid = decodeGcidIfNeeded(collectionId.trim())
    if (effectiveGid.all { it.isDigit() }) {
        val resolvedGid = suspendRunCatching { playlistInfo(effectiveGid)?.globalCollectionId }.getOrNull()
        if (!resolvedGid.isNullOrBlank()) {
            effectiveGid = decodeGcidIfNeeded(resolvedGid)
        }
    }

    // 若该歌单是当前登录用户自建私有歌单（collection_3_{uid}_{listid}_...），优先走权威云端 /v4/get_list_all_file_v3：
    // 1. 实时反映刚保存的自定义排序与曲目增删（绕过公共 pubsongs CDN 缓存延迟）；
    // 2. 每首歌曲直接携带真实 fileId，支持页内无缝拖拽重排。
    if (session != null && effectiveGid.startsWith("collection_3_", ignoreCase = true)) {
        val parts = effectiveGid.split("_")
        val ownerUid = parts.getOrNull(2)?.trim().orEmpty()
        val embeddedListId = parts.getOrNull(3)?.trim()?.toLongOrNull() ?: 0L
        if (ownerUid == session.userId && embeddedListId > 0L) {
            val cloudDetailed = suspendRunCatching {
                fetchCloudPlaylistTracksDetailed(
                    listId = embeddedListId,
                    type = 0,
                    sessionOverride = session,
                    onProgress = onProgress,
                    existingTracksHint = existingTracksHint
                )
            }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrNull()
            if (cloudDetailed != null && cloudDetailed.songs.isNotEmpty()) {
                return PlaylistSongsFetchResult(
                    songs = cloudDetailed.songs,
                    reportedTotal = cloudDetailed.reportedTotal,
                    rawSlotCount = cloudDetailed.rawSlotCount,
                    shieldedCount = cloudDetailed.shieldedCount,
                    isComplete = cloudDetailed.isComplete,
                    listVersion = cloudDetailed.listVer
                )
            }
        }
    }

    fun captureOriginMetas(songs: List<Song>): List<PlaylistTrackOriginMeta> =
        songs.map { s ->
            PlaylistTrackOriginMeta(
                fileId = s.fileId,
                mixSongId = s.albumAudioId,
                rawHash = s.hash128.ifBlank { s.hash },
                addTimeSec = s.addTimeSec,
                cloudSortOrder = s.cloudSortOrder
            )
        }

    fun restoreOriginMeta(song: Song, meta: PlaylistTrackOriginMeta?): Song {
        if (meta == null) return song
        return song.copy(
            fileId = if (meta.fileId > 0L) meta.fileId else song.fileId,
            addTimeSec = if (meta.addTimeSec > 0L) meta.addTimeSec else song.addTimeSec,
            cloudSortOrder = if (meta.cloudSortOrder > 0L) meta.cloudSortOrder else song.cloudSortOrder
        )
    }

    fun parseRawPageResponse(response: ApiResponse): RawPlaylistPage {
        val dataObj = response.data.obj("data") ?: response.data
        val total = dataObj.number("total") ?: dataObj.number("count")
            ?: response.data.number("total") ?: response.data.number("count") ?: 0
        val respPageSize = dataObj.number("pagesize") ?: response.data.number("pagesize") ?: 0
        val rawArr = dataObj.arr("songs")
            ?: dataObj.arr("info")
            ?: dataObj.arr("list")
            ?: dataObj.arr("lists")
            ?: response.data.arr("songs")
            ?: response.data.arr("info")
        if (rawArr != null) {
            var shielded = 0
            val parsedList = ArrayList<Song>(rawArr.size())
            for (el in rawArr) {
                val obj = el.asSafeJsonObject() ?: continue
                if (isShieldedPlaylistEntry(obj)) {
                    shielded++
                    continue
                }
                val parsed = parseSong(obj)
                if ((parsed.hash.isNotBlank() || parsed.id.isNotBlank()) && parsed.title != "未知歌曲") {
                    parsedList.add(parsed)
                }
            }
            return RawPlaylistPage(
                songs = parsedList,
                originMetas = captureOriginMetas(parsedList),
                rawSlotCount = rawArr.size(),
                shieldedCount = shielded,
                reportedTotal = total,
                reportedPageSize = respPageSize,
                failed = false
            )
        }
        val fallbackParsed = parseSongs(response.data)
        return RawPlaylistPage(
            songs = fallbackParsed,
            originMetas = captureOriginMetas(fallbackParsed),
            rawSlotCount = fallbackParsed.size,
            shieldedCount = 0,
            reportedTotal = total,
            reportedPageSize = respPageSize,
            failed = false
        )
    }

    val allSongs = mutableListOf<Song>()
    val seenKeys = mutableSetOf<String>()
    val pageSize = 200
    var pageCount: Int
    var expectedTotal = 0
    var consumedRawSlots = 0
    var totalShielded = 0
    var anyPageFailed = false
    val pageLimit = maxPages.coerceIn(1, 100)

    suspend fun fetchRawPlaylistPage(offset: Int): RawPlaylistPage {
        var sawTransientFailure = false
        for (attempt in 0..2) {
            currentCoroutineContext().ensureActive()
            val callRes = suspendRunCatching {
                transport.call(
                    "/pubsongs/v2/get_other_list_file_nofilt",
                    session,
                    query = mapOf(
                        "area_code" to "1",
                        "begin_idx" to offset.toString(),
                        "plat" to "1",
                        "type" to "1",
                        "mode" to "1",
                        "personal_switch" to "1",
                        "pagesize" to pageSize.toString(),
                        "global_collection_id" to effectiveGid
                    ),
                    idempotent = true
                )
            }
            val ex = callRes.exceptionOrNull()
            val resp = callRes.getOrNull()
            if (resp != null && resp.success) {
                return parseRawPageResponse(resp)
            }
            val isTransient = ex != null ||
                resp == null ||
                resp.httpCode in setOf(408, 429, 500, 502, 503, 504) ||
                (resp.httpCode in 200..299 && resp.body.entrySet().isEmpty())
            if (!isTransient) {
                return RawPlaylistPage(
                    songs = emptyList(),
                    originMetas = emptyList(),
                    rawSlotCount = 0,
                    shieldedCount = 0,
                    reportedTotal = 0,
                    reportedPageSize = 0,
                    failed = false
                )
            }
            sawTransientFailure = true
            if (attempt < 2) {
                delay(if (attempt == 0) 200L else 500L)
            }
        }
        return RawPlaylistPage(
            songs = emptyList(),
            originMetas = emptyList(),
            rawSlotCount = 0,
            shieldedCount = 0,
            reportedTotal = 0,
            reportedPageSize = 0,
            failed = sawTransientFailure
        )
    }

    // 第 1 页先行拉取：1 次 RTT 立即吐出首屏 200 首并拿到 expectedTotal 与真实原始槽位数 rawSlotCount
    val firstPage = fetchRawPlaylistPage(0)
    if (firstPage.failed) {
        anyPageFailed = true
    }
    if (firstPage.rawSlotCount > 0 || firstPage.songs.isNotEmpty()) {
        val rawFirst = firstPage.songs
        expectedTotal = firstPage.reportedTotal
        consumedRawSlots = firstPage.rawSlotCount
        totalShielded = firstPage.shieldedCount
        if (onProgress != null && rawFirst.isNotEmpty()) {
            val previewFirstPage = rawFirst.distinctBy { playlistTrackDedupKey(it) }
            if (previewFirstPage.isNotEmpty()) {
                onProgress.invoke(previewFirstPage)
            }
        }
        val enrichedFirst = if (rawFirst.isNotEmpty()) {
            suspendRunCatching { enrichPlaylistPageIncremental(rawFirst, reuseIndex) }.getOrDefault(rawFirst)
        } else emptyList()
        var addedFirst = 0
        enrichedFirst.forEachIndexed { idx, song ->
            val meta = firstPage.originMetas.getOrNull(idx)
            val restored = restoreOriginMeta(song, meta)
            val key = playlistTrackDedupKey(
                song = restored,
                origFileId = meta?.fileId ?: restored.fileId,
                origMixSongId = meta?.mixSongId ?: restored.albumAudioId,
                origRawHash = meta?.rawHash ?: restored.hash128.ifBlank { restored.hash }
            )
            if (key.isNotBlank() && seenKeys.add(key)) {
                allSongs.add(restored)
                addedFirst++
            }
        }
        pageCount = 1
        if (addedFirst > 0) {
            onProgress?.invoke(allSongs.toList())
        }

        // 酷狗 /pubsongs/v2/get_other_list_file_nofilt 的 begin_idx 为窗口槽位偏移：
        // 仅当服务端显式返回小于请求值的 pagesize（服务端硬限流封顶）时收窄步长；
        // 当某页因服务端内部过滤少返回几首（如请求 200 返回 198）时，下一页仍应从 200 起始，严禁错位到 198。
        val effectiveStep = if (firstPage.reportedPageSize in 1 until pageSize) {
            firstPage.reportedPageSize
        } else {
            pageSize
        }
        val needMorePages = pageCount < pageLimit && when {
            expectedTotal > 0 -> effectiveStep < expectedTotal && firstPage.rawSlotCount > 0
            else -> firstPage.rawSlotCount >= effectiveStep || rawFirst.size >= 30
        }

        if (needMorePages && expectedTotal > effectiveStep) {
            // 已知总曲目数：按真实窗口步长 effectiveStep 生成全部剩余偏移量，每组 3 页有界并行拉取 + 并行补全音质元数据；
            // 单页网络抖动（重试后仍失败）仅标记 isComplete=false，绝不提前中断后续全部有效分页！
            val remainingOffsets = mutableListOf<Int>()
            var nextOff = effectiveStep
            var plannedPages = 1
            while (nextOff < expectedTotal && plannedPages < pageLimit) {
                remainingOffsets.add(nextOff)
                nextOff += effectiveStep
                plannedPages++
            }
            for (offsetGroup in remainingOffsets.chunked(3)) {
                currentCoroutineContext().ensureActive()
                val pageResults = coroutineScope {
                    offsetGroup.map { offset ->
                        async {
                            val page = fetchRawPlaylistPage(offset)
                            if (page.songs.isEmpty()) {
                                page to emptyList<Song>()
                            } else {
                                val enriched = suspendRunCatching { enrichPlaylistPageIncremental(page.songs, reuseIndex) }
                                    .getOrDefault(page.songs)
                                page to enriched
                            }
                        }
                    }.map { it.await() }
                }
                var addedGroup = 0
                var hitTrueEof = false
                for ((page, enrichedBatch) in pageResults) {
                    if (page.failed) {
                        anyPageFailed = true
                        continue
                    }
                    if (page.reportedTotal > expectedTotal) {
                        expectedTotal = page.reportedTotal
                    }
                    if (page.rawSlotCount == 0 && page.songs.isEmpty()) {
                        hitTrueEof = true
                        continue
                    }
                    consumedRawSlots += page.rawSlotCount
                    totalShielded += page.shieldedCount
                    enrichedBatch.forEachIndexed { idx, song ->
                        val meta = page.originMetas.getOrNull(idx)
                        val restored = restoreOriginMeta(song, meta)
                        val key = playlistTrackDedupKey(
                            song = restored,
                            origFileId = meta?.fileId ?: restored.fileId,
                            origMixSongId = meta?.mixSongId ?: restored.albumAudioId,
                            origRawHash = meta?.rawHash ?: restored.hash128.ifBlank { restored.hash }
                        )
                        if (key.isNotBlank() && seenKeys.add(key)) {
                            allSongs.add(restored)
                            addedGroup++
                        }
                    }
                }
                if (addedGroup > 0) {
                    onProgress?.invoke(allSongs.toList())
                }
                if (hitTrueEof && !anyPageFailed) break
            }
        } else if (needMorePages) {
            // 未知总数时按窗口步长顺序翻页，直到服务端返回真实空页
            var beginIdx = effectiveStep
            while (pageCount < pageLimit) {
                currentCoroutineContext().ensureActive()
                val page = fetchRawPlaylistPage(beginIdx)
                if (page.failed) {
                    anyPageFailed = true
                    break
                }
                if (page.rawSlotCount == 0 && page.songs.isEmpty()) break
                if (expectedTotal <= 0 && page.reportedTotal > 0) expectedTotal = page.reportedTotal
                consumedRawSlots += page.rawSlotCount
                totalShielded += page.shieldedCount
                val batch = if (page.songs.isNotEmpty()) {
                    suspendRunCatching { enrichPlaylistPageIncremental(page.songs, reuseIndex) }.getOrDefault(page.songs)
                } else emptyList()
                var addedInBatch = 0
                batch.forEachIndexed { idx, song ->
                    val meta = page.originMetas.getOrNull(idx)
                    val restored = restoreOriginMeta(song, meta)
                    val key = playlistTrackDedupKey(
                        song = restored,
                        origFileId = meta?.fileId ?: restored.fileId,
                        origMixSongId = meta?.mixSongId ?: restored.albumAudioId,
                        origRawHash = meta?.rawHash ?: restored.hash128.ifBlank { restored.hash }
                    )
                    if (key.isNotBlank() && seenKeys.add(key)) {
                        allSongs.add(restored)
                        addedInBatch++
                    }
                }
                pageCount++
                beginIdx += if (page.reportedPageSize in 1 until pageSize) page.reportedPageSize else effectiveStep
                if (addedInBatch > 0) {
                    onProgress?.invoke(allSongs.toList())
                }
                if (expectedTotal > 0 && beginIdx >= expectedTotal) break
                if (expectedTotal <= 0 && addedInBatch == 0 && page.shieldedCount == 0) break
                if (expectedTotal <= 0 && page.rawSlotCount < 30) break
            }
        }
    }
    if (allSongs.isNotEmpty()) {
        return PlaylistSongsFetchResult(
            songs = allSongs,
            reportedTotal = expectedTotal,
            rawSlotCount = consumedRawSlots,
            shieldedCount = totalShielded,
            isComplete = !anyPageFailed
        )
    }

    // 备用 1：/v4/get_other_list_file 网关多页拉取
    val v4Songs = mutableListOf<Song>()
    val v4Seen = mutableSetOf<String>()
    var v4ExpectedTotal = 0
    for (page in 1..pageLimit) {
        currentCoroutineContext().ensureActive()
        val pagePair = suspendRunCatching {
            val response = transport.callAdvanced(
                path = "/v4/get_other_list_file",
                session = session,
                query = mapOf(
                    "global_collection_id" to effectiveGid,
                    "page" to page.toString(),
                    "pagesize" to "100",
                    "is_publish" to "1"
                ),
                headers = mapOf("x-router" to "pubsongs.kugou.com"),
                sign = true,
                includeDefaultParams = true,
                idempotent = true
            ).requireSuccess()
            val dObj = response.data.obj("data") ?: response.data
            val total = dObj.number("total") ?: dObj.number("count") ?: 0
            parseSongs(response.data) to total
        }.getOrNull() ?: break
        val rawBatch = pagePair.first
        if (pagePair.second > v4ExpectedTotal) v4ExpectedTotal = pagePair.second
        if (rawBatch.isEmpty()) break
        val metas = captureOriginMetas(rawBatch)
        val batch = suspendRunCatching { enrichPlaylistPageIncremental(rawBatch, reuseIndex) }.getOrDefault(rawBatch)
        var added = 0
        batch.forEachIndexed { idx, s ->
            val meta = metas.getOrNull(idx)
            val restored = restoreOriginMeta(s, meta)
            val key = playlistTrackDedupKey(
                song = restored,
                origFileId = meta?.fileId ?: restored.fileId,
                origMixSongId = meta?.mixSongId ?: restored.albumAudioId,
                origRawHash = meta?.rawHash ?: restored.hash128.ifBlank { restored.hash }
            )
            if (key.isNotBlank() && v4Seen.add(key)) {
                v4Songs.add(restored)
                added++
            }
        }
        if (added > 0) {
            onProgress?.invoke(v4Songs.toList())
        }
        if (added == 0 || (v4ExpectedTotal > 0 && v4Songs.size >= v4ExpectedTotal) || rawBatch.size < 20) break
    }
    if (v4Songs.isNotEmpty()) {
        return PlaylistSongsFetchResult(
            songs = v4Songs,
            reportedTotal = v4ExpectedTotal,
            rawSlotCount = v4Songs.size,
            shieldedCount = 0,
            isComplete = true
        )
    }

    // 备用 2：提取真实 specialid（优先从缓存或 /v3/get_list_info 反查，切勿将 collection_3_uid_279_0 中的 279 误当成 specialid）走 CDN 歌单曲目接口 (/api/v3/special/song) 多页拉取
    val numericSpecialId = specialIdHint.trim().takeIf { Playlist.isPositiveNumericId(it) }
        ?: collectionId.trim().takeIf { Playlist.isPositiveNumericId(it) }
        ?: peekCollectedPlaylistMetaById(collectionId)?.specialId?.trim()?.takeIf { Playlist.isPositiveNumericId(it) }
        ?: peekCollectedPlaylistMetaById(effectiveGid)?.specialId?.trim()?.takeIf { Playlist.isPositiveNumericId(it) }
        ?: suspendRunCatching { playlistInfo(effectiveGid)?.specialId?.trim() }.getOrNull()?.takeIf { Playlist.isPositiveNumericId(it) }
        ?: Playlist.extractLegacySpecialIdFromGid(effectiveGid)
    if (!numericSpecialId.isNullOrBlank()) {
        val cdnSongs = mutableListOf<Song>()
        val cdnSeen = mutableSetOf<String>()
        var cdnExpectedTotal = 0
        for (page in 1..pageLimit) {
            currentCoroutineContext().ensureActive()
            val pagePair = suspendRunCatching {
                val response = transport.callAdvanced(
                    path = "/api/v3/special/song",
                    host = "http://mobilecdnbj.kugou.com",
                    query = mapOf(
                        "version" to "9108",
                        "specialid" to numericSpecialId,
                        "plat" to "0",
                        "pagesize" to "100",
                        "page" to page.toString(),
                        "area_code" to "1"
                    ),
                    sign = false,
                    includeDefaultParams = false
                ).requireSuccess()
                val dObj = response.data.obj("data") ?: response.data
                val total = dObj.number("total") ?: dObj.number("count") ?: 0
                parseSongs(response.data) to total
            }.getOrNull() ?: break
            val rawBatch = pagePair.first
            if (pagePair.second > cdnExpectedTotal) cdnExpectedTotal = pagePair.second
            if (rawBatch.isEmpty()) break
            val metas = captureOriginMetas(rawBatch)
            val batch = suspendRunCatching { enrichPlaylistPageIncremental(rawBatch, reuseIndex) }.getOrDefault(rawBatch)
            var added = 0
            batch.forEachIndexed { idx, s ->
                val meta = metas.getOrNull(idx)
                val restored = restoreOriginMeta(s, meta)
                val key = playlistTrackDedupKey(
                    song = restored,
                    origFileId = meta?.fileId ?: restored.fileId,
                    origMixSongId = meta?.mixSongId ?: restored.albumAudioId,
                    origRawHash = meta?.rawHash ?: restored.hash128.ifBlank { restored.hash }
                )
                if (key.isNotBlank() && cdnSeen.add(key)) {
                    cdnSongs.add(restored)
                    added++
                }
            }
            if (added > 0) {
                onProgress?.invoke(cdnSongs.toList())
            }
            if (added == 0 || (cdnExpectedTotal > 0 && cdnSongs.size >= cdnExpectedTotal) || rawBatch.size < 20) break
        }
        if (cdnSongs.isNotEmpty()) {
            return PlaylistSongsFetchResult(
                songs = cdnSongs,
                reportedTotal = cdnExpectedTotal,
                rawSlotCount = cdnSongs.size,
                shieldedCount = 0,
                isComplete = true
            )
        }
    }

    return PlaylistSongsFetchResult(isComplete = !anyPageFailed)
}

