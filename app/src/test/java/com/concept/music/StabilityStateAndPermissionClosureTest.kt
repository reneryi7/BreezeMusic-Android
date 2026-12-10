package com.concept.music

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.ContextWrapper
import androidx.media3.common.Player
import com.concept.music.data.kugou.AccountRepository
import com.concept.music.data.kugou.ApiResponse
import com.concept.music.data.kugou.AuthRepository
import com.concept.music.data.kugou.DeviceIdentity
import com.concept.music.data.kugou.DirectKugouTransport
import com.concept.music.data.kugou.KugouSession
import com.concept.music.data.kugou.KugouTransport
import com.concept.music.data.kugou.LocalBlacklistFilter
import com.concept.music.data.kugou.MusicApiRepository
import com.concept.music.data.kugou.SavedAccount
import com.concept.music.data.kugou.SessionStore
import com.concept.music.data.kugou.arr
import com.concept.music.data.kugou.asSafeBoolean
import com.concept.music.data.kugou.asSafeInt
import com.concept.music.data.kugou.asSafeJsonArray
import com.concept.music.data.kugou.asSafeJsonObject
import com.concept.music.data.kugou.asSafeLong
import com.concept.music.data.kugou.asSafeString
import com.concept.music.data.kugou.isEncryptedRecordPermanentlyCorrupt
import com.concept.music.data.kugou.isKeystoreMasterKeyFatal
import com.concept.music.data.kugou.json
import com.concept.music.data.kugou.longVal
import com.concept.music.data.kugou.nonBlankText
import com.concept.music.data.kugou.number
import com.concept.music.data.kugou.obj
import com.concept.music.data.kugou.objects
import com.concept.music.data.kugou.text
import com.concept.music.data.model.BlacklistEntry
import com.concept.music.data.model.LyricLine
import com.concept.music.data.model.LyricWord
import com.concept.music.data.model.Song
import com.concept.music.data.recommendation.PersonalRecommendationEngine
import com.concept.music.data.repository.LocalListenStatsRepository
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionState
import com.concept.music.service.AppPermissionType
import com.concept.music.service.ListenSessionTracker
import com.concept.music.service.VipGuardianManager
import com.concept.music.service.splitLongLyricLineIntoTwoRows
import com.concept.music.ui.settings.UpdateCheckResult
import com.concept.music.ui.settings.isRemoteVersionNewer
import com.concept.music.ui.settings.resolveUpdateCheckFromApiOrRedirect
import com.concept.music.ui.theme.ConceptNavigationMode
import com.concept.music.ui.theme.computeAdaptiveLayoutInfo
import com.concept.music.util.IpcAndWindowSecurityGuards
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.InvalidKeyException
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.AEADBadTagException

/**
 * Phase 6 状态机、三端权限闭环与全仓静态架构不变式回归护栏测试：
 * 1. 三端权限隔离（phone=12 / tablet=11 / car=10）、后台守护闭环与更新检查边界；
 * 2. 内存修剪（TRIM_MEMORY_UI_HIDDEN 防误清）、平板上下分屏、桌面歌词代理对安全切分、车机开机防伪静态契约、传输层幂等重试隔离；
 * 3. 听歌时长防跳变、推荐硬屏蔽底线、64-bit ID 回归与 Models / LocalBlacklistFilter 契约；
 * 4. 全仓 5 大静态架构不变式护栏（隐私硬编码 UID 零残留、FGS 5s 契约、KeyStore Fail-Safe、UI 崩溃/触摸死锁防护、R8 持久化保留规则）。
 */
class StabilityStateAndPermissionClosureTest {

    private class StubSessionStore : SessionStore {
        private var accountsList: List<SavedAccount> = emptyList()
        private var activeUserId: String? = null
        private val sessionsMap = LinkedHashMap<String, KugouSession>()
        private var deviceId = DeviceIdentity(
            guid = "11111111222222223333333344444444",
            mid = "1234567890",
            dev = "PH12345678",
            dfid = "dfid_test_001"
        )

        override fun accounts(): List<SavedAccount> = accountsList
        override fun saveAccounts(accounts: List<SavedAccount>) {
            accountsList = accounts
        }

        override fun activeId(): String? = activeUserId
        override fun setActive(id: String?) {
            activeUserId = id
        }

        override fun session(id: String): KugouSession? = sessionsMap[id]
        override fun saveSession(session: KugouSession) {
            sessionsMap[session.userId] = session
        }

        override fun removeSession(id: String) {
            sessionsMap.remove(id)
        }

        override fun device(): DeviceIdentity = deviceId
        override fun saveDfid(dfid: String) {
            deviceId = deviceId.copy(dfid = dfid)
        }
    }

    private fun locateRepoRoot(): File {
        var root = File(System.getProperty("user.dir") ?: ".").canonicalFile
        repeat(4) {
            if (!File(root, "settings.gradle.kts").exists()) {
                root = root.parentFile ?: root
            }
        }
        check(File(root, "settings.gradle.kts").exists()) {
            "无法定位项目根目录（当前目录=${System.getProperty("user.dir")}）"
        }
        return root
    }

    private fun assertNoOrphanSurrogates(label: String, text: String) {
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (Character.isHighSurrogate(ch)) {
                assertTrue(
                    "$label 出现孤立高代理字符 (index=$i, text=$text)",
                    i + 1 < text.length && Character.isLowSurrogate(text[i + 1])
                )
                i += 2
            } else {
                assertFalse(
                    "$label 出现孤立低代理字符 (index=$i, text=$text)",
                    Character.isLowSurrogate(ch)
                )
                i += 1
            }
        }
    }

    @Before
    fun setUp() {
        AppPermissionManager.resetForTest()
        VipGuardianManager.syncAutoClaimPreference(true)
        LocalBlacklistFilter.clear()
    }

    @After
    fun tearDown() {
        AppPermissionManager.resetForTest()
        VipGuardianManager.syncAutoClaimPreference(true)
        LocalBlacklistFilter.clear()
    }

    // =========================================================================
    // 矩阵 1：三端权限隔离、闭环与更新检查边界测试
    // =========================================================================

    @Test
    fun appPermissionManager_visiblePermissionsAndCounts_strictlyConsistentAcrossCurrentAndAllFlavors() {
        // 1. 验证当前编译变体（不注入任何测试覆盖）下的真实权限可见数与计数闭环
        val expectedCurrentTotal = when {
            BuildConfig.IS_CAR_FLAVOR -> 10
            BuildConfig.IS_TABLET_FLAVOR -> 11
            else -> 12
        }
        val currentVisible = AppPermissionManager.visiblePermissions()
        assertEquals("当前变体 visiblePermissions 数量必须与 phone=12/tablet=11/car=10 严格一致", expectedCurrentTotal, currentVisible.size)

        val defaultState = AppPermissionState()
        assertEquals(expectedCurrentTotal, defaultState.totalCount)
        assertEquals("默认仅 MUSIC_DOWNLOAD 关闭，其余可见权限开启", expectedCurrentTotal - 1, defaultState.enabledCount)
        assertEquals(0, defaultState.coreDisabledCount)

        val allEnabledState = defaultState.withPermission(AppPermissionType.MUSIC_DOWNLOAD, true)
        assertEquals(expectedCurrentTotal, allEnabledState.totalCount)
        assertEquals(expectedCurrentTotal, allEnabledState.enabledCount)

        var allDisabledState = defaultState
        for (perm in currentVisible) {
            allDisabledState = allDisabledState.withPermission(perm, false)
        }
        assertEquals(0, allDisabledState.enabledCount)
        assertEquals(expectedCurrentTotal - 1, allDisabledState.coreDisabledCount)

        // 2. 逐一验证 phone=12 / tablet=11 / car=10 三端隔离规则及隐藏项不污染统计计数
        try {
            // phone 变体：12 项全量可见
            AppPermissionManager.isTabletFlavorOverrideForTest = false
            AppPermissionManager.isCarFlavorOverrideForTest = false
            val phoneVisible = AppPermissionManager.visiblePermissions()
            assertEquals(12, phoneVisible.size)
            assertTrue(AppPermissionType.SYSTEM_OVERLAY in phoneVisible)
            assertTrue(AppPermissionType.BLUETOOTH_CAR_INTERCONNECT in phoneVisible)
            val phoneDefault = AppPermissionState()
            assertEquals(12, phoneDefault.totalCount)
            assertEquals(11, phoneDefault.enabledCount)
            val phoneNetOff = phoneDefault.withPermission(AppPermissionType.NETWORK_ACCESS, false)
            assertEquals(10, phoneNetOff.enabledCount)
            assertEquals(1, phoneNetOff.coreDisabledCount)

            // tablet 变体：11 项（排除 BLUETOOTH_CAR_INTERCONNECT，保留 SYSTEM_OVERLAY）
            AppPermissionManager.isTabletFlavorOverrideForTest = true
            AppPermissionManager.isCarFlavorOverrideForTest = false
            val tabletVisible = AppPermissionManager.visiblePermissions()
            assertEquals(11, tabletVisible.size)
            assertTrue(AppPermissionType.SYSTEM_OVERLAY in tabletVisible)
            assertFalse(AppPermissionType.BLUETOOTH_CAR_INTERCONNECT in tabletVisible)
            val tabletDefault = AppPermissionState()
            assertEquals(11, tabletDefault.totalCount)
            assertEquals(10, tabletDefault.enabledCount)
            // 关闭对 tablet 不可见的蓝牙车机权限绝不可影响 tablet 的 enabledCount / coreDisabledCount
            val tabletHiddenOff = tabletDefault.withPermission(AppPermissionType.BLUETOOTH_CAR_INTERCONNECT, false)
            assertEquals(10, tabletHiddenOff.enabledCount)
            assertEquals(0, tabletHiddenOff.coreDisabledCount)

            // car 变体：10 项（排除 SYSTEM_OVERLAY 与 BLUETOOTH_CAR_INTERCONNECT）
            AppPermissionManager.isTabletFlavorOverrideForTest = false
            AppPermissionManager.isCarFlavorOverrideForTest = true
            val carVisible = AppPermissionManager.visiblePermissions()
            assertEquals(10, carVisible.size)
            assertFalse(AppPermissionType.SYSTEM_OVERLAY in carVisible)
            assertFalse(AppPermissionType.BLUETOOTH_CAR_INTERCONNECT in carVisible)
            val carDefault = AppPermissionState()
            assertEquals(10, carDefault.totalCount)
            assertEquals(9, carDefault.enabledCount)
            val carHiddenOff = carDefault
                .withPermission(AppPermissionType.SYSTEM_OVERLAY, false)
                .withPermission(AppPermissionType.BLUETOOTH_CAR_INTERCONNECT, false)
            assertEquals(9, carHiddenOff.enabledCount)
            assertEquals(0, carHiddenOff.coreDisabledCount)

            // 一键恢复常规核心权限必须保持默认关闭的 MUSIC_DOWNLOAD 不被误开
            AppPermissionManager.setPermissionEnabled(null, AppPermissionType.NETWORK_ACCESS, false)
            AppPermissionManager.setPermissionEnabled(null, AppPermissionType.MUSIC_DOWNLOAD, false)
            AppPermissionManager.restoreDefaultCorePermissions(null)
            assertTrue(AppPermissionManager.isPermissionEnabled(AppPermissionType.NETWORK_ACCESS))
            assertFalse(AppPermissionManager.isPermissionEnabled(AppPermissionType.MUSIC_DOWNLOAD))
        } finally {
            AppPermissionManager.resetForTest()
        }
    }

    @Test
    fun vipGuardianManager_disabledBackgroundGuardianPermission_blocksNonManualAutoTriggerAndEnablement() {
        val dummyContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
        }

        // 关闭后台守护权限后，应立即同步关闭自动守护开关
        AppPermissionManager.setPermissionEnabled(null, AppPermissionType.BACKGROUND_GUARDIAN, false)
        assertFalse(AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN))
        assertFalse("关闭 BACKGROUND_GUARDIAN 应同步置位 VipGuardianManager.enabled=false", VipGuardianManager.state.value.enabled)

        // 非手动自动触发必须被立刻拦截，不启动协程、不进入 running 态
        var callbackSummary: String? = null
        val job = VipGuardianManager.triggerGuardianNow(
            context = dummyContext,
            isManual = false
        ) { summary ->
            callbackSummary = summary
        }
        assertNull("关闭 BACKGROUND_GUARDIAN 时非手动自动守护不得启动后台 Job", job)
        assertEquals("后台守护权限已关闭", callbackSummary)
        assertFalse("被拦截的自动守护不得遗留 running=true", VipGuardianManager.state.value.running)

        // 即使外部尝试强制 setEnabled(true)，在 BACKGROUND_GUARDIAN 关闭时仍必须被权限闭环钳制为 false
        VipGuardianManager.setEnabled(dummyContext, true)
        assertFalse("BACKGROUND_GUARDIAN 关闭时 setEnabled(true) 必须被钳制为 false", VipGuardianManager.state.value.enabled)
        assertFalse(VipGuardianManager.state.value.running)
    }

    @Test
    fun appUpdateChecker_preReleaseSemverComparison_andHttp403Or429WithoutRedirectTagReturnError() {
        // 1. 同号正式版 > 预发布版（rc / beta / alpha），反向严格为 false
        assertTrue(
            "同号正式版 1.5.6 必须高于预发布版 1.5.6-rc1",
            isRemoteVersionNewer("1.5.6", "1.5.6-rc1")
        )
        assertFalse(
            "预发布版 1.5.6-rc1 绝不可高于同号正式版 1.5.6",
            isRemoteVersionNewer("1.5.6-rc1", "1.5.6")
        )
        assertTrue(isRemoteVersionNewer("v1.5.6", "1.5.6-beta2"))
        assertTrue(isRemoteVersionNewer("v1.5.6", "1.5.6-alpha1"))
        assertFalse(isRemoteVersionNewer("v1.5.6-rc1", "1.5.6"))
        assertFalse(isRemoteVersionNewer("v1.5.6-beta1", "1.5.6"))

        // 变体构建后缀（-tablet / -car）不属于预发布后缀，同号不误报更新
        assertFalse(isRemoteVersionNewer("v1.5.6", "1.5.6-tablet"))
        assertFalse(isRemoteVersionNewer("v1.5.6", "1.5.6-car"))

        // 端到端校验：本地 1.5.6-rc1 面对远端正式版 v1.5.6 返回 HasUpdate
        val formalReleaseJson = """
            {
              "tag_name": "v1.5.6",
              "name": "BreezeMusic v1.5.6",
              "draft": false,
              "prerelease": false,
              "html_url": "https://github.com/reneryi7/BreezeMusic-Android/releases/tag/v1.5.6",
              "assets": []
            }
        """.trimIndent()
        val rcToFormalRes = resolveUpdateCheckFromApiOrRedirect(
            localVersionName = "1.5.6-rc1",
            apiHttpCode = 200,
            apiBodyJson = formalReleaseJson,
            redirectFinalUrl = null
        )
        assertTrue("本地预发布版 1.5.6-rc1 检测到正式版 v1.5.6 应返回 HasUpdate", rcToFormalRes is UpdateCheckResult.HasUpdate)

        // 2. HTTP 403 / 429 且无重定向 Tag 时必须返回 UpdateCheckResult.Error，绝不可误判 UpToDate
        val res403NullRedirect = resolveUpdateCheckFromApiOrRedirect(
            localVersionName = "1.5.6",
            apiHttpCode = 403,
            apiBodyJson = """{"message":"API rate limit exceeded"}""",
            redirectFinalUrl = null
        )
        assertTrue("HTTP 403 无重定向必须返回 Error", res403NullRedirect is UpdateCheckResult.Error)
        assertTrue((res403NullRedirect as UpdateCheckResult.Error).message.contains("403"))

        val res403NoTagRedirect = resolveUpdateCheckFromApiOrRedirect(
            localVersionName = "1.5.6",
            apiHttpCode = 403,
            apiBodyJson = null,
            redirectFinalUrl = "https://github.com/reneryi7/BreezeMusic-Android/releases"
        )
        assertTrue("HTTP 403 且重定向不含 /releases/tag/ 必须返回 Error 而非 UpToDate", res403NoTagRedirect is UpdateCheckResult.Error)

        val res429NullRedirect = resolveUpdateCheckFromApiOrRedirect(
            localVersionName = "1.5.6",
            apiHttpCode = 429,
            apiBodyJson = """{"message":"Too Many Requests"}""",
            redirectFinalUrl = null
        )
        assertTrue("HTTP 429 无重定向必须返回 Error", res429NullRedirect is UpdateCheckResult.Error)
        assertTrue((res429NullRedirect as UpdateCheckResult.Error).message.contains("429"))

        val res429NoTagRedirect = resolveUpdateCheckFromApiOrRedirect(
            localVersionName = "1.5.6",
            apiHttpCode = 429,
            apiBodyJson = "",
            redirectFinalUrl = "https://github.com/reneryi7/BreezeMusic-Android/releases"
        )
        assertTrue("HTTP 429 且重定向不含 /releases/tag/ 必须返回 Error 而非 UpToDate", res429NoTagRedirect is UpdateCheckResult.Error)
    }

    // =========================================================================
    // 矩阵 2：核心状态、分屏、开机防伪与内存修剪边界测试
    // =========================================================================

    @Test
    fun conceptMusicApp_trimMemoryPolicy_preservesCachesOnUiHiddenAndClearsOnMemoryPressure() {
        // 关键防退化：TRIM_MEMORY_UI_HIDDEN (20) > TRIM_MEMORY_RUNNING_LOW (10)，切后台播放绝不可误清全量缓存
        assertFalse(
            "TRIM_MEMORY_UI_HIDDEN 必须返回 false 保留后台播放缓存",
            shouldClearFullRuntimeCachesOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        )
        assertFalse(
            "TRIM_MEMORY_RUNNING_MODERATE 轻微内存提示不应清空全量缓存",
            shouldClearFullRuntimeCachesOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE)
        )
        assertFalse(
            "TRIM_MEMORY_BACKGROUND 常规后台驻留不应清空全量缓存",
            shouldClearFullRuntimeCachesOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        )

        // 真正面临前台/后台显著内存回收压力时必须清理全量运行时缓存
        assertTrue(shouldClearFullRuntimeCachesOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertTrue(shouldClearFullRuntimeCachesOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertTrue(shouldClearFullRuntimeCachesOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_MODERATE))
        assertTrue(shouldClearFullRuntimeCachesOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Test
    fun adaptiveLayout_tabletSplitScreenAndStandardLandscape_resolvesLandscapePlayerCorrectly() {
        // 1. 平板窄矮上下分屏（580dp × 320dp）：虽 width > height，但宽高均不满足双栏底线，严禁强启左右双栏播放页
        val narrowShortSplit = computeAdaptiveLayoutInfo(
            widthDp = 580,
            heightDp = 320,
            isTabletFlavor = true
        )
        assertTrue(narrowShortSplit.isLandscapeWindow)
        assertFalse(
            "平板窄矮上下分屏 (580x320) 必须保持 isTabletLandscapePlayer == false",
            narrowShortSplit.isTabletLandscapePlayer
        )
        assertFalse(narrowShortSplit.useTwoPaneDetailLayout)
        assertEquals(ConceptNavigationMode.BOTTOM_BAR, narrowShortSplit.navigationMode)

        // 2. 平板宽矮上下分屏（800dp × 380dp）：宽 >= 680 但高 < 440，同样必须回退单栏播放页
        val wideShortSplit = computeAdaptiveLayoutInfo(
            widthDp = 800,
            heightDp = 380,
            isTabletFlavor = true
        )
        assertFalse(
            "高度不足 440dp 的平板分屏窗口必须保持 isTabletLandscapePlayer == false",
            wideShortSplit.isTabletLandscapePlayer
        )

        // 3. 临界安全尺寸（680dp × 440dp）与标准平板横屏（960dp × 600dp）：启用双栏横屏播放页
        val boundaryLandscape = computeAdaptiveLayoutInfo(
            widthDp = 680,
            heightDp = 440,
            isTabletFlavor = true
        )
        assertTrue(boundaryLandscape.isTabletLandscapePlayer)

        val standardLandscape = computeAdaptiveLayoutInfo(
            widthDp = 960,
            heightDp = 600,
            isTabletFlavor = true
        )
        assertTrue(
            "平板标准横屏 (960x600) 必须启用 isTabletLandscapePlayer == true",
            standardLandscape.isTabletLandscapePlayer
        )
        assertTrue(standardLandscape.useTwoPaneDetailLayout)
        assertTrue(standardLandscape.useMasterDetailSettings)
        assertEquals(ConceptNavigationMode.DUAL_PANE_HOME, standardLandscape.navigationMode)

        // 4. 手机变体即便处于 960dp × 600dp 也严禁误触平板双栏策略
        val phoneLandscape = computeAdaptiveLayoutInfo(
            widthDp = 960,
            heightDp = 600,
            isTabletFlavor = false
        )
        assertFalse(phoneLandscape.isTabletLandscapePlayer)
        assertEquals(ConceptNavigationMode.BOTTOM_BAR, phoneLandscape.navigationMode)
    }

    @Test
    fun desktopLyricLayoutEngine_splitLongLyricLineIntoTwoRows_safeForEmptySingleCharAndEmojiSurrogates() {
        // 1. 空串与纯空白
        for (blankText in listOf("", "   ")) {
            val (r1, r2) = splitLongLyricLineIntoTwoRows(
                LyricLine(startTimeMs = 1000L, durationMs = 2000L, text = blankText),
                maxVisualUnitsPerLine = 12f
            )
            assertEquals("", r1.text)
            assertEquals("", r2.text)
            assertTrue(r1.durationMs >= 1L)
            assertTrue(r2.durationMs >= 1L)
        }

        // 2. 单字（中文 / ASCII）
        for (single in listOf("爱", "A")) {
            val (r1, r2) = splitLongLyricLineIntoTwoRows(
                LyricLine(startTimeMs = 2000L, durationMs = 1500L, text = single),
                maxVisualUnitsPerLine = 12f
            )
            assertEquals(single, r1.text)
            assertEquals("", r2.text)
            assertEquals(single, r1.text + r2.text)
            assertNoOrphanSurrogates("single[$single]", r1.text)
        }

        // 3. 单 emoji（占 2 个 UTF-16 char、1 个 Unicode code point），绝不可劈成半截代理对
        val singleEmoji = "\uD83C\uDFB5" // 🎵
        val (e1, e2) = splitLongLyricLineIntoTwoRows(
            LyricLine(startTimeMs = 3000L, durationMs = 2000L, text = singleEmoji),
            maxVisualUnitsPerLine = 10f
        )
        assertEquals(singleEmoji, e1.text)
        assertEquals("", e2.text)
        assertEquals(singleEmoji, e1.text + e2.text)
        assertNoOrphanSurrogates("singleEmoji.r1", e1.text)
        assertNoOrphanSurrogates("singleEmoji.r2", e2.text)

        // 4. 多 emoji 代理对字符串（偶/奇数个连续 emoji + 中英混排 emoji）
        val multiEmojiInputs = listOf(
            "\uD83C\uDFB5\uD83C\uDFB6",                                                       // 2 emoji
            "\uD83C\uDFB5\uD83C\uDFB6\uD83C\uDFB8",                                           // 3 emoji
            "\uD83C\uDFB5\uD83C\uDFB6\uD83C\uDFB8\uD83C\uDFB9\uD83C\uDFBA",                   // 5 emoji
            "\uD83D\uDE00\uD83D\uDE01\uD83D\uDE02\uD83D\uDE03\uD83D\uDE04\uD83D\uDE05\uD83D\uDE06\uD83D\uDE07", // 8 emoji
            "微风音乐\uD83C\uDFB5旋律流光\uD83D\uDE80心动瞬间\uD83C\uDFA7不停歇\uD83C\uDFB6"
        )
        for (input in multiEmojiInputs) {
            val (part1, part2) = splitLongLyricLineIntoTwoRows(
                LyricLine(startTimeMs = 5000L, durationMs = 4000L, text = input),
                maxVisualUnitsPerLine = 10f
            )
            assertNoOrphanSurrogates("multiEmoji.part1[$input]", part1.text)
            assertNoOrphanSurrogates("multiEmoji.part2[$input]", part2.text)
            assertTrue("多 emoji 长句应拆为两非空行: $input", part1.text.isNotEmpty() && part2.text.isNotEmpty())
            assertEquals("切分后拼接必须完整还原原串", input, part1.text + part2.text)
            assertTrue(part1.durationMs >= 1L && part2.durationMs >= 1L)
        }

        // 5. 带逐字时间戳（words）且含 emoji 代理对的长句切分
        val words = listOf(
            LyricWord(1000L, 400L, "微风"),
            LyricWord(1400L, 400L, "\uD83C\uDFB5"),
            LyricWord(1800L, 400L, "吹过"),
            LyricWord(2200L, 400L, "盛夏"),
            LyricWord(2600L, 400L, "\uD83C\uDFB6"),
            LyricWord(3000L, 400L, "夜晚")
        )
        val wordLine = LyricLine(
            startTimeMs = 1000L,
            durationMs = 2400L,
            text = words.joinToString("") { it.text },
            words = words
        )
        val (wRow1, wRow2) = splitLongLyricLineIntoTwoRows(wordLine, maxVisualUnitsPerLine = 6f)
        assertNoOrphanSurrogates("words.r1", wRow1.text)
        assertNoOrphanSurrogates("words.r2", wRow2.text)
        assertEquals(words, wRow1.words + wRow2.words)
        assertEquals(wordLine.text, wRow1.text + wRow2.text)
    }

    @Test
    fun carBootAutoResumeReceiver_staticSourceContract_enforcesBootWindowAntiSpoofingAndFgsClosure() {
        // 注意：app/src/car/java 仅在 car 变体参与编译，严禁在公共 test 中直接 import，统一经 TestSourceModuleReader 做三端静态契约验证
        val root = locateRepoRoot()
        val receiverFile = File(root, "app/src/car/java/com/concept/music/service/CarBootAutoResumeReceiver.kt")
        assertTrue("车机开机自启接收器源码文件必须存在", receiverFile.exists())
        val src = receiverFile.readModuleSourceText(Charsets.UTF_8)

        assertTrue("必须声明 180 秒冷启窗口常量 QUICKBOOT_MAX_UPTIME_MS = 180_000L", src.contains("QUICKBOOT_MAX_UPTIME_MS = 180_000L"))
        assertTrue("必须对 QUICKBOOT_POWERON 校验 elapsedRealtimeMs 窗口上限", src.contains("elapsedRealtimeMs >= QUICKBOOT_MAX_UPTIME_MS"))
        assertTrue("必须在 onReceive 入口前置拦截超窗 QUICKBOOT_POWERON", src.contains("elapsedMs >= QUICKBOOT_MAX_UPTIME_MS"))
        assertTrue("必须包含进程内单次开机原子防重守卫", src.contains("handledInCurrentProcess.compareAndSet(false, true)"))
        assertTrue("必须包含持久化 BOOT_COUNT 防重键", src.contains("KEY_LAST_HANDLED_BOOT_COUNT") && src.contains("Settings.Global.BOOT_COUNT"))
        assertTrue("必须包含内核 boot_id 回退防重键", src.contains("KEY_LAST_HANDLED_BOOT_ID") && src.contains("/proc/sys/kernel/random/boot_id"))
        assertTrue("必须包含 checkAndRecordBootTriggerEligible 幂等判定逻辑", src.contains("fun checkAndRecordBootTriggerEligible("))
        assertTrue("必须校验 auto_play_on_startup 用户开关与 BACKGROUND_GUARDIAN 权限", src.contains("auto_play_on_startup") && src.contains("AppPermissionType.BACKGROUND_GUARDIAN"))
        assertTrue("API 34+ 必须落盘待恢复标记而非直接拉起前台服务", src.contains("Build.VERSION_CODES.UPSIDE_DOWN_CAKE") && src.contains("KEY_PENDING_API34_BOOT_RESUME"))
        assertTrue("API 26–33 启动 FGS 必须携带 EXTRA_STARTED_AS_FGS 与内部 IPC 签名", src.contains("PlaybackService.EXTRA_STARTED_AS_FGS") && src.contains("SecurityGuards.signInternalIntent("))
    }

    @Test
    fun kugouTransport_idempotentRetryIsolation_preventsNonIdempotentPostReplayAndFailsOverReadOnlyGet() {
        val fixedClock = Clock.fixed(Instant.ofEpochSecond(1_770_000_000L), ZoneOffset.UTC)
        val dummyDevice = DeviceIdentity(
            guid = "abcdef0123456789abcdef0123456789",
            mid = "1008610086",
            dev = "PH88888888",
            dfid = "dfid_mock_01"
        )

        fun createServerRoutedTransport(server: MockWebServer): DirectKugouTransport {
            val rewriteClient = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val orig = chain.request()
                    val mockBase = server.url("/")
                    val rewrittenUrl = orig.url.newBuilder()
                        .scheme(mockBase.scheme)
                        .host(mockBase.host)
                        .port(mockBase.port)
                        .build()
                    val rewrittenReq = orig.newBuilder()
                        .url(rewrittenUrl)
                        .header("X-Original-Host", orig.url.host)
                        .build()
                    chain.proceed(rewrittenReq)
                }
                .build()
            return DirectKugouTransport(
                identity = { dummyDevice },
                client = rewriteClient,
                clock = fixedClock
            )
        }

        // 场景 A：非幂等 POST 请求（默认 idempotent = false）面对 HTTP 500 严格仅发 1 次，绝不向备选网关双倍重放
        MockWebServer().use { postServer ->
            postServer.enqueue(
                MockResponse()
                    .setResponseCode(500)
                    .setBody("""{"status":0,"error_msg":"gateway internal error"}""")
            )
            postServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"status":1,"err_code":0,"data":{"replayed":true}}""")
            )
            val transport = createServerRoutedTransport(postServer)

            val postResp = runBlocking {
                transport.call(
                    path = "/v1/playlist/create",
                    host = "https://gateway.kugou.com",
                    method = "POST",
                    body = json("name" to "测试歌单")
                )
            }
            assertEquals(500, postResp.httpCode)
            assertFalse(postResp.success)
            assertEquals("非幂等 POST 遇 HTTP 500 严禁容灾重放，必须严格仅发 1 次", 1, postServer.requestCount)
            val recordedPost = requireNotNull(postServer.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("POST", recordedPost.method)
            assertEquals("gateway.kugou.com", recordedPost.getHeader("X-Original-Host"))
        }

        // 场景 B：只读 GET 请求（默认 idempotent = true）主网关遇 HTTP 500 自动容灾切换至 gatewayretry.kugou.com 并成功返回
        MockWebServer().use { getServer ->
            getServer.enqueue(
                MockResponse()
                    .setResponseCode(500)
                    .setBody("""{"status":0,"error_msg":"primary gateway 500"}""")
            )
            getServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"status":1,"err_code":0,"data":{"ok":true}}""")
            )
            val transport = createServerRoutedTransport(getServer)

            val getResp = runBlocking {
                transport.call(
                    path = "/v1/discover/feed",
                    host = "https://gateway.kugou.com",
                    method = "GET"
                )
            }
            assertEquals(200, getResp.httpCode)
            assertTrue("只读 GET 遇主网关 500 应自动容灾重试并成功", getResp.success)
            assertEquals(true, getResp.data.get("ok")?.asSafeBoolean())
            assertEquals("只读 GET 首跳 500 后应自动切至备选网关共发 2 次请求", 2, getServer.requestCount)

            val firstReq = getServer.takeRequest(2, TimeUnit.SECONDS)
            val secondReq = getServer.takeRequest(2, TimeUnit.SECONDS)
            assertEquals("GET", firstReq?.method)
            assertEquals("gateway.kugou.com", firstReq?.getHeader("X-Original-Host"))
            assertEquals("GET", secondReq?.method)
            assertEquals("gatewayretry.kugou.com", secondReq?.getHeader("X-Original-Host"))
        }

        // 场景 C：连接前故障分类边界——仅建连/DNS 失败允许非幂等容灾，读超时严禁重放
        assertTrue(DirectKugouTransport.isPreTransmissionConnectError(ConnectException("refused")))
        assertTrue(DirectKugouTransport.isPreTransmissionConnectError(UnknownHostException("nxdomain")))
        assertFalse(DirectKugouTransport.isPreTransmissionConnectError(SocketTimeoutException("read timed out")))
    }

    // =========================================================================
    // 矩阵 3：听歌时长、推荐底线与 64-bit ID 回归验证
    // =========================================================================

    @Test
    fun modelsJsonBuilder_serializesListsAndArraysAsRealJsonArray_notStringifiedList() {
        val payload = json(
            "sources" to listOf("pc", "mobile", "tv", "car"),
            "nums" to arrayOf(1, 2, null),
            "meta" to mapOf("version" to 2, "enabled" to true),
            "omittedNull" to null
        )

        val sourcesEl = requireNotNull(payload.get("sources"))
        assertTrue("listOf(...) 必须序列化为真实 JsonArray", sourcesEl.isJsonArray)
        assertFalse("listOf(...) 绝不可被序列化为字符串 JsonPrimitive", sourcesEl.isJsonPrimitive)
        val sourcesArr = sourcesEl.asJsonArray
        assertEquals(4, sourcesArr.size())
        assertEquals(listOf("pc", "mobile", "tv", "car"), sourcesArr.map { it.asString })

        val rawJson = payload.toString()
        assertTrue("JSON 文本应包含真实数组 [\"pc\",\"mobile\",\"tv\",\"car\"]", rawJson.contains("""["pc","mobile","tv","car"]"""))
        assertFalse("JSON 文本绝不可包含字符串化列表 \"[pc, mobile, tv, car]\"", rawJson.contains("[pc, mobile, tv, car]"))

        val numsArr = requireNotNull(payload.arr("nums"))
        assertEquals(3, numsArr.size())
        assertEquals(1, numsArr[0].asSafeInt())
        assertEquals(2, numsArr[1].asSafeInt())
        assertTrue(numsArr[2].isJsonNull)

        assertEquals(2, payload.obj("meta")?.number("version"))
        assertEquals(true, payload.obj("meta")?.get("enabled").asSafeBoolean())
        assertFalse("顶层 null 键值应被跳过不写入", payload.has("omittedNull"))
    }

    @Test
    fun modelsSafeJsonExtensions_handleJsonNullAndWrongTypes_withZeroExceptionsAnd64BitLongPrecision() {
        val nestedObj = JsonObject().apply { addProperty("k", "v") }
        val mixedArr = JsonArray().apply {
            add(JsonNull.INSTANCE)
            add("not_an_object")
            add(123)
            add(nestedObj)
        }
        val malformed = JsonObject().apply {
            add("nullField", JsonNull.INSTANCE)
            add("objAsStr", nestedObj)
            add("arrAsNum", mixedArr)
            addProperty("badIntStr", "abc_not_int")
            addProperty("bigLongStr", "9876543210123")
            addProperty("bigLongNum", 9_876_543_210_123L)
            addProperty("boolTrueStr", "true")
            addProperty("boolOneStr", "1")
            addProperty("boolZeroNum", 0)
            addProperty("boolInvalidStr", "maybe")
            addProperty("nullLiteral", "null")
            addProperty("undefinedLiteral", "undefined")
            add("mixedObjects", mixedArr)
        }

        // JsonNull 与 null 元素对全部安全判型扩展均返回 null，零异常
        val nullCandidates: List<JsonElement?> = listOf(null, JsonNull.INSTANCE)
        for (el in nullCandidates) {
            assertNull(el.asSafeJsonObject())
            assertNull(el.asSafeJsonArray())
            assertNull(el.asSafeString())
            assertNull(el.asSafeLong())
            assertNull(el.asSafeInt())
            assertNull(el.asSafeBoolean())
        }

        // 类型错配（对象当字符串/整数、数组当对象/数字、非数字字符串）零 ClassCastException / UnsupportedOperationException
        assertNull(malformed.text("nullField"))
        assertNull(malformed.text("objAsStr"))
        assertNull(malformed.text("arrAsNum"))
        assertNull(malformed.number("nullField"))
        assertNull(malformed.number("objAsStr"))
        assertNull(malformed.number("arrAsNum"))
        assertNull(malformed.number("badIntStr"))
        assertNull(malformed.number("bigLongStr"))
        assertNull(malformed.obj("nullField"))
        assertNull(malformed.obj("arrAsNum"))
        assertNull(malformed.obj("badIntStr"))
        assertNull(malformed.arr("nullField"))
        assertNull(malformed.arr("objAsStr"))
        assertNull(malformed.arr("badIntStr"))
        assertNull(malformed.nonBlankText("nullLiteral"))
        assertNull(malformed.nonBlankText("undefinedLiteral"))
        assertNull(malformed.longVal("nullField"))
        assertNull(malformed.longVal("objAsStr"))
        assertNull(malformed.longVal("arrAsNum"))
        assertNull(malformed.longVal("badIntStr"))

        // 64-bit 数值与字符串均完整无损解析
        assertEquals(9_876_543_210_123L, malformed.get("bigLongStr").asSafeLong())
        assertEquals(9_876_543_210_123L, malformed.get("bigLongNum").asSafeLong())
        assertEquals(9_876_543_210_123L, malformed.longVal("bigLongStr"))
        assertEquals(9_876_543_210_123L, malformed.longVal("bigLongNum"))

        // 布尔判型与混合数组安全过滤
        assertEquals(true, malformed.get("boolTrueStr").asSafeBoolean())
        assertEquals(true, malformed.get("boolOneStr").asSafeBoolean())
        assertEquals(false, malformed.get("boolZeroNum").asSafeBoolean())
        assertNull(malformed.get("boolInvalidStr").asSafeBoolean())

        val extractedObjects = malformed.objects("mixedObjects")
        assertEquals("objects() 必须安全跳过 JsonNull 与原始值，仅保留合法 JsonObject", 1, extractedObjects.size)
        assertEquals("v", extractedObjects.single().text("k"))
    }

    @Test
    fun localBlacklistFilter_atomicSnapshotSwitch_keepsQueriesConsistentAndConcurrentSafe() {
        val hashA = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        val hashB = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB"
        val mix64A = "4500000000123"
        val mix64B = "4500000000999"

        val songA = Song(
            id = "sA",
            hash = hashA.lowercase(),
            title = "旧黑名单曲A",
            artist = "普通歌手",
            albumAudioId = 4_500_000_000_123L,
            mixSongId = mix64A
        )
        val songArtistA = Song(
            id = "sArtistA",
            hash = "11111111111111111111111111111111",
            title = "合作曲",
            artist = "林俊杰、屏蔽歌手甲",
            artistId = "90001"
        )
        val songB = Song(
            id = "sB",
            hashFlac = hashB,
            title = "新黑名单曲B",
            artist = "另一歌手",
            albumAudioId = 4_500_000_000_999L,
            mixSongId = mix64B
        )
        val songSafe = Song(
            id = "sSafe",
            hash = "CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC",
            title = "安全放行曲",
            artist = "正常歌手"
        )

        // 1. 初始快照写入批 A
        LocalBlacklistFilter.syncFromEntries(
            songs = listOf(BlacklistEntry(key = hashA, name = "A", label = "song", mixSongId = mix64A)),
            singers = listOf(BlacklistEntry(key = "90001", name = "屏蔽歌手甲", label = "singer"))
        )
        assertTrue(LocalBlacklistFilter.hasAnyEntries())
        assertTrue(LocalBlacklistFilter.isBlocked(songA))
        assertTrue(LocalBlacklistFilter.isBlocked(songArtistA))
        assertFalse(LocalBlacklistFilter.isBlocked(songB))
        assertFalse(LocalBlacklistFilter.isBlocked(songSafe))

        val frozenNamesBeforeSwitch = LocalBlacklistFilter.blockedArtistNamesSnapshot()
        assertTrue("屏蔽歌手甲" in frozenNamesBeforeSwitch)

        // 2. 原子切换至批 B：旧条目全部失效，新条目立即生效，且先前冻结快照不受污染
        LocalBlacklistFilter.syncFromEntries(
            songs = listOf(BlacklistEntry(key = hashB.lowercase(), name = "B", label = "song", mixSongId = mix64B)),
            singers = listOf(BlacklistEntry(key = "90002", name = "屏蔽歌手乙", label = "singer"))
        )
        assertFalse("原子切换后旧批歌曲黑名单必须立即解除", LocalBlacklistFilter.isBlocked(songA))
        assertFalse("原子切换后旧批歌手黑名单必须立即解除", LocalBlacklistFilter.isBlocked(songArtistA))
        assertTrue("原子切换后新批歌曲黑名单必须立即生效", LocalBlacklistFilter.isBlocked(songB))
        assertFalse(LocalBlacklistFilter.isBlocked(songSafe))
        assertTrue("旧冻结快照应保持不可变不受后续切换污染", "屏蔽歌手甲" in frozenNamesBeforeSwitch)
        assertFalse("屏蔽歌手乙" in frozenNamesBeforeSwitch)

        // 3. 并发读写一致性验证：单次 filterSongs 只能观测到完整的快照 A 或完整的快照 B，绝不出现撕裂或 CME
        val stopFlag = AtomicBoolean(false)
        val failureRef = AtomicReference<Throwable?>(null)
        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(3)
        val pool = Executors.newFixedThreadPool(3)
        try {
            val batchSongs = listOf(songA, songB, songSafe)
            // 写线程高频原子切换快照 A / B
            pool.submit {
                try {
                    startLatch.await()
                    var toggle = false
                    repeat(600) {
                        if (toggle) {
                            LocalBlacklistFilter.syncFromEntries(
                                songs = listOf(BlacklistEntry(key = hashA, name = "A", label = "song", mixSongId = mix64A)),
                                singers = emptyList()
                            )
                        } else {
                            LocalBlacklistFilter.syncFromEntries(
                                songs = listOf(BlacklistEntry(key = hashB, name = "B", label = "song", mixSongId = mix64B)),
                                singers = emptyList()
                            )
                        }
                        toggle = !toggle
                    }
                } catch (t: Throwable) {
                    failureRef.compareAndSet(null, t)
                } finally {
                    stopFlag.set(true)
                    doneLatch.countDown()
                }
            }
            // 双读线程持续验证单次 filterSongs 快照原子一致性（要么过滤 A 保留 B，要么过滤 B 保留 A）
            repeat(2) {
                pool.submit {
                    try {
                        startLatch.await()
                        while (!stopFlag.get()) {
                            val filteredIds = LocalBlacklistFilter.filterSongs(batchSongs).map { it.id }
                            val validSnapA = filteredIds == listOf("sB", "sSafe")
                            val validSnapB = filteredIds == listOf("sA", "sSafe")
                            if (!validSnapA && !validSnapB) {
                                fail("观测到撕裂黑名单快照结果: $filteredIds")
                            }
                        }
                    } catch (t: Throwable) {
                        failureRef.compareAndSet(null, t)
                    } finally {
                        doneLatch.countDown()
                    }
                }
            }
            startLatch.countDown()
            assertTrue("并发黑名单快照压测应在超时内完成", doneLatch.await(10, TimeUnit.SECONDS))
            failureRef.get()?.let { throw it }
        } finally {
            pool.shutdownNow()
        }

        // 4. 增量 add/remove 与 clear 一致性
        LocalBlacklistFilter.clear()
        assertFalse(LocalBlacklistFilter.hasAnyEntries())
        LocalBlacklistFilter.addSong(songA)
        assertTrue(LocalBlacklistFilter.isBlocked(songA))
        LocalBlacklistFilter.removeSongEntry(BlacklistEntry(key = hashA, name = "A", label = "song", mixSongId = mix64A))
        assertFalse(LocalBlacklistFilter.isBlocked(songA))
    }

    @Test
    fun listenStatsDurationClamping_recommendationHardBlockFloor_and64BitSongIdParsing() {
        // 1. 听歌时长回归：时钟异常大跳变应按 maxSingleTickDeltaMs 封顶、时钟倒拨不得产生负数，且 64-bit ID 归并无截断
        val repo = LocalListenStatsRepository(context = null)
        var elapsed = 100_000L
        var wall = 1_800_000_000_000L
        val tracker = ListenSessionTracker(
            statsRepoProvider = { repo },
            userIdProvider = { "u_64bit" },
            elapsedRealtimeProvider = { elapsed },
            wallClockProvider = { wall },
            maxSingleTickDeltaMs = 150_000L
        )
        val song64 = Song(
            id = "mix_5000000001",
            hash = "1234567890abcdef1234567890abcdef",
            title = "超32位ID测试曲",
            artist = "测试歌手",
            durationMs = 240_000L,
            audioId = 5_000_000_001L,
            albumAudioId = 6_000_000_002L,
            mixSongId = "6000000002"
        )
        tracker.prepareMediaItemLoad(song64, preserveSession = false)
        tracker.onMediaItemTransition(song64.id, song64, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED, 240_000L, 1f, isPlaying = true)

        // 时钟倒拨不应产生负时长或提前计次
        elapsed -= 30_000L
        tracker.onPeriodicTick(song64.id, 240_000L, 1f)
        assertEquals(0, repo.getTotalPlayCount("u_64bit"))

        // 单次 1 小时异常跳变必须被 maxSingleTickDeltaMs (150s) 封顶而非记入 3600s
        elapsed += 3_600_000L
        wall += 150_000L
        tracker.onPeriodicTick(song64.id, 240_000L, 1f)
        tracker.onPlaybackEnded()

        val snap = repo.queryRank("u_64bit", LocalListenStatsRepository.PERIOD_ALL, nowMs = wall)
        assertEquals(1, snap.totalPlayCount)
        assertEquals("单次大跳变时长必须被严格封顶在 maxSingleTickDeltaMs", 150_000L, snap.songs.single().playedMs)
        assertEquals(5_000_000_001L, snap.songs.single().song.audioId)
        assertEquals(6_000_000_002L, snap.songs.single().song.albumAudioId)

        // 2. 推荐底线回归：当全部候选均为硬屏蔽或无版权/不可播时，严格返回空列表绝不兜底放行
        val blockedSong = Song(id = "blk", hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", title = "已拉黑", artist = "歌手X")
        val noCopyrightSong = Song(
            id = "nocp",
            hash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
            title = "无版权曲",
            artist = "歌手Y",
            copyrightUnavailable = true
        )
        val unplayableSong = Song(id = "empty_hash", hash = "", playUrl = "", title = "无源曲", artist = "歌手Z")
        val safeBackupSong = Song(id = "ok_backup", hash = "cccccccccccccccccccccccccccccccc", title = "安全备选曲", artist = "歌手W")

        val allInvalidRes = PersonalRecommendationEngine.filterSafePlayableSongs(
            enriched = listOf(blockedSong, noCopyrightSong, unplayableSong),
            backupEnriched = emptyList(),
            targetSize = 10,
            isHardBlockedFn = { it.id == "blk" }
        )
        assertTrue("全部候选被硬屏蔽或不可播时必须返回空列表，绝不兜底放行", allInvalidRes.isEmpty())

        val withBackupRes = PersonalRecommendationEngine.filterSafePlayableSongs(
            enriched = listOf(blockedSong, noCopyrightSong, unplayableSong),
            backupEnriched = listOf(safeBackupSong),
            targetSize = 10,
            isHardBlockedFn = { it.id == "blk" }
        )
        assertEquals(listOf("ok_backup"), withBackupRes.map { it.id })

        // 3. 64-bit ID 协议解析回归：超过 Int.MAX_VALUE 的 audio_id / album_audio_id 完整保留
        val store = StubSessionStore()
        val dummyTransport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse = ApiResponse(JsonObject())
        }
        val musicRepo = MusicApiRepository(
            transport = dummyTransport,
            accounts = AccountRepository(store, AuthRepository(dummyTransport, store), dummyTransport)
        )
        val rawSongJson = json(
            "hash" to "0123456789abcdef0123456789abcdef",
            "songname" to "64位ID曲目",
            "singername" to "测试歌手",
            "audio_id" to "4294967299",
            "album_audio_id" to "8800000001234",
            "duration" to 215
        )
        val parsedSong = musicRepo.parseSong(rawSongJson)
        assertEquals(4_294_967_299L, parsedSong.audioId)
        assertEquals(8_800_000_001_234L, parsedSong.albumAudioId)
        assertEquals("8800000001234", parsedSong.mixSongId)
    }

    // =========================================================================
    // 矩阵 4：全仓静态架构不变式护栏（基于 TestSourceModuleReader 扫描 app/src/）
    // =========================================================================

    @Test
    fun archInvariant1_privacyAndDecision4_zeroHardcodedLegacyUidAcrossAllFlavorSources() {
        val root = locateRepoRoot()
        val forbiddenUid = "8745" + "55157"
        val sourceRoots = listOf("app/src/main", "app/src/phone", "app/src/tablet", "app/src/car")
        val textExtensions = setOf("kt", "java", "xml", "json", "js", "html", "pro", "txt", "conf")

        var scannedFileCount = 0
        val violations = mutableListOf<String>()

        for (relDir in sourceRoots) {
            val dir = File(root, relDir)
            assertTrue("源码目录必须存在: $relDir", dir.exists() && dir.isDirectory)
            var dirFileCount = 0
            dir.walkTopDown()
                .filter { it.isFile && it.extension.lowercase() in textExtensions }
                .forEach { file ->
                    dirFileCount++
                    scannedFileCount++
                    val content = file.readModuleSourceText(Charsets.UTF_8)
                    if (content.contains(forbiddenUid)) {
                        violations.add(file.relativeTo(root).path.replace('\\', '/'))
                    }
                }
            assertTrue("目录 $relDir 必须包含可扫描源码文件", dirFileCount > 0)
        }

        assertTrue("全仓源码扫描数过少，可能定位异常 (scanned=$scannedFileCount)", scannedFileCount >= 50)
        assertTrue(
            "隐私与决策 #4 违例：以下源码文件残留硬编码 UID $forbiddenUid -> $violations",
            violations.isEmpty()
        )
    }

    @Test
    fun archInvariant2_fgsFiveSecondContractAndCarBootAntiSpoofing() {
        val root = locateRepoRoot()

        // 1. PlaybackService.kt：onStartCommand 最早阶段必须校验 EXTRA_STARTED_AS_FGS 并拉起 ServiceCompat.startForeground
        val playbackServiceFile = File(root, "app/src/main/java/com/concept/music/service/PlaybackService.kt")
        assertTrue(playbackServiceFile.exists())
        val playbackSrc = playbackServiceFile.readModuleSourceText(Charsets.UTF_8)

        assertTrue("PlaybackService 必须定义 EXTRA_STARTED_AS_FGS 常量", playbackSrc.contains("const val EXTRA_STARTED_AS_FGS"))
        assertTrue("PlaybackService 必须调用 ServiceCompat.startForeground 满足 FGS 契约", playbackSrc.contains("ServiceCompat.startForeground("))

        val onStartIdx = playbackSrc.indexOf("override fun onStartCommand(")
        assertTrue("PlaybackService 必须重写 onStartCommand", onStartIdx >= 0)
        val onStartBody = playbackSrc.substring(onStartIdx, minOf(playbackSrc.length, onStartIdx + 2_200))
        val fgsExtraIdx = onStartBody.indexOf("EXTRA_STARTED_AS_FGS")
        val promoteIdx = onStartBody.indexOf("promoteToForegroundForBootstrap()")
        val verifyIdx = onStartBody.indexOf("verifyInternalIntent")
        val superOnStartIdx = onStartBody.indexOf("super.onStartCommand(")

        assertTrue("onStartCommand 必须显式校验 EXTRA_STARTED_AS_FGS", fgsExtraIdx >= 0)
        assertTrue("onStartCommand 必须调用 promoteToForegroundForBootstrap()", promoteIdx > fgsExtraIdx)
        assertTrue("FGS 5s 兜底升级必须早于内部 Intent 验权与 super.onStartCommand", verifyIdx > promoteIdx && superOnStartIdx > promoteIdx)

        // 2. CarBootAutoResumeReceiver.kt：180s 开机窗口与单次开机防重守卫
        val carBootFile = File(root, "app/src/car/java/com/concept/music/service/CarBootAutoResumeReceiver.kt")
        assertTrue(carBootFile.exists())
        val carBootSrc = carBootFile.readModuleSourceText(Charsets.UTF_8)
        assertTrue("CarBootAutoResumeReceiver 必须含 180_000L 开机窗口常量", carBootSrc.contains("180_000L"))
        assertTrue(
            "CarBootAutoResumeReceiver 必须含进程内与持久化单次开机防重守卫",
            carBootSrc.contains("handledInCurrentProcess.compareAndSet(false, true)") &&
                carBootSrc.contains("KEY_LAST_HANDLED_BOOT_COUNT") &&
                carBootSrc.contains("KEY_LAST_HANDLED_BOOT_ID")
        )
    }

    @Test
    fun archInvariant3_keystoreFailSafeDecision2_distinguishesPermanentAndTransientFailures() {
        val root = locateRepoRoot()

        // 1. SessionStore.kt 静态 Fail-Safe 不变式
        val sessionStoreFile = File(root, "app/src/main/java/com/concept/music/data/kugou/SessionStore.kt")
        assertTrue(sessionStoreFile.exists())
        val sessionSrc = sessionStoreFile.readModuleSourceText(Charsets.UTF_8)

        assertTrue("SessionStore 必须提供 isKeystoreMasterKeyFatal 永久密钥失效判定", sessionSrc.contains("fun isKeystoreMasterKeyFatal("))
        assertTrue("SessionStore 必须提供 isEncryptedRecordPermanentlyCorrupt 单条损坏判定", sessionSrc.contains("fun isEncryptedRecordPermanentlyCorrupt("))
        assertTrue("SessionStore 获取 V2 密钥瞬时返回 null 时必须直接返回而不清空密文", sessionSrc.contains("val secretKey = getOrCreateSecretKeyV2(forceRecreate = false) ?: return null"))

        val sessionMethodIdx = sessionSrc.indexOf("override fun session(id: String)")
        assertTrue(sessionMethodIdx >= 0)
        val sessionMethodBody = sessionSrc.substring(sessionMethodIdx, minOf(sessionSrc.length, sessionMethodIdx + 2_500))
        assertTrue("session() 必须按永久主密钥失效 / 单条损坏 / 瞬时故障三路分流", sessionMethodBody.contains("isKeystoreMasterKeyFatal(t)") && sessionMethodBody.contains("isEncryptedRecordPermanentlyCorrupt(t)"))
        val transientElseIdx = sessionMethodBody.indexOf("else -> {")
        assertTrue("session() V2 捕获分支必须保留瞬时异常 else 保护块", transientElseIdx >= 0)
        val transientElseBlock = sessionMethodBody.substring(
            transientElseIdx,
            sessionMethodBody.indexOf("}", startIndex = transientElseIdx) + 1
        )
        assertFalse("session() 瞬时故障分支严禁删除 V2 密文", transientElseBlock.contains("secrets.edit()") || transientElseBlock.contains("clearOnlyV2EncryptedRecords"))
        assertFalse("session() 瞬时故障分支严禁重建 V2 主密钥", transientElseBlock.contains("forceRecreate = true") || transientElseBlock.contains("deleteEntry"))

        // 2. IpcAndWindowSecurityGuards.kt 静态 Fail-Safe 不变式
        val ipcGuardsFile = File(root, "app/src/main/java/com/concept/music/util/IpcAndWindowSecurityGuards.kt")
        assertTrue(ipcGuardsFile.exists())
        val ipcSrc = ipcGuardsFile.readModuleSourceText(Charsets.UTF_8)

        assertTrue("IpcAndWindowSecurityGuards 必须提供 isIpcKeystoreKeyPermanentlyInvalid", ipcSrc.contains("fun isIpcKeystoreKeyPermanentlyInvalid("))
        assertTrue("IpcAndWindowSecurityGuards 必须将 UserNotAuthenticatedException 视为非永久失效", ipcSrc.contains("if (cur is UserNotAuthenticatedException)"))
        assertTrue(
            "IpcAndWindowSecurityGuards 必须显式区分 TransientFailure / PermanentKeyInvalid / AbsentOrCorrupt 三态",
            ipcSrc.contains("data object TransientFailure") &&
                ipcSrc.contains("data object PermanentKeyInvalid") &&
                ipcSrc.contains("data object AbsentOrCorrupt")
        )
        val transientCaseIdx = ipcSrc.indexOf("DecryptIpcTokenResult.TransientFailure -> {")
        assertTrue("getOrCreateInternalIpcToken 必须单独处理 TransientFailure", transientCaseIdx >= 0)
        val permanentCaseIdx = ipcSrc.indexOf("DecryptIpcTokenResult.PermanentKeyInvalid", startIndex = transientCaseIdx)
        assertTrue("TransientFailure 后应紧接 PermanentKeyInvalid 分支", permanentCaseIdx > transientCaseIdx)
        val transientCaseBlock = ipcSrc.substring(transientCaseIdx, permanentCaseIdx)
        assertTrue("IPC KeyStore 瞬时故障必须回退进程内临时令牌", transientCaseBlock.contains("ephemeralFallbackToken"))
        assertFalse("IPC KeyStore 瞬时故障严禁 forceRecreate 重建密钥或抹除磁盘密文", transientCaseBlock.contains("forceRecreate = true") || transientCaseBlock.contains("prefs.edit()"))

        // 3. 运行期故障分类验证（纯 JDK/Gson 异常，确保瞬时异常绝不触发永久销毁分支）
        val transientErrors = listOf(
            ProviderException("TEE busy"),
            KeyStoreException("Binder transaction failed"),
            IllegalStateException("AndroidKeyStore temporarily unavailable")
        )
        for (err in transientErrors) {
            assertFalse("瞬时故障 ${err.javaClass.simpleName} 不得误判为主密钥永久失效", isKeystoreMasterKeyFatal(err))
            assertFalse("瞬时故障 ${err.javaClass.simpleName} 不得误判为单条密文永久损坏", isEncryptedRecordPermanentlyCorrupt(err))
            assertFalse("瞬时故障 ${err.javaClass.simpleName} 不得误判为 IPC 密钥永久失效", IpcAndWindowSecurityGuards.isIpcKeystoreKeyPermanentlyInvalid(err))
        }
        assertTrue(isKeystoreMasterKeyFatal(UnrecoverableKeyException("lost")))
        assertTrue(isKeystoreMasterKeyFatal(InvalidKeyException("invalid")))
        assertTrue(IpcAndWindowSecurityGuards.isIpcKeystoreKeyPermanentlyInvalid(UnrecoverableKeyException("lost")))
        assertTrue(isEncryptedRecordPermanentlyCorrupt(AEADBadTagException("tampered")))
        assertTrue(isEncryptedRecordPermanentlyCorrupt(JsonParseException("corrupt json")))
    }

    @Test
    fun archInvariant4_uiCrashAndTouchDeadlockRegressionGuards() {
        val root = locateRepoRoot()

        // 1. VerificationDialog.kt 必须用 key(request.id) 包裹 AndroidView，杜绝复用已销毁 WebView 崩溃
        val verificationSrc = File(root, "app/src/main/java/com/concept/music/ui/account/VerificationDialog.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertTrue("VerificationDialog.kt 必须包含 key(request.id)", verificationSrc.contains("key(request.id)"))
        val keyIdx = verificationSrc.indexOf("key(request.id)")
        val androidViewIdx = verificationSrc.indexOf("AndroidView(", startIndex = keyIdx)
        assertTrue("VerificationDialog.kt 的 key(request.id) 必须包裹 AndroidView", androidViewIdx in (keyIdx + 1)..(keyIdx + 120))

        // 2. CreatePlaylistDialog.kt 必须传 dismissable = !isSubmitting 防提交中遮罩触摸死锁
        val createPlaylistSrc = File(root, "app/src/main/java/com/concept/music/ui/components/CreatePlaylistDialog.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "CreatePlaylistDialog.kt 必须声明 dismissable = !isSubmitting",
            createPlaylistSrc.contains("dismissable = !isSubmitting")
        )

        // 3. SystemLyricBridge.kt 必须区分 Build.VERSION_CODES.R (ALWAYS) 与 Build.VERSION_CODES.P (SHORT_EDGES)
        val systemLyricSrc = File(root, "app/src/main/java/com/concept/music/service/SystemLyricBridge.kt")
            .readModuleSourceText(Charsets.UTF_8)
        val cutoutRIdx = systemLyricSrc.indexOf("Build.VERSION_CODES.R")
        val alwaysIdx = systemLyricSrc.indexOf("LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS")
        val cutoutPIdx = systemLyricSrc.indexOf("Build.VERSION_CODES.P")
        val shortEdgesIdx = systemLyricSrc.indexOf("LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES")
        assertTrue("SystemLyricBridge.kt 必须对 Android 11+ (R) 使用 LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS", cutoutRIdx >= 0 && alwaysIdx > cutoutRIdx)
        assertTrue("SystemLyricBridge.kt 必须对 Android 9-10 (P) 回退 LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES", cutoutPIdx > alwaysIdx && shortEdgesIdx > cutoutPIdx)

        // 4. MainAppScaffold.kt 与 MainGlobalOverlaysHost.kt 严禁出现绕过 safeNavigate 的裸 .navigate( 调用
        val scaffoldSrc = File(root, "app/src/main/java/com/concept/music/ui/navigation/MainAppScaffold.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertTrue("MainAppScaffold.kt 必须通过 navController.safeNavigate 封装路由跳转", scaffoldSrc.contains("navController.safeNavigate("))
        assertFalse("MainAppScaffold.kt 严禁残留裸 .navigate( 调用", scaffoldSrc.contains(".navigate("))

        val overlaysHostFile = File(root, "app/src/main/java/com/concept/music/ui/navigation/MainGlobalOverlaysHost.kt")
        assertTrue(overlaysHostFile.exists())
        val overlaysHostSrc = overlaysHostFile.readModuleSourceText(Charsets.UTF_8)
        assertFalse("MainGlobalOverlaysHost.kt 严禁残留裸 .navigate( 调用", overlaysHostSrc.contains(".navigate("))
    }

    @Test
    fun archInvariant5_r8ProguardRulesPreserveCorePersistedModelsAndEnums() {
        val root = locateRepoRoot()
        val proguardFile = File(root, "app/proguard-rules.pro")
        assertTrue("app/proguard-rules.pro 必须存在", proguardFile.exists())
        val rules = proguardFile.readModuleSourceText(Charsets.UTF_8)

        val requiredKeepRules = listOf(
            // 核心领域模型与推荐/本地统计/歌单/下载/账号/队列持久化类
            "-keep class com.concept.music.data.model.** { *; }",
            "-keep class com.concept.music.data.recommendation.PersistedTasteProfile { *; }",
            "-keep class com.concept.music.data.recommendation.PersistedPreferenceRecord { *; }",
            "-keep class com.concept.music.data.recommendation.SongTagMeta { *; }",
            "-keep class com.concept.music.data.repository.LocalListen* { *; }",
            "-keep class com.concept.music.data.repository.PersistedLocalMusicIndex { *; }",
            "-keep class com.concept.music.data.repository.LocalOnlyPlaylistRecord { *; }",
            "-keep class com.concept.music.data.repository.PersistedLocalPlaylistStore { *; }",
            "-keep class com.concept.music.data.repository.RecognizedSongRecord { *; }",
            "-keep class com.concept.music.service.DownloadTaskItem { *; }",
            "-keep class com.concept.music.service.CarBluetoothDeviceRecord { *; }",
            "-keep class com.concept.music.service.PreCarEverydaySnapshot { *; }",
            "-keep class com.concept.music.data.kugou.SavedAccount { *; }",
            "-keep class com.concept.music.data.kugou.KugouSession { *; }",
            "-keep class com.concept.music.data.kugou.DeviceIdentity { *; }",
            "-keep class com.concept.music.ui.viewmodel.SavedPlayQueue { *; }",
            // 核心持久化枚举
            "-keep enum com.concept.music.service.DownloadTaskStatus { *; }",
            "-keep enum com.concept.music.service.CarDeviceClassification { *; }",
            "-keep enum com.concept.music.service.CarCabinAcousticMode { *; }",
            "-keep enum com.concept.music.service.CarInterludeStyle { *; }",
            "-keep enum com.concept.music.service.CarConnectionSource { *; }",
            "-keep enum com.concept.music.ui.theme.CarPerformanceMode { *; }",
            "-keep enum com.concept.music.data.kugou.LoginChannel { *; }",
            "-keep enum com.concept.music.service.EffectPreset { *; }",
            "-keep enum com.concept.music.service.ReverbMode { *; }",
            "-keep enum com.concept.music.service.PeqFilterType { *; }",
            "-keep enum com.concept.music.service.AudioFocusMode { *; }",
            "-keep enum com.concept.music.service.BluetoothDeviceCategory { *; }",
            "-keep enum com.concept.music.ui.viewmodel.PlayMode { *; }",
            "-keep enum com.concept.music.ui.viewmodel.CoverStyle { *; }",
            "-keep enum com.concept.music.ui.viewmodel.PlayerBackgroundStyle { *; }",
            "-keep enum com.concept.music.ui.viewmodel.LyricAlignment { *; }",
            "-keep enum com.concept.music.ui.viewmodel.LyricHighlightTheme { *; }",
            // Gson 泛型签名与 Media3 FFmpeg 反射渲染器
            "-keepattributes Signature, *Annotation*, InnerClasses, EnclosingMethod",
            "-keep class com.google.gson.reflect.TypeToken { *; }",
            "-keep class androidx.media3.decoder.ffmpeg.** { *; }"
        )

        val missing = requiredKeepRules.filterNot { rules.contains(it) }
        assertTrue(
            "app/proguard-rules.pro 缺失核心持久化/混淆保护规则: $missing",
            missing.isEmpty()
        )
    }

    @Test
    fun curationLoadMoreLock_wrapsWithContextInOuterTryFinally() {
        val root = locateRepoRoot()
        val src = File(root, "app/src/main/java/com/concept/music/ui/viewmodel/HomeViewModel.kt")
            .readModuleSourceText(Charsets.UTF_8)
            .replace("\r\n", "\n")

        val expectedPattern =
            "            if (!inFlightCurationLoadMoreKeys.add(lockKey)) return existing\n" +
                "        }\n" +
                "        return try {\n" +
                "            withContext(Dispatchers.IO) {"
        val matches = Regex(Regex.escape(expectedPattern)).findAll(src).count()
        assertEquals(
            "3 个灵感歌单分页加载入口必须在 add(lockKey) 后立即以外层 try { withContext(Dispatchers.IO) { ... } } finally 释放锁",
            3,
            matches
        )
        assertFalse(
            "不得回退为先进入 withContext(Dispatchers.IO) 再 try 的取消泄漏窗口",
            src.contains("if (!inFlightCurationLoadMoreKeys.add(lockKey)) return existing\n        }\n        return withContext(Dispatchers.IO) {")
        )
    }

    @Test
    fun runtimeCaches_lowMemoryHooksCoverBakedSoftShadowAndSceneSubTagCatalog() {
        val root = locateRepoRoot()
        val appSrc = File(root, "app/src/main/java/com/concept/music/ConceptMusicApp.kt")
            .readModuleSourceText(Charsets.UTF_8)
            .replace("\r\n", "\n")
        val trimPressureBlock = appSrc.substringAfter("if (shouldClearFullRuntimeCachesOnTrimMemory(level)) {")
            .substringBefore("\n        }\n    }\n\n    override fun onLowMemory()")
        val lowMemoryBlock = appSrc.substringAfter("override fun onLowMemory() {")
            .substringBefore("\n    }\n\n    override fun newImageLoader()")
        val uiHiddenBlock = appSrc.substringAfter("if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {")
            .substringBefore("if (shouldClearFullRuntimeCachesOnTrimMemory(level)) {")

        assertTrue(
            "onTrimMemory 显著内存压力分支必须释放 bakedSoftShadowCache",
            trimPressureBlock.contains("clearBakedSoftShadowCache()")
        )
        assertTrue(
            "onLowMemory 必须释放 bakedSoftShadowCache",
            lowMemoryBlock.contains("clearBakedSoftShadowCache()")
        )
        assertFalse(
            "常规 TRIM_MEMORY_UI_HIDDEN 不应清空预烘焙柔影热缓存",
            uiHiddenBlock.contains("clearBakedSoftShadowCache()")
        )

        val repoSrc = File(root, "app/src/main/java/com/concept/music/data/kugou/MusicRepository.kt")
            .readModuleSourceText(Charsets.UTF_8)
            .replace("\r\n", "\n")
        val clearBlock = repoSrc.substringAfter("fun clearRuntimeMetadataCache() {")
            .substringBefore("\n    }\n")
        val trimBlock = repoSrc.substringAfter("fun trimNonEssentialRuntimeCaches() {")
            .substringBefore("\n    }\n")
        assertTrue(
            "clearRuntimeMetadataCache 必须清空 sceneSubTagCatalogCache",
            clearBlock.contains("sceneSubTagCatalogCache.clear()")
        )
        assertTrue(
            "trimNonEssentialRuntimeCaches 必须修剪 sceneSubTagCatalogCache",
            trimBlock.contains("sceneSubTagCatalogCache.trimToSize(")
        )
    }
}
