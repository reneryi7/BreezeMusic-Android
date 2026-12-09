package com.concept.music.data.kugou

import com.concept.music.data.model.Song
import com.google.gson.JsonObject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.Clock
import java.time.ZoneOffset

class KugouProtocolTest {
    @Test fun md5MidAndSignatureMatchUpstreamFixture() {
        assertEquals("104602365767877882724869659726014956567", KugouSigner.mid("fixture-guid"))
        val params = mapOf("mid" to "1234", "appid" to "3116", "clienttime" to "1770000000", "token" to "fixture-token", "userid" to "123")
        assertEquals("c2f83c3eeb8c6d72bfcdeedb0511c87e", KugouSigner.signature(params, "{\"mobile\":\"13800000000\",\"code\":\"123456\"}"))
        assertEquals("358d8457b5451893c970670a977256c4", KugouSigner.paramsKey(1770000000123L))
    }

    @Test fun fixedAesAndRawRsaAreDeterministic() {
        assertEquals("8270cd5eba410362918595d0cc6188dd", KugouSigner.aes("|1770000000123", "5e4ef500e9597fe004bd09a46d8add98", "04bd09a46d8add98"))
        assertEquals("73143dd1ae3d044b1eb18cb4178c7ead1c10607262e8afe75d954c2b4a5eb365b1913e1ab60fc516ad3154114c6eefe9b47a7b6895fb0f67ce7422b62f75255a574be399ac6cc2f39e5fb9a543c55523be17e52f4aecee6f8a497568d65f61559a204967195ab22dca1c6d27d85e2f7b0ae9262bb51808e2ce0d9190e5d5c998", KugouSigner.rsa("{\"clienttime_ms\":1770000000123,\"key\":\"0123456789abcdef\"}"))
        val pkcs1Hex = KugouSigner.rsaPkcs1("{\"aes\":\"abcdef\",\"uid\":123,\"token\":\"t\"}")
        assertEquals(256, pkcs1Hex.length)
        assertEquals(pkcs1Hex.lowercase(), pkcs1Hex)
    }

    @Test fun vipParsesTypesAndDateRepresentationsIncludingDvipQvip() {
        val root = JsonObject().apply { add("busi_vip", com.google.gson.JsonArray().apply {
            add(JsonObject().apply { addProperty("product_type", "dvip"); addProperty("is_vip", 1); addProperty("vip_end_time", "2026-12-01 10:00:00") })
            add(JsonObject().apply { addProperty("product_type", "svip"); addProperty("is_vip", 0); addProperty("vip_end_time", "0") })
        }) }
        val snapshot = VipSnapshot.parse(root, java.time.Clock.fixed(Instant.parse("2026-10-04T00:00:00Z"), java.time.ZoneOffset.UTC))
        assertTrue(snapshot.active("tvip")); assertFalse(snapshot.active("svip"))
        assertEquals(Instant.parse("2026-12-01T02:00:00Z"), snapshot.benefits.first().expiresAt)
    }

    @Test fun responseDoesNotTreatMissingStatusAsSuccess() {
        val response = ApiResponse(JsonObject().apply { add("data", JsonObject()) })
        assertFalse(response.success)
        try { response.requireSuccess(); fail("missing status must fail") } catch (expected: ApiFailure) { assertNull(expected.code) }
    }

    @Test fun registerDeviceSavesDfidWhenCurrentDfidIsPlaceholderOrUnregistered() = kotlinx.coroutines.test.runTest {
        var savedDfid = "2localfallbackdfid000000"
        var registeredFlag = false
        val store = object : SessionStore by MemoryStore() {
            override fun device() = DeviceIdentity("fixture-guid", "1234", "dev", dfid = savedDfid)
            override fun isDfidRegistered() = registeredFlag
            override fun saveDfid(dfid: String) {
                savedDfid = dfid
                registeredFlag = true
            }
        }
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse = ApiResponse(JsonObject())

            override suspend fun requestRawBytes(
                path: String, session: KugouSession?, query: Map<String, String>, rawBody: String?,
                host: String, method: String, headers: Map<String, String>, sign: Boolean,
                includeDefaultParams: Boolean, device: DeviceIdentity?
            ): ByteArray {
                assertEquals("/risk/v2/r_register_dev", path)
                assertEquals("https://userservice.kugou.com", host)
                return "{\"status\":1,\"data\":{\"dfid\":\"dfid_concept_2026\"}}".toByteArray(Charsets.UTF_8)
            }
        }
        val auth = AuthRepository(transport, store)
        val dfid = auth.registerDevice()
        assertEquals("dfid_concept_2026", dfid)
        assertEquals("dfid_concept_2026", savedDfid)
        assertTrue(store.isDfidRegistered())
    }

    @Test fun csccReporterMaintainsConsistentSongStateOnRapidSwitch() {
        val songA = Song(id = "song_a", title = "Song A", artist = "Artist A")
        val songB = Song(id = "song_b", title = "Song B", artist = "Artist B")
        KugouCsccReporter.currentPlayingSongId = songB.id
        KugouCsccReporter.songStartTimeMs = 123456L
        // Ending previous songA after songB already started must NOT clear songB's state
        KugouCsccReporter.onSongEnd(songA, playedDurationMs = 5000L)
        assertEquals("song_b", KugouCsccReporter.currentPlayingSongId)
        assertEquals(123456L, KugouCsccReporter.songStartTimeMs)
    }

    @Test fun resolvePlaybackUsesPrivUrlEvenWhenVipTokenIsNull() = kotlinx.coroutines.test.runTest {
        val store = MemoryStore()
        var privUrlCalled = false
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse = ApiResponse(JsonObject())

            override suspend fun callAdvanced(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?,
                sign: Boolean, includeDefaultParams: Boolean
            ): ApiResponse {
                if (path == "/v6/priv_url") {
                    privUrlCalled = true
                    assertEquals(6, body?.get("vip")?.asInt)
                    assertEquals("a", body?.getAsJsonObject("tracker_param")?.get("viptoken")?.asString)
                    val mockPriv = "{\"status\":1,\"priv_status\":1,\"file_size\":28000000,\"bitrate\":920,\"extname\":\"flac\",\"url\":[\"http://vip.kugou.com/lossless.flac\"]}"
                    return ApiResponse(com.google.gson.JsonParser.parseString(mockPriv).asJsonObject)
                }
                return ApiResponse(JsonObject())
            }
        }
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)
        val song = com.concept.music.data.model.Song(
            id = "s1",
            hash = "11111111111111111111111111111111",
            hashFlac = "22222222222222222222222222222222",
            title = "概念版无损测试",
            artist = "歌手",
            durationMs = 240_000L,
            isLossless = true
        )
        val res = repo.resolvePlayback(song, com.concept.music.data.model.AudioQuality.LOSSLESS)
        assertTrue(privUrlCalled)
        assertEquals("http://vip.kugou.com/lossless.flac", res.url)
        assertEquals(com.concept.music.data.model.AudioQuality.LOSSLESS, res.actualQuality)
    }

    @Test fun standardRsaKeyAndStandardSignaturesWorkWithoutBase64Exception() {
        val encrypted = KugouSigner.rsa("{\"clienttime_ms\":1770000000123,\"key\":\"0123456789abcdef\"}", useStandardKey = true)
        assertEquals(256, encrypted.length)
        assertEquals(encrypted.lowercase(), encrypted)

        val stdParamsKey = KugouSigner.paramsKeyStandard(1770000000123L)
        assertEquals(32, stdParamsKey.length)

        val stdSig = KugouSigner.signatureStandard(mapOf("appid" to "1005", "clientver" to "20489"), "{\"test\":1}")
        assertEquals(32, stdSig.length)
    }

    @Test fun userGradeInfoSelectsMaxDurationAcrossChannelsForAccurateOfficialTime() = kotlinx.coroutines.test.runTest {
        val store = MemoryStore()
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse {
                if (path == "/v3/get_my_info") {
                    // Simulate Lite endpoint returning lagging 220788 minutes
                    val json = """{"status":1,"data":{"user_y_grade":11,"dura_With_M":220788,"r_listen":17435}}"""
                    return ApiResponse(com.google.gson.JsonParser.parseString(json).asJsonObject)
                }
                return ApiResponse(JsonObject())
            }

            override suspend fun callAdvanced(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?,
                sign: Boolean, includeDefaultParams: Boolean
            ): ApiResponse {
                if (path == "/v4/get_grade_info") {
                    // Simulate Standard /v4/get_grade_info returning up-to-date 221062 minutes (~3684.4h)
                    val json = """{"status":1,"data":{"grade":11,"duration":221062,"next_grade_duration":225000}}"""
                    return ApiResponse(com.google.gson.JsonParser.parseString(json).asJsonObject)
                }
                return ApiResponse(JsonObject())
            }
        }
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)
        val gradeInfo = repo.userGradeInfo()
        assertNotNull(gradeInfo)
        assertEquals(11, gradeInfo.level)
        assertEquals(221062L, gradeInfo.listenDurationMinutes)
        assertEquals("3684 小时 22 分", gradeInfo.displayListenTimeText)
    }

    private class ThreadSafeInMemoryPrefs : android.content.SharedPreferences {
        private val map = LinkedHashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = synchronized(map) { LinkedHashMap(map) }
        override fun getString(key: String?, defValue: String?): String? = synchronized(map) { (map[key] as? String) ?: defValue }
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = synchronized(map) {
            (map[key] as? Set<String>)?.toMutableSet() ?: defValues
        }
        override fun getInt(key: String?, defValue: Int): Int = synchronized(map) { (map[key] as? Int) ?: defValue }
        override fun getLong(key: String?, defValue: Long): Long = synchronized(map) { (map[key] as? Long) ?: defValue }
        override fun getFloat(key: String?, defValue: Float): Float = synchronized(map) { (map[key] as? Float) ?: defValue }
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = synchronized(map) { (map[key] as? Boolean) ?: defValue }
        override fun contains(key: String?): Boolean = synchronized(map) { map.containsKey(key) }
        override fun edit(): android.content.SharedPreferences.Editor = object : android.content.SharedPreferences.Editor {
            private val staged = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false
            override fun putString(key: String?, value: String?) = apply { if (key != null) { removals.remove(key); staged[key] = value } }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) { removals.remove(key); staged[key] = values?.toSet() } }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) { removals.remove(key); staged[key] = value } }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) { removals.remove(key); staged[key] = value } }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) { removals.remove(key); staged[key] = value } }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) { removals.remove(key); staged[key] = value } }
            override fun remove(key: String?) = apply { if (key != null) { staged.remove(key); removals.add(key) } }
            override fun clear() = apply { clearAll = true; staged.clear(); removals.clear() }
            override fun commit(): Boolean {
                synchronized(map) {
                    if (clearAll) map.clear()
                    removals.forEach { map.remove(it) }
                    staged.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
                }
                return true
            }
            override fun apply() { commit() }
        }
        override fun registerOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    @Test fun userGradeInfoReturnsAuthenticServerDsecWithoutHardcodedOffset() = kotlinx.coroutines.test.runTest {
        val testUid = "100001234"
        val store = MemoryStore().apply {
            rows = listOf(SavedAccount(testUid))
            activeKey = testUid
            sessions[testUid] = KugouSession(testUid, "lite-token")
        }
        var capturedV4AppId: String? = null
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse = ApiResponse(JsonObject())

            override suspend fun callAdvanced(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?,
                sign: Boolean, includeDefaultParams: Boolean
            ): ApiResponse {
                if (path == "/v4/get_grade_info") {
                    capturedV4AppId = query["appid"]
                    val json = """{"status":1,"error_code":0,"data":{"p_grade":11,"p_current_point":298810,"p_next_grade_point":300000,"d_sec":13248244,"duration":220804}}"""
                    return ApiResponse(com.google.gson.JsonParser.parseString(json).asJsonObject)
                }
                return ApiResponse(JsonObject())
            }
        }
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)
        assertEquals(0L, repo.resolveStandardClientLocalDiffSec(testUid, 13248244L))
        val gradeInfo = repo.userGradeInfo()
        assertEquals("3116", capturedV4AppId)
        assertEquals(11, gradeInfo.level)
        assertEquals(13248244L, gradeInfo.rawServerDsec)
        assertEquals(13248244L, gradeInfo.totalListenSeconds)
        assertEquals(220804L, gradeInfo.listenDurationMinutes)
        assertEquals("3680 小时 4 分", gradeInfo.displayListenTimeText)
        assertEquals(13248244L, gradeInfo.withUpdatedSeconds(13248304L).rawServerDsec)
    }

    @Test fun listeningGradeManagerForceRefreshPreservesPendingDiffAndDeductsIncrementalCredit() = kotlinx.coroutines.runBlocking {
        val prefs = ThreadSafeInMemoryPrefs()
        var serverRawDsec = 10_000L
        val calls = mutableListOf<Pair<Long?, Long?>>()
        val testSong = Song(id = "grade_song_1", title = "Grade Song", artist = "Tester")
        try {
            com.concept.music.data.vip.ListeningGradeManager.resetForTest(
                sharedPrefs = prefs,
                userId = "grade_user_a",
                debounceDelayMs = 3_000L,
                gradeFetcher = { dSec, diffSec ->
                    calls.add(dSec to diffSec)
                    com.concept.music.data.model.UserGradeInfo(
                        level = 8,
                        score = serverRawDsec / 60L,
                        totalListenMinutes = serverRawDsec / 60L,
                        totalListenSeconds = serverRawDsec,
                        rawServerDsec = serverRawDsec
                    )
                }
            )
            // 1. 首次拉取同步基准
            com.concept.music.data.vip.ListeningGradeManager.syncGrade(forceRefresh = true)
            assertEquals(Triple(10_000L, 10_000L, 0L), com.concept.music.data.vip.ListeningGradeManager.snapshotStateForTest())
            assertEquals(listOf(null to null), calls)
            calls.clear()

            // 2. 本地累计 25 秒听歌，此时服务端尚未入账，forceRefresh=true 绝不能把 pendingDiffSec 清零
            com.concept.music.data.vip.ListeningGradeManager.recordPlaybackSeconds(25L, testSong)
            com.concept.music.data.vip.ListeningGradeManager.syncGrade(forceRefresh = true)
            assertEquals(Triple(10_000L, 10_000L, 25L), com.concept.music.data.vip.ListeningGradeManager.snapshotStateForTest())
            assertEquals(10_025L, com.concept.music.data.vip.ListeningGradeManager.gradeInfo.value.totalListenSeconds)
            assertEquals(25L, prefs.getLong("pending_diff_v5_grade_user_a", -1L))
            assertEquals(listOf(null to null, 10_025L to 25L), calls)
            calls.clear()

            // 3. 再累计 25 秒（共 50 秒未入账），服务端部分入账 +30 秒（超过一半），应精准扣减剩 20 秒且不二次清零
            com.concept.music.data.vip.ListeningGradeManager.recordPlaybackSeconds(25L, testSong)
            serverRawDsec = 10_030L
            com.concept.music.data.vip.ListeningGradeManager.syncGrade(forceRefresh = true)
            assertEquals(Triple(10_030L, 10_030L, 20L), com.concept.music.data.vip.ListeningGradeManager.snapshotStateForTest())
            assertEquals(10_050L, com.concept.music.data.vip.ListeningGradeManager.gradeInfo.value.totalListenSeconds)
            assertEquals(listOf(null to null, 10_050L to 20L), calls)
            calls.clear()

            // 4. 服务端完全追平至 10_050 秒，pendingDiffSec 正常归零且不再重复上报
            serverRawDsec = 10_050L
            com.concept.music.data.vip.ListeningGradeManager.syncGrade(forceRefresh = true)
            assertEquals(Triple(10_050L, 10_050L, 0L), com.concept.music.data.vip.ListeningGradeManager.snapshotStateForTest())
            assertEquals(10_050L, com.concept.music.data.vip.ListeningGradeManager.gradeInfo.value.totalListenSeconds)
            assertEquals(listOf(null to null), calls)
        } finally {
            com.concept.music.data.vip.ListeningGradeManager.resetForTest(null)
        }
    }

    @Test fun listeningGradeManagerImmediateSaveCancelsPendingDebouncedWrite() = kotlinx.coroutines.runBlocking {
        val prefs = ThreadSafeInMemoryPrefs()
        var serverRawDsec = 20_000L
        val testSong = Song(id = "grade_song_2", title = "Debounce Song", artist = "Tester")
        try {
            com.concept.music.data.vip.ListeningGradeManager.resetForTest(
                sharedPrefs = prefs,
                userId = "grade_user_b",
                debounceDelayMs = 100L,
                gradeFetcher = { _, _ ->
                    com.concept.music.data.model.UserGradeInfo(
                        level = 9,
                        score = serverRawDsec / 60L,
                        totalListenMinutes = serverRawDsec / 60L,
                        totalListenSeconds = serverRawDsec,
                        rawServerDsec = serverRawDsec
                    )
                }
            )
            com.concept.music.data.vip.ListeningGradeManager.syncGrade(forceRefresh = true)
            // 排队 100ms 防抖快照 (20000, 20000, 15)
            com.concept.music.data.vip.ListeningGradeManager.recordPlaybackSeconds(15L, testSong)
            // 在防抖到期前服务端已入账并触发 immediate=true 写入 (20015, 20015, 0)
            serverRawDsec = 20_015L
            com.concept.music.data.vip.ListeningGradeManager.syncGrade(forceRefresh = true)
            assertEquals(20_015L, prefs.getLong("official_listen_sec_v5_grade_user_b", -1L))
            assertEquals(0L, prefs.getLong("pending_diff_v5_grade_user_b", -1L))

            // 等待超过防抖窗口，确认旧防抖快照已被取消且绝不覆盖最新磁盘值
            kotlinx.coroutines.delay(250L)
            assertEquals(20_015L, prefs.getLong("official_listen_sec_v5_grade_user_b", -1L))
            assertEquals(20_015L, prefs.getLong("raw_server_dsec_v5_grade_user_b", -1L))
            assertEquals(0L, prefs.getLong("pending_diff_v5_grade_user_b", -1L))
        } finally {
            com.concept.music.data.vip.ListeningGradeManager.resetForTest(null)
        }
    }

    @Test fun listeningGradeManagerAccountSwitchFlushesDirtyDebounceBeforeLoadingNextUser() = kotlinx.coroutines.runBlocking {
        val prefs = ThreadSafeInMemoryPrefs()
        val testSong = Song(id = "grade_song_3", title = "Switch Song", artist = "Tester")
        try {
            com.concept.music.data.vip.ListeningGradeManager.resetForTest(
                sharedPrefs = prefs,
                userId = "user_alpha",
                debounceDelayMs = 3_000L,
                gradeFetcher = { _, _ ->
                    com.concept.music.data.model.UserGradeInfo(
                        level = 10,
                        score = 500L,
                        totalListenMinutes = 500L,
                        totalListenSeconds = 30_000L,
                        rawServerDsec = 30_000L
                    )
                }
            )
            com.concept.music.data.vip.ListeningGradeManager.syncGrade(forceRefresh = true)
            // 记录最后 3 秒播放（处于 3 秒防抖窗口内，尚未异步落盘）
            com.concept.music.data.vip.ListeningGradeManager.recordPlaybackSeconds(3L, testSong)
            assertEquals(0L, prefs.getLong("pending_diff_v5_user_alpha", -1L))

            // 立即切换至账号 B：必须同步刷盘账号 A 最后 3 秒再切换到账号 B
            com.concept.music.data.vip.ListeningGradeManager.onAccountChanged("user_beta")
            assertEquals(30_000L, prefs.getLong("official_listen_sec_v5_user_alpha", -1L))
            assertEquals(30_000L, prefs.getLong("raw_server_dsec_v5_user_alpha", -1L))
            assertEquals(3L, prefs.getLong("pending_diff_v5_user_alpha", -1L))
            assertEquals(Triple(0L, 0L, 0L), com.concept.music.data.vip.ListeningGradeManager.snapshotStateForTest())

            // 切回账号 A：完整恢复含最后 3 秒在内的听歌时长
            com.concept.music.data.vip.ListeningGradeManager.onAccountChanged("user_alpha")
            assertEquals(Triple(30_000L, 30_000L, 3L), com.concept.music.data.vip.ListeningGradeManager.snapshotStateForTest())
            assertEquals(30_003L, com.concept.music.data.vip.ListeningGradeManager.gradeInfo.value.totalListenSeconds)
        } finally {
            com.concept.music.data.vip.ListeningGradeManager.resetForTest(null)
        }
    }

    @Test fun userGradeInfoConcurrentlyQueriesStandard1005AndAdoptsHigherOfficialDsec() = kotlinx.coroutines.test.runTest {
        val testUid = "200008888"
        val store = MemoryStore().apply {
            rows = listOf(SavedAccount(testUid))
            activeKey = testUid
            sessions[testUid] = KugouSession(testUid, "lite-token")
        }
        val capturedV2AppIds = java.util.Collections.synchronizedList(mutableListOf<String>())
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse = ApiResponse(JsonObject())

            override suspend fun callAdvanced(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?,
                sign: Boolean, includeDefaultParams: Boolean
            ): ApiResponse {
                if (path == "/v2/get_grade_info") {
                    val appId = body?.get("appid")?.asString ?: query["appid"].orEmpty()
                    capturedV2AppIds.add(appId)
                    // 模拟概念版 3116 滞后，官方标准端 1005 已同步更新更高听歌秒数
                    val dSec = if (appId == "1005") 27_981_683L else 27_797_251L
                    val mins = dSec / 60L
                    val json = """{"status":1,"error_code":0,"data":{"p_grade":12,"p_current_point":510000,"p_next_grade_point":600000,"d_sec":$dSec,"duration":$mins}}"""
                    return ApiResponse(com.google.gson.JsonParser.parseString(json).asJsonObject)
                }
                return ApiResponse(JsonObject())
            }
        }
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)
        val gradeInfo = repo.userGradeInfo()
        assertTrue("应同时向概念版 3116 与官方标准端 1005 并发查询时长", capturedV2AppIds.contains("3116") && capturedV2AppIds.contains("1005"))
        assertEquals(27_981_683L, gradeInfo.rawServerDsec)
        assertEquals(27_981_683L, gradeInfo.totalListenSeconds)
        assertEquals(27_981_683L / 60L, gradeInfo.listenDurationMinutes)
    }

    @Test fun listeningGradeManagerReturnsFailureOnErrorAndResistsMinuteTruncatedRollback() = kotlinx.coroutines.runBlocking {
        val prefs = ThreadSafeInMemoryPrefs()
        var mode = "exact"
        try {
            com.concept.music.data.vip.ListeningGradeManager.resetForTest(
                sharedPrefs = prefs,
                userId = "grade_user_rollback",
                debounceDelayMs = 1_000L,
                gradeFetcher = { _, _ ->
                    when (mode) {
                        "exact" -> com.concept.music.data.model.UserGradeInfo(
                            level = 10,
                            score = 1_000L,
                            totalListenMinutes = 1_000L,
                            totalListenSeconds = 60_045L,
                            rawServerDsec = 60_045L
                        )
                        "minute_fallback" -> com.concept.music.data.model.UserGradeInfo(
                            level = 10,
                            score = 1_000L,
                            totalListenMinutes = 1_000L,
                            totalListenSeconds = 60_000L,
                            rawServerDsec = 0L
                        )
                        else -> throw java.io.IOException("network down")
                    }
                }
            )
            val first = com.concept.music.data.vip.ListeningGradeManager.syncGrade(forceRefresh = true)
            assertTrue(first.isSuccess)
            assertEquals(60_045L, com.concept.music.data.vip.ListeningGradeManager.gradeInfo.value.totalListenSeconds)

            // 当仅拉到分钟截断回退值（60000s）时，不得将已核验的精确秒数（60045s）向后回退
            mode = "minute_fallback"
            val fallbackRes = com.concept.music.data.vip.ListeningGradeManager.syncGrade(forceRefresh = true)
            assertTrue(fallbackRes.isSuccess)
            assertEquals(60_045L, com.concept.music.data.vip.ListeningGradeManager.gradeInfo.value.totalListenSeconds)

            // 当所有云端接口均失败时，必须返回 Result.failure 而非静默伪装成功
            mode = "fail"
            val failRes = com.concept.music.data.vip.ListeningGradeManager.syncGrade(forceRefresh = true)
            assertTrue("云端同步失败必须明确返回 failure", failRes.isFailure)
        } finally {
            com.concept.music.data.vip.ListeningGradeManager.resetForTest(null)
        }
    }

    @Test fun rankSongsAllLoadsUpTo500SongsAndStreamsProgressPerPage() = kotlinx.coroutines.test.runTest {
        val store = MemoryStore()
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse = ApiResponse(JsonObject())

            override suspend fun callAdvanced(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?,
                sign: Boolean, includeDefaultParams: Boolean
            ): ApiResponse {
                if (path == "/api/v3/rank/song") {
                    val page = query["page"]?.toIntOrNull() ?: 1
                    val pageSize = query["pagesize"]?.toIntOrNull() ?: 100
                    val startIdx = (page - 1) * pageSize + 1
                    val listArr = com.google.gson.JsonArray()
                    for (i in startIdx until (startIdx + pageSize)) {
                        listArr.add(JsonObject().apply {
                            addProperty("audio_id", i)
                            addProperty("filename", "Singer $i - TopSong $i")
                            addProperty("hash", "hash_${i}_000000000000000000000000")
                            addProperty("duration", 200)
                        })
                    }
                    val resp = JsonObject().apply {
                        addProperty("status", 1)
                        add("data", JsonObject().apply {
                            addProperty("total", 500)
                            add("info", listArr)
                        })
                    }
                    return ApiResponse(resp)
                }
                return ApiResponse(JsonObject())
            }
        }
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)
        val progressSizes = mutableListOf<Int>()
        val allSongs = repo.rankSongsAll(8888, maxSongs = 500) { partial ->
            progressSizes += partial.size
        }
        assertEquals(500, allSongs.size)
        assertEquals(listOf(100, 200, 300, 400, 500), progressSizes)
    }

    @Test fun webSignatureUsesUpstreamWebSaltAndTransportAvoidsTwoLevelSubdomainSslError() {
        val webParams = mapOf("appid" to "1001", "plat" to "4", "srcappid" to "2919", "type" to "1")
        val expectedRaw = "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwtappid=1001plat=4srcappid=2919type=1NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt"
        assertEquals(KugouSigner.md5(expectedRaw), KugouSigner.signature(webParams, "", web = true))

        assertEquals(
            "http://login.user.kugou.com",
            DirectKugouTransport.enforceHttpsForSensitiveHost("https://login.user.kugou.com", null, emptyMap())
        )
        val endpoints = DirectKugouTransport.buildCandidateEndpoints("https://login.user.kugou.com", emptyMap())
        assertTrue(endpoints.any { it.first == "http://login.user.kugou.com" })
        assertTrue(endpoints.any { it.first == "https://gateway.kugou.com" && it.second["x-router"] == "login.user.kugou.com" })
    }

    @Test fun guestModePlaybackResolvesViaTrackerWithUserIdZeroAndCorrectRouter() = kotlinx.coroutines.test.runTest {
        val store = MemoryStore().apply { activeKey = null }
        var capturedTrackerRouter: String? = null
        var capturedUserId: String? = null
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse = ApiResponse(JsonObject())

            override suspend fun callAdvanced(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?,
                sign: Boolean, includeDefaultParams: Boolean
            ): ApiResponse {
                if (path == "/v5/url") {
                    capturedTrackerRouter = headers["x-router"]
                    capturedUserId = query["userid"]
                    val mockV5 = "{\"status\":1,\"fileSize\":4200000,\"bitRate\":128,\"extName\":\"mp3\",\"url\":[\"https://fs.android.kugou.com/guest_track.mp3\"]}"
                    return ApiResponse(com.google.gson.JsonParser.parseString(mockV5).asJsonObject)
                }
                return ApiResponse(JsonObject())
            }
        }
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        accounts.select(null)
        val repo = MusicApiRepository(transport, accounts)
        val song = com.concept.music.data.model.Song(
            id = "guest_s1",
            hash = "abcdef1234567890abcdef1234567890",
            title = "颠 (OFF-KILTER)",
            artist = "吴莫愁",
            durationMs = 210_000L
        )
        val res = repo.resolvePlayback(song, com.concept.music.data.model.AudioQuality.STANDARD)
        assertEquals("tracker.kugou.com", capturedTrackerRouter)
        assertEquals("0", capturedUserId)
        assertEquals("https://fs.android.kugou.com/guest_track.mp3", res.url)
    }

    @Test fun qqHash33MatchesUpstreamReference() {
        assertEquals(0, KugouSigner.hash33(""))
        assertEquals(108966, KugouSigner.hash33("abc"))
        // 含高位溢出字符的长 qrsig 必须严格落在非负 31 位整数区间内并与逐位乘 33 同余
        val sample = "mK9xPq2L7vN4wR8sT1uY5zA3bC6dE0fG-hI_jJ"
        val expected = sample.fold(0) { acc, ch -> acc + (acc shl 5) + ch.code } and 0x7FFFFFFF
        val actual = KugouSigner.hash33(sample)
        assertEquals(expected, actual)
        assertTrue(actual >= 0)
    }

    @Test fun qqQrFlowCreatesPollsFollowsRedirectsAndExchangesKugouSession() = kotlinx.coroutines.test.runTest {
        fun minimalValidPng(width: Int = 240, height: Int = 240): ByteArray {
            val buf = java.nio.ByteBuffer.allocate(32).order(java.nio.ByteOrder.BIG_ENDIAN)
            buf.put(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
            buf.putInt(13)
            buf.put("IHDR".toByteArray(Charsets.US_ASCII))
            buf.putInt(width)
            buf.putInt(height)
            buf.put(byteArrayOf(8, 6, 0, 0, 0))
            return buf.array()
        }

        okhttp3.mockwebserver.MockWebServer().use { qqServer ->
            val baseUrl = "http://127.0.0.1:${qqServer.port}"
            val xloginEscaped = "$baseUrl/cgi-bin/xlogin?appid=716027609\\x26h5sig=test_h5_sig\\x26daid=381"
            // 1. m_authorize 返回包含 xlogin src 的 HTML
            qqServer.enqueue(
                okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(200)
                    .setBody("""<script>var src = "$xloginEscaped";</script>""")
            )
            // 2. xlogin 返回 pt_login_sig Cookie
            qqServer.enqueue(
                okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(200)
                    .addHeader("Set-Cookie", "pt_login_sig=sig_login_fixture_123; Path=/; Secure")
                    .setBody("ok")
            )
            // 3. ptqrshow 返回 PNG 与 qrsig Cookie
            qqServer.enqueue(
                okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "image/png")
                    .addHeader("Set-Cookie", "qrsig=qrsig_fixture_token_999; Path=/; Secure")
                    .setBody(okio.Buffer().write(minimalValidPng()))
            )
            // 4. ptqrlogin 首次轮询：66 等待扫码
            qqServer.enqueue(
                okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(200)
                    .setBody("ptuiCB('66','0','','0','二维码未失效。','')")
            )
            // 5. ptqrlogin 第二次轮询：67 已扫码待确认
            qqServer.enqueue(
                okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(200)
                    .setBody("ptuiCB('67','0','','0','二维码认证中。','')")
            )
            // 6. ptqrlogin 第三次轮询：0 成功，返回 check_sig 跳转链接
            qqServer.enqueue(
                okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(200)
                    .setBody("ptuiCB('0','0','$baseUrl/check_sig?ptsigx=abc','0','登录成功！','微风测试')")
            )
            // 7. check_sig 第一跳：下发会话 Cookie 并 302 跳转到 login_jump
            qqServer.enqueue(
                okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(302)
                    .addHeader("Set-Cookie", "p_skey=pskey_hop1_ok; Path=/")
                    .addHeader("Location", "$baseUrl/oauth2.0/login_jump")
            )
            // 8. login_jump 第二跳：302 跳转至 auth://tauth.qq.com/#access_token=...&openid=...
            qqServer.enqueue(
                okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(302)
                    .addHeader("Location", "auth://tauth.qq.com/#access_token=QQ_ACCESS_TOKEN_XYZ&expires_in=7776000&openid=QQ_OPENID_123456")
            )

            val fixedClock = Clock.fixed(Instant.parse("2026-11-28T00:00:00Z"), ZoneOffset.UTC)
            val qqGateway = DirectQqQrAuthGateway(
                clock = fixedClock,
                mAuthorizeBaseUrl = baseUrl,
                ptLoginBaseUrl = baseUrl,
                allowLoopbackForTest = true
            )

            var capturedPath: String? = null
            var capturedRouter: String? = null
            var capturedBody: JsonObject? = null
            val kugouTransport = object : KugouTransport {
                override suspend fun call(
                    path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                    host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
                ): ApiResponse {
                    capturedPath = path
                    capturedRouter = headers["x-router"]
                    capturedBody = body
                    assertEquals("POST", method)
                    assertEquals("https://gateway.kugou.com", host)
                    assertEquals(1, body?.number("partnerid"))
                    assertEquals(DirectQqQrAuthGateway.QQ_LITE_APP_ID, body?.text("third_appid"))
                    assertEquals("QQ_OPENID_123456", body?.text("openid"))
                    assertFalse(body?.text("params").isNullOrBlank())
                    assertFalse(body?.text("pk").isNullOrBlank())
                    return ApiResponse(
                        com.google.gson.JsonParser.parseString(
                            """{"status":1,"error_code":0,"data":{"userid":"99887766","token":"kugou_qq_token_ok","t1":"kugou_t1_qq","vip_token":"kugou_vip_tok","nickname":"QQ微风用户","pic":"https://imge.kugou.com/avatar.jpg"}}"""
                        ).asJsonObject
                    )
                }
            }

            val store = MemoryStore()
            val auth = AuthRepository(kugouTransport, store, clock = fixedClock, qqQrGateway = qqGateway)

            // 创建 QQ 二维码并验证参数
            val qrSession = auth.createQqQr()
            assertTrue(qrSession.imageUrl.startsWith("data:image/png;base64,"))
            assertEquals("qrsig_fixture_token_999", qrSession.qrsig)
            assertEquals(KugouSigner.hash33("qrsig_fixture_token_999"), qrSession.ptQrToken)
            assertEquals("sig_login_fixture_123", qrSession.ptLoginSig)

            // 轮询 66 -> 67 -> 0
            val waitRes = auth.pollQqQr(qrSession)
            assertTrue(waitRes is QqQrPollResult.Waiting)
            val scannedRes = auth.pollQqQr(qrSession)
            assertTrue(scannedRes is QqQrPollResult.Scanned)
            val authRes = auth.pollQqQr(qrSession)
            assertTrue(authRes is QqQrPollResult.Authorized)
            val cred = (authRes as QqQrPollResult.Authorized).credential
            assertEquals("QQ_OPENID_123456", cred.openId)
            assertEquals("QQ_ACCESS_TOKEN_XYZ", cred.accessToken)

            // 验证多跳重定向中第 2 跳携带了第 1 跳下发的 p_skey Cookie
            assertEquals(8, qqServer.requestCount)
            val recordedRequests = buildList {
                repeat(8) {
                    add(requireNotNull(qqServer.takeRequest(3, java.util.concurrent.TimeUnit.SECONDS)))
                }
            }
            val loginJumpReq = recordedRequests.last()
            assertTrue(
                "check_sig 下发的 Cookie 必须传递至后续重定向跳",
                loginJumpReq.getHeader("Cookie").orEmpty().contains("p_skey=pskey_hop1_ok")
            )

            // 使用 QQ 凭证换取酷狗概念版会话
            val loginSuccess = auth.loginByQq(cred.openId, cred.accessToken)
            assertEquals("/v6/login_by_openplat", capturedPath)
            assertEquals("login.user.kugou.com", capturedRouter)
            assertNotNull(capturedBody)
            assertEquals("QQ 扫码换取酷狗会话必须关闭 force_login=1 防顶号", 0, capturedBody?.number("force_login"))
            assertEquals("99887766", loginSuccess.session.userId)
            assertEquals("kugou_qq_token_ok", loginSuccess.session.token)
            assertEquals("kugou_t1_qq", loginSuccess.session.t1)
            assertEquals("kugou_vip_tok", loginSuccess.session.vipToken)
            assertEquals(LoginChannel.QQ, loginSuccess.session.resolvedLoginChannel())
            assertEquals("QQ微风用户", loginSuccess.profile.nickname)
        }
    }

    @Test fun qqQrPollHandlesExpiredAndRefusedStates() = kotlinx.coroutines.test.runTest {
        okhttp3.mockwebserver.MockWebServer().use { qqServer ->
            val baseUrl = "http://127.0.0.1:${qqServer.port}"
            qqServer.enqueue(
                okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(200)
                    .setBody("ptuiCB('65','0','','0','二维码已失效。','')")
            )
            qqServer.enqueue(
                okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(200)
                    .setBody("ptuiCB('68','0','','0','本次登录已被拒绝','')")
            )

            val gateway = DirectQqQrAuthGateway(
                mAuthorizeBaseUrl = baseUrl,
                ptLoginBaseUrl = baseUrl,
                allowLoopbackForTest = true
            )
            val dummySession = QqQrSession(
                imageUrl = "data:image/png;base64,AA==",
                expiresAt = System.currentTimeMillis() + 60_000L,
                qrsig = "sig",
                ptQrToken = KugouSigner.hash33("sig"),
                ptLoginSig = "login_sig",
                ptOpenLoginData = "appid=716027609",
                xloginUrl = "$baseUrl/cgi-bin/xlogin?appid=716027609",
                cookies = mapOf("qrsig" to "sig", "pt_login_sig" to "login_sig")
            )

            val expired = gateway.pollQqQr(dummySession)
            assertTrue(expired is QqQrPollResult.Expired)
            val refused = gateway.pollQqQr(dummySession)
            assertTrue(refused is QqQrPollResult.Refused)
            assertEquals("本次登录已被拒绝", (refused as QqQrPollResult.Refused).message)
        }
    }

    @Test fun resolvePlaybackRefusesWrongTrackSubstitutionAndAllowsStrictSameTrackMigration() = kotlinx.coroutines.test.runTest {
        val store = MemoryStore()
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse = ApiResponse(JsonObject())

            override suspend fun callAdvanced(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?,
                sign: Boolean, includeDefaultParams: Boolean
            ): ApiResponse {
                when (path) {
                    "/v2/get_res_privilege/lite" -> {
                        val reqStr = body?.toString().orEmpty().lowercase()
                        return if (reqStr.contains("dead1111111111111111111111111111")) {
                            ApiResponse(
                                com.google.gson.JsonParser.parseString(
                                    """{"status":1,"data":[{"hash":"dead1111111111111111111111111111","status":0,"privilege":5,"publish":0,"relate_goods":[{"hash":"dead1111111111111111111111111111","level":2,"privilege":5,"status":0}]}]}"""
                                ).asJsonObject
                            )
                        } else {
                            ApiResponse(com.google.gson.JsonParser.parseString("""{"status":1,"data":[]}""").asJsonObject)
                        }
                    }
                    "/v2/search/song" -> {
                        val kw = query["keyword"].orEmpty()
                        if (kw.contains("普通人生")) {
                            // 仅存在其他歌手的说唱新版、以及同歌手但版本/时长不符的候选，绝不可用于替身播放
                            val mock = """
                                {
                                    "status": 1,
                                    "data": {
                                        "total": 4,
                                        "lists": [
                                            {"SongName": "普通人生 (说唱新版)", "SingerName": "海洋计划", "SingerId": [9006], "FileHash": "aa111111111111111111111111111111", "Duration": 196, "Privilege": 10, "IsOriginal": 1},
                                            {"SongName": "普通人生 (Live)", "SingerName": "海洋Bo", "SingerId": [9001], "FileHash": "aa222222222222222222222222222222", "Duration": 195, "Privilege": 10},
                                            {"SongName": "普通人生 (说唱新版)", "SingerName": "海洋Bo", "SingerId": [9001], "FileHash": "aa333333333333333333333333333333", "Duration": 195, "Privilege": 10},
                                            {"SongName": "普通人生", "SingerName": "海洋Bo", "SingerId": [9001], "FileHash": "aa444444444444444444444444444444", "Duration": 120, "Privilege": 10}
                                        ]
                                    }
                                }
                            """.trimIndent()
                            return ApiResponse(com.google.gson.JsonParser.parseString(mock).asJsonObject)
                        }
                        if (kw.contains("晴天")) {
                            val mock = """
                                {
                                    "status": 1,
                                    "data": {
                                        "total": 1,
                                        "lists": [
                                            {"SongName": "晴天", "SingerName": "周杰伦", "SingerId": [3521], "FileHash": "bbbb2222222222222222222222222222", "SQFileHash": "bbbb3333333333333333333333333333", "Duration": 270, "Privilege": 10, "IsOriginal": 1}
                                        ]
                                    }
                                }
                            """.trimIndent()
                            return ApiResponse(com.google.gson.JsonParser.parseString(mock).asJsonObject)
                        }
                    }
                    "/v6/priv_url" -> {
                        val reqHash = body?.getAsJsonObject("resource")?.get("hash")?.asString.orEmpty().lowercase()
                        if (reqHash.startsWith("aa")) {
                            // 如果错误放行了任何非法替身，此处返回 URL 会让测试立刻捕获漏洞
                            val wrongResp = """{"status":1,"priv_status":1,"file_size":4000000,"bitrate":128,"extname":"mp3","url":["https://wrong.kugou.com/rap_new_version.mp3"]}"""
                            return ApiResponse(com.google.gson.JsonParser.parseString(wrongResp).asJsonObject)
                        }
                        if (reqHash == "bbbb2222222222222222222222222222" || reqHash == "bbbb3333333333333333333333333333") {
                            val okResp = """{"status":1,"priv_status":1,"file_size":28000000,"bitrate":920,"extname":"flac","url":["https://vip.kugou.com/qingtian_migrated.flac"]}"""
                            return ApiResponse(com.google.gson.JsonParser.parseString(okResp).asJsonObject)
                        }
                    }
                }
                return ApiResponse(JsonObject())
            }
        }
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        // 1. 下架曲目「海洋Bo - 普通人生」绝不可被静默替换为「海洋计划 - 普通人生 (说唱新版)」或跨版本/跨时长曲目
        val delistedSong = Song(
            id = "delisted_1",
            hash = "dead1111111111111111111111111111",
            title = "普通人生",
            artist = "海洋Bo",
            artistId = "9001",
            durationMs = 195_000L
        )
        var capturedError: Throwable? = null
        try {
            repo.resolvePlayback(delistedSong, com.concept.music.data.model.AudioQuality.STANDARD)
        } catch (t: Throwable) {
            capturedError = t
        }
        assertTrue("下架曲目必须明确失败报错而非偷梁换柱播放其他歌曲", capturedError is ApiFailure)
        assertTrue(
            "错误信息应明确提示暂无播放版权或已下架，实际=${capturedError?.message}",
            capturedError?.message.orEmpty().contains("暂无播放版权")
        )

        // 2. 同歌手、同歌名、同版本且时长一致 (±15s) 的合法版权迁移 Hash 允许成功自愈播放
        val migratedOldSong = Song(
            id = "old_qingtian",
            hash = "cccc1111111111111111111111111111",
            title = "晴天",
            artist = "周杰伦",
            artistId = "3521",
            durationMs = 269_000L,
            isLossless = true
        )
        val migratedResult = repo.resolvePlayback(migratedOldSong, com.concept.music.data.model.AudioQuality.LOSSLESS)
        assertEquals("https://vip.kugou.com/qingtian_migrated.flac", migratedResult.url)
        assertTrue(
            "迁移后的 resolvedHash 应来自合法替身而非旧失效 Hash",
            migratedResult.resolvedHash.startsWith("bbbb")
        )
    }

    @Test fun apiResponseNormalizesErrorKeysSkipsBlankShortCircuitAndSupportsNestedStatus() {
        // 1. 当 error_msg 为空串 "" 且实际错误信息在 errmsg / error 中时，不得被空串短路或落入“酷狗接口未确认成功”
        val blankShortCircuitJson = com.google.gson.JsonParser.parseString(
            """{"status":0,"error_code":30001,"error_msg":"","errmsg":"参数签名校验未通过"}"""
        ).asJsonObject
        val r1 = ApiResponse(blankShortCircuitJson)
        assertFalse(r1.success)
        try {
            r1.requireSuccess()
            fail("应当抛出 ApiFailure")
        } catch (e: ApiFailure) {
            assertEquals(30001, e.code)
            assertEquals("参数签名校验未通过", e.message)
            assertFalse(e.message.orEmpty().contains("未确认"))
        }

        // 2. 20028 风控常以 error 字段下发描述，且 ssa_code 可能位于 JSON 体中
        val riskJson = com.google.gson.JsonParser.parseString(
            """{"status":0,"errcode":20028,"error":"本次请求需要验证","ssa_code":"evt_body_99"}"""
        ).asJsonObject
        val r2 = ApiResponse(riskJson)
        try {
            r2.requireSuccess()
            fail("应当抛出 20028 ApiFailure")
        } catch (e: ApiFailure) {
            assertEquals(20028, e.code)
            assertEquals("本次请求需要验证", e.message)
            assertEquals("evt_body_99", e.eventId)
        }

        // 3. 20018 同样应被识别为需要自动续期的会话错误，HTTP 502 无错误文案时应给出明确网关状态说明
        val tokenErr = ApiFailure(20018, "token expired")
        assertTrue(tokenErr.invalidSession)
        val gw502 = ApiResponse(JsonObject(), httpCode = 502)
        assertTrue(gw502.resolveErrorMessage().contains("502"))
        assertFalse(gw502.resolveErrorMessage().contains("酷狗接口未确认成功"))

        // 4. 外层网关包装 {"data":{"status":1,"info":[]}} 应被正确识别为成功
        val wrappedOk = ApiResponse(
            com.google.gson.JsonParser.parseString("""{"data":{"status":1,"info":[]}}""").asJsonObject
        )
        assertTrue(wrappedOk.success)
        assertSame(wrappedOk, wrappedOk.requireSuccess())
    }

    @Test fun transportFailoverSwitchesOnGateway5xxAnd429WhilePreservingDeterministic20028() {
        assertEquals("单主机并发上限应收敛至 8 以防网关瞬时限流", 8, NetworkClientProvider.sharedDispatcher.maxRequestsPerHost)

        // HTTP 502 / 429 / 空响应应触发备用网关容灾
        assertTrue(DirectKugouTransport.shouldFailoverToNextEndpoint(ApiResponse(JsonObject(), httpCode = 502)))
        assertTrue(DirectKugouTransport.shouldFailoverToNextEndpoint(ApiResponse(JsonObject(), httpCode = 429)))
        assertTrue(DirectKugouTransport.shouldFailoverToNextEndpoint(ApiResponse(JsonObject(), httpCode = 200)))

        // 明确的业务状态码（20028 安全验证、20010/20018 登录态失效）绝不重复盲目打备用网关
        val challenge403 = ApiResponse(
            com.google.gson.JsonParser.parseString("""{"status":0,"error_code":20028,"error":"需要验证"}""").asJsonObject,
            ssaCode = "ssa_1",
            httpCode = 403
        )
        assertFalse(DirectKugouTransport.shouldFailoverToNextEndpoint(challenge403))
        val invalidTokenResp = ApiResponse(
            com.google.gson.JsonParser.parseString("""{"status":0,"error_code":20018}""").asJsonObject,
            httpCode = 200
        )
        assertFalse(DirectKugouTransport.shouldFailoverToNextEndpoint(invalidTokenResp))

        // kugouvip.kugou.com 与 verifyservice.kugou.com 均应具备 gateway + gatewayretry 备份路由
        val vipEndpoints = DirectKugouTransport.buildCandidateEndpoints("https://kugouvip.kugou.com", emptyMap(), allowCleartextFallback = false)
        assertTrue(vipEndpoints.size >= 3)
        assertTrue(vipEndpoints.any { it.first == "https://gateway.kugou.com" && it.second["x-router"] == "kugouvip.kugou.com" })
        assertTrue(vipEndpoints.any { it.first == "https://gatewayretry.kugou.com" && it.second["x-router"] == "kugouvip.kugou.com" })

        val verifyEndpoints = DirectKugouTransport.buildCandidateEndpoints("https://verifyservice.kugou.com", emptyMap(), allowCleartextFallback = false)
        assertTrue(verifyEndpoints.size >= 3)
        assertTrue(verifyEndpoints.any { it.first == "https://verifyservice.kugou.com" })
    }

    @Test fun verificationCoordinatorExecuteTargetsVerifyServiceHostWithRealDeviceMid() = kotlinx.coroutines.test.runTest {
        var capturedVerifyInfoHost = ""
        var capturedVerifyInfoClientVer = ""
        var capturedVerifySubmitHost = ""
        var capturedVerifySubmitPk = ""

        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse {
                return when {
                    path.endsWith("get_verify_info") -> {
                        capturedVerifyInfoHost = host
                        capturedVerifyInfoClientVer = query["clientver"].orEmpty()
                        ApiResponse(com.google.gson.JsonParser.parseString("""{"status":1,"data":{"v_type":93}}""").asJsonObject)
                    }
                    path.endsWith("verify_user_info") -> {
                        capturedVerifySubmitHost = host
                        capturedVerifySubmitPk = body?.text("pk").orEmpty()
                        ApiResponse(com.google.gson.JsonParser.parseString("""{"status":1,"error_code":0}""").asJsonObject)
                    }
                    else -> ApiResponse(JsonObject())
                }
            }
        }
        val coordinator = VerificationCoordinator(
            transport = transport,
            deviceProvider = { DeviceIdentity("guid_real", "987654321", "Pixel", dfid = "dfid_real_123") }
        )
        var attempts = 0
        val out = coordinator.execute(KugouSession("123", "tok_abc"), interactive = true) {
            attempts++
            if (attempts == 1) throw ApiFailure(20028, "需要验证", "evt_2026")
            "recovered_ok"
        }
        assertEquals("recovered_ok", out)
        assertEquals(2, attempts)
        assertEquals("https://verifyservice.kugou.com", capturedVerifyInfoHost)
        assertEquals("11510", capturedVerifyInfoClientVer)
        assertEquals("https://verifyservice.kugou.com", capturedVerifySubmitHost)
        assertTrue(capturedVerifySubmitPk.isNotBlank() && capturedVerifySubmitPk == capturedVerifySubmitPk.uppercase())
    }

    @Test fun playbackResolverNeverSynthesizesFakeMd5DfidAndUsesSingleFlightRegistration() = kotlinx.coroutines.test.runTest {
        var registerCalls = 0
        val store = object : SessionStore by MemoryStore() {
            var currentDfid = "-"
            var registered = false
            override fun device() = DeviceIdentity("g_boot", "10086", "dev", dfid = currentDfid)
            override fun isDfidRegistered() = registered
            override fun saveDfid(dfid: String) {
                currentDfid = dfid
                registered = true
            }
        }
        val capturedPrivDfids = mutableListOf<String>()
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse = ApiResponse(JsonObject())

            override suspend fun requestRawBytes(
                path: String, session: KugouSession?, query: Map<String, String>, rawBody: String?,
                host: String, method: String, headers: Map<String, String>, sign: Boolean,
                includeDefaultParams: Boolean, device: DeviceIdentity?
            ): ByteArray {
                if (path == "/risk/v2/r_register_dev") {
                    registerCalls++
                    kotlinx.coroutines.delay(50L)
                    return """{"status":1,"data":{"dfid":"dfid_server_real_88"}}""".toByteArray(Charsets.UTF_8)
                }
                return ByteArray(0)
            }

            override suspend fun callAdvanced(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?,
                sign: Boolean, includeDefaultParams: Boolean
            ): ApiResponse {
                if (path == "/v6/priv_url") {
                    capturedPrivDfids += query["dfid"].orEmpty()
                    val mockPriv = """{"status":1,"priv_status":1,"file_size":8000000,"bitrate":320,"extname":"mp3","url":["https://vip.kugou.com/track.mp3"]}"""
                    return ApiResponse(com.google.gson.JsonParser.parseString(mockPriv).asJsonObject)
                }
                return ApiResponse(JsonObject())
            }
        }
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)

        // 1. 并发调用 registerDevice 只发起一次真实网络请求
        coroutineScope {
            val d1 = async { auth.registerDevice(forceRefresh = false) }
            val d2 = async { auth.registerDevice(forceRefresh = false) }
            assertEquals("dfid_server_real_88", d1.await())
            assertEquals("dfid_server_real_88", d2.await())
        }
        assertEquals(1, registerCalls)

        // 2. 当远端风控不可达、dfid 仍为 "-" 时，播放解析器必须严格传 "-"，绝不伪造未注册的 24 位 MD5 字符串
        store.currentDfid = "-"
        store.registered = false
        val offlineDfidRepo = MusicApiRepository(transport, accounts, store::device).apply {
            ensureDfid = { "-" }
        }
        val sampleSong = Song(
            id = "s_dfid_check",
            hash = "99991111222233334444555566667777",
            title = "测试曲目",
            artist = "测试歌手",
            durationMs = 200_000L
        )
        offlineDfidRepo.resolvePlayback(sampleSong, com.concept.music.data.model.AudioQuality.HIGH)
        assertEquals(listOf("-"), capturedPrivDfids)
    }

    @Test fun userPlaylistsFallsBackToDirectServicePathAndCachedSnapshotsDegradeSilently() = kotlinx.coroutines.test.runTest {
        val store = MemoryStore()
        var getAllListAttempt = 0
        var myInfoAttempt = 0
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse {
                return when (path) {
                    "/v7/get_all_list" -> {
                        getAllListAttempt++
                        ApiResponse(com.google.gson.JsonParser.parseString("""{"status":0,"errcode":50001}""").asJsonObject)
                    }
                    "/cloudlist.service/v7/get_all_list" -> {
                        getAllListAttempt++
                        ApiResponse(
                            com.google.gson.JsonParser.parseString(
                                """{"status":1,"data":{"total_ver":12,"info":[{"listid":2,"name":"我喜欢","is_def":2,"count":8}]}}"""
                            ).asJsonObject
                        )
                    }
                    "/v3/get_my_info", "/usercenter.kugou.com/v3/get_my_info" -> {
                        myInfoAttempt++
                        if (myInfoAttempt <= 2) {
                            ApiResponse(
                                com.google.gson.JsonParser.parseString(
                                    """{"status":1,"data":{"userid":"123","nickname":"微风乐迷","pic":""}}"""
                                ).asJsonObject
                            )
                        } else {
                            ApiResponse(JsonObject(), httpCode = 503)
                        }
                    }
                    else -> ApiResponse(JsonObject(), httpCode = 503)
                }
            }
        }
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        // 1. /v7/get_all_list 失败时自动回退 /cloudlist.service/v7/get_all_list 成功拿到歌单
        val lists = repo.userPlaylists()
        assertEquals(2, getAllListAttempt)
        assertEquals(1, lists.size)
        assertEquals("我喜欢", lists.first().title)

        // 2. 本地已有账号资料快照时，后续静默刷新遭遇 503 抖动不向 UI 暴露报错文案
        val ctx = accounts.context()!!
        accounts.refreshProfile(ctx)
        assertEquals("微风乐迷", accounts.state.value.profile?.nickname)
        assertNull(accounts.state.value.message)

        myInfoAttempt = 10 // 后续调用全部模拟 503
        accounts.refreshProfile(ctx)
        assertEquals("微风乐迷", accounts.state.value.profile?.nickname)
        assertNull("已有本地资料快照时后台刷新抖动应静默降级", accounts.state.value.message)
    }
}
