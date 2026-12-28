package com.concept.music.data.kugou


import com.concept.music.readModuleSourceText
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.Song
import com.concept.music.data.repository.PlaylistSyncStamp
import com.concept.music.ui.viewmodel.PLAYLIST_SYNC_FALLBACK_FRESH_TTL_MS
import com.concept.music.ui.viewmodel.buildPlaylistSyncStamp
import com.concept.music.ui.viewmodel.shouldSkipPlaylistFullSync
import com.concept.music.ui.viewmodel.updateSyncStampAfterLocalMutation
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * GitHub Issue #7（大歌单/我喜欢流量消耗优化）专项回归测试：
 * 1. 验证歌单版本字段（listVersion / updateTimeSec）解析、FastModelTypeAdapters 持久化及同步戳编解码；
 * 2. 验证 shouldSkipPlaylistFullSync 在版本一致、曲目数变化、跨端替换、手动强刷与屏蔽槽位场景下的精确判定；
 * 3. 验证歌单同步增量元数据复用（enrichPlaylistPageIncremental）对已有缓存曲目 0 次调用 /v2/get_res_privilege/lite；
 * 4. 验证 privilegeLiteObjCache 不再写入海量 relate_goods 键，彻底消除大歌单 LRU 抖动；
 * 5. 验证 addSongToPlaylistDetailed 提取 fileId/list_ver，且缺失 fileId 删歌走轻量倒序扫描（0 次 userPlaylists、0 次 privilege_lite）；
 * 6. 校验收藏去全量同步、消除 loadMusicLibrary 双发并发与蜂窝预缓存门控源码契约。
 */
class PlaylistTrafficOptimizationTest {

    private fun resolveProjectRoot(): File {
        val current = File(".").canonicalFile
        return if (File(current, "app/src/main").exists()) current else (current.parentFile ?: current)
    }

    @Test
    fun playlistSyncStampAndPlaylistVersionSerializationRoundTrip() = runTest {
        val stamp = PlaylistSyncStamp(
            listVersion = 8842L,
            updateTimeSec = 1766380000L,
            totalVersion = 99210L,
            reportedTrackCount = 2450,
            cachedSongCount = 2448,
            isComplete = true,
            syncedAtMs = 1766380123456L
        )
        val encoded = stamp.encodeCompact()
        assertEquals(stamp, PlaylistSyncStamp.decodeCompact(encoded))
        assertNull(PlaylistSyncStamp.decodeCompact(null))
        assertNull(PlaylistSyncStamp.decodeCompact(""))
        assertNull(PlaylistSyncStamp.decodeCompact("invalid|payload"))

        // 验证 FastModelTypeAdapters.playlistAdapter 兼容新字段持久化与旧版缺省反序列化
        val playlist = Playlist(
            id = "collection_3_10086_2_0",
            title = "我喜欢",
            trackCount = 2000,
            isCreatedByMe = true,
            isLiked = true,
            listId = 2L,
            globalCollectionId = "collection_3_10086_2_0",
            totalVersion = 99210L,
            listVersion = 8842L,
            updateTimeSec = 1766380000L
        )
        val serialized = KugouSigner.gson.toJson(playlist)
        val restored = KugouSigner.gson.fromJson(serialized, Playlist::class.java)
        assertEquals(8842L, restored.listVersion)
        assertEquals(1766380000L, restored.updateTimeSec)
        assertEquals(99210L, restored.totalVersion)

        val legacyJson = """{"id":"2","title":"旧缓存歌单","trackCount":120,"isCreatedByMe":true,"listId":2}"""
        val restoredLegacy = KugouSigner.gson.fromJson(legacyJson, Playlist::class.java)
        assertEquals(0L, restoredLegacy.listVersion)
        assertEquals(0L, restoredLegacy.updateTimeSec)

        // 验证 userPlaylistsImpl 解析 /v7/get_all_list 中的 list_ver 与 update_time
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                body: JsonObject?,
                host: String,
                method: String,
                web: Boolean,
                headers: Map<String, String>,
                device: DeviceIdentity?
            ): ApiResponse {
                return if (path == "/v7/get_all_list") {
                    ApiResponse(
                        JsonParser.parseString(
                            """
                            {
                              "status": 1,
                              "data": {
                                "total_ver": 778899,
                                "info": [
                                  {
                                    "listid": 2,
                                    "name": "我喜欢",
                                    "is_def": 2,
                                    "count": 2345,
                                    "type": 0,
                                    "list_ver": 5678,
                                    "update_time": 1766381111
                                  }
                                ]
                              }
                            }
                            """.trimIndent()
                        ).asJsonObject
                    )
                } else {
                    ApiResponse(JsonObject())
                }
            }
        }
        val store = MemoryStore().apply { saveSession(KugouSession("10086", "tok")) }
        val repo = MusicApiRepository(transport, AccountRepository(store, AuthRepository(transport, store), transport))
        val playlists = repo.userPlaylists()
        assertEquals(1, playlists.size)
        assertEquals(5678L, playlists.first().listVersion)
        assertEquals(1766381111L, playlists.first().updateTimeSec)
        assertEquals(778899L, playlists.first().totalVersion)
    }

    @Test
    fun shouldSkipPlaylistFullSyncDecisionMatrix() {
        val now = 2_000_000_000L
        val cachedSongs = List(4) { idx ->
            Song(id = "s$idx", hash = "1111111111111111111111111111111$idx", title = "曲$idx", artist = "歌手")
        }
        val basePl = Playlist(
            id = "collection_3_10086_2_0",
            title = "我喜欢",
            trackCount = 5,
            isCreatedByMe = true,
            isLiked = true,
            listId = 2L,
            totalVersion = 900L,
            listVersion = 42L,
            updateTimeSec = 1700000000L
        )
        // 含 1 首屏蔽曲目（标称 5 首，实际可见 4 首，完整拉取）
        val completeStamp = buildPlaylistSyncStamp(
            playlist = basePl,
            fetchedResult = PlaylistSongsFetchResult(
                songs = cachedSongs,
                reportedTotal = 5,
                rawSlotCount = 5,
                shieldedCount = 1,
                isComplete = true,
                listVersion = 42L
            ),
            nowMs = now - 86_400_000L // 即使已过 24 小时
        )
        assertEquals(5, completeStamp.reportedTrackCount)
        assertEquals(4, completeStamp.cachedSongCount)
        assertEquals(42L, completeStamp.listVersion)

        // 1. 版本号与标称曲目数完全一致 -> 跨天也 0 流量跳过
        assertTrue(
            "listVersion 与 trackCount 未变化时应直接跳过全量重拉",
            shouldSkipPlaylistFullSync(basePl, cachedSongs, completeStamp, forceRefresh = false, nowMs = now)
        )
        // 2. 用户手动下拉强刷 -> 必须回源
        assertFalse(
            "手动 forceRefresh=true 绝不可跳过",
            shouldSkipPlaylistFullSync(basePl, cachedSongs, completeStamp, forceRefresh = true, nowMs = now)
        )
        // 3. 上次分页拉取未完整 -> 必须回源修复
        assertFalse(
            "未完整快照必须回源修复",
            shouldSkipPlaylistFullSync(basePl, cachedSongs, completeStamp.copy(isComplete = false), forceRefresh = false, nowMs = now)
        )
        // 4. 远端增删歌曲导致 trackCount 变化 -> 必须回源
        assertFalse(
            "trackCount 变化必须立刻回源",
            shouldSkipPlaylistFullSync(basePl.copy(trackCount = 6), cachedSongs, completeStamp, forceRefresh = false, nowMs = now)
        )
        // 5. 远端一增一删（trackCount 不变但 listVersion 变化）-> 必须回源
        assertFalse(
            "listVersion 变化即使 trackCount 不变也必须回源",
            shouldSkipPlaylistFullSync(basePl.copy(listVersion = 43L), cachedSongs, completeStamp, forceRefresh = false, nowMs = now)
        )
        // 6. 无 listVersion 但 updateTimeSec 一致/变化
        val noVerPl = basePl.copy(listVersion = 0L)
        val noVerStamp = completeStamp.copy(listVersion = 0L)
        assertTrue(shouldSkipPlaylistFullSync(noVerPl, cachedSongs, noVerStamp, forceRefresh = false, nowMs = now))
        assertFalse(shouldSkipPlaylistFullSync(noVerPl.copy(updateTimeSec = 1700000999L), cachedSongs, noVerStamp, forceRefresh = false, nowMs = now))
        // 7. 无单歌单版本但全局 totalVersion 一致 -> 跳过；若其他歌单变动使 totalVersion 变化，则在 TTL 内跳过、超 TTL 兜底回源
        val globalOnlyPl = basePl.copy(listVersion = 0L, updateTimeSec = 0L)
        val globalOnlyStamp = completeStamp.copy(listVersion = 0L, updateTimeSec = 0L, syncedAtMs = now - 60_000L)
        assertTrue(shouldSkipPlaylistFullSync(globalOnlyPl, cachedSongs, globalOnlyStamp, forceRefresh = false, nowMs = now))
        assertTrue(
            "其他歌单变动导致 totalVersion 变化但本歌单曲目数未变且在 TTL 内应跳过",
            shouldSkipPlaylistFullSync(globalOnlyPl.copy(totalVersion = 901L), cachedSongs, globalOnlyStamp, forceRefresh = false, nowMs = now)
        )
        assertFalse(
            "totalVersion 变化且超过保鲜 TTL 后应回源校对",
            shouldSkipPlaylistFullSync(
                globalOnlyPl.copy(totalVersion = 901L),
                cachedSongs,
                globalOnlyStamp.copy(syncedAtMs = now - PLAYLIST_SYNC_FALLBACK_FRESH_TTL_MS - 1_000L),
                forceRefresh = false,
                nowMs = now
            )
        )
        // 8. 本地收藏 1 首更新同步戳后，远端返回 +1 曲目数时命中跳过
        val mutatedStamp = updateSyncStampAfterLocalMutation(
            previous = completeStamp,
            newTrackCount = 6,
            newCachedSongCount = 5,
            newListVersion = 43L,
            nowMs = now
        )
        assertTrue(
            shouldSkipPlaylistFullSync(
                basePl.copy(trackCount = 6, listVersion = 43L),
                cachedSongs + cachedSongs.first().copy(id = "s_new"),
                mutatedStamp,
                forceRefresh = false,
                nowMs = now + 5_000L
            )
        )
    }

    @Test
    fun incrementalPlaylistEnrichmentReusesCachedTracksAndPreservesAlbumIsolation() = runTest {
        val h1 = "11111111111111111111111111111111"
        val h2 = "22222222222222222222222222222222"
        val h3New = "33333333333333333333333333333333"
        val sharedFlac = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val h3Flac = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

        val privRequestedHashes = mutableListOf<String>()
        val privCallCount = AtomicInteger(0)

        val transport = object : KugouTransport {
            override suspend fun call(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                body: JsonObject?,
                host: String,
                method: String,
                web: Boolean,
                headers: Map<String, String>,
                device: DeviceIdentity?
            ): ApiResponse {
                if (path == "/pubsongs/v2/get_other_list_file_nofilt") {
                    return ApiResponse(
                        JsonParser.parseString(
                            """
                            {
                              "status": 1,
                              "data": {
                                "count": 2,
                                "pagesize": 200,
                                "songs": [
                                  {"fileid": 101, "hash": "$h1", "name": "歌手A - 曲1", "album_id": "1001", "mixsongid": 5001, "timelen": 200000},
                                  {"fileid": 102, "hash": "$h2", "name": "歌手A - 曲1", "album_id": "1002", "mixsongid": 5002, "timelen": 200000}
                                ]
                              }
                            }
                            """.trimIndent()
                        ).asJsonObject
                    )
                }
                return ApiResponse(JsonObject())
            }

            override suspend fun callAdvanced(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                body: JsonObject?,
                host: String,
                method: String,
                web: Boolean,
                headers: Map<String, String>,
                device: DeviceIdentity?,
                sign: Boolean,
                includeDefaultParams: Boolean
            ): ApiResponse {
                return when (path) {
                    "/v4/get_list_all_file_v3" -> ApiResponse(
                        JsonParser.parseString(
                            """
                            {
                              "status": 1,
                              "data": {
                                "list_ver": 77,
                                "count": 3,
                                "info": [
                                  {"fileid": 101, "hash": "$h1", "name": "歌手A - 曲1.mp3", "album_id": "1001", "mixsongid": 5001, "addtime": 1700000100, "sort": 1, "timelen": 200},
                                  {"fileid": 102, "hash": "$h2", "name": "歌手A - 曲1.mp3", "album_id": "1002", "mixsongid": 5002, "addtime": 1700000200, "sort": 2, "timelen": 200},
                                  {"fileid": 103, "hash": "$h3New", "name": "歌手B - 新增曲目.mp3", "album_id": "1003", "mixsongid": 5003, "addtime": 1700000900, "sort": 0, "timelen": 215}
                                ]
                              }
                            }
                            """.trimIndent()
                        ).asJsonObject
                    )
                    "/v2/get_res_privilege/lite" -> {
                        privCallCount.incrementAndGet()
                        body?.getAsJsonArray("resource")?.forEach { el ->
                            el.asJsonObject.text("hash")?.let { privRequestedHashes.add(it.lowercase()) }
                        }
                        ApiResponse(
                            JsonParser.parseString(
                                """
                                {
                                  "status": 1,
                                  "data": [
                                    {
                                      "hash": "$h3New",
                                      "album_id": "1003",
                                      "album_name": "新专辑",
                                      "privilege": 8,
                                      "relate_goods": [
                                        {"hash": "$h3New", "level": 2, "quality": "128", "size": 3400000, "privilege": 8},
                                        {"hash": "$h3Flac", "level": 5, "quality": "flac", "size": 24000000, "privilege": 8},
                                        {"hash": "cccccccccccccccccccccccccccccccc", "level": 7, "quality": "viper_atmos", "size": 50000000, "privilege": 10},
                                        {"hash": "dddddddddddddddddddddddddddddddd", "level": 7, "quality": "viper_tape", "size": 45000000, "privilege": 10},
                                        {"hash": "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee", "level": 7, "quality": "super", "size": 60000000, "privilege": 10}
                                      ]
                                    }
                                  ]
                                }
                                """.trimIndent()
                            ).asJsonObject
                        )
                    }
                    else -> ApiResponse(JsonObject())
                }
            }
        }

        val store = MemoryStore().apply { saveSession(KugouSession("10086", "tok")) }
        val repo = MusicApiRepository(transport, AccountRepository(store, AuthRepository(transport, store), transport))

        // 本地 SWR 缓存中已有 2 首不同专辑但共享同一 FLAC hash 的已富化曲目
        val existingCached = listOf(
            Song(
                id = "5001",
                hash = sharedFlac,
                hash128 = h1,
                hashFlac = sharedFlac,
                fileSizeFlac = 21_000_000L,
                fileSizeByte = 21_000_000L,
                title = "曲1",
                artist = "歌手A",
                album = "原版单曲专辑",
                albumId = "1001",
                albumAudioId = 5001L,
                fileId = 101L,
                isLossless = true,
                quality = "flac",
                availableQualities = listOf(AudioQuality.STANDARD, AudioQuality.HIGH, AudioQuality.LOSSLESS)
            ),
            Song(
                id = "5002",
                hash = sharedFlac,
                hash128 = h2,
                hashFlac = sharedFlac,
                fileSizeFlac = 21_000_000L,
                fileSizeByte = 21_000_000L,
                title = "曲1",
                artist = "歌手A",
                album = "精选合辑专辑",
                albumId = "1002",
                albumAudioId = 5002L,
                fileId = 102L,
                isLossless = true,
                quality = "flac",
                availableQualities = listOf(AudioQuality.STANDARD, AudioQuality.HIGH, AudioQuality.LOSSLESS)
            )
        )

        val likedPl = Playlist(id = "like", title = "我喜欢", listId = 2L, isCreatedByMe = true, isLiked = true)
        val result = repo.playlistSongsDetailed(likedPl, existingTracksHint = existingCached)

        assertEquals(77L, result.listVersion)
        assertEquals(3, result.songs.size)
        assertEquals("仅应对 1 首新增曲目调用 1 次 /v2/get_res_privilege/lite", 1, privCallCount.get())
        assertEquals("不应将已缓存的 2 首旧曲目发往 privilege_lite", listOf(h3New), privRequestedHashes)

        // 验证两首不同专辑旧曲目完整保留各自独立专辑名与无损 hash，且新增曲目按官方默认排序置顶
        assertEquals("新增曲目", result.songs[0].title)
        assertEquals(h3Flac, result.songs[0].hash.lowercase())
        assertEquals("原版单曲专辑", result.songs[1].album)
        assertEquals(1L, result.songs[1].cloudSortOrder)
        assertEquals("精选合辑专辑", result.songs[2].album)
        assertEquals(2L, result.songs[2].cloudSortOrder)

        // 验证 privilegeLiteObjCache 不再写入 5 条 relate_goods 键导致缓存膨胀
        assertTrue(
            "单曲富化在全局 privilegeLiteObjCache 中至多占 1~2 槽位（不应写入全部 relate_goods）: actual=${repo.privilegeLiteObjCache.size}",
            repo.privilegeLiteObjCache.size <= 2
        )

        // 验证公共/收藏歌单路径在全部曲目均已命中本地缓存时，调用 privilege_lite 次数为 0
        privCallCount.set(0)
        privRequestedHashes.clear()
        val pubResult = repo.fetchPlaylistSongsAllDetailed(
            collectionId = "collection_3_99999_88_0",
            existingTracksHint = existingCached
        )
        assertEquals(2, pubResult.songs.size)
        assertEquals("收藏歌单全部命中本地缓存时应 0 次调用 privilege_lite", 0, privCallCount.get())
    }

    @Test
    fun addSongDetailedParsesFileIdAndRemoveWithoutFileIdUsesLightweightReverseScan() = runTest {
        val calledPaths = mutableListOf<String>()
        val scannedPages = mutableListOf<Int>()
        var deletedFileId = -1L
        val targetHash = "99999999999999999999999999999999"

        val transport = object : KugouTransport {
            override suspend fun call(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                body: JsonObject?,
                host: String,
                method: String,
                web: Boolean,
                headers: Map<String, String>,
                device: DeviceIdentity?
            ): ApiResponse {
                calledPaths.add(path)
                return when (path) {
                    "/cloudlist.service/v6/add_song" -> ApiResponse(
                        JsonParser.parseString(
                            """
                            {
                              "status": 1,
                              "data": {
                                "list_ver": 321,
                                "add_songs": [
                                  {"fileid": 778899, "hash": "$targetHash"}
                                ]
                              }
                            }
                            """.trimIndent()
                        ).asJsonObject
                    )
                    "/cloudlist.service/v4/delete_songs" -> {
                        deletedFileId = body?.getAsJsonArray("data")?.get(0)?.asJsonObject?.longVal("fileid") ?: 0L
                        ApiResponse(JsonParser.parseString("""{"status":1,"data":{}}""").asJsonObject)
                    }
                    else -> ApiResponse(JsonObject())
                }
            }

            override suspend fun callAdvanced(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                body: JsonObject?,
                host: String,
                method: String,
                web: Boolean,
                headers: Map<String, String>,
                device: DeviceIdentity?,
                sign: Boolean,
                includeDefaultParams: Boolean
            ): ApiResponse {
                calledPaths.add(path)
                if (path == "/v4/get_list_all_file_v3") {
                    val page = body?.number("page") ?: 1
                    scannedPages.add(page)
                    return when (page) {
                        1 -> ApiResponse(
                            JsonParser.parseString(
                                """
                                {
                                  "status": 1,
                                  "data": {
                                    "count": 6,
                                    "info": [
                                      {"fileid": 101, "hash": "11111111111111111111111111111111", "name": "旧歌1"},
                                      {"fileid": 102, "hash": "22222222222222222222222222222222", "name": "旧歌2"}
                                    ]
                                  }
                                }
                                """.trimIndent()
                            ).asJsonObject
                        )
                        3 -> ApiResponse(
                            JsonParser.parseString(
                                """
                                {
                                  "status": 1,
                                  "data": {
                                    "count": 6,
                                    "info": [
                                      {"fileid": 105, "hash": "55555555555555555555555555555555", "name": "旧歌5"},
                                      {"fileid": 778899, "hash": "$targetHash", "name": "刚收藏的新歌"}
                                    ]
                                  }
                                }
                                """.trimIndent()
                            ).asJsonObject
                        )
                        else -> ApiResponse(
                            JsonParser.parseString(
                                """{"status":1,"data":{"count":6,"info":[{"fileid":103,"hash":"33333333333333333333333333333333","name":"中段歌"}]}}"""
                            ).asJsonObject
                        )
                    }
                }
                return ApiResponse(JsonObject())
            }
        }

        val store = MemoryStore().apply { saveSession(KugouSession("10086", "tok")) }
        val repo = MusicApiRepository(transport, AccountRepository(store, AuthRepository(transport, store), transport))
        val targetSong = Song(id = "s_new", hash = targetHash, title = "刚收藏的新歌", artist = "测试歌手", fileId = 0L)

        // 1. 添加单曲时直接解析服务端返回的 fileid 与 list_ver
        val addRes = repo.addSongToPlaylistDetailed(2L, targetSong)
        assertTrue(addRes.success)
        assertEquals(778899L, addRes.fileId)
        assertEquals(321L, addRes.listVersion)

        // 2. 删除缺失 fileId 的曲目时：不调用 userPlaylists、不调用 privilege_lite，且探测第 1 页后直接倒序命中第 3 页并早停（跳过第 2 页）
        calledPaths.clear()
        scannedPages.clear()
        val removed = repo.removeSongFromPlaylist(2L, targetSong)
        assertTrue(removed)
        assertEquals(778899L, deletedFileId)
        assertFalse("轻量反查 fileId 不应请求 /v7/get_all_list", calledPaths.contains("/v7/get_all_list"))
        assertFalse("轻量反查 fileId 绝不可触发 /v2/get_res_privilege/lite", calledPaths.contains("/v2/get_res_privilege/lite"))
        assertEquals("应先探第 1 页获知总页数，再从末页第 3 页倒序命中并早停（跳过中间第 2 页）", listOf(1, 3), scannedPages)
    }

    @Test
    fun issue7TrafficOptimizationSourceContractsHold() {
        val root = resolveProjectRoot()

        val crudCode = File(root, "app/src/main/java/com/concept/music/ui/viewmodel/LibraryPlaylistCrudExt.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "toggleFavoriteImpl 应使用 addSongToPlaylistDetailed 回填 fileId/listVersion 并更新同步戳",
            crudCode.contains("VipManager.music.addSongToPlaylistDetailed(") &&
                crudCode.contains("updateSyncStampAfterLocalMutation(")
        )
        assertFalse(
            "toggleFavoriteImpl 严禁在每次收藏单曲后全量拉取整张「我喜欢」playlistSongs(likedPl)",
            crudCode.contains("VipManager.music.playlistSongs(likedPl)")
        )

        val libVmCode = File(root, "app/src/main/java/com/concept/music/ui/viewmodel/LibraryViewModel.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "LibraryViewModel 应在冷启/打开歌单/仅刷歌单链路中统一接入 shouldSkipPlaylistFullSync 与 existingTracksHint 增量复用",
            libVmCode.contains("shouldSkipPlaylistFullSync(") &&
                libVmCode.contains("existingTracksHint = ") &&
                libVmCode.contains("fun refreshMusicLibrary() = loadMusicLibrary(forceRefresh = true)")
        )

        val queueExtCode = File(root, "app/src/main/java/com/concept/music/ui/viewmodel/MusicPlayerQueueAndHistoryExt.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "手机/平板端蜂窝移动网络下应抑制投机性下一首预缓存流量消耗",
            queueExtCode.contains("PlaybackCoordinator.isOnMeteredCellular(")
        )
    }
}
