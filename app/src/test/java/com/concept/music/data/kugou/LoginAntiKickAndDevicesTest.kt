package com.concept.music.data.kugou

import androidx.lifecycle.viewModelScope
import com.concept.music.data.model.LoginDeviceItem
import com.concept.music.ui.viewmodel.LibraryViewModel
import com.concept.music.ui.viewmodel.LoginTabs
import com.concept.music.ui.viewmodel.mergeWithCurrentLocalDeviceFallback
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class LoginAntiKickAndDevicesTest {

    @Test
    fun legacySessionJsonDeserializesSafelyWithoutCorruptingPlatOrThrowingNpe() {
        val legacyJson = """{"userId":"123456","token":"legacy_tok","t1":"legacy_t1","vipToken":"legacy_vip"}"""
        val restored = KugouSigner.gson.fromJson(legacyJson, KugouSession::class.java)
        assertEquals("123456", restored.userId)
        assertEquals("legacy_tok", restored.token)
        assertNull("旧版 JSON 缺少 loginChannel 时应反序列化为 null 而非崩溃", restored.loginChannel)
        assertNull("旧版 JSON 缺少 loginPlat 时应反序列化为 null 而非 0", restored.loginPlat)
        assertEquals(LoginChannel.LEGACY, restored.resolvedLoginChannel())
        assertEquals("旧版会话应安全回退 plat=1 而绝不能退化为 0", 1, restored.resolvedLoginPlat())
        assertFalse(restored.isQrWebSession())

        val qrSession = KugouSession(
            userId = "8888",
            token = "qr_tok",
            loginChannel = LoginChannel.QR_WEB.name,
            loginPlat = 4
        )
        val roundTripped = KugouSigner.gson.fromJson(KugouSigner.gson.toJson(qrSession), KugouSession::class.java)
        assertEquals(LoginChannel.QR_WEB, roundTripped.resolvedLoginChannel())
        assertEquals(4, roundTripped.resolvedLoginPlat())
        assertTrue(roundTripped.isQrWebSession())
    }

    @Test
    fun kugouQrLoginNeverCallsRefreshPlat1AndPersistsQrChannelPlat4() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var refreshCalls = 0
        var checkCalls = 0
        val store = MemoryStore().apply {
            rows = emptyList()
            activeKey = null
            sessions.clear()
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
            ): ApiResponse {
                return when (path) {
                    "/v2/qrcode" -> {
                        assertEquals("4", query["plat"])
                        response("""{"status":1,"data":{"qrcode":"qr_key_01","qrcode_img":"AA==","expire":120}}""")
                    }
                    "/v2/get_userinfo_qrcode" -> {
                        checkCalls++
                        assertEquals("4", query["plat"])
                        assertEquals("3116", query["appid"])
                        response("""{"status":1,"data":{"status":4,"userid":"777001","token":"qr_valid_token","nickname":"扫码乐迷","pic":"https://imge.kugou.com/a.jpg"}}""")
                    }
                    "/v5/login_by_token" -> {
                        refreshCalls++
                        error("酷狗扫码成功后绝不允许补刀调用 /v5/login_by_token")
                    }
                    else -> response("""{"status":1,"data":{}}""")
                }
            }
        }
        var vm: LibraryViewModel? = null
        try {
            val auth = AuthRepository(transport, store)
            val accounts = AccountRepository(store, auth, transport)
            val verification = VerificationCoordinator(transport)
            val vip = VipRepository(transport, accounts, verification)
            val model = LibraryViewModel(accounts, auth, vip, verification).also { vm = it }
            model.onForeground(true)
            model.openLogin()
            model.chooseTab(LoginTabs.KUGOU_QR)
            advanceTimeBy(3_000L)
            runCurrent()

            assertTrue("应已轮询酷狗二维码状态", checkCalls >= 1)
            assertEquals("酷狗扫码成功后必须 0 次调用 /v5/login_by_token", 0, refreshCalls)
            assertTrue(model.login.value.completed)
            assertEquals(AuthState.READY, accounts.state.value.auth)
            val savedSession = store.session("777001")
            assertNotNull(savedSession)
            assertEquals("qr_valid_token", savedSession?.token)
            assertEquals(LoginChannel.QR_WEB, savedSession?.resolvedLoginChannel())
            assertEquals(4, savedSession?.resolvedLoginPlat())
            model.onForeground(false)
        } finally {
            withContext(NonCancellable) {
                vm?.viewModelScope?.coroutineContext?.get(Job)?.cancelAndJoin()
            }
            Dispatchers.resetMain()
        }
    }

    @Test
    fun qqQrLoginUsesForceLoginZeroAndNeverCallsPostLoginRefresh() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var refreshCalls = 0
        var capturedForceLogin: Int? = null
        val store = MemoryStore().apply {
            rows = emptyList()
            activeKey = null
            sessions.clear()
        }
        val fakeQqGateway = object : QqQrAuthGateway {
            override suspend fun createQqQr(): QqQrSession = QqQrSession(
                imageUrl = "data:image/png;base64,AA==",
                expiresAt = System.currentTimeMillis() + 120_000L,
                qrsig = "qq_sig_1",
                ptQrToken = 12345,
                ptLoginSig = "login_sig_1",
                ptOpenLoginData = "appid=716027609",
                xloginUrl = "https://xui.ptlogin2.qq.com/cgi-bin/xlogin",
                cookies = mapOf("qrsig" to "qq_sig_1")
            )

            override suspend fun pollQqQr(session: QqQrSession): QqQrPollResult =
                QqQrPollResult.Authorized(QqOAuthCredential(openId = "OPENID_OK", accessToken = "ACCESS_OK"))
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
            ): ApiResponse {
                return when (path) {
                    "/v6/login_by_openplat" -> {
                        capturedForceLogin = body?.number("force_login")
                        response("""{"status":1,"data":{"userid":"888002","token":"qq_valid_token","t1":"qq_t1","vip_token":"qq_vip","nickname":"QQ乐迷"}}""")
                    }
                    "/v5/login_by_token" -> {
                        refreshCalls++
                        error("QQ 扫码登录后绝不允许补刀调用 /v5/login_by_token")
                    }
                    else -> response("""{"status":1,"data":{}}""")
                }
            }
        }
        var vm: LibraryViewModel? = null
        try {
            val auth = AuthRepository(transport, store, qqQrGateway = fakeQqGateway)
            val accounts = AccountRepository(store, auth, transport)
            val verification = VerificationCoordinator(transport)
            val vip = VipRepository(transport, accounts, verification)
            val model = LibraryViewModel(accounts, auth, vip, verification).also { vm = it }
            model.onForeground(true)
            model.openLogin()
            model.chooseTab(LoginTabs.QQ_QR)
            advanceTimeBy(3_000L)
            runCurrent()

            assertEquals("QQ 开放平台登录必须传 force_login=0 关闭强制顶号", 0, capturedForceLogin)
            assertEquals("QQ 扫码成功后必须 0 次调用 /v5/login_by_token", 0, refreshCalls)
            assertTrue(model.login.value.completed)
            val savedSession = store.session("888002")
            assertNotNull(savedSession)
            assertEquals(LoginChannel.QQ, savedSession?.resolvedLoginChannel())
            assertEquals("qq_valid_token", savedSession?.token)
            model.onForeground(false)
        } finally {
            withContext(NonCancellable) {
                vm?.viewModelScope?.coroutineContext?.get(Job)?.cancelAndJoin()
            }
            Dispatchers.resetMain()
        }
    }

    @Test
    fun coldStartTrustsLocalSessionAndProactiveRefreshDoesNotHitLoginByToken() = runTest {
        var refreshCalls = 0
        var myInfoCalls = 0
        val store = MemoryStore().apply {
            rows = listOf(SavedAccount("555", "冷启动老用户", needsLogin = false))
            activeKey = "555"
            sessions.clear()
            sessions["555"] = KugouSession(
                userId = "555",
                token = "qr_cached_tok",
                vipToken = null,
                loginChannel = LoginChannel.QR_WEB.name,
                loginPlat = 4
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
            ): ApiResponse {
                return when (path) {
                    "/v5/login_by_token" -> {
                        refreshCalls++
                        error("冷启动或非失效态不得主动触发 /v5/login_by_token")
                    }
                    "/v3/get_my_info" -> {
                        myInfoCalls++
                        response("""{"status":1,"data":{"userid":"555","nickname":"冷启动老用户"}}""")
                    }
                    else -> response("""{"status":1,"data":{}}""")
                }
            }
        }
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)

        // 1. 初始化直接信任本地有效会话进入 READY
        assertEquals(AuthState.READY, accounts.state.value.auth)
        accounts.restore()
        assertEquals(AuthState.READY, accounts.state.value.auth)
        assertEquals(0, refreshCalls)

        // 2. 轻量只读资料同步正常走已有 token，不触发 /v5/login_by_token
        val ctx = accounts.context()!!
        accounts.refreshProfile(ctx)
        assertEquals(1, myInfoCalls)
        assertEquals(0, refreshCalls)

        // 3. 模拟 VipManager.onVipActivated 在 vipToken 为空时旁路调用 refreshSession(ctx)（非 20010/20018 失效场景）
        val reused = accounts.refreshSession(ctx)
        assertEquals("qr_cached_tok", reused.token)
        assertEquals("非失效态旁路刷新不得偷偷发 /v5/login_by_token 把扫码会话刷成 plat=1", 0, refreshCalls)
    }

    @Test
    fun onDemandRefreshPreservesQrPlat4IsSingleFlightAndNeverLoops() = runTest {
        val fixedClock = Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC)
        val refreshCalls = AtomicInteger(0)
        val capturedRefreshPlats = mutableListOf<Int?>()
        val store = MemoryStore().apply {
            rows = listOf(SavedAccount("666", "扫码用户", needsLogin = false))
            activeKey = "666"
            sessions.clear()
            sessions["666"] = KugouSession(
                userId = "666",
                token = "expired_qr_tok",
                loginChannel = LoginChannel.QR_WEB.name,
                loginPlat = 4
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
            ): ApiResponse {
                if (path == "/v5/login_by_token") {
                    delay(40L)
                    refreshCalls.incrementAndGet()
                    synchronized(capturedRefreshPlats) { capturedRefreshPlats += body?.number("plat") }
                    return response("""{"status":1,"data":{"userid":"666","token":"fresh_qr_tok","t1":"t1_new"}}""")
                }
                return response("""{"status":1,"data":{}}""")
            }
        }
        val auth = AuthRepository(transport, store, clock = fixedClock)
        val accounts = AccountRepository(store, auth, transport, clock = fixedClock)
        val ctx = accounts.context()!!

        // 1. 5 个并发请求同时遭遇 20018，单飞互斥锁只发 1 次 /v5/login_by_token，且严格沿用 plat=4
        val results = coroutineScope {
            List(5) { idx ->
                async {
                    accounts.authenticated(ctx) { session ->
                        if (session.token == "expired_qr_tok") {
                            throw ApiFailure(20018, "token expired")
                        }
                        "ok_${idx}_${session.token}"
                    }
                }
            }.awaitAll()
        }
        assertEquals(1, refreshCalls.get())
        assertEquals(listOf(4), capturedRefreshPlats)
        assertTrue(results.all { it.endsWith("fresh_qr_tok") })
        val updated = store.session("666")!!
        assertEquals("续签后必须继续保持 QR_WEB 通道", LoginChannel.QR_WEB, updated.resolvedLoginChannel())
        assertEquals("续签后必须继续保持 plat=4 而非被刷成 plat=1", 4, updated.resolvedLoginPlat())

        // 2. 即使业务持续报 20010，authenticated 也最多重试 1 次，严防死循环
        var bizAttempts = 0
        val err = runCatching {
            accounts.authenticated(ctx) {
                bizAttempts++
                throw ApiFailure(20010, "always 20010")
            }
        }.exceptionOrNull()
        assertTrue(err is ApiFailure)
        assertEquals("单次 authenticated 最多尝试 2 次（首调 + 1 次重试），绝不死循环", 2, bizAttempts)
        assertEquals("15 秒冷却窗内不重复轰炸 /v5/login_by_token", 1, refreshCalls.get())
    }

    @Test
    fun concurrentInvalidSessionRefreshFailureCallsLoginByTokenOnceAndTransitionsToNeedsLogin() = runTest {
        val refreshCalls = AtomicInteger(0)
        val store = MemoryStore().apply {
            rows = listOf(SavedAccount("777", "失效用户", needsLogin = false))
            activeKey = "777"
            sessions.clear()
            sessions["777"] = KugouSession("777", "dead_tok", loginChannel = LoginChannel.QR_WEB.name, loginPlat = 4)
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
            ): ApiResponse {
                if (path == "/v5/login_by_token") {
                    delay(30L)
                    refreshCalls.incrementAndGet()
                    return response("""{"status":0,"error_code":20010,"error_msg":"session revoked"}""")
                }
                return response("""{"status":0,"error_code":20010}""")
            }
        }
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val ctx = accounts.context()!!

        coroutineScope {
            List(5) {
                async {
                    runCatching {
                        accounts.authenticated(ctx) { throw ApiFailure(20010, "expired") }
                    }
                }
            }.awaitAll()
        }
        assertEquals("并发失效后首个 /v5/login_by_token 确认 20010 置 NEEDS_LOGIN，后续等待协程不得再次轰炸接口", 1, refreshCalls.get())
        assertEquals(AuthState.NEEDS_LOGIN, accounts.state.value.auth)
        assertTrue(accounts.state.value.current?.needsLogin == true)
    }

    @Test
    fun registerDevicePayloadUsesRealHardwareMetaAppid3116AndIsolatesThreeFlavors() {
        val store = MemoryStore()
        val auth = AuthRepository(ScriptedTransport { _, _, _ -> error("no call") }, store)

        val phoneIdentity = DeviceIdentity(
            guid = generateFlavorScopedGuid("phone", "same-seed"),
            mid = "111",
            dev = generateFlavorScopedDev("phone"),
            brand = "OPPO",
            manufacturer = "OPPO",
            model = "PGFM10",
            deviceCode = "OP5D0BL1",
            flavor = "phone"
        )
        val tabletIdentity = DeviceIdentity(
            guid = generateFlavorScopedGuid("tablet", "same-seed"),
            mid = "222",
            dev = generateFlavorScopedDev("tablet"),
            brand = "OPPO",
            manufacturer = "OPPO",
            model = "PGFM10",
            deviceCode = "OP5D0BL1",
            flavor = "tablet"
        )
        val carIdentity = DeviceIdentity(
            guid = generateFlavorScopedGuid("car", "same-seed"),
            mid = "333",
            dev = generateFlavorScopedDev("car"),
            brand = "OPPO",
            manufacturer = "OPPO",
            model = "PGFM10",
            deviceCode = "OP5D0BL1",
            flavor = "car"
        )

        val phonePayload = auth.buildRegisterDevicePayload(phoneIdentity, "10086")
        val tabletPayload = auth.buildRegisterDevicePayload(tabletIdentity, "10086")
        val carPayload = auth.buildRegisterDevicePayload(carIdentity, "10086")

        assertEquals("OPPO", phonePayload.text("brand"))
        assertEquals("OPPO", phonePayload.text("manufacturer"))
        assertEquals("PGFM10", phonePayload.text("model"))
        assertEquals("OP5D0BL1", phonePayload.text("device"))
        assertEquals("3116", phonePayload.text("appid"))
        assertNotEquals("绝不能硬编码假 Redmi", "Redmi", phonePayload.text("brand"))
        assertNotEquals("绝不能硬编码假 marble", "marble", phonePayload.text("device"))
        assertNotEquals("绝不能错写 appid=1014", "1014", phonePayload.text("appid"))
        assertEquals(false, phonePayload.get("accelerometer").asBoolean)

        // 三端变体隔离：guid / dev / deviceCode / model 均互不相同，防止三端互踢
        assertEquals(setOf(phoneIdentity.guid, tabletIdentity.guid, carIdentity.guid).size, 3)
        assertTrue(phoneIdentity.dev.startsWith("PH") && phoneIdentity.dev.length == 10)
        assertTrue(tabletIdentity.dev.startsWith("TB") && tabletIdentity.dev.length == 10)
        assertTrue(carIdentity.dev.startsWith("CR") && carIdentity.dev.length == 10)
        assertEquals("OP5D0BL1-tablet", tabletPayload.text("device"))
        assertEquals("OP5D0BL1-car", carPayload.text("device"))
        assertTrue(tabletPayload.text("model").orEmpty().contains("Tablet"))
        assertTrue(carPayload.text("model").orEmpty().contains("Car"))
    }

    @Test
    fun loginDevicesParserDoesNotShortCircuitOuterBucketContainerAndExtractsAllPlatforms() {
        // 复现关键 Bug：外层 data 同时携带本机 mid/dev_name 与分组桶 other_devs / pc / mobile / car / tv
        val bucketWithOuterSelfJson = """
            {
              "status": 1,
              "error_code": 0,
              "data": {
                "mid": "self_mid_phone",
                "dev_name": "OPPO PGFM10",
                "appid": "3116",
                "plat": "1",
                "other_devs": [
                  {
                    "t_mid": "official_android_mid",
                    "dev_name": "OPPO Find X8 (官方版)",
                    "t_appid": "1005",
                    "plat": "1",
                    "login_time": 1764652000,
                    "t": "kick_android"
                  },
                  {
                    "t_mid": "iphone_mid_02",
                    "device_model": "iPhone 16 Pro",
                    "os": "iOS 18",
                    "t_appid": "1005",
                    "plat": "2",
                    "login_time": 1764653000,
                    "t": "kick_ios"
                  }
                ],
                "pc": [
                  {
                    "t_mid": "win_pc_mid_03",
                    "device_name": "DESKTOP-WIN11",
                    "t_appid": "1001",
                    "plat": "0",
                    "login_time": 1764654000,
                    "t": "kick_pc"
                  }
                ],
                "extra_terminals": [
                  {
                    "t_mid": "car_mid_04",
                    "dev_name": "HarmonyOS Car",
                    "plat": "car",
                    "t": "kick_car"
                  }
                ]
              }
            }
        """.trimIndent()
        val resp = response(bucketWithOuterSelfJson)
        assertFalse(
            "含分组桶的外层对象绝不可被 isLikelyDeviceObject 判为叶子设备从而短路丢弃其他设备",
            isLikelyDeviceObject(resp.data)
        )

        val parsed = parseLoginDevicesFromResponse(
            resp = resp,
            currentMid = "self_mid_phone",
            defaultChannelAppId = "3116",
            detectedViaStandard = false
        )
        assertEquals(5, parsed.size)
        assertTrue(parsed.any { it.mid == "self_mid_phone" && it.isCurrentDevice })
        assertTrue(parsed.any { it.mid == "official_android_mid" && !it.isCurrentDevice && it.canKickOut })
        assertTrue(parsed.any { it.mid == "iphone_mid_02" && it.deviceType == "ios" && it.canKickOut })
        assertTrue(parsed.any { it.mid == "win_pc_mid_03" && it.deviceType == "windows" && it.canKickOut })
        assertTrue(parsed.any { it.mid == "car_mid_04" && it.deviceType == "car" && it.canKickOut })
    }

    @Test
    fun activeQueuePresenceExtractsMobileTabletCarTvBeyondPcAndRespectsCloudErrors() = runTest {
        val devQueJson = """
            {
              "status": 1,
              "data": {
                "pc": {
                  "device_name": "Office Windows PC",
                  "update_time": 1764651000,
                  "songs": [{"filename": "Song PC"}]
                },
                "mobile": {
                  "mid": "official_mobile_mid_99",
                  "device_name": "Xiaomi 15 官方版",
                  "appid": "1005",
                  "update_time": 1764652000,
                  "songs": [{"filename": "Song Mobile"}]
                },
                "tablet": {
                  "device_name": "iPad Pro",
                  "update_time": 1764652500,
                  "songs": [{"filename": "Song Tablet"}]
                },
                "car": {
                  "device_name": "比亚迪车机",
                  "update_time": 1764653000,
                  "songs": [{"filename": "Song Car"}]
                },
                "tv": {
                  "device_name": "客厅智能电视",
                  "update_time": 1764653500,
                  "songs": [{"filename": "Song TV"}]
                }
              }
            }
        """.trimIndent()
        val presence = parseActiveQueuePresenceDevices(
            devQueResp = response(devQueJson),
            userId = "10086",
            currentMid = "self_mid_local",
            currentFlavorDeviceType = "android",
            existingDevices = listOf(
                LoginDeviceItem(mid = "win_from_get_dev", deviceName = "Office Windows PC", deviceType = "windows")
            )
        )
        // 即使已有 windows 设备，仍必须解析出 mobile / tablet / car / tv 其他在线端（同时不重复添加无 mid 的 windows 兜底项）
        assertFalse("已有 windows 远程设备时不应重复生成无 mid 的 active_windows", presence.any { it.deviceType == "windows" })
        assertTrue(presence.any { it.mid == "official_mobile_mid_99" && it.deviceType == "android" })
        assertTrue(presence.any { it.deviceType == "tablet" && it.deviceName == "iPad Pro" })
        assertTrue(presence.any { it.deviceType == "car" && it.deviceName == "比亚迪车机" })
        assertTrue(presence.any { it.deviceType == "tv" && it.deviceName == "客厅智能电视" })

        // 云端报错时，mergeWithCurrentLocalDeviceFallback 绝不得伪造本机卡片掩盖真实错误
        val onError = mergeWithCurrentLocalDeviceFallback(
            remoteDevices = emptyList(),
            currentMid = "self_mid_local",
            deviceModel = "PGFM10",
            flavorLabel = "手机版",
            deviceType = "android",
            hasCloudError = true
        )
        assertTrue("云端报错时禁止本地伪造本机卡片", onError.isEmpty())

        // QR (plat=4) 会话拉取设备列表时会同步探测 plat=4 通道，且 kickLoginDevice 拒绝合成 active_* 占位项
        val capturedPlats = mutableListOf<Int?>()
        val store = MemoryStore().apply {
            rows = listOf(SavedAccount("10086", "QR用户"))
            activeKey = "10086"
            sessions["10086"] = KugouSession("10086", "qr_tok", loginChannel = LoginChannel.QR_WEB.name, loginPlat = 4)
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
            ): ApiResponse {
                if (path == "/v2/get_dev") {
                    synchronized(capturedPlats) { capturedPlats += body?.number("plat") }
                    return response("""{"status":1,"data":{"list":[]}}""")
                }
                return response("""{"status":1,"data":{}}""")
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
            ): ApiResponse = call(path, session, query, body, host, method, web, headers, device)
        }
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts, store::device)
        repo.fetchLoginDevices()
        assertTrue("QR 扫码会话应同步探测 plat=4 设备通道，实际=$capturedPlats", 4 in capturedPlats)
        assertFalse(repo.kickLoginDevice(LoginDeviceItem(mid = "active_car_10086", deviceName = "车机")))
    }
}
