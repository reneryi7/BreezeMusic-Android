package com.concept.music

import com.concept.music.data.kugou.*
import com.concept.music.data.model.*
import com.concept.music.ui.theme.CoverTonalPalette
import com.concept.music.ui.theme.composeColorToHsv
import com.concept.music.ui.theme.perceptualLuminance
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.readableSubtleOnDarkSurface
import com.concept.music.ui.theme.toCoverColorRoles
import com.concept.music.ui.theme.toTonalPalette
import com.concept.music.ui.theme.wcagContrastRatio
import com.concept.music.ui.viewmodel.CoverStyle
import com.concept.music.ui.viewmodel.LyricAlignment
import com.concept.music.ui.viewmodel.LyricHighlightTheme
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import com.concept.music.ui.viewmodel.PlayerUiState
import com.concept.music.ui.viewmodel.SavedPlayQueue
import com.concept.music.ui.viewmodel.PlayMode
import com.concept.music.service.AudioEffectState
import com.concept.music.service.SystemLyricState
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UiAlignmentRegressionTest {

    @Test
    fun testPlayerUiStateDefaults() {
        val state = PlayerUiState()
        assertEquals(0, state.commentCount)
        assertEquals(CoverStyle.VINYL, state.coverStyle)
        assertEquals(3, CoverStyle.entries.size)
        assertTrue(CoverStyle.entries.contains(CoverStyle.SQUARE))
        assertTrue(CoverStyle.entries.contains(CoverStyle.IMMERSIVE))
        assertFalse(state.showTranslation)
        assertFalse(state.showPhonetic)
        assertEquals(LyricAlignment.LEFT, state.lyricAlignment)
        assertEquals(24f, state.lyricFontSize, 0.01f)
        assertTrue(state.lyricBlurEnabled)
        assertTrue(state.lyricWordByWord)
        assertEquals("hot", state.commentType)
        assertEquals(PlayerBackgroundStyle.COVER_BLUR, state.playerBackgroundStyle)
        assertEquals(4, PlayerBackgroundStyle.entries.size)
        assertTrue(PlayerBackgroundStyle.entries.none { it.name == "DEEP_OLED" || it.label.contains("纯黑") })
        assertTrue(state.dynamicCoverAccentEnabled)
        assertEquals(0.84f, state.lyricTranslationScale, 0.01f)
        assertTrue(state.motionOrientationPermissionEnabled)
        assertEquals(LyricHighlightTheme.DYNAMIC_COVER, state.lyricHighlightTheme)
        assertTrue(LyricHighlightTheme.entries.contains(LyricHighlightTheme.DYNAMIC_COVER))
        assertEquals(1.0f, SystemLyricState().desktopWidthFraction, 0.01f)
        assertFalse(AudioEffectState().equalLoudnessCompensation)
        assertFalse(state.allowPlayWithOtherApps)
        assertTrue(state.wiredHeadsetControlEnabled)
        assertEquals(11, com.concept.music.ui.settings.SettingsCategory.entries.size)
        assertTrue(com.concept.music.ui.settings.SettingsCategory.entries.contains(com.concept.music.ui.settings.SettingsCategory.WIDGETS))
        assertFalse("外观与播放样式副标题不应再包含小组件", com.concept.music.ui.settings.SettingsCategory.APPEARANCE.subtitle.contains("小组件"))
        assertTrue(com.concept.music.ui.settings.SettingsCategory.entries.contains(com.concept.music.ui.settings.SettingsCategory.CAR_INTERCONNECT))
        assertTrue(com.concept.music.ui.settings.SettingsCategory.entries.contains(com.concept.music.ui.settings.SettingsCategory.RECOMMENDATION_PREFERENCE))
        assertTrue(com.concept.music.ui.settings.SettingsCategory.entries.contains(com.concept.music.ui.settings.SettingsCategory.PERMISSIONS))
        assertTrue(com.concept.music.ui.settings.SettingsCategory.entries.contains(com.concept.music.ui.settings.SettingsCategory.DOWNLOAD))
        assertFalse("音乐下载开关默认必须为关闭状态", com.concept.music.service.AppPermissionState().musicDownloadEnabled)
        assertFalse("车载连接自动续播默认必须为关闭状态", com.concept.music.service.CarInterconnectState().autoPlayOnCarConnect)
    }

    @Test
    fun testStreamlinedSettingsSearchAndMasterVinylGeometry() {
        // 1. 验证设置页精简搜索索引与同义词直达
        val vinylHits = com.concept.music.ui.settings.SettingsSearchCatalog.filter("黑胶", musicDownloadEnabled = false)
        assertTrue("搜「黑胶」应命中外观与播放样式", vinylHits.any { it.category == com.concept.music.ui.settings.SettingsCategory.APPEARANCE })

        val sleepHits = com.concept.music.ui.settings.SettingsSearchCatalog.filter("定时", musicDownloadEnabled = false)
        assertTrue("搜「定时」应命中合并后的播放与外设分类", sleepHits.any { it.category == com.concept.music.ui.settings.SettingsCategory.PLAYBACK_CONTROL })

        val feedbackHits = com.concept.music.ui.settings.SettingsSearchCatalog.filter("反馈", musicDownloadEnabled = false)
        assertTrue(
            "搜「反馈」应直达关于与反馈下的问题反馈子页",
            feedbackHits.any {
                it.category == com.concept.music.ui.settings.SettingsCategory.ABOUT &&
                    it.subPage == com.concept.music.ui.settings.SettingsSubPageTarget.FEEDBACK
            }
        )

        val downloadHidden = com.concept.music.ui.settings.SettingsSearchCatalog.filter("保存目录", musicDownloadEnabled = false)
        assertTrue("未开启下载权限时不应露出下载管理搜索项", downloadHidden.none { it.category == com.concept.music.ui.settings.SettingsCategory.DOWNLOAD })
        val downloadShown = com.concept.music.ui.settings.SettingsSearchCatalog.filter("保存目录", musicDownloadEnabled = true)
        assertTrue("开启下载权限后应命中下载管理", downloadShown.any { it.category == com.concept.music.ui.settings.SettingsCategory.DOWNLOAD })

        val tabletCarHidden = com.concept.music.ui.settings.SettingsSearchCatalog.filter("车载", musicDownloadEnabled = false, isTabletFlavor = true)
        assertTrue("平板端不应露出车载互联搜索项", tabletCarHidden.none { it.category == com.concept.music.ui.settings.SettingsCategory.CAR_INTERCONNECT })

        // 2. 验证黑胶唱臂正超距切线几何（暂停离盘外停，播放全过程稳落黑胶沟槽带，绝不扎中心封面）
        val px = com.concept.music.ui.components.TONEARM_PIVOT_REL_X
        val py = com.concept.music.ui.components.TONEARM_PIVOT_REL_Y
        val len = com.concept.music.ui.components.TONEARM_EFFECTIVE_LEN_REL
        val coverR = com.concept.music.ui.components.VINYL_COVER_RATIO

        fun stylusRadiusForAngle(rotFromDownDeg: Float): Float {
            val thetaRad = (rotFromDownDeg + 90f) * (Math.PI / 180.0)
            val sx = px + len * kotlin.math.cos(thetaRad).toFloat()
            val sy = py + len * kotlin.math.sin(thetaRad).toFloat()
            return kotlin.math.hypot(sx.toDouble(), sy.toDouble()).toFloat()
        }

        val pausedAngle = com.concept.music.ui.components.computeMasterTonearmAngleDeg(isPlaying = false)
        val pausedR = stylusRadiusForAngle(pausedAngle)
        assertTrue("暂停态唱针必须稳停于黑胶外缘外侧 (r=$pausedR)", pausedR > 1.12f)

        val startAngle = com.concept.music.ui.components.computeMasterTonearmAngleDeg(isPlaying = true, progress = 0f)
        val midAngle = com.concept.music.ui.components.computeMasterTonearmAngleDeg(isPlaying = true, progress = 0.5f)
        val endAngle = com.concept.music.ui.components.computeMasterTonearmAngleDeg(isPlaying = true, progress = 1f)

        assertTrue("播放过程唱臂应随进度平滑向内摆动", startAngle < midAngle && midAngle < endAngle)
        assertTrue("暂停态到播放起轨应有明显摆动角度差", (startAngle - pausedAngle) > 10f)

        listOf(startAngle, midAngle, endAngle).forEach { ang ->
            val r = stylusRadiusForAngle(ang)
            assertTrue("播放态唱针必须落在黑胶调制沟槽带内 (0.65R..0.93R), 实际=$r", r in 0.65f..0.93f)
            assertTrue("播放态唱针必须与中心专辑封面保持 ≥0.10R 安全黑胶余量", r - coverR >= 0.10f)
        }
    }

    @Test
    fun testPlayerCommentCountFormatting() {
        assertEquals("", com.concept.music.ui.components.formatPlayerCommentCount(0))
        assertEquals("999", com.concept.music.ui.components.formatPlayerCommentCount(999))
        assertEquals("1.0k", com.concept.music.ui.components.formatPlayerCommentCount(1000))
        assertEquals("2.4k", com.concept.music.ui.components.formatPlayerCommentCount(2380))
        assertEquals("1.0w", com.concept.music.ui.components.formatPlayerCommentCount(10000))
        assertEquals("2.6w", com.concept.music.ui.components.formatPlayerCommentCount(25800))
    }

    @Test
    fun testChineseSongAutoHidesTranslationButtonAndPhoneticDetection() {
        val chineseSong = Song(id = "cn1", title = "淋雨一直走", artist = "张韶涵")
        val chineseLyrics = LyricData(
            lines = listOf(
                LyricLine(0, 2000, "人都应该有梦", translation = "Everyone should have a dream"),
                LyricLine(2000, 2000, "有梦就别怕痛", translation = "Don't be afraid of pain"),
                LyricLine(4000, 2000, "有雷声在轰不停", translation = "Thunder is roaring")
            )
        )
        assertFalse(
            "Pure Chinese songs should hide the translation toggle button",
            com.concept.music.ui.components.shouldShowTranslationButton(chineseSong, chineseLyrics)
        )
        assertFalse(
            "Pure Chinese songs without phonetic lines should hide phonetic button",
            com.concept.music.ui.components.shouldShowPhoneticButton(chineseSong, chineseLyrics)
        )

        val japaneseSong = Song(id = "jp1", title = "夜に駆ける", artist = "YOASOBI")
        val japaneseLyrics = LyricData(
            lines = listOf(
                LyricLine(0, 2000, "沈むように溶けてゆくように", translation = "仿佛沉溺般 仿佛融化般", phonetic = "shizumu you ni tokete yuku you ni"),
                LyricLine(2000, 2000, "二人だけの空が広がる夜に", translation = "在只属于两人的天空延展的夜晚", phonetic = "futari dake no sora ga hirogaru yoru ni")
            )
        )
        assertTrue(
            "Japanese songs with translation should show the translation toggle button",
            com.concept.music.ui.components.shouldShowTranslationButton(japaneseSong, japaneseLyrics)
        )
        assertTrue(
            "Japanese songs with phonetic should show the phonetic toggle button",
            com.concept.music.ui.components.shouldShowPhoneticButton(japaneseSong, japaneseLyrics)
        )
    }

    @Test
    fun testCommentCountResolutionLogic() {
        var serverCount = 1420
        val mergedList = listOf(
            SongComment(id = "1", userId = "u1", userName = "User 1", userAvatar = "", content = "评论1", timeFormatted = "10分钟前")
        )
        var count = if (serverCount > 0) serverCount else if (mergedList.isNotEmpty()) maxOf(0, mergedList.size) else 0
        assertEquals(1420, count)

        serverCount = 0
        count = if (serverCount > 0) serverCount else if (mergedList.isNotEmpty()) maxOf(0, mergedList.size) else 0
        assertEquals(1, count)

        val previousCount = 25
        val emptyList = emptyList<SongComment>()
        count = if (serverCount > 0) serverCount else if (emptyList.isNotEmpty()) maxOf(previousCount, emptyList.size) else previousCount
        assertEquals(25, count)
    }

    @Test
    fun testTreeBranchRepliesExpandThreshold() {
        val commentWith2Replies = SongComment(
            id = "c1",
            userId = "u1",
            userName = "Root",
            userAvatar = "",
            content = "Root content",
            timeFormatted = "1小时前",
            replies = listOf(
                SongComment(id = "r1", userId = "u2", userName = "Reply 1", userAvatar = "", content = "Rep 1", timeFormatted = "50分钟前"),
                SongComment(id = "r2", userId = "u3", userName = "Reply 2", userAvatar = "", content = "Rep 2", timeFormatted = "40分钟前")
            )
        )
        val visibleRepliesInitial = commentWith2Replies.replies.take(3)
        assertEquals(2, visibleRepliesInitial.size)
        assertFalse(commentWith2Replies.replies.size > 3)

        val commentWith5Replies = SongComment(
            id = "c2",
            userId = "u1",
            userName = "Root 2",
            userAvatar = "",
            content = "Root content 2",
            timeFormatted = "2小时前",
            replies = (1..5).map {
                SongComment(id = "r$it", userId = "u$it", userName = "Reply $it", userAvatar = "", content = "Rep $it", timeFormatted = "$it 分钟前")
            }
        )
        val visibleRepliesCollapsed = commentWith5Replies.replies.take(3)
        assertEquals(3, visibleRepliesCollapsed.size)
        assertTrue(commentWith5Replies.replies.size > 3)
        val remainingCount = commentWith5Replies.replies.size - 3
        assertEquals(2, remainingCount)

        val visibleRepliesExpanded = commentWith5Replies.replies
        assertEquals(5, visibleRepliesExpanded.size)
    }

    @Test
    fun testLyricDualLinePreviewResolution() {
        val line1 = LyricLine(
            startTimeMs = 1000,
            durationMs = 2000,
            text = "Every night in my dreams",
            translation = "每一个夜晚在我的梦里"
        )
        val line2 = LyricLine(
            startTimeMs = 3000,
            durationMs = 2500,
            text = "I see you, I feel you",
            translation = "我看见你，我感觉你"
        )
        val lyricData = LyricData(lines = listOf(line1, line2))

        val currentLyricIndex = 0
        val currentLineObj = lyricData.lines.getOrNull(currentLyricIndex)
        val showTranslation = true
        val subTextWithTrans = if (showTranslation && !currentLineObj?.translation.isNullOrBlank()) {
            currentLineObj?.translation ?: ""
        } else {
            lyricData.lines.getOrNull(currentLyricIndex + 1)?.text ?: ""
        }
        assertEquals("每一个夜晚在我的梦里", subTextWithTrans)

        val subTextWithoutTrans = if (false && !currentLineObj?.translation.isNullOrBlank()) {
            currentLineObj?.translation ?: ""
        } else {
            lyricData.lines.getOrNull(currentLyricIndex + 1)?.text ?: ""
        }
        assertEquals("I see you, I feel you", subTextWithoutTrans)
    }

    @Test
    fun testMusicRepositoryCommentCountTracking() {
        val store = MemoryStore()
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse {
                return ApiResponse(JsonObject())
            }
        }
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)
        assertEquals(0, repo.lastSongCommentCount)
    }

    @Test
    fun testSongEffectiveQualitiesAndHighestQualityAutoDetection() {
        val songHiResAuto = Song(
            id = "auto_hires",
            title = "HiRes Auto",
            artist = "歌手",
            isHiRes = true,
            isLossless = true
        )
        assertEquals(AudioQuality.HI_RES, songHiResAuto.highestQuality)
        assertTrue(songHiResAuto.effectiveQualities.contains(AudioQuality.HI_RES))
        assertTrue(songHiResAuto.effectiveQualities.contains(AudioQuality.LOSSLESS))
        assertTrue(songHiResAuto.effectiveQualities.contains(AudioQuality.HIGH))
        assertTrue(songHiResAuto.effectiveQualities.contains(AudioQuality.STANDARD))

        val songLosslessAuto = Song(
            id = "auto_lossless",
            title = "Lossless Auto",
            artist = "歌手",
            isLossless = true
        )
        assertEquals(AudioQuality.LOSSLESS, songLosslessAuto.highestQuality)
        assertFalse(songLosslessAuto.effectiveQualities.contains(AudioQuality.HI_RES))
        assertTrue(songLosslessAuto.effectiveQualities.contains(AudioQuality.LOSSLESS))

        val songStandardAuto = Song(
            id = "auto_std",
            title = "Standard Auto",
            artist = "歌手",
            quality = "128"
        )
        assertEquals(AudioQuality.STANDARD, songStandardAuto.highestQuality)
        assertEquals(listOf(AudioQuality.STANDARD), songStandardAuto.effectiveQualities)
    }

    @Test
    fun testPostSongCommentProfilePreservationAndRouting() = kotlinx.coroutines.runBlocking {
        val store = MemoryStore()
        val capturedRoutes = mutableListOf<String>()
        val capturedRouters = mutableListOf<String>()
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse {
                query["r"]?.let { capturedRoutes.add(it) }
                headers["x-router"]?.let { capturedRouters.add(it) }
                return ApiResponse(JsonObject())
            }
        }
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        val testSong = Song(id = "100", title = "测试曲目", artist = "测试歌手")
        val comment = repo.postSongComment(
            song = testSong,
            content = "很棒的音乐！",
            replyToCommentId = "root_1",
            replyToUserName = "原评主"
        )

        assertEquals("很棒的音乐！", comment.content)
        assertEquals("root_1", comment.parentId)
        assertEquals("原评主", comment.replyUserName)
        assertEquals("刚刚", comment.timeFormatted)
        assertEquals("commentsv2/reply", capturedRoutes.firstOrNull())
        assertEquals("m.comment.service.kugou.com", capturedRouters.firstOrNull())

        val rootComment = repo.postSongComment(
            song = testSong,
            content = "主评论内容"
        )
        assertEquals("主评论内容", rootComment.content)
        assertTrue(capturedRoutes.contains("commentsv3/add"))

        // 未登录时必须抛出 ApiFailure，绝不伪造 userId="10086" 的假评论
        accounts.select(null)
        try {
            repo.postSongComment(song = testSong, content = "未登录评论")
            fail("未登录状态下发表评论应抛出 ApiFailure")
        } catch (expected: ApiFailure) {
            assertEquals(20010, expected.code)
        }
    }

    @Test
    fun testSearchViewModelHistoryInitiallyEmptyAndCleanable() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm = com.concept.music.ui.viewmodel.SearchViewModel()
            assertTrue(vm.searchHistory.value.isEmpty())

            vm.search("夜曲")
            assertEquals(listOf("夜曲"), vm.searchHistory.value)

            vm.search("晴天")
            assertEquals(listOf("晴天", "夜曲"), vm.searchHistory.value)

            vm.removeHistoryItem("夜曲")
            assertEquals(listOf("晴天"), vm.searchHistory.value)

            vm.clearHistory()
            assertTrue(vm.searchHistory.value.isEmpty())
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun testSearchExecutionStateAndEmptyResultBehavior() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm = com.concept.music.ui.viewmodel.SearchViewModel()
            assertFalse(vm.hasSearched.value)
            assertEquals("", vm.lastSearchedKeyword.value)

            vm.search("冷门未收录歌曲")
            assertTrue(vm.hasSearched.value)
            assertEquals("冷门未收录歌曲", vm.lastSearchedKeyword.value)

            vm.clearQuery()
            assertFalse(vm.hasSearched.value)
            assertEquals("", vm.lastSearchedKeyword.value)
            assertEquals("", vm.query.value)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun testSearchSuggestionCancellationAndDismissal() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm = com.concept.music.ui.viewmodel.SearchViewModel()
            vm.dismissSuggestions()
            assertTrue(vm.suggestions.value.isEmpty())

            vm.search("七里香")
            assertTrue(vm.suggestions.value.isEmpty())
            assertTrue(vm.hasSearched.value)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun testSearchHistoryRepository() {
        val repo = com.concept.music.data.repository.SearchHistoryRepository(null)
        assertTrue(repo.get().isEmpty())
        repo.save(listOf("稻香", "花海"))
        assertEquals(listOf("稻香", "花海"), repo.get())
        repo.clear()
        assertTrue(repo.get().isEmpty())
    }

    @Test
    fun testSearchTabAlwaysResetsToComplexOnNewSearchOrExit() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm = com.concept.music.ui.viewmodel.SearchViewModel()
            assertEquals(SearchTab.COMPLEX, vm.selectedTab.value)

            vm.search("周杰伦")
            vm.selectTab(SearchTab.ALBUM)
            assertEquals(SearchTab.ALBUM, vm.selectedTab.value)

            vm.clearQuery()
            assertEquals(SearchTab.COMPLEX, vm.selectedTab.value)

            vm.selectTab(SearchTab.ALBUM)
            assertEquals(SearchTab.ALBUM, vm.selectedTab.value)
            vm.search("林俊杰")
            assertEquals(SearchTab.COMPLEX, vm.selectedTab.value)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun testParseSongRejectsUnverifiedHiResAndSongDetailMatchesActualPlayQuality() {
        val store = MemoryStore()
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse = ApiResponse(JsonObject())
        }
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        val fakeHiResJson = com.google.gson.JsonParser.parseString(
            """
            {
                "SongName": "普通流行歌",
                "SingerName": "测试歌手",
                "FileHash": "11111111111111111111111111111111",
                "SQFileHash": "22222222222222222222222222222222",
                "SQFileSize": 25000000,
                "ResFileHash": "33333333333333333333333333333333",
                "ResFileSize": 0,
                "is_hires": 1,
                "duration": 210
            }
            """
        ).asJsonObject
        val parsedFake = repo.parseSong(fakeHiResJson)
        assertFalse("Unverified ResFileHash with 0 size must NOT be marked Hi-Res", parsedFake.isHiRes)
        assertTrue("Should be marked as SQ Lossless instead", parsedFake.isLossless)

        val playingAt320 = parsedFake.copy(
            actualPlayQuality = AudioQuality.HIGH,
            bitrateKbps = 320,
            fileSizeByte = 8_400_000L
        )
        val detail = repo.songDetail(playingAt320)
        assertTrue(detail.audioQuality.contains("320kbps"))
        assertEquals("320 kbps", detail.bitRate)
        assertTrue(detail.sampleRate.contains("44.1 kHz"))
    }

    @Test
    fun testKugouCommentEmojiParserConvertsCodesAndBracketTags() {
        val raw = "太好听了[em]e400132[/em] 永远支持[爱心][赞]"
        val parsed = KugouCommentEmojiParser.parseEmojiContent(raw)
        assertFalse(parsed.contains("[em]"))
        assertTrue(parsed.contains("❤️"))
        assertTrue(parsed.contains("👍"))
    }

    @Test
    fun testOfficialListeningDuration220904MinutesAndGradeRemainMinutes() {
        val officialMinutes = 220904L
        val officialSeconds = officialMinutes * 60L
        val gradeInfo = UserGradeInfo(
            level = 11,
            listenDurationMinutes = officialMinutes,
            listenDurationSeconds = officialSeconds,
            nextLevelProgress = 0.99f,
            nextLevelRemainMinutes = 1096L,
            currentBaseScore = 176000L,
            nextLevelMinMinutes = 222000L
        )
        assertEquals("3681 小时 44 分", gradeInfo.formattedDuration)

        val updated = gradeInfo.withUpdatedSeconds(officialSeconds)
        assertEquals(11, updated.level)
        assertEquals(220904L, updated.listenDurationMinutes)
        assertEquals("3681 小时 44 分", updated.formattedDuration)
        assertEquals(176000L, updated.currentBaseScore)
        // 222000 - 220904 = 1096 minutes (~18.2 hours)
        assertEquals(1096L, updated.nextLevelRemainMinutes)
        assertTrue(updated.nextLevelProgress in 0.97f..0.99f)
    }

    @Test
    fun testCommentSpecialChildIdAndHotReplyListRouting() = kotlinx.coroutines.runBlocking {
        val store = MemoryStore()
        var capturedReplyPath = ""
        var capturedChildrenId = ""
        var capturedTid = ""
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse {
                if (path == "/mcomment/v1/hot_replylist") {
                    capturedReplyPath = path
                    capturedChildrenId = query["childrenid"].orEmpty()
                    capturedTid = query["tid"].orEmpty()
                    val json = com.google.gson.JsonParser.parseString(
                        """
                        {
                            "status": 1,
                            "err_code": 0,
                            "list": [
                                {
                                    "id": "rep_101",
                                    "user_id": "8801",
                                    "uname": "回音听众",
                                    "content": "致敬先辈，山河无恙！",
                                    "addtime": "2026-10-22 10:12:00",
                                    "pcontent": "MG"
                                }
                            ]
                        }
                        """
                    ).asJsonObject
                    return ApiResponse(json)
                }
                return ApiResponse(JsonObject())
            }
        }
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        val song = Song(id = "song_1", title = "共赴", artist = "黄霄雲", mixSongId = "987654321")
        val replies = repo.songCommentReplies(
            song = song,
            commentId = "tid_555",
            specialChildId = "scid_999",
            page = 1,
            pageSize = 20
        )
        assertEquals("/mcomment/v1/hot_replylist", capturedReplyPath)
        assertEquals("scid_999", capturedChildrenId)
        assertEquals("tid_555", capturedTid)
        assertEquals(1, replies.size)
        assertEquals("回音听众", replies.first().userName)
        assertEquals("致敬先辈，山河无恙！", replies.first().content)
    }

    @Test
    fun testWeiboStyleReplyChainStrippingAnd4LevelClusterTree() {
        val rawWeibo = "因为有个作家叫夏目漱石，我一开始以为是写给夏目漱石的哈哈哈。//@Stephanie月月:我跟你一样，而且你还更过分一点，人家是日不是目哈哈哈哈哈哈//@dlarng:我以为这首歌叫橘子海，是夏目漱石写的。。。。。。"
        val parsed = KugouCommentEmojiParser.parseWeiboReplyChain(rawWeibo)
        assertEquals("因为有个作家叫夏目漱石，我一开始以为是写给夏目漱石的哈哈哈。", parsed.cleanContent)
        assertEquals("Stephanie月月", parsed.targetUserName)
        assertEquals("我跟你一样，而且你还更过分一点，人家是日不是目哈哈哈哈哈哈", parsed.quotedContent)
        assertEquals(2, parsed.chainHops.size)

        val root = SongComment(
            id = "root_1",
            userId = "u0",
            userName = "dlarng",
            userAvatar = "",
            content = "我以为这首歌叫橘子海，是夏目漱石写的。。。。。。",
            timeFormatted = "2021-07-25"
        )
        val lv1 = SongComment(
            id = "r1",
            userId = "u1",
            userName = "齐天洋洋",
            userAvatar = "",
            content = "我跟你一样，而且你还更过分一点，人家是日不是目哈哈哈哈哈哈",
            timeFormatted = "2022-05-05"
        )
        val lv2 = SongComment(
            id = "r2",
            userId = "u2",
            userName = "x",
            userAvatar = "",
            content = parsed.cleanContent,
            timeFormatted = "2022-05-21",
            replyUserName = parsed.targetUserName,
            replyQuotedContent = parsed.quotedContent
        )
        val lv3 = SongComment(
            id = "r3",
            userId = "u3",
            userName = "三级用户",
            userAvatar = "",
            content = "三级回复内容",
            timeFormatted = "2022-05-22",
            replyTargetCommentId = "r2",
            replyUserName = "x"
        )
        val lv4 = SongComment(
            id = "r4",
            userId = "u4",
            userName = "四级用户",
            userAvatar = "",
            content = "四级回复内容",
            timeFormatted = "2022-05-23",
            replyTargetCommentId = "r3",
            replyUserName = "三级用户"
        )
        val lv5 = SongComment(
            id = "r5",
            userId = "u5",
            userName = "五级用户",
            userAvatar = "",
            content = "五级深层回复内容",
            timeFormatted = "2022-05-24",
            replyTargetCommentId = "r4",
            replyUserName = "四级用户"
        )

        val treeResult = com.concept.music.ui.comment.buildFloorClusterTree(
            rootComment = root,
            rawReplies = listOf(lv1, lv2, lv3, lv4, lv5),
            maxInlineLevel = 4
        )
        assertEquals(5, treeResult.totalReplyCountInTree)
        // 4 cluster comment rows (lv1..lv4) + 1 ViewDeepDialogueBadgeRow for lv5
        assertEquals(5, treeResult.visualItems.size)
        assertTrue(treeResult.visualItems.last() is com.concept.music.ui.comment.FloorTreeVisualItem.ViewDeepDialogueBadgeRow)
    }

    @Test
    fun testCommentImageUrlPreservesCleartextMultiLevelBssdlAndUpgradesSingleLevel() {
        // Multi-level bssdl CDN (no *.bssdl.kugou.com wildcard cert) must remain http:// to avoid SSLPeerUnverifiedException
        assertEquals(
            "http://webimg.bssdl.kugou.com/eef916e65102022ea9ac4d379179fd04.jpg",
            imageUrl("http://webimg.bssdl.kugou.com/eef916e65102022ea9ac4d379179fd04.jpg")
        )
        // Single-level imge.kugou.com and cloud.kugou.com work over HTTPS
        assertEquals(
            "https://imge.kugou.com/stdmusic/400/20260318/cover.jpg",
            imageUrl("http://imge.kugou.com/stdmusic/{size}/20260318/cover.jpg")
        )
        assertEquals(
            "https://cmtimgbssdl.cloud.kugou.com/eeff95d6c551b31371097b1795197256.png",
            imageUrl("https://cmtimgbssdl.cloud.kugou.com/eeff95d6c551b31371097b1795197256.png")
        )
        // JSON string accidentally passed to imageUrl must return empty string
        assertEquals("", imageUrl("{\"city\":\"杭州\"}"))
    }

    @Test
    fun testCommentImagePreviewZoomAndPanClampPreservesAspectRatioBounds() {
        val container = androidx.compose.ui.unit.IntSize(1200, 2400)
        // 3:2 landscape image (600x400) fitted into 1200x2400 -> fitted size is 1200x800
        val intrinsic = androidx.compose.ui.geometry.Size(600f, 400f)

        // At scale 1f, offset must always clamp to zero
        val at1x = com.concept.music.ui.comment.clampPreviewOffset(
            rawOffset = androidx.compose.ui.geometry.Offset(150f, -200f),
            scale = 1f,
            containerSize = container,
            imageIntrinsicSize = intrinsic
        )
        assertEquals(0f, at1x.x, 0.01f)
        assertEquals(0f, at1x.y, 0.01f)

        // At scale 2f, fittedW=1200 -> maxX = 1200*(2-1)/2 = 600; fittedH=800 -> maxY = 800*(2-1)/2 = 400
        val at2x = com.concept.music.ui.comment.clampPreviewOffset(
            rawOffset = androidx.compose.ui.geometry.Offset(900f, -650f),
            scale = 2f,
            containerSize = container,
            imageIntrinsicSize = intrinsic
        )
        assertEquals(600f, at2x.x, 0.01f)
        assertEquals(-400f, at2x.y, 0.01f)
    }

    @Test
    fun testDynamicColorReadabilityPreservesHueAndBoostsPerceptualLuminance() {
        val darkExtractedColors = listOf(
            androidx.compose.ui.graphics.Color(0xFF1F45A3), // 深皇家蓝 (图一、图二典型低可读性取色)
            androidx.compose.ui.graphics.Color(0xFF282088), // 深靛紫
            androidx.compose.ui.graphics.Color(0xFF56187A), // 深紫罗兰
            androidx.compose.ui.graphics.Color(0xFF7A153B), // 深酒红
            androidx.compose.ui.graphics.Color(0xFF135C49)  // 深墨绿
        )

        for (rawColor in darkExtractedColors) {
            val readable = rawColor.readableOnDarkSurface(minLuminance = 0.42f)
            val readableSubtle = rawColor.readableSubtleOnDarkSurface(minLuminance = 0.54f)
            val lumReadable = readable.perceptualLuminance()
            val lumSubtle = readableSubtle.perceptualLuminance()
            assertTrue("可读性前景明度应达标: $lumReadable", lumReadable >= 0.415f)
            assertTrue("次要副文案明度应达标: $lumSubtle", lumSubtle >= 0.535f)
        }

        // 本身已具备高明度的亮青色/亮琥珀金应保持原色不变
        val brightCyan = androidx.compose.ui.graphics.Color(0xFF2AF5D6)
        val processedBright = brightCyan.readableOnDarkSurface(minLuminance = 0.42f)
        assertEquals(brightCyan, processedBright)
    }

    @Test
    fun testPlaybackHistoryRepositoryUnlimitedCapacityBeyond100Songs() {
        val repo = com.concept.music.data.repository.PlaybackHistoryRepository(context = null)
        val userId = "unlimited_user"
        for (i in 1..240) {
            repo.add(
                userId,
                Song(
                    id = "song_$i",
                    hash = String.format("%032x", i),
                    title = "测试歌曲 $i",
                    artist = "歌手 $i"
                )
            )
        }
        val history = repo.get(userId)
        assertEquals(240, history.size)
        assertEquals("song_240", history.first().id)
        assertEquals("song_1", history.last().id)
    }

    @Test
    fun testTonalPalette13TonesMonotonicityHueLockAndDarkLightColorRolesContrast() {
        val seeds = listOf(
            androidx.compose.ui.graphics.Color(0xFF1E3A8A), // 图一典型深靛蓝封面种子色
            androidx.compose.ui.graphics.Color(0xFF282088), // 深靛紫
            androidx.compose.ui.graphics.Color(0xFF7A153B), // 深酒红
            androidx.compose.ui.graphics.Color(0xFF135C49), // 深墨绿
            androidx.compose.ui.graphics.Color(0xFFD97706)  // 琥珀橙
        )

        for (seed in seeds) {
            val palette = seed.toTonalPalette()
            val seedOklch = com.concept.music.ui.theme.composeColorToOklch(seed)
            val seedHue = seedOklch[2]

            // 1. 验证 13 级明度色阶 (Tone 0..100) 严格单调递增且 OKLCH 感知色相锁定 (ΔH_oklch < 2.0°)
            var prevLum = -1f
            for (tone in CoverTonalPalette.STANDARD_TONES) {
                val c = palette.tone(tone)
                val lum = c.perceptualLuminance()
                assertTrue(
                    "Tone $tone 的感知亮度 ($lum) 必须严格大于上一级 ($prevLum)",
                    lum > prevLum
                )
                prevLum = lum

                if (tone in 10..95) {
                    val toneOklch = com.concept.music.ui.theme.composeColorToOklch(c)
                    val toneHue = toneOklch[2]
                    val rawDiff = kotlin.math.abs(toneHue - seedHue)
                    val hueDiff = minOf(rawDiff, 360f - rawDiff)
                    // Tone 95 接近纯白 (C 极低)，8-bit sRGB 通道量化步长约 3.5°
                    val maxAllowedDiff = if (tone >= 95) 4.0f else 2.0f
                    assertTrue(
                        "Tone $tone 应保持 OKLCH 感知色相不变: seedHue=$seedHue, toneHue=$toneHue, diff=$hueDiff",
                        hueDiff < maxAllowedDiff
                    )
                }
            }

            // 2. 验证深色模式 (Dark Mode) Color Roles 前背景 WCAG 对比度 (解决图一/图二深蓝叠深灰蓝看不清)
            val darkRoles = seed.toCoverColorRoles(isDark = true)
            val darkTitleContrast = darkRoles.onPrimaryContainer.wcagContrastRatio(darkRoles.primaryContainer)
            val darkSubtleContrast = darkRoles.onPrimaryContainerSubtle.wcagContrastRatio(darkRoles.primaryContainer)
            val darkPrimaryOnSheetContrast = darkRoles.primary.wcagContrastRatio(androidx.compose.ui.graphics.Color(0xFF111826))
            assertTrue("深色模式主文案与容器对比度应 >= 4.5: $darkTitleContrast", darkTitleContrast >= 4.5f)
            assertTrue("深色模式副文案与容器对比度应 >= 4.0: $darkSubtleContrast", darkSubtleContrast >= 4.0f)
            assertTrue("深色模式主强调色与弹窗底色对比度应 >= 4.5: $darkPrimaryOnSheetContrast", darkPrimaryOnSheetContrast >= 4.5f)

            // 3. 验证日间浅色模式 (Light Mode) Color Roles 前背景 WCAG 对比度 (解决图三浅字叠浅底看不清)
            val lightRoles = seed.toCoverColorRoles(isDark = false)
            val lightTitleContrast = lightRoles.onPrimaryContainer.wcagContrastRatio(lightRoles.primaryContainer)
            val lightSubtleContrast = lightRoles.onPrimaryContainerSubtle.wcagContrastRatio(lightRoles.primaryContainer)
            val lightPrimaryOnSheetContrast = lightRoles.primary.wcagContrastRatio(androidx.compose.ui.graphics.Color(0xFFF8FBFF))
            assertTrue("浅色模式主文案与容器对比度应 >= 4.5: $lightTitleContrast", lightTitleContrast >= 4.5f)
            assertTrue("浅色模式副文案与容器对比度应 >= 4.5: $lightSubtleContrast", lightSubtleContrast >= 4.5f)
            assertTrue("浅色模式主强调色与日间弹窗底色对比度应 >= 4.5: $lightPrimaryOnSheetContrast", lightPrimaryOnSheetContrast >= 4.5f)
        }

        // 4. 验证低彩连续保真曲线（无旧版 0.04 -> 0.48 饱和度悬崖）与忠实中性银灰 WCAG 对比度
        val lowChromaA = com.concept.music.ui.theme.oklchToComposeColor(0.70f, 0.012f, 45f)
        val lowChromaB = com.concept.music.ui.theme.oklchToComposeColor(0.70f, 0.024f, 45f)
        val cTone40A = com.concept.music.ui.theme.composeColorToOklch(lowChromaA.toTonalPalette().tone(40))[1]
        val cTone40B = com.concept.music.ui.theme.composeColorToOklch(lowChromaB.toTonalPalette().tone(40))[1]
        assertTrue("低彩种子 Tone 40 彩度应平滑连续无悬崖暴冲: A=$cTone40A, B=$cTone40B", (cTone40B - cTone40A) in 0f..0.03f)

        val monoSilver = androidx.compose.ui.graphics.Color(0xFFCFD1D4)
        val monoDark = monoSilver.toCoverColorRoles(isDark = true)
        val monoLight = monoSilver.toCoverColorRoles(isDark = false)
        assertTrue("纯银灰深色主强调色应保持极低中性彩度", com.concept.music.ui.theme.composeColorToOklch(monoDark.primary)[1] < 0.015f)
        assertTrue("纯银灰深色主文案对比度 >= 4.5", monoDark.onPrimaryContainer.wcagContrastRatio(monoDark.primaryContainer) >= 4.5f)
        assertTrue("纯银灰浅色主文案对比度 >= 4.5", monoLight.onPrimaryContainer.wcagContrastRatio(monoLight.primaryContainer) >= 4.5f)
    }

    @Test
    fun testUserPurchasedAlbumsPaginationAndValidPageSize20() = kotlinx.coroutines.runBlocking {
        val store = MemoryStore()
        val requestedPageSizes = mutableListOf<Int>()
        val requestedPages = mutableListOf<Int>()

        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse {
                if (path == "/openapi/v1/copyright/get_album_goods") {
                    val ps = body?.get("pagesize")?.asInt ?: 0
                    val pg = body?.get("page")?.asInt ?: 0
                    requestedPageSizes.add(ps)
                    requestedPages.add(pg)
                    // 模拟酷狗 OpenAPI 服务端严格参数校验：pagesize > 50 直接返回空错
                    if (ps > 50) {
                        return ApiResponse(com.google.gson.JsonParser.parseString("""{"status":0,"errcode":40001}""").asJsonObject)
                    }
                    if (pg == 1) {
                        val arr = com.google.gson.JsonArray()
                        for (i in 1..20) {
                            arr.add(
                                com.google.gson.JsonParser.parseString(
                                    """{"album_id":"alb_$i","album_name":"已购专辑 $i","singer_name":"歌手 $i","sizable_cover":"https://imge.kugou.com/stdmusic/400/2026/a$i.jpg","song_count":10,"buy_time":"2026-10-01"}"""
                                ).asJsonObject
                            )
                        }
                        val resp = JsonObject().apply {
                            addProperty("status", 1)
                            add("data", arr)
                        }
                        return ApiResponse(resp)
                    } else if (pg == 2) {
                        val arr = com.google.gson.JsonArray()
                        arr.add(
                            com.google.gson.JsonParser.parseString(
                                """{"album_id":"alb_21","album_name":"已购专辑 21","singer_name":"歌手 21","sizable_cover":"https://imge.kugou.com/stdmusic/400/2026/a21.jpg","song_count":12,"buy_time":"2026-10-02"}"""
                            ).asJsonObject
                        )
                        val resp = JsonObject().apply {
                            addProperty("status", 1)
                            add("data", arr)
                        }
                        return ApiResponse(resp)
                    }
                }
                return ApiResponse(JsonObject())
            }
        }

        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        val albums = repo.userPurchasedAlbums()
        assertEquals(21, albums.size)
        assertTrue("每次请求的 pagesize 必须 <= 20", requestedPageSizes.all { it in 1..20 })
        assertEquals(listOf(1, 2), requestedPages)
        assertEquals("已购专辑 1", albums.first().albumName)
        assertEquals("已购专辑 21", albums.last().albumName)
    }

    @Test
    fun testRoundedCoverMotionSchemeASpinUpAndSymmetryStopContinuity() {
        // 1. 验证初始静止角严格为 45° (π/4)，且点击播放时角速度从 0 平滑单调加速至巡航速度（绝不重置相位回 0°）
        val initialPhase = com.concept.music.ui.components.ROUNDED_COVER_INITIAL_REST_PHASE_RAD
        assertEquals((Math.PI / 4.0).toFloat(), initialPhase, 1e-4f)

        var prevOmega = com.concept.music.ui.components.computeRoundedCoverSpinUpVelocity(0f, 0f)
        assertEquals(0f, prevOmega, 1e-5f)
        for (step in 1..20) {
            val t = step * (com.concept.music.ui.components.ROUNDED_COVER_SPIN_UP_DURATION_SEC / 20f)
            val omega = com.concept.music.ui.components.computeRoundedCoverSpinUpVelocity(0f, t)
            assertTrue("起旋角速度必须严格单调递增: $omega >= $prevOmega", omega >= prevOmega)
            prevOmega = omega
        }
        assertEquals(
            com.concept.music.ui.components.ROUNDED_COVER_CRUISE_OMEGA_RAD_PER_SEC,
            prevOmega,
            1e-4f
        )

        // 2. 验证方案 A（播放 -> 暂停）：从任意播放角度暂停时，目标角始终为前方的 k*90° + 45° 对称交错角，
        //    且减速全过程相位连续递增（零瞬移、零倒转）、角速度严格单调递减至 0
        val testAnglesDeg = listOf(5f, 18f, 43f, 45f, 62f, 89f, 128f, 179f, 224f, 275f, 352f)
        val period = com.concept.music.ui.components.ROUNDED_COVER_SYMMETRY_PERIOD_RAD
        val offset = com.concept.music.ui.components.ROUNDED_COVER_INITIAL_REST_PHASE_RAD

        for (deg in testAnglesDeg) {
            val startPhase = (deg * Math.PI / 180.0).toFloat()
            val targetPhase = com.concept.music.ui.components.computeRoundedCoverSymmetryStopTargetRad(
                currentPhaseRad = startPhase
            )
            // 目标角必须严格在当前角度前方，且满足 (targetPhase - π/4) 是 π/2 的整数倍
            assertTrue("目标角 ($targetPhase) 必须大于当前角 ($startPhase)", targetPhase > startPhase)
            val kFloat = (targetPhase - offset) / period
            assertEquals("目标角必须落在 45° (mod 90°) 对角交错格点上", kotlin.math.round(kFloat), kFloat, 1e-4f)

            val deltaRad = targetPhase - startPhase
            val durationSec = com.concept.music.ui.components.computeRoundedCoverDecelDurationSec(deltaRad)
            assertTrue("减速时长必须在合理自然区间 [0.68s, 1.52s]: $durationSec", durationSec in 0.68f..1.52f)

            // 验证 t = 0 首帧零跳变，且全程相位单调前进、角速度单调递减至 0
            val (p0, v0) = com.concept.music.ui.components.evaluateRoundedCoverDecelerationStep(
                startPhaseRad = startPhase,
                targetPhaseRad = targetPhase,
                durationSec = durationSec,
                elapsedSec = 0f
            )
            assertEquals("暂停首帧相位必须与当前播放相位严格一致（零瞬移）", startPhase, p0, 1e-5f)

            var lastP = p0
            var lastV = v0
            for (i in 1..30) {
                val t = durationSec * (i / 30f)
                val (pi, vi) = com.concept.music.ui.components.evaluateRoundedCoverDecelerationStep(
                    startPhaseRad = startPhase,
                    targetPhaseRad = targetPhase,
                    durationSec = durationSec,
                    elapsedSec = t
                )
                assertTrue("减速过程相位必须正向连续推进: $pi >= $lastP", pi >= lastP - 1e-5f)
                assertTrue("减速过程角速度必须单调递减: $vi <= $lastV", vi <= lastV + 1e-5f)
                lastP = pi
                lastV = vi
            }
            assertEquals("减速结束时必须精准停靠在目标对角交错角", targetPhase, lastP, 1e-4f)
            assertEquals("减速结束时角速度必须归零", 0f, lastV, 1e-5f)
        }
    }

    @Test
    fun `圆角封面动效状态包含跨视图共享的缩放与光晕相位参数`() {
        val statePaused = com.concept.music.ui.components.RoundedCoverMotionState(
            dispersionPhase = 1.25f,
            haloPulse = 0.5f,
            playTransition = 0f,
            coverScale = 0.88f
        )
        val statePlaying = com.concept.music.ui.components.RoundedCoverMotionState(
            dispersionPhase = 2.50f,
            haloPulse = 0.8f,
            playTransition = 1f,
            coverScale = 1.0f
        )
        assertEquals(0.88f, statePaused.coverScale, 1e-5f)
        assertEquals(0f, statePaused.playTransition, 1e-5f)
        assertEquals(1.0f, statePlaying.coverScale, 1e-5f)
        assertEquals(1f, statePlaying.playTransition, 1e-5f)
    }

    @Test
    fun `歌词海报超清分辨率封面URL升级与完整歌手专辑无截断排版验证`() {
        assertEquals(2f, com.concept.music.ui.components.POSTER_EXPORT_SCALE, 1e-4f)
        assertEquals(1080, com.concept.music.ui.components.POSTER_BASE_LOGICAL_WIDTH)
        assertEquals(1560, com.concept.music.ui.components.POSTER_BASE_LOGICAL_HEIGHT)

        val rawUrl1 = "http://imge.kugou.com/stdmusic/{size}/20261027/abc.jpg"
        assertEquals(
            "http://imge.kugou.com/stdmusic/1000/20261027/abc.jpg",
            com.concept.music.ui.components.upgradePosterCoverUrl(rawUrl1)
        )

        val rawUrl2 = "https://imge.kugou.com/stdmusic/240/20261027/xyz.jpg"
        assertEquals(
            "https://imge.kugou.com/stdmusic/1000/20261027/xyz.jpg",
            com.concept.music.ui.components.upgradePosterCoverUrl(rawUrl2)
        )

        val fullSub = com.concept.music.ui.components.formatPosterArtistAlbumSubtitle(
            artist = "Kastra",
            albumName = "Fool For You"
        )
        assertEquals("Kastra · 《Fool For You》", fullSub)

        val noAlbumSub = com.concept.music.ui.components.formatPosterArtistAlbumSubtitle(
            artist = "Kastra",
            albumName = "未知专辑",
            fallbackTagWhenNoAlbum = "24-BIT HI-RES"
        )
        assertEquals("Kastra · 24-BIT HI-RES", noAlbumSub)
    }

    @Test
    fun `KRC灵动音律跃动与前奏间奏呼吸波点进度计算验证`() {
        val defaultState = PlayerUiState()
        assertTrue("KRC逐字流光与弹性跃动应作为项目默认设计开启", defaultState.lyricWordByWord)

        val desktopState = SystemLyricState()
        assertFalse("桌面歌词悬浮胶囊应默认关闭", desktopState.floatingCapsuleEnabled)

        val line1 = LyricLine(
            startTimeMs = 5_000L,
            durationMs = 3_000L,
            text = "微风掠过星河",
            words = listOf(
                com.concept.music.data.model.LyricWord(5_000L, 1_500L, "微风"),
                com.concept.music.data.model.LyricWord(6_500L, 1_500L, "掠过星河")
            )
        )
        val line2 = LyricLine(
            startTimeMs = 14_000L,
            durationMs = 4_000L,
            text = "点亮概念之夜",
            words = listOf(
                com.concept.music.data.model.LyricWord(14_000L, 4_000L, "点亮概念之夜")
            )
        )
        val krcData = LyricData(lines = listOf(line1, line2), isKrc = true)

        // 1. 前奏区间 (0ms ~ 5000ms)
        val preludeProgress = krcData.getInterludeProgressAt(positionMs = 2_500L)
        assertEquals(0.5f, preludeProgress, 0.01f)
        assertEquals(3, krcData.getInterludeRemainingSecondsAt(positionMs = 2_500L))

        // 2. 第一句人声演唱中 (5000ms ~ 8000ms)：不显示间奏波点
        assertEquals(-1f, krcData.getInterludeProgressAt(positionMs = 6_200L), 0.001f)
        assertEquals(0, krcData.getInterludeRemainingSecondsAt(positionMs = 6_200L))

        // 3. 行间器乐间奏区间 (8000ms ~ 14000ms，间隔 6000ms >= 4000ms)
        val interludeMidProgress = krcData.getInterludeProgressAt(positionMs = 11_000L)
        assertEquals(0.5f, interludeMidProgress, 0.01f)
        assertEquals(3, krcData.getInterludeRemainingSecondsAt(positionMs = 11_000L))
    }

    @Test
    fun `有线耳机线控单击暂停双击下一首三击上一首及防误触去重验证`() {
        var fakeNowMs = 10_000L
        var scheduledAction: (() -> Unit)? = null
        var playPauseCount = 0
        var nextTrackCount = 0
        var prevTrackCount = 0

        val controller = com.concept.music.service.HeadsetMediaButtonController(
            multiClickTimeoutMs = 350L,
            nowMsProvider = { fakeNowMs },
            scheduleDelayed = { _, action -> scheduledAction = action },
            cancelScheduled = { scheduledAction = null },
            onTogglePlay = { playPauseCount++ },
            onSkipToNext = { nextTrackCount++ },
            onSkipToPrevious = { prevTrackCount++ }
        )

        // 1. 单击有线耳机中键 (KEYCODE_HEADSETHOOK) -> 等待超时后触发播放/暂停
        assertTrue(controller.handleKeyEvent(android.view.KeyEvent.KEYCODE_HEADSETHOOK, android.view.KeyEvent.ACTION_DOWN, 0, 100L))
        assertTrue(controller.handleKeyEvent(android.view.KeyEvent.KEYCODE_HEADSETHOOK, android.view.KeyEvent.ACTION_UP, 0, 100L))
        assertNotNull(scheduledAction)
        scheduledAction?.invoke()
        assertEquals(1, playPauseCount)
        assertEquals(0, nextTrackCount)
        assertEquals(0, prevTrackCount)

        // 2. 双击有线耳机暂停/中键 -> 触发下一首
        fakeNowMs += 1_000L
        controller.handleKeyEvent(android.view.KeyEvent.KEYCODE_HEADSETHOOK, android.view.KeyEvent.ACTION_DOWN, 0, 200L)
        fakeNowMs += 160L
        controller.handleKeyEvent(android.view.KeyEvent.KEYCODE_HEADSETHOOK, android.view.KeyEvent.ACTION_DOWN, 0, 360L)
        assertNotNull(scheduledAction)
        scheduledAction?.invoke()
        assertEquals(1, playPauseCount)
        assertEquals(1, nextTrackCount)
        assertEquals(0, prevTrackCount)

        // 3. 三击有线耳机暂停/中键 -> 立即触发上一首，且冷却期内忽略误触第 4 击
        fakeNowMs += 1_000L
        controller.handleKeyEvent(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.ACTION_DOWN, 0, 500L)
        fakeNowMs += 140L
        controller.handleKeyEvent(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.ACTION_DOWN, 0, 640L)
        fakeNowMs += 140L
        controller.handleKeyEvent(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.ACTION_DOWN, 0, 780L)
        assertNull("满三击后应立即执行上一首并清空延时任务", scheduledAction)
        assertEquals(1, prevTrackCount)

        // 冷却期内 (100ms < 220ms) 误触第 4 击不触发暂停
        fakeNowMs += 100L
        controller.handleKeyEvent(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.ACTION_DOWN, 0, 880L)
        assertNull(scheduledAction)
        assertEquals(1, playPauseCount)

        // 4. 重复 downTimeMs (如 Activity 与 MediaSession 双通道重复派发) 自动去重
        fakeNowMs += 1_000L
        controller.handleKeyEvent(android.view.KeyEvent.KEYCODE_HEADSETHOOK, android.view.KeyEvent.ACTION_DOWN, 0, 1500L)
        controller.handleKeyEvent(android.view.KeyEvent.KEYCODE_HEADSETHOOK, android.view.KeyEvent.ACTION_DOWN, 0, 1500L)
        scheduledAction?.invoke()
        assertEquals("同一物理按键事件不得被计为双击", 2, playPauseCount)
        assertEquals(1, nextTrackCount)

        // 5. 关闭多击切歌开关时，单击直接切换播放/暂停
        controller.multiClickSkipEnabled = false
        fakeNowMs += 1_000L
        controller.handleKeyEvent(android.view.KeyEvent.KEYCODE_HEADSETHOOK, android.view.KeyEvent.ACTION_DOWN, 0, 2500L)
        assertEquals(3, playPauseCount)

        // 6. 开启交换双击/三击切歌方向与灵敏度调节：双击触发上一首，三击触发下一首
        controller.multiClickSkipEnabled = true
        controller.swapDoubleTripleClick = true
        controller.multiClickTimeoutMs = com.concept.music.service.HeadsetClickSensitivity.FAST.timeoutMs
        assertEquals(280L, controller.multiClickTimeoutMs)

        fakeNowMs += 1_000L
        controller.handleKeyEvent(android.view.KeyEvent.KEYCODE_HEADSETHOOK, android.view.KeyEvent.ACTION_DOWN, 0, 3000L)
        fakeNowMs += 120L
        controller.handleKeyEvent(android.view.KeyEvent.KEYCODE_HEADSETHOOK, android.view.KeyEvent.ACTION_DOWN, 0, 3120L)
        scheduledAction?.invoke()
        assertEquals("交换方向后双击应触发上一首", 2, prevTrackCount)
        assertEquals(1, nextTrackCount)

        fakeNowMs += 1_000L
        controller.handleKeyEvent(android.view.KeyEvent.KEYCODE_HEADSETHOOK, android.view.KeyEvent.ACTION_DOWN, 0, 4000L)
        fakeNowMs += 110L
        controller.handleKeyEvent(android.view.KeyEvent.KEYCODE_HEADSETHOOK, android.view.KeyEvent.ACTION_DOWN, 0, 4110L)
        fakeNowMs += 110L
        controller.handleKeyEvent(android.view.KeyEvent.KEYCODE_HEADSETHOOK, android.view.KeyEvent.ACTION_DOWN, 0, 4220L)
        assertEquals("交换方向后三击应触发下一首", 2, nextTrackCount)
    }

    @Test
    fun `音频焦点三档模式与蓝牙歌词延迟补偿及缓存上限档位验证`() {
        assertEquals(3, com.concept.music.service.AudioFocusMode.entries.size)
        assertEquals(3, com.concept.music.service.HeadsetClickSensitivity.entries.size)
        assertEquals(5, com.concept.music.service.AudioCacheLimit.entries.size)
        assertEquals(512L * 1024L * 1024L, com.concept.music.service.AudioCacheLimit.MB_512.maxBytes)
        assertEquals(10240L * 1024L * 1024L, com.concept.music.service.AudioCacheLimit.GB_10.maxBytes)

        val baseState = PlayerUiState(
            lyricOffsetMs = 100L,
            bluetoothLyricOffsetEnabled = true,
            bluetoothLyricOffsetMs = -250L,
            isBluetoothAudioConnected = false
        )
        assertEquals("未连接蓝牙时仅生效基础偏移", 100L, baseState.effectiveLyricOffsetMs)

        val btConnectedState = baseState.copy(isBluetoothAudioConnected = true)
        assertEquals("连接蓝牙且开启补偿时自动叠加蓝牙偏移", -150L, btConnectedState.effectiveLyricOffsetMs)
    }

    @Test
    fun `缓存分项明细统计与GitHub版本对比及标准Issue反馈模板验证`() {
        val stats = com.concept.music.service.DetailedCacheStats(
            audioBytes = 128L * 1024L * 1024L,
            audioTrackCount = 24,
            imageDiskBytes = 32L * 1024L * 1024L,
            imageMemoryBytes = 6L * 1024L * 1024L,
            swrMetadataBytes = 640L * 1024L,
            swrSnapshotCount = 5,
            lyricMemoryCount = 12,
            runtimeMetaCount = 30,
            otherTempBytes = 2L * 1024L * 1024L
        )
        assertEquals(38L * 1024L * 1024L, stats.totalImageBytes)
        assertEquals(640L * 1024L, stats.swrMetadataBytes)
        assertTrue(stats.totalBytes > 168L * 1024L * 1024L)

        // GitHub Release 版本号语义对比验证 (localVersion, remoteTag)
        assertTrue(com.concept.music.ui.settings.isRemoteVersionNewer("1.0.0", "v1.0.1"))
        assertTrue(com.concept.music.ui.settings.isRemoteVersionNewer("1.1.9", "v1.2.0"))
        assertFalse(com.concept.music.ui.settings.isRemoteVersionNewer("1.0.0", "v1.0.0"))
        assertFalse(com.concept.music.ui.settings.isRemoteVersionNewer("1.0.1", "v1.0.0"))

        // GitHub Issue 标准模板与仓库链接及 v1.0.0 正式版日志验证
        assertEquals("https://github.com/reneryi7/BreezeMusic-Android", com.concept.music.ui.settings.ProjectLinks.GITHUB_REPO_URL)
        assertEquals("https://github.com/reneryi7/BreezeMusic-Android/issues", com.concept.music.ui.settings.ProjectLinks.GITHUB_ISSUES_URL)
        val issueTemplate = com.concept.music.ui.settings.buildStandardIssueMarkdownTemplate("1.0.0", 1)
        assertTrue(issueTemplate.contains("### 问题类型 (Issue Type)"))
        assertTrue(issueTemplate.contains("### 运行环境 (Environment)"))
        assertTrue(issueTemplate.contains("### 复现步骤 (Steps to Reproduce)"))
        assertTrue(issueTemplate.contains("BreezeMusic v1.0.0 (Build 1)"))

        assertEquals(30, com.concept.music.ui.settings.PROJECT_CHANGELOG_HISTORY.size)
        val latestRelease = com.concept.music.ui.settings.PROJECT_CHANGELOG_HISTORY.first()
        val initialRelease = com.concept.music.ui.settings.PROJECT_CHANGELOG_HISTORY.last()
        assertEquals("v${BuildConfig.VERSION_NAME.removeSuffix("-tablet").removeSuffix("-car")}", latestRelease.version)
        assertEquals("v1.0.0", initialRelease.version)
        assertTrue(latestRelease.moduleGroups.size >= 3)
        assertTrue(initialRelease.moduleGroups.size >= 4)

        // 验证在线检查更新在 HTTP 403 (GitHub API 匿名限流) 与 HTTP 404 时平滑返回 UpToDate，有新 Tag 时返回 HasUpdate
        val upToDateOn403 = com.concept.music.ui.settings.resolveUpdateCheckFromApiOrRedirect(
            localVersionName = "1.0.1",
            apiHttpCode = 403,
            apiBodyJson = null,
            redirectFinalUrl = "https://github.com/reneryi7/BreezeMusic-Android/releases/tag/v1.0.1"
        )
        assertTrue(upToDateOn403 is com.concept.music.ui.settings.UpdateCheckResult.UpToDate)

        val hasUpdateViaRedirect = com.concept.music.ui.settings.resolveUpdateCheckFromApiOrRedirect(
            localVersionName = "1.0.1",
            apiHttpCode = 403,
            apiBodyJson = null,
            redirectFinalUrl = "https://github.com/reneryi7/BreezeMusic-Android/releases/tag/v1.0.2"
        )
        assertTrue(hasUpdateViaRedirect is com.concept.music.ui.settings.UpdateCheckResult.HasUpdate)
    }

    @Test
    fun `权限管理七大权限公开说明与自主开关对功能影响验证`() {
        com.concept.music.service.AppPermissionManager.resetForTest()
        try {
            val visiblePerms = com.concept.music.service.AppPermissionManager.visiblePermissions()
            val expectedTotal = when {
                BuildConfig.IS_CAR_FLAVOR -> 10
                BuildConfig.IS_TABLET_FLAVOR -> 11
                else -> 12
            }
            assertEquals(expectedTotal, visiblePerms.size)

            val initialState = com.concept.music.service.AppPermissionManager.state.value
            assertEquals(expectedTotal, initialState.totalCount)
            assertEquals(expectedTotal - 1, initialState.enabledCount)
            assertEquals(0, initialState.coreDisabledCount)
            assertFalse(
                "音乐下载与歌词保存独立开关默认应为关闭状态，需用户手动开启",
                initialState.isEnabled(com.concept.music.service.AppPermissionType.MUSIC_DOWNLOAD)
            )

            // 验证每项权限均包含完整的公开用途说明、隐私承诺与关闭后功能影响说明
            com.concept.music.service.AppPermissionType.entries.forEach { type ->
                assertTrue(type.title.isNotBlank())
                assertTrue(type.manifestPermissionName.isNotBlank())
                assertTrue(type.purposeDescription.isNotBlank())
                assertTrue(type.privacyCommitment.isNotBlank())
                assertTrue(type.disabledImpactDescription.isNotBlank())
                if (type == com.concept.music.service.AppPermissionType.MUSIC_DOWNLOAD) {
                    assertFalse(initialState.isEnabled(type))
                } else {
                    assertTrue(initialState.isEnabled(type))
                }
            }

            // 1. 关闭「全局悬浮窗（桌面歌词）」权限 -> 立即关闭桌面歌词并阻止再次开启
            com.concept.music.service.SystemLyricBridge.setFloatingCapsuleEnabled(true)
            assertTrue(com.concept.music.service.SystemLyricBridge.state.value.floatingCapsuleEnabled)
            com.concept.music.service.AppPermissionManager.setPermissionEnabled(
                null,
                com.concept.music.service.AppPermissionType.SYSTEM_OVERLAY,
                false
            )
            assertFalse(com.concept.music.service.SystemLyricBridge.state.value.floatingCapsuleEnabled)
            com.concept.music.service.SystemLyricBridge.setFloatingCapsuleEnabled(true)
            assertFalse("关闭悬浮窗权限后不得允许开启桌面歌词", com.concept.music.service.SystemLyricBridge.state.value.floatingCapsuleEnabled)

            // 2. 关闭「外设音频检测与耳机线控」权限 -> 蓝牙歌词延迟补偿与耳机按键拦截自动停用
            val btState = PlayerUiState(
                lyricOffsetMs = 50L,
                bluetoothLyricOffsetEnabled = true,
                bluetoothLyricOffsetMs = -200L,
                isBluetoothAudioConnected = true
            )
            assertEquals(-150L, btState.effectiveLyricOffsetMs)
            com.concept.music.service.AppPermissionManager.setPermissionEnabled(
                null,
                com.concept.music.service.AppPermissionType.AUDIO_HARDWARE,
                false
            )
            assertEquals("关闭外设音频权限后蓝牙歌词延迟补偿应停用", 50L, btState.effectiveLyricOffsetMs)

            // 3. 关闭「设备动作与方向传感器」权限 -> 横放自动横屏判定返回 false
            com.concept.music.service.AppPermissionManager.setPermissionEnabled(
                null,
                com.concept.music.service.AppPermissionType.MOTION_ORIENTATION,
                false
            )
            val disabledVisibleCount = listOf(
                com.concept.music.service.AppPermissionType.SYSTEM_OVERLAY,
                com.concept.music.service.AppPermissionType.AUDIO_HARDWARE,
                com.concept.music.service.AppPermissionType.MOTION_ORIENTATION
            ).count { it in visiblePerms }
            val afterDisableState = com.concept.music.service.AppPermissionManager.state.value
            assertEquals(expectedTotal - 1 - disabledVisibleCount, afterDisableState.enabledCount)
            assertEquals(disabledVisibleCount, afterDisableState.coreDisabledCount)

            // 4. 一键恢复开启全部权限
            com.concept.music.service.AppPermissionManager.enableAllPermissions(null)
            assertEquals(expectedTotal, com.concept.music.service.AppPermissionManager.state.value.enabledCount)
            assertEquals(0, com.concept.music.service.AppPermissionManager.state.value.coreDisabledCount)

            // 5. 交叉验证三端变体 visiblePermissions 与统计计数 100% 隔离一致 (phone=12 / tablet=11 / car=10)
            com.concept.music.service.AppPermissionManager.resetForTest()
            com.concept.music.service.AppPermissionManager.isTabletFlavorOverrideForTest = false
            com.concept.music.service.AppPermissionManager.isCarFlavorOverrideForTest = false
            assertEquals(12, com.concept.music.service.AppPermissionManager.visiblePermissions().size)
            assertEquals(12, com.concept.music.service.AppPermissionManager.state.value.totalCount)
            assertEquals(11, com.concept.music.service.AppPermissionManager.state.value.enabledCount)

            com.concept.music.service.AppPermissionManager.isTabletFlavorOverrideForTest = true
            com.concept.music.service.AppPermissionManager.isCarFlavorOverrideForTest = false
            assertEquals(11, com.concept.music.service.AppPermissionManager.visiblePermissions().size)
            assertFalse(
                com.concept.music.service.AppPermissionType.BLUETOOTH_CAR_INTERCONNECT in
                    com.concept.music.service.AppPermissionManager.visiblePermissions()
            )
            assertEquals(11, com.concept.music.service.AppPermissionManager.state.value.totalCount)
            assertEquals(10, com.concept.music.service.AppPermissionManager.state.value.enabledCount)

            com.concept.music.service.AppPermissionManager.isTabletFlavorOverrideForTest = false
            com.concept.music.service.AppPermissionManager.isCarFlavorOverrideForTest = true
            assertEquals(10, com.concept.music.service.AppPermissionManager.visiblePermissions().size)
            assertFalse(
                com.concept.music.service.AppPermissionType.SYSTEM_OVERLAY in
                    com.concept.music.service.AppPermissionManager.visiblePermissions()
            )
            assertFalse(
                com.concept.music.service.AppPermissionType.BLUETOOTH_CAR_INTERCONNECT in
                    com.concept.music.service.AppPermissionManager.visiblePermissions()
            )
            assertEquals(10, com.concept.music.service.AppPermissionManager.state.value.totalCount)
            assertEquals(9, com.concept.music.service.AppPermissionManager.state.value.enabledCount)
        } finally {
            com.concept.music.service.AppPermissionManager.resetForTest()
        }
    }

    @Test
    fun `桌面歌词三行恒定高度与两行插空居中及长歌词自然换行验证`() {
        val shortLine = LyricLine(
            startTimeMs = 1000L,
            durationMs = 3000L,
            text = "穿过旷野的风",
            translation = "The wind blowing through the wilderness",
            words = listOf(
                LyricWord(startTimeMs = 1000L, durationMs = 1500L, text = "穿过旷野"),
                LyricWord(startTimeMs = 2500L, durationMs = 1500L, text = "的风")
            )
        )
        val nextShortLine = LyricLine(
            startTimeMs = 4000L,
            durationMs = 2500L,
            text = "你慢些走"
        )
        val shortPlan = com.concept.music.service.resolveDesktopLyricLayoutPlan(
            currentLine = shortLine,
            nextLine = nextShortLine,
            song = null,
            fontSizeSp = 19f,
            lineMode = com.concept.music.service.DesktopLyricLineMode.DUAL_BILINGUAL,
            maxCharsPerSingleRow = 16f
        )

        // 短歌词仅用两行：插空居中显示（0.28f 与 0.72f，整体中点严格位于 0.50f）
        assertFalse("短歌词不应触发三行换行", shortPlan.isThreeLineLayout)
        assertEquals(2, shortPlan.rows.size)
        assertEquals(0.28f, shortPlan.rows[0].verticalCenterFraction, 0.001f)
        assertEquals(0.72f, shortPlan.rows[1].verticalCenterFraction, 0.001f)
        assertEquals(
            "两行插空布局的整体视觉中心必须严格居中(0.50f)",
            0.50f,
            (shortPlan.rows[0].verticalCenterFraction + shortPlan.rows[1].verticalCenterFraction) / 2f,
            0.001f
        )

        // 长歌词超过单行阈值：自然扩展为三行（0.18f、0.50f、0.82f），且三行总高度与两行完全一致
        val longWords = listOf(
            LyricWord(startTimeMs = 1000L, durationMs = 600L, text = "在无人问津的"),
            LyricWord(startTimeMs = 1600L, durationMs = 600L, text = "深夜里独自"),
            LyricWord(startTimeMs = 2200L, durationMs = 600L, text = "穿越漫长而又"),
            LyricWord(startTimeMs = 2800L, durationMs = 600L, text = "辽阔的星河与"),
            LyricWord(startTimeMs = 3400L, durationMs = 600L, text = "旷野寻找光芒")
        )
        val longLine = LyricLine(
            startTimeMs = 1000L,
            durationMs = 3000L,
            text = longWords.joinToString("") { it.text },
            translation = "穿越漫长星河寻找失落的光芒",
            words = longWords
        )
        val longPlan = com.concept.music.service.resolveDesktopLyricLayoutPlan(
            currentLine = longLine,
            nextLine = nextShortLine,
            song = null,
            fontSizeSp = 19f,
            lineMode = com.concept.music.service.DesktopLyricLineMode.DUAL_BILINGUAL,
            maxCharsPerSingleRow = 16f
        )

        assertTrue("长歌词应自然切换为三行布局", longPlan.isThreeLineLayout)
        assertEquals(3, longPlan.rows.size)
        assertEquals(0.18f, longPlan.rows[0].verticalCenterFraction, 0.001f)
        assertEquals(0.50f, longPlan.rows[1].verticalCenterFraction, 0.001f)
        assertEquals(0.82f, longPlan.rows[2].verticalCenterFraction, 0.001f)
        assertEquals(
            "两行插空与三行换行的歌词容器高度必须保持恒定不变",
            shortPlan.fixedThreeLineHeightPx,
            longPlan.fixedThreeLineHeightPx,
            0.001f
        )
        assertTrue(longPlan.rows[0].isPrimary)
        assertTrue(longPlan.rows[1].isPrimary)
        assertFalse(longPlan.rows[2].isPrimary)
        assertEquals(
            "长歌词拆分为两行主句后应完整保留全部 KRC 逐字时间戳",
            longWords,
            longPlan.rows[0].words + longPlan.rows[1].words
        )
    }

    @Test
    fun `桌面歌词与App内设置双向同步及横向全屏锁定验证`() {
        var syncedTheme: LyricHighlightTheme? = null
        var syncedFontSize: Float? = null
        com.concept.music.service.SystemLyricBridge.onDesktopColorChangedCallback = { syncedTheme = it }
        com.concept.music.service.SystemLyricBridge.onDesktopFontSizeChangedCallback = { syncedFontSize = it }
        try {
            // 1. 桌面端修改配色与字号 -> 实时回调同步给 App 内播放器设置
            com.concept.music.service.SystemLyricBridge.setDesktopColorScheme(
                com.concept.music.service.DesktopLyricColorScheme.SAKURA_PINK
            )
            assertEquals(LyricHighlightTheme.SAKURA_PINK, syncedTheme)

            com.concept.music.service.SystemLyricBridge.setDesktopFontSize(22f)
            assertNotNull(syncedFontSize)
            assertTrue(syncedFontSize!! >= 18f)

            // 2. App 内修改配色（含「封面随动 DYNAMIC_COVER」）、字号、播放顺序 -> 实时同步到桌面歌词状态
            com.concept.music.service.SystemLyricBridge.syncFromAppSettings(
                highlightTheme = LyricHighlightTheme.DYNAMIC_COVER,
                inAppLyricFontSize = 26f,
                playMode = PlayMode.REPEAT_ONE
            )
            com.concept.music.service.SystemLyricBridge.updateDynamicCoverColors(
                primaryHex = 0xFFFF7A45L,
                secondaryHex = 0xFFFFB347L,
                coverUrl = "https://example.com/cover.jpg"
            )
            val bridgeState = com.concept.music.service.SystemLyricBridge.state.value
            assertEquals(
                com.concept.music.service.DesktopLyricColorScheme.DYNAMIC_COVER,
                bridgeState.desktopColorScheme
            )
            assertEquals(
                "封面随动模式下桌面歌词主高亮色应与 App 封面取色完全一致，而非固定紫色",
                0xFFFF7A45L,
                bridgeState.effectivePlayedStartHex
            )
            assertEquals(
                0xFFFFB347L,
                bridgeState.effectivePlayedEndHex
            )
            assertEquals(0xFFFF7A45L, bridgeState.swatchStartHex(com.concept.music.service.DesktopLyricColorScheme.DYNAMIC_COVER))
            assertEquals(PlayMode.REPEAT_ONE, com.concept.music.service.SystemLyricBridge.playModeSnapshot)
            assertEquals(1.0f, bridgeState.desktopWidthFraction, 0.001f)

            // 3. 横向占满屏幕宽度，锁定横向偏移 X = 0f，仅允许纵向拖动保存
            com.concept.music.service.SystemLyricBridge.saveDesktopPosition(168f, 420f)
            val afterDrag = com.concept.music.service.SystemLyricBridge.state.value
            assertEquals("横向自适应占满屏幕宽度后 X 轴偏移必须恒定锁定为 0f", 0f, afterDrag.savedOffsetX, 0.001f)
            assertEquals(420f, afterDrag.savedOffsetY, 0.001f)
        } finally {
            com.concept.music.service.SystemLyricBridge.onDesktopColorChangedCallback = null
            com.concept.music.service.SystemLyricBridge.onDesktopFontSizeChangedCallback = null
        }
    }

    @Test
    fun `系统通知栏与流体云桌面歌词开关及锁定解锁自定义按钮适配验证`() {
        com.concept.music.service.AppPermissionManager.resetForTest()
        var notifRefreshCount = 0
        com.concept.music.service.SystemLyricBridge.onDesktopLyricNotificationStateChanged = {
            notifRefreshCount++
        }
        try {
            // 1. 默认未收藏、未开启、未锁定态：左下角为「收藏歌曲」，右下角为「开启桌面歌词」（绝不提前暴露解锁按钮）
            val layoutDefault = com.concept.music.service.PlaybackService.buildNotificationCustomLayout(
                isFavorite = false,
                lyricEnabled = false,
                lyricLocked = false
            )
            if (BuildConfig.IS_CAR_FLAVOR) {
                assertTrue("车机独立包已裁切手机桌面悬浮歌词按钮，通知栏不应注入该自定义操作", layoutDefault.isEmpty())
                return
            }
            assertEquals(2, layoutDefault.size)
            assertEquals("收藏歌曲", layoutDefault[0].displayName.toString())
            assertEquals(
                com.concept.music.service.PlaybackService.ACTION_CUSTOM_TOGGLE_FAVORITE,
                layoutDefault[0].sessionCommand?.customAction
            )
            assertEquals(R.drawable.ic_notif_favorite_off, layoutDefault[0].iconResId)

            assertEquals("开启桌面歌词", layoutDefault[1].displayName.toString())
            assertEquals(
                com.concept.music.service.PlaybackService.ACTION_CUSTOM_DESKTOP_LYRIC_OR_UNLOCK,
                layoutDefault[1].sessionCommand?.customAction
            )
            assertEquals(R.drawable.ic_notif_lyric_off, layoutDefault[1].iconResId)

            // 2. 已收藏 + 开启桌面歌词但未锁定：右下角保持桌面歌词激活态图标（不显示解锁图标）
            com.concept.music.service.SystemLyricBridge.setFloatingCapsuleEnabled(true)
            val layoutLikedOnUnlocked = com.concept.music.service.PlaybackService.buildNotificationCustomLayout(
                isFavorite = true,
                lyricEnabled = com.concept.music.service.SystemLyricBridge.state.value.floatingCapsuleEnabled,
                lyricLocked = com.concept.music.service.SystemLyricBridge.state.value.floatingCapsuleLocked
            )
            assertEquals("取消收藏", layoutLikedOnUnlocked[0].displayName.toString())
            assertEquals(R.drawable.ic_notif_favorite_on, layoutLikedOnUnlocked[0].iconResId)
            assertEquals("关闭桌面歌词", layoutLikedOnUnlocked[1].displayName.toString())
            assertEquals(R.drawable.ic_notif_lyric_on, layoutLikedOnUnlocked[1].iconResId)

            // 3. 开启并锁定桌面歌词：触发通知栏刷新，且右下角切换为「解锁桌面歌词」图标
            com.concept.music.service.SystemLyricBridge.setFloatingCapsuleLocked(true)
            assertTrue(com.concept.music.service.SystemLyricBridge.state.value.floatingCapsuleEnabled)
            assertTrue(com.concept.music.service.SystemLyricBridge.state.value.floatingCapsuleLocked)
            assertTrue("切换桌面歌词开关与锁定态应通知刷新系统媒体通知与流体云", notifRefreshCount >= 2)

            val layoutOnLocked = com.concept.music.service.PlaybackService.buildNotificationCustomLayout(
                isFavorite = true,
                lyricEnabled = com.concept.music.service.SystemLyricBridge.state.value.floatingCapsuleEnabled,
                lyricLocked = com.concept.music.service.SystemLyricBridge.state.value.floatingCapsuleLocked
            )
            assertEquals("取消收藏", layoutOnLocked[0].displayName.toString())
            assertEquals(R.drawable.ic_notif_favorite_on, layoutOnLocked[0].iconResId)
            assertEquals("解锁桌面歌词", layoutOnLocked[1].displayName.toString())
            assertEquals(R.drawable.ic_notif_lyric_locked, layoutOnLocked[1].iconResId)

            // 4. 低版本 Android 8-12 通知卡片五键对称重排校验：[收藏, 上一曲, 播放/暂停, 下一曲, 桌面歌词/解锁]
            val prevBtn = androidx.media3.session.CommandButton.Builder()
                .setPlayerCommand(androidx.media3.common.Player.COMMAND_SEEK_TO_PREVIOUS)
                .setDisplayName("上一曲")
                .setIconResId(R.drawable.ic_notif_breeze_small)
                .build()
            val playPauseBtn = androidx.media3.session.CommandButton.Builder()
                .setPlayerCommand(androidx.media3.common.Player.COMMAND_PLAY_PAUSE)
                .setDisplayName("暂停")
                .setIconResId(R.drawable.ic_notif_breeze_small)
                .build()
            val nextBtn = androidx.media3.session.CommandButton.Builder()
                .setPlayerCommand(androidx.media3.common.Player.COMMAND_SEEK_TO_NEXT)
                .setDisplayName("下一曲")
                .setIconResId(R.drawable.ic_notif_breeze_small)
                .build()
            val defaultOrder = listOf(prevBtn, playPauseBtn, nextBtn, layoutDefault[0], layoutDefault[1])
            val reordered = com.concept.music.service.PlaybackService.reorderLegacyNotificationMediaButtons(
                defaultButtons = defaultOrder,
                customLayout = layoutDefault
            )
            assertEquals(5, reordered.size)
            assertEquals(com.concept.music.service.PlaybackService.ACTION_CUSTOM_TOGGLE_FAVORITE, reordered[0].sessionCommand?.customAction)
            assertEquals(androidx.media3.common.Player.COMMAND_SEEK_TO_PREVIOUS, reordered[1].playerCommand)
            assertEquals(androidx.media3.common.Player.COMMAND_PLAY_PAUSE, reordered[2].playerCommand)
            assertEquals(androidx.media3.common.Player.COMMAND_SEEK_TO_NEXT, reordered[3].playerCommand)
            assertEquals(com.concept.music.service.PlaybackService.ACTION_CUSTOM_DESKTOP_LYRIC_OR_UNLOCK, reordered[4].sessionCommand?.customAction)

            // 5. 关闭桌面歌词时自动重置锁定状态为未锁定
            com.concept.music.service.SystemLyricBridge.setFloatingCapsuleEnabled(false)
            assertFalse(com.concept.music.service.SystemLyricBridge.state.value.floatingCapsuleEnabled)
            assertFalse(
                "关闭桌面歌词后锁定状态应自动复位为未锁定",
                com.concept.music.service.SystemLyricBridge.state.value.floatingCapsuleLocked
            )
        } finally {
            com.concept.music.service.SystemLyricBridge.onDesktopLyricNotificationStateChanged = null
            com.concept.music.service.SystemLyricBridge.setFloatingCapsuleEnabled(false)
            com.concept.music.service.AppPermissionManager.resetForTest()
        }
    }

    @Test
    fun `音乐下载FLAC与MP3高清封面歌词及歌曲元数据内嵌读写验证`() {
        val tempDir = kotlin.io.path.createTempDirectory("breezemusic_embed_test").toFile()
        try {
            val fakeJpegBytes = byteArrayOf(
                0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
                0x00, 0x10, 'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte()
            )
            val sampleLrc = "[00:01.20]第一句歌词\n[00:01.20]First line translation\n[00:05.80]第二句歌词"
            val tagMeta = com.concept.music.service.AudioTagMetadata(
                title = "晴天",
                artist = "周杰伦",
                album = "叶惠美",
                publishDate = "2003-07-31",
                songHash = "ABCDEF1234567890",
                qualityLabel = "SQ 无损音质",
                coverBytes = fakeJpegBytes,
                coverMimeType = "image/jpeg",
                lrcText = sampleLrc
            )

            // 1. 构造最小合法 FLAC 文件头 (fLaC + Last STREAMINFO block 34 bytes + 模拟音频帧)
            val flacFile = java.io.File(tempDir, "test_track.flac")
            java.io.ByteArrayOutputStream().use { bos ->
                bos.write(byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte()))
                bos.write(byteArrayOf(0x80.toByte(), 0x00, 0x00, 0x22)) // isLast=1, type=0 (STREAMINFO), len=34
                bos.write(ByteArray(34))
                bos.write(byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0x69.toByte(), 0x0C.toByte()))
                flacFile.writeBytes(bos.toByteArray())
            }

            val flacOk = com.concept.music.service.AudioMetadataEmbedder.embedMetadata(flacFile, tagMeta)
            assertTrue("FLAC 元数据、高清封面与歌词内嵌应成功", flacOk)

            val flacTags = com.concept.music.service.AudioMetadataEmbedder.readEmbeddedTagsForVerification(flacFile)
            assertEquals("晴天", flacTags["TITLE"])
            assertEquals("周杰伦", flacTags["ARTIST"])
            assertEquals("叶惠美", flacTags["ALBUM"])
            assertEquals("周杰伦", flacTags["ALBUMARTIST"])
            assertEquals("2003-07-31", flacTags["DATE"])
            assertEquals(sampleLrc, flacTags["LYRICS"])
            assertEquals(sampleLrc, flacTags["UNSYNCEDLYRICS"])
            assertEquals("true", flacTags["HAS_PICTURE"])

            // 2. 构造最小合法 MP3 文件并验证 ID3v2.3 (TIT2/TPE1/TALB/USLT/APIC) 内嵌
            val mp3File = java.io.File(tempDir, "test_track.mp3")
            mp3File.writeBytes(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64.toByte(), 0x00, 0x00))

            val mp3Ok = com.concept.music.service.AudioMetadataEmbedder.embedMetadata(mp3File, tagMeta)
            assertTrue("MP3 ID3v2.3 元数据、高清封面与歌词内嵌应成功", mp3Ok)

            val mp3Tags = com.concept.music.service.AudioMetadataEmbedder.readEmbeddedTagsForVerification(mp3File)
            assertEquals("晴天", mp3Tags["TIT2"])
            assertEquals("周杰伦", mp3Tags["TPE1"])
            assertEquals("叶惠美", mp3Tags["TALB"])
            assertEquals("2003", mp3Tags["TYER"])
            assertEquals(sampleLrc, mp3Tags["USLT"])
            assertEquals("true", mp3Tags["HAS_APIC"])
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `音乐下载路径自定义与歌词LRC格式化及高清封面URL升级验证`() {
        com.concept.music.service.MusicDownloadManager.resetForTest()
        try {
            val defaultCfg = com.concept.music.service.MusicDownloadManager.config.value
            assertTrue("歌曲高清封面应默认开启内嵌", defaultCfg.embedHdCover)
            assertTrue("歌曲歌词应默认开启内嵌", defaultCfg.embedLyrics)
            assertFalse("独立保存 .lrc 文件默认可按需开启", defaultCfg.saveStandaloneLrcFile)

            com.concept.music.service.MusicDownloadManager.setDownloadDirectoryPath("/storage/emulated/0/Music/CustomBreeze")
            com.concept.music.service.MusicDownloadManager.setLyricDirectoryPath("/storage/emulated/0/Music/CustomLyrics")
            com.concept.music.service.MusicDownloadManager.setSaveStandaloneLrcFile(true)

            val updatedCfg = com.concept.music.service.MusicDownloadManager.config.value
            assertEquals("/storage/emulated/0/Music/CustomBreeze", updatedCfg.downloadDirectoryPath)
            assertEquals("/storage/emulated/0/Music/CustomLyrics", updatedCfg.lyricDirectoryPath)
            assertTrue(updatedCfg.saveStandaloneLrcFile)

            val hdCandidates = com.concept.music.service.MusicDownloadManager.buildHighDefCoverUrlCandidates(
                "http://imge.kugou.com/stdmusic/{size}/20230501/test.jpg"
            )
            assertTrue(hdCandidates.first().contains("/1000/"))
            assertTrue(hdCandidates.any { it.contains("/480/") })

            val safeName = com.concept.music.service.MusicDownloadManager.buildSafeBaseFileName("周杰伦/Jay", "晴天:Live?")
            assertEquals("周杰伦_Jay - 晴天_Live_", safeName)

            val store = MemoryStore()
            val transport = object : KugouTransport {
                override suspend fun call(
                    path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                    host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
                ): ApiResponse = ApiResponse(JsonObject())
            }
            val lyricRepo = LyricRepository(transport)
            val lrcOut = lyricRepo.formatLyricDataAsLrc(
                song = Song(id = "1", title = "夜に駆ける", artist = "YOASOBI", album = "THE BOOK"),
                lyricData = LyricData(
                    lines = listOf(
                        LyricLine(startTimeMs = 1500, durationMs = 2000, text = "沈むように", translation = "仿佛沉溺般")
                    )
                ),
                includeTranslation = true
            )
            assertTrue(lrcOut.contains("[ti:夜に駆ける]"))
            assertTrue(lrcOut.contains("[ar:YOASOBI]"))
            assertTrue(lrcOut.contains("[00:01.50]沈むように"))
            assertTrue(lrcOut.contains("[00:01.50]仿佛沉溺般"))
        } finally {
            com.concept.music.service.MusicDownloadManager.resetForTest()
        }
    }

    @Test
    fun `FLAC_STREAMINFO真实采样率位深解析与HiRes_44_1kHz_24bit校准验证`() {
        // 构造真实 44100 Hz / 2 channels / 24 bit 的 FLAC STREAMINFO 头部 (42 字节)
        // 44100 = 0x0AC44 -> b18 = 0x0A, b19 = 0xC4, b20 high nibble = 0x4
        // channels = 2 -> (2 - 1) = 1 (0b001) -> b20 bits 3..1 = 0b0010 = 0x02
        // bitDepth = 24 -> (24 - 1) = 23 (0b10111) -> b20 bit 0 = 1, b21 high nibble = 0b0111 = 0x70
        val flacHeader44k24b = ByteArray(42).apply {
            this[0] = 'f'.code.toByte()
            this[1] = 'L'.code.toByte()
            this[2] = 'a'.code.toByte()
            this[3] = 'C'.code.toByte()
            this[4] = 0x00 // STREAMINFO block type 0
            this[5] = 0x00
            this[6] = 0x00
            this[7] = 0x22 // length = 34
            this[18] = 0x0A
            this[19] = 0xC4.toByte()
            this[20] = (0x40 or 0x02 or 0x01).toByte()
            this[21] = 0x70.toByte()
        }
        val parsed = com.concept.music.service.AudioMetadataEmbedder.parseStreamHeader(flacHeader44k24b)
        assertNotNull(parsed)
        assertEquals(44100, parsed!!.sampleRateHz)
        assertEquals(24, parsed.bitDepth)
        assertEquals(2, parsed.channels)
        assertEquals("44.1 kHz / 24 bit", parsed.formattedSpecText)

        // 验证像 Show Me Love (1555 kbps, 24bit/44.1kHz Hi-Res) 在 songDetail 中正确展示 44.1 kHz / 24 bit 而非误判 48.0 kHz
        val store = MemoryStore()
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ): ApiResponse = ApiResponse(JsonObject())
        }
        val repo = MusicApiRepository(transport, AccountRepository(store, AuthRepository(transport, store), transport))
        val showMeLoveHiRes = Song(
            id = "show_me_love",
            title = "Show Me Love",
            artist = "WizTheMC、bees & honey",
            album = "Show Me Love",
            durationMs = 176_000L,
            isHiRes = true,
            isLossless = true,
            hashHiRes = "8EE3BE0D2F67DC851111111111111111",
            actualPlayQuality = AudioQuality.HI_RES,
            bitrateKbps = 1555,
            fileSizeByte = 34_414_000L
        )
        val detail = repo.songDetail(showMeLoveHiRes)
        assertEquals("44.1 kHz / 24 bit", detail.sampleRate)
        assertEquals("Hi-Res 高解析度无损 (FLAC 44.1 kHz / 24bit)", detail.audioQuality)
    }

    @Test
    fun `关于页真实版本号动态解析与正式版更新日志完整性验证`() {
        val defaultVer = com.concept.music.ui.components.resolveAppVersionInfo(null)
        assertEquals(BuildConfig.VERSION_NAME, defaultVer.rawVersionName)
        assertEquals("v${BuildConfig.VERSION_NAME}", defaultVer.displayVersion)
        assertTrue(defaultVer.fullBadgeText.contains("v${BuildConfig.VERSION_NAME}"))

        val customVer = com.concept.music.ui.components.AppVersionInfo(rawVersionName = "2.1.0", versionCode = 12L)
        assertEquals("v2.1.0", customVer.displayVersion)
        assertEquals("v2.1.0 正式版 · Build 12", customVer.fullBadgeText)

        val history = com.concept.music.ui.settings.PROJECT_CHANGELOG_HISTORY
        assertEquals("更新日志完整记录全部 30 个发布版本 (v1.0.0 ~ v1.8.2)", 30, history.size)
        val latest = history.first()
        assertEquals("v${BuildConfig.VERSION_NAME.removeSuffix("-tablet").removeSuffix("-car")}", latest.version)
        assertTrue(latest.moduleGroups.size >= 3)
        assertEquals("v1.0.0", history.last().version)
        assertEquals(0L, com.concept.music.ui.components.SPLASH_ICON_HOLD_DURATION_MS)
        assertEquals(
            "1.0.1",
            com.concept.music.ui.settings.extractVersionFromGradleText("versionCode = 2\n        versionName = \"1.0.1\"")
        )
        assertEquals(
            "v1.0.1",
            com.concept.music.ui.settings.extractLatestVersionFromJsDelivrPackageJson("{\"versions\":[\"v1.0.1\",\"v1.0.0\"]}")
        )
    }

    @Test
    fun `单启动页96dp小图标规范对齐与深浅两套启动页主题独立持久化验证`() {
        assertEquals(0L, com.concept.music.ui.components.SPLASH_ICON_HOLD_DURATION_MS)
        assertEquals(
            R.style.Theme_ConceptMusic_Dark,
            com.concept.music.ui.theme.ThemeManager.resolveSplashThemeResId(com.concept.music.ui.theme.AppThemeMode.DARK_ABYSS_BLUE)
        )
        assertEquals(
            R.style.Theme_ConceptMusic_Light,
            com.concept.music.ui.theme.ThemeManager.resolveSplashThemeResId(com.concept.music.ui.theme.AppThemeMode.LIGHT_WATERCOLOR)
        )
        assertEquals(
            R.style.Theme_ConceptMusic_FollowSystem,
            com.concept.music.ui.theme.ThemeManager.resolveSplashThemeResId(com.concept.music.ui.theme.AppThemeMode.SYSTEM)
        )
        assertEquals(
            android.app.UiModeManager.MODE_NIGHT_YES,
            com.concept.music.ui.theme.ThemeManager.resolvePlatformNightMode(com.concept.music.ui.theme.AppThemeMode.DARK_ABYSS_BLUE)
        )
        assertEquals(
            android.app.UiModeManager.MODE_NIGHT_NO,
            com.concept.music.ui.theme.ThemeManager.resolvePlatformNightMode(com.concept.music.ui.theme.AppThemeMode.LIGHT_WATERCOLOR)
        )
        assertEquals(
            android.app.UiModeManager.MODE_NIGHT_AUTO,
            com.concept.music.ui.theme.ThemeManager.resolvePlatformNightMode(com.concept.music.ui.theme.AppThemeMode.SYSTEM)
        )

        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else dir.parentFile
        }
        val lightSplashIcon = java.io.File(projectRoot, "app/src/main/res/drawable/ic_splash_window_icon_light.xml")
        val darkSplashIcon = java.io.File(projectRoot, "app/src/main/res/drawable/ic_splash_window_icon_dark.xml")
        assertTrue("Android 12+ 浅色 96dp 启动窗口图标文件应存在", lightSplashIcon.exists())
        assertTrue("Android 12+ 深色 96dp 启动窗口图标文件应存在", darkSplashIcon.exists())

        val lightXml = lightSplashIcon.readModuleSourceText(Charsets.UTF_8)
        val darkXml = darkSplashIcon.readModuleSourceText(Charsets.UTF_8)
        assertTrue(lightXml.contains("android:width=\"288dp\""))
        assertTrue(lightXml.contains("android:scaleX=\"0.33333334\""))
        assertTrue(darkXml.contains("android:width=\"288dp\""))
        assertTrue(darkXml.contains("android:scaleX=\"0.33333334\""))

        val valuesThemesXml = java.io.File(projectRoot, "app/src/main/res/values/themes.xml").readModuleSourceText(Charsets.UTF_8)
        val nightThemesXml = java.io.File(projectRoot, "app/src/main/res/values-night/themes.xml").readModuleSourceText(Charsets.UTF_8)
        assertTrue("默认启动主题应匹配默认幽邃微蓝深色主题", valuesThemesXml.contains("name=\"Theme.ConceptMusic\"") && valuesThemesXml.contains("@color/concept_window_bg_dark"))
        assertTrue("values-night 启动主题必须使用深色背景与深色图标", nightThemesXml.contains("@color/concept_window_bg_dark") && nightThemesXml.contains("@drawable/ic_splash_window_icon_dark"))
        assertTrue("应提供 FollowSystem 启动主题以支持跟随系统模式", valuesThemesXml.contains("Theme.ConceptMusic.FollowSystem") && nightThemesXml.contains("Theme.ConceptMusic.FollowSystem"))

        val nightWindowXml = java.io.File(projectRoot, "app/src/main/res/drawable-night/bg_splash_window.xml").readModuleSourceText(Charsets.UTF_8)
        assertTrue("drawable-night 启动窗口必须为深色底色与深色图标", nightWindowXml.contains("@color/concept_window_bg_dark") && nightWindowXml.contains("@drawable/ic_launcher_concept"))

        val darkWindowXml = java.io.File(projectRoot, "app/src/main/res/drawable/bg_splash_window_dark.xml").readModuleSourceText(Charsets.UTF_8)
        assertTrue("深色传统窗口背景图标尺寸应统一为 96dp", darkWindowXml.contains("android:width=\"96dp\""))

        val mainActivityCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/MainActivity.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("MainActivity 不应再挂载第二层 PureSplashIconView 开屏覆盖层", mainActivityCode.contains("PureSplashIconView("))
        assertTrue("MainActivity 应调用 setSplashScreenTheme 持久化启动页主题", mainActivityCode.contains("setSplashScreenTheme("))
    }

    @Test
    fun `设置页全面无边框美化与全局120fps临界阻尼纯净动效验证`() {
        // 1. 验证全局分层弹簧全部收敛为临界阻尼零过冲（Spring.DampingRatioNoBouncy = 1.0f）
        assertEquals(
            androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
            com.concept.music.ui.theme.ConceptMotion.SPATIAL_PAGE_DAMPING,
            0.001f
        )
        assertEquals(
            androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
            com.concept.music.ui.theme.ConceptMotion.SPATIAL_SHEET_DAMPING,
            0.001f
        )
        assertEquals(
            androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
            com.concept.music.ui.theme.ConceptMotion.COPLANAR_TAB_DAMPING,
            0.001f
        )
        assertEquals(
            androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
            com.concept.music.ui.theme.ConceptMotion.CATEGORY_CONTENT_DAMPING,
            0.001f
        )
        assertEquals(
            androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
            com.concept.music.ui.theme.ConceptMotion.FLOATING_POPUP_DAMPING,
            0.001f
        )

        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else dir.parentFile
        }

        // 2. 验证设置页已彻底移除所有边框线组件 (FilterChip / OutlinedButton / AssistChip / .border) 且不再残留运动虚化脉冲
        val settingsCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/settings/SettingsScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("设置页不应再使用带边框的 FilterChip", settingsCode.contains("FilterChip("))
        assertFalse("设置页不应再使用带边框的 OutlinedButton", settingsCode.contains("OutlinedButton("))
        assertFalse("设置页不应再使用带边框的 AssistChip", settingsCode.contains("AssistChip("))
        assertFalse("设置页不应再使用 .border( 边框线修饰符", settingsCode.contains(".border("))
        assertFalse("设置页二级子页切换不应再挂载运动虚化 applyDirectionalMotionBlur", settingsCode.contains("applyDirectionalMotionBlur("))
        assertFalse("设置页二级子页切换不应再保留旧 subPageBlurPulse", settingsCode.contains("subPageBlurPulse"))
        assertTrue("设置页应使用无边框色阶胶囊 ConceptBorderlessChoicePill", settingsCode.contains("ConceptBorderlessChoicePill("))
        assertTrue("设置页应使用无边框色阶按钮 ConceptTonalActionButton", settingsCode.contains("ConceptTonalActionButton("))

        // 3. 验证全站页面与主 Tab / 分类切换已统一为方案 1A/4A 纯净零运动虚化体系
        val mainActivityCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/MainActivity.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("主页面切换应采用同平面 100% 满屏宽左右滑动与 coplanarTabSpring", mainActivityCode.contains("dir * fullWidth") && mainActivityCode.contains("coplanarTabSpring("))
        assertTrue("二级独立页面应统一接入 ConceptSpatialPageFrame 纯净视差景深流", mainActivityCode.contains("ConceptSpatialPageFrame("))
        assertFalse("页面与主 Tab 转场不应再挂载 applyDirectionalMotionBlur 运动虚化", mainActivityCode.contains("applyDirectionalMotionBlur("))

        val interactiveModifiersCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/theme/ConceptInteractiveModifiers.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("分类标题下方内容切换应使用 categoryContentSpring", interactiveModifiersCode.contains("categoryContentSpring("))
        assertTrue("分类 L2 内容切换应采用轻柔相位包络微虚化 computeSoftCategoryBlurPx", interactiveModifiersCode.contains("computeSoftCategoryBlurPx("))
        assertFalse("不应再残留历史 28px 强模糊脉冲 switchBlurPulse", interactiveModifiersCode.contains("switchBlurPulse"))

        // 4. 验证全局抽屉与悬浮窗统一使用零重组 ConceptAnimatedOverlaySheet 弹性架构
        val sheetsToVerify = listOf(
            "app/src/main/java/com/concept/music/ui/components/SongActionBottomSheet.kt",
            "app/src/main/java/com/concept/music/ui/components/SongDetailSheet.kt",
            "app/src/main/java/com/concept/music/ui/components/VipCenterBottomSheet.kt",
            "app/src/main/java/com/concept/music/ui/components/FocusPodBottomSheet.kt",
            "app/src/main/java/com/concept/music/ui/components/AddToPlaylistDialog.kt",
            "app/src/main/java/com/concept/music/ui/components/CreatePlaylistDialog.kt",
            "app/src/main/java/com/concept/music/ui/components/SongDownloadDialog.kt",
            "app/src/main/java/com/concept/music/ui/components/LyricPosterDialog.kt"
        )
        sheetsToVerify.forEach { relPath ->
            val code = java.io.File(projectRoot, relPath).readModuleSourceText(Charsets.UTF_8)
            assertTrue("$relPath 应统一接入 ConceptAnimatedOverlaySheet 弹性动画容器", code.contains("ConceptAnimatedOverlaySheet("))
        }
    }

    @Test
    fun `功耗与后台减负及120fps上下滑动满帧率深度优化验证`() {
        // 1. 验证酷狗 CDN 缩略图降维与 HTTPS 升级
        assertEquals(
            "https://imge.kugou.com/stdmusic/150/20261029/cover.jpg",
            com.concept.music.ui.components.normalizeKugouThumbUrl("http://imge.kugou.com/stdmusic/{size}/20261029/cover.jpg", "150")
        )
        assertEquals(
            "https://imge.kugou.com/stdmusic/150/20261029/cover.jpg",
            com.concept.music.ui.components.normalizeKugouThumbUrl("http://imge.kugou.com/stdmusic/400/20261029/cover.jpg", "150")
        )
        assertEquals(
            "https://imge.kugou.com/stdmusic/240/20261029/cover.jpg",
            com.concept.music.ui.components.normalizeKugouThumbUrl("https://imge.kugou.com/stdmusic/1000/20261029/cover.jpg", "240")
        )

        // 2. 验证 LyricData.hasInterludeCandidateAt O(1) 间奏候选预判（消除非间奏期 120Hz 空转）
        val lyricWithInterlude = LyricData(
            lines = listOf(
                LyricLine(
                    startTimeMs = 4500L,
                    durationMs = 2000L,
                    text = "第一句",
                    words = listOf(LyricWord(4500L, 2000L, "第一句"))
                ),
                LyricLine(
                    startTimeMs = 7000L,
                    durationMs = 2000L,
                    text = "第二句（紧接无间奏）",
                    words = listOf(LyricWord(7000L, 2000L, "第二句"))
                ),
                LyricLine(
                    startTimeMs = 15000L,
                    durationMs = 2000L,
                    text = "第三句（前有 6 秒器乐间奏）",
                    words = listOf(LyricWord(15000L, 2000L, "第三句"))
                )
            ),
            isKrc = true
        )
        assertTrue("前奏 >= 3000ms 时 index 0 应识别为间奏候选", lyricWithInterlude.hasInterludeCandidateAt(0))
        assertFalse("行间间隔仅 500ms 时不应启动 120Hz 间奏帧循环", lyricWithInterlude.hasInterludeCandidateAt(0, minGapMs = 4000L) && !lyricWithInterlude.hasInterludeCandidateAt(-1))
        assertTrue("第二句到第三句间隔 6000ms (>=4000ms) 应识别为间奏候选", lyricWithInterlude.hasInterludeCandidateAt(1))
        assertFalse("最后一句无后续行不应启动间奏帧循环", lyricWithInterlude.hasInterludeCandidateAt(2))

        // 3. 验证桌面歌词单行渲染描述预缓存 joinedWordsText（消除 NativeDesktopLyricView.onDraw 每帧 joinToString 分配）
        val renderRow = com.concept.music.service.DesktopLyricRenderRow(
            text = "微风音乐",
            words = listOf(LyricWord(0L, 300L, "微风"), LyricWord(300L, 300L, "音乐")),
            isActiveKaraoke = true
        )
        assertEquals("微风音乐", renderRow.joinedWordsText)

        // 4. 验证关键源码架构约束（后台节流、熄屏暂停、LibraryScreen 绘制期顶栏、CommentsScreen 滑动防抖）
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else dir.parentFile
        }
        val vmCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/viewmodel/MusicPlayerViewModel.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("MusicPlayerViewModel 应支持 onAppForegroundChanged 前后台节流", vmCode.contains("fun onAppForegroundChanged("))
        assertTrue("MusicPlayerViewModel 应支持 computeOptimalProgressPollIntervalMs", vmCode.contains("computeOptimalProgressPollIntervalMs("))

        val serviceCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/service/PlaybackService.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("PlaybackService 应监听 ACTION_SCREEN_OFF 在熄屏时停止后台歌词 Ticker", serviceCode.contains("ACTION_SCREEN_OFF"))
        assertTrue("ConceptMasteringAudioProcessor 应对平直 EQ 频段执行 hasActiveEqBands 短路", serviceCode.contains("hasActiveEqBands"))

        val libScreenCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/library/LibraryScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("LibraryScreen 顶栏应通过 scrollFractionState.value 在 drawBehind/graphicsLayer 阶段读取", libScreenCode.contains("scrollFractionState.value"))

        val commentsCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/comment/CommentsScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("CommentsScreen 应在快速滚屏期间防抖延迟加载楼中楼回复", commentsCode.contains("listState.isScrollInProgress"))

        val vipCardCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/VipBannerCard.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("我的页 VIP 权益中心卡片应使用精简无重复的小字文案", vipCardCode.contains("每日签到 · 畅享无损") && vipCardCode.contains("免费领取"))

        val gradleCode = java.io.File(projectRoot, "app/build.gradle.kts").readModuleSourceText(Charsets.UTF_8)
        assertEquals("1.8.2", com.concept.music.ui.settings.extractVersionFromGradleText(gradleCode))
    }

    @Test
    fun `v1_2_0全版本更新日志与KRC歌词HTML实体反转义及高清封面分类验证`() {
        // 1. 验证更新日志完整记录每次发布的版本：v1.8.2 ~ v1.0.0
        val versions = com.concept.music.ui.settings.PROJECT_CHANGELOG_HISTORY.map { it.version }
        assertEquals(listOf("v1.8.2", "v1.8.1", "v1.8.0", "v1.7.0", "v1.6.3", "v1.6.2", "v1.6.1", "v1.6.0", "v1.5.6", "v1.5.5", "v1.5.4", "v1.5.3", "v1.5.2", "v1.5.1", "v1.5.0", "v1.4.2", "v1.4.1", "v1.4.0", "v1.3.6", "v1.3.5", "v1.3.4", "v1.3.3", "v1.3.2", "v1.3.1", "v1.3.0", "v1.2.0", "v1.1.0", "v1.0.2", "v1.0.1", "v1.0.0"), versions)

        // 2. 验证 KRC / LRC 歌词 HTML 实体（如 &apos;）自动反转义（解决图三 Vibe 英文歌词显示 &apos; 问题）
        val rawKrcLine = "[1000,3000]<0,500,0>And <500,800,0>it&apos;s <1300,700,0>goin&apos; <2000,1000,0>home"
        val parsedKrc = KrcDecoder.parseKrcText(rawKrcLine)
        assertEquals(1, parsedKrc.lines.size)
        assertEquals("And it's goin' home", parsedKrc.lines.first().text)
        assertEquals("it's ", parsedKrc.lines.first().words[1].text)

        // 3. 验证高清封面/头像下载仅包含四大指定类别（歌曲封面、专辑封面、歌单封面、歌手头像，不含榜单和电台）
        val categories = com.concept.music.ui.components.ArtworkDownloadCategory.entries
        assertEquals(4, categories.size)
        assertEquals(
            listOf("歌曲封面", "专辑封面", "歌单封面", "歌手头像"),
            categories.map { it.label }
        )
        val candidates = com.concept.music.ui.components.HdArtworkSaver.buildHdArtworkUrlCandidates(
            "http://imge.kugou.com/stdmusic/150/20261030/test_cover.jpg"
        )
        assertEquals("https://imge.kugou.com/stdmusic/1000/20261030/test_cover.jpg", candidates.first())
    }

    @Test
    fun `平板与大屏WindowSizeClass自适应断点及双签名Flavor配置验证`() {
        // 1. 手机版安装包 (isTabletFlavor = false)：无论竖屏 (392x820dp) 还是旋转至横屏 (890x392dp)，均严格保持手机端策略，不误触平板模式
        val phonePortrait = com.concept.music.ui.theme.computeAdaptiveLayoutInfo(widthDp = 392, heightDp = 820, smallestWidthDp = 392, isTabletFlavor = false)
        assertFalse(phonePortrait.isLargeScreenDevice)
        assertEquals(com.concept.music.ui.theme.ConceptWidthSizeClass.COMPACT, phonePortrait.widthSizeClass)
        assertEquals(com.concept.music.ui.theme.ConceptNavigationMode.BOTTOM_BAR, phonePortrait.navigationMode)
        assertFalse(phonePortrait.useMasterDetailSettings)

        val phoneLandscape = com.concept.music.ui.theme.computeAdaptiveLayoutInfo(widthDp = 890, heightDp = 392, smallestWidthDp = 392, isTabletFlavor = false)
        assertFalse("手机横屏时绝不能误判为平板大屏", phoneLandscape.isLargeScreenDevice)
        assertEquals(com.concept.music.ui.theme.ConceptNavigationMode.BOTTOM_BAR, phoneLandscape.navigationMode)
        assertFalse(phoneLandscape.isTabletLandscapePlayer)

        // 2. 平板版安装包竖屏或左右分屏窗口 (720x1024dp, isTabletFlavor = true) -> MEDIUM, NAVIGATION_RAIL, 双列网格, 设置页左右分栏
        val tabletPortraitOrSplit = com.concept.music.ui.theme.computeAdaptiveLayoutInfo(widthDp = 720, heightDp = 1024, smallestWidthDp = 720, isTabletFlavor = true)
        assertTrue(tabletPortraitOrSplit.isLargeScreenDevice)
        assertEquals(com.concept.music.ui.theme.ConceptWidthSizeClass.MEDIUM, tabletPortraitOrSplit.widthSizeClass)
        assertEquals(com.concept.music.ui.theme.ConceptNavigationMode.BOTTOM_BAR, tabletPortraitOrSplit.navigationMode)
        assertFalse("平板竖屏下设置页采用单栏宽卡片，横屏下才启用左右分栏", tabletPortraitOrSplit.useMasterDetailSettings)
        assertTrue(tabletPortraitOrSplit.useTwoColumnSongOrCardGrid)
        assertEquals(460f, tabletPortraitOrSplit.miniPlayerMaxWidth.value, 0.1f)

        // 3. 平板版安装包横屏 (1280x800dp, 16:10, isTabletFlavor = true) -> EXPANDED, DUAL_PANE_HOME (发现+我的左右平铺), 播放页横屏合并舞台
        val tabletLandscape = com.concept.music.ui.theme.computeAdaptiveLayoutInfo(widthDp = 1280, heightDp = 800, smallestWidthDp = 800, isTabletFlavor = true)
        assertTrue(tabletLandscape.isLargeScreenDevice)
        assertEquals(com.concept.music.ui.theme.ConceptWidthSizeClass.EXPANDED, tabletLandscape.widthSizeClass)
        assertEquals(com.concept.music.ui.theme.ConceptNavigationMode.DUAL_PANE_HOME, tabletLandscape.navigationMode)
        assertTrue(tabletLandscape.useMasterDetailSettings)
        assertTrue(tabletLandscape.useTwoPaneDetailLayout)
        assertTrue(tabletLandscape.isTabletLandscapePlayer)
        assertEquals(500f, tabletLandscape.miniPlayerMaxWidth.value, 0.1f)

        // 4. 验证 Gradle 双安装包独立签名与 Product Flavors 配置
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else dir.parentFile
        }
        val gradleCode = java.io.File(projectRoot, "app/build.gradle.kts").readModuleSourceText(Charsets.UTF_8)
        assertTrue("应包含 phoneSign 独立签名配置", gradleCode.contains("create(\"phoneSign\")"))
        assertTrue("应包含 tabletSign 独立签名配置", gradleCode.contains("create(\"tabletSign\")"))
        assertTrue("应包含 phone 与 tablet 两个 Product Flavor", gradleCode.contains("create(\"phone\")") && gradleCode.contains("create(\"tablet\")"))
        assertTrue("平板变体应配置独立包名后缀 .tablet 防止签名冲突", gradleCode.contains("applicationIdSuffix = \".tablet\""))

        // 5. 验证检查更新兼容对象数组格式、Releases 列表格式及非标准 Tag 前缀
        assertEquals(
            "1.2.0",
            com.concept.music.ui.settings.extractLatestVersionFromJsDelivrPackageJson(
                "{\"tags\":{},\"versions\":[{\"version\":\"1.2.0\"},{\"version\":\"1.1.0\"}]}"
            )
        )
        val releaseListJson = "[{\"tag_name\":\"BreezeMusic-v1.2.0\",\"name\":\"BreezeMusic v1.2.0 正式版\",\"draft\":false,\"prerelease\":false,\"body\":\"新增平板适配与高清封面保存\",\"html_url\":\"https://github.com/reneryi7/BreezeMusic-Android/releases/tag/v1.2.0\",\"published_at\":\"2026-10-30T10:00:00Z\",\"assets\":[{\"name\":\"BreezeMusic-phone-v1.2.0.apk\",\"browser_download_url\":\"https://github.com/reneryi7/BreezeMusic-Android/releases/download/v1.2.0/BreezeMusic-phone-v1.2.0.apk\"}]}]"
        val checkRes = com.concept.music.ui.settings.resolveUpdateCheckFromApiOrRedirect(
            localVersionName = "1.1.0",
            apiHttpCode = 200,
            apiBodyJson = releaseListJson
        )
        assertTrue("v1.1.0 应能从 Releases 列表或自定义前缀 Tag 中检出 v1.2.0 更新", checkRes is com.concept.music.ui.settings.UpdateCheckResult.HasUpdate)
        val hasUpdate = checkRes as com.concept.music.ui.settings.UpdateCheckResult.HasUpdate
        assertEquals("v1.2.0", hasUpdate.latestVersion)

        // 6. 验证评论树在平板模式下支持展示到 7 级评论，第 8 级收纳为「查看对话」入口
        val rootCmt = com.concept.music.data.model.SongComment(id = "root", userId = "u0", userName = "楼主", userAvatar = "", content = "原评", timeFormatted = "刚刚")
        val chainReplies = (1..8).map { lv ->
            com.concept.music.data.model.SongComment(
                id = "r$lv",
                userId = "u$lv",
                userName = "用户$lv",
                userAvatar = "",
                content = "第${lv}级回复",
                timeFormatted = "刚刚",
                parentId = if (lv == 1) "root" else "r${lv - 1}",
                replyTargetCommentId = if (lv == 1) "root" else "r${lv - 1}",
                replyUserName = if (lv == 1) "楼主" else "用户${lv - 1}"
            )
        }
        val phoneTree = com.concept.music.ui.comment.buildFloorClusterTree(rootCmt, chainReplies, maxInlineLevel = 4)
        val tabletTree = com.concept.music.ui.comment.buildFloorClusterTree(rootCmt, chainReplies, maxInlineLevel = 7)
        assertEquals("手机端内联显示 1~4 级 + 1 个查看对话入口 = 5 项", 5, phoneTree.visualItems.size)
        assertEquals("平板端内联显示 1~7 级 + 1 个查看对话入口 = 8 项", 8, tabletTree.visualItems.size)
    }

    @Test
    fun `v1_3_0多歌手拆分与歌手取关PKCS1加密及平板专项优化验证`() {
        // 1. 验证多歌手名称拆分逻辑（支持 、 / & ， , feat. ft. 等分隔符）
        val multi1 = com.concept.music.ui.components.parseSongArtistNames("周杰伦、费玉清")
        assertEquals(listOf("周杰伦", "费玉清"), multi1)

        val multi2 = com.concept.music.ui.components.parseSongArtistNames("Lady Gaga & Bruno Mars / Rosé feat. APT")
        assertEquals(listOf("Lady Gaga", "Bruno Mars", "Rosé", "APT"), multi2)

        val single = com.concept.music.ui.components.parseSongArtistNames("陈奕迅")
        assertEquals(listOf("陈奕迅"), single)

        // 2. 验证关注/取关歌手使用的 rsaPkcs1 (RSA/ECB/PKCS1Padding) 可正常生成 256 十六进制字符密文
        val pPayload = KugouSigner.gson.toJson(mapOf("clienttime" to 1730000000L, "key" to "0123456789abcdef"))
        val pkcs1Hex = KugouSigner.rsaPkcs1(pPayload, lite = true).uppercase()
        assertEquals(256, pkcs1Hex.length)
        assertTrue(pkcs1Hex.all { it in '0'..'9' || it in 'A'..'F' })

        // 3. 验证关键源码包含 v1.3.0 全部优化点
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else dir.parentFile
        }
        val navCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/navigation/BottomNavBar.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("平板端悬浮导航栏应使用垂直胶囊 VerticalFloatingNavInteractiveContent", navCode.contains("VerticalFloatingNavInteractiveContent"))

        val mainCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/MainActivity.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("平板竖屏悬浮导航栏应置于左侧居中 Alignment.CenterStart", mainCode.contains("Alignment.CenterStart"))
        assertTrue("MainActivity 应挂载多歌手选择弹窗 ArtistSelectionFloatingDialog", mainCode.contains("ArtistSelectionFloatingDialog"))

        val homeCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/home/HomeScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("平板端电台预览应支持两行 chunked(2) 显示", homeCode.contains("val fmColumns = remember(fmChannels) { fmChannels.chunked(2) }"))
        assertTrue("随心听抽屉应迁移为 ConceptAnimatedOverlaySheet 以免遮挡更多菜单", !homeCode.contains("val pfmSheetState = rememberModalBottomSheetState"))

        val libCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/library/LibraryScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("我的页歌单列表视图不应被 !isTabletStandalonePortrait 写死拦截", libCode.contains("} else if (!isGridView) {"))

        val audioCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/AudioEffectDialog.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("音效页顶栏应复刻心流舱滑动胶囊动画 viperTabSlidingPill", audioCode.contains("viperTabSlidingPill"))

        val npCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/NowPlayingSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("平板竖屏点击横屏播放应启用 90 度全屏画布旋转 isForcedRotatedTabletLandscape", npCode.contains("isForcedRotatedTabletLandscape"))

        val repoCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/data/kugou/MusicRepository.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("unfollowArtist 应使用 KugouSigner.rsaPkcs1 对齐 MakcRe/KuGouMusicApi", repoCode.contains("KugouSigner.rsaPkcs1("))
    }

    @Test
    fun `六大核心体验与声学优化回归验证`() {
        // 1. 验证歌单多源身份标识匹配 (collection_1 / collection_3 / specialId / listId 命名空间严格隔离)
        val searchedLegacyPl = Playlist(
            id = "215495",
            title = "鹿晗，一鹿有你",
            coverUrl = "https://imge.kugou.com/stdmusic/400/2026/luhan.jpg",
            trackCount = 20,
            isCreatedByMe = false,
            isFavorite = false,
            specialId = "215495"
        )
        val cloudLegacyCollectedPl = Playlist(
            id = "collection_1_906538695_215495_0",
            title = "鹿晗，一鹿有你",
            isCreatedByMe = false,
            isFavorite = true,
            listId = 990011L,
            globalCollectionId = "collection_1_906538695_215495_0",
            listCreateGid = "collection_1_906538695_215495_0"
        )
        assertTrue("老版 collection_1 GID 歌单应能直接匹配数字 specialId", cloudLegacyCollectedPl.matchesIdentifier("215495"))
        assertTrue("老版搜索歌单与云端已收藏歌单应识别为同一歌单", searchedLegacyPl.isSamePlaylistAs(cloudLegacyCollectedPl))

        val searchedModernPl = Playlist(
            id = "collection_3_847040083_40_0",
            title = "鹿晗 | 私藏歌单✨",
            isCreatedByMe = false,
            isFavorite = false,
            globalCollectionId = "collection_3_847040083_40_0",
            listCreateGid = "collection_3_847040083_40_0",
            listCreateUserid = "847040083",
            listCreateListid = "40",
            specialId = "7947162"
        )
        val unrelatedCollectedSameLocalSlot = Playlist(
            id = "collection_3_1512439560_1437_0",
            title = "『高燃踩点』以凡人之力 比肩神明",
            isCreatedByMe = false,
            isFavorite = true,
            listId = 40L,
            globalCollectionId = "collection_3_1512439560_1437_0",
            listCreateGid = "collection_3_1512439560_1437_0",
            listCreateUserid = "1512439560",
            listCreateListid = "1437",
            specialId = "3733977"
        )
        assertTrue("携带显式 specialId 的 collection_3 歌单应能匹配其自身 specialId", searchedModernPl.matchesIdentifier("7947162"))
        assertFalse(
            "collection_3 第 4 段局部号 40 绝不可撞号命中当前账号 listId=40 的已收藏歌单",
            unrelatedCollectedSameLocalSlot.matchesIdentifier("collection_3_847040083_40_0")
        )
        assertFalse(
            "不同 collection_3 GID 的两个歌单绝不可因 listId 与 parts[3] 相同被误判为同一歌单",
            searchedModernPl.isSamePlaylistAs(unrelatedCollectedSameLocalSlot)
        )

        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else dir.parentFile
        }

        // 2. 验证抽屉弹窗与悬浮播放条/底栏丝滑联动架构
        val motionCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/theme/MotionTokens.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("ConceptAnimatedOverlaySheet 应支持 onDismissStart 同步退场回调", motionCode.contains("onDismissStart: () -> Unit"))

        val mainCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/MainActivity.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("MainActivity Scaffold 不得使用跳变 zIndex(40f) 遮挡播放条动画", mainCode.contains("zIndex(if (isHomeSubSheetOpen) 40f else 0f)"))
        assertTrue("MainActivity 应统一汇总发现页与我的页抽屉状态 isMainSubSheetOpen", mainCode.contains("val isMainSubSheetOpen = isHomeSubSheetOpen || isLibrarySubSheetOpen"))

        // 3. 验证歌词设置 2x3 配色网格、日推定位按钮与播放页四款背景增强
        val dialogsCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/NowPlayingDialogs.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("歌词设置高亮样式应采用 chunked(3) 双行三列布局防止四字截断", dialogsCode.contains("LyricHighlightTheme.entries.chunked(3)"))

        val homeCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/home/HomeScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("每日推荐页面应包含定位当前播放歌曲按钮 playingDailySongIndex", homeCode.contains("playingDailySongIndex"))

        val npCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/NowPlayingSheet.kt").readModuleSourceText(Charsets.UTF_8)
        val bgEngineCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/NowPlayingAmbientBackgroundEngine.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("播放页封面虚化应回退原版设计并移除过度模糊的 SoftCoverDiffusionBlurTransformation", npCode.contains("SoftCoverDiffusionBlurTransformation") || bgEngineCode.contains("SoftCoverDiffusionBlurTransformation"))
        assertTrue("播放页封面虚化应统一使用 .size(400, 400) 彻底修复切歌后 24x24 缓存未命中变糊 BUG", bgEngineCode.contains(".size(400, 400)"))
        assertTrue("律动光晕应读取实时音频遥测 AudioRhythmTelemetry", bgEngineCode.contains("AudioRhythmTelemetry"))
        assertTrue("流体极光/律动光晕/暗夜星尘应使用 playMomentum 实现播放与暂停间的连续平滑过渡", bgEngineCode.contains("var playMomentum: Float"))
        assertTrue(
            "流体极光应采用「2 主 1 辅」3 气团液态丝绸物理与硬件降采样 AGSL 融合引擎（含质心防偏角、Softmax 连续力场、π对称角度与 Quintic C2 噪声）",
            bgEngineCode.contains("const val AURORA_ORB_COUNT = 3") &&
                bgEngineCode.contains("class FluidSilkAgslRendererApi33") &&
                bgEngineCode.contains("float dAll = smin(d01, d2, kMerge);") &&
                bgEngineCode.contains("val centroidFx = (0.50f - centroidX)") &&
                bgEngineCode.contains("val piSymDelta =") &&
                bgEngineCode.contains("f * 6.0 - 15.0") &&
                !bgEngineCode.contains("activeMergePair") &&
                bgEngineCode.contains("val atL = fluidLiveLabs[15]")
        )

        val audioDialogCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/AudioEffectDialog.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("参量均衡记忆槽应提供删除/重置功能 deleteCustomPeqSlot 與 clearAllCustomPeqSlots", audioDialogCode.contains("deleteCustomPeqSlot(") && audioDialogCode.contains("clearAllCustomPeqSlots()"))

        val focusPodCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/FocusPodBottomSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("心流舱竖屏抽屉不应硬编码 fillMaxHeight(0.86f) 造成底部大片空白", focusPodCode.contains("fillMaxHeight(0.86f)"))
        assertTrue("心流舱竖屏抽屉应使用 wrapContentHeight 自适应包裹内容", focusPodCode.contains("wrapContentHeight().heightIn(max = 680.dp)"))

        // 4. 验证项目结构模块化拆分文件均已就绪
        val modularFiles = listOf(
            "app/src/main/java/com/concept/music/service/ConceptMasteringAudioProcessor.kt",
            "app/src/main/java/com/concept/music/ui/components/NowPlayingTurntableAndCover.kt",
            "app/src/main/java/com/concept/music/ui/components/NowPlayingCanvasControls.kt",
            "app/src/main/java/com/concept/music/ui/components/NowPlayingDedicatedLyricPage.kt",
            "app/src/main/java/com/concept/music/ui/components/LyricInterludeDots.kt",
            "app/src/main/java/com/concept/music/ui/components/NowPlayingAmbientBackgroundEngine.kt",
            "app/src/main/java/com/concept/music/ui/components/PlayQueueBottomSheet.kt",
            "app/src/main/java/com/concept/music/ui/settings/SettingsDownloadAndPermissions.kt",
            "app/src/main/java/com/concept/music/ui/settings/SettingsChangelogAndAbout.kt",
            "app/src/main/java/com/concept/music/ui/home/RankAndNewSongScreens.kt"
        )
        modularFiles.forEach { rel ->
            assertTrue("模块化拆分文件 $rel 应存在", java.io.File(projectRoot, rel).exists())
        }
    }

    @Test
    fun `v1_3_2收藏歌单列表精简与分类切换弹性虚化动效及全量更新日志和极速检查更新验证`() {
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else dir.parentFile
        }

        // 1. 验证「我的」页收藏歌单列表项与网格项已移除多余的「已收藏」按钮
        val playlistListItemCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/PlaylistListItem.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("PlaylistListItem 不应再渲染『已收藏』按钮", playlistListItemCode.contains("text = \"已收藏\""))

        val playlistGridItemCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/PlaylistGridItem.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("PlaylistGridItem 不应再渲染取消收藏悬浮按钮", playlistGridItemCode.contains("contentDescription = \"取消收藏\""))

        // 2. 验证「我的」页资产列表恢复 LazyColumn 顶级 itemsIndexed 真懒加载、移出组合期同步磁盘读并保留 L2 横滑与切页动效
        val libScreenCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/library/LibraryScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("LibraryScreen 资产列表应拆回 LazyColumn 顶级 itemsIndexed 真懒加载", libScreenCode.contains("itemsIndexed("))
        assertFalse("LibraryScreen 不应再将全量资产列表塞进单个非惰性 lib_asset_content_stage item", libScreenCode.contains("lib_asset_content_stage"))
        assertTrue("LibraryScreen 资产分类切换应接入 L2 categoryL2SwipeHost 与 rememberCategorySwitchGraphicModifier", libScreenCode.contains(".categoryL2SwipeHost(") && libScreenCode.contains("rememberCategorySwitchGraphicModifier(selectedIndex = selectedTab)"))
        assertFalse("LibraryScreen 组合期不应再同步调用 VipManager.history.get 或 listenStats.getTotalPlayCount", libScreenCode.contains("VipManager.history.get(") || libScreenCode.contains("VipManager.listenStats.getTotalPlayCount("))

        val plDetailCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/library/PlaylistDetailScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("PlaylistDetailScreen 切换排序标题时下方曲目列表应挂载 rememberCategorySwitchGraphicModifier(sortMode.ordinal)", plDetailCode.contains("rememberCategorySwitchGraphicModifier(sortMode.ordinal)"))
        assertFalse("PlaylistDetailScreen 排序标题栏不应带有 horizontalCategorySwipe 左右滑动切换功能", plDetailCode.contains(".horizontalCategorySwipe("))

        // 3. 验证全版本更新日志防覆盖归档机制（完整包含 v1.3.0 ~ v1.8.2 等全部 30 个版本且未来新版本自动前置不覆盖）
        val changelogHistory = com.concept.music.ui.settings.PROJECT_CHANGELOG_HISTORY
        assertEquals(listOf("v1.8.2", "v1.8.1", "v1.8.0", "v1.7.0", "v1.6.3", "v1.6.2", "v1.6.1", "v1.6.0", "v1.5.6", "v1.5.5", "v1.5.4", "v1.5.3", "v1.5.2", "v1.5.1", "v1.5.0", "v1.4.2", "v1.4.1", "v1.4.0", "v1.3.6", "v1.3.5", "v1.3.4", "v1.3.3", "v1.3.2", "v1.3.1", "v1.3.0", "v1.2.0", "v1.1.0", "v1.0.2", "v1.0.1", "v1.0.0"), changelogHistory.map { it.version })
        val futureResolved = com.concept.music.ui.settings.resolveChangelogHistory(
            com.concept.music.ui.components.AppVersionInfo(rawVersionName = "1.9.0", versionCode = 32L)
        )
        assertEquals("未来发布新版本时应自动前置追加而不覆盖 v1.8.2 或 v1.3.0", 31, futureResolved.size)
        assertEquals("v1.9.0", futureResolved[0].version)
        assertEquals("v1.8.2", futureResolved[1].version)
        assertTrue("v1.3.0 必须始终保留在历史更新日志中", futureResolved.any { it.version == "v1.3.0" })

        // 4. 验证检查更新多通道并发竞速且 HasUpdate 仅展示新版本号而不直接输出 Markdown 更新内容
        val settingsCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/settings/SettingsScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("checkGitHubLatestRelease 应采用 supervisorScope + Channel 多通道并发竞速", settingsCode.contains("supervisorScope") && settingsCode.contains("Channel<UpdateProbeOutcome>"))

        val aboutCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/settings/SettingsChangelogAndAbout.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("AboutAppSectionContent 在发现新版本时不应直接输出 updateState.releaseNotes Markdown 内容", aboutCode.contains("text = updateState.releaseNotes"))

        val markdownReleaseJson = "{\"tag_name\":\"v1.3.3\",\"name\":\"BreezeMusic v1.3.3\",\"draft\":false,\"body\":\"## Markdown Heading\\n- item 1\",\"html_url\":\"https://github.com/reneryi7/BreezeMusic-Android/releases/tag/v1.3.3\"}"
        val updateRes = com.concept.music.ui.settings.resolveUpdateCheckFromApiOrRedirect(
            localVersionName = "1.3.2",
            apiHttpCode = 200,
            apiBodyJson = markdownReleaseJson
        )
        assertTrue(updateRes is com.concept.music.ui.settings.UpdateCheckResult.HasUpdate)
        val hasUpd = updateRes as com.concept.music.ui.settings.UpdateCheckResult.HasUpdate
        assertEquals("v1.3.3", hasUpd.latestVersion)
        assertEquals("检查更新结果不再携带与输出 Markdown 更新内容", "", hasUpd.releaseNotes)
    }

    @Test
    fun `播放页多歌手弹窗防重复弹出与蓝牙耳机延迟大范围校准验证`() {
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else dir.parentFile
        }

        // 1. 验证 IsolatedNowPlayingHost 不再丢弃选中的单歌手参数重复传回原始 currentSong，且打通 onOpenSingleArtist 直达路径
        val mainCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/MainActivity.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse(
            "IsolatedNowPlayingHost 严禁硬传 currentSong 导致多歌手弹窗二次弹出",
            mainCode.contains("onOpenArtist = { onOpenArtist(currentSong) }")
        )
        assertTrue(
            "IsolatedNowPlayingHost 应透传 selectedSong 给 onOpenArtist",
            mainCode.contains("onOpenArtist = { selectedSong -> onOpenArtist(selectedSong) }")
        )
        assertTrue(
            "MainActivity 应向 IsolatedNowPlayingHost 注入直达单歌手跳转回调 onOpenSingleArtist",
            mainCode.contains("onOpenSingleArtist = navigateToSingleArtist")
        )

        val npCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/NowPlayingSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "NowPlayingSheet 多歌手弹窗选中后应优先直走 onOpenSingleArtist 彻底绕过二次拆分",
            npCode.contains("onOpenSingleArtist(chosenName, resolvedId)")
        )
        assertTrue(
            "NowPlayingSheet 切歌时应自动复位 showArtistPickerDialog = false",
            npCode.contains("LaunchedEffect(song.id)") && npCode.contains("showArtistPickerDialog = false")
        )

        // 2. 验证蓝牙耳机延迟补偿与总生效偏移上下限均已放宽至 ±5000ms / ±10000ms
        assertEquals(-5_000L, com.concept.music.ui.viewmodel.BLUETOOTH_LYRIC_OFFSET_MIN_MS)
        assertEquals(5_000L, com.concept.music.ui.viewmodel.BLUETOOTH_LYRIC_OFFSET_MAX_MS)
        assertEquals(-10_000L, com.concept.music.ui.viewmodel.EFFECTIVE_LYRIC_OFFSET_MIN_MS)
        assertEquals(10_000L, com.concept.music.ui.viewmodel.EFFECTIVE_LYRIC_OFFSET_MAX_MS)

        val highDelayBtState = PlayerUiState(
            lyricOffsetMs = -3_500L,
            bluetoothLyricOffsetEnabled = true,
            bluetoothLyricOffsetMs = -4_800L,
            isBluetoothAudioConnected = true
        )
        assertEquals("蓝牙大延迟与手动偏移叠加应支持到 -8300ms 而不被旧 ±6000ms 截断", -8_300L, highDelayBtState.effectiveLyricOffsetMs)

        val extremePositiveState = PlayerUiState(
            lyricOffsetMs = 7_500L,
            bluetoothLyricOffsetEnabled = true,
            bluetoothLyricOffsetMs = 4_500L,
            isBluetoothAudioConnected = true
        )
        assertEquals("超出 ±10000ms 总上限时应安全钳制在 +10000ms", 10_000L, extremePositiveState.effectiveLyricOffsetMs)

        // 3. 验证蓝牙耳机设置 UI 已放宽至共享常量并支持手动精确输入弹窗
        val settingsCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/settings/SettingsScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("蓝牙耳机滑块不应再硬编码收窄为 -600f..600f", settingsCode.contains("valueRange = -600f..600f"))
        assertTrue("蓝牙耳机设置页应接入统一上限与精确手动输入弹窗", settingsCode.contains("BLUETOOTH_LYRIC_OFFSET_MAX_MS") && settingsCode.contains("LyricOffsetCustomInputDialog"))
    }

    @Test
    fun `底栏发现与我的同平面水平滑轨与无窗口扩散回归验证`() {
        val fullW = 1080f

        // 1. 静止在「发现」页 (progress = 0f)：发现居中满幅，我的严格位于右侧屏外 (+fullW)
        val discoverAt0 = com.concept.music.ui.navigation.computeMainTabLayerTransform(0, 0f, fullW, selectedTab = 0)
        val libraryAt0 = com.concept.music.ui.navigation.computeMainTabLayerTransform(1, 0f, fullW, selectedTab = 0)
        assertEquals(0f, discoverAt0.translationX, 0.01f)
        assertEquals(1f, discoverAt0.scale, 0.001f)
        assertEquals(1f, discoverAt0.alpha, 0.001f)
        assertEquals(1f, discoverAt0.zIndex, 0.001f)
        assertEquals(fullW, libraryAt0.translationX, 0.01f)
        assertEquals(0.965f, libraryAt0.scale, 0.001f)
        assertEquals(0f, libraryAt0.alpha, 0.001f)
        assertEquals(0f, libraryAt0.zIndex, 0.001f)

        // 2. 切换中点 (progress = 0.5f)：两页严格维持 100% 满屏宽水平间距 (Library.x - Discover.x == fullW)
        val discoverMid = com.concept.music.ui.navigation.computeMainTabLayerTransform(0, 0.5f, fullW, selectedTab = 1)
        val libraryMid = com.concept.music.ui.navigation.computeMainTabLayerTransform(1, 0.5f, fullW, selectedTab = 1)
        assertEquals(-540f, discoverMid.translationX, 0.01f)
        assertEquals(540f, libraryMid.translationX, 0.01f)
        assertEquals(fullW, libraryMid.translationX - discoverMid.translationX, 0.01f)
        assertTrue("中点缩放应保持在微景深区间而非从 0 扩散", libraryMid.scale in 0.965f..1f)
        assertTrue("中点透明度应饱满清晰", libraryMid.alpha >= 0.70f)

        // 3. 静止在「我的」页 (progress = 1f) 及欠阻尼弹簧微过冲 (progress = 1.015f / -0.015f)
        val discoverAt1 = com.concept.music.ui.navigation.computeMainTabLayerTransform(0, 1f, fullW, selectedTab = 1)
        val libraryAt1 = com.concept.music.ui.navigation.computeMainTabLayerTransform(1, 1f, fullW, selectedTab = 1)
        assertEquals(-fullW, discoverAt1.translationX, 0.01f)
        assertEquals(0f, libraryAt1.translationX, 0.01f)
        assertEquals(1f, libraryAt1.scale, 0.001f)
        assertEquals(1f, libraryAt1.alpha, 0.001f)
        assertEquals(1f, libraryAt1.zIndex, 0.001f)

        val libraryOvershoot = com.concept.music.ui.navigation.computeMainTabLayerTransform(1, 1.015f, fullW, selectedTab = 1)
        assertTrue("欠阻尼过冲时缩放必须合法钳制", libraryOvershoot.scale in 0.965f..1f)
        assertTrue("欠阻尼过冲时透明度必须合法钳制", libraryOvershoot.alpha in 0f..1f)

        // 4. 挂载生命周期不变量：静止仅挂载激活页；切换第 0 帧及弹簧穿越目标值期间两页共存，防闪烁与提前卸载
        assertTrue(com.concept.music.ui.navigation.shouldRenderMainTab(0, selectedTab = 0, progress = 0f, isAnimating = false))
        assertFalse(com.concept.music.ui.navigation.shouldRenderMainTab(1, selectedTab = 0, progress = 0f, isAnimating = false))
        assertTrue("切换第 0 帧即使协程尚未启动也必须立即挂载目标页", com.concept.music.ui.navigation.shouldRenderMainTab(0, selectedTab = 1, progress = 0f, isAnimating = false))
        assertTrue(com.concept.music.ui.navigation.shouldRenderMainTab(1, selectedTab = 1, progress = 0f, isAnimating = false))
        assertTrue("欠阻尼弹簧过冲穿越 1.0f 瞬间若仍在动画中不应提前卸载旧页", com.concept.music.ui.navigation.shouldRenderMainTab(0, selectedTab = 1, progress = 1f, isAnimating = true))
        assertFalse("动画彻底结束并停稳在 1.0f 后应卸载非激活页释放开销", com.concept.music.ui.navigation.shouldRenderMainTab(0, selectedTab = 1, progress = 1f, isAnimating = false))
        assertTrue("首次访问后 hasVisited=true 的非激活主 Tab 应保活驻留，避免切回发现/我的从零全树重建", com.concept.music.ui.navigation.shouldRenderMainTab(0, selectedTab = 1, progress = 1f, isAnimating = false, hasVisited = true))
        assertTrue("首次访问过「我的」后切回「发现」应保活驻留", com.concept.music.ui.navigation.shouldRenderMainTab(1, selectedTab = 0, progress = 0f, isAnimating = false, hasVisited = true))

        // 5. 逻辑路由映射：手机/平板竖屏按 Tab 映射，平板横屏双栏平铺恒归并至 Discover，二级路由原样透传
        assertEquals(
            com.concept.music.ui.navigation.Screen.Discover.route,
            com.concept.music.ui.navigation.resolveEffectiveMainRoute(
                com.concept.music.ui.navigation.Screen.Discover.route,
                selectedMainTab = 0,
                navMode = com.concept.music.ui.theme.ConceptNavigationMode.BOTTOM_BAR
            )
        )
        assertEquals(
            com.concept.music.ui.navigation.Screen.Library.route,
            com.concept.music.ui.navigation.resolveEffectiveMainRoute(
                com.concept.music.ui.navigation.Screen.Discover.route,
                selectedMainTab = 1,
                navMode = com.concept.music.ui.theme.ConceptNavigationMode.BOTTOM_BAR
            )
        )
        assertEquals(
            com.concept.music.ui.navigation.Screen.Discover.route,
            com.concept.music.ui.navigation.resolveEffectiveMainRoute(
                com.concept.music.ui.navigation.Screen.Discover.route,
                selectedMainTab = 1,
                navMode = com.concept.music.ui.theme.ConceptNavigationMode.DUAL_PANE_HOME
            )
        )
        assertEquals(
            "playlist_detail/like",
            com.concept.music.ui.navigation.resolveEffectiveMainRoute(
                "playlist_detail/like",
                selectedMainTab = 1,
                navMode = com.concept.music.ui.theme.ConceptNavigationMode.BOTTOM_BAR
            )
        )

        // 6. 源码架构契约：底栏主 Tab 彻底隔离 NavHost saveState/restoreState 竞态，NavHost 显式 TopStart 对齐，滑轨显式传入亚像素收敛阈值
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else dir.parentFile
        }
        val scaffoldCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/navigation/MainAppScaffold.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("NavHost 应显式设置 contentAlignment = Alignment.TopStart 规避 2.7.7 默认 Center 扩散", scaffoldCode.contains("contentAlignment = Alignment.TopStart"))
        assertTrue("主页面切换应由 MainHomeTabsStage 承接并通过 SaveableStateHolder 保留滚动状态", scaffoldCode.contains("MainHomeTabsStage(") && scaffoldCode.contains("rememberSaveableStateHolder()"))
        assertTrue("主页面滑轨应显式传入 MAIN_TAB_PROGRESS_VISIBILITY_THRESHOLD 消除归一化弹簧末端跳变", scaffoldCode.contains("visibilityThreshold = MAIN_TAB_PROGRESS_VISIBILITY_THRESHOLD"))
        assertFalse("底栏切换不应再经由 NavHost popUpTo+saveState+restoreState 触发 b/550924680 竞态", scaffoldCode.contains("saveState = true") || scaffoldCode.contains("restoreState = true"))

        // 7. 真实 Compose FloatSpringSpec 物理轨迹验证：零过冲单调推进 + 1080p/2K 屏末端残差 < 0.5px（无硬跳变）+ 速度联动虚化起止归零
        val tabSpring = androidx.compose.animation.core.FloatSpringSpec(
            dampingRatio = com.concept.music.ui.theme.ConceptMotion.COPLANAR_TAB_DAMPING,
            stiffness = com.concept.music.ui.theme.ConceptMotion.COPLANAR_TAB_STIFFNESS,
            visibilityThreshold = com.concept.music.ui.navigation.MAIN_TAB_PROGRESS_VISIBILITY_THRESHOLD
        )
        val durNanos = tabSpring.getDurationNanos(0f, 1f, 0f)
        assertTrue("弹簧时长应处于高帧柔润区间 (350ms..820ms): ${durNanos / 1_000_000L}ms", durNanos in 350_000_000L..820_000_000L)
        var prevVal = -1f
        val stepNanos = 8_333_333L // 120Hz 帧间隔
        var t = 0L
        while (t <= durNanos) {
            val v = tabSpring.getValueFromNanos(t, 0f, 1f, 0f)
            assertTrue("临界阻尼弹簧应严格单调递增不回弹: prev=$prevVal, cur=$v at ${t / 1_000_000L}ms", v >= prevVal - 1e-5f)
            assertTrue("临界阻尼弹簧不得过冲越界露缝: cur=$v at ${t / 1_000_000L}ms", v <= 1.0001f)
            prevVal = v
            t += stepNanos
        }
        val finalVal = tabSpring.getValueFromNanos(durNanos, 0f, 1f, 0f)
        val snapPx1080 = kotlin.math.abs(1f - finalVal) * 1080f
        val snapPx1440 = kotlin.math.abs(1f - finalVal) * 1440f
        assertTrue("1080p 屏末端归位误差必须小于 0.5px，实际=$snapPx1080", snapPx1080 < 0.5f)
        assertTrue("2K 屏末端归位误差必须小于 0.5px，实际=$snapPx1440", snapPx1440 < 0.5f)

        // 反向切换 (1f -> 0f) 同样严格单调无过冲
        val revDurNanos = tabSpring.getDurationNanos(1f, 0f, 0f)
        val revFinalVal = tabSpring.getValueFromNanos(revDurNanos, 1f, 0f, 0f)
        assertTrue("反向切换 2K 屏末端归位误差必须小于 0.5px", kotlin.math.abs(revFinalVal) * 1440f < 0.5f)

        // 方案 1A 纯净锐利转场：主 Tab 切换已彻底移除速度联动方向虚化
        assertFalse("MainAppScaffold 不应再保留 computeMainTabMotionBlurPx", scaffoldCode.contains("computeMainTabMotionBlurPx"))
        assertFalse("MainAppScaffold 不应再调用 applyDirectionalMotionBlur", scaffoldCode.contains("applyDirectionalMotionBlur("))
    }

    @Test
    fun `二级详情页进入播放页侧边返回优先级、全局浮层遮挡门控与防连弹回归验证`() {
        // 1. 验证全局浮层遮挡门控真值覆盖：无浮层为 false，任意一项浮层激活即为 true
        assertFalse(
            com.concept.music.ui.navigation.hasBlockingGlobalOverlayForNavContent(
                showNowPlaying = false,
                hasCurrentSong = true,
                showCommentsScreen = false,
                showViperEffectOverlay = false,
                hasActiveResourceComment = false,
                showGlobalQueueSheet = false,
                hasActionSheetSong = false,
                hasSongToAddToPlaylist = false,
                showCreatePlaylistFromGlobal = false,
                hasDetailSheetSong = false,
                hasSongToDownload = false,
                hasSongToShare = false,
                hasPlaylistToShare = false,
                hasDetectedSharedTarget = false,
                hasMultiArtistPickerSong = false,
                hasGlobalPlaylistSortSheet = false
            )
        )
        assertFalse(
            "showNowPlaying=true 但无当前曲目时不应误封锁 NavHost 返回",
            com.concept.music.ui.navigation.hasBlockingGlobalOverlayForNavContent(
                showNowPlaying = true,
                hasCurrentSong = false,
                showCommentsScreen = false,
                showViperEffectOverlay = false,
                hasActiveResourceComment = false,
                showGlobalQueueSheet = false,
                hasActionSheetSong = false,
                hasSongToAddToPlaylist = false,
                showCreatePlaylistFromGlobal = false,
                hasDetailSheetSong = false,
                hasSongToDownload = false,
                hasSongToShare = false,
                hasPlaylistToShare = false,
                hasDetectedSharedTarget = false,
                hasMultiArtistPickerSong = false,
                hasGlobalPlaylistSortSheet = false
            )
        )
        assertTrue(
            "全屏播放页打开时必须封锁 NavHost 内部局部 BackHandler",
            com.concept.music.ui.navigation.hasBlockingGlobalOverlayForNavContent(
                showNowPlaying = true,
                hasCurrentSong = true,
                showCommentsScreen = false,
                showViperEffectOverlay = false,
                hasActiveResourceComment = false,
                showGlobalQueueSheet = false,
                hasActionSheetSong = false,
                hasSongToAddToPlaylist = false,
                showCreatePlaylistFromGlobal = false,
                hasDetailSheetSong = false,
                hasSongToDownload = false,
                hasSongToShare = false,
                hasPlaylistToShare = false,
                hasDetectedSharedTarget = false,
                hasMultiArtistPickerSong = false,
                hasGlobalPlaylistSortSheet = false
            )
        )
        assertTrue(
            "全局歌曲菜单打开时必须封锁底层页局部 BackHandler",
            com.concept.music.ui.navigation.hasBlockingGlobalOverlayForNavContent(
                showNowPlaying = false,
                hasCurrentSong = true,
                showCommentsScreen = false,
                showViperEffectOverlay = false,
                hasActiveResourceComment = false,
                showGlobalQueueSheet = false,
                hasActionSheetSong = true,
                hasSongToAddToPlaylist = false,
                showCreatePlaylistFromGlobal = false,
                hasDetailSheetSong = false,
                hasSongToDownload = false,
                hasSongToShare = false,
                hasPlaylistToShare = false,
                hasDetectedSharedTarget = false,
                hasMultiArtistPickerSong = false,
                hasGlobalPlaylistSortSheet = false
            )
        )

        // 2. 验证常驻根级播放页 BackHandler 使能门控：无更上层弹窗时启用，存在评论/音效/歌单排序等上层浮层时让位
        assertTrue(
            com.concept.music.ui.navigation.shouldEnableHoistedNowPlayingBack(
                showNowPlaying = true,
                hasCurrentSong = true,
                showCommentsScreen = false,
                showViperEffectOverlay = false,
                hasActiveResourceComment = false,
                hasActionSheetSong = false,
                hasSongToAddToPlaylist = false,
                showCreatePlaylistFromGlobal = false,
                hasDetailSheetSong = false,
                hasSongToDownload = false,
                hasSongToShare = false,
                hasPlaylistToShare = false,
                hasDetectedSharedTarget = false,
                hasMultiArtistPickerSong = false,
                hasGlobalPlaylistSortSheet = false
            )
        )
        assertFalse(
            "存在评论浮层时常驻播放页 BackHandler 应让位",
            com.concept.music.ui.navigation.shouldEnableHoistedNowPlayingBack(
                showNowPlaying = true,
                hasCurrentSong = true,
                showCommentsScreen = true,
                showViperEffectOverlay = false,
                hasActiveResourceComment = false,
                hasActionSheetSong = false,
                hasSongToAddToPlaylist = false,
                showCreatePlaylistFromGlobal = false,
                hasDetailSheetSong = false,
                hasSongToDownload = false,
                hasSongToShare = false,
                hasPlaylistToShare = false,
                hasDetectedSharedTarget = false,
                hasMultiArtistPickerSong = false,
                hasGlobalPlaylistSortSheet = false
            )
        )
        assertFalse(
            "存在全局歌单排序抽屉时常驻播放页 BackHandler 应让位",
            com.concept.music.ui.navigation.shouldEnableHoistedNowPlayingBack(
                showNowPlaying = true,
                hasCurrentSong = true,
                showCommentsScreen = false,
                showViperEffectOverlay = false,
                hasActiveResourceComment = false,
                hasActionSheetSong = false,
                hasSongToAddToPlaylist = false,
                showCreatePlaylistFromGlobal = false,
                hasDetailSheetSong = false,
                hasSongToDownload = false,
                hasSongToShare = false,
                hasPlaylistToShare = false,
                hasDetectedSharedTarget = false,
                hasMultiArtistPickerSong = false,
                hasGlobalPlaylistSortSheet = true
            )
        )

        // 3. 验证同路由回播放页严格绑定 entryId 且受全局浮层门控（下钻专辑页时自动失效）
        assertTrue(
            com.concept.music.ui.navigation.shouldEnableSameRouteReopenBack(
                reopenEntryId = "artist_entry_1",
                currentEntryId = "artist_entry_1",
                hasBlockingGlobalOverlay = false
            )
        )
        assertFalse(
            "从同路由歌手页下钻进入专辑页后不得误触同路由回播放页",
            com.concept.music.ui.navigation.shouldEnableSameRouteReopenBack(
                reopenEntryId = "artist_entry_1",
                currentEntryId = "album_entry_2",
                hasBlockingGlobalOverlay = false
            )
        )
        assertFalse(
            "全局浮层覆盖在同路由详情页上方时应先关闭全局浮层",
            com.concept.music.ui.navigation.shouldEnableSameRouteReopenBack(
                reopenEntryId = "artist_entry_1",
                currentEntryId = "artist_entry_1",
                hasBlockingGlobalOverlay = true
            )
        )

        // 4. 验证 MainOverlayStateHolder.dismissTransientGlobalOverlays 彻底清理全部临时浮层与恢复标记
        val holder = com.concept.music.ui.navigation.MainOverlayStateHolder()
        holder.showCommentsScreenState.value = true
        holder.showViperEffectOverlayState.value = true
        holder.showGlobalQueueSheetState.value = true
        holder.showCreatePlaylistFromGlobalState.value = true
        holder.globalPlaylistSortIsCreatedByMeState.value = true
        holder.reopenNowPlayingAtBackStackIdState.value = "entry_prev"
        holder.reopenNowPlayingSameRouteEntryIdState.value = "entry_same"
        holder.dismissTransientGlobalOverlays(clearReopenMarks = true)
        assertFalse(holder.showCommentsScreenState.value)
        assertFalse(holder.showViperEffectOverlayState.value)
        assertFalse(holder.showGlobalQueueSheetState.value)
        assertFalse(holder.showCreatePlaylistFromGlobalState.value)
        assertNull(holder.globalPlaylistSortIsCreatedByMeState.value)
        assertNull(holder.reopenNowPlayingAtBackStackIdState.value)
        assertNull(holder.reopenNowPlayingSameRouteEntryIdState.value)

        // 5. 源码架构契约：彻底消除 Scaffold SubcomposeLayout 导致的 NavHost 晚注册问题并验证全链路门控
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }
        val scaffoldCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/navigation/MainAppScaffold.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse(
            "MainAppScaffold 严禁使用带 SubcomposeLayout 的 Scaffold 包裹 NavHost，否则 NavHost BackHandler 会晚于 MainGlobalOverlaysHost 注册",
            Regex("""(?<![A-Za-z0-9_])Scaffold\s*\(""").containsMatchIn(scaffoldCode)
        )
        assertTrue(
            "MainAppScaffold 应通过 LocalGlobalOverlayCoversNavContent 包裹 NavHost 通知二级页让位",
            scaffoldCode.contains("LocalGlobalOverlayCoversNavContent provides isNavContentCoveredByGlobalOverlay")
        )
        val navHostIdx = scaffoldCode.indexOf("NavHost(")
        val overlaysHostIdx = scaffoldCode.indexOf("MainGlobalOverlaysHost(")
        assertTrue(
            "MainGlobalOverlaysHost 必须在 NavHost 之后组合以确保常驻返回拦截优先级严格高于 NavHost",
            navHostIdx in 1 until overlaysHostIdx
        )
        assertTrue(
            "MainAppScaffold 应使用基于 entryId 的 safePopForEntry 防止退场动画期双击顶栏返回连弹",
            scaffoldCode.contains("safePopForEntry(backStackEntry.id)") && scaffoldCode.contains("handleSubPageBackForEntry(backStackEntry.id)")
        )

        val overlaysCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/navigation/MainGlobalOverlaysHost.kt").readModuleSourceText(Charsets.UTF_8)
        val sameRouteBackIdx = overlaysCode.indexOf("shouldEnableSameRouteReopenBack(")
        val hoistedPlayerBackIdx = overlaysCode.indexOf("shouldEnableHoistedNowPlayingBack(")
        assertTrue(
            "同路由回播放页 BackHandler 应位于 MainGlobalOverlaysHost 内且在常驻播放页 BackHandler 之前",
            sameRouteBackIdx in 1 until hoistedPlayerBackIdx
        )
        assertTrue(
            "MainGlobalOverlaysHost 应保留 useHoistedBackHandler = true 兼容后台小组件返回栈修复",
            overlaysCode.contains("useHoistedBackHandler = true")
        )
        assertTrue(
            "资源评论浮层应缓存 lastResourceCommentTarget 保证退场动画完整播放",
            overlaysCode.contains("lastResourceCommentTarget")
        )

        val nowPlayingCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/NowPlayingSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "NowPlayingSheet.consumeInnerBackState 应经由 overlayState.requestDismissTopOverlay() 兜底覆盖更多设置/下载/歌词海报/音质/定时/倍速等页内弹窗",
            nowPlayingCode.contains("overlayState.requestDismissTopOverlay()") &&
                nowPlayingCode.contains("showMoreControlSheet ->") &&
                nowPlayingCode.contains("showDownloadDialog ->") &&
                nowPlayingCode.contains("showLyricPosterDialog ->")
        )

        val gatedFiles = listOf(
            "app/src/main/java/com/concept/music/ui/theme/MotionTokens.kt",
            "app/src/main/java/com/concept/music/ui/search/SearchScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/LocalAndCloudMusicScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/CloudDiskScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/PlaylistDetailScreen.kt",
            "app/src/main/java/com/concept/music/ui/settings/SettingsScreen.kt",
            "app/src/main/java/com/concept/music/ui/components/AudioEffectDialog.kt",
            "app/src/car/java/com/concept/music/ui/car/CarCockpitRoot.kt",
            "app/src/car/java/com/concept/music/ui/car/CarSourceGlassDrawer.kt",
            "app/src/car/java/com/concept/music/ui/car/CarDrawerItemComponents.kt"
        )
        gatedFiles.forEach { relPath ->
            val code = java.io.File(projectRoot, relPath).readModuleSourceText(Charsets.UTF_8)
            assertTrue(
                "$relPath 必须接入 LocalGlobalOverlayCoversNavContent 防止在全局浮层下方抢占返回事件",
                code.contains("LocalGlobalOverlayCoversNavContent")
            )
        }
    }

    @Test
    fun `全站临界阻尼零过冲轨迹与统一抽屉软影弹窗及L2分类隔离回归验证`() {
        val threshold = com.concept.music.ui.theme.ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        val stepNanos = 8_333_333L // 120Hz 帧步长

        data class SpringProfile(
            val name: String,
            val damping: Float,
            val stiffness: Float,
            val maxSpanPx: Float
        )

        val profiles = listOf(
            SpringProfile(
                name = "spatialSheetSpring",
                damping = com.concept.music.ui.theme.ConceptMotion.SPATIAL_SHEET_DAMPING,
                stiffness = com.concept.music.ui.theme.ConceptMotion.SPATIAL_SHEET_STIFFNESS,
                maxSpanPx = 2200f
            ),
            SpringProfile(
                name = "floatingPopupSpring",
                damping = com.concept.music.ui.theme.ConceptMotion.FLOATING_POPUP_DAMPING,
                stiffness = com.concept.music.ui.theme.ConceptMotion.FLOATING_POPUP_STIFFNESS,
                maxSpanPx = 1440f
            ),
            SpringProfile(
                name = "categoryContentSpring",
                damping = com.concept.music.ui.theme.ConceptMotion.CATEGORY_CONTENT_DAMPING,
                stiffness = com.concept.music.ui.theme.ConceptMotion.CATEGORY_CONTENT_STIFFNESS,
                maxSpanPx = 1440f
            ),
            SpringProfile(
                name = "spatialPageSpring",
                damping = com.concept.music.ui.theme.ConceptMotion.SPATIAL_PAGE_DAMPING,
                stiffness = com.concept.music.ui.theme.ConceptMotion.SPATIAL_PAGE_STIFFNESS,
                maxSpanPx = 1440f
            )
        )

        profiles.forEach { profile ->
            val spec = androidx.compose.animation.core.FloatSpringSpec(
                dampingRatio = profile.damping,
                stiffness = profile.stiffness,
                visibilityThreshold = threshold
            )
            val durNanos = spec.getDurationNanos(0f, 1f, 0f)
            assertTrue("${profile.name} 时长应处于高帧柔润区间 (180ms..850ms): ${durNanos / 1_000_000L}ms", durNanos in 180_000_000L..850_000_000L)
            var prev = -1f
            var t = 0L
            while (t <= durNanos) {
                val cur = spec.getValueFromNanos(t, 0f, 1f, 0f)
                assertTrue("${profile.name} 临界阻尼轨迹必须严格单调递增: prev=$prev cur=$cur", cur >= prev - 1e-5f)
                assertTrue("${profile.name} 临界阻尼轨迹不得过冲抖动: cur=$cur", cur <= 1.0001f)
                prev = cur
                t += stepNanos
            }
            val finalVal = spec.getValueFromNanos(durNanos, 0f, 1f, 0f)
            val residualPx = kotlin.math.abs(1f - finalVal) * profile.maxSpanPx
            assertTrue(
                "${profile.name} 在 ${profile.maxSpanPx}px 跨度下末帧残差必须 < 0.5px，实际=$residualPx",
                residualPx < 0.5f
            )
        }

        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else dir.parentFile
        }

        // 1. 零残留原生 M3 ModalBottomSheet（CarModeOverlays 与 PlaylistDetailScreen 已全量迁移）
        listOf(
            "app/src/main/java/com/concept/music/ui/components/CarModeOverlays.kt",
            "app/src/main/java/com/concept/music/ui/library/PlaylistDetailScreen.kt"
        ).forEach { relPath ->
            val code = java.io.File(projectRoot, relPath).readModuleSourceText(Charsets.UTF_8)
            assertFalse("$relPath 不应再残留原生 ModalBottomSheet(", code.contains("ModalBottomSheet("))
            assertTrue(
                "$relPath 应迁移至 ConceptAnimatedOverlaySheet / ConceptAdaptiveBottomSheetContainer",
                code.contains("ConceptAnimatedOverlaySheet(") || code.contains("ConceptAdaptiveBottomSheetContainer(")
            )
        }

        // 2. 统一软影锚点小弹窗容器 ConceptAnchoredPopup 验收（3 处核心小弹窗 + 4 处溢出菜单）
        val anchoredPopupCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/components/ConceptAnchoredPopup.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue("ConceptAnchoredPopup 应采用 ClipOp.Difference 镂空双层自绘软影", anchoredPopupCode.contains("ClipOp.Difference") && anchoredPopupCode.contains("conceptSoftPopupShadow("))
        assertTrue("ConceptAnchoredPopup 卡片应禁用硬件 shadowElevation 改由双层软影同步显现", anchoredPopupCode.contains("shadowElevation = 0.dp"))
        assertTrue("ConceptAnchoredPopup.kt 应提供 ConceptSoftFloatingVisibility 供底部悬浮条/回顶按钮复用", anchoredPopupCode.contains("fun ConceptSoftFloatingVisibility("))
        assertTrue("ConceptAnchoredPopup API <= 30 圆形柔影应改用 Brush.radialGradient 单次居中绘制避免硬环与下偏", anchoredPopupCode.contains("Brush.radialGradient(") && anchoredPopupCode.contains("drawCircle("))
        val floatingBtnCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/components/FloatingScrollToTopButton.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue("FloatingScrollToTopButton.kt 应提供统一 FloatingLocateCurrentSongButton 并居中对齐容器", floatingBtnCode.contains("fun FloatingLocateCurrentSongButton(") && floatingBtnCode.contains("contentAlignment = Alignment.Center"))
        listOf(
            "app/src/main/java/com/concept/music/ui/home/RankAndNewSongScreens.kt",
            "app/src/main/java/com/concept/music/ui/home/DailyRecommendScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/PlaylistDetailScreen.kt"
        ).forEach { relPath ->
            val code = java.io.File(projectRoot, relPath).readModuleSourceText(Charsets.UTF_8)
            assertTrue("$relPath 定位当前播放歌曲按钮应复用 FloatingLocateCurrentSongButton", code.contains("FloatingLocateCurrentSongButton("))
            assertFalse("$relPath 定位按钮不得再使用易在 API 30 产生八边形伪影的 .shadow(8.dp, CircleShape)", code.contains(".shadow(8.dp, CircleShape)"))
        }

        val popupAdopters = listOf(
            "app/src/main/java/com/concept/music/ui/home/DailyRecommendScreen.kt",
            "app/src/main/java/com/concept/music/ui/home/PersonalFmStageCard.kt",
            "app/src/main/java/com/concept/music/ui/library/PlaylistDetailHeaderAndHero.kt",
            "app/src/main/java/com/concept/music/ui/library/LocalMusicComponents.kt",
            "app/src/main/java/com/concept/music/ui/library/LibraryScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/ListenRankScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/LocalAndCloudMusicScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/CloudDiskComponents.kt"
        )
        popupAdopters.forEach { relPath ->
            val code = java.io.File(projectRoot, relPath).readModuleSourceText(Charsets.UTF_8)
            assertTrue("$relPath 应接入统一 ConceptAnchoredPopup", code.contains("ConceptAnchoredPopup("))
            assertFalse("$relPath 不应再保留露角原生 DropdownMenu(", code.contains("DropdownMenu("))
        }

        // 3. 四处曾误包整页/Tag栏的分类重灾页严格 L2 隔离验收
        listOf(
            "app/src/main/java/com/concept/music/ui/home/NewSongExpressScreen.kt",
            "app/src/main/java/com/concept/music/ui/home/RankAndNewSongScreens.kt",
            "app/src/main/java/com/concept/music/ui/home/RadioScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/ArtistDetailScreen.kt"
        ).forEach { relPath ->
            val code = java.io.File(projectRoot, relPath).readModuleSourceText(Charsets.UTF_8)
            assertTrue("$relPath 的 L2 分类内容区必须挂载 clipToBounds() 严格隔离", code.contains(".clipToBounds()"))
            assertFalse("$relPath 不得使用 applyDirectionalMotionBlur", code.contains("applyDirectionalMotionBlur("))
        }
        val artistComponentsCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/library/ArtistDetailComponents.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertFalse("ArtistDetailComponents 应清理旧死代码 tabAnimMod", artistComponentsCode.contains("tabAnimMod"))

        // 4. 锚点小弹窗灵动微弹弹簧 + 相位包络分类微虚化 + 新歌真惰性 + 电台零跳变折叠 + 底栏零震动契约验收
        val anchoredSpec = androidx.compose.animation.core.FloatSpringSpec(
            dampingRatio = com.concept.music.ui.theme.ConceptMotion.ANCHORED_POPUP_DAMPING,
            stiffness = com.concept.music.ui.theme.ConceptMotion.ANCHORED_POPUP_STIFFNESS,
            visibilityThreshold = threshold
        )
        val anchoredDurMs = anchoredSpec.getDurationNanos(0f, 1f, 0f) / 1_000_000L
        assertTrue("anchoredPopupSpring 时长应舒展灵动: ${anchoredDurMs}ms", anchoredDurMs in 260L..850L)
        var maxAnchoredVal = 0f
        var at = 0L
        val anchoredDurNanos = anchoredSpec.getDurationNanos(0f, 1f, 0f)
        while (at <= anchoredDurNanos) {
            val v = anchoredSpec.getValueFromNanos(at, 0f, 1f, 0f)
            if (v > maxAnchoredVal) maxAnchoredVal = v
            at += stepNanos
        }
        assertTrue("anchoredPopupSpring 应具备克制灵动微弹过冲 (1.02..1.08), 实际=$maxAnchoredVal", maxAnchoredVal in 1.02f..1.08f)

        // 相位包络微虚化在起点、落点前 15% 必须严格归零，中段轻柔不糊屏
        assertEquals(0f, com.concept.music.ui.theme.computeSoftCategoryBlurPx(0f, 3f), 0.001f)
        val midBlur = com.concept.music.ui.theme.computeSoftCategoryBlurPx(0.425f, 3f)
        assertTrue("分类切换中段应产生轻柔水平微虚化 (3..16px), 实际=$midBlur", midBlur in 3f..16f)
        assertEquals(0f, com.concept.music.ui.theme.computeSoftCategoryBlurPx(0.85f, 3f), 0.001f)
        assertEquals(0f, com.concept.music.ui.theme.computeSoftCategoryBlurPx(0.95f, 3f), 0.001f)

        val bottomNavCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/navigation/BottomNavBar.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertFalse("BottomNavBar 切换不应触发多余震动反馈", bottomNavCode.contains("performHapticFeedback"))

        val newSongCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/home/NewSongExpressScreen.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue("NewSongExpressScreen 应使用真惰性 itemsIndexed 渲染新歌行", newSongCode.contains("itemsIndexed("))
        assertFalse("NewSongExpressScreen 不应把单日全部歌曲塞进单个非惰性 ns_group_songs_ item", newSongCode.contains("ns_group_songs_"))
        assertFalse("NewSongExpressScreen 不应使用突兀的 animateItemPlacement 硬弹动画", newSongCode.contains("animateItemPlacement("))
        assertTrue(
            "NewSongExpressScreen 应使用新歌卷帘折叠修饰符、ExpressivePageEasing 与减弱动画降级契约",
            newSongCode.contains("newSongCollapsibleRow(") &&
                newSongCode.contains("computeCollapsibleRowProgress(") &&
                newSongCode.contains("ConceptMotion.ExpressivePageEasing") &&
                newSongCode.contains("ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD") &&
                newSongCode.contains("LocalReducedMotionEnabled")
        )

        val radioCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/home/RadioScreen.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "RadioScreen 应保留满屏宽 L2 categoryL2SwipeHost 与单树平滑卷帘折叠容器 RadioSmoothCollapsibleContainer",
            radioCode.contains("categoryL2SwipeHost(") &&
                radioCode.contains("rememberCategorySwitchGraphicModifier(") &&
                radioCode.contains("markL1BoundaryBottom()") &&
                radioCode.contains("RadioSmoothCollapsibleContainer(") &&
                radioCode.contains("radio_plaza_collapsible")
        )
        assertFalse(
            "RadioScreen 不得再把整个电台矩阵塞进非惰性 AnimatedContent 双树重绘导致掉帧",
            radioCode.contains("AnimatedContent(")
        )
        assertFalse(
            "RadioScreen 漫游列表标题不得使用突兀的 animateItemPlacement 硬弹动画",
            radioCode.contains("animateItemPlacement(")
        )
        assertTrue(
            "RadioScreen 电台矩阵必须在 .clipToBounds() 内侧为选中 1.02x 卡片保留四边充足安全缓冲",
            radioCode.contains(".clipToBounds()") &&
                radioCode.contains("start = 16.dp") &&
                radioCode.contains("end = 16.dp") &&
                radioCode.contains("top = 10.dp") &&
                radioCode.contains("bottom = 10.dp")
        )
    }

    @Test
    fun newSongExpressCollapsibleRowProgressContracts() {
        // 1. 端点零残差收敛（无论展开/收起、是否减弱动画、行索引大小）
        for (rowIdx in listOf(0, 1, 4, 8, 20)) {
            for (expanding in listOf(true, false)) {
                for (reduced in listOf(true, false)) {
                    assertEquals(
                        0f,
                        com.concept.music.ui.home.computeCollapsibleRowProgress(0f, rowIdx, expanding, reduced),
                        0.0001f
                    )
                    assertEquals(
                        1f,
                        com.concept.music.ui.home.computeCollapsibleRowProgress(1f, rowIdx, expanding, reduced),
                        0.0001f
                    )
                }
            }
        }

        // 2. 展开阶段自上而下克制微错峰且单调不减
        val expandRow0 = com.concept.music.ui.home.computeCollapsibleRowProgress(0.5f, 0, isExpanding = true, reducedMotion = false)
        val expandRow2 = com.concept.music.ui.home.computeCollapsibleRowProgress(0.5f, 2, isExpanding = true, reducedMotion = false)
        val expandRow5 = com.concept.music.ui.home.computeCollapsibleRowProgress(0.5f, 5, isExpanding = true, reducedMotion = false)
        assertEquals(0.5f, expandRow0, 0.0001f)
        assertTrue("展开阶段靠前行进度应略领先靠后行: r0=$expandRow0 r2=$expandRow2 r5=$expandRow5", expandRow0 > expandRow2 && expandRow2 > expandRow5 && expandRow5 > 0.35f)
        var prev = 0f
        for (step in 0..20) {
            val cur = com.concept.music.ui.home.computeCollapsibleRowProgress(step / 20f, 4, isExpanding = true, reducedMotion = false)
            assertTrue("展开进度必须单调递增: prev=$prev cur=$cur", cur >= prev)
            prev = cur
        }

        // 3. 收起阶段各行统一平滑上收，避免下方日期头出现抖动；减弱动画模式跳过错峰直通进度
        assertEquals(0.5f, com.concept.music.ui.home.computeCollapsibleRowProgress(0.5f, 5, isExpanding = false, reducedMotion = false), 0.0001f)
        assertEquals(0.5f, com.concept.music.ui.home.computeCollapsibleRowProgress(0.5f, 5, isExpanding = true, reducedMotion = true), 0.0001f)
    }

    @Test
    fun testPhone416_8DpAdaptiveDensityMappingAndTabletCarIsolation() {
        // 1. PGFM10 默认缩放 560dpi (density=3.5f, 1240px -> 354.3dp < 416.8dp) 精准映射至 416.8dp 基准
        val pgfmDefault = com.concept.music.ui.theme.computeAdaptivePhoneDensity(
            baseDensity = androidx.compose.ui.unit.Density(density = 3.5f, fontScale = 1.0f),
            shortSidePx = 1240,
            isPhoneFlavor = true
        )
        assertEquals(1240f / 416.8f, pgfmDefault.density, 0.001f)
        assertEquals(416.8f, 1240f / pgfmDefault.density, 0.05f)
        assertEquals(1.0f, pgfmDefault.fontScale, 0.001f)

        // 2. PGFM10 小一档 476dpi (density=2.975f, 1240px -> 416.81dp >= 416.8dp) 严格保持原生 1.0x 密度不变
        val pgfmSmall = com.concept.music.ui.theme.computeAdaptivePhoneDensity(
            baseDensity = androidx.compose.ui.unit.Density(density = 2.975f, fontScale = 1.0f),
            shortSidePx = 1240,
            isPhoneFlavor = true
        )
        assertEquals(2.975f, pgfmSmall.density, 0.0001f)
        assertEquals(1.0f, pgfmSmall.fontScale, 0.0001f)

        // 3. fontScale 温和钳制在 0.90f..1.15f
        val tinyFont = com.concept.music.ui.theme.computeAdaptivePhoneDensity(
            baseDensity = androidx.compose.ui.unit.Density(density = 2.975f, fontScale = 0.78f),
            shortSidePx = 1240,
            isPhoneFlavor = true
        )
        assertEquals(0.90f, tinyFont.fontScale, 0.0001f)
        val hugeFont = com.concept.music.ui.theme.computeAdaptivePhoneDensity(
            baseDensity = androidx.compose.ui.unit.Density(density = 3.5f, fontScale = 1.45f),
            shortSidePx = 1240,
            isPhoneFlavor = true
        )
        assertEquals(1.15f, hugeFont.fontScale, 0.0001f)

        // 4. 非手机变体（tablet / car）严格透传原始密度与 fontScale，零干扰
        val tabletBase = androidx.compose.ui.unit.Density(density = 2.5f, fontScale = 1.30f)
        val tabletOut = com.concept.music.ui.theme.computeAdaptivePhoneDensity(
            baseDensity = tabletBase,
            shortSidePx = 900,
            isPhoneFlavor = false
        )
        assertEquals(tabletBase, tabletOut)
    }

    @Test
    fun testFullNowPlayingKeepScreenOnTruthTableAndToggleNaming() {
        assertTrue(
            "播放页可见 + 开启常亮 + 播放中应保持屏幕常亮（覆盖封面页/歌词页/横屏页）",
            com.concept.music.ui.components.shouldKeepNowPlayingScreenOn(
                isVisibleOnScreen = true,
                lyricKeepScreenOn = true,
                isPlaying = true
            )
        )
        assertFalse(
            "暂停播放时应立即释放屏幕常亮",
            com.concept.music.ui.components.shouldKeepNowPlayingScreenOn(
                isVisibleOnScreen = true,
                lyricKeepScreenOn = true,
                isPlaying = false
            )
        )
        assertFalse(
            "打开评论/音效或退出播放页 (isVisibleOnScreen=false) 时应立即释放屏幕常亮",
            com.concept.music.ui.components.shouldKeepNowPlayingScreenOn(
                isVisibleOnScreen = false,
                lyricKeepScreenOn = true,
                isPlaying = true
            )
        )
        assertFalse(
            "页内打开蝰蛇音效弹窗时应立即释放屏幕常亮",
            com.concept.music.ui.components.shouldKeepNowPlayingScreenOn(
                isVisibleOnScreen = true,
                lyricKeepScreenOn = true,
                isPlaying = true,
                hasInnerAudioEffectOverlay = true
            )
        )
        assertFalse(
            "用户关闭常亮开关时不得保持常亮",
            com.concept.music.ui.components.shouldKeepNowPlayingScreenOn(
                isVisibleOnScreen = true,
                lyricKeepScreenOn = false,
                isPlaying = true
            )
        )

        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else dir.parentFile
        }
        val npCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/NowPlayingSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("NowPlayingSheet 应统一使用 shouldKeepNowPlayingScreenOn 控制全播放页常亮", npCode.contains("shouldKeepNowPlayingScreenOn("))
        val moreSheetCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/PlayerMoreControlSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("PlayerMoreControlSheet 应移除重复的『播放页屏幕常亮』开关并统一归口至歌词设置", moreSheetCode.contains("播放页屏幕常亮"))
        val lyricSheetCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/LyricSettingsSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("LyricSettingsSheet 应保留统一的『播放页屏幕常亮』开关", lyricSheetCode.contains("播放页屏幕常亮"))
        assertFalse("LyricSettingsSheet 不应再残留旧名称『歌词屏幕常亮』", lyricSheetCode.contains("歌词屏幕常亮"))
    }

    @Test
    fun testTopLayerErrorToastCopyrightWeakeningPersonalFmMenuAndLiveQueueSyncContracts() {
        // 1. 猜你喜欢三模式直选菜单选项完整校验
        val fmOptions = com.concept.music.ui.home.PERSONAL_FM_MODE_OPTIONS
        assertEquals(listOf(0, 1, 2), fmOptions.map { it.poolId })
        assertEquals(listOf("平衡", "熟悉", "尝鲜"), fmOptions.map { it.label })
        assertTrue("每个模式都应附带简洁易懂的一句话说明", fmOptions.all { it.description.isNotBlank() })

        // 2. 播放队列抽屉顶部序号/总数与拖拽/实时追加同源计算校验
        assertEquals("0/0", com.concept.music.ui.components.formatQueueCounterLabel(false, 0, 0, -1))
        assertEquals("1/20", com.concept.music.ui.components.formatQueueCounterLabel(false, 2, 20, 0))
        assertEquals("1/40", com.concept.music.ui.components.formatQueueCounterLabel(false, 2, 40, 0))
        assertEquals("3/5", com.concept.music.ui.components.formatQueueCounterLabel(true, 3, 40, 0))
        assertEquals("5/5", com.concept.music.ui.components.formatQueueCounterLabel(true, 8, 40, 0))

        // 拖拽当前播放曲目 (index=1 -> 4)：顶部序号实时跟随至 5/10
        val movedPlayingIdx = com.concept.music.ui.components.computeQueueEffectivePlayingIndex(
            queueSize = 10,
            currentIndex = 1,
            isReorderActive = true,
            dragStartIndex = 1,
            dragTargetIndex = 4
        )
        assertEquals(4, movedPlayingIdx)
        assertEquals("5/10", com.concept.music.ui.components.formatQueueCounterLabel(false, 0, 10, movedPlayingIdx))

        // 拖拽曲目跨过当前播放曲目 (index=0 -> 3, playing=2)：播放曲目实时左移至 index=1 (2/10)
        val shiftedPlayingIdx = com.concept.music.ui.components.computeQueueEffectivePlayingIndex(
            queueSize = 10,
            currentIndex = 2,
            isReorderActive = true,
            dragStartIndex = 0,
            dragTargetIndex = 3
        )
        assertEquals(1, shiftedPlayingIdx)

        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else dir.parentFile
        }

        // 3. 顶层 3 秒自动淡出轻提示条迁移与队列抽屉透传 isPersonalFm/queueSourceKey
        val scaffoldCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/navigation/MainAppScaffold.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("MainAppScaffold 不应再保留底部 dismissedPlayerError 错误提示条", scaffoldCode.contains("dismissedPlayerError"))
        assertTrue("MainAppScaffold 应将 syncOrAppendSourceQueue 与 personal_fm 源键接入各分页页", scaffoldCode.contains("syncOrAppendSourceQueue") && scaffoldCode.contains("queueSourceKey = \"personal_fm\""))

        val overlaysCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/navigation/MainGlobalOverlaysHost.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "MainGlobalOverlaysHost 应承载顶层 3 秒淡出错误提示条并调用 clearError()",
            overlaysCode.contains("IsolatedPlayerErrorToastHost") &&
                overlaysCode.contains("errorEventId") &&
                overlaysCode.contains("clearError()") &&
                overlaysCode.contains("3_000L") &&
                overlaysCode.contains(".zIndex(120f)")
        )
        assertTrue(
            "MainGlobalOverlaysHost 两处队列抽屉点歌均应透传 isPersonalFmQueue 与 activeQueueSourceKey",
            Regex("""isPersonalFm\s*=\s*playerUiState\.isPersonalFmQueue""").findAll(overlaysCode).count() >= 2 &&
                Regex("""queueSourceKey\s*=\s*playerUiState\.activeQueueSourceKey""").findAll(overlaysCode).count() >= 2
        )

        // 4. 无版权视觉弱化与「无版权」徽标校验
        val songRowCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/SongItemRow.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("SongItemRow 应对 copyrightUnavailable 做视觉弱化并显示无版权徽标", songRowCode.contains("song.copyrightUnavailable") && songRowCode.contains("无版权"))
        val queueSheetCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/PlayQueueBottomSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("PlayQueueBottomSheet 应对 copyrightUnavailable 做视觉弱化并显示无版权徽标", queueSheetCode.contains("item.copyrightUnavailable") && queueSheetCode.contains("无版权"))

        // 5. 猜你喜欢三模式直选菜单与防纵裁校验
        val fmCardCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/home/PersonalFmStageCard.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("PersonalFmStageCard 不应再盲点循环切换模式", fmCardCode.contains("(fmSongPoolId + 1) % 3"))
        assertTrue("PersonalFmStageCard 右侧列不应写死 .height(82.dp) 造成纵裁", fmCardCode.contains(".heightIn(min = 82.dp)"))

        // 6. 5 大分页/扩容页面均接入通用队列源追踪与实时追加
        listOf(
            "app/src/main/java/com/concept/music/ui/library/PlaylistDetailScreen.kt",
            "app/src/main/java/com/concept/music/ui/home/RankAndNewSongScreens.kt",
            "app/src/main/java/com/concept/music/ui/home/RadioScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/ArtistDetailScreen.kt",
            "app/src/main/java/com/concept/music/ui/home/HomeScreen.kt"
        ).forEach { relPath ->
            val code = java.io.File(projectRoot, relPath).readModuleSourceText(Charsets.UTF_8)
            assertTrue("$relPath 应提供 onSongClickWithSource 与 onSyncActiveQueue 实时追加活跃队列", code.contains("onSongClickWithSource") && code.contains("onSyncActiveQueue"))
        }
    }

    @Test
    fun testPersonalFmSheetHeaderRedesignAutoAppendToggleAndDirectPreferenceRouteContracts() {
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else dir.parentFile
        }

        // 1. PersonalFmStageCard 新增内联三模式弹性滑块与巧思自动续播微开关，严守无边框与无 Sync 图标约束
        val fmStageCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/home/PersonalFmStageCard.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "PersonalFmStageCard 应定义内联三模式滑块 PersonalFmInlineModeSelector 与自动续播微开关 PersonalFmAutoAppendMiniToggle",
            fmStageCode.contains("internal fun PersonalFmInlineModeSelector(") &&
                fmStageCode.contains("internal fun PersonalFmAutoAppendMiniToggle(")
        )
        assertTrue(
            "内联三模式滑块与微开关应接入 expressiveSpring、减弱动画与轻触觉反馈",
            fmStageCode.contains("ConceptMotion.expressiveSpring") &&
                fmStageCode.contains("LocalReducedMotionEnabled") &&
                fmStageCode.contains("HapticFeedbackType.TextHandleMove") &&
                fmStageCode.contains("Icons.Rounded.AllInclusive") &&
                fmStageCode.contains("\"自动续播\"")
        )
        assertFalse("PersonalFmStageCard 严禁使用 .border(", fmStageCode.contains(".border("))
        assertFalse("PersonalFmStageCard 严禁使用 BorderStroke", fmStageCode.contains("BorderStroke"))
        assertFalse("PersonalFmStageCard 严禁使用 FilterChip(", fmStageCode.contains("FilterChip("))
        assertFalse("PersonalFmStageCard 严禁使用 OutlinedButton(", fmStageCode.contains("OutlinedButton("))
        assertFalse("PersonalFmStageCard 严禁出现 Icons.Rounded.Sync", fmStageCode.contains("Icons.Rounded.Sync"))

        // 2. HomeScreen 猜你喜欢抽屉重设计：零二级小弹窗、无边框、接入内联滑块/微开关/偏好直达，切模式与换一批绝不打断播放
        val homeCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/home/HomeScreen.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertFalse("HomeScreen 严禁使用 .border(", homeCode.contains(".border("))
        assertFalse("HomeScreen 严禁使用 BorderStroke", homeCode.contains("BorderStroke"))
        assertFalse("HomeScreen 严禁使用 FilterChip(", homeCode.contains("FilterChip("))
        assertFalse("HomeScreen 严禁使用 OutlinedButton(", homeCode.contains("OutlinedButton("))
        assertFalse("HomeScreen 严禁出现 Icons.Rounded.Sync", homeCode.contains("Icons.Rounded.Sync"))
        assertFalse("HomeScreen 应移除导致切换模式/关续播暗中污染队列的 personal_fm 自动同步竞态", homeCode.contains("onSyncActiveQueue?.invoke(\"personal_fm\""))
        assertTrue(
            "HomeScreen 两处卡片切歌均应透传 autoAppendEnabled = personalFmAutoAppendEnabled",
            Regex("""skipToNextPersonalFm\s*\(\s*autoAppendEnabled\s*=\s*personalFmAutoAppendEnabled\s*\)""").findAll(homeCode).count() >= 2
        )
        val cardRefreshBlocks = Regex("""onRefreshNewBatch\s*=\s*\{[\s\S]*?viewModel\.refreshPersonalFm[\s\S]*?\}\s*\n\s*\}""")
            .findAll(homeCode)
            .map { it.value }
            .toList()
        assertTrue("HomeScreen 宽屏与单列两处猜你喜欢卡片均应定义 onRefreshNewBatch 刷新回调", cardRefreshBlocks.size >= 2)
        cardRefreshBlocks.forEach { block ->
            assertFalse("发现页猜你喜欢卡片点击刷新仅刷新曲池，绝不可调用 onPlayPersonalFm 自动起播", block.contains("onPlayPersonalFm("))
        }

        val fmSheetStart = homeCode.indexOf("if (showPersonalFmSheet && !isOverlayOpen)")
        val fmSheetEnd = homeCode.indexOf("if (quickFmStation != null && !isOverlayOpen)")
        assertTrue("应能在 HomeScreen 中定位猜你喜欢抽屉代码块", fmSheetStart > 0 && fmSheetEnd > fmSheetStart)
        val fmSheetCode = homeCode.substring(fmSheetStart, fmSheetEnd)
        assertTrue(
            "猜你喜欢抽屉应接入 PersonalFmInlineModeSelector、PersonalFmAutoAppendMiniToggle 与偏好快捷直达按钮",
            fmSheetCode.contains("PersonalFmInlineModeSelector(") &&
                fmSheetCode.contains("PersonalFmAutoAppendMiniToggle(") &&
                fmSheetCode.contains("onOpenRecommendationPreference()") &&
                fmSheetCode.contains("Icons.Rounded.Tune") &&
                fmSheetCode.contains("\"偏好\"") &&
                fmSheetCode.contains("\"全部播放\"") &&
                fmSheetCode.contains("\"换一批\"") &&
                fmSheetCode.contains("fontFeatureSettings = \"tnum\"")
        )
        assertFalse("猜你喜欢抽屉内严禁再嵌套 ConceptAnchoredPopup", fmSheetCode.contains("ConceptAnchoredPopup"))
        assertFalse("猜你喜欢抽屉内严禁使用原生 DropdownMenu", fmSheetCode.contains("DropdownMenu("))
        assertFalse("猜你喜欢抽屉内严禁使用原生 ModalBottomSheet", fmSheetCode.contains("ModalBottomSheet("))
        assertTrue(
            "猜你喜欢抽屉顶部手柄与流光头卡均应挂载 sheetVerticalDragGesture()",
            Regex("""\.sheetVerticalDragGesture\(\)""").findAll(fmSheetCode).count() >= 2
        )

        val modeSelectorIdx = fmSheetCode.indexOf("PersonalFmInlineModeSelector(")
        val modeHintIdx = fmSheetCode.indexOf("fmSheetModeHintTransition")
        assertTrue(modeSelectorIdx > 0 && modeHintIdx > modeSelectorIdx)
        val modeSelectorCallBlock = fmSheetCode.substring(modeSelectorIdx, modeHintIdx)
        assertTrue("抽屉内切换模式应调用 viewModel.switchPersonalFmPool", modeSelectorCallBlock.contains("viewModel.switchPersonalFmPool("))
        assertFalse("抽屉内切换模式仅刷新列表，绝不可调用 onPlayPersonalFm 打断当前播放", modeSelectorCallBlock.contains("onPlayPersonalFm("))

        // 3. MainAppScaffold 直达「设置 → 推荐偏好」路由、队尾续播接线与无参 "settings" 兼容校验
        val scaffoldCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/navigation/MainAppScaffold.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "MainAppScaffold 应绑定 onPersonalFmTailExhaustedRefill 并传递 contextAnchorSong",
            scaffoldCode.contains("onPersonalFmTailExhaustedRefill") &&
                scaffoldCode.contains("contextAnchorSong = currentQueue.lastOrNull()")
        )
        assertTrue(
            "MainAppScaffold 应派生 personalFmAutoAppendEnabled 并注入推荐偏好直达路由",
            scaffoldCode.contains("playerStateHolder.value.personalFmAutoAppendEnabled") &&
                scaffoldCode.contains("setPersonalFmAutoAppendEnabled(") &&
                scaffoldCode.contains("SettingsCategory.RECOMMENDATION_PREFERENCE.name") &&
                scaffoldCode.contains("settings?category={category}&direct={direct}") &&
                scaffoldCode.contains("navArgument(\"category\")") &&
                scaffoldCode.contains("navArgument(\"direct\")")
        )
        assertTrue(
            "MainAppScaffold 的 isSubDetail 与 showFloatingMiniBar 应使用 startsWith(\"settings\") 兼容带参路由",
            scaffoldCode.contains("currentRoute.startsWith(\"settings\")") &&
                scaffoldCode.contains("!currentRoute.startsWith(\"settings\")")
        )

        // 4. SettingsScreen 与 SettingsRecommendationPreferenceScreen 直达返回与「猜你喜欢播完自动续播」开关校验
        val settingsCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/settings/SettingsScreen.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "SettingsScreen 应支持 initialCategory 直达与 returnDirectlyFromInitialCategory 直接返回",
            settingsCode.contains("initialCategory: SettingsCategory? = null") &&
                settingsCode.contains("returnDirectlyFromInitialCategory: Boolean = false") &&
                settingsCode.contains("personalFmAutoAppendEnabled") &&
                settingsCode.contains("setPersonalFmAutoAppendEnabled(")
        )

        val recPrefCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/settings/SettingsRecommendationPreferenceScreen.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "推荐偏好设置页应提供「猜你喜欢播完自动续播」开关",
            recPrefCode.contains("autoAppendEnabled: Boolean = true") &&
                recPrefCode.contains("onSetAutoAppendEnabled: (Boolean) -> Unit = {}") &&
                recPrefCode.contains("title = \"猜你喜欢播完自动续播\"")
        )
        assertFalse("推荐偏好设置页严禁使用 .border(", recPrefCode.contains(".border("))
        assertFalse("推荐偏好设置页严禁使用 BorderStroke", recPrefCode.contains("BorderStroke"))
    }

    @Test
    fun testLyricSeekAccuracyCommentBadgeQueueHeaderFollowedArtistsAndNotificationPolish() {
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else dir.parentFile
        }

        // 1. 歌词页精确点击跳转：ExoPlayer 使用 SeekParameters.EXACT + MP3 索引定位，ViewModel 监听 Seek 跳变并冻结外推防回弹
        val playbackCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/service/PlaybackService.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("PlaybackService 必须使用 SeekParameters.EXACT 消除 FLAC 10 秒关键帧跳转偏移", playbackCode.contains(".setSeekParameters(SeekParameters.EXACT)"))
        assertFalse("PlaybackService 不应再使用 SeekParameters.CLOSEST_SYNC 造成歌词点选偏移数秒", playbackCode.contains("SeekParameters.CLOSEST_SYNC"))
        assertTrue("PlaybackService 应启用 MP3 索引/CBR 精确定位标志", playbackCode.contains("FLAG_ENABLE_INDEX_SEEKING"))

        val playerVmCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/viewmodel/MusicPlayerViewModel.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "MusicPlayerViewModel 应在 onPositionDiscontinuity 中即时同步 Seek 落点并在 pendingSeek 期间冻结进度外推",
            playerVmCode.contains("override fun onPositionDiscontinuity(") &&
                playerVmCode.contains("isPendingSeekSettling") &&
                playerVmCode.contains("internal var commentCountJob: Job? = null")
        )

        // 2. 播放页评论数角标：解析 sum.comment.service.kugou.com 顶层 {"<hash>": 84} 响应，不再调用失效的 /mcomment/v1/cmt_count
        val flatJson = com.google.gson.JsonParser.parseString("""{"cb7ee97f4cc11c4ea7a1fa4b516a5d97":84}""").asJsonObject
        assertEquals(
            84,
            com.concept.music.data.kugou.extractCommentCountFromSummaryJson(
                flatJson,
                cleanHash = "cb7ee97f4cc11c4ea7a1fa4b516a5d97",
                mixSongId = 0L
            )
        )
        val upperHashJson = com.google.gson.JsonParser.parseString("""{"CB7EE97F4CC11C4EA7A1FA4B516A5D97":"1234"}""").asJsonObject
        assertEquals(
            1234,
            com.concept.music.data.kugou.extractCommentCountFromSummaryJson(
                upperHashJson,
                cleanHash = "cb7ee97f4cc11c4ea7a1fa4b516a5d97",
                mixSongId = 0L
            )
        )
        val commentsApiCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/data/kugou/MusicRepoCommentsApi.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("评论总数查询应对接 sum.comment.service.kugou.com 与 comments/getcommentsnum", commentsApiCode.contains("sum.comment.service.kugou.com") && commentsApiCode.contains("comments/getcommentsnum"))
        assertFalse("评论总数查询不应再请求失效路径 /mcomment/v1/cmt_count", commentsApiCode.contains("/mcomment/v1/cmt_count"))

        // 3. 播放队列顶部清理：删除「睡前渐缓 / 通勤渐燃 / 声学漫游」，优化为播放模式 + 副歌速刷 + 定位工具条
        val queueSheetCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/PlayQueueBottomSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("PlayQueueBottomSheet 应移除『睡前渐缓』", queueSheetCode.contains("睡前渐缓"))
        assertFalse("PlayQueueBottomSheet 应移除『通勤渐燃』", queueSheetCode.contains("通勤渐燃"))
        assertFalse("PlayQueueBottomSheet 应移除『声学漫游』", queueSheetCode.contains("声学漫游"))
        assertTrue("PlayQueueBottomSheet 应保留副歌速刷并展示清晰完整播放模式与定位按钮", queueSheetCode.contains("副歌速刷") && queueSheetCode.contains("列表循环") && queueSheetCode.contains("定位"))

        // 4. 我的页关注歌手本地缓存 + 冷启动水合 + 自动刷新与加载态
        val cache = com.concept.music.data.repository.DiscoverLocalCache(null)
        val sampleFollowed = listOf(
            com.concept.music.data.model.FollowedArtist(id = "a1", name = "声娱文化", avatarUrl = "", songCount = 23440)
        )
        cache.saveFollowedArtists("uid_1", sampleFollowed)
        assertEquals(1, cache.getFollowedArtists("uid_1").size)
        assertEquals("声娱文化", cache.getFollowedArtists("uid_1").first().name)
        cache.clearAll()
        assertTrue("clearAll 应清空关注歌手内存缓存", cache.getFollowedArtists("uid_1").isEmpty())

        val libVmCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/viewmodel/LibraryViewModel.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "LibraryViewModel 应在冷启动水合与主库加载中同步关注歌手并提供 followedArtistsLoading",
            libVmCode.contains("cache.getFollowedArtists(userId)") &&
                libVmCode.contains("saveFollowedArtists(") &&
                libVmCode.contains("val followedArtistsLoading")
        )

        // 5. 通知栏与锁屏/流体云优化：HeartRating 写入 MediaItem，Android 8~12 关闭刺眼自动着色，亮屏二次补推歌词
        val forwardingCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/service/CarLyricForwardingPlayer.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "CarLyricForwardingPlayer 必须在 getCurrentMediaItem 与 onMediaItemTransition 透传 HeartRating 以便系统会话上报 RATING_HEART",
            forwardingCode.contains("override fun getCurrentMediaItem()") &&
                forwardingCode.contains("enrichMediaItemWithHeartRating(")
        )
        assertTrue("Android 11 (API 30) 应关闭低版本自动着色防止封面主色把卡片染成浑浊色块", com.concept.music.service.PlaybackService.shouldDisableLegacyMediaColorization(30))
        assertTrue("Android 12L (API 32) 应关闭低版本自动着色", com.concept.music.service.PlaybackService.shouldDisableLegacyMediaColorization(32))
        assertFalse("Android 13+ (API 33+) 交由系统原生现代化媒体卡片样式渲染", com.concept.music.service.PlaybackService.shouldDisableLegacyMediaColorization(33))
        assertTrue(
            "PlaybackService 应监听 ACTION_USER_PRESENT 并提供亮屏 350ms 二次歌词补推防锁屏卡片挂载竞态",
            playbackCode.contains("ACTION_USER_PRESENT") &&
                playbackCode.contains("screenWakeLyricConfirmRunnable") &&
                playbackCode.contains("override fun addNotificationActions(")
        )
        assertTrue(
            "通知卡片实时歌词应过滤前奏「演唱：xxx」与版权免责声明行",
            com.concept.music.service.CarAvrcpLyricFormatter.isCreditMetadataLine(
                com.concept.music.data.model.LyricLine(startTimeMs = 4_000L, durationMs = 2_000L, text = "演唱：江美琪")
            ) && com.concept.music.service.CarAvrcpLyricFormatter.isCreditMetadataLine(
                com.concept.music.data.model.LyricLine(startTimeMs = 12_000L, durationMs = 2_000L, text = "【未经著作权人许可不得翻唱翻录或使用】")
            )
        )
    }

    @Test
    fun testSongActionSheetExitSyncAndLayeringMatchesPersonalFmDrawer() {
        // 1. 验证 MainOverlayStateHolder 在三点更多抽屉退出首帧即释放活跃计数（0ms 同步浮现底栏与悬浮播放条）
        val holder = com.concept.music.ui.navigation.MainOverlayStateHolder()
        val dummySong = com.concept.music.data.model.Song(id = "s1", title = "晴天", artist = "周杰伦")
        assertEquals(0, holder.activeUndismissingGlobalSheetCount())

        holder.onGlobalSheetOpened(com.concept.music.ui.navigation.GlobalDismissableSheetKey.ACTION_SHEET)
        holder.actionSheetSongState.value = dummySong
        assertEquals(1, holder.activeUndismissingGlobalSheetCount())

        holder.onGlobalSheetDismissStart(com.concept.music.ui.navigation.GlobalDismissableSheetKey.ACTION_SHEET)
        assertEquals(
            "歌曲更多弹窗进入退场首帧时应立即将活跃抽屉计数归零，使底栏与悬浮播放条同步丝滑浮现",
            0,
            holder.activeUndismissingGlobalSheetCount()
        )

        // 2. 验证连环跳转子弹窗（如加入歌单 -> 新建歌单）期间底栏绝不误闪，且子弹窗退出首帧同样同步释放
        holder.onGlobalSheetDismissed(com.concept.music.ui.navigation.GlobalDismissableSheetKey.ACTION_SHEET)
        holder.actionSheetSongState.value = null
        holder.onGlobalSheetOpened(com.concept.music.ui.navigation.GlobalDismissableSheetKey.ADD_TO_PLAYLIST)
        holder.songToAddToPlaylistState.value = dummySong
        holder.onGlobalSheetOpened(com.concept.music.ui.navigation.GlobalDismissableSheetKey.CREATE_PLAYLIST)
        holder.showCreatePlaylistFromGlobalState.value = true
        assertEquals(2, holder.activeUndismissingGlobalSheetCount())

        holder.onGlobalSheetDismissStart(com.concept.music.ui.navigation.GlobalDismissableSheetKey.CREATE_PLAYLIST)
        assertEquals("关闭上层新建歌单弹窗但下层加入歌单仍在时应维持活跃计数 >= 1", 1, holder.activeUndismissingGlobalSheetCount())

        holder.onGlobalSheetDismissed(com.concept.music.ui.navigation.GlobalDismissableSheetKey.CREATE_PLAYLIST)
        holder.showCreatePlaylistFromGlobalState.value = false
        holder.onGlobalSheetDismissStart(com.concept.music.ui.navigation.GlobalDismissableSheetKey.ADD_TO_PLAYLIST)
        assertEquals("关闭最后一个全局弹窗首帧应立即归零", 0, holder.activeUndismissingGlobalSheetCount())

        holder.songToAddToPlaylistState.value = null
        holder.pruneStaleDismissingSheets()
        assertTrue("清理后不应残留陈旧退场标记", holder.dismissingGlobalSheetsState.value.isEmpty())

        // 3. 源码契约校验：杜绝 SongActionBottomSheet 退化为 onDismissStart = {}，且静态层级与猜你喜欢抽屉对齐
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }
        val overlaysCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/navigation/MainGlobalOverlaysHost.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse(
            "MainGlobalOverlaysHost 中 SongActionBottomSheet 严禁把 onDismissStart 置为空回调 {}",
            overlaysCode.contains("onDismissStart = {}")
        )
        assertTrue(
            "SongActionBottomSheet 应接入 onGlobalSheetDismissStart(ACTION_SHEET) 与静态 zIndex = 10f",
            overlaysCode.contains("overlayState.onGlobalSheetDismissStart(GlobalDismissableSheetKey.ACTION_SHEET)") &&
                overlaysCode.contains("zIndex = 10f")
        )

        val scaffoldCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/navigation/MainAppScaffold.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "底栏与悬浮播放条应使用静态层级 zIndex(20f) / zIndex(21f) 位于更多抽屉(10f)之上、全屏播放页(40f)之下",
            scaffoldCode.contains(".zIndex(20f)") &&
                scaffoldCode.contains(".zIndex(21f)") &&
                overlaysCode.contains(".zIndex(40f)")
        )

        val songActionCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/SongActionBottomSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "SongActionBottomSheet 应仅在连环跳转后续弹窗时抑制 onDismissStart，普通退出立即同步回调",
            songActionCode.contains("suppressDismissStartForChainedOverlay") &&
                songActionCode.contains("if (!suppressDismissStartForChainedOverlay)")
        )
    }

    @Test
    fun testPlayerShareSheetAdaptsDynamicCoverColorRolesInLightAndDarkThemes() {
        val sampleSeeds = listOf(
            Triple(
                androidx.compose.ui.graphics.Color(0xFF1A4DFF),
                androidx.compose.ui.graphics.Color(0xFF00C4A7),
                androidx.compose.ui.graphics.Color(0xFF7B61FF)
            ),
            Triple(
                androidx.compose.ui.graphics.Color(0xFFD93829),
                androidx.compose.ui.graphics.Color(0xFFF59E0B),
                androidx.compose.ui.graphics.Color(0xFF9C4DCC)
            ),
            Triple(
                androidx.compose.ui.graphics.Color(0xFFEAB308),
                androidx.compose.ui.graphics.Color(0xFF10B981),
                androidx.compose.ui.graphics.Color(0xFF3B82F6)
            ),
            Triple(
                androidx.compose.ui.graphics.Color(0xFF10B981),
                androidx.compose.ui.graphics.Color(0xFF06B6D4),
                androidx.compose.ui.graphics.Color(0xFF6366F1)
            ),
            Triple(
                androidx.compose.ui.graphics.Color(0xFF22242A),
                androidx.compose.ui.graphics.Color(0xFF475569),
                androidx.compose.ui.graphics.Color(0xFF64748B)
            )
        )

        for (isDark in listOf(true, false)) {
            val baseBg = if (isDark) androidx.compose.ui.graphics.Color(0xFF111826) else androidx.compose.ui.graphics.Color(0xFFF8FBFF)
            val onSurface = if (isDark) androidx.compose.ui.graphics.Color(0xFFEEF3FA) else androidx.compose.ui.graphics.Color(0xFF0F1D33)
            val onSurfaceVariant = if (isDark) androidx.compose.ui.graphics.Color(0xFF94A3B8) else androidx.compose.ui.graphics.Color(0xFF526580)

            val nonPlayerPalette = com.concept.music.ui.components.resolveShareMusicSheetPaletteFromSeeds(
                isPlayerStyle = false,
                isDark = isDark
            )
            assertEquals(baseBg, nonPlayerPalette.panelTopColor)
            assertEquals(com.concept.music.ui.theme.ConceptPrimary, nonPlayerPalette.selectedEditionText)

            sampleSeeds.forEach { (primarySeed, secondarySeed, tertiarySeed) ->
                val palette = com.concept.music.ui.components.resolveShareMusicSheetPaletteFromSeeds(
                    isPlayerStyle = true,
                    isDark = isDark,
                    accentColor = primarySeed,
                    secondaryAccentColor = secondarySeed,
                    tertiaryAccentColor = tertiarySeed
                )
                val themeLabel = if (isDark) "深色主题" else "浅色主题"

                // 1. 面板顶部渐变色与容器色应为 100% 不透明且随封面种子色动态变化
                assertEquals("$themeLabel panelTopColor 应为 100% 不透明", 1f, palette.panelTopColor.alpha, 0.001f)
                assertEquals("$themeLabel panelMidColor 应为 100% 不透明", 1f, palette.panelMidColor.alpha, 0.001f)
                assertEquals("$themeLabel actionCardBg 应为 100% 不透明", 1f, palette.actionCardBg.alpha, 0.001f)
                assertEquals("$themeLabel selectedEditionBg 应为 100% 不透明", 1f, palette.selectedEditionBg.alpha, 0.001f)
                assertTrue(
                    "$themeLabel 播放页分享弹窗顶部渐变应融入封面动态主色而非纯静态底色",
                    palette.panelTopColor != baseBg
                )

                // 2. 明暗两套主题关键交互元素 WCAG AA 对比度校验 (>= 4.5:1)
                val editionContrast = palette.selectedEditionText.wcagContrastRatio(palette.selectedEditionBg)
                assertTrue("$themeLabel 选中版本胶囊文字对比度应 >= 4.5: $editionContrast", editionContrast >= 4.5f)

                val badgeContrast = palette.typeBadgeText.wcagContrastRatio(palette.typeBadgeBg)
                assertTrue("$themeLabel 分享单曲徽章对比度应 >= 4.5: $badgeContrast", badgeContrast >= 4.5f)

                val primaryIconContrast = palette.primaryActionIconTint.wcagContrastRatio(palette.primaryActionIconBg)
                assertTrue("$themeLabel 主分享按钮图标对比度应 >= 4.5: $primaryIconContrast", primaryIconContrast >= 4.5f)

                val copyIconContrast = palette.copyActionIconTint.wcagContrastRatio(palette.copyActionIconBg)
                assertTrue("$themeLabel 复制链接图标对比度应 >= 4.5: $copyIconContrast", copyIconContrast >= 4.5f)

                val copyDisabledContrast = palette.copyDisabledActionIconTint.wcagContrastRatio(palette.copyDisabledActionIconBg)
                assertTrue("$themeLabel 剪贴板关闭警示图标对比度应 >= 4.5: $copyDisabledContrast", copyDisabledContrast >= 4.5f)

                val posterIconContrast = palette.posterActionIconTint.wcagContrastRatio(palette.posterActionIconBg)
                assertTrue("$themeLabel 歌词海报图标对比度应 >= 4.5: $posterIconContrast", posterIconContrast >= 4.5f)

                val sectionLabelOnMidContrast = palette.sectionLabelColor.wcagContrastRatio(palette.panelMidColor)
                assertTrue("$themeLabel 分区标题在动态渐变底上对比度应 >= 4.0: $sectionLabelOnMidContrast", sectionLabelOnMidContrast >= 4.0f)

                val cardTitleContrast = onSurface.wcagContrastRatio(palette.actionCardBg)
                val cardSubtitleContrast = onSurfaceVariant.wcagContrastRatio(palette.actionCardBg)
                assertTrue("$themeLabel 操作卡主标题对比度应 >= 7.0: $cardTitleContrast", cardTitleContrast >= 7.0f)
                assertTrue("$themeLabel 操作卡副标题对比度应 >= 4.5: $cardSubtitleContrast", cardSubtitleContrast >= 4.5f)
            }
        }

        // 3. 源码契约校验：播放页 NowPlayingSheet 呼出 ShareMusicBottomSheet 必须透传封面动态三色
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }
        val npCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/NowPlayingSheet.kt").readModuleSourceText(Charsets.UTF_8)
        val shareStart = npCode.indexOf("if (overlayState.showShareSongSheet)")
        assertTrue("NowPlayingSheet 应包含 overlayState.showShareSongSheet 分享弹窗宿主", shareStart > 0)
        val shareBlock = npCode.substring(shareStart, (shareStart + 700).coerceAtMost(npCode.length))
        assertTrue(
            "播放页分享弹窗必须启用 isPlayerStyle = true 并透传稳态封面主/辅/第三动态取色",
            shareBlock.contains("NowPlayingAccentColorScope") &&
                shareBlock.contains("isPlayerStyle = true") &&
                shareBlock.contains("accentColor = targetAccentPrimary") &&
                shareBlock.contains("secondaryAccentColor = targetAccentSecondary") &&
                shareBlock.contains("tertiaryAccentColor = targetAccentTertiary")
        )
    }

    @Test
    fun testLyricPosterOverlaySyncsDismissStartToKeepPlayerCoverSpinning() {
        // 1. 纯函数真值表：验证手机端全屏海报仅在完全淡入遮蔽且未退场期间挂起底层渲染，
        //    入场淡入期、退场首帧 (onDismissStart) 与平板居中浮窗均不得定格黑胶/圆角封面旋转动画
        assertFalse(
            "无内部全屏浮层时不应挂起播放页渲染",
            com.concept.music.ui.components.shouldInnerOverlaySuspendPlayerRender(
                showAudioEffectScreen = false,
                showCoverPreviewDialog = false,
                showLyricPosterDialog = false,
                isLyricPosterDismissing = false,
                isLyricPosterOpaqueCovered = false,
                isLargeScreen = false
            )
        )
        assertFalse(
            "手机端歌词海报入场淡入尚未完全遮蔽期间不应提前定格封面",
            com.concept.music.ui.components.shouldInnerOverlaySuspendPlayerRender(
                showAudioEffectScreen = false,
                showCoverPreviewDialog = false,
                showLyricPosterDialog = true,
                isLyricPosterDismissing = false,
                isLyricPosterOpaqueCovered = false,
                isLargeScreen = false
            )
        )
        assertTrue(
            "手机端歌词海报完全遮蔽且静止停留时应挂起底层 0 FPS 省电",
            com.concept.music.ui.components.shouldInnerOverlaySuspendPlayerRender(
                showAudioEffectScreen = false,
                showCoverPreviewDialog = false,
                showLyricPosterDialog = true,
                isLyricPosterDismissing = false,
                isLyricPosterOpaqueCovered = true,
                isLargeScreen = false
            )
        )
        assertFalse(
            "手机端歌词海报触发 onDismissStart 退场首帧必须立即恢复黑胶与圆角封面旋转，杜绝弹簧尾帧定格",
            com.concept.music.ui.components.shouldInnerOverlaySuspendPlayerRender(
                showAudioEffectScreen = false,
                showCoverPreviewDialog = false,
                showLyricPosterDialog = true,
                isLyricPosterDismissing = true,
                isLyricPosterOpaqueCovered = true,
                isLargeScreen = false
            )
        )
        assertFalse(
            "平板端歌词海报为居中浮窗形态，外围播放页可见，不应挂起底层封面与动态背景",
            com.concept.music.ui.components.shouldInnerOverlaySuspendPlayerRender(
                showAudioEffectScreen = false,
                showCoverPreviewDialog = false,
                showLyricPosterDialog = true,
                isLyricPosterDismissing = false,
                isLyricPosterOpaqueCovered = true,
                isLargeScreen = true
            )
        )
        assertTrue(
            "页内回退音效弹窗开启时仍应挂起底层渲染",
            com.concept.music.ui.components.shouldInnerOverlaySuspendPlayerRender(
                showAudioEffectScreen = true,
                showCoverPreviewDialog = false,
                showLyricPosterDialog = false,
                isLyricPosterDismissing = false,
                isLyricPosterOpaqueCovered = false,
                isLargeScreen = false
            )
        )
        assertTrue(
            "高清封面全屏预览开启时仍应挂起底层渲染",
            com.concept.music.ui.components.shouldInnerOverlaySuspendPlayerRender(
                showAudioEffectScreen = false,
                showCoverPreviewDialog = true,
                showLyricPosterDialog = false,
                isLyricPosterDismissing = false,
                isLyricPosterOpaqueCovered = false,
                isLargeScreen = false
            )
        )

        // 2. 源码契约校验：LyricPosterDialog 必须透传 onDismissStart 至 ConceptAnimatedOverlaySheet，
        //    且 NowPlayingSheet 必须接入 shouldInnerOverlaySuspendPlayerRender 与 onDismissStart 同步恢复
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }
        val posterCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/LyricPosterDialog.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "LyricPosterDialog 必须暴露 onDismissStart 回调并透传给 ConceptAnimatedOverlaySheet",
            posterCode.contains("onDismissStart: () -> Unit = {}") &&
                posterCode.contains("onDismissStart = onDismissStart")
        )
        assertTrue(
            "手机端全屏歌词海报底色应为 100% 不透明 Color(0xFF070A10) 避免透底",
            posterCode.contains("Color(0xFF070A10)")
        )

        val npCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/NowPlayingSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "NowPlayingSheet 必须通过 shouldInnerOverlaySuspendPlayerRender 计算 isInnerFullScreenOverlayOpen",
            npCode.contains("isInnerFullScreenOverlayOpen") &&
                npCode.contains("shouldInnerOverlaySuspendPlayerRender(")
        )
        val posterHostStart = npCode.indexOf("if (overlayState.showLyricPosterDialog)")
        assertTrue("NowPlayingSheet 应包含 overlayState.showLyricPosterDialog 宿主", posterHostStart > 0)
        val posterHostBlock = npCode.substring(posterHostStart, (posterHostStart + 560).coerceAtMost(npCode.length))
        assertTrue(
            "NowPlayingSheet 中 LyricPosterDialog 必须接入 onDismissStart 立即解除封面旋转遮蔽门控",
            posterHostBlock.contains("onDismissStart = {") &&
                posterHostBlock.contains("isLyricPosterDismissing = true") &&
                posterHostBlock.contains("isLyricPosterOpaqueCovered = false")
        )
    }

    @Test
    fun testQualitySelectDialogAdaptsDynamicCoverColorRolesInLightAndDarkThemes() {
        val sampleSeeds = listOf(
            androidx.compose.ui.graphics.Color(0xFF1A4DFF) to androidx.compose.ui.graphics.Color(0xFF00C4A7),
            androidx.compose.ui.graphics.Color(0xFFD93829) to androidx.compose.ui.graphics.Color(0xFFF59E0B),
            androidx.compose.ui.graphics.Color(0xFFEAB308) to androidx.compose.ui.graphics.Color(0xFF10B981),
            androidx.compose.ui.graphics.Color(0xFF10B981) to androidx.compose.ui.graphics.Color(0xFF06B6D4),
            androidx.compose.ui.graphics.Color(0xFF22242A) to androidx.compose.ui.graphics.Color(0xFF475569)
        )

        for (isDark in listOf(true, false)) {
            val baseBg = if (isDark) androidx.compose.ui.graphics.Color(0xFF111826) else androidx.compose.ui.graphics.Color(0xFFF8FBFF)
            val themeLabel = if (isDark) "深色主题" else "浅色主题"

            sampleSeeds.forEach { (primarySeed, secondarySeed) ->
                val palette = com.concept.music.ui.components.resolveQualitySelectDialogPaletteFromSeeds(
                    isDark = isDark,
                    accentColor = primarySeed,
                    secondaryAccentColor = secondarySeed
                )

                assertEquals("$themeLabel 音质弹窗顶部渐变应为 100% 不透明", 1f, palette.panelTopColor.alpha, 0.001f)
                assertEquals("$themeLabel 音质弹窗中部渐变应为 100% 不透明", 1f, palette.panelMidColor.alpha, 0.001f)
                assertEquals("$themeLabel 选中音质行背景应为 100% 不透明", 1f, palette.selectedRowBg.alpha, 0.001f)
                assertTrue("$themeLabel 音质弹窗顶部应融入封面动态色", palette.panelTopColor != baseBg)

                val headerIconContrast = palette.headerIconTint.wcagContrastRatio(palette.headerIconBg)
                assertTrue("$themeLabel 音质弹窗标题图标对比度应 >= 4.5: $headerIconContrast", headerIconContrast >= 4.5f)

                val selectedTitleContrast = palette.selectedTitleColor.wcagContrastRatio(palette.selectedRowBg)
                assertTrue("$themeLabel 选中音质标题对比度应 >= 4.5: $selectedTitleContrast", selectedTitleContrast >= 4.5f)

                val selectedDescContrast = palette.selectedDescColor.wcagContrastRatio(palette.selectedRowBg)
                assertTrue("$themeLabel 选中音质说明对比度应 >= 4.0: $selectedDescContrast", selectedDescContrast >= 4.0f)

                val selectedRadioContrast = palette.selectedRadioColor.wcagContrastRatio(palette.selectedRowBg)
                assertTrue("$themeLabel 选中单选框对比度应 >= 4.5: $selectedRadioContrast", selectedRadioContrast >= 4.5f)

                val cancelBtnContrast = palette.cancelButtonTextColor.wcagContrastRatio(palette.panelBottomColor)
                assertTrue("$themeLabel 取消按钮文字对比度应 >= 4.5: $cancelBtnContrast", cancelBtnContrast >= 4.5f)
            }
        }

        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }
        val npCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/NowPlayingSheet.kt").readModuleSourceText(Charsets.UTF_8)
        val qualityStart = npCode.indexOf("if (overlayState.showQualityDialog)")
        assertTrue("NowPlayingSheet 应包含 overlayState.showQualityDialog 音质弹窗宿主", qualityStart > 0)
        val qualityBlock = npCode.substring(qualityStart, (qualityStart + 560).coerceAtMost(npCode.length))
        assertTrue(
            "播放页音质选择弹窗必须包裹 NowPlayingAccentColorScope 并透传稳态封面主/辅动态取色",
            qualityBlock.contains("NowPlayingAccentColorScope") &&
                qualityBlock.contains("accentColor = targetAccentPrimary") &&
                qualityBlock.contains("secondaryAccentColor = targetAccentSecondary")
        )
    }

    @Test
    fun testAllPlayerDialogsAndSettingsSheetsAdaptDynamicCoverColorRoles() {
        val sampleSeeds = listOf(
            androidx.compose.ui.graphics.Color(0xFF1A4DFF) to androidx.compose.ui.graphics.Color(0xFF00C4A7),
            androidx.compose.ui.graphics.Color(0xFFD93829) to androidx.compose.ui.graphics.Color(0xFFF59E0B),
            androidx.compose.ui.graphics.Color(0xFFEAB308) to androidx.compose.ui.graphics.Color(0xFF10B981),
            androidx.compose.ui.graphics.Color(0xFF10B981) to androidx.compose.ui.graphics.Color(0xFF06B6D4),
            androidx.compose.ui.graphics.Color(0xFF22242A) to androidx.compose.ui.graphics.Color(0xFF475569)
        )

        for (isDark in listOf(true, false)) {
            val baseBg = if (isDark) androidx.compose.ui.graphics.Color(0xFF111826) else androidx.compose.ui.graphics.Color(0xFFF8FBFF)
            val themeLabel = if (isDark) "深色主题" else "浅色主题"

            sampleSeeds.forEach { (primarySeed, secondarySeed) ->
                val detailPalette = com.concept.music.ui.components.resolveSongDetailSheetPaletteFromSeeds(
                    isPlayerStyle = true,
                    isDark = isDark,
                    accentColor = primarySeed,
                    secondaryAccentColor = secondarySeed
                )
                assertEquals("$themeLabel 歌曲详情顶部渐变应 100% 不透明", 1f, detailPalette.panelTopColor.alpha, 0.001f)
                assertEquals("$themeLabel 歌曲详情中部渐变应 100% 不透明", 1f, detailPalette.panelMidColor.alpha, 0.001f)
                assertEquals("$themeLabel 歌曲详情卡片底色应 100% 不透明", 1f, detailPalette.cardBg.alpha, 0.001f)
                assertTrue("$themeLabel 歌曲详情顶部应融入封面动态色", detailPalette.panelTopColor != baseBg)
                assertTrue(
                    "$themeLabel 歌曲详情标题图标对比度应 >= 4.5",
                    detailPalette.headerIconTint.wcagContrastRatio(detailPalette.headerIconBg) >= 4.5f
                )
                assertTrue(
                    "$themeLabel 歌曲详情 Hash 复制色对比度应 >= 4.5",
                    detailPalette.hashActionColor.wcagContrastRatio(detailPalette.cardBg) >= 4.5f
                )
                assertTrue(
                    "$themeLabel 歌曲详情榜单标题对比度应 >= 4.5",
                    detailPalette.rankingTitleColor.wcagContrastRatio(detailPalette.rankingCardBg) >= 4.5f
                )

                val sleepPalette = com.concept.music.ui.components.resolveSleepTimerDialogPaletteFromSeeds(
                    isDark = isDark,
                    accentColor = primarySeed,
                    secondaryAccentColor = secondarySeed
                )
                assertEquals("$themeLabel 睡眠定时顶部渐变应 100% 不透明", 1f, sleepPalette.panelTopColor.alpha, 0.001f)
                assertEquals("$themeLabel 睡眠定时胶囊底色应 100% 不透明", 1f, sleepPalette.unselectedChipBg.alpha, 0.001f)
                assertTrue("$themeLabel 睡眠定时顶部应融入封面动态色", sleepPalette.panelTopColor != baseBg)
                assertTrue(
                    "$themeLabel 睡眠定时状态栏文字对比度应 >= 4.5",
                    sleepPalette.statusBannerText.wcagContrastRatio(sleepPalette.statusBannerBg) >= 4.5f
                )
                assertTrue(
                    "$themeLabel 睡眠定时开关开启态滑块与轨道对比度应 >= 4.5",
                    sleepPalette.switchCheckedThumb.wcagContrastRatio(sleepPalette.switchCheckedTrack) >= 4.5f
                )
                assertTrue(
                    "$themeLabel 睡眠定时关闭按钮对比度应 >= 4.5",
                    sleepPalette.cancelTimerTextColor.wcagContrastRatio(sleepPalette.panelBottomColor) >= 4.5f
                )
                assertTrue(
                    "$themeLabel 睡眠定时完成按钮对比度应 >= 4.5",
                    sleepPalette.doneButtonTextColor.wcagContrastRatio(sleepPalette.panelBottomColor) >= 4.5f
                )

                val speedPalette = com.concept.music.ui.components.resolveSpeedPitchDialogPaletteFromSeeds(
                    isDark = isDark,
                    accentColor = primarySeed,
                    secondaryAccentColor = secondarySeed
                )
                assertEquals("$themeLabel 倍速变调顶部渐变应 100% 不透明", 1f, speedPalette.panelTopColor.alpha, 0.001f)
                assertEquals("$themeLabel 倍速变调滑块底轨应 100% 不透明", 1f, speedPalette.sliderInactiveTrackColor.alpha, 0.001f)
                assertTrue("$themeLabel 倍速变调顶部应融入封面动态色", speedPalette.panelTopColor != baseBg)
                assertTrue(
                    "$themeLabel 倍速数值胶囊对比度应 >= 4.5",
                    speedPalette.valueBadgeText.wcagContrastRatio(speedPalette.valueBadgeBg) >= 4.5f
                )
                assertTrue(
                    "$themeLabel 倍速选中预设对比度应 >= 4.5",
                    speedPalette.selectedChipText.wcagContrastRatio(speedPalette.selectedChipBg) >= 4.5f
                )
                assertTrue(
                    "$themeLabel 倍速开关开启态滑块与轨道对比度应 >= 4.5",
                    speedPalette.switchCheckedThumb.wcagContrastRatio(speedPalette.switchCheckedTrack) >= 4.5f
                )
                assertTrue(
                    "$themeLabel 倍速恢复默认按钮对比度应 >= 4.5",
                    speedPalette.resetButtonTextColor.wcagContrastRatio(speedPalette.panelBottomColor) >= 4.5f
                )
                assertTrue(
                    "$themeLabel 倍速完成按钮对比度应 >= 4.5",
                    speedPalette.doneButtonTextColor.wcagContrastRatio(speedPalette.panelBottomColor) >= 4.5f
                )

                val downloadPalette = com.concept.music.ui.components.resolveSongDownloadDialogPaletteFromSeeds(
                    isPlayerStyle = true,
                    isDark = isDark,
                    accentColor = primarySeed,
                    secondaryAccentColor = secondarySeed
                )
                assertEquals("$themeLabel 下载弹窗顶部渐变应 100% 不透明", 1f, downloadPalette.panelTopColor.alpha, 0.001f)
                assertEquals("$themeLabel 下载弹窗选中行应 100% 不透明", 1f, downloadPalette.selectedRowBg.alpha, 0.001f)
                assertEquals("$themeLabel 下载弹窗未选中行应 100% 不透明", 1f, downloadPalette.unselectedRowBg.alpha, 0.001f)
                assertTrue("$themeLabel 下载弹窗顶部应融入封面动态色", downloadPalette.panelTopColor != baseBg)
                assertTrue(
                    "$themeLabel 下载弹窗选中标题对比度应 >= 4.5",
                    downloadPalette.selectedTitleColor.wcagContrastRatio(downloadPalette.selectedRowBg) >= 4.5f
                )
                assertTrue(
                    "$themeLabel 下载弹窗选中徽章对比度应 >= 4.5",
                    downloadPalette.selectedBadgeText.wcagContrastRatio(downloadPalette.selectedBadgeBg) >= 4.5f
                )
                assertTrue(
                    "$themeLabel 下载弹窗内嵌选中胶囊对比度应 >= 4.5",
                    downloadPalette.selectedOptionPillFg.wcagContrastRatio(downloadPalette.selectedOptionPillBg) >= 4.5f
                )
                assertTrue(
                    "$themeLabel 下载弹窗主按钮对比度应 >= 4.5",
                    downloadPalette.primaryButtonFg.wcagContrastRatio(downloadPalette.primaryButtonBg) >= 4.5f
                )

                val morePalette = com.concept.music.ui.components.resolvePlayerMoreControlSheetPaletteFromSeeds(
                    isDark = isDark,
                    accentColor = primarySeed,
                    secondaryAccentColor = secondarySeed
                )
                assertEquals("$themeLabel 更多设置抽屉顶部渐变应 100% 不透明", 1f, morePalette.panelTopColor.alpha, 0.001f)
                assertEquals("$themeLabel 更多设置抽屉分组卡应 100% 不透明", 1f, morePalette.groupCardBg.alpha, 0.001f)
                assertEquals("$themeLabel 更多设置抽屉内嵌槽位应 100% 不透明", 1f, morePalette.innerSlotBg.alpha, 0.001f)
                assertTrue("$themeLabel 更多设置抽屉顶部应融入封面动态色", morePalette.panelTopColor != baseBg)
                assertTrue("$themeLabel 更多设置抽屉内槽与分组卡应有视觉层次区分", morePalette.innerSlotBg != morePalette.groupCardBg)

                val lyricPalette = com.concept.music.ui.components.resolveLyricSettingsSheetPaletteFromSeeds(
                    isDark = isDark,
                    accentColor = primarySeed,
                    secondaryAccentColor = secondarySeed
                )
                assertEquals("$themeLabel 歌词设置抽屉顶部渐变应 100% 不透明", 1f, lyricPalette.panelTopColor.alpha, 0.001f)
                assertEquals("$themeLabel 歌词设置抽屉中部渐变应 100% 不透明", 1f, lyricPalette.panelMidColor.alpha, 0.001f)
                assertEquals("$themeLabel 歌词设置抽屉底部渐变应 100% 不透明", 1f, lyricPalette.panelBottomColor.alpha, 0.001f)
                assertEquals("$themeLabel 歌词设置抽屉卡片应 100% 不透明", 1f, lyricPalette.cardBg.alpha, 0.001f)
                assertEquals("$themeLabel 歌词设置抽屉内槽应 100% 不透明", 1f, lyricPalette.innerPillBg.alpha, 0.001f)
                assertTrue("$themeLabel 歌词设置抽屉顶部应融入封面动态色", lyricPalette.panelTopColor != baseBg)
                assertTrue("$themeLabel 歌词设置抽屉关闭按钮图标对比度应 >= 4.0", lyricPalette.closeButtonTint.wcagContrastRatio(lyricPalette.closeButtonBg) >= 4.0f)
            }
        }

        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }
        val npCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/NowPlayingSheet.kt").readModuleSourceText(Charsets.UTF_8)
        listOf(
            "if (overlayState.showDownloadDialog)" to true,
            "if (overlayState.showSleepTimerDialog)" to false,
            "if (overlayState.showSpeedPitchDialog)" to false,
            "if (overlayState.showDetailSheet)" to true,
            "if (overlayState.showMoreControlSheet)" to false,
            "if (overlayState.showLyricSettingsDialog)" to false,
            "if (overlayState.showArtistPickerDialog)" to true
        ).forEach { (marker, requirePlayerStyle) ->
            val start = npCode.indexOf(marker)
            assertTrue("NowPlayingSheet 应包含 $marker", start > 0)
            val block = npCode.substring(start, (start + 1500).coerceAtMost(npCode.length))
            assertTrue("$marker 必须包裹 NowPlayingAccentColorScope", block.contains("NowPlayingAccentColorScope"))
            assertTrue(
                "$marker 必须透传稳态目标封面主/辅动态取色以命中色阶缓存零帧重组",
                (block.contains("accentColor = targetAccentPrimary") || block.contains("dynamicAccentColor = targetAccentPrimary")) &&
                    block.contains("secondaryAccentColor = targetAccentSecondary")
            )
            if (requirePlayerStyle) {
                assertTrue("$marker 必须显式传入 isPlayerStyle = true", block.contains("isPlayerStyle = true"))
            }
        }
    }

    @Test
    fun testEmptyCurrentSongResetsNowPlayingAndKeepsBottomNavConsistent() {
        assertFalse(
            "无当前曲目时即使 showNowPlaying=true 也不应视为播放页处于激活态",
            com.concept.music.ui.navigation.resolveEffectiveNowPlayingVisible(
                showNowPlaying = true,
                hasCurrentSong = false
            )
        )
        assertTrue(
            com.concept.music.ui.navigation.resolveEffectiveNowPlayingVisible(
                showNowPlaying = true,
                hasCurrentSong = true
            )
        )
        assertFalse(
            "无当前曲目时同路由回返播放页返回拦截器必须失效",
            com.concept.music.ui.navigation.shouldEnableSameRouteReopenBack(
                reopenEntryId = "artist_entry_1",
                currentEntryId = "artist_entry_1",
                hasBlockingGlobalOverlay = false,
                hasCurrentSong = false
            )
        )

        val holder = com.concept.music.ui.navigation.MainOverlayStateHolder()
        holder.showNowPlayingState.value = true
        holder.nowPlayingDismissedByGestureState.value = true
        holder.isNowPlayingDraggingState.value = true
        holder.nowPlayingInnerBackInterceptorState.value = { true }
        holder.reopenNowPlayingAtBackStackIdState.value = "entry_prev"
        holder.reopenNowPlayingSameRouteEntryIdState.value = "entry_same"
        holder.dismissNowPlayingForEmptyTrack()
        assertFalse("清空曲目后 showNowPlaying 必须复位为 false，避免底栏消失和再播歌自动跳回播放页", holder.showNowPlayingState.value)
        assertFalse(holder.nowPlayingDismissedByGestureState.value)
        assertFalse(holder.isNowPlayingDraggingState.value)
        assertNull(holder.nowPlayingInnerBackInterceptorState.value)
        assertNull(holder.reopenNowPlayingAtBackStackIdState.value)
        assertNull(holder.reopenNowPlayingSameRouteEntryIdState.value)

        // 二级路由子抽屉状态按 owner/entryId 隔离，互不覆写
        holder.setDetailSubSheetOpen("rank_detail:1", true)
        holder.setDetailSubSheetOpen("playlist_detail:2", true)
        holder.setDetailSubSheetOpen("rank_detail:1", false)
        assertTrue("释放 rank_detail:1 不应误清除 playlist_detail:2 的子抽屉状态", holder.hasActiveDetailSubSheet())
        holder.setDetailSubSheetOpen("playlist_detail:2", false)
        assertFalse(holder.hasActiveDetailSubSheet())

        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }
        val scaffoldCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/navigation/MainAppScaffold.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "showBottomNavBar 必须使用 !isNowPlayingActive 而非裸 !showNowPlaying",
            scaffoldCode.contains("showFloatingMiniBar && !isSubDetail && !isNowPlayingActive && !showViperEffectOverlay")
        )
        assertTrue(
            "MainAppScaffold 必须在无当前曲目时调用 overlayState.dismissNowPlayingForEmptyTrack()",
            scaffoldCode.contains("overlayState.dismissNowPlayingForEmptyTrack()")
        )
        assertTrue(
            "MainAppScaffold 必须在无评论目标时自动收起空评论浮层",
            scaffoldCode.contains("if (showCommentsScreen && !hasCommentOverlayTarget)")
        )

        val overlaysCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/navigation/MainGlobalOverlaysHost.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "IsolatedNowPlayingHost 应缓存 lastActiveNowPlayingSong 防止清空队列退场闪灭",
            overlaysCode.contains("lastActiveNowPlayingSong")
        )
        val clearIdx = overlaysCode.indexOf("onClearQueue = {")
        assertTrue("IsolatedNowPlayingHost 应包含 onClearQueue 回调", clearIdx > 0)
        val clearBlock = overlaysCode.substring(clearIdx, (clearIdx + 120).coerceAtMost(overlaysCode.length))
        assertTrue(
            "播放页清空队列必须同步收起播放页后再执行 clearQueue()",
            clearBlock.contains("onDismiss()") && clearBlock.contains("musicPlayerViewModel.clearQueue()")
        )
    }

    @Test
    fun testPlayerMoreToggleAndBottomNavPillAreBorderless() {
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }
        val moreSheetCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/components/PlayerMoreControlSheet.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertFalse("PlayerMoreControlSheet 智能取色胶囊及全部子控件严禁使用 BorderStroke", moreSheetCode.contains("BorderStroke"))
        assertFalse("PlayerMoreControlSheet 不应保留 toggleBorderColor 描边状态", moreSheetCode.contains("toggleBorderColor"))

        val bottomNavCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/navigation/BottomNavBar.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertFalse("BottomNavBar 手机/平板底栏滑块严禁使用 pillBorderColor 描边线", bottomNavCode.contains("pillBorderColor"))
        assertFalse("BottomNavBar 不应引入未使用的 foundation.border", bottomNavCode.contains("androidx.compose.foundation.border"))
    }

    @Test
    fun testSoundCenterLandscapeClarityUsbAndCommentsContracts() {
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }
        // 1. 横屏背景去压暗且不碰横屏歌词模糊
        val nowPlayingCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/components/NowPlayingSheet.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "NowPlayingSheet 应通过 resolveNowPlayingBackgroundLyricDimState 解除横屏动态背景整屏压暗",
            nowPlayingCode.contains("resolveNowPlayingBackgroundLyricDimState(")
        )
        val landscapeCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/components/LandscapePlayerPage.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "LandscapePlayerPage 必须保持歌词模糊 lyricBlurEnabled 独立控制不受背景清晰度改动影响",
            landscapeCode.contains("lyricBlurEnabled")
        )

        // 2. 歌单/专辑资源评论区全量拉齐歌曲评论交互能力
        val resCommentsCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/comment/ResourceCommentsScreen.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "ResourceCommentsScreen 应开启 enableLike = true 与 enableFloorDetail = true 并接入楼中楼拉取",
            resCommentsCode.contains("enableLike = true") &&
                resCommentsCode.contains("enableFloorDetail = true") &&
                resCommentsCode.contains("fetchResourceCommentReplies(") &&
                resCommentsCode.contains("likeResourceComment(")
        )

        // 3. 音效中心与独立二级调音台无边框、无 ModalBottomSheet/DropdownMenu、返回键门控与减弱动画契约
        val audioCenterCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/components/AudioEffectDialog.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "音效中心应包含 SoundEffectTuningScreen 独立二级下钻、LocalGlobalOverlayCoversNavContent 返回键守卫与 LocalReducedMotionEnabled 降级",
            audioCenterCode.contains("SoundEffectTuningScreen(") &&
                audioCenterCode.contains("LocalGlobalOverlayCoversNavContent") &&
                audioCenterCode.contains("LocalReducedMotionEnabled") &&
                audioCenterCode.contains("SmoothCollapsibleSectionContainer(")
        )
        assertFalse("音效中心与调音台严禁使用原生 ModalBottomSheet", audioCenterCode.contains("ModalBottomSheet("))
        assertFalse("音效中心与调音台严禁使用原生 DropdownMenu", audioCenterCode.contains("DropdownMenu("))
        assertFalse("音效中心与调音台严禁使用 BorderStroke", audioCenterCode.contains("BorderStroke"))

        // 4. USB 独占播放车机变体物理隔离契约
        val settingsCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/settings/SettingsScreen.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "SettingsScreen USB 独占配置卡必须受 !BuildConfig.IS_CAR_FLAVOR 物理隔离门控",
            settingsCode.contains("!BuildConfig.IS_CAR_FLAVOR") &&
                settingsCode.contains("UsbExclusiveAudioManager")
        )
    }

    @Test
    fun testScrollAwareTopBarNoColorDarkening() {
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }
        val themeCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/theme/Theme.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        val topBarIdx = themeCode.indexOf("fun ConceptScrollAwareTopBarContainer(")
        assertTrue("Theme.kt 应包含 ConceptScrollAwareTopBarContainer 定义", topBarIdx > 0)
        val topBarBlock = themeCode.substring(topBarIdx, (topBarIdx + 1700).coerceAtMost(themeCode.length))
        assertFalse(
            "ConceptScrollAwareTopBarContainer 严禁再绘制 0.90f/0.94f 滚动态底色加深矩形",
            topBarBlock.contains("baseSurface.copy(") || topBarBlock.contains("0.90f") || topBarBlock.contains("0.94f")
        )
        assertTrue(
            "ConceptScrollAwareTopBarContainer 应通过 matchStageBackdrop + drawSeamlessConceptStageTopSlice 实现无色差遮罩",
            topBarBlock.contains("matchStageBackdrop: Boolean = false") &&
                topBarBlock.contains("showScrolledDivider: Boolean = true") &&
                topBarBlock.contains("drawSeamlessConceptStageTopSlice(")
        )

        val searchCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/search/SearchScreen.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "SearchScreen 在展示搜索结果分类栏时应关闭搜索框独立分隔线，避免顶栏局部割裂",
            searchCode.contains("showScrolledDivider = !showSearchTabs")
        )

        val libraryCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/library/LibraryScreen.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertFalse(
            "LibraryScreen 固定顶栏严禁继续使用纯色 topBarBaseColor 压暗覆盖舞台渐变",
            libraryCode.contains("topBarBaseColor")
        )
        assertTrue(
            "LibraryScreen 固定顶栏应使用 drawSeamlessConceptStageTopSlice 无色差遮挡滚过列表",
            libraryCode.contains("drawSeamlessConceptStageTopSlice(")
        )

        val playlistCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/library/PlaylistDetailScreen.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "PlaylistDetailScreen 仅在沉浸式单栏重叠顶栏开启 matchStageBackdrop",
            playlistCode.contains("matchStageBackdrop = useImmersiveSinglePane")
        )

        val albumCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/library/AlbumDetailScreen.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "AlbumDetailScreen 仅在单栏重叠顶栏开启 matchStageBackdrop",
            albumCode.contains("matchStageBackdrop = !adaptiveInfo.useTwoPaneDetailLayout")
        )
    }

    @Test
    fun testDragReorderOpaqueSurfaceAndLocalCloudFloatingButtonsAndSleepExitUi() {
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }

        // 1. 浅色/深色模式下歌单拖动排序行底色必须 100% 不透明，且杜绝外层透明 Box 叠加硬件 shadowElevation
        val lightDragged = com.concept.music.ui.components.resolveDraggedSongRowSurfaceColor(
            isDark = false,
            baseSurface = androidx.compose.ui.graphics.Color(0xFFFFFFFF)
        )
        val darkDragged = com.concept.music.ui.components.resolveDraggedSongRowSurfaceColor(
            isDark = true,
            baseSurface = androidx.compose.ui.graphics.Color(0xFF141D2E)
        )
        assertEquals("浅色拖动行背景必须 100% 不透明防阴影透底", 1f, lightDragged.alpha, 0.001f)
        assertEquals("深色拖动行背景必须 100% 不透明防透底", 1f, darkDragged.alpha, 0.001f)

        val dragRowCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/library/PlaylistDetailSheetsAndDragRow.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertFalse(
            "InlineDraggableSongRow 严禁对透明外层 Box 施加硬件 dragElevationState.value.toPx()",
            dragRowCode.contains("dragElevationState.value.toPx()")
        )
        assertTrue(
            "InlineDraggableSongRow 应传递 dragLiftProgressProvider 驱动零透底柔影",
            dragRowCode.contains("dragLiftProgressProvider =")
        )

        val songRowCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/components/SongItemRow.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "SongItemRow 拖动行应使用 conceptSoftPopupShadow 与不透明底色",
            songRowCode.contains("Modifier.conceptSoftPopupShadow(") &&
                songRowCode.contains("resolveDraggedSongRowSurfaceColor(")
        )

        val libSheetsCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/library/LibraryExtendedSheets.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertFalse(
            "PlaylistOrderSortSheet 严禁在半透明卡片上使用硬件 dragElevation.toPx()",
            libSheetsCode.contains("dragElevation.toPx()")
        )
        assertTrue(
            "PlaylistOrderSortSheet 应使用不透明复合底色与 conceptSoftPopupShadow",
            libSheetsCode.contains("conceptSoftPopupShadow(") && libSheetsCode.contains("compositeOver(")
        )

        // 2. 本地音乐与音乐云盘（双页中心及独立云盘页）均接入返回顶部与定位当前播放悬浮按钮
        val localTabCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/library/LocalMusicTabContent.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "LocalMusicTabContent 应包含 FloatingScrollToTopButton 与 FloatingLocateCurrentSongButton",
            localTabCode.contains("FloatingScrollToTopButton(") &&
                localTabCode.contains("FloatingLocateCurrentSongButton(")
        )

        val cloudCompCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/library/CloudDiskComponents.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "CloudDiskTabContent 应包含 FloatingScrollToTopButton 与 FloatingLocateCurrentSongButton",
            cloudCompCode.contains("FloatingScrollToTopButton(") &&
                cloudCompCode.contains("FloatingLocateCurrentSongButton(")
        )

        val cloudScreenCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/library/CloudDiskScreen.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "CloudDiskScreen 应包含 FloatingScrollToTopButton 与 FloatingLocateCurrentSongButton",
            cloudScreenCode.contains("FloatingScrollToTopButton(") &&
                cloudScreenCode.contains("FloatingLocateCurrentSongButton(")
        )

        // 3. 定时播放弹窗与设置页均接入「播完退出并关闭应用」开关
        val dialogsCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/components/NowPlayingDialogs.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "SleepTimerDialog 应包含播完退出并关闭应用开关",
            dialogsCode.contains("exitAppOnFinish") && dialogsCode.contains("播完退出并关闭应用")
        )

        val settingsPlaybackCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/settings/sections/SettingsPlaybackControlSection.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "设置页睡眠定时卡片应包含播完退出并关闭应用开关",
            settingsPlaybackCode.contains("sleepExitAppOnFinish") &&
                settingsPlaybackCode.contains("播完退出并关闭应用")
        )
    }

    @Test
    fun testSixSiteWidePolishDetailsRegressionGuards() {
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }

        // B1. 全局错误横幅去半透明与硬件 shadowElevation，改为 100% 不透明 + ConceptSoftFloatingVisibility + conceptSoftPopupShadow
        val overlaysCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/navigation/MainGlobalOverlaysHost.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertFalse("PlayerErrorBannerOverlay 不应保留半透明 0xF01B2333", overlaysCode.contains("Color(0xF01B2333)"))
        assertFalse("PlayerErrorBannerOverlay 不应保留硬件 shadowElevation = 10.dp", overlaysCode.contains("shadowElevation = 10.dp"))
        assertTrue(
            "PlayerErrorBannerOverlay 应使用 ConceptSoftFloatingVisibility、conceptSoftPopupShadow 与不透明 0xFF1B2333",
            overlaysCode.contains("ConceptSoftFloatingVisibility(") &&
                overlaysCode.contains("conceptSoftPopupShadow(") &&
                overlaysCode.contains("Color(0xFF1B2333)")
        )

        // B2. 本地音乐动态音律柱与本地/云盘等宽数字 tnum
        val localTabCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/library/LocalMusicTabContent.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue("LocalTrackRowCard 应接入 PlayingAudioWaveIndicator", localTabCode.contains("PlayingAudioWaveIndicator("))
        assertTrue("LocalTrackRowCard 两位编号应启用 fontFeatureSettings = \"tnum\"", localTabCode.contains("fontFeatureSettings = \"tnum\""))

        val cloudRowCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/library/cloud/CloudDiskSongRowAndDialogs.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue("CloudSongRow 两位编号应启用 fontFeatureSettings = \"tnum\"", cloudRowCode.contains("fontFeatureSettings = \"tnum\""))

        // B3. 本地/云盘切换筛选或排序自动平滑回顶
        assertTrue("LocalMusicTabContent 切换筛选/排序应自动 smoothFastScrollToItem(0)", localTabCode.contains("lastCommittedFilterSort"))
        val cloudCompCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/library/CloudDiskComponents.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue("CloudDiskTabContent 切换排序应自动回顶", cloudCompCode.contains("if (changed && listState.firstVisibleItemIndex > 0)"))

        // B4. 听歌排行接入 FloatingScrollToTopButton 与 FloatingLocateCurrentSongButton
        val listenRankCompCode = java.io.File(
            projectRoot,
            "app/src/main/java/com/concept/music/ui/library/ListenRankComponents.kt"
        ).readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "ListenRankContentStage 应接入 FloatingScrollToTopButton、FloatingLocateCurrentSongButton 与 conceptBackdropSource",
            listenRankCompCode.contains("FloatingScrollToTopButton(") &&
                listenRankCompCode.contains("FloatingLocateCurrentSongButton(") &&
                listenRankCompCode.contains("conceptBackdropSource(")
        )

        // B6. 四处浅色残留硬件 shadowElevation 全部收口归零
        val libCompCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/library/LibraryScreenComponents.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("LibraryScreenComponents 不应残留 shadowElevation = if (isDark) 0.dp else 5.dp", libCompCode.contains("else 5.dp"))
        val localCompCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/library/LocalMusicComponents.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("LocalMusicComponents 不应残留 shadowElevation = 6.dp", localCompCode.contains("shadowElevation = 6.dp"))
        val localCloudCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/library/LocalAndCloudMusicScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("LocalCloudSegmentedPillSwitcher 不应残留 shadowElevation = if (isDark) 0.dp else 2.dp", localCloudCode.contains("else 2.dp"))
        val hdPreviewCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/HdArtworkPreviewAndSaver.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("HdArtworkPreviewAndSaver 不应残留非零硬件 shadowElevation", Regex("shadowElevation\\s*=\\s*[1-9]").containsMatchIn(hdPreviewCode))
    }

    @Test
    fun testMoreSheetZeroStutterHandoffAndCriticallyDampedMotionInvariant() {
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }

        // 1. 严守临界阻尼零过冲动效不变量，彻底剔除本版范围外的无缝动画与外向微弹残留
        assertFalse(
            "不应存在已回退剔除的 SharedArtworkTransitionHost.kt",
            java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/SharedArtworkTransitionHost.kt").exists()
        )
        assertFalse(
            "不应存在已回退剔除的 PlayerSheetMorphCoordinator.kt",
            java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/navigation/scaffold/PlayerSheetMorphCoordinator.kt").exists()
        )
        val motionCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/theme/MotionTokens.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "MotionTokens 必须保持空间页/抽屉全临界阻尼 Spring.DampingRatioNoBouncy",
            motionCode.contains("SPATIAL_PAGE_DAMPING = Spring.DampingRatioNoBouncy") &&
                motionCode.contains("SPATIAL_SHEET_DAMPING = Spring.DampingRatioNoBouncy")
        )
        assertTrue(
            "ConceptAnimatedOverlaySheet 必须具备 withFrameNanos 首帧对齐、快收接力弹簧与共享暗幕/返回注册表支持",
            motionCode.contains("withFrameNanos { }") &&
                motionCode.contains("spatialSheetFastHandoffExitSpring") &&
                motionCode.contains("class OverlaySheetDismissRegistry") &&
                motionCode.contains("externalScrimManaged: Boolean = false")
        )
        assertFalse("MotionTokens 不应引入过冲裙边或外向微弹", motionCode.contains("bottomSheetOvershootSkirt"))

        // 2. NowPlayingSheet 彻底剥离 1,700+ 行顶层重组边界，并修复 6 个二级弹窗漏判方向传感器与硬闪灭返回
        val npCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/NowPlayingSheet.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "NowPlayingSheet 应拆出 NowPlayingOverlayState 与独立兄弟 NowPlayingOverlaysHost",
            npCode.contains("internal class NowPlayingOverlayState") &&
                npCode.contains("private fun NowPlayingOverlaysHost(")
        )
        assertTrue(
            "canSensorTriggerLandscape 必须统一门控 !hasAnyModalOpen 覆盖全部二级弹窗",
            npCode.contains("!hasAnyModalOpen")
        )
        assertTrue(
            "consumeInnerBackState 必须走 overlayState.requestDismissTopOverlay() 播放完整临界阻尼退场动画",
            npCode.contains("overlayState.requestDismissTopOverlay()")
        )

        // 3. 模态弹窗使用零 CPU 烘焙纯 GPU 柔影 + 下载弹窗错峰查询与生命周期安全收集
        val popupCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/ConceptAnchoredPopup.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "conceptSoftPopupShadow 应提供 preferFastGpuLayerShadow 规避大模态弹窗首帧主线程 CPU BlurMaskFilter 尖峰",
            popupCode.contains("preferFastGpuLayerShadow: Boolean = false")
        )
        val downloadCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/SongDownloadDialog.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "SongDownloadDialog 应错峰延后 enrichSongsPrivilegeLite 并改用 collectAsStateWithLifecycle",
            downloadCode.contains("collectAsStateWithLifecycle()") &&
                downloadCode.contains("withFrameNanos { }") &&
                downloadCode.contains("Build.VERSION.SDK_INT < Build.VERSION_CODES.Q")
        )

        // 4. 验证前段微增帧柔化曲线（严格单调递增、零过冲、前段更柔缓、端点精确对齐）
        assertEquals(0f, com.concept.music.ui.theme.softenEntranceLeadingEdge(0f, 0.38f), 1e-6f)
        assertEquals(0.5f, com.concept.music.ui.theme.softenEntranceLeadingEdge(0.5f, 0.38f), 1e-6f)
        assertEquals(1f, com.concept.music.ui.theme.softenEntranceLeadingEdge(1f, 0.38f), 1e-6f)
        var prevSoft = -1f
        for (i in 0..100) {
            val p = i / 100f
            val curved = com.concept.music.ui.theme.softenEntranceLeadingEdge(p, 0.38f)
            assertTrue("softenEntranceLeadingEdge 必须严格单调递增: p=$p prev=$prevSoft cur=$curved", curved >= prevSoft - 1e-6f)
            assertTrue("softenEntranceLeadingEdge 严禁过冲: p=$p cur=$curved", curved <= 1.00001f)
            if (i in 5..45) {
                assertTrue("前段 p=$p 应低于线性进度以增加柔和起步帧: cur=$curved", curved < p)
            }
            prevSoft = curved
        }

        // 5. 验证更多抽屉与二级浮层柔和启动弹簧：严格临界阻尼零过冲、末帧亚像素收敛且前段 120Hz 帧数高于旧刚度
        val stepNanos = 8_333_333L
        val threshold = com.concept.music.ui.theme.ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        fun framesToReach(stiffness: Float, targetProgress: Float, softAmount: Float): Int {
            val spec = androidx.compose.animation.core.FloatSpringSpec(
                dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                stiffness = stiffness,
                visibilityThreshold = threshold
            )
            var frames = 0
            while (frames < 120) {
                val raw = spec.getValueFromNanos(frames * stepNanos, 0f, 1f, 0f)
                val visual = com.concept.music.ui.theme.softenEntranceLeadingEdge(raw, softAmount)
                if (visual >= targetProgress) return frames
                frames++
            }
            return frames
        }
        val legacyPopupFrames25 = framesToReach(435f, 0.25f, 0f)
        val softPopupFrames25 = framesToReach(
            com.concept.music.ui.theme.ConceptMotion.FLOATING_POPUP_SOFT_ENTER_STIFFNESS,
            0.25f,
            0.38f
        )
        assertTrue(
            "二级居中浮层柔和启动前段 25% 进度帧数应些微增加 (旧=$legacyPopupFrames25 帧, 新=$softPopupFrames25 帧)",
            softPopupFrames25 > legacyPopupFrames25
        )
        val legacySheetFrames25 = framesToReach(
            com.concept.music.ui.theme.ConceptMotion.SPATIAL_SHEET_STIFFNESS,
            0.25f,
            0f
        )
        val softSheetFrames25 = framesToReach(
            com.concept.music.ui.theme.ConceptMotion.SHEET_SOFT_ENTER_STIFFNESS,
            0.25f,
            0.30f
        )
        assertTrue(
            "竖屏更多抽屉柔和启动前段 25% 进度帧数应些微增加 (旧=$legacySheetFrames25 帧, 新=$softSheetFrames25 帧)",
            softSheetFrames25 > legacySheetFrames25
        )
        listOf(
            com.concept.music.ui.theme.ConceptMotion.SHEET_SOFT_ENTER_STIFFNESS to 2200f,
            com.concept.music.ui.theme.ConceptMotion.FLOATING_POPUP_SOFT_ENTER_STIFFNESS to 1440f
        ).forEach { (stiffness, maxSpanPx) ->
            val spec = androidx.compose.animation.core.FloatSpringSpec(
                dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                stiffness = stiffness,
                visibilityThreshold = threshold
            )
            val durNanos = spec.getDurationNanos(0f, 1f, 0f)
            assertTrue("柔和启动弹簧时长应位于高帧合理区间 (180..850ms): ${durNanos / 1_000_000L}ms", durNanos in 180_000_000L..850_000_000L)
            val residualPx = kotlin.math.abs(1f - spec.getValueFromNanos(durNanos, 0f, 1f, 0f)) * maxSpanPx
            assertTrue("柔和启动弹簧末帧残差必须 < 0.5px，实际=$residualPx", residualPx < 0.5f)
        }

        // 6. 验证更多抽屉及从更多抽屉启动的全部二级浮层已接入前段柔和启动、阴影进度同步与微动效细节
        val moreSheetCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/PlayerMoreControlSheet.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "PlayerMoreControlSheet 应接入 useSoftLeadingEntrance、shadowProgressProvider 与微动效细节",
            moreSheetCode.contains("useSoftLeadingEntrance = true") &&
                moreSheetCode.contains("progressProvider = shadowProgressProvider") &&
                moreSheetCode.contains("sheetDragHandleExpand()") &&
                moreSheetCode.contains("sheetHeaderIconBloom(") &&
                moreSheetCode.contains("sheetStaggeredSection(")
        )
        val dialogsCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/NowPlayingDialogs.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "NowPlayingDialogs 二级弹窗应接入柔和前段启动、阴影进度同步与图标/分区微动效",
            dialogsCode.contains("useSoftLeadingEntrance = true") &&
                dialogsCode.contains("progressProvider = shadowProgressProvider") &&
                dialogsCode.contains("sheetHeaderIconBloom(") &&
                dialogsCode.contains("sheetStaggeredSection(")
        )
        val detailCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/SongDetailSheet.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "SongDetailSheet 应接入柔和前段启动、手柄舒展与分区错落入场",
            detailCode.contains("useSoftLeadingEntrance = true") &&
                detailCode.contains("progressProvider = shadowProgressProvider") &&
                detailCode.contains("sheetDragHandleExpand()") &&
                detailCode.contains("sheetHeaderIconBloom(") &&
                detailCode.contains("sheetStaggeredSection(")
        )
        assertTrue(
            "SongDownloadDialog 应接入柔和前段启动、阴影进度同步与图标/分区微动效",
            downloadCode.contains("useSoftLeadingEntrance = true") &&
                downloadCode.contains("progressProvider = shadowProgressProvider") &&
                downloadCode.contains("sheetHeaderIconBloom(") &&
                downloadCode.contains("sheetStaggeredSection(")
        )
        assertTrue(
            "NowPlayingOverlaysHost 共享暗幕应与抽屉首帧 withFrameNanos 对齐、匹配 sheetSoftEnterSpring 且使用 derivedStateOf 零退场重组",
            npCode.contains("ConceptMotion.sheetSoftEnterSpring(") &&
                npCode.contains("withFrameNanos { }") &&
                npCode.contains("shouldMountSharedScrim")
        )
        // 7. 120Hz 零重组与动效健壮性守卫：绘制期延迟读动画色、居中浮窗避免双层 alpha 叠加、拖拽取消恢复完整展开
        assertTrue(
            "PlayerMoreControlSheet 磁贴/封面/背景选项应通过 drawBehind 延迟读取动画色消除 120Hz 组合期重组",
            moreSheetCode.contains("private fun DynamicAccentTogglePill(") &&
                moreSheetCode.contains("private fun CoverStyleOptionTile(") &&
                moreSheetCode.contains("private fun PlayerBackgroundStyleChip(") &&
                moreSheetCode.contains(".drawBehind { drawRect(color = containerColorState.value) }")
        )
        assertTrue(
            "NowPlayingDialogs 音质/倍速/睡眠定时选项动画色应延迟至 drawBehind 绘制期读取",
            dialogsCode.contains(".drawBehind { drawRect(color = rowBgColorState.value) }") &&
                dialogsCode.contains(".drawBehind { drawRect(color = presetBgState.value) }") &&
                dialogsCode.contains(".drawBehind { drawRect(color = presetChipBgState.value) }")
        )
        assertTrue(
            "SongDownloadDialog 音质行与选项胶囊动画色应延迟至 drawBehind 绘制期读取",
            downloadCode.contains(".drawBehind { drawRect(color = qualityRowBgState.value) }") &&
                downloadCode.contains(".drawBehind { drawRect(color = bgState.value) }")
        )
        val motionTokensCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/theme/MotionTokens.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "ConceptAnimatedOverlaySheet 入场中途拖拽取消必须恢复 progress 至 1f，且 sheetStaggeredSection 居中浮窗默认关闭叠加 alpha",
            motionTokensCode.contains("if (!isDismissing && latestVisible && progress.value < 0.999f)") &&
                motionTokensCode.contains("animateAlpha: Boolean = false")
        )
    }
}
