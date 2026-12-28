package com.concept.music

import com.concept.music.data.kugou.*
import com.concept.music.data.model.LoginDeviceItem
import com.concept.music.service.AudioEffectManager
import com.concept.music.ui.viewmodel.mergeWithCurrentLocalDeviceFallback
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.math.BigInteger

class UserFeedbackFixesRegressionTest {

    private fun resolveProjectRoot(): File {
        val current = File(".").canonicalFile
        return if (File(current, "app/src/main").exists()) current else current.parentFile
    }

    private fun loggedInRepo(
        userId: String = "10086",
        device: DeviceIdentity = DeviceIdentity(
            guid = "a1b2c3d4e5f60718293a4b5c6d7e8f90",
            mid = BigInteger("a1b2c3d4e5f60718293a4b5c6d7e8f90", 16).toString(),
            dev = "device_test_01",
            dfid = "dfid_test_01"
        ),
        handler: (path: String, query: Map<String, String>, body: JsonObject?, host: String, method: String) -> ApiResponse
    ): Pair<MusicApiRepository, MutableList<String>> {
        val calledPaths = mutableListOf<String>()
        val store = object : SessionStore {
            var rows = listOf(SavedAccount(userId = userId, nickname = "测试账号"))
            var activeKey: String? = userId
            val sessions = mutableMapOf(userId to KugouSession(userId = userId, token = "mock_token_v1", t1 = "mock_t1"))
            override fun accounts(): List<SavedAccount> = rows
            override fun saveAccounts(accounts: List<SavedAccount>) { rows = accounts }
            override fun activeId(): String? = activeKey
            override fun setActive(id: String?) { activeKey = id }
            override fun session(id: String): KugouSession? = sessions[id]
            override fun saveSession(session: KugouSession) { sessions[session.userId] = session }
            override fun removeSession(id: String) { sessions.remove(id) }
            override fun device(): DeviceIdentity = device
            override fun saveDfid(dfid: String) = Unit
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
                calledPaths.add(path)
                return handler(path, query, body, host, method)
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
                return handler(path, query, body, host, method)
            }
        }
        val authRepo = AuthRepository(transport, store)
        val accountRepo = AccountRepository(store, authRepo, transport)
        val musicRepo = MusicApiRepository(transport, accountRepo) { store.device() }
        return musicRepo to calledPaths
    }

    // ==================== 问题 1：启动自动续播缓存分片、PCM 缓冲与防爆音 ====================

    @Test
    fun testAudioEffectManagerReleaseSkipsAuxResetWhenNoLegacyEffectsAttached() {
        var auxCallbackCount = 0
        val prevCallback = AudioEffectManager.onAuxEffectChanged
        try {
            AudioEffectManager.onAuxEffectChanged = { _, _ -> auxCallbackCount += 1 }
            // 在未挂载传统 Android 系统混响/低音增强对象时调用 releaseEffects，不应触发 onAuxEffectChanged(0, 0f) 干扰 AudioSink
            AudioEffectManager.releaseEffects()
            assertEquals("无传统系统音效挂载时释放不应误触发 AudioSink aux reset", 0, auxCallbackCount)
        } finally {
            AudioEffectManager.onAuxEffectChanged = prevCallback
        }
    }

    @Test
    fun testStartupAutoResumeBufferCacheAndAntiPopContracts() {
        val root = resolveProjectRoot()

        val cacheCode = File(root, "app/src/main/java/com/concept/music/service/AudioCacheManager.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "AudioCacheManager 应使用 2MB 渐进式缓存分片并支持断点窗口局部缓存探测",
            cacheCode.contains(".setFragmentSize(2L * 1024L * 1024L)") &&
                cacheCode.contains("fun hasPlayableResumeCacheWindow(")
        )

        val serviceCode = File(root, "app/src/main/java/com/concept/music/service/PlaybackService.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "PlaybackService 应采用防欠载 AudioTrack PCM 缓冲窗口 (250ms/600ms/3x) 并开启异步 MediaCodec 缓冲队列",
            serviceCode.contains(".setMinPcmBufferDurationUs(250_000)") &&
                serviceCode.contains(".setMaxPcmBufferDurationUs(600_000)") &&
                serviceCode.contains(".setPcmBufferMultiplicationFactor(3)") &&
                serviceCode.contains(".forceEnableMediaCodecAsynchronousQueueing()")
        )
        assertTrue(
            "PlaybackService 应采用快速起播与防二次缓冲断流护城河 (手机/平板 450ms/2200ms，车机 800ms/2800ms)",
            serviceCode.contains("if (isStandaloneCar) 800 else 450") &&
                serviceCode.contains("if (isStandaloneCar) 2_800 else 2_200")
        )
        assertTrue(
            "PlaybackService onTaskRemoved 在 stopSelf 前应先 pause/stop 促使缓存分片干净落盘",
            serviceCode.contains("p?.pause()") && serviceCode.contains("p?.stop()")
        )

        val vmCode = File(root, "app/src/main/java/com/concept/music/ui/viewmodel/MusicPlayerViewModel.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "MusicPlayerViewModel 应提供零人为延迟单入口启动续播调度、加载态进度插值冻结与 DSP 样本级防爆音淡入机制",
            vmCode.contains("internal fun scheduleStartupAutoPlayIfEligible()") &&
                vmCode.contains("internal var startupAutoPlayDelayMs: Long = 0L") &&
                vmCode.contains("if (isWaitingForAudio)") &&
                vmCode.contains("AudioEffectManager.requestAntiPopFadeIn(") &&
                vmCode.contains("isStartupAutoResume: Boolean = false")
        )

        val appCode = File(root, "app/src/main/java/com/concept/music/ConceptMusicApp.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "ConceptMusicApp 应在冷启动 IO 线程并发加载配置、预热 SimpleCache 并与 ViewModel 复用同一曲目清洗规则",
            appCode.contains("prewarmStartupResumeTrack(") &&
                appCode.contains("AudioCacheManager.getCache(") &&
                appCode.contains("PlaybackCoordinator.sanitizePersistedStartupSong(")
        )

        val queueExtCode = File(root, "app/src/main/java/com/concept/music/ui/viewmodel/MusicPlayerQueueAndHistoryExt.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "起播后缓存目录大小统计应通过去重延迟调度避开起播磁盘 I/O 争抢",
            queueExtCode.contains("AudioCacheManager.scheduleDeferredCacheSizeRefresh(")
        )
        assertTrue(
            "冷启动自动续播应支持单曲快读、全量/局部缓存窗口快播，并将大队列剥离至独立文件存储",
            queueExtCode.contains("saved_current_song_json_") &&
                queueExtCode.contains("tryBuildFullyCachedStartupResult(") &&
                queueExtCode.contains("PlaybackCoordinator.writePersistedQueuePayloadsInIo(")
        )

        val miniBarCode = File(root, "app/src/main/java/com/concept/music/ui/components/MiniPlayerBar.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "MiniPlayerBar 应接收 isLoading 在缓冲期间暂停黑胶空转并绘制外圈旋转缓冲弧",
            miniBarCode.contains("isLoading: Boolean = false") &&
                miniBarCode.contains("isPlaying && !isLoading")
        )

        // 账号设备页独立具体活跃时间展示回归校验
        val accountScreenCode = File(root, "app/src/main/java/com/concept/music/ui/account/AccountScreens.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "AccountsScreen 应通过 formatLoginDeviceActiveTimeLabel 在独立行完整展示具体活跃时间",
            accountScreenCode.contains("formatLoginDeviceActiveTimeLabel(") &&
                accountScreenCode.contains("Icons.Rounded.Schedule")
        )
        val formattedRemote = com.concept.music.ui.account.formatLoginDeviceActiveTimeLabel(
            LoginDeviceItem(
                mid = "dev_1",
                deviceName = "PC",
                platform = "Windows",
                loginTime = "",
                loginTimestampSec = 1764651000L,
                isCurrentDevice = false
            )
        )
        assertTrue("远端设备仅有时间戳时也应格式化出具体日期时间: $formattedRemote", formattedRemote.startsWith("最近活跃：202"))
        val formattedSelf = com.concept.music.ui.account.formatLoginDeviceActiveTimeLabel(
            LoginDeviceItem(
                mid = "self_1",
                deviceName = "Phone",
                platform = "微风音乐 · 手机版",
                loginTime = "当前在线",
                loginTimestampSec = 1764651000L,
                isCurrentDevice = true
            )
        )
        assertTrue("本机设备应同时显示当前在线与具体时间: $formattedSelf", formattedSelf.contains("当前在线") && formattedSelf.contains("202"))
    }

    // ==================== 问题 2：我的页与发现页底部避让悬浮播放条 ====================

    @Test
    fun testLibraryAndHomeBottomPaddingClearsMiniPlayerAndNavBar() {
        val root = resolveProjectRoot()

        val libraryCode = File(root, "app/src/main/java/com/concept/music/ui/library/LibraryScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "LibraryScreen 应计算系统导航栏安全区并叠加 148dp / 124dp 底部留白避免末行歌手与歌单被悬浮播放条遮挡",
            libraryCode.contains("WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()") &&
                libraryCode.contains("navBarBottomPadding + if (adaptiveInfo.isLargeScreenDevice) 124.dp else 148.dp")
        )
        assertTrue(
            "LibraryScreen 末项卡片应隐藏多余底部分割线以保持视觉统一",
            libraryCode.contains("showBottomDivider = idx < currentDisplayPlaylists.lastIndex")
        )

        val homeCode = File(root, "app/src/main/java/com/concept/music/ui/home/HomeScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "HomeScreen 应与我的页保持一致的底部留白标准",
            homeCode.contains("navBarBottomPadding + if (homeAdaptive.isLargeScreenDevice) 124.dp else 148.dp")
        )

        val playlistItemCode = File(root, "app/src/main/java/com/concept/music/ui/components/PlaylistListItem.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "PlaylistListItem 应支持 showBottomDivider 参数控制底部分割线显隐",
            playlistItemCode.contains("showBottomDivider: Boolean = true") &&
                playlistItemCode.contains("if (showBottomDivider)")
        )
    }

    // ==================== 问题 3：已登录设备管理解析、解密、错误透传与本机兜底 ====================

    @Test
    fun testIsMatchingCurrentDeviceMid_SupportsDecimalHexMd5AndGuid() {
        val guid = "0123456789abcdef0123456789abcdef"
        val hexMid = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        val decimalMid = BigInteger(hexMid, 16).toString()

        assertTrue("十进制 MID 精确匹配", isMatchingCurrentDeviceMid(decimalMid, decimalMid, guid))
        assertTrue("32 位十六进制 t_mid 应换算匹配 39 位十进制 currentMid", isMatchingCurrentDeviceMid(hexMid, decimalMid, guid))
        assertTrue("大写十六进制 t_mid 同样应匹配", isMatchingCurrentDeviceMid(hexMid.uppercase(), decimalMid, guid))
        assertTrue("md5(currentMid) 应匹配", isMatchingCurrentDeviceMid(KugouSigner.md5(decimalMid), decimalMid, guid))
        assertTrue("guid 与 md5(guid) 应匹配", isMatchingCurrentDeviceMid(guid, decimalMid, guid))
        assertTrue("md5(guid) 应匹配", isMatchingCurrentDeviceMid(KugouSigner.md5(guid), decimalMid, guid))
        assertFalse("不同设备的 MID 不应误判为本机", isMatchingCurrentDeviceMid("ffffffffffffffffffffffffffffffff", decimalMid, guid))
        assertFalse("空 MID 不应误判为本机", isMatchingCurrentDeviceMid("", decimalMid, guid))
    }

    @Test
    fun testParseLoginDevices_DecryptsAesSecuParamsAndBodyData() {
        val hexSelfMid = "11223344556677889900aabbccddeeff"
        val decimalSelfMid = BigInteger(hexSelfMid, 16).toString()
        val payloadJson = """
            {
              "dev_list": [
                {
                  "t_mid": "$hexSelfMid",
                  "devname": "Xiaomi 15 Ultra",
                  "t_appid": "3116",
                  "t_clientver": "11440",
                  "plat": "1",
                  "last_active_time": 1764650000,
                  "t": "self_t_token"
                },
                {
                  "t_mid": "pc_office_mid_001",
                  "device_model": "DESKTOP-WIN11",
                  "t_appid": "1001",
                  "plat": "0",
                  "login_time": 1764651000,
                  "t": "win_kick_t"
                }
              ]
            }
        """.trimIndent()
        val encrypted = KugouSigner.encrypt(payloadJson)

        // 场景 A：加密密文位于 data.secu_params
        val respSecu = ApiResponse(
            JsonParser.parseString("""{"status":1,"error_code":0,"data":{"secu_params":"${encrypted.ciphertext}"}}""").asJsonObject
        )
        val devicesFromSecu = parseLoginDevicesFromResponse(
            resp = respSecu,
            currentMid = decimalSelfMid,
            defaultChannelAppId = "3116",
            detectedViaStandard = false,
            encryptKey = encrypted.key
        )
        assertEquals(2, devicesFromSecu.size)
        val selfDev = devicesFromSecu.firstOrNull { it.isCurrentDevice }
        val winDev = devicesFromSecu.firstOrNull { it.deviceType == "windows" }
        assertNotNull("应通过 32 位 hex t_mid 准确识别当前本机设备", selfDev)
        assertEquals("Xiaomi 15 Ultra", selfDev?.deviceName)
        assertFalse("本机设备不可踢出", selfDev?.canKickOut == true)
        assertNotNull(winDev)
        assertEquals("DESKTOP-WIN11", winDev?.deviceName)
        assertEquals("Windows · 酷狗官方 PC 版", winDev?.platform)
        assertTrue("其他在线 Windows 设备应允许远程下线", winDev?.canKickOut == true)

        // 场景 B：加密密文直接作为字符串位于 body.data
        val respBodyData = ApiResponse(
            JsonParser.parseString("""{"status":1,"error_code":0,"data":"${encrypted.ciphertext}"}""").asJsonObject
        )
        val devicesFromBodyData = parseLoginDevicesFromResponse(
            resp = respBodyData,
            currentMid = decimalSelfMid,
            defaultChannelAppId = "3116",
            detectedViaStandard = false,
            encryptKey = encrypted.key
        )
        assertEquals(2, devicesFromBodyData.size)
        assertTrue(devicesFromBodyData.any { it.isCurrentDevice && it.deviceName == "Xiaomi 15 Ultra" })
    }

    @Test
    fun testParseLoginDevices_SupportsNestedSchemaAndPlatformBuckets() {
        val bucketJson = """
            {
              "status": 1,
              "error_code": 0,
              "data": {
                "cur_dev": {
                  "mid": "dev_self_bucket",
                  "dev_name": "OnePlus 13",
                  "appid": "3116",
                  "plat": "1",
                  "is_cur": 1
                },
                "pc": [
                  {
                    "t_mid": "pc_bucket_99",
                    "device_name": "Workstation-PC",
                    "t_appid": "1001",
                    "plat": "0",
                    "t": "tok_pc_99"
                  }
                ],
                "info": {
                  "device_list": [
                    {
                      "mid": "iphone_bucket_77",
                      "device_model": "iPhone 16 Pro",
                      "os": "iOS 18",
                      "appid": "1005",
                      "plat": "2",
                      "t": "tok_ios_77"
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val resp = ApiResponse(JsonParser.parseString(bucketJson).asJsonObject)
        val parsed = parseLoginDevicesFromResponse(
            resp = resp,
            currentMid = "other_mid",
            defaultChannelAppId = "1005",
            detectedViaStandard = true
        )
        assertEquals(3, parsed.size)
        assertTrue("应识别 cur_dev 标记为本机", parsed.any { it.mid == "dev_self_bucket" && it.isCurrentDevice })
        assertTrue("应解析 pc 平台桶", parsed.any { it.mid == "pc_bucket_99" && it.deviceType == "windows" })
        assertTrue("应递归解析 info.device_list 中的 iOS 设备", parsed.any { it.mid == "iphone_bucket_77" && it.deviceType == "ios" })
    }

    @Test
    fun testFetchLoginDevices_PropagatesRealErrorCodeWhenAllChannelsFail() = runTest {
        val (repo, _) = loggedInRepo { path, _, _, _, _ ->
            when (path) {
                "/v2/get_dev" -> ApiResponse(
                    JsonParser.parseString("""{"status":0,"error_code":20028,"error_msg":"risk control"}""").asJsonObject
                )
                else -> ApiResponse(JsonParser.parseString("""{"status":0,"errcode":1}""").asJsonObject)
            }
        }
        val err = try {
            repo.fetchLoginDevices()
            null
        } catch (e: ApiFailure) {
            e
        }
        assertNotNull("全部通道报错时不得静默吞错返回空列表，必须抛出 ApiFailure", err)
        assertEquals(20028, err?.code)
        assertTrue("错误信息应包含具体错误码 20028", err?.message.orEmpty().contains("20028"))
    }

    @Test
    fun testFetchLoginDevices_RefreshesTokenOnceOn20018AndSucceedsOnRetry() = runTest {
        var getDevCalls = 0
        var refreshed = false
        val (repo, paths) = loggedInRepo { path, _, _, _, _ ->
            when (path) {
                "/v5/login_by_token" -> {
                    refreshed = true
                    ApiResponse(
                        JsonParser.parseString(
                            """{"status":1,"error_code":0,"data":{"userid":"10086","token":"mock_token_v2","t1":"mock_t1_v2"}}"""
                        ).asJsonObject
                    )
                }
                "/v2/get_dev" -> {
                    getDevCalls += 1
                    if (!refreshed) {
                        ApiResponse(
                            JsonParser.parseString("""{"status":0,"error_code":20018,"error_msg":"token check fail"}""").asJsonObject
                        )
                    } else {
                        ApiResponse(
                            JsonParser.parseString(
                                """{"status":1,"error_code":0,"data":{"list":[{"mid":"pc_after_refresh","device_name":"Windows 11 Laptop","appid":"1001","plat":"0","t":"kick_ok"}]}}"""
                            ).asJsonObject
                        )
                    }
                }
                else -> ApiResponse(JsonParser.parseString("""{"status":0,"errcode":1}""").asJsonObject)
            }
        }

        val devices = repo.fetchLoginDevices()
        assertTrue("遇到 20018 时应自动触发 /v5/login_by_token 续签重试", paths.contains("/v5/login_by_token"))
        assertTrue("续签后应再次请求 /v2/get_dev", getDevCalls >= 4)
        assertEquals(1, devices.size)
        assertEquals("Windows 11 Laptop", devices.first().deviceName)
    }

    @Test
    fun testMergeWithCurrentLocalDeviceFallback_PrependsOnlyWhenMissing() {
        // 1. 云端返回空列表 -> 自动补齐本机当前设备卡片
        val fromEmpty = mergeWithCurrentLocalDeviceFallback(
            remoteDevices = emptyList(),
            currentMid = "mid_local_1",
            deviceModel = "Pixel 9 Pro",
            flavorLabel = "手机版",
            deviceType = "android"
        )
        assertEquals(1, fromEmpty.size)
        assertTrue(fromEmpty.first().isCurrentDevice)
        assertFalse(fromEmpty.first().canKickOut)
        assertEquals("Pixel 9 Pro", fromEmpty.first().deviceName)
        assertEquals("微风音乐 · 手机版", fromEmpty.first().platform)
        assertEquals("当前在线", fromEmpty.first().loginTime)

        // 2. 云端仅返回 Windows 电脑端（未包含本机）-> 前置补齐本机卡片并保留远程设备
        val remotePc = LoginDeviceItem(
            mid = "pc_mid_01",
            deviceName = "My Windows PC",
            platform = "Windows · 酷狗官方 PC 版",
            deviceType = "windows",
            isCurrentDevice = false,
            canKickOut = true
        )
        val withPc = mergeWithCurrentLocalDeviceFallback(
            remoteDevices = listOf(remotePc),
            currentMid = "mid_local_2",
            deviceModel = "XiaoMi Pad 7",
            flavorLabel = "平板版",
            deviceType = "tablet"
        )
        assertEquals(2, withPc.size)
        assertTrue(withPc[0].isCurrentDevice)
        assertEquals("微风音乐 · 平板版", withPc[0].platform)
        assertEquals("pc_mid_01", withPc[1].mid)

        // 3. 云端已返回本机设备 -> 不重复追加
        val remoteSelf = LoginDeviceItem(
            mid = "mid_local_3",
            deviceName = "Cloud Recognized Phone",
            platform = "Android · 酷狗概念版",
            deviceType = "android",
            isCurrentDevice = true,
            canKickOut = false
        )
        val alreadyHasSelf = mergeWithCurrentLocalDeviceFallback(
            remoteDevices = listOf(remoteSelf, remotePc),
            currentMid = "mid_local_3",
            deviceModel = "Ignored Local Name",
            flavorLabel = "手机版",
            deviceType = "android"
        )
        assertEquals(2, alreadyHasSelf.size)
        assertEquals("Cloud Recognized Phone", alreadyHasSelf.first().deviceName)
    }

    @Test
    fun testSanitizePersistedStartupSong_DowngradesFakeHiResConsistentlyAcrossStartupAndPrewarm() {
        val fakeHiResSong = com.concept.music.data.model.Song(
            id = "s_fake_hr",
            title = "测试伪高解析",
            artist = "歌手A",
            hash = "aaaa1111",
            hash128 = "aaaa1111",
            hash320 = "bbbb2222",
            hashFlac = "cccc3333",
            hashHiRes = "bbbb2222", // 与 hash320 重复的伪 Hi-Res
            isHiRes = true,
            isLossless = true,
            availableQualities = listOf(
                com.concept.music.data.model.AudioQuality.STANDARD,
                com.concept.music.data.model.AudioQuality.HIGH,
                com.concept.music.data.model.AudioQuality.LOSSLESS,
                com.concept.music.data.model.AudioQuality.HI_RES
            )
        )
        val sanitized = com.concept.music.service.PlaybackCoordinator.sanitizePersistedStartupSong(fakeHiResSong)
        assertFalse("伪 Hi-Res 必须被统一剥离", sanitized.isHiRes)
        assertEquals("", sanitized.hashHiRes)
        assertTrue("存在真 FLAC Hash 时应保留无损档位", sanitized.isLossless)
        assertFalse(sanitized.effectiveQualities.contains(com.concept.music.data.model.AudioQuality.HI_RES))
        assertEquals(com.concept.music.data.model.AudioQuality.LOSSLESS, sanitized.highestQuality)

        val realHiResSong = fakeHiResSong.copy(id = "s_real_hr", hashHiRes = "dddd4444")
        val keptReal = com.concept.music.service.PlaybackCoordinator.sanitizePersistedStartupSong(realHiResSong)
        assertTrue("真 Hi-Res 曲目应完整保留", keptReal.isHiRes)
        assertEquals("dddd4444", keptReal.hashHiRes)
    }

    @Test
    fun testDedicatedQueueStorage_OffloadsLargeJsonAndCleansLegacySharedPreferencesKeys() {
        val tempDir = java.nio.file.Files.createTempDirectory("breeze_queue_test").toFile()
        try {
            val contextWithFilesDir = object : android.content.ContextWrapper(null) {
                override fun getApplicationContext(): android.content.Context = this
                override fun getFilesDir(): File = tempDir
            }
            val map = LinkedHashMap<String, Any?>()
            val prefs = object : android.content.SharedPreferences {
                override fun getAll(): MutableMap<String, *> = LinkedHashMap(map)
                override fun getString(key: String?, defValue: String?): String? = (map[key] as? String) ?: defValue
                override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
                override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
                override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
                override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
                override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
                override fun contains(key: String?): Boolean = map.containsKey(key)
                override fun edit(): android.content.SharedPreferences.Editor = object : android.content.SharedPreferences.Editor {
                    private val staged = LinkedHashMap<String, Any?>()
                    private val removed = HashSet<String>()
                    override fun putString(k: String?, v: String?) = apply { if (k != null) { removed.remove(k); staged[k] = v } }
                    override fun putStringSet(k: String?, v: MutableSet<String>?) = apply { if (k != null) { removed.remove(k); staged[k] = v } }
                    override fun putInt(k: String?, v: Int) = apply { if (k != null) { removed.remove(k); staged[k] = v } }
                    override fun putLong(k: String?, v: Long) = apply { if (k != null) { removed.remove(k); staged[k] = v } }
                    override fun putFloat(k: String?, v: Float) = apply { if (k != null) { removed.remove(k); staged[k] = v } }
                    override fun putBoolean(k: String?, v: Boolean) = apply { if (k != null) { removed.remove(k); staged[k] = v } }
                    override fun remove(k: String?) = apply { if (k != null) { staged.remove(k); removed.add(k) } }
                    override fun clear() = apply { map.clear(); staged.clear(); removed.clear() }
                    override fun commit(): Boolean {
                        removed.forEach { map.remove(it) }
                        staged.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
                        return true
                    }
                    override fun apply() { commit() }
                }
                override fun registerOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
                override fun unregisterOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
            }

            // 模拟旧版遗留在 concept_player_prefs 中的大体积队列键值
            prefs.edit()
                .putString("saved_queue_json_u100", """[{"id":"old_1","title":"Old"}]""")
                .putString("saved_recent_queues_json_u100", """[{"id":"rq_1","title":"Recent"}]""")
                .commit()
            assertTrue(com.concept.music.service.PlaybackCoordinator.hasPersistedQueueOrRecent(contextWithFilesDir, prefs, "u100"))

            // 新版写入独立队列文件后，SharedPreferences 中的巨型 JSON 字段必须被彻底剥离移除
            val editor = prefs.edit()
            com.concept.music.service.PlaybackCoordinator.writePersistedQueuePayloadsInIo(
                context = contextWithFilesDir,
                editor = editor,
                userScopeKey = "u100",
                queueJson = """[{"id":"new_1","title":"NewSong"}]""",
                recentJson = """[{"id":"rq_new","title":"NewRecent"}]"""
            )
            editor.commit()

            assertFalse("SharedPreferences 不应再残留 saved_queue_json_u100", prefs.contains("saved_queue_json_u100"))
            assertFalse("SharedPreferences 不应再残留 saved_recent_queues_json_u100", prefs.contains("saved_recent_queues_json_u100"))
            assertTrue("独立队列目录应可被 O(1) 检测命中", com.concept.music.service.PlaybackCoordinator.hasPersistedQueueOrRecent(contextWithFilesDir, prefs, "u100"))
            assertEquals("""[{"id":"new_1","title":"NewSong"}]""", com.concept.music.service.PlaybackCoordinator.readPersistedQueueJson(contextWithFilesDir, prefs, "u100"))
            assertEquals("""[{"id":"rq_new","title":"NewRecent"}]""", com.concept.music.service.PlaybackCoordinator.readPersistedRecentQueuesJson(contextWithFilesDir, prefs, "u100"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testPlaybackStabilityFfmpegAndSelfHealingPipeline() {
        // 1. 音质阶梯降级顺序验证（绝不死循环）
        assertEquals(
            com.concept.music.data.model.AudioQuality.LOSSLESS,
            com.concept.music.ui.viewmodel.resolveNextFallbackAudioQuality(com.concept.music.data.model.AudioQuality.HI_RES)
        )
        assertEquals(
            com.concept.music.data.model.AudioQuality.HIGH,
            com.concept.music.ui.viewmodel.resolveNextFallbackAudioQuality(com.concept.music.data.model.AudioQuality.LOSSLESS)
        )
        assertEquals(
            com.concept.music.data.model.AudioQuality.STANDARD,
            com.concept.music.ui.viewmodel.resolveNextFallbackAudioQuality(com.concept.music.data.model.AudioQuality.HIGH)
        )
        assertEquals(
            null,
            com.concept.music.ui.viewmodel.resolveNextFallbackAudioQuality(com.concept.music.data.model.AudioQuality.STANDARD)
        )

        // 2. 原始 MediaCodec/Format 堆栈文本绝对不能透出至用户横幅
        val codecMsg = com.concept.music.ui.viewmodel.sanitizePlaybackErrorMessage(
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED,
            "MediaCodecAudioRenderer error, index=1, format=Format(null, null, null, audio/flac, null, -1, null, [-1, -1, -1.0, null], [2, 48000])"
        )
        assertFalse("友好文案不应暴露 MediaCodec 原始类名: $codecMsg", codecMsg.contains("MediaCodec", ignoreCase = true))
        assertFalse("友好文案不应暴露 Format(...) 堆栈: $codecMsg", codecMsg.contains("Format("))
        assertTrue("友好文案应清晰提示解码异常: $codecMsg", codecMsg.contains("解码异常"))

        val netMsg = com.concept.music.ui.viewmodel.sanitizePlaybackErrorMessage(
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            "Source error"
        )
        assertTrue("网络超时应给出明确友好文案: $netMsg", netMsg.contains("网络"))

        // 3. 构建配置、ProGuard 混淆保护与 PlaybackService 优先 FFmpeg 软解回归检查
        val root = resolveProjectRoot()
        val gradleCode = File(root, "app/build.gradle.kts").readModuleSourceText(Charsets.UTF_8)
        assertTrue("build.gradle.kts 应集成 Media3 FFmpeg 解码器扩展", gradleCode.contains("media3-ffmpeg-decoder"))

        val proguardCode = File(root, "app/proguard-rules.pro").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "ProGuard 应保留 FfmpegAudioRenderer 避免 Release R8 反射剥离",
            proguardCode.contains("-keep class androidx.media3.decoder.ffmpeg.**")
        )

        val serviceCode = File(root, "app/src/main/java/com/concept/music/service/PlaybackService.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "PlaybackService 应启用智能混合解码分流（API<=31 全量 FLAC 与 Hi-Res FLAC/APE/ALAC 优先 FFmpeg 绕开损坏 Codec2，标准格式优先硬件解码并保留 FFmpeg 回退）",
            serviceCode.contains("DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON") &&
                serviceCode.contains("fun shouldPreferFfmpegForFormat(") &&
                serviceCode.contains("override fun buildAudioRenderers(")
        )

        val vmCode = File(root, "app/src/main/java/com/concept/music/ui/viewmodel/MusicPlayerViewModel.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "播放异常自愈应支持剔除损坏缓存并按音质覆盖参数自动降级重播",
            vmCode.contains("AudioCacheManager.evictCacheKeyAsync(") &&
                vmCode.contains("qualityOverride: AudioQuality? = null")
        )
    }

    @Test
    fun testFullVsyncFluidSpringMotionAndZeroLegacyFpsCaps() {
        val root = resolveProjectRoot()
        val motionCode = File(root, "app/src/main/java/com/concept/music/ui/theme/MotionTokens.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "MotionTokens 应提供统一 IntOffset 物理弹簧转场且使用 1px 亚像素收敛阈值",
            motionCode.contains("fun spatialPageOffsetSpring()") &&
                motionCode.contains("fun spatialPageExitOffsetSpring()") &&
                motionCode.contains("fun spatialSheetOffsetSpring()") &&
                motionCode.contains("visibilityThreshold = IntOffset(1, 1)")
        )

        // 验证所有核心动效循环均已彻底移除 20fps / 25fps / 30fps 人工限帧
        val miniBarCode = File(root, "app/src/main/java/com/concept/music/ui/components/MiniPlayerBar.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("MiniPlayerBar 不应再存在 20fps (48_000_000L) 限帧", miniBarCode.contains("48_000_000L"))

        val fmCode = File(root, "app/src/main/java/com/concept/music/ui/home/PersonalFmStageCard.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("PersonalFmStageCard 不应再存在 25fps (40_000_000L) 限帧", fmCode.contains("40_000_000L"))

        val turntableCode = File(root, "app/src/main/java/com/concept/music/ui/components/NowPlayingTurntableAndCover.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("NowPlayingTurntableAndCover 不应再存在 30fps (31_000_000L) 限帧", turntableCode.contains("31_000_000L"))

        val lyricDedicatedCode = File(root, "app/src/main/java/com/concept/music/ui/components/NowPlayingDedicatedLyricPage.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("NowPlayingDedicatedLyricPage 不应再存在 30ms 歌词限帧", lyricDedicatedCode.contains("30L else 0L"))

        val landscapeCode = File(root, "app/src/main/java/com/concept/music/ui/components/LandscapePlayerPage.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("LandscapePlayerPage 不应再存在 30ms 歌词限帧", landscapeCode.contains("30L else 0L"))

        val portraitCode = File(root, "app/src/main/java/com/concept/music/ui/components/NowPlayingPortraitSections.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("NowPlayingPortraitSections 不应再存在 30ms 歌词限帧或 100ms 进度条低频轮询", portraitCode.contains("30L else 0L") || portraitCode.contains("100L else 66L"))
    }

    @Test
    fun testSearchPrefetchSettingsZeroFlashAndSymmetricMotion() {
        val root = resolveProjectRoot()

        // 1. 搜索单曲栏：后台预取缓冲 + 距底 16 首提前触发 + 增量分组 + 零重组上下文提供器
        val searchVmCode = File(root, "app/src/main/java/com/concept/music/ui/viewmodel/SearchViewModel.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "SearchViewModel 应具备下一页单曲后台预取缓冲与 0ms 消费机制",
            searchVmCode.contains("scheduleNextSongPagePrefetch(") &&
                searchVmCode.contains("ensureNextSongPagePrefetched()") &&
                searchVmCode.contains("prefetchedSongPage")
        )
        val searchScreenCode = File(root, "app/src/main/java/com/concept/music/ui/search/SearchScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "SearchScreen 单曲栏应使用高提前量预加载边距(16)与稳定去重键及延迟列表提供器",
            searchScreenCode.contains("SearchTab.SONG -> 16") &&
                searchScreenCode.contains("allContextSongsProvider = latestSongResultsProvider")
        )

        // 2. 设置页 L1 -> L2：整页级不透明舞台 + targetContentZIndex + 左侧投影/微暗景深，杜绝闪屏与文字透底
        val settingsCode = File(root, "app/src/main/java/com/concept/music/ui/settings/SettingsScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "SettingsScreen 应设置 targetContentZIndex = targetDepth.toFloat() 并对每层级渲染完整不透明舞台与投影",
            settingsCode.contains("targetContentZIndex = targetDepth.toFloat()") &&
                settingsCode.contains("settingsSubPageEdgeShadow") &&
                settingsCode.contains("hasMountedRecPref")
        )

        // 3. 抽屉进出场对称物理弹簧 + 黄金轻快丝滑帧密度（入场 -10% / 退场 -5.8%，临界阻尼严格保持 1.0f）
        assertEquals(260f, com.concept.music.ui.theme.ConceptMotion.SPATIAL_PAGE_STIFFNESS, 0.01f)
        assertEquals(265f, com.concept.music.ui.theme.ConceptMotion.SPATIAL_PAGE_EXIT_STIFFNESS, 0.01f)
        assertEquals(278f, com.concept.music.ui.theme.ConceptMotion.SPATIAL_SHEET_STIFFNESS, 0.01f)
        assertEquals(280f, com.concept.music.ui.theme.ConceptMotion.SPATIAL_SHEET_EXIT_STIFFNESS, 0.01f)
        val motionCode = File(root, "app/src/main/java/com/concept/music/ui/theme/MotionTokens.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "ConceptAnimatedOverlaySheet 退场应统一采用对称物理弹簧 spatialSheetExitSpring 并承接手势初速度",
            motionCode.contains("ConceptMotion.spatialSheetExitSpring(") &&
                motionCode.contains("initialVelocity = initialNormVelocity")
        )

        // 4. 悬浮播放条景深微沉退避 + 全局抽屉 onDismissStart 1:1 同步复现
        val scaffoldCode = File(root, "app/src/main/java/com/concept/music/ui/navigation/MainAppScaffold.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "MiniPlayerBar 应采用轻盈景深微沉(0.28f + 0.94f 缩放 + 淡出)而非 115% 俯冲撞向抽屉",
            scaffoldCode.contains("initialOffsetY = { (it * 0.28f).toInt() }") &&
                scaffoldCode.contains("targetScale = 0.94f") &&
                scaffoldCode.contains("spatialSheetExitOffsetSpring()")
        )
    }

    @Test
    fun testArtistPaginationHasMoreAndZeroSelfCancelContract() {
        // 1. 满页返回即便详情接口 songCount 低报为 100 仍应继续翻页（避免卡死 100 首）
        assertTrue(
            com.concept.music.ui.library.computeArtistHasMore(
                fetchedCount = 100,
                totalLoadedCount = 100,
                reportedTotalCount = 100,
                fullBatchThreshold = 50,
                minBatchWhenTotalUnknown = 15
            )
        )
        // 2. 详情总数 300、本页因过滤仅返回 42 首时仍应继续翻页
        assertTrue(
            com.concept.music.ui.library.computeArtistHasMore(
                fetchedCount = 42,
                totalLoadedCount = 42,
                reportedTotalCount = 300,
                fullBatchThreshold = 50,
                minBatchWhenTotalUnknown = 15
            )
        )
        // 3. 小众歌手仅 12 首且总数 12 时直接完结，不发多余第 2 页请求
        assertFalse(
            com.concept.music.ui.library.computeArtistHasMore(
                fetchedCount = 12,
                totalLoadedCount = 12,
                reportedTotalCount = 12,
                fullBatchThreshold = 50,
                minBatchWhenTotalUnknown = 15
            )
        )
        // 4. 空页终止
        assertFalse(
            com.concept.music.ui.library.computeArtistHasMore(
                fetchedCount = 0,
                totalLoadedCount = 100,
                reportedTotalCount = 500,
                fullBatchThreshold = 50,
                minBatchWhenTotalUnknown = 15
            )
        )

        // 5. ArtistDetailScreen 源码契约：严禁自取消分页与人为低上限
        val root = resolveProjectRoot()
        val artistCode = File(root, "app/src/main/java/com/concept/music/ui/library/ArtistDetailScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "歌手页单曲与专辑触底分页应通过独立异步函数 triggerLoadMoreSongs/triggerLoadMoreAlbums 驱动",
            artistCode.contains("fun triggerLoadMoreSongs()") &&
                artistCode.contains("fun triggerLoadMoreAlbums()") &&
                artistCode.contains("val isNearSongsBottom by remember(selectedTab)") &&
                artistCode.contains("val isNearAlbumsBottom by remember(selectedTab)")
        )
        assertFalse(
            "严禁恢复把 shouldLoadMoreSongs/shouldLoadMoreAlbums（内含 loadingMore*）直接塞进 LaunchedEffect 引发协程自取消",
            artistCode.contains("LaunchedEffect(artistId, sortMethod, shouldLoadMoreSongs)") ||
                artistCode.contains("LaunchedEffect(artistId, shouldLoadMoreAlbums)")
        )
        assertFalse(
            "严禁保留 songPage >= 30 / albumPage >= 20 / songPage < 5 等人为低上限",
            artistCode.contains("songPage >= 30") ||
                artistCode.contains("albumPage >= 20") ||
                artistCode.contains("songPage < 5")
        )
    }

    @Test
    fun testUserPlaylistsFollowedArtistsAndLatestListenMultiPagePagination() = runTest {
        val playlistPagesRequested = mutableListOf<Int>()
        val followPagesRequested = mutableListOf<Int>()
        val historyBpRequested = mutableListOf<String>()

        val (repo, _) = loggedInRepo { path, _, body, _, _ ->
            when (path) {
                "/v7/get_all_list" -> {
                    val page = body?.get("page")?.asInt ?: 1
                    playlistPagesRequested.add(page)
                    val arr = com.google.gson.JsonArray()
                    val count = if (page == 1) 100 else if (page == 2) 15 else 0
                    val offset = (page - 1) * 100
                    for (i in 1..count) {
                        val id = offset + i
                        arr.add(
                            JsonParser.parseString(
                                """{"listid":$id,"name":"歌单 $id","type":"0","count":10,"global_collection_id":"collection_3_10086_${id}_0"}"""
                            ).asJsonObject
                        )
                    }
                    ApiResponse(JsonObject().apply {
                        addProperty("status", 1)
                        add("data", JsonObject().apply { add("info", arr) })
                    })
                }
                "/v4/follow_list" -> {
                    val page = body?.get("page")?.asInt ?: 1
                    followPagesRequested.add(page)
                    val arr = com.google.gson.JsonArray()
                    val count = if (page == 1) 50 else if (page == 2) 12 else 0
                    val offset = (page - 1) * 50
                    for (i in 1..count) {
                        val id = offset + i
                        arr.add(
                            JsonParser.parseString(
                                """{"singerid":"$id","singername":"歌手 $id","k_pic":"https://imge.kugou.com/stdmusic/400/a$id.jpg","songcount":80}"""
                            ).asJsonObject
                        )
                    }
                    ApiResponse(JsonObject().apply {
                        addProperty("status", 1)
                        add("data", JsonObject().apply { add("lists", arr) })
                    })
                }
                "/playhistory/v1/get_songs" -> {
                    val bp = body?.get("bp")?.asString.orEmpty()
                    historyBpRequested.add(bp)
                    val (startIdx, count, nextBp) = when (bp) {
                        "" -> Triple(1, 60, "bp_cursor_page_2")
                        "bp_cursor_page_2" -> Triple(61, 50, "")
                        else -> Triple(0, 0, "")
                    }
                    val arr = com.google.gson.JsonArray()
                    for (i in startIdx until (startIdx + count)) {
                        val hash = i.toString().padStart(32, 'a')
                        arr.add(
                            JsonParser.parseString(
                                """{"hash":"$hash","filename":"歌手$i - 历史歌$i","duration":210,"audio_id":$i}"""
                            ).asJsonObject
                        )
                    }
                    ApiResponse(JsonObject().apply {
                        addProperty("status", 1)
                        add("data", JsonObject().apply {
                            add("songs", arr)
                            if (nextBp.isNotBlank()) addProperty("bp", nextBp)
                        })
                    })
                }
                else -> ApiResponse(JsonObject().apply { addProperty("status", 1) })
            }
        }

        val playlists = repo.userPlaylists()
        assertEquals(115, playlists.size)
        assertEquals(listOf(1, 2), playlistPagesRequested)

        val artists = repo.followedArtists()
        assertEquals(62, artists.size)
        assertEquals(listOf(1, 2), followPagesRequested)

        val latest = repo.latestListenSongs(pageSize = 200)
        assertEquals(110, latest.size)
        assertEquals(listOf("", "bp_cursor_page_2"), historyBpRequested)
    }

    @Test
    fun testSearchNonSongPaginationAndReleaseApkSizeGuardrails() {
        val root = resolveProjectRoot()

        val searchVmCode = File(root, "app/src/main/java/com/concept/music/ui/viewmodel/SearchViewModel.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse(
            "搜索歌手/专辑/歌单 Tab 不应再使用过严的 res.size >= pageSize (40) 导致锁死首页",
            searchVmCode.contains("_hasMore.value = res.size >= pageSize") ||
                searchVmCode.contains("newItems.isNotEmpty() && res.size >= pageSize")
        )
        assertTrue(
            "搜索非单曲 Tab 应放宽 hasMore 阈值至 pageSize / 2 并同步维护 tabHasMore",
            searchVmCode.contains("res.size >= (pageSize / 2)") &&
                searchVmCode.contains("tabHasMore[SearchTab.ALBUM] = more")
        )

        val searchScreenCode = File(root, "app/src/main/java/com/concept/music/ui/search/SearchScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "SearchScreen 触底加载 key 应监听当前 Tab 实际条目数 activeResultCount",
            searchScreenCode.contains("val activeResultCount = when (selectedTab)") &&
                searchScreenCode.contains("LaunchedEffect(shouldLoadMore, hasMore, loadingMore, loading, selectedTab, activeResultCount)")
        )

        val gradleCode = File(root, "app/build.gradle.kts").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "app/build.gradle.kts 应启用 useLegacyPackaging = true 压缩 libffmpegJNI.so 缩减 APK 体积",
            gradleCode.contains("useLegacyPackaging = true")
        )
        assertTrue(
            "app/build.gradle.kts 应在 Release 变体剔除 x86/x86_64，phone/tablet 保留纯 arm64-v8a，car 保留双 ARM",
            gradleCode.contains("jniExcludes.add(\"lib/x86/**\")") &&
                gradleCode.contains("jniExcludes.add(\"lib/x86_64/**\")") &&
                gradleCode.contains("if (!isCarFlavor)") &&
                gradleCode.contains("jniExcludes.add(\"lib/armeabi-v7a/**\")")
        )
        assertTrue(
            "app/build.gradle.kts 应关闭非 Play 侧载冗余 dependenciesInfo 块",
            gradleCode.contains("includeInApk = false")
        )
    }
}
