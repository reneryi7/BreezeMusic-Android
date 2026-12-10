package com.concept.music.data.kugou

import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.Song
import com.concept.music.ui.viewmodel.resolveUpdatedPlaylistTrackCount
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger

class DataFetchingAccuracyRegressionTest {

    @Test
    fun collectedPlaylistPreservesTracksWhenPrivilegeLiteEnrichmentCollidesPrimaryHash() = runTest {
        val h1 = "6652a4826b402c1fd41c81dd5083d8f5"
        val h2 = "003d23483b17c454c4458951f527bccb"
        val h3 = "0df0bc22862f9ec3e74ba022aae5693e"
        val sharedFlac = "8f5df967dcbe6d23a22d9d4ea9124cab"

        val nofiltJson = """
            {
              "status": 1,
              "error_code": 0,
              "data": {
                "count": 3,
                "pagesize": 200,
                "songs": [
                  {
                    "fileid": 152,
                    "collecttime": 1700000100,
                    "mixsongid": 122522132,
                    "audio_id": 1046793442,
                    "hash": "$h1",
                    "name": "Kina、Adriana Proenza - Can We Kiss Forever?",
                    "album_id": "15099340",
                    "albuminfo": {"name": "Can We Kiss Forever?", "id": 15099340},
                    "timelen": 188000,
                    "privilege": 10
                  },
                  {
                    "fileid": 105,
                    "collecttime": 1700000200,
                    "mixsongid": 254393077,
                    "audio_id": 1046793442,
                    "hash": "$h2",
                    "name": "Kina、Adriana Proenza - Can We Kiss Forever?",
                    "album_id": "37202379",
                    "albuminfo": {"name": "Things I Wanted To Tell You", "id": 37202379},
                    "timelen": 188000,
                    "privilege": 10
                  },
                  {
                    "fileid": 43,
                    "collecttime": 1700000300,
                    "mixsongid": 270911911,
                    "audio_id": 1074341619,
                    "hash": "$h3",
                    "name": "BLVMENKIND、Sam Darton - Dream With You",
                    "album_id": "39361631",
                    "albuminfo": {"name": "Dream With You", "id": 39361631},
                    "timelen": 200000,
                    "privilege": 5
                  }
                ]
              }
            }
        """.trimIndent()

        // 模拟真实酷狗 /v2/get_res_privilege/lite：两首不同专辑、不同原始 hash 的曲目映射到同一 FLAC primaryHash
        val privLiteJson = """
            {
              "status": 1,
              "data": [
                {
                  "hash": "$h1",
                  "album_id": "15099340",
                  "album_name": "Can We Kiss Forever?",
                  "privilege": 10,
                  "relate_goods": [
                    {"hash": "$h1", "level": 2, "quality": "128", "size": 3000000, "privilege": 10},
                    {"hash": "$sharedFlac", "level": 5, "quality": "flac", "size": 21000000, "privilege": 10}
                  ]
                },
                {
                  "hash": "$h2",
                  "album_id": "37202379",
                  "album_name": "Things I Wanted To Tell You",
                  "privilege": 10,
                  "relate_goods": [
                    {"hash": "$h2", "level": 2, "quality": "128", "size": 3000000, "privilege": 10},
                    {"hash": "$sharedFlac", "level": 5, "quality": "flac", "size": 21000000, "privilege": 10}
                  ]
                },
                {
                  "hash": "$h3",
                  "album_id": "39361631",
                  "album_name": "Dream With You",
                  "privilege": 5,
                  "relate_goods": [
                    {"hash": "$h3", "level": 2, "quality": "128", "size": 3200000, "privilege": 5}
                  ]
                }
              ]
            }
        """.trimIndent()

        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse {
                return when (path) {
                    "/pubsongs/v2/get_other_list_file_nofilt" ->
                        ApiResponse(JsonParser.parseString(nofiltJson).asJsonObject)
                    else -> ApiResponse(JsonObject())
                }
            }

            override suspend fun callAdvanced(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?,
                sign: Boolean, includeDefaultParams: Boolean
            ): ApiResponse {
                return when (path) {
                    "/v2/get_res_privilege/lite" ->
                        ApiResponse(JsonParser.parseString(privLiteJson).asJsonObject)
                    else -> ApiResponse(JsonObject())
                }
            }
        }

        val store = MemoryStore()
        val accounts = AccountRepository(store, AuthRepository(transport, store), transport)
        val repo = MusicApiRepository(transport, accounts)

        val result = repo.fetchPlaylistSongsAllDetailed("collection_3_744299031_324_0")
        assertTrue(result.isComplete)
        assertEquals(3, result.reportedTotal)
        assertEquals(3, result.rawSlotCount)
        assertEquals(0, result.shieldedCount)
        assertEquals("两首不同专辑曲目即使富化后共享同一 FLAC primaryHash 也绝不能被误去重吞歌", 3, result.songs.size)
        assertEquals(listOf(152L, 105L, 43L), result.songs.map { it.fileId })
        assertEquals(listOf(1700000100L, 1700000200L, 1700000300L), result.songs.map { it.addTimeSec })
        assertEquals("Can We Kiss Forever?", result.songs[0].album)
        assertEquals("Things I Wanted To Tell You", result.songs[1].album)
        assertEquals(sharedFlac, result.songs[0].hash.lowercase())
        assertEquals(sharedFlac, result.songs[1].hash.lowercase())
        assertTrue("无版权灰歌应保留在歌单内并标记 copyrightUnavailable", result.songs[2].copyrightUnavailable)
    }

    @Test
    fun collectedPlaylistHandlesShieldEntriesServerPageCapTransientRetryAndPreservesAuthoritativeCount() = runTest {
        val page2Attempts = AtomicInteger(0)

        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse {
                if (path != "/pubsongs/v2/get_other_list_file_nofilt") return ApiResponse(JsonObject())
                val offset = query["begin_idx"]?.toIntOrNull() ?: 0
                return when (offset) {
                    0 -> ApiResponse(
                        JsonParser.parseString(
                            """
                            {
                              "status": 1,
                              "data": {
                                "count": 5,
                                "pagesize": 2,
                                "songs": [
                                  {"fileid": 11, "hash": "11111111111111111111111111111111", "name": "歌手1 - 歌曲1"},
                                  {"fileid": 999, "shield": 1}
                                ]
                              }
                            }
                            """.trimIndent()
                        ).asJsonObject
                    )
                    2 -> {
                        if (page2Attempts.incrementAndGet() == 1) {
                            // 模拟第 2 页首次遇到网关 502 瞬时抖动
                            ApiResponse(JsonObject(), httpCode = 502)
                        } else {
                            ApiResponse(
                                JsonParser.parseString(
                                    """
                                    {
                                      "status": 1,
                                      "data": {
                                        "count": 5,
                                        "pagesize": 2,
                                        "songs": [
                                          {"fileid": 12, "hash": "22222222222222222222222222222222", "name": "歌手2 - 歌曲2"},
                                          {"fileid": 13, "hash": "33333333333333333333333333333333", "name": "歌手3 - 歌曲3"}
                                        ]
                                      }
                                    }
                                    """.trimIndent()
                                ).asJsonObject
                            )
                        }
                    }
                    4 -> ApiResponse(
                        JsonParser.parseString(
                            """
                            {
                              "status": 1,
                              "data": {
                                "count": 5,
                                "pagesize": 2,
                                "songs": [
                                  {"fileid": 14, "hash": "44444444444444444444444444444444", "name": "歌手4 - 歌曲4"}
                                ]
                              }
                            }
                            """.trimIndent()
                        ).asJsonObject
                    )
                    else -> ApiResponse(JsonParser.parseString("""{"status":1,"data":{"count":5,"songs":[]}}""").asJsonObject)
                }
            }
        }

        val store = MemoryStore()
        val accounts = AccountRepository(store, AuthRepository(transport, store), transport)
        val repo = MusicApiRepository(transport, accounts)

        val result = repo.fetchPlaylistSongsAllDetailed("collection_3_50590167_50_0")
        assertTrue("第 2 页 502 瞬时抖动应自动重试成功并标记完整", result.isComplete)
        assertEquals(2, page2Attempts.get())
        assertEquals(5, result.reportedTotal)
        assertEquals(5, result.rawSlotCount)
        assertEquals(1, result.shieldedCount)
        assertEquals(listOf(11L, 12L, 13L, 14L), result.songs.map { it.fileId })

        // 验证退出歌单后收藏歌单列表数量不被 shield 占位或局部失败覆盖缩小
        val collectedPlaylist = Playlist(
            id = "collection_3_50590167_50_0",
            title = "收藏经典歌单",
            trackCount = 5,
            isCreatedByMe = false,
            isFavorite = true,
            listId = 50L
        )
        assertEquals(
            "包含 shield:1 占位槽位时应保持官方标称总数 5，避免退出后列表数字跳变",
            5,
            resolveUpdatedPlaylistTrackCount(collectedPlaylist, result, extInfo = collectedPlaylist.copy(trackCount = 5))
        )
        assertEquals(
            "分页拉取未完整（isComplete=false）时严禁用局部曲目数覆盖原总数",
            5,
            resolveUpdatedPlaylistTrackCount(
                collectedPlaylist,
                PlaylistSongsFetchResult(songs = result.songs.take(2), reportedTotal = 5, isComplete = false),
                extInfo = collectedPlaylist.copy(trackCount = 5)
            )
        )
        assertEquals(
            "当详情接口与完整曲目拉取均无屏蔽条目且一致确认作者删歌时，应同步更新为真实新总数",
            3,
            resolveUpdatedPlaylistTrackCount(
                collectedPlaylist,
                PlaylistSongsFetchResult(songs = result.songs.take(3), reportedTotal = 3, rawSlotCount = 3, shieldedCount = 0, isComplete = true),
                extInfo = collectedPlaylist.copy(trackCount = 3)
            )
        )
    }

    @Test
    fun collectedPlaylistSupplementsMissingTracksFromCloudListType1AndOwnPlaylistUsesDirectListId() = runTest {
        val cloudTypeCalls = mutableListOf<Pair<Long, Int>>()
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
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
                                  {"fileid": 201, "hash": "aaaa1111111111111111111111111111", "name": "歌手A - 曲目1"},
                                  {"fileid": 202, "hash": "bbbb2222222222222222222222222222", "name": "歌手B - 曲目2"}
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
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?,
                sign: Boolean, includeDefaultParams: Boolean
            ): ApiResponse {
                if (path == "/v4/get_list_all_file_v3") {
                    val lid = body?.longVal("listid") ?: 0L
                    val type = body?.number("type") ?: -1
                    cloudTypeCalls.add(lid to type)
                    if (lid == 88L && type == 1) {
                        return ApiResponse(
                            JsonParser.parseString(
                                """
                                {
                                  "status": 1,
                                  "data": {
                                    "list_ver": 9,
                                    "count": 3,
                                    "info": [
                                      {"fileid": 201, "hash": "aaaa1111111111111111111111111111", "name": "歌手A - 曲目1"},
                                      {"fileid": 202, "hash": "bbbb2222222222222222222222222222", "name": "歌手B - 曲目2"},
                                      {"fileid": 203, "hash": "cccc3333333333333333333333333333", "name": "歌手C - 云端补齐曲目3"}
                                    ]
                                  }
                                }
                                """.trimIndent()
                            ).asJsonObject
                        )
                    }
                    if (lid == 1001L && type == 0) {
                        return ApiResponse(
                            JsonParser.parseString(
                                """
                                {
                                  "status": 1,
                                  "data": {
                                    "list_ver": 15,
                                    "count": 1,
                                    "info": [
                                      {"fileid": 301, "hash": "dddd4444444444444444444444444444", "name": "歌手D - 自建无GID曲目"}
                                    ]
                                  }
                                }
                                """.trimIndent()
                            ).asJsonObject
                        )
                    }
                }
                return ApiResponse(JsonObject())
            }
        }

        val store = MemoryStore()
        val accounts = AccountRepository(store, AuthRepository(transport, store), transport)
        val repo = MusicApiRepository(transport, accounts)

        // 1. 收藏歌单：pubsongs 仅返 2 首而歌单标称 3 首时，自动调用 /v4/get_list_all_file_v3(type=1) 补齐第 3 首且不重复
        val collectedPl = Playlist(
            id = "collection_3_999_88_0",
            title = "收藏歌单补全测试",
            trackCount = 3,
            isCreatedByMe = false,
            isFavorite = true,
            listId = 88L,
            globalCollectionId = "collection_3_999_88_0",
            listCreateGid = "collection_3_999_88_0"
        )
        val favResult = repo.playlistSongsDetailed(collectedPl)
        assertEquals(3, favResult.songs.size)
        assertEquals(listOf(201L, 202L, 203L), favResult.songs.map { it.fileId })
        assertTrue(cloudTypeCalls.contains(88L to 1))

        // 2. 自建歌单（无 collection_3_* GID，仅含 listId=1001）：直接走 /v4/get_list_all_file_v3(type=0)
        val ownNoGidPl = Playlist(
            id = "1001",
            title = "新建自建歌单",
            trackCount = 1,
            isCreatedByMe = true,
            isFavorite = false,
            listId = 1001L
        )
        val ownResult = repo.playlistSongsDetailed(ownNoGidPl)
        assertEquals(1, ownResult.songs.size)
        assertEquals("自建无GID曲目", ownResult.songs.first().title)
        assertTrue(cloudTypeCalls.contains(1001L to 0))
    }

    @Test
    fun accountProfilePreservesValidCachedFieldsAndFallsBackToRelationUserInfo() = runTest {
        var failV3 = false
        var returnBlankFields = false
        var relationCalled = false

        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse {
                if (path.endsWith("/v3/get_my_info")) {
                    if (failV3) return ApiResponse(JsonObject(), httpCode = 503)
                    val payload = if (returnBlankFields) {
                        """{"status":1,"data":{"userid":"123","nickname":"","pic":""}}"""
                    } else {
                        """{"status":1,"data":{"userid":"123","nickname":"初始乐迷","pic":"https://imge.kugou.com/avatar_init.jpg"}}"""
                    }
                    return ApiResponse(JsonParser.parseString(payload).asJsonObject)
                }
                return ApiResponse(JsonObject())
            }

            override suspend fun callAdvanced(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?,
                sign: Boolean, includeDefaultParams: Boolean
            ): ApiResponse {
                if (path == "/v1/get_my_userinfo") {
                    relationCalled = true
                    return ApiResponse(
                        JsonParser.parseString(
                            """{"status":1,"data":{"userid":"123","nickname":"关系接口昵称","pic":"https://imge.kugou.com/avatar_rel.jpg"}}"""
                        ).asJsonObject
                    )
                }
                return ApiResponse(JsonObject())
            }
        }

        val store = MemoryStore()
        val accounts = AccountRepository(store, AuthRepository(transport, store), transport)

        // 1. 首次刷新获取真实资料
        accounts.refreshProfile(accounts.context()!!)
        assertEquals("初始乐迷", accounts.state.value.profile?.nickname)
        assertEquals("https://imge.kugou.com/avatar_init.jpg", accounts.state.value.profile?.avatarUrl)

        // 2. 扫码重新登录返回默认占位昵称与空头像时，保留既有真实资料不闪烁回退
        accounts.accept(
            LoginResult.Success(
                session = KugouSession("123", "new-qr-tok"),
                profile = AccountProfile("123", "酷狗用户", "")
            )
        )
        assertEquals("初始乐迷", accounts.state.value.profile?.nickname)
        assertEquals("https://imge.kugou.com/avatar_init.jpg", accounts.state.value.profile?.avatarUrl)

        // 3. /v3/get_my_info 返回空串字段时，不得清空既有昵称与头像
        returnBlankFields = true
        accounts.refreshProfile(accounts.context()!!)
        assertEquals("初始乐迷", accounts.state.value.profile?.nickname)
        assertEquals("https://imge.kugou.com/avatar_init.jpg", accounts.state.value.profile?.avatarUrl)

        // 4. /v3/get_my_info 两条路径均 503 时，自动回退 /v1/get_my_userinfo 成功拿到最新资料
        failV3 = true
        accounts.refreshProfile(accounts.context()!!)
        assertTrue(relationCalled)
        assertEquals("关系接口昵称", accounts.state.value.profile?.nickname)
        assertEquals("https://imge.kugou.com/avatar_rel.jpg", accounts.state.value.profile?.avatarUrl)
    }

    @Test
    fun vipSnapshotPicksActiveNonExpiredItemOverExpiredAndSupportsTopLevelVipFallback() {
        val fixedClock = Clock.fixed(Instant.parse("2026-10-10T00:00:00Z"), ZoneOffset.UTC)

        // 1. busi_vip 中过期的 dvip 排在有效的 tvip 前面时，必须选出有效且未过期的 tvip
        val mixedBusi = JsonParser.parseString(
            """
            {
              "busi_vip": [
                {"product_type": "dvip", "is_vip": 1, "vip_end_time": "2026-09-01 00:00:00"},
                {"product_type": "tvip", "is_vip": 1, "vip_end_time": "2026-12-31 23:59:59"},
                {"product_type": "svip", "is_vip": 0, "vip_end_time": "0"}
              ]
            }
            """.trimIndent()
        ).asJsonObject
        val snap1 = VipSnapshot.parse(mixedBusi, fixedClock)
        assertTrue(snap1.isVip)
        assertTrue(snap1.active("tvip"))
        assertFalse(snap1.active("svip"))

        // 2. busi_vip 为空数组但顶层明确返回 is_vip=1, vip_type=6 时，正确识别概念版/SVIP 有效
        val topLevelVip = JsonParser.parseString(
            """
            {
              "is_vip": 1,
              "vip_type": 6,
              "vip_end_time": "2027-01-01 00:00:00",
              "busi_vip": []
            }
            """.trimIndent()
        ).asJsonObject
        val snap2 = VipSnapshot.parse(topLevelVip, fixedClock)
        assertTrue(snap2.isVip)
        assertTrue(snap2.active("svip"))
        assertEquals(6, snap2.vipType)
    }

    @Test
    fun playbackAndUserAssetsAutoRefreshOn20010AndFallbackToMp3Hash128() = runTest {
        val refreshCount = AtomicInteger(0)
        val requestedHashes = mutableListOf<String>()

        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse {
                return when {
                    path.endsWith("/v5/login_by_token") -> {
                        refreshCount.incrementAndGet()
                        ApiResponse(
                            JsonParser.parseString(
                                """{"status":1,"data":{"userid":"123","token":"fresh-token","vip_token":"fresh-vip-tok"}}"""
                            ).asJsonObject
                        )
                    }
                    path == "/playhistory/v1/get_songs" -> {
                        if (session?.token == "expired-token") {
                            ApiResponse(JsonParser.parseString("""{"status":0,"error_code":20010,"error_msg":"expired"}""").asJsonObject)
                        } else {
                            ApiResponse(
                                JsonParser.parseString(
                                    """{"status":1,"data":{"songs":[{"hash":"eeee1111111111111111111111111111","name":"歌手H - 最近播放曲目"}]}}"""
                                ).asJsonObject
                            )
                        }
                    }
                    else -> ApiResponse(JsonObject())
                }
            }

            override suspend fun callAdvanced(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?,
                sign: Boolean, includeDefaultParams: Boolean
            ): ApiResponse {
                return when (path) {
                    "/v6/priv_url" -> {
                        val reqHash = body?.getAsJsonObject("resource")?.get("hash")?.asString.orEmpty().lowercase()
                        requestedHashes.add(reqHash)
                        if (session?.token == "expired-token") {
                            ApiResponse(JsonParser.parseString("""{"status":0,"error_code":20010,"error_msg":"token expired"}""").asJsonObject)
                        } else if (reqHash == "22222222222222222222222222222222") {
                            ApiResponse(
                                JsonParser.parseString(
                                    """{"status":1,"priv_status":1,"file_size":26000000,"bitrate":920,"extname":"flac","url":["https://vip.kugou.com/recovered_lossless.flac"]}"""
                                ).asJsonObject
                            )
                        } else if (reqHash == "mp333333333333333333333333333333") {
                            ApiResponse(
                                JsonParser.parseString(
                                    """{"status":1,"priv_status":1,"file_size":4100000,"bitrate":128,"extname":"mp3","url":["https://vip.kugou.com/fallback_128.mp3"]}"""
                                ).asJsonObject
                            )
                        } else {
                            ApiResponse(JsonObject())
                        }
                    }
                    "/v4/follow_list" -> {
                        if (session?.token == "expired-token") {
                            ApiResponse(JsonParser.parseString("""{"status":0,"error_code":20010,"error_msg":"expired"}""").asJsonObject)
                        } else {
                            ApiResponse(
                                JsonParser.parseString(
                                    """{"status":1,"data":{"lists":[{"singerid":"3521","nickname":"周杰伦","pic":"https://imge.kugou.com/jay.jpg"}]}}"""
                                ).asJsonObject
                            )
                        }
                    }
                    else -> ApiResponse(JsonObject())
                }
            }
        }

        val store = MemoryStore().apply {
            sessions["123"] = KugouSession("123", "expired-token")
        }
        val accounts = AccountRepository(store, AuthRepository(transport, store), transport)
        val repo = MusicApiRepository(transport, accounts)

        // 1. 播放解析遇到 20010 会话失效时自动单飞续签并成功恢复无损直链
        val losslessSong = Song(
            id = "s_vip_refresh",
            hash = "22222222222222222222222222222222",
            hashFlac = "22222222222222222222222222222222",
            title = "无损续签测试",
            artist = "歌手",
            durationMs = 240_000L,
            isLossless = true
        )
        val playRes = repo.resolvePlayback(losslessSong, AudioQuality.LOSSLESS)
        assertEquals("https://vip.kugou.com/recovered_lossless.flac", playRes.url)
        assertEquals(AudioQuality.LOSSLESS, playRes.actualQuality)
        assertEquals(1, refreshCount.get())

        // 2. 标准音质 ogg hash128 无返回时自动回退 mp3Hash128 成功起播
        val oggFallbackSong = Song(
            id = "s_mp3_fallback",
            hash = "ogg11111111111111111111111111111",
            hash128 = "ogg11111111111111111111111111111",
            mp3Hash128 = "mp333333333333333333333333333333",
            title = "标准音质回退测试",
            artist = "歌手",
            durationMs = 210_000L
        )
        val mp3Res = repo.resolvePlayback(oggFallbackSong, AudioQuality.STANDARD)
        assertEquals("https://vip.kugou.com/fallback_128.mp3", mp3Res.url)
        assertTrue(requestedHashes.contains("mp333333333333333333333333333333"))

        // 3. 最近播放与关注歌手在 token 过期后同样支持 20010 自动续签恢复
        store.saveSession(KugouSession("123", "expired-token"))
        accounts.select("123")
        val history = repo.latestListenSongs(pageSize = 20)
        assertEquals(1, history.size)
        assertEquals("最近播放曲目", history.first().title)

        store.saveSession(KugouSession("123", "expired-token"))
        accounts.select("123")
        val artists = repo.followedArtists()
        assertEquals(1, artists.size)
        assertEquals("周杰伦", artists.first().name)
    }

    @Test
    fun topSpecialPlaylistsFallsBackFromSilentOlexpIdsEmptyToStandardAndPublicCdn() = runTest {
        val hitLog = mutableListOf<String>()
        var failStandardToo = false

        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse = callAdvanced(path, session, query, body, host, method, web, headers, device, true, true)

            override suspend fun callAdvanced(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?,
                sign: Boolean, includeDefaultParams: Boolean
            ): ApiResponse {
                if (path == "/v2/special_recommend") {
                    val appId = body?.number("appid") ?: 0
                    val withSong = body?.obj("special_recommend")?.number("withsong")
                    assertEquals("精选歌单列表请求必须关闭 withsong 以减少 80%+ 载荷", 0, withSong)
                    hitLog.add("gw_$appId")
                    if (appId == 3116 || failStandardToo) {
                        // 模拟酷狗网关静默限流空回（HTTP 200 / status=1，仅含 OlexpIds 无 special_list）
                        return ApiResponse(JsonParser.parseString("""{"status":1,"errcode":0,"data":{"OlexpIds":"92,94"}}""").asJsonObject)
                    }
                    return ApiResponse(
                        JsonParser.parseString(
                            """{"status":1,"errcode":0,"data":{"total":2000,"has_next":1,"session":"s_1","special_list":[{"global_collection_id":"collection_3_10_1_0","specialname":"标准版兜底歌单","imgurl":"http://imge.kugou.com/{size}/a.jpg","play_count":8888,"songcount":40,"nickname":"官方"}]}}"""
                        ).asJsonObject
                    )
                }
                if (path == "/api/v3/tag/specialList" && host.contains("mobilecdnbj.kugou.com")) {
                    assertNull("公开 CDN 兜底绝不可携带用户会话凭证", session)
                    assertEquals("最新排序 sort=5 应映射为 mobilecdnbj sort=2", "2", query["sort"])
                    hitLog.add("cdn")
                    return ApiResponse(
                        JsonParser.parseString(
                            """{"status":1,"errcode":0,"data":{"total":600,"info":[{"specialid":12345,"global_specialid":"collection_3_20_2_0","specialname":"CDN兜底歌单","imgurl":"http://c1.kgimg.com/custom/{size}/b.jpg","playcount":6666,"username":"精选君"}]}}"""
                        ).asJsonObject
                    )
                }
                return ApiResponse(JsonObject())
            }
        }

        val store = MemoryStore()
        val accounts = AccountRepository(store, AuthRepository(transport, store), transport)
        val repo = MusicApiRepository(transport, accounts)

        // 1. 概念版 3116 静默 OlexpIds 空回 → 自动降级标准版 1005 并保留 hasMore=true (即使单页返回少于 pageSize)
        val stdPage = repo.topSpecialPlaylistsPage(categoryId = 585, sort = 1, page = 1, pageSize = 30)
        assertFalse(stdPage.failed)
        assertEquals("std", stdPage.sourceChannel)
        assertEquals(2000, stdPage.totalCount)
        assertTrue(stdPage.hasMore)
        assertEquals(listOf("collection_3_10_1_0"), stdPage.items.map { it.id })
        assertEquals(listOf("gw_3116", "gw_1005"), hitLog)

        // 2. 双网关均静默空回 → 自动降级免登录公开 CDN 且映射排序 sort=5 -> cdn sort=2
        hitLog.clear()
        failStandardToo = true
        val cdnPage = repo.topSpecialPlaylistsPage(categoryId = 585, sort = 5, page = 1, pageSize = 30)
        assertFalse(cdnPage.failed)
        assertEquals("cdn", cdnPage.sourceChannel)
        assertEquals(600, cdnPage.totalCount)
        assertTrue(cdnPage.hasMore)
        assertEquals(listOf("collection_3_20_2_0"), cdnPage.items.map { it.id })
        assertEquals(listOf("gw_3116", "gw_1005", "cdn"), hitLog)
    }
}
