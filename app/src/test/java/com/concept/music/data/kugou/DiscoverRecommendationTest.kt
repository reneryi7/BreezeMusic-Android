package com.concept.music.data.kugou

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class DiscoverRecommendationTest {

    @Test
    fun newSongExpressStrictlyAuditsSevenDayWindowAndSortsByDateDescThenFirstLetterAsc() = runTest {
        val refDate = LocalDate.of(2026, 10, 17)
        // 7天有效窗口：2026-10-11 至 2026-10-17（当天往前推6天共7天）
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
            ): ApiResponse = ApiResponse(JsonObject())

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
                val page = body?.number("page") ?: 1
                if (path == "/musicadservice/container/v1/newsong_publish" && page == 1) {
                    val mockJson = """
                        {
                            "status": 1,
                            "error_code": 0,
                            "data": {
                                "list": [
                                    {
                                        "songname": "借名入局",
                                        "singername": "刘宇宁",
                                        "hash": "11111111111111111111111111111101",
                                        "audio_id": 80001,
                                        "publish_date": "2026-10-17"
                                    },
                                    {
                                        "songname": "爱上",
                                        "singername": "刘宇宁",
                                        "hash": "11111111111111111111111111111102",
                                        "audio_id": 80002,
                                        "publish_date": "2026-10-17"
                                    },
                                    {
                                        "songname": "光芒",
                                        "singername": "黄子弘凡",
                                        "hash": "11111111111111111111111111111103",
                                        "audio_id": 80003,
                                        "publish_date": "2026-10-17"
                                    },
                                    {
                                        "songname": "晴天",
                                        "singername": "歌手Q",
                                        "hash": "11111111111111111111111111111104",
                                        "audio_id": 80004,
                                        "publish_date": "2026-10-11"
                                    },
                                    {
                                        "songname": "Blue Sky",
                                        "singername": "SingerB",
                                        "hash": "11111111111111111111111111111105",
                                        "audio_id": 80005,
                                        "publish_date": "2026-10-11"
                                    },
                                    {
                                        "songname": "超期老歌_第8天前发行",
                                        "singername": "老歌手",
                                        "hash": "11111111111111111111111111111106",
                                        "audio_id": 80006,
                                        "publish_date": "2026-10-10"
                                    },
                                    {
                                        "songname": "远古歌曲_2025年发行",
                                        "singername": "老歌手2",
                                        "hash": "11111111111111111111111111111107",
                                        "audio_id": 80007,
                                        "publish_date": "2025-05-01"
                                    }
                                ]
                            }
                        }
                    """.trimIndent()
                    return ApiResponse(JsonParser.parseString(mockJson).asJsonObject)
                }
                return ApiResponse(JsonParser.parseString("""{"status":1,"data":[]}""").asJsonObject)
            }
        }

        val store = MemoryStore()
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        val songs = repo.newSongExpress("CHINESE", referenceDate = refDate)

        // 严格过滤掉 2026-10-10（往前第7天，超出近一周窗口）和 2025-05-01 的老歌，仅保留 2026-10-11 ~ 2026-10-17 共 5 首
        assertEquals(5, songs.size)
        assertTrue(songs.none { it.publishDate == "2026-10-10" || it.publishDate == "2025-05-01" })

        // 验证排序规则：1. 按发行日期降序（2026-10-17 在 2026-10-11 之前）
        // 2. 同一天 (2026-10-17) 内按首字母升序：爱上 (A) -> 光芒 (G) -> 借名入局 (J)
        // 3. 同一天 (2026-10-11) 内按首字母升序：Blue Sky (B) -> 晴天 (Q)
        assertEquals(
            listOf("爱上", "光芒", "借名入局", "Blue Sky", "晴天"),
            songs.map { it.title }
        )
    }

    @Test
    fun rankSongsResolvesLatestDailyVolIdAndRefreshesRealTime() = runTest {
        var requestedVolEndpoint = false
        var passedVolIdToRankSong = ""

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
            ): ApiResponse = ApiResponse(JsonObject())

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
                if (path == "/api/v3/rank/vol") {
                    requestedVolEndpoint = true
                    val mockVol = """
                        {
                            "status": 1,
                            "data": {
                                "info": [
                                    {"volid": 68901, "volname": "2026-10-17 期"}
                                ]
                            }
                        }
                    """.trimIndent()
                    return ApiResponse(JsonParser.parseString(mockVol).asJsonObject)
                }
                if (path == "/api/v3/rank/song") {
                    passedVolIdToRankSong = query["volid"].orEmpty()
                    val mockSongs = """
                        {
                            "status": 1,
                            "data": {
                                "info": [
                                    {
                                        "filename": "周杰伦 - 今日实时榜首",
                                        "hash": "22222222222222222222222222222201",
                                        "audio_id": 9001
                                    }
                                ]
                            }
                        }
                    """.trimIndent()
                    return ApiResponse(JsonParser.parseString(mockSongs).asJsonObject)
                }
                return ApiResponse(JsonParser.parseString("""{"status":1,"data":[]}""").asJsonObject)
            }
        }

        val store = MemoryStore()
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        val rankTracks = repo.rankSongs(6666, page = 1, pageSize = 20, enrichPrivilege = false)
        assertTrue(requestedVolEndpoint)
        assertEquals("68901", passedVolIdToRankSong)
        assertEquals(1, rankTracks.size)
        assertEquals("今日实时榜首", rankTracks[0].title)
    }

    @Test
    fun personalFmCombinesMultiEnginePersonalizedRecommendersAndNeverRepeats() = runTest {
        var batchSeq = 0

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
            ): ApiResponse = ApiResponse(JsonObject())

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
                if (path == "/v2/personal_recommend" || path == "/concepts/v1/ai/recommend_song" || path == "/singlecardrec.service/v1/single_card_recommend") {
                    val seq = synchronized(this) { ++batchSeq }
                    val songsJson = (1..12).joinToString(",") { idx ->
                        val uid = seq * 100 + idx
                        val hashHex = String.format("%032x", uid.toLong())
                        """
                        {
                            "hash": "$hashHex",
                            "songname": "个性推荐_$uid",
                            "singername": "偏好歌手_$uid",
                            "audio_id": "${90000 + uid}",
                            "album_audio_id": "${190000 + uid}"
                        }
                        """.trimIndent()
                    }
                    return ApiResponse(
                        JsonParser.parseString("""{"status": 1, "error_code": 0, "data": {"song_list": [$songsJson]}}""").asJsonObject
                    )
                }
                return ApiResponse(JsonObject())
            }
        }

        val store = MemoryStore()
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        val firstBatch = repo.personalFm(size = 20)
        val secondBatch = repo.personalFm(size = 20)

        assertEquals(20, firstBatch.size)
        assertEquals(20, secondBatch.size)
        val overlap = firstBatch.map { it.hash }.intersect(secondBatch.map { it.hash }.toSet())
        assertTrue("Personal FM refresh must return 20 brand new personalized songs", overlap.isEmpty())
    }

    @Test
    fun enrichSongsPrivilegeLiteAndParseSongStrictlyDistinguishSqLosslessFromHiRes() = runTest {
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
            ): ApiResponse = ApiResponse(JsonObject())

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
                if (path == "/v2/get_res_privilege/lite") {
                    assertFalse("privilege/lite body must NOT contain empty key or vip_type field that triggers 20010", body?.has("key") == true || body?.has("vip_type") == true)
                    assertEquals(1, body?.number("support_verify"))
                    // Song 1: Normal 16-bit SQ FLAC (26MB, 920kbps) + Viper "super" stream + unverified/26MB level=6 "high"
                    // Song 2: True 24-bit/96kHz Hi-Res Master (54MB, 2304kbps) + 16-bit SQ FLAC (27MB)
                    val mockPriv = """
                        {
                            "status": 1,
                            "data": [
                                {
                                    "hash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                                    "relate_goods": [
                                        {"hash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "level": 2, "quality": "128", "info": {"filesize": 3600000, "bitrate": 128}},
                                        {"hash": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "level": 4, "quality": "320", "info": {"filesize": 9200000, "bitrate": 320}},
                                        {"hash": "cccccccccccccccccccccccccccccccc", "level": 5, "quality": "flac", "info": {"filesize": 26500000, "bitrate": 920}},
                                        {"hash": "dddddddddddddddddddddddddddddddd", "level": 6, "quality": "high", "info": {"filesize": 26800000, "bitrate": 940}},
                                        {"hash": "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee", "level": 6, "quality": "super", "info": {"filesize": 62000000, "bitrate": 2400}}
                                    ]
                                },
                                {
                                    "hash": "11111111111111111111111111111111",
                                    "relate_goods": [
                                        {"hash": "11111111111111111111111111111111", "level": 2, "quality": "128", "info": {"filesize": 3800000, "bitrate": 128}},
                                        {"hash": "22222222222222222222222222222222", "level": 5, "quality": "flac", "info": {"filesize": 27000000, "bitrate": 950}},
                                        {"hash": "33333333333333333333333333333333", "level": 6, "quality": "high", "privilege": 10, "status": 0, "publish": 1, "is_publish": 1, "info": {"filesize": 54000000, "bitrate": 2304}}
                                    ]
                                }
                            ]
                        }
                    """.trimIndent()
                    return ApiResponse(JsonParser.parseString(mockPriv).asJsonObject)
                }
                return ApiResponse(JsonObject())
            }
        }

        val store = MemoryStore()
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        val baseSongs = listOf(
            com.concept.music.data.model.Song(
                id = "1",
                hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                hash128 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                title = "标准无损曲目",
                artist = "歌手A"
            ),
            com.concept.music.data.model.Song(
                id = "2",
                hash = "11111111111111111111111111111111",
                hash128 = "11111111111111111111111111111111",
                title = "真母带HiRes曲目",
                artist = "歌手B"
            )
        )

        val enriched = repo.enrichSongsPrivilegeLite(baseSongs)
        // Song 1 must be SQ Lossless (isLossless = true, isHiRes = false)
        assertTrue(enriched[0].isLossless)
        assertFalse("26MB 16-bit FLAC and synthetic super stream must NOT be labeled Hi-Res", enriched[0].isHiRes)

        // Song 2 must be True Hi-Res (isHiRes = true, isLossless = true)
        assertTrue(enriched[1].isHiRes)
        assertTrue(enriched[1].isLossless)
        assertEquals("33333333333333333333333333333333", enriched[1].hashHiRes)
    }

    @Test
    fun searchComplexDistinguishesSongIntentFromArtistIntentAndFiltersFakeNamesakeArtist() = runTest {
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
            ): ApiResponse = ApiResponse(JsonObject())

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
                val kw = query["keyword"].orEmpty()
                if (kw == "勋章") {
                    when (path) {
                        "/v2/search/song" -> {
                            val mockSongs = """
                                {
                                    "status": 1,
                                    "data": {
                                        "total": 6,
                                        "lists": [
                                            {"SongName": "勋章", "SingerName": "鹿晗", "AuthorId": 10086, "AlbumName": "勋章", "FileHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa1", "SQFileHash": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb1", "ResFileHash": "ccccccccccccccccccccccccccccccc1", "ResFileSize": 52000000, "ResBitrate": 2304, "Privilege": 10},
                                            {"SongName": "勋章 (Medals)(Live)", "SingerName": "鹿晗", "AuthorId": 10086, "AlbumName": "2018鹿晗RE:X巡回演唱会", "FileHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa2", "SQFileHash": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb2", "Privilege": 10},
                                            {"SongName": "勋章", "SingerName": "请叫我靓仔", "AuthorId": 99001, "FileHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa3"},
                                            {"SongName": "小枫《勋章 (0.8X版)(氛围感)》", "SingerName": "宝藏歌单挖掘姬", "AuthorId": 99002, "FileHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa4"},
                                            {"SongName": "勋章 (Live)", "SingerName": "鹿晗", "AuthorId": 10086, "FileHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa5"}
                                        ]
                                    }
                                }
                            """.trimIndent()
                            return ApiResponse(JsonParser.parseString(mockSongs).asJsonObject)
                        }
                        "/v1/search/author" -> {
                            // 模拟接口返回一个同名叫“勋章”但只有5首歌的冷门用户歌手
                            val mockAuthors = """
                                {
                                    "status": 1,
                                    "data": {
                                        "lists": [
                                            {"AuthorID": 77777, "AuthorName": "勋章", "AudioCount": 5, "AlbumCount": 0}
                                        ]
                                    }
                                }
                            """.trimIndent()
                            return ApiResponse(JsonParser.parseString(mockAuthors).asJsonObject)
                        }
                        "/v1/search/special" -> {
                            val mockPlaylists = """
                                {
                                    "status": 1,
                                    "data": {
                                        "lists": [
                                            {"specialid": 12345, "specialname": "无关歌单测试", "song_count": 30}
                                        ]
                                    }
                                }
                            """.trimIndent()
                            return ApiResponse(JsonParser.parseString(mockPlaylists).asJsonObject)
                        }
                    }
                }
                if (kw == "鹿晗") {
                    when (path) {
                        "/v2/search/song" -> {
                            val mockSongs = """
                                {
                                    "status": 1,
                                    "data": {
                                        "total": 4,
                                        "lists": [
                                            {"SongName": "勋章", "SingerName": "鹿晗", "AuthorId": 10086, "FileHash": "11111111111111111111111111111111"},
                                            {"SongName": "我们的明天", "SingerName": "鹿晗", "AuthorId": 10086, "FileHash": "22222222222222222222222222222222"},
                                            {"SongName": "致爱 Your Song", "SingerName": "鹿晗", "AuthorId": 10086, "FileHash": "33333333333333333333333333333333"},
                                            {"SongName": "吹吹风", "SingerName": "鹿晗", "AuthorId": 10086, "FileHash": "44444444444444444444444444444444"}
                                        ]
                                    }
                                }
                            """.trimIndent()
                            return ApiResponse(JsonParser.parseString(mockSongs).asJsonObject)
                        }
                        "/v1/search/author" -> {
                            val mockAuthors = """
                                {
                                    "status": 1,
                                    "data": {
                                        "lists": [
                                            {"AuthorID": 10086, "AuthorName": "鹿晗", "AudioCount": 542, "AlbumCount": 63}
                                        ]
                                    }
                                }
                            """.trimIndent()
                            return ApiResponse(JsonParser.parseString(mockAuthors).asJsonObject)
                        }
                    }
                }
                if (kw == "邓紫棋") {
                    when (path) {
                        "/v2/search/song" -> {
                            val mockSongs = """
                                {
                                    "status": 1,
                                    "data": {
                                        "total": 4,
                                        "lists": [
                                            {"SongName": "多远都要在一起", "SingerName": "G.E.M.邓紫棋", "AuthorId": 3520, "AlbumName": "新的心跳", "FileHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa1"},
                                            {"SongName": "光年之外", "SingerName": "G.E.M.邓紫棋", "AuthorId": 3520, "AlbumName": "光年之外", "FileHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa2"},
                                            {"SongName": "泡沫", "SingerName": "G.E.M.邓紫棋", "AuthorId": 3520, "AlbumName": "Xposed", "FileHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa3"},
                                            {"SongName": "唯一", "SingerName": "G.E.M.邓紫棋", "AuthorId": 3520, "AlbumName": "T.I.M.E.", "FileHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa4"}
                                        ]
                                    }
                                }
                            """.trimIndent()
                            return ApiResponse(JsonParser.parseString(mockSongs).asJsonObject)
                        }
                        "/v1/search/author" -> {
                            val mockAuthors = """
                                {
                                    "status": 1,
                                    "data": {
                                        "lists": [
                                            {"AuthorID": 3520, "AuthorName": "G.E.M.邓紫棋", "AudioCount": 680, "AlbumCount": 45}
                                        ]
                                    }
                                }
                            """.trimIndent()
                            return ApiResponse(JsonParser.parseString(mockAuthors).asJsonObject)
                        }
                        "/v1/search/special" -> {
                            val mockPlaylists = """
                                {
                                    "status": 1,
                                    "data": {
                                        "lists": [
                                            {"specialid": 88801, "specialname": "邓紫棋必听热歌", "song_count": 101}
                                        ]
                                    }
                                }
                            """.trimIndent()
                            return ApiResponse(JsonParser.parseString(mockPlaylists).asJsonObject)
                        }
                    }
                }
                if (kw == "摩天动物园") {
                    when (path) {
                        "/v2/search/song" -> {
                            val mockSongs = """
                                {
                                    "status": 1,
                                    "data": {
                                        "total": 3,
                                        "lists": [
                                            {"SongName": "摩天动物园", "SingerName": "G.E.M.邓紫棋", "AuthorId": 3520, "AlbumName": "摩天动物园", "FileHash": "ccccccccccccccccccccccccccccccc1"},
                                            {"SongName": "句号", "SingerName": "G.E.M.邓紫棋", "AuthorId": 3520, "AlbumName": "摩天动物园", "FileHash": "ccccccccccccccccccccccccccccccc2"},
                                            {"SongName": "透明", "SingerName": "G.E.M.邓紫棋", "AuthorId": 3520, "AlbumName": "摩天动物园", "FileHash": "ccccccccccccccccccccccccccccccc3"}
                                        ]
                                    }
                                }
                            """.trimIndent()
                            return ApiResponse(JsonParser.parseString(mockSongs).asJsonObject)
                        }
                        "/v1/search/album" -> {
                            val mockAlbums = """
                                {
                                    "status": 1,
                                    "data": {
                                        "lists": [
                                            {"albumid": 9901, "albumname": "摩天动物园", "singername": "G.E.M.邓紫棋", "songcount": 13}
                                        ]
                                    }
                                }
                            """.trimIndent()
                            return ApiResponse(JsonParser.parseString(mockAlbums).asJsonObject)
                        }
                    }
                }
                return ApiResponse(JsonObject())
            }
        }

        val store = MemoryStore()
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        // 1. 搜索单曲「勋章」：应识别为 SONG 意图，剔除名为“勋章”的冷门歌手，隐藏无关歌单，且原唱版本排第一
        val songSearch = repo.searchComplex("勋章")
        assertEquals(com.concept.music.data.model.SearchIntent.SONG, songSearch.intent)
        assertTrue("Namesake obscure artist '勋章' must be filtered out", songSearch.artists.isEmpty())
        assertTrue("Irrelevant playlists must be hidden in SONG intent", songSearch.playlists.isEmpty())
        assertEquals("鹿晗", songSearch.songs.first().artist)
        assertEquals("鹿晗", songSearch.primaryArtist?.name)

        // 2. 搜索歌手「鹿晗」：应识别为 ARTIST 意图，保留歌手卡片置顶
        val artistSearch = repo.searchComplex("鹿晗")
        assertEquals(com.concept.music.data.model.SearchIntent.ARTIST, artistSearch.intent)
        assertEquals(1, artistSearch.artists.size)
        assertEquals("鹿晗", artistSearch.artists.first().name)
        // 3. 搜索非完整复合歌手名「邓紫棋」（曲库登记为「G.E.M.邓紫棋」）：必须识别为 ARTIST 意图而非 PLAYLIST
        val gemSearch = repo.searchComplex("邓紫棋")
        assertEquals(com.concept.music.data.model.SearchIntent.ARTIST, gemSearch.intent)
        assertTrue(gemSearch.artists.isNotEmpty())
        assertEquals("G.E.M.邓紫棋", gemSearch.artists.first().name)

        // 4. 搜索完整专辑名「摩天动物园」：必须识别为 ALBUM 意图并置顶专辑
        val albumSearch = repo.searchComplex("摩天动物园")
        assertEquals(com.concept.music.data.model.SearchIntent.ALBUM, albumSearch.intent)
        assertTrue(albumSearch.albums.isNotEmpty())
        assertEquals("摩天动物园", albumSearch.albums.first().name)
    }

    @Test
    fun artistSongsPreservesVipBadgesAndSearchArtistsEnrichesAvatars() = runTest {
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
            ): ApiResponse = ApiResponse(JsonObject())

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
                when (path) {
                    "/v1/search/author" -> {
                        val mock = """
                            {
                                "status": 1,
                                "data": {
                                    "lists": [
                                        {"AuthorId": 1001, "AuthorName": "鹿晗", "Avatar": "", "AudioCount": 0, "AlbumCount": 0}
                                    ]
                                }
                            }
                        """.trimIndent()
                        return ApiResponse(JsonParser.parseString(mock).asJsonObject)
                    }
                    "/kmr/v3/author" -> {
                        val mock = """
                            {
                                "status": 1,
                                "data": {
                                    "base": {"author_id": "1001", "author_name": "鹿晗", "sizable_avatar": "http://imge.kugou.com/stdmusic/{size}/luhan.jpg"},
                                    "extra": {"audio_count": 545, "album_count": 63, "long_intro": "${"简介".repeat(120)}"}
                                }
                            }
                        """.trimIndent()
                        return ApiResponse(JsonParser.parseString(mock).asJsonObject)
                    }
                    "/openapi/kmr/v2/audio_group/author" -> {
                        val mock = """
                            {
                                "status": 1,
                                "data": {
                                    "song_list": [
                                        {
                                            "base": {"audio_id": 5001, "audio_name": "勋章", "author_name": "鹿晗"},
                                            "audio_info": {
                                                "hash_128": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa1",
                                                "hash_flac": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa2",
                                                "hash_high": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa3",
                                                "filesize_flac": 26000000,
                                                "filesize_high": 48000000,
                                                "privilege_128": 0,
                                                "privilege_flac": 10,
                                                "privilege_high": 10
                                            }
                                        }
                                    ]
                                }
                            }
                        """.trimIndent()
                        return ApiResponse(JsonParser.parseString(mock).asJsonObject)
                    }
                    "/v2/get_res_privilege/lite" -> {
                        val mock = """
                            {
                                "status": 1,
                                "data": [
                                    {
                                        "hash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa3",
                                        "privilege": 0,
                                        "pay_type": 0,
                                        "relate_goods": [
                                            {"hash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa1", "level": 1, "quality": "128", "privilege": 0, "size": 3200000},
                                            {"hash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa2", "level": 5, "quality": "flac", "privilege": 10, "size": 26000000},
                                            {"hash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa3", "level": 6, "quality": "high", "privilege": 10, "size": 48000000}
                                        ]
                                    }
                                ]
                            }
                        """.trimIndent()
                        return ApiResponse(JsonParser.parseString(mock).asJsonObject)
                    }
                }
                return ApiResponse(JsonObject())
            }
        }

        val store = MemoryStore()
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        val artists = repo.searchArtists("鹿晗")
        assertEquals(1, artists.size)
        assertEquals("https://imge.kugou.com/stdmusic/400/luhan.jpg", artists.first().avatarUrl)
        assertEquals(545, artists.first().songCount)
        assertEquals(63, artists.first().albumCount)

        val songs = repo.artistSongs("1001")
        assertEquals(1, songs.size)
        assertTrue("Artist detail songs with VIP lossless/Hi-Res tiers must carry isVip = true", songs.first().isVip)
        assertTrue(songs.first().isHiRes)
    }

    @Test
    fun newSongExpressJpkrIncludesJapaneseAndKoreanSongsWithinSevenDaysAndRemovesTodayTab() = runTest {
        val tabs = com.concept.music.ui.home.NEW_SONG_PERIOD_TABS
        assertEquals(listOf("CHINESE", "WESTERN", "JPKR", "CANTON"), tabs.map { it.key })
        assertTrue("全部(TODAY) tag must be removed", tabs.none { it.key == "TODAY" || it.label == "全部" })

        val refDate = LocalDate.of(2026, 10, 17)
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
            ): ApiResponse = ApiResponse(JsonObject())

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
                if (path == "/musicadservice/container/v1/newsong_publish" && body?.number("rank_id") == 21610 && body.number("page") == 1) {
                    val mockKr = """
                        {
                            "status": 1,
                            "data": {
                                "list": [
                                    {
                                        "songname": "Whiplash (위플래시)",
                                        "singername": "aespa",
                                        "hash": "33333333333333333333333333333301",
                                        "audio_id": 91001,
                                        "publish_date": "2026-10-16"
                                    }
                                ]
                            }
                        }
                    """.trimIndent()
                    return ApiResponse(JsonParser.parseString(mockKr).asJsonObject)
                }
                if (path == "/api/v3/rank/song" && query["rankid"] == "31312") {
                    val mockJp = """
                        {
                            "status": 1,
                            "data": {
                                "info": [
                                    {
                                        "filename": "YOASOBI - 舞台に立って",
                                        "hash": "33333333333333333333333333333302",
                                        "album_id": "55001",
                                        "audio_id": 91002
                                    },
                                    {
                                        "filename": "米津玄師 - さよーならまたいつか!",
                                        "hash": "33333333333333333333333333333303",
                                        "album_id": "55002",
                                        "audio_id": 91003
                                    }
                                ]
                            }
                        }
                    """.trimIndent()
                    return ApiResponse(JsonParser.parseString(mockJp).asJsonObject)
                }
                if (path == "/kmr/v2/albums") {
                    val mockAlbums = """
                        {
                            "status": 1,
                            "data": [
                                {
                                    "album_id": "55001",
                                    "album_name": "舞台に立って",
                                    "publish_date": "2026-10-17",
                                    "language": "日语"
                                },
                                {
                                    "album_id": "55002",
                                    "album_name": "さよーならまたいつか!",
                                    "publish_date": "2026-09-01",
                                    "language": "日语"
                                }
                            ]
                        }
                    """.trimIndent()
                    return ApiResponse(JsonParser.parseString(mockAlbums).asJsonObject)
                }
                return ApiResponse(JsonParser.parseString("""{"status":1,"data":[]}""").asJsonObject)
            }
        }

        val store = MemoryStore()
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        val jpkrSongs = repo.newSongExpress("JPKR", referenceDate = refDate)
        assertEquals(2, jpkrSongs.size)
        assertTrue("JPKR must contain Japanese song within 7-day window", jpkrSongs.any { it.title.contains("舞台に立って") })
        assertTrue("JPKR must contain Korean song within 7-day window", jpkrSongs.any { it.title.contains("Whiplash") })
        assertFalse("JPKR must exclude Japanese song older than 7 days", jpkrSongs.any { it.title.contains("さよーなら") })
    }

    @Test
    fun fmSongsRefreshDoesNotPinInitialSongEvenAfterHiResPrivilegeHashUpgrade() = runTest {
        val observedOffsets = mutableListOf<Int>()
        val rawPool = (1..40).map { i ->
            val idxStr = i.toString().padStart(2, '0')
            Triple(
                "aa0000000000000000000000000000$idxStr",
                if (i == 1) "牵丝戏" else "中文经典曲目$idxStr",
                if (i == 1) "银临、Aki阿杰" else "歌手$idxStr"
            )
        }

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
            ): ApiResponse = ApiResponse(JsonObject())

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
                when (path) {
                    "/v1/class_fm_song" -> {
                        val mockClass = """
                            {
                                "status": 1,
                                "data": [
                                    {
                                        "fmid": "101",
                                        "fmname": "中文经典",
                                        "fmtype": 2,
                                        "class_name": "年代语种",
                                        "songs": [
                                            {
                                                "hash": "aa000000000000000000000000000001",
                                                "filename": "银临、Aki阿杰 - 牵丝戏",
                                                "audio_id": 50001
                                            }
                                        ]
                                    }
                                ]
                            }
                        """.trimIndent()
                        return ApiResponse(JsonParser.parseString(mockClass).asJsonObject)
                    }
                    "/v1/app_song_list_offset" -> {
                        val reqOffset = body?.getAsJsonArray("data")
                            ?.firstOrNull()?.asJsonObject?.get("offset")?.asInt ?: 0
                        synchronized(observedOffsets) { observedOffsets.add(reqOffset) }
                        val startIdx = if (reqOffset < 0) 0 else (reqOffset % rawPool.size)
                        // 故意在每个切片头部夹带 128k 原始 hash 的《牵丝戏》与不同 hash 但同歌名同歌手的变体，检验彻底去重
                        val itemsJson = buildList {
                            add("""{"hash":"aa000000000000000000000000000001","filename":"银临、Aki阿杰 - 牵丝戏","audio_id":50001}""")
                            add("""{"hash":"bb000000000000000000000000000099","filename":"银临 / Aki阿杰 - 牵丝戏","audio_id":59999}""")
                            for (step in 0 until 8) {
                                val (h, title, artist) = rawPool[(startIdx + step) % rawPool.size]
                                add("""{"hash":"$h","filename":"$artist - $title","audio_id":${50000 + ((startIdx + step) % rawPool.size) + 1}}""")
                            }
                        }.joinToString(",")
                        return ApiResponse(JsonParser.parseString("""{"status":1,"data":[{"songs":[$itemsJson]}]}""").asJsonObject)
                    }
                    "/v2/get_res_privilege/lite" -> {
                        val reqResources = body?.getAsJsonArray("resource")?.toList().orEmpty()
                        val dataJson = reqResources.mapNotNull { el ->
                            val rawHash = el.asJsonObject.get("hash")?.asString ?: return@mapNotNull null
                            val suffix = rawHash.takeLast(2)
                            val hiResHash = "ff0000000000000000000000000000$suffix"
                            """
                            {
                                "hash": "$rawHash",
                                "relate_goods": [
                                    {"hash": "$rawHash", "level": 2, "quality": "128", "info": {"filesize": 3600000, "bitrate": 128}},
                                    {"hash": "$hiResHash", "level": 6, "quality": "high", "privilege": 10, "status": 0, "publish": 1, "is_publish": 1, "info": {"filesize": 56000000, "bitrate": 2304}}
                                ]
                            }
                            """.trimIndent()
                        }.joinToString(",")
                        return ApiResponse(JsonParser.parseString("""{"status":1,"data":[$dataJson]}""").asJsonObject)
                    }
                    "/v2/search/song" -> {
                        val page = query["page"]?.toIntOrNull() ?: 1
                        val base = 200 + page * 10
                        val listJson = (1..10).joinToString(",") { k ->
                            val num = base + k
                            val h = "cc00000000000000000000000000" + num.toString().padStart(4, '0')
                            """{"SongName":"搜索兜底经典$num","SingerName":"兜底歌手$num","FileHash":"$h","AudioId":${80000 + num}}"""
                        }
                        return ApiResponse(JsonParser.parseString("""{"status":1,"data":{"lists":[$listJson]}}""").asJsonObject)
                    }
                }
                return ApiResponse(JsonParser.parseString("""{"status":1,"data":[]}""").asJsonObject)
            }
        }

        val store = MemoryStore()
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        repo.fmChannels()
        val batch1 = repo.fmSongs(channelId = "101", size = 6, forceNextBatch = false)
        assertEquals(6, batch1.size)
        val qsx = batch1.firstOrNull { it.title == "牵丝戏" }
        assertNotNull("首次开台应包含初始预览曲《牵丝戏》", qsx)
        assertEquals("ff000000000000000000000000000001", qsx?.hash)

        val batch2 = repo.fmSongs(channelId = "101", size = 6, forceNextBatch = true, excludeSongs = batch1)
        val batch3 = repo.fmSongs(channelId = "101", size = 6, forceNextBatch = true, excludeSongs = batch2)
        val batch4 = repo.fmSongs(channelId = "101", size = 6, forceNextBatch = true, excludeSongs = batch3)

        assertTrue("主动换一批应请求官方随机游标 offset = -1", observedOffsets.contains(-1))
        for ((idx, batch) in listOf(batch2, batch3, batch4).withIndex()) {
            assertEquals("第 ${idx + 2} 批应满额返回 6 首", 6, batch.size)
            assertFalse("第 ${idx + 2} 批绝不能再次固定出现《牵丝戏》", batch.any { it.title == "牵丝戏" })
        }
        val allTitles = (batch1 + batch2 + batch3 + batch4).map { it.title }
        assertEquals("连续 4 批共 24 首曲目应 100% 不重复", 24, allTitles.toSet().size)
    }

    @Test
    fun fmSongsSeedFromDiskCachePreventsDuplicateOnFirstRefresh() = runTest {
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
            ): ApiResponse = ApiResponse(JsonObject())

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
                if (path == "/v2/search/song") {
                    val listJson = (1..12).joinToString(",") { k ->
                        val suffix = k.toString().padStart(2, '0')
                        """{"SongName":"经典金曲$suffix","SingerName":"经典歌手$suffix","FileHash":"dd0000000000000000000000000000$suffix","AudioId":${90000 + k}}"""
                    }
                    return ApiResponse(JsonParser.parseString("""{"status":1,"data":{"lists":[$listJson]}}""").asJsonObject)
                }
                return ApiResponse(JsonParser.parseString("""{"status":1,"data":[]}""").asJsonObject)
            }
        }

        val store = MemoryStore()
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        // 模拟冷启动从磁盘缓存水合前 6 首（注意其 hash 已是提权后的 Hi-Res hash）
        val cachedSongs = (1..6).map { k ->
            val suffix = k.toString().padStart(2, '0')
            com.concept.music.data.model.Song(
                id = "cached_$suffix",
                hash = "ee0000000000000000000000000000$suffix",
                hash128 = "dd0000000000000000000000000000$suffix",
                hashHiRes = "ee0000000000000000000000000000$suffix",
                title = "经典金曲$suffix",
                artist = "经典歌手$suffix",
                audioId = 90000L + k
            )
        }
        repo.seedSeenFmChannelSongs("classics", cachedSongs)

        val refreshed = repo.fmSongs(channelId = "classics", size = 6, forceNextBatch = true)
        assertEquals(6, refreshed.size)
        val cachedTitles = cachedSongs.map { it.title }.toSet()
        assertTrue(
            "冷启动水合后首次换一批不得重复任何缓存曲目: actual=${refreshed.map { it.title }}",
            refreshed.none { it.title in cachedTitles }
        )
    }

    @Test
    fun searchFiltersCopyrightRemovedSongsPrioritizesOriginalsAndPreventsArtistCollision() = runTest {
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
            ): ApiResponse = ApiResponse(JsonObject())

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
                if (path == "/v2/get_res_privilege/lite") {
                    val mockPriv = """
                        {
                            "status": 1,
                            "data": [
                                {
                                    "hash": "55555555555555555555555555555555",
                                    "status": 0,
                                    "privilege": 5,
                                    "publish": 0,
                                    "relate_goods": [
                                        {"hash": "55555555555555555555555555555555", "level": 2, "privilege": 5, "status": 0},
                                        {"hash": "55555555555555555555555555555556", "level": 4, "privilege": 5, "status": 0}
                                    ]
                                },
                                {
                                    "hash": "66666666666666666666666666666666",
                                    "status": 1,
                                    "privilege": 10,
                                    "publish": 1,
                                    "trans_param": {"is_original": 1},
                                    "relate_goods": [
                                        {"hash": "66666666666666666666666666666666", "level": 2, "privilege": 10, "status": 1},
                                        {"hash": "66666666666666666666666666666667", "level": 5, "privilege": 10, "status": 1, "filesize": 28000000, "bitrate": 920}
                                    ]
                                }
                            ]
                        }
                    """.trimIndent()
                    return ApiResponse(JsonParser.parseString(mockPriv).asJsonObject)
                }
                if (path == "/v2/search/song" && query["keyword"] == "普通人生") {
                    val mockSongs = """
                        {
                            "status": 1,
                            "data": {
                                "total": 8,
                                "lists": [
                                    {"SongName": "普通人生", "SingerName": "海洋Bo", "SingerId": [9001], "FileHash": "11111111111111111111111111111111", "Privilege": 5, "FailProcess": 0, "OldCpy": 0, "IsOriginal": 1, "HeatLevel": 4, "OwnerCount": 90000},
                                    {"SongName": "普通人生", "SingerName": "海洋", "SingerId": [9002], "FileHash": "22222222222222222222222222222222", "ResFileHash": "22222222222222222222222222222223", "Privilege": 5, "FailProcess": 0, "OldCpy": 1},
                                    {"SongName": "普通人生 (费烟催泪版)", "SingerName": "海洋Ao", "SingerId": [9003], "FileHash": "33333333333333333333333333333333", "Privilege": 5, "FailProcess": 0, "OldCpy": 1},
                                    {"SongName": "普通人生", "SingerName": "九爪鱼", "SingerId": [9004], "FileHash": "44444444444444444444444444444444", "ResFileHash": "44444444444444444444444444444445", "ResFileSize": 48000000, "Privilege": 10, "IsOriginal": 0, "HeatLevel": 0, "OwnerCount": 120, "OldCpy": 1},
                                    {"SongName": "普通人生", "SingerName": "隐藏下架曲", "SingerId": [9008], "FileHash": "55555555555555555555555555555555", "Privilege": 0, "IsOriginal": 0},
                                    {"SongName": "普通人生 (说唱新版)", "SingerName": "海洋计划", "SingerId": [9006], "FileHash": "66666666666666666666666666666666", "SQFileHash": "66666666666666666666666666666667", "Privilege": 10, "IsOriginal": 1, "HeatLevel": 3, "OwnerCount": 8854, "OldCpy": 0},
                                    {"SongName": "普通人生", "SingerName": "顾昰", "SingerId": [9007], "FileHash": "77777777777777777777777777777777", "SQFileHash": "77777777777777777777777777777778", "Privilege": 10, "IsOriginal": 1, "HeatLevel": 2, "OwnerCount": 1747, "OldCpy": 0},
                                    {"SongName": "普通人生", "SingerName": "海洋bor", "SingerId": [9005], "FileHash": "88888888888888888888888888888888", "SQFileHash": "88888888888888888888888888888889", "Privilege": 10, "IsOriginal": 0, "HeatLevel": 0, "OwnerCount": 80, "OldCpy": 1}
                                ]
                            }
                        }
                    """.trimIndent()
                    return ApiResponse(JsonParser.parseString(mockSongs).asJsonObject)
                }
                return ApiResponse(JsonObject())
            }
        }

        val store = MemoryStore()
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        // 1. 单曲搜索 & 综合搜索均必须彻底剔除 Privilege=5 与 privilege_lite 实测下架的无版权歌曲
        val songSearch = repo.searchSongs("普通人生")
        val complexSearch = repo.searchComplex("普通人生")
        val returnedArtists = songSearch.songs.map { it.artist }
        assertFalse("无版权原版 海洋Bo 必须被过滤", "海洋Bo" in returnedArtists)
        assertFalse("无版权 海洋 必须被过滤", "海洋" in returnedArtists)
        assertFalse("无版权 海洋Ao 必须被过滤", "海洋Ao" in returnedArtists)
        assertFalse("privilege_lite 实测 status=0/privilege=5 的下架曲必须被过滤", "隐藏下架曲" in returnedArtists)
        assertEquals(4, songSearch.songs.size)
        assertEquals(4, complexSearch.songs.size)

        // 2. 官方原唱 (海洋计划 & 顾昰) 必须稳居前二，压过无名 Hi-Res 翻唱 (九爪鱼 & 海洋bor)
        val topTwoArtists = songSearch.songs.take(2).map { it.artist }.toSet()
        assertEquals(setOf("海洋计划", "顾昰"), topTwoArtists)
        assertEquals(setOf("海洋计划", "顾昰"), complexSearch.songs.take(2).map { it.artist }.toSet())
        val haiyangPlan = songSearch.songs.first { it.artist == "海洋计划" }
        assertEquals("SingerId JSON 数组应被正确解析为 artistId", "9006", haiyangPlan.artistId)
        assertTrue("官方原唱标识必须保留", haiyangPlan.isOriginal)
        assertTrue("可用歌曲 hasCopyright 必须为 true", haiyangPlan.hasCopyright)

        // 3. 歌手匹配严格防误合并：海洋 / 海洋Bo / 海洋bor / 海洋Ao / DJ小鱼 vs DJ大虾 绝不可互判为同一歌手
        val sHaiyang = com.concept.music.data.model.Song(id = "a1", hash = "h1", title = "普通人生", artist = "海洋")
        val sHaiyangBo = com.concept.music.data.model.Song(id = "a2", hash = "h2", title = "普通人生", artist = "海洋Bo")
        val sHaiyangBor = com.concept.music.data.model.Song(id = "a3", hash = "h3", title = "普通人生", artist = "海洋bor")
        val sHaiyangAo = com.concept.music.data.model.Song(id = "a4", hash = "h4", title = "普通人生 (费烟催泪版)", artist = "海洋Ao")
        val sDjA = com.concept.music.data.model.Song(id = "a5", hash = "h5", title = "晴天", artist = "DJ小鱼")
        val sDjB = com.concept.music.data.model.Song(id = "a6", hash = "h6", title = "晴天", artist = "DJ大虾")
        assertFalse(repo.isSameOriginalArtist(sHaiyang, sHaiyangBo))
        assertFalse(repo.isSameOriginalArtist(sHaiyang, sHaiyangBor))
        assertFalse(repo.isSameOriginalArtist(sHaiyang, sHaiyangAo))
        assertFalse(repo.isSameOriginalArtist(sHaiyangBo, sHaiyangBor))
        assertFalse(repo.isSameOriginalArtist(sDjA, sDjB))

        // 行内版本折叠绝不可把 海洋 / 海洋bor / 海洋Ao 合并到一起
        val grouped = repo.groupSearchSongsWithInlineVersions(listOf(sHaiyang, sHaiyangBor, sHaiyangAo))
        assertEquals("不同艺名的 海洋/海洋bor/海洋Ao 必须各自独立展示", 3, grouped.size)

        // 4. 合法双语艺名仍保持准确匹配 (G.E.M.邓紫棋 <-> 邓紫棋, JJ 林俊杰 <-> 林俊杰, A-Lin黄丽玲 <-> 黄丽玲, 周深 (Charlie) <-> 周深)
        assertTrue(
            repo.isSameOriginalArtist(
                com.concept.music.data.model.Song(id = "g1", hash = "hg1", title = "泡沫", artist = "G.E.M.邓紫棋"),
                com.concept.music.data.model.Song(id = "g2", hash = "hg2", title = "泡沫 (伴奏)", artist = "邓紫棋")
            )
        )
        assertTrue(
            repo.isSameOriginalArtist(
                com.concept.music.data.model.Song(id = "j1", hash = "hj1", title = "江南", artist = "JJ 林俊杰"),
                com.concept.music.data.model.Song(id = "j2", hash = "hj2", title = "江南", artist = "林俊杰")
            )
        )
        assertTrue(
            repo.isSameOriginalArtist(
                com.concept.music.data.model.Song(id = "l1", hash = "hl1", title = "给我一个理由忘记", artist = "A-Lin黄丽玲"),
                com.concept.music.data.model.Song(id = "l2", hash = "hl2", title = "给我一个理由忘记", artist = "黄丽玲")
            )
        )
        assertTrue(
            repo.isSameOriginalArtist(
                com.concept.music.data.model.Song(id = "z1", hash = "hz1", title = "大鱼", artist = "周深 (Charlie)"),
                com.concept.music.data.model.Song(id = "z2", hash = "hz2", title = "大鱼", artist = "周深")
            )
        )
    }

    @Test
    fun curatedFmCatalogCovers8Categories70StationsAndParsesClassFmAndTimeFm() = runTest {
        // 1. 校验 8 大类 70 台精选矩阵结构完整、无重复 ID、每类均为偶数且完整保留全部历史旧 ID
        assertEquals("精选电台总数应为 70 台", 70, CURATED_FM_STATION_SPECS.size)
        assertEquals("精选电台 ID 必须全局唯一", 70, CURATED_FM_STATION_SPECS.map { it.id }.toSet().size)
        val byCat = CURATED_FM_STATION_SPECS.groupBy { it.category }
        assertEquals("应覆盖全部 8 大精选分类", FM_CATEGORY_DISPLAY_ORDER.toSet(), byCat.keys)
        for ((cat, list) in byCat) {
            assertTrue("分类「$cat」应为偶数双列对齐 (actual=${list.size})", list.size % 2 == 0 && list.size >= 6)
        }
        val legacyIds = listOf("hot", "classics", "canton", "english", "acg", "rock", "folk", "rnb", "jazz_lofi", "sleep")
        for (legacyId in legacyIds) {
            assertNotNull("必须向后兼容旧版电台 ID=$legacyId", resolveCuratedFmStationSpec(legacyId))
        }

        // 2. 验证 /v1/class_fm_song (class_list[].fmlist[]) 与 /v1/time_fm_info (fm_id / fm_name) 真实解析及 480px 封面回填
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
            ): ApiResponse = ApiResponse(JsonObject())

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
                if (path == "/v1/class_fm_song") {
                    val json = """
                        {
                          "status": 1,
                          "data": {
                            "class_list": [
                              {
                                "classid": 3,
                                "classname": "语言",
                                "fmlist": [
                                  {
                                    "fmid": 20,
                                    "fmname": "粤语",
                                    "fmtype": 2,
                                    "imgurl": "http://imge.kugou.com/fmlogov2/{size}/20241009_canton.jpg"
                                  }
                                ]
                              }
                            ]
                          }
                        }
                    """.trimIndent()
                    return ApiResponse(JsonParser.parseString(json).asJsonObject)
                }
                if (path == "/v1/time_fm_info") {
                    val json = """
                        {
                          "status": 1,
                          "data": [
                            {
                              "time_fm_cn": "凌晨",
                              "fm_list": [
                                {
                                  "fm_id": 301,
                                  "fm_name": "睡前",
                                  "fmtype": 2,
                                  "imgUrl480": "http://imge.kugou.com/fmlogo/480/20241009_sleep.jpg"
                                }
                              ]
                            }
                          ]
                        }
                    """.trimIndent()
                    return ApiResponse(JsonParser.parseString(json).asJsonObject)
                }
                return ApiResponse(JsonParser.parseString("""{"status":1,"data":[]}""").asJsonObject)
            }
        }
        val store = MemoryStore()
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        val channels = repo.fmChannels()
        assertEquals(70, channels.size)
        val canton = channels.first { it.id == "canton" }
        assertTrue("粤语台应成功回填 /v1/class_fm_song 的 400px 官方封面: actual=${canton.coverUrl}", canton.coverUrl.contains("/400/20241009_canton.jpg"))
        val sleep = channels.first { it.id == "sleep" }
        assertTrue("助眠台应成功回填 /v1/time_fm_info (fm_id/fm_name) 的官方封面: actual=${sleep.coverUrl}", sleep.coverUrl.contains("20241009_sleep.jpg"))
    }

    @Test
    fun fmStationPurityGuardStrictlyFiltersCrossLanguageDjAndNoCopyrightTracks() {
        val englishSpec = resolveCuratedFmStationSpec("english")!!
        val cantonSpec = resolveCuratedFmStationSpec("canton")!!
        val sleepSpec = resolveCuratedFmStationSpec("sleep")!!
        val acgSpec = resolveCuratedFmStationSpec("acg")!!
        val djCarSpec = resolveCuratedFmStationSpec("dj_car")!!

        // 欧美台：放行正宗英文歌，拦截中文鬼畜 Remix / 国语歌 / 无版权
        assertTrue(passesFmStationPurityGuard(
            com.concept.music.data.model.Song(id = "e1", title = "Blank Space", artist = "Taylor Swift", language = "英语"),
            englishSpec
        ))
        assertFalse(passesFmStationPurityGuard(
            com.concept.music.data.model.Song(id = "e2", title = "坚决铲除黑恶势力", artist = "千咒Remix", language = "国语"),
            englishSpec
        ))
        assertFalse(passesFmStationPurityGuard(
            com.concept.music.data.model.Song(id = "e3", title = "Shape of You", artist = "Ed Sheeran", language = "英语", copyrightUnavailable = true),
            englishSpec
        ))

        // 粤语台：放行正宗粤语歌，拦截国语 DJ 魔改与英文歌
        assertTrue(passesFmStationPurityGuard(
            com.concept.music.data.model.Song(id = "c1", title = "富士山下", artist = "陈奕迅", language = "粤语"),
            cantonSpec
        ))
        assertFalse(passesFmStationPurityGuard(
            com.concept.music.data.model.Song(id = "c2", title = "忘川彼岸 (DJ名龙版)", artist = "零一九零贰", language = "国语"),
            cantonSpec
        ))
        assertFalse(passesFmStationPurityGuard(
            com.concept.music.data.model.Song(id = "c3", title = "In The End", artist = "Linkin Park", language = "英语"),
            cantonSpec
        ))

        // 助眠轻音台：放行纯音乐钢琴，拦截 DJ 舞曲与带人声流行歌
        assertTrue(passesFmStationPurityGuard(
            com.concept.music.data.model.Song(id = "s1", title = "My Heart's Secret", artist = "Bernward Koch", language = "纯音乐"),
            sleepSpec
        ))
        assertFalse(passesFmStationPurityGuard(
            com.concept.music.data.model.Song(id = "s2", title = "每当我 (DJ版)", artist = "DJ BruceLee", language = "纯音乐"),
            sleepSpec
        ))
        assertFalse(passesFmStationPurityGuard(
            com.concept.music.data.model.Song(id = "s3", title = "普通情歌", artist = "某歌手", language = "国语"),
            sleepSpec
        ))

        // 二次元台：放行正宗日漫/游戏原声，拦截无关中文口水歌
        assertTrue(passesFmStationPurityGuard(
            com.concept.music.data.model.Song(id = "a1", title = "aLIEz", artist = "SawanoHiroyuki[nZk]", language = "日语"),
            acgSpec
        ))
        assertFalse(passesFmStationPurityGuard(
            com.concept.music.data.model.Song(id = "a2", title = "济宁好孩子", artist = "张卫", language = "国语"),
            acgSpec
        ))

        // 车载 DJ 专属台：显式放行 DJ Remix，但仍拦截伴奏
        assertTrue(passesFmStationPurityGuard(
            com.concept.music.data.model.Song(id = "d1", title = "海阔天空 (DJ舞曲版)", artist = "DJ小光", language = "粤语"),
            djCarSpec
        ))
        assertFalse(passesFmStationPurityGuard(
            com.concept.music.data.model.Song(id = "d2", title = "海阔天空 (原版伴奏)", artist = "Beyond", language = "粤语"),
            djCarSpec
        ))
    }

    @Test
    fun fmSongsRefreshEliminatesVersionVariantsAndPersistsRotationAcrossRestart() = runTest {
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
            ): ApiResponse = ApiResponse(JsonObject())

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
                if (path == "/v1/app_song_list_offset") {
                    val req = body?.arr("data")?.firstOrNull()?.asJsonObject
                    val fmid = req?.text("fmid").orEmpty()
                    val offset = req?.number("offset") ?: 0
                    val base = if (offset < 0) 500 else offset + fmid.toIntOrNull().orZero() * 100
                    val songsJson = (0 until 15).joinToString(",") { i ->
                        val n = base + i
                        // 刻意混入与第 0 批同曲不同版本的 Live 变体，测试规范化去重键
                        val title = if (offset > 0 && i == 0) "粤语名曲0 (Live)" else "粤语名曲$n"
                        val singer = if (offset > 0 && i == 0) "港乐歌手0" else "港乐歌手$n"
                        val h = "ab${n.toString().padStart(30, '0')}"
                        """{"name":"$singer - $title","hash":"$h","audio_id":${70000 + n},"trans_param":{"language":"粤语"}}"""
                    }
                    return ApiResponse(JsonParser.parseString("""{"status":1,"data":[{"fmid":"$fmid","songs":[$songsJson]}]}""").asJsonObject)
                }
                return ApiResponse(JsonParser.parseString("""{"status":1,"data":[]}""").asJsonObject)
            }

            private fun Int?.orZero(): Int = this ?: 0
        }

        val store = MemoryStore()
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo1 = MusicApiRepository(transport, accounts)

        val b1 = repo1.fmSongs(channelId = "canton", size = 10, forceNextBatch = false)
        val b2 = repo1.fmSongs(channelId = "canton", size = 10, forceNextBatch = true, excludeSongs = b1)
        assertEquals(10, b1.size)
        assertEquals(10, b2.size)
        assertFalse("刷新后不应给出上一批同曲的 Live 马甲版本", b2.any { it.title.contains("粤语名曲0") })
        assertTrue("前两批应 100% 零交集", (b1.map { it.id }.toSet() intersect b2.map { it.id }.toSet()).isEmpty())

        // 模拟冷重启：新建 repo2，仅通过导出的持久化游标和紧凑指纹水合
        val (savedCursor, savedKeys) = repo1.exportFmChannelRotationState("canton")
        val repo2 = MusicApiRepository(transport, accounts)
        repo2.seedFmChannelRotationState("canton", savedCursor, savedKeys)
        val b3 = repo2.fmSongs(channelId = "canton", size = 10, forceNextBatch = true)
        assertEquals(10, b3.size)
        val previousIds = (b1 + b2).map { it.id }.toSet()
        assertTrue(
            "模拟冷重启水合后首次刷新仍必须 100% 给出全新曲目",
            b3.none { it.id in previousIds }
        )
    }
}
